/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.sound

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

internal expect fun playMetroHonk()

@Composable
internal fun rememberMetroHonk(): () -> Unit = remember { { playMetroHonk() } }
