package com.metrolist.shared.playlistimport

import com.metrolist.shared.api.YouTubeRepository.PlaybackTrackingSession
import com.metrolist.shared.backup.isYouTubeVideoId
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.encodeUtf8
import kotlin.time.Clock

/** Positive automatic matches survive an interrupted review, even before a playlist exists. */
internal class ImportMatchCache(
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    @Serializable
    private data class Entry(
        val savedAt: Long,
        val song: SongItem,
    )

    private val mutex = Mutex()
    private var settings: Settings? = null
    private val entries = linkedMapOf<String, Entry>()
    private val evicted = mutableMapOf<String, Entry>()
    private var pending = 0

    suspend fun get(
        track: CsvTrack,
        previousId: String?,
        session: PlaybackTrackingSession,
        accountKey: String?,
    ): SongItem? =
        access<SongItem?>(null) {
            val key = cacheKey(track, previousId, session, accountKey) ?: return@access null
            val entry =
                entries[key] ?: evicted[key] ?: if (previousId != null) {
                    // After a save, the automatic choice may itself have become the previous match.
                    val first = cacheKey(track, null, session, accountKey) ?: return@access null
                    (entries[first] ?: evicted[first])?.takeIf { it.song.id == previousId }
                } else {
                    null
                }
            if (entry == null || !entry.fresh(nowMs())) return@access null
            cachedTrackMatch(track, BlockedContent.filterSongs(listOf(entry.song)))
        }

    suspend fun put(
        track: CsvTrack,
        previousId: String?,
        session: PlaybackTrackingSession,
        accountKey: String?,
        song: SongItem,
    ) = access(Unit) {
        val key = cacheKey(track, previousId, session, accountKey) ?: return@access
        val entry = Entry(nowMs(), song.publicRecording() ?: return@access)
        if (Json.encodeToString(entry).length > MAX_ENTRY_LENGTH) return@access
        entries.remove(key)
        entries[key] = entry
        if (entries.size > LIMIT) {
            // Keep the old tail available until the current import reaches it on playlists larger than the cache.
            val oldest = entries.keys.first()
            val removed = entries.remove(oldest)
            if (removed != null && evicted.size < LIMIT) evicted[oldest] = removed
        }
        if (++pending >= CHECKPOINT) save()
    }

    suspend fun flush() =
        access(Unit) {
            evicted.clear()
            if (pending > 0) save()
        }

    private fun save() {
        settings?.importMatchCacheJson = Json.encodeToString(entries.toMap())
        pending = 0
    }

    private fun load(store: Settings) {
        settings = store
        entries.clear()
        evicted.clear()
        pending = 0
        val data = store.importMatchCacheJson
        if (data.isEmpty() || data.length > MAX_BLOB_LENGTH) return
        val saved =
            try {
                Json.decodeFromString<Map<String, Entry>>(data)
            } catch (_: SerializationException) {
                return
            }
        if (saved.size > LIMIT) return
        val now = nowMs()
        for ((key, entry) in saved) {
            if (!entry.fresh(now) || key.length != 64) continue
            entries[key] = Entry(entry.savedAt, entry.song.publicRecording() ?: continue)
        }
    }

    private suspend fun <T> access(
        fallback: T,
        action: () -> T,
    ): T =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                try {
                    val store = Settings.shared
                    if (store !== settings) load(store)
                    action()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // A corrupt or unwritable cache must never prevent a fresh lookup or a save.
                    fallback
                }
            }
        }

    private fun Entry.fresh(now: Long) = savedAt > now - TTL_MS && savedAt <= now

    private fun cacheKey(
        track: CsvTrack,
        previousId: String?,
        session: PlaybackTrackingSession,
        accountKey: String?,
    ): String? {
        if (track.videoId != null || track.directReference != null || !track.canSearchByMetadata) return null
        val snapshot = session.snapshot
        if (Settings.shared.credentialsPending || accountKey?.isBlank() == true) return null
        if (accountKey.isNullOrBlank() &&
            (!snapshot.cookie.isNullOrBlank() || !snapshot.dataSyncId.isNullOrBlank() || !snapshot.delegatedSessionId.isNullOrBlank())
        ) {
            return null
        }
        val parts =
            listOf(
                accountKey,
                snapshot.delegatedSessionId,
                snapshot.locale.hl,
                snapshot.locale.gl,
                track.title,
                track.artist,
                track.album,
                track.durationSeconds?.toString(),
                track.isExplicit?.toString(),
                previousId,
            )
        return Json
            .encodeToString(parts)
            .encodeUtf8()
            .sha256()
            .hex()
    }

    // Never persist user aliases, playback parameters, account tokens or playlist identifiers.
    private fun SongItem.publicRecording(): SongItem? {
        if (!isYouTubeVideoId(id) || isUnavailable || isLocal || isUploaded || isPodcast) return null
        return SongItem(
            id = id,
            title = canonicalTitle ?: title,
            thumbnail = thumbnail?.substringBefore('?')?.substringBefore('#')?.takeIf { ARTWORK.containsMatchIn(it) },
            artists = (canonicalArtists ?: artists).map { it.copy(thumbnail = null) },
            album = album,
            duration = duration,
            isExplicit = isExplicit,
            explicitness = explicitness,
            musicVideoType = musicVideoType,
        )
    }

    private companion object {
        const val LIMIT = 1_000
        const val MAX_ENTRY_LENGTH = 2048
        const val MAX_BLOB_LENGTH = 2_200_000
        const val CHECKPOINT = 20
        const val TTL_MS = 24 * 60 * 60_000L
        val ARTWORK = Regex("""^https://(?:[a-zA-Z0-9-]+\.)*(?:googleusercontent|ggpht|ytimg)\.com/""")
    }
}
