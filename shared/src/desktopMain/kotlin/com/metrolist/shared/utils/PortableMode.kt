/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.utils

import java.io.File

object PortableMode {
    /** `.metrolist` beside the launcher when `portable.txt` sits there at startup, otherwise null. */
    val directory: File? by lazy {
        portableDirectory(
            appImage = System.getenv("APPIMAGE"),
            // Native images have no jpackage launcher property; their own executable is the launcher.
            launcher =
                System.getProperty("jpackage.app-path") ?: ProcessHandle
                    .current()
                    .info()
                    .command()
                    .orElse(null),
        )
    }
}

private fun portableDirectory(
    appImage: String?,
    launcher: String?,
): File? {
    val app = (appImage?.takeIf(String::isNotBlank) ?: launcher?.takeIf(String::isNotBlank))?.let { File(it).absoluteFile } ?: return null
    // macOS launchers live inside Metrolist.app/Contents/MacOS, so the bundle is the app.
    val bundle = generateSequence(app) { it.parentFile }.firstOrNull { it.extension == "app" } ?: app
    val directory = bundle.parentFile ?: return null
    return File(directory, ".metrolist").takeIf { File(directory, "portable.txt").isFile }
}
