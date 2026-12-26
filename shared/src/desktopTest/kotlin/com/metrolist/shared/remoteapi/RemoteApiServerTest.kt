package com.metrolist.shared.remoteapi

import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlistimport.ImportErrorKey
import com.metrolist.shared.playlistimport.PlaylistImportManager.TrackResolution
import com.metrolist.shared.playlistimport.UniversalPlaylistParser
import com.metrolist.shared.settings.Settings
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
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

class RemoteApiServerTest {
    private val settings = Settings(MapSettings())
    private val clients = ApiClientStore(settings)
    private var allowNetwork = false
    private var mcpEnabled = false
    private val server = RemoteApiServer()
    private val client = HttpClient(CIO)
    private lateinit var base: String
    private lateinit var service: RemoteApiService

    @BeforeTest
    fun startServer() {
        if (System.getProperty("metrolist.test.withoutReflection") == "true") {
            assertFailsWith<ClassNotFoundException> {
                Class.forName("kotlin.reflect.jvm.internal.ReflectionFactoryImpl")
            }
        }
        val operations =
            ApiOperations(
                listOf(
                    ApiOperation("echo", "Echoes its arguments.", JsonObject(emptyMap())) { it },
                    ApiOperation("reject", "Always rejected.", JsonObject(emptyMap())) {
                        throw ApiException("Not allowed.", JsonObject(mapOf("playlist_id" to JsonPrimitive("p1"))))
                    },
                    ApiOperation("boom", "Always fails.", JsonObject(emptyMap())) { error("database path /secret/location") },
                ),
            )
        service = RemoteApiService(operations, clients, McpAdapter(operations, "test"), { allowNetwork }, { mcpEnabled })
        base = "http://127.0.0.1:${server.start(0, false, {}, service::handle)}"
    }

    @AfterTest
    fun stopServer() {
        client.close()
        server.stop()
    }

    private fun post(
        path: String,
        body: String,
        token: String? = null,
        origin: String? = null,
        version: String? = null,
    ): HttpResponse =
        runBlocking {
            client.post("$base$path") {
                token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
                origin?.let { header(HttpHeaders.Origin, it) }
                version?.let { header("MCP-Protocol-Version", it) }
                setBody(body)
            }
        }

    @Test
    fun unmatchedTracksKeepRecordingConstraintsAcrossPlaylistRetries() =
        runBlocking {
            val input = "Title,Artist,Album,Duration (ms)\nSignal,Mira,Radio Edit,185000"
            val unmatched = UniversalPlaylistParser.parseImportable(input).single().toUnmatchedTrack()
            assertEquals(
                Json.parseToJsonElement(
                    """{"title":"Signal","artist":"Mira","album":"Radio Edit","duration_seconds":185,"custom_title":"Signal"}""",
                ),
                unmatched,
            )
            val retry = unmatched.toPlaylistTrack()
            assertEquals("Radio Edit", retry.album)
            assertEquals(185L, retry.durationSeconds)
            assertEquals("Signal", retry.customTitle)

            val direct =
                Json
                    .parseToJsonElement(
                        """{"title":"","artist":"","video_id":"abcdefghijk","custom_title":"My recording"}""",
                    ).jsonObject
            assertEquals(direct, direct.toPlaylistTrack().toUnmatchedTrack())
            val resolved = TrackResolution.Matched(retry, SongItem("abcdefghijk", "Signal", null, emptyList(), null))
            val playlist = PlaylistEntity(id = "destination", name = "Test", isLocal = true)
            val incomplete =
                assertFailsWith<ApiException> {
                    val outcomes = listOf(resolved, TrackResolution.Failed(retry, ImportErrorKey.ResolutionFailed), resolved)
                    playlistImportResponse(playlist, 2, outcomes, retryTracks(outcomes))
                }
            val details = checkNotNull(incomplete.details)
            assertEquals(JsonPrimitive(2), details["added_songs"])
            assertEquals(JsonPrimitive("destination"), details.getValue("playlist").jsonObject["playlist_id"])
            assertEquals(listOf(unmatched), details.getValue("failed_tracks").jsonArray.toList())
            val replay = details.getValue("retry_tracks").jsonArray.map { it.jsonObject.toPlaylistTrack() }
            assertEquals(listOf("abcdefghijk", null, "abcdefghijk"), replay.map { it.videoId })
            assertEquals(retry, replay[1])
            assertEquals(retry.customTitle, replay[0].customTitle)
            val large = TrackResolution.Failed(retry.copy(title = "界".repeat(1500)), ImportErrorKey.ResolutionFailed)
            assertFailsWith<ApiException> { retryTracks(List(1000) { large }) }
            val malformed = Json.parseToJsonElement("""{"title":"Signal","video_id":"invalid-id"}""").jsonObject.toPlaylistTrack()
            assertTrue(malformed.canSearchByMetadata)
            assertTrue(malformed.toUnmatchedTrack().toPlaylistTrack().canSearchByMetadata)
            val noSearch = direct.toPlaylistTrack().copy(searchAllowed = false)
            assertFalse(noSearch.toUnmatchedTrack().toPlaylistTrack().searchAllowed)
            for (placeholder in listOf("-1", "0", "null")) {
                val track =
                    Json
                        .parseToJsonElement(
                            """{"video_id":"abcdefghijk","duration_seconds":$placeholder}""",
                        ).jsonObject
                        .toPlaylistTrack()
                assertEquals("abcdefghijk", track.videoId)
                assertNull(track.durationSeconds)
            }
            for (invalid in listOf("-2", "3.5", "\"unknown\"", "2147483648")) {
                assertFailsWith<ApiException> {
                    Json.parseToJsonElement("""{"title":"Signal","duration_seconds":$invalid}""").jsonObject.toPlaylistTrack()
                }
            }
        }

