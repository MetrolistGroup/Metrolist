package com.metrolist.shared.api

import com.metrolist.innertubex.models.response.PlayerResponse
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.EpisodeItem
import com.metrolist.shared.model.toSongItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class NewPodcastEpisodeParserTest {
    @Test
    fun publisherAudioBelongsToTheRequestedPlayableEpisode() {
        val player =
            Json.decodeFromString<PlayerResponse>(
                """
                {
                  "playabilityStatus": {"status": "OK"},
                  "videoDetails": {"videoId": "episode-one"},
                  "streamingData": {"formats": [
                    {"mimeType": "audio/mpeg", "url": "https://cdn.example.org/show.mp3", "contentLength": "37000000"}
                  ]}
                }
                """.trimIndent(),
            )
        assertEquals("https://cdn.example.org/show.mp3", YouTubePodcastEpisodeParser.publisherAudio(player, "episode-one")?.url)
        assertNull(YouTubePodcastEpisodeParser.publisherAudio(player, "another-episode"))
        val unavailable = player.copy(playabilityStatus = PlayerResponse.PlayabilityStatus("UNPLAYABLE"))
        assertNull(YouTubePodcastEpisodeParser.publisherAudio(unavailable, "episode-one"))
    }

    @Test
    fun youtubeHostedEpisodesStayWithTheExtractor() {
        val player =
            Json.decodeFromString<PlayerResponse>(
                """
                {
                  "playabilityStatus": {"status": "OK"},
                  "videoDetails": {"videoId": "episode-two"},
                  "streamingData": {"adaptiveFormats": [
                    {"itag": 140, "mimeType": "audio/mp4", "url": "https://rr1.googlevideo.com/videoplayback"}
                  ]}
                }
                """.trimIndent(),
            )
        assertNull(YouTubePodcastEpisodeParser.publisherAudio(player, "episode-two"))
    }

    @Test
    fun podcastResponsesWithoutAPageAreNotPodcasts() {
        // YouTube sends this for a publisher-hosted podcast while signed out, and for a podcast that does not exist.
        val hidden =
            """
            {
              "responseContext": {"serviceTrackingParams": [{"service": "GFEEDBACK", "params": [
                {"key": "browse_id_prefix", "value": "MPSP"}, {"key": "logged_in", "value": "0"}
              ]}]},
              "microformat": {"microformatDataRenderer": {"noindex": true}}
            }
            """.trimIndent()
        assertNull(YouTubePodcastParser.parsePodcast(Json.decodeFromString(hidden), "MPSPshow", emptyList()))

        // YouTube marks no tab as selected on podcast pages.
        val visible =
            """
            {"contents": {"twoColumnBrowseResultsRenderer": {
              "tabs": [{"tabRenderer": {"content": {"sectionListRenderer": {"contents": [{"musicResponsiveHeaderRenderer": {
                "title": {"runs": [{"text": "Propaganda"}]},
                "straplineTextOne": {"runs": [{"text": "The Square Ball",
                  "navigationEndpoint": {"browseEndpoint": {"browseId": "UCOgpDEqq8slB7_y7SIKEUXw"}}}]}
              }}]}}}}],
              "secondaryContents": {"sectionListRenderer": {"contents": [{"musicShelfRenderer": {
                "contents": [{"musicMultiRowListItemRenderer": {
                  "onTap": {"watchEndpoint": {"videoId": "40xNlK155HA", "watchEndpointMusicSupportedConfigs": {
                    "watchEndpointMusicConfig": {"musicVideoType": "MUSIC_VIDEO_TYPE_PODCAST_EPISODE"}}}},
                  "title": {"runs": [{"text": "Episode"}]}
                }}],
                "continuations": [{"nextContinuationData": {"continuation": "next-page"}}]
              }}]}}
            }}}
            """.trimIndent()
        val page = assertNotNull(YouTubePodcastParser.parsePodcast(Json.decodeFromString(visible), "MPSPshow", emptyList()))
        assertEquals("Propaganda", page.podcast.title)
        assertEquals("The Square Ball", page.podcast.author)
        assertEquals(listOf("40xNlK155HA"), page.episodes.map { it.id })
        assertEquals(listOf("next-page"), page.continuations)
    }

    @Test
    fun parsesSecondaryShelfMultiRowEpisodesWithoutARepositoryOrSession() {
        val response =
            Json
                .parseToJsonElement(
                    """
                    {
                      "contents": {
                        "twoColumnBrowseResultsRenderer": {
                          "secondaryContents": {
                            "sectionListRenderer": {
                              "contents": [{
                                "musicShelfRenderer": {
                                  "contents": [{
                                    "musicMultiRowListItemRenderer": {
                                      "onTap": {"watchEndpoint": {"videoId": "episode-one"}},
                                      "title": {"runs": [{"text": "Episode one"}]},
                                      "secondSubtitle": {"runs": [{"text": "Podcast creator", "navigationEndpoint": {"browseEndpoint": {"browseId": "UCcreator"}}}]},
                                      "fixedColumns": [{"musicResponsiveListItemFixedColumnRenderer": {"text": {"runs": [{"text": "1:02"}]}}}]
                                    }
                                  }]
                                }
                              }]
                            }
                          }
                        }
                      }
                    }
                    """.trimIndent(),
                ).jsonObject

        val episode = YouTubePodcastEpisodeParser.parseNewPodcastEpisodes(response).single()
        assertEquals("episode-one", episode.id)
        assertEquals("Episode one", episode.title)
        assertEquals("Podcast creator", episode.artists.single().name)
        assertEquals(62L, episode.duration)
        assertEquals("MUSIC_VIDEO_TYPE_PODCAST_EPISODE", episode.musicVideoType)
    }

    @Test
    fun parsesMultiRowClockDurationWithOrWithoutAProgressSeparator() {
        for (durationText in listOf(
            """{"runs": [{"text": "1:02:03"}]}""",
            """{"runs": [{"text": " • "}, {"text": "1:02:03"}]}""",
            """{"runs": [{"text": " · "}, {"text": "1:02:03"}]}""",
            """{"simpleText": "1:02:03"}""",
            """{"simpleText": " • 1:02:03"}""",
            """{"simpleText": " · 1:02:03"}""",
        )) {
            val item =
                Json
                    .parseToJsonElement(
                        """
                        {"musicMultiRowListItemRenderer": {
                          "onTap": {"watchEndpoint": {"videoId": "ep", "watchEndpointMusicSupportedConfigs": {"watchEndpointMusicConfig": {"musicVideoType": "MUSIC_VIDEO_TYPE_PODCAST_EPISODE"}}}},
                          "title": {"runs": [{"text": "Episode"}]},
                          "playbackProgress": {"musicPlaybackProgressRenderer": {"durationText": $durationText}}
                        }}
                        """.trimIndent(),
                    ).jsonObject

            val episode = YouTubeResponseParser.parseItem(item) as EpisodeItem
            assertEquals(3723L, episode.duration)
            assertEquals("1:02:03", episode.durationText)
        }
    }

    @Test
    fun preservesLocalizedEpisodeMetadataFromRunsAndSimpleText() {
        for ((subtitle, duration) in listOf(
            "4,9 k vues • il y a 4 jours" to "1 heure 18 minutes",
            "4.900 Aufrufe • vor 4 Tagen" to "1 Std. 18 Min.",
            "4日前" to "1時間18分",
            "قبل ٤ أيام" to "ساعة و١٨ دقيقة",
        )) {
            for (simpleText in listOf(false, true)) {
                val episode = parseEpisodeMetadata(subtitle, " • $duration", simpleText)

                assertEquals(subtitle, episode.subtitle)
                assertEquals(duration, episode.durationText)
                assertNull(episode.duration)
            }
        }
    }

    @Test
    fun parsesNumericDurationWithoutReplacingSuppliedDisplayText() {
        for (simpleText in listOf(false, true)) {
            val episode = parseEpisodeMetadata("4.9K views • 4d ago", " · 1 hr 18 min", simpleText)

            assertEquals("4.9K views • 4d ago", episode.subtitle)
            assertEquals("1 hr 18 min", episode.durationText)
            assertEquals(4680L, episode.duration)
        }
    }

    @Test
    fun parsesSecondsInEpisodeDurationLabels() {
        for ((label, seconds) in listOf("45 seconds" to 45L, "2 min 8 sec" to 128L, "1 hr 3 secs" to 3603L)) {
            for (simpleText in listOf(false, true)) {
                val episode = parseEpisodeMetadata("4.9K views • 4d ago", " · $label", simpleText)

                assertEquals(label, episode.durationText)
                assertEquals(seconds, episode.duration)
                assertEquals("4d ago", episode.publishDateText)
            }
        }
    }

    @Test
    fun ignoresEmptyMetadataAndKeepsFixedColumnDuration() {
        for (simpleText in listOf(false, true)) {
            val episode = parseEpisodeMetadata("  ", " • ", simpleText, fixedDuration = "1:02")

            assertNull(episode.subtitle)
            assertNull(episode.durationText)
            assertEquals(62L, episode.duration)
        }
    }

    @Test
    fun retainsLocalizedDurationAlongsideNumericFallback() {
        val episode = parseEpisodeMetadata("4日前", "1時間18分", simpleText = true, fixedDuration = "1:18:00")

        assertEquals("1時間18分", episode.durationText)
        assertEquals(4680L, episode.duration)
    }

    private fun parseEpisodeMetadata(
        subtitle: String,
        duration: String,
        simpleText: Boolean,
        fixedDuration: String? = null,
    ): EpisodeItem {
        fun text(value: String): String =
            if (simpleText) {
                """{"simpleText": ${JsonPrimitive(value)}}"""
            } else {
                """{"runs": [{"text": ${JsonPrimitive(value)}}]}"""
            }

        val item =
            Json
                .parseToJsonElement(
                    """
                    {"musicMultiRowListItemRenderer": {
                      "onTap": {"watchEndpoint": {"videoId": "ep", "watchEndpointMusicSupportedConfigs": {"watchEndpointMusicConfig": {"musicVideoType": "MUSIC_VIDEO_TYPE_PODCAST_EPISODE"}}}},
                      "title": {"runs": [{"text": "Episode"}]},
                      "subtitle": ${text(subtitle)},
                      "playbackProgress": {"musicPlaybackProgressRenderer": {"durationText": ${text(duration)}}},
                      "fixedColumns": [{"musicResponsiveListItemFixedColumnRenderer": {"text": ${text(fixedDuration.orEmpty())}}}]
                    }}
                    """.trimIndent(),
                ).jsonObject

        return YouTubeResponseParser.parseItem(item) as EpisodeItem
    }

    @Test
    fun parsesEpisodeDescriptionFromMultiRow() {
        val item =
            Json
                .parseToJsonElement(
                    """
                    {"musicMultiRowListItemRenderer": {
                      "onTap": {"watchEndpoint": {"videoId": "ep", "watchEndpointMusicSupportedConfigs": {"watchEndpointMusicConfig": {"musicVideoType": "MUSIC_VIDEO_TYPE_PODCAST_EPISODE"}}}},
                      "title": {"runs": [{"text": "Episode"}]},
                      "subtitle": {"runs": [{"text": "4.9K views"}, {"text": " • "}, {"text": "4d ago"}]},
                      "playbackProgress": {"musicPlaybackProgressRenderer": {"durationText": {"runs": [{"text": " • "}, {"text": "1 hr 18 min"}]}}},
                      "description": {"runs": [{"text": "Hello "}, {"text": "world"}]}
                    }}
                    """.trimIndent(),
                ).jsonObject
        val episode = YouTubeResponseParser.parseItem(item) as EpisodeItem
        assertEquals("Hello world", episode.description)
        assertEquals("4.9K views", episode.viewCountText)
        assertEquals("4d ago", episode.publishDateText)
        assertEquals(4680L, episode.duration)
    }

    @Test
    fun parsesAccountPlaybackProgress() {
        for ((progress, expected) in listOf(
            """{"playbackProgressPercentage": 100, "durationText": {"runs": [{"text": "16 min"}]}}""" to 100,
            """{"playbackProgressPercentage": 59, "durationText": {"runs": [{"text": "16 min"}]}}""" to 59,
            """{"durationText": {"runs": [{"text": "16 min"}]}}""" to null,
        )) {
            val item =
                Json
                    .parseToJsonElement(
                        """
                        {"musicMultiRowListItemRenderer": {
                          "onTap": {"watchEndpoint": {"videoId": "ep", "watchEndpointMusicSupportedConfigs": {"watchEndpointMusicConfig": {"musicVideoType": "MUSIC_VIDEO_TYPE_PODCAST_EPISODE"}}}},
                          "title": {"runs": [{"text": "Episode"}]},
                          "playbackProgress": {"musicPlaybackProgressRenderer": $progress}
                        }}
                        """.trimIndent(),
                    ).jsonObject
            val episode = YouTubeResponseParser.parseItem(item) as EpisodeItem
            assertEquals(expected, episode.playbackProgressPercent)
            assertEquals(expected, episode.toSongItem().playbackProgressPercent)
            assertEquals(960L, episode.duration)
        }
    }

    @Test
    fun parsesMarkPlayedFeedbackTokensFromEpisodeMenu() {
        val item =
            Json
                .parseToJsonElement(
                    """
                    {"musicMultiRowListItemRenderer": {
                      "onTap": {"watchEndpoint": {"videoId": "ep", "watchEndpointMusicSupportedConfigs": {"watchEndpointMusicConfig": {"musicVideoType": "MUSIC_VIDEO_TYPE_PODCAST_EPISODE"}}}},
                      "title": {"runs": [{"text": "Episode"}]},
                      "menu": {"menuRenderer": {"items": [
                        {"toggleMenuServiceItemRenderer": {
                          "defaultText": {"runs": [{"text": "Save to library"}]},
                          "defaultIcon": {"iconType": "BOOKMARK_BORDER"},
                          "defaultServiceEndpoint": {"feedbackEndpoint": {"feedbackToken": "save"}},
                          "toggledText": {"runs": [{"text": "Remove from library"}]},
                          "toggledIcon": {"iconType": "BOOKMARK"},
                          "toggledServiceEndpoint": {"feedbackEndpoint": {"feedbackToken": "unsave"}},
                          "isToggled": false
                        }},
                        {"toggleMenuServiceItemRenderer": {
                          "defaultText": {"runs": [{"text": "Mark as played"}]},
                          "defaultIcon": {"iconType": "CHECK"},
                          "defaultServiceEndpoint": {"feedbackEndpoint": {"feedbackToken": "mark-played"}},
                          "toggledText": {"runs": [{"text": "Mark as unplayed"}]},
                          "toggledIcon": {"iconType": "ARROW_UNDO"},
                          "toggledServiceEndpoint": {"feedbackEndpoint": {"feedbackToken": "mark-unplayed"}},
                          "isToggled": true
                        }}
                      ]}}
                    }}
                    """.trimIndent(),
                ).jsonObject
        val episode = YouTubeResponseParser.parseItem(item) as EpisodeItem
        assertEquals("mark-played", episode.markPlayedToken)
        assertEquals("mark-unplayed", episode.markUnplayedToken)
        assertEquals(true, episode.markedPlayed)
        assertEquals(true, episode.isPlayed)
    }

    @Test
    fun parsesWatchResumePointWithoutChangingEpisodeId() {
        val renderer = """{
            "onTap": {"watchEndpoint": {"videoId": "episode-id", "startTimeSeconds": 2813,
                "watchEndpointMusicSupportedConfigs": {"watchEndpointMusicConfig": {"musicVideoType": "MUSIC_VIDEO_TYPE_PODCAST_EPISODE"}}}},
            "title": {"runs": [{"text": "Episode"}]},
            "playbackProgress": {"musicPlaybackProgressRenderer": {"playbackProgressPercentage": 39,
                "durationText": {"runs": [{"text": "2 hr"}]}}}
        }"""
        for (wrapper in listOf("musicMultiRowListItemRenderer", "musicTwoRowItemRenderer")) {
            val item = Json.parseToJsonElement("{\"$wrapper\":$renderer}").jsonObject
            val episode = YouTubeResponseParser.parseItem(item) as EpisodeItem
            val song = episode.toSongItem()
            assertEquals("episode-id", song.id)
            assertEquals(2_813_000L, song.playbackPositionMs)
            assertEquals(39, song.playbackProgressPercent)
        }
    }

    @Test
    fun fallbackEpisodeParserPreservesCreatorsNamedPodcastOrEpisode() {
        fun parseFallbackCreator(subtitleRuns: String): ArtistTiny {
            val response =
                Json
                    .parseToJsonElement(
                        """
                        {
                          "contents": {
                            "twoColumnBrowseResultsRenderer": {
                              "secondaryContents": {
                                "sectionListRenderer": {
                                  "contents": [{
                                    "musicShelfRenderer": {
                                      "contents": [{
                                        "musicMultiRowListItemRenderer": {
                                          "videoId": "ep-fallback",
                                          "title": {"runs": [{"text": "Episode title"}]},
                                          "secondSubtitle": {"runs": [$subtitleRuns]}
                                        }
                                      }]
                                    }
                                  }]
                                }
                              }
                            }
                          }
                        }
                        """.trimIndent(),
                    ).jsonObject
            val episode = YouTubePodcastEpisodeParser.parseNewPodcastEpisodes(response).single()
            assertEquals("ep-fallback", episode.id)
            return episode.artists.single()
        }

        for (creatorName in listOf("Podcast", "Episode")) {
            val linked =
                parseFallbackCreator(
                    """
                    {"text": "Episode"}, {"text": " • "}, {"text": "Podcast"}, {"text": " • "},
                    {"text": "$creatorName", "navigationEndpoint": {"browseEndpoint": {"browseId": "UCcreator"}}}
                    """,
                )
            assertEquals(ArtistTiny("UCcreator", creatorName), linked)

            val unlinkedAfterLabel =
                parseFallbackCreator(
                    """{"text": "Episode"}, {"text": " • "}, {"text": "Jan 1"}, {"text": " • "}, {"text": "$creatorName"}""",
                )
            assertEquals(ArtistTiny(null, creatorName), unlinkedAfterLabel)

            val soleUnlinked = parseFallbackCreator("""{"text": "$creatorName"}""")
            assertEquals(ArtistTiny(null, creatorName), soleUnlinked)
        }
    }
}
