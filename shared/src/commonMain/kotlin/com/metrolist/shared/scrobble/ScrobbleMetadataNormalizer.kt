/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.scrobble

import com.metrolist.shared.BuildConfig
import com.metrolist.shared.api.parseRetryAfter
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalInnerTube
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.TimeSource

data class NormalizedTrackMetadata(
    val title: String,
    val artist: String,
    val fullArtistCredit: String = artist,
    val albumArtist: String? = artist.takeIf { it.isNotBlank() },
)

data class ScrobbleNormalizationConfig(
    val fetchUnlocalizedMetadata: Boolean,
    val regexFiltersEnabled: Boolean,
    val regexFilters: List<String>,
    val useMusicBrainz: Boolean,
) {
    val isAnyEnabled: Boolean
        get() = fetchUnlocalizedMetadata || (regexFiltersEnabled && regexFilters.isNotEmpty()) || useMusicBrainz

    val hasNetworkEnrichment: Boolean get() = fetchUnlocalizedMetadata || useMusicBrainz

    companion object {
        fun fromSettings(settings: Settings = Settings.shared): ScrobbleNormalizationConfig =
            ScrobbleNormalizationConfig(
                fetchUnlocalizedMetadata = settings.scrobbleFetchUnlocalizedMetadata,
                regexFiltersEnabled = settings.scrobbleRegexFiltersEnabled,
                regexFilters = ScrobbleRegexFilters.load(settings.scrobbleRegexFiltersJson),
                useMusicBrainz = settings.scrobbleUseMusicBrainz,
            )
    }
}

object ScrobbleRegexFilters {
    private val json = Json { ignoreUnknownKeys = true }

    val defaultFilters: List<String> =
        listOf(
            """\s[(\[]Explicit[)\]]""",
            """\s[(\[]Clean[)\]]""",
            """\s[(\[]feat\. [^)\]]+[)\]]""",
            """\s[(\[]ft\. [^)\]]+[)\]]""",
            """\s-\sLive(\s.+)?$""",
            """\s[(\[]Live[)\]]$""",
            """\s\(Parody of ".*" by .*\)$""",
            """\s\(Lyrical Adaption of ".*"\)$""",
            """\sRe-?issue$""",
            """\s\[[^\]]*Re-?issue[^\]]*\]""",
            """\s\([^)]*Re-?issue[^)]*\)""",
            """Live\s/\sRemastered""",
            """\s[(\[][^)\]]*Re-?[Mm]aster(ed)?[^)\]]*[)\]]$""",
            """\s-\s\d{4}(\s-)?\s.*Re-?[Mm]aster(ed)?.*$""",
            """\s-\sRe-?[Mm]aster(ed)?.*$""",
            """\s\[Remastered\]\s\(Remastered\sVersion\)$""",
            """\s[(\[]Album Version[)\]]$""",
            """\s[(\[]Re-?recorded[)\]]$""",
            """\s[(\[]Single Version[)\]]$""",
            """\s[(\[]Edit[)\]]$""",
            """\s-\sMono Version$""",
            """\s-\sStereo Version$""",
            """\s\(Deluxe Edition\)$""",
            """\s[(\[]Expanded.*[)\]]$""",
            """\s-\sExpanded Edition$""",
            """\s[(\[]Explicit Version[)\]]""",
            """\s[(\[]Bonus Track Edition[)\]]""",
            """\s[(\[]\d+th\sAnniversary.*[)\]]""",
            """\s-\sOriginal$""",
            """\s-\sOriginal.*Version(\s\d{4})?$""",
            """\*+\s?\S+\s?\*+$""",
            """\[[^\]]+\]""",
            """【[^】]+】""",
            """（[^）]+）""",
            """\([^)]*version\)$""",
            """\.(avi|wmv|mpg|mpeg|flv)$""",
            """\([^)]*lyrics?\s*(video)?\)""",
            """\((of+icial\s*)?(track\s*)?stream\)""",
            """\((of+icial\s*)?((music|hd)\s*)?(video|audio)\)""",
            """-\s(of+icial\s*)?(music\s*)?(video|audio)$""",
            """\([^)]*Album\sTrack\)""",
            """\(\s*of+icial\s*\)""",
            """\(\s*[0-9]{4}\s*\)""",
            """\(\s*(HD|HQ)\s*\)$""",
            """[\s\-_/|]+(HD|HQ)\s?$""",
            """(vid[ée]o)?\s?clip\sof+ici[ae]l""",
            """of+iziel+es\s*video""",
            """vid[ée]o\s?clip""",
            """\sclip$""",
            """\s+visualizer$""",
            """(?:[(\[]\s*full\s*album\s*[)\]]|[\s\-_/|]+full\s*album\s*$)""",
            """\(live[^)]*\)$""",
            """\|.*$""",
            """\([^)]*[0-9]{1,2}/[0-9]{1,2}/[0-9]{2,4}[^)]*\)""",
            """sub\s*español""",
            """\s\(Letra\)""",
            """\s\(En\svivo\)""",
        )

