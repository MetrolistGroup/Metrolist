/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.window

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import com.metrolist.desktop.state.app.UiState
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.LocalVisualWorkActive
import com.metrolist.shared.utils.OsUtil
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinBase
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import java.util.concurrent.Executors

// SetThreadExecutionState is per thread, so acquire and release must run on the same thread.
private val wakeThread =
    Executors.newSingleThreadExecutor { task -> Thread(task, "display-wake-lock").apply { isDaemon = true } }

private fun setDisplayRequired(required: Boolean) {
    val flags = if (required) WinBase.ES_CONTINUOUS or WinBase.ES_DISPLAY_REQUIRED else WinBase.ES_CONTINUOUS
    wakeThread.execute { Kernel32.INSTANCE.SetThreadExecutionState(flags) }
}

/** Whether playback content the Keep screen on setting covers is on screen, ignoring flags left over from hidden panels. */
private fun contentKeepsDisplayAwake(): Boolean {
    if (!PlayerState.isPlaying) return false
    val videoFullscreen = UiState.showVideoFullscreen && PlayerState.isVideoActive
    val videoViewer = UiState.showVideoViewer && PlayerState.isVideoActive && !PlayerState.isExpanded
    if (videoFullscreen || videoViewer) return true
    val lyricsVisible = UiState.showLyricsDrawer || (videoFullscreen && UiState.showVideoFullscreenLyrics)
    val playerVisible = PlayerState.isExpanded
    return (playerVisible || lyricsVisible) && Settings.shared.keepScreenOnMode.keepsAwake(true, lyricsVisible)
}

@Composable
internal fun DisplayWakeLockEffect() {
    if (!OsUtil.isWindows) return
    val windowVisible = LocalVisualWorkActive.current
    // Collected outside recomposition, which stops while the window is hidden to the tray.
    LaunchedEffect(windowVisible) {
        var held = false
        try {
            combine(windowVisible, snapshotFlow { contentKeepsDisplayAwake() }) { shown, content -> shown && content }
                .distinctUntilChanged()
                .collect { keepAwake ->
                    held = keepAwake
                    setDisplayRequired(keepAwake)
                }
        } finally {
            if (held) setDisplayRequired(false)
        }
    }
}
