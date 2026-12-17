/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.window

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.metrolist.desktop.state.app.UiState
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.LocalVisualWorkActive
import com.metrolist.shared.utils.OsUtil
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinBase
import java.util.concurrent.Executors

// SetThreadExecutionState is per thread, so acquire and release must run on the same thread.
private val wakeThread =
    Executors.newSingleThreadExecutor { task -> Thread(task, "display-wake-lock").apply { isDaemon = true } }

private fun setDisplayRequired(required: Boolean) {
    val flags = if (required) WinBase.ES_CONTINUOUS or WinBase.ES_DISPLAY_REQUIRED else WinBase.ES_CONTINUOUS
    wakeThread.execute { Kernel32.INSTANCE.SetThreadExecutionState(flags) }
}

@Composable
internal fun DisplayWakeLockEffect() {
    if (!OsUtil.isWindows) return
    val windowVisible by LocalVisualWorkActive.current.collectAsState()
    val isPlaying = PlayerState.isPlaying
    val lyricsVisible = UiState.showLyricsDrawer || UiState.showVideoFullscreenLyrics
    val videoVisible = UiState.showVideoViewer || UiState.showVideoFullscreen
    val keepAwake =
        windowVisible &&
            isPlaying &&
            (
                videoVisible ||
                    ((UiState.isPlayerExpanded || lyricsVisible) && Settings.shared.keepScreenOnMode.keepsAwake(isPlaying, lyricsVisible))
            )
    DisposableEffect(keepAwake) {
        if (keepAwake) setDisplayRequired(true)
        onDispose { if (keepAwake) setDisplayRequired(false) }
    }
}
