package com.metrolist.shared.playback

import com.metrolist.shared.api.artwork.CanvasPlaybackWatchdog
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import platform.AVFoundation.AVLayerVideoGravityResizeAspect
import platform.AVFoundation.AVLayerVideoGravityResizeAspectFill
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemDidPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemStatusFailed
import platform.AVFoundation.AVPlayerItemStatusReadyToPlay
import platform.AVFoundation.AVPlayerLayer
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.cancelPendingSeeks
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.duration
import platform.AVFoundation.muted
import platform.AVFoundation.pause
import platform.AVFoundation.rate
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.seekToTime
import platform.AVFoundation.status
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import kotlin.math.abs
import kotlin.time.TimeMark
import kotlin.time.TimeSource

@OptIn(ExperimentalForeignApi::class)
internal class IosMusicVideoSurfacePlayer(
    url: String,
    headers: Map<String, String>,
) {
    internal val player = AVPlayer()
    val layer = AVPlayerLayer.playerLayerWithPlayer(player)
    private val _pictureInPictureActive = MutableStateFlow(false)
    val pictureInPictureActive: StateFlow<Boolean> get() = _pictureInPictureActive
    internal var onApplicationTransportChange: ((Float) -> Unit)? = null
    private var closed = false
    private var applicationForeground = false
    private var surfaceGeneration = 0L
    private var attachedSurfaceGeneration: Long? = null
    private var pendingDetachGeneration: Long? = null
    private val seekLifecycle = MusicVideoSeekLifecycle()
    private val driftRetryPolicy = MusicVideoDriftRetryPolicy(SEEK_POST_SEEK_DRIFT_TOLERANCE_MS, MAX_SLOW_SEEK_CORRECTIONS)
    var driftRecoveryFailed = false
        private set
    private var latestTargetPositionMs = 0L
    private var latestTargetUpdatedAt: TimeMark? = null
    private var lastApplicationSeekTargetMs: Long? = null
    private var lastApplicationSeekAt: TimeMark? = null
    private var userSeekPending = false
    private var forceSeekPending = false
    val positionSynchronized: Boolean
        get() = seekLifecycle.positionSynchronized
    private val foreground: Boolean
        get() = applicationForeground || _pictureInPictureActive.value
    private var expectingProgress = false
    private var lastPositionMs: Long? = null
    private var renderedProgress = 0L
    private var completedSeekGeneration = 0L
    private var lastProgressSeekGeneration = 0L
    private var seekCooldownStartedAt: TimeMark? = null
    private val watchdog = CanvasPlaybackWatchdog()
    private val watchdogClock = TimeSource.Monotonic.markNow()
    private var failureObserver: Any? = null
    private var endObserver: Any? = null
    private var didFail = false
    private var didEnd = false
    private var pastEndSeekPending = false
    private var pastEndHoldActive = false
    private var ignoreNextPastEndTransportTick = false

    init {
        player.muted = true
        setFillContainer(false)
        val nativeUrl = NSURL.URLWithString(url)
        if (nativeUrl != null) {
            val asset =
                AVURLAsset(
                    uRL = nativeUrl,
                    options = headers.takeIf { it.isNotEmpty() }?.let { mapOf("AVURLAssetHTTPHeaderFieldsKey" to it) },
                )
            val item = AVPlayerItem(asset = asset)
            player.replaceCurrentItemWithPlayerItem(item)
            failureObserver =
                NSNotificationCenter.defaultCenter.addObserverForName(
                    AVPlayerItemFailedToPlayToEndTimeNotification,
                    item,
                    NSOperationQueue.mainQueue,
                ) {
                    didFail = true
                }
            endObserver =
                NSNotificationCenter.defaultCenter.addObserverForName(
                    AVPlayerItemDidPlayToEndTimeNotification,
                    item,
                    NSOperationQueue.mainQueue,
                ) {
                    didEnd = true
                }
        }
    }

    val released: Boolean
        get() = closed

    val failed: Boolean
        get() = closed || didFail || player.currentItem == null || player.currentItem?.status == AVPlayerItemStatusFailed

    internal val stoppedAutomatically: Boolean
        get() = didFail || didEnd

    internal val reachedEnd: Boolean
        get() = didEnd

    internal fun isApplicationSeekPosition(positionMs: Long): Boolean {
        val targetPositionMs = lastApplicationSeekTargetMs ?: return false
        val seekStartedAt = lastApplicationSeekAt ?: return false
        return seekStartedAt.elapsedNow().inWholeMilliseconds <= APPLICATION_SEEK_OBSERVATION_WINDOW_MS &&
            abs(positionMs - targetPositionMs) <= APPLICATION_SEEK_POSITION_TOLERANCE_MS
    }

    internal fun shouldIgnorePastEndTransportTick(positionMs: Long): Boolean {
        if (pastEndSeekPending) {
            if (abs(positionMs - latestTargetPositionMs) <= SEEK_POST_SEEK_DRIFT_TOLERANCE_MS) {
                ignoreNextPastEndTransportTick = false
                return true
            }
            return false
        }
        if (!ignoreNextPastEndTransportTick) return false
        ignoreNextPastEndTransportTick = false
        return abs(positionMs - latestTargetPositionMs) <= SEEK_POST_SEEK_DRIFT_TOLERANCE_MS
    }

    internal fun clearAutomaticStop() {
        didEnd = false
    }

    val ready: Boolean
        get() = !closed && layer.readyForDisplay

    fun setFillContainer(fillContainer: Boolean) {
        if (!closed) {
            layer.videoGravity = if (fillContainer) AVLayerVideoGravityResizeAspectFill else AVLayerVideoGravityResizeAspect
        }
    }

    fun attach(): Long =
        (++surfaceGeneration).also {
            attachedSurfaceGeneration = it
            seekLifecycle.setForeground(foreground)
        }

    fun synchronize(
        positionMs: Long,
        playing: Boolean,
        playbackSpeed: Float,
        surfaceVisible: Boolean = true,
        shouldExpectProgress: Boolean = playing,
    ) {
        if (closed) return
        if (pastEndHoldActive) {
            pastEndHoldActive = false
            if (pastEndSeekPending) cancelPendingSeek()
        }
        if (!surfaceVisible && !_pictureInPictureActive.value) {
            expectingProgress = false
            watchdog.reset()
            cancelPendingSeek()
            seekLifecycle.markUnsynchronized()
            pauseForApplication()
            return
        }
        if (expectingProgress != shouldExpectProgress) {
            expectingProgress = shouldExpectProgress
            watchdog.reset()
        }
        val targetPositionMs = positionMs.coerceAtLeast(0L)
        val targetDeltaMs = targetPositionMs - latestTargetPositionMs
        val targetUpdateElapsedMs = latestTargetUpdatedAt?.elapsedNow()?.inWholeMilliseconds ?: 0L
        val expectedPlaybackAdvanceMs = if (expectingProgress) (targetUpdateElapsedMs * playbackSpeed).toLong() else 0L
        if (isMaterialMusicVideoTargetChange(targetDeltaMs, expectedPlaybackAdvanceMs, SEEK_USER_TARGET_CHANGE_TOLERANCE_MS)) {
            driftRetryPolicy.reset()
            driftRecoveryFailed = false
            ignoreNextPastEndTransportTick = false
            userSeekPending = true
            seekLifecycle.markUnsynchronized()
        }
        latestTargetPositionMs = targetPositionMs
        latestTargetUpdatedAt = TimeSource.Monotonic.markNow()
        applyPendingSeek()
        if (playing && player.rate != playbackSpeed) {
            setRateForApplication(playbackSpeed)
        } else if (!playing && player.rate != 0f) {
            pauseForApplication()
        }
    }

    internal fun synchronizePastVideoEnd(
        playing: Boolean,
        playbackSpeed: Float,
        shouldExpectProgress: Boolean = playing,
    ) {
        if (closed) return
        if (!playing) {
            updateExpectedProgress(false)
            pauseForApplication()
            return
        }
        val durationSeconds = player.currentItem?.let { CMTimeGetSeconds(it.duration) } ?: return
        if (!durationSeconds.isFinite() || durationSeconds <= 0.0) return
        val holdPositionMs = (durationSeconds * 1000.0 - OUTRO_TRANSPORT_MARGIN_MS).toLong().coerceAtLeast(0L)
        val positionMs = (CMTimeGetSeconds(player.currentTime()) * 1000.0).toLong().coerceAtLeast(0L)
        updateExpectedProgress(shouldExpectProgress && !didEnd)
        if (positionMs >= holdPositionMs && !pastEndSeekPending && (!pastEndHoldActive || didEnd)) {
            // Keep the transport just before the end. Wait until AVPlayer reaches EOF before
            // seeking back again, so each audio progress update does not rewind the video.
            pastEndHoldActive = true
            clearAutomaticStop()
            cancelPendingSeek()
            latestTargetPositionMs = holdPositionMs
            latestTargetUpdatedAt = TimeSource.Monotonic.markNow()
            userSeekPending = false
            forceSeekPending = true
            pastEndSeekPending = true
            seekCooldownStartedAt = null
            driftRetryPolicy.reset()
            driftRecoveryFailed = false
            seekLifecycle.markUnsynchronized()
            applyPendingSeek()
        }
        if (player.rate != playbackSpeed) setRateForApplication(playbackSpeed)
    }

    private fun updateExpectedProgress(shouldExpectProgress: Boolean) {
        if (expectingProgress == shouldExpectProgress) return
        expectingProgress = shouldExpectProgress
        watchdog.reset()
    }

    fun setForeground(isForeground: Boolean) {
        if (closed || applicationForeground == isForeground) return
        applicationForeground = isForeground
        updateForegroundState()
    }

    internal fun setPictureInPictureActive(active: Boolean) {
        if (closed || _pictureInPictureActive.value == active) return
        _pictureInPictureActive.value = active
        updateForegroundState()
        if (!active) detachAfterPictureInPicture()
    }

    private fun updateForegroundState() {
        val wasForeground = seekLifecycle.isForeground
        val nowForeground = foreground
        seekLifecycle.setForeground(nowForeground)
        if (closed || wasForeground == nowForeground) return
        if (!nowForeground) {
            expectingProgress = false
            watchdog.reset()
            cancelPendingSeek()
            userSeekPending = false
            seekCooldownStartedAt = null
            driftRetryPolicy.reset()
            driftRecoveryFailed = false
            pauseForApplication()
        } else {
            userSeekPending = false
            seekCooldownStartedAt = null
            driftRetryPolicy.reset()
            driftRecoveryFailed = false
        }
    }

    fun applyPendingSeek() {
        val itemReady = player.currentItem?.status == AVPlayerItemStatusReadyToPlay
        if (closed || !itemReady || !foreground) return
        if (seekLifecycle.seekInFlight) return
        val sinceLastSeekMs = seekCooldownStartedAt?.elapsedNow()?.inWholeMilliseconds
        if (sinceLastSeekMs != null && sinceLastSeekMs < SEEK_RETRY_COOLDOWN_MS && !userSeekPending) return
        val currentMs = (CMTimeGetSeconds(player.currentTime()) * 1000.0).toLong()
        val targetPositionMs = latestTargetPositionMs
        val driftToleranceMs = if (sinceLastSeekMs == null) SEEK_DRIFT_TOLERANCE_MS else SEEK_POST_SEEK_DRIFT_TOLERANCE_MS
        val forceSeek = forceSeekPending
        if (abs(currentMs - targetPositionMs) <= driftToleranceMs && !forceSeek) {
            userSeekPending = false
            seekLifecycle.markSynchronized()
            return
        }
        if (!driftRetryPolicy.shouldRetry(userSeekPending || forceSeek)) {
            forceSeekPending = false
            driftRecoveryFailed = true
            return
        }
        userSeekPending = false
        forceSeekPending = false
        val currentSeekGeneration = seekLifecycle.beginSeek() ?: return
        if (pastEndSeekPending) ignoreNextPastEndTransportTick = true
        val target = CMTimeMakeWithSeconds(targetPositionMs / 1000.0, 600)
        val zero = CMTimeMakeWithSeconds(0.0, 600)
        val seekStartedAt = TimeSource.Monotonic.markNow()
        lastApplicationSeekTargetMs = targetPositionMs
        lastApplicationSeekAt = seekStartedAt
        didEnd = false
        player.seekToTime(target, toleranceBefore = zero, toleranceAfter = zero) { finished ->
            if (!seekLifecycle.isCurrentSeek(currentSeekGeneration)) return@seekToTime
            pastEndSeekPending = false
            val seekDurationMs = seekStartedAt.elapsedNow().inWholeMilliseconds
            val currentPositionMs = (CMTimeGetSeconds(player.currentTime()) * 1000.0).toLong()
            val stillAligned = abs(currentPositionMs - latestTargetPositionMs) <= SEEK_POST_SEEK_DRIFT_TOLERANCE_MS
            if (!seekLifecycle.completeSeek(currentSeekGeneration, finished, synchronized = stillAligned)) {
                driftRetryPolicy.recordSeek(seekDurationMs, succeeded = false)
                if (driftRetryPolicy.exhausted) {
                    driftRecoveryFailed = true
                    seekLifecycle.markUnsynchronized()
                    return@seekToTime
                }
                if (foreground) {
                    if (userSeekPending) {
                        seekCooldownStartedAt = null
                        applyPendingSeek()
                    } else {
                        seekCooldownStartedAt = TimeSource.Monotonic.markNow()
                    }
                }
                return@seekToTime
            }
            driftRetryPolicy.recordSeek(seekDurationMs, succeeded = stillAligned)
            completedSeekGeneration++
            seekCooldownStartedAt = TimeSource.Monotonic.markNow()
            if (!stillAligned) {
                seekLifecycle.markUnsynchronized()
                if (driftRetryPolicy.exhausted) {
                    driftRecoveryFailed = true
                    return@seekToTime
                }
            }
            if (userSeekPending) {
                seekCooldownStartedAt = null
                applyPendingSeek()
            }
        }
    }

    fun hasFailed(): Boolean {
        if (failed) return true
        val seconds = CMTimeGetSeconds(player.currentTime())
        if (seconds.isFinite()) {
            val positionMs = (seconds * 1000.0).toLong()
            val previousPositionMs = lastPositionMs
            if (ready && previousPositionMs != null &&
                positionMs - previousPositionMs in 1..MAX_NATURAL_PROGRESS_STEP_MS &&
                completedSeekGeneration == lastProgressSeekGeneration
            ) {
                renderedProgress++
            }
            lastPositionMs = positionMs
            lastProgressSeekGeneration = completedSeekGeneration
        }
        return watchdog.isStalled(watchdogClock.elapsedNow().inWholeMilliseconds, renderedProgress, expectingProgress && foreground)
    }

    fun detach(surfaceGeneration: Long) {
        if (closed || attachedSurfaceGeneration != surfaceGeneration) return
        if (_pictureInPictureActive.value) {
            pendingDetachGeneration = surfaceGeneration
            return
        }
        performDetach(surfaceGeneration)
    }

    internal fun detachAfterPictureInPicture() {
        val generation = pendingDetachGeneration ?: return
        pendingDetachGeneration = null
        if (!closed && attachedSurfaceGeneration == generation) performDetach(generation)
    }

    private fun performDetach(surfaceGeneration: Long) {
        attachedSurfaceGeneration = null
        seekLifecycle.setForeground(false)
        expectingProgress = false
        cancelPendingSeek()
        userSeekPending = false
        seekCooldownStartedAt = null
        watchdog.reset()
        pauseForApplication()
    }

    fun close() {
        if (closed) return
        attachedSurfaceGeneration = null
        pendingDetachGeneration = null
        pastEndSeekPending = false
        pastEndHoldActive = false
        ignoreNextPastEndTransportTick = false
        seekLifecycle.setForeground(false)
        expectingProgress = false
        cancelPendingSeek()
        userSeekPending = false
        watchdog.reset()
        pauseForApplication()
        closed = true
        failureObserver?.let { NSNotificationCenter.defaultCenter.removeObserver(it) }
        failureObserver = null
        endObserver?.let { NSNotificationCenter.defaultCenter.removeObserver(it) }
        endObserver = null
        layer.player = null
        player.replaceCurrentItemWithPlayerItem(null)
    }

    private fun pauseForApplication() {
        player.pause()
        onApplicationTransportChange?.invoke(0f)
    }

    private fun setRateForApplication(rate: Float) {
        if (rate > 0f) didEnd = false
        player.rate = rate
        onApplicationTransportChange?.invoke(rate)
    }

    private companion object {
        const val MAX_NATURAL_PROGRESS_STEP_MS = 2_000L
        const val SEEK_DRIFT_TOLERANCE_MS = 750L
        const val SEEK_POST_SEEK_DRIFT_TOLERANCE_MS = 1_500L
        const val SEEK_USER_TARGET_CHANGE_TOLERANCE_MS = 1_500L
        const val SEEK_RETRY_COOLDOWN_MS = 2_000L
        const val MAX_SLOW_SEEK_CORRECTIONS = 2
        const val OUTRO_TRANSPORT_MARGIN_MS = 2_000L
        const val APPLICATION_SEEK_OBSERVATION_WINDOW_MS = 2_000L
        const val APPLICATION_SEEK_POSITION_TOLERANCE_MS = 500L
    }

    private fun cancelPendingSeek() {
        seekLifecycle.cancelSeek()
        player.currentItem?.cancelPendingSeeks()
        forceSeekPending = false
        pastEndSeekPending = false
    }
}
