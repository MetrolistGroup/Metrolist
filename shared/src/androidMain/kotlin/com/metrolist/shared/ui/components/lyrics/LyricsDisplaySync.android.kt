/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.components.lyrics

import android.os.Build
import android.view.Choreographer
import android.view.Display
import android.view.View
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import com.metrolist.shared.ui.components.LocalVisualWorkActive
import kotlin.math.roundToLong

@Composable
internal actual fun rememberLyricsPresentationLeadProvider(
    active: Boolean,
    continuous: Boolean,
): LyricsPresentationLeadProvider {
    val view = LocalView.current
    val visibility = LocalVisualWorkActive.current
    val provider = remember(view) { AndroidLyricsPresentationLeadProvider(view) }
    LaunchedEffect(provider, active, continuous, visibility) {
        if (!active) {
            provider.stop()
            return@LaunchedEffect
        }
        try {
            visibility.collect { shown ->
                if (shown) {
                    provider.start(continuous)
                } else {
                    provider.stop()
                }
            }
        } finally {
            provider.stop()
        }
    }
    return if (active) provider else ZeroLyricsPresentationLeadProvider
}

private class AndroidLyricsPresentationLeadProvider(
    private val view: View,
) : LyricsPresentationLeadProvider {
    private var smoothedFrameSpanNs = Long.MIN_VALUE
    private var sampledRefreshPeriodNs = 0L
    private var active = false
    private var continuous = false
    private val vsyncTracker =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Api33VsyncTracker()
        } else {
            null
        }

    fun start(continuous: Boolean) {
        this.active = true
        this.continuous = continuous
        vsyncTracker?.start()
    }

    fun stop() {
        this.active = false
        this.continuous = false
        vsyncTracker?.stop()
    }

    override fun leadMs(frameTimeNanos: Long): Long {
        val display = view.display
        val refreshPeriodNs = refreshPeriodNanos(display)
        val halfRefreshNs = refreshPeriodNs / 2L
        if (smoothedFrameSpanNs > 0L && sampledRefreshPeriodNs != refreshPeriodNs) {
            // The display mode changed, so the cached span is stale; use the fallback until a fresh vsync sample lands.
            smoothedFrameSpanNs = Long.MIN_VALUE
            if (active) vsyncTracker?.start()
        }
        val spanNs =
            if (smoothedFrameSpanNs > 0L) {
                smoothedFrameSpanNs
            } else {
                fallbackPipelineNanos(display, refreshPeriodNs)
            }
        val leadNs =
            if (frameTimeNanos > 0L) {
                // Anchor to this Choreographer frame's presentation time minus now so read-time jitter cancels out.
                val nowNs = System.nanoTime()
                var targetPresentNs = frameTimeNanos + spanNs
                if (targetPresentNs - nowNs < halfRefreshNs) {
                    val missedFrames = ((nowNs + halfRefreshNs - targetPresentNs) / refreshPeriodNs) + 1L
                    targetPresentNs += missedFrames * refreshPeriodNs
                }
                targetPresentNs - nowNs + halfRefreshNs
            } else {
                spanNs + halfRefreshNs
            }
        return (leadNs / 1_000_000L).coerceIn(0L, MAX_DISPLAY_PRESENTATION_LEAD_MS)
    }

    private fun refreshPeriodNanos(display: Display?): Long {
        val rate = display?.refreshRate?.takeIf { it.isFinite() && it >= 1f } ?: DEFAULT_REFRESH_RATE_HZ
        return (1_000_000_000.0 / rate.toDouble()).roundToLong()
    }

    private fun fallbackPipelineNanos(
        display: Display?,
        refreshPeriodNs: Long,
    ): Long {
        if (display == null) return refreshPeriodNs * 2L
        val deadlineNs = display.presentationDeadlineNanos.coerceAtLeast(0L)
        val appOffsetNs = display.appVsyncOffsetNanos.coerceIn(0L, refreshPeriodNs)
        val appFrameNs = (refreshPeriodNs - appOffsetNs).coerceAtLeast(0L)
        return (appFrameNs + deadlineNs).coerceAtLeast(refreshPeriodNs)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private inner class Api33VsyncTracker : Choreographer.VsyncCallback {
        private val choreographer = Choreographer.getInstance()

        fun start() {
            choreographer.removeVsyncCallback(this)
            choreographer.postVsyncCallback(this)
        }

        fun stop() {
            choreographer.removeVsyncCallback(this)
        }

        override fun onVsync(data: Choreographer.FrameData) {
            val frameTimeNs = data.frameTimeNanos
            val expectedPresentNs = data.preferredFrameTimeline.expectedPresentationTimeNanos
            if (expectedPresentNs > frameTimeNs) {
                val spanNs = expectedPresentNs - frameTimeNs
                val refreshPeriodNs = refreshPeriodNanos(view.display)
                smoothedFrameSpanNs =
                    if (smoothedFrameSpanNs == Long.MIN_VALUE || sampledRefreshPeriodNs != refreshPeriodNs) {
                        spanNs
                    } else {
                        smoothedFrameSpanNs + (spanNs - smoothedFrameSpanNs) / FRAME_SPAN_SMOOTHING_DIVISOR
                    }
                sampledRefreshPeriodNs = refreshPeriodNs
            }
            if (active && continuous) {
                choreographer.postVsyncCallback(this)
            }
        }
    }

    companion object {
        private const val DEFAULT_REFRESH_RATE_HZ = 60f
        private const val FRAME_SPAN_SMOOTHING_DIVISOR = 8L
    }
}
