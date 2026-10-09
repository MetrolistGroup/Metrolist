package com.metrolist.shared.playback.automix

import com.metrolist.shared.playback.MusicQueueState

const val AUTOMIX_ARTWORK_PREPARE_DURATION_MS = 2_600L
const val AUTOMIX_ARTWORK_SETTLE_DURATION_MS = 1_900L

/**
 * The two artworks and media clock of a rendered, armed Automix splice. The fade boundaries come
 * from that splice, including the lead-in before it starts; ordinary crossfades never emit this.
 */
data class AutomixArtworkState(
    val transitionId: String,
    val outgoingSongId: String,
    val incomingSongId: String,
    val outgoingArtworkUrl: String?,
    val incomingArtworkUrl: String?,
    val positionMs: Long,
    val startMs: Long,
    val endMs: Long,
    val isPlaying: Boolean,
    val playbackSpeed: Float = 1f,
    val isComplete: Boolean = false,
)

/** Publish clock ticks only while they affect artwork, retaining the validated final incoming cover. */
fun visibleAutomixArtwork(state: AutomixArtworkState?): AutomixArtworkState? {
    state ?: return null
    if (state.positionMs < state.startMs - AUTOMIX_ARTWORK_PREPARE_DURATION_MS) return null
    val settledPositionMs = state.endMs + AUTOMIX_ARTWORK_SETTLE_DURATION_MS
    return if (state.positionMs > settledPositionMs) state.copy(positionMs = settledPositionMs) else state
}

/** Keep the acknowledged handoff until the next pair enters its visible preparation. */
fun selectAutomixArtwork(
    armed: AutomixArtworkState?,
    completed: AutomixArtworkState?,
): AutomixArtworkState? =
    if (completed != null &&
        (
            completed.positionMs - completed.endMs < AUTOMIX_ARTWORK_SETTLE_DURATION_MS ||
                armed == null || armed.positionMs < armed.startMs - AUTOMIX_ARTWORK_PREPARE_DURATION_MS
        )
    ) {
        completed
    } else {
        armed ?: completed
    }

/** Keeps an armed splice attached to its queue occurrences, including when a song appears twice. */
class ArmedAutomixArtwork(
    private val playbackInstanceId: Long,
    private val outgoingQueueEntryKey: Long,
    private val incomingQueueEntryKey: Long,
    private val artwork: AutomixArtworkState,
    private val outgoingQueueSongId: String = artwork.outgoingSongId,
    private val incomingQueueSongId: String = artwork.incomingSongId,
) {
    private var valid = true

    fun atPlayback(
        playbackInstanceId: Long,
        queue: MusicQueueState,
        positionMs: Long,
        isPlaying: Boolean,
        playbackSpeed: Float,
    ): AutomixArtworkState? {
        val outgoing = queue.entries.getOrNull(queue.currentIndex)
        val incoming = queue.entries.getOrNull(queue.currentIndex + 1)
        if (!valid || this.playbackInstanceId != playbackInstanceId ||
            outgoing == null || outgoing.key != outgoingQueueEntryKey || outgoing.song.id != outgoingQueueSongId ||
            incoming == null || incoming.key != incomingQueueEntryKey || incoming.song.id != incomingQueueSongId ||
            artwork.endMs <= artwork.startMs
        ) {
            valid = false
            return null
        }
        return artwork.copy(positionMs = positionMs, isPlaying = isPlaying, playbackSpeed = playbackSpeed)
    }
}

/** An acknowledged natural handoff, retained so a UI collector cannot miss the final clock tick. */
class CompletedAutomixArtwork(
    private val playbackInstanceId: Long,
    artwork: AutomixArtworkState,
    private val incomingQueueEntryKey: Long,
    private val incomingPositionMs: Long,
) {
    private val completedArtwork = artwork.copy(positionMs = artwork.endMs, isComplete = true)
    private var valid = true
    private val elapsedBeforeHandoffMs = (artwork.positionMs - artwork.endMs).coerceAtLeast(0L)
    private var elapsedMs = elapsedBeforeHandoffMs

    fun atPlayback(
        playbackInstanceId: Long,
        currentSongId: String?,
        isPlaying: Boolean,
        playbackSpeed: Float,
        queue: MusicQueueState,
        positionMs: Long,
    ): AutomixArtworkState? {
        val current = queue.entries.getOrNull(queue.currentIndex)
        if (!valid || this.playbackInstanceId != playbackInstanceId || currentSongId != completedArtwork.incomingSongId ||
            current == null || current.key != incomingQueueEntryKey || current.song.id != completedArtwork.incomingSongId
        ) {
            valid = false
            return null
        }
        elapsedMs = maxOf(elapsedMs, elapsedBeforeHandoffMs + (positionMs - incomingPositionMs).coerceAtLeast(0L))
        return completedArtwork.copy(
            positionMs = completedArtwork.endMs + elapsedMs,
            isPlaying = isPlaying,
            playbackSpeed = playbackSpeed,
        )
    }
}
