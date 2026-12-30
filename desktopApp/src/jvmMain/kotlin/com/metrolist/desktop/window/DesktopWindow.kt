package com.metrolist.desktop.window

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.currentCompositionLocalContext
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.awt.SwingWindow
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.window.DialogState
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.WindowDecoration
import androidx.compose.ui.window.WindowScope
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.awaitApplication
import androidx.compose.ui.window.rememberDialogState
import androidx.compose.ui.window.rememberWindowState
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import com.metrolist.desktop.crash.WaylandFailure
import com.metrolist.desktop.input.desktopWheelScrolling
import com.metrolist.desktop.utils.LinuxPortalStartup
import com.metrolist.desktop.utils.WaylandScale
import com.metrolist.shared.utils.OsUtil
import dev.nucleusframework.window.ExperimentalNucleusApi
import dev.nucleusframework.window.tao.DecoratedDialog
import dev.nucleusframework.window.tao.DecoratedWindow
import dev.nucleusframework.window.tao.TaoWindow
import dev.nucleusframework.window.tao.isRepeat
import dev.nucleusframework.window.tao.taoApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.awt.EventQueue
import javax.swing.JDialog
import javax.swing.JFrame
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.system.exitProcess
import androidx.compose.ui.window.ApplicationScope as AwtApplicationScope
import dev.nucleusframework.window.tao.ApplicationScope as TaoApplicationScope
import java.awt.Window as AwtWindow

@Stable
interface DesktopApplicationScope {
    val awtApplicationScope: AwtApplicationScope?
    val taoApplicationScope: TaoApplicationScope?

    fun exitApplication()
}

internal val LocalTaoApplicationScope = staticCompositionLocalOf<TaoApplicationScope?> { null }

@Stable
interface DesktopWindowScope {
    val awtWindow: AwtWindow?
    val taoWindow: TaoWindow?

    fun requestFocus()
}

@Stable
interface DesktopFrameWindowScope : DesktopWindowScope {
    val awtFrame: JFrame?
}

@Stable
interface DesktopDialogWindowScope : DesktopWindowScope {
    val awtDialog: JDialog?
}

internal fun DesktopFrameWindowScope.asComposeFrameWindowScope(): FrameWindowScope? =
    (awtFrame as? ComposeWindow)?.let { composeWindow ->
        object : FrameWindowScope {
            override val window: ComposeWindow = composeWindow
        }
    }

internal fun DesktopWindowScope.asComposeWindowScope(): WindowScope? =
    awtWindow?.let { awt ->
        object : WindowScope {
            override val window: AwtWindow = awt
        }
    }

internal fun runOnDesktopUiThread(action: () -> Unit) {
    if (WaylandScale.isNativeWaylandActive()) {
        val main = Dispatchers.Main.immediate
        if (!main.isDispatchNeeded(EmptyCoroutineContext)) {
            action()
        } else {
            Dispatchers.Main.dispatch(EmptyCoroutineContext, Runnable(action))
        }
    } else {
        EventQueue.invokeLater(action)
    }
}

/** On AWT, every window's animations inherit [context]. Tao windows cannot take one, so app themes scale their motion scheme instead. */
internal fun desktopApplication(
    context: CoroutineContext = EmptyCoroutineContext,
    content: @Composable DesktopApplicationScope.() -> Unit,
) {
    if (WaylandScale.isNativeWaylandActive()) {
        LinuxPortalStartup.withoutGtkInhibitProxy { gtkStarted ->
            taoApplication(exitProcessOnExit = false) {
                LaunchedEffect(Unit) { gtkStarted() }
                val taoScope = this
                val scope =
                    remember(taoScope) {
                        object : DesktopApplicationScope {
                            override val awtApplicationScope: AwtApplicationScope? = null
                            override val taoApplicationScope: TaoApplicationScope = taoScope

                            override fun exitApplication() = taoScope.exitApplication()
                        }
                    }
                CompositionLocalProvider(LocalTaoApplicationScope provides taoScope) {
                    LinuxPortalStartup.WithoutSystemThemeLookup { scope.content() }
                }
            }
        }
        exitProcess(0)
    }

    // Compose's own application() starts the same way, but takes no context.
    runBlocking(context) {
        awaitApplication {
            val awtScope = this
            val scope =
                remember(awtScope) {
                    object : DesktopApplicationScope {
                        override val awtApplicationScope: AwtApplicationScope = awtScope
                        override val taoApplicationScope: TaoApplicationScope? = null

                        override fun exitApplication() = awtScope.exitApplication()
                    }
                }
            LinuxPortalStartup.WithoutSystemThemeLookup { scope.content() }
        }
    }
    exitProcess(0)
}

