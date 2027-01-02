package com.metrolist.desktop.crash

import com.metrolist.desktop.update.DesktopUpdateManager
import com.metrolist.desktop.utils.WaylandScale
import com.metrolist.desktop.utils.desktopRestartCommand
import com.metrolist.desktop.utils.prepareDesktopRelaunch
import com.metrolist.desktop.utils.saveDesktopFile
import com.metrolist.desktop.window.DesktopClipboard
import com.metrolist.shared.BuildConfig
import com.metrolist.shared.crash.CrashReport
import com.metrolist.shared.crash.FatalCrashHandler
import com.metrolist.shared.crash.FileCrashStore
import com.metrolist.shared.crash.redactCrashReport
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.crash_close
import com.metrolist.shared.generated.resources.crash_copy_logs
import com.metrolist.shared.generated.resources.crash_no_log
import com.metrolist.shared.generated.resources.crash_restart
import com.metrolist.shared.generated.resources.crash_save_log
import com.metrolist.shared.generated.resources.crash_screenshot_hint
import com.metrolist.shared.generated.resources.crash_share_title
import com.metrolist.shared.generated.resources.crash_title
import com.metrolist.shared.generated.resources.crash_updates_action
import com.metrolist.shared.generated.resources.crash_updates_checking
import com.metrolist.shared.generated.resources.crash_updates_error
import com.metrolist.shared.generated.resources.crash_updates_no_updates
import com.metrolist.shared.ui.utils.setText
import com.metrolist.shared.utils.XdgUtils
import com.metrolist.shared.utils.openUrl
import com.metrolist.shared.utils.runCatchingCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import java.awt.AWTError
import java.awt.BorderLayout
import java.awt.EventQueue
import java.awt.GraphicsEnvironment
import java.awt.HeadlessException
import java.awt.Toolkit
import java.awt.Window
import java.io.File
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JButton
import javax.swing.JFileChooser
import javax.swing.JFrame
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextArea
import javax.swing.WindowConstants
import kotlin.system.exitProcess

/** Reading a resource loads Skiko. When that is what broke, the label comes straight from the packaged catalog. */
internal fun crashLabel(resource: StringResource): String =
    try {
        runBlocking { getString(resource) }
    } catch (error: LinkageError) {
        crashLabels[resource.key] ?: throw error
    }

// The labels used here are never translated, so the base catalog holds them all as "string|key|base64" lines.
private val crashLabels: Map<String, String> by lazy {
    val catalog = "/composeResources/com.metrolist.shared.generated.resources/values/strings.commonMain.cvr"
    CrashReport::class.java
        .getResourceAsStream(catalog)
        ?.bufferedReader()
        ?.useLines { lines ->
            lines
                .map { it.split('|') }
                .filter { it.size == 3 && it[0] == "string" }
                .associate { (_, key, value) -> key to Base64.getDecoder().decode(value).decodeToString() }
        }.orEmpty()
}

object DesktopCrashRecovery {
    const val ARGUMENT = "--crash-report"
    val store get() = FileCrashStore(File(XdgUtils.getXdgDataHome(), "metrolist/crashes"))

    private val shareScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var handler: FatalCrashHandler? = null

    /** True once a fatal crash is being handed off; the process halts when the prompt closes. */
    val isHandlingCrash: Boolean get() = handler?.isHandling == true

    fun install(onFailure: (Throwable) -> Unit) {
        val fallback =
            Thread.getDefaultUncaughtExceptionHandler() ?: Thread.UncaughtExceptionHandler { _, error ->
                System.err.println(redactCrashReport(error.stackTraceToString()))
                exitProcess(1)
            }
        // The prompt's modal loop keeps running Compose on the scene the first crash left mid-measure,
        // so follow-up failures must not exit before the user picks Reload or Let it crash.
        val whileHandling =
            Thread.UncaughtExceptionHandler { _, error ->
                System.err.println(redactCrashReport(error.stackTraceToString()))
            }
        val crashHandler =
            FatalCrashHandler(fallback, whileHandling) { thread, error ->
                onFailure(error)
                val report = createReport(thread, error)
                handoffDesktopCrash(report, store, ::prompt, ::desktopRestartCommand) { command ->
                    ProcessBuilder(command).prepareDesktopRelaunch().inheritIO().start()
                }
                Runtime.getRuntime().halt(1)
            }
        handler = crashHandler
        Thread.setDefaultUncaughtExceptionHandler(crashHandler)
    }

    fun saveRecoveredFailure(error: Throwable) {
        runCatching { store.save(createReport(Thread.currentThread(), error), markPending = false) }
            .onFailure {
                System.err.println(redactCrashReport(error.stackTraceToString()))
                System.err.println("[CrashRecovery] Could not save recovered failure: ${it.javaClass.simpleName}")
            }
    }

    private fun createReport(
        thread: Thread,
        error: Throwable,
    ): CrashReport =
        CrashReport.create(
            BuildConfig.APP_VERSION,
            "${System.getProperty("os.name")} ${System.getProperty("os.version")} ${System.getProperty("os.arch")} / ${thread.name}",
            error,
        )

    private fun prompt(): DesktopCrashChoice =
        awaitDesktopCrashChoice(
            isHeadless = runCatching { GraphicsEnvironment.isHeadless() }.getOrDefault(true),
            isDispatchThread = runCatching { EventQueue.isDispatchThread() }.getOrDefault(false),
            dispatch = EventQueue::invokeLater,
            show = ::showDesktopCrashDialog,
        )

