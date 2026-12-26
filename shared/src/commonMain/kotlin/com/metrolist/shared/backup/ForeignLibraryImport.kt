/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.backup

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.execSQL
import com.metrolist.shared.api.YouTubeHistoryEntry
import com.metrolist.shared.db.LocalPlay
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.RemoteHistoryDate
import com.metrolist.shared.db.entities.AlbumEntity
import com.metrolist.shared.db.entities.ArtistEntity
import com.metrolist.shared.db.entities.Event
import com.metrolist.shared.db.entities.HistoryProvenance
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.db.entities.PlaylistSongMap
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.db.historySyncIndex
import com.metrolist.shared.db.upsertHistorySongs
import com.metrolist.shared.db.withDatabaseTransaction
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.foreign_import_error_generic
import com.metrolist.shared.generated.resources.foreign_import_success
import com.metrolist.shared.generated.resources.foreign_import_unsupported
import com.metrolist.shared.model.AlbumTiny
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.MusicVideoType
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isUploadedType
import com.metrolist.shared.model.isVideoType
import com.metrolist.shared.model.parseMusicVideoType
import com.metrolist.shared.state.SongLikeState
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import okio.ByteString.Companion.encodeUtf8
import org.jetbrains.compose.resources.getString
import kotlin.time.Clock
import kotlin.time.Instant

enum class ForeignLibraryFamily {
    INNERTUNE,

    VIMUSIC,

    KREATE,

    SIMPMUSIC,

    PRISM,

    BITCHORD,
}

data class ForeignArtist(
    val id: String?,
    val name: String,
)

data class ForeignSong(
    val id: String,
    val title: String,
    val artists: List<ForeignArtist> = emptyList(),
    val albumId: String? = null,
    val albumName: String? = null,
    val durationSeconds: Int? = null,
    val thumbnailUrl: String? = null,
    val explicit: Boolean = false,
    val liked: Boolean = false,
    val likedAt: Long? = null,
    val inLibraryAt: Long? = null,
    val totalPlayTimeMs: Long = 0,
    val isLocal: Boolean = false,
    val isVideo: Boolean = false,
    val isUploaded: Boolean = false,
    val isEpisode: Boolean = false,
    val isLive: Boolean = false,
)

data class ForeignPlaylist(
    val name: String,
    val browseId: String?,
    val songIds: List<String>,
    val isEditable: Boolean = false,
    // The source app kept its own editable copy, so the import stays local even when it records a YouTube ID.
    val localCopy: Boolean = false,
    val sourceLocalId: String? = null,
    val description: String? = null,
    val createdAt: Long? = null,
    val updatedAt: Long? = null,
    val thumbnailUrl: String? = null,
    // Set when the source app had itself imported this playlist from a third app.
    val importSourceId: String? = null,
)

/** A play that the source app copied from the YouTube history of [accountKey]. YouTube reports its day, not its time. */
data class ForeignRemotePlay(
    val feedbackToken: String?,
    val accountKey: String?,
    val dateLabel: String?,
    val order: Int,
)

data class ForeignPlay(
    val songId: String,
    val playedAt: Long,
    val playTimeMs: Long,
    val playTimeKnown: Boolean = true,
    val utcOffsetMinutes: Int? = null,
    val playlistId: String? = null,
    val remote: ForeignRemotePlay? = null,
)

data class ForeignBookmark(
    val id: String,
    val name: String,
    val thumbnailUrl: String?,
    val bookmarkedAt: Long,
    val year: Int? = null,
)

data class ForeignLibrary(
    val family: ForeignLibraryFamily,
    val songs: List<ForeignSong>,
    val playlists: List<ForeignPlaylist>,
    val plays: List<ForeignPlay>,
    val artists: List<ForeignBookmark>,
    val albums: List<ForeignBookmark>,
    val profileId: String? = null,
)

data class ForeignImportSummary(
    val family: ForeignLibraryFamily,
    val songs: Int,
    val likes: Int,
    val playlists: Int,
    val plays: Int,
    val skippedSongs: Int,
)

class UnsupportedForeignLibraryException : IllegalArgumentException("The selected file is not a supported music app backup")

private val YOUTUBE_VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")
private const val FOREIGN_HISTORY_SOURCE = "FOREIGN_IMPORT"

fun isYouTubeVideoId(id: String): Boolean = YOUTUBE_VIDEO_ID.matches(id)

fun SQLiteConnection.detectForeignLibraryFamily(): ForeignLibraryFamily? = detectFamily(foreignTableColumns())

private fun detectFamily(tables: Map<String, Set<String>>): ForeignLibraryFamily? {
    fun has(
        table: String,
        vararg columns: String,
    ) = tables[table.lowercase()]?.containsAll(columns.map(String::lowercase)) == true
    return when {
        has("song", "id", "title", "liked") && has("playlist", "id", "name") &&
            has("playlist_song_map", "playlistId", "songId", "position") -> ForeignLibraryFamily.INNERTUNE

        has("song", "id", "title", "likedAt", "totalPlayTimeMs") && has("playlist", "id", "name") &&
            has("songplaylistmap", "songId", "playlistId", "position") -> ForeignLibraryFamily.VIMUSIC

        has("song", "id", "name", "origin", "duration") && has("user", "id", "active_since") &&
            has("user_song", "user_id", "song_id", "liked_at") && has("user_playlist", "user_id", "playlist_id", "name") &&
            has("song_playlist_map", "song_id", "playlist_id", "position") -> ForeignLibraryFamily.KREATE

        has("songs", "id", "title", "liked_at", "total_playtime") && has("playlists", "id", "name") &&
            has("song_playlist_map", "song_id", "playlist_id", "position") -> ForeignLibraryFamily.KREATE

        has("song", "videoId", "title", "liked") && has("local_playlist", "id", "title") &&
            (
                has("pair_song_local_playlist", "playlistId", "songId", "position") ||
                    (has("local_playlist", "tracks") && has("song", "artistName", "durationSeconds", "videoType"))
            ) -> ForeignLibraryFamily.SIMPMUSIC

        has("songs", "id", "title", "artistName", "durationSec", "liked", "likedAt", "lastPlayed") &&
            has("play_events", "id", "songId", "timestamp", "playedMs") -> ForeignLibraryFamily.PRISM

        else -> null
    }
}

