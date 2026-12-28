/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.utils

import android.app.ActivityManager
import android.app.ActivityManager.RunningAppProcessInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.DrawableRes
import com.metrolist.android.MainActivity
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.settings.AppIcon

private const val MANIFEST_PACKAGE = "com.metrolist.android"

/** Aliases older versions enabled. The build keeps them so an update never removes the only launcher icon. */
private val RETIRED_ALIAS_NAMES = listOf("MainActivityDefault", "MainActivityDynamic", "MainActivityDynamicBg")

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
        val changes =
            buildList {
                // Enabling comes first, so the launcher never loses its last entry before Android 13.
                if (!pm.isEnabled(icon.componentName(context), enabledByDefault = icon == AppIcon.ORIGINAL)) {
                    add(icon.componentName(context) to PackageManager.COMPONENT_ENABLED_STATE_ENABLED)
                }
                val others =
                    (AppIcon.entries - icon).associate { it.componentName(context) to (it == AppIcon.ORIGINAL) } +
                        RETIRED_ALIAS_NAMES.associate { ComponentName(context, "$MANIFEST_PACKAGE.$it") to false }
                others.forEach { (component, enabledByDefault) ->
                    if (pm.isEnabled(component, enabledByDefault)) {
                        add(component to PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
                    }
                }
            }
        if (changes.isEmpty()) return
        val disabled = changes.filter { (_, state) -> state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED }
        detachTaskFromAliases(context, disabled.mapTo(mutableSetOf()) { (component, _) -> component })
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // One atomic change, so the launcher never sees two icons.
            pm.setComponentEnabledSettings(
                changes.map { (component, state) ->
                    PackageManager.ComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
                },
            )
        } else {
            changes.forEach { (component, state) ->
                pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
            }
        }
    }

    /**
     * Android removes a task when the alias that opened it is disabled, which closes the app under the user.
     * MainActivity is a singleTask activity that relinquishes the task identity, so an intent for its own name
     * replaces the alias in the running task without restarting anything.
     */
    private fun detachTaskFromAliases(
        context: Context,
        disabledAliases: Set<ComponentName>,
    ) {
        val process = RunningAppProcessInfo().also(ActivityManager::getMyMemoryState)
        // Starting an activity from the background would bring the app to the front.
        if (process.importance > RunningAppProcessInfo.IMPORTANCE_FOREGROUND) return
        val tasks = context.getSystemService(ActivityManager::class.java).appTasks
        if (tasks.none { it.taskInfo?.baseIntent?.component in disabledAliases }) return
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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
