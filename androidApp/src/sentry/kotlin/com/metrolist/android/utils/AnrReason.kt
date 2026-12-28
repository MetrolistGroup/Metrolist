/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.utils

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import io.sentry.Hint
import io.sentry.SentryEvent
import io.sentry.android.core.AnrV2Integration.AnrV2Hint
import io.sentry.util.HintUtils

private const val UNKNOWN_TYPE = "unknown"
private const val OTHER = "other"

private val KILL_PREFIX = Regex("^(?:(?:bg )?anr|user request after error): ")
private val INTENT_ACTION = Regex("""^Broadcast of Intent \{ act=(\S+)""")

// Other apps can put anything into an action, so the value must also have the shape of a constant.
private val REPORTABLE_ACTION = Regex("""(?:android|com\.metrolist)(?:\.[a-z0-9_]+)+\.[A-Z0-9_]+""")

/** Sentry only passes the exit's timestamp on, so this reads the exit record again. Call it off the main thread. */
internal fun tagAnrReason(
    context: Context,
    event: SentryEvent,
    hint: Hint,
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
    val timestamp = (HintUtils.getSentrySdkHint(hint) as? AnrV2Hint)?.timestamp() ?: return
    // Sentry drops the event when beforeSend throws, and a missing reason is no cause to lose it.
    val tags =
        runCatching {
            val description =
                context
                    .getSystemService(ActivityManager::class.java)
                    .getHistoricalProcessExitReasons(null, 0, 0)
                    .firstOrNull { it.reason == ApplicationExitInfo.REASON_ANR && it.timestamp == timestamp }
                    ?.description
            anrReasonTags(description.orEmpty(), context.packageName) { context.declaredComponents() }
        }.getOrDefault(mapOf("anr.type" to UNKNOWN_TYPE))
    tags.forEach(event::setTag)
}

/**
 * Reduces an ANR exit description to fixed categories and allowlisted names. The description can hold window titles,
 * other apps' package names and intent data, so nothing else from it may reach a report.
 *
 * Android 13 and later write `<kill reason>: <ANR reason>`. Earlier versions only store the kill reason.
 */
internal fun anrReasonTags(
    description: String,
    packageName: String,
    declaredComponents: () -> Set<String>,
): Map<String, String> {
    val reason = description.replaceFirst(KILL_PREFIX, "")
    val componentType =
        when {
            reason.startsWith("Input dispatching timed out") -> inputTimeoutType(reason)
            reason.startsWith("Broadcast of ") -> "broadcast"
            reason.startsWith("executing service ") -> "executing_service"
            reason.startsWith("Context.startForegroundService() did not then call ") -> "foreground_service_not_started"
            reason.startsWith("A foreground service of ") -> "foreground_service_not_stopped"
            else -> null
        }
    return buildMap {
        put("anr.type", componentType ?: typeWithoutComponent(reason))
        if (componentType != null) put("anr.component", findComponent(reason, packageName, declaredComponents()) ?: OTHER)
        INTENT_ACTION.find(reason)?.let { match ->
            put("anr.action", match.groupValues[1].takeIf(REPORTABLE_ACTION::matches) ?: OTHER)
        }
    }
}

private fun inputTimeoutType(reason: String): String =
    when {
        "does not have a focused window" in reason -> "input_no_focused_window"
        "due to an unsignaled fence" in reason -> "input_gpu_stall"
        else -> "input_dispatching"
    }

private fun typeWithoutComponent(reason: String): String =
    when {
        reason.startsWith("ContentProvider not responding") -> "content_provider"
        reason.startsWith("No response to onStartJob") -> "job_start"
        reason.startsWith("No response to onStopJob") -> "job_stop"
        reason.startsWith("required notification not provided") -> "job_notification"
        reason.startsWith("Timed out while trying to bind") -> "job_bind"
        reason.startsWith("Process ") && reason.endsWith(" failed to complete startup") -> "app_start"
        reason.startsWith("App requested: ") -> "app_requested"
        else -> UNKNOWN_TYPE
    }

private fun findComponent(
    reason: String,
    packageName: String,
    declaredComponents: Set<String>,
): String? =
    Regex("""(?<![\w.])${Regex.escape(packageName)}/([\w.$]+)""")
        .findAll(reason)
        .map { it.groupValues[1] }
        .map { if (it.startsWith('.')) packageName + it else it }
        .firstOrNull(declaredComponents::contains)

/** Components in the merged manifest: ours and those of the libraries we ship. */
private fun Context.declaredComponents(): Set<String> {
    val flags =
        PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or
            PackageManager.GET_PROVIDERS or PackageManager.MATCH_DISABLED_COMPONENTS
    val info = packageManager.getPackageInfo(packageName, flags)
    return listOfNotNull(info.activities, info.services, info.receivers, info.providers)
        .flatMap { components -> components.map { it.name } }
        .toSet()
}
