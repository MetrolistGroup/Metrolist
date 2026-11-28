/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.mcp

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.contentLength
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.MessageDigest

actual val mcpServerSupported: Boolean = true

actual class McpHttpServer {
    private val lock = Any()
    private var engine: EmbeddedServer<*, *>? = null

    actual fun start(
        port: Int,
        allowNetwork: Boolean,
        token: String,
        onMessage: suspend (String) -> String?,
    ) {
        stop()
        val expectedAuthorization = "Bearer $token".toByteArray()
        val server =
            embeddedServer(CIO, port = port, host = if (allowNetwork) "0.0.0.0" else "127.0.0.1") {
                routing {
                    route(MCP_SERVER_PATH) {
                        post {
                            // Browsers send Origin; refusing it blocks web pages, including DNS rebinding, from the server.
                            if (call.request.headers[HttpHeaders.Origin] != null) {
                                call.respond(HttpStatusCode.Forbidden)
                                return@post
                            }
                            val authorization =
                                call.request.headers[HttpHeaders.Authorization]
                                    .orEmpty()
                                    .toByteArray()
                            if (!MessageDigest.isEqual(authorization, expectedAuthorization)) {
                                call.respond(HttpStatusCode.Unauthorized)
                                return@post
                            }
                            if ((call.request.contentLength() ?: 0L) > MAX_REQUEST_BYTES) {
                                call.respond(HttpStatusCode.PayloadTooLarge)
                                return@post
                            }
                            val response = onMessage(call.receiveText())
                            if (response == null) {
                                call.respond(HttpStatusCode.Accepted)
                            } else {
                                call.respondText(response, ContentType.Application.Json)
                            }
                        }
                        // This server never pushes messages, so it offers no SSE stream or session to delete.
                        handle { call.respond(HttpStatusCode.MethodNotAllowed) }
                    }
                }
            }
        server.start(wait = false)
        synchronized(lock) { engine = server }
    }

    actual fun stop() {
        val current = synchronized(lock) { engine.also { engine = null } } ?: return
        current.stop(gracePeriodMillis = 0, timeoutMillis = 1_000)
    }

    private companion object {
        const val MAX_REQUEST_BYTES = 4L * 1024 * 1024
    }
}

actual fun mcpServerNetworkAddresses(): List<String> =
    runCatching {
        NetworkInterface
            .getNetworkInterfaces()
            .toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .filterNot { it.isLinkLocalAddress || it.isLoopbackAddress }
            .mapNotNull { it.hostAddress }
            .distinct()
    }.getOrDefault(emptyList())
