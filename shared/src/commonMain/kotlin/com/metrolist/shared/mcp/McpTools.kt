/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.mcp

import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlistimport.PlaylistImportManager
import com.metrolist.shared.playlistimport.UnifiedPlaylistImporter
import com.metrolist.shared.playlistimport.UniversalPlaylistParser
import com.metrolist.shared.ui.playback.PlaybackController
import com.metrolist.shared.ui.playback.PlaybackUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Library and playback tools for MCP clients. Tool descriptions and errors are protocol text read by the
 * client's model, not app UI, so they are not localized.
 */
class McpTools(
    private val database: MusicDatabase,
    private val repository: YouTubeRepository,
    private val playback: PlaybackController,
) {
    private val importManager = PlaylistImportManager(database, repository)

    val tools: List<McpTool> =
        listOf(
            McpTool(
                name = "search_songs",
                description = "Search YouTube Music for songs. Returns video IDs that other tools accept.",
                inputSchema =
                    objectSchema(required = listOf("query")) {
                        stringProperty("query", "Search text, for example an artist and song title.")
                        integerProperty("limit", "Maximum number of results, 1 to $MAX_SEARCH_RESULTS. Defaults to 10.")
                    },
                handler = ::searchSongs,
            ),
            McpTool(
                name = "list_playlists",
                description = "List the playlists in the Metrolist library with their IDs and song counts.",
                inputSchema = objectSchema {},
                handler = { listPlaylists() },
            ),
            McpTool(
                name = "get_playlist",
                description = "Get the songs saved in a library playlist.",
                inputSchema =
                    objectSchema(required = listOf("playlist_id")) {
                        stringProperty("playlist_id", "Playlist ID from list_playlists or create_playlist.")
                    },
                handler = ::getPlaylist,
            ),
            McpTool(
                name = "create_playlist",
                description =
                    "Create a library playlist. Songs without a video ID are matched on YouTube Music by title and artist. " +
                        "Pass tracks, text in any format the playlist importer reads " +
                        "(one \"Artist - Title\" per line, CSV, M3U or JSON), or both. " +
                        "Returns the new playlist ID and the songs that could not be matched.",
                inputSchema =
                    objectSchema(required = listOf("name")) {
                        stringProperty("name", "Playlist name.")
                        tracksProperty()
                        stringProperty("text", "Playlist text, for example one \"Artist - Title\" per line.")
                        booleanProperty(
                            "sync_to_youtube",
                            "Also create the playlist on the signed-in YouTube Music account. Defaults to false.",
                        )
                    },
                handler = ::createPlaylist,
            ),
            McpTool(
                name = "add_to_playlist",
                description = "Add songs to an existing editable library playlist. Accepts the same tracks and text as create_playlist.",
                inputSchema =
                    objectSchema(required = listOf("playlist_id")) {
                        stringProperty("playlist_id", "Playlist ID from list_playlists or create_playlist.")
                        tracksProperty()
                        stringProperty("text", "Playlist text, for example one \"Artist - Title\" per line.")
                    },
                handler = ::addToPlaylist,
            ),
            McpTool(
                name = "play",
                description = "Replace the queue and start playback, either with a library playlist or with a list of video IDs.",
                inputSchema =
                    objectSchema {
                        stringProperty("playlist_id", "Library playlist to play.")
                        objectProperty("video_ids") {
                            put("type", "array")
                            put("description", "Video IDs to play in order, used when playlist_id is absent.")
                            putJsonObject("items") { put("type", "string") }
                        }
                        booleanProperty("shuffle", "Shuffle the songs. Defaults to false.")
                    },
                handler = ::play,
            ),
            McpTool(
                name = "playback_control",
                description = "Control the current playback.",
                inputSchema =
                    objectSchema(required = listOf("action")) {
                        objectProperty("action") {
                            put("type", "string")
                            putJsonArray("enum") { PlaybackAction.entries.forEach { add(JsonPrimitive(it.id)) } }
                        }
                    },
                handler = ::playbackControl,
            ),
            McpTool(
                name = "now_playing",
                description = "Get the current song, playback state and queue length.",
                inputSchema = objectSchema {},
                handler = { nowPlaying() },
            ),
        )

    private suspend fun searchSongs(arguments: JsonObject): JsonElement {
        val query = arguments.requireString("query")
        val limit = (arguments.int("limit") ?: DEFAULT_SEARCH_RESULTS).coerceIn(1, MAX_SEARCH_RESULTS)
        val page = repository.searchFiltered(query, SearchFilter.SONG)
        val songs = page.items.filterIsInstance<SongItem>().take(limit)
        if (songs.isEmpty() && page.onlineSearchFailed) throw McpToolException("YouTube Music search failed.")
        return buildJsonArray { songs.forEach { add(it.toJson()) } }
    }

    private suspend fun listPlaylists(): JsonElement {
        val playlists = database.dao().allPlaylists().first()
        return buildJsonArray {
            playlists.forEach { entity ->
                val songCount =
                    database
                        .dao()
                        .playlist(entity.id)
                        .first()
                        ?.songCount
                add(entity.toJson(songCount))
            }
        }
    }

    private suspend fun getPlaylist(arguments: JsonObject): JsonElement {
        val playlist = requirePlaylist(arguments.requireString("playlist_id"))
        val songs = playlistSongs(playlist.id)
        return buildJsonObject {
            put("playlist", playlist.toJson(songs.size))
            putJsonArray("songs") { songs.forEach { add(it.toJson()) } }
        }
    }

    private suspend fun createPlaylist(arguments: JsonObject): JsonElement {
        val name = arguments.requireString("name")
        val destination =
            if (arguments.boolean("sync_to_youtube") == true) {
                PlaylistImportManager.Destination.NewSynced
            } else {
                PlaylistImportManager.Destination.NewLocal
            }
        return importTracks(name, arguments.tracks(), destination)
    }

    private suspend fun addToPlaylist(arguments: JsonObject): JsonElement {
        val playlist = requirePlaylist(arguments.requireString("playlist_id"))
        if (!playlist.isEditable) throw McpToolException("Playlist ${playlist.id} is not editable.")
        return importTracks(playlist.name, arguments.tracks(), PlaylistImportManager.Destination.EXISTING(playlist))
    }

    private suspend fun importTracks(
        name: String,
        tracks: List<PlaylistImportManager.CsvTrack>,
        destination: PlaylistImportManager.Destination,
    ): JsonElement {
        if (tracks.isEmpty()) throw McpToolException("No tracks given. Pass tracks or text.")
        if (tracks.size > PlaylistImportManager.MAX_PLAYLIST_TRACKS) {
            throw McpToolException("Too many tracks; the limit is ${PlaylistImportManager.MAX_PLAYLIST_TRACKS}.")
        }
        val matches = importManager.resolveImportTracks(tracks, destination, provider = null)
        if (matches.isEmpty()) throw McpToolException("None of the tracks matched a song on YouTube Music.")
        val result = importManager.importResolvedTracks(name, matches, destination, provider = null).getOrThrow()
        val unresolved = UnifiedPlaylistImporter.unresolvedTracks(tracks, matches)
        return buildJsonObject {
            put("playlist", result.playlist.toJson(songCount = null))
            put("added_songs", result.importedSongCount)
            putJsonArray("unmatched_tracks") {
                unresolved.forEach { track ->
                    add(
                        buildJsonObject {
                            put("title", track.title)
                            put("artist", track.artist)
                            track.videoId?.let { put("video_id", it) }
                        },
                    )
                }
            }
        }
    }

    private suspend fun play(arguments: JsonObject): JsonElement {
        val playlistId = arguments.string("playlist_id")
        val songs =
            if (playlistId != null) {
                playlistSongs(requirePlaylist(playlistId).id)
            } else {
                val videoIds =
                    (arguments["video_ids"] as? JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
                        .orEmpty()
                if (videoIds.isEmpty()) throw McpToolException("Pass playlist_id or video_ids.")
                songsForVideoIds(videoIds)
            }
        if (songs.isEmpty()) throw McpToolException("There are no songs to play.")
        val shuffle = arguments.boolean("shuffle") == true
        withContext(Dispatchers.Main) {
            if (shuffle) playback.shuffleQueue(songs) else playback.playQueue(songs)
        }
        return buildJsonObject { put("queued_songs", songs.size) }
    }

    private suspend fun playbackControl(arguments: JsonObject): JsonElement {
        val id = arguments.requireString("action")
        val action =
            PlaybackAction.entries.firstOrNull { it.id == id }
                ?: throw McpToolException("Unknown action: $id")
        val playing = currentPlaybackState().isPlaying
        withContext(Dispatchers.Main) {
            when (action) {
                PlaybackAction.PAUSE -> if (playing) playback.togglePlayPause()
                PlaybackAction.RESUME -> if (!playing) playback.togglePlayPause()
                PlaybackAction.TOGGLE -> playback.togglePlayPause()
                PlaybackAction.NEXT -> playback.skipToNext()
                PlaybackAction.PREVIOUS -> playback.skipToPrevious()
            }
        }
        return nowPlaying()
    }

    private suspend fun nowPlaying(): JsonElement {
        val state = currentPlaybackState()
        return buildJsonObject {
            state.currentSong?.let { put("song", it.toJson()) }
            put("is_playing", state.isPlaying)
            put("position_seconds", state.positionMs / 1000)
            if (state.durationMs > 0) put("duration_seconds", state.durationMs / 1000)
            put("queue_length", state.queue.size)
            put("queue_index", state.currentQueueIndex)
            state.queueTitle?.let { put("queue_title", it) }
        }
    }

    // Android only updates the playback state while something collects it, so collect briefly before reading it.
    private suspend fun currentPlaybackState(): PlaybackUiState {
        withTimeoutOrNull(STATE_REFRESH_MS) { playback.state.collect {} }
        return playback.state.value
    }

    private suspend fun requirePlaylist(id: String): PlaylistEntity =
        database
            .dao()
            .playlist(id)
            .first()
            ?.playlist
            ?: throw McpToolException("No playlist with ID $id. Use list_playlists to find one.")

    private suspend fun playlistSongs(playlistId: String): List<SongItem> =
        database
            .dao()
            .playlistSongs(playlistId)
            .first()
            .map { it.toSongItem() }

    private suspend fun songsForVideoIds(videoIds: List<String>): List<SongItem> {
        val known =
            videoIds.associateWith { id ->
                database
                    .dao()
                    .song(id)
                    .first()
                    ?.toSongItem()
            }
        val missing = known.filterValues { it == null }.keys.toList()
        val fetched = if (missing.isEmpty()) emptyMap() else repository.getSongsMetadata(missing).associateBy { it.id }
        return videoIds.mapNotNull { id -> known[id] ?: fetched[id] }
    }

    private fun JsonObject.tracks(): List<PlaylistImportManager.CsvTrack> {
        val listed =
            (this["tracks"] as? JsonArray)
                ?.mapNotNull { element ->
                    val track = element as? JsonObject ?: return@mapNotNull null
                    val videoId = track.string("video_id")?.let(UniversalPlaylistParser::extractVideoId)
                    val title = track.string("title").orEmpty()
                    if (title.isBlank() && videoId == null) return@mapNotNull null
                    PlaylistImportManager.CsvTrack(title, track.string("artist").orEmpty(), videoId)
                }.orEmpty()
        val parsed = string("text")?.let(UniversalPlaylistParser::parseImportable).orEmpty()
        return listed + parsed
    }

    private enum class PlaybackAction(
        val id: String,
    ) {
        PAUSE("pause"),
        RESUME("resume"),
        TOGGLE("toggle"),
        NEXT("next"),
        PREVIOUS("previous"),
    }

    private companion object {
        const val DEFAULT_SEARCH_RESULTS = 10
        const val MAX_SEARCH_RESULTS = 50
        const val STATE_REFRESH_MS = 300L
    }
}

private fun SongItem.toJson(): JsonObject =
    buildJsonObject {
        put("video_id", id)
        put("title", title)
        put("artists", artists.joinToString(", ") { it.name })
        album?.let { put("album", it.name) }
        duration?.let { put("duration_seconds", it) }
    }

private fun PlaylistEntity.toJson(songCount: Int?): JsonObject =
    buildJsonObject {
        put("playlist_id", id)
        put("name", name)
        songCount?.let { put("song_count", it) }
        put("editable", isEditable)
        browseId?.let { put("youtube_playlist_id", it) }
    }

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)

