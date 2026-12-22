package com.metrolist.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import timber.log.Timber
import com.metrolist.shared.settings.Settings as SharedPreferences

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action !in bootActions || !SharedPreferences.shared.openOnBoot) return
        if (!canOpenOnBoot(context)) {
            Timber.tag(TAG).w("Skipped opening on boot: display over other apps is not allowed")
            return
        }
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    companion object {
        private const val TAG = "BootReceiver"

        // Some car head units and phones resume from a quick boot without sending BOOT_COMPLETED.
        private val bootActions =
            setOf(
                Intent.ACTION_BOOT_COMPLETED,
                "android.intent.action.QUICKBOOT_POWERON",
                "com.htc.intent.action.QUICKBOOT_POWERON",
            )

        /** Android 10 and later block background activity starts unless the app can draw over other apps. */
        fun canOpenOnBoot(context: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || Settings.canDrawOverlays(context)
    }
}
