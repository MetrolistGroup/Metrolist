package com.metrolist.desktop.utils

import androidx.compose.ui.graphics.Color
import com.metrolist.shared.utils.OsUtil
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg

private val accentCacheLock = Any()
private var accentCachePopulated = false
private var cachedAccentArgb: Int? = null

internal fun invalidateDesktopAccentColorCache() {
    synchronized(accentCacheLock) {
        accentCachePopulated = false
        cachedAccentArgb = null
    }
}

private fun readCachedWindowsAccentColor(): Int? =
    synchronized(accentCacheLock) {
        if (accentCachePopulated) return cachedAccentArgb
        val value =
            runCatching {
                Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER, "SOFTWARE\\Microsoft\\Windows\\DWM", "AccentColor")
            }.getOrNull()
        cachedAccentArgb = value
        accentCachePopulated = true
        value
    }

internal fun resolveDesktopSeedColor(
    configured: Color,
    useSystemAccent: Boolean,
    isWindows: Boolean = OsUtil.isWindows,
    readAccent: (() -> Int)? = null,
): Color {
    if (!isWindows || !useSystemAccent) return configured
    val value =
        if (readAccent != null) {
            runCatching { readAccent() }.getOrNull()
        } else {
            readCachedWindowsAccentColor()
        } ?: return configured
    return Color((value and -0x1000000) or ((value and 0xff) shl 16) or (value and 0xff00) or ((value ushr 16) and 0xff))
}