fun SQLiteConnection.readForeignLibrary(): ForeignLibrary = readForeignLibraryOrNull() ?: throw UnsupportedForeignLibraryException()

internal fun SQLiteConnection.readForeignLibraryOrNull(): ForeignLibrary? {
    execSQL("PRAGMA query_only = ON")
    val tables = foreignTableColumns()
    return when (detectFamily(tables)) {
        ForeignLibraryFamily.INNERTUNE -> readInnerTune(tables)
        ForeignLibraryFamily.VIMUSIC -> readViMusic(ViMusicNames.VIMUSIC, tables)
        ForeignLibraryFamily.KREATE -> if ("user_song" in tables) readKreate3() else readViMusic(ViMusicNames.KREATE, tables)
        ForeignLibraryFamily.SIMPMUSIC -> readSimpMusic(tables)
        ForeignLibraryFamily.PRISM -> readPrism()
        ForeignLibraryFamily.BITCHORD, null -> null
    }
}

private fun SQLiteConnection.readInnerTune(tables: Map<String, Set<String>>): ForeignLibrary {
    val artists = mutableMapOf<String, MutableList<ForeignArtist>>()
    if ("song_artist_map" in tables && "artist" in tables) {
        rows(
            "SELECT m.songId AS songId, a.id AS id, a.name AS name FROM song_artist_map m " +
                "JOIN artist a ON a.id = m.artistId ORDER BY m.songId, m.position",
        ) { row ->
            val name = row.text("name") ?: return@rows
            artists.getOrPut(row.text("songId").orEmpty()) { mutableListOf() } += ForeignArtist(row.text("id")?.youtubeChannelId(), name)
        }
    }
    val songs =
        rows("SELECT * FROM song") { row ->
            val id = row.text("id") ?: return@rows null
            ForeignSong(
                id = id,
                title = row.text("title").orEmpty(),
                artists =
                    artists[id] ?: row
                        .text("artistName")
                        ?.takeIf(String::isNotBlank)
                        ?.let { listOf(ForeignArtist(null, it)) }
                        .orEmpty(),
                albumId = row.text("albumId"),
                albumName = row.text("albumName"),
                durationSeconds = row.long("duration")?.toInt()?.takeIf { it > 0 },
                thumbnailUrl = row.text("thumbnailUrl"),
                explicit = row.long("explicit") == 1L,
                liked = row.long("liked") == 1L,
                likedAt = row.long("likedDate"),
                inLibraryAt = row.long("inLibrary"),
                totalPlayTimeMs = row.long("totalPlayTime") ?: 0,
                isLocal = row.long("isLocal") == 1L,
                isVideo = row.long("isVideo") == 1L || row.long("isMusicVideo") == 1L || row.long("isVideoSong") == 1L,
                isEpisode = row.long("isEpisode") == 1L || row.long("isPodcast") == 1L || row.long("isPodcastEpisode") == 1L,
                isUploaded = row.long("isUploaded") == 1L,
            )
        }.filterNotNull()
    val members = mutableMapOf<String, MutableList<String>>()
    val tieBreaker = if (tables.getValue("playlist_song_map").contains("id")) ", id" else ""
    rows("SELECT playlistId, songId FROM playlist_song_map ORDER BY playlistId, position$tieBreaker") { row ->
        members.getOrPut(row.text("playlistId").orEmpty()) { mutableListOf() } += row.text("songId").orEmpty()
    }
    val marksSavedPlaylists = "bookmarkedat" in tables.getValue("playlist")
    val playlists =
        rows("SELECT * FROM playlist") { row ->
            val id = row.text("id")
            val browseId = row.text("browseId").playlistBrowseId()?.takeIf { row.long("isLocal") != 1L }
            // Opening a YouTube playlist caches it here without saving it to the library.
            if (browseId != null && marksSavedPlaylists && row.long("bookmarkedAt") == null) return@rows null
            ForeignPlaylist(
                name = row.text("name").orEmpty(),
                browseId = browseId,
                songIds = members[id].orEmpty(),
                isEditable = row.long("isEditable") == 1L,
                sourceLocalId = id?.takeIf { browseId == null && it.isNotBlank() },
                description = row.text("description")?.takeIf(String::isNotBlank),
                createdAt = row.long("createdAt") ?: row.long("createDate"),
                updatedAt = row.long("lastUpdateTime"),
                thumbnailUrl = row.text("thumbnailUrl").remoteArtwork(),
                importSourceId = row.text("importSourceId"),
            )
        }.filterNotNull()
    val plays =
        if ("event" in tables) {
            rows("SELECT * FROM event ORDER BY timestamp, id") { row ->
                val fromYouTube = row.text("source") == "YOUTUBE"
                ForeignPlay(
                    row.text("songId").orEmpty(),
                    row.long("timestamp") ?: 0,
                    row.long("playTime") ?: 0,
                    playTimeKnown = row.long("playTimeKnown")?.let { it != 0L } ?: !fromYouTube,
                    utcOffsetMinutes = row.long("utcOffsetMinutes")?.toInt(),
                    playlistId = row.text("playlistId"),
                    remote =
                        ForeignRemotePlay(
                            feedbackToken = row.text("remoteFeedbackToken")?.takeIf(String::isNotBlank),
                            accountKey = row.text("remoteAccountKey"),
                            dateLabel = row.text("remoteDateLabel"),
                            order = row.long("remoteOrder")?.toInt() ?: 0,
                        ).takeIf { fromYouTube },
                )
            }
        } else {
            emptyList()
        }
    return ForeignLibrary(
        family = ForeignLibraryFamily.INNERTUNE,
        songs = songs,
        playlists = playlists,
        plays = plays,
        artists = bookmarks(tables, "artist", "name", "thumbnailUrl", "bookmarkedAt"),
        albums = bookmarks(tables, "album", "title", "thumbnailUrl", "bookmarkedAt"),
    )
}