    /**
     * Shows the report in a window that uses no database, settings or dependency injection. When Compose cannot
     * open it, X11, Windows and macOS fall back to Swing. Swing needs X11, so native Wayland uses [recoverFromWaylandFailure],
     * which only returns when it cannot relaunch or explain the failure.
     */
    fun show(
        id: String,
        recoverFromWaylandFailure: (Throwable) -> Unit,
    ) {
        val report = store.list().firstOrNull { it.id == id }
        val text = report?.text ?: crashLabel(Res.string.crash_no_log)
        if (WaylandScale.isNativeWaylandActive()) {
            // The report stays pending until the window appears, so the XWayland relaunch can show it.
            try {
                showCrashWindow(report, onShown = { store.acknowledge(id) }, onFailure = { throw it })
            } catch (error: Throwable) {
                recoverFromWaylandFailure(error)
                store.acknowledge(id)
                System.err.println(text)
                throw error
            }
            return
        }
        store.acknowledge(id)
        if (runCatching { GraphicsEnvironment.isHeadless() }.getOrDefault(true)) {
            System.err.println(text)
            return
        }
        val fellBack = AtomicBoolean(false)
        val fallBack = { error: Throwable ->
            System.err.println(redactCrashReport(error.stackTraceToString()))
            if (fellBack.compareAndSet(false, true)) {
                runCatching {
                    EventQueue.invokeLater {
                        Window.getWindows().forEach { runCatching(it::dispose) }
                        showSwingWindow(text)
                    }
                }.onFailure { System.err.println(text) }
            }
        }
        Thread.setDefaultUncaughtExceptionHandler { _, error -> fallBack(error) }
        try {
            showCrashWindow(report, onShown = {}, onFailure = fallBack)
        } catch (error: Throwable) {
            fallBack(error)
        }
    }

    internal fun restart() {
        ProcessBuilder(desktopRestartCommand()).prepareDesktopRelaunch().inheritIO().start()
        exitProcess(0)
    }

    private fun showSwingWindow(report: String) {
        val frame =
            try {
                JFrame(crashLabel(Res.string.crash_title))
            } catch (error: Throwable) {
                if (error !is HeadlessException && error !is AWTError && error !is LinkageError) throw error
                System.err.println(report)
                exitProcess(1)
            }
        frame.defaultCloseOperation = WindowConstants.EXIT_ON_CLOSE
        frame.add(JLabel(crashLabel(Res.string.crash_screenshot_hint)), BorderLayout.NORTH)
        frame.add(
            JScrollPane(
                JTextArea(report).apply {
                    isEditable = false
                    caretPosition = 0
                },
            ),
            BorderLayout.CENTER,
        )
        val actions = JPanel()

        fun action(
            resource: StringResource,
            block: () -> Unit,
        ): JButton =
            JButton(crashLabel(resource)).also {
                it.addActionListener { block() }
                actions.add(it)
            }
        action(Res.string.crash_copy_logs) { copy(report) }
        action(Res.string.crash_save_log) { share(report) }
        action(Res.string.crash_restart, ::restart)
        action(Res.string.crash_close) { exitProcess(0) }
        val update = action(Res.string.crash_updates_checking) {}
        update.isEnabled = false
        frame.add(actions, BorderLayout.SOUTH)
        frame.setSize(900, 650)
        frame.setLocationRelativeTo(null)
        frame.isVisible = true
        Thread({
            val result = runBlocking { DesktopUpdateManager.checkForRecovery() }
            EventQueue.invokeLater {
                val release = result.getOrNull()
                update.text =
                    when {
                        result.isFailure -> crashLabel(Res.string.crash_updates_error)
                        release == null -> crashLabel(Res.string.crash_updates_no_updates)
                        else -> "${crashLabel(Res.string.crash_updates_action)} ·\u00a0${release.version}"
                    }
                update.isEnabled = release != null
                if (release != null) {
                    update.addActionListener {
                        update.isEnabled = false
                        Thread({
                            val installed =
                                release.inApp &&
                                    runBlocking {
                                        DesktopUpdateManager.downloadAndLaunch(release.tag, release.assetDigest).isSuccess
                                    }
                            if (installed) exitProcess(0)
                            openUrl(release.url)
                            EventQueue.invokeLater { update.isEnabled = true }
                        }, "CrashUpdate").start()
                    }
                }
            }
        }, "CrashUpdateCheck").start()
    }

    private fun copy(report: String) {
        shareScope.launch(Dispatchers.Main) {
            if (!DesktopClipboard.setText(report)) Toolkit.getDefaultToolkit().beep()
        }
    }

    fun share(report: String) {
        if (WaylandScale.isNativeWaylandActive()) {
            // Swing is headless under native Wayland, so save through the file portal.
            shareScope.launch {
                runCatchingCancellable {
                    saveDesktopFile(crashLabel(Res.string.crash_share_title), "metrolist-crash", "txt").getOrThrow()?.writeText(report)
                }.onFailure { Toolkit.getDefaultToolkit().beep() }
            }
            return
        }
        val chooser = JFileChooser().apply { selectedFile = File("metrolist-crash.txt") }
        if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile.writeText(report)
    }
}
