package com.metrolist.shared.utils

expect fun restartApp()

expect fun getUrlHost(url: String): String?

expect fun getDeviceDisplayMaxVideoHeight(): Int

expect val isPullToRefreshSupported: Boolean

expect val isDesktop: Boolean

internal expect val isLowMemoryAndroidDevice: Boolean

/** Whether lyrics motion steps on the 16 ms position grid instead of every vsync on fast displays. */
expect val pacesLyricsFrames: Boolean

expect fun openUrl(url: String)

expect fun tryOpenUrl(
    url: String,
    onResult: (Boolean) -> Unit,
)

expect fun getSystemLanguage(): String

expect fun getAppArchitecture(): String