private enum class ViMusicNames(
    val song: String,
    val artistsText: String,
    val duration: String,
    val thumbnail: String,
    val likedAt: String,
    val totalPlayTime: String,
    val explicit: String,
    val songArtistMap: String,
    val artist: String,
    val songAlbumMap: String,
    val album: String,
    val playlist: String,
    val browseId: String,
    val songPlaylistMap: String,
    val songId: String,
    val artistId: String,
    val albumId: String,
    val playlistId: String,
    val event: String,
    val eventTimestamp: String,
    val eventPlayTime: String,
    val bookmarkedAt: String,
) {
    VIMUSIC(
        "Song",
        "artistsText",
        "durationText",
        "thumbnailUrl",
        "likedAt",
        "totalPlayTimeMs",
        "explicit",
        "SongArtistMap",
        "Artist",
        "SongAlbumMap",
        "Album",
        "Playlist",
        "browseId",
        "SongPlaylistMap",
        "songId",
        "artistId",
        "albumId",
        "playlistId",
        "Event",
        "timestamp",
        "playTime",
        "bookmarkedAt",
    ),
    KREATE(
        "songs",
        "artists",
        "duration",
        "thumbnail_url",
        "liked_at",
        "total_playtime",
        "is_explicit",
        "song_artist_map",
        "artists",
        "song_album_map",
        "albums",
        "playlists",
        "browse_id",
        "song_playlist_map",
        "song_id",
        "artist_id",
        "album_id",
        "playlist_id",
        "playback_history",
        "created_at",
        "time_spent",
        "bookmarked_at",
    ),
}

private fun SQLiteConnection.readViMusic(
    n: ViMusicNames,
    tables: Map<String, Set<String>>,
): ForeignLibrary {
    val family = if (n == ViMusicNames.KREATE) ForeignLibraryFamily.KREATE else ForeignLibraryFamily.VIMUSIC
    val artists = mutableMapOf<String, MutableList<ForeignArtist>>()
    if (n.songArtistMap.lowercase() in tables && n.artist.lowercase() in tables) {
        // The map has no position column; insertion order is the source's display order.
        rows(
            "SELECT m.${n.songId} AS songId, a.id AS id, a.name AS name FROM ${n.songArtistMap} m " +
                "JOIN ${n.artist} a ON a.id = m.${n.artistId} ORDER BY m.rowid",
        ) { row ->
            val name = row.text("name")?.takeIf(String::isNotBlank) ?: return@rows
            artists.getOrPut(row.text("songId").orEmpty()) { mutableListOf() } += ForeignArtist(row.text("id")?.youtubeChannelId(), name)
        }
    }
    val albums = mutableMapOf<String, Pair<String, String?>>()
    if (n.songAlbumMap.lowercase() in tables && n.album.lowercase() in tables) {
        rows(
            "SELECT m.${n.songId} AS songId, a.id AS id, a.title AS title FROM ${n.songAlbumMap} m " +
                "JOIN ${n.album} a ON a.id = m.${n.albumId}",
        ) { row -> albums[row.text("songId").orEmpty()] = row.text("id").orEmpty() to row.text("title") }
    }
    val songs =
        rows("SELECT * FROM ${n.song}") { row ->
            val id = row.text("id") ?: return@rows null
            // RiMusic and Kreate store -1 as a dislike marker; only positive timestamps are likes.
            val likedAt = row.long(n.likedAt)?.takeIf { it > 0 }
            ForeignSong(
                id = id,
                title = row.text("title").orEmpty(),
                artists =
                    artists[id] ?: row
                        .text(n.artistsText)
                        ?.takeIf(String::isNotBlank)
                        ?.let { listOf(ForeignArtist(null, it)) }
                        .orEmpty(),
                albumId = albums[id]?.first,
                albumName = albums[id]?.second ?: row.text("album")?.takeIf(String::isNotBlank),
                durationSeconds = row.text(n.duration)?.let(::parseDurationText),
                thumbnailUrl = row.text(n.thumbnail),
                explicit = row.long(n.explicit) == 1L,
                liked = likedAt != null,
                likedAt = likedAt,
                totalPlayTimeMs = row.long(n.totalPlayTime) ?: 0,
                isLocal = row.long("is_local") == 1L,
                isEpisode = !row.text("podcastBrowseId").isNullOrBlank(),
            )
        }.filterNotNull()
    val members = mutableMapOf<Long, MutableList<String>>()
    rows(
        "SELECT ${n.playlistId} AS playlistId, ${n.songId} AS songId FROM ${n.songPlaylistMap} ORDER BY ${n.playlistId}, position",
    ) { row ->
        members.getOrPut(row.long("playlistId") ?: 0) { mutableListOf() } += row.text("songId").orEmpty()
    }
    val playlists =
        rows("SELECT * FROM ${n.playlist}") { row ->
            val editable = (row.long("isEditable") ?: row.long("editable"))?.let { it == 1L }
            val id = row.long("id")
            val browseId = row.text(n.browseId).playlistBrowseId()
            ForeignPlaylist(
                name = row.text("name").orEmpty(),
                browseId = browseId,
                songIds = members[id].orEmpty(),
                isEditable = editable != false,
                // ViMusic has no editable column and keeps every playlist, even YouTube imports, as a local copy.
                localCopy = editable == null,
                sourceLocalId = id?.toString()?.takeIf { editable == null || browseId == null },
                thumbnailUrl = row.text("thumbnail").remoteArtwork(),
            )
        }
    val plays =
        if (n.event.lowercase() in tables) {
            rows(
                "SELECT ${n.songId} AS songId, ${n.eventTimestamp} AS ts, ${n.eventPlayTime} AS playTime FROM ${n.event} ORDER BY ts, id",
            ) {
                ForeignPlay(it.text("songId").orEmpty(), it.long("ts") ?: 0, it.long("playTime") ?: 0)
            }
        } else {
            emptyList()
        }
    return ForeignLibrary(
        family = family,
        songs = songs,
        playlists = playlists,
        plays = plays,
        artists = bookmarks(tables, n.artist, "name", n.thumbnail, n.bookmarkedAt),
        albums = bookmarks(tables, n.album, "title", n.thumbnail, n.bookmarkedAt),
    )
}

