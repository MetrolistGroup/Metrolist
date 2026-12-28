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
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.getString
import kotlin.time.Clock
import kotlin.time.Instant

private const val WEEKLY_EXPLORATION_SOURCE_PATCH = "weekly-exploration"
private const val CHECK_INTERVAL_MS = 3_600_000L
private const val LOG_TAG = "WeeklyExploration"

private val syncMutex = Mutex()
private var lastCheckMs = 0L
private val searchLimits = SearchLimits()

/**
 * Refreshes the local Weekly Exploration playlist from the playlist ListenBrainz generates for the
 * connected account. Runs at most once an hour, only when ListenBrainz moved the playlist forward, and
 * never blocks the library load that triggers it; failures keep the previous playlist.
 */
suspend fun MusicDatabase.refreshWeeklyExplorationPlaylist(
    repository: YouTubeRepository,
    httpClient: HttpClient,
    nowMs: Long = Clock.System.now().toEpochMilliseconds(),
) {
    val settings = Settings.shared
    val token = settings.listenBrainzToken
    val username = settings.listenBrainzUsername
    if (!settings.listenBrainzEnabled || token.isBlank() || username.isBlank()) {
        deleteWeeklyExplorationPlaylist()
        return
    }
    if (!syncMutex.tryLock()) return
    try {
        if (nowMs - lastCheckMs < CHECK_INTERVAL_MS) return
        lastCheckMs = nowMs
        syncWeeklyExplorationPlaylist(repository, httpClient, token, username, nowMs)
    } finally {
        syncMutex.unlock()
    }
}

private suspend fun MusicDatabase.syncWeeklyExplorationPlaylist(
    repository: YouTubeRepository,
    httpClient: HttpClient,
    token: String,
    username: String,
    nowMs: Long,
) {
    val refs =
        ListenBrainz.createdForPlaylists(httpClient, token, username).getOrElse { error ->
            Logger.w(LOG_TAG, "Could not list ListenBrainz playlists", error)
            return
        }
    val exploration =
        refs.filter { it.sourcePatch == WEEKLY_EXPLORATION_SOURCE_PATCH }.maxByOrNull { it.lastModifiedAt.orEmpty() }
    if (exploration == null) {
        deleteWeeklyExplorationPlaylist()
        return
    }
    val modifiedAt = exploration.lastModifiedAt?.let(::parseListenBrainzInstant)
    val existing = dao().findPlaylistEntity(PlaylistEntity.WEEKLY_EXPLORATION_PLAYLIST_ID)
    val unchanged =
        existing != null && modifiedAt != null && existing.lastUpdateTime?.toInstant(TimeZone.UTC)?.let { it >= modifiedAt } == true
    if (unchanged) return
    val matched =
        runCatchingCancellable { matchExplorationTracks(repository, httpClient, token, exploration.mbid) }.getOrElse { error ->
            Logger.w(LOG_TAG, "Could not refresh Weekly Exploration", error)
            return
        }
    if (matched.isEmpty()) return
    writeWeeklyExplorationPlaylist(matched, modifiedAt, existing, nowMs)
    PlaylistChanges.notifyChanged(PlaylistEntity.WEEKLY_EXPLORATION_PLAYLIST_ID)
}

private suspend fun matchExplorationTracks(
    repository: YouTubeRepository,
    httpClient: HttpClient,
    token: String,
    mbid: String,
): List<SongItem> {
    val tracks = ListenBrainz.playlistTracks(httpClient, token, mbid).getOrThrow()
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
    modifiedAt: Instant?,
    existing: PlaylistEntity?,
    nowMs: Long,
) {
    val id = PlaylistEntity.WEEKLY_EXPLORATION_PLAYLIST_ID
    val now = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(TimeZone.UTC)
    withDatabaseTransaction {
        val dao = dao()
        val entity =
            PlaylistEntity(
                id = id,
                name = getString(Res.string.weekly_exploration_playlist),
                browseId = null,
                createdAt = existing?.createdAt ?: now,
                lastUpdateTime = modifiedAt?.toLocalDateTime(TimeZone.UTC) ?: now,
                isEditable = false,
                bookmarkedAt = existing?.bookmarkedAt ?: now,
                isLocal = true,
                customThumbnailUrl = existing?.customThumbnailUrl,
            )
        dao.upsert(entity)
        dao.clearPlaylist(id)
        dao.upsertHistorySongs(songs)
        songs.forEachIndexed { index, song ->
            dao.insert(PlaylistSongMap(playlistId = id, songId = song.id, position = index))
        }
        val withThumbnail = dao.withThumbnail(entity)
        if (withThumbnail != entity) dao.upsert(withThumbnail)
    }
}

private suspend fun MusicDatabase.deleteWeeklyExplorationPlaylist() {
    val id = PlaylistEntity.WEEKLY_EXPLORATION_PLAYLIST_ID
    val dao = dao()
    if (dao.findPlaylistEntity(id) != null) {
        withDatabaseTransaction { dao.deletePlaylistById(id) }
    }
}

private fun parseListenBrainzInstant(value: String): Instant? = runCatching { Instant.parse(value) }.getOrNull()
