package com.metrolist.shared.playlistimport

import com.metrolist.shared.api.lyrics.parseXml
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.album
import com.metrolist.shared.generated.resources.import_error_album_tracks_unavailable
import com.metrolist.shared.generated.resources.import_error_playlist_tracks_unavailable
import com.metrolist.shared.generated.resources.import_provider_tidal
import com.metrolist.shared.generated.resources.playlist
import com.metrolist.shared.network.bodyAsTextLimited
import com.metrolist.shared.network.createHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import org.jetbrains.compose.resources.getString

object TidalPlaylistImporter {
    private const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024

    // The public embed server caps collections at 50 without exposing the original total.
    private const val EMBED_TRACK_LIMIT = 50

    private val defaultHttpClient: HttpClient by lazy { createHttpClient() }
    internal var clientProvider: () -> HttpClient = { defaultHttpClient }
    private val httpClient: HttpClient get() = clientProvider()

    fun canHandle(url: String): Boolean {
        val lower = url.lowercase().trim()
        return lower.contains("tidal.com")
    }

    suspend fun loadPlaylist(
        urlOrId: String,
        fallbackTitles: PlaylistImportFallbackTitles? = null,
        onProgress: (loaded: Int, total: Int?) -> Unit = { _, _ -> },
    ): Result<ImportedPlaylistData> {
        return try {
            val (type, id) =
                parseUrl(urlOrId)
                    ?: return Result.failure(IllegalArgumentException("Invalid Tidal URL"))

            when (type) {
                Type.PLAYLIST -> loadPlaylistTracks(id, fallbackTitles, onProgress)
                Type.ALBUM -> loadAlbumTracks(id, fallbackTitles, onProgress)
                Type.TRACK -> loadSingleTrack(id, onProgress)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private enum class Type { PLAYLIST, ALBUM, TRACK }

    private fun parseUrl(input: String): Pair<Type, String>? {
        val trimmed = input.trim()

        val playlistRegex = Regex("""tidal\.com(?:/browse)?/playlist/([a-f0-9-]+)""", RegexOption.IGNORE_CASE)
        playlistRegex.find(trimmed)?.let {
            return Type.PLAYLIST to it.groupValues[1]
        }

        val albumRegex = Regex("""tidal\.com(?:/browse)?/album/(\d+)""", RegexOption.IGNORE_CASE)
        albumRegex.find(trimmed)?.let {
            return Type.ALBUM to it.groupValues[1]
        }

        val trackRegex = Regex("""tidal\.com(?:/browse)?/track/(\d+)""", RegexOption.IGNORE_CASE)
        trackRegex.find(trimmed)?.let {
            return Type.TRACK to it.groupValues[1]
        }

        if (trimmed.matches(Regex("""^\d{5,}$"""))) {
            return Type.TRACK to trimmed
        }

        return null
    }

    private suspend fun loadPlaylistTracks(
        playlistId: String,
        fallbackTitles: PlaylistImportFallbackTitles?,
        onProgress: (loaded: Int, total: Int?) -> Unit,
    ): Result<ImportedPlaylistData> {
        val embedUrl = "https://embed.tidal.com/playlists/$playlistId"
        val response =
            importRequest {
                httpClient.get(embedUrl) {
                    header("User-Agent", IMPORT_USER_AGENT)
                }
            }
        val html = response.bodyAsTextLimited(MAX_RESPONSE_BYTES)
        if (!response.status.isSuccess() || html.isNullOrBlank()) {
            return Result.failure(IllegalStateException("Tidal playlist not found (HTTP ${response.status.value})"))
        }

        currentCollection(html, Type.PLAYLIST)?.let { collection ->
            onProgress(collection.tracks.size, collection.tracks.size)
            return Result.success(collection)
        }

        val title =
            metaContent(html, "title")
                ?: Regex("""<title>([^<]+)</title>""", RegexOption.IGNORE_CASE)
                    .find(html)
                    ?.groupValues
                    ?.get(1)
                    ?.trim()
                    ?.replace(" | TIDAL", "")
                    ?.trim()
                ?: fallbackTitles?.playlist ?: getString(Res.string.playlist)
        val coverUrl =
            metaContent(html, "image")

        val tracks = nextDataTracks(html, "playlist")

        onProgress(tracks.size, tracks.size)

        if (tracks.isEmpty()) {
            return Result.failure(
                IllegalStateException(
                    getString(Res.string.import_error_playlist_tracks_unavailable, getString(Res.string.import_provider_tidal)),
                ),
            )
        }

        return Result.success(
            ImportedPlaylistData(
                title = title,
                tracks = tracks,
                source = "Tidal",
                coverUrl = coverUrl,
            ),
        )
    }

    private suspend fun loadAlbumTracks(
        albumId: String,
        fallbackTitles: PlaylistImportFallbackTitles?,
        onProgress: (loaded: Int, total: Int?) -> Unit,
    ): Result<ImportedPlaylistData> {
        val embedUrl = "https://embed.tidal.com/albums/$albumId"
        val response =
            importRequest {
                httpClient.get(embedUrl) {
                    header("User-Agent", IMPORT_USER_AGENT)
                }
            }
        val html = response.bodyAsTextLimited(MAX_RESPONSE_BYTES)
        if (!response.status.isSuccess() || html.isNullOrBlank()) {
            return Result.failure(IllegalStateException("Tidal album not found (HTTP ${response.status.value})"))
        }

        currentCollection(html, Type.ALBUM)?.let { collection ->
            onProgress(collection.tracks.size, collection.tracks.size)
            return Result.success(collection)
        }

        val albumName = metaContent(html, "title")?.trim()?.takeIf(String::isNotEmpty)
        val title = albumName ?: fallbackTitles?.album ?: getString(Res.string.album)

        val tracks = nextDataTracks(html, "album", albumName)

        onProgress(tracks.size, tracks.size)

        if (tracks.isEmpty()) {
            return Result.failure(
                IllegalStateException(
                    getString(Res.string.import_error_album_tracks_unavailable, getString(Res.string.import_provider_tidal)),
                ),
            )
        }

        return Result.success(
            ImportedPlaylistData(
                title = title,
                tracks = tracks,
                source = "Tidal",
                coverUrl = metaContent(html, "image"),
            ),
        )
    }

    private fun metaContent(
        html: String,
        property: String,
    ): String? =
        Regex("""<meta\s+property="og:$property"\s+content="([^"]+)"""", RegexOption.IGNORE_CASE)
            .find(html)
            ?.groupValues
            ?.get(1)

    /** Tracks of the older embed page, which ships its state in a `__NEXT_DATA__` script. */
    private fun nextDataTracks(
        html: String,
        collectionKey: String,
        albumName: String? = null,
    ): List<PlaylistImportManager.CsvTrack> {
        val nextData =
            Regex("""<script id="__NEXT_DATA__"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
                .find(html) ?: return emptyList()
        val pageProps =
            importJson
                .parseToJsonElement(nextData.groupValues[1])
                .jsonObject["props"]
                ?.jsonObject
                ?.get("pageProps")
                ?.jsonObject
        val trackList =
            pageProps
                ?.get(collectionKey)
                ?.jsonObject
                ?.get("tracks")
                ?.jsonArray
                ?: pageProps?.get("tracks")?.jsonArray
                ?: return emptyList()
        return trackList.mapNotNull { it.jsonObject.tidalTrack(albumName) }
    }

    private suspend fun loadSingleTrack(
        trackId: String,
        onProgress: (loaded: Int, total: Int?) -> Unit,
    ): Result<ImportedPlaylistData> {
        val embedUrl = "https://embed.tidal.com/tracks/$trackId"
        val response =
            importRequest {
                httpClient.get(embedUrl) {
                    header("User-Agent", IMPORT_USER_AGENT)
                }
            }
        val html = response.bodyAsTextLimited(MAX_RESPONSE_BYTES)
        if (!response.status.isSuccess() || html.isNullOrBlank()) {
            return Result.failure(IllegalStateException("Tidal track not found (HTTP ${response.status.value})"))
        }

        val metadata = trackMetadata(html, trackId)
        val track =
            if (metadata != null) {
                metadata.tidalTrack() ?: throw ImportException(ImportErrorKey.NoTracksRecognized)
            } else {
                val title =
                    metaContent(html, "title")?.trim()?.takeIf(String::isNotEmpty)
                        ?: throw ImportException(ImportErrorKey.NoTracksRecognized)
                PlaylistImportManager.CsvTrack(title, metaContent(html, "description").orEmpty().trim(), null)
            }
        onProgress(1, 1)

        return Result.success(
            ImportedPlaylistData(
                title = track.title,
                tracks = listOf(track),
                source = "Tidal",
            ),
        )
    }

    private fun trackMetadata(
        html: String,
        trackId: String,
    ): JsonObject? {
        val metadata = embedMetadata(html) ?: return null
        return metadata[trackId] as? JsonObject ?: throw ImportException(ImportErrorKey.NoTracksRecognized)
    }

    private fun currentCollection(
        html: String,
        type: Type,
    ): ImportedPlaylistData? {
        val metadata = embedMetadata(html) ?: return null
        val list =
            Regex("""<media-item-list\b[^>]*>(.*?)</media-item-list\s*>""", RegexOption.DOT_MATCHES_ALL)
                .findAll(html)
                .singleOrNull()
                ?.groupValues
                ?.get(1)
                ?: throw ImportException(ImportErrorKey.NoTracksRecognized)
        val entries = Regex("""<list-item\b([^>]*)>""").findAll(list).toList()
        if (entries.size >= EMBED_TRACK_LIMIT) throw ImportException(ImportErrorKey.IncompleteSource)
        if (entries.isEmpty() || Regex("""</list-item\s*>""").findAll(list).count() != entries.size) {
            throw ImportException(ImportErrorKey.IncompleteSource)
        }
        val ids =
            entries.map { entry ->
                val attributes = parseXml("<entry ${entry.groupValues[1]}/>")
                if (attributes.getAttribute("product-type") != "track") {
                    throw ImportException(ImportErrorKey.UnsupportedPlaylistEntries)
                }
                attributes.getAttribute("product-id").takeIf { id -> id.isNotEmpty() && id.all(Char::isDigit) }
                    ?: throw ImportException(ImportErrorKey.IncompleteSource)
            }
        if (metadata.keys != ids.toSet()) throw ImportException(ImportErrorKey.IncompleteSource)
        val heading =
            Regex("""<h1\b[^>]*>.*?</h1\s*>""", RegexOption.DOT_MATCHES_ALL).findAll(html).singleOrNull()?.value
                ?: throw ImportException(ImportErrorKey.NoTracksRecognized)
        val title =
            parseXml(heading).textContent.trim().takeIf(String::isNotEmpty)
                ?: throw ImportException(ImportErrorKey.NoTracksRecognized)
        val albumName = title.takeIf { type == Type.ALBUM }
        val tracks =
            ids.map { id ->
                (metadata[id] as? JsonObject)?.tidalTrack(albumName) ?: throw ImportException(ImportErrorKey.IncompleteSource)
            }
        return ImportedPlaylistData(title = title, tracks = tracks, source = "Tidal", coverUrl = metaContent(html, "image"))
    }

    private fun embedMetadata(html: String): JsonObject? {
        val assignment = Regex("""window\.tidalMediaSessionMetadata\s*=\s*""").find(html) ?: return null
        val start = assignment.range.last + 1
        if (html.getOrNull(start) != '{') throw ImportException(ImportErrorKey.NoTracksRecognized)
        var depth = 0
        var quoted = false
        var escaped = false
        // Read JSON only, never execute the embed's JavaScript. Braces inside titles are ordinary text.
        for (index in start until html.length) {
            val char = html[index]
            if (quoted) {
                when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> quoted = false
                }
            } else {
                when (char) {
                    '"' -> {
                        quoted = true
                    }

                    '{' -> {
                        depth++
                    }

                    '}' -> {
                        depth--
                        if (depth == 0) {
                            return importJson.parseToJsonElement(html.substring(start, index + 1)).jsonObject
                        }
                    }
                }
            }
        }
        throw ImportException(ImportErrorKey.NoTracksRecognized)
    }
}

internal fun JsonObject.tidalTrack(albumName: String? = null): PlaylistImportManager.CsvTrack? {
    val artists =
        (this["artists"] as? JsonArray)
            .orEmpty()
            .mapNotNull { (it as? JsonObject)?.trackText("name") }
            .joinToString(", ")
    return PlaylistImportManager.CsvTrack(
        title = trackText("title") ?: return null,
        artist = artists.ifEmpty { (this["artist"] as? JsonObject)?.trackText("name") ?: trackText("artist").orEmpty() },
        videoId = null,
        album = (this["album"] as? JsonObject)?.trackText("title") ?: trackText("album") ?: albumName.orEmpty(),
        durationSeconds = (this["duration"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 },
        isExplicit = (this["explicit"] as? JsonPrimitive)?.booleanOrNull,
    )
}
