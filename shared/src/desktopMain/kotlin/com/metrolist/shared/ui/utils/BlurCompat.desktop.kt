package com.metrolist.shared.ui.utils

import androidx.compose.runtime.Composable
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.impl.use

internal actual val renderEffectBlurSupported: Boolean = true

private val desktopProgressiveEffectH by lazy {
    runCatching { RuntimeEffect.makeForShader(PROGRESSIVE_BLUR_H_SKSL) }.getOrNull()
}

private val desktopProgressiveEffectV by lazy {
    runCatching { RuntimeEffect.makeForShader(PROGRESSIVE_BLUR_V_SKSL) }.getOrNull()
}

private val desktopProgressiveHorizontalEffectH by lazy {
    runCatching { RuntimeEffect.makeForShader(PROGRESSIVE_BLUR_HORIZONTAL_H_SKSL) }.getOrNull()
}

private val desktopProgressiveHorizontalEffectV by lazy {
    runCatching { RuntimeEffect.makeForShader(PROGRESSIVE_BLUR_HORIZONTAL_V_SKSL) }.getOrNull()
}

private val desktopProgressiveVerticalEffectH by lazy {
    runCatching { RuntimeEffect.makeForShader(PROGRESSIVE_BLUR_VERTICAL_H_SKSL) }.getOrNull()
}

private val desktopProgressiveVerticalEffectV by lazy {
    runCatching { RuntimeEffect.makeForShader(PROGRESSIVE_BLUR_VERTICAL_V_SKSL) }.getOrNull()
}

/** Caches the chained Skia ImageFilter so unchanged frames skip shader rebuilding and closes replaced filters. */
private class DesktopProgressiveBlurEffect(
    private val effectH: RuntimeEffect,
    private val effectV: RuntimeEffect,
    private vararg val edgeUniforms: String,
) : RememberObserver {
    private val uniforms = FloatArray(3 + edgeUniforms.size) { Float.NaN }
    private var filter: ImageFilter? = null
    private var renderEffect: RenderEffect? = null

    fun get(
        radiusPx: Float,
        width: Float,
        height: Float,
        vararg edges: Float,
    ): RenderEffect {
        val current = renderEffect
        if (current != null &&
            uniforms[0] == radiusPx &&
            uniforms[1] == width &&
            uniforms[2] == height &&
            edges.indices.all { uniforms[3 + it] == edges[it] }
        ) {
            return current
        }
        uniforms[0] = radiusPx
        uniforms[1] = width
        uniforms[2] = height
        edges.copyInto(uniforms, destinationOffset = 3)

        val nextFilter =
            RuntimeShaderBuilder(effectH).use { builderH ->
                builderH.uniform("blurRadius", radiusPx)
                builderH.uniform("crop", 0f, 0f, width, height)
                edgeUniforms.forEachIndexed { index, name -> builderH.uniform(name, edges[index]) }
                ImageFilter.makeRuntimeShader(builderH, arrayOf("content"), arrayOf(null)).use { filterH ->
                    RuntimeShaderBuilder(effectV).use { builderV ->
                        builderV.uniform("blurRadius", radiusPx)
                        builderV.uniform("crop", 0f, 0f, width, height)
                        edgeUniforms.forEachIndexed { index, name -> builderV.uniform(name, edges[index]) }
                        ImageFilter.makeRuntimeShader(builderV, arrayOf("content"), arrayOf(filterH))
                    }
                }
            }
        filter?.close()
        filter = nextFilter
        return nextFilter.asComposeRenderEffect().also { renderEffect = it }
    }

    private fun release() {
        renderEffect = null
        filter?.close()
        filter = null
        uniforms.fill(Float.NaN)
    }

    override fun onRemembered() = Unit

    override fun onForgotten() = release()

    override fun onAbandoned() = release()
}

@Composable
actual fun Modifier.queueVerticalBlur(
    blurHeight: Dp,
    maxRadius: Dp,
    enabled: Boolean,
): Modifier {
    if (!enabled) return this
    val density = LocalDensity.current
    val effectH = desktopProgressiveEffectH ?: return this
    val effectV = desktopProgressiveEffectV ?: return this
    val cached = remember(effectH, effectV) { DesktopProgressiveBlurEffect(effectH, effectV, "startY", "endY") }

    return this.graphicsLayer {
        val w = size.width
        val h = size.height
        if (w > 0f && h > 0f) {
            val maxRadiusPx = with(density) { maxRadius.toPx() }
            val blurHeightPx = with(density) { blurHeight.toPx() }
            val startY = (h - blurHeightPx).coerceAtLeast(0f)
            val endY = h - with(density) { 6.dp.toPx() }
            renderEffect = cached.get(maxRadiusPx, w, h, startY, endY)
        }
    }
}

@Composable
actual fun Modifier.artworkHorizontalProgressiveBlur(
    leftStartFraction: Float,
    leftEndFraction: Float,
    rightStartFraction: Float,
    rightEndFraction: Float,
    maxRadius: Dp,
    enabled: Boolean,
): Modifier {
    if (!enabled) return this
    val density = LocalDensity.current
    val effectH = desktopProgressiveHorizontalEffectH ?: return this
    val effectV = desktopProgressiveHorizontalEffectV ?: return this
    val cached =
        remember(effectH, effectV) {
            DesktopProgressiveBlurEffect(effectH, effectV, "leftStartX", "leftEndX", "rightStartX", "rightEndX")
        }

    return this.graphicsLayer {
        val w = size.width
        val h = size.height
        if (w > 0f && h > 0f) {
            renderEffect =
                cached.get(
                    with(density) { maxRadius.toPx() },
                    w,
                    h,
                    w * leftStartFraction,
                    w * leftEndFraction,
                    w * rightStartFraction,
                    w * rightEndFraction,
                )
        }
    }
}

@Composable
actual fun Modifier.artworkVerticalProgressiveBlur(
    topStartFraction: () -> Float,
    topEndFraction: () -> Float,
    bottomStartFraction: () -> Float,
    bottomEndFraction: () -> Float,
    maxRadius: Dp,
    enabled: Boolean,
): Modifier {
    if (!enabled) return this
    val density = LocalDensity.current
    val effectH = desktopProgressiveVerticalEffectH ?: return this
    val effectV = desktopProgressiveVerticalEffectV ?: return this
    val cached =
        remember(effectH, effectV) {
            DesktopProgressiveBlurEffect(effectH, effectV, "topStartY", "topEndY", "bottomStartY", "bottomEndY")
        }

    return this.graphicsLayer {
        val w = size.width
        val h = size.height
        if (w > 0f && h > 0f) {
            renderEffect =
                cached.get(
                    with(density) { maxRadius.toPx() },
                    w,
                    h,
                    h * topStartFraction(),
                    h * topEndFraction(),
                    h * bottomStartFraction(),
                    h * bottomEndFraction(),
                )
        }
    }
}

// Desktop keeps the unfused fadingEdge + artworkVerticalProgressiveBlur chain built by the common wrapper.
@Suppress("UNUSED_PARAMETER")
@Composable
internal actual fun Modifier.lyricsFusedFadeProgressiveBlurOrNull(
    fadeTop: Dp,
    fadeBottom: Dp,
    fadeBlendMode: BlendMode,
    topStartFraction: () -> Float,
    topEndFraction: () -> Float,
    bottomStartFraction: () -> Float,
    bottomEndFraction: () -> Float,
    maxRadius: Dp,
    enabled: Boolean,
): Modifier? = null
