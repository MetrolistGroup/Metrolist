package com.metrolist.shared.tidalimport

import com.metrolist.shared.network.bodyAsTextLimited
import com.metrolist.shared.network.createHttpClient
import com.metrolist.shared.playlistimport.IMPORT_USER_AGENT
import com.metrolist.shared.playlistimport.ImportErrorKey
import com.metrolist.shared.playlistimport.ImportException
import com.metrolist.shared.playlistimport.ImportedPlaylistData
import com.metrolist.shared.playlistimport.PlaylistImportManager
import com.metrolist.shared.playlistimport.cookieValue
import com.metrolist.shared.playlistimport.importJson
import com.metrolist.shared.playlistimport.tidalTrack
import com.metrolist.shared.playlistimport.trackText
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.isSuccess
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Duration.Companion.milliseconds

private val tidalImageId = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")

private fun String.tidalCoverUrl(): String? {
    if (startsWith("https://", ignoreCase = true)) return this
    if (!matches(tidalImageId)) return null
    return "https://resources.tidal.com/images/${replace('-', '/')}/640x640.jpg"
}

class TidalImportManager internal constructor(
    createClient: () -> HttpClient,
) : AutoCloseable {
    constructor() : this(::createHttpClient)

    private val clientDelegate = lazy(createClient)
    private val httpClient: HttpClient by clientDelegate

    private var sessionId: String? = null
    private var userId: String? = null
    private var closed = false

    val isAuthenticated: Boolean get() = sessionId != null

    fun authenticate(
        sessionId: String,
        userId: String,
    ) {
        require(sessionId.isNotBlank()) { "Tidal login did not return a session ID" }
        check(!closed) { "Tidal import is closed" }
        this.sessionId = sessionId
        this.userId = userId
    }

    suspend fun loadPlaylists(likedSongsName: String = "Liked Songs"): List<LoadedPlaylist> {
        val sid = sessionId ?: error("Sign in to Tidal first")
        val uid = userId ?: error("Sign in to Tidal first")
        val playlists = mutableListOf<LoadedPlaylist>()

        var offset = 0
        val limit = 50
        while (playlists.size < 500) {
            val items = fetchPage("users/$uid/playlists", offset, limit, sid)
            if (items.isEmpty()) break
            for (item in items) {
                val obj = item.jsonObject
                val id = obj["uuid"]?.jsonPrimitive?.content ?: continue
                val title = obj["title"]?.jsonPrimitive?.content ?: continue
                val numberOfTracks = obj["numberOfTracks"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
                val imageUrl = obj.trackText("squareImage")?.tidalCoverUrl() ?: obj.trackText("image")?.tidalCoverUrl()
                playlists +=
                    LoadedPlaylist(
                        id = id,
                        name = title,
                        image = imageUrl,
                        trackCount = numberOfTracks,
                        type = PlaylistType.PLAYLIST,
                    )
            }
            offset += limit
        }

        playlists.add(
            0,
            LoadedPlaylist(
                id = FAVORITES_ID,
                name = likedSongsName,
                image = null,
                trackCount = 0,
                type = PlaylistType.FAVORITES,
            ),
        )

        return playlists
    }

    suspend fun loadPlaylist(
        playlist: LoadedPlaylist,
        likedSongsName: String = "Liked Songs",
        onProgress: (loaded: Int, total: Int?) -> Unit = { _, _ -> },
    ): ImportedPlaylistData {
        val sid = sessionId ?: error("Sign in to Tidal first")
        val uid = userId ?: error("Sign in to Tidal first")
        val favorites = playlist.type == PlaylistType.FAVORITES
        val path = if (favorites) "users/$uid/favorites/tracks" else "playlists/${playlist.id}/tracks"
        val playlistName = if (favorites) likedSongsName else playlist.name
        val tracks = mutableListOf<PlaylistImportManager.CsvTrack>()
        var offset = 0
        val limit = 50

        while (true) {
            val items = fetchPage(path, offset, limit, sid)
            if (items.isEmpty()) break
            if (tracks.size == PlaylistImportManager.MAX_PLAYLIST_TRACKS) throw ImportException(ImportErrorKey.TooManyTracks)
            for (item in items) {
                val track = item.jsonObject.tidalTrack() ?: continue
                if (tracks.size == PlaylistImportManager.MAX_PLAYLIST_TRACKS) throw ImportException(ImportErrorKey.TooManyTracks)
                tracks += track
            }
            onProgress(tracks.size, null)
            offset += limit
        }

        if (tracks.isEmpty()) throw ImportException(ImportErrorKey.NoTracksToImport)
        return ImportedPlaylistData(title = playlistName, tracks = tracks, source = "Tidal", coverUrl = playlist.image)
    }

    private suspend fun fetchPage(
        path: String,
        offset: Int,
        limit: Int,
        sessionId: String,
    ): JsonArray {
        val response =
            withTimeout(15_000.milliseconds) {
                httpClient.get("https://api.tidal.com/v1/$path?offset=$offset&limit=$limit") {
                    header("User-Agent", IMPORT_USER_AGENT)
                    header("x-tidal-session-id", sessionId)
                }
            }
        val body = response.bodyAsTextLimited(MAX_JSON_RESPONSE_BYTES) ?: throw ImportException(ImportErrorKey.Generic)
        if (!response.status.isSuccess()) throw ImportException(ImportErrorKey.Generic)

        val root = importJson.parseToJsonElement(body).jsonObject
        if (root.containsKey("errorCode")) throw ImportException(ImportErrorKey.Generic)
        return root["items"]?.jsonArray ?: throw ImportException(ImportErrorKey.Generic)
    }

    override fun close() {
        closed = true
        sessionId = null
        userId = null
        if (clientDelegate.isInitialized()) httpClient.close()
    }

    enum class PlaylistType { PLAYLIST, FAVORITES }

    data class LoadedPlaylist(
        val id: String,
        val name: String,
        val image: String?,
        val trackCount: Int,
        val type: PlaylistType,
    )

    companion object {
        private const val MAX_JSON_RESPONSE_BYTES = 4 * 1024 * 1024
        private const val FAVORITES_ID = "favorites"

        fun extractSessionCredentials(cookieHeader: String?): Pair<String, String>? {
            val sid = cookieValue(cookieHeader, "sid") ?: return null
            val uid = cookieValue(cookieHeader, "userId") ?: return null
            return sid to uid
        }
    }
}
