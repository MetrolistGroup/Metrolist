package com.metrolist.shared.cast.sendspin

import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.media3.decoder.opus.OpusPcmDecoder
import com.metrolist.shared.playback.automix.PcmResampler
import com.metrolist.shared.playback.remote.ReceiverMedia
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import kotlin.math.roundToLong

internal actual fun platformSendspinDecoder(): SendspinDecoder = ExtractorSendspinDecoder

internal actual val canDecodeSendspinWebm = true

private object ExtractorSendspinDecoder : SendspinDecoder {
    override fun open(
        input: SendspinHttpInput,
        media: ReceiverMedia,
        positionMs: Long,
        sampleRate: Int,
    ): SendspinPcm = ExtractorPcm(input, positionMs * 1_000, sampleRate)
}

private class ExtractorPcm(
    private val input: SendspinHttpInput,
    private val startUs: Long,
    private val sampleRate: Int,
) : SendspinPcm {
    private val extractor = MediaExtractor()
    private val decoded = ArrayDeque<ShortArray>()
    private var consumed = 0
    private var resampler: PcmResampler? = null
    private var decoder: PacketDecoder? = null
    private var isDone = false

    // Android 7 drops what the data source throws and reports the end of the track instead.
    @Volatile
    private var inputFailure: IOException? = null

    init {
        try {
            extractor.setDataSource(
                object : MediaDataSource() {
                    override fun readAt(
                        position: Long,
                        buffer: ByteArray,
                        offset: Int,
                        size: Int,
                    ): Int =
                        try {
                            input.read(position, buffer, offset, size)
                        } catch (error: Exception) {
                            throw IOException("Media input failed", error).also { inputFailure = it }
                        }

                    override fun getSize(): Long {
                        if (input.size < 0) readAt(0, ByteArray(1), 0, 1)
                        return input.size
                    }

                    override fun close() = input.abort()
                },
            )
            val track =
                (0 until extractor.trackCount).first {
                    extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                }
            extractor.selectTrack(track)
            // The first packets after a seek only prime the decoder.
            if (startUs > SEEK_PRE_ROLL_US) extractor.seekTo(startUs - SEEK_PRE_ROLL_US, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val format = extractor.getTrackFormat(track)
            val header =
                (0..2).mapNotNull { format.getByteBuffer("csd-$it") }.map { data ->
                    ByteArray(data.remaining()).also { data.duplicate().get(it) }
                }
            decoder =
                if (format.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_OPUS && OpusPcmDecoder.supports(header)) {
                    OpusPacketDecoder(extractor, format, OpusPcmDecoder(header, false), ::store)
                } else {
                    CodecPacketDecoder(extractor, format, ::store)
                }
        } catch (error: Exception) {
            close()
            throw error
        }
    }

    private fun store(
        pcm: ShortBuffer,
        channels: Int,
        rate: Int,
        timeUs: Long,
    ) {
        val frames = pcm.remaining() / channels
        val early = ((startUs - timeUs) * rate / 1_000_000).coerceIn(0L, frames.toLong()).toInt()
        if (early == frames) return
        pcm.position(pcm.position() + early * channels)
        val samples = ShortArray((frames - early) * channels).also(pcm::get)
        val stereo =
            if (channels == 2) {
                samples
            } else {
                ShortArray(samples.size / channels * 2) { samples[(it / 2) * channels + if (channels > 1) it % 2 else 0] }
            }
        if (rate == sampleRate) {
            decoded.addLast(stereo)
        } else {
            (resampler ?: PcmResampler(rate, sampleRate, decoded::addLast).also { resampler = it }).queue(stereo)
        }
    }

    override fun read(
        target: ShortArray,
        offset: Int,
        count: Int,
    ): Int {
        while (decoded.isEmpty()) {
            if (isDone) return -1
            if (!checkNotNull(decoder).decodeNext()) {
                inputFailure?.let { throw it }
                isDone = true
                resampler?.end()
            }
        }
        val block = decoded.first()
        val length = minOf(count, block.size - consumed)
        block.copyInto(target, offset, consumed, consumed + length)
        consumed += length
        if (consumed == block.size) {
            decoded.removeFirst()
            consumed = 0
        }
        return length
    }

    override fun close() {
        input.abort()
        val _ = runCatching { decoder?.close() }
        extractor.release()
    }

    private companion object {
        const val SEEK_PRE_ROLL_US = 150_000L
    }
}

private typealias PcmListener = (pcm: ShortBuffer, channels: Int, rate: Int, timeUs: Long) -> Unit

private interface PacketDecoder {
    /** Returns false once everything has been decoded. */
    fun decodeNext(): Boolean

    fun close()
}

/** Decodes on this thread, without the platform codec's process switches. */
private class OpusPacketDecoder(
    private val extractor: MediaExtractor,
    format: MediaFormat,
    private val decoder: OpusPcmDecoder,
    private val onPcm: PcmListener,
) : PacketDecoder {
    private val longestPacket =
        if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
    private val input = ByteBuffer.allocateDirect(maxOf(MIN_INPUT_BYTES, longestPacket))
    private val output =
        ByteBuffer.allocateDirect(OpusPcmDecoder.MAX_PACKET_FRAMES * decoder.channelCount * 2).order(ByteOrder.nativeOrder())
    private var position = -1L

    override fun decodeNext(): Boolean {
        val size = extractor.readSampleData(input, 0)
        if (size < 0) return false
        val time = extractor.sampleTime
        extractor.advance()
        if (size == 0) return true
        decoder.decode(input, size, output)
        val frameSize = decoder.channelCount * 2
        val frames = output.limit() / frameSize
        if (frames == 0) return true
        // WebM rounds its times to 1 ms, so count frames from the nearest packet boundary instead.
        if (position < 0) position = (time * OpusPcmDecoder.SAMPLE_RATE / 1_000_000.0 / frames).roundToLong() * frames
        val first = position - decoder.preSkipFrames + output.position() / frameSize
        position += frames
        if (output.hasRemaining()) {
            onPcm(
                output.asShortBuffer(),
                decoder.channelCount,
                OpusPcmDecoder.SAMPLE_RATE,
                first * 1_000_000 / OpusPcmDecoder.SAMPLE_RATE,
            )
        }
        return true
    }

    override fun close() = decoder.close()

    private companion object {
        const val MIN_INPUT_BYTES = 16 * 1024
    }
}

private class CodecPacketDecoder(
    private val extractor: MediaExtractor,
    format: MediaFormat,
    private val onPcm: PcmListener,
) : PacketDecoder {
    private val codec = MediaCodec.createDecoderByType(checkNotNull(format.getString(MediaFormat.KEY_MIME)))
    private val info = MediaCodec.BufferInfo()
    private var isInputDone = false
    private var channels = 0
    private var rate = 0
    private var idle = 0

    init {
        try {
            codec.configure(format, null, null, 0)
            codec.start()
        } catch (error: Exception) {
            codec.release()
            throw error
        }
    }

    override fun decodeNext(): Boolean {
        if (!isInputDone) {
            val index = codec.dequeueInputBuffer(0)
            if (index >= 0) {
                val size = extractor.readSampleData(checkNotNull(codec.getInputBuffer(index)), 0)
                if (size < 0) {
                    codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    isInputDone = true
                } else {
                    codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                    extractor.advance()
                }
            }
        }
        val index = codec.dequeueOutputBuffer(info, OUTPUT_TIMEOUT_US)
        if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            rate = codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        }
        if (index < 0) {
            check(++idle < MAX_IDLE_POLLS) { "Decoder stalled" }
            return true
        }
        idle = 0
        if (info.size > 0) {
            val output = checkNotNull(codec.getOutputBuffer(index)).order(ByteOrder.LITTLE_ENDIAN)
            output.position(info.offset)
            output.limit(info.offset + info.size)
            onPcm(output.asShortBuffer(), channels, rate, info.presentationTimeUs)
        }
        codec.releaseOutputBuffer(index, false)
        return info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM == 0
    }

    override fun close() = codec.release()

    private companion object {
        const val OUTPUT_TIMEOUT_US = 10_000L
        const val MAX_IDLE_POLLS = 1_000
    }
}
