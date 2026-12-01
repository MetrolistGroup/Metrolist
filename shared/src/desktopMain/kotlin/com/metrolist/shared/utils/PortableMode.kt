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
        // Only paths laid out like a copy's own storage belong to this copy; other directories, even ones named .metrolist, stay as chosen.
        val index = names.indices.lastOrNull { it + 1 < names.size && names[it] == root.name && names[it + 1] in homes } ?: return path
        return names.drop(index + 1).fold(root) { parent, name -> File(parent, name) }.path
    }

    // The XDG homes XdgUtils maps under the portable directory.
    private val homes = setOf("data", "cache", "state", "config")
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
