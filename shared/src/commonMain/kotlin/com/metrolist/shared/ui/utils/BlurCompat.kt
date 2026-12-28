package com.metrolist.shared.ui.utils

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.exp
import kotlin.math.round

internal expect val renderEffectBlurSupported: Boolean

fun supportsNativeBlur(): Boolean = renderEffectBlurSupported

fun Modifier.nativeBlurCompat(
    radiusPx: Float,
    offscreen: Boolean = false,
    enabled: Boolean = true,
): Modifier =
    if (enabled && supportsNativeBlur() && radiusPx > 0f) {
        graphicsLayer {
            renderEffect = BlurEffect(radiusPx, radiusPx, TileMode.Clamp)
            if (offscreen) {
                compositingStrategy = CompositingStrategy.Offscreen
            }
        }
    } else {
        this
    }

internal const val PROGRESSIVE_BLUR_H_SKSL = """
uniform shader content;
uniform float blurRadius;
uniform float4 crop;
uniform float startY;
uniform float endY;

float getIntensity(float y) {
    float fraction = clamp((y - startY) / max(endY - startY, 1.0), 0.0, 1.0);
    return fraction * fraction * (3.0 - 2.0 * fraction);
}

float4 tapH(float2 coord, float dx, float weight) {
    return (content.eval(clamp(coord - float2(dx, 0.0), crop.xy, crop.zw)) +
        content.eval(clamp(coord + float2(dx, 0.0), crop.xy, crop.zw))) * weight;
}

float4 blurH(float2 coord, float radius) {
    if (radius <= 0.001) {
        return content.eval(coord);
    }

    float4 result = content.eval(coord);
    float s = radius * 0.1;
    result += tapH(coord, s * 1.0, 0.9659666);
    result += tapH(coord, s * 2.0, 0.8706600);
    result += tapH(coord, s * 3.0, 0.7322481);
    result += tapH(coord, s * 4.0, 0.5746368);
    result += tapH(coord, s * 5.0, 0.4207764);
    result += tapH(coord, s * 6.0, 0.2874969);
    result += tapH(coord, s * 7.0, 0.1832919);
    result += tapH(coord, s * 8.0, 0.1090364);
    result += tapH(coord, s * 9.0, 0.0605249);
    result += tapH(coord, s * 10.0, 0.0313479);

    return result * 0.10557455;
}

half4 main(float2 coord) {
    float radius = blurRadius * getIntensity(coord.y);
    return half4(blurH(coord, radius));
}
"""

internal const val PROGRESSIVE_BLUR_V_SKSL = """
uniform shader content;
uniform float blurRadius;
uniform float4 crop;
uniform float startY;
uniform float endY;

float getIntensity(float y) {
    float fraction = clamp((y - startY) / max(endY - startY, 1.0), 0.0, 1.0);
    return fraction * fraction * (3.0 - 2.0 * fraction);
}

float4 tapV(float2 coord, float dy, float weight) {
    return (content.eval(clamp(coord - float2(0.0, dy), crop.xy, crop.zw)) +
        content.eval(clamp(coord + float2(0.0, dy), crop.xy, crop.zw))) * weight;
}

float4 blurV(float2 coord, float radius) {
    if (radius <= 0.001) {
        return content.eval(coord);
    }

    float4 result = content.eval(coord);
    float s = radius * 0.1;
    result += tapV(coord, s * 1.0, 0.9659666);
    result += tapV(coord, s * 2.0, 0.8706600);
    result += tapV(coord, s * 3.0, 0.7322481);
    result += tapV(coord, s * 4.0, 0.5746368);
    result += tapV(coord, s * 5.0, 0.4207764);
    result += tapV(coord, s * 6.0, 0.2874969);
    result += tapV(coord, s * 7.0, 0.1832919);
    result += tapV(coord, s * 8.0, 0.1090364);
    result += tapV(coord, s * 9.0, 0.0605249);
    result += tapV(coord, s * 10.0, 0.0313479);

    return result * 0.10557455;
}

half4 main(float2 coord) {
    float radius = blurRadius * getIntensity(coord.y);
    return half4(blurV(coord, radius));
}
"""

