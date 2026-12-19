/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.utils

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap

internal actual val glyphMaskAtlasSupported: Boolean = true

internal actual fun ImageBitmap.sealAtlasPage(): ImageBitmap {
    // Previously recorded frames can still reference the mutable page.
    val bitmap = asAndroidBitmap()
    val config = bitmap.config ?: return this
    val immutable =
        try {
            bitmap.copy(config, false)
        } catch (_: OutOfMemoryError) {
            return this
        }
    return immutable?.asImageBitmap() ?: this
}
