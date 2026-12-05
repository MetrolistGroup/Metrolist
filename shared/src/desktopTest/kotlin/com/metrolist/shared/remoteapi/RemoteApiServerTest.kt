package com.metrolist.shared.remoteapi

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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
    ): HttpResponse =
        runBlocking {
            client.post("$base$path") {
                token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
                origin?.let { header(HttpHeaders.Origin, it) }
                setBody(body)
            }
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
            val tools = post("/mcp", """{"jsonrpc":"2.0","id":1,"method":"tools/list"}""", added.token).bodyAsText()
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
    fun publicLinkSecretOpensOnlyTheMcpPathAndOnlyForTheLinkClient() =
        runBlocking {
            val ping = """{"jsonrpc":"2.0","id":1,"method":"ping"}"""

            suspend fun viaTunnel(
                path: String,
                method: String = "POST",
                authorization: String? = null,
                hasOrigin: Boolean = false,
            ) = service.handleTunnel(ApiRequest(method, path, true, hasOrigin, authorization) { ping })
            val link = assertNotNull(clients.replaceTunnelClient("Link"))
            val script = assertNotNull(clients.add("Script"))
            assertEquals(404, viaTunnel("/mcp/${link.token}").status)
            mcpEnabled = true
            assertEquals(200, viaTunnel("/mcp/${link.token}").status)
            assertEquals(403, viaTunnel("/mcp/${link.token}", hasOrigin = true).status)
            assertEquals(404, viaTunnel("/mcp/${link.token}x").status)
            assertEquals(404, viaTunnel("/mcp/").status)
            assertEquals(404, viaTunnel("/mcp", authorization = "Bearer ${link.token}").status)
            assertEquals(404, viaTunnel("/mcp/${script.token}").status)
            assertEquals(404, viaTunnel("/api/v1/echo/${link.token}").status)
            assertEquals(404, viaTunnel("/mcp/${link.token}/extra").status)
            assertEquals(405, viaTunnel("/mcp/${link.token}", method = "GET").status)
            // The link's secret is no header token, and header tokens keep working on the normal listener.
            assertEquals(HttpStatusCode.Unauthorized, post("/mcp", ping, link.token).status)
            assertEquals(HttpStatusCode.OK, post("/mcp", ping, script.token).status)
            assertFalse(settings.remoteApiClients.contains(link.token))
            val next = assertNotNull(clients.replaceTunnelClient("Link"))
            assertEquals(404, viaTunnel("/mcp/${link.token}").status)
            assertEquals(200, viaTunnel("/mcp/${next.token}").status)
            clients.revokeTunnelClients()
            assertEquals(404, viaTunnel("/mcp/${next.token}").status)
            assertEquals(listOf(script.client.id), clients.clients().map { it.id })
        }

    @Test
    fun tunnelProviderOutputGivesThePublicAddress() {
        val registered =
            """{"specversion":"1.0","type":"run.localhost.tunnel.registered","data":{"address":"91a527dd861fe5.app.lhr.life","message":"x","port":80}}"""
        assertEquals("91a527dd861fe5.app.lhr.life", TunnelProviderOutput.parseAddress(registered))
        val notice = """{"type":"run.localhost.tunnel.notice","data":{"address":"a.lhr.life","message":"slowed"}}"""
        assertNull(TunnelProviderOutput.parseAddress(notice))
        assertNull(TunnelProviderOutput.parseAddress("not json"))
        assertNull(TunnelProviderOutput.parseAddress(""))
        assertNull(TunnelProviderOutput.parseAddress("""{"type":"run.localhost.tunnel.registered","data":{}}"""))
        val hostile = """{"type":"run.localhost.tunnel.registered","data":{"address":"evil.example/path?x=1"}}"""
        assertNull(TunnelProviderOutput.parseAddress(hostile))
        assertEquals(2_000L, tunnelRetryDelayMs(0))
        assertEquals(60_000L, tunnelRetryDelayMs(40))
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