private fun SQLiteConnection.readKreate3(): ForeignLibrary {
    // All profiles share the catalog. Only the most recently activated profile owns the imported library.
    val userId =
        rows("SELECT id FROM user ORDER BY active_since DESC, last_seen DESC, id LIMIT 1") { it.text("id") }.firstOrNull()
            ?: throw UnsupportedForeignLibraryException()
    val artists = mutableMapOf<String, MutableList<ForeignArtist>>()
    rows(
        """
        SELECT m.song_id, a.id, COALESCE(u.name, a.name) AS name
        FROM song_artist_map m JOIN artist a ON a.id = m.artist_id
        LEFT JOIN user_artist u ON u.artist_id = a.id AND u.user_id = ?1
        WHERE a.origin = 'YOUTUBE' ORDER BY m.rowid
        """.trimIndent(),
        userId,
    ) { row ->
        val name = row.text("name")?.takeIf(String::isNotBlank) ?: return@rows
        artists.getOrPut(row.text("song_id").orEmpty()) { mutableListOf() } += ForeignArtist(row.text("id")?.youtubeChannelId(), name)
    }
    val songs =
        rows(
            """
            SELECT s.id, COALESCE(u.name, s.name) AS title, u.artists, u.liked_at, s.duration, s.is_explicit,
                   s.album_id, COALESCE(ua.name, a.name) AS album, COALESCE(u.thumbnail, s.thumbnail, ua.thumbnail, a.thumbnail) AS artwork
            FROM song s
            LEFT JOIN user_song u ON u.song_id = s.id AND u.user_id = ?1
            LEFT JOIN album a ON a.id = s.album_id
            LEFT JOIN user_album ua ON ua.album_id = a.id AND ua.user_id = ?1
            WHERE s.origin = 'YOUTUBE'
            """.trimIndent(),
            userId,
        ) { row ->
            val id = row.text("id").orEmpty()
            val likedAt = row.long("liked_at")?.takeIf { it > 0 }
            ForeignSong(
                id = id,
                title = row.text("title").orEmpty(),
                artists =
                    jsonStrings(row.text("artists"))
                        .filterNotNull()
                        .map { ForeignArtist(null, it) }
                        .ifEmpty { artists[id].orEmpty() },
                albumId = row.text("album_id"),
                albumName = row.text("album"),
                durationSeconds = row.long("duration")?.toInt()?.takeIf { it > 0 },
                thumbnailUrl = row.text("artwork").remoteArtwork(),
                explicit = row.long("is_explicit") == 1L,
                liked = likedAt != null,
                likedAt = likedAt,
            )
        }
    val members = mutableMapOf<Long, MutableList<String>>()
    rows(
        """
        SELECT m.playlist_id, m.song_id FROM song_playlist_map m
        JOIN user_playlist p ON p.playlist_id = m.playlist_id
        WHERE p.user_id = ?1 ORDER BY m.playlist_id, m.position
        """.trimIndent(),
        userId,
    ) { row ->
        members.getOrPut(checkNotNull(row.long("playlist_id"))) { mutableListOf() } += row.text("song_id").orEmpty()
    }
    val playlists =
        rows("SELECT * FROM user_playlist WHERE user_id = ?1 AND origin IN ('LOCAL', 'YOUTUBE')", userId) { row ->
            val id = row.long("playlist_id")
            val browseId = row.text("remote_id").playlistBrowseId()?.takeIf { row.text("origin") == "YOUTUBE" }
            ForeignPlaylist(
                name = row.text("name").orEmpty(),
                browseId = browseId,
                songIds = members[id].orEmpty(),
                sourceLocalId = id?.toString()?.takeIf { browseId == null },
                createdAt = row.long("created_at"),
                updatedAt = row.long("updated_at"),
                thumbnailUrl = row.text("thumbnail").remoteArtwork(),
            )
        }
    val plays =
        rows("SELECT * FROM playback_history WHERE user_id = ?1 ORDER BY created_at, id", userId) { row ->
            ForeignPlay(row.text("song_id").orEmpty(), row.long("created_at") ?: 0, (row.long("time_spent") ?: 0) * 1000)
        }

    fun saved(
        table: String,
        date: String,
    ) = rows(
        """
        SELECT a.*, COALESCE(u.name, a.name) AS displayName, COALESCE(u.thumbnail, a.thumbnail) AS artwork, u.$date AS savedAt
        FROM user_$table u JOIN $table a ON a.id = u.${table}_id
        WHERE u.user_id = ?1 AND a.origin = 'YOUTUBE' AND u.$date > 0
        """.trimIndent(),
        userId,
    ) { row ->
        ForeignBookmark(
            row.text("id").orEmpty(),
            row.text("displayName").orEmpty(),
            row.text("artwork").remoteArtwork(),
            checkNotNull(row.long("savedAt")),
            row.long("year")?.toInt(),
        )
    }
    return ForeignLibrary(
        ForeignLibraryFamily.KREATE,
        songs,
        playlists,
        plays,
        saved("artist", "follow_since"),
        saved("album", "bookmarked_at"),
        profileId = userId,
    )
}

