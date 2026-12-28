package com.metrolist.shared.ui.utils

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.blur.BlurRadiusSpec
import androidx.compose.ui.graphics.blur.BlurStop
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.RenderEffect as ComposeRenderEffect

internal actual val renderEffectBlurSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

@Composable
actual fun Modifier.queueVerticalBlur(
    blurHeight: Dp,
    maxRadius: Dp,
    enabled: Boolean,
): Modifier {
    if (!enabled) return this

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        return queueVerticalBlurTiramisu(blurHeight, maxRadius)
    }

    return this.blur {
        val h = size.height
        if (h > 0.dp) {
            val startFraction = (1f - (blurHeight.value / h.value)).coerceIn(0.5f, 0.95f)
            val midFraction = (startFraction + 1f) / 2f
            blurRadiusSpec =
                BlurRadiusSpec.verticalGradient(
                    stops =
                        listOf(
                            BlurStop(fraction = startFraction, radius = 0.dp),
                            BlurStop(fraction = (startFraction + midFraction) / 2f, radius = maxRadius * 0.35f),
                            BlurStop(fraction = midFraction, radius = maxRadius * 0.65f),
                            BlurStop(fraction = 1.00f, radius = maxRadius),
                        ),
                )
            edgeTreatment = BlurredEdgeTreatment.Unbounded
        }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun Modifier.queueVerticalBlurTiramisu(
    blurHeight: Dp,
    maxRadius: Dp,
): Modifier {
    val density = LocalDensity.current
    val shaderH = remember { runCatching { RuntimeShader(PROGRESSIVE_BLUR_H_SKSL) }.getOrNull() }
    val shaderV = remember { runCatching { RuntimeShader(PROGRESSIVE_BLUR_V_SKSL) }.getOrNull() }

    if (shaderH == null || shaderV == null) {
        return this
    }

    val effect = remember(shaderH, shaderV) { ProgressiveBlurEffect(shaderH, shaderV, "startY", "endY") }
    return this.graphicsLayer {
        val w = size.width
        val h = size.height
        if (w > 0f && h > 0f) {
            val blurHeightPx = with(density) { blurHeight.toPx() }
            renderEffect =
                effect.get(
                    with(density) { maxRadius.toPx() },
                    w,
                    h,
                    (h - blurHeightPx).coerceAtLeast(0f),
                    h - with(density) { 6.dp.toPx() },
                )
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

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        return artworkHorizontalProgressiveBlurTiramisu(
            leftStartFraction,
            leftEndFraction,
            rightStartFraction,
            rightEndFraction,
            maxRadius,
        )
    }

    return this.blur {
        val w = size.width
        if (w > 0.dp) {
            val stops = mutableListOf<BlurStop>()
            if (leftEndFraction > leftStartFraction) {
                val leftMid = (leftStartFraction + leftEndFraction) / 2f
                stops.add(BlurStop(fraction = leftStartFraction, radius = maxRadius))
                stops.add(BlurStop(fraction = (leftStartFraction + leftMid) / 2f, radius = maxRadius * 0.65f))
                stops.add(BlurStop(fraction = leftMid, radius = maxRadius * 0.35f))
                stops.add(BlurStop(fraction = leftEndFraction, radius = 0.dp))
            } else {
                stops.add(BlurStop(fraction = 0f, radius = 0.dp))
            }
            val midFraction = (rightStartFraction + rightEndFraction) / 2f
            stops.add(BlurStop(fraction = rightStartFraction, radius = 0.dp))
            stops.add(BlurStop(fraction = (rightStartFraction + midFraction) / 2f, radius = maxRadius * 0.35f))
            stops.add(BlurStop(fraction = midFraction, radius = maxRadius * 0.65f))
            stops.add(BlurStop(fraction = rightEndFraction, radius = maxRadius))

            blurRadiusSpec = BlurRadiusSpec.horizontalGradient(stops = stops)
            edgeTreatment = BlurredEdgeTreatment.Unbounded
        }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun Modifier.artworkHorizontalProgressiveBlurTiramisu(
    leftStartFraction: Float,
    leftEndFraction: Float,
    rightStartFraction: Float,
    rightEndFraction: Float,
    maxRadius: Dp,
): Modifier {
    val density = LocalDensity.current
    val shaderH = remember { runCatching { RuntimeShader(PROGRESSIVE_BLUR_HORIZONTAL_H_SKSL) }.getOrNull() }
    val shaderV = remember { runCatching { RuntimeShader(PROGRESSIVE_BLUR_HORIZONTAL_V_SKSL) }.getOrNull() }

    if (shaderH == null || shaderV == null) {
        return this
    }

    val effect =
        remember(shaderH, shaderV) { ProgressiveBlurEffect(shaderH, shaderV, "leftStartX", "leftEndX", "rightStartX", "rightEndX") }
    return this.graphicsLayer {
        val w = size.width
        val h = size.height
        if (w > 0f && h > 0f) {
            renderEffect =
                effect.get(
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
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        return artworkVerticalProgressiveBlurTiramisu(
            topStartFraction,
            topEndFraction,
            bottomStartFraction,
            bottomEndFraction,
            maxRadius,
            enabled,
        )
    }

    if (!enabled) return this

    return this.blur {
        val h = size.height
        if (h > 0.dp) {
            val topStartFraction = topStartFraction()
            val topEndFraction = topEndFraction()
            val bottomStartFraction = bottomStartFraction()
            val bottomEndFraction = bottomEndFraction()
            val stops = mutableListOf<BlurStop>()
            if (topEndFraction > topStartFraction) {
                val topMid = (topStartFraction + topEndFraction) / 2f
                stops.add(BlurStop(fraction = topStartFraction, radius = maxRadius))
                stops.add(BlurStop(fraction = (topStartFraction + topMid) / 2f, radius = maxRadius * 0.65f))
                stops.add(BlurStop(fraction = topMid, radius = maxRadius * 0.35f))
                stops.add(BlurStop(fraction = topEndFraction, radius = 0.dp))
            } else {
                stops.add(BlurStop(fraction = 0f, radius = 0.dp))
            }
            val midFraction = (bottomStartFraction + bottomEndFraction) / 2f
            stops.add(BlurStop(fraction = bottomStartFraction, radius = 0.dp))
            stops.add(BlurStop(fraction = (bottomStartFraction + midFraction) / 2f, radius = maxRadius * 0.35f))
            stops.add(BlurStop(fraction = midFraction, radius = maxRadius * 0.65f))
            stops.add(BlurStop(fraction = bottomEndFraction, radius = maxRadius))

            blurRadiusSpec = BlurRadiusSpec.verticalGradient(stops = stops)
            edgeTreatment = BlurredEdgeTreatment.Unbounded
        }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun Modifier.artworkVerticalProgressiveBlurTiramisu(
    topStartFraction: () -> Float,
    topEndFraction: () -> Float,
    bottomStartFraction: () -> Float,
    bottomEndFraction: () -> Float,
    maxRadius: Dp,
    enabled: Boolean,
): Modifier {
    val density = LocalDensity.current
    // Manual scrolling turns the blur off for a moment, so the compiled shaders are kept while it is disabled.
    val lazyEffect =
        remember {
            lazy(LazyThreadSafetyMode.NONE) {
                runCatching {
                    ProgressiveBlurEffect(
                        RuntimeShader(PROGRESSIVE_BLUR_VERTICAL_H_SKSL),
                        RuntimeShader(PROGRESSIVE_BLUR_VERTICAL_V_SKSL),
                        "topStartY",
                        "topEndY",
                        "bottomStartY",
                        "bottomEndY",
                    )
                }.getOrNull()
            }
        }
    if (!enabled) return this
    val effect = lazyEffect.value ?: return this
    return this.graphicsLayer {
        val w = size.width
        val h = size.height
        if (w > 0f && h > 0f) {
            renderEffect =
                effect.get(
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

/** Rebuilds the two-pass shader effect only when its uniforms change; layer updates can repeat the same values. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class ProgressiveBlurEffect(
    private val shaderH: RuntimeShader,
    private val shaderV: RuntimeShader,
    private vararg val edgeUniforms: String,
) {
    private val uniforms = FloatArray(3 + edgeUniforms.size) { Float.NaN }
    private var effect: ComposeRenderEffect? = null

    fun get(
        radiusPx: Float,
        width: Float,
        height: Float,
        vararg edges: Float,
    ): ComposeRenderEffect {
        val values = floatArrayOf(radiusPx, width, height, *edges)
        effect?.let { if (values.contentEquals(uniforms)) return it }
        values.copyInto(uniforms)
        for (shader in arrayOf(shaderH, shaderV)) {
            shader.setFloatUniform("blurRadius", radiusPx)
            shader.setFloatUniform("crop", 0f, 0f, width, height)
            edgeUniforms.forEachIndexed { index, name -> shader.setFloatUniform(name, edges[index]) }
        }
        return RenderEffect
            .createChainEffect(
                RenderEffect.createRuntimeShaderEffect(shaderV, "content"),
                RenderEffect.createRuntimeShaderEffect(shaderH, "content"),
            ).asComposeRenderEffect()
            .also { effect = it }
    }
}
