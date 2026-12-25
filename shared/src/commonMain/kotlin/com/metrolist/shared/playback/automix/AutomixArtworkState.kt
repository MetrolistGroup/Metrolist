package com.metrolist.shared.playback.automix

import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.previewThumbnailUrl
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
