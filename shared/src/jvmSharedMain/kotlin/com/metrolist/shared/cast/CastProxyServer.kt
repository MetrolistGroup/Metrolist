package com.metrolist.shared.cast

import com.metrolist.shared.network.PublicArtworkDns
import com.metrolist.shared.network.hasHttpTransportFailureInCauseChain
import com.metrolist.shared.network.sharedHttpTransportHandlesFailures
import com.metrolist.shared.network.sharedOkHttpClient
import com.metrolist.shared.playback.ffmpeg.DirectMediaRedirectInterceptor
import com.metrolist.shared.playback.ffmpeg.isTrustedDirectMediaEndpoint
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import com.metrolist.shared.youtube.playback.PlaybackResource
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okio.BufferedSink
import okio.buffer
import okio.sink
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal data class ByteRange(
    val start: Long,
    val endInclusive: Long,
) {
    val length: Long
        get() = endInclusive - start + 1L
}

internal fun parseByteRange(
    value: String?,
    contentLength: Long,
): ByteRange? {
    if (value == null || contentLength <= 0L) return null
    val match = Regex("""bytes=(\d*)-(\d*)""", RegexOption.IGNORE_CASE).matchEntire(value.trim()) ?: return null
    val startText = match.groupValues[1]
    val endText = match.groupValues[2]
    if (startText.isEmpty()) {
        val suffixLength = endText.toLongOrNull()?.takeIf { it > 0L } ?: return null
        val start = (contentLength - suffixLength).coerceAtLeast(0L)
        return ByteRange(start, contentLength - 1L)
    }
    val start = startText.toLongOrNull()?.takeIf { it < contentLength } ?: return null
    val end = endText.toLongOrNull()?.coerceAtMost(contentLength - 1L) ?: (contentLength - 1L)
    return end.takeIf { it >= start }?.let { ByteRange(start, it) }
}

internal fun runCastProxyWorker(
    isClosed: () -> Boolean = { false },
    block: () -> Unit,
) {
    try {
        block()
    } catch (error: Exception) {
        val kind = error.javaClass.simpleName
        val transportFailureLogged = sharedHttpTransportHandlesFailures && error.hasHttpTransportFailureInCauseChain()
        if (
            isClosed() ||
            error is SocketException ||
            error is SocketTimeoutException ||
            error is InterruptedException ||
            transportFailureLogged
        ) {
            Logger.d("CastProxy", "Client worker stopped ($kind)")
        } else {
            // Exception messages can contain signed upstream URLs or the proxy token.
            PlaybackEventLog.error(
                PlaybackEventKind.NETWORK,
                "CastProxy",
                "Client worker failed ($kind)",
                error,
            )
            Logger.w("CastProxy", "Client worker failed ($kind)")
        }
    }
}

/**
 * Bytes of [requestStart]..[requestEnd] an upstream response can supply from [requestStart], or null when it cannot.
 * Googlevideo may answer with a shorter 206 range than requested; the caller requests the remainder.
 */
internal fun upstreamRangeLength(
    status: Int,
    contentRange: String?,
    requestStart: Long,
    requestEnd: Long,
    totalLength: Long,
    bodyLength: Long = -1L,
): Long? =
    when (status) {
        206 -> {
            val parts =
                contentRange
                    ?.trim()
                    ?.let { Regex("""bytes (\d+)-(\d+)/(\d+)""", RegexOption.IGNORE_CASE).matchEntire(it) }
                    ?.groupValues
            val start = parts?.get(1)?.toLongOrNull()
            val end = parts?.get(2)?.toLongOrNull()
            val total = parts?.get(3)?.toLongOrNull()
            if (start == requestStart && end != null && end >= start && total == totalLength) {
                val rangeBytes = end - start + 1L
                if (bodyLength >= 0L && bodyLength != rangeBytes) {
                    null
                } else {
                    minOf(end, requestEnd) - start + 1L
                }
            } else {
                null
            }
        }

        200 -> {
            (requestEnd - requestStart + 1L).takeIf {
                requestStart == 0L && (bodyLength < 0L || bodyLength == totalLength)
            }
        }

        else -> {
            null
        }
    }

