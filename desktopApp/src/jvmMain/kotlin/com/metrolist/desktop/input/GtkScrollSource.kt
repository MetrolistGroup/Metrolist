package com.metrolist.desktop.input

import com.metrolist.shared.utils.Logger
import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.withSign

/**
 * Watches GTK's scroll events on native Wayland, for two things Tao does not do.
 *
 * Tao drops the device, so a touchpad and a wheel look alike. And GDK sends each wheel notch twice, as an
 * emulated click for old clients and as the real smooth event. A window gets both when a child widget selects
 * smooth scrolling, so one notch would scroll by the sum. The click cannot be dropped, because other windows
 * get nothing else, so its one unit is taken off the smooth event that follows.
 *
 * GTK emits these signals on Tao's main thread, which also dispatches them to Compose.
 */
internal object GtkScrollSource {
    private const val SCROLL_TIME = 20L
    private const val SCROLL_DIRECTION = 44L
    private const val SCROLL_DELTA_X = 72L
    private const val SCROLL_DELTA_Y = 80L
    private const val GDK_SCROLL_LEFT = 2
    private const val GDK_SCROLL_SMOOTH = 4
    private const val GDK_SOURCE_MOUSE = 0
    private const val GDK_SOURCE_TOUCHPAD = 6
    private const val GDK_SOURCE_TRACKPOINT = 7
    private const val G_VALUE_BYTES = 24L
    private const val KEEP_HOOK = 1

    private var installed = false
    private var touchpad: Boolean? = null
    private var click: Click? = null

    /** An emulated notch. The smooth event it doubles has the same [time]; [smoothRest] is what is left of that one. */
    private class Click(
        val time: Int,
        val horizontal: Boolean,
    ) {
        var smoothRest: Double? = null
    }

    // JNA callbacks must stay reachable for as long as GLib may call them.
    private val hook = ScrollHook()

    /** Must run on the GTK thread. Returns null when GTK cannot be watched. */
    fun install(): GtkScrollSource? {
        if (installed) return this
        return runCatching {
            val widgetClass = Gtk.lib.gtk_widget_get_type()
            GObject.lib.g_type_class_ref(widgetClass)
            val signal = GObject.lib.g_signal_lookup("scroll-event", widgetClass)
            check(signal != 0) { "GtkWidget has no scroll-event signal" }
            GObject.lib.g_signal_add_emission_hook(signal, 0, hook, null, null)
            installed = true
            this
        }.onFailure { Logger.w("GtkScrollSource", "Cannot watch GTK scroll events", it) }.getOrNull()
    }

    /** Whether the latest scroll event came from a touchpad or a trackpoint, or null when GTK does not say. */
    fun isTouchpad(): Boolean? = touchpad

    private fun onScroll(event: Pointer) {
        val time = event.getInt(SCROLL_TIME)
        val direction = event.getInt(SCROLL_DIRECTION)
        if (direction != GDK_SCROLL_SMOOTH) {
            touchpad = false
            if (click?.time != time) click = Click(time, horizontal = direction >= GDK_SCROLL_LEFT)
            return
        }
        touchpad =
            when (Gdk.lib.gdk_event_get_source_device(event)?.let(Gdk.lib::gdk_device_get_source)) {
                GDK_SOURCE_TOUCHPAD, GDK_SOURCE_TRACKPOINT -> true
                GDK_SOURCE_MOUSE -> false
                else -> null
            }
        val doubled = click?.takeIf { it.time == time } ?: return
        val field = if (doubled.horizontal) SCROLL_DELTA_X else SCROLL_DELTA_Y
        // The signal is emitted again on each parent widget, so the reduced value is computed only once.
        val rest =
            doubled.smoothRest ?: event.getDouble(field).let { max(abs(it) - 1.0, 0.0).withSign(it) }.also { doubled.smoothRest = it }
        event.setDouble(field, rest)
    }

    class ScrollHook : SignalEmissionHook {
        override fun invoke(
            hint: Pointer,
            valueCount: Int,
            values: Pointer,
            data: Pointer?,
        ): Int {
            if (valueCount > 1) GObject.lib.g_value_get_boxed(values.share(G_VALUE_BYTES))?.let(::onScroll)
            return KEEP_HOOK
        }
    }

    interface SignalEmissionHook : Callback {
        fun invoke(
            hint: Pointer,
            valueCount: Int,
            values: Pointer,
            data: Pointer?,
        ): Int
    }

    @Suppress("FunctionName")
    private interface GObject : Library {
        fun g_type_class_ref(type: Long): Pointer?

        fun g_signal_lookup(
            name: String,
            type: Long,
        ): Int

        fun g_signal_add_emission_hook(
            signal: Int,
            detail: Int,
            hook: SignalEmissionHook,
            data: Pointer?,
            destroyData: Pointer?,
        ): Long

        fun g_value_get_boxed(value: Pointer): Pointer?

        companion object {
            val lib: GObject by lazy { Native.load("gobject-2.0", GObject::class.java) }
        }
    }

    @Suppress("FunctionName")
    private interface Gtk : Library {
        fun gtk_widget_get_type(): Long

        companion object {
            val lib: Gtk by lazy { Native.load("gtk-3", Gtk::class.java) }
        }
    }

    @Suppress("FunctionName")
    private interface Gdk : Library {
        fun gdk_event_get_source_device(event: Pointer): Pointer?

        fun gdk_device_get_source(device: Pointer): Int

        companion object {
            val lib: Gdk by lazy { Native.load("gdk-3", Gdk::class.java) }
        }
    }
}
