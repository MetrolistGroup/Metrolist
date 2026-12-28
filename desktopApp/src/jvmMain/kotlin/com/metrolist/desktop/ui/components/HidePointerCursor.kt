package com.metrolist.desktop.ui.components

import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalWindowInfo
import com.metrolist.desktop.utils.WaylandScale
import com.metrolist.shared.utils.Logger
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.awt.Cursor
import java.awt.Point
import java.awt.Toolkit
import java.awt.image.BufferedImage

/** Hides the pointer over this element while [hidden] is true. */
@Composable
internal fun Modifier.hidePointerCursor(hidden: Boolean): Modifier =
    if (WaylandScale.isNativeWaylandActive()) hideWaylandCursor(hidden) else hideAwtCursor(hidden)

@Composable
private fun Modifier.hideAwtCursor(hidden: Boolean): Modifier {
    val blankCursor =
        remember {
            runCatching {
                val image = BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB)
                PointerIcon(Toolkit.getDefaultToolkit().createCustomCursor(image, Point(0, 0), "blank_cursor"))
            }.getOrDefault(PointerIcon.Default)
        }
    return pointerHoverIcon(if (hidden) blankCursor else PointerIcon.Default)
}

/**
 * Tao has no blank pointer icon, so GDK hides the cursor. Showing it again needs no native call: Tao sets the GDK
 * cursor whenever the hovered icon changes, so leaving [placeholder] for any other icon replaces the blank cursor.
 */
@Composable
private fun Modifier.hideWaylandCursor(hidden: Boolean): Modifier {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val hide = hidden && hovered && LocalWindowInfo.current.isWindowFocused
    // Looks like the default icon to Tao, but is not equal to PointerIcon.Default.
    val placeholder = remember { PointerIcon(Cursor(Cursor.DEFAULT_CURSOR)) }
    LaunchedEffect(hide) {
        if (!hide) return@LaunchedEffect
        // Tao applies the placeholder from its event queue, which would undo an earlier call.
        repeat(2) { withFrameNanos {} }
        GdkCursor.hide()
    }
    return hoverable(interactionSource)
        .pointerHoverIcon(if (hide) placeholder else PointerIcon.Default, overrideDescendants = hide)
}

private object GdkCursor {
    private const val GDK_BLANK_CURSOR = -2

    /** Blanks the cursor of the window under the pointer. Must run on the GTK thread. */
    fun hide() {
        runCatching {
            val display = Gdk.lib.gdk_display_get_default() ?: return
            val seat = Gdk.lib.gdk_display_get_default_seat(display) ?: return
            val pointer = Gdk.lib.gdk_seat_get_pointer(seat) ?: return
            val window = Gdk.lib.gdk_device_get_window_at_position(pointer, null, null) ?: return
            val blank = Gdk.lib.gdk_cursor_new_for_display(display, GDK_BLANK_CURSOR) ?: return
            Gdk.lib.gdk_window_set_cursor(Gdk.lib.gdk_window_get_toplevel(window), blank)
            // The window keeps its own reference.
            Gdk.lib.g_object_unref(blank)
        }.onFailure { Logger.w("GdkCursor", "Cannot hide the pointer", it) }
    }

    @Suppress("FunctionName")
    private interface Gdk : Library {
        fun gdk_display_get_default(): Pointer?

        fun gdk_display_get_default_seat(display: Pointer): Pointer?

        fun gdk_seat_get_pointer(seat: Pointer): Pointer?

        fun gdk_device_get_window_at_position(
            device: Pointer,
            x: Pointer?,
            y: Pointer?,
        ): Pointer?

        fun gdk_window_get_toplevel(window: Pointer): Pointer

        fun gdk_cursor_new_for_display(
            display: Pointer,
            cursorType: Int,
        ): Pointer?

        fun gdk_window_set_cursor(
            window: Pointer,
            cursor: Pointer?,
        )

        fun g_object_unref(instance: Pointer)

        companion object {
            val lib: Gdk by lazy { Native.load("gdk-3", Gdk::class.java) }
        }
    }
}
