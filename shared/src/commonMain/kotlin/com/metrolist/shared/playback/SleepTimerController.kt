package com.metrolist.shared.playback

import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isLive
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

data class SleepTimerState(
    val isActive: Boolean = false,
    val remainingMs: Long? = null,
    val totalDurationMs: Long? = null,
    val stopAfterCurrentSong: Boolean = false,
    val fadeOut: Boolean = false,
    val finishCurrentSong: Boolean = false,
    val isFadeOutAvailable: Boolean = true,
    val stopAtEndOfPlaylist: Boolean = false,
    val lockMediaButtons: Boolean = false,
    val isMediaButtonLockAvailable: Boolean = false,
    val isMediaButtonsLocked: Boolean = false,
)

/**
 * True while the current song is the last one the user queued: only autoplay recommendations, if anything, follow it.
 * Songs added during playback move the end, so the timer always stops after the queue the user built.
 * A playlist with unloaded pages has not reached its end yet.
 */
fun MusicQueueState.isAtPlaylistEnd(): Boolean =
    !hasQueueContinuation &&
        currentIndex in entries.indices &&
        entries.subList(currentIndex + 1, entries.size).all { it.song.queueSourceTitle.isRecommendationGeneratedQueueSource() }

// A former live stream can still be marked live in the queue after it becomes a recording.
fun SongItem?.isLiveForSleepTimer(resource: PlaybackResource?): Boolean =
    resource?.takeIf { it.videoId == this?.id }?.isLive ?: (this?.isLive == true)

interface SleepTimerPlayer {
    val isAvailable: Boolean
    val isLiveStream: Boolean
    val currentPositionMs: Long
    val durationMs: Long
    val playbackProgress: Flow<Pair<Long, Long>>
    val queueState: Flow<MusicQueueState>
    var pauseAtEndOfMediaItems: Boolean

    fun pause()

    fun cancelCrossfadeTransition()

    fun setSleepTimerGain(gain: Float)
}

private val monotonicTimeSource = TimeSource.Monotonic
private val monotonicStartMark = monotonicTimeSource.markNow()
private val defaultElapsedRealtimeMs: () -> Long = {
    monotonicStartMark.elapsedNow().inWholeMilliseconds
}

