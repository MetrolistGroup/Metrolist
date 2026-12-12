package com.metrolist.desktop.storage

import com.metrolist.desktop.utils.AppLogger
import com.metrolist.shared.utils.PortableMode
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.decodeToSequence
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption

internal class DownloadMetadataStore(
    private val file: File,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var entries: List<DownloadedFile>? = null

    fun load(): List<DownloadedFile> =
        entries ?: readCatalog()
            .map {
                it.copy(
                    audioFilePath = PortableMode.rebase(it.audioFilePath),
                    thumbnailFilePath = it.thumbnailFilePath?.let(PortableMode::rebase),
                )
            }.also { entries = it }

    private fun readCatalog(): List<DownloadedFile> {
        if (Files.notExists(file.toPath())) return emptyList()
        val bytes = Files.readAllBytes(file.toPath())
        return try {
            json.decodeFromString<List<DownloadedFile>>(bytes.decodeToString())
        } catch (_: SerializationException) {
            val recovered = recoverEntries(bytes)
            val backup = preserveCatalog(bytes)
            save(recovered)
            AppLogger.warning("DownloadManager", "Recovered ${recovered.size} downloads. Original catalog in ${backup.fileName}")
            recovered
        }
    }

    private fun preserveCatalog(bytes: ByteArray): Path {
        val directory = file.parentFile.toPath()
        // A previous attempt may have backed up the catalog but failed to replace it.
        Files.newDirectoryStream(directory, "downloads-unreadable-*.json").use { backups ->
            for (backup in backups) {
                if (!Files.isRegularFile(backup, LinkOption.NOFOLLOW_LINKS)) continue
                try {
                    if (Files.size(backup) == bytes.size.toLong() && Files.readAllBytes(backup).contentEquals(bytes)) return backup
                } catch (_: IOException) {
                    // An unreadable older backup cannot stand in for the current catalog.
                }
            }
        }
        val backup = Files.createTempFile(directory, "downloads-unreadable-", ".json")
        try {
            return Files.write(backup, bytes)
        } catch (e: IOException) {
            Files.deleteIfExists(backup)
            throw e
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun recoverEntries(bytes: ByteArray): List<DownloadedFile> =
        buildList {
            try {
                for (element in json.decodeToSequence<JsonElement>(bytes.inputStream(), DecodeSequenceMode.ARRAY_WRAPPED)) {
                    try {
                        add(json.decodeFromJsonElement<DownloadedFile>(element))
                    } catch (_: SerializationException) {
                        // A bad record can be followed by valid downloads.
                    }
                }
            } catch (_: SerializationException) {
                // Keep complete records before a truncated or malformed array.
            }
        }

    fun mutate(block: (MutableList<DownloadedFile>) -> Unit): List<DownloadedFile> {
        val next = load().toMutableList().also(block)
        save(next)
        entries = next
        return next
    }

    private fun save(next: List<DownloadedFile>) {
        val temp = Files.createTempFile(file.parentFile.toPath(), "downloads-", ".tmp")
        try {
            Files.writeString(temp, json.encodeToString(next))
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
