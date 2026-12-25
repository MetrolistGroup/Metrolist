package com.metrolist.android.utils

import android.app.UiModeManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.BatteryManager
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.core.content.ContextCompat
import com.metrolist.android.R

private const val FEATURE_TELEVISION = "android.hardware.type.television"
private const val FEATURE_FIRE_TV = "amazon.hardware.fire_tv"
private const val FEATURE_CHROME_OS = "org.chromium.arc"

fun Context.isAndroidTv(): Boolean {
    val uiModeManager = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    return uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
        packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
        packageManager.hasSystemFeature(FEATURE_TELEVISION) ||
        packageManager.hasSystemFeature(FEATURE_FIRE_TV) ||
        isUndeclaredTvBox()
}

// Cheap TV boxes ship phone builds that report no TV feature, but they are wired, mains-powered and have no touchscreen.
private fun Context.isUndeclaredTvBox(): Boolean =
    !packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN) &&
        packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST) &&
        packageManager.hasSystemFeature(PackageManager.FEATURE_ETHERNET) &&
        !packageManager.hasSystemFeature(PackageManager.FEATURE_PC) &&
        !packageManager.hasSystemFeature(FEATURE_CHROME_OS) &&
        !isAndroidAutomotive() &&
        !hasBattery()

private fun Context.hasBattery(): Boolean =
    ContextCompat
        .registerReceiver(this, null, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        ?.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true) ?: true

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
    onUnavailable: () -> Unit = {},
) {
    if (!context.launchActivitySafely { launch(input) }) onUnavailable()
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
