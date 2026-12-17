package com.metrolist.shared.api

import com.metrolist.shared.model.ArtistItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class YouTubeSearchParserTest {
    @Test
    fun findsArtistRowsNestedInsideCarouselShelves() {
        val response =
            Json.parseToJsonElement(
                """
                {
                  "contents": {
                    "tabbedSearchResultsRenderer": {
                      "tabs": [
                        {
                          "tabRenderer": {
                            "selected": true,
                            "content": {
                              "sectionListRenderer": {
                                "contents": [
                                  {
                                    "musicCarouselShelfRenderer": {
                                      "header": {
                                        "musicCarouselShelfBasicHeaderRenderer": {
                                          "title": { "runs": [{ "text": "Artists" }] }
                                        }
                                      },
                                      "contents": [
                                        {
                                          "musicResponsiveListItemRenderer": {
                                            "flexColumns": [
                                              {
                                                "musicResponsiveListItemFlexColumnRenderer": {
                                                  "text": { "runs": [{ "text": "בן אליגון" }] }
                                                }
                                              }
                                            ],
                                            "navigationEndpoint": {
                                              "browseEndpoint": {
                                                "browseId": "UCbenaligon",
                                                "browseEndpointContextSupportedConfigs": {
                                                  "browseEndpointContextMusicConfig": {
                                                    "pageType": "MUSIC_PAGE_TYPE_ARTIST"
                                                  }
                                                }
                                              }
                                            },
                                            "thumbnail": {
                                              "musicThumbnailRenderer": {
                                                "thumbnail": {
                                                  "thumbnails": [
                                                    { "url": "https://example.com/artist.jpg" }
                                                  ]
                                                }
                                              }
                                            }
                                          }
                                        }
                                      ]
                                    }
                                  }
                                ]
                              }
                            }
                          }
                        }
                      ]
                    }
                  }
                }
                """.trimIndent(),
            ).jsonObject

        val items = YouTubeSearchParser.parseSearchResponse(response)
        val artist = assertIs<ArtistItem>(items.single())

        assertEquals("בן אליגון", artist.title)
        assertEquals("UCbenaligon", artist.id)
    }
}
