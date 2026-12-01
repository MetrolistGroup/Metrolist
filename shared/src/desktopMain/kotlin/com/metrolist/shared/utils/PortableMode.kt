/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.utils

import java.io.File
import java.nio.file.Path
import java.security.MessageDigest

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

    /** Stable per-copy id for credential storage kept outside the portable directory. */
    val id: String? by lazy {
        directory?.let { root ->
            MessageDigest.getInstance("SHA-256").digest(root.path.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        }
    }

    /** Maps a saved absolute path inside another location or copy of the portable directory, such as another drive letter, onto this one. */
    fun rebase(path: String): String {
        val root = directory ?: return path
        val file = File(path)
        if (!file.isAbsolute) return path
        val names = runCatching { file.toPath() }.getOrNull()?.map(Path::toString) ?: return path
        val index = names.lastIndexOf(root.name)
        if (index < 0) return path
        val current = names.drop(index + 1).fold(root) { parent, name -> File(parent, name) }
        // A copied folder must use its own files; an unrelated existing path that only shares the name stays untouched.
        return if (current.exists() || !file.exists()) current.path else path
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
