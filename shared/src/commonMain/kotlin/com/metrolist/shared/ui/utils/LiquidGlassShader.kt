/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.utils

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.shared.ui.theme.LiquidGlassConfig

/**
 * Shared single-pass fused AGSL/SkSL optical shader for Apple Liquid Glass surfaces.
 *
 * Combines:
 * - Analytical rounded-box SDF and 4 physical bevel height profiles (Circle, Squircle, Lip, Concave)
 * - Snell's-law refraction displacement with configurable IOR
 * - 1-tap / 3-tap RGB / 5-tap spectral chromatic dispersion
 * - Dual-lobe Blinn-Phong specular highlights + Schlick Fresnel rim glow driven by static light angle + gyro tilt
 * - Touch water-drop refraction wave ripple and subtle idle caustic shimmer
 * - Vibrancy saturation, subtle tint wash, inner caustic depth shadow, and procedural micro-grain
 */
internal const val LIQUID_GLASS_FUSED_SKSL = """
uniform shader content;
uniform float2 resolution;
uniform float cornerRadius;
uniform float bevelWidth;
uniform float bevelProfile;
uniform float refractionStrength;
uniform float ior;
uniform float dispersion;
uniform float spectralTaps;
uniform float specularIntensity;
uniform float specularSharpness;
uniform float2 lightDir;
uniform float fresnelGlow;
uniform float causticDepth;
uniform float vibrancy;
uniform float3 tintColor;
uniform float tintStrength;
uniform float grainAmount;
uniform float2 touchPos;
uniform float rippleTime;
uniform float waveStrength;
uniform float waveSpeed;
uniform float shimmerPhase;
uniform float shimmerIntensity;
uniform float darkMode;

float roundedBoxSdf(float2 p, float2 halfSize, float radius) {
    float2 q = abs(p) - halfSize + float2(radius);
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
}

float2 roundedBoxNormal(float2 p, float2 halfSize, float radius) {
    float2 q = abs(p) - halfSize + float2(radius);
    float2 outside = max(q, 0.0);
    float outsideLen = length(outside);
    float2 grad;
    if (outsideLen > 0.001) {
        grad = outside / outsideLen;
    } else {
        grad = (q.x > q.y) ? float2(1.0, 0.0) : float2(0.0, 1.0);
    }
    return float2(p.x < 0.0 ? -grad.x : grad.x, p.y < 0.0 ? -grad.y : grad.y);
}

// Returns bevel height slope dH/dt in [0..~2.5] where t=0 is outer rim and t=1 is flat interior.
float bevelSlope(float t, float profileId) {
    float u = clamp(t, 0.0, 1.0);
    if (profileId < 0.5) {
        // CIRCLE: spherical quarter-arc meniscus
        float s = clamp(1.0 - u, 0.0, 0.992);
        return s / sqrt(max(1.0 - s * s, 0.04));
    } else if (profileId < 1.5) {
        // SQUIRCLE: superellipse Apple-calibrated curve
        float s = clamp(1.0 - u, 0.0, 0.99);
        return pow(max(s, 0.001), 2.1) * 1.45;
    } else if (profileId < 2.5) {
        // LIP: crisp double-ridge raised rim
        float peak = exp(-pow((u - 0.16) / 0.14, 2.0));
        float tail = (1.0 - u) * 0.45;
        return peak * 1.7 + tail;
    } else {
        // CONCAVE: inward-curving lens well
        float s = clamp(1.0 - u, 0.0, 0.99);
        return -pow(max(s, 0.001), 1.65) * 1.25;
    }
}

float hash12(float2 p) {
    float3 p3 = fract(float3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

half3 sampleColor(float2 coord, float2 maxCoord) {
    return content.eval(clamp(coord, float2(0.0), maxCoord)).rgb;
}

half4 main(float2 coord) {
    float2 safeRes = max(resolution, float2(2.0));
    float2 halfSize = safeRes * 0.5;
    float2 maxCoord = safeRes - float2(1.0);
    float2 centered = coord - halfSize;
    float r = clamp(cornerRadius, 0.0, min(halfSize.x, halfSize.y));
    float d = roundedBoxSdf(centered, halfSize, r);

    // Soft interior distance normalized across the bevel band.
    float bw = max(bevelWidth, 1.0);
    float t = clamp(-d / bw, 0.0, 1.0);
    float edgeMask = 1.0 - t;
    float smoothEdge = edgeMask * edgeMask * (3.0 - 2.0 * edgeMask);

    float2 n2 = roundedBoxNormal(centered, halfSize, r);
    float slope = bevelSlope(t, bevelProfile);

    // Snell's-law approximation: refraction offset scales with (1 - 1/n) * slope.
    float eta = 1.0 - (1.0 / max(ior, 1.02));
    float baseShift = refractionStrength * eta * bw * 0.85 * slope;
    float2 refrOffset = -n2 * baseShift;

    // Interactive water-drop refraction wave from the touch point.
    float waveGlint = 0.0;
    if (rippleTime > 0.001 && rippleTime < 1.35 && waveStrength > 0.001) {
        float2 toTouch = coord - touchPos;
        float dist = length(toTouch);
        float maxDim = max(safeRes.x, safeRes.y);
        float radius = rippleTime * maxDim * (0.45 + 0.55 * waveSpeed);
        float ringWidth = max(bw * 1.4, 22.0);
        float env = exp(-pow((dist - radius) / ringWidth, 2.0));
        float decay = pow(clamp(1.0 - rippleTime / 1.35, 0.0, 1.0), 1.45);
        float osc = sin((dist - radius) * 0.19);
        float2 rDir = dist > 0.5 ? (toTouch / dist) : float2(0.0, 1.0);
        float waveMag = osc * env * decay * waveStrength * 14.0;
        refrOffset += rDir * waveMag;
        waveGlint = max(osc, 0.0) * env * decay * waveStrength * 0.24;
    }

    // Subtle calm idle caustic shimmer travelling along the bezel.
    float shimmer = 0.0;
    if (shimmerIntensity > 0.001) {
        float diag = (coord.x + coord.y * 0.65) / max(safeRes.x + safeRes.y, 1.0);
        float wave = sin((diag * 6.2831853) - shimmerPhase);
        shimmer = pow(max(wave * 0.5 + 0.5, 0.001), 4.0) * smoothEdge * shimmerIntensity * 0.14;
    }

    // Chromatic dispersion: 1-tap, 3-tap RGB, or 5-tap spectral prism.
    float dispPx = dispersion * bw * 0.14 * smoothEdge * abs(refractionStrength);
    half3 refracted;
    if (spectralTaps < 1.5 || dispPx < 0.08) {
        refracted = sampleColor(coord + refrOffset, maxCoord);
    } else if (spectralTaps < 3.5) {
        half3 cR = sampleColor(coord + refrOffset + n2 * dispPx, maxCoord);
        half3 cG = sampleColor(coord + refrOffset, maxCoord);
        half3 cB = sampleColor(coord + refrOffset - n2 * dispPx, maxCoord);
        refracted = half3(cR.r, cG.g, cB.b);
    } else {
        half3 cR  = sampleColor(coord + refrOffset + n2 * (dispPx * 1.15), maxCoord);
        half3 cY  = sampleColor(coord + refrOffset + n2 * (dispPx * 0.55), maxCoord);
        half3 cG  = sampleColor(coord + refrOffset, maxCoord);
        half3 cC  = sampleColor(coord + refrOffset - n2 * (dispPx * 0.55), maxCoord);
        half3 cB  = sampleColor(coord + refrOffset - n2 * (dispPx * 1.15), maxCoord);
        half rCh = cR.r * 0.68h + cY.r * 0.32h;
        half gCh = cY.g * 0.24h + cG.g * 0.52h + cC.g * 0.24h;
        half bCh = cC.b * 0.32h + cB.b * 0.68h;
        refracted = half3(rCh, gCh, bCh);
    }

    // Optical vibrancy saturation boost + subtle tint wash.
    half luma = dot(refracted, half3(0.299h, 0.587h, 0.114h));
    half3 color = mix(half3(luma), refracted, half(vibrancy));
    color = mix(color, half3(tintColor), half(tintStrength));

    // Construct 3D surface normal from SDF gradient and bevel slope for ray-traced specular + Fresnel.
    float3 n3 = normalize(float3(n2.x * slope * 0.85, n2.y * slope * 0.85, 1.0));
    float3 v3 = float3(0.0, 0.0, 1.0);
    float3 l3 = normalize(float3(lightDir.x, lightDir.y, 0.78));
    float3 h3 = normalize(l3 + v3);
    float3 lBack = normalize(float3(-lightDir.x, -lightDir.y, 0.62));
    float3 hBack = normalize(lBack + v3);

    // Dual-lobe Blinn-Phong specular (key skylight + opposite ambient bounce).
    float specKey = pow(max(dot(n3, h3), 0.001), specularSharpness);
    float specBounce = pow(max(dot(n3, hBack), 0.001), max(specularSharpness * 0.55, 6.0)) * 0.42;
    float spec = (specKey + specBounce) * specularIntensity * smoothEdge;

    // Schlick Fresnel grazing reflection along the curved rim.
    float nDotV = clamp(dot(n3, v3), 0.0, 1.0);
    float fresnel = pow(max(1.0 - nDotV, 0.001), 3.0) * fresnelGlow * smoothEdge;

    // Subtle internal caustic depth band just inside the rim.
    float causticBand = exp(-pow((t - 0.55) / 0.30, 2.0)) * smoothEdge;
    float darkFactor = mix(0.045, 0.16, darkMode);
    float innerShadow = causticBand * causticDepth * darkFactor;

    // Crisp outer-edge glint scaled softly in Light Mode to avoid washing out ink.
    float highlightGain = mix(0.55, 0.92, darkMode);
    half highlight = half((spec * 0.72 + fresnel * 0.48 + shimmer + waveGlint) * highlightGain);
    color = color * half(1.0 - innerShadow) + half3(highlight);

    // Ultra-fine procedural micro-grain for physical frosted glass texture.
    if (grainAmount > 0.001) {
        float noise = (hash12(coord) - 0.5) * 0.055 * grainAmount;
        color += half3(half(noise));
    }

    half4 srcAlpha = content.eval(coord);
    return half4(clamp(color, half3(0.0h), half3(1.0h)), srcAlpha.a);
}
"""

/**
 * Backward-compatible lens modifier used by existing call sites.
 */
@Composable
expect fun Modifier.liquidGlassLens(
    cornerRadius: Dp = 32.dp,
    rimWidth: Dp = 20.dp,
    refraction: Dp = 8.dp,
    dispersion: Dp = 1.6.dp,
    enabled: Boolean = true,
): Modifier

/**
 * Full fused optical effect driven by [LiquidGlassConfig], device tilt, optional touch ripple,
 * and idle shimmer phase. Uses downsampled blur chained into the fused FP16 AGSL shader on
 * Android 13+, falling back to native blur on Android 12 and clean no-op on older platforms.
 */
@Composable
expect fun Modifier.liquidGlassOpticalEffect(
    config: LiquidGlassConfig,
    cornerRadius: Dp,
    darkBackdrop: Boolean,
    tintColor: Color,
    tilt: Offset = Offset.Zero,
    touchPos: Offset = Offset.Zero,
    rippleTime: Float = 0f,
    shimmerPhase: Float = 0f,
    blurScale: Float = 1f,
    enabled: Boolean = true,
): Modifier
