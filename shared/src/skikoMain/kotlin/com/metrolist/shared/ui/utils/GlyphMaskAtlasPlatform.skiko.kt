/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.utils

import androidx.compose.ui.graphics.ImageBitmap

internal actual val glyphMaskAtlasSupported: Boolean = false

internal actual fun ImageBitmap.sealAtlasPage(): ImageBitmap = this
