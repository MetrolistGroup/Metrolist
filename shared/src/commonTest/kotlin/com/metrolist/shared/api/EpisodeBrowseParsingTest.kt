package com.metrolist.shared.api

import com.metrolist.innertubex.InnerTube
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.EpisodeItem
import com.metrolist.shared.model.PodcastItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.model.toSongItem
import com.metrolist.shared.settings.Settings
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EpisodeBrowseParsingTest {
    @Test
    fun episodeDetailTilesProducePlayableEpisodesInsteadOfBrowsePages() {
        for (pageType in listOf("MUSIC_PAGE_TYPE_NON_MUSIC_AUDIO_TRACK_PAGE", "MUSIC_PAGE_TYPE_PODCAST_EPISODE_DETAIL_PAGE", "")) {
            for (responsive in listOf(false, true)) {
                val episode = assertIs<EpisodeItem>(parseEpisode(pageType, responsive))

                assertEquals("episode-one", episode.id)
                assertEquals("Episode one", episode.title)
                assertEquals(ArtistTiny("UCcreator", "Creator"), episode.author)
                assertEquals(3723L, episode.duration)
                val song = episode.toSongItem()
                assertEquals("episode-one", song.id)
                assertTrue(song.isPodcast)
            }
        }
    }

    @Test
    fun episodeDetailRowsWithWatchEndpointsKeepTheirEpisodeTypeAndOccurrence() {
        for (pageType in listOf("MUSIC_PAGE_TYPE_NON_MUSIC_AUDIO_TRACK_PAGE", "")) {
            val episode =
                assertIs<EpisodeItem>(
                    parseEpisode(pageType, responsive = true, playable = true),
                )

            assertEquals("episode-one", episode.id)
            assertEquals("saved-entry", episode.playlistSetVideoId)
            assertEquals("MPSPshow", episode.podcastId)
            assertTrue(episode.toSongItem().isPodcast)
        }
    }

    @Test
    fun homeEpisodeTilesRetainTheirParentShowForLocalHiding() {
        for (responsive in listOf(false, true)) {
            for (playable in listOf(false, true)) {
                val episode = assertIs<EpisodeItem>(parseEpisode("MUSIC_PAGE_TYPE_PODCAST_EPISODE_DETAIL_PAGE", responsive, playable))
                assertEquals("Episode one", episode.title)
                assertEquals(ArtistTiny("UCcreator", "Creator"), episode.author)
                assertEquals("MPSPshow", episode.podcastId)
                assertEquals("MPSPshow", episode.toSongItem().podcastId)
            }
        }
        val multiRow =
            Json
                .parseToJsonElement(
                    """{"musicMultiRowListItemRenderer": {
                  "title": {"runs": [{"text": "Episode"}]},
                  "onTap": {"watchEndpoint": {"videoId": "episode", "watchEndpointMusicSupportedConfigs": {
                    "watchEndpointMusicConfig": {"musicVideoType": "MUSIC_VIDEO_TYPE_PODCAST_EPISODE"}
                  }}},
                  "secondSubtitle": {"runs": [{"text": "Show", "navigationEndpoint": {"browseEndpoint": {"browseId": "MPSPshow"}}}]}
                }}""",
                ).jsonObject
        val parsedMultiRow = assertIs<EpisodeItem>(YouTubeItemParser.parseItem(multiRow))
        assertEquals("MPSPshow", parsedMultiRow.podcastId)
        assertNull(parsedMultiRow.author?.id)
    }

    @Test
    fun episodeConversionClearsPodcastAuthorIdWhilePreservingPodcastId() {
        val song =
            EpisodeItem(
                id = "ep-1",
                title = "Episode",
                thumbnail = null,
                author = ArtistTiny("MPSPshow", "Show"),
                podcastId = null,
            ).toSongItem()

        assertEquals("Show", song.artists.single().name)
        assertNull(song.artists.single().id)
        assertEquals("MPSPshow", song.podcastId)
        assertEquals("MPSPshow", song.album?.id)
    }

    @Test
    fun unlinkedEpisodeCreatorPreservedWhenLinkedShowIsPresent() {
        val withCreatorAndShow =
            Json
                .parseToJsonElement(
                    """
                    {
                      "musicResponsiveListItemRenderer": {
                        "flexColumns": [
                          {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Episode title"}]}}},
                          {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [
                            {"text": "Episode"},
                            {"text": " • "},
                            {"text": "Jan 1"},
                            {"text": " • "},
                            {"text": "45 min"},
                            {"text": " • "},
                            {"text": "Creator"},
                            {"text": " • "},
                            {"text": "Show", "navigationEndpoint": {"browseEndpoint": {"browseId": "MPSPshow"}}}
                          ]}}}
                        ],
                        "navigationEndpoint": {"browseEndpoint": {
                          "browseId": "MPEDep-creator",
                          "browseEndpointContextSupportedConfigs": {
                            "browseEndpointContextMusicConfig": {"pageType": "MUSIC_PAGE_TYPE_PODCAST_EPISODE_DETAIL_PAGE"}
                          }
                        }}
                      }
                    }
                    """.trimIndent(),
                ).jsonObject
        val parsed = assertIs<EpisodeItem>(YouTubeItemParser.parseItem(withCreatorAndShow))
        assertEquals("Creator", parsed.author?.name)
        assertNull(parsed.author?.id)
        assertEquals("MPSPshow", parsed.podcastId)
        assertEquals(2700L, parsed.duration)

        val noDateEpisode =
            Json
                .parseToJsonElement(
                    """
                    {
                      "musicResponsiveListItemRenderer": {
                        "flexColumns": [
                          {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Episode title"}]}}},
                          {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [
                            {"text": "Episode"},
                            {"text": " • "},
                            {"text": "45 min"},
                            {"text": " • "},
                            {"text": "Creator"}
                          ]}}}
                        ],
                        "playlistItemData": {"videoId": "ep-nodate"},
                        "navigationEndpoint": {"browseEndpoint": {"browseId": "MPEDep-nodate"}}
                      }
                    }
                    """.trimIndent(),
                ).jsonObject
        val parsedNoDate = assertIs<EpisodeItem>(YouTubeItemParser.parseItem(noDateEpisode))
        assertEquals("Creator", parsedNoDate.author?.name)
        assertNull(parsedNoDate.author?.id)
        assertEquals(2700L, parsedNoDate.duration)

        val creatorNamedEpisode =
            Json
                .parseToJsonElement(
                    """
                    {
                      "musicResponsiveListItemRenderer": {
                        "flexColumns": [
                          {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Episode title"}]}}},
                          {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [
                            {"text": "Episode"},
                            {"text": " • "},
                            {"text": "Episode"}
                          ]}}}
                        ],
                        "navigationEndpoint": {"browseEndpoint": {
                          "browseId": "MPEDep-named",
                          "browseEndpointContextSupportedConfigs": {
                            "browseEndpointContextMusicConfig": {"pageType": "MUSIC_PAGE_TYPE_PODCAST_EPISODE_DETAIL_PAGE"}
                          }
                        }}
                      }
                    }
                    """.trimIndent(),
                ).jsonObject
        val parsedNamed = assertIs<EpisodeItem>(YouTubeItemParser.parseItem(creatorNamedEpisode))
        assertEquals("Episode", parsedNamed.author?.name)
        assertNull(parsedNamed.author?.id)

        val podcastWithEpisodeCountOnly =
            Json
                .parseToJsonElement(
                    """
                    {
                      "musicResponsiveListItemRenderer": {
                        "flexColumns": [
                          {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Show title"}]}}},
                          {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [
                            {"text": "Podcast"},
                            {"text": " • "},
                            {"text": "24 episodes"}
                          ]}}}
                        ],
                        "navigationEndpoint": {"browseEndpoint": {
                          "browseId": "MPSPshow-count",
                          "browseEndpointContextSupportedConfigs": {
                            "browseEndpointContextMusicConfig": {"pageType": "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE"}
                          }
                        }}
                      }
                    }
                    """.trimIndent(),
                ).jsonObject
        val parsedPodcast = assertIs<PodcastItem>(YouTubeItemParser.parseItem(podcastWithEpisodeCountOnly))
        assertNull(parsedPodcast.author)
        assertEquals("24 episodes", parsedPodcast.episodeCount)
    }

    @Test
    fun playableMpedRowsPreserveCreatorNamesAndViewCount() {
        for (creatorName in listOf("24 Hours", "Episode", "Podcast")) {
            val row =
                Json
                    .parseToJsonElement(
                        """
                        {
                          "musicResponsiveListItemRenderer": {
                            "flexColumns": [
                              {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Episode title"}]}}},
                              {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "$creatorName"}]}}}
                            ],
                            "playlistItemData": {"videoId": "ep-unflagged"},
                            "navigationEndpoint": {"browseEndpoint": {"browseId": "MPEDep-unflagged"}}
                          }
                        }
                        """.trimIndent(),
                    ).jsonObject
            val episode = assertIs<EpisodeItem>(YouTubeItemParser.parseItem(row))
            assertEquals("ep-unflagged", episode.id)
            assertEquals(creatorName, episode.author?.name)
            assertNull(episode.author?.id)
            assertNull(episode.duration)
        }

        val withViews =
            Json
                .parseToJsonElement(
                    """
                    {
                      "musicResponsiveListItemRenderer": {
                        "flexColumns": [
                          {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Episode title"}]}}},
                          {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [
                            {"text": "Creator"},
                            {"text": " • "},
                            {"text": "1K views"}
                          ]}}}
                        ],
                        "playlistItemData": {"videoId": "ep-views"},
                        "navigationEndpoint": {"browseEndpoint": {"browseId": "MPEDep-views"}}
                      }
                    }
                    """.trimIndent(),
                ).jsonObject
        val episodeWithViews = assertIs<EpisodeItem>(YouTubeItemParser.parseItem(withViews))
        assertEquals("Creator", episodeWithViews.author?.name)
        assertEquals("1K views", episodeWithViews.viewCountText)

        val multiRowMped =
            Json
                .parseToJsonElement(
                    """
                    {
                      "musicMultiRowListItemRenderer": {
                        "title": {"runs": [{"text": "Multi-row episode"}]},
                        "onTap": {"watchEndpoint": {"videoId": "ep-multi-mped"}},
                        "navigationEndpoint": {"browseEndpoint": {"browseId": "MPEDep-multi-mped"}},
                        "secondSubtitle": {"runs": [
                          {"text": "Creator"},
                          {"text": " • "},
                          {"text": "1K views"},
                          {"text": " • "},
                          {"text": "Show", "navigationEndpoint": {"browseEndpoint": {"browseId": "MPSPshow"}}}
                        ]}
                      }
                    }
                    """.trimIndent(),
                ).jsonObject
        val parsedMultiRow = assertIs<EpisodeItem>(YouTubeItemParser.parseItem(multiRowMped))
        assertEquals("ep-multi-mped", parsedMultiRow.id)
        assertEquals("Creator", parsedMultiRow.author?.name)
        assertNull(parsedMultiRow.author?.id)
        assertEquals("1K views", parsedMultiRow.viewCountText)
        assertEquals("MPSPshow", parsedMultiRow.podcastId)
    }

    @Test
    fun podcastCardShelfPreservesAuthorOnlySubtitle() {
        val authorOnlyCard =
            Json
                .parseToJsonElement(
                    """
                    {
                      "title": {"runs": [{"text": "Show Title", "navigationEndpoint": {"browseEndpoint": {"browseId": "MPSPshow"}}}]},
                      "subtitle": {"runs": [{"text": "Unlinked Creator"}]}
                    }
                    """.trimIndent(),
                ).jsonObject
        val parsedWithAuthor = assertIs<PodcastItem>(YouTubeSearchParser.parseCardShelfItem(authorOnlyCard))
        assertEquals("MPSPshow", parsedWithAuthor.id)
        assertEquals("Unlinked Creator", parsedWithAuthor.author)

        val numericAuthorCard =
            Json
                .parseToJsonElement(
                    """
                    {
                      "title": {"runs": [{"text": "Show Title", "navigationEndpoint": {"browseEndpoint": {"browseId": "MPSPshow"}}}]},
                      "subtitle": {"runs": [{"text": "24 Hours"}]}
                    }
                    """.trimIndent(),
                ).jsonObject
        val parsedNumericAuthor = assertIs<PodcastItem>(YouTubeSearchParser.parseCardShelfItem(numericAuthorCard))
        assertEquals("24 Hours", parsedNumericAuthor.author)
        assertNull(parsedNumericAuthor.episodeCount)

        val typeOnlyCard =
            Json
                .parseToJsonElement(
                    """
                    {
                      "title": {"runs": [{"text": "Show Title", "navigationEndpoint": {"browseEndpoint": {"browseId": "MPSPshow"}}}]},
                      "subtitle": {"runs": [{"text": "Podcast"}]}
                    }
                    """.trimIndent(),
                ).jsonObject
        val parsedTypeOnly = assertIs<PodcastItem>(YouTubeSearchParser.parseCardShelfItem(typeOnlyCard))
        assertEquals("MPSPshow", parsedTypeOnly.id)
        assertNull(parsedTypeOnly.author)
    }

    @Test
    fun topResultPodcastCardEnrichesRelatedEpisodesWithoutExposingPodcastIdAsArtist() =
        runTest {
            val previousSettings = Settings.sharedOverrideForTest()
            Settings.replaceSharedForTest(Settings(MapSettings()))
            val client =
                HttpClient(
                    MockEngine {
                        respond(
                            """
                            {
                              "contents": {
                                "sectionListRenderer": {
                                  "contents": [
                                    {
                                      "musicCardShelfRenderer": {
                                        "title": {"runs": [{"text": "Show Title", "navigationEndpoint": {"browseEndpoint": {"browseId": "MPSPshow"}}}]},
                                        "subtitle": {"runs": [{"text": "Podcast"}]},
                                        "contents": [
                                          {
                                            "musicResponsiveListItemRenderer": {
                                              "flexColumns": [
                                                {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Ep without author"}]}}}
                                              ],
                                              "navigationEndpoint": {"browseEndpoint": {
                                                "browseId": "MPEDep1",
                                                "browseEndpointContextSupportedConfigs": {
                                                  "browseEndpointContextMusicConfig": {"pageType": "MUSIC_PAGE_TYPE_PODCAST_EPISODE_DETAIL_PAGE"}
                                                }
                                              }}
                                            }
                                          },
                                          {
                                            "musicResponsiveListItemRenderer": {
                                              "flexColumns": [
                                                {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [{"text": "Ep with author"}]}}},
                                                {"musicResponsiveListItemFlexColumnRenderer": {"text": {"runs": [
                                                  {"text": "Guest Host", "navigationEndpoint": {"browseEndpoint": {"browseId": "UCguest"}}}
                                                ]}}}
                                              ],
                                              "navigationEndpoint": {"browseEndpoint": {
                                                "browseId": "MPEDep2",
                                                "browseEndpointContextSupportedConfigs": {
                                                  "browseEndpointContextMusicConfig": {"pageType": "MUSIC_PAGE_TYPE_PODCAST_EPISODE_DETAIL_PAGE"}
                                                }
                                              }}
                                            }
                                          }
                                        ]
                                      }
                                    }
                                  ]
                                }
                              }
                            }
                            """.trimIndent(),
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    },
                ) { install(ContentNegotiation) { json() } }
            val tube = InnerTube(client, retryDelay = {})
            try {
                val summary = YouTubeSearchOperations(tube).getSearchSummary("show", recordSearchHistory = false)
                val topItems = summary!!.summaries.single().items
                assertIs<PodcastItem>(topItems[0])
                val ep1 = assertIs<EpisodeItem>(topItems[1])
                assertEquals("Show Title", ep1.author?.name)
                assertNull(ep1.author?.id)
                assertEquals("MPSPshow", ep1.podcastId)

                val ep2 = assertIs<EpisodeItem>(topItems[2])
                assertEquals(ArtistTiny("UCguest", "Guest Host"), ep2.author)
                assertEquals("MPSPshow", ep2.podcastId)
            } finally {
                tube.close()
                client.close()
                Settings.replaceSharedForTest(previousSettings)
            }
        }

    private fun parseEpisode(
        pageType: String,
        responsive: Boolean,
        playable: Boolean = false,
    ): YTItem? {
        val title = Json.parseToJsonElement("""{"runs":[{"text":"Episode one"}]}""")
        val subtitle =
            Json.parseToJsonElement(
                """{"runs":[
                  {"text":"Creator","navigationEndpoint":{"browseEndpoint":{"browseId":"UCcreator"}}},
                  {"text":" • "},{"text":"1:02:03"},
                  {"text":" • "},{"text":"Show","navigationEndpoint":{"browseEndpoint":{"browseId":"MPSPshow"}}}
                ]}""",
            )
        val renderer =
            buildJsonObject {
                put(
                    "navigationEndpoint",
                    Json.parseToJsonElement(
                        """{"browseEndpoint":{
                          "browseId":"MPEDepisode-one",
                          "browseEndpointContextSupportedConfigs":{
                            "browseEndpointContextMusicConfig":{"pageType":"$pageType"}
                          }
                        }}""",
                    ),
                )
                if (playable) {
                    if (responsive) {
                        put(
                            "playlistItemData",
                            Json.parseToJsonElement("""{"videoId":"episode-one","playlistSetVideoId":"saved-entry"}"""),
                        )
                    } else {
                        put(
                            "navigationEndpoint",
                            Json.parseToJsonElement(
                                """{"watchEndpoint": {
                                  "videoId": "episode-one",
                                  "watchEndpointMusicSupportedConfigs": {
                                    "watchEndpointMusicConfig": {"musicVideoType": "MUSIC_VIDEO_TYPE_PODCAST_EPISODE"}
                                  }
                                }}""",
                            ),
                        )
                    }
                }
                if (responsive) {
                    put(
                        "flexColumns",
                        Json.parseToJsonElement(
                            """[
                              {"musicResponsiveListItemFlexColumnRenderer":{"text":$title}},
                              {"musicResponsiveListItemFlexColumnRenderer":{"text":$subtitle}}
                            ]""",
                        ),
                    )
                } else {
                    put("title", title)
                    put("subtitle", subtitle)
                }
            }
        return YouTubeItemParser.parseItem(
            buildJsonObject {
                put(if (responsive) "musicResponsiveListItemRenderer" else "musicTwoRowItemRenderer", renderer)
            },
        )
    }
}
