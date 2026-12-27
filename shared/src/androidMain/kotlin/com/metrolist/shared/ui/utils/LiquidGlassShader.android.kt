/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.utils

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.shared.ui.theme.LiquidGlassConfig
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import androidx.compose.ui.graphics.RenderEffect as ComposeRenderEffect

@Composable
actual fun Modifier.liquidGlassLens(
    cornerRadius: Dp,
    rimWidth: Dp,
    refraction: Dp,
    dispersion: Dp,
    enabled: Boolean,
): Modifier {
    if (!enabled) return this
    val synthetic =
        LiquidGlassConfig(
            enabled = true,
            blurDp = 0f,
            bevelWidthDp = rimWidth.value.coerceAtLeast(4f),
            refractionStrength = (refraction.value / 12f).coerceIn(0f, 1f),
            dispersion = (dispersion.value / 4f).coerceIn(0f, 1f),
        )
    return liquidGlassOpticalEffect(
        config = synthetic,
        cornerRadius = cornerRadius,
        darkBackdrop = true,
        tintColor = Color.Transparent,
        enabled = true,
    )
}

@Composable
actual fun Modifier.liquidGlassOpticalEffect(
    config: LiquidGlassConfig,
    cornerRadius: Dp,
    darkBackdrop: Boolean,
    tintColor: Color,
    tilt: Offset,
    touchPos: Offset,
    rippleTime: Float,
    shimmerPhase: Float,
    blurScale: Float,
    enabled: Boolean,
): Modifier {
    if (!enabled || !config.enabled) return this
    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
            liquidGlassOpticalTiramisu(
                config = config,
                cornerRadius = cornerRadius,
                darkBackdrop = darkBackdrop,
                tintColor = tintColor,
                tilt = tilt,
                touchPos = touchPos,
                rippleTime = rippleTime,
                shimmerPhase = shimmerPhase,
                blurScale = blurScale,
            )
        }

        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            liquidGlassOpticalSnowCone(
                blurDp = (config.blurDp * blurScale).coerceIn(0f, 40f).dp,
            )
        }

        else -> {
            this
        }
    }
}

