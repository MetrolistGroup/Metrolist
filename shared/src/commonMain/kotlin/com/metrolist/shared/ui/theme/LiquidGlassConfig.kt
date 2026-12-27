/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import com.metrolist.shared.settings.Settings

enum class LiquidGlassPreset {
    APPLE_DEFAULT,
    CLEAR_CRYSTAL,
    FROSTED_ICE,
    ULTRA_REFRACTIVE,
    AMOLED_SMOKED,
    MATERIAL_MINIMAL,
    CUSTOM,
}

enum class LiquidGlassQuality(
    val blurDownscale: Float,
    val spectralTaps: Int,
) {
    PERFORMANCE(blurDownscale = 0.25f, spectralTaps = 1),
    BALANCED(blurDownscale = 0.35f, spectralTaps = 3),
    ULTRA(blurDownscale = 0.50f, spectralTaps = 5),
}

enum class LiquidGlassLightBacking {
    AUTO,
    CRYSTAL_AIRY,
    RICH_FROSTED,
}

enum class LiquidGlassBevelProfile(
    val shaderId: Float,
) {
    CIRCLE(0f),
    SQUIRCLE(1f),
    LIP(2f),
    CONCAVE(3f),
}

/**
 * Snapshot of all user-tunable Liquid Glass optical, reflection, wave, and scope parameters.
 * Read directly from Compose state so sliders update the live preview and app at 60–120 Hz.
 */
@Immutable
data class LiquidGlassConfig(
    val enabled: Boolean = true,
    val preset: LiquidGlassPreset = LiquidGlassPreset.APPLE_DEFAULT,
    val quality: LiquidGlassQuality = LiquidGlassQuality.BALANCED,
    val lightBacking: LiquidGlassLightBacking = LiquidGlassLightBacking.AUTO,
    val opacity: Float = 0.42f,
    val blurDp: Float = 18f,
    val vibrancy: Float = 1.28f,
    val tintStrength: Float = 0.16f,
    val grain: Float = 0.18f,
    val refractionStrength: Float = 0.68f,
    val ior: Float = 1.45f,
    val bevelWidthDp: Float = 18f,
    val bevelProfile: LiquidGlassBevelProfile = LiquidGlassBevelProfile.SQUIRCLE,
    val dispersion: Float = 0.22f,
    val specularIntensity: Float = 0.78f,
    val specularSharpness: Float = 28f,
    val lightAngleDeg: Float = 315f,
    val gyroTiltEnabled: Boolean = true,
    val gyroSensitivity: Float = 0.65f,
    val fresnelGlow: Float = 0.52f,
    val causticDepth: Float = 0.34f,
    val waveRippleEnabled: Boolean = true,
    val waveStrength: Float = 0.55f,
    val waveSpeed: Float = 0.65f,
    val idleShimmerEnabled: Boolean = true,
    val shimmerIntensity: Float = 0.28f,
    val pressBounce: Float = 0.62f,
    val scrollAttenuation: Boolean = true,
    val scopeNavMiniPlayer: Boolean = true,
    val scopePlayer: Boolean = true,
    val scopeTopSearch: Boolean = true,
    val scopeCardsSettings: Boolean = true,
    val scopeDialogsSheets: Boolean = true,
)

/** Live normalized tilt vector (-1..1 on X/Y) from device orientation sensors, updated without recomposing content. */
val LocalLiquidGlassTilt = staticCompositionLocalOf { Offset.Zero }

