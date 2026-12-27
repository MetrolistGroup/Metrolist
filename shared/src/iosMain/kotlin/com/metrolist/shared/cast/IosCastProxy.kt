@file:OptIn(ExperimentalForeignApi::class)

package com.metrolist.shared.cast

import com.metrolist.shared.playback.playbackAudioQuality
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.youtube.extraction.models.toContentHints
import com.metrolist.shared.youtube.playback.PlaybackResource
import io.ktor.client.request.headers
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.takeFrom
import io.ktor.utils.io.readAvailable
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import platform.Foundation.NSFileHandle
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.Foundation.closeFile
import platform.Foundation.fileHandleForReadingAtPath
import platform.Foundation.seekToFileOffset

internal fun validatedIosGoogleVideoUrl(value: String): Url =
    Url(value).also {
        require(it.protocol.name == "https" && it.host.endsWith(".googlevideo.com", true) && it.encodedPath == "/videoplayback")
        require(it.user == null && it.password == null && it.port == 443)
    }

internal class IosCastProxy(
    private val scope: CoroutineScope,
    receiver: String,
    private val protocol: CastProtocol,
    private val onFailure: () -> Unit,
) {
    private class Stream(
        val token: String,
        val media: CastMedia,
    ) {
        val resource = atomic(media.resource)
        val refresh = Mutex()
        var refreshCount = 0
    }

    private val receivers = atomic(setOf(receiver))
    private val current = atomic<Stream?>(null)
    private val lock = SynchronizedObject()
    private val clients = mutableMapOf<CastSocket, Job>()
    private var listener: IosCastHandle? = null
    private val ready = CompletableDeferred<Int>()
    private var local: String? = null
    private var port: Int? = null
    private val closed = atomic(false)
    val hasMediaRequest = atomic(false)

    suspend fun start() {
        val network = checkNotNull(IosCastNetwork.provider)
        local = withContext(Dispatchers.IO) { network.localAddress(receivers.value.first()) }
        require(local?.let(::isIosCastAddress) == true)
        listener =
            network.listen(0, { native, peer ->
                val socket = IosCastSocket(native)
                if (peer !in receivers.value || closed.value) {
                    socket.close()
                } else {
                    synchronized(lock) {
                        if (closed.value || clients.size >= 4) {
                            socket.close()
                        } else {
                            val job =
                                scope.launch(Dispatchers.IO) {
                                    try {
                                        serve(socket)
                                    } finally {
                                        socket.close()
                                        synchronized(lock) { clients.remove(socket) }
                                    }
                                }
                            clients[socket] = job
                        }
                    }
                }
            }, { ready.complete(it) }, {
                if (!closed.value && !ready.completeExceptionally(IllegalStateException("Cast stream port unavailable"))) {
                    close()
                    onFailure()
                }
            })
        checkNotNull(listener) { "Cast stream port unavailable" }
        if (closed.value) {
            close()
            error("Cast stream port unavailable")
        }
        port = (withTimeoutOrNull(8_000L) { ready.await() } ?: error("Cast stream port unavailable")).also { require(it in 1..65535) }
    }

    /** Any speaker of a Sonos group can take over as its coordinator, which then fetches the stream itself. */
    fun allowReceivers(hosts: Set<String>) {
        if (hosts.isNotEmpty()) receivers.value = hosts
    }

    /** Sendspin gets decoded audio, so this device reads its own proxy. */
    fun allowThisDevice() = allowReceivers(setOfNotNull(local))

    fun replace(media: CastMedia): String {
        val stream = Stream(NSUUID.UUID().UUIDString, media)
        synchronized(lock) {
            check(!closed.value)
            current.value = stream
            hasMediaRequest.value = false
            val previous = clients.toMap()
            clients.clear()
            previous.forEach { (socket, job) ->
                socket.close()
                job.cancel()
            }
        }
        return "http://${checkNotNull(local)}:${checkNotNull(port)}/${stream.token}/audio"
    }

    private suspend fun serve(socket: IosCastSocket) {
        try {
            socket.connection.setDeadline(timeoutMs = 8_000)
            val header = StringBuilder()
            while (!header.endsWith("\r\n\r\n")) {
                require(header.length < 16_384)
                val byte = socket.read()
                if (byte < 0) return
                require(byte in 9..127)
                header.append(byte.toChar())
            }
            socket.connection.setDeadline(timeoutMs = 0)
            val lines = header.toString().split("\r\n")
            val request = lines.first().split(' ')
            val method = request.getOrNull(0)
            val stream = current.value
            if (stream == null || request.getOrNull(1) != "/${stream.token}/audio") {
                respond(socket, 404)
                return
            }
            if (method !in setOf("GET", "HEAD")) {
                respond(socket, 405)
                return
            }
            val mediaInfoRequested =
                lines.any { it.substringBefore(':').equals("getMediaInfo.sec", true) && it.substringAfter(':').trim() == "1" }
            val rangeHeaders = lines.filter { it.substringBefore(':').equals("Range", true) }
            if (rangeHeaders.size > 1) {
                respond(socket, 416)
                return
            }
            val resource = stream.resource.value
            val size = requireNotNull(resource.contentLengthBytes).also { require(it > 0) }
            val rangeValue = rangeHeaders.firstOrNull()?.substringAfter(':')?.trim()
            val range = if (rangeValue == null) ByteRange(0, size - 1) else parseByteRange(rangeValue, size)
            if (range == null) {
                respond(socket, 416, "Content-Range: bytes */$size\r\n")
                return
            }
            val mime = requireNotNull(resource.mimeType).substringBefore(';').trim()
            require(!mime.contains('\r') && !mime.contains('\n'))
            val status = if (rangeValue == null) 200 else 206
            val headers =
                buildString {
                    append("Content-Type: $mime\r\nContent-Length: ${range.length}\r\nAccept-Ranges: bytes\r\n")
                    if (status == 206) append("Content-Range: bytes ${range.start}-${range.endInclusive}/$size\r\n")
                    appendDlnaHeaders(stream.media.durationMs, mediaInfoRequested)
                }
            // Validate and read the first upstream range before promising a successful media response.
            var offset = range.start
            val first = if (method == "GET") read(stream, offset, minOf(range.endInclusive, offset + 262_143)) else null
            socket.write("HTTP/1.1 $status OK\r\nConnection: close\r\n$headers\r\n".encodeToByteArray())
            if (method == "HEAD") return
            synchronized(lock) {
                if (current.value !== stream || closed.value) return
                hasMediaRequest.value = true
            }
            var chunk = checkNotNull(first)
            while (offset <= range.endInclusive && current.value === stream && !closed.value) {
                require(chunk.isNotEmpty())
                socket.write(chunk)
                offset += chunk.size
                if (offset > range.endInclusive) break
                chunk = read(stream, offset, minOf(range.endInclusive, offset + 262_143))
            }
        } catch (_: Exception) {
            // Socket closure cancels a replaced track or a failed upstream response without exposing signed URLs.
        }
    }

    private suspend fun read(
        stream: Stream,
        start: Long,
        end: Long,
    ): ByteArray {
        var resource = stream.resource.value
        val url = NSURL.URLWithString(resource.url)
        if (url?.isFileURL() == true) {
            val file = checkNotNull(NSFileHandle.fileHandleForReadingAtPath(checkNotNull(url.path)))
            try {
                file.seekToFileOffset(start.toULong())
                return checkNotNull(file.readDataUpToLength((end - start + 1).toULong(), error = null)).castBytes().also {
                    check(it.size.toLong() == end - start + 1)
                }
            } finally {
                file.closeFile()
            }
        }
        var target = validatedIosGoogleVideoUrl(resource.url).toString()
        var refreshed = false
        repeat(6) {
            val result =
                iosCastHttp
                    .prepareGet(target) {
                        headers {
                            resource.headers.filterKeys { !it.equals("Range", true) && !it.equals("Host", true) }.forEach { (name, value) ->
                                append(name, value)
                            }
                            append("Range", "bytes=$start-$end")
                        }
                    }.execute { response ->
                        if (response.status.value in setOf(301, 302, 303, 307, 308)) {
                            val location = checkNotNull(response.headers["Location"])
                            target =
                                validatedIosGoogleVideoUrl(URLBuilder(Url(target)).apply { takeFrom(location) }.buildString()).toString()
                            null
                        } else if (response.status.value in setOf(401, 403, 410) && !refreshed) {
                            refreshed = true
                            resource = refresh(stream, resource)
                            target = validatedIosGoogleVideoUrl(resource.url).toString()
                            null
                        } else {
                            val length =
                                upstreamRangeLength(
                                    response.status.value,
                                    response.headers["Content-Range"],
                                    start,
                                    end,
                                    requireNotNull(resource.contentLengthBytes),
                                    response.headers["Content-Length"]?.toLongOrNull() ?: -1,
                                )
                            require(length != null && length in 1..262_144)
                            val bytes = ByteArray(length.toInt())
                            val input = response.bodyAsChannel()
                            var offset = 0
                            while (offset < bytes.size) {
                                val count = input.readAvailable(bytes, offset, bytes.size - offset)
                                check(count > 0) { "Incomplete Cast upstream range" }
                                offset += count
                            }
                            bytes
                        }
                    }
            if (result != null) return result
        }
        error("Too many media redirects")
    }

    private suspend fun refresh(
        stream: Stream,
        rejected: PlaybackResource,
    ): PlaybackResource =
        stream.refresh.withLock {
            val currentResource = stream.resource.value
            if (currentResource !== rejected) return@withLock currentResource
            check(current.value === stream && !closed.value && stream.refreshCount < 2)
            stream.refreshCount++
            val song = checkNotNull(stream.media.queueEntry?.song)
            val resolver = checkNotNull(GlobalYouTubeRepository.streamResolver)
            val quality =
                castAudioQuality(protocol)
                    ?: playbackAudioQuality()
            val fresh =
                resolver.resolveRemote(
                    song.id,
                    song.toContentHints(wantVideo = false).forCastStream(protocol),
                    quality,
                    song,
                    refresh = true,
                )
            validatedIosGoogleVideoUrl(fresh.url)
            require(
                fresh.isDirectFile && !fresh.isLive && fresh.videoId == rejected.videoId &&
                    fresh.contentLengthBytes == rejected.contentLengthBytes && fresh.mimeType == rejected.mimeType &&
                    fresh.isPlayableOn(protocol),
            )
            stream.resource.value = fresh
            fresh
        }

    private fun respond(
        socket: CastSocket,
        status: Int,
        extra: String = "",
    ) {
        socket.write("HTTP/1.1 $status Error\r\nConnection: close\r\nContent-Length: 0\r\n$extra\r\n".encodeToByteArray())
    }

    fun close() {
        closed.value = true
        listener?.close()
        listener = null
        synchronized(lock) {
            current.value = null
            clients.forEach { (socket, job) ->
                socket.close()
                job.cancel()
            }
            clients.clear()
        }
    }
}
