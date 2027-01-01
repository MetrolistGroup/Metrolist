package com.metrolist.shared.playback

import com.metrolist.shared.playback.automix.AutomixTransition
import com.metrolist.shared.storage.IosPlaybackCache
import com.metrolist.shared.storage.IosPlaybackCapture
import com.metrolist.shared.storage.iosAudioFileExtension
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import platform.AVFoundation.AVAssetReader
import platform.AVFoundation.AVAssetReaderStatusCompleted
import platform.AVFoundation.AVAssetReaderStatusReading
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
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSNumber
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.posix.FILE
import platform.posix.SEEK_SET
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fseek
import platform.posix.fwrite
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal const val IOS_CROSSFADE_BRIDGE_SAMPLE_RATE = 48_000
private const val BRIDGE_CHANNELS = 2
private const val BRIDGE_BYTES_PER_FRAME = BRIDGE_CHANNELS * Float.SIZE_BYTES

// WAVE_FORMAT_IEEE_FLOAT: the mix can exceed full scale, and the audio tap's preamp may still bring it back down.
private const val BRIDGE_WAV_FORMAT_FLOAT = 3L
private const val BRIDGE_FILE_PREFIX = "crossfade-"
internal const val BRIDGE_FREE_SPACE_RESERVE_BYTES = 512L * 1024L * 1024L

// The gain curve is evaluated once per block and interpolated inside it.
private const val BRIDGE_GAIN_BLOCK_FRAMES = 480

/** Where a song's audio can be read from: a bridge file, a downloaded file or a playback capture. */
internal class IosCrossfadeBridgeSource(
    val resource: PlaybackResource?,
    val capture: IosPlaybackCapture?,
    val path: String? = null,
)

private class IosCrossfadeTail(
    val samples: FloatArray,
    val frames: Int,
    val startSeconds: Double,
)

internal fun newIosCrossfadeBridgePath(extension: String): String =
    "${NSTemporaryDirectory()}$BRIDGE_FILE_PREFIX${NSUUID.UUID().UUIDString}$extension"

