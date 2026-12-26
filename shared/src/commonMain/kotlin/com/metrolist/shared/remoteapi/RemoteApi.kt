/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.remoteapi

import com.metrolist.shared.api.PlaylistEditNotSentException
import com.metrolist.shared.api.PlaylistEditUnconfirmedException
import com.metrolist.shared.api.PlaylistNotFoundException
import com.metrolist.shared.api.PlaylistRemovalFailedException
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.db.hasCompleteStoredSongs
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.import_api_invalid_duration
import com.metrolist.shared.generated.resources.import_api_invalid_search
import com.metrolist.shared.generated.resources.import_api_lookup_failed
import com.metrolist.shared.generated.resources.import_api_missing_track
import com.metrolist.shared.generated.resources.import_api_no_matches
import com.metrolist.shared.generated.resources.import_api_partial
import com.metrolist.shared.generated.resources.import_error_search_limited
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.playlistLibraryKey
import com.metrolist.shared.network.OfflineModeException
import com.metrolist.shared.playlist.LibraryBookmarkMutations
import com.metrolist.shared.playlist.PlaylistChanges
import com.metrolist.shared.playlist.PlaylistEditLog
import com.metrolist.shared.playlist.deleteStoredPlaylist
import com.metrolist.shared.playlist.removeSongFromStoredPlaylist
import com.metrolist.shared.playlist.updateStoredPlaylist
import com.metrolist.shared.playlistimport.ImportException
import com.metrolist.shared.playlistimport.PlaylistImportManager
import com.metrolist.shared.playlistimport.PlaylistImportManager.TrackResolution
import com.metrolist.shared.playlistimport.UniversalPlaylistParser
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.ui.playback.PlaybackController
import com.metrolist.shared.ui.playback.PlaybackUiState
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.viewmodels.currentLibraryAccountKey
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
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
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.time.TimeSource

/** What an operation does to the library or playback, so a client can ask its user before it runs one. */
enum class ApiEffect {
    READS,
    ADDS,
    CHANGES,

    /** Removes data that the API cannot restore. */
    DELETES,
}

/** One operation of the remote API. Both the JSON endpoints and the MCP adapter run these handlers. */
class ApiOperation(
    val name: String,
    val description: String,
    val inputSchema: JsonObject,
    val effect: ApiEffect = ApiEffect.CHANGES,
    val handler: suspend (arguments: JsonObject) -> JsonElement,
)

/** Thrown by operations for invalid input or unavailable state; the message and details are shown to the client. */
class ApiException(
    message: String,
    val details: JsonObject? = null,
    /** Whether YouTube Music may have applied the edit although it did not confirm it. */
    val unconfirmed: Boolean = false,
) : Exception(message)

/** Fixed text for unexpected failures; the cause is logged locally and never sent to the client. */
internal const val API_INTERNAL_ERROR_MESSAGE = "The operation failed."

internal fun errorJson(
    message: String,
    details: JsonObject?,
): JsonObject =
    buildJsonObject {
        put("error", message)
        details?.forEach { (key, value) -> put(key, value) }
    }

/** The operations a transport can run, looked up by name. */
class ApiOperations(
    val list: List<ApiOperation>,
) {
    private val byName = list.associateBy { it.name }

    suspend fun call(
        name: String,
        arguments: JsonObject,
    ): ApiCallResult {
        val operation = byName[name] ?: return ApiCallResult.UnknownOperation
        return try {
            ApiCallResult.Success(operation.handler(arguments))
        } catch (error: CancellationException) {
            throw error
        } catch (error: ApiException) {
            ApiCallResult.Rejected(error.message.orEmpty(), error.details)
        } catch (error: Exception) {
            Logger.e(LOG_TAG, "Operation $name failed", error)
            ApiCallResult.Failed
        }
    }
}

private const val LOG_TAG = "RemoteApi"

/** The outcome of running an operation, shared by every transport. */
sealed interface ApiCallResult {
    data class Success(
        val value: JsonElement,
    ) : ApiCallResult

    /** An error the operation reported on purpose, safe to show to the client. */
    data class Rejected(
        val message: String,
        val details: JsonObject?,
    ) : ApiCallResult

    data object UnknownOperation : ApiCallResult

    /** An unexpected failure; the client only learns that it happened. */
    data object Failed : ApiCallResult
}

/**
 * Library and playback operations for remote clients. Descriptions and errors are protocol text read by the
 * client or its model, not app UI, so they are not localized. Authorization happens before an operation runs, in
 * [RemoteApiService].
 */
