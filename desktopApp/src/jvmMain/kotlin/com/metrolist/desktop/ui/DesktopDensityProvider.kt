/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.metrolist.desktop.utils.WaylandScale
import com.metrolist.desktop.window.DesktopWindowScope
import com.metrolist.shared.settings.DensityScale
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.OsUtil
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.Frame
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.beans.PropertyChangeListener

@Composable
fun DesktopWindowScope.DesktopDensityProvider(
    useWindowOriginForScale: Boolean = false,
    content: @Composable () -> Unit,
) {
    val userScale = DensityScale.fromValue(Settings.shared.densityScaleFactor).value
    val systemDensity = LocalDensity.current
    val fontScale = Settings.shared.textScale(systemDensity.fontScale)
    val window = awtWindow
    if (window == null || !OsUtil.isLinux || !WaylandScale.isWayland() || Settings.shared.disableWaylandScaleFix ||
        WaylandScale.isNativeWaylandActive()
    ) {
        CompositionLocalProvider(LocalDensity provides Density(systemDensity.density * userScale, fontScale)) {
            content()
        }
        return
    }

    fun windowScale(): Float? =
        WaylandScale.getWindowScale(window.x, window.y, window.width, window.height, useWindowOrigin = useWindowOriginForScale)

    var scale by remember(window, useWindowOriginForScale) { mutableStateOf(windowScale()) }

    var visible by remember { mutableStateOf(window.isVisible && (window !is Frame || window.extendedState and Frame.ICONIFIED == 0)) }
    val boundsChanges = remember(window) { Channel<Unit>(Channel.CONFLATED) }

    DisposableEffect(window) {
        fun refreshVisibility() {
            visible = window.isVisible && (window !is Frame || window.extendedState and Frame.ICONIFIED == 0)
            WaylandScale.setWindowVisible(window, visible)
            if (visible) WaylandScale.requestMonitorRefresh()
        }
        val listener =
            object : ComponentAdapter() {
                override fun componentShown(e: ComponentEvent) = refreshVisibility()

                override fun componentHidden(e: ComponentEvent) = refreshVisibility()

                override fun componentMoved(e: ComponentEvent) {
                    WaylandScale.requestMonitorRefresh()
                    boundsChanges.trySend(Unit)
                }

                override fun componentResized(e: ComponentEvent) = componentMoved(e)
            }

        val focusListener =
            object : WindowAdapter() {
                override fun windowStateChanged(e: WindowEvent) = refreshVisibility()

                override fun windowGainedFocus(e: WindowEvent) {
                    WaylandScale.requestMonitorRefresh()
                }
            }
        val screenListener = PropertyChangeListener { WaylandScale.requestMonitorRefresh() }
        window.addWindowStateListener(focusListener)
        window.addWindowFocusListener(focusListener)
        window.addPropertyChangeListener("graphicsConfiguration", screenListener)
        window.addComponentListener(listener)
        refreshVisibility()
        onDispose {
            WaylandScale.setWindowVisible(window, false)
            window.removeComponentListener(listener)
            window.removeWindowStateListener(focusListener)
            window.removeWindowFocusListener(focusListener)
            window.removePropertyChangeListener("graphicsConfiguration", screenListener)
        }
    }

    LaunchedEffect(window, visible, useWindowOriginForScale) {
        if (!visible) return@LaunchedEffect
        var previousBounds = window.bounds
        var pollUntilNanos = 0L
        while (true) {
            val bounds = window.bounds
            if (bounds != previousBounds) {
                pollUntilNanos = System.nanoTime() + 1_000_000_000L
                previousBounds = bounds
            }
            val newScale = windowScale()
            if (newScale != scale) {
                scale = newScale
            }
            // Keep a slow fallback for compositor moves and scale changes without AWT events.
            val changed =
                withTimeoutOrNull(if (System.nanoTime() < pollUntilNanos) 200L else 3000L) {
                    boundsChanges.receive()
                    true
                } ?: false
            if (changed) pollUntilNanos = System.nanoTime() + 1_000_000_000L
        }
    }

    val density = Density((scale ?: systemDensity.density) * userScale, fontScale)
    CompositionLocalProvider(LocalDensity provides density) {
        content()
    }
}
