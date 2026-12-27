package com.metrolist.shared.playlistimport

import com.metrolist.shared.api.lyrics.parseXml
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.album
import com.metrolist.shared.generated.resources.import_error_album_tracks_unavailable
import com.metrolist.shared.generated.resources.import_error_playlist_tracks_unavailable
import com.metrolist.shared.generated.resources.import_provider_amazon
import com.metrolist.shared.generated.resources.playlist
import com.metrolist.shared.network.bodyAsTextLimited
import com.metrolist.shared.network.createHttpClient
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.utils.systemCountryCode
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.http.Url
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.jetbrains.compose.resources.getString
import kotlin.time.Duration

object AmazonMusicPlaylistImporter {
    // An embed takes about 2.5 KB per track.
    private const val MAX_RESPONSE_BYTES = 32 * 1024 * 1024

    /** Each marketplace with the territory whose playlists it links to. */
    private val marketplaceTerritories =
        mapOf(
            "music.amazon.com" to "US",
            "music.amazon.co.uk" to "GB",
            "music.amazon.de" to "DE",
            "music.amazon.fr" to "FR",
            "music.amazon.it" to "IT",
            "music.amazon.es" to "ES",
            "music.amazon.co.jp" to "JP",
            "music.amazon.ca" to "CA",
            "music.amazon.com.au" to "AU",
            "music.amazon.com.br" to "BR",
            "music.amazon.com.mx" to "MX",
            "music.amazon.ie" to "IE",
            "music.amazon.in" to "IN",
            "music.amazon.nl" to "NL",
            "music.amazon.se" to "SE",
            "music.amazon.pl" to "PL",
            "music.amazon.com.tr" to "TR",
            "music.amazon.ae" to "AE",
            "music.amazon.sa" to "SA",
            "music.amazon.sg" to "SG",
            "music.amazon.co.za" to "ZA",
            "music.amazon.com.be" to "BE",
            "music.amazon.com.eg" to "EG",
        )
    val marketplaceHosts: Set<String> get() = marketplaceTerritories.keys