class RemoteApi(
    private val database: MusicDatabase,
    private val repository: YouTubeRepository,
    private val playback: PlaybackController,
) {
    private val importManager = PlaylistImportManager(database, repository)

    val operations: ApiOperations =
        ApiOperations(
            listOf(
                ApiOperation(
                    name = "search_songs",
                    description = "Search YouTube Music for songs. Returns video IDs that other tools accept.",
                    inputSchema =
                        objectSchema(required = listOf("query")) {
                            stringProperty("query", "Search text, for example an artist and song title.")
                            integerProperty("limit", "Maximum number of results, 1 to $MAX_SEARCH_RESULTS. Defaults to 10.")
                        },
                    effect = ApiEffect.READS,
                    handler = ::searchSongs,
                ),
                ApiOperation(
                    name = "list_playlists",
                    description = "List the playlists in the Metrolist library with their IDs and song counts.",
                    inputSchema = objectSchema {},
                    effect = ApiEffect.READS,
                    handler = { listPlaylists() },
                ),
                ApiOperation(
                    name = "get_playlist",
                    description = "Get the songs saved in a library playlist.",
                    inputSchema =
                        objectSchema(required = listOf("playlist_id")) {
                            stringProperty("playlist_id", "Playlist ID from list_playlists or create_playlist.")
                        },
                    effect = ApiEffect.READS,
                    handler = ::getPlaylist,
                ),
                ApiOperation(
                    name = "analyze_playlists",
                    description =
                        "Summarize the playlists the user can edit, one row each: size, liked songs, median position in Liked Songs " +
                            "(0 is the newest like), playlists that share its songs, and sample songs. " +
                            "stored_songs appears when the other values cover only part of the playlist, and song_count is missing " +
                            "when the size is unknown.",
                    inputSchema =
                        objectSchema {
                            integerProperty("sample_size", "Sample songs per playlist, 0 to $MAX_SAMPLE_SIZE. Defaults to 3.")
                            includeSavedProperty()
                        },
                    effect = ApiEffect.READS,
                    handler = ::analyzeLibrary,
                ),
                ApiOperation(
                    name = "export_playlists",
                    description =
                        "Export the names and video IDs of the playlists the user can edit, as a backup for compare_playlists. " +
                            "The answer for a whole library is large, so write it to a file, or pass playlist_ids. " +
                            "With playlist_ids, the songs of synced playlists are read from YouTube Music again. " +
                            "The names are the stored ones. " +
                            "Playlists in unread_playlist_ids are not in the backup.",
                    inputSchema =
                        objectSchema {
                            objectProperty("playlist_ids") {
                                put("type", "array")
                                put("description", "Export only these playlists, saved ones included. Defaults to all editable playlists.")
                                putJsonObject("items") { put("type", "string") }
                            }
                            includeSavedProperty()
                        },
                    effect = ApiEffect.READS,
                    handler = ::exportLibrary,
                ),
                ApiOperation(
                    name = "compare_playlists",
                    description =
                        "Compare the library with an earlier answer of export_playlists. " +
                            "Lists renamed, changed, reordered and missing playlists. " +
                            "added_video_ids and removed_video_ids name a song once for each copy. " +
                            "Playlists in unread_playlist_ids could not be compared.",
                    inputSchema =
                        objectSchema(required = listOf("playlists")) {
                            objectProperty("playlists") {
                                put("type", "array")
                                put("description", "The playlists array of export_playlists.")
                                putJsonObject("items") { put("type", "object") }
                            }
                        },
                    effect = ApiEffect.READS,
                    handler = ::compareLibrary,
                ),
                ApiOperation(
                    name = "analyze_listening",
                    description =
                        "Summarize what the user likes and plays: totals, top artists, liked songs by period (newest first), " +
                            "most played songs, and songs that are in many of the user's playlists. " +
                            "incomplete_playlists counts playlists whose songs are not all stored on this device.",
                    inputSchema = objectSchema {},
                    effect = ApiEffect.READS,
                    handler = { analyzeListening() },
                ),
                ApiOperation(
                    name = "get_guide",
                    description =
                        "Get instructions for a larger task. clean-up-library: reorganize several playlists with the user. " +
                            "listener-profile: describe the user's music taste. Not needed for one clear change.",
                    inputSchema =
                        objectSchema(required = listOf("name")) {
                            objectProperty("name") {
                                put("type", "string")
                                putJsonArray("enum") { GUIDES.forEach { add(JsonPrimitive(it)) } }
                            }
                        },
                    effect = ApiEffect.READS,
                    handler = ::getGuide,
                ),
                ApiOperation(
                    name = "create_playlist",
                    description =
                        "Create a library playlist. Songs without a video ID are matched on YouTube Music using the supplied metadata. " +
                            "Pass tracks, text in any format the playlist importer reads " +
                            "(one \"Artist - Title\" per line, CSV, M3U or JSON), or both. " +
                            "Check unmatched_tracks and failed_tracks. If a playlist was saved, retry with add_to_playlist using its ID and retry_tracks.",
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
                    effect = ApiEffect.ADDS,
                    handler = ::createPlaylist,
                ),
                ApiOperation(
                    name = "add_to_playlist",
                    description =
                        "Add songs to an editable library playlist. Accepts the same tracks and text as create_playlist. " +
                            "Copies that are already there count, so list a song twice to have it twice.",
                    inputSchema =
                        objectSchema(required = listOf("playlist_id")) {
                            stringProperty("playlist_id", "Playlist ID from list_playlists or create_playlist.")
                            tracksProperty()
                            stringProperty("text", "Playlist text, for example one \"Artist - Title\" per line.")
                        },
                    effect = ApiEffect.ADDS,
                    handler = ::addToPlaylist,
                ),
                ApiOperation(
                    name = "remove_from_playlist",
                    description =
                        "Remove songs from an editable library playlist, on YouTube Music too when it is synced. " +
                            "Removes every copy of each song.",
                    inputSchema =
                        objectSchema(required = listOf("playlist_id", "video_ids")) {
                            stringProperty("playlist_id", "Playlist ID from list_playlists or create_playlist.")
                            objectProperty("video_ids") {
                                put("type", "array")
                                put("description", "Video IDs from get_playlist, at most $MAX_REMOVED_SONGS.")
                                putJsonObject("items") { put("type", "string") }
                                put("minItems", 1)
                                put("maxItems", MAX_REMOVED_SONGS)
                            }
                        },
                    effect = ApiEffect.DELETES,
                    handler = ::removeFromPlaylist,
                ),
                ApiOperation(
                    name = "rename_playlist",
                    description = "Rename an editable library playlist, on YouTube Music too when it is synced.",
                    inputSchema =
                        objectSchema(required = listOf("playlist_id", "name")) {
                            stringProperty("playlist_id", "Playlist ID from list_playlists or create_playlist.")
                            stringProperty("name", "New playlist name.")
                        },
                    handler = ::renamePlaylist,
                ),
                ApiOperation(
                    name = "rename_playlists",
                    description =
                        "Rename up to $MAX_RENAMES playlists in one call. " +
                            "Use dry_run first to find unknown IDs and names that two playlists would share.",
                    inputSchema =
                        objectSchema(required = listOf("renames")) {
                            objectProperty("renames") {
                                put("type", "array")
                                put("description", "New names by playlist ID.")
                                put("minItems", 1)
                                put("maxItems", MAX_RENAMES)
                                putJsonObject("items") {
                                    put("type", "object")
                                    putJsonObject("properties") {
                                        putJsonObject("playlist_id") { put("type", "string") }
                                        putJsonObject("name") { put("type", "string") }
                                    }
                                    putJsonArray("required") {
                                        add(JsonPrimitive("playlist_id"))
                                        add(JsonPrimitive("name"))
                                    }
                                }
                            }
                            booleanProperty("dry_run", "Check the renames without applying them. Defaults to false.")
                        },
                    handler = ::renamePlaylists,
                ),
                ApiOperation(
                    name = "delete_playlist",
                    description =
                        "Permanently delete an editable library playlist, on YouTube Music too when it is synced. " +
                            "This cannot be undone.",
                    inputSchema =
                        objectSchema(required = listOf("playlist_id")) {
                            stringProperty("playlist_id", "Playlist ID from list_playlists or create_playlist.")
                        },
                    effect = ApiEffect.DELETES,
                    handler = ::deletePlaylist,
                ),
                ApiOperation(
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
                ApiOperation(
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
                ApiOperation(
                    name = "now_playing",
                    description = "Get the current song, playback state and queue length.",
                    inputSchema = objectSchema {},
                    effect = ApiEffect.READS,
                    handler = { nowPlaying() },
                ),
            ),
        )

    private suspend fun searchSongs(arguments: JsonObject): JsonElement {
        val query = arguments.requireString("query")
        val limit = (arguments.int("limit") ?: DEFAULT_SEARCH_RESULTS).coerceIn(1, MAX_SEARCH_RESULTS)
        val page = repository.searchFiltered(query, SearchFilter.SONG)
        val songs = page.items.filterIsInstance<SongItem>().take(limit)
        if (songs.isEmpty() && page.onlineSearchFailed) throw ApiException("YouTube Music search failed.")
        return buildJsonArray { songs.forEach { add(it.toJson()) } }
    }

    private fun isVisible(playlist: PlaylistEntity): Boolean {
        if (playlist.isLocal) return true
        if (playlist.bookmarkedAt == null) return false
        // Stored remote bookmarks have no owner. Wait for this account's refresh or an explicit bookmark.
        LibraryBookmarkMutations.choice(playlistLibraryKey(playlist.browseId ?: playlist.id))?.let { return it }
        return Settings.shared.lastLibraryRefreshAccount == currentLibraryAccountKey() ||
            (!repository.canManagePlaylists() && Settings.shared.innerTubeCookie.isBlank())
    }

    private suspend fun listPlaylists(): JsonElement {
        val playlists = database.dao().libraryPlaylistsWithCounts()
        return buildJsonArray {
            playlists.forEach { row ->
                if (isVisible(row.playlist)) add(row.playlist.toJson(row.songCount))
            }
        }
    }

    private suspend fun libraryPlaylists(includeSaved: Boolean): List<PlaylistEntity> =
        database
            .dao()
            .libraryPlaylistsWithCounts()
            .map { it.playlist }
            .filter { isVisible(it) && (includeSaved || it.isEditable) }

    private suspend fun storedContents(playlist: PlaylistEntity): PlaylistContents {
        val songs = storedSongs(playlist)
        // YouTube Music does not always give the size of a playlist that was never opened.
        val songCount = if (playlist.isStoredOnlyHere) songs.size else playlist.remoteSongCount?.let { maxOf(it, songs.size) }
        return PlaylistContents(playlist, songs, songCount)
    }

    /** Newest like first. The displayed order can be the user's own. */
    private fun likedSongsByRecency(): List<SongItem> {
        val positions =
            SongLikeState.likedSongRecency.value
                .withIndex()
                .associate { (position, id) -> id to position }
        return SongLikeState.likedSongs.value.sortedBy { positions[it.id] ?: Int.MAX_VALUE }
    }

    private suspend fun analyzeLibrary(arguments: JsonObject): JsonElement {
        val sampleSize = (arguments.int("sample_size") ?: DEFAULT_SAMPLE_SIZE).coerceIn(0, MAX_SAMPLE_SIZE)
        val contents = libraryPlaylists(arguments.flag("include_saved")).map { storedContents(it) }
        return analyzePlaylists(contents, likedSongsByRecency().map { it.id }, sampleSize)
    }

    private suspend fun analyzeListening(): JsonElement {
        // The database ranks by listening time and the report by full plays, so any played song can belong at the top.
        val played = database.dao().mostPlayedSongs(fromTimeStamp = 0, limit = Int.MAX_VALUE).first()
        return analyzeListening(
            liked = likedSongsByRecency(),
            played = played.map { PlayedSong(it.toSongItem(), it.song.totalPlayTime) },
            playlists = libraryPlaylists(includeSaved = false).map { storedContents(it) },
        )
    }

    private suspend fun getGuide(arguments: JsonObject): JsonElement {
        val name = arguments.requireString("name")
        if (name !in GUIDES) throw ApiException("Unknown guide: $name")
        return buildJsonObject { put("guide", Res.readBytes("files/skills/$name/SKILL.md").decodeToString()) }
    }

    private suspend fun exportLibrary(arguments: JsonObject): JsonElement {
        val isSelection = "playlist_ids" in arguments
        val playlists =
            if (isSelection) {
                val ids = arguments["playlist_ids"] as? JsonArray ?: throw ApiException("Expected a playlist_ids array.")
                ids
                    .map { (it as? JsonPrimitive)?.contentOrNull ?: throw ApiException("Expected playlist IDs in playlist_ids.") }
                    .distinct()
                    .map { requirePlaylist(it) }
            } else {
                libraryPlaylists(arguments.flag("include_saved"))
            }
        // A client checks a few playlists this way before it deletes one, and the stored copy can be older than YouTube Music.
        val (contents, unreadIds) = readCompletely(playlists, useStoredCopy = !isSelection)
        return exportPlaylists(contents, unreadIds)
    }

    private suspend fun compareLibrary(arguments: JsonObject): JsonElement {
        val exported = arguments["playlists"] as? JsonArray ?: throw ApiException("Expected the playlists array of export_playlists.")
        val ids = exported.mapNotNullTo(mutableSetOf()) { (it as? JsonObject)?.string("playlist_id") }
        val (contents, unreadIds) = readCompletely(libraryPlaylists(includeSaved = true).filter { it.id in ids })
        return comparePlaylists(exported, contents, unreadIds)
    }

    /** Reads every song, and returns the IDs of the playlists that could not be read, so one of them does not stop the rest. */
    private suspend fun readCompletely(
        playlists: List<PlaylistEntity>,
        useStoredCopy: Boolean = true,
    ): Pair<List<PlaylistContents>, List<String>> {
        val session = repository.playbackTrackingSession()
        val unreadIds = mutableListOf<String>()
        val contents =
            playlists.mapNotNull { playlist ->
                val songs =
                    try {
                        playlistSongs(playlist, requireComplete = true, useStoredCopy = useStoredCopy)
                    } catch (_: CancellationException) {
                        currentCoroutineContext().ensureActive()
                        null
                    } catch (error: Exception) {
                        Logger.e(LOG_TAG, "Reading a playlist completely failed", error)
                        null
                    }
                if (!repository.isPlaybackTrackingSessionCurrent(session)) {
                    throw ApiException("The account changed during loading. Try again.")
                }
                if (songs == null) unreadIds += playlist.id
                songs?.let { PlaylistContents(playlist, it) }
            }
        return contents to unreadIds
    }

    private suspend fun getPlaylist(arguments: JsonObject): JsonElement {
        val playlist = requirePlaylist(arguments.requireString("playlist_id"))
        val songs = playlistSongs(playlist)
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
        val playlist = requireEditablePlaylist(arguments)
        return importTracks(playlist.name, arguments.tracks(), PlaylistImportManager.Destination.EXISTING(playlist))
    }

    private suspend fun removeFromPlaylist(arguments: JsonObject): JsonElement {
        val session = repository.playbackTrackingSession()
        val playlist = requireEditablePlaylist(arguments)
        requireYouTubeMusicIfSynced(playlist)
        val videoIds = arguments.videoIds().distinct()
        if (videoIds.isEmpty()) throw ApiException("Pass video_ids.")
        if (videoIds.size > MAX_REMOVED_SONGS) throw ApiException("Too many video_ids; the limit is $MAX_REMOVED_SONGS.")

        val removed = mutableListOf<String>()
        val missing = mutableListOf<String>()
        val failed = mutableListOf<String>()
        val unconfirmed = mutableListOf<String>()
        var playlistIsGone = false
        for ((index, videoId) in videoIds.withIndex()) {
            if (playlist.isStoredOnlyHere && !isStoredIn(playlist, videoId)) {
                missing += videoId
                continue
            }
            val song = SongItem(id = videoId, title = "", thumbnail = null, artists = emptyList(), album = null)
            val error =
                playlistEdit {
                    removeSongFromStoredPlaylist(
                        database,
                        repository,
                        playlist.id,
                        song,
                        readEveryPage = true,
                        removeUnavailablePlaylist = false,
                        session = session,
                    )
                }.exceptionOrNull()
            when (error) {
                null -> {
                    removed += videoId
                }

                is NoSuchElementException -> {
                    missing += videoId
                }

                is PlaylistNotFoundException -> {
                    playlistIsGone = true
                    failed += videoIds.drop(index)
                    break
                }

                else -> {
                    Logger.e(LOG_TAG, "Removing a song from a playlist failed", error)
                    if (error is ApiException && error.unconfirmed) unconfirmed += videoId else failed += videoId
                }
            }
        }
        val result =
            buildJsonObject {
                putStrings("removed_video_ids", removed)
                putStrings("missing_video_ids", missing)
                putStrings("failed_video_ids", failed)
                putStrings("unconfirmed_video_ids", unconfirmed)
            }
        if (unconfirmed.isNotEmpty()) {
            throw ApiException("Some removals are unconfirmed. $CHECK_FIRST", result)
        }
        if (playlistIsGone) throw ApiException(PLAYLIST_GONE, result)
        if (failed.isNotEmpty()) throw ApiException("Some songs were not removed. Retry failed_video_ids.", result)
        return result
    }

    // Callers take the session before they look up the playlist, so the edit cannot run as another account. A session change
    // cancels the edit but not this request, and YouTube may already have applied the edit.
    private suspend fun playlistEdit(block: suspend () -> Result<Unit>): Result<Unit> =
        try {
            val result = block()
            when (result.exceptionOrNull()) {
                is PlaylistEditUnconfirmedException -> unconfirmedEdit("Something failed")
                is OfflineModeException -> Result.failure(ApiException(OFFLINE_MODE))
                else -> result
            }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            if (e is PlaylistEditNotSentException) {
                Result.failure(ApiException("The YouTube Music session changed before the edit. Nothing was changed."))
            } else {
                unconfirmedEdit("The YouTube Music session changed")
            }
        }

    private fun unconfirmedEdit(cause: String): Result<Unit> =
        Result.failure(ApiException("$cause during the edit. $CHECK_FIRST", unconfirmed = true))

    private suspend fun isStoredIn(
        playlist: PlaylistEntity,
        videoId: String,
    ): Boolean = database.dao().playlistSongMaps(playlist.id, Int.MIN_VALUE).any { it.songId == videoId }

    private suspend fun renamePlaylist(arguments: JsonObject): JsonElement {
        val session = repository.playbackTrackingSession()
        val playlist = requireEditablePlaylist(arguments)
        val name = arguments.requireString("name")
        requireYouTubeMusicIfSynced(playlist)
        rename(playlist, name, session)
            .onFailure { error ->
                if (error is PlaylistNotFoundException) throw ApiException(PLAYLIST_GONE)
            }.getOrThrow()
        return buildJsonObject { put("playlist", playlist.copy(name = name.trim()).toJson(songCount = null)) }
    }

    private suspend fun rename(
        playlist: PlaylistEntity,
        name: String,
        session: YouTubeRepository.PlaybackTrackingSession,
    ): Result<Unit> =
        playlistEdit {
            updateStoredPlaylist(
                database = database,
                repository = repository,
                id = playlist.id,
                currentName = playlist.name,
                currentDescription = playlist.description,
                name = name,
                description = playlist.description.orEmpty(),
                alwaysSendName = true,
                removeUnavailablePlaylist = false,
                session = session,
            )
        }

    private suspend fun renamePlaylists(arguments: JsonObject): JsonElement {
        val session = repository.playbackTrackingSession()
        val renames = arguments["renames"] as? JsonArray ?: throw ApiException("Expected a renames array.")
        if (renames.isEmpty()) throw ApiException("Pass renames.")
        if (renames.size > MAX_RENAMES) throw ApiException("Too many renames; the limit is $MAX_RENAMES.")
        // Every entry is checked before the first rename, so a bad list changes nothing.
        val targets =
            renames.map { element ->
                val entry = element as? JsonObject ?: throw ApiException("Expected a rename object.")
                requireEditablePlaylist(entry).also(::requireYouTubeMusicIfSynced) to entry.requireString("name")
            }
        if (targets.distinctBy { it.first.id }.size < targets.size) throw ApiException("Two renames name the same playlist.")

        val newNames = targets.associate { (playlist, name) -> playlist.id to name }
        val finalNames = libraryPlaylists(includeSaved = true).map { newNames[it.id] ?: it.name }
        val duplicates = newNames.values.distinct().filter { name -> finalNames.count { it == name } > 1 }
        val dryRun = arguments.flag("dry_run")
        val failed = mutableListOf<String>()
        val missing = mutableListOf<String>()
        val unconfirmed = mutableListOf<String>()
        if (!dryRun) {
            targets.forEach { (playlist, name) ->
                rename(playlist, name, session).onFailure { error ->
                    Logger.e(LOG_TAG, "Renaming a playlist failed", error)
                    when {
                        error is ApiException && error.unconfirmed -> unconfirmed += playlist.id
                        error is PlaylistNotFoundException -> missing += playlist.id
                        else -> failed += playlist.id
                    }
                }
            }
        }
        val result =
            buildJsonObject {
                put("dry_run", dryRun)
                put(if (dryRun) "would_rename" else "renamed", targets.size - failed.size - missing.size - unconfirmed.size)
                putStrings("duplicate_names", duplicates)
                putStrings("failed_playlist_ids", failed)
                putStrings("missing_playlist_ids", missing)
                putStrings("unconfirmed_playlist_ids", unconfirmed)
            }
        if (unconfirmed.isNotEmpty()) {
            throw ApiException("Some renames are unconfirmed. $CHECK_FIRST", result)
        }
        if (failed.isNotEmpty()) throw ApiException("Some playlists were not renamed. Retry failed_playlist_ids.", result)
        if (missing.isNotEmpty()) {
            throw ApiException("YouTube Music cannot find some playlists. Refresh the library in Metrolist to update it.", result)
        }
        return result
    }

    private suspend fun deletePlaylist(arguments: JsonObject): JsonElement {
        val session = repository.playbackTrackingSession()
        val playlist = requireEditablePlaylist(arguments)
        requireYouTubeMusicIfSynced(playlist)
        playlistEdit { deleteStoredPlaylist(database, repository, playlist.id, ownedOnly = true, session = session) }
            .onFailure { error ->
                if (error is PlaylistRemovalFailedException) {
                    throw ApiException("Metrolist could not confirm that playlist ${playlist.id} is yours, so it was not deleted.")
                }
                if (error is PlaylistNotFoundException) throw ApiException(PLAYLIST_GONE)
            }.getOrThrow()
        // The Library follows local deletions through the database.
        playlist.browseId?.let { PlaylistChanges.notifyChanged(it) }
        return buildJsonObject { put("deleted_playlist", playlist.toJson(songCount = null)) }
    }

    private suspend fun importTracks(
        name: String,
        tracks: List<PlaylistImportManager.CsvTrack>,
        destination: PlaylistImportManager.Destination,
    ): JsonElement {
        if (tracks.isEmpty()) throw ApiException("No tracks given. Pass tracks or text.")
        if (tracks.size > PlaylistImportManager.MAX_PLAYLIST_TRACKS) {
            throw ApiException("Too many tracks; the limit is ${PlaylistImportManager.MAX_PLAYLIST_TRACKS}.")
        }
        val session = repository.playbackTrackingSession()
        if (destination.isRemote && !repository.canManagePlaylists()) {
            throw ApiException("Sign in to YouTube Music to create or edit a synced playlist.")
        }
        if (destination.isRemote && PlaybackNetworkStateStore.blocked.value) throw ApiException(OFFLINE_MODE)
        val resolution = importManager.resolveImportTracks(tracks, destination, provider = null)
        if (destination != PlaylistImportManager.Destination.NewLocal && !repository.isPlaybackTrackingSessionCurrent(session)) {
            throw ApiException("The account changed during matching. Try again.")
        }
        if (resolution.matches.isEmpty()) {
            val message =
                if (resolution.hasFailures) {
                    importFailure(Res.string.import_api_lookup_failed, resolution.outcomes)
                } else {
                    getString(Res.string.import_api_no_matches)
                }
            throw ApiException(message, buildJsonObject { putImportTracks(resolution.outcomes) })
        }
        if (destination is PlaylistImportManager.Destination.EXISTING) requirePlaylist(destination.playlist.id)
        val result =
            importManager.importResolvedTracks(name, resolution, destination, provider = null).getOrElse { error ->
                if (error is CancellationException) throw error
                val partial = error as? PlaylistImportManager.IncompleteImportException ?: throw error
                // The playlist exists, so the client needs its ID to finish the import instead of creating a second one.
                throw ApiException(
                    importFailure(Res.string.import_api_partial, resolution.outcomes),
                    buildJsonObject {
                        put("playlist", partial.playlist.toJson(songCount = null))
                        put("added_songs", partial.importedSongCount)
                        put("failed_songs", partial.failedSongCount)
                        putImportTracks(resolution.outcomes)
                    },
                )
            }
        return playlistImportResponse(result.playlist, result.importedSongCount, resolution.outcomes)
    }

    // Main orders overlapping lookups without cancelling playback until a request has playable songs.
    private var nextPlayId = 0L
    private var appliedPlayId = 0L
    private var appliedGeneration: Long? = null

    private suspend fun play(arguments: JsonObject): JsonElement {
        val playlistId = arguments.string("playlist_id")
        val videoIds = arguments.videoIds()
        if (playlistId == null && videoIds.isEmpty()) throw ApiException("Pass playlist_id or video_ids.")

        val (requestId, initialGeneration) =
            withContext(Dispatchers.Main) {
                nextPlayId++
                nextPlayId to playback.explicitPlaybackGeneration
            }
        val songs =
            if (playlistId != null) {
                playlistSongs(requirePlaylist(playlistId))
            } else {
                songsForVideoIds(videoIds)
            }
        val playable = BlockedContent.filterPlayableSongs(songs)
        if (playable.isEmpty()) throw ApiException("There are no playable songs.")
        // Without "shuffle" the queue plays in order, even when the player keeps shuffle on across queues.
        val shuffle = arguments.boolean("shuffle") == true
        withContext(Dispatchers.Main) {
            val current = playback.explicitPlaybackGeneration
            // Only an earlier API request may have advanced playback during this lookup.
            if (requestId <= appliedPlayId || (current != initialGeneration && current != appliedGeneration)) {
                throw ApiException("Playback was changed before this request finished, so it was not applied.")
            }
            val generation = playback.reserveExplicitPlaybackGeneration()
            appliedPlayId = requestId
            appliedGeneration = generation
            playback.playQueueAtGeneration(generation, playable, shuffle)
        }
        return buildJsonObject { put("queued_songs", playable.size) }
    }

    private suspend fun playbackControl(arguments: JsonObject): JsonElement {
        val id = arguments.requireString("action")
        val action =
            PlaybackAction.entries.firstOrNull { it.id == id }
                ?: throw ApiException("Unknown action: $id")
        withContext(Dispatchers.Main) {
            when (action) {
                PlaybackAction.PAUSE -> playback.pausePlayback()
                PlaybackAction.RESUME -> playback.resumePlayback()
                PlaybackAction.TOGGLE -> playback.togglePlayPause()
                PlaybackAction.NEXT -> playback.skipToNext()
                PlaybackAction.PREVIOUS -> playback.skipToPrevious()
            }
        }
        return nowPlaying()
    }

    private suspend fun nowPlaying(): JsonElement {
        val state = currentPlaybackState()
        val cast = state.castState.takeIf { it.isConnected }
        val durationMs = cast?.durationMs ?: state.durationMs
        return buildJsonObject {
            state.currentSong?.let { put("song", it.toJson()) }
            put("is_playing", cast?.isPlaying ?: state.isPlaying)
            put("position_seconds", (cast?.positionMs ?: state.positionMs) / 1000)
            if (durationMs > 0) put("duration_seconds", durationMs / 1000)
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
            ?.takeIf(::isVisible)
            ?: throw ApiException("No playlist with ID $id. Use list_playlists to find one.")

    private suspend fun requireEditablePlaylist(arguments: JsonObject): PlaylistEntity {
        val playlist = requirePlaylist(arguments.requireString("playlist_id"))
        if (!playlist.isEditable) throw ApiException("Playlist ${playlist.id} is not editable.")
        return playlist
    }

    private val PlaylistEntity.isStoredOnlyHere: Boolean
        get() = isLocal || browseId == null

    private fun requireYouTubeMusicIfSynced(playlist: PlaylistEntity) {
        if (playlist.isStoredOnlyHere) return
        if (!repository.canManagePlaylists()) throw ApiException("Sign in to YouTube Music to edit a synced playlist.")
        if (PlaybackNetworkStateStore.blocked.value) throw ApiException(OFFLINE_MODE)
    }

    private suspend fun storedSongs(playlist: PlaylistEntity): List<SongItem> =
        database
            .dao()
            .playlistSongs(playlist.id)
            .first()
            .map { it.toSongItem() }

    private suspend fun playlistSongs(
        playlist: PlaylistEntity,
        // Otherwise an offline device returns only the songs it can play, and a playlist that YouTube Music no longer has is removed.
        requireComplete: Boolean = false,
        // Whether a complete stored copy is returned without asking YouTube Music.
        useStoredCopy: Boolean = true,
    ): List<SongItem> {
        val session = repository.playbackTrackingSession()
        val remoteId = playlist.browseId ?: return storedSongs(playlist)
        val rows = database.dao().playlistSongMaps(playlist.id, Int.MIN_VALUE)
        // A song that still waits to be sent is not on YouTube Music yet, and it can be sent while the page is read.
        if (requireComplete && rows.any { it.pendingAccountKey != null }) throw incompleteRead(playlist)
        val stored = storedSongs(playlist)
        if (useStoredCopy && playlist.hasCompleteStoredSongs(stored)) return stored

        val readStarted = TimeSource.Monotonic.markNow()
        val firstPage =
            try {
                repository.getPlaylistPageData(
                    remoteId,
                    applyContentFilters = false,
                    removeUnavailablePlaylistOnNotFound = false,
                )
            } catch (_: PlaylistNotFoundException) {
                throw ApiException(PLAYLIST_GONE)
            }
        val page = repository.completePlaylistPage(firstPage, applyContentFilters = false)
        if (requireComplete) {
            val rowIds = rows.mapTo(mutableSetOf()) { it.id }
            val rowsNow = database.dao().playlistSongMaps(playlist.id, Int.MIN_VALUE)
            val storedCopies = rowsNow.groupingBy { it.songId }.eachCount()
            val pageCopies = page.songs.groupingBy { it.id }.eachCount()
            // A song that was added since the read began can be missing from the page.
            val lacksNewSong =
                rowsNow.any { row ->
                    row.pendingAccountKey != null ||
                        (row.id !in rowIds && storedCopies.getValue(row.songId) > (pageCopies[row.songId] ?: 0))
                }
            // An earlier page can still contain a song that was removed during the read.
            val isOutdated = lacksNewSong || PlaylistEditLog.hasRemovalSince(remoteId, readStarted)
            if (page.isOffline || !page.hasPlaylistHeader || page.hasMore || isOutdated) throw incompleteRead(playlist)
        }
        if (!repository.isPlaybackTrackingSessionCurrent(session) || requirePlaylist(playlist.id).browseId != remoteId) {
            throw ApiException("The playlist or account changed during loading. Try again.")
        }
        return page.songs
    }

    private fun incompleteRead(playlist: PlaylistEntity) = ApiException("Playlist ${playlist.id} could not be read completely.")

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

    private suspend fun JsonObject.tracks(): List<PlaylistImportManager.CsvTrack> {
        val listed =
            this["tracks"]
                ?.let { it as? JsonArray ?: throw ApiException("Expected a tracks array.") }
                ?.map { element ->
                    val track = element as? JsonObject ?: throw ApiException("Expected a track object.")
                    track.toPlaylistTrack()
                }.orEmpty()
        val parsed =
            try {
                string("text")?.let(UniversalPlaylistParser::parseImportable).orEmpty()
            } catch (_: ImportException) {
                throw ApiException("The playlist text is invalid or unsupported.")
            }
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
        const val OFFLINE_MODE = "Offline mode is on in Metrolist. Nothing was changed."
        const val PLAYLIST_GONE = "YouTube Music cannot find this playlist. Refresh the library in Metrolist to update it."
        const val CHECK_FIRST =
            "YouTube Music may have applied the change. " +
                "Check it in YouTube Music before trying again, because Metrolist can still show the old state."
        const val MAX_REMOVED_SONGS = 25
        const val MAX_RENAMES = 25
        const val DEFAULT_SAMPLE_SIZE = 3
        const val MAX_SAMPLE_SIZE = 20
        val GUIDES = listOf("clean-up-library", "listener-profile")
        const val STATE_REFRESH_MS = 300L
    }
}

internal suspend fun JsonObject.toPlaylistTrack(): PlaylistImportManager.CsvTrack {
    val reference = string("video_id")
    val videoId = reference?.let(UniversalPlaylistParser::extractVideoId)
    val directReference = reference?.takeIf { videoId == null && UniversalPlaylistParser.looksLikeDirectReference(it) }
    val artist = string("artist").orEmpty()
    val malformedId = reference != null && videoId == null && directReference == null
    val searchAllowed =
        if ("search_allowed" in this) {
            boolean("search_allowed") ?: throw ApiException(getString(Res.string.import_api_invalid_search))
        } else {
            true
        }
    val title = string("title").orEmpty()
    if (title.isBlank() && videoId == null && directReference == null && searchAllowed) {
        throw ApiException(getString(Res.string.import_api_missing_track))
    }
    val duration =
        when (this["duration_seconds"]) {
            null, JsonNull -> null
            else -> int("duration_seconds")?.takeIf { it >= -1 } ?: throw ApiException(getString(Res.string.import_api_invalid_duration))
        }
    return PlaylistImportManager.CsvTrack(
        title = title,
        artist = artist,
        videoId = videoId,
        directReference = directReference,
        album = string("album").orEmpty(),
        durationSeconds = duration?.takeIf { it > 0 }?.toLong(),
        customTitle = string("custom_title"),
        searchAllowed = searchAllowed && (!malformedId || artist.isNotBlank()),
    )
}

/** Clients that retry right away during a search block only run into it again, so name it. */
private suspend fun importFailure(
    message: StringResource,
    outcomes: List<TrackResolution>,
): String =
    if (outcomes.any(TrackResolution::isSearchLimited)) {
        getString(message) + " " + getString(Res.string.import_error_search_limited)
    } else {
        getString(message)
    }

internal suspend fun playlistImportResponse(
    playlist: PlaylistEntity,
    addedSongs: Int,
    outcomes: List<TrackResolution>,
): JsonObject {
    val incomplete = outcomes.any { it is TrackResolution.Failed }
    val details =
        buildJsonObject {
            put("playlist", playlist.toJson(songCount = null))
            put("added_songs", addedSongs)
            putImportTracks(outcomes, includeRetry = outcomes.any { it !is TrackResolution.Matched })
        }
    // Both transports expose ApiException details. Legacy clients still see a failed lookup as an error.
    if (incomplete) throw ApiException(importFailure(Res.string.import_api_partial, outcomes), details)
    return details
}

private fun JsonObjectBuilder.putImportTracks(
    outcomes: List<TrackResolution>,
    includeRetry: Boolean = true,
) {
    putJsonArray("unmatched_tracks") {
        outcomes.forEach { if (it is TrackResolution.Unmatched) add(it.track.toUnmatchedTrack()) }
    }
    putJsonArray("failed_tracks") {
        outcomes.forEach { if (it is TrackResolution.Failed) add(it.track.toUnmatchedTrack()) }
    }
    if (includeRetry) {
        // Keep every occurrence in source order. Replaying a successful row must never rematch its metadata.
        putJsonArray("retry_tracks") {
            for (outcome in outcomes) {
                val track = outcome.track
                add(
                    if (outcome is TrackResolution.Matched) {
                        track
                            .copy(
                                videoId = outcome.song.id,
                            ).toUnmatchedTrack()
                    } else {
                        track.toUnmatchedTrack()
                    },
                )
            }
        }
    }
}

internal fun PlaylistImportManager.CsvTrack.toUnmatchedTrack(): JsonObject =
    buildJsonObject {
        put("title", if (titleIsReference) "" else title)
        put("artist", artist)
        videoId?.let { put("video_id", it) }
        if (album.isNotBlank()) put("album", album)
        durationSeconds?.let { put("duration_seconds", it) }
        customTitle?.takeUnless { it == title && titleIsReference }?.let { put("custom_title", it) }
        if (!searchAllowed || (videoId == null && !canSearchByMetadata)) put("search_allowed", false)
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

private fun JsonObject.requireString(key: String): String = string(key) ?: throw ApiException("Missing required argument: $key")

private fun JsonObject.videoIds(): List<String> =
    (this["video_ids"] as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
        .orEmpty()

private fun JsonObjectBuilder.putStrings(
    key: String,
    values: List<String>,
) {
    putJsonArray(key) { values.forEach { add(JsonPrimitive(it)) } }
}

private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

private fun JsonObject.boolean(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

/** An optional switch that is off by default. Other values are refused, because "dry_run": "yes" must not apply the changes. */
private fun JsonObject.flag(key: String): Boolean =
    if (key in this) boolean(key) ?: throw ApiException("Expected true or false for $key.") else false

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

    fun includeSavedProperty() = booleanProperty("include_saved", "Include playlists saved from other people. Defaults to false.")

    fun tracksProperty() {
        objectProperty("tracks") {
            put("type", "array")
            put("description", "Songs to add. Give a video ID or a title. Artist, album and duration help identify the recording.")
            putJsonObject("items") {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("title") { put("type", "string") }
                    putJsonObject("custom_title") {
                        put("type", "string")
                        put("description", "Display name to keep after matching. Use title for the recording search.")
                    }
                    putJsonObject("search_allowed") {
                        put("type", "boolean")
                        put("description", "Keep false on unsupported references to skip a title search when retrying.")
                    }
                    putJsonObject("artist") { put("type", "string") }
                    putJsonObject("album") { put("type", "string") }
                    putJsonObject("duration_seconds") {
                        putJsonArray("type") {
                            add(JsonPrimitive("integer"))
                            add(JsonPrimitive("null"))
                        }
                        put("minimum", -1)
                        put("description", "Recording length in seconds. Zero, -1 or null means unknown.")
                        put("maximum", Int.MAX_VALUE)
                    }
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