private fun SQLiteConnection.readSimpMusic(tables: Map<String, Set<String>>): ForeignLibrary {
    val songs =
        rows("SELECT * FROM song") { row ->
            val id = row.text("videoId") ?: return@rows null
            val artistIds = jsonStrings(row.text("artistId"))
            val artistNames = jsonStrings(row.text("artistName"))
            val liked = row.long("liked") == 1L
            val videoType = row.text("videoType")
            ForeignSong(
                id = id,
                title = row.text("title").orEmpty(),
                artists =
                    artistNames.mapIndexedNotNull { index, name ->
                        name?.takeIf(String::isNotBlank)?.let { ForeignArtist(artistIds.getOrNull(index)?.youtubeChannelId(), it) }
                    },
                albumId = row.text("albumId"),
                albumName = row.text("albumName"),
                durationSeconds = row.long("durationSeconds")?.toInt()?.takeIf { it > 0 } ?: row.text("duration")?.let(::parseDurationText),
                isVideo = isVideoType(videoType),
                isUploaded = isUploadedType(videoType),
                isEpisode = parseMusicVideoType(videoType) == MusicVideoType.PODCAST_EPISODE,
                thumbnailUrl = row.text("thumbnails"),
                explicit = row.long("isExplicit") == 1L,
                liked = liked,
                likedAt = row.long("favoriteAt").takeIf { liked },
                // song.totalPlayTime is a play counter, not milliseconds; history comes from playback_event instead.
            )
        }.filterNotNull()
    val members = mutableMapOf<Long, MutableList<String>>()
    val hasPlaylistMap = "pair_song_local_playlist" in tables
    if (hasPlaylistMap) {
        rows("SELECT playlistId, songId FROM pair_song_local_playlist ORDER BY playlistId, position, id") { row ->
            members.getOrPut(row.long("playlistId") ?: 0) { mutableListOf() } += row.text("songId").orEmpty()
        }
    }
    val localPlaylists =
        rows("SELECT * FROM local_playlist") { row ->
            val id = row.long("id")
            ForeignPlaylist(
                name = row.text("title").orEmpty(),
                browseId = row.text("youtubePlaylistId").playlistBrowseId(),
                songIds =
                    if (hasPlaylistMap) {
                        members[id].orEmpty()
                    } else {
                        jsonStrings(row.text("tracks")).filterNotNull()
                    },
                thumbnailUrl = row.text("thumbnail").remoteArtwork(),
                isEditable = true,
                localCopy = true,
                sourceLocalId = id?.toString(),
            )
        }
    val savedPlaylists =
        if ("playlist" in tables) {
            rows("SELECT * FROM playlist WHERE liked = 1") { row ->
                ForeignPlaylist(
                    name = row.text("title").orEmpty(),
                    browseId = row.text("id").playlistBrowseId(),
                    songIds = jsonStrings(row.text("tracks")).filterNotNull(),
                    description = row.text("description")?.takeIf(String::isNotBlank),
                    thumbnailUrl = row.text("thumbnails").remoteArtwork(),
                )
            }
        } else {
            emptyList()
        }
    val plays =
        if ("playback_event" in tables) {
            rows("SELECT videoId, timestamp, listenedSecond FROM playback_event ORDER BY timestamp, eventId") { row ->
                ForeignPlay(row.text("videoId").orEmpty(), row.long("timestamp") ?: 0, (row.long("listenedSecond") ?: 0) * 1000)
            }
        } else {
            emptyList()
        }
    val now = Clock.System.now().toEpochMilliseconds()
    val artists =
        if ("artist" in tables) {
            rows("SELECT * FROM artist WHERE followed = 1") { row ->
                ForeignBookmark(
                    row.text("channelId").orEmpty(),
                    row.text("name").orEmpty(),
                    row.text("thumbnails"),
                    row.long("followedAt") ?: now,
                )
            }
        } else {
            emptyList()
        }
    val albums =
        if ("album" in tables) {
            rows("SELECT * FROM album WHERE liked = 1") { row ->
                ForeignBookmark(
                    row.text("browseId").orEmpty(),
                    row.text("title").orEmpty(),
                    row.text("thumbnails"),
                    row.long("favoriteAt") ?: now,
                    row.text("year")?.toIntOrNull(),
                )
            }
        } else {
            emptyList()
        }
    return ForeignLibrary(ForeignLibraryFamily.SIMPMUSIC, songs, localPlaylists + savedPlaylists, plays, artists, albums)
}

private fun SQLiteConnection.readPrism(): ForeignLibrary {
    val plays =
        rows("SELECT songId, timestamp, playedMs FROM play_events ORDER BY timestamp, id") { row ->
            ForeignPlay(row.text("songId").orEmpty(), row.long("timestamp") ?: 0, row.long("playedMs") ?: 0)
        }
    val playTime =
        plays.filter { it.playedAt > 0 }.groupBy(ForeignPlay::songId).mapValues { (_, events) ->
            events.sumOf { it.playTimeMs.coerceAtLeast(0) }
        }
    val songs =
        rows("SELECT * FROM songs") { row ->
            val id = row.text("id").orEmpty()
            val artists = row.text("artistsJson")?.let { runCatching { prismArtists(it) }.getOrNull() }
            ForeignSong(
                id = id,
                title = row.text("title").orEmpty(),
                artists =
                    artists ?: row
                        .text("artistName")
                        .orEmpty()
                        .takeUnless { it == "Unknown artist" && row.text("artistId") == null }
                        .orEmpty()
                        .split(", ")
                        .filter(String::isNotBlank)
                        .mapIndexed { index, name ->
                            ForeignArtist(row.text("artistId")?.youtubeChannelId().takeIf { index == 0 }, name)
                        },
                albumId = row.text("albumId"),
                albumName = row.text("albumTitle"),
                durationSeconds = row.long("durationSec")?.toInt()?.takeIf { it > 0 },
                thumbnailUrl = row.text("thumbnail"),
                liked = row.long("liked") == 1L,
                likedAt = row.long("likedAt")?.takeIf { it > 0 },
                totalPlayTimeMs = playTime[id] ?: 0,
                isLocal = id.startsWith("local:"),
                isVideo = row.long("isVideo") == 1L,
            )
        }
    return ForeignLibrary(ForeignLibraryFamily.PRISM, songs, emptyList(), plays, emptyList(), emptyList())
}

