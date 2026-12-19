/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.utils

import androidx.compose.ui.graphics.ImageBitmap

/**
 * Whether the lyrics glyph mask atlas may write into an atlas page after that page was already drawn.
 * Only platforms where a later draw of the same bitmap always shows the new pixels qualify; the others keep
 * one standalone bitmap per mask.
 */
internal expect val glyphMaskAtlasSupported: Boolean

internal expect fun ImageBitmap.sealAtlasPage(): ImageBitmap
