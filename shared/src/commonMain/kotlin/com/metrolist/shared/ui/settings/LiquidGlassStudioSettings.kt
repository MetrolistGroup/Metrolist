/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:Suppress("FunctionName", "ktlint:standard:no-wildcard-imports")

package com.metrolist.shared.ui.settings

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.*
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.theme.LiquidGlassBackdropLayer
import com.metrolist.shared.ui.theme.LiquidGlassBevelProfile
import com.metrolist.shared.ui.theme.LiquidGlassLightBacking
import com.metrolist.shared.ui.theme.LiquidGlassPreset
import com.metrolist.shared.ui.theme.LiquidGlassQuality
import com.metrolist.shared.ui.theme.LiquidGlassTokens
import com.metrolist.shared.ui.theme.LiquidGlassVariant
import com.metrolist.shared.ui.theme.LocalLiquidGlassTilt
import com.metrolist.shared.ui.theme.applyLiquidGlassPreset
import com.metrolist.shared.ui.theme.currentLiquidGlassConfig
import com.metrolist.shared.ui.theme.liquidGlassBackdropSource
import com.metrolist.shared.ui.theme.liquidGlassPress
import com.metrolist.shared.ui.theme.liquidGlassRim
import com.metrolist.shared.ui.theme.liquidGlassRippleTrigger
import com.metrolist.shared.ui.theme.rememberLiquidGlassBackdrop
import com.metrolist.shared.ui.theme.rememberLiquidGlassRippleState
import com.metrolist.shared.ui.theme.rememberReducedMotion
import com.metrolist.shared.ui.theme.resetLiquidGlassSettings
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
internal fun SettingsUiRegistryBuilder.registerLiquidGlassStudioPage(host: SharedSettingsHost) {
    val settings = Settings.shared
    val config = settings.currentLiquidGlassConfig()
    val glassEnabled = config.enabled

    val presetChoices =
        listOf(
            SettingsChoice(LiquidGlassPreset.APPLE_DEFAULT.name, stringResource(Res.string.glass_preset_apple_default)),
            SettingsChoice(LiquidGlassPreset.CLEAR_CRYSTAL.name, stringResource(Res.string.glass_preset_clear_crystal)),
            SettingsChoice(LiquidGlassPreset.FROSTED_ICE.name, stringResource(Res.string.glass_preset_frosted_ice)),
            SettingsChoice(LiquidGlassPreset.ULTRA_REFRACTIVE.name, stringResource(Res.string.glass_preset_ultra_refractive)),
            SettingsChoice(LiquidGlassPreset.AMOLED_SMOKED.name, stringResource(Res.string.glass_preset_amoled_smoked)),
            SettingsChoice(LiquidGlassPreset.MATERIAL_MINIMAL.name, stringResource(Res.string.glass_preset_material_minimal)),
            SettingsChoice(LiquidGlassPreset.CUSTOM.name, stringResource(Res.string.glass_preset_custom)),
        )
    val qualityChoices =
        listOf(
            SettingsChoice(LiquidGlassQuality.PERFORMANCE.name, stringResource(Res.string.glass_quality_performance)),
            SettingsChoice(LiquidGlassQuality.BALANCED.name, stringResource(Res.string.glass_quality_balanced)),
            SettingsChoice(LiquidGlassQuality.ULTRA.name, stringResource(Res.string.glass_quality_ultra)),
        )
    val lightBackingChoices =
        listOf(
            SettingsChoice(LiquidGlassLightBacking.AUTO.name, stringResource(Res.string.glass_light_backing_auto)),
            SettingsChoice(LiquidGlassLightBacking.CRYSTAL_AIRY.name, stringResource(Res.string.glass_light_backing_crystal)),
            SettingsChoice(LiquidGlassLightBacking.RICH_FROSTED.name, stringResource(Res.string.glass_light_backing_rich)),
        )
    val bevelChoices =
        listOf(
            SettingsChoice(LiquidGlassBevelProfile.CIRCLE.name, stringResource(Res.string.glass_bevel_circle)),
            SettingsChoice(LiquidGlassBevelProfile.SQUIRCLE.name, stringResource(Res.string.glass_bevel_squircle)),
            SettingsChoice(LiquidGlassBevelProfile.LIP.name, stringResource(Res.string.glass_bevel_lip)),
            SettingsChoice(LiquidGlassBevelProfile.CONCAVE.name, stringResource(Res.string.glass_bevel_concave)),
        )

    fun markCustom() {
        if (settings.liquidGlassPreset != LiquidGlassPreset.CUSTOM) {
            settings.liquidGlassPreset = LiquidGlassPreset.CUSTOM
        }
    }

    page(
        id = SettingsPageId.LIQUID_GLASS,
        title = stringResource(Res.string.glass_studio_title),
        icon = MetrolistIcons.Outlined.AutoAwesome,
        tone = SettingsTone.BLUE,
        subtitle = stringResource(Res.string.glass_studio_summary),
        searchTerms = listOf("liquid", "glass", "transparency", "blur", "refraction", "reflection", "wave", "background", "logo"),
    ) {
        group("preview", stringResource(Res.string.glass_studio_live_preview)) {
            custom(
                id = "livePreview",
                title = stringResource(Res.string.glass_studio_live_preview),
                description = stringResource(Res.string.glass_studio_live_preview_hint),
            ) { _ ->
                LiquidGlassLivePreviewCard()
            }
            switch(
                id = "glassEnabled",
                title = stringResource(Res.string.glass_studio_enable),
                description = stringResource(Res.string.glass_studio_enable_description),
                checked = settings.liquidGlassEnabled,
            ) { settings.liquidGlassEnabled = it }
        }

        group("presets", stringResource(Res.string.glass_studio_group_general)) {
            choice(
                id = "glassPreset",
                title = stringResource(Res.string.glass_studio_preset),
                valueLabel = presetChoices.firstOrNull { it.id == settings.liquidGlassPreset.name }?.label,
                choices = presetChoices,
                selectedChoiceId = settings.liquidGlassPreset.name,
                enabled = glassEnabled,
            ) { id ->
                settings.applyLiquidGlassPreset(LiquidGlassPreset.valueOf(id))
            }
            choice(
                id = "glassQuality",
                title = stringResource(Res.string.glass_quality_mode),
                valueLabel = qualityChoices.firstOrNull { it.id == settings.liquidGlassQuality.name }?.label,
                choices = qualityChoices,
                selectedChoiceId = settings.liquidGlassQuality.name,
                enabled = glassEnabled,
            ) { id ->
                settings.liquidGlassQuality = LiquidGlassQuality.valueOf(id)
                markCustom()
            }
            choice(
                id = "glassLightBacking",
                title = stringResource(Res.string.glass_light_backing),
                valueLabel = lightBackingChoices.firstOrNull { it.id == settings.liquidGlassLightBacking.name }?.label,
                choices = lightBackingChoices,
                selectedChoiceId = settings.liquidGlassLightBacking.name,
                enabled = glassEnabled,
            ) { id ->
                settings.liquidGlassLightBacking = LiquidGlassLightBacking.valueOf(id)
                markCustom()
            }
        }

        group("optics", stringResource(Res.string.glass_studio_group_optics)) {
            slider(
                id = "glassOpacity",
                title = stringResource(Res.string.glass_transparency),
                value = settings.liquidGlassOpacity,
                range = 0.05f..0.95f,
                steps = 0,
                valueLabel = "${(settings.liquidGlassOpacity * 100f).roundToInt()}%",
                enabled = glassEnabled,
            ) {
                settings.liquidGlassOpacity = it
                markCustom()
            }
            slider(
                id = "glassBlur",
                title = stringResource(Res.string.glass_blur_radius),
                value = settings.liquidGlassBlurDp,
                range = 0f..40f,
                steps = 0,
                valueLabel = "${settings.liquidGlassBlurDp.roundToInt()} dp",
                enabled = glassEnabled,
            ) {
                settings.liquidGlassBlurDp = it
                markCustom()
            }
            slider(
                id = "glassVibrancy",
                title = stringResource(Res.string.glass_vibrancy),
                value = settings.liquidGlassVibrancy,
                range = 0.5f..2.0f,
                steps = 0,
                valueLabel = "${(settings.liquidGlassVibrancy * 100f).roundToInt()}%",
                enabled = glassEnabled,
            ) {
                settings.liquidGlassVibrancy = it
                markCustom()
            }
            slider(
                id = "glassTint",
                title = stringResource(Res.string.glass_tint_strength),
                value = settings.liquidGlassTintStrength,
                range = 0f..0.60f,
                steps = 0,
                valueLabel = "${(settings.liquidGlassTintStrength * 100f).roundToInt()}%",
                enabled = glassEnabled,
            ) {
                settings.liquidGlassTintStrength = it
                markCustom()
            }
            slider(
                id = "glassGrain",
                title = stringResource(Res.string.glass_grain),
                value = settings.liquidGlassGrain,
                range = 0f..1.0f,
                steps = 0,
                valueLabel = "${(settings.liquidGlassGrain * 100f).roundToInt()}%",
                enabled = glassEnabled,
            ) {
                settings.liquidGlassGrain = it
                markCustom()
            }
        }

        group("refraction", stringResource(Res.string.glass_studio_group_refraction)) {
            slider(
                id = "glassRefraction",
                title = stringResource(Res.string.glass_refraction_strength),
                value = settings.liquidGlassRefractionStrength,
                range = 0f..1.0f,
                steps = 0,
                valueLabel = "${(settings.liquidGlassRefractionStrength * 100f).roundToInt()}%",
                enabled = glassEnabled,
            ) {
                settings.liquidGlassRefractionStrength = it
                markCustom()
            }
            slider(
                id = "glassIor",
                title = stringResource(Res.string.glass_ior),
                value = settings.liquidGlassIor,
                range = 1.10f..1.80f,
                steps = 0,
                valueLabel = "${((settings.liquidGlassIor * 100f).roundToInt() / 100f)}",
                enabled = glassEnabled,
            ) {
                settings.liquidGlassIor = it
                markCustom()
            }
            slider(
                id = "glassBevelWidth",
                title = stringResource(Res.string.glass_bevel_width),
                value = settings.liquidGlassBevelWidthDp,
                range = 4f..36f,
                steps = 0,
                valueLabel = "${settings.liquidGlassBevelWidthDp.roundToInt()} dp",
                enabled = glassEnabled,
            ) {
                settings.liquidGlassBevelWidthDp = it
                markCustom()
            }
            choice(
                id = "glassBevelProfile",
                title = stringResource(Res.string.glass_bevel_profile),
                valueLabel = bevelChoices.firstOrNull { it.id == settings.liquidGlassBevelProfile.name }?.label,
                choices = bevelChoices,
                selectedChoiceId = settings.liquidGlassBevelProfile.name,
                enabled = glassEnabled,
            ) { id ->
                settings.liquidGlassBevelProfile = LiquidGlassBevelProfile.valueOf(id)
                markCustom()
            }
            slider(
                id = "glassDispersion",
                title = stringResource(Res.string.glass_dispersion),
                value = settings.liquidGlassDispersion,
                range = 0f..1.0f,
                steps = 0,
                valueLabel = "${(settings.liquidGlassDispersion * 100f).roundToInt()}%",
                enabled = glassEnabled,
            ) {
                settings.liquidGlassDispersion = it
                markCustom()
            }
        }

        group("reflections", stringResource(Res.string.glass_studio_group_reflections)) {
            slider(
                id = "glassSpecular",
                title = stringResource(Res.string.glass_specular_intensity),
                value = settings.liquidGlassSpecularIntensity,
                range = 0f..1.0f,
                steps = 0,
                valueLabel = "${(settings.liquidGlassSpecularIntensity * 100f).roundToInt()}%",
                enabled = glassEnabled,
            ) {
                settings.liquidGlassSpecularIntensity = it
                markCustom()
            }
            slider(
                id = "glassSharpness",
                title = stringResource(Res.string.glass_specular_sharpness),
                value = settings.liquidGlassSpecularSharpness,
                range = 8f..64f,
                steps = 0,
                valueLabel = "${settings.liquidGlassSpecularSharpness.roundToInt()}",
                enabled = glassEnabled,
            ) {
                settings.liquidGlassSpecularSharpness = it
                markCustom()
            }
            slider(
                id = "glassLightAngle",
                title = stringResource(Res.string.glass_light_angle),
                value = settings.liquidGlassLightAngleDeg,
                range = 0f..360f,
                steps = 0,
                valueLabel = "${settings.liquidGlassLightAngleDeg.roundToInt()}°",
                enabled = glassEnabled,
            ) {
                settings.liquidGlassLightAngleDeg = it
                markCustom()
            }
            switch(
                id = "glassGyroTilt",
                title = stringResource(Res.string.glass_gyro_tilt),
                description = stringResource(Res.string.glass_gyro_tilt_description),
                checked = settings.liquidGlassGyroTiltEnabled,
                enabled = glassEnabled,
            ) { settings.liquidGlassGyroTiltEnabled = it }
            slider(
                id = "glassGyroSensitivity",
                title = stringResource(Res.string.glass_gyro_sensitivity),
                value = settings.liquidGlassGyroSensitivity,
                range = 0f..1.0f,
                steps = 0,
                valueLabel = "${(settings.liquidGlassGyroSensitivity * 100f).roundToInt()}%",
                enabled = glassEnabled && settings.liquidGlassGyroTiltEnabled,
            ) {
                settings.liquidGlassGyroSensitivity = it
                markCustom()
            }
            slider(
                id = "glassFresnel",
                title = stringResource(Res.string.glass_fresnel),
                value = settings.liquidGlassFresnelGlow,
                range = 0f..1.0f,
                steps = 0,
                valueLabel = "${(settings.liquidGlassFresnelGlow * 100f).roundToInt()}%",
                enabled = glassEnabled,
            ) {
                settings.liquidGlassFresnelGlow = it
                markCustom()
            }
            slider(
                id = "glassCaustic",
                title = stringResource(Res.string.glass_caustic_depth),
                value = settings.liquidGlassCausticDepth,
                range = 0f..1.0f,
                steps = 0,
                valueLabel = "${(settings.liquidGlassCausticDepth * 100f).roundToInt()}%",
                enabled = glassEnabled,
            ) {
                settings.liquidGlassCausticDepth = it
                markCustom()
            }
        }

        group("motion", stringResource(Res.string.glass_studio_group_motion)) {
            switch(
                id = "glassWaveRipple",
                title = stringResource(Res.string.glass_wave_ripple),
                description = stringResource(Res.string.glass_wave_ripple_description),
                checked = settings.liquidGlassWaveRippleEnabled,
                enabled = glassEnabled,
            ) { settings.liquidGlassWaveRippleEnabled = it }
            slider(
                id = "glassWaveStrength",
                title = stringResource(Res.string.glass_wave_strength),
                value = settings.liquidGlassWaveStrength,
                range = 0f..1.0f,
                steps = 0,
                valueLabel = "${(settings.liquidGlassWaveStrength * 100f).roundToInt()}%",
                enabled = glassEnabled && settings.liquidGlassWaveRippleEnabled,
            ) {
                settings.liquidGlassWaveStrength = it
                markCustom()
            }
            slider(
                id = "glassWaveSpeed",
                title = stringResource(Res.string.glass_wave_speed),
                value = settings.liquidGlassWaveSpeed,
                range = 0.2f..1.5f,
                steps = 0,
                valueLabel = "${(settings.liquidGlassWaveSpeed * 100f).roundToInt()}%",
                enabled = glassEnabled && settings.liquidGlassWaveRippleEnabled,
            ) {
                settings.liquidGlassWaveSpeed = it
                markCustom()
            }
            switch(
                id = "glassIdleShimmer",
                title = stringResource(Res.string.glass_idle_shimmer),
                description = stringResource(Res.string.glass_idle_shimmer_description),
                checked = settings.liquidGlassIdleShimmerEnabled,
                enabled = glassEnabled,
            ) { settings.liquidGlassIdleShimmerEnabled = it }
            slider(
                id = "glassShimmerIntensity",
                title = stringResource(Res.string.glass_shimmer_intensity),
                value = settings.liquidGlassShimmerIntensity,
                range = 0f..1.0f,
                steps = 0,
                valueLabel = "${(settings.liquidGlassShimmerIntensity * 100f).roundToInt()}%",
                enabled = glassEnabled && settings.liquidGlassIdleShimmerEnabled,
            ) {
                settings.liquidGlassShimmerIntensity = it
                markCustom()
            }
            slider(
                id = "glassPressBounce",
                title = stringResource(Res.string.glass_press_bounce),
                value = settings.liquidGlassPressBounce,
                range = 0f..1.0f,
                steps = 0,
                valueLabel = "${(settings.liquidGlassPressBounce * 100f).roundToInt()}%",
                enabled = glassEnabled,
            ) {
                settings.liquidGlassPressBounce = it
                markCustom()
            }
            switch(
                id = "glassScrollAttenuation",
                title = stringResource(Res.string.glass_scroll_attenuation),
                description = stringResource(Res.string.glass_scroll_attenuation_description),
                checked = settings.liquidGlassScrollAttenuation,
                enabled = glassEnabled,
            ) { settings.liquidGlassScrollAttenuation = it }
        }

        group("scopes", stringResource(Res.string.glass_studio_group_scopes)) {
            switch(
                id = "scopeNavMiniPlayer",
                title = stringResource(Res.string.glass_scope_nav_miniplayer),
                checked = settings.liquidGlassScopeNavMiniPlayer,
                enabled = glassEnabled,
            ) { settings.liquidGlassScopeNavMiniPlayer = it }
            switch(
                id = "scopePlayer",
                title = stringResource(Res.string.glass_scope_player),
                checked = settings.liquidGlassScopePlayer,
                enabled = glassEnabled,
            ) { settings.liquidGlassScopePlayer = it }
            switch(
                id = "scopeTopSearch",
                title = stringResource(Res.string.glass_scope_top_search),
                checked = settings.liquidGlassScopeTopSearch,
                enabled = glassEnabled,
            ) { settings.liquidGlassScopeTopSearch = it }
            switch(
                id = "scopeCardsSettings",
                title = stringResource(Res.string.glass_scope_cards_settings),
                checked = settings.liquidGlassScopeCardsSettings,
                enabled = glassEnabled,
            ) { settings.liquidGlassScopeCardsSettings = it }
            switch(
                id = "scopeDialogsSheets",
                title = stringResource(Res.string.glass_scope_dialogs_sheets),
                checked = settings.liquidGlassScopeDialogsSheets,
                enabled = glassEnabled,
            ) { settings.liquidGlassScopeDialogsSheets = it }
        }

        if (host.rememberCustomPlayerBackgroundPicker != null) {
            val hasCustomBg = settings.customPlayerBackgroundPath.isNotBlank()
            val pickBackground = host.rememberCustomPlayerBackgroundPicker.invoke()
            group("customBackground", stringResource(Res.string.glass_studio_group_custom_bg)) {
                action(
                    id = "pickCustomBg",
                    title = stringResource(Res.string.custom_player_bg_pick),
                    description = stringResource(Res.string.custom_player_bg_pick_description),
                    valueLabel =
                        stringResource(
                            if (hasCustomBg) Res.string.custom_player_bg_active else Res.string.custom_player_bg_none,
                        ),
                    onClick = pickBackground,
                )
                if (hasCustomBg) {
                    action(
                        id = "clearCustomBg",
                        title = stringResource(Res.string.custom_player_bg_clear),
                        onClick = { settings.customPlayerBackgroundPath = "" },
                    )
                    slider(
                        id = "customBgBlur",
                        title = stringResource(Res.string.custom_player_bg_blur),
                        value = settings.customPlayerBackgroundBlurDp,
                        range = 0f..40f,
                steps = 0,
                        valueLabel = "${settings.customPlayerBackgroundBlurDp.roundToInt()} dp",
                    ) { settings.customPlayerBackgroundBlurDp = it }
                    slider(
                        id = "customBgDim",
                        title = stringResource(Res.string.custom_player_bg_dim),
                        value = settings.customPlayerBackgroundDim,
                        range = 0f..0.85f,
                steps = 0,
                        valueLabel = "${(settings.customPlayerBackgroundDim * 100f).roundToInt()}%",
                    ) { settings.customPlayerBackgroundDim = it }
                    switch(
                        id = "customBgParallax",
                        title = stringResource(Res.string.custom_player_bg_parallax),
                        description = stringResource(Res.string.custom_player_bg_parallax_description),
                        checked = settings.customPlayerBackgroundParallax,
                    ) { settings.customPlayerBackgroundParallax = it }
                }
            }
        }

        if (host.onAppIconClick != null) {
            group("logo", stringResource(Res.string.glass_studio_group_logo)) {
                action(
                    id = "chooseLogo",
                    title = stringResource(Res.string.glass_choose_logo),
                    description = stringResource(Res.string.glass_choose_logo_description),
                    valueLabel = host.hostChoiceLabels[SettingsHostChoice.APP_ICON],
                    onClick = host.onAppIconClick,
                )
            }
        }

        group("reset", stringResource(Res.string.glass_reset_defaults)) {
            action(
                id = "resetGlass",
                title = stringResource(Res.string.glass_reset_defaults),
                description = stringResource(Res.string.glass_reset_defaults_description),
                confirmationMessage = stringResource(Res.string.glass_reset_confirm),
                onClick = { settings.resetLiquidGlassSettings() },
            )
        }
    }
}

