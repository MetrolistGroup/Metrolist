/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.utils

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp

@Composable
actual fun Modifier.liquidGlassLens(
    cornerRadius: Dp,
    rimWidth: Dp,
    refraction: Dp,
    dispersion: Dp,
    enabled: Boolean,
): Modifier = this
