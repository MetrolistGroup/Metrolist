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
    if (!enabled) return this

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        return artworkVerticalProgressiveBlurTiramisu(
            topStartFraction,
            topEndFraction,
            bottomStartFraction,
            bottomEndFraction,
            maxRadius,
        )
    }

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
): Modifier {
    val density = LocalDensity.current
    val effect =
        remember {
            ProgressiveBlurEffect.create(
                PROGRESSIVE_BLUR_VERTICAL_H_SKSL,
                PROGRESSIVE_BLUR_VERTICAL_V_SKSL,
                VERTICAL_EDGE_UNIFORMS,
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
    // Fusion only exists on the runtime-shader path. A non-positive fade length would make the original gradients
    // degenerate, so those cases keep the unfused chain too.
    if (!enabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    if (fadeTop <= 0.dp || fadeBottom <= 0.dp) return null
    return lyricsFusedFadeProgressiveBlurTiramisu(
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
 * Returns null when the shaders do not compile, so the caller falls back to the unfused chain.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun Modifier.lyricsFusedFadeProgressiveBlurTiramisu(
    fadeTop: Dp,
    fadeBottom: Dp,
    fadeBlendMode: BlendMode,
    topStartFraction: () -> Float,
    topEndFraction: () -> Float,
    bottomStartFraction: () -> Float,
    bottomEndFraction: () -> Float,
    maxRadius: Dp,
): Modifier? {
    val density = LocalDensity.current
    val effect =
        remember {
            ProgressiveBlurEffect.create(
                PROGRESSIVE_BLUR_VERTICAL_H_SKSL,
                PROGRESSIVE_BLUR_VERTICAL_V_FADED_SKSL,
                VERTICAL_EDGE_UNIFORMS,
                LYRICS_FADE_UNIFORMS,
            )
        } ?: return null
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
private const val MAX_EDGE_UNIFORMS = 4
private const val MAX_VERTICAL_ONLY_UNIFORMS = 2

/**
 * Owns one H/V shader pair and the chained [ComposeRenderEffect] built from it.
 *
 * The effect snapshots shader uniforms when it is created, so a new effect is only built when a uniform actually
 * changed; otherwise the same instance is returned and the layer sees no change. Unchanged uniforms are not re-sent
 * to the shaders (they keep their last value). The cache-hit path performs no allocation, and this runs from the
 * graphicsLayer block on every layer invalidation. Instances are confined to one modifier's layer block (UI thread)
 * and must not be shared, because the shaders carry mutable uniform state.
 *
 * [verticalOnlyUniforms] are float uniforms declared only by the vertical shader (e.g. the fused lyrics fade); they are
 * cached and applied like the edge uniforms, but never sent to the horizontal shader, which does not declare them.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class ProgressiveBlurEffect private constructor(
    private val shaderH: RuntimeShader,
    private val shaderV: RuntimeShader,
    private val edgeUniforms: Array<String>,
    private val verticalOnlyUniforms: Array<String>,
) {
    private val appliedEdgeBits = IntArray(edgeUniforms.size)
    private val appliedVerticalOnlyBits = IntArray(verticalOnlyUniforms.size)
    private var appliedRadiusBits = 0
    private var appliedWidthBits = 0
    private var appliedHeightBits = 0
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
        val first = cached == null
        val radiusBits = radiusPx.toRawBits()
        val widthBits = width.toRawBits()
        val heightBits = height.toRawBits()
        val radiusDirty = first || radiusBits != appliedRadiusBits
        val cropDirty = first || widthBits != appliedWidthBits || heightBits != appliedHeightBits
        var dirtyEdges = 0
        for (i in edgeUniforms.indices) {
            if (first || edgeAt(i, e0, e1, e2, e3).toRawBits() != appliedEdgeBits[i]) {
                dirtyEdges = dirtyEdges or (1 shl i)
            }
        }
        var dirtyVerticalOnly = 0
        for (i in verticalOnlyUniforms.indices) {
            if (first || verticalOnlyAt(i, v0, v1).toRawBits() != appliedVerticalOnlyBits[i]) {
                dirtyVerticalOnly = dirtyVerticalOnly or (1 shl i)
            }
        }
        if (cached != null && !radiusDirty && !cropDirty && dirtyEdges == 0 && dirtyVerticalOnly == 0) return cached

        // Drop the cached effect first: if a uniform update throws, the next call re-applies everything.
        effect = null
        if (radiusDirty) {
            shaderH.setFloatUniform(UNIFORM_BLUR_RADIUS, radiusPx)
            shaderV.setFloatUniform(UNIFORM_BLUR_RADIUS, radiusPx)
            appliedRadiusBits = radiusBits
        }
        if (cropDirty) {
            shaderH.setFloatUniform(UNIFORM_CROP, 0f, 0f, width, height)
            shaderV.setFloatUniform(UNIFORM_CROP, 0f, 0f, width, height)
            appliedWidthBits = widthBits
            appliedHeightBits = heightBits
        }
        for (i in edgeUniforms.indices) {
            if (dirtyEdges and (1 shl i) != 0) {
                val value = edgeAt(i, e0, e1, e2, e3)
                shaderH.setFloatUniform(edgeUniforms[i], value)
                shaderV.setFloatUniform(edgeUniforms[i], value)
                appliedEdgeBits[i] = value.toRawBits()
            }
        }
        for (i in verticalOnlyUniforms.indices) {
            if (dirtyVerticalOnly and (1 shl i) != 0) {
                val value = verticalOnlyAt(i, v0, v1)
                shaderV.setFloatUniform(verticalOnlyUniforms[i], value)
                appliedVerticalOnlyBits[i] = value.toRawBits()
            }
        }
        return RenderEffect
            .createChainEffect(
                RenderEffect.createRuntimeShaderEffect(shaderV, CHILD_SHADER_CONTENT),
                RenderEffect.createRuntimeShaderEffect(shaderH, CHILD_SHADER_CONTENT),
            ).asComposeRenderEffect()
            .also { effect = it }
    }

    private fun edgeAt(
        index: Int,
        e0: Float,
        e1: Float,
        e2: Float,
        e3: Float,
    ): Float =
        when (index) {
            0 -> e0
            1 -> e1
            2 -> e2
            else -> e3
        }

    private fun verticalOnlyAt(
        index: Int,
        v0: Float,
        v1: Float,
    ): Float = if (index == 0) v0 else v1

    companion object {
        /** Compiles both passes; returns null when the device rejects either shader, so callers skip the effect. */
        fun create(
            sourceH: String,
            sourceV: String,
            edgeUniforms: Array<String>,
            verticalOnlyUniforms: Array<String> = emptyArray(),
        ): ProgressiveBlurEffect? {
            require(edgeUniforms.size in 1..MAX_EDGE_UNIFORMS)
            require(verticalOnlyUniforms.size <= MAX_VERTICAL_ONLY_UNIFORMS)
            return runCatching {
                ProgressiveBlurEffect(
                    RuntimeShader(sourceH),
                    RuntimeShader(sourceV),
                    edgeUniforms,
                    verticalOnlyUniforms,
                )
            }.getOrNull()
        }
    }
}
