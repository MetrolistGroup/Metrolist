package com.metrolist.shared.settings

import com.russhwolf.settings.NSUserDefaultsSettings
import platform.Foundation.NSUserDefaults
import com.russhwolf.settings.Settings as MultiplatformSettings

internal actual fun defaultMultiplatformSettings(): MultiplatformSettings {
    val defaults = NSUserDefaults.standardUserDefaults
    return IosSecureSettings(NSUserDefaultsSettings(defaults))
}

internal actual fun defaultMinimizeToTrayOnClose(): Boolean = false

internal actual fun isDesktopMac(): Boolean = false
