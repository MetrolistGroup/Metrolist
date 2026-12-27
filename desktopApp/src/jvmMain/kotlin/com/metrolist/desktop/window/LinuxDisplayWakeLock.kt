@file:Suppress("ktlint:standard:function-naming")

/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.window

import com.metrolist.desktop.input.X11
import com.metrolist.desktop.utils.WaylandScale
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.exceptions.DBusException
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import org.freedesktop.dbus.messages.Error as DBusError

private const val APP_ID = "com.metrolist.desktop"
private const val REPLY_TIMEOUT_MILLIS = 5_000L

// The idle flag has this value in both org.gnome.SessionManager and the desktop portal.
private const val INHIBIT_IDLE = 8L

private class InhibitService(
    val busName: String,
    val path: String,
    val interfaceName: String,
    val signature: String,
    val arguments: (reason: String) -> Array<Any>,
)

private val inhibitServices =
    listOf(
        InhibitService("org.freedesktop.ScreenSaver", "/org/freedesktop/ScreenSaver", "org.freedesktop.ScreenSaver", "ss") { reason ->
            arrayOf("Metrolist", reason)
        },
        InhibitService("org.gnome.SessionManager", "/org/gnome/SessionManager", "org.gnome.SessionManager", "susu") { reason ->
            arrayOf(APP_ID, UInt32(0), reason, UInt32(INHIBIT_IDLE))
        },
        // Last, because it also reports success when no desktop service acts on the request. Flatpak allows only this one.
        InhibitService(
            "org.freedesktop.portal.Desktop",
            "/org/freedesktop/portal/desktop",
            "org.freedesktop.portal.Inhibit",
            "sua{sv}",
        ) { reason -> arrayOf("", UInt32(INHIBIT_IDLE), mapOf("reason" to Variant(reason))) },
    )

/** Every request is tied to its connection, so closing the connection releases it, and so does a crash. */
internal class LinuxDisplayWakeLock : DisplayWakeLock {
    private var bus: DBusConnection? = null
    private var x11Display: Pointer? = null

    override fun acquire(reason: String) {
        release()
        // Window managers without a session service leave blanking to the X server.
        if (!WaylandScale.isNativeWaylandActive()) x11Display = suspendX11ScreenSaver()
        try {
            bus = inhibitOnSessionBus(reason)
        } catch (error: DBusException) {
            if (x11Display == null) throw error
        }
    }

    override fun release() {
        x11Display?.let { X11.INSTANCE.XCloseDisplay(it) }
        x11Display = null
        bus?.close()
        bus = null
    }

    private fun inhibitOnSessionBus(reason: String): DBusConnection {
        val connection = DBusConnectionBuilder.forSessionBus().withShared(false).build()
        var accepted = false
        try {
            val failures =
                inhibitServices.map { service ->
                    try {
                        connection.inhibit(service, reason)
                        accepted = true
                        return connection
                    } catch (error: DBusException) {
                        "${service.busName}: ${error.message}"
                    }
                }
            throw DBusException("No idle inhibitor accepted the request (${failures.joinToString()})")
        } finally {
            if (!accepted) connection.close()
        }
    }

    // Built as a plain message because native images would need reflection metadata for a proxy of each interface.
    private fun DBusConnection.inhibit(
        service: InhibitService,
        reason: String,
    ) {
        val call =
            messageFactory.createMethodCall(
                null,
                service.busName,
                service.path,
                service.interfaceName,
                "Inhibit",
                0,
                service.signature,
                *service.arguments(reason),
            )
        sendMessage(call)
        when (val reply = call.getReply(REPLY_TIMEOUT_MILLIS)) {
            null -> throw DBusException("no reply")
            is DBusError -> throw DBusException(reply.name)
        }
    }

    private fun suspendX11ScreenSaver(): Pointer? =
        try {
            val screenSaver = XScreenSaver.INSTANCE
            X11.INSTANCE.XOpenDisplay(null)?.also { display ->
                screenSaver.XScreenSaverSuspend(display, 1)
                X11.INSTANCE.XSync(display, false)
            }
        } catch (_: LinkageError) {
            null
        }
}

internal interface XScreenSaver : Library {
    fun XScreenSaverSuspend(
        display: Pointer,
        suspend: Int,
    )

    companion object {
        val INSTANCE: XScreenSaver by lazy { Native.load("Xss", XScreenSaver::class.java) }
    }
}
