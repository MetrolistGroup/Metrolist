package com.metrolist.shared.cast.sendspin

import com.metrolist.shared.cast.CastSocket
import com.metrolist.shared.cast.openCastSocket
import com.metrolist.shared.cast.read
import io.ktor.http.Url
import kotlin.concurrent.Volatile

/** Reads media from this device's own cast proxy at any position. One thread reads, any thread may [abort]. */
internal class SendspinHttpInput(
    val mediaUrl: String,
) {
    private val url = Url(mediaUrl)

    @Volatile
    private var socket: CastSocket? = null

    @Volatile
    var isAborted = false
        private set
    private var position = 0L

    /** Known after the first [read]. */
    var size = -1L
        private set

    /** Returns -1 at the end of the media. */
    fun read(
        from: Long,
        target: ByteArray,
        offset: Int,
        count: Int,
    ): Int {
        if (count == 0) return 0
        if (size in 0..from) return -1
        var failure: Exception? = null
        repeat(ATTEMPTS) {
            check(!isAborted) { "Media input closed" }
            try {
                if (socket == null || from < position || from - position > MAX_SKIP) openAt(from)
                val input = checkNotNull(socket)
                while (position < from) {
                    val skipped = input.read(minOf(from - position, MAX_SKIP).toInt()).size
                    check(skipped > 0) { "Media ended early" }
                    position += skipped
                }
                val bytes = input.read(count)
                check(bytes.isNotEmpty()) { "Media ended early" }
                bytes.copyInto(target, offset)
                position += bytes.size
                return bytes.size
            } catch (error: Exception) {
                failure = error
                closeSocket()
            }
        }
        throw checkNotNull(failure)
    }

    private fun openAt(from: Long) {
        closeSocket()
        val next = openCastSocket(url.host, url.port, tls = false, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)
        socket = next
        // An abort that ran before the assignment did not see this socket.
        if (isAborted) {
            next.close()
            error("Media input closed")
        }
        next.write(
            "GET ${url.encodedPath} HTTP/1.1\r\nHost: ${url.host}:${url.port}\r\nRange: bytes=$from-\r\nConnection: close\r\n\r\n"
                .encodeToByteArray(),
        )
        val header = StringBuilder()
        while (!header.endsWith("\r\n\r\n")) {
            val byte = next.read()
            check(byte >= 0 && header.length < MAX_HEADER) { "Malformed media response" }
            header.append(byte.toChar())
        }
        val lines = header.lines()
        check(lines.first().split(' ').getOrNull(1) == "206") { "Media request refused" }
        val range = lines.first { it.startsWith("Content-Range:", ignoreCase = true) }
        size = range.substringAfterLast('/').trim().toLong()
        position = from
    }

    fun abort() {
        isAborted = true
        closeSocket()
    }

    private fun closeSocket() {
        val _ = runCatching { socket?.close() }
        socket = null
    }

    private companion object {
        const val ATTEMPTS = 2
        const val MAX_SKIP = 256L * 1024
        const val MAX_HEADER = 16_384
        const val CONNECT_TIMEOUT_MS = 5_000

        // Longer than the proxy's own upstream timeouts.
        const val READ_TIMEOUT_MS = 45_000
    }
}
