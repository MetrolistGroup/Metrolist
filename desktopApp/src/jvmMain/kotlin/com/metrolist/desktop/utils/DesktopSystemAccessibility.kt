package com.metrolist.desktop.utils

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalWindowInfo
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.SystemAccessibility
import com.metrolist.shared.utils.OsUtil
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reads the system's accessibility choices when the window opens and each time it gets focus, because changing them
 * means leaving the app.
 */
@Composable
internal fun SystemAccessibilityEffect() {
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) {
        Settings.shared.systemAccessibility = withContext(Dispatchers.IO) { readSystemAccessibility() }
    }
}

private fun readSystemAccessibility(): SystemAccessibility =
    when {
        OsUtil.isWindows -> readWindowsAccessibility()
        OsUtil.isMac -> readMacAccessibility()
        OsUtil.isLinux -> readLinuxAccessibility()
        else -> SystemAccessibility()
    }

private const val HIGH_CONTRAST_ON = 0x1
private const val CLIENT_AREA_ANIMATION_BYTE = 4
private const val CLIENT_AREA_ANIMATION_BIT = 0x2

private fun readWindowsAccessibility(): SystemAccessibility {
    fun <T> value(read: () -> T): T? =
        try {
            read()
        } catch (_: LinkageError) {
            null
        } catch (_: RuntimeException) {
            // Windows creates some of these values only after the first change.
            null
        }
    val user = WinReg.HKEY_CURRENT_USER
    val highContrast =
        value { Advapi32Util.registryGetStringValue(user, "Control Panel\\Accessibility\\HighContrast", "Flags") }?.toIntOrNull() ?: 0
    val preferences = value { Advapi32Util.registryGetBinaryValue(user, "Control Panel\\Desktop", "UserPreferencesMask") }
    val animations = preferences?.getOrNull(CLIENT_AREA_ANIMATION_BYTE)?.let { it.toInt() and CLIENT_AREA_ANIMATION_BIT != 0 } ?: true
    val transparency =
        value {
            Advapi32Util.registryGetIntValue(
                user,
                "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
                "EnableTransparency",
            )
        }
    val textPercent = value { Advapi32Util.registryGetIntValue(user, "Software\\Microsoft\\Accessibility", "TextScaleFactor") }
    return SystemAccessibility(
        contrast = if (highContrast and HIGH_CONTRAST_ON != 0) 1f else 0f,
        motionScale = if (animations) 1f else 0f,
        blurDisabled = transparency == 0,
        textScale = ((textPercent ?: 100) / 100f).coerceIn(1f, 2.25f),
    )
}

private fun readMacAccessibility(): SystemAccessibility =
    try {
        // Loading the framework registers NSWorkspace.
        NativeLibrary.getInstance("AppKit")
        val objc = NativeLibrary.getInstance("objc")
        val send = objc.getFunction("objc_msgSend")

        fun selector(name: String): Pointer = objc.getFunction("sel_registerName").invokePointer(arrayOf(name))
        val workspaceClass = objc.getFunction("objc_getClass").invokePointer(arrayOf("NSWorkspace"))
        val workspace = send.invokePointer(arrayOf(workspaceClass, selector("sharedWorkspace")))

        // An Objective-C BOOL only sets the lowest byte of the result.
        fun isOn(property: String): Boolean = send.invokeInt(arrayOf(workspace, selector(property))) and 0xFF != 0
        SystemAccessibility(
            contrast = if (isOn("accessibilityDisplayShouldIncreaseContrast")) 1f else 0f,
            reducedMotion = isOn("accessibilityDisplayShouldReduceMotion"),
            blurDisabled = isOn("accessibilityDisplayShouldReduceTransparency"),
        )
    } catch (_: LinkageError) {
        SystemAccessibility()
    } catch (_: RuntimeException) {
        SystemAccessibility()
    }

private fun readLinuxAccessibility(): SystemAccessibility =
    parsePortalAccessibility(
        WaylandScale
            .runCommand(
                "gdbus",
                "call",
                "--session",
                "--timeout",
                "2",
                "--dest",
                "org.freedesktop.portal.Desktop",
                "--object-path",
                "/org/freedesktop/portal/desktop",
                "--method",
                "org.freedesktop.portal.Settings.ReadAll",
                "['org.freedesktop.appearance', 'org.gnome.desktop.interface', 'org.gnome.desktop.a11y.interface', " +
                    "'org.kde.kdeglobals.KDE']",
            ).orEmpty(),
    )

private val portalHighContrast = Regex("'contrast': <uint32 1>|'high-contrast': <true>")
private val portalReducedMotion = Regex("'reduced-motion': <(?:uint32 1|'reduce')>")
private val portalAnimationsOff = Regex("'enable-animations': <false>")
private val kdeAnimationFactor = Regex("'AnimationDurationFactor': <'?([0-9.]+)'?>")

/**
 * Reads the printed reply of the portal's `ReadAll`. The text scale is left out, because desktops already add it to the
 * display scale the window uses.
 */
private fun parsePortalAccessibility(reply: String): SystemAccessibility {
    val kdeScale =
        kdeAnimationFactor
            .find(reply)
            ?.groupValues
            ?.get(1)
            ?.toFloatOrNull()
            ?.coerceIn(0f, 1f) ?: 1f
    return SystemAccessibility(
        contrast = if (portalHighContrast.containsMatchIn(reply)) 1f else 0f,
        motionScale = if (portalAnimationsOff.containsMatchIn(reply)) 0f else kdeScale,
        reducedMotion = portalReducedMotion.containsMatchIn(reply),
    )
}
