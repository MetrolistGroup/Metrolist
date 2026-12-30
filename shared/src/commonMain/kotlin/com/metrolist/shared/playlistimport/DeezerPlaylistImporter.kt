package com.metrolist.shared.playlistimport

import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.album
import com.metrolist.shared.generated.resources.playlist
import com.metrolist.shared.network.bodyAsTextLimited
import com.metrolist.shared.network.createHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.Url
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.jetbrains.compose.resources.getString

internal fun JsonObject.deezerPlaylistCover(): String? =
    trackText("picture_xl") ?: trackText("picture_big") ?: trackText("picture_medium") ?: trackText("picture")

object DeezerPlaylistImporter {
    private const val MAX_JSON_RESPONSE_BYTES = 8 * 1024 * 1024

    private val defaultHttpClient: HttpClient by lazy { createHttpClient() }
    internal var clientProvider: () -> HttpClient = { defaultHttpClient }
    private val httpClient: HttpClient get() = clientProvider()

    fun canHandle(url: String): Boolean {
        val lower = url.lowercase().trim()
        return lower.contains("deezer.com") || lower.contains("deezer.page.link")
    }

    suspend fun loadPlaylist(
        urlOrId: String,
        fallbackTitles: PlaylistImportFallbackTitles? = null,
        onProgress: (loaded: Int, total: Int?) -> Unit = { _, _ -> },
    ): Result<ImportedPlaylistData> {
        return try {
            val (type, id) =
                parseUrl(urlOrId)
                    ?: return Result.failure(IllegalArgumentException("Invalid Deezer URL or identifier"))

            when (type) {
                Type.PLAYLIST -> loadPlaylistTracks(id, fallbackTitles, onProgress)
                Type.ALBUM -> loadAlbumTracks(id, fallbackTitles, onProgress)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private enum class Type { PLAYLIST, ALBUM }

    private suspend fun parseUrl(input: String): Pair<Type, String>? {
        var trimmed = input.trim()

        if (trimmed.contains("deezer.page.link")) {
            val url = runCatching { Url(trimmed) }.getOrNull() ?: return null
            if (url.protocol.name != "https" || url.host != "deezer.page.link" || url.user?.isNotEmpty() == true) return null
            val response =
                httpClient.get(trimmed) {
                    header("User-Agent", IMPORT_USER_AGENT)
                }
            val redirected = response.call.request.url
            if (redirected.protocol.name != "https" ||
                (redirected.host != "deezer.com" && !redirected.host.endsWith(".deezer.com"))
            ) {
                return null
            }
            trimmed = redirected.toString()
        }

        val playlistRegex = Regex("""deezer\.com(?:/[a-z]{2})?/playlist/(\d+)""", RegexOption.IGNORE_CASE)
        playlistRegex.find(trimmed)?.let {
            return Type.PLAYLIST to it.groupValues[1]
        }

        val albumRegex = Regex("""deezer\.com(?:/[a-z]{2})?/album/(\d+)""", RegexOption.IGNORE_CASE)
        albumRegex.find(trimmed)?.let {
            return Type.ALBUM to it.groupValues[1]
        }

        if (trimmed.matches(Regex("""^\d+$"""))) {
            return Type.PLAYLIST to trimmed
        }

        return null
    }

    private suspend fun loadPlaylistTracks(
        playlistId: String,
        fallbackTitles: PlaylistImportFallbackTitles?,
        onProgress: (loaded: Int, total: Int?) -> Unit,
    ): Result<ImportedPlaylistData> {
        val url = "https://api.deezer.com/playlist/$playlistId"
        val response =
            importRequest {
                httpClient.get(url) {
                    header("User-Agent", IMPORT_USER_AGENT)
                }
            }
        val body = response.bodyAsTextLimited(MAX_JSON_RESPONSE_BYTES)
        if (!response.status.isSuccess() || body.isNullOrBlank()) {
            return Result.failure(IllegalStateException("Deezer playlist not found (HTTP ${response.status.value})"))
        }

        val root = importJson.parseToJsonElement(body).jsonObject
        if (root.containsKey("error")) {
            val errMsg =
                root["error"]
                    ?.jsonObject
                    ?.get("message")
                    ?.jsonPrimitive
                    ?.content ?: "Deezer API error"
            return Result.failure(IllegalStateException(errMsg))
        }

        val title = root["title"]?.jsonPrimitive?.content ?: fallbackTitles?.playlist ?: getString(Res.string.playlist)
        val coverUrl = root.deezerPlaylistCover()
        val totalExpected = root["nb_tracks"]?.jsonPrimitive?.content?.toIntOrNull()

        val tracks = mutableListOf<PlaylistImportManager.CsvTrack>()
        val initialTracks = root["tracks"]?.jsonObject?.get("data")?.jsonArray
        initialTracks?.mapNotNullTo(tracks) { it.jsonObject.deezerTrack() }

        onProgress(tracks.size, totalExpected ?: tracks.size)

        var nextUrl =
            root["tracks"]
                ?.jsonObject
                ?.get("next")
                ?.jsonPrimitive
                ?.content
        while (nextUrl != null && tracks.size < PlaylistImportManager.MAX_PLAYLIST_TRACKS) {
            val pageRoot = fetchPage(deezerApiUrl(nextUrl))
            pageRoot.pageData().mapNotNullTo(tracks) { it.jsonObject.deezerTrack() }

            onProgress(tracks.size, totalExpected ?: tracks.size)
            nextUrl = pageRoot["next"]?.jsonPrimitive?.content
        }

        if (tracks.isEmpty()) {
            return Result.failure(ImportException(ImportErrorKey.NoTracksToImport))
        }

        return Result.success(
            ImportedPlaylistData(
                title = title,
                tracks = tracks,
                source = "Deezer",
                coverUrl = coverUrl,
            ),
        )
    }

    private suspend fun loadAlbumTracks(
        albumId: String,
        fallbackTitles: PlaylistImportFallbackTitles?,
        onProgress: (loaded: Int, total: Int?) -> Unit,
    ): Result<ImportedPlaylistData> {
        val url = "https://api.deezer.com/album/$albumId"
        val response =
            importRequest {
                httpClient.get(url) {
                    header("User-Agent", IMPORT_USER_AGENT)
                }
            }
        val body = response.bodyAsTextLimited(MAX_JSON_RESPONSE_BYTES)
        if (!response.status.isSuccess() || body.isNullOrBlank()) {
            return Result.failure(IllegalStateException("Deezer album not found (HTTP ${response.status.value})"))
        }

        val root = importJson.parseToJsonElement(body).jsonObject
        if (root.containsKey("error")) {
            val errMsg =
                root["error"]
                    ?.jsonObject
                    ?.get("message")
                    ?.jsonPrimitive
                    ?.content ?: "Deezer API error"
            return Result.failure(IllegalStateException(errMsg))
        }

        val albumName = root.trackText("title")
        val title = albumName ?: fallbackTitles?.album ?: getString(Res.string.album)
        val albumArtist = (root["artist"] as? JsonObject)?.trackText("name")

        // Album details embed only a preview, without a continuation even when more tracks exist.
        val tracks = mutableListOf<PlaylistImportManager.CsvTrack>()
        var totalExpected = root["nb_tracks"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        var nextUrl: String? = "https://api.deezer.com/album/$albumId/tracks"
        val visited = mutableSetOf<String>()
        while (nextUrl != null) {
            val pageUrl = deezerApiUrl(nextUrl)
            if (!visited.add(pageUrl)) throw ImportException(ImportErrorKey.IncompleteSource)
            val pageRoot = fetchPage(pageUrl)
            val pageData = pageRoot.pageData()
            totalExpected = pageRoot["total"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: totalExpected
            val previousSize = tracks.size
            for (item in pageData) {
                tracks += item.jsonObject.deezerTrack(albumName, albumArtist) ?: continue
                if (tracks.size > PlaylistImportManager.MAX_PLAYLIST_TRACKS) throw ImportException(ImportErrorKey.TooManyTracks)
            }
            onProgress(tracks.size, totalExpected)
            nextUrl = pageRoot["next"]?.jsonPrimitive?.contentOrNull
            if (nextUrl != null && tracks.size == previousSize) throw ImportException(ImportErrorKey.IncompleteSource)
        }
        if (totalExpected != null && tracks.size < totalExpected) throw ImportException(ImportErrorKey.IncompleteSource)

        if (tracks.isEmpty()) {
            return Result.failure(IllegalStateException("No tracks found in this Deezer album"))
        }

        return Result.success(
            ImportedPlaylistData(
                title = title,
                tracks = tracks,
                source = "Deezer",
                coverUrl =
                    root.trackText("cover_xl") ?: root.trackText("cover_big") ?: root.trackText("cover_medium") ?: root.trackText("cover"),
            ),
        )
    }

    private suspend fun fetchPage(url: String): JsonObject {
        val response =
            importRequest {
                httpClient.get(url) {
                    header("User-Agent", IMPORT_USER_AGENT)
                }
            }
        if (!response.status.isSuccess()) throw ImportException(ImportErrorKey.IncompleteSource)
        val body =
            response.bodyAsTextLimited(MAX_JSON_RESPONSE_BYTES)
                ?: throw ImportException(ImportErrorKey.IncompleteSource)
        val root = importJson.parseToJsonElement(body).jsonObject
        if (root.containsKey("error")) throw ImportException(ImportErrorKey.IncompleteSource)
        return root
    }

    private fun JsonObject.pageData(): JsonArray = this["data"] as? JsonArray ?: throw ImportException(ImportErrorKey.IncompleteSource)
}

/** Reads a Deezer track object, or null when it has no title. */
internal fun JsonObject.deezerTrack(
    albumName: String? = null,
    albumArtist: String? = null,
): PlaylistImportManager.CsvTrack? {
    return PlaylistImportManager.CsvTrack(
        title = trackText("title") ?: return null,
        artist = deezerArtistCredits(albumArtist),
        videoId = null,
        album = (this["album"] as? JsonObject)?.trackText("title") ?: albumName.orEmpty(),
        durationSeconds = (this["duration"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 },
        isExplicit = (this["explicit_lyrics"] as? JsonPrimitive)?.booleanOrNull,
    )
}

private fun JsonObject.deezerArtistCredits(albumArtist: String?): String {
    val artist = (this["artist"] as? JsonObject)?.trackText("name")
    val contributors = this["contributors"] as? JsonArray ?: return artist ?: albumArtist.orEmpty()
    val main = mutableListOf<String>()
    val guests = mutableListOf<String>()
    for (item in contributors) {
        val contributor = item as? JsonObject ?: continue
        val name = contributor.trackText("name") ?: continue
        when (contributor.trackText("role")?.lowercase()) {
            "main" -> main += name
            "featured", "featuring", "artist", "performer", null -> guests += name
        }
    }
    val primary = artist ?: main.firstOrNull() ?: albumArtist
    return (listOfNotNull(primary) + main + guests).distinctBy { it.lowercase() }.joinToString()
}

internal fun deezerApiUrl(value: String): String {
    val url = Url(if (value.startsWith('/')) "https://api.deezer.com$value" else value)
    require(url.protocol.name == "https" && url.host == "api.deezer.com" && url.user?.isNotEmpty() != true)
    return url.toString()
}
