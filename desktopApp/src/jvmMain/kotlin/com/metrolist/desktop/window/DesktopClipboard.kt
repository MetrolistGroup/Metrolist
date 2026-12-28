@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")
@file:OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)

package com.metrolist.desktop.window

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionContext
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.platform.asAwtTransferable
import androidx.compose.ui.scene.ComposeSceneContext
import androidx.compose.ui.scene.ComposeSceneLayer
import androidx.compose.ui.scene.LocalComposeSceneContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.metrolist.desktop.utils.AppLogger
import com.metrolist.desktop.window.jna.User32Extend
import com.metrolist.shared.ui.utils.ReportingClipboard
import com.metrolist.shared.utils.OsUtil
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.WinDef.HWND
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.awt.Toolkit
import java.awt.Window
import java.awt.datatransfer.ClipboardOwner
import java.awt.datatransfer.StringSelection
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

// Programs normally hold the clipboard for a few milliseconds. Each wait suspends, so the window stays responsive.
private val BUSY_RETRY_INTERVAL = 25.milliseconds
private val BUSY_TIMEOUT = 500.milliseconds

/**
 * The AWT system clipboard for a Windows desktop where only one program at a time can open it. AWT throws
 * [IllegalStateException] while another program has it open, and Compose's own clipboard lets that through when pasting
 * and hides it when copying. This one waits briefly, then pastes nothing or reports the failed copy.
 */
internal object DesktopClipboard : ReportingClipboard {
    /** Tells the user that a copy failed. The crash window runs without the app and leaves this empty. */
    @Volatile
    var onCopyFailed: () -> Unit = {}

    // Keeps copies and pastes in the order the user made them while they wait.
    private val access = Mutex()

    private val awtClipboard get() = Toolkit.getDefaultToolkit().systemClipboard

    @Suppress("OVERRIDE_DEPRECATION")
    override val nativeClipboard: NativeClipboard get() = awtClipboard

    override suspend fun getClipEntry(): ClipEntry? {
        var entry: ClipEntry? = null
        val opened =
            retryWhileBusy {
                entry = awtClipboard.getContents(null)?.takeIf { it.transferDataFlavors.isNotEmpty() }?.let(::ClipEntry)
            }
        if (!opened) AppLogger.warning("Clipboard", "Paste skipped because another program holds the clipboard")
        return entry
    }

    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        val _ = trySetClipEntry(clipEntry)
    }

    // Closing the menu that started the copy must not cancel it halfway through the wait.
    override suspend fun trySetClipEntry(clipEntry: ClipEntry?): Boolean =
        withContext(NonCancellable) {
            val contents = clipEntry?.asAwtTransferable ?: StringSelection("")
            val copied =
                retryWhileBusy {
                    checkWindowsClipboardOpens()
                    awtClipboard.setContents(contents, contents as? ClipboardOwner)
                }
            if (!copied) {
                AppLogger.warning("Clipboard", "Copy failed because another program holds the clipboard")
                onCopyFailed()
            }
            copied
        }

    private suspend fun retryWhileBusy(action: () -> Unit): Boolean {
        access.withLock {
            val started = TimeSource.Monotonic.markNow()
            while (true) {
                try {
                    action()
                    return true
                } catch (_: IllegalStateException) {
                    if (started.elapsedNow() >= BUSY_TIMEOUT) return false
                }
                delay(BUSY_RETRY_INTERVAL)
            }
        }
    }

    /**
     * AWT stores new contents before it opens the clipboard. After a failed copy it would keep pasting them inside the app
     * and ignore what other programs copy, so do not let AWT try while the clipboard is taken.
     *
     * The check needs a window of this app. Windows lets a caller without one open a clipboard that another program holds
     * without one, and closing it again would end that program's hold.
     */
    private fun checkWindowsClipboardOpens() {
        if (!OsUtil.isWindows) return
        val user32 = User32Extend.instance ?: return
        val window = Window.getWindows().firstOrNull { it is ComposeWindow && it.isDisplayable } as? ComposeWindow ?: return
        check(user32.OpenClipboard(HWND(Pointer(window.windowHandle)))) { "Another program holds the clipboard" }
        user32.CloseClipboard()
    }
}

/**
 * Provides [DesktopClipboard] to an AWT window and to the dialogs and popups inside it. Compose gives every dialog and
 * popup its platform clipboard again, so overriding [LocalClipboard] for the window alone does not reach them.
 */
@Composable
internal fun ProvideDesktopClipboard(content: @Composable () -> Unit) {
    val scene = LocalComposeSceneContext.current
    val clipboardScene = remember(scene) { scene?.let(::ClipboardSceneContext) }
    CompositionLocalProvider(
        LocalComposeSceneContext provides clipboardScene,
        LocalClipboard provides DesktopClipboard,
        content = content,
    )
}

private class ClipboardSceneContext(
    private val scene: ComposeSceneContext,
) : ComposeSceneContext by scene {
    override fun createLayer(
        density: Density,
        layoutDirection: LayoutDirection,
        focusable: Boolean,
        consumePointerInputOutside: Boolean,
    ): ComposeSceneLayer = ClipboardSceneLayer(scene.createLayer(density, layoutDirection, focusable, consumePointerInputOutside))
}

private class ClipboardSceneLayer(
    private val layer: ComposeSceneLayer,
) : ComposeSceneLayer by layer {
    override fun setContent(
        parentCompositionContext: CompositionContext,
        content: @Composable () -> Unit,
    ) = layer.setContent(parentCompositionContext) {
        CompositionLocalProvider(LocalClipboard provides DesktopClipboard, content = content)
    }
}
