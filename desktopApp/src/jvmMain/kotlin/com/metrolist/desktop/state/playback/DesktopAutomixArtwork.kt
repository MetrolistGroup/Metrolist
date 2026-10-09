package com.metrolist.desktop.state.playback

import com.metrolist.shared.playback.MusicQueueState
import com.metrolist.shared.playback.automix.ArmedAutomixArtwork
import com.metrolist.shared.playback.automix.AutomixArtworkState
import com.metrolist.shared.playback.automix.CompletedAutomixArtwork
import com.metrolist.shared.playback.automix.selectAutomixArtwork
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Keeps a rendered splice's artwork tied to the exact playback and queue occurrences it belongs to. */
internal class DesktopAutomixArtwork {
    private var armed: ArmedAutomixArtwork? = null
    private var armedArtwork: AutomixArtworkState? = null
    private var incomingQueueEntryKey: Long? = null
    private var completed: CompletedAutomixArtwork? = null
    private val _state = MutableStateFlow<AutomixArtworkState?>(null)
    val state = _state.asStateFlow()

    @Synchronized
    fun arm(
        artwork: AutomixArtworkState,
        playbackInstanceId: Long,
        queue: MusicQueueState,
    ) {
        val outgoing = queue.entries.getOrNull(queue.currentIndex) ?: return
        val incoming = queue.entries.getOrNull(queue.currentIndex + 1) ?: return
        if (outgoing.song.id != artwork.outgoingSongId || incoming.song.id != artwork.incomingSongId) return
        armed = ArmedAutomixArtwork(playbackInstanceId, outgoing.key, incoming.key, artwork)
        armedArtwork = artwork
        incomingQueueEntryKey = incoming.key
        update(playbackInstanceId, artwork.outgoingSongId, queue, artwork.positionMs, artwork.isPlaying, artwork.playbackSpeed)
    }

    /** A real EOF handoff can occur between position samples, so publish completion explicitly. */
    @Synchronized
    fun complete(
        playbackInstanceId: Long,
        queue: MusicQueueState,
        positionMs: Long,
        isPlaying: Boolean,
        playbackSpeed: Float,
    ) {
        val artwork = armedArtwork ?: return
        val incoming = queue.entries.getOrNull(queue.currentIndex)
        if (incoming == null || incoming.key != incomingQueueEntryKey || incoming.song.id != artwork.incomingSongId) {
            clear()
            return
        }
        armed = null
        armedArtwork = null
        incomingQueueEntryKey = null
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
        if (armedArtwork == null) {
            armed = null
            incomingQueueEntryKey = null
        }
        val completedArtwork = completed?.atPlayback(playbackInstanceId, currentSongId, isPlaying, playbackSpeed, queue, positionMs)
        if (completedArtwork == null) completed = null
        _state.value = selectAutomixArtwork(armedArtwork, completedArtwork)
    }

    @Synchronized
    fun clear() {
        armed = null
        armedArtwork = null
        incomingQueueEntryKey = null
        completed = null
        _state.value = null
    }
}
