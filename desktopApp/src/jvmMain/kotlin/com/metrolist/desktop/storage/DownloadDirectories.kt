package com.metrolist.desktop.storage

import com.metrolist.shared.utils.PortableMode
import com.metrolist.shared.utils.replaceText
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files

internal class DownloadDirectories(
    private val defaultDirectory: File,
    private val file: File,
) {
    private var approved: Set<String>? = null

    private fun approvedDirectories(): Set<String> =
        approved ?: (
            if (Files.notExists(file.toPath())) {
                emptySet()
            } else {
                Json
                    .decodeFromString<Set<String>>(file.readText())
                    .map { path -> PortableMode.rebase(path).let { if (it == path) path else File(it).canonicalPath } }
                    .toSet()
            }
        ).also { approved = it }

    @Synchronized
    fun rememberChange(
        current: File,
        destination: File,
    ) {
        check(destination.mkdirs() || destination.isDirectory) { "Download directory is unavailable" }
        val probe = Files.createTempFile(destination.toPath(), ".metrolist-", ".tmp")
        Files.delete(probe)
        val directories = approvedDirectories() + current.canonicalPath + destination.canonicalPath
        file.replaceText(Json.encodeToString(directories))
        approved = directories
    }

    @Synchronized
    fun safeFile(
        path: String,
        current: File,
    ): File? =
        runCatching {
            val candidate = File(path).canonicalFile
            if (!candidate.isFile) return@runCatching null
            val currentRoots = listOf(defaultDirectory.canonicalFile, current.canonicalFile)
            if (currentRoots.any { candidate.toPath().startsWith(it.toPath()) }) return@runCatching candidate
            candidate.takeIf { approvedDirectories().any { root -> it.toPath().startsWith(File(root).toPath()) } }
        }.getOrNull()
}
