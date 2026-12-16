package com.metrolist.android.ui.tv

import android.os.SystemClock
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.viewmodels.PlayerViewModel

/**
 * D-pad and media-key seeking. A press moves by the seek duration from Settings. While a key is
 * held, every [REPEAT_STRIDE]th repeat moves by [LONG_PRESS_MULTIPLIER] times that amount.
 *
 * Playback reports the new position a moment after a seek, so rapid presses add to the last target
 * until [PENDING_WINDOW_MS] pass.
 */
internal class TvSeeker(
    private val viewModel: PlayerViewModel,
) {
    private var pending: Long? = null
    private var pendingUntil = 0L

    /** The last seek target while it can still be ahead of the reported position. */
    fun pendingPosition(): Long? = pending?.takeIf { SystemClock.uptimeMillis() < pendingUntil }

    /** Seeks by one step in [direction] (-1 or 1) and returns the target, or null when this repeat does nothing. */
    fun seek(
        direction: Int,
        repeatCount: Int,
    ): Long? {
        val step = stepMs(repeatCount) ?: return null
        val duration = viewModel.uiState.value.duration
        if (duration <= 0L) return null
        val base = pendingPosition() ?: viewModel.currentPositionMs()
        val target = (base + direction * step).coerceIn(0L, duration)
        pending = target
        pendingUntil = SystemClock.uptimeMillis() + PENDING_WINDOW_MS
        viewModel.seekToPosition(target)
        return target
    }

    private fun stepMs(repeatCount: Int): Long? {
        val shortStep = Settings.shared.seekDurationSeconds * MS_PER_SECOND
        return when {
            repeatCount == 0 -> shortStep
            repeatCount % REPEAT_STRIDE == 0 -> shortStep * LONG_PRESS_MULTIPLIER
            else -> null
        }
    }

    private companion object {
        const val MS_PER_SECOND = 1_000L
        const val REPEAT_STRIDE = 5
        const val LONG_PRESS_MULTIPLIER = 3
        const val PENDING_WINDOW_MS = 800L
    }
}
