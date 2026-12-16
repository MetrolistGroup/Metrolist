package com.metrolist.desktop.utils

import com.metrolist.desktop.state.app.UiState
import com.metrolist.desktop.window.runOnDesktopUiThread
import java.awt.Desktop
import java.io.File
import java.net.URI

internal val DESKTOP_PLAYLIST_FILE_EXTENSIONS = setOf("csv", "tsv", "m3u", "m3u8", "json", "txt")

/** Opens playlist files passed on the command line or through the system "Open with" action in the import dialog. */
object DesktopPlaylistFileHandler {
    @Volatile
    private var pendingFile: File? = null

    @Volatile
    private var isUiReady: Boolean = false

    fun install() {
        runCatching {
            if (Desktop.isDesktopSupported()) {
                val desktop = Desktop.getDesktop()
                if (desktop.isSupported(Desktop.Action.APP_OPEN_FILE)) {
                    desktop.setOpenFileHandler { event ->
                        event.files.firstNotNullOfOrNull { resolve(it.path) }?.let(::open)
                    }
                }
            }
        }
    }

    fun onUiReady() {
        isUiReady = true
        pendingFile?.let { file ->
            pendingFile = null
            open(file)
        }
    }

    /** Returns the absolute playlist file an argument points to, so a second instance can forward it. */
    fun resolve(rawInput: String?): File? {
        val trimmed =
            rawInput
                ?.trim()
                ?.removeSurrounding("\"")
                ?.trim()
                ?.takeIf(String::isNotEmpty) ?: return null
        val file =
            if (trimmed.startsWith("file:", ignoreCase = true)) {
                runCatching { File(URI(trimmed)) }.getOrNull()
            } else {
                File(trimmed)
            } ?: return null
        return file.absoluteFile.takeIf { it.extension.lowercase() in DESKTOP_PLAYLIST_FILE_EXTENSIONS && it.isFile }
    }

    fun handle(rawInput: String?): Boolean {
        val file = resolve(rawInput) ?: return false
        open(file)
        return true
    }

    fun open(file: File) {
        if (!isUiReady) {
            pendingFile = file
            return
        }
        runOnDesktopUiThread {
            ComposeTrayManager.showWindow()
            UiState.pendingPlaylistImportFile = file
            UiState.playlistImportRequestId++
            UiState.openPlaylistImportRequested = true
            UiState.showSettings = true
        }
    }
}