/**
 * Sends Back to one Tao window.
 *
 * Compose's AWT window turns an Escape press that nothing in the window used into Back. Nucleus (checked up to
 * 3.1.0-dev-202612270838) gives each window a back dispatcher but sends nothing to it, so handlers, dialogs and
 * popups never hear Escape. Remove this when Nucleus sends Back itself, or one press would go back twice.
 */
@OptIn(ExperimentalNucleusApi::class)
internal class TaoBackInput {
    private val input = DirectNavigationEventInput()

    /** For the window's onPreviewKeyEvent: a held Escape must close only one level. */
    fun dropRepeat(event: KeyEvent): Boolean = event.isEscapePress && event.isRepeat

    /** For the window's onKeyEvent, which runs only when no popup, dialog or focused component used the key. */
    fun onUnusedKey(event: KeyEvent): Boolean {
        if (!event.isEscapePress) return false
        goBack()
        return true
    }

    fun goBack() {
        if (input.hasEnabledBackHandlers) input.backCompleted()
    }

    @Composable
    fun Connect() {
        val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
        DisposableEffect(dispatcher) {
            dispatcher.addInput(input)
            onDispose { dispatcher.removeInput(input) }
        }
    }

    private val KeyEvent.isEscapePress get() = type == KeyEventType.KeyDown && key == Key.Escape
}

/** The back input of the enclosing Tao window, or null on AWT, where Compose has its own. */
internal val LocalTaoBackInput = staticCompositionLocalOf<TaoBackInput?> { null }

internal enum class WindowFrameStyle {
    System,

    /** The app draws its own title bar. macOS keeps the native window buttons and corners on top of it. */
    Custom,
    Borderless,
}