    fun load(rawJson: String = Settings.shared.scrobbleRegexFiltersJson): List<String> =
        if (rawJson.isEmpty()) defaultFilters else runCatching { json.decodeFromString<List<String>>(rawJson) }.getOrElse { defaultFilters }

    fun save(
        filters: List<String>,
        settings: Settings = Settings.shared,
    ) {
        settings.scrobbleRegexFiltersJson = if (filters == defaultFilters) "" else json.encodeToString(filters)
    }

    fun resetToDefaults(settings: Settings = Settings.shared) {
        settings.scrobbleRegexFiltersJson = ""
    }

    fun isDefault(rawJson: String = Settings.shared.scrobbleRegexFiltersJson): Boolean =
        rawJson.isEmpty() || load(rawJson) == defaultFilters

    fun isValidPattern(pattern: String): Boolean = pattern.isNotEmpty() && runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.isSuccess
}

@Serializable
internal data class YouTubeOEmbedResponse(
    val title: String? = null,
    @SerialName("author_name") val authorName: String? = null,
)

@Serializable
internal data class MusicBrainzRecordingSearchResponse(
    val recordings: List<MusicBrainzRecording> = emptyList(),
)

@Serializable
internal data class MusicBrainzRecording(
    val title: String = "",
    val score: Int = 0,
    @SerialName("artist-credit") val artistCredit: List<MusicBrainzArtistCredit> = emptyList(),
)

@Serializable
internal data class MusicBrainzArtistCredit(
    val name: String = "",
    val joinphrase: String = "",
)