    private val trackItem = Regex("""<li\b[^>]*\bclass="trackItem\b.*?</li>""", RegexOption.DOT_MATCHES_ALL)
    private val trackTotal = Regex("""\baria-setsize="(\d+)"""")
    private val trackTitle = Regex("""class="trackListTitle\b[^>]*>\s*<a\b[^>]*>([^<]*)</a>""")
    private val trackArtist = Regex("""class="trackListArtist\b[^>]*>\s*<a\b[^>]*>([^<]*)</a>""")
    private val contentTitle = Regex("""<a\b[^>]*\bid="contentTitle"[^>]*>([^<]*)</a>""")
    private val coverImage = Regex("""<img\b[^>]*\bsrc="([^"]+)"[^>]*\balt="Cover Art"""")

    private val defaultHttpClient: HttpClient by lazy { createHttpClient() }
    internal var clientProvider: () -> HttpClient = { defaultHttpClient }
    private val httpClient: HttpClient get() = clientProvider()

    internal fun resetClientForTests(client: HttpClient? = null) {
        clientProvider =
            if (client != null) {
                { client }
            } else {
                { defaultHttpClient }
            }
    }

    fun canHandle(url: String): Boolean {
        val lower = url.lowercase().trim()
        return lower.contains("music.amazon.") || lower.matches(Regex("b0[a-z0-9]{8}"))
    }

    suspend fun loadPlaylist(
        urlOrId: String,
        fallbackTitles: PlaylistImportFallbackTitles? = null,
        onProgress: (loaded: Int, total: Int?) -> Unit = { _, _ -> },
    ): Result<ImportedPlaylistData> {
        return try {
            val parsed = parseUrl(urlOrId) ?: return Result.failure(IllegalArgumentException("Invalid Amazon Music URL"))

            loadEmbed(parsed, fallbackTitles, onProgress)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private enum class Type { CURATED_PLAYLIST, USER_PLAYLIST, ALBUM }

    private data class ParsedUrl(
        val type: Type,
        val host: String,
        val id: String,
        val territory: String? = null,
    )

    private fun parseUrl(input: String): ParsedUrl? {
        val trimmed = input.trim()
        if (trimmed.matches(Regex("""B0[A-Z0-9]{8}"""))) {
            return ParsedUrl(Type.ALBUM, "music.amazon.com", trimmed)
        }
        val absolute = if (trimmed.startsWith("music.amazon.", ignoreCase = true)) "https://$trimmed" else trimmed
        val url = runCatching { Url(absolute) }.getOrNull() ?: return null

        val host = url.host.lowercase()
        if (url.protocol.name != "https" || url.port != 443 || host !in marketplaceHosts) return null
        if (!url.user.isNullOrEmpty() || !url.password.isNullOrEmpty() || url.fragment.isNotEmpty()) return null

        val route =
            Regex("""/(user-playlists|userplaylists|playlists|albums)/([A-Z0-9]{10,}|[a-f0-9-]+)/?""", RegexOption.IGNORE_CASE)
                .matchEntire(url.encodedPath) ?: return null
        val routeName = route.groups[1]?.value ?: return null
        val id = route.groups[2]?.value ?: return null
        val type =
            when (routeName.lowercase()) {
                "albums" -> Type.ALBUM
                "playlists" -> Type.CURATED_PLAYLIST
                else -> Type.USER_PLAYLIST
            }
        if (type == Type.ALBUM && !id.matches(Regex("""[A-Z0-9]{10,}""", RegexOption.IGNORE_CASE))) return null

        return ParsedUrl(type, host, id, url.parameters["musicTerritory"])
    }

    /** The regular pages load their tracks with JavaScript. The embeds list every track in HTML and state the total. */
    private suspend fun loadEmbed(
        source: ParsedUrl,
        fallbackTitles: PlaylistImportFallbackTitles?,
        onProgress: (loaded: Int, total: Int?) -> Unit,
    ): Result<ImportedPlaylistData> {
        val html =
            source.territories().firstNotNullOfOrNull { fetchEmbed(source, it) }
                ?: throw IllegalStateException(unavailableMessage(source.type))
        val items = trackItem.findAll(html).map(MatchResult::value).toList()
        val total =
            items
                .firstOrNull()
                ?.let { trackTotal.find(it) }
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull()
        if (total == null) throw IllegalStateException(unavailableMessage(source.type))
        if (total > PlaylistImportManager.MAX_PLAYLIST_TRACKS) throw ImportException(ImportErrorKey.TooManyTracks)
        if (items.size != total) throw ImportException(ImportErrorKey.IncompleteSource)

        val isAlbum = source.type == Type.ALBUM
        val name = contentTitle.textIn(html)
        val tracks =
            items.map { item ->
                val title = trackTitle.textIn(item) ?: throw ImportException(ImportErrorKey.IncompleteSource)
                PlaylistImportManager.CsvTrack(
                    title = title.withoutRating(),
                    artist = trackArtist.textIn(item).orEmpty(),
                    videoId = null,
                    album = name.takeIf { isAlbum }.orEmpty().withoutRating(),
                    isExplicit = title.amazonRating(),
                )
            }
        onProgress(tracks.size, total)
        return Result.success(
            ImportedPlaylistData(
                title =
                    name
                        ?: (if (isAlbum) fallbackTitles?.album else fallbackTitles?.playlist)
                        ?: getString(if (isAlbum) Res.string.album else Res.string.playlist),
                tracks = tracks,
                source = "Amazon Music",
                coverUrl = coverImage.textIn(html),
            ),
        )
    }

    /** Curated playlists exist in some territories only, and a link does not say which. Everything else is global. */
    private fun ParsedUrl.territories(): List<String?> =
        if (type == Type.CURATED_PLAYLIST) {
            val listener = Settings.shared.contentCountry.takeUnless { it == GlobalYouTube.SYSTEM } ?: systemCountryCode()
            listOfNotNull(territory, marketplaceTerritories[host], listener.uppercase().takeIf(String::isNotBlank)).distinct()
        } else {
            listOf(null)
        }

    private suspend fun fetchEmbed(
        source: ParsedUrl,
        territory: String?,
    ): String? {
        val response =
            importRequest {
                httpClient.get("https://${source.host}/embed/${source.id}") {
                    header("User-Agent", IMPORT_USER_AGENT)
                    territory?.let { parameter("musicTerritory", it) }
                }
            }
        if (!response.status.isSuccess()) return null
        return response.bodyAsTextLimited(MAX_RESPONSE_BYTES) ?: throw ImportException(ImportErrorKey.IncompleteSource)
    }

    private suspend fun unavailableMessage(type: Type): String {
        val message =
            if (type ==
                Type.ALBUM
            ) {
                Res.string.import_error_album_tracks_unavailable
            } else {
                Res.string.import_error_playlist_tracks_unavailable
            }
        return getString(message, getString(Res.string.import_provider_amazon))
    }

    private fun Regex.textIn(html: String): String? =
        find(html)?.let { parseXml("<text>${it.groupValues[1].trim()}</text>").textContent.trim() }?.takeIf(String::isNotEmpty)
}

private val ratingLabel = Regex("""\s*\[(Explicit|Clean)\]$""", RegexOption.IGNORE_CASE)

private fun String.withoutRating(): String = replace(ratingLabel, "").ifEmpty { this }

private fun String.amazonRating(): Boolean? =
    ratingLabel
        .find(this)
        ?.groupValues
        ?.get(1)
        ?.equals("Explicit", ignoreCase = true)

internal fun JsonObject.amazonTrack(
    albumName: String? = null,
    albumArtist: String? = null,
): PlaylistImportManager.CsvTrack? {
    val seconds =
        (this["durationSeconds"] as? JsonPrimitive)?.longOrNull
            ?: (this["durationMs"] as? JsonPrimitive)?.longOrNull?.div(1000)
            ?: trackText("duration")?.let { Duration.parseIsoStringOrNull(it) }?.takeIf { it.isFinite() }?.inWholeSeconds
    val title = trackText("title") ?: trackText("name") ?: return null
    val album = (this["inAlbum"] as? JsonObject)?.trackText("name") ?: trackText("albumName") ?: trackText("album") ?: albumName.orEmpty()
    return PlaylistImportManager.CsvTrack(
        title = title.withoutRating(),
        artist = (this["byArtist"] as? JsonObject)?.trackText("name") ?: trackText("artist") ?: albumArtist.orEmpty(),
        videoId = null,
        album = album.withoutRating(),
        durationSeconds = seconds?.takeIf { it > 0 },
        isExplicit = title.amazonRating(),
    )
}
