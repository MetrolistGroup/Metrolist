/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.components.lyrics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import platform.UIKit.UIScreen
import kotlin.math.roundToLong

@Composable
internal actual fun rememberLyricsPresentationLeadProvider(
    active: Boolean,
    continuous: Boolean,
): LyricsPresentationLeadProvider =
    remember(active) {
        if (!active) {
            ZeroLyricsPresentationLeadProvider
        } else {
            IosLyricsPresentationLeadProvider
        }
    }

private object IosLyricsPresentationLeadProvider : LyricsPresentationLeadProvider {
    override fun leadMs(frameTimeNanos: Long): Long {
        val fps = UIScreen.mainScreen.maximumFramesPerSecond.takeIf { it > 0L } ?: 60L
        val refreshPeriodMs = 1_000.0 / fps.toDouble()
        // CoreAnimation frame commit plus mid-screen scanout.
        return (refreshPeriodMs * 1.5).roundToLong().coerceIn(0L, MAX_DISPLAY_PRESENTATION_LEAD_MS)
    }
}
