package com.metrolist.shared.api

import com.metrolist.shared.model.ArtistItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class SearchSummaryTypeLabelTest {
    @Test
    fun userChannelProfileRowsAreParsedAsArtists() {
        val response =
            Json.parseToJsonElement(
                """{
                  "contents": {
                    "tabbedSearchResultsRenderer": {
                      "tabs": [{
                        "tabRenderer": {
                          "content": {
                            "sectionListRenderer": {
                              "contents": [{
                                "itemSectionRenderer": {
                                  "contents": [{
                                    "musicResponsiveListItemRenderer": {
                                      "flexColumns": [{
                                        "musicResponsiveListItemFlexColumnRenderer": {
                                          "text": {"runs": [{"text": "בן אליגון"}]}
                                        }
                                      }, {
                                        "musicResponsiveListItemFlexColumnRenderer": {
                                          "text": {"runs": [{"text": "Profile"}]}
                                        }
                                      }],
                                      "navigationEndpoint": {
                                        "browseEndpoint": {
                                          "browseId": "UCprofile123",
                                          "browseEndpointContextSupportedConfigs": {
                                            "browseEndpointContextMusicConfig": {
                                              "pageType": "MUSIC_PAGE_TYPE_USER_CHANNEL"
                                            }
                                          }
                                        }
                                      }
                                    }
                                  }]
                                }
                              }]
                            }
                          }
                        }
                      }]
                    }
                  }
                }""",
            ).jsonObject

        val item = YouTubeSearchParser.parseSearchResponse(response).single()
        val artist = assertIs<ArtistItem>(item)
        assertEquals("UCprofile123", artist.id)
        assertEquals("בן אליגון", artist.title)
    }

    @Test
    fun profileTypeLabelsMapToTheLegacyProfilesSection() {
        assertEquals("Profiles", searchSummaryTitleForTypeLabel("Profile"))
        assertEquals("Profiles", searchSummaryTitleForTypeLabel("profile"))
    }

    @Test
    fun otherSearchCategoryLabelsRemainUnchanged() {
        assertEquals("Artists", searchSummaryTitleForTypeLabel("Artists"))
    }
}
