/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.geometry.Offset

/**
 * Returns a smoothed normalized tilt vector (-1..1 on X/Y) driven by device orientation sensors
 * when [enabled] is true. Automatically pauses when the app is backgrounded or in power-saver mode.
 */
@Composable
expect fun rememberLiquidGlassTilt(
    enabled: Boolean,
    sensitivity: Float = 0.65f,
): State<Offset>
