/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

@Composable
actual fun CustomPlayerBackgroundLayer(
    path: String,
    blurDp: Float,
    dimAlpha: Float,
    parallaxEnabled: Boolean,
    tilt: Offset,
    modifier: Modifier,
) {
    if (path.isBlank()) return
    val fileStamp = remember(path) { runCatching { File(path).lastModified() }.getOrDefault(0L) }
    val bitmap by produceState<ImageBitmap?>(initialValue = null, path, fileStamp) {
        value =
            withContext(Dispatchers.IO) {
                decodeDownsampledBackground(path, maxDimension = 1440)?.asImageBitmap()
            }
    }
    val currentBitmap = bitmap ?: return
    val density = LocalDensity.current
    val blurPx = with(density) { blurDp.coerceIn(0f, 40f).dp.toPx() }
    val blurEffect =
        remember(blurPx) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurPx >= 0.5f) {
                RenderEffect
                    .createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
                    .asComposeRenderEffect()
            } else {
                null
            }
        }
    val shiftPx = with(density) { 18.dp.toPx() }
    val baseScale = if (parallaxEnabled || blurPx >= 1f) 1.09f else 1.02f

    Box(modifier = modifier.fillMaxSize()) {
        Image(
            bitmap = currentBitmap,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier =
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = baseScale
                        scaleY = baseScale
                        if (parallaxEnabled) {
                            translationX = (tilt.x * -shiftPx).coerceIn(-shiftPx, shiftPx)
                            translationY = (tilt.y * -shiftPx).coerceIn(-shiftPx, shiftPx)
                        }
                        if (blurEffect != null) {
                            renderEffect = blurEffect
                        }
                    },
        )
        val clampedDim = dimAlpha.coerceIn(0f, 0.90f)
        if (clampedDim > 0.005f) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = clampedDim)),
            )
        }
    }
}

private fun decodeDownsampledBackground(
    path: String,
    maxDimension: Int,
): Bitmap? {
    val file = File(path)
    if (!file.exists() || !file.isFile) return null
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val maxSide = max(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (maxSide / (sample * 2) >= maxDimension) {
            sample *= 2
        }
        val opts =
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        BitmapFactory.decodeFile(path, opts)
    }.getOrNull()
}
