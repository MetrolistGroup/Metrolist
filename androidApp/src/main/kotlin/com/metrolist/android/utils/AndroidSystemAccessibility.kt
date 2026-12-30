package com.metrolist.android.utils

import android.app.UiModeManager
import android.content.ContentResolver
import android.content.Context
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.annotation.MainThread
import com.metrolist.shared.settings.SystemAccessibility
import com.metrolist.shared.settings.Settings as AppSettings

/** Mirrors the system's accessibility choices into the app settings for as long as the process runs. */
internal object AndroidSystemAccessibility {
    // The constant is hidden, but apps may read it. "Allow window-level blurs" in the developer options sets it.
    private const val DISABLE_WINDOW_BLURS = "disable_window_blurs"

    private var started = false

    @MainThread
    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        val resolver = app.contentResolver
        val uiMode =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) app.getSystemService(UiModeManager::class.java) else null

        fun update() {
            AppSettings.shared.systemAccessibility =
                SystemAccessibility(
                    contrast =
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) uiMode?.contrast?.coerceIn(0f, 1f) ?: 0f else 0f,
                    motionScale = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f).coerceAtLeast(0f),
                    blurDisabled = resolver.areWindowBlursDisabled(),
                )
        }
        update()
        val observer =
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = update()
            }
        listOf(Settings.Global.ANIMATOR_DURATION_SCALE, DISABLE_WINDOW_BLURS).forEach {
            resolver.registerContentObserver(Settings.Global.getUriFor(it), false, observer)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            uiMode?.addContrastChangeListener(app.mainExecutor) { update() }
        }
    }

    private fun ContentResolver.areWindowBlursDisabled(): Boolean =
        try {
            Settings.Global.getInt(this, DISABLE_WINDOW_BLURS, 0) == 1
        } catch (_: SecurityException) {
            false
        }
}