open class SleepTimerController(
    private val scope: CoroutineScope,
    private val player: SleepTimerPlayer,
    private val elapsedRealtimeMs: () -> Long = defaultElapsedRealtimeMs,
    private val updateIntervalMs: Long = 500L,
    private val isMediaButtonLockAvailable: Boolean = false,
    private val lockMediaButtonsOnExpiry: () -> Boolean = { false },
    initialMediaButtonsLocked: Boolean = false,
    private val onMediaButtonsLockedChanged: (Boolean) -> Unit = {},
) {
    companion object {
        private const val FADE_DURATION_MS = 60_000L
    }

    private var timerJob: Job? = null
    private var playlistJob: Job? = null
    private var appliedGain = 1f
    private var fadeDurationMs: Long? = null
    private val _state =
        MutableStateFlow(
            SleepTimerState(
                isMediaButtonLockAvailable = isMediaButtonLockAvailable,
                isMediaButtonsLocked = isMediaButtonLockAvailable && initialMediaButtonsLocked,
            ),
        )
    val state: StateFlow<SleepTimerState> = _state.asStateFlow()

    val isStopAfterCurrentSong: Boolean
        get() = _state.value.stopAfterCurrentSong

    val isMediaButtonsLocked: Boolean
        get() = _state.value.isMediaButtonsLocked

    fun unlockMediaButtons() {
        var changed = false
        _state.update { current ->
            if (!current.isMediaButtonsLocked) {
                current
            } else {
                changed = true
                current.copy(isMediaButtonsLocked = false)
            }
        }
        if (changed) onMediaButtonsLockedChanged(false)
    }

    fun setFadeOutAvailable(available: Boolean) {
        _state.value = _state.value.copy(isFadeOutAvailable = available, fadeOut = _state.value.fadeOut && available)
        if (!available) applyGain(1f)
    }

    fun start(
        durationMs: Long,
        fadeOut: Boolean,
        finishCurrentSong: Boolean = false,
    ) {
        if (durationMs <= 0L) return
        cancel()
        val deadline = elapsedRealtimeMs() + durationMs
        fadeDurationMs = minOf(FADE_DURATION_MS, durationMs)
        val lockMediaButtons = isMediaButtonLockAvailable && lockMediaButtonsOnExpiry()
        _state.value =
            SleepTimerState(
                true,
                durationMs,
                durationMs,
                fadeOut = fadeOut && _state.value.isFadeOutAvailable,
                finishCurrentSong = finishCurrentSong,
                isFadeOutAvailable = _state.value.isFadeOutAvailable,
                lockMediaButtons = lockMediaButtons,
                isMediaButtonLockAvailable = isMediaButtonLockAvailable,
                isMediaButtonsLocked = _state.value.isMediaButtonsLocked,
            )
        timerJob =
            scope.launch {
                while (isActive) {
                    val remainingMs = (deadline - elapsedRealtimeMs()).coerceAtLeast(0L)
                    _state.value = _state.value.copy(remainingMs = remainingMs)
                    if (!finishCurrentSong) updateFade(remainingMs)
                    if (remainingMs == 0L) {
                        if (finishCurrentSong && !player.isLiveStream && player.isAvailable) {
                            armStopAfterCurrentSong(
                                fadeOut = _state.value.fadeOut,
                                stopAtEndOfPlaylist = false,
                                cancelTransition = true,
                                lockMediaButtons = lockMediaButtons,
                            )
                        } else {
                            expireTimer()
                        }
                        break
                    }
                    val subscribers = _state.subscriptionCount.value
                    val untilFade =
                        if (_state.value.fadeOut &&
                            !finishCurrentSong
                        ) {
                            (remainingMs - FADE_DURATION_MS).coerceAtLeast(0L)
                        } else {
                            remainingMs
                        }
                    val waitMs = if (subscribers > 0 || untilFade == 0L) updateIntervalMs.coerceAtMost(remainingMs) else untilFade
                    withTimeoutOrNull(waitMs) { _state.subscriptionCount.first { it != subscribers } }
                }
            }
    }

    fun stopAtEndOfPlaylist(fadeOut: Boolean) {
        cancel()
        if (!player.isAvailable) return
        val lockMediaButtons = isMediaButtonLockAvailable && lockMediaButtonsOnExpiry()
        waitForPlaylistEnd(fadeOut, lockMediaButtons)
        playlistJob =
            scope.launch {
                // Songs added or removed while waiting or on the last song move the end, so arm and disarm as the queue changes.
                var armed: Boolean? = null
                var previousKey: Long? = null
                player.queueState.collect { queue ->
                    val key = queue.entries.getOrNull(queue.currentIndex)?.key
                    val atEnd = queue.isAtPlaylistEnd()
                    if (atEnd != armed) {
                        if (atEnd) {
                            // Promotion to the last song may happen mid-crossfade into it, which must finish.
                            armStopAfterCurrentSong(
                                fadeOut,
                                stopAtEndOfPlaylist = true,
                                cancelTransition = armed == null || key == previousKey,
                                lockMediaButtons = lockMediaButtons,
                            )
                        } else {
                            waitForPlaylistEnd(fadeOut, lockMediaButtons)
                        }
                        armed = atEnd
                    }
                    previousKey = key
                }
            }
    }

    private fun waitForPlaylistEnd(
        fadeOut: Boolean,
        lockMediaButtons: Boolean,
    ) {
        resetTimer()
        _state.value =
            SleepTimerState(
                isActive = true,
                fadeOut = fadeOut && _state.value.isFadeOutAvailable,
                isFadeOutAvailable = _state.value.isFadeOutAvailable,
                stopAtEndOfPlaylist = true,
                lockMediaButtons = lockMediaButtons,
                isMediaButtonLockAvailable = isMediaButtonLockAvailable,
                isMediaButtonsLocked = _state.value.isMediaButtonsLocked,
            )
    }

    fun stopAfterCurrentSong(fadeOut: Boolean) {
        cancel()
        val lockMediaButtons = isMediaButtonLockAvailable && lockMediaButtonsOnExpiry()
        armStopAfterCurrentSong(
            fadeOut,
            stopAtEndOfPlaylist = false,
            cancelTransition = true,
            lockMediaButtons = lockMediaButtons,
        )
    }

    private fun armStopAfterCurrentSong(
        fadeOut: Boolean,
        stopAtEndOfPlaylist: Boolean,
        cancelTransition: Boolean,
        lockMediaButtons: Boolean,
    ) {
        resetTimer()
        // Without a cancel, isStopAfterCurrentSong still blocks preparing the song after this one.
        if (cancelTransition) player.cancelCrossfadeTransition()
        if (!player.isAvailable) {
            clearTimerState(isMediaButtonsLocked = _state.value.isMediaButtonsLocked)
            return
        }
        val remainingMs = currentTrackRemainingMs()
        fadeDurationMs = remainingMs?.coerceIn(1L, FADE_DURATION_MS)
        player.pauseAtEndOfMediaItems = true
        _state.value =
            SleepTimerState(
                true,
                remainingMs,
                remainingMs,
                true,
                fadeOut && _state.value.isFadeOutAvailable,
                isFadeOutAvailable = _state.value.isFadeOutAvailable,
                stopAtEndOfPlaylist = stopAtEndOfPlaylist,
                lockMediaButtons = lockMediaButtons,
                isMediaButtonLockAvailable = isMediaButtonLockAvailable,
                isMediaButtonsLocked = _state.value.isMediaButtonsLocked,
            )
        timerJob =
            scope.launch {
                player.playbackProgress.collect { (position, duration) ->
                    // A pending track can be identified as live only after the deadline.
                    if (!stopAtEndOfPlaylist && player.isLiveStream) {
                        onEndOfMediaItem()
                        return@collect
                    }
                    val remaining = if (duration > 0L) (duration - position).coerceAtLeast(0L) else null
                    _state.value = _state.value.copy(remainingMs = remaining)
                    updateFade(remaining)
                }
            }
    }

    fun cancel() {
        clearTimerState(isMediaButtonsLocked = _state.value.isMediaButtonsLocked)
    }

    private fun expireTimer() {
        val lock = _state.value.lockMediaButtons || _state.value.isMediaButtonsLocked
        if (lock && !_state.value.isMediaButtonsLocked) {
            _state.value = _state.value.copy(isMediaButtonsLocked = true)
            onMediaButtonsLockedChanged(true)
        }
        player.pause()
        clearTimerState(isMediaButtonsLocked = lock)
    }

    private fun clearTimerState(isMediaButtonsLocked: Boolean) {
        val wasLocked = _state.value.isMediaButtonsLocked
        playlistJob?.cancel()
        playlistJob = null
        resetTimer()
        _state.value =
            SleepTimerState(
                isFadeOutAvailable = _state.value.isFadeOutAvailable,
                isMediaButtonLockAvailable = isMediaButtonLockAvailable,
                isMediaButtonsLocked = isMediaButtonsLocked,
            )
        if (wasLocked != isMediaButtonsLocked) {
            onMediaButtonsLockedChanged(isMediaButtonsLocked)
        }
    }

    fun onEndOfMediaItem() {
        if (!isStopAfterCurrentSong) return
        expireTimer()
    }

    fun onDestroy() {
        cancel()
    }

    private fun resetTimer() {
        timerJob?.cancel()
        timerJob = null
        player.pauseAtEndOfMediaItems = false
        appliedGain = 1f
        fadeDurationMs = null
        player.setSleepTimerGain(1f)
    }

    private fun currentTrackRemainingMs(): Long? {
        if (player.durationMs <= 0L) return null
        return (player.durationMs - player.currentPositionMs).coerceAtLeast(0L)
    }

    private fun applyGain(gain: Float) {
        if (appliedGain == gain) return
        appliedGain = gain
        player.setSleepTimerGain(gain)
    }

    private fun updateFade(remainingMs: Long?) {
        if (fadeDurationMs == null && remainingMs != null) fadeDurationMs = remainingMs.coerceIn(1L, FADE_DURATION_MS)
        val fadeDuration = fadeDurationMs ?: FADE_DURATION_MS
        val gain =
            if (_state.value.fadeOut && remainingMs != null && remainingMs <= fadeDuration) {
                remainingMs.toFloat() / fadeDuration
            } else {
                1f
            }
        applyGain(gain)
    }
}