internal const val PROGRESSIVE_BLUR_HORIZONTAL_H_SKSL = """
uniform shader content;
uniform float blurRadius;
uniform float4 crop;
uniform float leftStartX;
uniform float leftEndX;
uniform float rightStartX;
uniform float rightEndX;

float getIntensity(float x) {
    float left = 0.0;
    if (leftEndX > leftStartX) {
        float f = clamp((leftEndX - x) / max(leftEndX - leftStartX, 1.0), 0.0, 1.0);
        left = f * f * (3.0 - 2.0 * f);
    }
    float right = 0.0;
    if (rightEndX > rightStartX) {
        float f = clamp((x - rightStartX) / max(rightEndX - rightStartX, 1.0), 0.0, 1.0);
        right = f * f * (3.0 - 2.0 * f);
    }
    return max(left, right);
}

float4 tapH(float2 coord, float dx, float weight) {
    return (content.eval(clamp(coord - float2(dx, 0.0), crop.xy, crop.zw)) +
        content.eval(clamp(coord + float2(dx, 0.0), crop.xy, crop.zw))) * weight;
}

float4 blurH(float2 coord, float radius) {
    if (radius <= 0.001) {
        return content.eval(coord);
    }

    float4 result = content.eval(coord);
    float s = radius * 0.1;
    result += tapH(coord, s * 1.0, 0.9659666);
    result += tapH(coord, s * 2.0, 0.8706600);
    result += tapH(coord, s * 3.0, 0.7322481);
    result += tapH(coord, s * 4.0, 0.5746368);
    result += tapH(coord, s * 5.0, 0.4207764);
    result += tapH(coord, s * 6.0, 0.2874969);
    result += tapH(coord, s * 7.0, 0.1832919);
    result += tapH(coord, s * 8.0, 0.1090364);
    result += tapH(coord, s * 9.0, 0.0605249);
    result += tapH(coord, s * 10.0, 0.0313479);

    return result * 0.10557455;
}

half4 main(float2 coord) {
    float radius = blurRadius * getIntensity(coord.x);
    return half4(blurH(coord, radius));
}
"""

internal const val PROGRESSIVE_BLUR_HORIZONTAL_V_SKSL = """
uniform shader content;
uniform float blurRadius;
uniform float4 crop;
uniform float leftStartX;
uniform float leftEndX;
uniform float rightStartX;
uniform float rightEndX;

float getIntensity(float x) {
    float left = 0.0;
    if (leftEndX > leftStartX) {
        float f = clamp((leftEndX - x) / max(leftEndX - leftStartX, 1.0), 0.0, 1.0);
        left = f * f * (3.0 - 2.0 * f);
    }
    float right = 0.0;
    if (rightEndX > rightStartX) {
        float f = clamp((x - rightStartX) / max(rightEndX - rightStartX, 1.0), 0.0, 1.0);
        right = f * f * (3.0 - 2.0 * f);
    }
    return max(left, right);
}

float4 tapV(float2 coord, float dy, float weight) {
    return (content.eval(clamp(coord - float2(0.0, dy), crop.xy, crop.zw)) +
        content.eval(clamp(coord + float2(0.0, dy), crop.xy, crop.zw))) * weight;
}

float4 blurV(float2 coord, float radius) {
    if (radius <= 0.001) {
        return content.eval(coord);
    }

    float4 result = content.eval(coord);
    float s = radius * 0.1;
    result += tapV(coord, s * 1.0, 0.9659666);
    result += tapV(coord, s * 2.0, 0.8706600);
    result += tapV(coord, s * 3.0, 0.7322481);
    result += tapV(coord, s * 4.0, 0.5746368);
    result += tapV(coord, s * 5.0, 0.4207764);
    result += tapV(coord, s * 6.0, 0.2874969);
    result += tapV(coord, s * 7.0, 0.1832919);
    result += tapV(coord, s * 8.0, 0.1090364);
    result += tapV(coord, s * 9.0, 0.0605249);
    result += tapV(coord, s * 10.0, 0.0313479);

    return result * 0.10557455;
}

half4 main(float2 coord) {
    float radius = blurRadius * getIntensity(coord.x);
    return half4(blurV(coord, radius));
}
"""

// Vertical edge progressive blur (lyrics). The kernel is the same truncated Gaussian as before (sigma = 0.38 * radius,
// support +-radius, radius = blurRadius * smoothstep intensity); only the tap count per side adapts to the local radius:
//   taps = clamp(ceil(0.4 * radius + 1.2), 2, 10), tap k at k * radius / taps with weight exp(-k^2 * 3.462604 / taps^2).
// Every tap count keeps the same variance (~0.142 * radius^2), so blur strength is continuous when the count changes,
// and 0.4 * radius + 1.2 keeps comb aliasing of near-Nyquist detail under ~2%. Radius 21px (8dp at 2.625x) and above
// uses the previous 10-tap kernel exactly. Texture fetches per pass by radius (px): <=0.001: 1, <=2: 5, <=4.5: 7,
// <=7: 9, <=9.5: 11, <=12: 13, <=14.5: 15, <=17: 17, <=19.5: 19, above: 21 (was 21 whenever radius > 0.001).
// Offsets are never snapped, so the result does not rely on bilinear or nearest sampling. The radius depends on one
// axis only, so a row/column of pixels always takes the same branch. The shader text is generated once at class init.
private const val ADAPTIVE_BLUR_GAUSSIAN_EXPONENT = 3.462604
private const val ADAPTIVE_BLUR_MIN_TAPS = 2
private const val ADAPTIVE_BLUR_MAX_TAPS = 10

