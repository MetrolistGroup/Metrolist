/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.utils

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import com.metrolist.shared.ui.theme.LiquidGlassConfig

@Composable
actual fun Modifier.liquidGlassLens(
    cornerRadius: Dp,
    rimWidth: Dp,
    refraction: Dp,
    dispersion: Dp,
    enabled: Boolean,
): Modifier = this

@Composable
actual fun Modifier.liquidGlassOpticalEffect(
    config: LiquidGlassConfig,
    cornerRadius: Dp,
    darkBackdrop: Boolean,
    tintColor: Color,
    tilt: Offset,
    touchPos: Offset,
    rippleTime: Float,
    shimmerPhase: Float,
    blurScale: Float,
    enabled: Boolean,
): Modifier = this
