/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.scrobble

import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.SongItem
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScrobbleMetadataNormalizerTest {
    private fun song(
        id: String,
        title: String,
        vararg artists: String,
    ) = SongItem(id, title, null, artists.map { ArtistTiny(null, it) }, null)

    @Test
    fun defaultRegexFiltersCleanDistinctRealWorldPatterns() =
        runTest {
            ScrobbleRegexFilters.defaultFilters.forEach { assertTrue(ScrobbleRegexFilters.isValidPattern(it), "Invalid: $it") }
            assertFalse(ScrobbleRegexFilters.isValidPattern(""))
            assertFalse(ScrobbleRegexFilters.isValidPattern("[unclosed"))

            val normalizer = ScrobbleMetadataNormalizer()
            val cases =
                listOf(
                    "Tiësto & Dzeko ft. Preme & Post Malone – Jackie Chan (Official Music Video) (feat. Preme и Post Malone)" to
                        "Tiësto & Dzeko ft. Preme & Post Malone – Jackie Chan",
                    "JPB - Up & Away [Privated NCS Release]" to "JPB - Up & Away",
                    "Different Heaven - Nekozilla (LFZ Remix) | Glitch Hop | NCS - Copyright Free Music" to
                        "Different Heaven - Nekozilla (LFZ Remix)",
                    "LUM!X - Forget You (Lyrics) feat. Alida, Gabry Ponte (VIP Mix)" to
                        "LUM!X - Forget You feat. Alida, Gabry Ponte (VIP Mix)",
                    "David Guetta & Bebe Rexha - I'm Good (Blue) VISUALIZER" to "David Guetta & Bebe Rexha - I'm Good (Blue)",
                    "Track Name (Explicit) - 2020 Remastered" to "Track Name",
                    "Japanese Song 【Official】 （MV）" to "Japanese Song",
                    "Song HQ" to "Song",
                    "Song clip" to "Song",
                    "Dreams (The Journey) (Official Lyrics Video)" to "Dreams (The Journey)",
                    "The Full Album Experience" to "The Full Album Experience",
                    "Song | Full Album" to "Song",
                    "RadioHQ" to "RadioHQ",
                    "Paper Clips" to "Paper Clips",
                )
            cases.forEach { (input, expected) ->
                assertEquals(expected, normalizer.applyRegexFilters(input, ScrobbleRegexFilters.defaultFilters))
            }
            assertEquals("Song", normalizer.applyRegexFilters("Song  Demo", listOf("""\(Official\)""", """ {2}Demo$""")))

            val evilInput = "a".repeat(35) + "!"
            assertEquals(evilInput, normalizer.applyRegexFilters(evilInput, listOf("(a+)+$")))
        }

    @Test
    fun oEmbedExtractsUnlocalizedMetadataAndStripsTopicSuffix() =
        runTest {
            assertEquals(
                NormalizedTrackMetadata("Never Gonna Give You Up", "Rick Astley"),
                ScrobbleMetadataNormalizer.parseOEmbedResponse(
                    """{"title":"Never Gonna Give You Up","author_name":"Rick Astley - Topic"}""",
                ),
            )
            assertEquals(
                NormalizedTrackMetadata("Conni - Tequila In My Cup", "NoCopyrightSounds"),
                ScrobbleMetadataNormalizer.parseOEmbedResponse(
                    """{"title":"Conni - Tequila In My Cup","author_name":"NoCopyrightSounds"}""",
                ),
            )
            assertNull(ScrobbleMetadataNormalizer.parseOEmbedResponse("""{"title":"","author_name":"Artist"}"""))

            var rateLimitedAttempts = 0
            val client =
                HttpClient(MockEngine) {
                    engine {
                        addHandler { request ->
                            val url = request.url.parameters["url"].orEmpty()
                            if (url.contains("rateLimited")) {
                                if (++rateLimitedAttempts == 1) {
                                    respond("Too Many Requests", HttpStatusCode.TooManyRequests)
                                } else {
                                    respond("""{"title":"Recovered","author_name":"Artist - Topic"}""")
                                }
                            } else {
                                respond("", HttpStatusCode.NotFound)
                            }
                        }
                    }
                }
            try {
                val normalizer =
                    ScrobbleMetadataNormalizer(
                        httpClientProvider = { client },
                        configProvider = { ScrobbleNormalizationConfig(true, false, emptyList(), false) },
                    )
                assertNull(normalizer.fetchUnlocalizedMetadata("rateLimited"))
                assertEquals(NormalizedTrackMetadata("Recovered", "Artist"), normalizer.fetchUnlocalizedMetadata("rateLimited"))
            } finally {
                client.close()
            }
        }

    @Test
    fun normalizesRealWorldTracksWithVerbatimMusicBrainzResponses() =
        runTest {
            assertEquals("""A\/B""", ScrobbleMetadataNormalizer.buildMusicBrainzQuery("A/B", null))

            var oEmbedCalls = 0
            var seenUserAgent: String? = null
            val responses =
                mapOf(
                    """recording:"Never Gonna Give You Up" AND artist:"Rick Astley"""" to
                        MusicBrainzTestFixtures.NEVER_GONNA_GIVE_YOU_UP_SPLIT,
                    """recording:"Jackie Chan" AND artist:"Tiësto & Dzeko ft. Preme & Post Malone"""" to
                        MusicBrainzTestFixtures.JACKIE_CHAN_SPLIT,
                    """recording:"Just Like Gold (Blaikz & BlackBonez Remix)" AND artist:"Fytch feat. Naika"""" to
                        MusicBrainzTestFixtures.JUST_LIKE_GOLD_SPLIT,
                    """recording:"I'm Good (Blue)" AND artist:"David Guetta & Bebe Rexha"""" to MusicBrainzTestFixtures.IM_GOOD_BLUE_SPLIT,
                    """Different Heaven \- Nekozilla \(LFZ Remix\)""" to MusicBrainzTestFixtures.NEKOZILLA_FREE,
                    """LUM\!X \- Forget You feat. Alida, Gabry Ponte \(VIP Mix\)""" to MusicBrainzTestFixtures.FORGET_YOU_FREE_MISMATCH,
                    """Conni \- Tequila In My Cup""" to MusicBrainzTestFixtures.TEQUILA_IN_MY_CUP_FREE,
                    """Daft Punk Around the World \(Remix\)""" to MusicBrainzTestFixtures.DAFT_REMIX_FREE,
                    """recording:"Starlight" AND artist:"Muse"""" to MusicBrainzTestFixtures.STARLIGHT_PRIMARY,
                )
            val client =
                HttpClient(MockEngine) {
                    engine {
                        addHandler { request ->
                            when (request.url.host) {
                                "www.youtube.com" -> {
                                    oEmbedCalls++
                                    respond(
                                        """{"title":"Rick Astley - Never Gonna Give You Up (Official Video)",""" +
                                            """"author_name":"Rick Astley - Topic"}""",
                                    )
                                }

                                "musicbrainz.org" -> {
                                    seenUserAgent = request.headers[HttpHeaders.UserAgent]
                                    respond(
                                        responses[request.url.parameters["query"].orEmpty()] ?: MusicBrainzTestFixtures.EMPTY_RECORDINGS,
                                    )
                                }

                                else -> {
                                    respond("", HttpStatusCode.NotFound)
                                }
                            }
                        }
                    }
                }
            try {
                var fetchUnlocalized = true
                var nowMs = 0L
                val normalizer =
                    ScrobbleMetadataNormalizer(
                        httpClientProvider = { client },
                        appVersionProvider = { "14.2.0" },
                        configProvider = {
                            ScrobbleNormalizationConfig(fetchUnlocalized, true, ScrobbleRegexFilters.defaultFilters, true)
                        },
                        monotonicClockMs = { nowMs },
                        delayFn = { nowMs += it },
                    )

                val localized = song("dQw4w9WgXcQ", "Локализованное название", "Локализованный артист")
                val first = normalizer.normalize(localized)
                assertEquals(NormalizedTrackMetadata("Never Gonna Give You Up", "Rick Astley"), first)
                assertEquals(first, normalizer.normalize(localized))
                assertEquals(1, oEmbedCalls)
                assertEquals("Metrolist/14.2.0 ( ${ScrobbleMetadataNormalizer.MUSICBRAINZ_PROJECT_CONTACT_URL} )", seenUserAgent)

                fetchUnlocalized = false
                assertEquals(
                    NormalizedTrackMetadata("Jackie Chan", "Tiësto", "Tiësto & Dzeko ft. Preme & Post Malone", "Tiësto"),
                    normalizer.normalize(
                        song(
                            "ex1",
                            "Tiësto & Dzeko ft. Preme & Post Malone – Jackie Chan (Official Music Video) (feat. Preme и Post Malone)",
                            "Tiësto и Dzeko",
                        ),
                    ),
                )
                assertEquals(
                    NormalizedTrackMetadata("Up & Away", "JPB"),
                    normalizer.normalize(song("ex2", "JPB - Up & Away [Privated NCS Release]", "NoCopyrightSounds")),
                )
                assertEquals(
                    NormalizedTrackMetadata("Nekozilla (LFZ remix)", "Different Heaven"),
                    normalizer.normalize(
                        song(
                            "ex3",
                            "Different Heaven - Nekozilla (LFZ Remix) | Glitch Hop | NCS - Copyright Free Music",
                            "NoCopyrightSounds",
                        ),
                    ),
                )
                assertEquals(
                    NormalizedTrackMetadata("Just Like Gold (Blaikz & Blackbonez remix)", "Fytch", "Fytch feat. Naika", "Fytch"),
                    normalizer.normalize(song("ex4", "Fytch feat. Naika - Just Like Gold (Blaikz & BlackBonez Remix)", "Fytch")),
                )
                assertEquals(
                    NormalizedTrackMetadata("Forget You feat. Alida, Gabry Ponte (VIP Mix)", "LUM!X"),
                    normalizer.normalize(
                        song("ex5", "LUM!X - Forget You (Lyrics) feat. Alida, Gabry Ponte (VIP Mix)", "LittleBerry Music"),
                    ),
                )
                assertEquals(
                    NormalizedTrackMetadata("I’m Good (Blue)", "David Guetta", "David Guetta & Bebe Rexha", "David Guetta"),
                    normalizer.normalize(
                        song("ex6", "David Guetta & Bebe Rexha - I'm Good (Blue) VISUALIZER", "David Guetta и Bebe Rexha"),
                    ),
                )
                assertEquals(
                    NormalizedTrackMetadata("Tequila In My Cup", "Conni"),
                    normalizer.normalize(song("ex7", "Conni - Tequila In My Cup", "NoCopyrightSounds")),
                )

                // Primary lookup succeeds; mismatched free-form results, version suffixes, and local files are preserved.
                assertEquals(NormalizedTrackMetadata("Starlight", "Muse"), normalizer.fetchMusicBrainzCorrection("Starlight", "Muse"))
                assertNull(normalizer.fetchMusicBrainzCorrection("Daft Punk Around the World (Remix)", "Uploader"))
                assertEquals(
                    NormalizedTrackMetadata("Song - Acoustic", "Artist"),
                    normalizer.normalize(song("ver1", "Song - Acoustic", "Artist")),
                )
                assertEquals(
                    NormalizedTrackMetadata("Part One - Part Two", "Real Artist"),
                    normalizer.normalize(song("loc1", "Part One - Part Two", "Real Artist").copy(isLocal = true)),
                )
            } finally {
                client.close()
            }
        }

    @Test
    fun musicBrainzRateLimitRetryAndBudgetTimeout() =
        runTest {
            var attempts = 0
            var slowStarted = false
            var slowCancelled = false
            val delays = mutableListOf<Long>()
            val client =
                HttpClient(MockEngine) {
                    engine {
                        addHandler { request ->
                            val query = request.url.parameters["query"].orEmpty()
                            when {
                                query.contains("SlowTrack") -> {
                                    slowStarted = true
                                    try {
                                        delay(5_000L)
                                        respond(MusicBrainzTestFixtures.STARLIGHT_PRIMARY)
                                    } catch (error: CancellationException) {
                                        slowCancelled = true
                                        throw error
                                    }
                                }

                                query.contains("Starlight") || query.contains("Cancelled") -> {
                                    when (++attempts) {
                                        1 -> {
                                            throw CancellationException("Skipped during I/O")
                                        }

                                        2 -> {
                                            respond(
                                                "Too Many Requests",
                                                HttpStatusCode.TooManyRequests,
                                                headersOf(HttpHeaders.RetryAfter, "7"),
                                            )
                                        }

                                        3 -> {
                                            respond("Service Unavailable", HttpStatusCode.ServiceUnavailable)
                                        }

                                        else -> {
                                            respond(MusicBrainzTestFixtures.STARLIGHT_PRIMARY)
                                        }
                                    }
                                }

                                else -> {
                                    respond("Service Unavailable", HttpStatusCode.ServiceUnavailable)
                                }
                            }
                        }
                    }
                }
            try {
                var nowMs = 0L
                val normalizer =
                    ScrobbleMetadataNormalizer(
                        httpClientProvider = { client },
                        appVersionProvider = { "14.2.0" },
                        configProvider = {
                            ScrobbleNormalizationConfig(false, true, ScrobbleRegexFilters.defaultFilters, true)
                        },
                        monotonicClockMs = { nowMs },
                        delayFn = {
                            delays += it
                            nowMs += it
                        },
                    )

                assertTrue(
                    try {
                        normalizer.fetchMusicBrainzCorrection("Cancelled Track", "Muse")
                        false
                    } catch (_: CancellationException) {
                        true
                    },
                )
                assertEquals(NormalizedTrackMetadata("Starlight", "Muse"), normalizer.fetchMusicBrainzCorrection("Starlight", "Muse"))
                assertEquals(3, delays.size)
                assertTrue(delays.all { it > 0L })
                assertTrue(delays.any { it >= 7_000L })

                // On budget timeout, "Artist - Title" still falls back cleanly without hanging.
                nowMs += 2_000L
                assertEquals(
                    NormalizedTrackMetadata("SlowTrack", "ArtistX"),
                    normalizer.normalize(song("slow1", "ArtistX - SlowTrack (Official Video)", "Uploader"), lookupBudgetMs = 50L),
                )
                assertTrue(slowStarted)
                assertTrue(slowCancelled)
            } finally {
                client.close()
            }
        }
}
