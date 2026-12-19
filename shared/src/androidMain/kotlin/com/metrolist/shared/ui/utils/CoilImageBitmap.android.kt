package com.metrolist.shared.ui.utils

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Shader.TileMode
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import coil3.Image
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap

internal actual fun ImageRequest.Builder.configurePreparedArtwork(): ImageRequest.Builder = allowHardware(false)

actual fun Image.toImageBitmap(): ImageBitmap {
    val bitmap = toBitmap()
    // Software canvases used by image export cannot draw hardware-backed bitmaps.
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE) {
        checkNotNull(bitmap.copy(Bitmap.Config.ARGB_8888, false)).asImageBitmap()
    } else {
        bitmap.asImageBitmap()
    }
}

// HWUI pins and unpins every draw of a mutable bitmap each frame, so a mutable mask rebuilds its GPU texture
// per frame. An immutable copy in the same config keeps one texture. The mutable source is only ever owned by
// the caller, so it is released once the copy exists. If the copy is unavailable the mutable bitmap still draws
// identically, just without the saving.
internal actual fun ImageBitmap.finalizeMaskPixels(): ImageBitmap {
    val source = asAndroidBitmap()
    if (!source.isMutable || source.isRecycled) return this
    val config = source.config ?: return this
    val immutable = source.copy(config, false)
    if (immutable == null || immutable === source || immutable.isMutable) return this
    source.recycle()
    return immutable.asImageBitmap()
}

// From API 31, ComposeShader rebuilds a default-mode child BitmapShader without the paint's filter flag, so the
// mask is point-sampled. API 33 can force linear sampling; API 31 and 32 cannot. Older versions filter through the paint.
internal actual fun ImageBitmap.filteredImageShader(): Shader? =
    when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
            BitmapShader(asAndroidBitmap(), TileMode.CLAMP, TileMode.CLAMP).apply {
                filterMode = BitmapShader.FILTER_MODE_LINEAR
            }
        }

        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            null
        }

        else -> {
            BitmapShader(asAndroidBitmap(), TileMode.CLAMP, TileMode.CLAMP)
        }
    }

internal actual fun pixelsToImageBitmap(
    pixels: IntArray,
    width: Int,
    height: Int,
): ImageBitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).asImageBitmap()
