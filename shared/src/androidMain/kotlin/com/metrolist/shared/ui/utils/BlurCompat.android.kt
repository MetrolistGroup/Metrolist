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
import androidx.compose.ui.graphics.BlendMode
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
    val effect =
        remember {
            ProgressiveBlurEffect.create(PROGRESSIVE_BLUR_H_SKSL, PROGRESSIVE_BLUR_V_SKSL, QUEUE_EDGE_UNIFORMS)
        } ?: return this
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
    val effect =
        remember {
            ProgressiveBlurEffect.create(
                PROGRESSIVE_BLUR_HORIZONTAL_H_SKSL,
                PROGRESSIVE_BLUR_HORIZONTAL_V_SKSL,
                HORIZONTAL_EDGE_UNIFORMS,
            )
        } ?: return this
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
    val effect =
        rememberProgressiveBlurEffect(
            enabled,
            PROGRESSIVE_BLUR_VERTICAL_H_SKSL,
            PROGRESSIVE_BLUR_VERTICAL_V_SKSL,
            VERTICAL_EDGE_UNIFORMS,
        ) ?: return this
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
): Modifier? {
    // Fusion only exists on the runtime-shader path.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    // Manual scrolling turns the blur off, so the compiled shaders are remembered above the enabled check.
    val effect =
        rememberProgressiveBlurEffect(
            enabled,
            PROGRESSIVE_BLUR_VERTICAL_H_SKSL,
            PROGRESSIVE_BLUR_VERTICAL_V_FADED_SKSL,
            VERTICAL_EDGE_UNIFORMS,
            LYRICS_FADE_UNIFORMS,
        )
    // A non-positive fade length would make the original gradients degenerate, so it keeps the unfused chain.
    if (effect == null || fadeTop <= 0.dp || fadeBottom <= 0.dp) return null
    return lyricsFusedFadeProgressiveBlurTiramisu(
        effect,
        fadeTop,
        fadeBottom,
        fadeBlendMode,
        topStartFraction,
        topEndFraction,
        bottomStartFraction,
        bottomEndFraction,
        maxRadius,
    )
}

