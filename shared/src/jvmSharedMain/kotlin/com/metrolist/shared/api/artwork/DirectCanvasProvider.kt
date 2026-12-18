package com.metrolist.shared.api.artwork

import com.metrolist.shared.network.ExpectedHttpFailureStatusCodes
import com.metrolist.shared.network.HttpFailureLog
import com.metrolist.shared.network.readTextLimited
import com.metrolist.shared.network.sharedHttpTransportHandlesFailures
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.youtube.logging.YtLogger
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import meow.nyx.spotlib.LogLevel
import meow.nyx.spotlib.SpotifyClient
import meow.nyx.spotlib.SpotifyConfig
import meow.nyx.spotlib.SpotifySession
import java.text.Normalizer
import java.util.Locale

class DirectCanvasProvider(
    client: HttpClient,
    private val session: () -> String = { Settings.shared.spotifySession },
    private val now: () -> Long = System::currentTimeMillis,
    private val saveSession: (String) -> Unit = { Settings.shared.spotifySession = it },
) {
    private val http =
        HttpClient(client.engine) {
            install(HttpFailureLog) { transportHandledByEngine = sharedHttpTransportHandlesFailures }
            followRedirects = false
            expectSuccess = false
            install(HttpTimeout) {
                requestTimeoutMillis = 8_000
                connectTimeoutMillis = 8_000
                socketTimeoutMillis = 8_000
            }
        }
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private var anonymousSpotifySession = SpotifySession()
    private val cache = LinkedHashMap<List<Any?>, Pair<String?, Long>>(32, 0.75f, true)

    suspend fun getSpotifyCanvas(
        title: String,
        artist: String,
        duration: Long?,
        album: String? = null,
        primaryArtist: String? = null,
    ): String? {
        if (title.isBlank() || artist.isBlank()) return null
        val login = session()
        val language = GlobalYouTube.contentLocale.hl
        val key = listOf(title, artist, primaryArtist, duration, album, login.isNotBlank(), language)
        // shortcut: One lock serializes cold lookups; use per-key jobs if artwork throughput becomes a problem.
        return mutex.withLock {
            cache[key]?.takeIf { it.second > now() }?.let { return@withLock it.first }
            val result = attempt { spotify(title, artist, primaryArtist, album, duration, login, language) }
            cache[key] = result to (now() + if (result == null) 60_000 else 300_000)
            while (cache.size > 32) cache.remove(cache.keys.first())
            result
        }
    }

    private suspend fun attempt(block: suspend () -> String?): String? =
        try {
            withTimeoutOrNull(8_000) { block() }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            YtLogger.w("Canvas", "Artwork lookup failed (${error::class.simpleName})")
            null
        }

    private suspend fun spotify(
        title: String,
        artist: String,
        primaryArtist: String?,
        album: String?,
        duration: Long?,
        login: String,
        language: String,
    ): String? {
        // Spotify returns no canvas to anonymous sessions. Signed-in import sessions ask Spotify first; everyone else
        // finds the track anonymously and reads its canvas from public canvas indexes.
        val stored =
            login
                .takeIf(String::isNotBlank)
                ?.let { runCatching { json.decodeFromString<SpotifySession>(it) }.getOrNull() }
                ?.takeIf { it.hasLoginCookie }
        return SpotifyClient
            .create(
                SpotifyConfig(
                    engine = http.engine,
                    logLevel = LogLevel.NONE,
                    allowAnonymous = stored == null,
                    acceptLanguage = language,
                ),
            ).use { client ->
                client.attachSession(stored ?: anonymousSpotifySession)
                try {
                    spotifyCanvas(client, title, artist, primaryArtist, album, duration)
                } finally {
                    if (stored == null) {
                        anonymousSpotifySession = client.session
                    } else if (client.session != stored && session() == login) {
                        // Persist refreshed tokens unless the import flow replaced or cleared the session meanwhile.
                        saveSession(json.encodeToString(client.session))
                    }
                }
            }
    }

    private suspend fun spotifyCanvas(
        client: SpotifyClient,
        title: String,
        artist: String,
        primaryArtist: String?,
        album: String?,
        duration: Long?,
    ): String? {
        val variables =
            buildJsonObject {
                put("query", "$title $artist")
                put("limit", 10)
                put("offset", 0)
                put("numberOfTopResults", 10)
                put("includeArtistHasConcertsField", false)
                put("includeAudiobooks", true)
                put("includeAuthors", false)
                put("includePreReleases", true)
                put("includeAlbumPreReleases", false)
                put("includeEpisodeContentRatingsV2", true)
                put(
                    "sectionFilters",
                    buildJsonArray {
                        add("GENERIC")
                        add("VIDEO_CONTENT")
                    },
                )
            }
        val search = client.canvasQuery("searchTopResultsList", SPOTIFY_SEARCH_HASH, variables)
        val items =
            search
                .obj("data")
                ?.obj("searchV2")
                ?.obj("topResultsV2")
                ?.array("itemsV2")
                .orEmpty()
        val attemptedTrackIds = mutableSetOf<String>()
        for (candidateAlbum in listOf(album, null).distinct()) {
            for (item in items.take(10)) {
                val track = (item as? JsonObject)?.obj("item")?.obj("data") ?: continue
                if (track.text("__typename") != "Track") continue
                val id = track.text("id") ?: continue
                val artistNames =
                    track
                        .obj("artists")
                        ?.array("items")
                        .orEmpty()
                        .mapNotNull {
                            (it as? JsonObject)?.obj("profile")?.text("name")
                        }
                val artists = artistNames.joinToString(", ")
                if (!matches(
                        title,
                        artist,
                        candidateAlbum,
                        duration,
                        track.text("name"),
                        artists,
                        track.obj("albumOfTrack")?.text("name"),
                        track.obj("duration")?.text("totalMilliseconds")?.toLongOrNull(),
                        primaryArtist,
                        artistNames.firstOrNull(),
                    )
                ) {
                    continue
                }
                if (!attemptedTrackIds.add(id)) continue
                val canvas =
                    (if (client.session.hasLoginCookie) attempt { spotifyTrackCanvas(client, id) } else null)
                        ?: attempt { publicCanvas(id) }
                if (trustedMedia(canvas)) {
                    YtLogger.d("Canvas", "Resolved Spotify Canvas")
                    return canvas
                }
            }
        }
        return null
    }

    private suspend fun spotifyTrackCanvas(
        client: SpotifyClient,
        trackId: String,
    ): String? {
        if (!trackId.matches(Regex("[A-Za-z0-9]{22}"))) return null
        val response =
            client.canvasQuery("canvas", SPOTIFY_CANVAS_HASH, buildJsonObject { put("trackUri", "spotify:track:$trackId") })
        return response
            .obj("data")
            ?.obj("trackUnion")
            ?.obj("canvas")
            ?.text("url")
            ?.takeIf { trustedMedia(it) }
    }

    private suspend fun publicCanvas(trackId: String): String? {
        if (!trackId.matches(Regex("[A-Za-z0-9]{22}"))) return null
        val spicy =
            http.prepareGet("https://regional.canvasstore.slnode.spicylyrics.org/provider/canvaslist/$trackId").readTextLimited(64 * 1024)
        if (spicy.status.isSuccess()) {
            val url =
                spicy.body
                    ?.let { json.parseToJsonElement(it) as? JsonObject }
                    ?.obj("data")
                    ?.obj(trackId)
                    ?.text("url")
            if (trustedMedia(url)) return url
        }
        val aura =
            http
                .prepareGet("https://canvas.auramusic.site/api/canvas") {
                    attributes.put(ExpectedHttpFailureStatusCodes, setOf(HttpStatusCode.NotFound.value))
                    parameter("trackId", trackId)
                }.readTextLimited(256 * 1024)
        if (!aura.status.isSuccess()) return null
        return aura.body
            ?.let { json.parseToJsonElement(it) as? JsonObject }
            ?.text("canvasUrl")
            ?.takeIf { trustedMedia(it) }
    }

    companion object {
        private const val SPOTIFY_CANVAS_HASH = "575138ab27cd5c1b3e54da54d0a7cc8d85485402de26340c2145f0f6bb5e7a9f"
        private const val SPOTIFY_SEARCH_HASH = "12d940b3f7381506a82ff5382eb59b0ed65118656e6bcdfbe4cebc528f75d29d"

        internal fun trustedMedia(url: String?): Boolean = url != null && trustedHost(url, setOf("scdn.co"))

        private fun trustedHost(
            url: String,
            domains: Set<String>,
        ): Boolean {
            val parsed = runCatching { Url(url) }.getOrNull() ?: return false
            return parsed.protocol == URLProtocol.HTTPS && parsed.user == null && parsed.password == null && parsed.port == 443 &&
                domains.any { parsed.host == it || parsed.host.endsWith(".$it") }
        }

        internal fun matches(
            title: String,
            artist: String,
            album: String?,
            duration: Long?,
            foundTitle: String?,
            foundArtist: String?,
            foundAlbum: String?,
            foundDuration: Long?,
            primaryArtist: String? = null,
            foundPrimaryArtist: String? = null,
        ): Boolean {
            fun words(value: String?): Set<String> =
                Normalizer
                    .normalize(value.orEmpty(), Normalizer.Form.NFKD)
                    .replace(Regex("\\p{M}+"), "")
                    .lowercase(Locale.ROOT)
                    .split(Regex("[^\\p{L}\\p{N}]+"))
                    .filter { it.isNotBlank() && it !in setOf("feat", "ft", "featuring", "official", "video", "audio") }
                    .toSet()

            fun similarity(
                left: String?,
                right: String?,
            ): Double {
                val a = words(left)
                val b = words(right)
                return if (a.isEmpty() || b.isEmpty()) 0.0 else a.intersect(b).size.toDouble() / maxOf(a.size, b.size)
            }
            val requestedArtist = words(artist)
            val actualArtist = words(foundArtist)
            val requestedPrimary = words(primaryArtist)
            val actualPrimary = words(foundPrimaryArtist)
            val completeMatch = requestedArtist == actualArtist
            val primaryMatch = requestedPrimary.isNotEmpty() && requestedPrimary == actualPrimary
            if (requestedArtist.isEmpty() || !(completeMatch || primaryMatch)) return false
            return similarity(title, foundTitle) >= 0.75 &&
                (duration == null || duration <= 0 || foundDuration == null || kotlin.math.abs(duration - foundDuration) <= 10_000) &&
                (album.isNullOrBlank() || foundAlbum.isNullOrBlank() || similarity(album, foundAlbum) >= 0.5)
        }
    }
}

private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

private fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray

private fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.content
