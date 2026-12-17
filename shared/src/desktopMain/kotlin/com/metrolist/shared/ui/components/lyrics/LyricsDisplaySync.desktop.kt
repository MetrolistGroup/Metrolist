/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.components.lyrics

import androidx.compose.runtime.Composable

@Composable
internal actual fun rememberLyricsPresentationLeadProvider(
    active: Boolean,
    continuous: Boolean,
): LyricsPresentationLeadProvider = ZeroLyricsPresentationLeadProvider
