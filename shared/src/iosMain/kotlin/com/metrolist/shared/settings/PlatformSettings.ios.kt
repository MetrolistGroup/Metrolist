package com.metrolist.shared.settings

import com.russhwolf.settings.NSUserDefaultsSettings
import platform.Foundation.NSUserDefaults
import com.russhwolf.settings.Settings as MultiplatformSettings

internal actual fun defaultMultiplatformSettings(): MultiplatformSettings {
    val defaults = NSUserDefaults.standardUserDefaults
    return IosSecureSettings(NSUserDefaultsSettings(defaults))
}

/** Returns true when credentials that were locked at launch became available. Call on the main thread. */
internal fun recoverIosCredentials(): Boolean {
    val settings = Settings.shared
    if ((settings.settings as? IosSecureSettings)?.recover() != true) return false
    settings.finishPendingSecretMigrations()
    settings.refreshStoredValues()
    return true
}

internal actual fun defaultMinimizeToTrayOnClose(): Boolean = false

internal actual fun isDesktopMac(): Boolean = false

internal actual fun defaultAppIconKey(): String = if (isSeasonalIconDefault()) "CHRISTMAS" else "ORIGINAL"
