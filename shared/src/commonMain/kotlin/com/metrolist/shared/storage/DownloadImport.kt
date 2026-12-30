package com.metrolist.shared.storage

import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.CachedAudioEntity
import com.metrolist.shared.db.entities.KIND_DOWNLOAD
import com.metrolist.shared.db.upsertHistorySong
import com.metrolist.shared.db.withDatabaseTransaction
import com.metrolist.shared.model.SongItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

suspend fun <T> importDownloads(
    files: List<T>,
    import: suspend (T) -> Boolean,
): Int =
    withContext(Dispatchers.IO) {
        var imported = 0
        for (file in files) {
            currentCoroutineContext().ensureActive()
            try {
                if (import(file)) imported++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Report skipped selections together so a damaged file does not stop the batch.
            }
        }
        imported
    }

suspend fun MusicDatabase.indexImportedDownload(
    song: SongItem,
    path: String,
    mimeType: String,
    size: Long,
    location: String,
    replacing: CachedAudioEntity? = null,
) = withDatabaseTransaction {
    val dao = dao()
    val current = dao.cachedAudio(song.id)
    check(current?.kind != KIND_DOWNLOAD || current == replacing)
    val existing = dao.getSongById(song.id)?.song
    if (existing == null) dao.upsertHistorySong(song)
    val now = Clock.System.now()
    dao.upsert(
        CachedAudioEntity(
            songId = song.id,
            title = song.title,
            artist = song.artists.joinToString(", ") { it.name },
            album = song.album?.name,
            thumbnailUrl = existing?.thumbnailUrl,
            filePath = path,
            mimeType = mimeType,
            fileSize = size,
            cachedAt = now.toEpochMilliseconds(),
            lastAccessedAt = now.toEpochMilliseconds(),
            cacheLocation = location,
            kind = KIND_DOWNLOAD,
        ),
    )
    dao.deleteFormat(song.id)
    dao.updateDownloadedInfo(song.id, true, now.toLocalDateTime(TimeZone.UTC))
    dao.updateCachedInfo(song.id, false)
}