private fun ComposeWindow.extendContentIntoMacTitleBar() {
    rootPane.putClientProperty("apple.awt.fullWindowContent", true)
    rootPane.putClientProperty("apple.awt.transparentTitleBar", true)
    rootPane.putClientProperty("apple.awt.windowTitleVisible", false)
    rootPane.putClientProperty("apple.awt.draggableWindowBackground", false)
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun DesktopWindow(
    onCloseRequest: () -> Unit,
    title: String,
    state: WindowState = rememberWindowState(),
    visible: Boolean = true,
    icon: Painter? = null,
    frameStyle: WindowFrameStyle = WindowFrameStyle.System,
    transparent: Boolean = false,
    resizable: Boolean = true,
    alwaysOnTop: Boolean = false,
    minimumSize: DpSize = DpSize.Unspecified,
    content: @Composable DesktopFrameWindowScope.() -> Unit,
) {
    val taoAppScope = LocalTaoApplicationScope.current
    if (taoAppScope != null) {
        val compositionLocalContext = currentCompositionLocalContext
        // Runs before DecoratedWindow creates the native window. A hidden window has nothing to open yet.
        val _ =
            remember(visible) {
                if (visible) WaylandFailure.windowOpening()
                visible
            }
        val backInput = remember { TaoBackInput() }
        taoAppScope.DecoratedWindow(
            onCloseRequest = onCloseRequest,
            onPreviewKeyEvent = backInput::dropRepeat,
            onKeyEvent = backInput::onUnusedKey,
            state = state,
            title = title,
            icon = icon,
            minimumSize = minimumSize,
            visible = visible,
            alwaysOnTop = alwaysOnTop,
            resizable = resizable,
            // Only Tao's custom frame requests client-side decorations from KWin.
            undecorated = frameStyle == WindowFrameStyle.Borderless,
            transparent = transparent,
            compositionLocalContext = compositionLocalContext,
            systemDecorations = frameStyle == WindowFrameStyle.System,
        ) {
            val tao = window
            val scope =
                remember(tao) {
                    object : DesktopFrameWindowScope {
                        override val awtWindow: AwtWindow? = null
                        override val awtFrame: JFrame? = null
                        override val taoWindow: TaoWindow = tao

                        override fun requestFocus() = tao.focus()
                    }
                }
            LaunchedEffect(visible) {
                if (!visible) return@LaunchedEffect
                // The second frame starts only after the driver has presented the first one.
                repeat(2) { withFrameNanos {} }
                WaylandFailure.windowSettled()
            }
            backInput.Connect()
            CompositionLocalProvider(LocalTaoBackInput provides backInput, *desktopWheelScrolling()) { scope.content() }
        }
        return
    }

    val macCustomFrame = OsUtil.isMac && frameStyle == WindowFrameStyle.Custom
    SwingWindow(
        onCloseRequest = onCloseRequest,
        state = state,
        visible = visible,
        title = title,
        icon = icon,
        decoration =
            if (frameStyle == WindowFrameStyle.System || macCustomFrame) {
                WindowDecoration.SystemDefault
            } else {
                WindowDecoration.Undecorated()
            },
        transparent = transparent,
        resizable = resizable,
        alwaysOnTop = alwaysOnTop,
        // AWT reads these when it creates the native window. Setting them on a visible window changes its
        // style mask, and a window restored to fullscreen then gets stuck with an opaque title bar.
        init = { if (macCustomFrame) it.extendContentIntoMacTitleBar() },
    ) {
        val frame = window
        val scope =
            remember(frame) {
                object : DesktopFrameWindowScope {
                    override val awtWindow: AwtWindow = frame
                    override val awtFrame: JFrame = frame
                    override val taoWindow: TaoWindow? = null

                    override fun requestFocus() {
                        frame.requestFocus()
                    }
                }
            }
        CompositionLocalProvider(*desktopWheelScrolling()) {
            ProvideDesktopClipboard { scope.content() }
        }
    }
}

@Composable
internal fun DesktopDialogWindow(
    onCloseRequest: () -> Unit,
    title: String,
    state: DialogState = rememberDialogState(),
    visible: Boolean = true,
    onPreviewKeyEvent: (KeyEvent) -> Boolean = { false },
    content: @Composable DesktopDialogWindowScope.() -> Unit,
) {
    val taoAppScope = LocalTaoApplicationScope.current
    if (taoAppScope != null) {
        val compositionLocalContext = currentCompositionLocalContext
        val backInput = remember { TaoBackInput() }
        taoAppScope.DecoratedDialog(
            onCloseRequest = onCloseRequest,
            state = state,
            visible = visible,
            title = title,
            resizable = false,
            onPreviewKeyEvent = { backInput.dropRepeat(it) || onPreviewKeyEvent(it) },
            onKeyEvent = backInput::onUnusedKey,
            compositionLocalContext = compositionLocalContext,
            systemDecorations = true,
        ) {
            val tao = window
            val scope =
                remember(tao) {
                    object : DesktopDialogWindowScope {
                        override val awtWindow: AwtWindow? = null
                        override val awtDialog: JDialog? = null
                        override val taoWindow: TaoWindow = tao

                        override fun requestFocus() = tao.focus()
                    }
                }
            backInput.Connect()
            scope.content()
        }
        return
    }

    DialogWindow(
        onCloseRequest = onCloseRequest,
        state = state,
        visible = visible,
        title = title,
        onPreviewKeyEvent = onPreviewKeyEvent,
    ) {
        val dialog = window
        val scope =
            remember(dialog) {
                object : DesktopDialogWindowScope {
                    override val awtWindow: AwtWindow = dialog
                    override val awtDialog: JDialog = dialog
                    override val taoWindow: TaoWindow? = null

                    override fun requestFocus() {
                        dialog.requestFocus()
                    }
                }
            }
        ProvideDesktopClipboard { scope.content() }
    }
}
