package com.metrolist.shared.playback.ffmpeg

import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.shared.storage.AUDIO_RANGE_BYTES
import com.metrolist.shared.youtube.playback.PlaybackResource
import com.metrolist.shared.youtube.playback.withFreshClientPlaybackNonce
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import kotlin.math.nextDown
import kotlin.time.Duration.Companion.milliseconds

object DirectPlaybackCache {
    private const val MAX_CAPTURES = 8
    private const val MAX_CAPTURE_BYTES = 512L * 1024 * 1024
    private const val UNKNOWN_SIZE_STAGING_HEADROOM_BYTES = 16L * 1024 * 1024
    private const val FETCH_RANGE_TRANSIENT_RETRIES = 2

    private val mutableChanges = MutableStateFlow(0L)
    val changes: StateFlow<Long> = mutableChanges.asStateFlow()

    private fun notifyChanged() {
        mutableChanges.update { it + 1L }
    }

    private data class Key(
        val videoId: String,
        val itag: Int?,
        val mimeType: String?,
        val codecs: String?,
        val size: Long,
    )

    private val captures = LinkedHashMap<Key, Capture>()
    internal val completions = MutableSharedFlow<String>(extraBufferCapacity = MAX_CAPTURES)
    private val contentRangePattern = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)")
    private val initializedDirectories = mutableSetOf<File>()
    private var cacheGeneration = 0L

    private enum class RangeFetchResult {
        OK,
        TRANSIENT,
        FATAL,
    }

    @Synchronized
    fun currentGeneration(): Long = cacheGeneration

    private fun PlaybackResource.audioOnly(): PlaybackResource =
        copy(
            videoUrl = null,
            videoWidth = null,
            videoHeight = null,
            videoMimeType = null,
            videoCodecs = null,
            videoBitrate = null,
            videoItag = null,
            videoContentLengthBytes = null,
            sabrVideoBootstrap = null,
            availableVideoHeights = emptyList(),
            videoHeaders = null,
            videoClientName = null,
            videoProfileId = null,
        )

    private fun keyOf(resource: PlaybackResource): Key =
        Key(
            videoId = resource.videoId,
            itag = resource.itag,
            mimeType =
                resource.mimeType
                    ?.substringBefore(';')
                    ?.trim()
                    ?.lowercase(),
            codecs = resource.codecs,
            size = resource.contentLengthBytes ?: 0L,
        )

    fun reconcileDirectory(directory: File) {
        synchronized(initializedDirectories) {
            if (!initializedDirectories.add(directory)) return
            directory.mkdirs()
            directory
                .listFiles()
                ?.filter {
                    (it.name.startsWith("playback-") && it.extension == "part") ||
                        (it.name.startsWith("sabr-precache-") && it.extension == "tmp")
                }?.forEach { it.delete() }
        }
    }

    @Synchronized
    fun begin(
        resource: PlaybackResource,
        directory: File,
        budgetBytes: Long,
        prefetch: Boolean = false,
        audioQuality: AudioQuality? = null,
        currentBudgetBytes: () -> Long = { budgetBytes },
    ): Capture? {
        val effectiveBudget = minOf(budgetBytes, currentBudgetBytes())
        val size = resource.contentLengthBytes ?: return null
        if (!resource.isDirectFile || !resource.url.startsWith("https://") ||
            effectiveBudget < 1024L || size !in 1024L..minOf(effectiveBudget, MAX_CAPTURE_BYTES)
        ) {
            return null
        }
        val audioResource = resource.audioOnly()
        val key = keyOf(audioResource)
        captures[key]?.let { existing ->
            if (existing.matches(size) && existing.matchesSession(audioResource.playbackTrackingSessionFingerprint)) {
                if (existing.attach(prefetch)) {
                    existing.updateMetadata(audioResource, audioQuality)
                    return existing
                }
            } else if (existing.isAttached()) {
                return null
            }
            captures.remove(key)
            existing.discard()
        }
        if (!evictForIncoming(size, effectiveBudget)) return null
        return Capture(directory, size, audioResource, audioQuality) { discarded ->
            val removed = synchronized(this@DirectPlaybackCache) { captures.remove(key, discarded) }
            if (removed) this@DirectPlaybackCache.notifyChanged()
        }.also {
            captures[key] = it
            it.attach(prefetch)
        }
    }

    /**
     * Evicts unattached captures if needed for [expectedBytes] and returns the maximum bytes a staging download
     * may write without exceeding [budgetBytes] alongside currently held captures.
     */
    @Synchronized
    fun prepareStagingBudget(
        expectedBytes: Long?,
        budgetBytes: Long,
    ): Long {
        if (budgetBytes < 1024L) return 0L
        val cappedBudget = minOf(budgetBytes, MAX_CAPTURE_BYTES)
        if (expectedBytes != null) {
            if (expectedBytes !in 1024L..cappedBudget) return 0L
            if (!evictForIncoming(expectedBytes, budgetBytes)) return 0L
            val remaining = budgetBytes - captures.values.sumOf { it.size }
            return minOf(remaining.coerceAtLeast(0L), MAX_CAPTURE_BYTES)
        }
        val targetHeadroom = minOf(cappedBudget, UNKNOWN_SIZE_STAGING_HEADROOM_BYTES)
        if (!evictForIncoming(targetHeadroom, budgetBytes)) {
            while (captures.size >= MAX_CAPTURES) {
                val oldest =
                    captures.entries.firstOrNull { !it.value.isAttached() && !it.value.isComplete }
                        ?: captures.entries.firstOrNull { !it.value.isAttached() }
                        ?: break
                captures.remove(oldest.key)
                oldest.value.discard()
            }
        }
        val remaining = budgetBytes - captures.values.sumOf { it.size }
        return minOf(remaining.coerceAtLeast(0L), MAX_CAPTURE_BYTES)
    }

    /** Adopts a validated complete audio file (such as a pre-cached SABR stream) into the session capture cache. */
    @Synchronized
    fun adoptComplete(
        resource: PlaybackResource,
        sourceFile: File,
        directory: File,
        budgetBytes: Long,
        audioQuality: AudioQuality? = null,
        expectedGeneration: Long? = null,
        currentBudgetBytes: () -> Long = { budgetBytes },
    ): Boolean {
        if (expectedGeneration != null && expectedGeneration != cacheGeneration) return false
        val effectiveBudget = minOf(budgetBytes, currentBudgetBytes())
        val size = sourceFile.takeIf { it.isFile }?.length() ?: return false
        if (effectiveBudget < 1024L || size !in 1024L..minOf(effectiveBudget, MAX_CAPTURE_BYTES)) return false
        val audioResource = resource.audioOnly()
        val key = keyOf(audioResource.copy(contentLengthBytes = size))
        captures[key]?.let { existing ->
            if (existing.matches(size) && existing.isComplete &&
                existing.matchesSession(audioResource.playbackTrackingSessionFingerprint) &&
                (!audioResource.isSabr || existing.matchesSabrAudio(audioResource))
            ) {
                existing.updateMetadata(audioResource, audioQuality)
                sourceFile.delete()
                return true
            }
            if (existing.isAttached()) return false
            captures.remove(key)
            existing.discard()
        }
        if (!evictForIncoming(size, effectiveBudget)) return false
        reconcileDirectory(directory)
        val target =
            try {
                File.createTempFile("playback-", ".part", directory)
            } catch (_: Exception) {
                return false
            }
        val moved =
            try {
                if (sourceFile.renameTo(target)) {
                    true
                } else {
                    sourceFile.copyTo(target, overwrite = true)
                    sourceFile.delete()
                    true
                }
            } catch (_: Exception) {
                target.delete()
                false
            }
        if (!moved || target.length() != size) {
            target.delete()
            return false
        }
        val capture =
            Capture(directory, size, audioResource, audioQuality, initialFile = target, initiallyComplete = true) { discarded ->
                val removed = synchronized(this@DirectPlaybackCache) { captures.remove(key, discarded) }
                if (removed) this@DirectPlaybackCache.notifyChanged()
            }
        captures[key] = capture
        completions.tryEmit(audioResource.videoId)
        notifyChanged()
        return true
    }

    private fun evictForIncoming(
        size: Long,
        budgetBytes: Long,
    ): Boolean {
        while (captures.size >= MAX_CAPTURES ||
            captures.values.sumOf { it.size } + size > budgetBytes
        ) {
            val oldest =
                captures.entries.firstOrNull { !it.value.isAttached() && !it.value.isComplete }
                    ?: captures.entries.firstOrNull { !it.value.isAttached() }
                    ?: return false
            val wasComplete = oldest.value.isComplete
            captures.remove(oldest.key)
            oldest.value.discard()
            if (wasComplete) notifyChanged()
        }
        return true
    }

    @Synchronized
    fun hasComplete(resource: PlaybackResource): Boolean = findComplete(resource) != null

    /** Returns a complete captured resource for [videoId] so pre-cached tracks can play without network access. */
    @Synchronized
    fun completeResource(
        videoId: String,
        audioQuality: AudioQuality? = null,
        sessionFingerprint: String? = null,
    ): PlaybackResource? {
        val entry =
            captures.entries
                .asSequence()
                .filter { (key, capture) ->
                    key.videoId == videoId &&
                        capture.isComplete &&
                        (audioQuality == null || capture.matchesQuality(audioQuality)) &&
                        capture.matchesSession(sessionFingerprint)
                }.lastOrNull()
                ?: return null
        val key = entry.key
        val match = entry.value
        // Promote to most-recently-used so background pre-caching does not evict the track about to start.
        captures.remove(key)
        captures[key] = match
        return match.snapshotResource()?.withFreshClientPlaybackNonce()
    }

    /** Returns all video IDs with a complete captured resource usable for [audioQuality] and [sessionFingerprint]. */
    @Synchronized
    fun allCompleteVideoIds(
        audioQuality: AudioQuality? = null,
        sessionFingerprint: String? = null,
    ): Set<String> {
        val matched = mutableSetOf<String>()
        for ((key, capture) in captures) {
            if (capture.isComplete &&
                (audioQuality == null || capture.matchesQuality(audioQuality)) &&
                capture.matchesSession(sessionFingerprint) &&
                capture.snapshotResource() != null
            ) {
                matched += key.videoId
            }
        }
        return matched
    }

    /** Returns the subset of [videoIds] with a complete captured resource usable for [audioQuality] and [sessionFingerprint]. */
    @Synchronized
    fun completeVideoIds(
        videoIds: Set<String>,
        audioQuality: AudioQuality? = null,
        sessionFingerprint: String? = null,
    ): Set<String> {
        if (videoIds.isEmpty()) return emptySet()
        val matched = mutableSetOf<String>()
        for ((key, capture) in captures) {
            if (key.videoId in videoIds &&
                capture.isComplete &&
                (audioQuality == null || capture.matchesQuality(audioQuality)) &&
                capture.matchesSession(sessionFingerprint) &&
                capture.snapshotResource() != null
            ) {
                matched += key.videoId
            }
        }
        return matched
    }

    /** Opens a leased local stream when [resource] is already completely captured on disk. */
    @Synchronized
    fun openComplete(resource: PlaybackResource): CapturedPlaybackStream? = findComplete(resource)?.openCompleteStream()

    @Synchronized
    private fun findComplete(resource: PlaybackResource): Capture? {
        val exact =
            find(resource)?.takeIf {
                it.isComplete &&
                    it.matchesSession(resource.playbackTrackingSessionFingerprint) &&
                    (!resource.isSabr || it.matchesSabrAudio(resource))
            }
        if (exact != null) return exact
        if (!resource.isSabr) return null
        return captures.values.lastOrNull { candidate ->
            candidate.isComplete &&
                candidate.matchesSabrAudio(resource) &&
                candidate.matchesSession(resource.playbackTrackingSessionFingerprint)
        }
    }

    /** Drops every capture of [videoId], after its bytes turned out not to be playable. */
    fun discard(videoId: String) {
        val dropped =
            synchronized(this) {
                captures.filterKeys { it.videoId == videoId }.also { captures.keys.removeAll(it.keys) }
            }
        dropped.values.forEach(Capture::discard)
        if (dropped.isNotEmpty()) notifyChanged()
    }

    fun clear(directory: File? = null) {
        val snapshot =
            synchronized(this) {
                cacheGeneration++
                captures.values.toList().also { captures.clear() }
            }
        snapshot.forEach(Capture::discard)
        directory?.let(::reconcileDirectory)
        notifyChanged()
    }

    // Keeps the captures that fit a new cache limit, so a limit change does not cut the song that plays off from the
    // cache. Captures no stream reads go first, and one that alone exceeds the limit goes as well.
    fun retainWithin(budgetBytes: Long) {
        val dropped = mutableListOf<Capture>()
        synchronized(this) {
            cacheGeneration++
            dropped += captures.values.filter { it.size > minOf(budgetBytes, MAX_CAPTURE_BYTES) }
            captures.values.removeAll(dropped)
            while (captures.values.sumOf { it.size } > budgetBytes) {
                val evicted = captures.entries.firstOrNull { !it.value.isAttached() } ?: captures.entries.first()
                captures.remove(evicted.key)
                dropped += evicted.value
            }
        }
        dropped.forEach(Capture::discard)
        if (dropped.isNotEmpty()) notifyChanged()
    }

    suspend fun awaitCompletion(
        resource: PlaybackResource,
        httpClient: OkHttpClient = directMediaHttpClient,
    ): Boolean = (findComplete(resource) ?: find(resource))?.awaitCompletion(resource, httpClient) == true

    suspend fun copyComplete(
        resource: PlaybackResource,
        destination: File,
    ): Boolean =
        withContext(Dispatchers.IO) {
            findComplete(resource)?.copyTo(destination) == true
        }

    // Fetches only the ranges playback has not read yet, without waiting for the track to end.
    suspend fun complete(
        resource: PlaybackResource,
        httpClient: OkHttpClient = directMediaHttpClient,
        awaitReady: suspend () -> Unit = {},
    ): Boolean = resource.isDirectFile && find(resource)?.complete(resource, httpClient, awaitReady) == true

    // Share of the track's bytes captured so far, or null when no capture exists for the resource.
    fun coverage(resource: PlaybackResource): Flow<Float>? = find(resource)?.coverage()

    @Synchronized
    private fun find(resource: PlaybackResource): Capture? = resource.contentLengthBytes?.let { captures[keyOf(resource)] }

    class Capture internal constructor(
        private val directory: File,
        internal val size: Long,
        private var resource: PlaybackResource? = null,
        private var audioQuality: AudioQuality? = null,
        initialFile: File? = null,
        initiallyComplete: Boolean = false,
        private val onDiscard: (Capture) -> Unit = {},
    ) {
        private val changes = MutableStateFlow(0L)
        private val fills = Mutex()
        private val ranges =
            mutableListOf<LongRange>().apply {
                if (initiallyComplete && size > 0L) add(0L until size)
            }
        private var file: File? = initialFile
        private var output: RandomAccessFile? = null
        private var attachments = 0
        private var playbackAttachments = 0
        private var playbackEnded = false
        private var playbackCompleted = false
        private var completing = false
        private var complete = initiallyComplete
        private var consumed = false
        private var discarded = false
        private var spaceRemaining = 0L

        internal fun matches(expectedSize: Long): Boolean = size == expectedSize && !discarded

        @Synchronized
        internal fun updateMetadata(
            updatedResource: PlaybackResource,
            updatedQuality: AudioQuality?,
        ) {
            if (discarded) return
            resource = updatedResource
            if (updatedQuality != null) audioQuality = updatedQuality
        }

        @Synchronized
        internal fun matchesQuality(expected: AudioQuality): Boolean = audioQuality == null || audioQuality == expected

        @Synchronized
        internal fun matchesSession(expectedFingerprint: String?): Boolean {
            if (expectedFingerprint == null) return true
            val stored = resource?.playbackTrackingSessionFingerprint ?: return true
            return stored == expectedFingerprint
        }

        @Synchronized
        internal fun matchesSabrAudio(other: PlaybackResource): Boolean {
            val stored = resource ?: return false
            return stored.hasSameSabrAudio(other) || stored.copy(contentLengthBytes = size).hasSameSabrAudio(other)
        }

        @Synchronized
        internal fun snapshotResource(): PlaybackResource? =
            resource?.takeUnless { discarded }?.audioOnly()?.copy(contentLengthBytes = size)

        @Synchronized
        internal fun openCompleteStream(): CapturedPlaybackStream? {
            if (discarded || !complete) return null
            val source = file?.takeIf { it.isFile && it.length() == size } ?: return null
            attachments++
            playbackAttachments++
            playbackEnded = false
            return try {
                CapturedPlaybackStream(this, RandomAccessFile(source, "r"), size)
            } catch (_: Exception) {
                attachments--
                playbackAttachments--
                null
            }
        }

        @Synchronized
        internal fun attach(prefetch: Boolean = false): Boolean {
            if (discarded) return false
            attachments++
            if (!prefetch) {
                playbackAttachments++
                playbackEnded = false
            }
            notifyChanged()
            return true
        }

        @Synchronized
        internal fun isAttached(): Boolean = (attachments > 0 || completing) && !discarded

        val isComplete: Boolean
            @Synchronized get() = complete && !discarded

        @Synchronized
        fun read(
            start: Long,
            length: Int,
        ): ByteArray? {
            if (discarded || ranges.isEmpty()) return null
            if (start < 0L || length <= 0 || start > size - length) return null
            val end = start + length - 1L
            if (ranges.none { it.first <= start && it.last >= end }) return null
            val source = file?.takeIf { it.isFile && it.length() >= start + length } ?: return null
            return try {
                RandomAccessFile(source, "r").use { input ->
                    input.seek(start)
                    ByteArray(length).also(input::readFully)
                }
            } catch (_: Exception) {
                null
            }
        }

        fun record(
            start: Long,
            bytes: ByteArray,
            totalSize: Long,
        ) {
            val invalid =
                synchronized(this) {
                    if (discarded || complete) return
                    if (bytes.isEmpty() || totalSize != size || start < 0 || bytes.size > size - start) {
                        true
                    } else {
                        try {
                            if (output == null) {
                                reconcileDirectory(directory)
                                if (file?.isFile != true) {
                                    // Android can clear the cache directory, and the ranges already read went with the old file.
                                    ranges.clear()
                                    file = File.createTempFile("playback-", ".part", directory)
                                }
                                output = RandomAccessFile(file, "rw")
                            }
                            if (spaceRemaining < bytes.size) {
                                spaceRemaining = minOf(8L * 1024 * 1024, directory.usableSpace - 1024 * 1024)
                            }
                            check(spaceRemaining >= bytes.size)
                            output!!.seek(start)
                            output!!.write(bytes)
                            spaceRemaining -= bytes.size
                            var first = start
                            var last = start + bytes.size - 1L
                            val iterator = ranges.iterator()
                            while (iterator.hasNext()) {
                                val range = iterator.next()
                                if (range.first <= last + 1L && range.last + 1L >= first) {
                                    first = minOf(first, range.first)
                                    last = maxOf(last, range.last)
                                    iterator.remove()
                                }
                            }
                            ranges.add(first..last)
                            ranges.sortBy { it.first }
                            if (ranges.size == 1 && ranges[0].first == 0L && ranges[0].last == size - 1L) {
                                complete = true
                                output!!.close()
                                output = null
                                resource?.let { completions.tryEmit(it.videoId) }
                                this@DirectPlaybackCache.notifyChanged()
                            }
                            notifyChanged()
                            false
                        } catch (_: Exception) {
                            true
                        }
                    }
                }
            if (invalid) discard()
        }

        fun close(
            prefetch: Boolean = false,
            playbackCompleted: Boolean = false,
        ) {
            var shouldDeleteFile: File? = null
            val shouldDiscardAfterClose: Boolean
            synchronized(this) {
                if (attachments > 0) attachments--
                if (!prefetch) {
                    if (playbackCompleted) this.playbackCompleted = true
                    if (playbackAttachments > 0) playbackAttachments--
                    if (playbackAttachments == 0 && !complete) playbackEnded = true
                }
                if (attachments == 0) {
                    val _ = runCatching { output?.close() }
                    output = null
                    if (discarded) {
                        shouldDeleteFile = file
                        file = null
                    }
                }
                shouldDiscardAfterClose = !discarded && consumed && attachments == 0
            }
            shouldDeleteFile?.delete()
            if (shouldDiscardAfterClose) discard() else notifyChanged()
        }

        internal fun missingRanges(): List<LongRange> =
            synchronized(this) {
                if (discarded || size <= 0L) return emptyList()
                if (ranges.isEmpty()) return listOf(0L until size)
                val gaps = mutableListOf<LongRange>()
                var cursor = 0L
                for (range in ranges) {
                    if (range.first > cursor) {
                        gaps.add(cursor until range.first)
                    }
                    cursor = maxOf(cursor, range.last + 1L)
                }
                if (cursor < size) {
                    gaps.add(cursor until size)
                }
                gaps
            }

        internal suspend fun awaitCompletion(
            resource: PlaybackResource? = null,
            httpClient: OkHttpClient = directMediaHttpClient,
        ): Boolean {
            changes.first {
                synchronized(this) { discarded || complete || playbackEnded }
            }
            if (synchronized(this) { complete && !discarded }) return true
            if (synchronized(this) { discarded || !playbackCompleted } || resource == null) return false
            return fillGaps(resource, httpClient)
        }

        internal suspend fun complete(
            resource: PlaybackResource,
            httpClient: OkHttpClient,
            awaitReady: suspend () -> Unit,
        ): Boolean = isComplete || fillGaps(resource, httpClient, awaitReady)

        internal fun coverage(): Flow<Float> =
            changes
                .map {
                    synchronized(this) {
                        when {
                            discarded -> 0f

                            complete -> 1f

                            // Float rounding can reach 1 for a large file with bytes still missing, so a partial capture stays below it.
                            else -> minOf((ranges.sumOf { it.last - it.first + 1L }.toDouble() / size).toFloat(), 1f.nextDown())
                        }
                    }
                }.distinctUntilChanged()

        // One fill at a time, so a caller that waited finds the ranges already fetched.
        private suspend fun fillGaps(
            resource: PlaybackResource,
            httpClient: OkHttpClient,
            awaitReady: suspend () -> Unit = {},
        ): Boolean = fills.withLock { fillMissingRanges(resource, httpClient, awaitReady) }

        private suspend fun fillMissingRanges(
            resource: PlaybackResource,
            httpClient: OkHttpClient,
            awaitReady: suspend () -> Unit,
        ): Boolean {
            synchronized(this) {
                if (discarded || complete) return isComplete
                completing = true
            }
            // Requests stay within the stream's range chunk, as playback's and downloads' do: some clients' streams only
            // take ranges of that size.
            val chunkSize = resource.rangeChunkSizeBytes.coerceIn(1L, AUDIO_RANGE_BYTES)
            try {
                while (true) {
                    currentCoroutineContext().ensureActive()
                    // Looked up for each request, so what playback captured meanwhile is not fetched again.
                    val gap = missingRanges().firstOrNull() ?: return isComplete
                    val chunkEnd = minOf(gap.last, gap.first + chunkSize - 1L)
                    var fetched = false
                    for (attempt in 0..FETCH_RANGE_TRANSIENT_RETRIES) {
                        if (synchronized(this) { complete || discarded }) return isComplete
                        when (fetchRange(resource, gap.first, chunkEnd, httpClient, awaitReady)) {
                            RangeFetchResult.OK -> {
                                fetched = true
                                break
                            }

                            RangeFetchResult.FATAL -> {
                                break
                            }

                            RangeFetchResult.TRANSIENT -> {
                                if (attempt < FETCH_RANGE_TRANSIENT_RETRIES && synchronized(this) { !complete && !discarded }) {
                                    delay((250L shl attempt).milliseconds)
                                }
                            }
                        }
                    }
                    if (!fetched) {
                        return isComplete
                    }
                }
            } finally {
                synchronized(this) {
                    completing = false
                    if (attachments == 0 && !complete) {
                        val _ = runCatching { output?.close() }
                        output = null
                    }
                }
            }
        }

        private suspend fun fetchRange(
            resource: PlaybackResource,
            start: Long,
            end: Long,
            httpClient: OkHttpClient,
            awaitReady: suspend () -> Unit,
        ): RangeFetchResult =
            withContext(Dispatchers.IO) {
                val request =
                    Request
                        .Builder()
                        .url(resource.url)
                        .apply { resource.headers.forEach { (name, value) -> header(name, value) } }
                        .header("Accept", "*/*")
                        .header("Accept-Encoding", "identity")
                        .header("Range", "bytes=$start-$end")
                        .build()
                val call = httpClient.newCall(request)
                // Cancelling the fill, playback completing the capture or clearing the cache must also stop a request that
                // is blocked on the network.
                val cancelCall =
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        try {
                            changes.first { synchronized(this@Capture) { complete || discarded } }
                        } finally {
                            call.cancel()
                        }
                    }
                try {
                    call.execute().use { response ->
                        // Only the requested bytes of this exact file may fill the capture.
                        val matches =
                            when (response.code) {
                                206 -> {
                                    response
                                        .header("Content-Range")
                                        ?.trim()
                                        ?.let(contentRangePattern::matchEntire)
                                        ?.groupValues
                                        ?.let { (_, first, last, total) ->
                                            first.toLongOrNull() == start && last.toLongOrNull() == end && total.toLongOrNull() == size
                                        } == true
                                }

                                // Without a known length a full response cannot show that it is this file.
                                200 -> {
                                    start == 0L && response.body.contentLength() == size
                                }

                                408, 429, in 500..599 -> {
                                    return@withContext RangeFetchResult.TRANSIENT
                                }

                                else -> {
                                    return@withContext RangeFetchResult.FATAL
                                }
                            }
                        if (!matches) return@withContext RangeFetchResult.FATAL
                        // A server that ignores the range sends the whole file. The fill keeps all of it, because the check
                        // above refuses a full response to its next request, which starts past byte 0.
                        val last = if (response.code == 200) size - 1L else end
                        val stream = response.body.byteStream()
                        val buffer = ByteArray(64 * 1024)
                        var current = start
                        while (current <= last) {
                            currentCoroutineContext().ensureActive()
                            awaitReady()
                            // Playback can complete the capture meanwhile, and clearing the cache discards it.
                            if (synchronized(this@Capture) { complete || discarded }) break
                            val toRead = minOf(buffer.size.toLong(), last - current + 1L).toInt()
                            val count = stream.read(buffer, 0, toRead)
                            if (count < 0) break
                            record(current, buffer.copyOf(count), size)
                            current += count
                        }
                        if (current > last) RangeFetchResult.OK else RangeFetchResult.TRANSIENT
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    RangeFetchResult.TRANSIENT
                } finally {
                    cancelCall.cancel()
                }
            }

        internal fun copyTo(destination: File): Boolean {
            val copied =
                synchronized(this) {
                    if (!complete || consumed || discarded) return false
                    val source = file?.takeIf { it.length() == size } ?: return false
                    try {
                        source.copyTo(destination, overwrite = true)
                        consumed = true
                        true
                    } catch (_: Exception) {
                        destination.delete()
                        false
                    }
                }
            if (copied) {
                if (synchronized(this) { attachments == 0 }) discard()
            }
            return copied
        }

        fun discard() {
            var fileToDelete: File? = null
            synchronized(this) {
                if (discarded) return
                discarded = true
                complete = false
                val _ = runCatching { output?.close() }
                output = null
                if (attachments == 0) {
                    fileToDelete = file
                    file = null
                }
                ranges.clear()
                notifyChanged()
            }
            fileToDelete?.delete()
            onDiscard(this)
        }

        private fun notifyChanged() {
            changes.value++
        }
    }
}

