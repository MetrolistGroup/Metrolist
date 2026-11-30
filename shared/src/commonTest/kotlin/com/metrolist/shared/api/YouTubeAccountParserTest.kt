package com.metrolist.shared.api

import com.metrolist.innertubex.InnerTube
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YouTubeAccountParserTest {
    private val json = Json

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
