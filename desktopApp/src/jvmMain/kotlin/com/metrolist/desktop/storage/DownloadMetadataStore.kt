package com.metrolist.desktop.storage

import com.metrolist.desktop.utils.AppLogger
import com.metrolist.shared.utils.PortableMode
import com.metrolist.shared.utils.replaceText
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.decodeToSequence
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption

internal class DownloadMetadataStore(
    private val file: File,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var entries: List<DownloadedFile>? = null

    // Rewriting the catalog for every finished song costs more the more songs it holds, so those go here until the next rewrite.
    private val journal = File(file.parentFile, "downloads-journal.jsonl")

    fun load(): List<DownloadedFile> =
        entries ?: withJournal(readCatalog())
            .map {
                it.copy(
                    audioFilePath = PortableMode.rebase(it.audioFilePath),
                    thumbnailFilePath = it.thumbnailFilePath?.let(PortableMode::rebase),
                )
            }.also { entries = it }

    private fun withJournal(catalog: List<DownloadedFile>): List<DownloadedFile> {
        if (Files.notExists(journal.toPath())) return catalog
        val bySong = catalog.associateByTo(LinkedHashMap()) { it.songId }
        journal.readText().lineSequence().filter(String::isNotBlank).forEach { line ->
            try {
                val entry = json.decodeFromString<DownloadedFile>(line)
                bySong[entry.songId] = entry
            } catch (_: SerializationException) {
                // A crash can cut off the last line. That song is still in the queue.
            }
        }
        val merged = bySong.values.toList()
        try {
            save(merged)
        } catch (error: IOException) {
            // The journal stays, so a full disk must not hide the downloads.
            AppLogger.warning("DownloadManager", "Could not move the download journal into the catalog", error)
        }
        return merged
    }

    private fun readCatalog(): List<DownloadedFile> {
        if (Files.notExists(file.toPath())) return emptyList()
        val bytes = Files.readAllBytes(file.toPath())
        return try {
            json.decodeFromString<List<DownloadedFile>>(bytes.decodeToString())
        } catch (_: SerializationException) {
            val recovered = recoverEntries(bytes)
            val backup = preserveCatalog(bytes)
            file.replaceText(json.encodeToString(recovered))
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
        // First, so a crash between saving the catalog and deleting the journal cannot bring back an entry removed here.
        compact()
        save(next)
        entries = next
        return next
    }

    /** Adds [entry], or replaces the entry of the same song, at a cost that does not depend on the size of the catalog. */
    fun put(entry: DownloadedFile): List<DownloadedFile> {
        val current = load()
        val createsJournal = !journal.exists()
        FileOutputStream(journal, true).use { output ->
            // The leading newline keeps this entry readable after a write that failed halfway.
            output.write("\n${json.encodeToString(entry)}\n".toByteArray())
            output.fd.sync()
        }
        if (createsJournal) syncDirectory()
        val index = current.indexOfFirst { it.songId == entry.songId }
        return current
            .toMutableList()
            .also { if (index < 0) it.add(entry) else it[index] = entry }
            .also { entries = it }
    }

    /** Moves the journal into the catalog. */
    fun compact() {
        if (journal.exists()) entries?.let(::save)
    }

    private fun save(next: List<DownloadedFile>) {
        file.replaceText(json.encodeToString(next))
        if (!journal.exists()) return
        syncDirectory()
        Files.deleteIfExists(journal.toPath())
    }

    /** Makes new and replaced files survive a power loss. Windows cannot open a directory for this. */
    private fun syncDirectory() {
        val _ = runCatching { FileChannel.open(file.parentFile.toPath(), StandardOpenOption.READ).use { it.force(true) } }
    }
}
