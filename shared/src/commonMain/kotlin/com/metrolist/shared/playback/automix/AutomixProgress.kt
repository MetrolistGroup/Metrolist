package com.metrolist.shared.playback.automix

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.roundToLong

/** Owned by the armed splice, so a new window or a rotated player cannot undo a gesture. */
class AutomixInteraction {
    var progressDismissed by mutableStateOf(false)
        private set
    var lyricsDismissed by mutableStateOf(false)
        private set

    fun dismissProgress() {
        progressDismissed = true
    }

    fun dismissLyrics() {
        lyricsDismissed = true
    }

    internal fun reset() {
        if (progressDismissed) progressDismissed = false
        if (lyricsDismissed) lyricsDismissed = false
    }
}

internal data class AutomixProgress(
    val positionMs: Long,
    val durationMs: Long,
    val fraction: Float,
)

/** A null result leaves the ordinary progress provider (including any pending seek) in control. */
internal fun AutomixArtworkState.displayProgress(position: Long): AutomixProgress? {
    if (isComplete || interaction.progressDismissed || position < startMs || startMs < 0L ||
        handoffMs <= startMs || outgoingDurationMs <= 0L || incomingDurationMs <= 0L || startMs > outgoingDurationMs
    ) {
        return null
    }
    // Interpolate elapsed and total together. Their ratio is monotone even for very different lengths.
    val t = (position.coerceAtMost(handoffMs) - startMs).toDouble() / (handoffMs - startMs)
    val weight = t * t * (3.0 - 2.0 * t)

    fun blend(
        from: Long,
        to: Long,
    ) = from * (1.0 - weight) + to * weight
    val duration = blend(outgoingDurationMs, incomingDurationMs)
    val elapsed = blend(startMs, nextStartMs.coerceIn(0L, incomingDurationMs))
    // Round only the labels. Rounding both sides of the ratio can move a stationary thumb.
    return AutomixProgress(elapsed.roundToLong(), duration.roundToLong(), (elapsed / duration).toFloat().coerceIn(0f, 1f))
}
