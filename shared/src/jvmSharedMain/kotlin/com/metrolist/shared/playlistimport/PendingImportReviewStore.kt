package com.metrolist.shared.playlistimport

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File

@Serializable
private data class PendingFile(
    val version: Int,
    val reviews: List<PendingImport>,
)

/** Only confirmed imports enter this journal. Restoring the file never schedules an automatic write. */
internal class PendingImportReviewStore(
    file: File,
) {
    private val path = file.absoluteFile.toOkioPath()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun <T> locked(block: suspend PendingImportReviewStore.() -> T): T = withContext(Dispatchers.IO) { mutex.withLock { block() } }

    fun read(): MutableMap<String, PendingImport> {
        if (!FileSystem.SYSTEM.exists(path)) return mutableMapOf()
        // Fail closed on unreadable or newer snapshots. Never overwrite someone’s pending choices.
        val snapshot = json.decodeFromString<PendingFile>(FileSystem.SYSTEM.read(path) { readUtf8() })
        check(snapshot.version == VERSION)
        return snapshot.reviews.associateByTo(linkedMapOf()) { it.id }
    }

    fun write(reviews: Map<String, PendingImport>) {
        val directory = checkNotNull(path.parent)
        FileSystem.SYSTEM.createDirectories(directory)
        val temp = File.createTempFile("import-reviews-", ".tmp", directory.toFile()).toOkioPath()
        try {
            FileSystem.SYSTEM.write(temp) { writeUtf8(json.encodeToString(PendingFile(VERSION, reviews.values.toList()))) }
            // Okio also supports the app's Android versions without java.nio.file.
            FileSystem.SYSTEM.atomicMove(temp, path)
        } finally {
            FileSystem.SYSTEM.delete(temp)
        }
    }

    private companion object {
        const val VERSION = 1
        val mutex = Mutex()
    }
}