private fun JsonObject.requireString(key: String): String = string(key) ?: throw McpToolException("Missing required argument: $key")

private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

private fun JsonObject.boolean(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

private class SchemaBuilder {
    val properties = mutableMapOf<String, JsonElement>()

    fun objectProperty(
        name: String,
        content: JsonObjectBuilder.() -> Unit,
    ) {
        properties[name] = buildJsonObject(content)
    }

    fun stringProperty(
        name: String,
        description: String,
    ) = property(name, "string", description)

    fun integerProperty(
        name: String,
        description: String,
    ) = property(name, "integer", description)

    fun booleanProperty(
        name: String,
        description: String,
    ) = property(name, "boolean", description)

    fun tracksProperty() {
        objectProperty("tracks") {
            put("type", "array")
            put("description", "Songs to add. Give a video ID, or a title and artist to match.")
            putJsonObject("items") {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("title") { put("type", "string") }
                    putJsonObject("artist") { put("type", "string") }
                    putJsonObject("video_id") { put("type", "string") }
                }
            }
        }
    }

    private fun property(
        name: String,
        type: String,
        description: String,
    ) {
        objectProperty(name) {
            put("type", type)
            put("description", description)
        }
    }
}

private fun objectSchema(
    required: List<String> = emptyList(),
    content: SchemaBuilder.() -> Unit,
): JsonObject {
    val builder = SchemaBuilder().apply(content)
    return buildJsonObject {
        put("type", "object")
        put("properties", JsonObject(builder.properties))
        if (required.isNotEmpty()) putJsonArray("required") { required.forEach { add(JsonPrimitive(it)) } }
    }
}
