package com.metrolist.shared.playback

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AVFoundation.AVAssetResourceLoader
import platform.AVFoundation.AVAssetResourceLoaderDelegateProtocol
import platform.AVFoundation.AVAssetResourceLoadingRequest
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.duration
import platform.AVFoundation.resourceLoader
import platform.CoreMedia.CMTimeGetSeconds
import platform.Foundation.NSError
import platform.Foundation.NSFileHandle
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.NSURLErrorCannotDecodeContentData
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSUUID
import platform.Foundation.closeFile
import platform.Foundation.fileHandleForReadingAtPath
import platform.Foundation.seekToFileOffset
import platform.UniformTypeIdentifiers.UTTypeWAV
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_queue_create
import platform.posix.FILE
import platform.posix.SEEK_SET
import platform.posix.fclose
import platform.posix.fflush
import platform.posix.fileno
import platform.posix.fopen
import platform.posix.fseek
import platform.posix.ftruncate
import platform.posix.fwrite
import kotlin.coroutines.resume
import kotlin.math.roundToLong

private const val PCM_LOADER_CHUNK_BYTES = 256L * 1024L
private const val PCM_ENDING_SECONDS = 1.0

// The first moments that a decoder returns from the middle of a song are off.
private const val PCM_WARM_UP_SECONDS = 0.5
private const val PCM_FAILED = -1L

/**
 * Plays a song as the PCM that crossfade files hold, decoded while it plays. AVQueuePlayer goes silent for a moment between
 * items of different formats, so a song that a crossfade file follows has to match that file.
 */
