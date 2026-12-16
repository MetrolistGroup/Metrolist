/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.remoteapi

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.serverConfig
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.contentLength
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

actual val remoteApiSupported: Boolean = true

actual class RemoteApiServer {
    private val lock = Any()
    private var engine: EmbeddedServer<*, *>? = null
    private var serverScope: CoroutineScope? = null

    @Volatile
    private var generation = 0L

    actual fun start(
        port: Int,
        allowNetwork: Boolean,
        onFailure: (Throwable) -> Unit,
        handler: suspend (ApiRequest) -> ApiResponse,
    ): Int {
        stop()
        val currentGeneration = synchronized(lock) { ++generation }
        // The engine runs in this scope, so a bind failure ends up in the handler below instead of the process.
        val scope =
            CoroutineScope(
                SupervisorJob() +
                    CoroutineExceptionHandler { _, error ->
                        if (generation == currentGeneration) onFailure(error)
                    },
            )
        // Same reflection-free setup as LocalDeviceServer; see docs/kotlin-reflect.md.
        val config =
            serverConfig {
                parentCoroutineContext = scope.coroutineContext
                developmentMode = false
                watchPaths = emptyList()
                module {
                    routing {
                        route("{path...}") {
                            handle {
                                val request =
                                    ApiRequest(
                                        method = call.request.httpMethod.value,
                                        path = call.request.path(),
                                        fromLoopback = call.isFromLoopback(),
                                        hasOrigin = call.request.headers[HttpHeaders.Origin] != null,
                                        authorization = call.request.headers[HttpHeaders.Authorization],
                                        mcpProtocolVersion = call.request.headers["MCP-Protocol-Version"],
                                        readBody = { call.readBodyWithinLimit() },
                                    )
                                val response = handler(request)
                                val body = response.body
                                if (body == null) {
                                    call.respond(HttpStatusCode.fromValue(response.status))
                                } else {
                                    call.respondText(body, ContentType.Application.Json, HttpStatusCode.fromValue(response.status))
                                }
                            }
                        }
                    }
                }
            }
        val server =
            embeddedServer(CIO, config) {
                connector {
                    host = if (allowNetwork) "0.0.0.0" else "127.0.0.1"
                    this.port = port
                }
            }
        try {
            server.start(wait = false)
            val boundPort =
                runBlocking {
                    server.engine
                        .resolvedConnectors()
                        .first()
                        .port
                }
            synchronized(lock) {
                check(generation == currentGeneration) { "Server start was cancelled." }
                engine = server
                serverScope = scope
            }
            return boundPort
        } catch (error: Throwable) {
            synchronized(lock) {
                if (generation == currentGeneration) generation++
            }
            runCatching { server.stop(0, 0) }
            scope.cancel()
            throw error
        }
    }

    actual fun stop() {
        val (stoppingEngine, stoppingScope) =
            synchronized(lock) {
                generation++
                (engine to serverScope).also {
                    engine = null
                    serverScope = null
                }
            }
        try {
            stoppingEngine?.stop(gracePeriodMillis = 0, timeoutMillis = 1_000)
        } finally {
            stoppingScope?.cancel()
        }
    }
}

// The peer address decides this, not a header, so a proxy header cannot make a remote request look local.
private fun ApplicationCall.isFromLoopback(): Boolean =
    runCatching { InetAddress.getByName(request.local.remoteAddress).isLoopbackAddress }.getOrDefault(false)

// Content-Length is only a hint and chunked bodies have none, so the limit is enforced on the bytes actually read.
private suspend fun ApplicationCall.readBodyWithinLimit(): String? {
    if ((request.contentLength() ?: 0L) > REMOTE_API_MAX_BODY_BYTES) return null
    val channel = receiveChannel()
    val body = ByteArrayOutputStream()
    val buffer = ByteArray(READ_CHUNK_BYTES)
    while (true) {
        val read = channel.readAvailable(buffer)
        if (read < 0) break
        if (body.size() + read > REMOTE_API_MAX_BODY_BYTES) return null
        body.write(buffer, 0, read)
    }
    return body.toByteArray().decodeToString()
}

private const val READ_CHUNK_BYTES = 8192

actual fun remoteApiNetworkAddresses(): List<String> =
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
