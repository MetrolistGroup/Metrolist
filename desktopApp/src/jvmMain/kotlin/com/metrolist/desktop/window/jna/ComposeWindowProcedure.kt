package com.metrolist.desktop.window.jna

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.graphics.Color
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.desktop.utils.AppLogger
import com.metrolist.desktop.utils.invalidateDesktopAccentColorCache
import com.metrolist.desktop.window.findSkiaLayer
import com.metrolist.desktop.window.jna.structure.MENUITEMINFO
import com.metrolist.desktop.window.jna.structure.WinUserConst
import com.metrolist.desktop.window.jna.structure.WinUserConst.HTBOTTOM
import com.metrolist.desktop.window.jna.structure.WinUserConst.HTBOTTOMLEFT
import com.metrolist.desktop.window.jna.structure.WinUserConst.HTBOTTOMRIGHT
import com.metrolist.desktop.window.jna.structure.WinUserConst.HTCAPTION
import com.metrolist.desktop.window.jna.structure.WinUserConst.HTLEFT
import com.metrolist.desktop.window.jna.structure.WinUserConst.HTRIGHT
import com.metrolist.desktop.window.jna.structure.WinUserConst.HTTOP
import com.metrolist.desktop.window.jna.structure.WinUserConst.HTTOPLEFT
import com.metrolist.desktop.window.jna.structure.WinUserConst.HTTOPRIGHT
import com.metrolist.desktop.window.jna.structure.WinUserConst.MFT_STRING
import com.metrolist.desktop.window.jna.structure.WinUserConst.MIIM_STATE
import com.metrolist.desktop.window.jna.structure.WinUserConst.SC_CLOSE
import com.metrolist.desktop.window.jna.structure.WinUserConst.SC_MOVE
import com.metrolist.desktop.window.jna.structure.WinUserConst.SC_RESTORE
import com.metrolist.desktop.window.jna.structure.WinUserConst.SC_SIZE
import com.metrolist.desktop.window.jna.structure.WinUserConst.SIZE_MINIMIZED
import com.metrolist.desktop.window.jna.structure.WinUserConst.SWP_FRAME_ONLY
import com.metrolist.desktop.window.jna.structure.WinUserConst.TPM_RETURNCMD
import com.metrolist.desktop.window.jna.structure.WinUserConst.WA_INACTIVE
import com.metrolist.desktop.window.jna.structure.WinUserConst.WINT_MAX
import com.metrolist.desktop.window.jna.structure.WinUserConst.WM_ACTIVATE
import com.metrolist.desktop.window.jna.structure.WinUserConst.WM_NCCALCSIZE
import com.metrolist.desktop.window.jna.structure.WinUserConst.WM_NCHITTEST
import com.metrolist.desktop.window.jna.structure.WinUserConst.WM_NCMOUSEMOVE
import com.metrolist.desktop.window.jna.structure.WinUserConst.WM_NCRBUTTONUP
import com.metrolist.desktop.window.jna.structure.WinUserConst.WM_SETTINGCHANGE
import com.metrolist.desktop.window.jna.structure.WindowMargins
import com.metrolist.desktop.window.jna.structure.isWindows11OrLater
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.BaseTSD.LONG_PTR
import com.sun.jna.platform.win32.Shell32
import com.sun.jna.platform.win32.ShellAPI
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinDef.DWORD
import com.sun.jna.platform.win32.WinDef.HMENU
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.LPARAM
import com.sun.jna.platform.win32.WinDef.LRESULT
import com.sun.jna.platform.win32.WinDef.UINT
import com.sun.jna.platform.win32.WinDef.WPARAM
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.platform.win32.WinUser.WM_DESTROY
import com.sun.jna.platform.win32.WinUser.WM_SIZE
import com.sun.jna.platform.win32.WinUser.WS_CAPTION
import com.sun.jna.platform.win32.WinUser.WS_SYSMENU
import com.sun.jna.ptr.IntByReference
import org.jetbrains.skiko.GraphicsApi
import org.jetbrains.skiko.SkiaLayer
import org.jetbrains.skiko.currentSystemTheme
import java.awt.EventQueue
import java.awt.Frame
import java.awt.Window