private const val VERTICAL_BLUR_PREAMBLE = """
uniform shader content;
uniform float blurRadius;
uniform float4 crop;
uniform float topStartY;
uniform float topEndY;
uniform float bottomStartY;
uniform float bottomEndY;

float getIntensity(float y) {
    float top = 0.0;
    if (topEndY > topStartY) {
        float f = clamp((topEndY - y) / max(topEndY - topStartY, 1.0), 0.0, 1.0);
        top = f * f * (3.0 - 2.0 * f);
    }
    float bottom = 0.0;
    if (bottomEndY > bottomStartY) {
        float f = clamp((y - bottomStartY) / max(bottomEndY - bottomStartY, 1.0), 0.0, 1.0);
        bottom = f * f * (3.0 - 2.0 * f);
    }
    return max(top, bottom);
}
"""

// Lyrics edge fade folded into the vertical pass (the last pass of the chain). It reproduces the former `fadingEdge`
// geometry exactly: two linear alpha ramps multiplied together, top 0 -> 1 over [0, fadeTopPx] and bottom 1 -> 0 over
// [H - fadeBottomPx, H], with H = crop.w (the layer height). Both lengths must be > 0 (callers guarantee it).
private const val LYRICS_FADE_FUSION_SKSL = """
uniform float fadeTopPx;
uniform float fadeBottomPx;

float lyricsFadeAlpha(float y) {
    float top = clamp(y / fadeTopPx, 0.0, 1.0);
    float bottom = 1.0 - clamp((y - (crop.w - fadeBottomPx)) / fadeBottomPx, 0.0, 1.0);
    return top * bottom;
}
"""

private fun skslFloat(value: Double): String = (round(value * 1e10) / 1e10).toString()

private fun adaptiveVerticalBlurSksl(
    horizontalPass: Boolean,
    fusedFade: Boolean = false,
): String {
    fun point(sign: String): String =
        if (horizontalPass) {
            "float2(clamp(coord.x $sign d, crop.x, crop.z), fixedCoord)"
        } else {
            "float2(fixedCoord, clamp(coord.y $sign d, crop.y, crop.w))"
        }
    val fixedExpression = if (horizontalPass) "clamp(coord.y, crop.y, crop.w)" else "clamp(coord.x, crop.x, crop.z)"
    return buildString {
        append(VERTICAL_BLUR_PREAMBLE)
        if (fusedFade) append(LYRICS_FADE_FUSION_SKSL)
        appendLine()
        appendLine("float4 tapPair(float2 coord, float fixedCoord, float d) {")
        appendLine("    return content.eval(${point("-")}) +")
        appendLine("        content.eval(${point("+")});")
        appendLine("}")
        appendLine()
        appendLine("float4 blurPass(float2 coord, float radius) {")
        appendLine("    if (radius <= 0.001) {")
        appendLine("        return content.eval(coord);")
        appendLine("    }")
        appendLine()
        appendLine("    float fixedCoord = $fixedExpression;")
        for (taps in ADAPTIVE_BLUR_MIN_TAPS..ADAPTIVE_BLUR_MAX_TAPS) {
            val raw =
                DoubleArray(taps + 1) { k ->
                    exp(-(k * k) * ADAPTIVE_BLUR_GAUSSIAN_EXPONENT / (taps * taps))
                }
            var norm = raw[0]
            for (k in 1..taps) norm += 2.0 * raw[k]
            val last = taps == ADAPTIVE_BLUR_MAX_TAPS
            val indent = if (last) "    " else "        "
            if (!last) appendLine("    if (radius <= ${skslFloat(2.5 * taps - 3.0)}) {")
            appendLine("${indent}float stepDist = radius * ${skslFloat(1.0 / taps)};")
            appendLine("${indent}float4 result = content.eval(coord) * ${skslFloat(raw[0] / norm)};")
            for (k in 1..taps) {
                val offset = if (k == 1) "stepDist" else "stepDist * $k.0"
                appendLine("${indent}result += tapPair(coord, fixedCoord, $offset) * ${skslFloat(raw[k] / norm)};")
            }
            appendLine("${indent}return result;")
            if (!last) appendLine("    }")
        }
        appendLine("}")
        appendLine()
        appendLine("half4 main(float2 coord) {")
        appendLine("    float radius = blurRadius * getIntensity(coord.y);")
        if (fusedFade) {
            appendLine("    return half4(blurPass(coord, radius)) * half(lyricsFadeAlpha(coord.y));")
        } else {
            appendLine("    return half4(blurPass(coord, radius));")
        }
        appendLine("}")
    }
}

