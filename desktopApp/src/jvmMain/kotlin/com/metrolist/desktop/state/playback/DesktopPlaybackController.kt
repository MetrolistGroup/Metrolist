package com.metrolist.desktop.state.playback

import androidx.compose.runtime.snapshotFlow
import com.metrolist.desktop.deviceconnect.DesktopDeviceConnect
import com.metrolist.desktop.state.app.UiState
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.shared.cast.CastConnectionStatus
import com.metrolist.shared.cast.CastDevice
import com.metrolist.shared.model.RepeatMode
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.model.playlistOccurrenceIdentity
import com.metrolist.shared.playback.MusicQueueState
import com.metrolist.shared.playback.QueueRemoval
import com.metrolist.shared.playback.SleepTimerState
import com.metrolist.shared.playback.randomShuffleStartIndex
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.playback.PlaybackController
import com.metrolist.shared.ui.playback.PlaybackListState
import com.metrolist.shared.ui.playback.PlaybackUiState
import com.metrolist.shared.ui.playback.RecordingPreviewTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn

class DesktopPlaybackController(
    scope: CoroutineScope,
) : PlaybackController {
    override val playbackVolume = PlayerState.volumeState
    override val playbackCommandGeneration: Long get() = PlayerState.explicitPlaybackGeneration
    override val playbackCommands = PlayerState.playbackCommands
    private val wrappedSharedPlayback =
        ListenTogetherState.listenTogetherManager.let { manager ->
            combine(manager.isInRoom, manager.roomRequestPending, manager.persistedRoomSession) { active, pending, persisted ->
                active || pending || persisted
            }
        }
    override val wrappedSoundtrackAllowed =
        combine(
            PlayerState.castManager.state,
            wrappedSharedPlayback,
            DesktopDeviceConnect.manager.remote.state,
            snapshotFlow { PlayerState.sleepTimerEnabled || PlayerState.sleepTimerStopAfterCurrentSong },
        ) { cast, shared, remote, timer -> !cast.isConnected && !shared && remote.sessionId == null && !timer }

    // Audio playback can prepare a video in the background even when the viewer is closed.
    private val foregroundVideoLoading: Boolean
        get() = PlayerState.isVideoResolving && (UiState.showVideoViewer || UiState.showVideoFullscreen || PlayerState.isVideoActive)

    override val canPauseForRecordingPreview: Boolean
        get() {
            val remote = DesktopDeviceConnect.manager.remote
            return PlayerState.castManager.state.value.status == CastConnectionStatus.DISCONNECTED &&
                !remote.hasActiveOrPendingSession && !remote.willStartRemotePlayback &&
                !ListenTogetherState.listenTogetherManager.hasActiveOrPendingRoom &&
                !PlayerState.sleepTimerEnabled && !PlayerState.sleepTimerStopAfterCurrentSong &&
                !PlayerState.isCrossfading && PlayerState.player.fadingOutSongId.value == null &&
                !PlayerState.isReconnecting && !PlayerState.isPlaybackLoading && !foregroundVideoLoading
        }

    override val recordingPreviewVolume: Float get() = Settings.shared.volume

    override fun recordingPreviewTrack() =
        RecordingPreviewTrack(currentQueueState(), PlayerState.player.currentSong.value, currentPositionMs())

    override fun setRecordingPreviewMuted(muted: Boolean) = PlayerState.setRecordingPreviewMuted(muted)

    override val listState =
        combine(PlayerState.player.currentSong, PlayerState.player.isPlaying) { song, playing ->
            PlaybackListState(
                song?.id,
                playing,
                originalQueueItemId = song?.originalQueueItemId,
                currentSongOccurrenceKey = song?.playlistOccurrenceIdentity(),
            )
        }.distinctUntilChanged()

    private val baseState =
        combine(
            PlayerState.player.currentSong,
            PlayerState.player.isPlaying,
            PlayerState.player.duration,
            PlayerState.queue.items,
        ) { song, isPlaying, duration, queue ->
            PlaybackUiState(currentSong = song, isPlaying = isPlaying, durationMs = duration, queue = queue)
        }

    val position: StateFlow<Long> = PlayerState.player.currentPosition
    override val positionFlow: StateFlow<Long> = position

    override val presentationState: StateFlow<PlaybackUiState> =
        combine(
            baseState,
            PlayerState.queue.currentIndex,
            PlayerState.castManager.state,
            PlayerState.castManager.devices,
            snapshotFlow { Triple(UiState.showVideoViewer, PlayerState.isVideoAvailable, PlayerState.isVideoResolving) },
        ) { state, index, castState, castDevices, videoState ->
            state.copy(
                currentQueueIndex = index,
                castState = castState,
                castDevices = castDevices,
                isVideoModeActive = videoState.first,
                isVideoAvailable = videoState.second,
                isVideoResolving = videoState.third,
            )
        }.combine(snapshotFlow { PlayerState.isPlaybackLoading }) { state, isLoading ->
            state.copy(isLoading = isLoading)
        }.combine(snapshotFlow { PlayerState.isReconnecting }) { state, reconnecting ->
            state.copy(isReconnecting = reconnecting)
        }.combine(snapshotFlow { Triple(PlayerState.shuffleEnabled, PlayerState.repeatMode, Settings.shared.playbackSpeed) }) {
            state,
            (shuffled, repeatMode, speed),
            ->
            state.copy(isShuffled = shuffled, repeatMode = repeatMode, playbackSpeed = speed)
        }.combine(snapshotFlow { sleepTimerState() }) { state, sleepTimer ->
            state.copy(sleepTimerState = sleepTimer)
        }.stateIn(scope, SharingStarted.Eagerly, PlaybackUiState())

    // Keep synchronous snapshots current without copying the full state on unobserved position samples.
    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    override val state: StateFlow<PlaybackUiState> =
        object : StateFlow<PlaybackUiState> {
            override val value: PlaybackUiState
                get() = presentationState.value.withSamples(position.value, PlayerState.currentSleepTimerTimeLeftMs)

            override val replayCache: List<PlaybackUiState>
                get() = listOf(value)

            override suspend fun collect(collector: FlowCollector<PlaybackUiState>): Nothing {
                combine(presentationState, position, PlayerState.sleepTimerTimeLeftMs) { state, position, sleepTimerLeft ->
                    state.withSamples(position, sleepTimerLeft)
                }.distinctUntilChanged().collect(collector)
                awaitCancellation()
            }
        }

    private fun sleepTimerState() =
        SleepTimerState(
            isActive = PlayerState.sleepTimerEnabled,
            stopAfterCurrentSong = PlayerState.sleepTimerStopAfterCurrentSong,
            fadeOut = PlayerState.sleepTimerFadeOut,
            finishCurrentSong = PlayerState.sleepTimerFinishCurrentSong,
            stopAtEndOfPlaylist = PlayerState.sleepTimerStopAtEndOfPlaylist,
        )

    private fun PlaybackUiState.withSamples(
        positionMs: Long,
        sleepTimerLeftMs: Long,
    ) = copy(
        positionMs = positionMs,
        sleepTimerState =
            if (sleepTimerState.isActive && sleepTimerLeftMs > 0L) {
                sleepTimerState.copy(remainingMs = sleepTimerLeftMs)
            } else {
                sleepTimerState
            },
    )

    override val explicitPlaybackGeneration: Long
        get() = PlayerState.explicitPlaybackGeneration

    override val playbackReplacementGeneration: Long
        get() = PlayerState.playbackReplacementGeneration

    override fun reserveExplicitPlaybackGeneration(): Long = PlayerState.reserveExplicitPlaybackGeneration()

    override fun reserveQueueAdditionGeneration(): Long = PlayerState.reserveQueueAdditionGeneration()

    override fun play(
        song: SongItem,
        queue: List<SongItem>,
        songsOnly: Boolean,
    ) {
        if (startsLoneRadio(song, queue, songsOnly)) return PlayerState.playSongRadio(song)
        PlayerState.playTrack(song, queue.ifEmpty { listOf(song) }, songsOnly = songsOnly)
    }

    // A lone song starts its radio like Start radio; podcast episodes and local files have none.
    private fun startsLoneRadio(
        song: SongItem,
        queue: List<SongItem>,
        songsOnly: Boolean,
    ): Boolean = queue.isEmpty() && !songsOnly && !song.isPodcast && !song.isLocal && !song.id.startsWith("local_")

    override fun playAtGeneration(
        expectedGeneration: Long,
        song: SongItem,
        queue: List<SongItem>,
        songsOnly: Boolean,
    ) {
        if (explicitPlaybackGeneration != expectedGeneration) return
        if (startsLoneRadio(song, queue, songsOnly)) return PlayerState.playSongRadio(song)
        val replacementGeneration = playbackReplacementGeneration
        PlayerState.playTrack(
            song,
            queue.ifEmpty { listOf(song) },
            songsOnly = songsOnly,
            advanceGeneration = false,
            expectedReplacementGeneration = replacementGeneration,
        )
    }

    override fun playQueueAtGeneration(
        expectedGeneration: Long,
        songs: List<SongItem>,
        startIndex: Int,
        queueTitle: String?,
        mixingOrigin: String?,
    ) {
        if (explicitPlaybackGeneration != expectedGeneration) return
        val song = songs.getOrNull(startIndex) ?: return
        PlayerState.playTrack(
            song,
            songs,
            advanceGeneration = false,
            expectedReplacementGeneration = playbackReplacementGeneration,
            mixingOrigin = mixingOrigin,
        )
    }

    override fun shuffleQueue(
        songs: List<SongItem>,
        queueTitle: String?,
        songsOnly: Boolean,
    ) = PlayerState.shuffleQueue(songs, songsOnly)

    override fun shuffleQueueAtGeneration(
        expectedGeneration: Long,
        songs: List<SongItem>,
        queueTitle: String?,
        songsOnly: Boolean,
    ) {
        if (explicitPlaybackGeneration != expectedGeneration) return
        val replacementGeneration = playbackReplacementGeneration
        PlayerState.shuffleQueue(
            songs,
            songsOnly,
            advanceGeneration = false,
            expectedReplacementGeneration = replacementGeneration,
        )
    }

    override fun playQueueAtGeneration(
        expectedGeneration: Long,
        songs: List<SongItem>,
        shuffle: Boolean,
    ) {
        if (explicitPlaybackGeneration != expectedGeneration) return
        if (songs.isEmpty()) return
        val startIndex = songs.randomShuffleStartIndex(PlayerState.currentTrack?.id).takeIf { shuffle } ?: 0
        PlayerState.playTrack(
            songs[startIndex],
            songs,
            shuffleModeEnabled = shuffle,
            startIndex = startIndex,
            startPlayingOverride = true,
            advanceGeneration = false,
            expectedReplacementGeneration = playbackReplacementGeneration,
        )
    }

    override fun currentPositionMs(): Long = PlayerState.currentMediaPositionMs()

    override fun togglePlayPause() = PlayerState.togglePlay()

    override fun pausePlayback() = PlayerState.pause()

    override fun resumePlayback() = PlayerState.play()

    override val wantsPlayback: Boolean get() = PlayerState.wantsPlayback

    override fun seekTo(positionMs: Long) = PlayerState.seekToPosition(positionMs)

    override fun skipToNext() {
        PlayerState.skipNext()
    }

    override fun skipToPrevious() = PlayerState.skipPrevious()

    override fun playQueueIndex(
        index: Int,
        backward: Boolean,
    ) {
        val entry =
            PlayerState.queue.state.value.entries
                .getOrNull(index) ?: return
        if (entry.song != state.value.queue.getOrNull(index)) return
        PlayerState.playQueueOccurrence(entry.key, requireActiveSession = backward)
    }

    override fun currentQueueState(): MusicQueueState = PlayerState.queue.state.value

    override fun removeQueueItems(indices: Set<Int>): QueueRemoval? = PlayerState.removeQueueItems(indices)

    override fun moveQueueItem(
        from: Int,
        to: Int,
    ) = PlayerState.moveQueueItem(from, to)

    override fun setPlaybackVolume(volume: Float) = PlayerState.setVolumeLevel(volume)

    override fun toggleShuffle() = PlayerState.toggleShuffle()

    override fun toggleRepeat() = PlayerState.cycleRepeatMode()

    override fun setRepeatMode(mode: RepeatMode) = PlayerState.selectRepeatMode(mode)

    override fun startSleepTimer(
        durationMs: Long,
        fadeOut: Boolean,
        finishCurrentSong: Boolean,
    ) = PlayerState.startSleepTimer(durationMs, stopAfterCurrentSong = false, fadeOut = fadeOut, finishCurrentSong = finishCurrentSong)

    override fun stopSleepTimerAfterCurrentSong(fadeOut: Boolean) =
        PlayerState.startSleepTimer(0L, stopAfterCurrentSong = true, fadeOut = fadeOut)

    override fun stopSleepTimerAtEndOfPlaylist(fadeOut: Boolean) = PlayerState.stopSleepTimerAtEndOfPlaylist(fadeOut)

    override fun cancelSleepTimer() = PlayerState.clearSleepTimer()

    override fun setPlaybackSpeed(speed: Float) = PlayerState.setPlaybackSpeed(speed)

    override fun setPlaybackPitch(pitch: Float) = PlayerState.setPlaybackPitch(pitch)

    override fun startRadio(song: SongItem) = PlayerState.startRadio(song)

    override fun playNext(songs: List<SongItem>) = PlayerState.playNext(songs)

    override fun playNextAtGeneration(
        expectedGeneration: Long,
        songs: List<SongItem>,
    ) {
        if (playbackReplacementGeneration != expectedGeneration) return
        PlayerState.playNext(songs, advanceGeneration = false, expectedReplacementGeneration = expectedGeneration)
    }

    override fun addToQueue(songs: List<SongItem>) = PlayerState.addToQueue(songs)

    override fun addToQueueAtGeneration(
        expectedGeneration: Long,
        songs: List<SongItem>,
    ) {
        if (playbackReplacementGeneration != expectedGeneration) return
        PlayerState.addToQueue(songs, advanceGeneration = false, expectedReplacementGeneration = expectedGeneration)
    }

    override fun reorderQueue(order: List<Int>) = PlayerState.reorderQueue(order)

    override fun toggleVideoMode() = PlayerState.requestVideoMode()

    override fun setVideoMode(wantVideo: Boolean) {
        if (wantVideo) {
            if (!UiState.showVideoViewer) {
                PlayerState.requestVideoMode()
            }
        } else {
            PlayerState.closeVideoViewer()
        }
    }

    override fun startCastDiscovery() = PlayerState.startCastDiscovery()

    override fun stopCastDiscovery() = PlayerState.stopCastDiscovery()

    override fun castTo(device: CastDevice) = PlayerState.castTo(device)

    override fun disconnectCast() = PlayerState.disconnectCast()
}
