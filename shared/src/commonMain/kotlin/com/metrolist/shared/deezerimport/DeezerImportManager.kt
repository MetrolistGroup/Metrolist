package com.metrolist.shared.deezerimport

import com.metrolist.shared.network.bodyAsTextLimited
import com.metrolist.shared.network.createHttpClient
import com.metrolist.shared.playlistimport.IMPORT_USER_AGENT
import com.metrolist.shared.playlistimport.ImportErrorKey
import com.metrolist.shared.playlistimport.ImportException
import com.metrolist.shared.playlistimport.ImportedPlaylistData
import com.metrolist.shared.playlistimport.PlaylistImportManager
import com.metrolist.shared.playlistimport.cookieValue
import com.metrolist.shared.playlistimport.deezerApiUrl
import com.metrolist.shared.playlistimport.deezerTrack
import com.metrolist.shared.playlistimport.importJson
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.http.isSuccess
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Duration.Companion.milliseconds

class DeezerImportManager internal constructor(
    createClient: () -> HttpClient,
) : AutoCloseable {
    constructor() : this(::createHttpClient)

    private val clientDelegate = lazy(createClient)
    private val httpClient: HttpClient by clientDelegate

    private var accessToken: String? = null
    private var closed = false

    val isAuthenticated: Boolean get() = accessToken != null

    fun authenticate(arl: String) {
        require(arl.isNotBlank()) { "Deezer login did not return a session token" }
        check(!closed) { "Deezer import is closed" }
        accessToken = arl
    }

    suspend fun loadPlaylists(likedSongsName: String = "Liked Songs"): List<LoadedPlaylist> {
        val token = accessToken ?: error("Sign in to Deezer first")
        val playlists = mutableListOf<LoadedPlaylist>()

        var nextUrl: String? = "https://api.deezer.com/user/me/playlists"
        while (nextUrl != null && playlists.size < 500) {
            val root = fetchPage(nextUrl, token)
            val dataArray = root["data"]?.jsonArray ?: throw ImportException(ImportErrorKey.Generic)
            for (item in dataArray) {
                val obj = item.jsonObject
                val id = obj["id"]?.jsonPrimitive?.content ?: continue
                val title = obj["title"]?.jsonPrimitive?.content ?: continue
                val trackCount = obj["nb_tracks"]?.jsonPrimitive?.content?.toIntOrNull() ?: 0
                val picture =
                    obj["picture_medium"]?.jsonPrimitive?.content
                        ?: obj["picture"]?.jsonPrimitive?.content
                playlists +=
                    LoadedPlaylist(
                        id = id,
                        name = title,
                        image = picture,
                        trackCount = trackCount,
                    )
            }
            nextUrl = root["next"]?.jsonPrimitive?.contentOrNull
        }

        playlists.add(
            0,
            LoadedPlaylist(
                id = LIKED_SONGS_ID,
                name = likedSongsName,
                image = null,
                trackCount = 0,
            ),
        )

        return playlists
    }

    suspend fun loadPlaylist(
        playlist: LoadedPlaylist,
        likedSongsName: String = "Liked Songs",
        onProgress: (loaded: Int, total: Int?) -> Unit = { _, _ -> },
    ): ImportedPlaylistData {
        val token = accessToken ?: error("Sign in to Deezer first")
        return if (playlist.id == LIKED_SONGS_ID) {
            loadTracks("https://api.deezer.com/user/me/tracks", likedSongsName, token, onProgress)
        } else {
            loadTracks("https://api.deezer.com/playlist/${playlist.id}/tracks", playlist.name, token, onProgress)
        }
    }

    private suspend fun loadTracks(
        firstPageUrl: String,
        title: String,
        token: String,
        onProgress: (loaded: Int, total: Int?) -> Unit,
    ): ImportedPlaylistData {
        val tracks = mutableListOf<PlaylistImportManager.CsvTrack>()
        var nextUrl: String? = firstPageUrl

        while (nextUrl != null && tracks.size < PlaylistImportManager.MAX_PLAYLIST_TRACKS) {
            val root = fetchPage(nextUrl, token)
            val dataArray = root["data"]?.jsonArray ?: throw ImportException(ImportErrorKey.Generic)
            dataArray.mapNotNullTo(tracks) { it.jsonObject.deezerTrack() }
            onProgress(tracks.size, null)
            nextUrl = root["next"]?.jsonPrimitive?.contentOrNull
        }

        if (nextUrl != null || tracks.size > PlaylistImportManager.MAX_PLAYLIST_TRACKS) {
            throw ImportException(ImportErrorKey.TooManyTracks)
        }
        if (tracks.isEmpty()) throw ImportException(ImportErrorKey.NoTracksToImport)
        return ImportedPlaylistData(title = title, tracks = tracks, source = "Deezer")
    }

    private suspend fun fetchPage(
        url: String,
        token: String,
    ): JsonObject {
        val requestUrl = deezerApiUrl(url)
        val response =
            withTimeout(15_000.milliseconds) {
                httpClient.get(requestUrl) {
                    header("User-Agent", IMPORT_USER_AGENT)
                    parameter("access_token", token)
                }
            }
        val body = response.bodyAsTextLimited(MAX_JSON_RESPONSE_BYTES) ?: throw ImportException(ImportErrorKey.Generic)
        if (!response.status.isSuccess()) throw ImportException(ImportErrorKey.Generic)

        val root = importJson.parseToJsonElement(body).jsonObject
        if (root.containsKey("error")) throw ImportException(ImportErrorKey.Generic)
        return root
    }

    override fun close() {
        closed = true
        accessToken = null
        if (clientDelegate.isInitialized()) httpClient.close()
    }

    data class LoadedPlaylist(
        val id: String,
        val name: String,
        val image: String?,
        val trackCount: Int,
    )

    companion object {
        private const val MAX_JSON_RESPONSE_BYTES = 8 * 1024 * 1024
        private const val LIKED_SONGS_ID = "liked"

        fun extractArl(cookieHeader: String?): String? = cookieValue(cookieHeader, "arl")
    }
}
