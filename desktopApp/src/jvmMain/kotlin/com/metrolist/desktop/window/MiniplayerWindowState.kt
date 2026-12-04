package com.metrolist.desktop.window

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import com.metrolist.desktop.state.playback.PlayerState
import dev.nucleusframework.window.tao.TaoWindow
import java.awt.Dimension
import javax.swing.JFrame

internal class MiniplayerWindowState {
    var previous by mutableStateOf<WindowState?>(null)
        private set
    private var playerFullscreen = false
    private var minimumSize: Dimension? = null
    private var resizable = true
    private var alwaysOnTop = false
    private var nativePlacement: MiniplayerNativePlacement? = null

    fun update(
        state: WindowState,
        enabled: Boolean,
        size: DpSize,
        frame: JFrame?,
        tao: TaoWindow?,
        captureNative: () -> MiniplayerNativePlacement?,
    ) {
        if (enabled) {
            if (previous == null) {
                previous = WindowState(placement = state.placement, size = state.size, position = state.position)
                playerFullscreen = PlayerState.isFullscreen
                nativePlacement = captureNative()
                minimumSize = frame?.minimumSize
                resizable = frame?.isResizable ?: true
                alwaysOnTop = frame?.isAlwaysOnTop ?: false
                frame?.minimumSize = Dimension(0, 0)
                frame?.isResizable = false
                tao?.setResizable(false)
                frame?.isAlwaysOnTop = true
                tao?.setAlwaysOnTop(true)
                PlayerState.isFullscreen = false
                nativePlacement?.enter()
                place(state, WindowPlacement.Floating, frame, tao)
                state.isMinimized = false
            }
            state.size = size
        } else {
            val saved = previous ?: return
            frame?.isResizable = resizable
            tao?.setResizable(resizable)
            frame?.isAlwaysOnTop = alwaysOnTop
            tao?.setAlwaysOnTop(alwaysOnTop)
            frame?.minimumSize = minimumSize
            state.size = saved.size
            state.position = saved.position
            place(state, saved.placement, frame, tao)
            nativePlacement?.restore()
            PlayerState.isFullscreen = playerFullscreen
            nativePlacement = null
            previous = null
        }
    }

    private fun place(
        state: WindowState,
        placement: WindowPlacement,
        frame: JFrame?,
        tao: TaoWindow?,
    ) {
        setWindowPlacement(state, placement) {
            if (frame is ComposeWindow) frame.placement = it
            if (tao != null) {
                tao.setFullscreen(it == WindowPlacement.Fullscreen)
                tao.setMaximized(it == WindowPlacement.Maximized)
            }
        }
    }
}

internal interface MiniplayerNativePlacement {
    fun enter()

    fun restore()
}

@Composable
internal fun MiniplayerWindowMode(
    state: WindowState,
    mode: MiniplayerWindowState,
    enabled: Boolean,
    size: DpSize,
    frame: JFrame?,
    tao: TaoWindow?,
    captureNative: () -> MiniplayerNativePlacement? = { null },
) {
    LaunchedEffect(enabled, size, frame, tao) {
        mode.update(state, enabled, size, frame, tao, captureNative)
    }
}
