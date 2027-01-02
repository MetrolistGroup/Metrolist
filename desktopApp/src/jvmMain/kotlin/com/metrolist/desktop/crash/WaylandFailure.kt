package com.metrolist.desktop.crash

import com.metrolist.desktop.state.DesktopLocaleManager
import com.metrolist.desktop.utils.WaylandScale
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.app_name
import com.metrolist.shared.generated.resources.desktop_wayland_unavailable
import com.metrolist.shared.generated.resources.desktop_wayland_unavailable_flatpak
import com.metrolist.shared.settings.Settings
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import dev.nucleusframework.core.runtime.NucleusApp
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Handles a window that never opened on Wayland when no X11 display can take over: the app retries once with software
 * rendering, then explains the failure. The Linux launchers start a helper that reads [STATUS_PIPE_VARIABLE]. The pipe
 * closes with this process, so the helper also notices driver crashes. It then retries, or starts the app with [ARGUMENT].
 */
internal object WaylandFailure {
    const val ARGUMENT = "--wayland-failed"
    const val STATUS_PIPE_VARIABLE = "METROLIST_WAYLAND_STATUS_PIPE"
    private const val GTK_MESSAGE_ERROR = 3
    private const val GTK_BUTTONS_CLOSE = 2

    private val settled = AtomicBoolean(false)

    @Volatile private var openingThread: Thread? = null

    private val statusPipe: File? get() = System.getenv(STATUS_PIPE_VARIABLE)?.let(::File)?.takeIf(File::exists)

    /** True when the launcher's helper shows the message once this process exits. */
    val hasLauncherHelper: Boolean get() = statusPipe != null

    /** True while the current thread is still opening the first window. */
    val isOpeningWindow: Boolean get() = openingThread == Thread.currentThread()

    fun windowOpening() {
        if (settled.get() || openingThread != null) return
        if (!WaylandScale.isNativeWaylandActive() || WaylandScale.hasX11Display()) return
        openingThread = Thread.currentThread()
        report(if (WaylandScale.usesSoftwareRendering) "opening-software" else "opening")
    }

    /** The window drew its frames, or the app stops for a reason other than Wayland. */
    fun windowSettled() {
        if (!settled.compareAndSet(false, true)) return
        openingThread = null
        report("settled")
    }

    private fun report(state: String) {
        val pipe = statusPipe ?: return
        // Opening a FIFO for reading and writing never blocks, even when the helper is gone.
        runCatching { RandomAccessFile(pipe, "rw").use { it.write("$state\n".toByteArray()) } }
            .onFailure { System.err.println("[WaylandFailure] Could not report window state: ${it.javaClass.simpleName}") }
    }

    /** GTK draws this dialog in shared memory, so it opens without EGL. */
    fun showDialog() {
        val _ = runCatching { DesktopLocaleManager.apply(Settings.shared.appLanguage) }
        val flatpakId = System.getenv("FLATPAK_ID")?.takeIf(String::isNotBlank)
        val message =
            runBlocking {
                if (flatpakId == null) {
                    getString(Res.string.desktop_wayland_unavailable)
                } else {
                    getString(
                        Res.string.desktop_wayland_unavailable_flatpak,
                        "flatpak override --user --socket=x11 $flatpakId",
                    )
                }
            }
        System.err.println(message)
        val gtk = Native.load("gtk-3", Gtk::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8"))
        if (gtk.gtk_init_check(null, null) == 0) return
        (flatpakId ?: NucleusApp.linuxDesktopEntryId)?.let(gtk::g_set_prgname)
        val dialog = gtk.gtk_message_dialog_new(null, 0, GTK_MESSAGE_ERROR, GTK_BUTTONS_CLOSE, "%s", message) ?: return
        gtk.gtk_window_set_title(dialog, runBlocking { getString(Res.string.app_name) })
        val _ = gtk.gtk_dialog_run(dialog)
        gtk.gtk_widget_destroy(dialog)
    }

    @Suppress("FunctionName")
    interface Gtk : Library {
        fun gtk_init_check(
            argc: Pointer?,
            argv: Pointer?,
        ): Int

        fun g_set_prgname(prgname: String)

        fun gtk_message_dialog_new(
            parent: Pointer?,
            flags: Int,
            type: Int,
            buttons: Int,
            format: String,
            vararg arguments: Any,
        ): Pointer?

        fun gtk_window_set_title(
            window: Pointer,
            title: String,
        )

        fun gtk_dialog_run(dialog: Pointer): Int

        fun gtk_widget_destroy(widget: Pointer)
    }
}
