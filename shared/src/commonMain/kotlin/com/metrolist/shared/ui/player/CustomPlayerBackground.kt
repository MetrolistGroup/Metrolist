/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset

/**
 * Renders the user-selected custom player background image with optional GPU blur, dim scrim,
 * and subtle orientation-driven depth parallax.
 */
@Composable
expect fun CustomPlayerBackgroundLayer(
    path: String,
    blurDp: Float,
    dimAlpha: Float,
    parallaxEnabled: Boolean,
    tilt: Offset,
    modifier: Modifier = Modifier,
)
