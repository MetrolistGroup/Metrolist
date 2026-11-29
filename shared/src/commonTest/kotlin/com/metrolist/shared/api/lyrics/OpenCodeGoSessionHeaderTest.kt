package com.metrolist.shared.api.lyrics

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpenCodeGoSessionHeaderTest {
    @Test
    fun openCodeGoRequestsIncludeStableSessionHeaderAcrossOpenAiAndAnthropicModels() =
        runBlocking {
            val captured = mutableListOf<Headers>()
            HttpClient(
                MockEngine { request ->
                    captured += request.headers
                    val isAnthropic = request.url.encodedPath.endsWith("/messages")
                    respond(
                        content = if (isAnthropic) anthropicPayload("Hello") else openAiPayload("Hello"),
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                },
            ).use { http ->
                val client = LyricsTranslationClient(http)
                val openCodeGo = checkNotNull(AiProviderPresets.find("OpenCodeGo"))

                val openAiResult =
                    client.translateLyricsLines(
                        lines = listOf("Hola"),
                        provider = openCodeGo.id,
                        targetLanguage = "en",
                        mode = "Literal",
                        apiKey = "test-key",
                        baseUrl = openCodeGo.endpoint,
                        model = openCodeGo.defaultModel,
                    )
                assertTrue(openAiResult.isSuccess)

                val anthropicResult =
                    client.translateLyricsLines(
                        lines = listOf("Hola"),
                        provider = openCodeGo.id,
                        targetLanguage = "en",
                        mode = "Literal",
                        apiKey = "test-key",
                        baseUrl = openCodeGo.endpoint,
                        model = "claude-sonnet-4-5",
                    )
                assertTrue(anthropicResult.isSuccess)

                assertEquals(2, captured.size)
                val firstSession = captured[0]["x-opencode-session"]
                val secondSession = captured[1]["x-opencode-session"]
                assertNotNull(firstSession)
                assertTrue(firstSession.isNotBlank())
                assertEquals(firstSession, secondSession)
                assertEquals("Metrolist", captured[0][HttpHeaders.UserAgent])
                assertEquals("Metrolist", captured[1][HttpHeaders.UserAgent])
            }
        }

    @Test
    fun customOpenCodeGoInferenceUrlIncludesSessionHeaderWhileOtherProvidersDoNot() =
        runBlocking {
            val captured = mutableListOf<Headers>()
            HttpClient(
                MockEngine { request ->
                    captured += request.headers
                    respond(
                        content = openAiPayload("Hello"),
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                },
            ).use { http ->
                val client = LyricsTranslationClient(http)
                val customGoResult =
                    client.translateLyricsLines(
                        lines = listOf("Hola"),
                        provider = "OpenAI-compatible",
                        targetLanguage = "en",
                        mode = "Literal",
                        apiKey = "test-key",
                        baseUrl = "https://opencode.ai/inference/go/openai/v1/chat/completions",
                        model = "glm-5.3-flash",
                    )
                assertTrue(customGoResult.isSuccess)

                val openCodeZen = checkNotNull(AiProviderPresets.find("OpenCodeZen"))
                val zenResult =
                    client.translateLyricsLines(
                        lines = listOf("Hola"),
                        provider = openCodeZen.id,
                        targetLanguage = "en",
                        mode = "Literal",
                        apiKey = "test-key",
                        baseUrl = openCodeZen.endpoint,
                        model = openCodeZen.defaultModel,
                    )
                assertTrue(zenResult.isSuccess)

                assertEquals(2, captured.size)
                assertNotNull(captured[0]["x-opencode-session"])
                assertNull(captured[1]["x-opencode-session"])
            }
        }

    private fun openAiPayload(line: String): String = """{"choices":[{"message":{"content":"{\"lines\":[\"$line\"]}"}}]}"""

    private fun anthropicPayload(line: String): String =
        """{"content":[{"type":"tool_use","name":"return_lyrics_translation","input":{"lines":["$line"]}}]}"""
}
