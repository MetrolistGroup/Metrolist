package com.metrolist.shared.playback.ffmpeg

import coil3.disk.DiskCache
import com.metrolist.shared.api.artwork.isHlsArtworkUrl
import com.metrolist.shared.network.sharedOkHttpClient
import com.metrolist.shared.storage.DesktopAnimatedArtworkCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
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
    private var rangeDelegate: HttpRangeInputStream? = null
    private var rangeLimitBytes: Long? = null
    private var rangeCacheCollector: RangeCacheCollector? = null
    private var pendingLocalReader: RandomAccessFile? = null
    private var pendingSnapshot: DiskCache.Snapshot? = null
    private var pendingLocalFile: File? = null
    private var snapshot: DiskCache.Snapshot? = null
    private val cacheKey = url + "\n" + headers.toSortedMap(String.CASE_INSENSITIVE_ORDER).entries.joinToString("\n")
    private var closed = false

    override val mediaSize: Long?
        get() =
            synchronized(lock) {
                pendingLocalReader?.length()
                    ?: rangeDelegate?.let { delegate ->
                        rangeLimitBytes?.let { minOf(delegate.mediaSize, it) } ?: delegate.mediaSize
                    }
                    ?: reader?.length()
            }
    override val mediaPosition: Long
        get() =
            synchronized(lock) {
                rangeDelegate?.mediaPosition ?: reader?.filePointer ?: 0L
            }
    override val bufferedBytePosition: Long
        get() =
            synchronized(lock) {
                if (pendingLocalReader != null || (reader != null && rangeDelegate == null)) {
                    mediaSize ?: 0L
                } else {
                    rangeDelegate?.let { delegate ->
                        val buffered = delegate.bufferedBytePosition
                        rangeLimitBytes?.let { minOf(buffered, it) } ?: buffered
                    } ?: (mediaSize ?: 0L)
                }
            }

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
                    if (totalBytes > maxBytes) throw IOException("Artwork exceeds file limit")
                    val remainingStartupMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
                    if (remainingStartupMs <= 0L) throw IOException("Artwork download limit reached")
                    val collector =
                        cache
                            ?.takeIf { it.canStore(totalBytes) }
                            ?.let { activeCache ->
                                RangeCacheCollector(totalBytes, activeCache, cacheKey, generation) {
                                    localReader,
                                    cachedSnapshot,
                                    fallbackFile,
                                    ->
                                    onRangeArtworkCompleted(localReader, cachedSnapshot, fallbackFile)
                                }
                            }
                    val delegate =
                        HttpRangeInputStream(
                            httpClient = sharedOkHttpClient,
                            url = mp4Url,
                            requestHeaders = headers,
                            mediaSize = totalBytes,
                            chunkSize = 4 * 1024 * 1024,
                            initialChunkSize = 2 * 1024 * 1024,
                            startupRequestTimeoutMs = remainingStartupMs,
                            prefetchAhead = true,
                            onRangeDownloaded = collector?.let { it::record },
                            maxMediaSize = totalBytes,
                            startupDeadlineNs = deadline,
                        )
                    synchronized(lock) {
                        if (closed) {
                            delegate.close()
                            collector?.close()
                            return false
                        }
                        rangeDelegate = delegate
                        rangeLimitBytes = totalBytes
                        rangeCacheCollector = collector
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
            temporary?.let { remainingFile ->
                if (remainingFile.exists() && !remainingFile.delete()) {
                    remainingFile.deleteOnExit()
                }
            }
        }
    }

    private fun onRangeArtworkCompleted(
        localReader: RandomAccessFile,
        cachedSnapshot: DiskCache.Snapshot?,
        fallbackFile: File?,
    ) {
        synchronized(lock) {
            if (closed || reader != null || pendingLocalReader != null) {
                try {
                    localReader.close()
                } catch (_: Exception) {
                }
                try {
                    cachedSnapshot?.close()
                } catch (_: Exception) {
                }
                if (fallbackFile != null && fallbackFile.exists() && !fallbackFile.delete()) {
                    fallbackFile.deleteOnExit()
                }
                return
            }
            pendingLocalReader = localReader
            pendingSnapshot = cachedSnapshot
            pendingLocalFile = fallbackFile
        }
    }

    private fun promoteCompletedLocalReaderIfReady(): HttpRangeInputStream? =
        synchronized(lock) {
            val localReader = pendingLocalReader ?: return@synchronized null
            val currentPos = rangeDelegate?.mediaPosition ?: 0L
            localReader.seek(currentPos.coerceIn(0L, localReader.length()))
            reader = localReader
            snapshot = pendingSnapshot
            file = pendingLocalFile
            pendingLocalReader = null
            pendingSnapshot = null
            pendingLocalFile = null
            rangeLimitBytes = null
            rangeCacheCollector = null
            val finishedDelegate = rangeDelegate
            rangeDelegate = null
            finishedDelegate
        }

    private fun CoroutineScope.launchSegmentDownload(
        segment: ArtworkSegment,
        remainingBudget: AtomicLong,
        deadline: Long,
    ): Deferred<ByteArray> =
        async {
            val buffer = ByteArrayOutputStream()
            val job = currentCoroutineContext()[Job]
            transfer(segment.url.toString(), buffer, maxBytes, deadline, segment, remainingBudget, job)
            buffer.toByteArray()
        }

    private fun transfer(
        target: String,
        output: OutputStream,
        limit: Long,
        deadline: Long,
        segment: ArtworkSegment? = null,
        sharedBudget: AtomicLong? = null,
        job: Job? = null,
    ): Long {
        val remaining = deadline - System.nanoTime()
        if (remaining <= 0 || limit <= 0 || (sharedBudget != null && sharedBudget.get() <= 0)) {
            throw IOException("Artwork download limit reached")
        }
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
        val cancellationHandle =
            job?.invokeOnCompletion { cause ->
                if (cause != null) download.cancel()
            }
        synchronized(lock) {
            if (closed) {
                cancellationHandle?.dispose()
                throw IOException("Artwork input closed")
            }
            activeCalls += download
        }
        try {
            download.execute().use { response ->
                if (!response.isSuccessful) throw IOException("Artwork HTTP ${response.code}")
                val body = response.body
                if (!isHlsArtworkUrl(url) && body.contentType()?.toString()?.contains("mpegurl", ignoreCase = true) == true) {
                    throw IOException("Unexpected artwork playlist")
                }
                if (body.contentLength() > limit || (sharedBudget != null && body.contentLength() > sharedBudget.get())) {
                    throw IOException("Artwork exceeds file limit")
                }
                if (segment?.length != null && (segment.length > limit || (sharedBudget != null && segment.length > sharedBudget.get()))) {
                    throw IOException("Artwork exceeds file limit")
                }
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
                        if (sharedBudget != null && !tryConsumeBudget(sharedBudget, count.toLong())) {
                            throw IOException("Artwork exceeds file limit")
                        }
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
            cancellationHandle?.dispose()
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

    override fun read(): Int {
        promoteCompletedLocalReaderIfReady()?.close()
        val (delegate, _) = synchronized(lock) { rangeDelegate to rangeLimitBytes }
        if (delegate != null) {
            val single = ByteArray(1)
            return if (read(single, 0, 1) < 0) -1 else single[0].toInt() and 0xff
        }
        return synchronized(lock) { reader?.read() ?: -1 }
    }

    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        promoteCompletedLocalReaderIfReady()?.close()
        val (delegate, limit) = synchronized(lock) { rangeDelegate to rangeLimitBytes }
        if (delegate != null) {
            if (length == 0) return 0
            if (limit != null) {
                val position = delegate.mediaPosition
                if (position >= limit) return -1
                val boundedLength = minOf(length.toLong(), limit - position).toInt()
                return delegate.read(buffer, offset, boundedLength)
            }
            return delegate.read(buffer, offset, length)
        }
        return synchronized(lock) { reader?.read(buffer, offset, length) ?: -1 }
    }

    override fun readAtMediaPosition(
        position: Long,
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        promoteCompletedLocalReaderIfReady()?.close()
        val (delegate, limit) = synchronized(lock) { rangeDelegate to rangeLimitBytes }
        if (delegate != null) {
            if (position < 0L || length == 0) return delegate.readAtMediaPosition(position, buffer, offset, length)
            if (limit != null) {
                if (position >= limit) return -1
                val boundedLength = minOf(length.toLong(), limit - position).toInt()
                return delegate.readAtMediaPosition(position, buffer, offset, boundedLength)
            }
            return delegate.readAtMediaPosition(position, buffer, offset, length)
        }
        return synchronized(lock) {
            val input = reader ?: return -1
            input.seek(position)
            input.read(buffer, offset, length)
        }
    }

    override fun seekToMediaPosition(position: Long): Long {
        promoteCompletedLocalReaderIfReady()?.close()
        val (delegate, limit) = synchronized(lock) { rangeDelegate to rangeLimitBytes }
        if (delegate != null) {
            val boundedPosition = if (position >= 0L && limit != null) position.coerceAtMost(limit) else position
            return delegate.seekToMediaPosition(boundedPosition)
        }
        return synchronized(lock) {
            val input = checkNotNull(reader)
            input.seek(position.coerceIn(0L, input.length()))
            input.filePointer
        }
    }

    override fun updatePlaybackPosition(positionMs: Long) {
        rangeDelegate?.updatePlaybackPosition(positionMs)
    }

    override fun close() {
        val delegateToClose: HttpRangeInputStream?
        val collectorToClose: RangeCacheCollector?
        val pendingReaderToClose: RandomAccessFile?
        val pendingSnapshotToClose: DiskCache.Snapshot?
        val pendingFileToDelete: File?
        synchronized(lock) {
            closed = true
            delegateToClose = rangeDelegate
            rangeDelegate = null
            rangeLimitBytes = null
            collectorToClose = rangeCacheCollector
            rangeCacheCollector = null
            pendingReaderToClose = pendingLocalReader
            pendingLocalReader = null
            pendingSnapshotToClose = pendingSnapshot
            pendingSnapshot = null
            pendingFileToDelete = pendingLocalFile
            pendingLocalFile = null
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
                    file?.let { localFile ->
                        if (!localFile.exists() || localFile.delete()) {
                            file = null
                        } else {
                            localFile.deleteOnExit()
                        }
                    }
                }
            }
        }
        try {
            delegateToClose?.close()
        } finally {
            try {
                collectorToClose?.close()
            } finally {
                try {
                    pendingReaderToClose?.close()
                } catch (_: Exception) {
                }
                try {
                    pendingSnapshotToClose?.close()
                } catch (_: Exception) {
                }
                if (pendingFileToDelete != null && pendingFileToDelete.exists() && !pendingFileToDelete.delete()) {
                    pendingFileToDelete.deleteOnExit()
                }
            }
        }
    }

    private class RangeCacheCollector(
        private val totalBytes: Long,
        private val cache: DesktopAnimatedArtworkCache,
        private val cacheKey: String,
        private val generation: Long,
        private val onCompleted: (RandomAccessFile, DiskCache.Snapshot?, File?) -> Unit,
    ) {
        private val lock = Any()
        private var tempFile: File? = null
        private var writer: RandomAccessFile? = null
        private val covered = mutableListOf<LongRange>()
        private var committed = false
        private var closed = false

        fun record(
            start: Long,
            bytes: ByteArray,
        ) {
            val clippedStart = start.coerceAtLeast(0L)
            val clippedEnd = (start + bytes.size.toLong()).coerceAtMost(totalBytes)
            if (clippedEnd <= clippedStart) return
            var completedReader: RandomAccessFile? = null
            var completedSnapshot: DiskCache.Snapshot? = null
            var completedFallbackFile: File? = null
            synchronized(lock) {
                if (closed || committed) return
                try {
                    val file =
                        tempFile ?: File.createTempFile("metrolist-loop-", ".media").also { tempFile = it }
                    val raf = writer ?: RandomAccessFile(file, "rw").also { writer = it }
                    raf.seek(clippedStart)
                    raf.write(bytes, (clippedStart - start).toInt(), (clippedEnd - clippedStart).toInt())
                    mergeRange(clippedStart until clippedEnd)
                    if (covered.size == 1 && covered[0].first == 0L && covered[0].last == totalBytes - 1L) {
                        raf.close()
                        writer = null
                        val stored =
                            try {
                                cache.store(cacheKey, file, generation)
                            } catch (_: Exception) {
                                null
                            }
                        if (stored != null) {
                            completedSnapshot = stored
                            completedReader = RandomAccessFile(stored.data.toFile(), "r")
                            deleteTempFileLocked()
                        } else {
                            completedFallbackFile = file
                            completedReader = RandomAccessFile(file, "r")
                            tempFile = null
                        }
                        covered.clear()
                        committed = true
                    }
                } catch (_: Exception) {
                    try {
                        completedReader?.close()
                    } catch (_: Exception) {
                    }
                    try {
                        completedSnapshot?.close()
                    } catch (_: Exception) {
                    }
                    cleanupLocked()
                    return
                }
            }
            completedReader?.let { reader ->
                onCompleted(reader, completedSnapshot, completedFallbackFile)
            }
        }

        private fun mergeRange(range: LongRange) {
            covered.add(range)
            covered.sortBy { it.first }
            var writeIndex = 0
            for (index in 1 until covered.size) {
                val current = covered[writeIndex]
                val next = covered[index]
                if (current.last + 1L >= next.first) {
                    covered[writeIndex] = current.first..maxOf(current.last, next.last)
                } else {
                    covered[++writeIndex] = next
                }
            }
            while (covered.size > writeIndex + 1) {
                covered.removeAt(covered.lastIndex)
            }
        }

        fun close() {
            synchronized(lock) { cleanupLocked() }
        }

        private fun cleanupLocked() {
            closed = true
            try {
                writer?.close()
            } catch (_: Exception) {
            }
            writer = null
            deleteTempFileLocked()
            covered.clear()
        }

        private fun deleteTempFileLocked() {
            val file = tempFile ?: return
            if (!file.exists() || file.delete()) {
                tempFile = null
            } else {
                file.deleteOnExit()
            }
        }
    }
}
