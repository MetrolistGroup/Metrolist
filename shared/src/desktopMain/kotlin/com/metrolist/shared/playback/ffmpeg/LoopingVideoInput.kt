package com.metrolist.shared.playback.ffmpeg

import coil3.disk.DiskCache
import com.metrolist.shared.api.artwork.isHlsArtworkUrl
import com.metrolist.shared.network.sharedOkHttpClient
import com.metrolist.shared.storage.DesktopAnimatedArtworkCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

internal class LoopingVideoInput(
    private val url: String,
    private val headers: Map<String, String>,
    private val maxBytes: Long = 32L * 1024 * 1024,
    private val cache: DesktopAnimatedArtworkCache? = runCatching { DesktopAnimatedArtworkCache.get() }.getOrNull(),
) : InputStream(),
    SeekableMediaInput {
    private val lock = Any()
    private val activeCalls = mutableSetOf<Call>()
    private var file: File? = null
    private var reader: RandomAccessFile? = null
    private var rangeDelegate: HttpRangeInputStream? = null
    private var snapshot: DiskCache.Snapshot? = null
    private val cacheKey = url + "\n" + headers.toSortedMap(String.CASE_INSENSITIVE_ORDER).entries.joinToString("\n")
    private var closed = false

    override val mediaSize: Long?
        get() = rangeDelegate?.mediaSize ?: synchronized(lock) { reader?.length() }
    override val mediaPosition: Long
        get() = rangeDelegate?.mediaPosition ?: synchronized(lock) { reader?.filePointer ?: 0L }
    override val bufferedBytePosition: Long
        get() = rangeDelegate?.bufferedBytePosition ?: (mediaSize ?: 0L)

    fun prepare(): Boolean {
        val generation = cache?.generation() ?: 0L
        try {
            synchronized(lock) {
                if (closed) return false
                cache?.open(cacheKey)?.let { cached ->
                    try {
                        reader = RandomAccessFile(cached.data.toFile(), "r")
                        snapshot = cached
                        return true
                    } catch (error: Exception) {
                        cached.close()
                        throw error
                    }
                }
            }
        } catch (_: Exception) {
        }
        var temporary: File? = null
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        try {
            if (isHlsArtworkUrl(url)) {
                val playlist = ByteArrayOutputStream()
                transfer(url, playlist, 256 * 1024L, deadline)
                val segments = artworkSegments(playlist.toString(Charsets.UTF_8), url.toHttpUrl()) ?: return false
                contiguousByteRangeSource(segments)?.let { (mp4Url, totalBytes) ->
                    val delegate =
                        HttpRangeInputStream(
                            httpClient = sharedOkHttpClient,
                            url = mp4Url,
                            requestHeaders = headers,
                            mediaSize = totalBytes,
                            chunkSize = 4 * 1024 * 1024,
                            initialChunkSize = 2 * 1024 * 1024,
                            prefetchAhead = true,
                        )
                    synchronized(lock) {
                        if (closed) {
                            delegate.close()
                            return false
                        }
                        rangeDelegate = delegate
                    }
                    return true
                }
                temporary = File.createTempFile("metrolist-loop-", ".media")
                temporary.outputStream().use { output ->
                    if (segments.size <= 1) {
                        var total = 0L
                        for (segment in segments) {
                            total += transfer(segment.url.toString(), output, maxBytes - total, deadline, segment)
                        }
                    } else {
                        runBlocking(Dispatchers.IO) {
                            val semaphore = Semaphore(6)
                            val downloads =
                                segments.map { segment ->
                                    async {
                                        semaphore.withPermit {
                                            val buffer = ByteArrayOutputStream()
                                            transfer(segment.url.toString(), buffer, maxBytes, deadline, segment)
                                            buffer.toByteArray()
                                        }
                                    }
                                }
                            var total = 0L
                            for (download in downloads) {
                                val bytes = download.await()
                                total += bytes.size
                                if (total > maxBytes) throw IOException("Artwork exceeds file limit")
                                output.write(bytes)
                            }
                        }
                    }
                }
            } else {
                temporary = File.createTempFile("metrolist-loop-", ".media")
                temporary.outputStream().use { output ->
                    transfer(url, output, maxBytes, deadline)
                }
            }
            synchronized(lock) {
                if (closed) return false
                val cached = runCatching { cache?.store(cacheKey, temporary!!, generation) }.getOrNull()
                if (cached != null) {
                    try {
                        reader = RandomAccessFile(cached.data.toFile(), "r")
                        snapshot = cached
                    } catch (error: Exception) {
                        cached.close()
                        throw error
                    }
                } else {
                    reader = RandomAccessFile(temporary!!, "r")
                    file = temporary
                    temporary = null
                }
            }
            return true
        } catch (_: Exception) {
            return false
        } finally {
            synchronized(lock) { activeCalls.clear() }
            temporary?.delete()
        }
    }

    private fun transfer(
        target: String,
        output: OutputStream,
        limit: Long,
        deadline: Long,
        segment: ArtworkSegment? = null,
    ): Long {
        val remaining = deadline - System.nanoTime()
        if (remaining <= 0 || limit <= 0) throw IOException("Artwork download limit reached")
        val request =
            Request
                .Builder()
                .url(target)
                .apply {
                    headers.forEach { (key, value) -> header(key, value) }
                    header("Accept-Encoding", "identity")
                    if (segment?.offset != null && segment.length != null) {
                        header("Range", "bytes=${segment.offset}-${segment.offset + segment.length - 1}")
                    }
                }.build()
        val download = sharedOkHttpClient.newCall(request)
        download.timeout().timeout(remaining, TimeUnit.NANOSECONDS)
        synchronized(lock) {
            if (closed) throw IOException("Artwork input closed")
            activeCalls += download
        }
        try {
            download.execute().use { response ->
                if (!response.isSuccessful) throw IOException("Artwork HTTP ${response.code}")
                val body = response.body
                if (!isHlsArtworkUrl(url) && body.contentType()?.toString()?.contains("mpegurl", ignoreCase = true) == true) {
                    throw IOException("Unexpected artwork playlist")
                }
                if (body.contentLength() > limit) throw IOException("Artwork exceeds file limit")
                if (segment?.offset != null && segment.length != null) {
                    val expected = "bytes ${segment.offset}-${segment.offset + segment.length - 1}/"
                    if (response.code != 206 || response.header("Content-Range")?.startsWith(expected) != true) {
                        throw IOException("Artwork range mismatch")
                    }
                } else if (response.code != 200) {
                    throw IOException("Incomplete artwork response")
                }
                body.byteStream().use { input ->
                    val buffer = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > limit) throw IOException("Artwork exceeds file limit")
                        output.write(buffer, 0, count)
                    }
                    if (total == 0L || (body.contentLength() >= 0 && total != body.contentLength()) ||
                        (segment?.length != null && total != segment.length)
                    ) {
                        throw IOException("Incomplete artwork response")
                    }
                    return total
                }
            }
        } finally {
            synchronized(lock) { activeCalls -= download }
        }
    }

    private fun contiguousByteRangeSource(segments: List<ArtworkSegment>): Pair<String, Long>? {
        if (segments.isEmpty()) return null
        val firstUrl = segments.first().url.toString()
        var expectedOffset = 0L
        for (segment in segments) {
            if (segment.url.toString() != firstUrl) return null
            val offset = segment.offset ?: return null
            val length = segment.length ?: return null
            if (offset != expectedOffset) return null
            expectedOffset += length
        }
        return if (expectedOffset > 0L) firstUrl to expectedOffset else null
    }

    override fun read(): Int = rangeDelegate?.read() ?: synchronized(lock) { reader?.read() ?: -1 }

    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int = rangeDelegate?.read(buffer, offset, length) ?: synchronized(lock) { reader?.read(buffer, offset, length) ?: -1 }

    override fun readAtMediaPosition(
        position: Long,
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int =
        rangeDelegate?.readAtMediaPosition(position, buffer, offset, length)
            ?: synchronized(lock) {
                val input = reader ?: return -1
                input.seek(position)
                input.read(buffer, offset, length)
            }

    override fun seekToMediaPosition(position: Long): Long =
        rangeDelegate?.seekToMediaPosition(position)
            ?: synchronized(lock) {
                val input = checkNotNull(reader)
                input.seek(position.coerceIn(0L, input.length()))
                input.filePointer
            }

    override fun updatePlaybackPosition(positionMs: Long) {
        rangeDelegate?.updatePlaybackPosition(positionMs)
    }

    override fun close() {
        val delegateToClose: HttpRangeInputStream?
        synchronized(lock) {
            closed = true
            delegateToClose = rangeDelegate
            rangeDelegate = null
            activeCalls.toList().forEach(Call::cancel)
            activeCalls.clear()
            try {
                reader?.close()
            } finally {
                reader = null
                try {
                    snapshot?.close()
                } finally {
                    snapshot = null
                    file?.delete()
                    file = null
                }
            }
        }
        delegateToClose?.close()
    }
}
