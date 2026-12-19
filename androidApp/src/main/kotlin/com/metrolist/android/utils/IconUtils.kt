/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.utils

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes
import com.metrolist.android.R
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.app_icon_aurum_dark
import com.metrolist.shared.generated.resources.app_icon_aurum_light
import com.metrolist.shared.generated.resources.app_icon_deep_teal
import com.metrolist.shared.generated.resources.app_icon_electric_lime
import com.metrolist.shared.generated.resources.app_icon_ember
import com.metrolist.shared.generated.resources.app_icon_gradient_dark
import com.metrolist.shared.generated.resources.app_icon_gradient_light
import com.metrolist.shared.generated.resources.app_icon_grape
import com.metrolist.shared.generated.resources.app_icon_haze_dark
import com.metrolist.shared.generated.resources.app_icon_haze_light
import com.metrolist.shared.generated.resources.app_icon_lavender
import com.metrolist.shared.generated.resources.app_icon_leap_dark
import com.metrolist.shared.generated.resources.app_icon_leap_light
import com.metrolist.shared.generated.resources.app_icon_metromallow
import com.metrolist.shared.generated.resources.app_icon_midnight_blue
import com.metrolist.shared.generated.resources.app_icon_neural_aero
import com.metrolist.shared.generated.resources.app_icon_neural_synth
import com.metrolist.shared.generated.resources.app_icon_original
import com.metrolist.shared.generated.resources.app_icon_palestine
import com.metrolist.shared.generated.resources.app_icon_palestine_flag
import com.metrolist.shared.generated.resources.app_icon_palestine_keffiyeh_classic
import com.metrolist.shared.generated.resources.app_icon_palestine_keffiyeh_gray
import com.metrolist.shared.generated.resources.app_icon_palestine_keffiyeh_soft
import com.metrolist.shared.generated.resources.app_icon_palestine_plain
import com.metrolist.shared.generated.resources.app_icon_palestine_white
import com.metrolist.shared.generated.resources.app_icon_pink_sass
import com.metrolist.shared.generated.resources.app_icon_plus
import com.metrolist.shared.generated.resources.app_icon_rainbow_aurora
import com.metrolist.shared.generated.resources.app_icon_rainbow_spectrum
import com.metrolist.shared.generated.resources.app_icon_static
import com.metrolist.shared.generated.resources.app_icon_train_black
import com.metrolist.shared.generated.resources.app_icon_train_white
import com.metrolist.shared.generated.resources.app_icon_zenith_dark
import com.metrolist.shared.generated.resources.app_icon_zenith_light
import com.metrolist.shared.settings.Settings
import org.jetbrains.compose.resources.StringResource

private const val MANIFEST_PACKAGE = "com.metrolist.android"
private val LEGACY_ALIAS_NAMES = listOf("MainActivityDefault", "MainActivityDynamic", "MainActivityDynamicBg")

