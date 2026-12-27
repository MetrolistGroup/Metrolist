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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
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
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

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

internal class CastProxyServer(
    private val receiverAddress: InetAddress,
    private val localAddress: InetAddress,
    media: CastMedia,
    private val writeTimeoutMillis: Long = 30_000L,
    streamPort: Int = 0,
    /** Returns a fresh resource for the same media after googlevideo rejects an expired or edge-bound URL. */
    private val refreshResource: (CastMedia) -> PlaybackResource? = { null },
    private val retryDelayMillis: Long = 500L,
    /** Serves fragmented MP4 audio as a progressive file, for renderers that cannot play fragments. */
    private val progressiveMp4: Boolean = false,
) : Closeable {
    private data class UpstreamEndpoint(
        val url: String,
        val headers: Map<String, String>,
    )

    private inner class Stream(
        val media: CastMedia,
    ) {
        val localFile: File? = media.resource.castLocalFile()

        @Volatile var upstream: UpstreamEndpoint? =
            if (localFile == null) UpstreamEndpoint(validatedGoogleVideoUrl(media.resource.url), media.resource.headers) else null

        @Volatile var refreshCount = 0
        val sourceLength =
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

        /** Null when the source is served as it is. The first request waits for the index to be read. */
        val progressive: ProgressiveMp4? by lazy { if (progressiveMp4) readProgressive(this) else null }
        val contentLength: Long
            get() = progressive?.length ?: sourceLength

        @Volatile var active = true

        @Volatile var requested = false
    }

    @Volatile private var currentStream = Stream(media)
    private val streams = ConcurrentHashMap<String, Stream>().apply { put(currentStream.token, currentStream) }
    private val server =
        ServerSocket().apply {
            try {
                reuseAddress = true
                bind(InetSocketAddress(localAddress, streamPort), PROXY_BACKLOG)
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

    init {
        prepareProgressive(currentStream)
    }

    fun mediaUrl(): String = mediaUrl(currentStream)

    fun stageMedia(media: CastMedia): String {
        val stream = Stream(media)
        streams[stream.token] = stream
        prepareProgressive(stream)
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

    /** Reads the index while the receiver is still loading the URL. */
    private fun prepareProgressive(stream: Stream) {
        if (!progressiveMp4) return
        try {
            workers.execute { runCastProxyWorker(isClosed = { closed || !stream.active }) { stream.progressive } }
        } catch (_: RejectedExecutionException) {
            // The first request reads the index instead.
        }
    }

    private fun readProgressive(stream: Stream): ProgressiveMp4? {
        if (stream.contentType.lowercase() !in fragmentedAudioTypes) return null
        val file = stream.localFile
        return try {
            runBlocking(Dispatchers.IO.limitedParallelism(PARALLEL_INDEX_READS)) {
                if (file != null) {
                    RandomAccessFile(file, "r").use { source ->
                        readProgressiveMp4(stream.sourceLength) { offset, count ->
                            synchronized(source) {
                                source.seek(offset)
                                ByteArray(count).also(source::readFully)
                            }
                        }
                    }
                } else {
                    readProgressiveMp4(stream.sourceLength, MAX_REMOTE_FRAGMENTS, upstreamIndexReader(stream))
                }
            }
        } catch (error: InterruptedException) {
            throw error
        } catch (error: Exception) {
            if (!closed && stream.active) {
                PlaybackEventLog.warn(
                    kind = PlaybackEventKind.NETWORK,
                    message = "[CastProxy] Serving fragmented MP4 unchanged",
                    details = mapOf("reason" to (error.message ?: error.javaClass.simpleName)),
                )
            }
            null
        }
    }

    /** Googlevideo answers 401 for a while after about 100 requests in quick succession, so later reads are spaced out. */
    private fun upstreamIndexReader(stream: Stream): (Long, Int) -> ByteArray {
        val started = System.nanoTime()
        val deadline = started + TimeUnit.MILLISECONDS.toNanos(INDEX_TIMEOUT_MS)
        val reads = AtomicInteger()
        return { offset, count ->
            val dueMs = (reads.getAndIncrement() - INDEX_READ_BURST) * INDEX_READ_INTERVAL_MS
            val waitMs = dueMs - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            if (waitMs > 0L) Thread.sleep(waitMs)
            val bytes = ByteArray(count)
            val complete =
                copyUpstream(stream, ByteRange(offset, offset + count - 1L), deadline) { position, buffer, copied ->
                    buffer.copyInto(bytes, (position - offset).toInt(), 0, copied)
                }
            if (!complete) throw IOException("MP4 index could not be read in time")
            bytes
        }
    }

    private fun mediaUrl(stream: Stream): String {
        val rawHost = requireNotNull(localAddress.hostAddress).substringBefore('%')
        val host = if (rawHost.contains(':')) "[$rawHost]" else rawHost
        // DLNA TVs and older Sonos players pick a decoder from the extension as well as the Content-Type.
        return "http://$host:$port/media/${stream.token}${castFileExtension(stream.contentType)}"
    }

    private fun mediaToken(url: String): String = URI(url).rawPath.substringAfterLast('/').substringBefore('.')

    private fun isAllowedClient(clientAddress: InetAddress): Boolean {
        // Sendspin sessions read the media on this device.
        if (clientAddress == receiverAddress || clientAddress == localAddress) return true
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
                val responseHeaders = mediaHeaders(stream, range, requestedRange != null, headers["getmediainfo.sec"] == "1")
                if (method == "HEAD") {
                    downstreamSink(it).write(responseHeaders).flush()
                    return
                }
                serve(it, range, responseHeaders, stream)
            } finally {
                stream.sockets.remove(it)
            }
        }
    }

    private fun serve(
        socket: Socket,
        range: ByteRange,
        responseHeaders: ByteArray,
        stream: Stream,
    ) {
        var output: BufferedSink? = null

        fun sink(): BufferedSink =
            output ?: downstreamSink(socket).also { sink ->
                socket.soTimeout = 0
                sink.write(responseHeaders).flush()
                output = sink
            }

        val progressive = stream.progressive
        if (progressive != null && range.start < progressive.header.size) {
            val start = range.start.toInt()
            sink().write(progressive.header, start, minOf(range.length, progressive.header.size - range.start).toInt())
        }
        val source = if (progressive == null) range else progressive.sourceRange(range)
        val write = { position: Long, buffer: ByteArray, count: Int ->
            if (progressive == null) {
                val _ = sink().write(buffer, 0, count)
            } else {
                progressive.copySamples(position, count) { offset, length -> sink().write(buffer, offset, length) }
            }
        }
        if (source != null) {
            val file = stream.localFile
            if (file != null) copyFile(file, source, stream, write) else copyUpstream(stream, source, write = write)
        }
        val started = output
        when {
            started != null -> started.flush()
            closed || !stream.active -> Unit
            else -> writeError(socket, 502, "Bad Gateway")
        }
    }

    private fun copyFile(
        file: File,
        range: ByteRange,
        stream: Stream,
        write: (position: Long, buffer: ByteArray, count: Int) -> Unit,
    ) {
        RandomAccessFile(file, "r").use { source ->
            source.seek(range.start)
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var position = range.start
            while (position <= range.endInclusive && stream.active) {
                val count = source.read(buffer, 0, minOf(buffer.size.toLong(), range.endInclusive - position + 1L).toInt())
                if (count < 0) break
                write(position, buffer, count)
                position += count
            }
        }
    }

    /** Copies [range] of the googlevideo source and returns whether all of it arrived before [deadlineNanos]. */
    private fun copyUpstream(
        stream: Stream,
        range: ByteRange,
        deadlineNanos: Long? = null,
        write: (position: Long, buffer: ByteArray, count: Int) -> Unit,
    ): Boolean {
        var position = range.start
        var failures = 0
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (position <= range.endInclusive) {
            if (closed || !stream.active) return false
            val remainingNanos = deadlineNanos?.let { it - System.nanoTime() }
            if (remainingNanos != null && remainingNanos <= 0L) return false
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
            if (remainingNanos != null) call.timeout().timeout(remainingNanos, TimeUnit.NANOSECONDS)
            calls.add(call)
            stream.calls.add(call)
            var copied = 0L
            var status: Int? = null
            try {
                if (closed || !stream.active) {
                    call.cancel()
                    return false
                }
                val response =
                    try {
                        call.execute()
                    } catch (_: IOException) {
                        if (closed || !stream.active) return false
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
                            stream.sourceLength,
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
                                if (closed || !stream.active) return false
                                -1
                            }
                        if (count < 0) break
                        if (count == 0) continue
                        write(position + copied, buffer, count)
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
            if (status == 401 || status == 403 || status == 410) {
                // A refresh can take far longer than the deadline, and playback needs the few that are allowed.
                if (deadlineNanos != null) return false
                refreshUpstream(stream, upstream.url)
            }
            if (retryDelayMillis > 0L) Thread.sleep(retryDelayMillis * failures)
        }
        return position > range.endInclusive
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
            if (refreshed.contentLengthBytes != stream.sourceLength || refreshed.isSabr) {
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

    private fun mediaHeaders(
        stream: Stream,
        range: ByteRange,
        partial: Boolean,
        mediaInfoRequested: Boolean,
    ): ByteArray =
        buildString {
            append(if (partial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
            append("Content-Type: ${stream.contentType}\r\n")
            append("Content-Length: ${range.length}\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Connection: close\r\n")
            appendDlnaHeaders(stream.media.durationMs, mediaInfoRequested)
            if (partial) append("Content-Range: bytes ${range.start}-${range.endInclusive}/${stream.contentLength}\r\n")
            append("\r\n")
        }.toByteArray(Charsets.US_ASCII)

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
private const val PARALLEL_INDEX_READS = 8
private const val INDEX_READ_BURST = 60
private const val INDEX_READ_INTERVAL_MS = 25L

// Receivers give up on a request that stays unanswered. YouTube's fragments last ten seconds, so this is 25 minutes.
private const val MAX_REMOTE_FRAGMENTS = 150
private const val INDEX_TIMEOUT_MS = 5_000L

private val fragmentedAudioTypes = setOf("audio/mp4", "audio/x-m4a")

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
