/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.utils

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.settings.AppIcon

private const val MANIFEST_PACKAGE = "com.metrolist.android"
private val LEGACY_ALIAS_NAMES = listOf("MainActivityDefault", "MainActivityDynamic", "MainActivityDynamicBg")

/** The manifest alias that shows this icon. Renaming one drops the launcher entry of everyone who selected it. */
private val AppIcon.aliasName: String
    get() =
        "MainActivity" +
            when (this) {
                AppIcon.STATIC -> "KayeStatic"
                else -> name.split('_').joinToString("") { it.lowercase().replaceFirstChar(Char::uppercaseChar) }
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

        if (!pm.isEnabled(selectedComponent, enabledByDefault = icon == AppIcon.MANIFEST_DEFAULT)) {
            pm.setComponentEnabledSetting(
                selectedComponent,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
        }

        (AppIcon.entries - icon).forEach { other ->
            val component = other.componentName(context)
            if (pm.isEnabled(component, enabledByDefault = other == AppIcon.MANIFEST_DEFAULT)) {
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

    /** The icon the launcher shows for [icon], including while its alias is disabled. */
    @DrawableRes
    fun iconResource(
        context: Context,
        icon: AppIcon,
    ): Int =
        context.packageManager
            .getActivityInfo(icon.componentName(context), PackageManager.MATCH_DISABLED_COMPONENTS)
            .iconResource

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