/**
 * One layer replaces the former fade layer (`alpha = 0.99`, blend mode, two DstIn gradients) wrapped around the blur
 * layer: the fade is multiplied in by the vertical pass, while the 0.99 alpha and the blend mode (Plus or SrcOver) are
 * applied when this layer is composited, after the render effect, as the old outer layer did.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun Modifier.lyricsFusedFadeProgressiveBlurTiramisu(
    effect: ProgressiveBlurEffect,
    fadeTop: Dp,
    fadeBottom: Dp,
    fadeBlendMode: BlendMode,
    topStartFraction: () -> Float,
    topEndFraction: () -> Float,
    bottomStartFraction: () -> Float,
    bottomEndFraction: () -> Float,
    maxRadius: Dp,
): Modifier {
    val density = LocalDensity.current
    return this.graphicsLayer {
        alpha = LYRICS_FADE_LAYER_ALPHA
        blendMode = fadeBlendMode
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
                    v0 = with(density) { fadeTop.toPx() },
                    v1 = with(density) { fadeBottom.toPx() },
                )
        }
    }
}

private val QUEUE_EDGE_UNIFORMS = arrayOf("startY", "endY")
private val HORIZONTAL_EDGE_UNIFORMS = arrayOf("leftStartX", "leftEndX", "rightStartX", "rightEndX")
private val VERTICAL_EDGE_UNIFORMS = arrayOf("topStartY", "topEndY", "bottomStartY", "bottomEndY")
private val LYRICS_FADE_UNIFORMS = arrayOf("fadeTopPx", "fadeBottomPx")

// Same value the former fadingEdge layer used (it also forced that layer offscreen).
private const val LYRICS_FADE_LAYER_ALPHA = 0.99f

private const val UNIFORM_BLUR_RADIUS = "blurRadius"
private const val UNIFORM_CROP = "crop"
private const val CHILD_SHADER_CONTENT = "content"

/**
 * Compiles on the first enabled composition and keeps the result while [enabled] toggles. Returns null while disabled
 * or when the device rejects either shader.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun rememberProgressiveBlurEffect(
    enabled: Boolean,
    sourceH: String,
    sourceV: String,
    edgeUniforms: Array<String>,
    verticalOnlyUniforms: Array<String> = emptyArray(),
): ProgressiveBlurEffect? {
    val effect =
        remember {
            lazy(LazyThreadSafetyMode.NONE) {
                ProgressiveBlurEffect.create(sourceH, sourceV, edgeUniforms, verticalOnlyUniforms)
            }
        }
    return if (enabled) effect.value else null
}

/**
 * Owns one H/V shader pair and the chained [ComposeRenderEffect] built from it.
 *
 * The effect snapshots shader uniforms when it is created, so it is rebuilt only when a value changes. The cache-hit
 * path performs no allocation, and this runs from the graphicsLayer block on every layer invalidation. Instances are
 * confined to one modifier's layer block (UI thread) and must not be shared, because the shaders carry mutable state.
 *
 * [verticalOnlyUniforms] are declared only by the vertical shader (the fused lyrics fade), so they are never sent to
 * the horizontal one.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class ProgressiveBlurEffect private constructor(
    private val shaderH: RuntimeShader,
    private val shaderV: RuntimeShader,
    private val edgeUniforms: Array<String>,
    private val verticalOnlyUniforms: Array<String>,
) {
    private var appliedRadius = 0f
    private var appliedWidth = 0f
    private var appliedHeight = 0f
    private var appliedE0 = 0f
    private var appliedE1 = 0f
    private var appliedE2 = 0f
    private var appliedE3 = 0f
    private var appliedV0 = 0f
    private var appliedV1 = 0f
    private var effect: ComposeRenderEffect? = null

    fun get(
        radiusPx: Float,
        width: Float,
        height: Float,
        e0: Float,
        e1: Float,
        e2: Float = 0f,
        e3: Float = 0f,
        v0: Float = 0f,
        v1: Float = 0f,
    ): ComposeRenderEffect {
        val cached = effect
        if (cached != null &&
            radiusPx == appliedRadius &&
            width == appliedWidth &&
            height == appliedHeight &&
            e0 == appliedE0 &&
            e1 == appliedE1 &&
            e2 == appliedE2 &&
            e3 == appliedE3 &&
            v0 == appliedV0 &&
            v1 == appliedV1
        ) {
            return cached
        }

        // Cleared first so that a throwing uniform update is retried on the next call.
        effect = null
        shaderH.setFloatUniform(UNIFORM_BLUR_RADIUS, radiusPx)
        shaderV.setFloatUniform(UNIFORM_BLUR_RADIUS, radiusPx)
        shaderH.setFloatUniform(UNIFORM_CROP, 0f, 0f, width, height)
        shaderV.setFloatUniform(UNIFORM_CROP, 0f, 0f, width, height)
        edgeUniforms.forEachIndexed { index, name ->
            val value =
                when (index) {
                    0 -> e0
                    1 -> e1
                    2 -> e2
                    else -> e3
                }
            shaderH.setFloatUniform(name, value)
            shaderV.setFloatUniform(name, value)
        }
        verticalOnlyUniforms.forEachIndexed { index, name ->
            shaderV.setFloatUniform(name, if (index == 0) v0 else v1)
        }
        appliedRadius = radiusPx
        appliedWidth = width
        appliedHeight = height
        appliedE0 = e0
        appliedE1 = e1
        appliedE2 = e2
        appliedE3 = e3
        appliedV0 = v0
        appliedV1 = v1
        return RenderEffect
            .createChainEffect(
                RenderEffect.createRuntimeShaderEffect(shaderV, CHILD_SHADER_CONTENT),
                RenderEffect.createRuntimeShaderEffect(shaderH, CHILD_SHADER_CONTENT),
            ).asComposeRenderEffect()
            .also { effect = it }
    }

    companion object {
        /** Compiles both passes; returns null when the device rejects either shader, so callers skip the effect. */
        fun create(
            sourceH: String,
            sourceV: String,
            edgeUniforms: Array<String>,
            verticalOnlyUniforms: Array<String> = emptyArray(),
        ): ProgressiveBlurEffect? =
            runCatching {
                ProgressiveBlurEffect(
                    RuntimeShader(sourceH),
                    RuntimeShader(sourceV),
                    edgeUniforms,
                    verticalOnlyUniforms,
                )
            }.getOrNull()
    }
}
