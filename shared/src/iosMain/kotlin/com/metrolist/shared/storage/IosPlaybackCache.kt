@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.metrolist.shared.storage

import com.metrolist.shared.playback.BRIDGE_FREE_SPACE_RESERVE_BYTES
import com.metrolist.shared.playback.IOS_OPUS_MAX_INPUT_BYTES
import com.metrolist.shared.playback.automix.MAX_MIX_SOURCE_BYTES
import com.metrolist.shared.playback.canRetireIosCaptureFor
import com.metrolist.shared.playback.canReuseCachedAudio
import com.metrolist.shared.playback.isWebmOpus
import com.metrolist.shared.playback.opus.OpusMp4Remuxer
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.youtube.playback.PlaybackResource
import io.ktor.client.HttpClient
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.AVFoundation.AVAssetResourceLoader
import platform.AVFoundation.AVAssetResourceLoaderDelegateProtocol
import platform.AVFoundation.AVAssetResourceLoadingDataRequest
import platform.AVFoundation.AVAssetResourceLoadingRequest
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.resourceLoader
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSFileHandle
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSURLErrorCannotLoadFromNetwork
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSUUID
import platform.Foundation.NSUserDomainMask
import platform.Foundation.closeFile
import platform.Foundation.create
import platform.Foundation.fileHandleForUpdatingAtPath
import platform.Foundation.seekToFileOffset
import platform.Foundation.writeToFile
import platform.UniformTypeIdentifiers.UTType
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_queue_create
import kotlin.concurrent.Volatile
import kotlin.coroutines.resume

private const val RESOURCE_LOADER_CHUNK_BYTES = 256L * 1024L
private const val SPACE_CHECK_INTERVAL_BYTES = 1_048_576L

