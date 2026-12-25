package com.metrolist.shared.playback.automix

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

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

/**
 * The incoming song's own position while the title already names it, so the handoff does not move the seek bar.
 * A null result leaves the ordinary progress provider (including any pending seek) in control.
 */
internal fun AutomixArtworkState.displayProgress(position: Long): AutomixProgress? {
    if (isComplete || interaction.progressDismissed || position < startMs || startMs < 0L || handoffMs <= startMs ||
        incomingDurationMs <= 0L
    ) {
        return null
    }
    val elapsed = incomingPositionAt(position)
    return AutomixProgress(elapsed, incomingDurationMs, elapsed.toFloat() / incomingDurationMs)
}
