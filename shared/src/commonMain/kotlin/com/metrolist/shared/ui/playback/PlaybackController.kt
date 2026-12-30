package com.metrolist.shared.ui.playback

import androidx.compose.runtime.staticCompositionLocalOf
import com.metrolist.shared.api.musicvideo.CounterpartPositionMap
import com.metrolist.shared.cast.CastDevice
import com.metrolist.shared.cast.CastState
import com.metrolist.shared.discord.resolveDiscordPlaylistName
import com.metrolist.shared.model.RadioQueueChip
import com.metrolist.shared.model.RepeatMode
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.MusicQueueEntry
import com.metrolist.shared.playback.MusicQueueState
import com.metrolist.shared.playback.PlaybackSeekSource
import com.metrolist.shared.playback.QueueRemoval
import com.metrolist.shared.playback.SleepTimerState
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf

enum class PlaybackError {
    STREAM_UNAVAILABLE,
}

data class PlaybackUiState(
    val currentSong: SongItem? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val queue: List<SongItem> = emptyList(),
    val queueEntries: List<MusicQueueEntry>? = null,
    val backwardDestination: Long? = null,
    val currentQueueIndex: Int = -1,
    val isShuffled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val isLoading: Boolean = false,
    val isReconnecting: Boolean = false,
    val error: PlaybackError? = null,
    val queueTitle: String? = null,
    val isRadioQueue: Boolean = false,
    val queueChips: List<RadioQueueChip> = emptyList(),
    val isQueueLoading: Boolean = false,
    val suggestedTracks: List<SongItem> = emptyList(),
    val sleepTimerState: SleepTimerState = SleepTimerState(),
    val isVideoModeActive: Boolean = false,
    val retimeLyricsOnVideoMode: Boolean = true,
    val isVideoAvailable: Boolean = false,
    val isVideoResolving: Boolean = false,
    val videoPlaybackResource: PlaybackResource? = null,
    val videoPositionMap: CounterpartPositionMap? = null,
    val castState: CastState = CastState(),
    val castDevices: List<CastDevice> = emptyList(),
    val bufferedPositionMs: Long = 0L,
    val isAudioProcessingAvailable: Boolean = true,
    val playbackSpeed: Float = 1f,
    val playbackResource: PlaybackResource? = null,
    val playbackPitch: Float = 1f,
    val isPitchProcessingAvailable: Boolean = true,
    val canExtendQueue: Boolean = false,
) {
    val currentPlaybackResource: PlaybackResource?
        get() = playbackResource?.takeIf { it.videoId == currentSong?.id }

    /** The name Discord shows for this queue. A Listen Together guest's title comes from the host. */
    fun discordPlaylistName(isGuest: Boolean): String? =
        resolveDiscordPlaylistName(
            playlist = (queue.getOrNull(currentQueueIndex) ?: currentSong)?.queuePlaylist,
            albumName = currentSong?.album?.name,
            queueTitle = queueTitle,
            isRadioQueue = isRadioQueue && !isGuest,
        )

    fun canSkipNext(allowSuggestions: Boolean = true): Boolean =
        currentQueueIndex in queue.indices &&
            (
                currentQueueIndex < queue.lastIndex || repeatMode == RepeatMode.ALL || canExtendQueue ||
                    (allowSuggestions && suggestedTracks.isNotEmpty())
            )

    val canSkipPrevious: Boolean
        get() =
            currentQueueIndex in queue.indices &&
                (currentQueueIndex > 0 || positionMs > 3000L || repeatMode == RepeatMode.ALL)
}

/** Read from the local player, since the UI can still be showing the previous track. */
class RecordingPreviewTrack(
    queue: MusicQueueState,
    standaloneSong: SongItem?,
    val position: Long,
) {
    val index = queue.currentIndex
    private val entry = queue.entries.getOrNull(index)
    val songId = (entry?.song ?: standaloneSong)?.id
    val entryKey = entry?.key
}

interface PlaybackController {
    val state: StateFlow<PlaybackUiState>
    val presentationState: Flow<PlaybackUiState> get() = state
    val positionFlow: StateFlow<Long>? get() = null
    val bufferedPositionFlow: StateFlow<Long>? get() = null
    val wrappedSoundtrackAllowed: Flow<Boolean> get() = flowOf(false)