@RequiresApi(Build.VERSION_CODES.S)
@Composable
private fun Modifier.liquidGlassOpticalSnowCone(blurDp: Dp): Modifier {
    val density = LocalDensity.current
    val radiusPx = with(density) { blurDp.toPx() }
    if (radiusPx < 0.5f) return this
    val effect =
        remember(radiusPx) {
            RenderEffect
                .createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP)
                .asComposeRenderEffect()
        }
    return graphicsLayer {
        renderEffect = effect
        clip = true
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun Modifier.liquidGlassOpticalTiramisu(
    config: LiquidGlassConfig,
    cornerRadius: Dp,
    darkBackdrop: Boolean,
    tintColor: Color,
    tilt: Offset,
    touchPos: Offset,
    rippleTime: Float,
    shimmerPhase: Float,
    blurScale: Float,
): Modifier {
    val density = LocalDensity.current
    val shader = remember { runCatching { RuntimeShader(LIQUID_GLASS_FUSED_SKSL) }.getOrNull() } ?: return this
    val cache = remember(shader) { LiquidGlassFusedEffectCache(shader) }
    val cornerRadiusPx = with(density) { cornerRadius.toPx() }
    val bevelWidthPx = with(density) { config.bevelWidthDp.dp.toPx() }
    val blurRadiusPx = with(density) { (config.blurDp * blurScale).coerceIn(0f, 40f).dp.toPx() }

    val angleRad = config.lightAngleDeg * (PI / 180.0)
    val tiltFactor = if (config.gyroTiltEnabled) config.gyroSensitivity * 0.85f else 0f
    val rawLx = cos(angleRad).toFloat() + tilt.x * tiltFactor
    val rawLy = sin(angleRad).toFloat() + tilt.y * tiltFactor
    val lLen =
        hypot(rawLx.toDouble(), rawLy.toDouble())
            .toFloat()
            .coerceAtLeast(0.001f)
    val lx = rawLx / lLen
    val ly = rawLy / lLen

    return graphicsLayer {
        val w = size.width
        val h = size.height
        if (w > 1f && h > 1f) {
            renderEffect =
                cache.get(
                    width = w,
                    height = h,
                    cornerRadiusPx = cornerRadiusPx,
                    bevelWidthPx = bevelWidthPx,
                    blurRadiusPx = blurRadiusPx,
                    bevelProfile = config.bevelProfile.shaderId,
                    refractionStrength = config.refractionStrength,
                    ior = config.ior,
                    dispersion = config.dispersion,
                    spectralTaps = config.quality.spectralTaps.toFloat(),
                    specularIntensity = config.specularIntensity,
                    specularSharpness = config.specularSharpness,
                    lightX = lx,
                    lightY = ly,
                    fresnelGlow = config.fresnelGlow,
                    causticDepth = config.causticDepth,
                    vibrancy = config.vibrancy,
                    tintR = tintColor.red,
                    tintG = tintColor.green,
                    tintB = tintColor.blue,
                    tintStrength = if (tintColor.alpha > 0.01f) config.tintStrength else 0f,
                    grainAmount = config.grain,
                    touchX = touchPos.x,
                    touchY = touchPos.y,
                    rippleTime = if (config.waveRippleEnabled) rippleTime else 0f,
                    waveStrength = config.waveStrength,
                    waveSpeed = config.waveSpeed,
                    shimmerPhase = shimmerPhase,
                    shimmerIntensity = if (config.idleShimmerEnabled) config.shimmerIntensity else 0f,
                    darkMode = if (darkBackdrop) 1f else 0f,
                )
        }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class LiquidGlassFusedEffectCache(
    private val shader: RuntimeShader,
) {
    private var lastKey = 0L
    private var lastBlurPx = Float.NaN
    private var lastWidth = Float.NaN
    private var lastHeight = Float.NaN
    private var lastTouchX = Float.NaN
    private var lastTouchY = Float.NaN
    private var lastRipple = Float.NaN
    private var lastShimmer = Float.NaN
    private var lastLightX = Float.NaN
    private var lastLightY = Float.NaN
    private var cached: ComposeRenderEffect? = null

    @Suppress("LongParameterList")
    fun get(
        width: Float,
        height: Float,
        cornerRadiusPx: Float,
        bevelWidthPx: Float,
        blurRadiusPx: Float,
        bevelProfile: Float,
        refractionStrength: Float,
        ior: Float,
        dispersion: Float,
        spectralTaps: Float,
        specularIntensity: Float,
        specularSharpness: Float,
        lightX: Float,
        lightY: Float,
        fresnelGlow: Float,
        causticDepth: Float,
        vibrancy: Float,
        tintR: Float,
        tintG: Float,
        tintB: Float,
        tintStrength: Float,
        grainAmount: Float,
        touchX: Float,
        touchY: Float,
        rippleTime: Float,
        waveStrength: Float,
        waveSpeed: Float,
        shimmerPhase: Float,
        shimmerIntensity: Float,
        darkMode: Float,
    ): ComposeRenderEffect {
        var key = 17L
        key = 31L * key + cornerRadiusPx.toBits()
        key = 31L * key + bevelWidthPx.toBits()
        key = 31L * key + bevelProfile.toBits()
        key = 31L * key + refractionStrength.toBits()
        key = 31L * key + ior.toBits()
        key = 31L * key + dispersion.toBits()
        key = 31L * key + spectralTaps.toBits()
        key = 31L * key + specularIntensity.toBits()
        key = 31L * key + specularSharpness.toBits()
        key = 31L * key + fresnelGlow.toBits()
        key = 31L * key + causticDepth.toBits()
        key = 31L * key + vibrancy.toBits()
        key = 31L * key + tintR.toBits()
        key = 31L * key + tintG.toBits()
        key = 31L * key + tintB.toBits()
        key = 31L * key + tintStrength.toBits()
        key = 31L * key + grainAmount.toBits()
        key = 31L * key + waveStrength.toBits()
        key = 31L * key + waveSpeed.toBits()
        key = 31L * key + shimmerIntensity.toBits()
        key = 31L * key + darkMode.toBits()

        val current = cached
        if (current != null &&
            lastKey == key &&
            lastBlurPx == blurRadiusPx &&
            lastWidth == width &&
            lastHeight == height &&
            lastTouchX == touchX &&
            lastTouchY == touchY &&
            lastRipple == rippleTime &&
            lastShimmer == shimmerPhase &&
            lastLightX == lightX &&
            lastLightY == lightY
        ) {
            return current
        }

        lastKey = key
        lastBlurPx = blurRadiusPx
        lastWidth = width
        lastHeight = height
        lastTouchX = touchX
        lastTouchY = touchY
        lastRipple = rippleTime
        lastShimmer = shimmerPhase
        lastLightX = lightX
        lastLightY = lightY

        shader.setFloatUniform("resolution", width, height)
        shader.setFloatUniform("cornerRadius", cornerRadiusPx)
        shader.setFloatUniform("bevelWidth", bevelWidthPx)
        shader.setFloatUniform("bevelProfile", bevelProfile)
        shader.setFloatUniform("refractionStrength", refractionStrength)
        shader.setFloatUniform("ior", ior)
        shader.setFloatUniform("dispersion", dispersion)
        shader.setFloatUniform("spectralTaps", spectralTaps)
        shader.setFloatUniform("specularIntensity", specularIntensity)
        shader.setFloatUniform("specularSharpness", specularSharpness)
        shader.setFloatUniform("lightDir", lightX, lightY)
        shader.setFloatUniform("fresnelGlow", fresnelGlow)
        shader.setFloatUniform("causticDepth", causticDepth)
        shader.setFloatUniform("vibrancy", vibrancy)
        shader.setFloatUniform("tintColor", tintR, tintG, tintB)
        shader.setFloatUniform("tintStrength", tintStrength)
        shader.setFloatUniform("grainAmount", grainAmount)
        shader.setFloatUniform("touchPos", touchX, touchY)
        shader.setFloatUniform("rippleTime", rippleTime)
        shader.setFloatUniform("waveStrength", waveStrength)
        shader.setFloatUniform("waveSpeed", waveSpeed)
        shader.setFloatUniform("shimmerPhase", shimmerPhase)
        shader.setFloatUniform("shimmerIntensity", shimmerIntensity)
        shader.setFloatUniform("darkMode", darkMode)

        val shaderEffect = RenderEffect.createRuntimeShaderEffect(shader, "content")
        val finalEffect =
            if (blurRadiusPx >= 0.5f) {
                val blurEffect = RenderEffect.createBlurEffect(blurRadiusPx, blurRadiusPx, Shader.TileMode.CLAMP)
                RenderEffect.createChainEffect(shaderEffect, blurEffect)
            } else {
                shaderEffect
            }
        return finalEffect.asComposeRenderEffect().also { cached = it }
    }
}
