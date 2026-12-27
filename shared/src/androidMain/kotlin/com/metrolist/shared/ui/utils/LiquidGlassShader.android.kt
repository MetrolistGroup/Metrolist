/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.utils

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.RenderEffect as ComposeRenderEffect

@Composable
actual fun Modifier.liquidGlassLens(
    cornerRadius: Dp,
    rimWidth: Dp,
    refraction: Dp,
    dispersion: Dp,
    enabled: Boolean,
): Modifier {
    if (!enabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return this
    return liquidGlassLensTiramisu(cornerRadius, rimWidth, refraction, dispersion)
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun Modifier.liquidGlassLensTiramisu(
    cornerRadius: Dp,
    rimWidth: Dp,
    refraction: Dp,
    dispersion: Dp,
): Modifier {
    val density = LocalDensity.current
    val shader = remember { runCatching { RuntimeShader(LIQUID_GLASS_LENS_SKSL) }.getOrNull() } ?: return this
    val cache = remember(shader) { LiquidGlassLensEffectCache(shader) }
    return graphicsLayer {
        val w = size.width
        val h = size.height
        if (w > 1f && h > 1f) {
            renderEffect =
                cache.get(
                    width = w,
                    height = h,
                    cornerRadiusPx = with(density) { cornerRadius.toPx() },
                    rimWidthPx = with(density) { rimWidth.toPx() },
                    refractionPx = with(density) { refraction.toPx() },
                    dispersionPx = with(density) { dispersion.toPx() },
                )
        }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class LiquidGlassLensEffectCache(
    private val shader: RuntimeShader,
) {
    private var lastWidth = Float.NaN
    private var lastHeight = Float.NaN
    private var lastCorner = Float.NaN
    private var lastRim = Float.NaN
    private var lastRefraction = Float.NaN
    private var lastDispersion = Float.NaN
    private var cached: ComposeRenderEffect? = null

    fun get(
        width: Float,
        height: Float,
        cornerRadiusPx: Float,
        rimWidthPx: Float,
        refractionPx: Float,
        dispersionPx: Float,
    ): ComposeRenderEffect {
        val current = cached
        if (current != null &&
            lastWidth == width &&
            lastHeight == height &&
            lastCorner == cornerRadiusPx &&
            lastRim == rimWidthPx &&
            lastRefraction == refractionPx &&
            lastDispersion == dispersionPx
        ) {
            return current
        }
        lastWidth = width
        lastHeight = height
        lastCorner = cornerRadiusPx
        lastRim = rimWidthPx
        lastRefraction = refractionPx
        lastDispersion = dispersionPx
        shader.setFloatUniform("resolution", width, height)
        shader.setFloatUniform("cornerRadius", cornerRadiusPx)
        shader.setFloatUniform("rimWidth", rimWidthPx)
        shader.setFloatUniform("refraction", refractionPx)
        shader.setFloatUniform("dispersion", dispersionPx)
        return RenderEffect
            .createRuntimeShaderEffect(shader, "content")
            .asComposeRenderEffect()
            .also { cached = it }
    }
}
