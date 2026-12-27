/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.window

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import com.metrolist.desktop.state.app.UiState
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.now_playing
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.LocalVisualWorkActive
import com.metrolist.shared.utils.OsUtil
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinBase
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import org.jetbrains.compose.resources.stringResource
import java.util.concurrent.Executors

/** Keeps the display awake between [acquire] and [release]. Both run on one dedicated thread and may block. */
internal interface DisplayWakeLock {
    /** [reason] is shown by desktops that list what keeps the display awake. */
    fun acquire(reason: String)

    fun release()
}

private object WindowsDisplayWakeLock : DisplayWakeLock {
    // The execution state belongs to the calling thread, so both calls need the same one.
    override fun acquire(reason: String) = setExecutionState(WinBase.ES_CONTINUOUS or WinBase.ES_DISPLAY_REQUIRED)

    override fun release() = setExecutionState(WinBase.ES_CONTINUOUS)

    private fun setExecutionState(flags: Int) {
        check(Kernel32.INSTANCE.SetThreadExecutionState(flags) != 0) { "SetThreadExecutionState failed" }
    }
}

private object MacDisplayWakeLock : DisplayWakeLock {
    private var caffeinate: Process? = null

    override fun acquire(reason: String) {
        if (caffeinate?.isAlive == true) return
        // -w ends the assertion with this process, even after a crash.
        caffeinate =
            ProcessBuilder("/usr/bin/caffeinate", "-d", "-w", ProcessHandle.current().pid().toString())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
    }

    override fun release() {
        caffeinate?.destroy()
        caffeinate = null
    }
}

private val displayWakeLock: DisplayWakeLock by lazy {
    when {
        OsUtil.isWindows -> WindowsDisplayWakeLock
        OsUtil.isMac -> MacDisplayWakeLock
        else -> LinuxDisplayWakeLock()
    }
}

private val wakeThread =
    Executors.newSingleThreadExecutor { task -> Thread(task, "display-wake-lock").apply { isDaemon = true } }

private fun onWakeThread(action: DisplayWakeLock.() -> Unit) {
    wakeThread.execute {
        try {
            displayWakeLock.action()
        } catch (error: Exception) {
            System.err.println("Display wake lock failed: $error")
        } catch (error: LinkageError) {
            System.err.println("Display wake lock is unavailable: $error")
        }
    }
}

/** Whether playback content the Keep screen on setting covers is on screen, ignoring flags left over from hidden panels. */
private fun contentKeepsDisplayAwake(): Boolean {
    if (!PlayerState.isPlaying) return false
    // Leaving the expanded player hides the fullscreen video but keeps its flag, which also hides the mini viewer.
    val videoPresented =
        if (PlayerState.isExpanded) UiState.showVideoFullscreen else UiState.showVideoViewer && !UiState.showVideoFullscreen
    if (videoPresented && PlayerState.isVideoActive) return true
    val lyricsVisible = UiState.showLyricsDrawer
    return (PlayerState.isExpanded || lyricsVisible) && Settings.shared.keepScreenOnMode.keepsAwake(true, lyricsVisible)
}

@Composable
internal fun DisplayWakeLockEffect(contentObscured: () -> Boolean) {
    val windowVisible = LocalVisualWorkActive.current
    val currentContentObscured by rememberUpdatedState(contentObscured)
    val reason by rememberUpdatedState(stringResource(Res.string.now_playing))
    // Collected outside recomposition, which stops while the window is hidden to the tray.
    LaunchedEffect(windowVisible) {
        var held = false
        try {
            combine(windowVisible, snapshotFlow { !currentContentObscured() && contentKeepsDisplayAwake() }) { shown, content ->
                shown && content
            }.distinctUntilChanged()
                .collect { keepAwake ->
                    if (keepAwake == held) return@collect
                    held = keepAwake
                    if (keepAwake) {
                        val currentReason = reason
                        onWakeThread { acquire(currentReason) }
                    } else {
                        onWakeThread { release() }
                    }
                }
        } finally {
            if (held) onWakeThread { release() }
        }
    }
}