internal class IosPlaybackCache(
    private val client: HttpClient,
    private val scope: CoroutineScope,
    private val onFilesChanged: () -> Unit = {},
    private val directoryName: String = "playback",
    private val availableSpace: (String) -> Long = { path ->
        (NSFileManager.defaultManager.attributesOfFileSystemForPath(path, null)?.get(NSFileSystemFreeSize) as? NSNumber)
            ?.longLongValue ?: 0L
    },
) {
    private val captures = mutableListOf<IosPlaybackCapture>()
    private var pendingMixBytes = 0L
    private val files = NSFileManager.defaultManager
    val directory: String by lazy {
        val caches = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).first() as String
        "$caches/metrolist/$directoryName"
    }
    private val initializedDirectory: String by lazy {
        directory.also { path ->
            check(
                !files.fileExistsAtPath(path) || files.removeItemAtPath(path, error = null),
            ) { "Could not clear abandoned playback captures" }
            check(files.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null))
        }
    }

    suspend fun initialize() = withContext(Dispatchers.IO) { runCatching { initializedDirectory } }

    fun acquire(
        resource: PlaybackResource,
        forMix: Boolean = false,
    ): IosPlaybackCapture? {
        val remuxOpus = resource.isWebmOpus()
        // Googlevideo throttles ranges above about 10 MiB to near real time, and AVPlayer asks for the whole file,
        // so long direct files never become ready. Captures fetch 1 MiB ranges, so every direct file streams
        // through one even when the song cache is off or too small to keep it.
        if ((!resource.isSabr && (!resource.isDirectFile || !isTrustedAudioDownloadUrl(resource.url))) ||
            (!remuxOpus && !isIosPlayableAudioMimeType(resource.mimeType))
        ) {
            return null
        }
        val knownLength = (resource.sabrBootstrap?.contentLengthBytes ?: resource.contentLengthBytes)?.takeIf { it > 0L }
        if (forMix && knownLength != null && knownLength > MAX_MIX_SOURCE_BYTES) return null
        val cacheBudget = publicationLimit()
        val publish =
            Settings.shared.songCacheEnabled && Settings.shared.maxSongCacheSize != 0 && !resource.isSabr &&
                (knownLength == null || knownLength <= cacheBudget)
        captures
            .filter { it.canRetireFor(resource) }
            .forEach { expired ->
                expired.mayPublish = false
                discard(expired)
            }
        if (captures.any { it.failedFor(resource) }) return null
        captures
            .lastOrNull {
                (forMix || it.canUseForPlayback) && it.matches(resource) && (it.mayPublish || (!publish && it.users > 0))
            }?.let {
                it.bind(resource)
                it.renewAsset()
                it.retainOwner()
                return it
            }
        val fileLimit =
            when {
                remuxOpus -> IOS_OPUS_MAX_INPUT_BYTES

                // An unknown length is checked against the cache limit when it is published, so playback is not capped by it.
                publish && knownLength != null -> cacheBudget

                else -> MAX_CAPTURE_BYTES
            }.coerceAtMost(if (forMix) MAX_MIX_SOURCE_BYTES else MAX_CAPTURE_BYTES)
        val captureDirectory = runCatching { initializedDirectory }.getOrNull() ?: return null
        if (knownLength != null && knownLength !in MINIMUM_AUDIO_BYTES..fileLimit) return null
        val reserve = if (forMix) BRIDGE_FREE_SPACE_RESERVE_BYTES else DISK_RESERVE_BYTES
        var reservation: Long
        while (true) {
            val pending = captures.sumOf { it.pendingBytes }
            val available = availableSpace(captureDirectory) - reserve - pending - pendingMixBytes
            // The per-file limit must not cap other captures, or one long track would lock out the next song.
            val reserved = captures.sumOf { it.reservation }
            reservation = knownLength ?: minOf(fileLimit, MAX_CAPTURE_BYTES - reserved, available)
            if (captures.size < 4 && reservation in MINIMUM_AUDIO_BYTES..fileLimit &&
                reserved <= MAX_CAPTURE_BYTES - reservation && available >= reservation
            ) {
                break
            }
            val unused = captures.firstOrNull { it.users == 0 } ?: return null
            discard(unused)
        }
        return runCatching {
            val path = "$captureDirectory/${NSUUID.UUID().UUIDString}.part"
            check(files.createFileAtPath(path, contents = null, attributes = null))
            val file =
                NSFileHandle.fileHandleForUpdatingAtPath(path) ?: run {
                    files.removeItemAtPath(path, error = null)
                    return null
                }
            IosPlaybackCapture(resource, reservation, path, file, client, scope, onFilesChanged, remuxOpus, forMix).also {
                it.mayPublish = publish
                it.retainOwner()
                captures.add(it)
            }
        }.getOrNull()
    }

    // Analysis can read the player's capture without replacing its AVURLAsset or rebinding its requests.
    internal fun acquireForMix(resource: PlaybackResource): IosPlaybackCapture? =
        captures.lastOrNull { !it.failed && it.owns(resource) }?.also {
            it.resumeRequests()
            it.retainOwner()
        } ?: acquire(resource, forMix = true)

    // Reserve on Main before dispatching a copy or WAV write. Completed files already count against free space.
    internal suspend fun <T> withMixSpace(
        bytes: Long,
        write: suspend () -> T?,
    ): T? {
        val available =
            availableSpace(NSTemporaryDirectory()) - BRIDGE_FREE_SPACE_RESERVE_BYTES -
                captures.sumOf { it.pendingBytes } - pendingMixBytes
        if (bytes !in 1L..available) return null
        pendingMixBytes += bytes
        return try {
            write()
        } finally {
            pendingMixBytes -= bytes
        }
    }

    fun publicationLimit(): Long {
        val configured = Settings.shared.maxSongCacheSize.toLong() * AUDIO_RANGE_BYTES
        return if (configured < 0L) MAX_CAPTURE_BYTES else minOf(configured, MAX_CAPTURE_BYTES)
    }

    fun release(capture: IosPlaybackCapture?) {
        if (capture == null) return
        if (capture.releaseOwner() && (!capture.mayPublish || !capture.canUseForPlayback)) {
            discard(capture)
        }
    }

    suspend fun acquireForPublication(resource: PlaybackResource): IosPlaybackCapture? =
        withContext(Dispatchers.Main) {
            captures.lastOrNull { it.canUseForPlayback && it.owns(resource) }?.takeIf { it.mayPublish && !it.failed }?.also {
                it.resumeRequests()
                it.retainOwner()
            }
        }

    suspend fun invalidate() =
        withContext(Dispatchers.Main) {
            captures.toList().forEach {
                it.mayPublish = false
                if (it.users == 0) discard(it)
            }
        }

    fun close() {
        captures.toList().forEach {
            it.mayPublish = false
            discard(it)
        }
    }

    private fun discard(capture: IosPlaybackCapture) {
        captures.remove(capture)
        capture.cancelRequests()
        capture.close()
    }

    companion object {
        private const val MAX_CAPTURE_BYTES = 512L * 1024 * 1024

        internal const val DISK_RESERVE_BYTES = 16L * 1024 * 1024
    }
}