@OptIn(BetaInteropApi::class, ExperimentalForeignApi::class)
internal class IosPcmSong(
    private val source: IosCrossfadeBridgeSource,
    private val scope: CoroutineScope,
) : NSObject(),
    AVAssetResourceLoaderDelegateProtocol {
    private val loaderQueue = dispatch_queue_create("com.metrolist.pcm-resource-loader", null)

    // Only used on the loader queue.
    private val requests = mutableMapOf<AVAssetResourceLoadingRequest, Job>()

    // Set before the first bytes count as decoded.
    private var file: NSFileHandle? = null
    private var totalBytes = 0L
    private var endingOffset = Long.MAX_VALUE
    private val decodedBytes = MutableStateFlow(0L)

    val asset: AVURLAsset =
        AVURLAsset(uRL = checkNotNull(NSURL.URLWithString("metrolist-pcm://${NSUUID.UUID().UUIDString}/audio")), options = null).also {
            it.resourceLoader.setDelegate(this, loaderQueue)
        }

    private val decoding =
        scope.launch(Dispatchers.IO) {
            var decoded = false
            try {
                decoded = withLocalAudio(source, ::decode) == true
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // The requests fail below, and the song plays from its own stream instead.
            } finally {
                if (!decoded) decodedBytes.value = PCM_FAILED
            }
        }

    private suspend fun decode(url: NSURL): Boolean {
        val seconds = CMTimeGetSeconds(AVURLAsset(uRL = url, options = null).duration)
        if (!seconds.isFinite() || seconds <= 0.0) return false
        val frames = (seconds * IOS_CROSSFADE_BRIDGE_SAMPLE_RATE).roundToLong()
        val path = newIosCrossfadeBridgePath(".wav")
        val output = fopen(path, "wb") ?: return false
        try {
            file = NSFileHandle.fileHandleForReadingAtPath(path)
            // Both handles keep working, and nothing is left behind when iOS ends the app.
            if (!NSFileManager.defaultManager.removeItemAtPath(path, error = null) || file == null) return false
            totalBytes = byteOffset(frames)
            // What is never written reads as silence.
            if (!writeWavHeader(output, frames) || fflush(output) != 0 || ftruncate(fileno(output), totalBytes) != 0) return false
            // The player reads the end of the file before it starts.
            val endingSeconds = (seconds - PCM_ENDING_SECONDS).coerceAtLeast(0.0)
            val warmUpSeconds = minOf(PCM_WARM_UP_SECONDS, endingSeconds)
            val ending = decodeTail(url, endingSeconds - warmUpSeconds, warmUpSeconds + PCM_ENDING_SECONDS)
            if (ending != null) {
                val endingFrame = (ending.startSeconds * IOS_CROSSFADE_BRIDGE_SAMPLE_RATE).roundToLong()
                if (!write(output, ending.samples, ending.frames * BRIDGE_CHANNELS, endingFrame, frames)) return false
                endingOffset = byteOffset((endingSeconds * IOS_CROSSFADE_BRIDGE_SAMPLE_RATE).roundToLong())
            }
            decodedBytes.value = WAV_HEADER_BYTES
            var frame = -1L
            val decoded =
                decodePcm(url, 0.0, null) { startSeconds, samples, count ->
                    // Keeps file time equal to song time when the first decoded frame is not at zero.
                    if (frame < 0L) frame = (startSeconds * IOS_CROSSFADE_BRIDGE_SAMPLE_RATE).roundToLong().coerceAtLeast(0L)
                    val written = write(output, samples, count, frame, frames)
                    frame += count / BRIDGE_CHANNELS
                    if (written) decodedBytes.value = byteOffset(minOf(frame, frames))
                    written
                }
            if (!decoded || frame < 0L) return false
            decodedBytes.value = totalBytes
            return true
        } finally {
            val _ = fclose(output)
        }
    }

    /** Writes samples that start at [frame] of the song, up to the end that the header has already told the player. */
    private fun write(
        output: CPointer<FILE>,
        samples: FloatArray,
        count: Int,
        frame: Long,
        frames: Long,
    ): Boolean {
        val values = minOf(count.toLong(), (frames - frame) * BRIDGE_CHANNELS)
        if (values <= 0L) return true
        return fseek(output, byteOffset(frame), SEEK_SET) == 0 &&
            samples.usePinned { fwrite(it.addressOf(0), Float.SIZE_BYTES.toULong(), values.toULong(), output) } == values.toULong() &&
            fflush(output) == 0
    }

    private fun byteOffset(frame: Long): Long = WAV_HEADER_BYTES + frame * BRIDGE_BYTES_PER_FRAME

    @ObjCSignatureOverride
    override fun resourceLoader(
        resourceLoader: AVAssetResourceLoader,
        shouldWaitForLoadingOfRequestedResource: AVAssetResourceLoadingRequest,
    ): Boolean {
        val request = shouldWaitForLoadingOfRequestedResource
        requests[request] = scope.launch(Dispatchers.IO) { answer(request) }
        return true
    }

    @ObjCSignatureOverride
    override fun resourceLoader(
        resourceLoader: AVAssetResourceLoader,
        didCancelLoadingRequest: AVAssetResourceLoadingRequest,
    ) {
        requests.remove(didCancelLoadingRequest)?.cancel()
    }

    private suspend fun answer(request: AVAssetResourceLoadingRequest) {
        var offset = 0L
        var end = 0L
        var available = awaitDecoded(0L, WAV_HEADER_BYTES)
        if (available) {
            onLoaderQueue {
                request.contentInformationRequest?.let {
                    it.contentType = UTTypeWAV.identifier
                    it.contentLength = totalBytes
                    it.byteRangeAccessSupported = true
                }
                request.dataRequest?.let {
                    offset = it.requestedOffset
                    end = if (it.requestsAllDataToEndOfResource) totalBytes else minOf(totalBytes, offset + it.requestedLength)
                }
            }
        }
        while (available && offset < end) {
            val length = minOf(PCM_LOADER_CHUNK_BYTES, end - offset)
            available = awaitDecoded(offset, offset + length) && onLoaderQueue { deliver(request, offset, length) }
            offset += length
        }
        onLoaderQueue {
            requests.remove(request)
            if (request.cancelled) return@onLoaderQueue
            if (available) {
                request.finishLoading()
            } else {
                request.finishLoadingWithError(NSError(NSURLErrorDomain, NSURLErrorCannotDecodeContentData, null))
            }
        }
    }

    /** Waits until the bytes from [offset] to [end] can be read. Returns false when the song can't be decoded. */
    private suspend fun awaitDecoded(
        offset: Long,
        end: Long,
    ): Boolean = decodedBytes.first { it == PCM_FAILED || it >= end || (it > 0L && offset >= endingOffset) } != PCM_FAILED

    private fun deliver(
        request: AVAssetResourceLoadingRequest,
        offset: Long,
        length: Long,
    ): Boolean =
        autoreleasepool {
            val input = file?.takeUnless { request.cancelled } ?: return@autoreleasepool false
            input.seekToFileOffset(offset.toULong())
            val data = input.readDataUpToLength(length.toULong(), error = null)?.takeIf { it.length.toLong() == length }
            if (data != null) request.dataRequest?.respondWithData(data)
            data != null
        }

    private suspend fun <T> onLoaderQueue(block: () -> T): T =
        suspendCancellableCoroutine { continuation ->
            dispatch_async(loaderQueue) { if (continuation.isActive) continuation.resume(block()) }
        }

    fun close() {
        decoding.cancel()
        dispatch_async(loaderQueue) {
            requests.values.forEach { it.cancel() }
            requests.clear()
        }
        // Decoding opens the file, so it can only be closed for good after that.
        val _ =
            decoding.invokeOnCompletion {
                dispatch_async(loaderQueue) {
                    file?.closeFile()
                    file = null
                }
            }
    }
}
