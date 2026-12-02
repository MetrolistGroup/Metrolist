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
import com.metrolist.shared.generated.resources.app_icon_arctic_haze_legacy
import com.metrolist.shared.generated.resources.app_icon_aurum_dark
import com.metrolist.shared.generated.resources.app_icon_aurum_light
import com.metrolist.shared.generated.resources.app_icon_gradient
import com.metrolist.shared.generated.resources.app_icon_haze_dark
import com.metrolist.shared.generated.resources.app_icon_haze_light
import com.metrolist.shared.generated.resources.app_icon_lavender_leap_legacy
import com.metrolist.shared.generated.resources.app_icon_leap_dark
import com.metrolist.shared.generated.resources.app_icon_leap_light
import com.metrolist.shared.generated.resources.app_icon_metromallow
import com.metrolist.shared.generated.resources.app_icon_original
import com.metrolist.shared.generated.resources.app_icon_pride_aurora
import com.metrolist.shared.generated.resources.app_icon_pride_special_legacy
import com.metrolist.shared.generated.resources.app_icon_pride_spectrum
import com.metrolist.shared.generated.resources.app_icon_static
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
    val isLegacy: Boolean = false,
) {
    ORIGINAL(
        aliasName = "MainActivityOriginal",
        labelRes = Res.string.app_icon_original,
        previewRes = R.drawable.ic_launcher_foreground,
        previewBackgroundRes = R.drawable.app_icon_original_background,
        enabledByDefault = true,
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
        isLegacy = true,
    ),
    PRIDE_SPECIAL(
        aliasName = "MainActivityPrideSpecial",
        labelRes = Res.string.app_icon_pride_aurora,
        previewRes = R.drawable.app_icon_pride_special_foreground,
        previewBackgroundRes = R.drawable.app_icon_pride_special_background,
    ),
    PRIDE_SPECTRUM(
        aliasName = "MainActivityPrideSpectrum",
        labelRes = Res.string.app_icon_pride_spectrum,
        previewRes = R.drawable.app_icon_pride_spectrum_foreground,
        previewBackgroundRes = R.drawable.app_icon_pride_spectrum_background,
    ),
    STATIC(
        aliasName = "MainActivityKayeStatic",
        labelRes = Res.string.app_icon_static,
        previewRes = R.drawable.app_icon_static_foreground,
        previewBackgroundRes = R.drawable.app_icon_static_background,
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
    GRADIENT(
        aliasName = "MainActivityGradient",
        labelRes = Res.string.app_icon_gradient,
        previewRes = R.drawable.app_icon_gradient_full,
    ),
    ARCTIC_HAZE_LEGACY(
        aliasName = "MainActivityArcticHazeLegacy",
        labelRes = Res.string.app_icon_arctic_haze_legacy,
        previewRes = R.drawable.app_icon_arctic_haze_legacy_foreground,
        previewBackgroundRes = R.drawable.app_icon_arctic_haze_legacy_background,
        isLegacy = true,
    ),
    LAVENDER_LEAP_LEGACY(
        aliasName = "MainActivityLavenderLeapLegacy",
        labelRes = Res.string.app_icon_lavender_leap_legacy,
        previewRes = R.drawable.app_icon_lavender_leap_legacy_foreground,
        previewBackgroundRes = R.drawable.app_icon_lavender_leap_legacy_background,
        isLegacy = true,
    ),
    PRIDE_SPECIAL_LEGACY(
        aliasName = "MainActivityPrideSpecialLegacy",
        labelRes = Res.string.app_icon_pride_special_legacy,
        previewRes = R.drawable.app_icon_pride_special_legacy_foreground,
        previewBackgroundRes = R.drawable.app_icon_pride_special_legacy_background,
        isLegacy = true,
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
