package com.metrolist.shared.ui.player

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf

/**
 * Whether the expanded player hides the system bars, so its layout leaves no room for them at any point of the
 * sheet motion. Following the animated insets instead would lay the player out again on every frame of the bars.
 */
internal val LocalPlayerIgnoresSystemBars = compositionLocalOf { false }

@Composable
internal fun playerSystemBars(): WindowInsets = if (LocalPlayerIgnoresSystemBars.current) WindowInsets() else WindowInsets.systemBars

@Composable
internal fun playerSafeDrawing(): WindowInsets =
    if (LocalPlayerIgnoresSystemBars.current) WindowInsets.displayCutout.union(WindowInsets.ime) else WindowInsets.safeDrawing
