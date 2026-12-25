package com.metrolist.shared.playback.automix

import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.previewThumbnailUrl
import com.metrolist.shared.playback.MusicQueueState
import com.metrolist.shared.playback.mix.Curve

const val AUTOMIX_ARTWORK_PREPARE_DURATION_MS = 2_600L
const val AUTOMIX_ARTWORK_SETTLE_DURATION_MS = 1_900L

/** Retains just the splice's beat mapping and faders, independent of its audio buffers and player. */
class AutomixTimeline(
    val handoffMs: Long,
    val nextStartMs: Long,
    val volumeOut: Curve,
    val volumeIn: Curve,
    val incomingPosition: (Long) -> Long,
)

/**
 * The two artworks and media clock of a rendered, armed Automix splice. The fade boundaries come
 * from that splice, including the lead-in before it starts; ordinary crossfades never emit this.
 */
data class AutomixArtworkState(
    val transitionId: String,
    val mixingOrigin: String,
    val outgoingSongId: String,
    val incomingSong: SongItem,
    val outgoingArtworkUrl: String?,
    val outgoingDurationMs: Long,
    val incomingDurationMs: Long,
    val timeline: AutomixTimeline,
    val positionMs: Long,
    val startMs: Long,
    val endMs: Long,
    val isPlaying: Boolean,
    val playbackSpeed: Float = 1f,
    val isComplete: Boolean = false,
    val interaction: AutomixInteraction = AutomixInteraction(),
    internal val clock: AutomixArtworkClock = AutomixArtworkClock(positionMs),
    internal val settlingArtwork: AutomixArtworkState? = null,
) {
    val incomingSongId get() = incomingSong.id
    val incomingArtworkUrl get() = incomingSong.previewThumbnailUrl
    val handoffMs get() = timeline.handoffMs
    val nextStartMs get() = timeline.nextStartMs
    val incomingPositionMs get() = incomingPositionAt(positionMs)

    fun incomingPositionAt(positionMs: Long): Long {
        val mapped = if (positionMs >= handoffMs) nextStartMs else timeline.incomingPosition(positionMs.coerceAtLeast(startMs))
        return mapped.coerceIn(0L, incomingDurationMs.coerceAtLeast(0L))
    }

    fun outgoingVolumeAt(positionMs: Long): Float = if (positionMs >= handoffMs) 0f else volumeAt(timeline.volumeOut, positionMs)

    fun incomingVolumeAt(positionMs: Long): Float = if (positionMs >= handoffMs) 1f else volumeAt(timeline.volumeIn, positionMs)

    private fun volumeAt(
        curve: Curve,
        positionMs: Long,
    ): Float {
        val fraction = (positionMs - startMs).toDouble() / (endMs - startMs).coerceAtLeast(1L)
        return curve.at(fraction).toFloat().coerceIn(0f, 1f)
    }
}

/** Publish clock ticks only while they affect artwork, retaining the validated final incoming cover. */
fun visibleAutomixArtwork(state: AutomixArtworkState?): AutomixArtworkState? {
    val visible = state?.settlingArtwork ?: state ?: return null
    if (visible.positionMs < visible.startMs - AUTOMIX_ARTWORK_PREPARE_DURATION_MS) return null
    val settledPositionMs = visible.endMs + AUTOMIX_ARTWORK_SETTLE_DURATION_MS
    return if (visible.positionMs > settledPositionMs) visible.copy(positionMs = settledPositionMs) else visible
}

/** Publish the new pair immediately for preloading while the previous cover finishes settling. */
fun selectAutomixArtwork(
    armed: AutomixArtworkState?,
    completed: AutomixArtworkState?,
): AutomixArtworkState? =
    if (armed != null && completed != null && armed.positionMs < armed.startMs &&
        completed.positionMs - maxOf(completed.handoffMs, completed.endMs) < AUTOMIX_ARTWORK_SETTLE_DURATION_MS
    ) {
        armed.copy(settlingArtwork = completed)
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
    private var previousPositionMs = artwork.positionMs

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
        if (positionMs < artwork.startMs && previousPositionMs >= artwork.startMs) artwork.interaction.reset()
        previousPositionMs = positionMs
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
    private val elapsedBeforeHandoffMs = (maxOf(artwork.handoffMs, artwork.positionMs) - artwork.endMs).coerceAtLeast(0L)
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