enum class AppIcon(
    val aliasName: String,
    val labelRes: StringResource,
    @DrawableRes val previewRes: Int,
    @DrawableRes val previewBackgroundRes: Int? = null,
    val enabledByDefault: Boolean = false,
    val adaptivePreview: Boolean = false,
    val isPalestineVariant: Boolean = false,
) {
    ORIGINAL(
        aliasName = "MainActivityOriginal",
        labelRes = Res.string.app_icon_original,
        previewRes = R.drawable.ic_launcher_foreground,
        previewBackgroundRes = R.drawable.app_icon_original_background,
        enabledByDefault = true,
    ),
    PALESTINE(
        aliasName = "MainActivityPalestine",
        labelRes = Res.string.app_icon_palestine,
        previewRes = R.drawable.app_icon_palestine_adaptive_foreground,
        previewBackgroundRes = R.drawable.app_icon_palestine_background,
        adaptivePreview = true,
    ),
    PALESTINE_KEFFIYEH_SOFT(
        aliasName = "MainActivityPalestineKeffiyehSoft",
        labelRes = Res.string.app_icon_palestine_keffiyeh_soft,
        previewRes = R.drawable.app_icon_palestine_logo_foreground,
        previewBackgroundRes = R.drawable.app_icon_palestine_keffiyeh_soft_background,
        adaptivePreview = true,
        isPalestineVariant = true,
    ),
    PALESTINE_KEFFIYEH_GRAY(
        aliasName = "MainActivityPalestineKeffiyehGray",
        labelRes = Res.string.app_icon_palestine_keffiyeh_gray,
        previewRes = R.drawable.app_icon_palestine_logo_foreground,
        previewBackgroundRes = R.drawable.app_icon_palestine_keffiyeh_gray_background,
        adaptivePreview = true,
        isPalestineVariant = true,
    ),
    PALESTINE_KEFFIYEH_CLASSIC(
        aliasName = "MainActivityPalestineKeffiyehClassic",
        labelRes = Res.string.app_icon_palestine_keffiyeh_classic,
        previewRes = R.drawable.app_icon_palestine_logo_foreground,
        previewBackgroundRes = R.drawable.app_icon_palestine_keffiyeh_classic_background,
        adaptivePreview = true,
        isPalestineVariant = true,
    ),
    PALESTINE_PLAIN(
        aliasName = "MainActivityPalestinePlain",
        labelRes = Res.string.app_icon_palestine_plain,
        previewRes = R.drawable.app_icon_palestine_logo_foreground,
        previewBackgroundRes = R.drawable.app_icon_palestine_plain_background,
        adaptivePreview = true,
        isPalestineVariant = true,
    ),
    PALESTINE_WHITE(
        aliasName = "MainActivityPalestineWhite",
        labelRes = Res.string.app_icon_palestine_white,
        previewRes = R.drawable.app_icon_palestine_logo_foreground,
        previewBackgroundRes = R.drawable.app_icon_palestine_white_background,
        adaptivePreview = true,
        isPalestineVariant = true,
    ),
    PALESTINE_FLAG(
        aliasName = "MainActivityPalestineFlag",
        labelRes = Res.string.app_icon_palestine_flag,
        previewRes = R.drawable.app_icon_palestine_flag_foreground,
        previewBackgroundRes = R.drawable.app_icon_palestine_flag_background,
        adaptivePreview = true,
        isPalestineVariant = true,
    ),
    PLUS(
        aliasName = "MainActivityPlus",
        labelRes = Res.string.app_icon_plus,
        previewRes = R.drawable.app_icon_plus_adaptive_foreground,
        previewBackgroundRes = R.drawable.app_icon_plus_background,
        adaptivePreview = true,
    ),
    ZENITH_WHITE(
        aliasName = "MainActivityZenithWhite",
        labelRes = Res.string.app_icon_zenith_dark,
        previewRes = R.drawable.app_icon_zenith_white_foreground,
        previewBackgroundRes = R.drawable.app_icon_zenith_white_background,
    ),
    ZENITH_BLACK(
        aliasName = "MainActivityZenithBlack",
        labelRes = Res.string.app_icon_zenith_light,
        previewRes = R.drawable.app_icon_zenith_black_foreground,
        previewBackgroundRes = R.drawable.app_icon_zenith_black_background,
    ),
    PINK_SASS(
        aliasName = "MainActivityPinkSass",
        labelRes = Res.string.app_icon_pink_sass,
        previewRes = R.drawable.app_icon_pink_sass_adaptive_foreground,
        previewBackgroundRes = R.drawable.app_icon_pink_sass_background,
        adaptivePreview = true,
    ),
    MIDNIGHT_BLUE(
        aliasName = "MainActivityMidnightBlue",
        labelRes = Res.string.app_icon_midnight_blue,
        previewRes = R.drawable.app_icon_midnight_blue_adaptive_foreground,
        previewBackgroundRes = R.drawable.app_icon_midnight_blue_background,
        adaptivePreview = true,
    ),
    ELECTRIC_LIME(
        aliasName = "MainActivityElectricLime",
        labelRes = Res.string.app_icon_electric_lime,
        previewRes = R.drawable.app_icon_electric_lime_adaptive_foreground,
        previewBackgroundRes = R.drawable.app_icon_electric_lime_background,
        adaptivePreview = true,
    ),
    EMBER(
        aliasName = "MainActivityEmber",
        labelRes = Res.string.app_icon_ember,
        previewRes = R.drawable.app_icon_ember_adaptive_foreground,
        previewBackgroundRes = R.drawable.app_icon_ember_background,
        adaptivePreview = true,
    ),
    DEEP_TEAL(
        aliasName = "MainActivityDeepTeal",
        labelRes = Res.string.app_icon_deep_teal,
        previewRes = R.drawable.app_icon_deep_teal_adaptive_foreground,
        previewBackgroundRes = R.drawable.app_icon_deep_teal_background,
        adaptivePreview = true,
    ),
    LAVENDER(
        aliasName = "MainActivityLavender",
        labelRes = Res.string.app_icon_lavender,
        previewRes = R.drawable.app_icon_lavender_adaptive_foreground,
        previewBackgroundRes = R.drawable.app_icon_lavender_background,
        adaptivePreview = true,
    ),
    GRAPE(
        aliasName = "MainActivityGrape",
        labelRes = Res.string.app_icon_grape,
        previewRes = R.drawable.app_icon_grape_adaptive_foreground,
        previewBackgroundRes = R.drawable.app_icon_grape_background,
        adaptivePreview = true,
    ),
    AURUM_DARK(
        aliasName = "MainActivityAurumDark",
        labelRes = Res.string.app_icon_aurum_dark,
        previewRes = R.drawable.app_icon_aurum_dark_foreground,
        previewBackgroundRes = R.drawable.app_icon_aurum_dark_background,
    ),
    AURUM_LIGHT(
        aliasName = "MainActivityAurumLight",
        labelRes = Res.string.app_icon_aurum_light,
        previewRes = R.drawable.app_icon_aurum_light_foreground,
        previewBackgroundRes = R.drawable.app_icon_aurum_light_background,
    ),
    HAZE_DARK(
        aliasName = "MainActivityHazeDark",
        labelRes = Res.string.app_icon_haze_dark,
        previewRes = R.drawable.app_icon_haze_dark_foreground,
        previewBackgroundRes = R.drawable.app_icon_haze_dark_background,
    ),
    ARCTIC_HAZE(
        aliasName = "MainActivityArcticHaze",
        labelRes = Res.string.app_icon_haze_light,
        previewRes = R.drawable.app_icon_arctic_haze_foreground,
        previewBackgroundRes = R.drawable.app_icon_arctic_haze_background,
    ),
    LEAP_DARK(
        aliasName = "MainActivityLeapDark",
        labelRes = Res.string.app_icon_leap_dark,
        previewRes = R.drawable.app_icon_leap_dark_foreground,
        previewBackgroundRes = R.drawable.app_icon_leap_dark_background,
    ),
    LAVENDER_LEAP(
        aliasName = "MainActivityLavenderLeap",
        labelRes = Res.string.app_icon_leap_light,
        previewRes = R.drawable.app_icon_lavender_leap_foreground,
        previewBackgroundRes = R.drawable.app_icon_lavender_leap_background,
    ),
    METROMALLOW(
        aliasName = "MainActivityMetromallow",
        labelRes = Res.string.app_icon_metromallow,
        previewRes = R.drawable.app_icon_metromallow_foreground,
        previewBackgroundRes = R.drawable.app_icon_metromallow_background,
    ),
    NEURAL_AERO(
        aliasName = "MainActivityNeuralAero",
        labelRes = Res.string.app_icon_neural_aero,
        previewRes = R.drawable.app_icon_neural_aero_foreground,
    ),
    NEURAL_SYNTH(
        aliasName = "MainActivityNeuralSynth",
        labelRes = Res.string.app_icon_neural_synth,
        previewRes = R.drawable.app_icon_neural_synth_foreground,
    ),
    PRIDE_SPECIAL(
        aliasName = "MainActivityPrideSpecial",
        labelRes = Res.string.app_icon_rainbow_aurora,
        previewRes = R.drawable.app_icon_pride_special_foreground,
        previewBackgroundRes = R.drawable.app_icon_pride_special_background,
    ),
    PRIDE_SPECTRUM(
        aliasName = "MainActivityPrideSpectrum",
        labelRes = Res.string.app_icon_rainbow_spectrum,
        previewRes = R.drawable.app_icon_pride_spectrum_foreground,
        previewBackgroundRes = R.drawable.app_icon_pride_spectrum_background,
    ),
    STATIC(
        aliasName = "MainActivityKayeStatic",
        labelRes = Res.string.app_icon_static,
        previewRes = R.drawable.app_icon_static_foreground,
        previewBackgroundRes = R.drawable.app_icon_static_background,
    ),
    GRADIENT(
        aliasName = "MainActivityGradient",
        labelRes = Res.string.app_icon_gradient_dark,
        previewRes = R.drawable.app_icon_gradient_full,
    ),
    GRADIENT_LIGHT(
        aliasName = "MainActivityGradientLight",
        labelRes = Res.string.app_icon_gradient_light,
        previewRes = R.drawable.app_icon_gradient_light_full,
    ),
    TRAIN_BLACK(
        aliasName = "MainActivityTrainBlack",
        labelRes = Res.string.app_icon_train_black,
        previewRes = R.drawable.app_icon_train_black_full,
    ),
    TRAIN_WHITE(
        aliasName = "MainActivityTrainWhite",
        labelRes = Res.string.app_icon_train_white,
        previewRes = R.drawable.app_icon_train_white_full,
    ),
    ;

    companion object {
        fun fromPreference(value: String): AppIcon = entries.firstOrNull { it.name == value } ?: ORIGINAL
    }
}

