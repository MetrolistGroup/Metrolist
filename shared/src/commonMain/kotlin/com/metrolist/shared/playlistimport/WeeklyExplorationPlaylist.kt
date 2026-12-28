package com.metrolist.shared.playlistimport

import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.api.listenbrainz.ListenBrainz
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.db.entities.PlaylistSongMap
import com.metrolist.shared.db.upsertHistorySongs
import com.metrolist.shared.db.withDatabaseTransaction
import com.metrolist.shared.db.withThumbnail
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.weekly_exploration_playlist
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlist.PlaylistChanges
import com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.utils.runCatchingCancellable
import io.ktor.client.HttpClient
import kotlinx.coroutines.sync.Mutex
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.getString
import kotlin.time.Clock
import kotlin.time.Instant

private const val WEEKLY_EXPLORATION_SOURCE_PATCH = "weekly-exploration"
private const val CHECK_INTERVAL_MS = 3_600_000L
private const val LOG_TAG = "WeeklyExploration"

private val syncMutex = Mutex()
private var lastCheckMs = 0L
private var lastCheckKey = ""
private val searchLimits = SearchLimits()

/**
 * Refreshes the local Weekly Exploration playlist from the playlist ListenBrainz generates for the
 * connected account. Runs at most once an hour per account, only when ListenBrainz moved the playlist
 * forward, and never blocks the library load that triggers it; failures keep the previous playlist.
 * Callers launch it on their own scope, so a busy sync queues the caller instead of dropping the
 * request, and the mutex serializes cleanup with refreshes: a disconnect cannot delete the row while
 * a refresh writes it, and a disconnect during a refresh still cleans up afterwards.
 */
suspend fun MusicDatabase.refreshWeeklyExplorationPlaylist(
    repository: YouTubeRepository,
    httpClient: HttpClient,
) {
    syncMutex.lock()
    try {
        val nowMs = Clock.System.now().toEpochMilliseconds()
        val settings = Settings.shared
        val token = settings.listenBrainzToken
        val username = settings.listenBrainzUsername
        val apiRoot = ListenBrainz.normalizeApiRoot(settings.listenBrainzApiUrl) ?: ListenBrainz.DEFAULT_API_ROOT
        if (!settings.listenBrainzEnabled || token.isBlank() || username.isBlank()) {
            lastCheckMs = 0L
            deleteWeeklyExplorationPlaylist()
            return
        }
        val checkKey = "$apiRoot|$username"
        if (checkKey != lastCheckKey) {
            lastCheckKey = checkKey
            lastCheckMs = 0L
        }
        if (nowMs - lastCheckMs < CHECK_INTERVAL_MS) return
        lastCheckMs = nowMs
        syncWeeklyExplorationPlaylist(repository, httpClient, token, username, apiRoot, nowMs)
    } finally {
        syncMutex.unlock()
    }
}

private suspend fun MusicDatabase.syncWeeklyExplorationPlaylist(
    repository: YouTubeRepository,
    httpClient: HttpClient,
    token: String,
    username: String,
    apiRoot: String,
    nowMs: Long,
) {
    val refs =
        ListenBrainz.createdForPlaylists(httpClient, token, username, apiRoot).getOrElse { error ->
            Logger.w(LOG_TAG, "Could not list ListenBrainz playlists", error)
            return
        }
    val exploration =
        refs.filter { it.sourcePatch == WEEKLY_EXPLORATION_SOURCE_PATCH }.maxByOrNull { it.lastModifiedAt.orEmpty() }
    if (exploration == null) {
        deleteWeeklyExplorationPlaylist()
        return
    }
    val modifiedMs = exploration.lastModifiedAt?.let(::parseListenBrainzInstant)?.toEpochMilliseconds()
    // The stored key carries the remote revision, so local edits to lastUpdateTime cannot mask a remote update.
    val sourceKey = "$apiRoot|$username|${exploration.mbid}|${modifiedMs ?: "none"}"
    val existing = dao().findPlaylistEntity(PlaylistEntity.WEEKLY_EXPLORATION_PLAYLIST_ID)
    // Without a valid remote revision the shortcut is unsafe: one saved key would skip changed tracks forever.
    if (modifiedMs != null && existing != null && Settings.shared.listenBrainzWeeklyExplorationSource == sourceKey) return
    val matched =
        runCatchingCancellable { matchExplorationTracks(repository, httpClient, token, apiRoot, exploration.mbid) }.getOrElse { error ->
            Logger.w(LOG_TAG, "Could not refresh Weekly Exploration", error)
            return
        }
    if (matched.isEmpty()) return
    val settings = Settings.shared
    val currentApiRoot = ListenBrainz.normalizeApiRoot(settings.listenBrainzApiUrl) ?: ListenBrainz.DEFAULT_API_ROOT
    if (!settings.listenBrainzEnabled ||
        settings.listenBrainzToken != token ||
        settings.listenBrainzUsername != username ||
        currentApiRoot != apiRoot
    ) {
        return
    }
    runCatchingCancellable {
        val written = writeWeeklyExplorationPlaylist(matched, sourceKey, nowMs)
        if (written) PlaylistChanges.notifyChanged(PlaylistEntity.WEEKLY_EXPLORATION_PLAYLIST_ID)
    }.onFailure { error ->
        Logger.w(LOG_TAG, "Could not save Weekly Exploration", error)
    }
}

