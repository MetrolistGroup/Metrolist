package com.metrolist.android.utils

import android.app.UiModeManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import com.metrolist.android.R

fun Context.isAndroidTv(): Boolean {
    val uiModeManager = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    return uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
        packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
}

internal fun isAndroidAutomotive(
    hasAutomotiveFeature: Boolean,
    currentModeType: Int?,
): Boolean = hasAutomotiveFeature || currentModeType == Configuration.UI_MODE_TYPE_CAR

fun Context.isAndroidAutomotive(): Boolean {
    val uiModeManager = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    return isAndroidAutomotive(
        hasAutomotiveFeature = packageManager.hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE),
        currentModeType = uiModeManager?.currentModeType,
    )
}

fun Context.startActivitySafely(intent: Intent): Boolean = launchActivitySafely { startActivity(intent) }

fun <I> ActivityResultLauncher<I>.launchSafely(
    context: Context,
    input: I,
) {
    context.launchActivitySafely { launch(input) }
}

private inline fun Context.launchActivitySafely(launch: () -> Unit): Boolean {
    try {
        launch()
        return true
    } catch (_: ActivityNotFoundException) {
    } catch (_: SecurityException) {
    }
    Toast.makeText(this, R.string.external_activity_unavailable, Toast.LENGTH_LONG).show()
    return false
}