class CapturedPlaybackStream internal constructor(
    private val capture: DirectPlaybackCache.Capture,
    private val input: RandomAccessFile,
    override val mediaSize: Long,
) : InputStream(),
    SeekableMediaInput,
    PlaybackPositionInput {
    private val ioLock = Any()
    private var position = 0L

    @Volatile
    private var closed = false

    @Volatile
    private var reachedEof = false

    override val mediaPosition: Long
        get() = synchronized(ioLock) { position }

    override val bufferedBytePosition: Long
        get() = mediaSize

    override val streamFailure: Throwable?
        get() = null

    override fun updatePlaybackPosition(positionMs: Long) = Unit

    override fun read(): Int {
        val single = ByteArray(1)
        return if (read(single, 0, 1) < 0) -1 else single[0].toInt() and 0xff
    }

    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        val start = synchronized(ioLock) { position }
        val count = readAtMediaPosition(start, buffer, offset, length)
        if (count > 0) {
            synchronized(ioLock) {
                if (position == start) position += count
                if (position >= mediaSize) reachedEof = true
            }
        } else if (count < 0) {
            reachedEof = true
        }
        return count
    }

    override fun readAtMediaPosition(
        position: Long,
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        checkBounds(buffer, offset, length)
        require(position >= 0L && position <= mediaSize) { "Captured media read position is outside the stream" }
        if (length == 0) return 0
        if (position >= mediaSize) return -1
        return synchronized(ioLock) {
            if (closed) return@synchronized -1
            val count = minOf(length.toLong(), mediaSize - position).toInt()
            if (count <= 0) return@synchronized -1
            try {
                input.seek(position)
                input.readFully(buffer, offset, count)
                count
            } catch (error: IOException) {
                if (closed) -1 else throw error
            }
        }
    }

    override fun seekToMediaPosition(position: Long): Long {
        require(position >= 0L) { "Captured media seek position cannot be negative" }
        val bounded = position.coerceAtMost(mediaSize)
        synchronized(ioLock) {
            check(!closed) { "Captured media stream is closed" }
            this.position = bounded
            reachedEof = false
        }
        return bounded
    }

    override fun skip(n: Long): Long {
        if (n <= 0L) return 0L
        synchronized(ioLock) {
            val old = position
            val step = minOf(n, (mediaSize - old).coerceAtLeast(0L))
            position = old + step
            reachedEof = false
            return step
        }
    }

    override fun available(): Int =
        synchronized(ioLock) {
            if (closed) 0 else (mediaSize - position).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        }

    override fun close() {
        val completed: Boolean
        synchronized(ioLock) {
            if (closed) return
            closed = true
            completed = reachedEof
            val _ = runCatching { input.close() }
        }
        capture.close(prefetch = false, playbackCompleted = completed)
    }
}