fun Settings.currentLiquidGlassConfig(): LiquidGlassConfig =
    LiquidGlassConfig(
        enabled = liquidGlassEnabled,
        preset = liquidGlassPreset,
        quality = liquidGlassQuality,
        lightBacking = liquidGlassLightBacking,
        opacity = liquidGlassOpacity.coerceIn(0f, 1f),
        blurDp = liquidGlassBlurDp.coerceIn(0f, 40f),
        vibrancy = liquidGlassVibrancy.coerceIn(0.5f, 2.0f),
        tintStrength = liquidGlassTintStrength.coerceIn(0f, 0.6f),
        grain = liquidGlassGrain.coerceIn(0f, 1f),
        refractionStrength = liquidGlassRefractionStrength.coerceIn(0f, 1f),
        ior = liquidGlassIor.coerceIn(1.10f, 1.80f),
        bevelWidthDp = liquidGlassBevelWidthDp.coerceIn(4f, 36f),
        bevelProfile = liquidGlassBevelProfile,
        dispersion = liquidGlassDispersion.coerceIn(0f, 1f),
        specularIntensity = liquidGlassSpecularIntensity.coerceIn(0f, 1f),
        specularSharpness = liquidGlassSpecularSharpness.coerceIn(8f, 64f),
        lightAngleDeg = liquidGlassLightAngleDeg.coerceIn(0f, 360f),
        gyroTiltEnabled = liquidGlassGyroTiltEnabled,
        gyroSensitivity = liquidGlassGyroSensitivity.coerceIn(0f, 1f),
        fresnelGlow = liquidGlassFresnelGlow.coerceIn(0f, 1f),
        causticDepth = liquidGlassCausticDepth.coerceIn(0f, 1f),
        waveRippleEnabled = liquidGlassWaveRippleEnabled,
        waveStrength = liquidGlassWaveStrength.coerceIn(0f, 1f),
        waveSpeed = liquidGlassWaveSpeed.coerceIn(0.2f, 1.5f),
        idleShimmerEnabled = liquidGlassIdleShimmerEnabled,
        shimmerIntensity = liquidGlassShimmerIntensity.coerceIn(0f, 1f),
        pressBounce = liquidGlassPressBounce.coerceIn(0f, 1f),
        scrollAttenuation = liquidGlassScrollAttenuation,
        scopeNavMiniPlayer = liquidGlassScopeNavMiniPlayer,
        scopePlayer = liquidGlassScopePlayer,
        scopeTopSearch = liquidGlassScopeTopSearch,
        scopeCardsSettings = liquidGlassScopeCardsSettings,
        scopeDialogsSheets = liquidGlassScopeDialogsSheets,
    )