internal class CastProxyServer(
    private val receiverAddress: InetAddress,
    private val localAddress: InetAddress,
    media: CastMedia,
    private val writeTimeoutMillis: Long = 30_000L,
    streamPort: Int = 0,
    /** Returns a fresh resource for the same media after googlevideo rejects an expired or edge-bound URL. */
    private val refreshResource: (CastMedia) -> PlaybackResource? = { null },
    private val retryDelayMillis: Long = 500L,
) : Closeable {
    private data class UpstreamEndpoint(
        val url: String,
        val headers: Map<String, String>,
    )

    private class Stream(
        val media: CastMedia,
    ) {
        val localFile: File? = media.resource.castLocalFile()

        @Volatile var upstream: UpstreamEndpoint? =
            if (localFile == null) UpstreamEndpoint(validatedGoogleVideoUrl(media.resource.url), media.resource.headers) else null

        @Volatile var refreshCount = 0
        val contentLength =
            requireNotNull(media.resource.contentLengthBytes).also {
                require(it > 0L)
                require(localFile == null || localFile.length() == it)
            }
        val contentType = requireNotNull(media.resource.mimeType).substringBefore(';').trim()
        val chunkSize = media.resource.rangeChunkSizeBytes.takeIf { media.resource.useRangeChunks && it > 0L }
        val token = ByteArray(24).also(SecureRandom()::nextBytes).let(Base64.getUrlEncoder().withoutPadding()::encodeToString)
        val deletesFile = media.resource.profileId == CAST_TEMPORARY_FILE_PROFILE

        val sockets = ConcurrentHashMap.newKeySet<Socket>()
        val calls = ConcurrentHashMap.newKeySet<Call>()

        @Volatile var active = true

        @Volatile var requested = false
    }

    @Volatile private var currentStream = Stream(media)
    private val streams = ConcurrentHashMap<String, Stream>().apply { put(currentStream.token, currentStream) }
    private val server =
        ServerSocket().apply {
            try {
                reuseAddress = true
                try {
                    bind(InetSocketAddress(localAddress, streamPort), PROXY_BACKLOG)
                } catch (bindError: BindException) {
                    if (streamPort == 0) throw bindError
                    Logger.w("CastProxy", "Preferred port $streamPort busy, falling back to ephemeral port")
                    bind(InetSocketAddress(localAddress, 0), PROXY_BACKLOG)
                }
            } catch (error: Exception) {
                close()
                throw error
            }
        }

    // Receivers probe with HEAD and parallel range reads while an earlier read is still streaming.
    private val workers =
        ThreadPoolExecutor(
            PROXY_WORKERS,
            PROXY_WORKERS,
            0L,
            TimeUnit.MILLISECONDS,
            ArrayBlockingQueue(PROXY_BACKLOG),
            { runnable -> Thread(runnable, "cast-media-proxy").apply { isDaemon = true } },
        )
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val calls = ConcurrentHashMap.newKeySet<Call>()
    private val client = castMediaHttpClient

    @Volatile
    private var closed = false

    val port: Int
        get() = server.localPort

    private val acceptThread =
        thread(name = "cast-media-accept", isDaemon = true) {
            while (!closed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                if (!isAllowedClient(socket.inetAddress)) {
                    val _ = runCatching { socket.close() }
                    continue
                }
                sockets.add(socket)
                if (closed) {
                    closeClient(socket)
                    break
                }
                try {
                    workers.execute {
                        try {
                            runCastProxyWorker(isClosed = { closed }) { handle(socket) }
                        } finally {
                            closeClient(socket)
                        }
                    }
                } catch (_: RejectedExecutionException) {
                    closeClient(socket)
                }
            }
        }

    fun mediaUrl(): String = mediaUrl(currentStream)

    fun stageMedia(media: CastMedia): String {
        val stream = Stream(media)
        streams[stream.token] = stream
        return mediaUrl(stream)
    }

    fun commitMedia(url: String) {
        val token = mediaToken(url)
        currentStream = requireNotNull(streams[token])
        streams.keys.filter { it != token }.forEach { oldToken -> streams.remove(oldToken)?.let(::closeStream) }
    }

    fun discardMedia(url: String) {
        streams.remove(mediaToken(url))?.let(::closeStream)
    }

    val hasMediaRequest: Boolean
        get() = currentStream.requested

    private fun mediaUrl(stream: Stream): String {
        val rawHost = requireNotNull(localAddress.hostAddress).substringBefore('%')
        val host = if (rawHost.contains(':')) "[$rawHost]" else rawHost
        // DLNA TVs and older Sonos players pick a decoder from the extension as well as the Content-Type.
        return "http://$host:$port/media/${stream.token}${castFileExtension(stream.contentType)}"
    }

    private fun mediaToken(url: String): String = URI(url).rawPath.substringAfterLast('/').substringBefore('.')

    private fun isAllowedClient(clientAddress: InetAddress): Boolean {
        if (clientAddress == receiverAddress) return true
        if (clientAddress.hostAddress?.substringBefore('%') == receiverAddress.hostAddress?.substringBefore('%')) return true
        return isLocalNetworkAddress(clientAddress)
    }

    private fun handle(socket: Socket) {
        socket.use {
            if (!isAllowedClient(it.inetAddress)) {
                writeError(it, 403, "Forbidden")
                return
            }
            it.soTimeout = 15_000
            val input = BufferedInputStream(it.getInputStream())
            val requestLine = readAsciiLine(input, 8_192) ?: return
            val parts = requestLine.split(' ')
            val method = parts.getOrNull(0)
            val path = parts.getOrNull(1)?.substringBefore('?')
            if (method == "OPTIONS") {
                val sink = downstreamSink(it)
                val response =
                    buildString {
                        append("HTTP/1.1 204 No Content\r\n")
                        append("Access-Control-Allow-Origin: *\r\n")
                        append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n")
                        append("Access-Control-Allow-Headers: Range, Content-Type\r\n")
                        append("Access-Control-Max-Age: 86400\r\n")
                        append("Content-Length: 0\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                sink.write(response.toByteArray(Charsets.US_ASCII))
                sink.flush()
                return
            }
            val stream =
                path
                    ?.takeIf { it.startsWith("/media/") }
                    ?.removePrefix("/media/")
                    ?.substringBefore('.')
                    ?.let(streams::get)
            if ((method != "GET" && method != "HEAD") || stream == null) {
                writeError(it, 404, "Not Found")
                return
            }
            stream.sockets.add(it)
            try {
                if (!stream.active) return
                val headers = linkedMapOf<String, String>()
                var totalHeaderBytes = requestLine.length
                while (true) {
                    val line = readAsciiLine(input, 8_192) ?: return
                    totalHeaderBytes += line.length
                    if (totalHeaderBytes > 32_768) {
                        writeError(it, 431, "Request Header Fields Too Large")
                        return
                    }
                    if (line.isEmpty()) break
                    val separator = line.indexOf(':')
                    if (separator > 0) headers[line.substring(0, separator).trim().lowercase()] = line.substring(separator + 1).trim()
                }

                stream.requested = true
                val contentLength = stream.contentLength
                val requestedRange = headers["range"]
                val range = if (requestedRange == null) ByteRange(0L, contentLength - 1L) else parseByteRange(requestedRange, contentLength)
                if (range == null) {
                    writeRangeNotSatisfiable(it, stream.contentLength)
                    return
                }
                if (method == "HEAD") {
                    writeHeaders(downstreamSink(it), if (requestedRange == null) 200 else 206, range, requestedRange != null, stream)
                    return
                }
                val file = stream.localFile
                if (file != null) {
                    serveFile(it, file, range, requestedRange != null, stream)
                } else {
                    proxyRange(it, range, requestedRange != null, stream)
                }
            } finally {
                stream.sockets.remove(it)
            }
        }
    }

    private fun serveFile(
        socket: Socket,
        file: File,
        range: ByteRange,
        partialResponse: Boolean,
        stream: Stream,
    ) {
        RandomAccessFile(file, "r").use { source ->
            source.seek(range.start)
            socket.soTimeout = 0
            val output = downstreamSink(socket)
            writeHeaders(output, if (partialResponse) 206 else 200, range, partialResponse, stream)
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var remaining = range.length
            while (remaining > 0L && stream.active) {
                val count = source.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (count < 0) break
                output.write(buffer, 0, count)
                remaining -= count
            }
            output.flush()
        }
    }

    private fun proxyRange(
        socket: Socket,
        range: ByteRange,
        partialResponse: Boolean,
        stream: Stream,
    ) {
        var output: BufferedSink? = null
        var position = range.start
        var failures = 0
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (position <= range.endInclusive) {
            if (closed || !stream.active) return
            val requestEnd = stream.chunkSize?.let { minOf(range.endInclusive, position + it - 1L) } ?: range.endInclusive
            val upstream = requireNotNull(stream.upstream)
            val builder =
                Request
                    .Builder()
                    .url(upstream.url)
                    .get()
                    .header("Range", "bytes=$position-$requestEnd")
            upstream.headers.forEach { (name, value) ->
                if (!name.equals("Range", ignoreCase = true)) builder.header(name, value)
            }
            val call = client.newCall(builder.build())
            calls.add(call)
            stream.calls.add(call)
            var copied = 0L
            var status: Int? = null
            try {
                if (closed || !stream.active) {
                    call.cancel()
                    return
                }
                val response =
                    try {
                        call.execute()
                    } catch (_: IOException) {
                        if (closed || !stream.active) return
                        null
                    }
                response?.use { upstreamResponse ->
                    status = upstreamResponse.code
                    val bodyLength = upstreamResponse.body.contentLength()
                    val available =
                        upstreamRangeLength(
                            upstreamResponse.code,
                            upstreamResponse.header("Content-Range"),
                            position,
                            requestEnd,
                            stream.contentLength,
                            bodyLength,
                        )
                    if (available == null) {
                        logRejectedRange(
                            upstreamResponse.code,
                            upstreamResponse.header("Content-Range"),
                            bodyLength,
                            position,
                            requestEnd,
                        )
                        return@use
                    }
                    val source = upstreamResponse.body.byteStream()
                    while (copied < available) {
                        // Upstream read failures resume from the copied position; receiver write failures end the request.
                        val count =
                            try {
                                source.read(buffer, 0, minOf(buffer.size.toLong(), available - copied).toInt())
                            } catch (_: IOException) {
                                if (closed || !stream.active) return
                                -1
                            }
                        if (count < 0) break
                        if (count == 0) continue
                        val sink =
                            output ?: downstreamSink(socket).also { sink ->
                                socket.soTimeout = 0
                                writeHeaders(sink, if (partialResponse) 206 else 200, range, partialResponse, stream)
                                output = sink
                            }
                        sink.write(buffer, 0, count)
                        copied += count
                    }
                    if (copied == 0L) {
                        logRejectedRange(
                            upstreamResponse.code,
                            upstreamResponse.header("Content-Range"),
                            bodyLength,
                            position,
                            requestEnd,
                        )
                    }
                }
            } finally {
                calls.remove(call)
                stream.calls.remove(call)
            }
            position += copied
            if (copied > 0L) {
                failures = 0
                continue
            }
            failures++
            if (failures > MAX_UPSTREAM_RETRIES) break
            if (status == 401 || status == 403 || status == 404 || status == 410 || status == 503) {
                refreshUpstream(stream, upstream.url)
            }
            if (retryDelayMillis > 0L) Thread.sleep(retryDelayMillis * failures)
        }
        val sink = output
        when {
            sink != null -> sink.flush()
            position > range.endInclusive -> Unit
            else -> writeError(socket, 502, "Bad Gateway")
        }
    }

    private fun refreshUpstream(
        stream: Stream,
        failedUrl: String,
    ) {
        synchronized(stream) {
            // Another worker already replaced the URL that failed.
            if (stream.upstream?.url != failedUrl || stream.refreshCount >= MAX_UPSTREAM_REFRESHES) return
            stream.refreshCount++
            val refreshed =
                try {
                    refreshResource(stream.media)
                } catch (error: Exception) {
                    if (error is InterruptedException) throw error
                    Logger.w("CastProxy", "Stream refresh failed (${error.javaClass.simpleName})")
                    null
                } ?: return
            if (refreshed.contentLengthBytes != stream.contentLength || refreshed.isSabr) {
                Logger.w("CastProxy", "Stream refresh returned a different rendition")
                return
            }
            val url = runCatching { validatedGoogleVideoUrl(refreshed.url) }.getOrNull() ?: return
            stream.upstream = UpstreamEndpoint(url, refreshed.headers)
            Logger.d("CastProxy", "Stream URL refreshed after an upstream rejection")
        }
    }

    private fun logRejectedRange(
        status: Int,
        contentRange: String?,
        bodyLength: Long,
        start: Long,
        end: Long,
    ) {
        PlaybackEventLog.error(
            kind = PlaybackEventKind.NETWORK,
            message = "[CastProxy] Upstream rejected range request",
            details =
                buildMap {
                    put("upstreamHttpStatus", status.toString())
                    put("requestedRange", "bytes=$start-$end")
                    contentRange?.let { put("upstreamContentRange", it) }
                    put("upstreamContentLength", bodyLength.toString())
                },
            error = IllegalStateException("HTTP $status"),
        )
        Logger.w("CastProxy", "Upstream rejected range request (HTTP $status)")
    }

    private fun downstreamSink(socket: Socket): BufferedSink =
        socket.sink().apply { timeout().timeout(writeTimeoutMillis, TimeUnit.MILLISECONDS) }.buffer()

    private fun writeHeaders(
        output: BufferedSink,
        status: Int,
        range: ByteRange,
        partial: Boolean,
        stream: Stream,
    ) {
        val contentLength = stream.contentLength
        val reason = if (status == 206) "Partial Content" else "OK"
        val headers =
            buildString {
                append("HTTP/1.1 $status $reason\r\n")
                append("Content-Type: ${stream.contentType}\r\n")
                append("Content-Length: ${range.length}\r\n")
                append("Accept-Ranges: bytes\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n")
                append("Access-Control-Allow-Headers: Range, Content-Type\r\n")
                append("Access-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges\r\n")
                append("Cache-Control: no-store\r\n")
                append("Connection: close\r\n")
                append("transferMode.dlna.org: Streaming\r\n")
                append("contentFeatures.dlna.org: $DLNA_CONTENT_FEATURES\r\n")
                if (partial) append("Content-Range: bytes ${range.start}-${range.endInclusive}/$contentLength\r\n")
                append("\r\n")
            }
        output.write(headers.toByteArray(Charsets.US_ASCII))
        output.flush()
    }

    private fun writeRangeNotSatisfiable(
        socket: Socket,
        contentLength: Long,
    ) {
        val output = downstreamSink(socket)
        output.write(
            "HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$contentLength\r\nConnection: close\r\n\r\n"
                .toByteArray(Charsets.US_ASCII),
        )
        output.flush()
    }

    private fun writeError(
        socket: Socket,
        status: Int,
        reason: String,
    ) {
        val output = downstreamSink(socket)
        output.write("HTTP/1.1 $status $reason\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
        output.flush()
    }

    private fun closeStream(stream: Stream) {
        stream.active = false
        stream.sockets.forEach(::closeClient)
        stream.calls.forEach(Call::cancel)
        if (stream.deletesFile) deleteCastTemporaryFile(stream.localFile)
    }

    private fun closeClient(socket: Socket) {
        val _ = runCatching { socket.close() }
        sockets.remove(socket)
    }

    override fun close() {
        closed = true
        val _ =
            runCatching {
                server.close()
                // The JDK can defer closing the listener until the blocked accept call exits.
                if (Thread.currentThread() !== acceptThread) acceptThread.join(ACCEPT_THREAD_JOIN_TIMEOUT_MS)
            }
        workers.shutdownNow()
        sockets.forEach(::closeClient)
        calls.forEach(Call::cancel)
        streams.values.forEach(::closeStream)
    }
}

private const val PROXY_WORKERS = 8
private const val PROXY_BACKLOG = 16
private const val ACCEPT_THREAD_JOIN_TIMEOUT_MS = 2_000L
private const val MAX_UPSTREAM_RETRIES = 3
private const val MAX_UPSTREAM_REFRESHES = 2

private val castMediaHttpClient by lazy {
    sharedOkHttpClient
        .newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        // Uncached tracks redirect to another googlevideo edge; follow only trusted media endpoints.
        .addInterceptor(DirectMediaRedirectInterceptor)
        .dns(PublicArtworkDns)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
}

/** Reads the byte size of a direct stream that the extractor returned without one. */
internal fun probeCastContentLength(resource: PlaybackResource): Long? {
    val url = validatedGoogleVideoUrl(resource.url)
    url
        .toHttpUrlOrNull()
        ?.queryParameter("clen")
        ?.toLongOrNull()
        ?.takeIf { it > 0L }
        ?.let { return it }
    val builder = Request.Builder().url(url).head()
    resource.headers.forEach { (name, value) -> if (!name.equals("Range", ignoreCase = true)) builder.header(name, value) }
    return castMediaHttpClient.newCall(builder.build()).execute().use { response ->
        response.header("Content-Length")?.toLongOrNull()?.takeIf { response.code == 200 && it > 0L }
    }
}

internal fun validatedGoogleVideoUrl(value: String): String {
    val uri = URI(value)
    require(uri.scheme.equals("https", true))
    require(uri.userInfo == null && uri.fragment == null)
    require(uri.port == -1 || uri.port == 443)
    val url = requireNotNull(uri.toString().toHttpUrlOrNull())
    require(isTrustedDirectMediaEndpoint(url))
    return uri.toString()
}

private fun readAsciiLine(
    input: BufferedInputStream,
    maxLength: Int,
): String? {
    val bytes = ArrayList<Byte>()
    while (bytes.size <= maxLength) {
        val value = input.read()
        if (value < 0) return null
        if (value == '\n'.code) {
            if (bytes.lastOrNull() == '\r'.code.toByte()) bytes.removeAt(bytes.lastIndex)
            return bytes.toByteArray().toString(Charsets.US_ASCII)
        }
        bytes += value.toByte()
    }
    return null
}
