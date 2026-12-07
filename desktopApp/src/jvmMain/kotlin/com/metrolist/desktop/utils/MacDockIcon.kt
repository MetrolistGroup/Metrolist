/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.utils

import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.awt.Image
import java.awt.Taskbar

internal object MacDockIcon {
    // set() runs on the UI thread and restore() on the progress thread. The JDK queues each icon to AppKit without
    // waiting, so holding the lock across the read and the call keeps an older icon from being applied last.
    private val lock = Any()
    private var image: Image? = null

    fun set(
        painter: Painter,
        density: Density,
        layoutDirection: LayoutDirection,
    ) {
        synchronized(lock) {
            runCatching {
                val newImage = painter.toAwtImage(density, layoutDirection)
                image = newImage
                apply(newImage)
            }.onFailure(::logFailure)
        }
    }

    // The JDK draws Taskbar.setIconImage() as the NSDockTile content view, and Nucleus taskbar progress sets that
    // view to nil when it clears the progress state, which brings back the bundle icon.
    fun restore() {
        synchronized(lock) {
            val current = image ?: return
            runCatching { apply(current) }.onFailure(::logFailure)
        }
    }

    private fun apply(image: Image) {
        if (Taskbar.isTaskbarSupported()) {
            val taskbar = Taskbar.getTaskbar()
            if (taskbar.isSupported(Taskbar.Feature.ICON_IMAGE)) {
                taskbar.setIconImage(image)
            }
        }
    }

    private fun logFailure(error: Throwable) {
        AppLogger.warning("Main", "Failed to update macOS Dock icon", error)
    }
}
