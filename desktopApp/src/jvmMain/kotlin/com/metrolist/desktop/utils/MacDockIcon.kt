/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.utils

import java.awt.Image
import java.awt.Taskbar

internal object MacDockIcon {
    @Volatile
    private var image: Image? = null

    fun set(image: Image) {
        this.image = image
        apply(image)
    }

    // The JDK draws Taskbar.setIconImage() as the NSDockTile content view, and Nucleus taskbar progress sets that
    // view to nil when it clears the progress state, which brings back the bundle icon.
    fun restore() {
        image?.let(::apply)
    }

    private fun apply(image: Image) {
        runCatching {
            if (Taskbar.isTaskbarSupported()) {
                val taskbar = Taskbar.getTaskbar()
                if (taskbar.isSupported(Taskbar.Feature.ICON_IMAGE)) {
                    taskbar.setIconImage(image)
                }
            }
        }.onFailure {
            AppLogger.warning("Main", "Failed to update macOS Dock icon", it)
        }
    }
}