@Composable
private fun LiquidGlassLivePreviewCard() {
    val config = Settings.shared.currentLiquidGlassConfig()
    val scheme = MaterialTheme.colorScheme
    val darkBackdrop = LiquidGlassTokens.isDark(scheme)
    val tilt = LocalLiquidGlassTilt.current
    val previewBackdrop = rememberLiquidGlassBackdrop()
    val rippleState = rememberLiquidGlassRippleState()
    val reducedMotion = rememberReducedMotion()

    val phase =
        if (!reducedMotion) {
            val transition = rememberInfiniteTransition(label = "glassPreviewWaves")
            val animated by transition.animateFloat(
                initialValue = 0f,
                targetValue = (PI * 2.0).toFloat(),
                animationSpec =
                    infiniteRepeatable(
                        animation = tween(durationMillis = 8_000, easing = LinearEasing),
                        repeatMode = RepeatMode.Restart,
                    ),
                label = "glassPreviewPhase",
            )
            animated
        } else {
            0f
        }

    val cardShape = RoundedCornerShape(24.dp)
    val pillShape = RoundedCornerShape(28.dp)

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(176.dp)
                    .clip(cardShape)
                    .liquidGlassRim(
                        shape = cardShape,
                        darkBackdrop = darkBackdrop,
                        variant = LiquidGlassVariant.REGULAR,
                        accentTint = scheme.primary,
                        borderWidth = 0.75.dp,
                        intensity = 0.8f,
                    ),
        ) {
            // Colorful flowing wave scene recorded into local backdrop layer.
            Canvas(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .liquidGlassBackdropSource(
                            state = previewBackdrop,
                            enabled = true,
                            backdropColor = if (darkBackdrop) Color(0xFF0A1020) else Color(0xFFEAF2FF),
                        ),
            ) {
                val w = size.width
                val h = size.height
                drawRect(
                    brush =
                        Brush.linearGradient(
                            colors =
                                if (darkBackdrop) {
                                    listOf(Color(0xFF0D1428), Color(0xFF1A2546), Color(0xFF0E2938))
                                } else {
                                    listOf(Color(0xFFE8F1FF), Color(0xFFF3E9FF), Color(0xFFE2F7F6))
                                },
                        ),
                )
                val x1 = w * (0.28f + 0.14f * cos(phase))
                val y1 = h * (0.35f + 0.16f * sin(phase))
                drawCircle(
                    brush =
                        Brush.radialGradient(
                            colors = listOf(scheme.primary.copy(alpha = 0.90f), Color.Transparent),
                            center = Offset(x1, y1),
                            radius = w * 0.42f,
                        ),
                    radius = w * 0.42f,
                    center = Offset(x1, y1),
                )
                val x2 = w * (0.74f + 0.12f * sin(phase + 1.4f))
                val y2 = h * (0.62f + 0.18f * cos(phase + 0.8f))
                drawCircle(
                    brush =
                        Brush.radialGradient(
                            colors = listOf(Color(0xFF42C6E8).copy(alpha = 0.82f), Color.Transparent),
                            center = Offset(x2, y2),
                            radius = w * 0.40f,
                        ),
                    radius = w * 0.40f,
                    center = Offset(x2, y2),
                )
                val x3 = w * (0.50f + 0.16f * cos(phase + 3.0f))
                val y3 = h * (0.26f + 0.15f * sin(phase + 2.1f))
                drawCircle(
                    brush =
                        Brush.radialGradient(
                            colors = listOf(Color(0xFFFF7EB6).copy(alpha = 0.72f), Color.Transparent),
                            center = Offset(x3, y3),
                            radius = w * 0.36f,
                        ),
                    radius = w * 0.36f,
                    center = Offset(x3, y3),
                )
            }

            // Floating interactive Liquid Glass pill refracting the live waves underneath.
            Box(
                modifier =
                    Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth(0.86f)
                        .height(64.dp)
                        .liquidGlassRippleTrigger(rippleState, enabled = config.enabled && config.waveRippleEnabled)
                        .liquidGlassPress(
                            shape = pillShape,
                            enabled = config.enabled,
                            darkBackdrop = darkBackdrop,
                            glowColor = scheme.primary,
                            pressedScale = 0.96f,
                        ).liquidGlassRim(
                            shape = pillShape,
                            darkBackdrop = darkBackdrop,
                            variant = LiquidGlassVariant.REGULAR,
                            accentTint = scheme.primary,
                            borderWidth = 0.95.dp,
                            intensity = (config.specularIntensity * 1.2f).coerceIn(0.2f, 1.4f),
                            drawInnerSheen = !config.enabled,
                            drawOuterContrastHairline = true,
                        ).clickable(onClick = {}),
            ) {
                LiquidGlassBackdropLayer(
                    shape = pillShape,
                    cornerRadius = 28.dp,
                    darkBackdrop = darkBackdrop,
                    tintColor = scheme.primary,
                    backdrop = previewBackdrop,
                    config = config,
                    tilt = tilt,
                    rippleState = rippleState,
                    scopeEnabled = true,
                    enableShimmer = true,
                    modifier = Modifier.matchParentSize(),
                )
                Row(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(listOf(scheme.primary, Color(0xFF42C6E8))),
                                ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = MetrolistIcons.Filled.MusicNote,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(Res.string.app_name),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = if (darkBackdrop) Color.White else Color(0xFF0E1420),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(Res.string.glass_studio_live_preview_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = (if (darkBackdrop) Color.White else Color(0xFF0E1420)).copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Box(
                        modifier =
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = if (darkBackdrop) 0.22f else 0.60f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = MetrolistIcons.Filled.PlayArrow,
                            contentDescription = null,
                            tint = if (darkBackdrop) Color.White else Color(0xFF0E1420),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}
