package com.metrolist.desktop.storage

import com.metrolist.desktop.utils.AppLogger
import com.metrolist.shared.model.SongItem
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Serializable
internal data class PendingDownload(
    val song: SongItem,
    val failed: Boolean = false,
)

/** Access is serialized by the download manager's metadata lock. */
internal class DownloadQueueStore(
    private val file: File,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var loaded = false

    fun load(): List<PendingDownload> {
        loaded = false
        val requests =
            if (Files.notExists(file.toPath())) {
                emptyList()
            } else {
                try {
                    json.decodeFromString<List<PendingDownload>>(file.readText())
                } catch (_: SerializationException) {
                    val backup = Files.createTempFile(file.parentFile.toPath(), "download-queue-unreadable-", ".json")
                    try {
                        Files.move(file.toPath(), backup, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    } catch (_: AtomicMoveNotSupportedException) {
                        Files.move(file.toPath(), backup, StandardCopyOption.REPLACE_EXISTING)
                    }
                    AppLogger.warning("DownloadManager", "Unreadable download queue preserved as ${backup.fileName}")
                    emptyList()
                }
            }
        loaded = true
        return requests
    }

    fun save(requests: List<PendingDownload>) {
        // Preserve unreadable requests before allowing a replacement queue.
        check(loaded) { "Download queue has not been restored" }
        val temp = Files.createTempFile(file.parentFile.toPath(), "download-queue-", ".tmp")
        try {
            Files.writeString(temp, json.encodeToString(requests))
            try {
                Files.move(temp, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}
