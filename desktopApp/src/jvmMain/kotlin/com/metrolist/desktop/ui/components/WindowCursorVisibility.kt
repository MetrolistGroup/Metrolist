package com.metrolist.desktop.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import com.metrolist.desktop.utils.WaylandScale
import com.metrolist.desktop.window.LocalDesktopWindowScope
import com.metrolist.desktop.window.runOnDesktopUiThread
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import dev.nucleusframework.window.tao.TaoCursorIcon
import dev.nucleusframework.window.tao.TaoWindow
import java.awt.Point
import java.awt.Toolkit
import java.awt.image.BufferedImage

@Composable
internal fun rememberHidePointerCursorModifier(
    hidden: Boolean,
    assumeInsideUntilExit: Boolean = true,
): Modifier {
    val isNativeWayland = WaylandScale.isNativeWaylandActive()
    val blankCursor =
        remember(isNativeWayland) {
            if (isNativeWayland) {
                PointerIcon.Default
            } else {
                runCatching {
                    val img = BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB)
                    PointerIcon(Toolkit.getDefaultToolkit().createCustomCursor(img, Point(0, 0), "blank_cursor"))
                }.getOrDefault(PointerIcon.Default)
            }
        }
    val taoWindow = LocalDesktopWindowScope.current?.taoWindow
    var pointerInside by remember { mutableStateOf<Boolean?>(null) }
    var appliedNativeHide by remember { mutableStateOf(false) }
    val isPointerInside = pointerInside ?: assumeInsideUntilExit
    val shouldHideNative = hidden && isPointerInside

    LaunchedEffect(taoWindow, isNativeWayland, shouldHideNative) {
        if (taoWindow == null || !isNativeWayland) return@LaunchedEffect
        if (shouldHideNative) {
            // Wait for Compose to flush pointerHoverIcon(Default, overrideDescendants = true) to Tao first.
            repeat(2) { withFrameNanos {} }
            appliedNativeHide = true
            runOnDesktopUiThread { WaylandCursorHider.setHidden(taoWindow, true) }
        } else if (appliedNativeHide) {
            appliedNativeHide = false
            runOnDesktopUiThread { WaylandCursorHider.setHidden(taoWindow, false) }
        }
    }

    DisposableEffect(taoWindow, isNativeWayland) {
        onDispose {
            if (appliedNativeHide && taoWindow != null && isNativeWayland) {
                appliedNativeHide = false
                runOnDesktopUiThread { WaylandCursorHider.setHidden(taoWindow, false) }
            }
        }
    }

    val nativeBoundsTracker =
        if (isNativeWayland) {
            Modifier.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        when (event.type) {
                            PointerEventType.Exit -> pointerInside = false

                            PointerEventType.Enter,
                            PointerEventType.Move,
                            PointerEventType.Press,
                            PointerEventType.Release,
                            PointerEventType.Scroll,
                            -> pointerInside = true
                        }
                    }
                }
            }
        } else {
            Modifier
        }

    return Modifier
        .then(nativeBoundsTracker)
        .pointerHoverIcon(
            icon = if (hidden) blankCursor else PointerIcon.Default,
            overrideDescendants = hidden,
        )
}

private object WaylandCursorHider {
    private const val GDK_BLANK_CURSOR = -2

    @Suppress("FunctionName")
    private interface Gtk3 : Library {
        fun gtk_widget_get_window(widget: Pointer): Pointer?
    }

    @Suppress("FunctionName")
    private interface Gdk3 : Library {
        fun gdk_window_get_display(window: Pointer): Pointer?

        fun gdk_cursor_new_from_name(
            display: Pointer,
            name: String,
        ): Pointer?

        fun gdk_cursor_new_for_display(
            display: Pointer,
            cursorType: Int,
        ): Pointer?

        fun gdk_window_set_cursor(
            window: Pointer,
            cursor: Pointer?,
        )

        fun gdk_window_peek_children(window: Pointer): Pointer?
    }

    private val gtk by lazy { runCatching { Native.load("gtk-3", Gtk3::class.java) }.getOrNull() }
    private val gdk by lazy { runCatching { Native.load("gdk-3", Gdk3::class.java) }.getOrNull() }
    private val bridgeClass by lazy {
        runCatching { Class.forName("dev.nucleusframework.window.tao.ffi.NativeTaoBridge") }.getOrNull()
    }
    private val bridgeInstance by lazy { runCatching { bridgeClass?.getField("INSTANCE")?.get(null) }.getOrNull() }
    private val getGtkWindow by lazy {
        runCatching { bridgeClass?.getMethod("nativeLinuxGtkWindow", Long::class.javaPrimitiveType) }.getOrNull()
    }
    private val setCursorIcon by lazy {
        runCatching {
            bridgeClass?.getMethod("nativeSetCursorIcon", Long::class.javaPrimitiveType, Int::class.javaPrimitiveType)
        }.getOrNull()
    }
    private val getLastCursorIcon by lazy { runCatching { bridgeClass?.getMethod("getLastCursorIcon") }.getOrNull() }
    private var cachedBlank: Pair<Long, Pointer>? = null

    fun setHidden(
        taoWindow: TaoWindow,
        hidden: Boolean,
    ) {
        val gtkLib = gtk ?: return
        val gdkLib = gdk ?: return
        runCatching {
            val ptr = (getGtkWindow?.invoke(null, taoWindow.handle) as? Long) ?: 0L
            if (ptr == 0L) return
            val root = gtkLib.gtk_widget_get_window(Pointer(ptr)) ?: return
            if (hidden) {
                val display = gdkLib.gdk_window_get_display(root) ?: return
                val id = Pointer.nativeValue(display)
                val blank =
                    cachedBlank?.takeIf { it.first == id }?.second
                        ?: (
                            gdkLib.gdk_cursor_new_from_name(display, "none")
                                ?: gdkLib.gdk_cursor_new_for_display(display, GDK_BLANK_CURSOR)
                        )?.also { cachedBlank = id to it }
                        ?: return
                setCursorTree(gdkLib, root, blank)
            } else {
                setCursorTree(gdkLib, root, null)
                val lastIcons = bridgeInstance?.let { getLastCursorIcon?.invoke(it) as? Map<*, *> }
                val iconCode = (lastIcons?.get(taoWindow.handle) as? Int) ?: TaoCursorIcon.DEFAULT
                setCursorIcon?.invoke(null, taoWindow.handle, iconCode)
            }
        }
    }

    private fun setCursorTree(
        gdkLib: Gdk3,
        win: Pointer,
        cursor: Pointer?,
    ) {
        gdkLib.gdk_window_set_cursor(win, cursor)
        var node = gdkLib.gdk_window_peek_children(win)
        while (node != null) {
            node.getPointer(0L)?.let { setCursorTree(gdkLib, it, cursor) }
            node = node.getPointer(Native.POINTER_SIZE.toLong())
        }
    }
}
