package com.metrolist.shared.playback.automix

import com.metrolist.shared.playback.MusicQueueState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Keeps a rendered splice's artwork tied to the exact playback and queue occurrences it belongs to. The queue may hold a
 * different song id than playback when playback swapped in an audio counterpart, so both are tracked.
 */
class AutomixArtworkTracker {
    private var armed: ArmedAutomixArtwork? = null
    private var armedArtwork: AutomixArtworkState? = null
    private var incomingQueueEntryKey: Long? = null
    private var incomingQueueSongId: String? = null
    private var completed: CompletedAutomixArtwork? = null
    private val _state = MutableStateFlow<AutomixArtworkState?>(null)
    val state = _state.asStateFlow()

    @Synchronized
    fun arm(
        artwork: AutomixArtworkState,
        playbackInstanceId: Long,
        queue: MusicQueueState,
        outgoingQueueSongId: String = artwork.outgoingSongId,
        incomingQueueSongId: String = artwork.incomingSongId,
    ) {
        val outgoing = queue.entries.getOrNull(queue.currentIndex) ?: return
        val incoming = queue.entries.getOrNull(queue.currentIndex + 1) ?: return
        if (outgoing.song.id != outgoingQueueSongId || incoming.song.id != incomingQueueSongId) return
        armed = ArmedAutomixArtwork(playbackInstanceId, outgoing.key, incoming.key, artwork, outgoingQueueSongId, incomingQueueSongId)
        armedArtwork = artwork
        incomingQueueEntryKey = incoming.key
        this.incomingQueueSongId = incomingQueueSongId
        update(playbackInstanceId, artwork.outgoingSongId, queue, artwork.positionMs, artwork.isPlaying, artwork.playbackSpeed)
    }

    /** A real EOF handoff can occur between position samples, so publish completion explicitly, without a null in between. */
    @Synchronized
    fun complete(
        playbackInstanceId: Long,
        queue: MusicQueueState,
        positionMs: Long,
        isPlaying: Boolean,
        playbackSpeed: Float,
    ) {
        val artwork = armedArtwork ?: return clear()
        val incoming = queue.entries.getOrNull(queue.currentIndex)
        // The swap may promote the incoming entry to its audio counterpart, which keeps the entry's key.
        if (incoming == null || incoming.key != incomingQueueEntryKey ||
            (incoming.song.id != incomingQueueSongId && incoming.song.id != artwork.incomingSongId)
        ) {
            clear()
            return
        }
        forgetArmed()
        completed = CompletedAutomixArtwork(playbackInstanceId, artwork, incoming.key, positionMs)
        _state.value =
            completed?.atPlayback(
                playbackInstanceId = playbackInstanceId,
                currentSongId = artwork.incomingSongId,
                isPlaying = isPlaying,
                playbackSpeed = playbackSpeed,
                queue = queue,
                positionMs = positionMs,
            )
    }

    @Synchronized
    fun update(
        playbackInstanceId: Long,
        currentSongId: String?,
        queue: MusicQueueState,
        positionMs: Long,
        isPlaying: Boolean,
        playbackSpeed: Float,
    ) {
        armedArtwork =
            armed
                ?.atPlayback(playbackInstanceId, queue, positionMs, isPlaying, playbackSpeed)
                ?.takeIf { it.outgoingSongId == currentSongId }
        if (armedArtwork == null) forgetArmed()
        val completedArtwork = completed?.atPlayback(playbackInstanceId, currentSongId, isPlaying, playbackSpeed, queue, positionMs)
        val selected = selectAutomixArtwork(armedArtwork, completedArtwork)
        if (selected?.isComplete != true && selected?.settlingArtwork == null) completed = null
        _state.value = selected
    }

    /** Drops the armed splice's artwork, keeping a finished handoff's until it settles. */
    @Synchronized
    fun disarm() {
        forgetArmed()
        // A paused player may never deliver another tick after an edit or failed preload.
        val current = _state.value ?: return
        if (!current.isComplete) _state.value = current.settlingArtwork
    }

    private fun forgetArmed() {
        armed = null
        armedArtwork = null
        incomingQueueEntryKey = null
        incomingQueueSongId = null
    }

    @Synchronized
    fun clear() {
        forgetArmed()
        completed = null
        _state.value = null
    }
}
