@file:OptIn(ExperimentalForeignApi::class)

package com.metrolist.shared.cast.sendspin

import com.metrolist.shared.cast.CastMedia
import com.metrolist.shared.cast.castData
import com.metrolist.shared.cast.castFileExtension
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.AVFoundation.AVAssetReader
import platform.AVFoundation.AVAssetReaderStatusFailed
import platform.AVFoundation.AVAssetReaderTrackOutput
import platform.AVFoundation.AVAssetTrack
import platform.AVFoundation.AVMediaTypeAudio
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.tracksWithMediaType
import platform.CoreAudioTypes.kAudioFormatLinearPCM
import platform.CoreFoundation.CFRelease
import platform.CoreMedia.CMBlockBufferCopyDataBytes
import platform.CoreMedia.CMBlockBufferGetDataLength
import platform.CoreMedia.CMSampleBufferGetDataBuffer
import platform.CoreMedia.CMSampleBufferGetPresentationTimeStamp
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.CoreMedia.CMTimeRangeMake
import platform.CoreMedia.kCMTimePositiveInfinity
import platform.Foundation.NSFileHandle
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.Foundation.closeFile
import platform.Foundation.fileHandleForWritingAtPath
import kotlin.concurrent.Volatile

internal actual fun platformSendspinDecoder(): SendspinDecoder = AssetSendspinDecoder()

internal actual val canDecodeSendspinWebm = false

/** AVAssetReader reads only local files, so this copies the track before it decodes. Seeks reuse the copy. */
private class AssetSendspinDecoder : SendspinDecoder {
    private var cachedUrl: String? = null
    private var cachedPath: String? = null

    @Volatile
    private var download: SendspinHttpInput? = null

    override fun open(
        mediaUrl: String,
        media: CastMedia,
        positionMs: Long,
        sampleRate: Int,
    ): SendspinPcm {
        val path = cachedPath?.takeIf { cachedUrl == mediaUrl } ?: copy(mediaUrl, media)
        return AssetPcm(path, positionMs / 1_000.0, sampleRate)
    }

    private fun copy(
        mediaUrl: String,
        media: CastMedia,
    ): String {
        close()
        val files = NSFileManager.defaultManager
        // AVFoundation picks the container parser from the extension.
        val extension =
            castFileExtension(
                media.resource.mimeType
                    .orEmpty()
                    .substringBefore(';')
                    .trim(),
            )
        val path = "${NSTemporaryDirectory()}metrolist-sendspin-${NSUUID.UUID().UUIDString}$extension"
        check(files.createFileAtPath(path, null, null))
        val input = SendspinHttpInput(mediaUrl).also { download = it }
        try {
            val output = checkNotNull(NSFileHandle.fileHandleForWritingAtPath(path))
            try {
                val buffer = ByteArray(COPY_BYTES)
                var position = 0L
                while (true) {
                    val count = input.read(position, buffer, 0, buffer.size)
                    if (count < 0) break
                    check(output.writeData(buffer.copyOf(count).castData(), error = null))
                    position += count
                }
            } finally {
                output.closeFile()
                input.abort()
                download = null
            }
        } catch (error: Exception) {
            files.removeItemAtPath(path, null)
            throw error
        }
        cachedUrl = mediaUrl
        cachedPath = path
        return path
    }

    override fun close() {
        download?.abort()
        cachedPath?.let { NSFileManager.defaultManager.removeItemAtPath(it, null) }
        cachedPath = null
        cachedUrl = null
    }

    private companion object {
        const val COPY_BYTES = 64 * 1024
    }
}

private class AssetPcm(
    path: String,
    private val startSeconds: Double,
    private val sampleRate: Int,
) : SendspinPcm {
    private val asset = AVURLAsset(uRL = NSURL.fileURLWithPath(path), options = null)
    private val reader = AVAssetReader(asset = asset, error = null)
    private val output: AVAssetReaderTrackOutput
    private var pending = ByteArray(0)
    private var consumed = 0

    init {
        val track = checkNotNull(asset.tracksWithMediaType(AVMediaTypeAudio).firstOrNull() as? AVAssetTrack) { "No audio track" }
        output =
            AVAssetReaderTrackOutput(
                track = track,
                outputSettings =
                    mapOf(
                        "AVFormatIDKey" to kAudioFormatLinearPCM,
                        "AVSampleRateKey" to sampleRate,
                        "AVNumberOfChannelsKey" to 2,
                        "AVLinearPCMBitDepthKey" to 16,
                        "AVLinearPCMIsBigEndianKey" to false,
                        "AVLinearPCMIsFloatKey" to false,
                        "AVLinearPCMIsNonInterleaved" to false,
                    ),
            )
        check(reader.canAddOutput(output)) { "Unsupported audio" }
        reader.addOutput(output)
        reader.timeRange = CMTimeRangeMake(CMTimeMakeWithSeconds(startSeconds, 1_000_000), kCMTimePositiveInfinity)
        check(reader.startReading()) { "Unreadable audio" }
    }

    override fun read(
        target: ShortArray,
        offset: Int,
        count: Int,
    ): Int {
        while (consumed >= pending.size) if (!readBuffer()) return -1
        val length = minOf(count, (pending.size - consumed) / 2)
        for (i in 0 until length) {
            val low = pending[consumed++].toInt() and 0xFF
            val high = pending[consumed++].toInt()
            target[offset + i] = ((high shl 8) or low).toShort()
        }
        return length
    }

    private fun readBuffer(): Boolean {
        val sample =
            output.copyNextSampleBuffer() ?: run {
                check(reader.status != AVAssetReaderStatusFailed) { "Audio decoding failed" }
                return false
            }
        try {
            val block = CMSampleBufferGetDataBuffer(sample) ?: return true
            val size = CMBlockBufferGetDataLength(block).toInt() / FRAME_BYTES * FRAME_BYTES
            if (size == 0) return true
            val bytes = ByteArray(size)
            val status = bytes.usePinned { CMBlockBufferCopyDataBytes(block, 0uL, size.toULong(), it.addressOf(0)) }
            check(status == 0) { "Audio copy failed" }
            // The reader starts at the packet that contains the start time.
            val early = startSeconds - CMTimeGetSeconds(CMSampleBufferGetPresentationTimeStamp(sample))
            pending = bytes
            consumed = (early * sampleRate).toLong().coerceIn(0L, (size / FRAME_BYTES).toLong()).toInt() * FRAME_BYTES
        } finally {
            CFRelease(sample)
        }
        return true
    }

    // Reads are local, so they finish on their own.
    override fun abort() = Unit

    override fun close() = reader.cancelReading()

    private companion object {
        const val FRAME_BYTES = 4
    }
}
