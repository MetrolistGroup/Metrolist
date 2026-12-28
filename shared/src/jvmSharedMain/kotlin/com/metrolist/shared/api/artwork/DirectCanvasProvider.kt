package com.metrolist.shared.api.artwork

import com.metrolist.shared.model.SongItem
import com.metrolist.shared.network.ExpectedHttpFailureStatusCodes
import com.metrolist.shared.network.HttpFailureLog
import com.metrolist.shared.network.TextResponse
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
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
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
import java.io.IOException
import java.text.Normalizer
import java.util.Collections
import java.util.Locale

/** The names one catalog language uses for a track. */
private data class TrackNames(
    val title: String,
    val artist: String,
    val primaryArtist: String?,
    val album: String?,
)

class DirectCanvasProvider(
    client: HttpClient,
    private val session: () -> String = { Settings.shared.spotifySession },
    private val now: () -> Long = System::currentTimeMillis,
    private val saveSession: (String) -> Unit = { Settings.shared.spotifySession = it },
    private val songInLanguage: suspend (
        videoId: String,
        language: String,
    ) -> SongItem? = GlobalYouTube.repository::getSongMetadataInLanguage,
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
    private val cache: MutableMap<List<Any?>, Pair<String?, Long>> =
        Collections.synchronizedMap(
            object : LinkedHashMap<List<Any?>, Pair<String?, Long>>(32, 0.75f, true) {
                override fun removeEldestEntry(eldest: Map.Entry<List<Any?>, Pair<String?, Long>>) = size > 32
            },
        )

    /** Forgets earlier results so that the next lookup asks Spotify again. */
    fun clearCache() = cache.clear()

    /** [videoId] lets the lookup find songs that YouTube Music and Spotify name in different languages. */
    suspend fun getSpotifyCanvas(
        title: String,
        artist: String,
        duration: Long?,
        album: String? = null,
        primaryArtist: String? = null,
        videoId: String? = null,
    ): String? {
        if (title.isBlank() || artist.isBlank()) return null
        val login = session()
        val language = GlobalYouTube.contentLocale.hl
        val names = TrackNames(title, artist, primaryArtist, album)
        val key = listOf(names, duration, videoId, login.isNotBlank(), language)
        // shortcut: One lock serializes cold lookups; use per-key jobs if artwork throughput becomes a problem.
        return mutex.withLock {
            cache[key]?.takeIf { it.second > now() }?.let { return@withLock it.first }
            val failures = Failures()
            val result = attempt(failures, LOOKUP_TIMEOUT_MS) { spotify(names, duration, videoId, login, language, failures) }
            // A timeout, rate limit or server error says nothing about the track, so only complete lookups count as a miss.
            if (result != null || !failures.any) cache[key] = result to (now() + if (result == null) 60_000 else 300_000)
            result
        }
    }

    private class Failures {
        var any = false
    }

    private suspend fun <T : Any> attempt(
        failures: Failures,
        timeoutMs: Long = REQUEST_TIMEOUT_MS,
        block: suspend () -> T?,
    ): T? =
        try {
            withTimeout(timeoutMs) { block() }
        } catch (_: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            failures.any = true
            YtLogger.w("Canvas", "Artwork lookup timed out")
            null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            failures.any = true
            YtLogger.w("Canvas", "Artwork lookup failed (${error::class.simpleName})")
            null
        }

    private suspend fun spotify(
        names: TrackNames,
        duration: Long?,
        videoId: String?,
        login: String,
        language: String,
        failures: Failures,
    ): String? {
        // Spotify returns no canvas to anonymous sessions. Signed-in import sessions ask Spotify first; everyone else
        // finds the track anonymously and reads its canvas from public canvas indexes.
        val stored =
            login
                .takeIf(String::isNotBlank)
                ?.let { runCatching { json.decodeFromString<SpotifySession>(it) }.getOrNull() }
                ?.takeIf { it.hasLoginCookie }
        return SpotifyClient
            .create(SpotifyConfig(engine = http.engine, logLevel = LogLevel.NONE, allowAnonymous = stored == null))
            .use { client ->
                client.attachSession(stored ?: anonymousSpotifySession)
                try {
                    val attemptedTrackIds = mutableSetOf<String>()
                    spotifyCanvas(client, names, language, duration, attemptedTrackIds, failures)?.let { return@use it }
                    if (attemptedTrackIds.isNotEmpty() || language.substringBefore('-') == ALIAS_LANGUAGE) return@use null
                    // Each catalog translates different names, so a song can have no name in common in the user's language.
                    val aliases = videoId?.let { attempt(failures) { aliasNames(it) } } ?: names
                    spotifyCanvas(client, aliases, ALIAS_LANGUAGE, duration, attemptedTrackIds, failures)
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

    private suspend fun aliasNames(videoId: String): TrackNames? {
        val song = songInLanguage(videoId, ALIAS_LANGUAGE) ?: return null
        val artist = song.artists.joinToString(", ") { it.name }
        if (song.title.isBlank() || artist.isBlank()) return null
        return TrackNames(song.title, artist, song.artists.first().name, song.album?.name)
    }

    private suspend fun spotifyCanvas(
        client: SpotifyClient,
        names: TrackNames,
        language: String,
        duration: Long?,
        attemptedTrackIds: MutableSet<String>,
        failures: Failures,
    ): String? {
        val variables =
            buildJsonObject {
                put("query", "${names.title} ${names.artist}")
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
        val search = client.canvasQuery("searchTopResultsList", SPOTIFY_SEARCH_HASH, variables, language)
        val items =
            search
                .obj("data")
                ?.obj("searchV2")
                ?.obj("topResultsV2")
                ?.array("itemsV2")
                .orEmpty()
        for (candidateAlbum in listOf(names.album, null).distinct()) {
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
                        names.title,
                        names.artist,
                        candidateAlbum,
                        duration,
                        track.text("name"),
                        artists,
                        track.obj("albumOfTrack")?.text("name"),
                        track.obj("duration")?.text("totalMilliseconds")?.toLongOrNull(),
                        names.primaryArtist,
                        artistNames.firstOrNull(),
                    )
                ) {
                    continue
                }
                if (!attemptedTrackIds.add(id)) continue
                val canvas =
                    (if (client.session.hasLoginCookie) attempt(failures) { spotifyTrackCanvas(client, id) } else null)
                        ?: attempt(failures) { spicyCanvas(id) }
                        ?: attempt(failures) { auraCanvas(id) }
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
        if (!trackId.matches(TRACK_ID)) return null
        val response =
            client.canvasQuery("canvas", SPOTIFY_CANVAS_HASH, buildJsonObject { put("trackUri", "spotify:track:$trackId") })
        return response
            .obj("data")
            ?.obj("trackUnion")
            ?.obj("canvas")
            ?.text("url")
            ?.takeIf { trustedMedia(it) }
    }

    private suspend fun spicyCanvas(trackId: String): String? {
        if (!trackId.matches(TRACK_ID)) return null
        val response =
            http.prepareGet("https://regional.canvasstore.slnode.spicylyrics.org/provider/canvaslist/$trackId").readTextLimited(64 * 1024)
        return response
            .canvasIndexBody()
            ?.obj("data")
            ?.obj(trackId)
            ?.text("url")
            ?.takeIf(::trustedMedia)
    }

    private suspend fun auraCanvas(trackId: String): String? {
        if (!trackId.matches(TRACK_ID)) return null
        val response =
            http
                .prepareGet("https://canvas.auramusic.site/api/canvas") {
                    attributes.put(ExpectedHttpFailureStatusCodes, setOf(HttpStatusCode.NotFound.value))
                    parameter("trackId", trackId)
                }.readTextLimited(256 * 1024)
        return response.canvasIndexBody()?.text("canvasUrl")?.takeIf(::trustedMedia)
    }

    /** Throws when the index is unavailable, because that is no answer about the track. */
    private fun TextResponse.canvasIndexBody(): JsonObject? {
        if (status == HttpStatusCode.TooManyRequests || status.value >= 500) throw IOException("Canvas index: HTTP ${status.value}")
        return body?.takeIf { status.isSuccess() }?.let { json.parseToJsonElement(it) as? JsonObject }
    }

    companion object {
        private const val REQUEST_TIMEOUT_MS = 8_000L
        private const val LOOKUP_TIMEOUT_MS = 20_000L
        private val TRACK_ID = Regex("[A-Za-z0-9]{22}")
        private val COMBINING_MARKS = Regex("\\p{M}+")
        private val WORD_SEPARATORS = Regex("[^\\p{L}\\p{N}]+")

        // YouTube Music publishes a song's translated title only in its English metadata. These names only find the
        // Spotify track after the user's language found none. They are never shown.
        private const val ALIAS_LANGUAGE = "en"

        // A shared title does not make a remix or an instrumental the same recording.
        private val versionWords =
            setOf("acoustic", "cover", "demo", "instrumental", "karaoke", "live", "nightcore", "remix", "slowed", "sped")
        private val ignoredWords = setOf("feat", "ft", "featuring", "official", "video", "audio")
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
            val actualPrimary = words(foundPrimaryArtist ?: foundArtist)
            val completeMatch = requestedArtist == actualArtist
            // An alias alone can be another artist's name, so only the full name and its first part count.
            val primaryMatch =
                artistNameCandidates(primaryArtist ?: artist).take(2).any { name ->
                    words(name).let { it.isNotEmpty() && it == actualPrimary }
                }
            if (requestedArtist.isEmpty() || !(completeMatch || primaryMatch)) return false
            if (words(title).intersect(versionWords) != words(foundTitle).intersect(versionWords)) return false
            return titleCandidates(title).any { similarity(it, foundTitle) >= 0.75 } &&
                (duration == null || duration <= 0 || foundDuration == null || kotlin.math.abs(duration - foundDuration) <= 10_000) &&
                (album.isNullOrBlank() || foundAlbum.isNullOrBlank() || similarity(album, foundAlbum) >= 0.5)
        }

        private fun words(value: String?): Set<String> =
            Normalizer
                .normalize(value.orEmpty(), Normalizer.Form.NFKD)
                .replace(COMBINING_MARKS, "")
                .lowercase(Locale.ROOT)
                .split(WORD_SEPARATORS)
                .filter { it.isNotBlank() && it !in ignoredWords }
                .toSet()

        /** YouTube Music joins an original title and its translation, such as "マリーゴールド - Marigold". Spotify lists one of them. */
        private fun titleCandidates(title: String): List<String> {
            val parts = title.split(" - ")
            val translated =
                parts.size == 2 &&
                    parts.none { words(it).isEmpty() } &&
                    hasNonLatinLetter(parts[0]) != hasNonLatinLetter(parts[1]) &&
                    words(title).none(versionWords::contains)
            return if (translated) listOf(title) + parts else listOf(title)
        }
    }
}

private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

private fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray

private fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.content
