package com.metrolist.android.playback

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File

@Serializable
internal data class DownloadExportRecord(
    val path: String,
    val mimeType: String? = null,
    val fileSize: Long = 0L,
    val location: String,
)

/**
 * Tracks extra transfer-copy files in a sidecar JSON index so the Room database schema stays unchanged.
 */
internal class DownloadExportStore(
    private val file: File,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var loaded = false
    private var records = mutableMapOf<String, DownloadExportRecord>()

    @Synchronized
    fun get(songId: String): DownloadExportRecord? {
        ensureLoaded()
        return records[songId]
    }

    @Synchronized
    fun put(
        songId: String,
        record: DownloadExportRecord,
    ): Boolean {
        ensureLoaded()
        val previous = records.put(songId, record)
        if (!persist()) {
            if (previous != null) records[songId] = previous else records.remove(songId)
            return false
        }
        return true
    }

    @Synchronized
    fun remove(songId: String): DownloadExportRecord? {
        ensureLoaded()
        val removed = records.remove(songId) ?: return null
        persist()
        return removed
    }

    @Synchronized
    fun allPaths(): Set<String> {
        ensureLoaded()
        return records.values.mapTo(mutableSetOf()) { it.path }
    }

    @Synchronized
    fun totalBytesFor(songIds: Set<String>): Long {
        ensureLoaded()
        return records.entries.sumOf { (songId, record) ->
            if (songId in songIds) record.fileSize.coerceAtLeast(0L) else 0L
        }
    }

    @Synchronized
    fun pruneMissing(validSongIds: Set<String>): Boolean {
        ensureLoaded()
        val removed = records.keys.removeAll { it !in validSongIds }
        if (removed) persist()
        return removed
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        if (!file.isFile) return
        records =
            runCatching {
                json.decodeFromString<Map<String, DownloadExportRecord>>(file.readText()).toMutableMap()
            }.getOrElse { error ->
                Timber.tag(TAG).w(error, "Could not read download export index; resetting")
                mutableMapOf()
            }
    }

    private fun persist(): Boolean {
        val parent = file.parentFile ?: return false
        return runCatching {
            check(parent.mkdirs() || parent.isDirectory) { "Could not create export index directory" }
            val temp = File(parent, "${file.name}.tmp")
            temp.writeText(json.encodeToString(records))
            if (!temp.renameTo(file)) {
                temp.copyTo(file, overwrite = true)
                temp.delete()
            }
            true
        }.getOrElse { error ->
            Timber.tag(TAG).w(error, "Could not persist download export index")
            false
        }
    }

    private companion object {
        const val TAG = "DownloadExportStore"
    }
}