internal fun prismArtists(json: String): List<ForeignArtist> =
    Json.parseToJsonElement(json).jsonArray.mapNotNull { element ->
        val artist = element as? JsonObject ?: return@mapNotNull null
        val name = (artist["name"] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) ?: return@mapNotNull null
        ForeignArtist((artist["id"] as? JsonPrimitive)?.contentOrNull?.youtubeChannelId(), name)
    }

private fun SQLiteConnection.bookmarks(
    tables: Map<String, Set<String>>,
    table: String,
    nameColumn: String,
    thumbnailColumn: String,
    bookmarkColumn: String,
): List<ForeignBookmark> {
    if (tables[table.lowercase()]?.contains(bookmarkColumn.lowercase()) != true) return emptyList()
    return rows("SELECT * FROM $table WHERE $bookmarkColumn IS NOT NULL") { row ->
        ForeignBookmark(
            id = row.text("id").orEmpty(),
            name = row.text(nameColumn).orEmpty(),
            thumbnailUrl = row.text(thumbnailColumn),
            bookmarkedAt = row.long(bookmarkColumn) ?: 0,
            year = row.text("year")?.toIntOrNull(),
        )
    }
}

suspend fun MusicDatabase.importForeignLibrary(
    library: ForeignLibrary,
    isLiked: (String) -> Boolean = SongLikeState::isLiked,
    onNewLikes: (List<SongItem>) -> Unit = SongLikeState.captureLikeImporter(),
): ForeignImportSummary {
    val now = Clock.System.now().toEpochMilliseconds()
    val sourceSongs = library.songs.filter { !it.isLocal && !it.isLive && isYouTubeVideoId(it.id) }.associateBy(ForeignSong::id)
    val wanted =
        buildSet {
            library.songs.forEach { if (it.liked || it.inLibraryAt != null || it.totalPlayTimeMs > 0) add(it.id) }
            library.playlists.forEach { addAll(it.songIds) }
            library.plays.forEach { add(it.songId) }
        }
    val imported = wanted.filter(sourceSongs::containsKey).toSet()
    val newLikes = mutableListOf<Pair<Long, SongItem>>()
    val previousPlayTimes = mutableMapOf<String, Long>()
    var playCount = 0
    var playlistCount = 0
    withDatabaseTransaction {
        val dao = dao()
        imported.chunked(999).forEach { ids ->
            val storedSongs = dao.songEntitiesByIds(ids).associateByTo(mutableMapOf()) { it.id }
            val missing = ids.filterNot(storedSongs::containsKey)
            if (missing.isNotEmpty()) {
                dao.upsertHistorySongs(missing.map { sourceSongs.getValue(it).toSongItem() })
                dao.songEntitiesByIds(missing).associateByTo(storedSongs) { it.id }
            }
            val changed =
                ids.mapNotNull { id ->
                    val source = sourceSongs.getValue(id)
                    val stored = storedSongs.getValue(id)
                    previousPlayTimes[id] = stored.totalPlayTime
                    val likedAt = source.likedAt?.takeIf { it > 0 } ?: now
                    val merged =
                        stored.copy(
                            liked = stored.liked || source.liked,
                            likedDate = stored.likedDate ?: likedAt.takeIf { source.liked }?.timestamp(),
                            inLibrary = stored.inLibrary ?: (source.inLibraryAt ?: likedAt.takeIf { source.liked })?.timestamp(),
                            totalPlayTime = maxOf(stored.totalPlayTime, source.totalPlayTimeMs),
                            isEpisode = stored.isEpisode || source.isEpisode,
                            isVideo = stored.isVideo || source.isVideo,
                            isUploaded = stored.isUploaded || source.isUploaded,
                        )
                    merged.takeIf { it != stored }
                }
            if (changed.isNotEmpty()) dao.upsertSongEntities(changed)
            val likedIds = changed.filter { it.liked && !storedSongs.getValue(it.id).liked && !isLiked(it.id) }.map { it.id }
            val likes = dao.getSongsByIds(likedIds).associateBy { it.id }
            likedIds.forEach { id ->
                val likedAt = sourceSongs.getValue(id).likedAt?.takeIf { it > 0 } ?: now
                newLikes += likedAt to likes.getValue(id).toSongItem()
            }
        }
        val plays = library.plays.filter { it.songId in imported && it.playedAt > 0 }
        val (remotePlays, localPlays) = plays.partition { it.remote != null }
        // A device restored from the same backup already has these plays without any import record.
        val knownPlays =
            localPlays
                .map(ForeignPlay::songId)
                .distinct()
                .chunked(999)
                .flatMapTo(hashSetOf()) { dao.localPlays(it) }
        val addedPlayTimes = mutableMapOf<String, Long>()
        localPlays.forEach { play ->
            if (LocalPlay(play.songId, play.playedAt) in knownPlays) return@forEach
            if (!insertForeignPlay(play)) return@forEach
            if (play.playTimeKnown) {
                addedPlayTimes[play.songId] = (addedPlayTimes[play.songId] ?: 0) + play.playTimeMs.coerceAtLeast(0)
            }
            playCount++
        }
        playCount += importRemotePlays(remotePlays, sourceSongs)
        // Other app families share no history with Metrolist to compare, so for those the larger total stands.
        if (library.family == ForeignLibraryFamily.INNERTUNE) {
            addedPlayTimes.forEach { (songId, added) ->
                // The source total can already cover the added plays along with plays that were deleted there.
                val previous = previousPlayTimes.getValue(songId)
                val missing = previous + added - maxOf(previous, sourceSongs.getValue(songId).totalPlayTimeMs)
                if (missing > 0) dao.incrementTotalPlayTime(songId, missing)
            }
        }
        if (playCount > 0 && library.plays.any { it.playTimeKnown }) dao.repairSongPlayTimes()
        library.playlists.forEach { source ->
            val name = source.name.trim().ifEmpty { source.browseId ?: return@forEach }
            val songIds = source.songIds.filter(imported::contains)
            val remoteId = source.browseId.takeUnless { source.localCopy }
            val sourceId = source.importSourceId(library)
            // InnerTune apps give each playlist a random ID. Keeping it lets devices that merge each other's backups match playlists.
            val ownId =
                source.sourceLocalId?.takeIf {
                    library.family == ForeignLibraryFamily.INNERTUNE && it.startsWith("LP") && !it.startsWith("LP_")
                }
            val existing =
                if (remoteId == null) {
                    // A name match alone cannot establish which profile owns a playlist.
                    val legacyName = name.takeIf { library.profileId == null }
                    val samePlaylist =
                        ownId?.let { dao.findPlaylistEntity(it) }
                            ?: source.importSourceId?.let { dao.findImportedPlaylistCopy(it, null, null) }
                    val copy = samePlaylist ?: dao.findImportedPlaylistCopy(sourceId, legacyName, source.browseId)
                    if (copy != null) {
                        if (!copy.isEditable || (!copy.isLocal && copy.browseId != null)) return@forEach
                        if (samePlaylist == null && sourceId != null && copy.importSourceId == null) {
                            dao.bindPlaylistImportSource(copy.id, sourceId)
                        }
                    }
                    copy
                } else {
                    if (dao.findRemotePlaylistEntities(remoteId).isNotEmpty()) return@forEach
                    null
                }
            val target =
                existing ?: PlaylistEntity(
                    id = ownId ?: PlaylistEntity.generatePlaylistId(),
                    importSourceId = source.importSourceId ?: sourceId,
                    name = name,
                    browseId = remoteId,
                    isEditable = remoteId == null || source.isEditable,
                    isLocal = remoteId == null,
                    remoteSongCount = songIds.size.takeIf { remoteId != null },
                    thumbnailUrl = source.thumbnailUrl ?: songIds.firstNotNullOfOrNull { sourceSongs[it]?.thumbnailUrl },
                    description = source.description,
                    createdAt = (source.createdAt ?: now).timestamp(),
                    lastUpdateTime = (source.updatedAt ?: now).timestamp(),
                ).also { dao.insert(it) }
            var position = dao.nextPlaylistPosition(target.id)
            val existingCounts = dao.playlistSongMaps(target.id, 0).groupingBy { it.songId }.eachCount()
            val sourceCounts = mutableMapOf<String, Int>()
            songIds.forEach { songId ->
                val occurrence = (sourceCounts[songId] ?: 0) + 1
                sourceCounts[songId] = occurrence
                if (occurrence > (existingCounts[songId] ?: 0)) {
                    dao.insert(PlaylistSongMap(playlistId = target.id, songId = songId, position = position++))
                }
            }
            playlistCount++
        }
        library.artists.forEach { artist ->
            if (!artist.id.startsWith("UC")) return@forEach
            val stored = dao.getArtistById(artist.id)
            if (stored == null) {
                dao.upsert(
                    ArtistEntity(
                        id = artist.id,
                        name = artist.name,
                        thumbnailUrl = artist.thumbnailUrl,
                        bookmarkedAt = artist.bookmarkedAt.timestamp(),
                    ),
                )
            } else if (stored.bookmarkedAt == null) {
                dao.upsert(stored.copy(bookmarkedAt = artist.bookmarkedAt.timestamp()))
            }
        }
        library.albums.forEach { album ->
            if (!album.id.startsWith("MPRE")) return@forEach
            val stored = dao.album(album.id).first()?.album
            if (stored == null) {
                dao.upsert(
                    AlbumEntity(
                        id = album.id,
                        title = album.name,
                        year = album.year,
                        thumbnailUrl = album.thumbnailUrl,
                        songCount = 0,
                        duration = 0,
                        bookmarkedAt = album.bookmarkedAt.timestamp(),
                    ),
                )
            } else if (stored.bookmarkedAt == null) {
                dao.upsert(stored.copy(bookmarkedAt = album.bookmarkedAt.timestamp()))
            }
        }
    }
    if (newLikes.isNotEmpty()) onNewLikes(newLikes.sortedByDescending { it.first }.map { it.second })
    return ForeignImportSummary(
        family = library.family,
        songs = imported.size,
        likes = newLikes.size,
        playlists = playlistCount,
        plays = playCount,
        skippedSongs = (wanted - imported).size,
    )
}

