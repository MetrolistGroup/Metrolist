package com.metrolist.shared.ui.utils

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

/**
 * Reads window insets in composition, but recomposes the caller only when the result of [read] changes.
 * A direct read recomposes on every frame of a system bar animation, even for insets that do not move.
 */
@Composable
fun <T> derivedInset(
    vararg keys: Any?,
    read: Density.() -> T,
): T {
    val density = LocalDensity.current
    val value by remember(density, *keys) { derivedStateOf { density.read() } }
    return value
}
