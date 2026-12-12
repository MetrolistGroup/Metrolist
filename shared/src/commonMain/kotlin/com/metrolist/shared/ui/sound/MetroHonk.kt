/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.sound

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.SliderStyle

internal expect fun playMetroHonk()

internal fun playMetroHonkIfEnabled(enabled: Boolean = true) {
    if (enabled && Settings.shared.sliderStyle == SliderStyle.METRO) {
        playMetroHonk()
    }
}

@Composable
internal fun rememberMetroHonk(): () -> Unit = remember { { playMetroHonk() } }
