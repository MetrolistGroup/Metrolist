package com.metrolist.shared.playback.ffmpeg

import coil3.disk.DiskCache
import com.metrolist.shared.api.artwork.AnimatedArtworkByteRange
import com.metrolist.shared.api.artwork.isHlsArtworkUrl
import com.metrolist.shared.api.artwork.isValidAnimatedArtworkRangeResponse
import com.metrolist.shared.network.sharedOkHttpClient
import com.metrolist.shared.storage.DesktopAnimatedArtworkCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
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
import java.util.concurrent.atomic.AtomicLong

private const val MAX_CONCURRENT_SEGMENT_DOWNLOADS = 6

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
    private var startupDeadlineNs: Long? = null
    private var snapshot: DiskCache.Snapshot? = null
    private val cacheKey = url + "\n" + headers.toSortedMap(String.CASE_INSENSITIVE_ORDER).entries.joinToString("\n")
    private var closed = false

    override val mediaSize: Long?
        get() = synchronized(lock) { reader?.length() }
    override val mediaPosition: Long
        get() = synchronized(lock) { reader?.filePointer ?: 0L }
    override val bufferedBytePosition: Long
        get() = mediaSize ?: 0L

    fun prepare(): Boolean = runBlocking { prepareArtwork() }

    fun checkStartupDeadline() {
        val deadline = startupDeadlineNs ?: return
        if (deadline - System.nanoTime() <= 0L) throw IOException("Artwork startup deadline reached")
    }

    private suspend fun prepareArtwork(): Boolean {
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
            startupDeadlineNs = deadline
            val downloadFile = File.createTempFile("metrolist-loop-", ".media")
            temporary = downloadFile
            downloadFile.outputStream().use { output ->
                if (isHlsArtworkUrl(url)) {
                    val playlist = ByteArrayOutputStream()
                    transfer(url, playlist, 256 * 1024L, deadline)
                    val segments = artworkSegments(playlist.toString(Charsets.UTF_8), url.toHttpUrl()) ?: return false
                    // FFmpeg holds a shared lock while probing. Finish all network reads first.
                    val single = segments.singleOrNull() ?: contiguousByteRangeSource(segments)
                    if (single != null) {
                        transfer(single.url.toString(), output, maxBytes, deadline, single)
                    } else {
                        withContext(Dispatchers.IO) {
                            val remainingBudget = AtomicLong(maxBytes)
                            val windowSize = minOf(MAX_CONCURRENT_SEGMENT_DOWNLOADS, segments.size)
                            val inFlight = ArrayDeque<Deferred<ByteArray>>(windowSize)
                            var nextToLaunch = 0
                            while (nextToLaunch < windowSize) {
                                inFlight.addLast(launchSegmentDownload(segments[nextToLaunch++], remainingBudget, deadline))
                            }
                            while (inFlight.isNotEmpty()) {
                                val bytes = inFlight.removeFirst().await()
                                output.write(bytes)
                                if (nextToLaunch < segments.size) {
                                    inFlight.addLast(launchSegmentDownload(segments[nextToLaunch++], remainingBudget, deadline))
                                }
                            }
                        }
                    }
                } else {
                    transfer(url, output, maxBytes, deadline)
                }
            }
            checkStartupDeadline()
            if (synchronized(lock) { closed }) return false
            val cached = runCatching { cache?.store(cacheKey, downloadFile, generation) }.getOrNull()
            synchronized(lock) {
                if (closed || deadline - System.nanoTime() <= 0L) {
                    cached?.close()
                    return false
                }
                if (cached != null) {
                    try {
                        reader = RandomAccessFile(cached.data.toFile(), "r")
                        snapshot = cached
                    } catch (error: Exception) {
                        cached.close()
                        throw error
                    }
                } else {
                    reader = RandomAccessFile(downloadFile, "r")
                    file = downloadFile
                    temporary = null
                }
            }
            return true
        } catch (_: Exception) {
            return false
        } finally {
            synchronized(lock) { activeCalls.clear() }
            temporary?.let { remainingFile ->
                if (remainingFile.exists() && !remainingFile.delete()) {
                    remainingFile.deleteOnExit()
                }
            }
        }
    }

    private fun CoroutineScope.launchSegmentDownload(
        segment: ArtworkSegment,
        remainingBudget: AtomicLong,
        deadline: Long,
    ): Deferred<ByteArray> =
        async {
            val buffer = ByteArrayOutputStream()
            transfer(segment.url.toString(), buffer, maxBytes, deadline, segment, remainingBudget)
            buffer.toByteArray()
        }

    private suspend fun transfer(
        target: String,
        output: OutputStream,
        limit: Long,
        deadline: Long,
        segment: ArtworkSegment? = null,
        sharedBudget: AtomicLong? = null,
    ) {
        val remaining = deadline - System.nanoTime()
        if (remaining <= 0 || limit <= 0 || (sharedBudget != null && sharedBudget.get() <= 0)) {
            throw IOException("Artwork download limit reached")
        }
        val range = segment?.length?.let { AnimatedArtworkByteRange(length = it, offset = requireNotNull(segment.offset)) }
        if (range != null && range.length > limit) throw IOException("Artwork exceeds file limit")
        val request =
            Request
                .Builder()
                .url(target)
                .apply {
                    headers.forEach { (key, value) -> header(key, value) }
                    header("Accept-Encoding", "identity")
                    if (range != null) header("Range", range.httpRangeHeader)
                }.build()
        val download = sharedOkHttpClient.newCall(request)
        download.timeout().timeout(remaining, TimeUnit.NANOSECONDS)
        synchronized(lock) {
            if (closed) throw IOException("Artwork input closed")
            activeCalls += download
        }
        try {
            download.executeCancellable { response ->
                if (!response.isSuccessful) throw IOException("Artwork HTTP ${response.code}")
                val body = response.body
                if (!isHlsArtworkUrl(url) && body.contentType()?.toString()?.contains("mpegurl", ignoreCase = true) == true) {
                    throw IOException("Unexpected artwork playlist")
                }
                if (body.contentLength() > limit || (sharedBudget != null && body.contentLength() > sharedBudget.get())) {
                    throw IOException("Artwork exceeds file limit")
                }
                if (range != null) {
                    if (!isValidAnimatedArtworkRangeResponse(
                            response.code,
                            response.header("Content-Range"),
                            range,
                            allowFullResponseAtZero = true,
                        )
                    ) {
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
                        if (total > limit || (range != null && total > range.length)) throw IOException("Artwork exceeds file limit")
                        if (sharedBudget != null && !tryConsumeBudget(sharedBudget, count.toLong())) {
                            throw IOException("Artwork exceeds file limit")
                        }
                        output.write(buffer, 0, count)
                    }
                    if (total == 0L || (body.contentLength() >= 0 && total != body.contentLength()) ||
                        (range != null && total != range.length)
                    ) {
                        throw IOException("Incomplete artwork response")
                    }
                }
            }
        } finally {
            synchronized(lock) { activeCalls -= download }
        }
    }

    private fun tryConsumeBudget(
        budget: AtomicLong,
        bytes: Long,
    ): Boolean {
        while (true) {
            val current = budget.get()
            if (bytes > current) return false
            if (budget.compareAndSet(current, current - bytes)) return true
        }
    }

    private fun contiguousByteRangeSource(segments: List<ArtworkSegment>): ArtworkSegment? {
        val first = segments.firstOrNull() ?: return null
        var expectedOffset = 0L
        for (segment in segments) {
            if (segment.url != first.url || segment.offset != expectedOffset) return null
            expectedOffset += segment.length ?: return null
        }
        return first.copy(length = expectedOffset)
    }

    override fun read(): Int = synchronized(lock) { reader?.read() ?: -1 }

    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int = synchronized(lock) { reader?.read(buffer, offset, length) ?: -1 }

    override fun readAtMediaPosition(
        position: Long,
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int =
        synchronized(lock) {
            val input = reader ?: return -1
            input.seek(position)
            input.read(buffer, offset, length)
        }

    override fun seekToMediaPosition(position: Long): Long =
        synchronized(lock) {
            val input = checkNotNull(reader)
            input.seek(position.coerceIn(0L, input.length()))
            input.filePointer
        }

    override fun updatePlaybackPosition(positionMs: Long) = Unit

    override fun close() {
        synchronized(lock) {
            closed = true
            activeCalls.forEach(Call::cancel)
            activeCalls.clear()
            try {
                reader?.close()
            } finally {
                reader = null
                try {
                    snapshot?.close()
                } finally {
                    snapshot = null
                    file?.let { if (it.exists() && !it.delete()) it.deleteOnExit() }
                    file = null
                }
            }
        }
    }
}
