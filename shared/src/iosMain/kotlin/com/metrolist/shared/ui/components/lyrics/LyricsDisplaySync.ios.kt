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
            IosLyricsPresentationLeadProvider()
        }
    }

private class IosLyricsPresentationLeadProvider : LyricsPresentationLeadProvider {
    private val fps = UIScreen.mainScreen.maximumFramesPerSecond.takeIf { it > 0L } ?: 60L

    // CoreAnimation frame commit plus mid-screen scanout.
    private val lead = (1_000.0 / fps * 1.5).roundToLong().coerceIn(0L, MAX_DISPLAY_PRESENTATION_LEAD_MS)

    override fun leadMs(frameTimeNanos: Long): Long = lead
}
