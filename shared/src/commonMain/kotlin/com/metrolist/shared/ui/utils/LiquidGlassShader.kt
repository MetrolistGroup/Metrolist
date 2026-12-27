/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.utils

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Shared AGSL/SkSL edge-lensing and subtle chromatic dispersion shader applied to blurred media
 * layers (such as the MiniPlayer backdrop) so light visibly bends along curved glass edges while
 * keeping foreground typography and icons razor-sharp.
 */
internal const val LIQUID_GLASS_LENS_SKSL = """
uniform shader content;
uniform float2 resolution;
uniform float cornerRadius;
uniform float rimWidth;
uniform float refraction;
uniform float dispersion;

float roundedBoxSdf(float2 p, float2 halfSize, float radius) {
    float2 q = abs(p) - halfSize + float2(radius);
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
}

half4 main(float2 coord) {
    float2 halfSize = resolution * 0.5;
    float2 centered = coord - halfSize;
    float r = clamp(cornerRadius, 0.0, min(halfSize.x, halfSize.y));
    float d = roundedBoxSdf(centered, halfSize, r);

    // Measure proximity to the curved rim where optical lensing is strongest.
    float edgeBand = clamp(1.0 + d / max(rimWidth, 1.0), 0.0, 1.0);
    float lensWeight = edgeBand * edgeBand * (3.0 - 2.0 * edgeBand);

    float len = max(length(centered), 0.001);
    float2 dir = centered / len;
    float shift = refraction * lensWeight;
    float2 maxCoord = max(resolution - float2(1.0), float2(1.0));

    // Chromatic dispersion separates R/G/B slightly along the curved bezel.
    float2 pR = clamp(coord - dir * (shift + dispersion * lensWeight), float2(0.0), maxCoord);
    float2 pG = clamp(coord - dir * shift, float2(0.0), maxCoord);
    float2 pB = clamp(coord - dir * (shift - dispersion * lensWeight), float2(0.0), maxCoord);

    half4 cR = content.eval(pR);
    half4 cG = content.eval(pG);
    half4 cB = content.eval(pB);

    // Gentle vibrancy boost inside the glass volume matches Apple's optical lens look.
    half3 refracted = half3(cR.r, cG.g, cB.b);
    half luma = dot(refracted, half3(0.299, 0.587, 0.114));
    half3 vibrant = clamp(mix(half3(luma), refracted, 1.24), half3(0.0), half3(1.0));

    // Subtle directional rim highlight concentrated along the upper-left bevel.
    float lightAlign = clamp(dot(-dir, normalize(float2(-0.72, -0.69))), 0.0, 1.0);
    float glint = pow(lensWeight, 2.2) * (0.04 + 0.14 * lightAlign);
    return half4(clamp(vibrant + half3(glint), half3(0.0), half3(1.0)), cG.a);
}
"""

@Composable
expect fun Modifier.liquidGlassLens(
    cornerRadius: Dp = 32.dp,
    rimWidth: Dp = 20.dp,
    refraction: Dp = 8.dp,
    dispersion: Dp = 1.6.dp,
    enabled: Boolean = true,
): Modifier