/** Returns false when an earlier import already handled this play, even if the user has since deleted it. */
private suspend fun MusicDatabase.insertForeignPlay(
    play: ForeignPlay,
    identity: String = "${play.songId}:${play.playedAt}",
): Boolean {
    val dao = dao()
    val key = stableHistoryKey(identity)
    if (dao.historyProvenance(FOREIGN_HISTORY_SOURCE, key) != null) return false
    val eventId =
        dao.insert(
            Event(
                songId = play.songId,
                timestamp = play.playedAt.timestamp(),
                playTime = play.playTimeMs.coerceAtLeast(0),
                playTimeKnown = play.playTimeKnown,
                source = if (play.remote == null) "LOCAL" else "YOUTUBE",
                remoteFeedbackToken = play.remote?.feedbackToken,
                remoteSynced = play.remote != null,
                remoteDateLabel = play.remote?.dateLabel,
                remoteAccountKey = play.remote?.accountKey,
                remoteOrder = play.remote?.order ?: 0,
                utcOffsetMinutes = play.utcOffsetMinutes,
                playlistId = play.playlistId,
            ),
        )
    check(eventId > 0) { "Failed to import play history" }
    dao.insert(HistoryProvenance(FOREIGN_HISTORY_SOURCE, key, play.songId, play.playedAt, play.remote?.feedbackToken, eventId))
    return true
}