private suspend fun matchExplorationTracks(
    repository: YouTubeRepository,
    httpClient: HttpClient,
    token: String,
    apiRoot: String,
    mbid: String,
): List<SongItem> {
    val tracks = ListenBrainz.playlistTracks(httpClient, token, mbid, apiRoot).getOrThrow()
    val limiter = searchLimits.forImport { }
    return tracks.mapNotNull { track ->
        val source =
            CsvTrack(
                title = track.title,
                artist = track.artist,
                videoId = null,
                album = track.album,
                durationSeconds = track.durationMs?.let { it / 1000 },
            )
        matchPlaylistTrack(
            source = source,
            cached = null,
            lookup = { id -> limiter.run { repository.getSongMetadataForImport(id) } },
            search = { query ->
                limiter.run {
                    val page = repository.searchFiltered(query, SearchFilter.SONG, allowOfflineFallback = false)
                    if (page.onlineSearchFailed) throw ImportException(ImportErrorKey.ResolutionFailed)
                    page.items.filterIsInstance<SongItem>()
                }
            },
        )
    }
}

private suspend fun MusicDatabase.writeWeeklyExplorationPlaylist(
    songs: List<SongItem>,
    sourceKey: String,
    nowMs: Long,
): Boolean {
    val id = PlaylistEntity.WEEKLY_EXPLORATION_PLAYLIST_ID
    val now = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(TimeZone.UTC)
    val written =
        withDatabaseTransaction {
            val dao = dao()
            // Re-read inside the transaction: cover edits made while matching runs must survive the refresh.
            val current = dao.findPlaylistEntity(id)
            val currentIds = dao.playlistSongMaps(id, Int.MIN_VALUE).map { it.songId }
            if (current != null && currentIds == songs.map { it.id }) {
                // Same tracks as stored: keep lastUpdateTime so the library sort does not move.
                return@withDatabaseTransaction false
            }
            val entity =
                PlaylistEntity(
                    id = id,
                    name = getString(Res.string.weekly_exploration_playlist),
                    browseId = null,
                    createdAt = current?.createdAt ?: now,
                    lastUpdateTime = now,
                    isEditable = false,
                    bookmarkedAt = current?.bookmarkedAt ?: now,
                    isLocal = true,
                    customThumbnailUrl = current?.customThumbnailUrl,
                )
            dao.upsert(entity)
            dao.clearPlaylist(id)
            dao.upsertHistorySongs(songs)
            songs.forEachIndexed { index, song ->
                dao.insert(PlaylistSongMap(playlistId = id, songId = song.id, position = index))
            }
            val withThumbnail = dao.withThumbnail(entity)
            if (withThumbnail != entity) dao.upsert(withThumbnail)
            true
        }
    Settings.shared.listenBrainzWeeklyExplorationSource = sourceKey
    return written
}

private suspend fun MusicDatabase.deleteWeeklyExplorationPlaylist() {
    val id = PlaylistEntity.WEEKLY_EXPLORATION_PLAYLIST_ID
    val dao = dao()
    if (dao.findPlaylistEntity(id) == null) return
    withDatabaseTransaction { dao.deletePlaylistById(id) }
    if (Settings.shared.listenBrainzWeeklyExplorationSource.isNotEmpty()) {
        Settings.shared.listenBrainzWeeklyExplorationSource = ""
    }
    PlaylistChanges.notifyChanged(id)
}

private fun parseListenBrainzInstant(value: String): Instant? = runCatching { Instant.parse(value) }.getOrNull()
