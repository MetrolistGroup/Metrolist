package com.metrolist.android.playback

import com.metrolist.android.deviceconnect.AndroidDeviceConnect
import com.metrolist.android.listentogether.AndroidListenTogetherManager
import com.metrolist.shared.cast.CastDevice
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.indexOfPlaylistOccurrence
import com.metrolist.shared.playback.PlaybackSeekSource
import com.metrolist.shared.ui.playback.PlaybackController
import com.metrolist.shared.ui.playback.PlaybackUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

class AndroidPlaybackController(
    private val connection: PlayerConnection,
    scope: CoroutineScope,
) : PlaybackController {
    override val playbackVolume = connection.volume
    override val playbackCommandGeneration: Long get() = connection.playbackCommandGeneration
    override val playbackCommands = connection.playbackCommands
    override val explicitPlaybackGeneration: Long get() = connection.explicitPlaybackGeneration

    override fun reserveExplicitPlaybackGeneration(): Long = connection.reserveExplicitPlaybackGeneration()

    override val wrappedSoundtrackAllowed =
        combine(
            connection.castState,
            AndroidListenTogetherManager.playbackRequired,
            AndroidDeviceConnect.manager.remote.state,
        ) { cast, inRoom, remote -> !cast.isConnected && !inRoom && remote.sessionId == null }

    private val baseState =
        combine(
            connection.currentSong,
            connection.isPlaying,
            connection.currentPosition,
            connection.duration,
            connection.queueSongs,
        ) { song, isPlaying, position, duration, queue ->
            PlaybackUiState(song, isPlaying, position, duration, queue)
        }

    private val playbackState =
        combine(
            baseState,
            connection.currentMediaItemIndex,
            connection.sleepTimerState,
            connection.isVideoModeActive,
            connection.isVideoModeResolving,
        ) { state, index, sleepState, videoActive, videoResolving ->
            state.copy(
                currentQueueIndex = index,
                sleepTimerState = sleepState,
                isVideoModeActive = videoActive,
                isVideoResolving = videoResolving,
            )
        }

    override val state: StateFlow<PlaybackUiState> =
        combine(playbackState, connection.castState, connection.castDevices, connection.isPlaybackLoading) {
            state,
            castState,
            castDevices,
            isLoading,
            ->
            state.copy(castState = castState, castDevices = castDevices, isLoading = isLoading)
        }.combine(connection.isReconnecting) { state, reconnecting ->
            state.copy(isReconnecting = reconnecting)
        }.flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.WhileSubscribed(0), PlaybackUiState())

    override fun play(
        song: SongItem,
        queue: List<SongItem>,
        songsOnly: Boolean,
    ) {
        if (queue.isEmpty() && !songsOnly) return connection.playSong(song, "")
        val songs = queue.ifEmpty { listOf(song) }
        val index = songs.indexOfPlaylistOccurrence(song)
        connection.playQueue(songs, index.coerceAtLeast(0), songsOnly = songsOnly)
    }

    override fun shuffleQueue(
        songs: List<SongItem>,
        queueTitle: String?,
        songsOnly: Boolean,
    ) = connection.shuffleQueue(songs, queueTitle, songsOnly = songsOnly)

    override val explicitPlaybackGeneration: Long get() = connection.explicitPlaybackGeneration

    override fun reserveExplicitPlaybackGeneration(): Long = connection.reserveExplicitPlaybackGeneration()

    override fun playQueueAtGeneration(
        expectedGeneration: Long,
        songs: List<SongItem>,
        shuffle: Boolean,
    ) {
        if (explicitPlaybackGeneration != expectedGeneration) return
        if (shuffle) {
            connection.shuffleQueue(songs, startPlaying = true)
        } else {
            connection.playQueue(songs, shuffleModeEnabled = false, startPlaying = true)
        }
    }

    override fun currentPositionMs(): Long = connection.currentPositionMs()

    override fun togglePlayPause() = connection.togglePlayPause()

    override fun pausePlayback() = connection.pausePlayback()

    override fun resumePlayback() = connection.resumePlayback()

    override val wantsPlayback: Boolean get() = connection.wantsPlayback

    override fun seekTo(positionMs: Long) = connection.seekTo(positionMs)

    override fun seekTo(
        positionMs: Long,
        source: PlaybackSeekSource,
    ) = connection.seekTo(positionMs, source)

    override val canSkipNext get() = connection.canSkipNext.value
    override val canSkipNextFlow get() = connection.canSkipNext
    override val podcastSeekActive get() = connection.podcastSeekActive

    override fun skipToNext() = connection.skipToNext()

    override fun skipToPrevious() = connection.skipToPrevious()

    override fun skipToNextTrack() = connection.skipToNextTrack()

    override fun skipToPreviousTrack() = connection.skipToPreviousTrack()

    override fun setPlaybackSpeed(speed: Float) = connection.setPlaybackSpeed(speed)

    override fun setPlaybackPitch(pitch: Float) = connection.setPlaybackPitch(pitch)

    override fun startRadio(song: SongItem) = connection.startRadio(song)

    override fun playNext(songs: List<SongItem>) {
        connection.addToQueue(songs, playNext = true)
    }

    override fun addToQueue(songs: List<SongItem>) {
        connection.addToQueue(songs)
    }

    override fun startSleepTimer(
        durationMs: Long,
        fadeOut: Boolean,
        finishCurrentSong: Boolean,
    ) {
        connection.startSleepTimer(durationMs, fadeOut, finishCurrentSong)
    }

    override fun stopSleepTimerAfterCurrentSong(fadeOut: Boolean) {
        connection.stopAfterCurrentSong(fadeOut)
    }

    override fun stopSleepTimerAtEndOfPlaylist(fadeOut: Boolean) {
        connection.stopAtEndOfPlaylist(fadeOut)
    }

    override fun cancelSleepTimer() {
        connection.cancelSleepTimer()
    }

    override fun toggleVideoMode() {
        connection.toggleVideoMode()
    }

    override fun setVideoMode(wantVideo: Boolean) {
        connection.setVideoMode(wantVideo)
    }

    override fun startCastDiscovery() {
        connection.startCastDiscovery()
    }

    override fun stopCastDiscovery() {
        connection.stopCastDiscovery()
    }

    override fun castTo(device: CastDevice) {
        connection.castTo(device)
    }

    override fun disconnectCast() {
        connection.disconnectCast()
    }
}
