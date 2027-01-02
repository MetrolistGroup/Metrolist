package com.metrolist.desktop.utils

import androidx.compose.ui.window.WindowState
import com.metrolist.shared.utils.OsUtil
import java.awt.Component
import java.awt.Frame
import java.lang.reflect.Proxy

/**
 * Miniaturizes a macOS AWT window through AppKit directly. Calling `windowState.isMinimized = true`
 * (or `Frame.setExtendedState`) on a maximized window enters OpenJDK's `CPlatformWindow.waitForWindowState`,
 * which calls `Object.wait()` on the AWT EDT waiting for a `windowStateChanged` event dispatched on that
 * same thread, deadlocking the UI.
 */
internal fun minimizeMacWindow(
    window: Frame,
    windowState: WindowState,
) {
    if (!miniaturizeWithAppKit(window) && (window.extendedState and Frame.MAXIMIZED_BOTH) == 0) {
        windowState.isMinimized = true
    }
}

private fun miniaturizeWithAppKit(window: Frame): Boolean {
    if (!OsUtil.isMac || !window.isDisplayable) return false
    return runCatching {
        val getComponentAccessor =
            Class
                .forName("sun.awt.AWTAccessor")
                .getMethod("getComponentAccessor")
                .apply { isAccessible = true }
        val componentAccessor = getComponentAccessor.invoke(null) ?: return false
        val getPeer =
            Class
                .forName("sun.awt.AWTAccessor\$ComponentAccessor")
                .getMethod("getPeer", Component::class.java)
                .apply { isAccessible = true }
        val peer = getPeer.invoke(componentAccessor, window) ?: return false
        val lwWindowPeerClass = Class.forName("sun.lwawt.LWWindowPeer")
        if (!lwWindowPeerClass.isInstance(peer)) return false
        val getPlatformWindow = lwWindowPeerClass.getMethod("getPlatformWindow").apply { isAccessible = true }
        val platformWindow = getPlatformWindow.invoke(peer) ?: return false
        val cPlatformWindowClass = Class.forName("sun.lwawt.macosx.CPlatformWindow")
        if (!cPlatformWindowClass.isInstance(platformWindow)) return false
        val cfRetainedResourceClass = Class.forName("sun.lwawt.macosx.CFRetainedResource")
        val cfNativeActionClass = Class.forName("sun.lwawt.macosx.CFRetainedResource\$CFNativeAction")
        val execute = cfRetainedResourceClass.getMethod("execute", cfNativeActionClass).apply { isAccessible = true }
        val miniaturize =
            Class
                .forName("sun.lwawt.macosx.CWrapper\$NSWindow")
                .getDeclaredMethod("miniaturize", Long::class.javaPrimitiveType)
                .apply { isAccessible = true }
        var miniaturized = false
        val action =
            Proxy.newProxyInstance(cfNativeActionClass.classLoader, arrayOf(cfNativeActionClass)) { _, method, args ->
                if (method.name == "run" && args != null && args.size == 1) {
                    miniaturize.invoke(null, args[0])
                    miniaturized = true
                }
                null
            }
        execute.invoke(platformWindow, action)
        miniaturized
    }.onFailure { error ->
        AppLogger.warning("MacWindow", "Failed to miniaturize macOS window", error)
    }.getOrDefault(false)
}