internal class ScrobbleMetadataNormalizer(
    private val httpClientProvider: () -> HttpClient = { GlobalInnerTube.client },
    private val appVersionProvider: () -> String = { BuildConfig.APP_VERSION },
    private val configProvider: () -> ScrobbleNormalizationConfig = { ScrobbleNormalizationConfig.fromSettings() },
    private val monotonicClockMs: () -> Long = { monotonicOrigin.elapsedNow().inWholeMilliseconds },
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
) {
    private val cacheMutex = Mutex()
    private val oEmbedCache = mutableMapOf<String, NormalizedTrackMetadata?>()
    private val musicBrainzCache = mutableMapOf<MusicBrainzCacheKey, NormalizedTrackMetadata?>()
    private val regexCache = mutableMapOf<String, Regex?>()

    private val musicBrainzRateLimitMutex = Mutex()
    private var nextMusicBrainzRequestAtMs = 0L

    fun hasNetworkNormalization(): Boolean = configProvider().hasNetworkEnrichment

    suspend fun applyLocalFilters(song: SongItem): NormalizedTrackMetadata {
        val rawArtist =
            song.artists
                .firstOrNull()
                ?.name
                .orEmpty()
        val config = configProvider()
        if (!config.regexFiltersEnabled || config.regexFilters.isEmpty()) {
            return NormalizedTrackMetadata(song.title, rawArtist)
        }
        return NormalizedTrackMetadata(
            title = applyRegexFilters(song.title, config.regexFilters).ifBlank { song.title },
            artist = applyRegexFilters(rawArtist, config.regexFilters).ifBlank { rawArtist },
        )
    }

    suspend fun normalize(
        song: SongItem,
        isObsolete: () -> Boolean = { false },
        lookupBudgetMs: Long? = null,
    ): NormalizedTrackMetadata {
        val rawArtist =
            song.artists
                .firstOrNull()
                ?.name
                .orEmpty()
        val initialConfig = configProvider()
        if (!initialConfig.isAnyEnabled) return NormalizedTrackMetadata(song.title, rawArtist)

        val deadlineMs = lookupBudgetMs?.let { monotonicClockMs() + it }
        var title = song.title
        var artist = rawArtist
        var fullArtistCredit = rawArtist
        var albumArtist = rawArtist.takeIf { it.isNotBlank() }

        val videoId = song.id.takeIf { !song.isLocal && !song.isUploaded && !song.isPodcast && it.isNotBlank() }
        if (initialConfig.fetchUnlocalizedMetadata && videoId != null && !isObsolete()) {
            val unlocalized = withBudget(deadlineMs) { fetchUnlocalizedMetadata(videoId) }
            if (!isObsolete() && unlocalized != null && configProvider().fetchUnlocalizedMetadata) {
                title = unlocalized.title
                artist = unlocalized.artist
                val extras =
                    song.artists
                        .drop(1)
                        .map { it.name.trim() }
                        .filter { it.isNotEmpty() && cleanForComparison(it) != cleanForComparison(unlocalized.artist) }
                fullArtistCredit =
                    if (extras.isNotEmpty()) {
                        (listOf(unlocalized.artist) + extras).joinToString(" & ")
                    } else {
                        unlocalized.artist
                    }
                albumArtist = unlocalized.artist.takeIf { it.isNotBlank() }
            }
        }
        if (isObsolete()) return NormalizedTrackMetadata(title, artist, fullArtistCredit, albumArtist)

        val regexConfig = configProvider()
        if (regexConfig.regexFiltersEnabled && regexConfig.regexFilters.isNotEmpty()) {
            title = applyRegexFilters(title, regexConfig.regexFilters).ifBlank { title }
            artist = applyRegexFilters(artist, regexConfig.regexFilters).ifBlank { artist }
            fullArtistCredit = applyRegexFilters(fullArtistCredit, regexConfig.regexFilters).ifBlank { fullArtistCredit }
            albumArtist = artist.takeIf { it.isNotBlank() }
        }
        if (isObsolete()) return NormalizedTrackMetadata(title, artist, fullArtistCredit, albumArtist)

        if (configProvider().useMusicBrainz && !song.isPodcast) {
            val corrected =
                fetchMusicBrainzCorrection(
                    title = title,
                    artist = artist.trim(),
                    isObsolete = isObsolete,
                    lookupDeadlineMs = deadlineMs,
                    checkLiveConfig = true,
                    allowSplitFallback = !song.isLocal && !song.isUploaded,
                )
            if (!isObsolete() && corrected != null && configProvider().useMusicBrainz) {
                title = corrected.title
                artist = corrected.artist
                fullArtistCredit = corrected.fullArtistCredit
                albumArtist = artist.takeIf { it.isNotBlank() }
            }
        }
        return NormalizedTrackMetadata(title, artist, fullArtistCredit, albumArtist)
    }

    private suspend fun <T> withBudget(
        deadlineMs: Long?,
        block: suspend () -> T?,
    ): T? {
        if (deadlineMs == null) return block()
        val remaining = (deadlineMs - monotonicClockMs()).coerceAtLeast(0L)
        return if (remaining > 0L) withTimeoutOrNull(remaining) { block() } else null
    }

    internal suspend fun fetchUnlocalizedMetadata(videoId: String): NormalizedTrackMetadata? {
        cacheMutex.withLock { if (videoId in oEmbedCache) return oEmbedCache[videoId] }

        var cacheable = false
        val value =
            try {
                val response =
                    httpClientProvider().get("https://www.youtube.com/oembed") {
                        timeout { requestTimeoutMillis = REQUEST_TIMEOUT_MS }
                        header(HttpHeaders.AcceptLanguage, "*")
                        parameter("url", "https://www.youtube.com/watch?v=$videoId")
                        parameter("format", "json")
                    }
                val status = response.status.value
                when {
                    status in 200..299 -> {
                        val payload = json.decodeFromString<YouTubeOEmbedResponse>(response.bodyAsText())
                        cacheable = true
                        extractOEmbedMetadata(payload)
                    }

                    status in 400..499 && status != 408 && status != 429 -> {
                        cacheable = true
                        null
                    }

                    else -> {
                        null
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }

        if (cacheable) {
            cacheMutex.withLock {
                if (oEmbedCache.size >= MAX_CACHE_SIZE) oEmbedCache.clear()
                oEmbedCache[videoId] = value
            }
        }
        return value
    }

    internal suspend fun applyRegexFilters(
        input: String,
        patterns: List<String>,
    ): String {
        var result = input
        for (pattern in patterns) {
            if (pattern.isEmpty() || result.length > MAX_REGEX_INPUT_LENGTH) continue
            val regex = compileRegex(pattern) ?: continue
            result =
                try {
                    regex.replace(BoundedCharSequence(result, MAX_REGEX_MATCH_STEPS), "")
                } catch (_: RegexStepLimitExceededException) {
                    result
                }
        }
        return result.replace(whitespaceRegex, " ").trim()
    }

    private suspend fun compileRegex(pattern: String): Regex? =
        cacheMutex.withLock {
            if (pattern in regexCache) return@withLock regexCache[pattern]
            if (regexCache.size >= MAX_REGEX_CACHE_SIZE) regexCache.clear()
            runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull().also { regexCache[pattern] = it }
        }

    internal suspend fun fetchMusicBrainzCorrection(
        title: String,
        artist: String,
        isObsolete: () -> Boolean = { false },
        lookupDeadlineMs: Long? = null,
        checkLiveConfig: Boolean = false,
        allowSplitFallback: Boolean = true,
    ): NormalizedTrackMetadata? {
        if (isObsolete() || (checkLiveConfig && !configProvider().useMusicBrainz)) return null

        val cacheKey = MusicBrainzCacheKey(artist, title, allowSplitFallback)
        cacheMutex.withLock { if (cacheKey in musicBrainzCache) return musicBrainzCache[cacheKey] }

        val parsed = splitArtistTitle(title)
        val parsedArtist = parsed?.first.orEmpty()
        val parsedTitle = parsed?.second.orEmpty()
        val splitFallback =
            if (allowSplitFallback &&
                parsedArtist.isNotEmpty() &&
                parsedTitle.isNotEmpty() &&
                (!versionSuffixOnlyRegex.matches(parsedTitle) || cleanForComparison(parsedArtist) == cleanForComparison(artist))
            ) {
                NormalizedTrackMetadata(parsedTitle, parsedArtist)
            } else {
                null
            }

        suspend fun cacheAndReturn(result: NormalizedTrackMetadata?): NormalizedTrackMetadata? {
            cacheMutex.withLock {
                if (musicBrainzCache.size >= MAX_CACHE_SIZE) musicBrainzCache.clear()
                musicBrainzCache[cacheKey] = result
            }
            return result
        }

        return try {
            var hadTransientFailure = false

            suspend fun queryTop(
                rec: String,
                art: String?,
            ): MusicBrainzRecording? {
                if (isObsolete()) return null
                val (transient, body) =
                    fetchMusicBrainzWithRetry(buildMusicBrainzQuery(rec, art), isObsolete, lookupDeadlineMs, checkLiveConfig)
                if (isObsolete()) return null
                val decoded = body?.let { runCatching { json.decodeFromString<MusicBrainzRecordingSearchResponse>(it) }.getOrNull() }
                if (transient || (body != null && decoded == null)) hadTransientFailure = true
                return decoded?.recordings?.firstOrNull()?.takeIf { it.score >= MUSICBRAINZ_MIN_SCORE }
            }

            // Primary search: exact recording + artist.
            var accepted: MusicBrainzRecording? = if (artist.isNotBlank()) queryTop(title, artist) else null
            if (isObsolete()) return null

            // Fallback 1: split "Artist - Title" video titles.
            if (accepted == null && parsedArtist.isNotEmpty() && parsedTitle.isNotEmpty()) {
                accepted = queryTop(parsedTitle, parsedArtist)
            }
            if (isObsolete()) return null

            // Fallback 2: free-form search with the video title, verified against artist & remix/word checks.
            if (accepted == null) {
                accepted = queryTop(title, null)?.takeIf { acceptsFallbackRecording(it, title, parsedTitle) }
            }
            if (isObsolete() || (checkLiveConfig && !configProvider().useMusicBrainz)) return null

            if (accepted != null) {
                val resolvedTitle = accepted.title.takeIf { it.isNotBlank() } ?: title
                val primaryArtist =
                    accepted.artistCredit
                        .firstOrNull { it.name.isNotBlank() }
                        ?.name
                        ?.trim()
                        .orEmpty()
                        .ifBlank { artist }
                val fullCredit = formatArtistCredit(accepted.artistCredit).ifBlank { primaryArtist }
                cacheAndReturn(NormalizedTrackMetadata(resolvedTitle, primaryArtist, fullCredit))
            } else if (hadTransientFailure) {
                // Fallback 3: return raw "Artist - Title" split without caching transient network failures.
                splitFallback
            } else {
                cacheAndReturn(splitFallback)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            splitFallback
        }
    }

    private suspend fun fetchMusicBrainzWithRetry(
        query: String,
        isObsolete: () -> Boolean,
        lookupDeadlineMs: Long?,
        checkLiveConfig: Boolean,
    ): Pair<Boolean, String?> {
        for (attempt in 0 until MUSICBRAINZ_MAX_ATTEMPTS) {
            if (isObsolete()) return false to null
            val outcome =
                musicBrainzRateLimitMutex.withLock {
                    if (isObsolete()) return@withLock Triple(true, false, null)
                    if (lookupDeadlineMs != null && nextMusicBrainzRequestAtMs >= lookupDeadlineMs) return@withLock Triple(true, true, null)
                    val waitMs = nextMusicBrainzRequestAtMs - monotonicClockMs()
                    if (waitMs > 0L) delayFn(waitMs)
                    if (isObsolete()) return@withLock Triple(true, false, null)
                    if (checkLiveConfig && !configProvider().useMusicBrainz) return@withLock Triple(true, true, null)

                    val requestTimeoutMs =
                        lookupDeadlineMs?.let {
                            val rem = it - monotonicClockMs()
                            if (rem <= 0L) return@withLock Triple(true, true, null)
                            minOf(REQUEST_TIMEOUT_MS, rem)
                        } ?: REQUEST_TIMEOUT_MS

                    nextMusicBrainzRequestAtMs = monotonicClockMs() + MUSICBRAINZ_SUCCESS_DELAY_MS

                    var statusCode: Int? = null
                    var body: String? = null
                    var retryAfterMs: Long? = null
                    try {
                        suspend fun executeRequest(): Triple<Int, Long?, String?> {
                            val response =
                                httpClientProvider().get("https://musicbrainz.org/ws/2/recording/") {
                                    timeout { requestTimeoutMillis = requestTimeoutMs }
                                    header(HttpHeaders.UserAgent, "Metrolist/${appVersionProvider()} ( $MUSICBRAINZ_PROJECT_CONTACT_URL )")
                                    header(HttpHeaders.Accept, "application/json")
                                    parameter("query", query)
                                    parameter("fmt", "json")
                                    parameter("limit", 1)
                                }
                            val code = response.status.value
                            val retry = parseRetryAfter(response.headers[HttpHeaders.RetryAfter])
                            val text = if (code in 200..299) response.bodyAsText() else null
                            return Triple(code, retry, text)
                        }
                        val fetched =
                            if (lookupDeadlineMs != null) {
                                withTimeoutOrNull(requestTimeoutMs) { executeRequest() }
                            } else {
                                executeRequest()
                            }
                        if (fetched != null) {
                            statusCode = fetched.first
                            retryAfterMs = fetched.second
                            body = fetched.third
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        statusCode = null
                    }

                    val isRateLimited = statusCode == 429 || statusCode == 503
                    val isTerminal = statusCode != null && statusCode < 500 && statusCode != 408 && statusCode != 429
                    val cooldownMs =
                        when {
                            isRateLimited -> maxOf(retryAfterMs ?: 0L, MUSICBRAINZ_503_DELAY_MS)
                            isTerminal || attempt == MUSICBRAINZ_MAX_ATTEMPTS - 1 -> MUSICBRAINZ_SUCCESS_DELAY_MS
                            else -> MUSICBRAINZ_RETRY_DELAY_MS
                        }
                    nextMusicBrainzRequestAtMs = maxOf(nextMusicBrainzRequestAtMs, monotonicClockMs() + cooldownMs)
                    Triple(isTerminal, !isTerminal, body)
                }
            if (outcome.first) return outcome.second to outcome.third
        }
        return true to null
    }

    private class RegexStepLimitExceededException : RuntimeException()

    private class BoundedCharSequence(
        private val delegate: String,
        private val maxSteps: Int,
    ) : CharSequence {
        private var steps = 0

        override val length: Int get() = delegate.length

        override fun get(index: Int): Char = if (++steps > maxSteps) throw RegexStepLimitExceededException() else delegate[index]

        override fun subSequence(
            startIndex: Int,
            endIndex: Int,
        ): CharSequence = BoundedCharSequence(delegate.substring(startIndex, endIndex), (maxSteps - steps).coerceAtLeast(0))

        override fun toString(): String = delegate
    }

    private data class MusicBrainzCacheKey(
        val artist: String,
        val title: String,
        val allowSplitFallback: Boolean,
    )

    companion object {
        val shared = ScrobbleMetadataNormalizer()

        internal const val MUSICBRAINZ_PROJECT_CONTACT_URL = "https://github.com/MetrolistGroup/Metrolist"

        private val monotonicOrigin = TimeSource.Monotonic.markNow()
        private val json =
            Json {
                ignoreUnknownKeys = true
                coerceInputValues = true
                isLenient = true
            }

        private const val REQUEST_TIMEOUT_MS = 5_000L
        private const val MAX_CACHE_SIZE = 200
        private const val MAX_REGEX_CACHE_SIZE = 256
        private const val MAX_REGEX_INPUT_LENGTH = 256
        private const val MAX_REGEX_MATCH_STEPS = 50_000
        private const val MUSICBRAINZ_MIN_SCORE = 85
        private const val MUSICBRAINZ_MAX_ATTEMPTS = 3
        private const val MUSICBRAINZ_SUCCESS_DELAY_MS = 1_050L
        private const val MUSICBRAINZ_RETRY_DELAY_MS = 2_000L
        private const val MUSICBRAINZ_503_DELAY_MS = 5_000L
        private const val TOPIC_SUFFIX = " - Topic"
        private const val VERSION_SUFFIX_TOKEN =
            """official|radio|album|single|extended|deluxe|bonus|original|mono|stereo|acoustic|""" +
                """instrumental|live|demo|karaoke|unplugged|acapella|remaster(?:ed)?|re-?recorded|""" +
                """remix|mix|edit|version|slowed|reverb|sped\s+up|explicit|clean|music\s+video|video|audio|lyrics?|\d{4}"""

        private val artistTitleSplitRegex = Regex("""\s+[-–—]\s+""")
        private val whitespaceRegex = Regex("""\s+""")
        private val luceneSpecialChars = Regex("""([+\-&|!(){}\[\]^"~*?:\\/])""")
        private val remixRegex =
            Regex("""\b(remix|mix|mashup|edit|bootleg|cover|flip|vip|slowed|reverb|sped\s*up)\b""", RegexOption.IGNORE_CASE)
        private val versionSuffixOnlyRegex =
            Regex(
                """^(?:$VERSION_SUFFIX_TOKEN)(?:[\s&/+]+(?:$VERSION_SUFFIX_TOKEN))*$""",
                RegexOption.IGNORE_CASE,
            )

        internal fun parseOEmbedResponse(body: String): NormalizedTrackMetadata? =
            runCatching { json.decodeFromString<YouTubeOEmbedResponse>(body) }.getOrNull()?.let(::extractOEmbedMetadata)

        private fun extractOEmbedMetadata(payload: YouTubeOEmbedResponse): NormalizedTrackMetadata? {
            val title = payload.title?.trim().orEmpty()
            val rawAuthor = payload.authorName?.trim().orEmpty()
            if (title.isEmpty() || rawAuthor.isEmpty()) return null
            val artist = rawAuthor.removeSuffix(TOPIC_SUFFIX).trim().ifEmpty { rawAuthor }
            return NormalizedTrackMetadata(title, artist)
        }

        internal fun buildMusicBrainzQuery(
            recording: String,
            artist: String?,
        ): String =
            if (!artist.isNullOrEmpty()) {
                val rec = recording.replace("\\", "\\\\").replace("\"", "\\\"")
                val art = artist.replace("\\", "\\\\").replace("\"", "\\\"")
                "recording:\"$rec\" AND artist:\"$art\""
            } else {
                recording.replace(luceneSpecialChars) { "\\${it.value}" }
            }

        private fun splitArtistTitle(title: String): Pair<String, String>? {
            val parts = title.split(artistTitleSplitRegex)
            if (parts.size != 2) return null
            val artist = parts[0].trim()
            val track = parts[1].trim()
            return if (artist.isEmpty() || track.isEmpty()) null else artist to track
        }

        private fun acceptsFallbackRecording(
            recording: MusicBrainzRecording,
            title: String,
            parsedTitle: String,
        ): Boolean {
            val retArtist =
                recording.artistCredit
                    .firstOrNull { it.name.isNotBlank() }
                    ?.name
                    ?.trim()
                    ?.lowercase()
                    .orEmpty()
            if (retArtist.isEmpty() || !title.lowercase().contains(retArtist)) return false

            val retClean = cleanForComparison(recording.title)
            val origClean = cleanForComparison(parsedTitle.ifEmpty { title })
            val rWord = retClean.split(' ').firstOrNull().orEmpty()
            val oWord = origClean.split(' ').firstOrNull().orEmpty()
            val wordMismatch = rWord.isNotEmpty() && oWord.isNotEmpty() && !origClean.contains(rWord) && !retClean.contains(oWord)
            val remixMismatch = remixRegex.containsMatchIn(origClean) != remixRegex.containsMatchIn(retClean)
            return !wordMismatch && !remixMismatch
        }

        private fun formatArtistCredit(artistCredit: List<MusicBrainzArtistCredit>): String {
            val nonBlank = artistCredit.filter { it.name.isNotBlank() }
            return buildString {
                nonBlank.forEachIndexed { index, credit ->
                    append(credit.name.trim())
                    if (index < nonBlank.lastIndex) append(credit.joinphrase.ifEmpty { ", " })
                }
            }.trim()
        }

        private fun cleanForComparison(text: String): String =
            text
                .lowercase()
                .filter { it.isLetterOrDigit() || it.isWhitespace() }
                .replace(whitespaceRegex, " ")
                .trim()
    }
}