fun Settings.applyLiquidGlassPreset(preset: LiquidGlassPreset) {
    val target =
        when (preset) {
            LiquidGlassPreset.APPLE_DEFAULT -> {
                LiquidGlassConfig(preset = preset)
            }

            LiquidGlassPreset.CLEAR_CRYSTAL -> {
                LiquidGlassConfig(
                    preset = preset,
                    opacity = 0.24f,
                    blurDp = 8f,
                    vibrancy = 1.40f,
                    tintStrength = 0.08f,
                    grain = 0.08f,
                    refractionStrength = 0.85f,
                    ior = 1.54f,
                    bevelWidthDp = 22f,
                    bevelProfile = LiquidGlassBevelProfile.CIRCLE,
                    dispersion = 0.34f,
                    specularIntensity = 0.92f,
                    specularSharpness = 36f,
                    fresnelGlow = 0.65f,
                    causticDepth = 0.28f,
                )
            }

            LiquidGlassPreset.FROSTED_ICE -> {
                LiquidGlassConfig(
                    preset = preset,
                    opacity = 0.66f,
                    blurDp = 30f,
                    vibrancy = 1.18f,
                    tintStrength = 0.14f,
                    grain = 0.44f,
                    refractionStrength = 0.42f,
                    ior = 1.33f,
                    bevelWidthDp = 16f,
                    bevelProfile = LiquidGlassBevelProfile.SQUIRCLE,
                    dispersion = 0.10f,
                    specularIntensity = 0.62f,
                    specularSharpness = 18f,
                    fresnelGlow = 0.40f,
                    causticDepth = 0.42f,
                )
            }

            LiquidGlassPreset.ULTRA_REFRACTIVE -> {
                LiquidGlassConfig(
                    preset = preset,
                    quality = LiquidGlassQuality.ULTRA,
                    opacity = 0.30f,
                    blurDp = 12f,
                    vibrancy = 1.48f,
                    tintStrength = 0.14f,
                    grain = 0.12f,
                    refractionStrength = 1.0f,
                    ior = 1.68f,
                    bevelWidthDp = 28f,
                    bevelProfile = LiquidGlassBevelProfile.LIP,
                    dispersion = 0.52f,
                    specularIntensity = 0.96f,
                    specularSharpness = 42f,
                    fresnelGlow = 0.82f,
                    causticDepth = 0.50f,
                    waveStrength = 0.80f,
                    shimmerIntensity = 0.45f,
                )
            }

            LiquidGlassPreset.AMOLED_SMOKED -> {
                LiquidGlassConfig(
                    preset = preset,
                    opacity = 0.54f,
                    blurDp = 22f,
                    vibrancy = 1.32f,
                    tintStrength = 0.20f,
                    grain = 0.22f,
                    refractionStrength = 0.58f,
                    ior = 1.48f,
                    bevelWidthDp = 18f,
                    bevelProfile = LiquidGlassBevelProfile.SQUIRCLE,
                    dispersion = 0.18f,
                    specularIntensity = 0.68f,
                    specularSharpness = 30f,
                    fresnelGlow = 0.48f,
                    causticDepth = 0.58f,
                )
            }

            LiquidGlassPreset.MATERIAL_MINIMAL -> {
                LiquidGlassConfig(
                    preset = preset,
                    quality = LiquidGlassQuality.PERFORMANCE,
                    opacity = 0.78f,
                    blurDp = 12f,
                    vibrancy = 1.08f,
                    tintStrength = 0.22f,
                    grain = 0.0f,
                    refractionStrength = 0.16f,
                    ior = 1.20f,
                    bevelWidthDp = 10f,
                    bevelProfile = LiquidGlassBevelProfile.SQUIRCLE,
                    dispersion = 0.0f,
                    specularIntensity = 0.35f,
                    specularSharpness = 16f,
                    fresnelGlow = 0.18f,
                    causticDepth = 0.16f,
                    waveRippleEnabled = false,
                    idleShimmerEnabled = false,
                )
            }

            LiquidGlassPreset.CUSTOM -> {
                liquidGlassPreset = preset
                return
            }
        }
    liquidGlassEnabled = true
    liquidGlassPreset = preset
    liquidGlassQuality = target.quality
    liquidGlassLightBacking = target.lightBacking
    liquidGlassOpacity = target.opacity
    liquidGlassBlurDp = target.blurDp
    liquidGlassVibrancy = target.vibrancy
    liquidGlassTintStrength = target.tintStrength
    liquidGlassGrain = target.grain
    liquidGlassRefractionStrength = target.refractionStrength
    liquidGlassIor = target.ior
    liquidGlassBevelWidthDp = target.bevelWidthDp
    liquidGlassBevelProfile = target.bevelProfile
    liquidGlassDispersion = target.dispersion
    liquidGlassSpecularIntensity = target.specularIntensity
    liquidGlassSpecularSharpness = target.specularSharpness
    liquidGlassLightAngleDeg = target.lightAngleDeg
    liquidGlassGyroTiltEnabled = target.gyroTiltEnabled
    liquidGlassGyroSensitivity = target.gyroSensitivity
    liquidGlassFresnelGlow = target.fresnelGlow
    liquidGlassCausticDepth = target.causticDepth
    liquidGlassWaveRippleEnabled = target.waveRippleEnabled
    liquidGlassWaveStrength = target.waveStrength
    liquidGlassWaveSpeed = target.waveSpeed
    liquidGlassIdleShimmerEnabled = target.idleShimmerEnabled
    liquidGlassShimmerIntensity = target.shimmerIntensity
    liquidGlassPressBounce = target.pressBounce
    liquidGlassScrollAttenuation = target.scrollAttenuation
}

fun Settings.resetLiquidGlassSettings() {
    applyLiquidGlassPreset(LiquidGlassPreset.APPLE_DEFAULT)
    liquidGlassScopeNavMiniPlayer = true
    liquidGlassScopePlayer = true
    liquidGlassScopeTopSearch = true
    liquidGlassScopeCardsSettings = true
    liquidGlassScopeDialogsSheets = true
}