/** Adds YouTube history that this device has not synced itself, matching plays the way a history sync does. */
private suspend fun MusicDatabase.importRemotePlays(
    plays: List<ForeignPlay>,
    songs: Map<String, ForeignSong>,
): Int {
    val dao = dao()
    var added = 0
    plays.groupBy { it.remote?.accountKey }.forEach { (accountKey, accountPlays) ->
        val known =
            historySyncIndex(
                accountPlays.map { play ->
                    val label = play.remote?.dateLabel.orEmpty()
                    YouTubeHistoryEntry(songs.getValue(play.songId).toSongItem(), label, play.remote?.feedbackToken) to
                        RemoteHistoryDate(play.playedAt, label)
                },
                accountKey,
            )
        // Several plays of one song share the start of their day as timestamp, and older backups give them no token or order.
        val occurrences = mutableMapOf<String, Int>()
        accountPlays.forEach { play ->
            val remote = play.remote ?: return@forEach
            val day = "${play.songId}:${play.playedAt}"
            val occurrence = (occurrences[day] ?: 0) + 1
            occurrences[day] = occurrence
            if (known.match(remote.feedbackToken, play.songId, play.playedAt, remote.order) != null) return@forEach
            // The index skips other accounts, but a token is unique across all of them.
            val tokenUsed =
                remote.feedbackToken?.let { dao.eventIdForToken(it) ?: dao.snapshotEventIdForToken(it) } != null
            val identity = "$day:${remote.feedbackToken ?: "$accountKey:$occurrence"}"
            if (!tokenUsed && insertForeignPlay(play, identity)) added++
        }
    }
    return added
}

suspend fun Result<ForeignImportSummary>.foreignImportMessage(): String =
    fold(
        { getString(Res.string.foreign_import_success, it.songs, it.likes, it.playlists, it.plays) },
        {
            getString(
                when (it) {
                    is UnsupportedForeignLibraryException -> Res.string.foreign_import_unsupported
                    is BackupValidationException -> it.reason.messageResource()
                    else -> Res.string.foreign_import_error_generic
                },
            )
        },
    )

private fun ForeignSong.toSongItem() =
    SongItem(
        id = id,
        title = title,
        thumbnail = thumbnailUrl,
        artists = artists.map { ArtistTiny(it.id, it.name) },
        album = albumName?.let { AlbumTiny(albumId, it) },
        duration = durationSeconds?.toLong(),
        isExplicit = explicit,
        isUploaded = isUploaded,
        musicVideoType =
            when {
                isEpisode -> "MUSIC_VIDEO_TYPE_PODCAST_EPISODE"
                isVideo -> "MUSIC_VIDEO_TYPE_OMV"
                else -> null
            },
    )

private fun Long.timestamp(): LocalDateTime = Instant.fromEpochMilliseconds(this).toLocalDateTime(TimeZone.UTC)

private fun ForeignPlaylist.importSourceId(library: ForeignLibrary): String? {
    val id = sourceLocalId ?: return null
    val family = library.family
    // Numeric row IDs can recur in unrelated databases.
    val numericRowId =
        family == ForeignLibraryFamily.VIMUSIC || family == ForeignLibraryFamily.SIMPMUSIC || family == ForeignLibraryFamily.KREATE
    val key =
        when {
            library.profileId != null -> "$family:profile:${library.profileId}:$id"
            !numericRowId -> "$family:$id"
            browseId != null -> "$family:$id:youtube:$browseId"
            else -> "$family:$id:local:${name.trim()}"
        }
    return key.encodeUtf8().sha256().hex()
}

private fun stableHistoryKey(identity: String): Long {
    var hash = -0x340d631b7bdddcdbL
    identity.encodeToByteArray().forEach { byte ->
        hash = (hash xor (byte.toLong() and 0xff)) * 0x100000001b3L
    }
    return hash
}

internal fun parseDurationText(text: String): Int? {
    val parts = text.trim().split(':')
    if (parts.size !in 1..3) return null
    return parts
        .fold(0) { total, part -> total * 60 + (part.toIntOrNull()?.takeIf { it >= 0 } ?: return null) }
        .takeIf { it > 0 }
}

private fun String?.playlistBrowseId() = this?.removePrefix("VL")?.takeIf(String::isNotBlank)

internal fun String?.remoteArtwork() = this?.takeIf { it.startsWith("https://") || it.startsWith("http://") }

internal fun String.youtubeChannelId(): String? = takeIf { it.startsWith("UC") }

private fun jsonStrings(text: String?): List<String?> =
    text
        ?.let {
            runCatching {
                Json.parseToJsonElement(it).jsonArray.map { element ->
                    (element as? JsonPrimitive)?.contentOrNull
                }
            }.getOrNull()
        }.orEmpty()

private fun SQLiteConnection.foreignTableColumns(): Map<String, Set<String>> {
    val names =
        rows("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'") { it.text("name").orEmpty() }
    return names.associate { name ->
        name.lowercase() to
            rows("PRAGMA table_info(\"${name.replace("\"", "\"\"")}\")") { it.text("name").orEmpty().lowercase() }.toSet()
    }
}

private class ForeignRow(
    private val statement: SQLiteStatement,
    private val columns: Map<String, Int>,
) {
    private fun index(column: String) = columns[column.lowercase()]?.takeUnless(statement::isNull)

    fun text(column: String): String? = index(column)?.let(statement::getText)

    fun long(column: String): Long? = index(column)?.let(statement::getLong)
}

private fun <T> SQLiteConnection.rows(
    sql: String,
    userId: String? = null,
    map: (ForeignRow) -> T,
): List<T> =
    prepare(sql).use { statement ->
        if (userId != null) statement.bindText(1, userId)
        val columns = (0 until statement.getColumnCount()).associateBy { statement.getColumnName(it).lowercase() }
        val row = ForeignRow(statement, columns)
        buildList { while (statement.step()) add(map(row)) }
    }
