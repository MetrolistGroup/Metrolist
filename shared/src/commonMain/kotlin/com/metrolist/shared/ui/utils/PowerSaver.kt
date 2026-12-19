package com.metrolist.shared.ui.utils

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.metrolist.shared.settings.Settings

/**
 * True while the device is in Battery Saver or the battery is nearly empty. The Android app keeps
 * [deviceLow] up to date; heavy visual effects check [reduceEffects] before drawing.
 */
object PowerSaver {
    var deviceLow by mutableStateOf(false)

    val reduceEffects: Boolean
        get() = deviceLow && Settings.shared.autoSaverOnPowerSave
}