    // Shared and transitioning players keep their timeline. Only this device's normal output is muted.
    val canPauseForRecordingPreview: Boolean
    val recordingPreviewVolume: Float
    val recordingPreviewSharesAudioFocus: Boolean get() = false

    fun recordingPreviewTrack(): RecordingPreviewTrack

    fun setRecordingPreviewMuted(muted: Boolean)

    val playbackVolume: StateFlow<Float>? get() = null

    fun setPlaybackVolume(volume: Float) = Unit

    val playbackCommandGeneration: Long get() = 0L
    val playbackCommands: Flow<Long> get() = flowOf(0L)
    val listState: Flow<PlaybackListState> get() = presentationState.listStates()
    val canSkipNext: Boolean get() = state.value.canSkipNext()
    val canSkipNextFlow: Flow<Boolean>? get() = null
    val canSkipPrevious: Boolean get() = state.value.canSkipPrevious
    val supportsVideoPlayback: Boolean get() = true
    val supportsCasting: Boolean get() = true
    val castingRequiresForeground: Boolean get() = false
    val explicitPlaybackGeneration: Long get() = 0L
    val playbackReplacementGeneration: Long get() = explicitPlaybackGeneration

    fun reserveExplicitPlaybackGeneration(): Long = 0L

    fun reserveQueueAdditionGeneration(): Long = explicitPlaybackGeneration

    fun currentPositionMs(): Long = state.value.positionMs

    /** Reads the queue without waiting for the presentation flows. The indices match those of [removeQueueItems] and [moveQueueItem]. */
    fun currentQueueState(): MusicQueueState =
        state.value.let { state ->
            MusicQueueState(
                state.queueEntries ?: state.queue.mapIndexed { index, song -> MusicQueueEntry(index.toLong(), song) },
                state.currentQueueIndex,
            )
        }

    // An empty queue marks a lone song, which Android follows with its radio.
    fun play(
        song: SongItem,
        queue: List<SongItem> = emptyList(),
        songsOnly: Boolean = false,
    )

    fun playAtGeneration(
        expectedGeneration: Long,
        song: SongItem,
        queue: List<SongItem> = emptyList(),
        songsOnly: Boolean = false,
    ) {
        if (explicitPlaybackGeneration == expectedGeneration) play(song, queue, songsOnly)
    }

    fun playQueue(
        songs: List<SongItem>,
        startIndex: Int = 0,
        queueTitle: String? = null,
    ) {
        val song = songs.getOrNull(startIndex) ?: return
        play(song, songs)
    }

    /** [mixingOrigin] is the playlist whose Mix applies to the queue. Only desktop passes it on; Android screens call PlayerConnection. */
    fun playQueueAtGeneration(
        expectedGeneration: Long,
        songs: List<SongItem>,
        startIndex: Int = 0,
        queueTitle: String? = null,
        mixingOrigin: String? = null,
    ) {
        if (explicitPlaybackGeneration == expectedGeneration) playQueue(songs, startIndex, queueTitle)
    }

    fun shuffleQueue(
        songs: List<SongItem>,
        queueTitle: String? = null,
        songsOnly: Boolean = false,
    )

    fun shuffleQueueAtGeneration(
        expectedGeneration: Long,
        songs: List<SongItem>,
        queueTitle: String? = null,
        songsOnly: Boolean = false,
    ) {
        if (explicitPlaybackGeneration == expectedGeneration) shuffleQueue(songs, queueTitle, songsOnly)
    }

    /**
     * Replaces the queue for an API request while [expectedGeneration] is still current. Playback always starts,
     * whatever the "keep paused" preference says, and shuffle is forced on or off instead of following the current mode.
     */
    fun playQueueAtGeneration(
        expectedGeneration: Long,
        songs: List<SongItem>,
        shuffle: Boolean,
    ) {
        if (shuffle) shuffleQueueAtGeneration(expectedGeneration, songs) else playQueueAtGeneration(expectedGeneration, songs)
    }

    fun togglePlayPause()

    /** Whether playback should be running, which stays true while a track loads, unlike [PlaybackUiState.isPlaying]. */
    val wantsPlayback: Boolean get() = state.value.isPlaying

    /** Pauses only when playback is wanted. Call it on the main thread so the check and the toggle see the same intent. */
    fun pausePlayback() {
        if (wantsPlayback) togglePlayPause()
    }

