package com.metrolist.android.playback

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Bundle
import android.os.Handler
import android.os.PersistableBundle
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.CryptoInfo
import androidx.media3.decoder.opus.OpusDecoderException
import androidx.media3.decoder.opus.OpusPcmDecoder
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Bundled libopus behind the platform codec's interface.
 *
 * Mix keeps every song on MediaCodecAudioRenderer, because a change of renderer cuts the blend. The platform Opus decoder
 * runs in another process and wakes both of them for every 20 ms packet, which cost six times the CPU of the whole player
 * without Mix. This decodes on the playback thread, only when the renderer asks for output.
 */
@OptIn(UnstableApi::class)
internal class LibopusCodecAdapter private constructor(
    private val decoder: OpusPcmDecoder,
    inputSize: Int,
    private val streamOffsetUs: () -> Long,
) : MediaCodecAdapter {
    /** [streamOffsetUs] is what the renderer adds to the timestamps of the stream it reads. */
    class Factory(
        private val platform: MediaCodecAdapter.Factory,
        private val streamOffsetUs: () -> Long,
    ) : MediaCodecAdapter.Factory {
        override fun createAdapter(configuration: MediaCodecAdapter.Configuration): MediaCodecAdapter {
            val format = configuration.format
            if (format.sampleMimeType != MimeTypes.AUDIO_OPUS || configuration.crypto != null ||
                !OpusPcmDecoder.supports(format.initializationData)
            ) {
                return platform.createAdapter(configuration)
            }
            return LibopusCodecAdapter(OpusPcmDecoder(format.initializationData, false), format.maxInputSize, streamOffsetUs)
        }
    }

    private class Input(
        size: Int,
    ) {
        val data: ByteBuffer = ByteBuffer.allocateDirect(size)
        var size = 0
        var timeUs = 0L
        var flags = 0
    }

    private val inputs = List(INPUT_BUFFERS) { Input(maxOf(inputSize, OpusPcmDecoder.MAX_PACKET_FRAMES)) }
    private val free = ArrayDeque(inputs.indices.toList())
    private val queued = ArrayDeque<Int>()
    private val output =
        ByteBuffer.allocateDirect(OpusPcmDecoder.MAX_PACKET_FRAMES * decoder.channelCount * 2).order(ByteOrder.nativeOrder())
    private var outputHeld = false
    private var formatReported = false

    // A codec can also be created in the middle of a song.
    private var needsReset = true

    override fun dequeueInputBufferIndex(): Int = free.removeFirstOrNull() ?: MediaCodec.INFO_TRY_AGAIN_LATER

    override fun getInputBuffer(index: Int): ByteBuffer = inputs[index].data

    override fun queueInputBuffer(
        index: Int,
        offset: Int,
        size: Int,
        presentationTimeUs: Long,
        flags: Int,
    ) {
        require(offset == 0)
        inputs[index].size = size
        inputs[index].timeUs = presentationTimeUs
        inputs[index].flags = flags
        queued.addLast(index)
    }

    override fun dequeueOutputBufferIndex(bufferInfo: MediaCodec.BufferInfo): Int {
        if (!formatReported) {
            formatReported = true
            return MediaCodec.INFO_OUTPUT_FORMAT_CHANGED
        }
        if (outputHeld) return MediaCodec.INFO_TRY_AGAIN_LATER
        while (true) {
            val index = queued.removeFirstOrNull() ?: return MediaCodec.INFO_TRY_AGAIN_LATER
            free.addLast(index)
            val input = inputs[index]
            output.clear().limit(0)
            if (input.size > 0) {
                if (needsReset) {
                    needsReset = false
                    decoder.reset(input.timeUs <= streamOffsetUs())
                }
                try {
                    decoder.decode(input.data, input.size, output)
                } catch (error: OpusDecoderException) {
                    // The renderer only expects unchecked exceptions from a codec.
                    throw IllegalStateException(error)
                }
            }
            val end = input.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM
            // Priming and pre-roll decode to nothing.
            if (!output.hasRemaining() && end == 0) continue
            bufferInfo.set(output.position(), output.remaining(), input.timeUs, end)
            outputHeld = true
            return 0
        }
    }

    override fun getOutputFormat(): MediaFormat =
        MediaFormat.createAudioFormat(MimeTypes.AUDIO_RAW, OpusPcmDecoder.SAMPLE_RATE, decoder.channelCount)

    override fun getOutputBuffer(index: Int): ByteBuffer = output

    override fun releaseOutputBuffer(
        index: Int,
        render: Boolean,
    ) {
        outputHeld = false
    }

    override fun releaseOutputBuffer(
        index: Int,
        renderTimeStampNs: Long,
    ) = releaseOutputBuffer(index, false)

    override fun flush() {
        queued.clear()
        free.clear()
        free.addAll(inputs.indices)
        outputHeld = false
        needsReset = true
    }

    override fun release() = decoder.close()

    override fun needsReconfiguration() = false

    override fun getMetrics() = PersistableBundle()

    // Codec priority and similar hints don't apply to a decoder in this process.
    override fun setParameters(params: Bundle) = Unit

    override fun subscribeToVendorParameters(names: List<String>) = Unit

    override fun unsubscribeFromVendorParameters(names: List<String>) = Unit

    override fun queueSecureInputBuffer(
        index: Int,
        offset: Int,
        info: CryptoInfo,
        presentationTimeUs: Long,
        flags: Int,
    ) = throw UnsupportedOperationException()

    override fun setOnFrameRenderedListener(
        listener: MediaCodecAdapter.OnFrameRenderedListener,
        handler: Handler,
    ) = Unit

    override fun setOutputSurface(surface: Surface) = Unit

    override fun detachOutputSurface() = Unit

    override fun setVideoScalingMode(scalingMode: Int) = Unit

    private companion object {
        // Mix buffers a second of PCM and refills it from half empty. One pass can queue enough for that.
        const val INPUT_BUFFERS = 32
    }
}