internal val PROGRESSIVE_BLUR_VERTICAL_H_SKSL: String = adaptiveVerticalBlurSksl(horizontalPass = true)

internal val PROGRESSIVE_BLUR_VERTICAL_V_SKSL: String = adaptiveVerticalBlurSksl(horizontalPass = false)

// Same kernel as PROGRESSIVE_BLUR_VERTICAL_V_SKSL plus the fused lyrics edge fade (uniforms fadeTopPx, fadeBottomPx).
internal val PROGRESSIVE_BLUR_VERTICAL_V_FADED_SKSL: String =
    adaptiveVerticalBlurSksl(horizontalPass = false, fusedFade = true)

@Composable
expect fun Modifier.queueVerticalBlur(
    blurHeight: Dp = 95.dp,
    maxRadius: Dp = 20.dp,
    enabled: Boolean = true,
): Modifier

@Composable
expect fun Modifier.artworkHorizontalProgressiveBlur(
    leftStartFraction: Float = 0f,
    leftEndFraction: Float = 0f,
    rightStartFraction: Float = 0.80f,
    rightEndFraction: Float = 1.0f,
    maxRadius: Dp = 36.dp,
    enabled: Boolean = true,
): Modifier

@Composable
expect fun Modifier.artworkVerticalProgressiveBlur(
    topStartFraction: () -> Float = { 0f },
    topEndFraction: () -> Float = { 0f },
    bottomStartFraction: () -> Float = { 0.55f },
    bottomEndFraction: () -> Float = { 0.70f },
    maxRadius: Dp = 56.dp,
    enabled: Boolean = true,
): Modifier

/**
 * Lyrics edge fade plus vertical progressive blur. Where the platform can fold the fade into the blur's final pass
 * (see [lyricsFusedFadeProgressiveBlurOrNull]) one offscreen layer does both; otherwise this is exactly the former
 * `fadingEdge(...)` followed by [artworkVerticalProgressiveBlur] chain, including when [enabled] is false.
 */
@Composable
fun Modifier.lyricsFadeAndProgressiveBlur(
    fadeTop: Dp,
    fadeBottom: Dp,
    fadeBlendMode: BlendMode,
    topStartFraction: () -> Float,
    topEndFraction: () -> Float,
    bottomStartFraction: () -> Float,
    bottomEndFraction: () -> Float,
    maxRadius: Dp,
    enabled: Boolean,
): Modifier =
    lyricsFusedFadeProgressiveBlurOrNull(
        fadeTop = fadeTop,
        fadeBottom = fadeBottom,
        fadeBlendMode = fadeBlendMode,
        topStartFraction = topStartFraction,
        topEndFraction = topEndFraction,
        bottomStartFraction = bottomStartFraction,
        bottomEndFraction = bottomEndFraction,
        maxRadius = maxRadius,
        enabled = enabled,
    ) ?: fadingEdge(top = fadeTop, bottom = fadeBottom, blendMode = fadeBlendMode)
        .artworkVerticalProgressiveBlur(
            topStartFraction = topStartFraction,
            topEndFraction = topEndFraction,
            bottomStartFraction = bottomStartFraction,
            bottomEndFraction = bottomEndFraction,
            maxRadius = maxRadius,
            enabled = enabled,
        )

/** Returns the single-layer fade+blur modifier, or null when the platform or arguments need the unfused chain. */
@Composable
internal expect fun Modifier.lyricsFusedFadeProgressiveBlurOrNull(
    fadeTop: Dp,
    fadeBottom: Dp,
    fadeBlendMode: BlendMode,
    topStartFraction: () -> Float,
    topEndFraction: () -> Float,
    bottomStartFraction: () -> Float,
    bottomEndFraction: () -> Float,
    maxRadius: Dp,
    enabled: Boolean,
): Modifier?
