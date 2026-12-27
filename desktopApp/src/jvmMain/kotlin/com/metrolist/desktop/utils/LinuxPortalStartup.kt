@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE", "ktlint:standard:function-naming")

package com.metrolist.desktop.utils

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.SystemTheme
import com.metrolist.shared.utils.OsUtil
import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import org.jetbrains.compose.resources.DensityQualifier
import org.jetbrains.compose.resources.InternalResourceApi
import org.jetbrains.compose.resources.LanguageQualifier
import org.jetbrains.compose.resources.RegionQualifier
import org.jetbrains.compose.resources.ResourceEnvironment
import org.jetbrains.compose.resources.ScriptQualifier
import org.jetbrains.compose.resources.ThemeQualifier
import org.jetbrains.compose.resources.getResourceEnvironment
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.util.Locale

/**
 * Keeps startup independent of the XDG desktop portal. Compose and GTK call it synchronously and wait 25 seconds for each
 * unanswered call, so a stuck portal service kept the window closed for about a minute.
 */
internal object LinuxPortalStartup {
    private const val SESSION_BUS = 2
    private const val METHOD_CALL = 1
    private const val PORTAL_NAME = "org.freedesktop.portal.Desktop"
    private const val PORTAL_PATH = "/org/freedesktop/portal/desktop"

    // Nothing owns this name, so the bus answers a redirected call with an error at once.
    private const val UNOWNED_NAME = "com.metrolist.desktop.UnusedPortalProxy"

    private interface MessageFilter : Callback {
        fun invoke(
            connection: Pointer,
            message: Pointer,
            incoming: Int,
            userData: Pointer?,
        ): Pointer?
    }

    private interface Gio : Library {
        fun g_bus_get_sync(
            busType: Int,
            cancellable: Pointer?,
            error: PointerByReference?,
        ): Pointer?

        fun g_dbus_connection_add_filter(
            connection: Pointer,
            filter: MessageFilter,
            userData: Pointer?,
            freeUserData: Pointer?,
        ): Int

        fun g_dbus_connection_remove_filter(
            connection: Pointer,
            id: Int,
        )

        fun g_dbus_message_get_message_type(message: Pointer): Int

        fun g_dbus_message_get_path(message: Pointer): String?

        fun g_dbus_message_get_member(message: Pointer): String?

        fun g_dbus_message_get_arg0(message: Pointer): String?

        fun g_dbus_message_copy(
            message: Pointer,
            error: PointerByReference?,
        ): Pointer?

        fun g_dbus_message_set_destination(
            message: Pointer,
            destination: String,
        )

        fun g_object_unref(instance: Pointer)
    }

    private val gio: Gio by lazy { Native.load("gio-2.0", Gio::class.java) }

    // An object, because GDBus can still call the filter while it is being removed and JNA only keeps a weak reference.
    private object GtkInhibitFilter : MessageFilter {
        override fun invoke(
            connection: Pointer,
            message: Pointer,
            incoming: Int,
            userData: Pointer?,
        ): Pointer {
            if (incoming != 0 || !isGtkInhibitProxyCall(message)) return message
            // Sent messages are locked, so GDBus only accepts a changed copy.
            val copy = gio.g_dbus_message_copy(message, null) ?: return message
            gio.g_dbus_message_set_destination(copy, UNOWNED_NAME)
            gio.g_object_unref(message)
            return copy
        }
    }

    /** Skiko asks the portal for the color scheme on every resource lookup, but no bundled resource depends on it. */
    fun useLocalResourceEnvironment() {
        getResourceEnvironment = ::localResourceEnvironment
    }

    /**
     * Keeps Compose from asking the portal for the color scheme when a resource or theme lookup first runs.
     * Desktop screens take the theme from `Settings`, which `ThemeUtils` fills with a time limit, so no value is needed here.
     */
    @OptIn(InternalComposeUiApi::class)
    @Composable
    fun WithoutSystemThemeLookup(content: @Composable () -> Unit) {
        if (OsUtil.isLinux) CompositionLocalProvider(LocalSystemTheme provides SystemTheme.Unknown, content = content) else content()
    }

    /**
     * Runs [startGtk] while GTK's calls for its portal `Inhibit` proxy fail at once. GTK creates this proxy when the session
     * has no GNOME or Xfce session manager, as on KDE. The app never uses it, because [LinuxDisplayWakeLock] calls the portal
     * itself. [startGtk] receives a function that ends the filtering once GTK has started.
     */
    fun withoutGtkInhibitProxy(startGtk: (gtkStarted: () -> Unit) -> Unit) {
        val connection = runCatchingNative { gio.g_bus_get_sync(SESSION_BUS, null, null) } ?: return startGtk {}
        val id = runCatchingNative { gio.g_dbus_connection_add_filter(connection, GtkInhibitFilter, null, null) } ?: 0
        startGtk { if (id != 0) gio.g_dbus_connection_remove_filter(connection, id) }
    }

    private fun isGtkInhibitProxyCall(message: Pointer): Boolean {
        if (gio.g_dbus_message_get_message_type(message) != METHOD_CALL) return false
        return when (gio.g_dbus_message_get_member(message)) {
            "StartServiceByName" -> {
                gio.g_dbus_message_get_arg0(message) == PORTAL_NAME
            }

            "GetAll" -> {
                gio.g_dbus_message_get_path(message) == PORTAL_PATH &&
                    gio.g_dbus_message_get_arg0(message) == "org.freedesktop.portal.Inhibit"
            }

            else -> {
                false
            }
        }
    }

    private fun <T> runCatchingNative(block: () -> T): T? =
        try {
            block()
        } catch (error: LinkageError) {
            System.err.println("[LinuxPortalStartup] GDBus is unavailable: ${error.message}")
            null
        }

    @OptIn(InternalResourceApi::class)
    private fun localResourceEnvironment(): ResourceEnvironment {
        val locale = Locale.getDefault()
        val dpi =
            if (GraphicsEnvironment.isHeadless()) DensityQualifier.MDPI.dpi else Toolkit.getDefaultToolkit().screenResolution
        return ResourceEnvironment(
            language = LanguageQualifier(locale.language),
            script = ScriptQualifier(locale.script),
            region = RegionQualifier(locale.country),
            theme = ThemeQualifier.LIGHT,
            density = DensityQualifier.selectByValue(dpi),
        )
    }
}