    @Test
    fun explicitSongTitlesWithAudioExtensionsRemainSearchableOnRetry() =
        runBlocking {
            val input = """{"title":"Signal.mp3","artist":"Mira"}"""
            val tracks =
                listOf(
                    Json.parseToJsonElement(input).jsonObject.toPlaylistTrack(),
                    UniversalPlaylistParser.parseImportable("[$input]").single(),
                    UniversalPlaylistParser.parseImportable("Title,Artist\nSignal.mp3,Mira").single(),
                    UniversalPlaylistParser.parseImportable("Mira - Signal.mp3").single(),
                )
            for (track in tracks) {
                assertTrue(track.canSearchByMetadata)
                val retry = track.toUnmatchedTrack().toPlaylistTrack()
                assertEquals("Signal.mp3", retry.title)
                assertEquals(track.customTitle, retry.customTitle)
                assertTrue(retry.canSearchByMetadata)
            }
            val explicit = Json.parseToJsonElement("""{"title":"Love/Hate.mp3","artist":"Mira"}""").jsonObject.toPlaylistTrack()
            assertTrue(explicit.canSearchByMetadata)
            assertEquals(explicit, explicit.toUnmatchedTrack().toPlaylistTrack())
            assertFalse(UniversalPlaylistParser.parse("Love/Hate.mp3").single().canSearchByMetadata)
            val inferred = UniversalPlaylistParser.parseImportable("Signal.mp3").single()
            assertFalse(inferred.canSearchByMetadata)
            assertFalse(inferred.toUnmatchedTrack().toPlaylistTrack().canSearchByMetadata)
        }