    /** Starts playback only when it is not wanted. Call it on the main thread so the check and the toggle see the same intent. */
    fun resumePlayback() {
        if (!wantsPlayback) togglePlayPause()
    }

    fun seekTo(positionMs: Long)

    fun seekTo(
        positionMs: Long,
        source: PlaybackSeekSource,
    ) {
        source.record(currentPositionMs(), positionMs, state.value.currentSong?.id)
        seekTo(positionMs)
    }

    val podcastSeekActive: StateFlow<Boolean>? get() = null

    fun skipToNext()

    fun skipToPrevious()

    fun skipToNextTrack() = skipToNext()

    fun skipToPreviousTrack() = skipToPrevious()

    fun setPlaybackSpeed(speed: Float)

    fun setPlaybackPitch(pitch: Float) = Unit

    fun startRadio(song: SongItem)

    fun playNext(songs: List<SongItem>)

    fun playNextAtGeneration(
        expectedGeneration: Long,
        songs: List<SongItem>,
    ) {
        if (playbackReplacementGeneration == expectedGeneration) playNext(songs)
    }

    fun addToQueue(songs: List<SongItem>)

    fun addToQueueAtGeneration(
        expectedGeneration: Long,
        songs: List<SongItem>,
    ) {
        if (playbackReplacementGeneration == expectedGeneration) addToQueue(songs)
    }

    fun playQueueIndex(
        index: Int,
        backward: Boolean,
    ) {
        val snapshot = state.value
        snapshot.queue.getOrNull(index)?.let { play(it, snapshot.queue) }
    }

    fun playSuggestedTrack(song: SongItem) {
        play(song, state.value.queue + song)
    }

    /**
     * Captures the current track and returns an action that stops playback and clears the queue if that track is still current.
     * The action returns false when it did nothing because playback moved on.
     */
    fun prepareDismissal(): (() -> Boolean)? = null

    fun removeQueueItem(index: Int) = Unit

    fun removeQueueItems(indices: Set<Int>): QueueRemoval? = null

    /** Non-null when the controller owns the active Undo batch. */
    fun pendingQueueRemovals(): List<QueueRemoval>? = null

    fun restoreQueueItems(removals: List<QueueRemoval>) = Unit

    fun discardQueueUndo(removals: List<QueueRemoval>) = Unit

    fun moveQueueItem(
        from: Int,
        to: Int,
    ) = Unit

    fun reorderQueue(order: List<Int>): Boolean = false

    fun selectQueueChip(chipId: String) = Unit

    fun toggleShuffle() = Unit

    fun toggleRepeat() = Unit

    fun setRepeatMode(mode: RepeatMode) = Unit

    fun startSleepTimer(
        durationMs: Long,
        fadeOut: Boolean,
        finishCurrentSong: Boolean = false,
    ) = Unit

    fun stopSleepTimerAfterCurrentSong(fadeOut: Boolean) = Unit

    fun stopSleepTimerAtEndOfPlaylist(fadeOut: Boolean) = Unit

    fun cancelSleepTimer() = Unit

    fun toggleVideoMode() = Unit

    fun setVideoMode(wantVideo: Boolean) = Unit

    fun reportVideoPlaybackFailure() = setVideoMode(false)

    val addManualCastDevice: ((String) -> Unit)? get() = null

    fun startCastDiscovery() = Unit

    fun stopCastDiscovery() = Unit

    fun castTo(device: CastDevice) = Unit

    fun disconnectCast() = Unit
}

internal fun preferredPlaybackDurationMs(
    metadataSeconds: Long?,
    nativeDurationMs: Long,
): Long {
    metadataSeconds?.takeIf { it > 0L }?.let { return it * 1_000L }
    val milliseconds = nativeDurationMs.coerceAtLeast(0L)
    val remainder = milliseconds % 1_000L
    return if (remainder == 0L) milliseconds else milliseconds + minOf(1_000L - remainder, Long.MAX_VALUE - milliseconds)
}

internal fun isQualifiedLocalPlay(
    playTimeMs: Long,
    thresholdSeconds: Float,
    historyPaused: Boolean,
): Boolean = !historyPaused && playTimeMs >= (thresholdSeconds.coerceAtLeast(0f) * 1_000f).toLong()

val LocalPlaybackController = staticCompositionLocalOf<PlaybackController> { error("No PlaybackController provided") }