internal class IosPlaybackCapture(
    private val resource: PlaybackResource,
    maximumBytes: Long,
    private val path: String,
    private val file: NSFileHandle,
    client: HttpClient,
    private val scope: CoroutineScope,
    private val onFilesChanged: () -> Unit,
    private val remuxOpus: Boolean,
    private val forMix: Boolean,
) : NSObject(),
    AVAssetResourceLoaderDelegateProtocol {
    @Volatile var users = 0

    // Only share a Mix capture once we know the full song fits its smaller reservation.
    val canUseForPlayback: Boolean get() = !forMix || source.fitsReservation
    val reservation: Long get() = source.reservation
    val pendingBytes: Long get() = source.pendingBytes
    private val publicationAllowed = MutableStateFlow(true)
    var mayPublish: Boolean
        get() = publicationAllowed.value
        set(value) {
            publicationAllowed.value = value
        }

    @Volatile
    var failed = false
        private set

    @Volatile
    var failure: Throwable? = null
        private set
    private val currentResource = MutableStateFlow(resource)
    private val resources = mutableListOf(resource)
    private val requestsLock = SynchronizedObject()
    private val requests = mutableMapOf<AVAssetResourceLoadingRequest, Job>()
    private val loaderQueue = dispatch_queue_create("com.metrolist.audio-resource-loader", null)
    private val captureDirectory = path.substringBeforeLast('/')
    private var cachedFreeBytes = -1L
    private var bytesWrittenSinceSpaceCheck = 0L
    private val files = NSFileManager.defaultManager
    private val source =
        ReadThroughAudio(
            client,
            resource,
            maximumBytes,
            CoroutineScope(scope.coroutineContext + Dispatchers.IO),
            write = { offset, bytes, length ->
                autoreleasepool {
                    if (cachedFreeBytes < 0L ||
                        bytesWrittenSinceSpaceCheck >= SPACE_CHECK_INTERVAL_BYTES ||
                        cachedFreeBytes - bytesWrittenSinceSpaceCheck - IosPlaybackCache.DISK_RESERVE_BYTES < length
                    ) {
                        cachedFreeBytes =
                            (files.attributesOfFileSystemForPath(captureDirectory, null)?.get(NSFileSystemFreeSize) as? NSNumber)
                                ?.longLongValue ?: 0L
                        bytesWrittenSinceSpaceCheck = 0L
                    }
                    check(cachedFreeBytes - bytesWrittenSinceSpaceCheck - IosPlaybackCache.DISK_RESERVE_BYTES >= length) {
                        "Insufficient space for playback capture"
                    }
                    file.seekToFileOffset(offset.toULong())
                    val data = bytes.usePinned { NSData.create(it.addressOf(0), length.toULong()) }
                    check(file.writeData(data, error = null)) { "Could not capture audio" }
                    bytesWrittenSinceSpaceCheck += length
                }
            },
            read = { offset, length ->
                autoreleasepool {
                    file.seekToFileOffset(offset.toULong())
                    val data = checkNotNull(file.readDataUpToLength(length.toULong(), error = null))
                    data.bytes?.readBytes(data.length.toInt()) ?: ByteArray(0)
                }
            },
            resourceForRequest = { currentResource.value },
            onRequestFinished = onFilesChanged,
        )

    // Releasing the last owner cancels an unfinished remux, but a published capture stays reusable,
    // so the next use starts a new remux instead of waiting on the cancelled one forever.
    private var remuxJob: Deferred<Result<ByteArray>>? = null

    private suspend fun remuxed(): Deferred<Result<ByteArray>>? {
        if (!remuxOpus) return null
        val caller = currentCoroutineContext()[Job]
        return synchronized(requestsLock) {
            remuxJob?.takeUnless { it.isCancelled }
                // A request outliving its owner must not start a remux: the source is paused after release,
                // and the resulting failure would be kept instead of restarting on the next reuse.
                ?: if (users > 0 && caller?.isActive != false) {
                    newRemux().also { remuxJob = it }
                } else {
                    throw CancellationException("Playback capture was released")
                }
        }
    }

    // shortcut: buffer up to 32 MiB of input, use progressive fragments to support larger files or faster startup.
    private fun newRemux(): Deferred<Result<ByteArray>> =
        scope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
            runCatching {
                val size = source.information().second
                require(size in MINIMUM_AUDIO_BYTES..IOS_OPUS_MAX_INPUT_BYTES) { "Opus input exceeds the remux buffer limit" }
                source.copyComplete { _, _ -> }
                val input = ByteArray(size.toInt())
                var offset = 0
                while (offset < input.size) {
                    val bytes = source.readAt(offset.toLong(), minOf(RESOURCE_LOADER_CHUNK_BYTES.toInt(), input.size - offset))
                    check(bytes.isNotEmpty()) { "Incomplete Opus input" }
                    bytes.copyInto(input, offset)
                    offset += bytes.size
                }
                OpusMp4Remuxer.remux(input)
            }.onFailure { if (it is CancellationException) throw it }
        }

    internal suspend fun playbackInformation(): Pair<String?, Long> =
        remuxed()?.await()?.getOrThrow()?.let { "audio/mp4" to it.size.toLong() } ?: source.information()

    internal suspend fun playbackBytes(
        offset: Long,
        length: Int,
    ): ByteArray {
        val bytes = remuxed()?.await()?.getOrThrow() ?: return source.readAt(offset, length)
        require(offset in 0..bytes.size.toLong() && length > 0) { "Invalid Opus byte range" }
        return bytes.copyOfRange(offset.toInt(), (offset + minOf(length.toLong(), bytes.size - offset)).toInt())
    }

    // A released owner's loading requests are cancelled without being finished, and an asset keeps waiting on
    // them, so every reuse gets a fresh asset backed by the same captured bytes.
    var asset = newAsset()
        private set

    fun renewAsset() {
        asset = newAsset()
    }

    private fun newAsset(): AVURLAsset =
        AVURLAsset(uRL = checkNotNull(NSURL.URLWithString("metrolist-audio://${NSUUID.UUID().UUIDString}/audio")), options = null).also {
            it.resourceLoader.setDelegate(this, loaderQueue)
        }

    private suspend fun <T> runOnLoaderQueue(block: () -> T): T =
        suspendCancellableCoroutine { continuation ->
            dispatch_async(loaderQueue) {
                if (continuation.isActive) continuation.resume(block())
            }
        }

    fun bind(resource: PlaybackResource) {
        resumeRequests()
        currentResource.value = resource
        if (resource !in resources) resources.add(resource)
        while (resources.size > 8) resources.removeAt(0)
    }

    fun owns(resource: PlaybackResource): Boolean = resource in resources

    fun canRetireFor(replacement: PlaybackResource): Boolean = failed && currentResource.value.canRetireIosCaptureFor(replacement, failure)

    fun markFailed(cause: Throwable? = null) {
        if (cause != null) failure = cause
        failed = true
        cancelRequests()
        close()
    }

    fun failedFor(other: PlaybackResource): Boolean =
        failed && resource.isSabr == other.isSabr && (!resource.isSabr || resource.profileId == other.profileId) &&
            resource.videoId == other.videoId && resource.itag == other.itag &&
            resource.mimeType == other.mimeType && resource.codecs == other.codecs

    fun matches(other: PlaybackResource): Boolean =
        resource.isSabr == other.isSabr && resource.videoId == other.videoId &&
            (
                resource == other ||
                    (
                        !resource.isSabr && resource.contentLengthBytes?.let { size ->
                            canReuseCachedAudio(other, resource.itag, resource.mimeType, resource.codecs, size)
                        } == true
                    )
            )

    @ObjCSignatureOverride
    override fun resourceLoader(
        resourceLoader: AVAssetResourceLoader,
        shouldWaitForLoadingOfRequestedResource: AVAssetResourceLoadingRequest,
    ): Boolean {
        if (users == 0) return false
        val request = shouldWaitForLoadingOfRequestedResource
        val job =
            scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                try {
                    val (mimeType, size) = playbackInformation()
                    val contentType = mimeType?.substringBefore(';')?.let { mime -> UTType.typeWithMIMEType(mime)?.identifier }
                    var offset = 0L
                    var end = 0L
                    var dataRequest: AVAssetResourceLoadingDataRequest? = null
                    val prepared =
                        runOnLoaderQueue {
                            if (request.cancelled) return@runOnLoaderQueue false
                            request.contentInformationRequest?.let {
                                it.contentType = contentType
                                it.contentLength = size
                                it.byteRangeAccessSupported = true
                            }
                            request.dataRequest?.let { data ->
                                dataRequest = data
                                offset = maxOf(data.requestedOffset, data.currentOffset)
                                end =
                                    if (data.requestsAllDataToEndOfResource) {
                                        size
                                    } else {
                                        data.requestedOffset + minOf(data.requestedLength, size - data.requestedOffset)
                                    }
                            }
                            true
                        }
                    if (!prepared) return@launch
                    val activeDataRequest = dataRequest
                    if (activeDataRequest != null) {
                        while (offset < end) {
                            val bytes = playbackBytes(offset, minOf(RESOURCE_LOADER_CHUNK_BYTES, end - offset).toInt())
                            check(bytes.isNotEmpty()) { "Captured audio ended early" }
                            val nsData = bytes.usePinned { NSData.create(it.addressOf(0), bytes.size.toULong()) }
                            val delivered =
                                runOnLoaderQueue {
                                    if (request.cancelled) {
                                        false
                                    } else {
                                        activeDataRequest.respondWithData(nsData)
                                        true
                                    }
                                }
                            if (!delivered) return@launch
                            offset += bytes.size
                        }
                    }
                    runOnLoaderQueue {
                        if (!request.cancelled) request.finishLoading()
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    markFailed(error)
                    dispatch_async(loaderQueue) {
                        if (!request.cancelled) {
                            request.finishLoadingWithError(NSError(NSURLErrorDomain, NSURLErrorCannotLoadFromNetwork, null))
                        }
                    }
                } finally {
                    synchronized(requestsLock) { requests.remove(request) }
                }
            }
        val enrolled =
            synchronized(requestsLock) {
                if (users == 0) {
                    false
                } else {
                    requests[request] = job
                    true
                }
            }
        if (!enrolled) {
            job.cancel()
            return false
        }
        job.start()
        return true
    }

    @ObjCSignatureOverride
    override fun resourceLoader(
        resourceLoader: AVAssetResourceLoader,
        didCancelLoadingRequest: AVAssetResourceLoadingRequest,
    ) {
        synchronized(requestsLock) { requests.remove(didCancelLoadingRequest) }?.cancel()
    }

    internal fun retainOwner() {
        synchronized(requestsLock) { users++ }
    }

    internal fun releaseOwner(): Boolean {
        val active =
            synchronized(requestsLock) {
                check(users > 0)
                users--
                if (users == 0) requests.values.toList().also { requests.clear() } else null
            } ?: return false
        cancelActiveRequests(active)
        return true
    }

    fun cancelRequests() {
        val active =
            synchronized(requestsLock) {
                requests.values.toList().also { requests.clear() }
            }
        cancelActiveRequests(active)
    }

    private fun cancelActiveRequests(active: List<Job>) {
        active.forEach { it.cancel() }
        synchronized(requestsLock) { remuxJob }?.takeUnless { it.isCompleted }?.cancel()
        source.cancelPendingRequests()
    }

    fun resumeRequests() = source.resumeRequests()

    val isRemuxed: Boolean get() = remuxOpus

    suspend fun copyCompleted(
        destination: String,
        maximumBytes: Long = Long.MAX_VALUE,
        mayContinue: () -> Boolean = { mayPublish },
    ): Pair<String?, Long> {
        // Opus captures publish the MP4 that AVPlayer played, since iOS cannot play the WebM source.
        remuxed()?.let { pending ->
            val bytes = pending.await().getOrThrow()
            check(bytes.size.toLong() <= maximumBytes) { "Remuxed audio exceeds the requested limit" }
            val data = bytes.usePinned { NSData.create(it.addressOf(0), bytes.size.toULong()) }
            check(data.writeToFile(destination, atomically = false)) { "Could not copy remuxed audio" }
            return "audio/mp4" to bytes.size.toLong()
        }
        var result: Pair<String?, Long>? = null
        source.copyComplete(mayContinue) { mimeType, size ->
            check(size <= maximumBytes) { "Captured audio exceeds the requested limit" }
            val actual = (files.attributesOfItemAtPath(path, null)?.get(NSFileSize) as? NSNumber)?.longLongValue
            check(actual == size) { "Captured audio length does not match" }
            check(files.copyItemAtPath(path, toPath = destination, error = null)) { "Could not copy captured audio" }
            result = mimeType to size
        }
        return checkNotNull(result)
    }

    fun close() {
        try {
            source.close {
                file.closeFile()
                files.removeItemAtPath(path, error = null)
            }
        } finally {
            onFilesChanged()
        }
    }
}
