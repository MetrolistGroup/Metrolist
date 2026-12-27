/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset

@Composable
actual fun rememberLiquidGlassTilt(
    enabled: Boolean,
    sensitivity: Float,
): State<Offset> = remember { mutableStateOf(Offset.Zero) }
