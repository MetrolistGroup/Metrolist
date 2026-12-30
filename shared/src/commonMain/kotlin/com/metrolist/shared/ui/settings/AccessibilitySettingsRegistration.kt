/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:Suppress("ktlint:standard:no-wildcard-imports")

package com.metrolist.shared.ui.settings

import androidx.compose.runtime.Composable
import com.metrolist.shared.generated.resources.*
import com.metrolist.shared.settings.AnimationPreference
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.TextScale
import com.metrolist.shared.ui.icons.MetrolistIcons
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/** Every setting adds to what the system already asks for, so a switch the system turned on stays on. */
@Composable
internal fun SettingsUiRegistryBuilder.registerAccessibilitySettings() {
    val settings = Settings.shared
    val system = settings.systemAccessibility
    val setBySystem = stringResource(Res.string.accessibility_set_by_system)
    page(
        id = SettingsPageId.ACCESSIBILITY,
        title = stringResource(Res.string.accessibility_title),
        subtitle = stringResource(Res.string.accessibility_overview),
        icon = MetrolistIcons.Outlined.AccessibilityNew,
        tone = SettingsTone.GREEN,
    ) {
        group("readability", stringResource(Res.string.accessibility_readability)) {
            val highContrastFromSystem = system.contrast >= 1f
            switch(
                id = "highContrast",
                title = stringResource(Res.string.accessibility_high_contrast),
                description =
                    if (highContrastFromSystem) {
                        setBySystem
                    } else {
                        stringResource(
                            Res.string.accessibility_high_contrast_description,
                        )
                    },
                checked = settings.usesHighContrast,
                enabled = !highContrastFromSystem,
            ) { settings.highContrast = it }
            val textScaleChoices =
                TextScale.entries.map { scale ->
                    SettingsChoice(
                        scale.name,
                        if (scale == TextScale.SYSTEM) {
                            stringResource(Res.string.accessibility_follow_system)
                        } else {
                            stringResource(
                                Res.string.accessibility_text_size_percent,
                                (scale.value * 100).roundToInt(),
                                stringResource(Res.string.percent_symbol),
                            )
                        },
                    )
                }
            val selectedTextScale = TextScale.fromValue(settings.minimumTextScale)
            choice(
                id = "minimumTextScale",
                title = stringResource(Res.string.accessibility_text_size),
                description = stringResource(Res.string.accessibility_text_size_description),
                valueLabel = textScaleChoices.first { it.id == selectedTextScale.name }.label,
                choices = textScaleChoices,
                selectedChoiceId = selectedTextScale.name,
            ) { settings.minimumTextScale = TextScale.valueOf(it).value }
        }
        group("motion", stringResource(Res.string.accessibility_motion)) {
            val animationChoices =
                AnimationPreference.entries.map { preference ->
                    SettingsChoice(
                        preference.name,
                        stringResource(
                            when (preference) {
                                AnimationPreference.SYSTEM -> Res.string.accessibility_follow_system
                                AnimationPreference.FASTER -> Res.string.accessibility_animations_faster
                                AnimationPreference.REDUCED -> Res.string.accessibility_animations_reduced
                                AnimationPreference.OFF -> Res.string.accessibility_animations_off
                            },
                        ),
                    )
                }
            choice(
                id = "animationPreference",
                title = stringResource(Res.string.accessibility_animations),
                description =
                    stringResource(
                        when (settings.animationPreference) {
                            AnimationPreference.SYSTEM -> {
                                when {
                                    system.motionScale <= 0f -> Res.string.accessibility_animations_system_off
                                    system.reducedMotion -> Res.string.accessibility_animations_system_reduced
                                    else -> Res.string.accessibility_animations_description
                                }
                            }

                            AnimationPreference.FASTER -> {
                                Res.string.accessibility_animations_faster_description
                            }

                            AnimationPreference.REDUCED -> {
                                Res.string.accessibility_animations_reduced_description
                            }

                            AnimationPreference.OFF -> {
                                Res.string.accessibility_animations_off_description
                            }
                        },
                    ),
                valueLabel = animationChoices.first { it.id == settings.animationPreference.name }.label,
                choices = animationChoices,
                selectedChoiceId = settings.animationPreference.name,
            ) { settings.animationPreference = AnimationPreference.valueOf(it) }
            switch(
                id = "disableBlur",
                title = stringResource(Res.string.accessibility_disable_blur),
                description = if (system.blurDisabled) setBySystem else stringResource(Res.string.accessibility_disable_blur_description),
                checked = settings.removesBlur,
                enabled = !system.blurDisabled,
            ) { settings.disableBlur = it }
        }
    }
}
