package com.metrolist.shared.ui.playback

import androidx.compose.runtime.snapshotFlow
import com.metrolist.shared.cast.CastDevice
import com.metrolist.shared.cast.CastState
import com.metrolist.shared.model.RadioQueueChip
import com.metrolist.shared.model.RepeatMode
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.MusicQueueEntry
import com.metrolist.shared.playback.MusicQueueState
import com.metrolist.shared.playback.PlaybackSeekSource
import com.metrolist.shared.playback.PlayerSession
import com.metrolist.shared.playback.QUEUE_SOURCE_RECOMMENDED
import com.metrolist.shared.playback.QueueOrigin
import com.metrolist.shared.playback.QueueRemoval
import com.metrolist.shared.playback.SleepTimerState
import com.metrolist.shared.playback.origin
import com.metrolist.shared.settings.MusicVideoQuality
import com.metrolist.shared.ui.sound.MetroEasterEggState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class PlaybackControllerPlayerSession(
    private val controller: PlaybackController,
    private val scope: CoroutineScope,
) : PlayerSession {
    private val fieldUpdates = mutableListOf<(PlaybackUiState) -> Unit>()

    private fun <T> derive(select: (PlaybackUiState) -> T): StateFlow<T> {
        val flow = MutableStateFlow(select(controller.state.value))
        fieldUpdates += { flow.value = select(it) }
        return flow.asStateFlow()
    }

    private var pendingRemovals = emptyList<QueueRemoval>()
    private var controllerOwnsPendingRemovals = false
    private var nextQueueKey = 0L
    private var queuedSongs = emptyList<SongItem>()
    private var queuedEntries = emptyList<MusicQueueEntry>()
    private var backendEntries: List<MusicQueueEntry>? = null
    private var nextSuggestionKey = -1L
    private val suggestionKeys = mutableMapOf<String, Long>()

    private fun PlaybackUiState.queuedEntries(): List<MusicQueueEntry> {
        val previous = backendEntries
        val current = queueEntries
        if (current == previous && queue == queuedSongs) return queuedEntries

        // Device Connect omits occurrence keys. Keep session keys across handoffs in either direction.
        if (previous != null && current != null) {
            val byOccurrence = previous.indices.associate { previous[it].key to queuedEntries[it] }
            queuedEntries =
                current.map { entry ->
                    val retained = byOccurrence[entry.key]?.takeIf { it.song.id == entry.song.id }
                    MusicQueueEntry(retained?.key ?: nextQueueKey++, entry.song)
                }
        } else if (queue != queuedSongs) {
            val previousKeys = queuedEntries.groupBy({ it.song.id }, { it.key }).mapValues { ArrayDeque(it.value) }
            queuedEntries = queue.map { song -> MusicQueueEntry(previousKeys[song.id]?.removeFirstOrNull() ?: nextQueueKey++, song) }
        }
        backendEntries = current
        queuedSongs = queue
        return queuedEntries
    }

    private fun PlaybackUiState.queueEntries(): List<MusicQueueEntry> {
        val queuedIds = queue.mapTo(mutableSetOf()) { it.id } + listOfNotNull(currentSong?.id)
        val suggestions = suggestedTracks.filterNot { it.id in queuedIds }.distinctBy { it.id }
        suggestionKeys.keys.retainAll(suggestions.mapTo(mutableSetOf()) { it.id })
        return queuedEntries() +
            suggestions.map { song ->
                MusicQueueEntry(
                    suggestionKeys.getOrPut(song.id) { nextSuggestionKey-- },
                    song.copy(queueSourceTitle = QUEUE_SOURCE_RECOMMENDED),
                )
            }
    }

    private val sourcePositionFlow = controller.positionFlow
    private val sourceBufferedPositionFlow = controller.bufferedPositionFlow

    override val isConnected: StateFlow<Boolean> = MutableStateFlow(true).asStateFlow()
    override val currentSong = derive { it.currentSong }
    override val isPlaying = derive { it.isPlaying }
    override val isReconnecting = derive { it.isReconnecting }
    override val isPlaybackLoading = derive { it.isLoading }
    override val volume: StateFlow<Float> = controller.playbackVolume ?: MutableStateFlow(1f).asStateFlow()
    override val playbackSpeedFlow = derive { it.playbackSpeed }
    override val currentPosition: StateFlow<Long> = sourcePositionFlow ?: derive { it.positionMs }
    override val bufferedPosition: StateFlow<Long> = sourceBufferedPositionFlow ?: derive { it.bufferedPositionMs }
    override val duration = derive { it.durationMs }
    override val progress: StateFlow<Float> =
        if (sourcePositionFlow != null) {
            combine(currentPosition, duration) { pos, dur ->
                if (dur > 0L) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
            }.stateIn(scope, SharingStarted.WhileSubscribed(), 0f)
        } else {
            derive { if (it.durationMs > 0L) (it.positionMs.toFloat() / it.durationMs).coerceIn(0f, 1f) else 0f }
        }
    override val bufferedProgress: StateFlow<Float> =
        if (sourceBufferedPositionFlow != null || sourcePositionFlow != null) {
            combine(bufferedPosition, duration) { buffered, dur ->
                if (dur > 0L) (buffered.toFloat() / dur).coerceIn(0f, 1f) else 0f
            }.stateIn(scope, SharingStarted.WhileSubscribed(), 0f)
        } else {
            derive {
                if (it.durationMs > 0L) {
                    (it.bufferedPositionMs.toFloat() / it.durationMs).coerceIn(0f, 1f)
                } else {
                    0f
                }
            }
        }
    override val shuffleModeEnabled = derive { it.isShuffled }
    override val repeatMode =
        derive {
            when (it.repeatMode) {
                RepeatMode.OFF -> 0
                RepeatMode.ONE -> 1
                RepeatMode.ALL -> 2
            }
        }
    override val queueSongs = derive { it.queue }
    private var previousQueueState = controller.state.value
    private val mutableQueueState =
        MutableStateFlow(
            MusicQueueState(previousQueueState.queueEntries(), previousQueueState.currentQueueIndex, previousQueueState.queue.size),
        )
    override val queueState = mutableQueueState.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    override val canSkipNext =
        (
            controller.canSkipNextFlow
                ?: controller.presentationState.flatMapLatest { snapshotFlow { controller.canSkipNext } }
        ).stateIn(scope, SharingStarted.Eagerly, controller.canSkipNext)
    override val currentMediaItemIndex = derive { it.currentQueueIndex }
    override val isQueueLoading = derive { it.isQueueLoading }
    override val queueTitle = derive { it.queueTitle }
    override val queueOrigin: StateFlow<QueueOrigin?> =
        combine(queueState, queueTitle, derive { it.isRadioQueue }) { queue, title, isRadio ->
            if (isRadio) null else queue.origin(title)
        }.stateIn(scope, SharingStarted.Eagerly, null)
    override val queueChips: StateFlow<List<RadioQueueChip>> = derive { it.queueChips }
    override val isVideoModeActive = derive { it.isVideoModeActive }
    override val retimeLyricsOnVideoMode: Boolean get() = controller.state.value.retimeLyricsOnVideoMode
    override val isVideoModeResolving = derive { it.isVideoResolving }
    override val isVideoViewerVisible: StateFlow<Boolean> = MutableStateFlow(true).asStateFlow()
    override val currentPlaybackResource = derive { it.currentPlaybackResource }
    override val videoPlaybackResource = derive { it.videoPlaybackResource }
    override val sleepTimerState: StateFlow<SleepTimerState> = derive { it.sleepTimerState }
    override val castDevices: StateFlow<List<CastDevice>> = derive { it.castDevices }
    override val castState: StateFlow<CastState> = derive { it.castState }

    init {
        val stateSource = if (sourcePositionFlow != null) controller.presentationState else controller.state
        scope.launch {
            stateSource.collect { state ->
                fieldUpdates.forEach { it(state) }
                val previous = previousQueueState
                if (previous.queue != state.queue || previous.queueEntries != state.queueEntries ||
                    previous.suggestedTracks != state.suggestedTracks ||
                    previous.currentSong?.id != state.currentSong?.id || previous.currentQueueIndex != state.currentQueueIndex
                ) {
                    val entries = state.queueEntries()
                    val currentKey = entries.getOrNull(state.currentQueueIndex)?.key
                    val oldQueue = mutableQueueState.value
                    if (currentKey != oldQueue.entries.getOrNull(oldQueue.currentIndex)?.key) {
                        val backendKey = state.queueEntries?.getOrNull(state.currentQueueIndex)?.key
                        val backward = backendKey != null && backendKey == state.backwardDestination
                        MetroEasterEggState.markSkip(if (backward) currentKey else null)
                    }
                    mutableQueueState.value = MusicQueueState(entries, state.currentQueueIndex, state.queue.size)
                }
                previousQueueState = state
            }
        }
    }

    override fun currentPositionMs(): Long = controller.currentPositionMs()

    override fun currentQueueEntry(): MusicQueueEntry? = controller.state.value.let { it.queuedEntries().getOrNull(it.currentQueueIndex) }

    override fun togglePlayPause() = controller.togglePlayPause()

    override fun seekTo(position: Long) = controller.seekTo(position)

    override fun seekTo(
        position: Long,
        source: PlaybackSeekSource,
    ) = controller.seekTo(position, source)

    override fun setVolume(volume: Float) = controller.setPlaybackVolume(volume)

    override fun setPlaybackSpeed(speed: Float) = controller.setPlaybackSpeed(speed)

    override val podcastSeekActive get() = controller.podcastSeekActive

    override fun skipToNext() = controller.skipToNext()

    override fun skipToPrevious() = controller.skipToPrevious()

    override fun skipToNextTrack() = controller.skipToNextTrack()

    override fun skipToPreviousTrack() = controller.skipToPreviousTrack()

    override fun skipToQueueEntry(
        entryKey: Long,
        backward: Boolean,
    ) {
        val song = queueSong(entryKey) ?: return
        if (entryKey < 0) {
            controller.playSuggestedTrack(song)
        } else {
            controller.playQueueIndex(
                controller.state.value
                    .queuedEntries()
                    .indexOfFirst { it.key == entryKey },
                backward = backward,
            )
        }
    }

    override fun cycleRepeatMode() = controller.toggleRepeat()

    override fun toggleShuffle() = controller.toggleShuffle()

    override fun startRadio(song: SongItem) = controller.startRadio(song)

    override fun selectQueueChip(chipId: String) = controller.selectQueueChip(chipId)

    override fun addQueueEntry(entryKey: Long) {
        queueSong(entryKey)?.let { controller.addToQueue(listOf(it)) }
    }

    override fun addToQueue(
        song: SongItem,
        playNext: Boolean,
    ) = if (playNext) controller.playNext(listOf(song)) else controller.addToQueue(listOf(song))

    override fun playNextQueueEntry(entryKey: Long) {
        queueSong(entryKey)?.let { controller.playNext(listOf(it)) }
    }

    override fun queueSong(entryKey: Long): SongItem? {
        val state = controller.state.value
        return if (entryKey < 0) {
            state.suggestedTracks.firstOrNull {
                suggestionKeys[it.id] == entryKey && it.id != state.currentSong?.id && state.queue.none { queued -> queued.id == it.id }
            }
        } else {
            state.queuedEntries().firstOrNull { it.key == entryKey }?.song
        }
    }

    override fun queueSongs(entryKeys: Set<Long>): List<SongItem> =
        controller.state.value.let { state ->
            val suggestions = state.suggestedTracks.associateBy { it.id }
            state.queueEntries().filter { it.key in entryKeys }.mapNotNull {
                if (it.key < 0) suggestions[it.song.id] else it.song
            }
        }

    override fun removeQueueEntry(entryKey: Long): QueueRemoval? = removeQueueEntries(setOf(entryKey))

    override fun removeQueueEntries(entryKeys: Set<Long>): QueueRemoval? {
        val indices =
            controller.state.value
                .queuedEntries()
                .withIndex()
                .filter { it.value.key in entryKeys }
                .mapTo(mutableSetOf()) { it.index }
        if (indices.isEmpty()) return null
        return controller.removeQueueItems(indices)?.also {
            val controllerRemovals = controller.pendingQueueRemovals()
            pendingRemovals =
                controllerRemovals ?: if (controllerOwnsPendingRemovals) listOf(it) else pendingRemovals + it
            controllerOwnsPendingRemovals = controllerRemovals != null
        }
    }

    override fun pendingQueueRemovals(): List<QueueRemoval> = pendingRemovals

    override fun discardQueueUndo(removals: List<QueueRemoval>) {
        pendingRemovals = pendingRemovals - removals.toSet()
        controller.discardQueueUndo(removals)
    }

    override fun restoreQueueItems(removals: List<QueueRemoval>) {
        pendingRemovals = pendingRemovals - removals.toSet()
        controller.restoreQueueItems(removals)
    }

    override fun moveQueueEntry(
        fromEntryKey: Long,
        toEntryKey: Long,
        updatedItem: SongItem?,
    ): Boolean {
        val entries = controller.state.value.queuedEntries()
        val from = entries.indexOfFirst { it.key == fromEntryKey }
        val to = entries.indexOfFirst { it.key == toEntryKey }
        if (from < 0 || to < 0 || from == to) return false
        controller.moveQueueItem(from, to)
        return true
    }

    override fun reorderQueueEntries(entryKeys: List<Long>): Boolean {
        val entries = controller.state.value.queuedEntries()
        if (entryKeys.size != entries.size || entryKeys.toSet() != entries.map { it.key }.toSet()) return false
        val indices = entries.withIndex().associate { it.value.key to it.index }
        val order = entryKeys.map(indices::getValue)
        val currentIndex = controller.state.value.currentQueueIndex
        val suggestions =
            controller.state.value
                .queueEntries()
                .filter { it.key < 0 }
        val reordered = entryKeys.map { entries[indices.getValue(it)] }
        val usesGeneratedKeys = controller.state.value.queueEntries == null
        if (usesGeneratedKeys) {
            queuedEntries = reordered
            queuedSongs = reordered.map { it.song }
        }
        if (!controller.reorderQueue(order)) {
            if (usesGeneratedKeys) {
                queuedEntries = entries
                queuedSongs = entries.map { it.song }
            }
            return false
        }
        mutableQueueState.value = MusicQueueState(reordered + suggestions, order.indexOf(currentIndex), reordered.size)
        return true
    }

    override fun onSongDisliked(songId: String) {
        val song = controller.state.value.currentSong
        if (song?.id == songId) skipToNext()
    }

    override fun blockArtist(artistId: String) = Unit

    override fun toggleVideoMode() = controller.toggleVideoMode()

    override fun setVideoMode(wantVideo: Boolean) = controller.setVideoMode(wantVideo)

    override fun changeMusicVideoResolution(quality: MusicVideoQuality) = Unit

    override fun startSleepTimer(
        durationMs: Long,
        fadeOut: Boolean,
        finishCurrentSong: Boolean,
    ) = controller.startSleepTimer(durationMs, fadeOut, finishCurrentSong)

    override fun stopAfterCurrentSong(fadeOut: Boolean) = controller.stopSleepTimerAfterCurrentSong(fadeOut)

    override fun stopAtEndOfPlaylist(fadeOut: Boolean) = controller.stopSleepTimerAtEndOfPlaylist(fadeOut)

    override fun cancelSleepTimer() = controller.cancelSleepTimer()

    override val addManualCastDevice: ((String) -> Unit)? get() = controller.addManualCastDevice

    override fun startCastDiscovery() = controller.startCastDiscovery()

    override fun stopCastDiscovery() = controller.stopCastDiscovery()

    override fun castTo(device: CastDevice) = controller.castTo(device)

    override fun disconnectCast() = controller.disconnectCast()
}