    @Test
    fun retriesDoNotSearchByFilenamesOrExposeUnsupportedLinks() =
        runBlocking {
            val title = Json.parseToJsonElement("""{"title":"Love\\Hate","artist":"Mira"}""").jsonObject.toPlaylistTrack()
            assertTrue(title.toUnmatchedTrack().toPlaylistTrack().canSearchByMetadata)
            for (path in listOf("C:\\Music\\Song", "\\\\share\\Music", "private\\song.mp3", "..\\folder")) {
                assertFalse(title.copy(title = path).canSearchByMetadata)
            }
            val url = "https://example.invalid/Friday.mp3?token=private"
            val unresolved = UniversalPlaylistParser.parseImportable(url).single().toUnmatchedTrack()
            assertEquals(Json.parseToJsonElement("""{"title":"Friday","artist":"","search_allowed":false}"""), unresolved)
            assertFalse(unresolved.toPlaylistTrack().canSearchByMetadata)
            assertEquals(unresolved, unresolved.toPlaylistTrack().toUnmatchedTrack())

            val metadata =
                Json
                    .parseToJsonElement(
                        """{"video_id":"$url","artist":"Goldspot","title":"Friday"}""",
                    ).jsonObject
                    .toPlaylistTrack()
            assertTrue(metadata.canSearchByMetadata)
            assertEquals(Json.parseToJsonElement("""{"title":"Friday","artist":"Goldspot"}"""), metadata.toUnmatchedTrack())
            assertTrue(metadata.toUnmatchedTrack().toPlaylistTrack().canSearchByMetadata)

            for (reference in listOf("https://example.invalid/track", "spotify:track:abc", "invalid-id")) {
                val track =
                    Json
                        .parseToJsonElement(
                            """{"video_id":"$reference","artist":"Mira","title":"Love/Hate.mp3"}""",
                        ).jsonObject
                        .toPlaylistTrack()
                assertTrue(track.canSearchByMetadata)
                val retry = track.toUnmatchedTrack().toPlaylistTrack()
                assertEquals("Love/Hate.mp3", retry.title)
                assertTrue(retry.canSearchByMetadata)
            }
            for (reference in listOf("file:///music/Friday.mp3", "../music/Friday.mp3")) {
                val track =
                    Json
                        .parseToJsonElement(
                            """{"video_id":"$reference","artist":"Goldspot","title":"Friday"}""",
                        ).jsonObject
                        .toPlaylistTrack()
                assertFalse(track.canSearchByMetadata)
                assertFalse(track.toUnmatchedTrack().toPlaylistTrack().canSearchByMetadata)
            }
            val raw = Json.parseToJsonElement("""{"title":"$url","artist":"Goldspot","custom_title":"$url"}""").jsonObject.toPlaylistTrack()
            assertFalse(raw.toUnmatchedTrack().toString().contains(url))
            assertFalse(raw.toUnmatchedTrack().toPlaylistTrack().canSearchByMetadata)
        }

    @Test
    fun requestsNeedAnAuthorisedClientAndRevokedClientsAreRejected() =
        runBlocking {
            val added = assertNotNull(clients.add("Script"))
            assertEquals(HttpStatusCode.Unauthorized, post("/api/v1/echo", "{}").status)
            assertEquals(HttpStatusCode.Unauthorized, post("/api/v1/echo", "{}", "wrong").status)
            val ok = post("/api/v1/echo", """{"a":1}""", added.token)
            assertEquals(HttpStatusCode.OK, ok.status)
            assertEquals("""{"a":1}""", ok.bodyAsText())
            val other = assertNotNull(clients.add("Other"))
            clients.revoke(added.client.id)
            assertEquals(HttpStatusCode.Unauthorized, post("/api/v1/echo", "{}", added.token).status)
            assertEquals(HttpStatusCode.OK, post("/api/v1/echo", "{}", other.token).status)
        }

    @Test
    fun browserOriginsAreRefusedEvenWithAValidToken() {
        val added = assertNotNull(clients.add("Script"))
        assertEquals(HttpStatusCode.Forbidden, post("/api/v1/echo", "{}", added.token, origin = "https://example.com").status)
    }

    @Test
    fun otherDevicesNeedNetworkAccessAndAToken() =
        runBlocking {
            val added = assertNotNull(clients.add("Script"))

            fun remote(token: String?) = ApiRequest("POST", "/api/v1/echo", false, false, token?.let { "Bearer $it" }) { "{}" }
            assertEquals(403, service.handle(remote(added.token)).status)
            allowNetwork = true
            assertEquals(401, service.handle(remote(null)).status)
            assertEquals(200, service.handle(remote(added.token)).status)
        }

