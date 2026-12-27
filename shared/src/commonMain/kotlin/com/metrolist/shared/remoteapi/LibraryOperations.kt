/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.remoteapi

import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.api.lyrics.LyricsUtils
import com.metrolist.shared.db.HistoryStatGroup
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.StoredHistoryRow
import com.metrolist.shared.db.entities.Album
import com.metrolist.shared.db.historyStatisticsSnapshot
import com.metrolist.shared.db.visibleHistoryPage
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.HistorySortMode
import com.metrolist.shared.model.PlaylistSongSort
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.SortDirection
import com.metrolist.shared.model.sortedForLikedPlaylist
import com.metrolist.shared.network.OfflineModeException
import com.metrolist.shared.repository.LyricsRepository
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.state.setArtistSubscribed
import com.metrolist.shared.state.toggleAlbumLiked
import com.metrolist.shared.ui.playback.PlaybackController
import com.metrolist.shared.utils.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** Liked songs, saved albums, followed artists, listening history and lyrics. */
internal class LibraryOperations(
    private val database: MusicDatabase,
    private val repository: YouTubeRepository,
    private val playback: PlaybackController,
    private val lyrics: LyricsRepository,
) {
    val list =
        listOf(
            ApiOperation(
                name = "search_catalog",
                description = "Search YouTube Music for albums or artists.",
                inputSchema =
                    objectSchema(required = listOf("query", "type")) {
                        stringProperty("query", "Search text.")
                        enumProperty("type", listOf(ALBUMS, ARTISTS))
                        integerProperty("limit", "1 to $MAX_SEARCH_RESULTS. Defaults to $DEFAULT_SEARCH_RESULTS.")
                    },
                effect = ApiEffect.READS,
                handler = ::searchCatalog,
            ),
            ApiOperation(
                name = "get_album",
                description = "Get the songs of an album.",
                inputSchema =
                    objectSchema(required = listOf("album_id")) {
                        stringProperty("album_id", ALBUM_ID)
                    },
                effect = ApiEffect.READS,
                handler = ::getAlbum,
            ),
            ApiOperation(
                name = "list_library",
                description = "List the liked songs, saved albums or followed artists, newest first.",
                inputSchema =
                    objectSchema(required = listOf("type")) {
                        enumProperty("type", listOf(LIKED_SONGS, ALBUMS, ARTISTS))
                        pageProperties(DEFAULT_PAGE, MAX_PAGE)
                    },
                effect = ApiEffect.READS,
                handler = ::listLibrary,
            ),
            ApiOperation(
                name = "like_songs",
                description = "Like songs, or unlike them.",
                inputSchema =
                    objectSchema(required = listOf("video_ids")) {
                        videoIdsProperty("Video IDs.")
                        booleanProperty("liked", "Pass false to unlike. Defaults to true.")
                    },
                effect = ApiEffect.CHANGES,
                handler = ::likeSongs,
            ),
            ApiOperation(
                name = "save_album",
                description = "Save an album to the library, or remove it.",
                inputSchema =
                    objectSchema(required = listOf("album_id")) {
                        stringProperty("album_id", ALBUM_ID)
                        booleanProperty("saved", "Pass false to remove it. Defaults to true.")
                    },
                effect = ApiEffect.CHANGES,
                handler = ::saveAlbum,
            ),
            ApiOperation(
                name = "follow_artist",
                description = "Follow an artist, or unfollow them.",
                inputSchema =
                    objectSchema(required = listOf("artist_id")) {
                        stringProperty("artist_id", "Artist ID from search_catalog, list_library or a song.")
                        booleanProperty("followed", "Pass false to unfollow. Defaults to true.")
                    },
                effect = ApiEffect.CHANGES,
                handler = ::followArtist,
            ),
            ApiOperation(
                name = "get_history",
                description = "List the played songs, the last played first. Each song appears once, with its last play.",
                inputSchema = objectSchema { pageProperties(DEFAULT_PAGE, MAX_PAGE) },
                effect = ApiEffect.READS,
                handler = ::getHistory,
            ),
            ApiOperation(
                name = "get_listening_stats",
                description = "Get the number of plays, the listening time and the most played songs, artists and albums.",
                inputSchema =
                    objectSchema {
                        integerProperty("days", "Count only the last days. Defaults to the whole history.")
                        integerProperty("limit", "Length of each list, 1 to $MAX_STATS. Defaults to $DEFAULT_STATS.")
                    },
                effect = ApiEffect.READS,
                handler = ::getListeningStats,
            ),
            ApiOperation(
                name = "get_lyrics",
                description = "Get the lyrics of a song.",
                inputSchema = objectSchema { stringProperty("video_id", "Defaults to the current song.") },
                effect = ApiEffect.READS,
                handler = ::getLyrics,
            ),
        )

    private suspend fun searchCatalog(arguments: JsonObject): JsonElement {
        val query = arguments.requireString("query")
        val type = arguments.checkedChoice("type", listOf(ALBUMS, ARTISTS)) ?: throw ApiException("Missing required argument: type")
        val limit = (arguments.int("limit") ?: DEFAULT_SEARCH_RESULTS).coerceIn(1, MAX_SEARCH_RESULTS)
        val page = repository.searchFiltered(query, if (type == ALBUMS) SearchFilter.ALBUM else SearchFilter.ARTIST)
        val rows =
            page.items.mapNotNull { item ->
                when (item) {
                    is AlbumItem -> item.toJson()
                    is ArtistItem -> artistJson(item.id, item.title)
                    else -> null
                }
            }
        if (rows.isEmpty() && page.onlineSearchFailed) throw ApiException("YouTube Music search failed.")
        return buildJsonArray { rows.take(limit).forEach { add(it) } }
    }

    private suspend fun getAlbum(arguments: JsonObject): JsonElement {
        val page = requireAlbumPage(arguments.requireString("album_id"))
        return buildJsonObject {
            put("album", page.album.toJson())
            putJsonArray("songs") { page.songs.forEach { add(it.toJson()) } }
        }
    }

    private suspend fun requireAlbumPage(id: String) =
        repository.getAlbum(id, applyContentFilters = false) ?: throw ApiException("The album $id could not be loaded.")

    private suspend fun listLibrary(arguments: JsonObject): JsonElement {
        val type =
            arguments.checkedChoice("type", listOf(LIKED_SONGS, ALBUMS, ARTISTS)) ?: throw ApiException("Missing required argument: type")
        val page = arguments.page(DEFAULT_PAGE, MAX_PAGE)
        val dao = database.dao()
        return buildJsonObject {
            when (type) {
                LIKED_SONGS -> {
                    val songs =
                        SongLikeState.likedSongsForDisplay.sortedForLikedPlaylist(
                            PlaylistSongSort.DATE_ADDED,
                            SortDirection.DESCENDING,
                            SongLikeState.likedSongRecency.value,
                        )
                    putPage("songs", songs, page, SongItem::toJson)
                }

                ALBUMS -> {
                    // Signed out, the library also shows albums that were added through their songs.
                    val albums = dao.albumsLikedByCreateDateAsc(includeSaved = !repository.canManagePlaylists()).first()
                    putPage("albums", albums.sortedByDescending { it.libraryAddedAt }, page) { it.toAlbumItem().toJson() }
                }

                else -> {
                    putPage("artists", dao.artistsBookmarkedByCreateDateAsc().first().asReversed(), page) {
                        artistJson(it.artist.id, it.artist.name)
                    }
                }
            }
        }
    }

    private suspend fun likeSongs(arguments: JsonObject): JsonElement {
        val videoIds = arguments.requireVideoIds().distinct()
        if (arguments.checkedBoolean("liked") == false) {
            val removed = withContext(Dispatchers.Main) { SongLikeState.removeLikes(videoIds) }
            return buildJsonObject { put("changed_songs", removed) }
        }
        val songs = database.songsForVideoIds(repository, videoIds)
        val added = withContext(Dispatchers.Main) { SongLikeState.addLikes(songs) }
        return buildJsonObject {
            put("changed_songs", added)
            putIds("missing_video_ids", videoIds - songs.mapTo(mutableSetOf()) { it.id })
        }
    }

    private suspend fun saveAlbum(arguments: JsonObject): JsonElement {
        val id = arguments.requireString("album_id")
        val saved = arguments.checkedBoolean("saved") ?: true
        // A stored album needs no page, so it can be removed without a request for it.
        val stored =
            database
                .dao()
                .album(id)
                .first()
                ?.toAlbumItem()
        if (stored == null && !saved) throw ApiException("The album $id is not in the library.")
        val page = if (stored == null) requireAlbumPage(id) else null
        val album = page?.album ?: checkNotNull(stored)
        confirmChange { database.toggleAlbumLiked(album, page?.songs.orEmpty(), repository, saved) }
        return buildJsonObject {
            put("album", album.toJson())
            put("saved", saved)
        }
    }

    private suspend fun followArtist(arguments: JsonObject): JsonElement {
        val id = arguments.requireString("artist_id")
        val followed = arguments.checkedBoolean("followed") ?: true
        val artist =
            database.dao().getArtistById(id)?.let { ArtistItem(it.id, it.name, it.thumbnailUrl) }
                ?: repository
                    .getArtist(id)
                    .sections["header"]
                    ?.firstOrNull() as? ArtistItem
                ?: throw ApiException("The artist $id could not be loaded.")
        confirmChange {
            if (!database.setArtistSubscribed(repository, id, artist.title, followed, artist.thumbnail)) throw ApiException(NOT_CONFIRMED)
        }
        return buildJsonObject {
            put("artist", artistJson(id, artist.title))
            put("followed", followed)
        }
    }

    /** Tells the client why YouTube Music did not apply a change of the signed-in account. */
    private suspend fun confirmChange(change: suspend () -> Unit) {
        try {
            change()
        } catch (error: Exception) {
            if (!repository.canManagePlaylists() || error is CancellationException || error is ApiException) throw error
            Logger.e(REMOTE_API_LOG_TAG, "Changing the library failed", error)
            throw ApiException(
                if (error is OfflineModeException) "Offline mode is on in Metrolist, so nothing was changed." else NOT_CONFIRMED,
            )
        }
    }

    private suspend fun getHistory(arguments: JsonObject): JsonElement {
        val page = arguments.page(DEFAULT_PAGE, MAX_PAGE)
        val rows =
            database.visibleHistoryPage(
                limit = page.limit + 1,
                offset = page.offset,
                query = "",
                sortMode = HistorySortMode.DATE_LISTENED,
                direction = SortDirection.DESCENDING,
                catalogArtistIds = true,
            )
        return buildJsonObject {
            putJsonArray("songs") { rows.take(page.limit).forEach { add(it.toJson()) } }
            if (rows.size > page.limit) put("next_offset", page.offset + page.limit)
        }
    }

    private suspend fun getListeningStats(arguments: JsonObject): JsonElement {
        val days = arguments.checkedInt("days", 1..MAX_DAYS)
        val limit = (arguments.int("limit") ?: DEFAULT_STATS).coerceIn(1, MAX_STATS)
        val now = Clock.System.now()
        val since = if (days == null) Long.MIN_VALUE else (now - days.days).toEpochMilliseconds()
        val stats = database.historyStatisticsSnapshot(since, now.toEpochMilliseconds(), catalogArtistIds = true)
        return buildJsonObject {
            put("plays", stats.totals.playCount)
            put("listened_minutes", stats.totals.playTimeMs / MS_PER_MINUTE)
            putJsonArray("songs") { stats.songs.take(limit).forEach { add(it.toJson()) } }
            putJsonArray("artists") {
                stats.artists.take(limit).forEach { artist ->
                    addJsonObject {
                        artist.id?.let { put("artist_id", it) }
                        put("name", artist.name)
                        put("plays", artist.playCount)
                        put("listened_minutes", artist.playTimeMs / MS_PER_MINUTE)
                    }
                }
            }
            putJsonArray("albums") {
                stats.albums.take(limit).forEach { album ->
                    addJsonObject {
                        album.id?.let { put("album_id", it) }
                        put("title", album.name)
                        put("artists", album.artists)
                        put("plays", album.playCount)
                        put("listened_minutes", album.playTimeMs / MS_PER_MINUTE)
                    }
                }
            }
        }
    }

    private suspend fun getLyrics(arguments: JsonObject): JsonElement {
        val videoId = arguments.string("video_id")
        val song =
            if (videoId == null) {
                currentSong() ?: throw ApiException("No song is loaded. Pass video_id.")
            } else {
                database.songsForVideoIds(repository, listOf(videoId)).firstOrNull() ?: throw ApiException("No song with ID $videoId.")
            }
        val found =
            lyrics.getLyrics(
                videoId = song.id,
                title = song.title,
                artist = song.artists.joinToString { it.name },
                duration = song.duration,
                album = song.album?.name,
            ) ?: throw ApiException("No lyrics were found for this song.")
        val lines = withContext(Dispatchers.Default) { LyricsUtils.parseLyrics(found.lyrics) }
        val synced = lines.any { it.time > 0 }
        return buildJsonObject {
            put("song", song.toJson())
            put("provider", found.provider)
            putJsonArray("lines") {
                lines.forEach { line ->
                    addJsonObject {
                        if (synced) put("start_seconds", line.time / 1000.0)
                        put("text", line.text)
                    }
                }
            }
        }
    }

    // Android's playback state is out of date while no screen collects it, but the queue is not.
    private suspend fun currentSong(): SongItem? =
        withContext(Dispatchers.Main) { playback.currentQueueState().let { it.entries.getOrNull(it.currentIndex)?.song } }

    private companion object {
        const val ALBUM_ID = "Album ID from search_catalog, list_library or a song."
        const val ALBUMS = "albums"
        const val ARTISTS = "artists"
        const val LIKED_SONGS = "liked_songs"
        const val DEFAULT_PAGE = 100
        const val MAX_PAGE = 500
        const val DEFAULT_SEARCH_RESULTS = 10
        const val MAX_SEARCH_RESULTS = 50
        const val DEFAULT_STATS = 25
        const val MAX_STATS = 200
        const val MAX_DAYS = 36_500
        const val MS_PER_MINUTE = 60_000
        const val NOT_CONFIRMED = "YouTube Music did not confirm the change. Try again."
    }
}

