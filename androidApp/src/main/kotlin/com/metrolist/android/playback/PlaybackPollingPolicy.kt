package com.metrolist.android.playback

import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal fun shouldSamplePlaybackProgress(
    isPlaying: Boolean,
    wantsPlayback: Boolean,
    playbackState: Int,
): Boolean = isPlaying || (wantsPlayback && playbackState == Player.STATE_BUFFERING)

internal suspend inline fun runCrossfadeFrames(
    playbackActive: Flow<Boolean>,
    frame: () -> Boolean,
) {
    val active = MutableStateFlow(false)
    val observer = CoroutineScope(currentCoroutineContext()).launch { playbackActive.collect { active.value = it } }
    try {
        while (currentCoroutineContext().isActive) {
            active.first { it }
            if (!frame()) return
            delay(CROSSFADE_UPDATE_INTERVAL_MS)
        }
    } finally {
        observer.cancel()
    }
}

internal fun shouldMonitorPlaybackProgress(
    playWhenReady: Boolean,
    suppressionReason: Int,
    playbackState: Int,
    transitionPending: Boolean,
    offloadRequested: Boolean,
    hasBufferedAudio: Boolean,
): Boolean =
    playWhenReady && suppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE && !transitionPending &&
        // An offloaded output can stall while buffering, but a player with nothing buffered is waiting for the network.
        (playbackState == Player.STATE_READY || (offloadRequested && playbackState == Player.STATE_BUFFERING && hasBufferedAudio))

internal fun playbackProgressPositionMs(
    isLive: Boolean,
    renderedPositionMs: Long,
    reportedPositionMs: Long,
): Long = if (isLive) renderedPositionMs.coerceAtLeast(0L) else reportedPositionMs.coerceAtLeast(0L)

internal class PlaybackHeadSample(
    val frames: Long,
    val sampledAtMs: Long,
)

internal class OffloadSleepStallTracker(
    private val timeoutMs: Long = 2_000L,
) {
    private var sleepingForOffload = false
    private var wasExpectingProgress = true
    private var lastProgressAtMs = 0L
    private var lastOutputPosition: Long? = null
    private var progressConfirmed = false
    private val _needsUrgentCheck = MutableStateFlow(false)

    val needsUrgentCheckFlow: StateFlow<Boolean>
        get() = _needsUrgentCheck

    val needsUrgentCheck: Boolean
        get() = _needsUrgentCheck.value

    private fun updateUrgentCheck() {
        _needsUrgentCheck.value = sleepingForOffload && !progressConfirmed
    }

    fun onSleepingForOffload(nowMs: Long) {
        if (sleepingForOffload) return
        sleepingForOffload = true
        lastProgressAtMs = nowMs
        lastOutputPosition = null
        progressConfirmed = false
        updateUrgentCheck()
    }

    fun shouldDisableOffload(
        sample: PlaybackHeadSample?,
        expectProgress: Boolean,
        nowMs: Long,
    ): Boolean {
        if (!sleepingForOffload) return false
        if (!expectProgress) {
            wasExpectingProgress = false
            lastProgressAtMs = nowMs
            lastOutputPosition = null
            progressConfirmed = false
            updateUrgentCheck()
            return false
        }
        if (!wasExpectingProgress) {
            wasExpectingProgress = true
            lastProgressAtMs = nowMs
        }
        // The main thread can consume a sample much later than the playback thread captured it.
        if (sample == null || sample.sampledAtMs < lastProgressAtMs) return false
        if (sample.frames != lastOutputPosition) {
            if (lastOutputPosition != null) progressConfirmed = true
            lastOutputPosition = sample.frames
            lastProgressAtMs = sample.sampledAtMs
            updateUrgentCheck()
            return false
        }
        if (sample.sampledAtMs - lastProgressAtMs < timeoutMs) {
            progressConfirmed = false
            updateUrgentCheck()
            return false
        }
        reset()
        return true
    }

    fun reset() {
        sleepingForOffload = false
        wasExpectingProgress = true
        lastProgressAtMs = 0L
        lastOutputPosition = null
        progressConfirmed = false
        updateUrgentCheck()
    }
}

internal fun playbackPollIntervalMs(
    fineProgressActive: Boolean,
    positionMs: Long,
    durationMs: Long,
    playbackSpeed: Float,
    crossfadeEnabled: Boolean,
    crossfadeDurationMs: Long,
    urgentBackgroundCheck: Boolean = false,
): Long {
    val effectiveSpeed = playbackSpeed.coerceAtLeast(1f)
    val untilCrossfadeMs =
        if (crossfadeEnabled && durationMs > 0L) {
            ((durationMs - positionMs - crossfadeDurationMs) / effectiveSpeed).toLong()
        } else {
            Long.MAX_VALUE
        }
    if (untilCrossfadeMs <= 1_100L) return 100L
    if (fineProgressActive) return 250L
    val baseIntervalMs = if (urgentBackgroundCheck) 1_000L else 5_000L
    val wakeBeforeCrossfadeMs =
        if (untilCrossfadeMs < Long.MAX_VALUE) {
            (untilCrossfadeMs - 1_000L).coerceAtLeast(100L)
        } else {
            Long.MAX_VALUE
        }
    return minOf(baseIntervalMs, wakeBeforeCrossfadeMs)
}
