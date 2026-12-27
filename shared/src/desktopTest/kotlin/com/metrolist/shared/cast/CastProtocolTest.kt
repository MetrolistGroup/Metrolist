package com.metrolist.shared.cast

import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.shared.model.AlbumTiny
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.network.sharedOkHttpClient
import com.metrolist.shared.playback.PlaybackFailureCategory
import com.metrolist.shared.storage.downloadAudioWithRanges
import com.metrolist.shared.utils.LogBridge
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import com.metrolist.shared.youtube.playback.PlaybackResource
import com.metrolist.shared.youtube.playback.StreamResolver
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URI
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class CastProtocolTest {
    @Test
    fun dlnaMetadataIncludesEscapedTrackDetails() {
        val media =
            CastMedia(
                title = "Rock & Roll",
                artworkUrl = "https://example.test/art?a=1&b=2",
                resource =
                    PlaybackResource(
                        "id",
                        "https://media.example.test/audio",
                        emptyMap(),
                        null,
                        null,
                        contentLengthBytes = 1_234L,
                        mimeType = "audio/mp4",
                    ),
                durationMs = 60_000,
                artist = "Artist <A> \uD834\uDD1E\u0001\uD800",
                album = "Album & Friends",
            )
        val xml = dlnaTrackMetadata("http://127.0.0.1/audio?a=1&b=2", media)
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val document = factory.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
        val upnp = "urn:schemas-upnp-org:metadata-1-0/upnp/"
        val didl = "urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/"
        assertEquals(media.title, document.getElementsByTagNameNS("http://purl.org/dc/elements/1.1/", "title").item(0).textContent)
        assertEquals("Artist <A> \uD834\uDD1E", document.getElementsByTagNameNS(upnp, "artist").item(0).textContent)
        assertEquals(media.album, document.getElementsByTagNameNS(upnp, "album").item(0).textContent)
        assertEquals(media.artworkUrl, document.getElementsByTagNameNS(upnp, "albumArtURI").item(0).textContent)
        val resource = document.getElementsByTagNameNS(didl, "res").item(0) as Element
        assertEquals("http://127.0.0.1/audio?a=1&b=2", resource.textContent)
        assertEquals("00:01:00", resource.getAttribute("duration"))
        assertEquals("1234", resource.getAttribute("size"))
        assertEquals(
            "http-get:*:audio/mp4:DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000",
            resource.getAttribute("protocolInfo"),
        )

        val candidates = dlnaMetadataCandidates("http://127.0.0.1/audio", media)
        val minimal = factory.newDocumentBuilder().parse(ByteArrayInputStream(candidates[1].toByteArray(Charsets.UTF_8)))
        val minimalResource = minimal.getElementsByTagNameNS(didl, "res").item(0) as Element
        assertEquals("http-get:*:audio/mp4:*", minimalResource.getAttribute("protocolInfo"))
        assertEquals("00:01:00", minimalResource.getAttribute("duration"))
        assertFalse(candidates[2].contains(" duration="))
        assertEquals("", candidates.last())
        assertEquals(0, minimal.getElementsByTagNameNS(upnp, "artist").length)
        assertEquals(media.title, minimal.getElementsByTagNameNS("http://purl.org/dc/elements/1.1/", "title").item(0).textContent)
    }

    @Test
    fun dlnaMetadataOmitsMissingOptionalFieldsAndUnknownDuration() {
        val media =
            CastMedia(
                title = "Title",
                artworkUrl = null,
                resource = PlaybackResource("id", "https://media.example.test/audio", emptyMap(), null, null, mimeType = "audio/mp4"),
                durationMs = 0,
                artist = " ",
            )
        val xml = dlnaTrackMetadata("http://127.0.0.1/audio", media)
        assertFalse(xml.contains("<upnp:artist>"))
        assertFalse(xml.contains("<upnp:album>"))
        assertFalse(xml.contains("<upnp:albumArtURI>"))
        assertFalse(xml.contains(" duration="))
        assertTrue(xml.contains("<dc:title>Title</dc:title>"))
    }

    @Test
    fun cleanGoogleCastHeaderEofIsNormalButPartialHeaderFails() {
        fun socket(bytes: ByteArray): CastSocket {
            val input = ByteArrayInputStream(bytes)
            return object : CastSocket {
                override fun read(count: Int): ByteArray = input.readNBytes(count)

                override fun write(bytes: ByteArray) = Unit

                override fun close() = input.close()
            }
        }
        assertNull(readCastFrameSize(socket(byteArrayOf()), littleEndian = false))
        assertFailsWith<IllegalStateException> { readCastFrameSize(socket(byteArrayOf(0, 0)), littleEndian = false) }
        assertEquals(42, readCastFrameSize(socket(byteArrayOf(0, 0, 0, 42)), littleEndian = false))
    }

    @Test
    fun handoffSeekRetriesOnceTheRendererPlaysAndKeepsPlayingWhenRejected() =
        runBlocking {
            for (acceptsSeekWhilePlaying in listOf(true, false)) {
                var playing = false
                var acceptedSeekTarget: String? = null
                val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
                server.createContext("/") { exchange ->
                    val action =
                        exchange.requestHeaders
                            .getFirst("SOAPAction")
                            .orEmpty()
                            .substringAfter('#')
                            .removeSuffix("\"")
                    val requestText = exchange.requestBody.use { it.readBytes().toString(Charsets.UTF_8) }
                    var status = 200
                    val body =
                        when {
                            exchange.requestMethod == "GET" -> {
                                """<root><device><friendlyName>Receiver</friendlyName><UDN>receiver</UDN><serviceList><service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType><controlURL>/control</controlURL></service></serviceList></device></root>"""
                            }

                            action == "Seek" && (!playing || !acceptsSeekWhilePlaying) -> {
                                status = 500
                                """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><s:Fault><detail><UPnPError xmlns="urn:schemas-upnp-org:control-1-0"><errorCode>701</errorCode><errorDescription>Transition not available</errorDescription></UPnPError></detail></s:Fault></s:Body></s:Envelope>"""
                            }

                            action == "GetTransportInfo" -> {
                                "<r><CurrentTransportState>${if (playing) "PLAYING" else "STOPPED"}</CurrentTransportState></r>"
                            }

                            else -> {
                                if (action == "Play") playing = true
                                if (action ==
                                    "Seek"
                                ) {
                                    acceptedSeekTarget = requestText.substringAfter("<Target>", "").substringBefore("</Target>", "")
                                }
                                "<response/>"
                            }
                        }
                    exchange.sendResponseHeaders(status, body.toByteArray().size.toLong())
                    exchange.responseBody.use { it.write(body.toByteArray()) }
                }
                server.start()
                val session = DlnaSession(this, "http://127.0.0.1:${server.address.port}/device.xml")
                try {
                    val media =
                        CastMedia(
                            SongItem("id", "Title", null, emptyList(), null),
                            null,
                            PlaybackResource("id", "https://media.example.test/audio", emptyMap(), null, null, mimeType = "audio/mp4"),
                            60_000,
                        )
                    session.load("http://127.0.0.1/audio", media, 30_000, true, 0.5f, 1)
                    assertTrue(playing)
                    assertEquals(if (acceptsSeekWhilePlaying) "00:00:30" else null, acceptedSeekTarget)
                    assertTrue(session.state.value.connected)
                    assertTrue(session.state.value.isPlaying)
                    assertEquals(if (acceptsSeekWhilePlaying) 30_000L else 0L, session.state.value.positionMs)
                } finally {
                    session.close()
                    server.stop(0)
                }
            }
        }

    @Test
    fun proxyDiagnosticsOmitSensitiveExceptionMessages() {
        PlaybackEventLog.clear()
        val previous = LogBridge.sink
        val logs = mutableListOf<Pair<String, String>>()
        val workerThread = Thread.currentThread()
        LogBridge.sink = { level, tag, message, error ->
            if (tag == "CastProxy" && Thread.currentThread() === workerThread) {
                assertNull(error)
                logs += level to message
            }
        }
        try {
            runCastProxyWorker { throw IllegalStateException("secret signed URL") }
            runCastProxyWorker { throw SocketException("secret token") }
            runCastProxyWorker { throw UnknownHostException("upstream unavailable") }
            runCastProxyWorker(isClosed = { true }) { throw IOException("shutdown") }
            assertEquals(listOf("WARN", "DEBUG", "DEBUG", "DEBUG"), logs.map { it.first })
            assertEquals(1, PlaybackEventLog.events.value.size)
            assertTrue(logs.none { "secret" in it.second })
        } finally {
            LogBridge.sink = previous
        }
    }

    @Test
    fun proxyValidatesUpstreamRangesAndLengthsBeforeSuccessHeaders() {
        data class Case(
            val status: Int,
            val contentRange: String?,
            val body: String,
            val requestRange: String? = "bytes=3-7",
            val expectedStatus: Int = 502,
            val expectedBody: String = "",
        )

        val cases =
            listOf(
                Case(416, "bytes */10", ""),
                Case(403, null, ""),
                Case(206, "bytes 2-6/10", "23456"),
                Case(206, "bytes 3-7/11", "34567"),
                Case(206, "bytes 3-7/*", "34567"),
                Case(206, null, "34567"),
                Case(206, "invalid", "34567"),
                Case(206, "bytes 3-7/10", "3456"),
                Case(206, "bytes 3-7/10", "345678"),
                Case(200, null, "0123456789"),
                Case(206, "bytes 3-7/10", "34567", expectedStatus = 206, expectedBody = "34567"),
                Case(206, "bytes 3-7/10", "", expectedStatus = 502),
                Case(206, " BYTES 3-7/10 ", "34567", expectedStatus = 206, expectedBody = "34567"),
                Case(200, null, "012345", requestRange = "bytes=0-4", expectedStatus = 502),
                Case(200, null, "0123456789", requestRange = "bytes=0-4", expectedStatus = 206, expectedBody = "01234"),
                Case(200, null, "0123456789", requestRange = null, expectedStatus = 200, expectedBody = "0123456789"),
                Case(206, "bytes 0-9/10", "0123456789", requestRange = null, expectedStatus = 200, expectedBody = "0123456789"),
            )
        val address = InetAddress.getLoopbackAddress()
        val media =
            CastMedia(
                SongItem("id", "Title", null, emptyList(), null),
                null,
                PlaybackResource(
                    "id",
                    "https://r1.googlevideo.com/videoplayback?sig=secret",
                    emptyMap(),
                    null,
                    null,
                    contentLengthBytes = 10L,
                    mimeType = "audio/mp4",
                ),
                0L,
            )
        for (case in cases) {
            PlaybackEventLog.clear()
            val upstreamRequests = mutableListOf<Request>()
            val upstream =
                OkHttpClient
                    .Builder()
                    .addInterceptor { chain ->
                        upstreamRequests += chain.request()
                        Response
                            .Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(case.status)
                            .message("Upstream")
                            .apply { case.contentRange?.let { header("Content-Range", it) } }
                            .body(case.body.toResponseBody())
                            .build()
                    }.build()
            val proxy = CastProxyServer(address, address, media, retryDelayMillis = 0L)
            CastProxyServer::class.java
                .getDeclaredField("client")
                .apply { isAccessible = true }
                .set(proxy, upstream)

            try {
                val path = URI(proxy.mediaUrl()).rawPath
                Socket(address, proxy.port).use { receiver ->
                    receiver.soTimeout = 5_000
                    receiver.getOutputStream().write(
                        buildString {
                            append("GET $path HTTP/1.1\r\nHost: localhost\r\n")
                            case.requestRange?.let { append("Range: $it\r\n") }
                            append("\r\n")
                        }.toByteArray(),
                    )
                    val response = receiver.getInputStream().bufferedReader().readText()
                    assertTrue(response.startsWith("HTTP/1.1 ${case.expectedStatus}"), case.toString())
                    assertEquals(case.expectedBody, response.substringAfter("\r\n\r\n"), case.toString())
                }

                val requestedRange = case.requestRange ?: "bytes=0-9"
                assertTrue(upstreamRequests.isNotEmpty(), case.toString())
                assertTrue(upstreamRequests.all { it.header("Range") == requestedRange }, case.toString())
                if (case.expectedStatus == 502) {
                    val event = PlaybackEventLog.events.value.last()
                    assertEquals(case.status.toString(), event.details["upstreamHttpStatus"])
                    assertEquals(requestedRange, event.details["requestedRange"])
                    assertEquals(case.contentRange, event.details["upstreamContentRange"])
                    assertEquals(case.body.length.toString(), event.details["upstreamContentLength"])
                }
                assertFalse(PlaybackEventLog.exportText().contains("sig=secret"))
            } finally {
                proxy.close()
            }
        }
    }

    @Test
    fun proxyRecoversAllWorkersFromReceiversThatStopReading() {
        val address = InetAddress.getLoopbackAddress()
        val bytes = ByteArray(16 * 1024 * 1024)
        val media =
            CastMedia(
                SongItem("id", "Title", null, emptyList(), null),
                null,
                PlaybackResource(
                    "id",
                    "https://r1.googlevideo.com/videoplayback",
                    emptyMap(),
                    null,
                    null,
                    contentLengthBytes = bytes.size.toLong(),
                    mimeType = "audio/mp4",
                ),
                0L,
            )
        val workerCount = 8
        val started = CountDownLatch(workerCount)
        val upstream =
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    started.countDown()
                    Response
                        .Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(206)
                        .message("Partial Content")
                        .header("Content-Range", "bytes 0-${bytes.lastIndex}/${bytes.size}")
                        .body(bytes.toResponseBody())
                        .build()
                }.build()
        val proxy = CastProxyServer(address, address, media, writeTimeoutMillis = 300)
        CastProxyServer::class.java
            .getDeclaredField("client")
            .apply { isAccessible = true }
            .set(proxy, upstream)
        val clients = mutableListOf<Socket>()
        try {
            val path = URI(proxy.mediaUrl()).rawPath
            repeat(workerCount) {
                val socket =
                    Socket().apply {
                        receiveBufferSize = 1024
                        connect(InetSocketAddress(address, proxy.port))
                    }
                clients += socket
                socket.getOutputStream().write("GET $path HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            Socket(address, proxy.port).use { client ->
                client.soTimeout = 5_000
                client.getOutputStream().write("HEAD $path HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
                assertTrue(
                    client
                        .getInputStream()
                        .bufferedReader()
                        .readLine()
                        .startsWith("HTTP/1.1 200"),
                )
            }
            val workers =
                CastProxyServer::class.java
                    .getDeclaredField("workers")
                    .apply { isAccessible = true }
                    .get(proxy) as ThreadPoolExecutor
            proxy.close()
            assertTrue(workers.awaitTermination(5, TimeUnit.SECONDS))
        } finally {
            clients.forEach(Socket::close)
            proxy.close()
        }
    }

    @Test
    fun replacingProxyMediaRevokesOldRequestsAndKeepsTheListener() =
        runBlocking {
            val address = InetAddress.getLoopbackAddress()
            val media =
                CastMedia(
                    "Song",
                    null,
                    PlaybackResource(
                        "id",
                        "https://r1.googlevideo.com/videoplayback",
                        emptyMap(),
                        null,
                        null,
                        contentLengthBytes = 10L,
                        mimeType = "audio/mp4",
                    ),
                    0L,
                )
            val proxy = CastProxyServer(address, address, media)
            val clients = mutableListOf<Socket>()
            try {
                val oldUrl = URI(proxy.mediaUrl())
                val stream =
                    CastProxyServer::class.java
                        .getDeclaredField("currentStream")
                        .apply { isAccessible = true }
                        .get(proxy)
                val sockets =
                    stream.javaClass
                        .getDeclaredField("sockets")
                        .apply { isAccessible = true }
                        .get(stream) as Set<*>
                repeat(4) {
                    clients +=
                        Socket(address, proxy.port).apply {
                            soTimeout = 2_000
                            getOutputStream().write("GET ${oldUrl.rawPath} HTTP/1.1\r\n".toByteArray())
                        }
                }
                withTimeout(5_000L) { while (sockets.size < 4) delay(10L) }
                val nextUrl = URI(proxy.stageMedia(media.copy(resource = media.resource.copy(contentLengthBytes = 25L))))
                proxy.commitMedia(nextUrl.toString())
                assertEquals(oldUrl.port, nextUrl.port)
                assertTrue(oldUrl.rawPath != nextUrl.rawPath)
                clients.forEach { assertEquals(-1, it.getInputStream().read()) }
                Socket(address, proxy.port).use { client ->
                    client.soTimeout = 2_000
                    client.getOutputStream().write("HEAD ${nextUrl.rawPath} HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
                    val response = client.getInputStream().bufferedReader().readText()
                    assertTrue(response.startsWith("HTTP/1.1 200"))
                    assertTrue(response.contains("Content-Length: 25\r\n"))
                }
                assertTrue(proxy.hasMediaRequest)
                Socket(address, proxy.port).use { client ->
                    client.soTimeout = 2_000
                    client.getOutputStream().write("HEAD ${oldUrl.rawPath} HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
                    assertTrue(
                        client
                            .getInputStream()
                            .bufferedReader()
                            .readText()
                            .startsWith("HTTP/1.1 404"),
                    )
                }
            } finally {
                proxy.close()
                clients.forEach(Socket::close)
            }
        }

    @Test
    fun googleCastMusicLoadPreservesSongMetadata() {
        val song =
            SongItem(
                "id",
                "Title",
                "https://example.com/art",
                listOf(ArtistTiny(null, "Artist"), ArtistTiny(null, "Guest")),
                AlbumTiny(null, "Album"),
            )
        val resource =
            PlaybackResource(
                "id",
                "https://example.com/audio",
                emptyMap(),
                null,
                Instant.DISTANT_FUTURE,
                mimeType = "audio/mp4; codecs=mp4a",
            )
        val media = CastMedia(song, song.thumbnail, resource, 12_000L)
        val payload = googleCastMediaInformation("http://proxy/audio", media)
        val metadata = payload.getValue("metadata").jsonObject
        assertEquals("audio/mp4", payload.getValue("contentType").jsonPrimitive.content)
        assertEquals("3", metadata.getValue("metadataType").jsonPrimitive.content)
        assertEquals(song.title, metadata.getValue("title").jsonPrimitive.content)
        assertEquals("Artist, Guest", metadata.getValue("artist").jsonPrimitive.content)
        assertEquals("Album", metadata.getValue("albumName").jsonPrimitive.content)
        assertEquals(
            song.thumbnail,
            metadata
                .getValue("images")
                .jsonArray
                .single()
                .jsonObject
                .getValue("url")
                .jsonPrimitive.content,
        )
        val missing =
            googleCastMediaInformation(
                "http://proxy/audio",
                media.copy(artist = null, album = null),
            ).getValue("metadata").jsonObject
        assertFalse("artist" in missing)
        assertFalse("albumName" in missing)
    }

    @Test
    fun portableWireCodecReadsAProtobufCastFrameAndRejectsTruncation() {
        val fixture = byteArrayOf(8, 0, 18, 1, 115, 26, 1, 114, 34, 1, 110, 40, 0, 50, 2, 123, 125)
        val message = CastWireMessage("s", "r", "n", "{}")
        assertEquals(message, decodeCastWireMessage(fixture))
        assertEquals(fixture.toList(), encodeCastWireMessage(message).toList())
        assertEquals(message, decodeCastWireMessage(fixture + byteArrayOf(64, 1, 74, 2, 7, 8)))
        assertEquals(message, decodeCastWireMessage(fixture + byteArrayOf(64) + ByteArray(9) { -1 } + byteArrayOf(1)))
        assertEquals("", decodeCastWireMessage(byteArrayOf(64, 1)).payload)
        assertEquals("", decodeCastWireMessage(byteArrayOf(40, 2)).payload)
        assertFails { decodeCastWireMessage(fixture.copyOf(fixture.size - 1)) }
        assertFails { decodeCastWireMessage(byteArrayOf(50, -128)) }
        assertFails { decodeCastWireMessage(fixture.copyOf().apply { this[12] = 1 }) }
        assertFails { decodeCastWireMessage(fixture + byteArrayOf(58, 0)) }
        assertFails { decodeCastWireMessage(byteArrayOf(40, 0, 58, 2, 0, 0)) }
        assertFails { decodeCastWireMessage(byteArrayOf(50, 2, 123, 125)) }
        assertEquals("{}", decodeCastWireMessage(byteArrayOf(40, 0, 50, 2, 123, 125)).payload)
        assertFails { decodeCastWireMessage(byteArrayOf(40, 0, 50, -126, -128, -128, -128, 16, 123, 125)) }
        assertFails { decodeCastWireMessage(byteArrayOf(40, 0, 50) + ByteArray(9) { -1 } + byteArrayOf(1)) }
        assertFails { decodeCastWireMessage(byteArrayOf(40) + ByteArray(9) { -128 } + byteArrayOf(2)) }
        assertFails { decodeCastWireMessage(byteArrayOf(-78, -128, -128, -128, 16, 2, 123, 125)) }
        assertEquals(256, castFrameSize(byteArrayOf(0, 1, 0, 0), littleEndian = true))
        assertEquals(256, castFrameSize(byteArrayOf(0, 0, 1, 0), littleEndian = false))
    }

    @Test
    fun castWireMessageRoundTrips() {
        val expected =
            CastWireMessage(
                sourceId = "sender-1",
                destinationId = "receiver-0",
                namespace = "urn:x-cast:test",
                payload = """{"type":"PING"}""",
            )

        assertEquals(expected, decodeCastWireMessage(encodeCastWireMessage(expected)))
    }

    @Test
    fun castDeviceAuthChallengeMatchesTheOpenScreenWireSchema() {
        // Reduced cast_channel.proto challenge with nonce 00..0f, PKCS#1 v1.5 and SHA-256.
        val fixture =
            (
                "0800120873656e6465722d301a0a72656365697665722d30222875726e3a782d636173743a636f6d2e676f6f676c652e" +
                    "636173742e74702e6465766963656175746828013a180a1608011210000102030405060708090a0b0c0d0e0f1801"
            ).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val message = decodeCastWireMessage(fixture)
        assertEquals("sender-0", message.sourceId)
        assertEquals("receiver-0", message.destinationId)
        assertEquals(CAST_AUTH_NAMESPACE, message.namespace)
        assertEquals("", message.payload)
        assertEquals(castAuthChallenge(ByteArray(16) { it.toByte() }).toList(), message.binaryPayload?.toList())
        assertEquals(fixture.toList(), encodeCastWireMessage(message).toList())
        assertFails { decodeCastWireMessage(fixture.copyOf(fixture.size - 1)) }
        assertFails { decodeCastWireMessage(fixture + byteArrayOf(50, 2, 123, 125)) }
        assertFails { decodeCastWireMessage(byteArrayOf(50, 2, 123, 125) + fixture) }
        assertFails { decodeCastAuthPayload(fixture) } // A challenge is not a receiver reply.
        assertFails { decodeCastAuthResponse(byteArrayOf(26, 2, 8, 0), ByteArray(16)) } // DeviceAuthMessage.error.
        assertFails { CastAuthProto(byteArrayOf(18, -1, -1, -1, -1, 15)) }
        assertFails { CastAuthProto(ByteArray(MAX_CAST_AUTH_SIZE + 1)) }
    }

    @Test
    fun googleCastLoadKeepsObservedReceiverVolume() {
        val loaded =
            CastSessionState(volume = 0.35f, mediaGeneration = 4L)
                .withGoogleCastMedia(durationMs = 12_000L, positionMs = 500L, autoplay = true)

        assertEquals(0.35f, loaded.volume)
        assertEquals(12_000L, loaded.durationMs)
        assertEquals(4L, loaded.mediaGeneration)
        assertTrue(loaded.isPlaying)
    }

    @Test
    fun fcastV3EndEventsRespectReplacementStopAndReplaySeek() =
        runBlocking {
            fun readPacket(input: InputStream): Pair<Int, String> {
                val header = input.readNBytes(4)
                assertEquals(4, header.size)
                val size = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).int
                val frame = input.readNBytes(size)
                assertEquals(size, frame.size)
                return (frame[0].toInt() and 255) to frame.copyOfRange(1, frame.size).decodeToString()
            }

            fun sendPacket(
                output: OutputStream,
                opcode: Int,
                body: String,
            ) {
                val bytes = body.encodeToByteArray()
                output.write(
                    ByteBuffer
                        .allocate(4)
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .putInt(bytes.size + 1)
                        .array(),
                )
                output.write(opcode)
                output.write(bytes)
                output.flush()
            }
            val address = InetAddress.getLoopbackAddress()
            val server = ServerSocket(0, 1, address).apply { soTimeout = 5_000 }
            val finishReplay = CompletableDeferred<Unit>()
            val playbackConfirmed = CompletableDeferred<Unit>()
            val replaySeek = CompletableDeferred<Unit>()
            val replayAsserted = CompletableDeferred<Unit>()
            val receiver =
                async(Dispatchers.IO) {
                    server.accept().use { socket ->
                        socket.soTimeout = 5_000
                        val input = socket.getInputStream()
                        val output = socket.getOutputStream()
                        assertEquals(11, readPacket(input).first)
                        sendPacket(output, 11, """{"version":3}""")
                        var subscribed = false
                        while (true) {
                            val (opcode, body) = readPacket(input)
                            if (opcode == 17) subscribed = body.contains("\"type\":1")
                            if (opcode == 1) break
                        }
                        assertTrue(subscribed)
                        sendPacket(output, 19, """{"event":{"type":1,"item":{"url":"http://localhost/first"}}}""")
                        assertEquals(1, readPacket(input).first)
                        sendPacket(output, 19, """{"event":{"type":1,"item":{"url":"http://localhost/first"}}}""")
                        sendPacket(output, 15, """{"generationTime":100,"playData":{"url":"http://localhost/first"}}""")
                        sendPacket(output, 6, """{"generationTime":101,"state":1}""")
                        sendPacket(output, 15, """{"generationTime":200,"playData":{"url":"http://localhost/second"}}""")
                        sendPacket(output, 6, """{"generationTime":199,"state":1}""")
                        sendPacket(output, 7, """{"volume":0.25}""")
                        finishReplay.await()
                        sendPacket(output, 6, """{"generationTime":201,"state":1}""")
                        playbackConfirmed.await()
                        sendPacket(output, 19, """{"event":{"type":1,"item":{"url":"http://localhost/second"}}}""")
                        replaySeek.await()
                        sendPacket(output, 19, """{"event":{"type":1,"item":{"url":"http://localhost/second"}}}""")
                        sendPacket(output, 7, """{"volume":0.4}""")
                        val (replayOpcode, replayBody) = readPacket(input)
                        assertEquals(1, replayOpcode)
                        assertEquals(
                            "12.0",
                            Json
                                .parseToJsonElement(replayBody)
                                .jsonObject["time"]
                                ?.jsonPrimitive
                                ?.content,
                        )
                        sendPacket(output, 7, """{"volume":0.45}""")
                        assertEquals(4, readPacket(input).first)
                        sendPacket(output, 6, """{"state":1,"time":0,"duration":60}""")
                        sendPacket(output, 7, """{"volume":0.5}""")
                        val (opcode, replay) = readPacket(input)
                        assertEquals(1, opcode)
                        assertEquals(
                            "25.0",
                            Json
                                .parseToJsonElement(replay)
                                .jsonObject["time"]
                                ?.jsonPrimitive
                                ?.content,
                        )
                        val (seekOpcode, seekBody) = readPacket(input)
                        assertEquals(5, seekOpcode)
                        assertEquals(
                            "35.0",
                            Json
                                .parseToJsonElement(seekBody)
                                .jsonObject["time"]
                                ?.jsonPrimitive
                                ?.content,
                        )
                        sendPacket(output, 6, """{"state":1,"time":35,"duration":60}""")
                        sendPacket(output, 7, """{"volume":0.75}""")
                        replayAsserted.await()
                    }
                }
            val session = FcastSession(this, address, server.localPort, "test")
            val media =
                CastMedia(
                    SongItem("id", "Title", null, emptyList(), null),
                    null,
                    PlaybackResource("id", "https://media.example.test/audio", emptyMap(), null, null, mimeType = "audio/mp4"),
                    60_000,
                )
            try {
                withTimeout(5_000) {
                    session.load("http://localhost/first", media, 0, true, 1f, 1)
                    session.state.first { it.hasEnded }
                    session.load("http://localhost/second", media, 0, true, 1f, 2)
                    session.state.first { it.volume == 0.25f }
                    assertFalse(session.state.value.hasEnded)
                    assertTrue(session.state.value.isBuffering)
                    finishReplay.complete(Unit)
                    session.state.first { it.isPlaying && !it.isBuffering }
                    playbackConfirmed.complete(Unit)
                    session.state.first { it.hasEnded }
                    assertFalse(session.state.value.isBuffering)
                    session.seekTo(12_000)
                    replaySeek.complete(Unit)
                    session.state.first { it.volume == 0.4f }
                    session.play()
                    session.state.first { it.volume == 0.45f }
                    session.stop()
                    session.state.first { it.volume == 0.5f }
                    assertFalse(session.state.value.isPlaying)
                    session.seekTo(25_000)
                    session.play()
                    session.seekTo(35_000)
                    session.state.first { it.volume == 0.75f }
                    assertEquals(35_000L, session.state.value.positionMs)
                    assertFalse(session.state.value.isBuffering)
                    replayAsserted.complete(Unit)
                    receiver.await()
                }
            } finally {
                session.close()
                server.close()
                receiver.cancel()
            }
        }

    @Test
    fun fcastRejectsOldPlaybackUpdatesWhileAReplacementLoads() {
        fun accepts(
            awaiting: Boolean = true,
            ended: Boolean = false,
            expectedDurationMs: Long = 10_000L,
            actualDurationMs: Long = 10_000L,
            expectedPositionMs: Long = 0L,
            actualPositionMs: Long = 0L,
            hasPosition: Boolean = true,
        ) = isCurrentFcastPlaybackUpdate(
            awaiting,
            ended,
            expectedDurationMs,
            actualDurationMs,
            expectedPositionMs,
            actualPositionMs,
            hasPosition,
        )

        assertFalse(accepts(ended = true))
        assertFalse(accepts(actualDurationMs = 20_000L))
        assertFalse(accepts(actualPositionMs = 9_000L))
        assertFalse(accepts(actualDurationMs = 0L, actualPositionMs = 9_000L))
        assertFalse(accepts(hasPosition = false))
        assertTrue(accepts(actualPositionMs = 1_000L))
        assertTrue(accepts(actualDurationMs = 0L, actualPositionMs = 1_000L))
        assertTrue(accepts(awaiting = false, ended = true, actualPositionMs = 10_000L))
    }

    @Test
    fun byteRangesStayInsideKnownMediaLength() {
        assertEquals(ByteRange(10, 19), parseByteRange("bytes=10-19", 100))
        assertEquals(ByteRange(90, 99), parseByteRange("bytes=-10", 100))
        assertEquals(ByteRange(95, 99), parseByteRange("bytes=95-200", 100))
        assertNull(parseByteRange("bytes=100-", 100))
        assertNull(parseByteRange("bytes=20-10", 100))
        assertNull(parseByteRange("items=0-1", 100))
    }

    @Test
    fun ssdpLocationHeaderIsCaseInsensitive() {
        val response =
            "HTTP/1.1 200 OK\r\n" +
                "CACHE-CONTROL: max-age=1800\r\n" +
                "Location: http://192.168.1.20:1400/xml/device_description.xml\r\n\r\n"

        assertEquals(
            "http://192.168.1.20:1400/xml/device_description.xml",
            parseSsdpLocation(response),
        )
        assertNull(parseSsdpLocation("HTTP/1.1 404 Not Found\r\nLocation: http://192.168.1.20/\r\n"))
        for (host in listOf("127.0.0.1", "0.0.0.0", "[::1]", "[::ffff:127.0.0.1]", "localhost", "8.8.8.8")) {
            assertNull(parseSsdpLocation("HTTP/1.1 200 OK\r\nLocation: http://$host:8080/device.xml\r\n"), host)
        }
    }

    @Test
    fun proxyAcceptsOnlyGoogleVideoMediaUrls() {
        assertEquals(
            "https://r1---sn.example.googlevideo.com/videoplayback?id=media",
            validatedGoogleVideoUrl("https://r1---sn.example.googlevideo.com/videoplayback?id=media"),
        )
        assertFails { validatedGoogleVideoUrl("http://r1---sn.example.googlevideo.com/videoplayback?id=media") }
        assertFails { validatedGoogleVideoUrl("https://googlevideo.com.evil.example/videoplayback") }
        assertFails { validatedGoogleVideoUrl("https://r1---sn.example.googlevideo.com/other") }
    }

    @Test
    fun proxyClientDisconnectDoesNotEscapeWorker() {
        runCastProxyWorker { throw SocketException("broken pipe") }
    }

    @Test
    fun samsungTrackDurationUsesTheLoadedTrackWhenKnown() {
        assertEquals(183_500L, dlnaTrackDurationMs(183_500L, 183_500L, "00:00:10.000", isSamsung = true))
        assertEquals(10_000L, dlnaTrackDurationMs(0L, 0L, "00:00:10", isSamsung = true))
        assertEquals(183_000L, dlnaTrackDurationMs(0L, 10_000L, "00:03:03", isSamsung = true))
        assertEquals(183_000L, dlnaTrackDurationMs(0L, 183_000L, "NOT_IMPLEMENTED", isSamsung = true))
        assertEquals(180_000L, dlnaTrackDurationMs(183_500L, 183_500L, "00:03:00", isSamsung = false))
    }

    @Test
    fun dlnaTimeRoundTrips() {
        assertEquals("01:02:03", formatDlnaTime(3_723_999L))
        assertEquals(3_723_000L, parseDlnaTime("01:02:03.500"))
        assertNull(parseDlnaTime("01:99:00"))
    }

    @Test
    fun pausedDlnaHandoffPreservesSeekUntilPlaybackStarts() =
        runBlocking {
            var playing = false
            var acceptedSeekTarget: String? = null
            val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
            server.createContext("/") { exchange ->
                val action =
                    exchange.requestHeaders
                        .getFirst("SOAPAction")
                        .orEmpty()
                        .substringAfter('#')
                        .removeSuffix("\"")
                val requestText = exchange.requestBody.use { it.readBytes().toString(Charsets.UTF_8) }
                var status = 200
                val body =
                    when {
                        exchange.requestMethod == "GET" -> {
                            """<root><device><friendlyName>Receiver</friendlyName><UDN>receiver</UDN><serviceList><service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType><controlURL>/control</controlURL></service></serviceList></device></root>"""
                        }

                        action == "Seek" && !playing -> {
                            status = 500
                            """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><s:Fault><detail><UPnPError xmlns="urn:schemas-upnp-org:control-1-0"><errorCode>701</errorCode><errorDescription>Transition not available</errorDescription></UPnPError></detail></s:Fault></s:Body></s:Envelope>"""
                        }

                        action == "GetTransportInfo" -> {
                            "<r><CurrentTransportState>${if (playing) "PLAYING" else "STOPPED"}</CurrentTransportState></r>"
                        }

                        else -> {
                            if (action == "Play") playing = true
                            if (action ==
                                "Seek"
                            ) {
                                acceptedSeekTarget = requestText.substringAfter("<Target>", "").substringBefore("</Target>", "")
                            }
                            "<response/>"
                        }
                    }
                exchange.sendResponseHeaders(status, body.toByteArray().size.toLong())
                exchange.responseBody.use { it.write(body.toByteArray()) }
            }
            server.start()
            val session = DlnaSession(this, "http://127.0.0.1:${server.address.port}/device.xml")
            try {
                val media =
                    CastMedia(
                        SongItem("id", "Title", null, emptyList(), null),
                        null,
                        PlaybackResource("id", "https://media.example.test/audio", emptyMap(), null, null, mimeType = "audio/mp4"),
                        60_000,
                    )
                session.load("http://127.0.0.1/audio", media, 30_000, false, 0.5f, 1)
                assertFalse(playing)
                assertFalse(session.state.value.isPlaying)
                assertEquals(30_000L, session.state.value.positionMs)
                assertNull(acceptedSeekTarget)
                session.play()
                assertTrue(playing)
                assertEquals("00:00:30", acceptedSeekTarget)
            } finally {
                session.close()
                server.stop(0)
            }
        }

    @Test
    fun castResolutionAcceptsDirectStreamReturnedByFallbackAttempt() =
        runBlocking {
            val directory = Files.createTempDirectory("cast-resolve-test").toFile()
            try {
                val song = SongItem("id", "Title", null, emptyList(), null)
                val direct =
                    PlaybackResource(
                        "id",
                        "https://r1---sn.example.googlevideo.com/videoplayback?id=media",
                        emptyMap(),
                        null,
                        null,
                        contentLengthBytes = 1024L,
                        mimeType = "audio/mp4",
                    )
                var failedOnce = false
                val resolver =
                    object : StreamResolver {
                        override suspend fun resolve(
                            videoId: String,
                            hints: ContentHints,
                            audioQuality: AudioQuality,
                            sourceSong: SongItem?,
                        ): PlaybackResource = error("unused")

                        override suspend fun resolveRemote(
                            videoId: String,
                            hints: ContentHints,
                            audioQuality: AudioQuality,
                            sourceSong: SongItem?,
                            refresh: Boolean,
                            excludedProfiles: Set<String>,
                        ): PlaybackResource {
                            if (!failedOnce) {
                                failedOnce = true
                                throw IOException("transient failure")
                            }
                            return if (audioQuality == AudioQuality.MP4) direct else direct.copy(mimeType = "audio/webm")
                        }

                        override suspend fun refresh(
                            videoId: String,
                            hints: ContentHints,
                            audioQuality: AudioQuality,
                            sourceSong: SongItem?,
                        ): PlaybackResource = error("unused")

                        override suspend fun reportPlaybackFailure(
                            videoId: String,
                            clientName: String?,
                            responseCode: Int?,
                            profileId: String?,
                            hints: ContentHints,
                            category: PlaybackFailureCategory,
                        ) = Unit

                        override suspend fun clearPlaybackFailures(videoId: String) = Unit

                        override suspend fun resetExtractionBackoff() = Unit

                        override suspend fun invalidateAttestation() = Unit

                        override suspend fun refreshPlayerConfigAfterStreamRejection(): Boolean = false

                        override suspend fun prewarm(mintPoToken: Boolean) = Unit
                    }
                val resolved =
                    resolveCastResource(
                        song = song,
                        protocol = CastProtocol.DLNA,
                        hints = ContentHints(wantVideo = false),
                        audioQuality = AudioQuality.HIGH,
                        workDirectory = directory,
                        resolver = resolver,
                        downloadRemote = { _, _ -> throw IOException("offline") },
                    )
                assertEquals(direct, resolved)
            } finally {
                directory.deleteRecursively()
            }
        }

    @Test
    fun sonosDescriptorUsesRoomNameAndEmbeddedRendererServices() {
        val xml =
            """<?xml version="1.0"?><root xmlns="urn:schemas-upnp-org:device-1-0"><device>""" +
                "<deviceType>urn:schemas-upnp-org:device:ZonePlayer:1</deviceType>" +
                "<friendlyName>192.168.1.20 - Sonos One - RINCON_ABC</friendlyName>" +
                "<manufacturer>Sonos, Inc.</manufacturer><UDN>uuid:RINCON_ABC</UDN><roomName>Kitchen</roomName>" +
                "<deviceList><device><deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType><serviceList>" +
                "<service><serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>" +
                "<controlURL>/MediaRenderer/RenderingControl/Control</controlURL></service>" +
                "<service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>" +
                "<controlURL>/MediaRenderer/AVTransport/Control</controlURL></service>" +
                "</serviceList></device></deviceList></device></root>"
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            thread(isDaemon = true) {
                server.accept().use { socket ->
                    val body = xml.toByteArray()
                    socket.getInputStream().bufferedReader().let { reader ->
                        while (!reader.readLine().isNullOrEmpty()) { }
                    }
                    socket.getOutputStream().write(
                        "HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray() + body,
                    )
                }
            }
            val descriptor = runBlocking { fetchDlnaDescriptor("http://127.0.0.1:${server.localPort}/xml/device_description.xml") }
            assertTrue(descriptor.isSonos)
            assertEquals("Kitchen", descriptor.name)
            assertEquals("http://127.0.0.1:${server.localPort}/MediaRenderer/AVTransport/Control", descriptor.avTransportUrl)
        }
    }

    @Test
    fun unexpectedDisconnectRetainsTheLastReceiverPositionAndPlayIntent() {
        val state =
            CastState(
                status = CastConnectionStatus.CONNECTED,
                device = CastDevice("id", "receiver", CastProtocol.GOOGLE_CAST, "127.0.0.1", 8009),
                isPlaying = true,
                positionMs = 42_000L,
                durationMs = 180_000L,
                mediaGeneration = 7L,
            )

        val disconnected = state.afterDisconnect(CastError.PLAYBACK_FAILED)

        assertEquals(42_000L, disconnected.positionMs)
        assertTrue(disconnected.isPlaying)
        assertEquals(7L, disconnected.mediaGeneration)
        assertEquals(CastConnectionStatus.DISCONNECTED, disconnected.status)
    }

    @Test
    fun disconnectPublishesOnlyTheRetainedFinalStateAfterCleanup() =
        runBlocking {
            val finalState =
                CastState(
                    isPlaying = true,
                    positionMs = 42_000L,
                    error = CastError.PLAYBACK_FAILED,
                    mediaGeneration = 7L,
                )
            val cleanupStarted = CompletableDeferred<Unit>()
            val finishCleanup = CompletableDeferred<Unit>()
            val published = mutableListOf<CastState>()
            val disconnect =
                async {
                    completeCastDisconnect(
                        finalState = finalState,
                        closeResources = {
                            cleanupStarted.complete(Unit)
                            finishCleanup.await()
                        },
                        publish = published::add,
                    )
                }

            cleanupStarted.await()
            assertTrue(published.isEmpty())
            finishCleanup.complete(Unit)
            disconnect.await()

            assertEquals(listOf(finalState), published)
        }

    @Test
    fun stopMarkerIsSetAfterQueuedMediaReplacement() =
        runBlocking {
            val operations = CastOperationLock()
            val replacementStarted = CompletableDeferred<Unit>()
            val releaseReplacement = CompletableDeferred<Unit>()
            val replacement =
                async {
                    operations.withLock {
                        replacementStarted.complete(Unit)
                        releaseReplacement.await()
                        markMediaActive()
                    }
                }
            replacementStarted.await()

            val stopSent = CompletableDeferred<Unit>()
            val stop =
                async {
                    operations.withStopMarker {
                        stopSent.complete(Unit)
                    }
                }
            yield()
            assertFalse(stopSent.isCompleted)

            releaseReplacement.complete(Unit)
            replacement.await()
            stop.await()
            assertTrue(operations.remoteStopRequested)
        }

    @Test
    fun localNetworkAddressClassification() {
        assertTrue(isLocalNetworkAddress(InetAddress.getByName("192.168.1.100")))
        assertTrue(isLocalNetworkAddress(InetAddress.getByName("10.0.0.5")))
        assertTrue(isLocalNetworkAddress(InetAddress.getByName("172.16.0.1")))
        assertTrue(isLocalNetworkAddress(InetAddress.getByName("127.0.0.1")))
        assertFalse(isLocalNetworkAddress(InetAddress.getByName("8.8.8.8")))
    }

    @Test
    fun proxyClosePreservesSharedOkHttpClientDispatcher() {
        val song =
            SongItem(
                "id",
                "Title",
                "https://example.com/art",
                listOf(ArtistTiny(null, "Artist")),
                AlbumTiny(null, "Album"),
            )
        val resource =
            PlaybackResource(
                "id",
                "https://r1---sn.example.googlevideo.com/videoplayback?id=media",
                emptyMap(),
                null,
                Instant.DISTANT_FUTURE,
                contentLengthBytes = 1024L,
                mimeType = "audio/mp4",
            )
        val media = CastMedia(song, song.thumbnail, resource, 12_000L)
        val proxy = CastProxyServer(InetAddress.getLoopbackAddress(), InetAddress.getLoopbackAddress(), media)
        proxy.close()
        assertFalse(sharedOkHttpClient.dispatcher.executorService.isShutdown)
        assertFalse(sharedOkHttpClient.dispatcher.executorService.isTerminated)
    }

    @Test
    fun proxyStitchesShortUpstreamRangesAndRefreshesRejectedUrls() {
        val bytes = "0123456789".toByteArray()
        val address = InetAddress.getLoopbackAddress()
        val expiredUrl = "https://r1---sn.example.googlevideo.com/videoplayback?sig=expired"
        val freshUrl = "https://r2---sn.example.googlevideo.com/videoplayback?sig=fresh"
        val resource =
            PlaybackResource("id", expiredUrl, emptyMap(), null, null, contentLengthBytes = bytes.size.toLong(), mimeType = "audio/mp4")
        val media = CastMedia(SongItem("id", "Title", null, emptyList(), null), null, resource, 183_500L)
        var transientFailures = 1
        val upstream =
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    val request = chain.request()
                    val response =
                        Response
                            .Builder()
                            .request(request)
                            .protocol(Protocol.HTTP_1_1)
                            .message("Upstream")
                    when {
                        request.url.queryParameter("sig") == "expired" -> {
                            response.code(403).body(ByteArray(0).toResponseBody()).build()
                        }

                        transientFailures-- > 0 -> {
                            response.code(503).body(ByteArray(0).toResponseBody()).build()
                        }

                        else -> {
                            // Googlevideo may return fewer bytes than requested, over chunked transfer encoding.
                            val (start, end) =
                                request
                                    .header("Range")!!
                                    .removePrefix("bytes=")
                                    .split('-')
                                    .map(String::toInt)
                            val shortEnd = minOf(end, start + 2)
                            val body = Buffer().write(bytes.copyOfRange(start, shortEnd + 1))
                            response
                                .code(206)
                                .header("Content-Range", "bytes $start-$shortEnd/${bytes.size}")
                                .body(body.asResponseBody(contentLength = -1L))
                                .build()
                        }
                    }
                }.build()
        val proxy =
            CastProxyServer(
                address,
                address,
                media,
                refreshResource = { resource.copy(url = freshUrl) },
                retryDelayMillis = 0L,
            )
        CastProxyServer::class.java
            .getDeclaredField("client")
            .apply { isAccessible = true }
            .set(proxy, upstream)
        try {
            val path = URI(proxy.mediaUrl()).rawPath
            assertTrue(path.endsWith(".m4a"), path)
            for ((range, expected) in listOf(null to "0123456789", "bytes=3-7" to "34567")) {
                Socket(address, proxy.port).use { receiver ->
                    receiver.soTimeout = 5_000
                    receiver.getOutputStream().write(
                        buildString {
                            append("GET $path HTTP/1.1\r\nHost: localhost\r\n")
                            append("getMediaInfo.sec: 1\r\n")
                            range?.let { append("Range: $it\r\n") }
                            append("\r\n")
                        }.toByteArray(),
                    )
                    val response = receiver.getInputStream().bufferedReader().readText()
                    assertTrue(response.startsWith(if (range == null) "HTTP/1.1 200" else "HTTP/1.1 206"), response)
                    assertTrue(response.contains("MediaInfo.sec: SEC_Duration=183500;\r\n"), response)
                    assertEquals(expected, response.substringAfter("\r\n\r\n"))
                }
            }
        } finally {
            proxy.close()
        }
    }

    @Test
    fun proxyServesStoredFilesByRangeAndDeletesTemporaryFilesOnReplacement() {
        val directory = Files.createTempDirectory("cast-proxy-test").toFile()
        val address = InetAddress.getLoopbackAddress()
        try {
            val stored = File(directory, "song.mp3").apply { writeText("0123456789") }
            val temporary = File(directory, "cast-sabr.m4a").apply { writeText("abcdef") }
            val song = SongItem("id", "Title", null, emptyList(), null)
            val storedResource =
                PlaybackResource(
                    "id",
                    stored.toURI().toString(),
                    emptyMap(),
                    null,
                    null,
                    contentLengthBytes = stored.length(),
                    mimeType = "audio/mpeg",
                    clientName = "local",
                )
            assertTrue(storedResource.isCastStream(CastProtocol.DLNA))
            assertFalse(storedResource.copy(url = "content://media/external/audio/1").isCastStream(CastProtocol.DLNA))
            assertFalse(storedResource.copy(mimeType = "audio/webm").isCastStream(CastProtocol.SONOS))
            val proxy = CastProxyServer(address, address, CastMedia(song, null, storedResource, 183_500L))

            fun probe(url: String): String =
                Socket(address, proxy.port).use { receiver ->
                    receiver.soTimeout = 5_000
                    receiver
                        .getOutputStream()
                        .write("HEAD ${URI(url).rawPath} HTTP/1.1\r\nHost: localhost\r\nGETMEDIAINFO.SEC: 1\r\n\r\n".toByteArray())
                    receiver
                        .getInputStream()
                        .bufferedReader()
                        .readText()
                        .also { assertTrue(it.startsWith("HTTP/1.1 200"), it) }
                }
            try {
                assertTrue(probe(proxy.mediaUrl()).contains("MediaInfo.sec: SEC_Duration=183500;\r\n"))
                val path = URI(proxy.mediaUrl()).rawPath
                assertTrue(path.endsWith(".mp3"), path)
                Socket(address, proxy.port).use { receiver ->
                    receiver.soTimeout = 5_000
                    receiver.getOutputStream().write("GET $path HTTP/1.1\r\nHost: localhost\r\nRange: bytes=2-5\r\n\r\n".toByteArray())
                    val response = receiver.getInputStream().bufferedReader().readText()
                    assertTrue(response.startsWith("HTTP/1.1 206"), response)
                    assertTrue(response.contains("Content-Range: bytes 2-5/10\r\n"), response)
                    assertTrue(response.contains("Content-Type: audio/mpeg\r\n"), response)
                    assertFalse(response.contains("MediaInfo.sec:"), response)
                    assertEquals("2345", response.substringAfter("\r\n\r\n"))
                }
                val temporaryResource =
                    storedResource.copy(
                        url = temporary.absolutePath,
                        contentLengthBytes = temporary.length(),
                        mimeType = "audio/mp4",
                        profileId = CAST_TEMPORARY_FILE_PROFILE,
                    )
                val temporaryUrl = proxy.stageMedia(CastMedia(song, null, temporaryResource, 0L))
                proxy.commitMedia(temporaryUrl)
                assertFalse(probe(temporaryUrl).contains("MediaInfo.sec:"))
                assertTrue(stored.exists())
                proxy.commitMedia(proxy.stageMedia(CastMedia(song, null, storedResource, 0L)))
                assertFalse(temporary.exists())
            } finally {
                proxy.close()
            }
            assertTrue(stored.exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    private val mp4Samples = List(5) { index -> ByteArray(300 + index) { (it + index).toByte() } }

    @Test
    fun fragmentsBecomeOneIndexedMediaBox() =
        withDirectory { directory ->
            val source = File(directory, "source.m4a").apply { writeBytes(fragmentedMp4()) }
            val target = File(directory, "target.m4a")
            assertTrue(isFragmentedMp4(source))

            writeProgressiveMp4(source, target)

            assertFalse(isFragmentedMp4(target))
            val bytes = target.readBytes()
            assertEquals(listOf("ftyp", "moov", "mdat"), topLevelTypes(bytes))
            val media = mp4Samples.fold(ByteArray(0)) { all, sample -> all + sample }
            assertContentEquals(media, bytes.copyOfRange(bytes.size - media.size, bytes.size))
        }

    @Test
    fun aFragmentDeclaringEndlessSamplesIsRejected() =
        withDirectory { directory ->
            val bytes = fragmentedMp4()
            val run = bytes.toString(Charsets.ISO_8859_1).indexOf("trun")
            ByteBuffer.wrap(bytes, run + 8, 4).putInt(Int.MAX_VALUE)
            val source = File(directory, "source.m4a").apply { writeBytes(bytes) }

            assertFailsWith<IllegalStateException> { writeProgressiveMp4(source, File(directory, "target.m4a")) }
        }

    @Test
    fun aFileMadeOfEndlessTinyBoxesIsRejected() =
        withDirectory { directory ->
            val boxes = ByteArrayOutputStream().apply { repeat(20_000) { write(box("free")) } }.toByteArray()
            val source = File(directory, "source.m4a").apply { writeBytes(fragmentedMp4() + boxes) }

            assertFailsWith<IllegalStateException> { isFragmentedMp4(source) }
        }

    @Test
    fun dlnaResourceIsRepackagedWithoutTouchingTheStoredFile() =
        withDirectory { directory ->
            val stored = File(directory, "stored.m4a").apply { writeBytes(fragmentedMp4()) }
            val resolved = resolveStored(stored, CastProtocol.DLNA, directory)

            assertNotEquals(stored.absolutePath, resolved.url)
            assertTrue(resolved.isCastTemporaryFile())
            assertEquals(File(resolved.url).length(), resolved.contentLengthBytes)
            assertTrue(stored.isFile)
            resolved.discardCastTemporaryFile()
            assertFalse(File(resolved.url).exists())
        }

    @Test
    fun otherReceiversKeepTheStoredFile() =
        withDirectory { directory ->
            val stored = File(directory, "stored.m4a").apply { writeBytes(fragmentedMp4()) }

            assertEquals(stored.absolutePath, resolveStored(stored, CastProtocol.SONOS, directory).url)
        }

    @Test
    fun unsupportedInitialSamplesDescriptionsAndEditListsAreRejected() =
        withDirectory { directory ->
            val variants =
                mapOf(
                    "initial.m4a" to fragmentedMp4(initialSamples = 1),
                    "description.m4a" to fragmentedMp4(descriptionIndex = 2),
                    "edited.m4a" to fragmentedMp4(withEditList = true),
                )
            for ((name, bytes) in variants) {
                val source = File(directory, name).apply { writeBytes(bytes) }
                assertFailsWith<IllegalStateException> { writeProgressiveMp4(source, File(directory, "target.m4a")) }
            }
        }

    @Test
    fun shortRangeResponsesStillCompleteTheDownload() =
        runBlocking {
            val data = ByteArray(300_000) { (it * 31).toByte() }
            val ranges = mutableListOf<String>()
            val engine =
                MockEngine { request ->
                    val range = request.headers[HttpHeaders.Range].orEmpty()
                    ranges += range
                    val match = Regex("bytes=(\\d+)-(\\d+)").find(range) ?: error("Missing Range header")
                    val start = match.groupValues[1].toLong()
                    val end = minOf(match.groupValues[2].toLong(), start + 39_999L, data.size - 1L)
                    respond(
                        ByteReadChannel(data.copyOfRange(start.toInt(), end.toInt() + 1)),
                        HttpStatusCode.PartialContent,
                        headersOf(
                            HttpHeaders.ContentRange to listOf("bytes $start-$end/${data.size}"),
                            HttpHeaders.ContentLength to listOf("${end - start + 1}"),
                            HttpHeaders.ContentType to listOf("audio/mp4"),
                        ),
                    )
                }
            val client = HttpClient(engine)
            try {
                val output = ByteArray(data.size)
                var written = 0L
                val resource =
                    PlaybackResource(
                        "id",
                        "https://r1---sn.example.googlevideo.com/videoplayback?id=media",
                        emptyMap(),
                        null,
                        null,
                        contentLengthBytes = data.size.toLong(),
                        mimeType = "audio/mp4",
                    )
                val (mimeType, downloaded) =
                    downloadAudioWithRanges(client, resource, maxBytes = 2_000_000L, allowShortRanges = true) { offset, bytes, length ->
                        bytes.copyInto(output, offset.toInt(), 0, length)
                        written += length
                    }
                assertEquals("audio/mp4", mimeType)
                assertEquals(data.size.toLong(), downloaded)
                assertEquals(data.size.toLong(), written)
                assertContentEquals(data, output)
                assertTrue(ranges.size > 1, "responses=${ranges.size}")
            } finally {
                client.close()
            }
        }

    private suspend fun resolveStored(
        file: File,
        protocol: CastProtocol,
        directory: File,
    ): PlaybackResource =
        requireNotNull(
            resolveCastResource(
                song = SongItem("id", "Title", null, emptyList(), null),
                protocol = protocol,
                hints = ContentHints(wantVideo = false),
                audioQuality = AudioQuality.HIGH,
                workDirectory = directory,
                storedResources = {
                    listOf(PlaybackResource("id", file.absolutePath, emptyMap(), null, null, mimeType = "audio/mp4"))
                },
                resolver = null,
            ),
        )

    private fun withDirectory(block: suspend (File) -> Unit) {
        val directory = Files.createTempDirectory("cast-mp4-test").toFile()
        try {
            runBlocking { block(directory) }
        } finally {
            directory.deleteRecursively()
        }
    }

    /** Two fragments laid out like YouTube's AAC files, holding three and two samples. */
    private fun fragmentedMp4(
        initialSamples: Int = 0,
        descriptionIndex: Int = 0,
        withEditList: Boolean = false,
    ): ByteArray {
        val sampleTable = box("stbl", box("stsd", ints(0, 0)), box("stsz", ints(0, initialSamples)))
        val information = box("minf", box("smhd", ints(0, 0)), box("dinf"), sampleTable)
        val media =
            box(
                "mdia",
                box("mdhd", ints(0, 0, 0, 44_100, 0, 0)),
                box("hdlr", ints(0, 0), "soun".toByteArray(), ints(0, 0, 0)),
                information,
            )
        val edits = if (withEditList) box("edts", box("elst", ints(0, 1))) else ByteArray(0)
        val track = box("trak", box("tkhd", ints(0, 0, 0, 1, 0)), edits, media)
        val movie = box("moov", track, box("mvex", box("trex", ints(0, 1, 1, 1_024, 0, 0))))
        return box("ftyp", "dash".toByteArray(), ints(0)) +
            movie +
            fragment(mp4Samples.take(3), descriptionIndex) +
            fragment(mp4Samples.drop(3), descriptionIndex)
    }

    private fun fragment(
        samples: List<ByteArray>,
        descriptionIndex: Int = 0,
    ): ByteArray {
        val headerFields =
            if (descriptionIndex == 0) ints(0x020000, 1) else ints(0x020002, 1, descriptionIndex)

        fun header(dataOffset: Int) =
            box(
                "moof",
                box(
                    "traf",
                    box("tfhd", headerFields),
                    box("trun", ints(0x000201, samples.size, dataOffset), ints(*samples.map { it.size }.toIntArray())),
                ),
            )
        return header(header(0).size + 8) + box("mdat", *samples.toTypedArray())
    }

    private fun box(
        type: String,
        vararg parts: ByteArray,
    ): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            writeInt(8 + parts.sumOf { it.size })
            writeBytes(type)
            parts.forEach(::write)
        }
        return bytes.toByteArray()
    }

    private fun ints(vararg values: Int): ByteArray = ByteBuffer.allocate(values.size * 4).apply { values.forEach(::putInt) }.array()

    private fun topLevelTypes(bytes: ByteArray): List<String> =
        buildList {
            var position = 0
            while (position < bytes.size) {
                add(String(bytes, position + 4, 4))
                position += ByteBuffer.wrap(bytes, position, 4).int
            }
        }
}
