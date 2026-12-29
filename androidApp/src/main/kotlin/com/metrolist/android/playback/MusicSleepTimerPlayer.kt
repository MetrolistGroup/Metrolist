package com.metrolist.android.playback

import com.metrolist.shared.cast.CastState
import com.metrolist.shared.playback.MusicQueueState
import com.metrolist.shared.playback.SleepTimerPlayer
import com.metrolist.shared.playback.isLiveForSleepTimer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest

internal class MusicSleepTimerPlayer(
    private val player: AndroidPlaybackPlayer,
    override val queueState: Flow<MusicQueueState>,
    private val pausePlayback: () -> Unit,
    private val castState: StateFlow<CastState>,
    private val isFollowing: () -> Boolean,
    private val isFadeOutEnabled: () -> Boolean,
    private val cancelCrossfade: () -> Unit,
) : SleepTimerPlayer {
    override val isAvailable: Boolean
        get() = player.currentSong.value != null || castState.value.isConnected || isFollowing()
    override val isLiveStream: Boolean
        get() = !castState.value.isConnected && player.currentSong.value.isLiveForSleepTimer(player.currentPlaybackResource.value)
    override val currentPositionMs: Long
        get() = player.getRealtimePositionMs()
    override val durationMs: Long
        get() = player.duration.value

    @OptIn(ExperimentalCoroutinesApi::class)
    override val playbackProgress =
        combine(
            player.currentPosition,
            player.duration,
            player.isPlaying,
            player.currentPlaybackResource,
            castState.map { it.isConnected }.distinctUntilChanged(),
        ) { _, _, playing, _, _ -> playing }
            .transformLatest { playing ->
                emit(currentPositionMs to durationMs)
                if (playing && isFadeOutEnabled()) {
                    while (true) {
                        delay(500L)
                        emit(currentPositionMs to durationMs)
                    }
                }
            }
    override var pauseAtEndOfMediaItems: Boolean
        get() = false
        set(value) {}

    override fun pause() = pausePlayback()

    override fun cancelCrossfadeTransition() = cancelCrossfade()

    override fun setSleepTimerGain(gain: Float) = player.setSleepTimerGain(gain)
}
