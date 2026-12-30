package com.metrolist.android.playback

import androidx.media3.common.Player
import com.metrolist.android.deviceconnect.AndroidDeviceConnect
import com.metrolist.android.listentogether.AndroidListenTogetherManager
import com.metrolist.shared.cast.CastConnectionStatus
import com.metrolist.shared.cast.CastDevice
import com.metrolist.shared.model.RepeatMode
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.indexOfPlaylistOccurrence
import com.metrolist.shared.playback.MusicQueueState
import com.metrolist.shared.playback.PlaybackSeekSource
import com.metrolist.shared.playback.QueueRemoval
import com.metrolist.shared.ui.playback.PlaybackController
import com.metrolist.shared.ui.playback.PlaybackUiState
import com.metrolist.shared.ui.playback.RecordingPreviewTrack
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

    override val canPauseForRecordingPreview: Boolean
        get() {
            val remote = AndroidDeviceConnect.manager.remote
            val timer = connection.sleepTimerState.value
            return connection.isConnected.value && connection.castState.value.status == CastConnectionStatus.DISCONNECTED &&
                !remote.hasActiveOrPendingSession && !remote.willStartRemotePlayback &&
                !AndroidListenTogetherManager.playbackRequired.value &&
                !timer.isActive && !timer.stopAfterCurrentSong && !connection.isReconnecting.value &&
                !connection.crossfadeTransitionPending && !connection.isPlaybackLoading.value && !connection.isVideoModeResolving.value
        }

    override val recordingPreviewVolume: Float get() = connection.recordingPreviewVolume
    override val recordingPreviewSharesAudioFocus: Boolean
        get() = connection.wantsPlayback && !connection.castState.value.isConnected && !AndroidDeviceConnect.manager.remote.isFollowing

    override fun recordingPreviewTrack() = RecordingPreviewTrack(currentQueueState(), connection.liveCurrentSong, currentPositionMs())

    override fun setRecordingPreviewMuted(muted: Boolean) = connection.setRecordingPreviewMuted(muted)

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
        }.combine(
            combine(connection.shuffleModeEnabled, connection.repeatMode, connection.playbackSpeedFlow, ::Triple),
        ) { state, (shuffled, repeatMode, speed) ->
            state.copy(isShuffled = shuffled, repeatMode = sharedRepeatMode(repeatMode), playbackSpeed = speed)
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

    override fun playQueueAtGeneration(
        expectedGeneration: Long,
        songs: List<SongItem>,
        shuffle: Boolean,
    ) = connection.playQueueAtGeneration(expectedGeneration, songs, shuffle)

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

    override fun currentQueueState(): MusicQueueState = connection.liveQueueState

    override fun playQueueIndex(
        index: Int,
        backward: Boolean,
    ) {
        currentQueueState().entries.getOrNull(index)?.let { connection.skipToQueueEntry(it.key, backward) }
    }

    override fun removeQueueItems(indices: Set<Int>): QueueRemoval? = connection.removeQueueItems(indices)

    override fun moveQueueItem(
        from: Int,
        to: Int,
    ) = connection.moveQueueItem(from, to)

    override fun setPlaybackVolume(volume: Float) = connection.setVolume(volume)

    override fun toggleShuffle() = connection.toggleShuffle()

    override fun toggleRepeat() = connection.cycleRepeatMode()

    override fun setRepeatMode(mode: RepeatMode) = connection.setRepeatMode(playerRepeatMode(mode))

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

private fun playerRepeatMode(mode: RepeatMode): Int =
    when (mode) {
        RepeatMode.OFF -> Player.REPEAT_MODE_OFF
        RepeatMode.ONE -> Player.REPEAT_MODE_ONE
        RepeatMode.ALL -> Player.REPEAT_MODE_ALL
    }

private fun sharedRepeatMode(mode: Int): RepeatMode = RepeatMode.entries.first { playerRepeatMode(it) == mode }