    @Test
    fun oversizedBodiesAreRejectedWhetherOrNotTheyDeclareALength() =
        runBlocking {
            val added = assertNotNull(clients.add("Script"))
            val oversized = ByteArray(REMOTE_API_MAX_BODY_BYTES + 1) { ' '.code.toByte() }
            assertEquals(HttpStatusCode.PayloadTooLarge, post("/api/v1/echo", String(oversized), added.token).status)
            val chunked =
                client.post("$base/api/v1/echo") {
                    header(HttpHeaders.Authorization, "Bearer ${added.token}")
                    setBody(ByteReadChannel(oversized))
                }
            assertEquals(HttpStatusCode.PayloadTooLarge, chunked.status)
            val smallChunked =
                client.post("$base/api/v1/echo") {
                    header(HttpHeaders.Authorization, "Bearer ${added.token}")
                    setBody(ByteReadChannel("""{"a":2}""".encodeToByteArray()))
                }
            assertEquals(HttpStatusCode.OK, smallChunked.status)
        }

    @Test
    fun operationErrorsKeepIntentionalMessagesAndHideUnexpectedOnes() =
        runBlocking {
            val added = assertNotNull(clients.add("Script"))
            val rejected = post("/api/v1/reject", "{}", added.token)
            assertEquals(HttpStatusCode.BadRequest, rejected.status)
            assertEquals("""{"error":"Not allowed.","playlist_id":"p1"}""", rejected.bodyAsText())
            val failed = post("/api/v1/boom", "{}", added.token)
            assertEquals(HttpStatusCode.InternalServerError, failed.status)
            assertFalse(failed.bodyAsText().contains("secret"))
            assertEquals(HttpStatusCode.NotFound, post("/api/v1/missing", "{}", added.token).status)
            val list = client.get("$base/api/v1/operations") { header(HttpHeaders.Authorization, "Bearer ${added.token}") }
            assertEquals(HttpStatusCode.OK, list.status)
        }

    @Test
    fun mcpAdapterIsOptionalSharesAuthAndFollowsJsonRpc() =
        runBlocking {
            val added = assertNotNull(clients.add("Assistant"))
            assertEquals(HttpStatusCode.NotFound, post("/mcp", "{}", added.token).status)
            mcpEnabled = true
            assertEquals(HttpStatusCode.Unauthorized, post("/mcp", "{}").status)
            assertTrue(post("/mcp", "{}", added.token).bodyAsText().contains("-32600"))
            assertTrue(post("/mcp", """{"method":"ping"}""", added.token).bodyAsText().contains("-32600"))
            assertTrue(post("/mcp", """{"jsonrpc":"1.0","id":1,"method":"ping"}""", added.token).bodyAsText().contains("-32600"))
            assertEquals(
                HttpStatusCode.Accepted,
                post("/mcp", """{"jsonrpc":"2.0","method":"notifications/initialized"}""", added.token).status,
            )
            val listTools = """{"jsonrpc":"2.0","id":1,"method":"tools/list"}"""
            assertEquals(HttpStatusCode.BadRequest, post("/mcp", listTools, added.token, version = "unsupported").status)
            val tools = post("/mcp", listTools, added.token, version = "2025-06-18").bodyAsText()
            assertTrue(tools.contains("\"echo\""))
            val failed =
                post("/mcp", """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"boom"}}""", added.token).bodyAsText()
            assertTrue(failed.contains("\"isError\":true"))
            assertFalse(failed.contains("secret"))
            val rejected =
                post("/mcp", """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"reject"}}""", added.token).bodyAsText()
            assertTrue(rejected.contains("Not allowed."))
        }

    @Test
    fun clientCredentialsAreStoredAsHashesOnly() {
        val added = assertNotNull(clients.add("Script"))
        assertFalse(settings.remoteApiClients.contains(added.token))
        assertEquals(added.client.id, clients.authenticate("Bearer ${added.token}")?.id)
        assertNull(clients.authenticate("Bearer ${added.token}x"))
        assertNull(clients.authenticate(added.token))
        assertNotNull(clients.clients().single().lastUsedAt)
        clients.revoke(added.client.id)
        assertTrue(clients.clients().isEmpty())
        assertNull(clients.authenticate("Bearer ${added.token}"))
    }
}