object IconUtils {
    @Synchronized
    fun syncWithPreference(context: Context) = setIcon(context, AppIcon.fromPreference(Settings.shared.appIcon))

    @Synchronized
    fun setIcon(
        context: Context,
        icon: AppIcon,
    ) {
        val pm = context.packageManager
        val selectedComponent = icon.componentName(context)

        if (!pm.isEnabled(selectedComponent, icon.enabledByDefault)) {
            pm.setComponentEnabledSetting(
                selectedComponent,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
        }

        AppIcon.entries.filterNot { it == icon }.forEach { other ->
            val component = other.componentName(context)
            if (pm.isEnabled(component, other.enabledByDefault)) {
                pm.setComponentEnabledSetting(
                    component,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
        }

        LEGACY_ALIAS_NAMES.forEach { aliasName ->
            val component = ComponentName(context, "$MANIFEST_PACKAGE.$aliasName")
            if (pm.getComponentEnabledSetting(component) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                pm.setComponentEnabledSetting(
                    component,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
        }
    }

    private fun AppIcon.componentName(context: Context) = ComponentName(context, "$MANIFEST_PACKAGE.$aliasName")

    private fun PackageManager.isEnabled(
        component: ComponentName,
        enabledByDefault: Boolean,
    ): Boolean =
        when (getComponentEnabledSetting(component)) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> enabledByDefault
            else -> false
        }
}