/** Removes bridge files that a previous process left behind. */
@OptIn(ExperimentalForeignApi::class)
internal fun purgeIosCrossfadeBridgeFiles() {
    val directory = NSTemporaryDirectory()
    val files = NSFileManager.defaultManager
    files.contentsOfDirectoryAtPath(directory, error = null)?.forEach { name ->
        if ((name as? String)?.startsWith(BRIDGE_FILE_PREFIX) == true) {
            val _ = files.removeItemAtPath(directory + name, error = null)
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
internal fun hasSpaceForIosCrossfadeBridge(durationSeconds: Double): Boolean {
    val attributes = NSFileManager.defaultManager.attributesOfFileSystemForPath(NSTemporaryDirectory(), error = null)
    val freeBytes = (attributes?.get(NSFileSystemFreeSize) as? NSNumber)?.longLongValue ?: return false
    val fileBytes = (durationSeconds * IOS_CROSSFADE_BRIDGE_SAMPLE_RATE).toLong() * BRIDGE_BYTES_PER_FRAME
    return freeBytes - fileBytes >= BRIDGE_FREE_SPACE_RESERVE_BYTES
}

/**
 * Writes the incoming song as 32-bit float PCM to [destination] with the outgoing song's tail faded into its first [fadeSeconds].
 * Routes that render only one player, such as CarPlay and AirPlay, can then crossfade by queueing the file behind the outgoing
 * item. A frame's time in the file equals its time in the incoming song. Returns the number of frames written.
 */
internal suspend fun renderIosCrossfadeBridge(
    outgoing: IosCrossfadeBridgeSource,
    incoming: IosCrossfadeBridgeSource,
    destination: String,
    switchSeconds: Double,
    fadeSeconds: Double,
    tailGain: Float,
): Long? {
    val tail = withLocalAudio(outgoing) { decodeTail(it, switchSeconds, fadeSeconds) } ?: return null
    return withLocalAudio(incoming) { writeBridge(it, destination, tail, switchSeconds, fadeSeconds, tailGain) }
}

@OptIn(ExperimentalForeignApi::class)
private suspend fun <T> withLocalAudio(
    source: IosCrossfadeBridgeSource,
    block: suspend (NSURL) -> T?,
): T? {
    source.path?.let { return block(NSURL.fileURLWithPath(it)) }
    source.resource
        ?.url
        ?.let(NSURL::URLWithString)
        ?.takeIf { it.isFileURL() }
        ?.let { return block(it) }
    val capture = source.capture ?: return null
    // AVFoundation picks the container parser from the file extension.
    val path = newIosCrossfadeBridgePath(iosAudioFileExtension(if (capture.isRemuxed) "audio/mp4" else source.resource?.mimeType))
    return try {
        // The copy only feeds the decoder, so it does not depend on the capture being allowed into the song cache.
        withContext(Dispatchers.IO) { val _ = capture.copyCompleted(path) { true } }
        block(NSURL.fileURLWithPath(path))
    } finally {
        withContext(NonCancellable + Dispatchers.IO) { val _ = NSFileManager.defaultManager.removeItemAtPath(path, error = null) }
    }
}

/**
 * Decodes [url] to interleaved float PCM and passes each buffer to [onSamples] with the media time of the first
 * decoded frame. Returns false when decoding fails or [onSamples] rejects a buffer.
 */
@OptIn(ExperimentalForeignApi::class)
internal fun decodePcm(
    url: NSURL,
    fromSeconds: Double,
    maxSeconds: Double?,
    sampleRate: Int = IOS_CROSSFADE_BRIDGE_SAMPLE_RATE,
    channels: Int = BRIDGE_CHANNELS,
    onSamples: (startSeconds: Double, samples: FloatArray, count: Int) -> Boolean,
): Boolean {
    val asset = AVURLAsset(uRL = url, options = null)
    val track = asset.tracksWithMediaType(AVMediaTypeAudio).firstOrNull() as? AVAssetTrack ?: return false
    val reader = AVAssetReader(asset = asset, error = null)
    if (maxSeconds != null) {
        reader.timeRange =
            CMTimeRangeMake(
                CMTimeMakeWithSeconds(fromSeconds, sampleRate),
                CMTimeMakeWithSeconds(maxSeconds, sampleRate),
            )
    }
    val output =
        AVAssetReaderTrackOutput(
            track = track,
            outputSettings =
                mapOf(
                    "AVFormatIDKey" to kAudioFormatLinearPCM,
                    "AVSampleRateKey" to sampleRate,
                    "AVNumberOfChannelsKey" to channels,
                    "AVLinearPCMBitDepthKey" to 32,
                    "AVLinearPCMIsBigEndianKey" to false,
                    "AVLinearPCMIsFloatKey" to true,
                    "AVLinearPCMIsNonInterleaved" to false,
                ),
        )
    if (!reader.canAddOutput(output)) return false
    reader.addOutput(output)
    if (!reader.startReading()) return false
    var samples = FloatArray(0)
    var startSeconds = Double.NaN
    try {
        while (reader.status == AVAssetReaderStatusReading) {
            val sampleBuffer = output.copyNextSampleBuffer() ?: break
            try {
                if (startSeconds.isNaN()) startSeconds = CMTimeGetSeconds(CMSampleBufferGetPresentationTimeStamp(sampleBuffer))
                if (!startSeconds.isFinite()) return false
                val blockBuffer = CMSampleBufferGetDataBuffer(sampleBuffer) ?: return false
                val count = (CMBlockBufferGetDataLength(blockBuffer).toInt() / Float.SIZE_BYTES).let { it - it % channels }
                if (count <= 0) continue
                if (samples.size < count) samples = FloatArray(count)
                val status =
                    samples.usePinned { pinned ->
                        CMBlockBufferCopyDataBytes(blockBuffer, 0uL, (count * Float.SIZE_BYTES).toULong(), pinned.addressOf(0))
                    }
                // A missing block would shift every later sample against the media time.
                if (status != 0 || !onSamples(startSeconds, samples, count)) return false
            } finally {
                CFRelease(sampleBuffer)
            }
        }
        return reader.status == AVAssetReaderStatusCompleted
    } finally {
        reader.cancelReading()
    }
}

private suspend fun decodeTail(
    url: NSURL,
    fromSeconds: Double,
    maxSeconds: Double,
): IosCrossfadeTail? =
    withContext(Dispatchers.IO) {
        val tail = FloatArray(((maxSeconds * IOS_CROSSFADE_BRIDGE_SAMPLE_RATE).toInt() + 1) * BRIDGE_CHANNELS)
        var filled = 0
        var tailStart = Double.NaN
        val context = currentCoroutineContext()
        val decoded =
            decodePcm(url, fromSeconds, maxSeconds) { startSeconds, samples, count ->
                context.ensureActive()
                tailStart = startSeconds
                val copied = minOf(count, tail.size - filled)
                samples.copyInto(tail, filled, 0, copied)
                filled += copied
                true
            }
        if (!decoded || filled == 0) null else IosCrossfadeTail(tail, filled / BRIDGE_CHANNELS, tailStart)
    }

internal class IosMixBridge(
    val switchFrame: Long,
    val switchMs: Long,
    val resumeMs: Long,
    val offsetMs: Long,
    val durationMs: Long,
)

/** File time zero is the first frame of the blend. The dry audio after it resumes on the incoming song's clock. */
@OptIn(ExperimentalForeignApi::class)
internal suspend fun writeIosMixBridge(
    source: String,
    destination: String,
    mix: AutomixTransition,
    incomingGain: Float,
    incomingSeconds: Double,
    cache: IosPlaybackCache,
): IosMixBridge? {
    // Include the blend and allow one second for rounding in the asset duration.
    val maxFrames = mix.endFrame - mix.startFrame + ((incomingSeconds + 1) * mix.sampleRate).toLong()
    val frames =
        cache.withMixSpace(44L + maxFrames * BRIDGE_BYTES_PER_FRAME) {
            writeBridge(
                NSURL.fileURLWithPath(source),
                destination,
                mix = mix,
                tailGain = mix.headroom / incomingGain,
                maxFrames = maxFrames,
            )
        } ?: return null
    val offset = mix.nextStartMs - (mix.endFrame - mix.startFrame) * 1000 / mix.sampleRate
    return IosMixBridge(mix.startFrame, mix.fadeStartMs, mix.nextStartMs, offset, frames * 1000 / mix.sampleRate + offset)
}

@OptIn(ExperimentalForeignApi::class)
private suspend fun writeBridge(
    url: NSURL,
    destination: String,
    tail: IosCrossfadeTail? = null,
    switchSeconds: Double = 0.0,
    fadeSeconds: Double = 0.0,
    tailGain: Float,
    mix: AutomixTransition? = null,
    maxFrames: Long = Long.MAX_VALUE,
): Long? =
    withContext(Dispatchers.IO) {
        val file = fopen(destination, "wb") ?: return@withContext null
        var written: Long? = null
        try {
            val fadeFrames = (fadeSeconds * IOS_CROSSFADE_BRIDGE_SAMPLE_RATE).toInt()
            // The tail is positioned by its own media time; decoding may not start exactly at the switch.
            val tailOffset = ((switchSeconds - (tail?.startSeconds ?: 0.0)) * IOS_CROSSFADE_BRIDGE_SAMPLE_RATE).roundToInt()
            var frame = 0L

            fun write(
                samples: FloatArray,
                count: Int,
            ): Boolean {
                frame += count / BRIDGE_CHANNELS
                if (frame > maxFrames) return false
                return samples.usePinned { fwrite(it.addressOf(0), Float.SIZE_BYTES.toULong(), count.toULong(), file) } == count.toULong()
            }

            fun mixTail(
                samples: FloatArray,
                frames: Int,
            ) {
                val tail = checkNotNull(tail)
                var block = 0
                while (block < frames && frame + block < fadeFrames) {
                    val blockFrames = minOf(BRIDGE_GAIN_BLOCK_FRAMES, frames - block)
                    val (outgoingStart, incomingStart) = playbackCrossfadeGains((frame + block).toFloat() / fadeFrames)
                    val (outgoingEnd, incomingEnd) = playbackCrossfadeGains((frame + block + blockFrames).toFloat() / fadeFrames)
                    for (offset in 0 until blockFrames) {
                        val ratio = offset.toFloat() / blockFrames
                        val incomingGain = incomingStart + (incomingEnd - incomingStart) * ratio
                        val outgoingGain = (outgoingStart + (outgoingEnd - outgoingStart) * ratio) * tailGain
                        val tailFrame = tailOffset + frame + block + offset
                        val hasTail = tailFrame >= 0 && tailFrame < tail.frames
                        for (channel in 0 until BRIDGE_CHANNELS) {
                            val index = (block + offset) * BRIDGE_CHANNELS + channel
                            val outgoing = if (hasTail) tail.samples[tailFrame.toInt() * BRIDGE_CHANNELS + channel] else 0f
                            samples[index] = samples[index] * incomingGain + outgoing * outgoingGain
                        }
                    }
                    block += blockFrames
                }
            }

            fun writeSong(
                samples: FloatArray,
                count: Int,
            ): Boolean {
                if (frame < fadeFrames) mixTail(samples, count / BRIDGE_CHANNELS)
                return write(samples, count)
            }

            if (!writeWavHeader(file, 0L)) return@withContext null
            val resume = (mix?.nextStartMs ?: 0L) * IOS_CROSSFADE_BRIDGE_SAMPLE_RATE / 1000
            if (mix != null) {
                val block = FloatArray(4096)
                var byte = 0
                while (byte < mix.pcm.size) {
                    currentCoroutineContext().ensureActive()
                    val count = minOf(block.size, (mix.pcm.size - byte) / 2)
                    for (i in 0 until count) {
                        val low = mix.pcm[byte++].toInt() and 255
                        val high = mix.pcm[byte++].toInt()
                        val mixed = ((high shl 8) or low) * (tailGain / 32768f)
                        val index = byte / 2 - 1
                        block[i] =
                            if (index < mix.entryPcm.size) {
                                val weight = (index / BRIDGE_CHANNELS * BRIDGE_CHANNELS).toFloat() / mix.entryPcm.size
                                val dry = mix.entryPcm[index] * (tailGain / mix.headroom)
                                dry + (mixed - dry) * weight
                            } else {
                                mixed
                            }
                    }
                    if (!write(block, count)) return@withContext null
                }
            }
            val mixedFrames = frame
            var sourceFrame: Long? = null
            var leadWritten = false
            val context = currentCoroutineContext()
            val decoded =
                decodePcm(url, 0.0, null) { startSeconds, samples, count ->
                    context.ensureActive()
                    if (mix != null) {
                        val start = sourceFrame ?: (startSeconds * IOS_CROSSFADE_BRIDGE_SAMPLE_RATE).roundToLong()
                        sourceFrame = start + count / BRIDGE_CHANNELS
                        val skip = ((resume - start) * BRIDGE_CHANNELS).coerceIn(0L, count.toLong()).toInt()
                        if (skip == count) return@decodePcm true
                        if (skip > 0) samples.copyInto(samples, 0, skip, count)
                        return@decodePcm write(samples, count - skip)
                    }
                    if (!leadWritten) {
                        leadWritten = true
                        // Keeps file time equal to song time when the first decoded frame is not at zero.
                        val leadFrames = (startSeconds * IOS_CROSSFADE_BRIDGE_SAMPLE_RATE).roundToInt().coerceIn(0, fadeFrames)
                        if (leadFrames > 0) {
                            val silence = FloatArray(leadFrames * BRIDGE_CHANNELS)
                            if (!writeSong(silence, silence.size)) return@decodePcm false
                        }
                    }
                    writeSong(samples, count)
                }
            if (!decoded || frame <= maxOf(mixedFrames, fadeFrames.toLong()) || fseek(file, 0L, SEEK_SET) != 0 ||
                !writeWavHeader(file, frame)
            ) {
                return@withContext null
            }
            written = frame
        } finally {
            // Buffered samples reach the file only on a successful close.
            if (fclose(file) != 0) written = null
            if (written == null) {
                val _ = NSFileManager.defaultManager.removeItemAtPath(destination, error = null)
            }
        }
        written
    }

@OptIn(ExperimentalForeignApi::class)
private fun writeWavHeader(
    file: CPointer<FILE>,
    frames: Long,
): Boolean {
    val dataBytes = frames * BRIDGE_BYTES_PER_FRAME
    val header = ByteArray(44)

    fun text(
        offset: Int,
        value: String,
    ) = value.forEachIndexed { index, character -> header[offset + index] = character.code.toByte() }

    fun number(
        offset: Int,
        bytes: Int,
        value: Long,
    ) = repeat(bytes) { header[offset + it] = (value shr (8 * it)).toByte() }

    text(0, "RIFF")
    number(4, 4, 36L + dataBytes)
    text(8, "WAVE")
    text(12, "fmt ")
    number(16, 4, 16L)
    number(20, 2, BRIDGE_WAV_FORMAT_FLOAT)
    number(22, 2, BRIDGE_CHANNELS.toLong())
    number(24, 4, IOS_CROSSFADE_BRIDGE_SAMPLE_RATE.toLong())
    number(28, 4, IOS_CROSSFADE_BRIDGE_SAMPLE_RATE.toLong() * BRIDGE_BYTES_PER_FRAME)
    number(32, 2, BRIDGE_BYTES_PER_FRAME.toLong())
    number(34, 2, Float.SIZE_BITS.toLong())
    text(36, "data")
    number(40, 4, dataBytes)
    return header.usePinned { fwrite(it.addressOf(0), 1uL, header.size.toULong(), file) } == header.size.toULong()
}