private fun Album.toAlbumItem() =
    AlbumItem(
        id = album.id,
        title = album.title,
        thumbnail = album.thumbnailUrl,
        artists = artists.map { ArtistTiny(it.id.takeUnless { _ -> it.isLocal }, it.name) },
        year = album.year?.toString(),
        playlistId = album.playlistId,
        songCount = album.songCount.takeIf { it > 0 },
    )

private fun AlbumItem.toJson(): JsonObject =
    buildJsonObject {
        put("album_id", id)
        put("title", title)
        put("artists", artists.joinToString(", ") { it.name })
        year?.let { put("year", it) }
        songCount?.let { put("song_count", it) }
    }

private fun artistJson(
    id: String,
    name: String,
): JsonObject =
    buildJsonObject {
        put("artist_id", id)
        put("name", name)
    }

private fun StoredHistoryRow.toJson(): JsonObject =
    buildJsonObject {
        put("video_id", songId)
        put("title", title)
        put("artists", artists)
        album?.let { put("album", it) }
        put("played_at", Instant.fromEpochMilliseconds(playedAt).toString())
        playTimeMs?.let { put("listened_seconds", it / 1000) }
    }

private fun HistoryStatGroup.toJson(): JsonObject =
    buildJsonObject {
        put("video_id", songId)
        put("title", title)
        put("artists", artists)
        put("plays", playCount)
        put("listened_minutes", playTimeMs / 60_000)
    }
