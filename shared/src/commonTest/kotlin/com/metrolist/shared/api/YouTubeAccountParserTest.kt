package com.metrolist.shared.api

import com.metrolist.innertubex.InnerTube
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.settings.Settings
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YouTubeAccountParserTest {
    private val json = Json
    private var previousSettings: Settings? = null

    @BeforeTest
    fun setUp() {
        previousSettings = Settings.sharedOverrideForTest()
        Settings.replaceSharedForTest(Settings(MapSettings()))
    }

    @AfterTest
    fun tearDown() {
        Settings.replaceSharedForTest(previousSettings)
    }

    private val songRow =
        """{"musicResponsiveListItemRenderer":{
          "playlistItemData":{"videoId":"fixture-song"},
          "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Fixture song"}]}}}],
          "navigationEndpoint":{"watchEndpoint":{"videoId":"fixture-song"}}
        }}"""

    @Test
    fun historyReportAcceptsInitialVisitorButRejectsAnotherChannel() =
        runTest {
            val engine = MockEngine { respond("") }
            val client = HttpClient(engine)
            val tube = InnerTube(client, retryDelay = {})
            try {
                tube.replaceSession("SAPISID=test", null, "account", "0", true)
                val repository = YouTubeRepository(tube)
                val session = repository.playbackTrackingSession()

                suspend fun report() = repository.registerPlayback("https://s.youtube.com/api/stats/playback", "cpn", "0", null, session)
                tube.visitorData = "published-visitor"
                assertTrue(report())
                tube.replaceSession("SAPISID=test", "published-visitor", "account", "0", true, "other-page")
                assertFalse(report())
                assertEquals("published-visitor", engine.requestHistory.single().headers["X-Goog-Visitor-Id"])
            } finally {
                tube.close()
                client.close()
            }
        }

    @Test
    fun searchResultsSurviveBrandDiscoveryButRejectAnAccountSwitch() =
        runTest {
            for (recordHistory in listOf(false, true)) {
                for (switchAccount in listOf(false, true)) {
                    for (operation in 0..2) {
                        lateinit var tube: InnerTube
                        var changed = false
                        val client =
                            HttpClient(
                                MockEngine {
                                    if (!changed) {
                                        changed = true
                                        tube.replaceSession(
                                            "SAPISID=test",
                                            "visitor",
                                            if (switchAccount) "other" else "brand",
                                            "0",
                                            true,
                                            "page",
                                        )
                                    }
                                    respond(
                                        """{"contents":{"sectionListRenderer":{"contents":[
                              {"musicShelfRenderer":{"title":{"runs":[{"text":"Songs"}]},"contents":[$songRow]}}
                            ]}}}""",
                                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                                    )
                                },
                            ) { install(ContentNegotiation) { json() } }
                        tube = InnerTube(client, retryDelay = {}).apply { replaceSession("SAPISID=test", "visitor", "brand", "0", true) }
                        try {
                            val repository = YouTubeRepository(tube)

                            suspend fun results() =
                                when (operation) {
                                    0 -> {
                                        repository.search("fixture", recordSearchHistory = recordHistory)
                                    }

                                    1 -> {
                                        repository
                                            .getSearchSummary(
                                                "fixture",
                                                recordSearchHistory = recordHistory,
                                            ).summaries
                                            .flatMap { it.items }
                                    }

                                    else -> {
                                        repository.searchFiltered("fixture", SearchFilter.SONG, recordSearchHistory = recordHistory).items
                                    }
                                }
                            if (switchAccount && recordHistory) {
                                assertFailsWith<CancellationException> { results() }
                            } else {
                                assertEquals(listOf("fixture-song"), results().map { it.id })
                            }
                        } finally {
                            tube.close()
                            client.close()
                        }
                    }
                }
            }
        }

    @Test
    fun playlistSuggestionReloadSurvivesDiscoveryBeforeAndDuringTheRequest() =
        runTest {
            for (discoverDuringReload in listOf(false, true)) {
                lateinit var tube: InnerTube
                var reload = false
                val shelf = """{"contents":[$songRow],"continuations":[{"reloadContinuationData":{"continuation":"reload"}}]}"""
                val client =
                    HttpClient(
                        MockEngine {
                            if (reload && discoverDuringReload && tube.sessionSnapshot().delegatedSessionId == null) {
                                tube.replaceSession("SAPISID=test", "visitor", "brand", "0", true, "page")
                            }
                            respond(
                                if (reload) {
                                    """{"continuationContents":{"musicShelfContinuation":$shelf}}"""
                                } else {
                                    """{"contents":{"sectionListRenderer":{"contents":[{"musicShelfRenderer":$shelf}]}}}"""
                                },
                                headers = headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        },
                    ) { install(ContentNegotiation) { json() } }
                tube = InnerTube(client, retryDelay = {}).apply { replaceSession("SAPISID=test", "visitor", "brand", "0", true) }
                try {
                    val repository = YouTubeRepository(tube)
                    val previous = assertNotNull(repository.getPlaylistSuggestions("PLfixture"))
                    assertEquals(listOf("fixture-song"), previous.songs.map { it.id })
                    assertTrue(previous.canReload)
                    reload = true
                    if (!discoverDuringReload) tube.replaceSession("SAPISID=test", "visitor", "brand", "0", true, "page")
                    val next = assertNotNull(repository.getPlaylistSuggestions("PLfixture", previous))
                    assertEquals(listOf("fixture-song"), next.songs.map { it.id })
                    assertTrue(next.canReload)
                    tube.replaceSession("SAPISID=test", "visitor", "other", "0", true, "other-page")
                    assertFailsWith<CancellationException> { repository.getPlaylistSuggestions("PLfixture", next) }
                } finally {
                    tube.close()
                    client.close()
                }
            }
        }

    @Test
    fun musicResponsesReportAuthenticationWithoutMainAppWebContext() {
        // Reduced from signed-in and signed-out WEB_REMIX Home responses captured on 2026-11-25.
        for ((value, loggedOut) in listOf("0" to true, "1" to false)) {
            val response =
                json
                    .parseToJsonElement(
                        """{"responseContext":{"serviceTrackingParams":[
                      {"service":"GFEEDBACK","params":[{"key":"logged_in","value":"$value"}]},
                      {"service":"CSI","params":[{"key":"yt_li","value":"$value"}]}
                    ]}}""",
                    ).jsonObject
            assertEquals(loggedOut, response.isYouTubeLoggedOut())
        }
        assertFalse(json.parseToJsonElement("""{"responseContext":{}}""").jsonObject.isYouTubeLoggedOut())
        assertFalse(json.parseToJsonElement("""{"responseContext":{"serviceTrackingParams":[null]}}""").jsonObject.isYouTubeLoggedOut())
        assertTrue(
            json
                .parseToJsonElement("""{"responseContext":{"mainAppWebResponseContext":{"loggedOut":true}}}""")
                .jsonObject
                .isYouTubeLoggedOut(),
        )
    }

    @Test
    fun blankOptionalTokensDoNotMergeDifferentChannels() =
        runTest {
            val response =
                """
                {"actions":[{"updateChannelSwitcherPageAction":{"page":{"channelSwitcherPageRenderer":{"contents":[
                  {"accountItemRenderer":{
                    "accountName":{"runs":[{"text":"Personal"}]},"isSelected":true,
                    "serviceEndpoint":{"selectActiveIdentityEndpoint":{"supportedTokens":[
                      {"pageIdToken":{"pageId":""}},{"datasyncIdToken":{"datasyncIdToken":"||personal"}}
                    ]}}
                  }},
                  {"accountItemRenderer":{
                    "accountName":{"runs":[{"text":"Brand"}]},
                    "serviceEndpoint":{"selectActiveIdentityEndpoint":{"supportedTokens":[
                      {"pageIdToken":{"pageId":""}},{"datasyncIdToken":{"datasyncIdToken":"brand||personal"}}
                    ]}}
                  }}
                ]}}}}]}
                """.trimIndent()

            val accounts = parseAccountsListResponse(response)

            assertEquals(listOf("Personal", "Brand"), accounts.map { it.name })
            assertEquals(listOf("||personal", "brand||personal"), accounts.map { it.dataSyncId })

            for ((switchAccount, status) in listOf(
                false to HttpStatusCode.OK,
                true to HttpStatusCode.OK,
                false to HttpStatusCode.Unauthorized,
                true to HttpStatusCode.Unauthorized,
            )) {
                lateinit var tube: InnerTube
                val client =
                    HttpClient(
                        MockEngine {
                            tube.visitorData = "published-visitor"
                            if (switchAccount) tube.dataSyncId = "other-account"
                            respond(
                                if (status == HttpStatusCode.OK) response else "",
                                status = status,
                                headers = headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        },
                    ) { install(ContentNegotiation) { json() } }
                tube = InnerTube(client, retryDelay = {}).apply { replaceSession("SAPISID=test", null, "personal", "0", true) }
                try {
                    val repository = YouTubeRepository(tube)
                    if (switchAccount) {
                        assertFailsWith<CancellationException> {
                            repository.getAccountsList(publishExpiredSessionNotice = false)
                        }
                        assertEquals("other-account", tube.dataSyncId)
                        assertEquals("SAPISID=test", tube.cookie)
                    } else if (status == HttpStatusCode.Unauthorized) {
                        assertTrue(repository.getAccountsList(publishExpiredSessionNotice = false).isEmpty())
                        assertNull(tube.cookie)
                        assertNull(tube.dataSyncId)
                    } else {
                        val listed = repository.getAccountsList(publishExpiredSessionNotice = false)
                        assertEquals(listOf("Personal", "Brand"), listed.map { it.name })
                        assertEquals(listOf("||personal", "brand||personal"), listed.map { it.dataSyncId })
                    }
                } finally {
                    tube.close()
                    client.close()
                }
            }
        }

    @Test
    fun nullOrMalformedOptionalFieldsDoNotDiscardTheOtherChannels() {
        val accounts =
            parseAccountsListResponse(
                """
                {"contents":[
                  {"accountItem":null},
                  {"accountItemRenderer":{
                    "accountName":{"simpleText":"Personal"},"accountPhoto":null,"channelHandle":null,
                    "serviceEndpoint":{"selectActiveIdentityEndpoint":{"supportedTokens":[
                      null,{"pageIdToken":null},{"datasyncIdToken":{"datasyncIdToken":"||personal"}}
                    ]}}
                  }},
                  {"accountItemRenderer":{
                    "accountName":{"runs":[{"text":"Brand "},{"text":"channel"}]},"accountByline":[],
                    "serviceEndpoint":{"selectActiveIdentityEndpoint":{"supportedTokens":[
                      {"pageIdToken":{"pageId":"brand"}}
                    ]}}
                  }}
                ]}
                """.trimIndent(),
            )

        assertEquals(listOf("Personal", "Brand channel"), accounts.map { it.name })
        assertEquals("||personal", accounts.first().dataSyncId)
        assertEquals("brand", accounts.last().pageId)
    }

    @Test
    fun repeatedChannelsStillMergeWhenTheirOptionalTokensAreBlank() {
        val accounts =
            parseAccountsListResponse(
                """
                {"contents":[
                  {"accountItem":{"accountName":{"simpleText":"Personal"},"serviceEndpoint":{
                    "selectActiveIdentityEndpoint":{"supportedTokens":[{"pageIdToken":{"pageId":""}}]}
                  }}},
                  {"accountItemRenderer":{"accountName":{"simpleText":"Personal"}}},
                  {"accountItemRenderer":{"accountName":{"simpleText":"Brand"},"serviceEndpoint":{
                    "selectActiveIdentityEndpoint":{"supportedTokens":[{"datasyncIdToken":{"datasyncIdToken":""}}]}
                  }}}
                ]}
                """.trimIndent(),
            )

        assertEquals(listOf("Personal", "Brand"), accounts.map { it.name })
    }

    @Test
    fun accountMenuFallbackParsesProfileFields() {
        val response =
            json
                .parseToJsonElement(
                    """
                    {
                      "actions": [{
                        "openPopupAction": {"popup": {"multiPageMenuRenderer": {
                          "header": {"activeAccountHeaderRenderer": {
                            "accountName": {"runs": [{"text": "Music account"}]},
                            "email": {"runs": [{"text": "user@example.invalid"}]},
                            "channelHandle": {"runs": [{"text": "@music"}]},
                            "accountPhoto": {"thumbnails": [{"url": "small"}, {"url": "large"}]}
                          }}
                        }}}
                      }]
                    }
                    """.trimIndent(),
                ).jsonObject

        assertEquals(
            "Music account",
            response.parseAccountInfoFallback()?.name,
        )
        assertEquals("user@example.invalid", response.parseAccountInfoFallback()?.email)
        assertEquals("@music", response.parseAccountInfoFallback()?.channelHandle)
        assertEquals("large", response.parseAccountInfoFallback()?.thumbnailUrl)
    }

    @Test
    fun accountsListFallbackFindsPopupAndPageItems() {
        val response =
            json
                .parseToJsonElement(
                    """
                    {
                      "actions": [
                        {
                          "getMultiPageMenuAction": {
                            "menu": {
                              "multiPageMenuRenderer": {
                                "sections": [
                                  {
                                    "accountSectionListRenderer": {
                                      "contents": [
                                        {
                                          "accountItemSectionRenderer": {
                                            "contents": [
                                              {
                                                "accountItem": {
                                                  "accountName": {"simpleText": "Main"},
                                                  "isSelected": true,
                                                  "serviceEndpoint": {
                                                    "selectActiveIdentityEndpoint": {
                                                      "supportedTokens": [{"pageIdToken": {"pageId": "page-1"}}]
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
                                ]
                              }
                            }
                          }
                        },
                        {
                          "updateChannelSwitcherPageAction": {
                            "page": {
                              "channelSwitcherPageRenderer": {
                                "contents": [
                                  {
                                    "accountItemRenderer": {
                                      "accountName": {"runs": [{"text": "Brand"}]},
                                      "channelHandle": {"runs": [{"text": "@brand"}]}
                                    }
                                  }
                                ]
                              }
                            }
                          }
                        }
                      ]
                    }
                    """.trimIndent(),
                ).jsonObject

        val accounts = response.parseAccountsListFallback()

        assertEquals(listOf("Main", "Brand"), accounts.map { it.name })
        assertEquals("page-1", accounts.first().pageId)
        assertEquals("@brand", accounts.last().channelHandle)
        assertEquals(true, accounts.first().isSelected)
    }

    @Test
    fun accountMenuMembershipFollowsThePagesAndIconsOfItsEntries() {
        val channel = menuEntry("ACCOUNT_BOX", "UCexample", "/channel/UCexample")
        val offer = menuEntry("UNLIMITED", "SPunlimited", "/music_premium")
        val memberships = menuEntry("MONETIZATION_ON", "SPmemberships", "/paid_memberships")
        val offerByUrl =
            """{"compactLinkRenderer": {"navigationEndpoint": {"urlEndpoint": {"url": "https://music.youtube.com/music_premium?x=1"}}}}"""

        assertEquals(MusicMembership.FREE, parseMusicMembership(accountMenu(channel, offer)))
        // Premium Lite or a channel membership.
        assertEquals(MusicMembership.FREE, parseMusicMembership(accountMenu(channel, offer, memberships)))
        assertEquals(MusicMembership.FREE, parseMusicMembership(accountMenu(offerByUrl)))
        assertEquals(MusicMembership.PREMIUM, parseMusicMembership(accountMenu(channel, memberships)))
        // A country without Music Premium.
        assertEquals(MusicMembership.UNKNOWN, parseMusicMembership(accountMenu(channel)))
        // An offer of something other than Music Premium proves neither.
        assertEquals(
            MusicMembership.UNKNOWN,
            parseMusicMembership(accountMenu(menuEntry("UNLIMITED", "SPunlimited", "/premium"), memberships)),
        )
        // A signed-out menu offers Music Premium too.
        assertEquals(MusicMembership.UNKNOWN, parseMusicMembership(accountMenu(offer, signedIn = false)))
        assertEquals(MusicMembership.UNKNOWN, parseMusicMembership("""{"responseContext": {}}"""))
    }

    private fun menuEntry(
        icon: String,
        browseId: String,
        path: String,
    ) = """{"compactLinkRenderer": {
        "icon": {"iconType": "$icon"}, "title": {"runs": [{"text": "Translated"}]},
        "navigationEndpoint": {"browseEndpoint": {"browseId": "$browseId", "canonicalBaseUrl": "$path"}}
    }}"""

    private fun accountMenu(
        vararg entries: String,
        signedIn: Boolean = true,
    ): String {
        val header = """"header": {"activeAccountHeaderRenderer": {"accountName": {"runs": [{"text": "Account"}]}}},"""
        return """{"actions": [{"openPopupAction": {"popup": {"multiPageMenuRenderer": {
            ${if (signedIn) header else ""}
            "sections": [{"multiPageMenuSectionRenderer": {"items": [${entries.joinToString()}]}}]
        }}}}]}"""
    }

    @Test
    fun accountMenuFallbackReturnsNullWithoutActiveHeader() {
        assertNull(json.parseToJsonElement("{\"actions\": []}").jsonObject.parseAccountInfoFallback())
    }

    @Test
    fun accountMenuRejectsMissingOrBlankSourceName() {
        assertNull(
            parseAccountInfoResponse(
                """
                {
                  "actions": [{
                    "openPopupAction": {"popup": {"multiPageMenuRenderer": {
                      "header": {"activeAccountHeaderRenderer": {
                        "email": {"runs": [{"text": "user@example.invalid"}]}
                      }}
                    }}}
                  }]
                }
                """.trimIndent(),
            ),
        )
        assertNull(
            parseAccountInfoResponse(
                """
                {"activeAccountHeaderRenderer": {"accountName": {"runs": [{"text": ""}]}}}
                """.trimIndent(),
            ),
        )
    }

    @Test
    fun accountMenuAcceptsLiteralUnknownSourceName() {
        assertEquals(
            "Unknown",
            parseAccountInfoResponse(
                """
                {"activeAccountHeaderRenderer": {"accountName": {"runs": [{"text": "Unknown"}]}}}
                """.trimIndent(),
            )?.name,
        )
    }

    @Test
    fun accountMenuUsesFallbackWhenTypedShapeDoesNotContainHeader() {
        val account =
            parseAccountInfoResponse(
                """
                {
                  "relocatedAccount": {
                    "activeAccountHeaderRenderer": {
                      "accountName": {"runs": [{"text": "Relocated account"}]},
                      "channelHandle": {"runs": [{"text": "@relocated"}]},
                      "accountPhoto": {"thumbnails": [{"url": "avatar"}]}
                    }
                  }
                }
                """.trimIndent(),
            )

        assertEquals("Relocated account", account?.name)
        assertEquals("@relocated", account?.channelHandle)
    }

    @Test
    fun accountsListMergesTypedAndRelocatedShapes() {
        val accounts =
            parseAccountsListResponse(
                """
                {
                  "actions": [
                    {
                      "updateChannelSwitcherPageAction": {
                        "page": {"channelSwitcherPageRenderer": {"contents": [{
                          "accountItemRenderer": {
                            "accountName": {"runs": [{"text": "Typed channel"}]},
                            "channelHandle": {"runs": [{"text": "@typed"}]}
                          }
                        }]}}
                      }
                    },
                    {
                      "newChannelSwitcherAction": {
                        "contents": [{
                          "accountItemRenderer": {
                            "accountName": {"runs": [{"text": "Relocated channel"}]},
                            "channelHandle": {"runs": [{"text": "@relocated"}]}
                          }
                        }]
                      }
                    }
                  ]
                }
                """.trimIndent(),
            )

        assertEquals(listOf("Typed channel", "Relocated channel"), accounts.map { it.name })
        assertEquals(listOf("@typed", "@relocated"), accounts.map { it.channelHandle })
    }
}