internal class ComposeWindowProcedure(
    private val window: Window,
    private val hitTest: (x: Float, y: Float) -> Int,
    private val onWindowInsetUpdate: (WindowInsets) -> Unit,
) : WindowProcedure {
    private companion object {
        const val WM_NCDESTROY = 0x0082
        const val WM_MOVE = 0x0003
        const val WM_WINDOWPOSCHANGED = 0x0047
        const val WM_DPICHANGED = 0x02E0
        const val WM_COMMAND = 0x0111
        const val THBN_CLICKED = 0x1800L
        const val ABM_GETAUTOHIDEBAREX = 0x0000000B
        val AUTO_HIDE_EDGES = intArrayOf(ShellAPI.ABE_BOTTOM, ShellAPI.ABE_TOP, ShellAPI.ABE_LEFT, ShellAPI.ABE_RIGHT)
    }

    private val windowPointer =
        (this.window as? ComposeWindow)
            ?.windowHandle
            ?.let(::Pointer)
            ?: Native.getWindowPointer(this.window)

    val windowHandle = HWND(windowPointer)

    private val taskbarButtonCreatedMessage = User32Extend.instance?.RegisterWindowMessage("TaskbarButtonCreated") ?: 0
    var taskbarGeneration by mutableIntStateOf(0)
        private set
    var onTaskbarClick: ((Int) -> Unit)? = null

    @Volatile
    var isDestroyed = false
        private set

    private var hitResult = 1

    private val dwmApi =
        "dwmapi"
            .runCatching(NativeLibrary::getInstance)
            .onFailure { println("Could not load dwmapi library") }
            .getOrNull()

    private var defaultWindowProcedure = User32Extend.instance?.setWindowLong(windowHandle, WinUser.GWL_WNDPROC, this) ?: LONG_PTR(-1)

    private var dpi = UINT(0)
    private var width = 0
    private var height = 0
    private var isMinimized = false
    private var frameX = 0
    private var frameY = 0
    private var edgeX = 0
    private var edgeY = 0
    private var padding = 0
    private var windowInfoDirty = true
    private val windowRect = WinDef.RECT()
    private var isMaximized = User32Extend.instance?.isWindowInMaximized(windowHandle) == true

    var isWindowFrameAccentColorEnabled by mutableStateOf(isAccentColorWindowFrame())

    var windowFrameColor by mutableStateOf(currentAccentColor())

    var windowTheme by mutableStateOf(currentSystemTheme)

    var isWindowActive by mutableStateOf(true)

    val skiaLayerProcedure =
        (window as? ComposeWindow)?.findSkiaLayer()?.let {
            SkiaLayerWindowProcedure(
                skiaLayer = it,
                hitTest = { x, y ->
                    if (windowInfoDirty || width <= 0 || height <= 0 || dpi.toInt() == 0) {
                        updateWindowInfo()
                    }
                    val horizontalPadding = frameX
                    val verticalPadding = frameY
                    hitResult =
                        when {
                            isMaximized -> hitTest(x, y)
                            x <= horizontalPadding && y > verticalPadding && y < height - verticalPadding -> HTLEFT
                            x <= horizontalPadding && y <= verticalPadding -> HTTOPLEFT
                            x <= horizontalPadding -> HTBOTTOMLEFT
                            y <= verticalPadding && x > horizontalPadding && x < width - horizontalPadding -> HTTOP
                            y <= verticalPadding && x <= horizontalPadding -> HTTOPLEFT
                            y <= verticalPadding -> HTTOPRIGHT
                            x >= width - horizontalPadding && y > verticalPadding && y < height - verticalPadding -> HTRIGHT
                            x >= width - horizontalPadding && y <= verticalPadding -> HTTOPRIGHT
                            x >= width - horizontalPadding -> HTBOTTOMRIGHT
                            y >= height - verticalPadding && x > horizontalPadding && x < width - horizontalPadding -> HTBOTTOM
                            y >= height - verticalPadding && x <= horizontalPadding -> HTBOTTOMLEFT
                            y >= height - verticalPadding -> HTBOTTOMRIGHT
                            else -> hitTest(x, y)
                        }
                    hitResult
                },
            )
        }

    init {
        enableResizability()
        enableBorderAndShadow()
        (window as? ComposeWindow)?.findSkiaLayer()?.onStateChanged(SkiaLayer.PropertyKind.Renderer) {
            if (!isDestroyed) extendFrameIntoClientArea()
        }
        // The window is already shown with the startup screen, so Windows keeps the native title bar until it recomputes the frame.
        User32Extend.instance?.SetWindowPos(windowHandle, null, 0, 0, 0, 0, SWP_FRAME_ONLY)
    }

    var isFullscreen: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                windowInfoDirty = true
            }
        }

    override fun callback(
        hWnd: HWND,
        uMsg: Int,
        wParam: WPARAM,
        lParam: LPARAM,
    ): LRESULT {
        if (uMsg == WM_NCDESTROY) isDestroyed = true
        if (uMsg == WM_SIZE || uMsg == WM_MOVE || uMsg == WM_WINDOWPOSCHANGED || uMsg == WM_DPICHANGED) {
            windowInfoDirty = true
        }
        if (uMsg == WM_SETTINGCHANGE) {
            val changedKey = lParam.toLong().takeIf { it != 0L }?.let { Pointer(it).getWideString(0) }
            if (changedKey == "ImmersiveColorSet") {
                invalidateDesktopAccentColorCache()
                windowTheme = currentSystemTheme
                windowFrameColor = currentAccentColor()
                isWindowFrameAccentColorEnabled = isAccentColorWindowFrame()
            }
        }
        if (taskbarButtonCreatedMessage != 0 && uMsg == taskbarButtonCreatedMessage) {
            EventQueue.invokeLater { if (!isDestroyed) taskbarGeneration++ }
        }
        if (uMsg == WM_COMMAND && (wParam.toLong() ushr 16 and 0xffff) == THBN_CLICKED) {
            val id = (wParam.toLong() and 0xffff).toInt()
            EventQueue.invokeLater { if (!isDestroyed) onTaskbarClick?.invoke(id) }
        }
        if (isFullscreen) {
            if (uMsg == WM_NCCALCSIZE) {
                onWindowInsetUpdate(WindowInsets(0, 0, 0, 0))
                return LRESULT(0)
            }
            return User32Extend.instance?.CallWindowProc(defaultWindowProcedure, hWnd, uMsg, wParam, lParam)
                ?: LRESULT(0)
        }
        return when (uMsg) {
            // Returning zero makes the title bar and border part of the client area.
            WM_NCCALCSIZE -> {
                if (wParam.toInt() == 0) {
                    User32Extend.instance?.CallWindowProc(defaultWindowProcedure, hWnd, uMsg, wParam, lParam) ?: LRESULT(0)
                } else {
                    val user32 = User32Extend.instance ?: return LRESULT(0)
                    dpi = user32.GetDpiForWindow(hWnd)
                    frameX = user32.GetSystemMetricsForDpi(WinUser.SM_CXFRAME, dpi)
                    frameY = user32.GetSystemMetricsForDpi(WinUser.SM_CYFRAME, dpi)
                    edgeX = user32.GetSystemMetricsForDpi(WinUser.SM_CXEDGE, dpi)
                    edgeY = user32.GetSystemMetricsForDpi(WinUser.SM_CYEDGE, dpi)
                    padding = user32.GetSystemMetricsForDpi(WinUser.SM_CXPADDEDBORDER, dpi)
                    isMaximized = user32.isWindowInMaximized(hWnd)
                    var leftInset = if (isMaximized) frameX + padding else edgeX
                    var rightInset = if (isMaximized) frameX + padding else edgeX
                    var topInset = if (isMaximized) frameY + padding else edgeY
                    var bottomInset = if (isMaximized) frameY + padding else edgeY
                    if (isMaximized && lParam.toLong() != 0L) {
                        val clientRect = Pointer(lParam.toLong())
                        val proposedRect =
                            WinDef.RECT().apply {
                                left = clientRect.getInt(0)
                                top = clientRect.getInt(4)
                                right = clientRect.getInt(8)
                                bottom = clientRect.getInt(12)
                            }
                        val autoHideEdge = findAutoHideTaskbarEdge(user32, proposedRect)
                        if (autoHideEdge != null) {
                            val (edge, monitorRect) = autoHideEdge
                            // Leave a 1px inset on the auto-hide taskbar edge so Windows doesn't treat the maximized
                            // custom-chrome window as fullscreen and block the taskbar from appearing.
                            when (edge) {
                                ShellAPI.ABE_LEFT -> {
                                    clientRect.setInt(0, maxOf(clientRect.getInt(0), monitorRect.left + 1))
                                    leftInset = 0
                                }

                                ShellAPI.ABE_TOP -> {
                                    clientRect.setInt(4, maxOf(clientRect.getInt(4), monitorRect.top + 1))
                                    topInset = 0
                                }

                                ShellAPI.ABE_RIGHT -> {
                                    clientRect.setInt(8, minOf(clientRect.getInt(8), monitorRect.right - 1))
                                    rightInset = 0
                                }

                                ShellAPI.ABE_BOTTOM -> {
                                    clientRect.setInt(12, minOf(clientRect.getInt(12), monitorRect.bottom - 1))
                                    bottomInset = 0
                                }
                            }
                        }
                    }
                    onWindowInsetUpdate(
                        WindowInsets(
                            left = leftInset,
                            right = rightInset,
                            top = topInset,
                            bottom = bottomInset,
                        ),
                    )
                    LRESULT(0)
                }
            }

            WM_NCHITTEST -> {
                LRESULT(hitResult.toLong())
            }

            WM_DESTROY -> {
                User32Extend.instance?.CallWindowProc(defaultWindowProcedure, hWnd, uMsg, wParam, lParam) ?: LRESULT(0)
            }

            WM_SIZE -> {
                width = lParam.toInt() and 0xFFFF
                height = (lParam.toInt() shr 16) and 0xFFFF
                val minimized = wParam.toInt() == SIZE_MINIMIZED
                if (minimized != isMinimized) {
                    isMinimized = minimized
                    AppLogger.info("WindowsWindow", "WM_SIZE minimized=$minimized client=${width}x$height dpi=${dpi.toInt()}")
                    if (!minimized) {
                        EventQueue.invokeLater {
                            if (!isDestroyed) {
                                val layer = (window as? ComposeWindow)?.findSkiaLayer()
                                AppLogger.info(
                                    "WindowsWindow",
                                    "Restore reached EDT: window=${window.width}x${window.height} " +
                                        "state=${(window as? Frame)?.extendedState} showing=${window.isShowing} " +
                                        "layer=${layer?.width}x${layer?.height} showing=${layer?.isShowing}",
                                )
                            }
                        }
                    }
                }
                User32Extend.instance?.CallWindowProc(defaultWindowProcedure, hWnd, uMsg, wParam, lParam) ?: LRESULT(0)
            }

            WM_NCRBUTTONUP -> {
                if (wParam.toInt() == HTCAPTION) {
                    val user32 = User32Extend.instance ?: return LRESULT(0)
                    val oldStyle = user32.GetWindowLong(hWnd, WinUser.GWL_STYLE)
                    user32.SetWindowLong(hWnd, WinUser.GWL_STYLE, oldStyle or WS_SYSMENU)
                    val menu = user32.GetSystemMenu(hWnd, false)
                    user32.SetWindowLong(hWnd, WinUser.GWL_STYLE, oldStyle)
                    isMaximized = user32.isWindowInMaximized(hWnd)
                    if (menu != null) {
                        val menuItemInfo =
                            MENUITEMINFO().apply {
                                cbSize = this.size()
                                fMask = MIIM_STATE
                                fType = MFT_STRING
                            }

                        updateMenuItemInfo(menu, menuItemInfo, SC_RESTORE, isMaximized)
                        updateMenuItemInfo(menu, menuItemInfo, SC_MOVE, !isMaximized)
                        updateMenuItemInfo(menu, menuItemInfo, SC_SIZE, !isMaximized)
                        updateMenuItemInfo(menu, menuItemInfo, WinUser.SC_MINIMIZE, true)
                        updateMenuItemInfo(menu, menuItemInfo, WinUser.SC_MAXIMIZE, !isMaximized)
                        updateMenuItemInfo(menu, menuItemInfo, SC_CLOSE, true)

                        user32.SetMenuDefaultItem(menu, WINT_MAX, false)

                        val lParamValue = lParam.toInt()
                        val x = lParamValue.lowWord
                        val y = lParamValue.highWord

                        val ret = user32.TrackPopupMenu(menu, TPM_RETURNCMD, x, y, 0, hWnd, null)
                        if (ret != 0) {
                            user32.PostMessage(
                                hWnd,
                                WinUser.WM_SYSCOMMAND,
                                WPARAM(ret.toLong()),
                                LPARAM(0),
                            )
                        }
                    }
                }
                User32Extend.instance?.CallWindowProc(defaultWindowProcedure, hWnd, uMsg, wParam, lParam) ?: LRESULT(0)
            }

            WM_SETTINGCHANGE -> {
                User32Extend.instance?.CallWindowProc(defaultWindowProcedure, hWnd, uMsg, wParam, lParam) ?: LRESULT(0)
            }

            else -> {
                if (uMsg == WM_ACTIVATE) {
                    isWindowActive = wParam.toInt() != WA_INACTIVE
                }
                if (uMsg == WM_NCMOUSEMOVE) {
                    skiaLayerProcedure?.let {
                        User32Extend.instance?.PostMessage(it.contentHandle, uMsg, wParam, lParam)
                    }
                }
                User32Extend.instance?.CallWindowProc(defaultWindowProcedure, hWnd, uMsg, wParam, lParam) ?: LRESULT(0)
            }
        }
    }

    private fun findAutoHideTaskbarEdge(
        user32: User32Extend,
        proposedRect: WinDef.RECT,
    ): Pair<Int, WinDef.RECT>? {
        val monitor = user32.MonitorFromRect(proposedRect, WinUser.MONITOR_DEFAULTTONEAREST) ?: return null
        val monitorInfo = WinUser.MONITORINFO().apply { cbSize = size() }
        if (!user32.GetMonitorInfo(monitor, monitorInfo).booleanValue()) return null
        val monitorRect = monitorInfo.rcMonitor
        val workRect = monitorInfo.rcWork
        val appBarData =
            ShellAPI.APPBARDATA().apply {
                cbSize = DWORD(size().toLong())
                rc = monitorRect
            }
        val message = DWORD(ABM_GETAUTOHIDEBAREX.toLong())
        for (edge in AUTO_HIDE_EDGES) {
            val edgeTouchesMonitor =
                when (edge) {
                    ShellAPI.ABE_LEFT -> workRect.left == monitorRect.left
                    ShellAPI.ABE_TOP -> workRect.top == monitorRect.top
                    ShellAPI.ABE_RIGHT -> workRect.right == monitorRect.right
                    ShellAPI.ABE_BOTTOM -> workRect.bottom == monitorRect.bottom
                    else -> false
                }
            if (!edgeTouchesMonitor) continue
            appBarData.uEdge = UINT(edge.toLong())
            if (Shell32.INSTANCE.SHAppBarMessage(message, appBarData).toLong() != 0L) {
                return edge to monitorRect
            }
        }
        return null
    }

    // Refresh hit-test geometry when the window moves, resizes, or changes monitor DPI.
    private fun updateWindowInfo() {
        User32Extend.instance?.apply {
            dpi = GetDpiForWindow(windowHandle)
            frameX = GetSystemMetricsForDpi(WinUser.SM_CXFRAME, dpi)
            frameY = GetSystemMetricsForDpi(WinUser.SM_CYFRAME, dpi)

            if (GetWindowRect(windowHandle, windowRect)) {
                windowRect.read()
                width = windowRect.right - windowRect.left
                height = windowRect.bottom - windowRect.top
            }
            windowInfoDirty = false
        }
    }

    private fun updateMenuItemInfo(
        menu: HMENU,
        menuItemInfo: MENUITEMINFO,
        item: Int,
        enabled: Boolean,
    ) {
        menuItemInfo.fState = if (enabled) WinUserConst.MFS_ENABLED else WinUserConst.MFS_DISABLED
        User32Extend.instance?.SetMenuItemInfo(menu, item, false, menuItemInfo)
    }

    fun currentAccentColor(): Color {
        val value =
            Advapi32Util
                .registryGetIntValue(
                    WinReg.HKEY_CURRENT_USER,
                    "SOFTWARE\\Microsoft\\Windows\\DWM",
                    "AccentColor",
                ).toLong()
        val alpha = (value and 0xFF000000)
        val green = (value and 0xFF).shl(16)
        val blue = (value and 0xFF00)
        val red = (value and 0xFF0000).shr(16)
        return Color((alpha or green or blue or red).toInt())
    }

    fun isAccentColorWindowFrame(): Boolean =
        Advapi32Util.registryGetIntValue(
            WinReg.HKEY_CURRENT_USER,
            "SOFTWARE\\Microsoft\\Windows\\DWM",
            "ColorPrevalence",
        ) != 0

    /** Also requires resizable = true on the Compose Window. */
    private fun enableResizability() {
        User32Extend.instance?.updateWindowStyle(windowHandle) { oldStyle ->
            (oldStyle or WS_CAPTION) and WS_SYSMENU.inv()
        }
    }

    /** Zero margins disable the window border and shadow. */
    private fun extendFrameIntoClientArea() {
        // SOFTWARE_COMPAT copies frames through Java2D, which leaves the alpha byte at zero, so DWM would blend the
        // whole client area into the glass backdrop. A one-pixel top margin keeps the shadow without exposing content.
        val margins =
            if ((window as? ComposeWindow)?.findSkiaLayer()?.renderApi == GraphicsApi.SOFTWARE_COMPAT) {
                WindowMargins(leftBorderWidth = 0, rightBorderWidth = 0, topBorderHeight = 1, bottomBorderHeight = 0)
            } else {
                WindowMargins(leftBorderWidth = 0, rightBorderWidth = -1, topBorderHeight = 0, bottomBorderHeight = -1)
            }
        dwmApi
            ?.runCatching { getFunction("DwmExtendFrameIntoClientArea") }
            ?.onFailure { println("Could not enable window native decorations (border/shadow/rounded corners)") }
            ?.getOrNull()
            ?.invoke(arrayOf(windowHandle, margins))
    }

    private fun enableBorderAndShadow() {
        extendFrameIntoClientArea()

        if (isWindows11OrLater()) {
            dwmApi?.getFunction("DwmSetWindowAttribute")?.apply {
                invoke(
                    WinNT.HRESULT::class.java,
                    arrayOf(windowHandle, 35, IntByReference((0xFFFFFFFE).toInt()), 4),
                )
                invoke(
                    WinNT.HRESULT::class.java,
                    arrayOf(windowHandle, 38, IntByReference(2), 4),
                )
            }
        }
    }
}
