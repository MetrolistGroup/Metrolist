package com.metrolist.android.playback

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import de.sciss.jump3r.mp3.BitStream
import de.sciss.jump3r.mp3.GainAnalysis
import de.sciss.jump3r.mp3.GetAudio
import de.sciss.jump3r.mp3.ID3Tag
import de.sciss.jump3r.mp3.Lame
import de.sciss.jump3r.mp3.LameGlobalFlags
import de.sciss.jump3r.mp3.MPEGMode
import de.sciss.jump3r.mp3.Parse
import de.sciss.jump3r.mp3.Presets
import de.sciss.jump3r.mp3.Quantize
import de.sciss.jump3r.mp3.QuantizePVT
import de.sciss.jump3r.mp3.Reservoir
import de.sciss.jump3r.mp3.Takehiro
import de.sciss.jump3r.mp3.VBRTag
import de.sciss.jump3r.mp3.VbrMode
import de.sciss.jump3r.mp3.Version
import de.sciss.jump3r.mpg.Common
import de.sciss.jump3r.mpg.Interface
import de.sciss.jump3r.mpg.MPGLib
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import java.io.BufferedOutputStream
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

internal const val MP3_BITRATE_KBPS = 192
private const val MP3_EXPORTER_TAG = "Mp3Exporter"
private const val MP3_BUFFER_HEADROOM_BYTES = 32
private const val LAME_ENCODE_OVERHEAD_BYTES = 7200L
private const val DECODER_TIMEOUT_US = 10_000L
private const val DEFAULT_SAMPLE_RATE = 44_100
private const val DEFAULT_CHANNEL_COUNT = 2

/**
 * Pure Java/Kotlin LAME MP3 encoder wrapper around jump3r core modules.
 * Avoids jump3r's javax.sound.* helper so it runs on Android and the JVM.
 */
internal class LameMp3Encoder(
    val sampleRate: Int = DEFAULT_SAMPLE_RATE,
    val channelCount: Int = DEFAULT_CHANNEL_COUNT,
    val bitrateKbps: Int = MP3_BITRATE_KBPS,
    val quality: Int = 2,
) {
    private val lame = Lame()
    private val gaud = GetAudio()
    private val ga = GainAnalysis()
    private val bs = BitStream()
    private val p = Presets()
    private val qupvt = QuantizePVT()
    private val qu = Quantize()
    private val vbr = VBRTag()
    private val ver = Version()
    private val id3 = ID3Tag()
    private val rv = Reservoir()
    private val tak = Takehiro()
    private val parse = Parse()
    private val mpg = MPGLib()
    private val intf = Interface()
    private val common = Common()
    private val gfp: LameGlobalFlags
    private var mp3Buffer = ByteArray(65536)
    private var closed = false

    init {
        require(channelCount in 1..2) { "LAME supports mono or stereo, not $channelCount channels" }
        require(sampleRate > 0) { "Invalid sample rate $sampleRate" }
        require(bitrateKbps > 0) { "Invalid MP3 bitrate $bitrateKbps" }

        lame.setModules(ga, bs, p, qupvt, qu, vbr, ver, id3, mpg)
        bs.setModules(ga, mpg, ver, vbr)
        id3.setModules(bs, ver)
        p.setModules(lame)
        qu.setModules(bs, rv, qupvt, tak)
        qupvt.setModules(tak, rv, lame.enc.psy)
        rv.setModules(bs)
        tak.setModules(qupvt)
        vbr.setModules(lame, bs, ver)
        gaud.setModules(parse, mpg)
        parse.setModules(ver, id3, p)
        mpg.setModules(intf, common)
        intf.setModules(vbr, common)

        gfp = lame.lame_init()
        try {
            gfp.num_channels = channelCount
            gfp.in_samplerate = sampleRate
            gfp.out_samplerate = sampleRate
            gfp.brate = bitrateKbps
            gfp.quality = quality
            gfp.VBR = VbrMode.vbr_off
            gfp.mode = if (channelCount == 1) MPEGMode.MONO else MPEGMode.JOINT_STEREO
            gfp.bWriteVbrTag = false
            gfp.findReplayGain = false
            gfp.write_id3tag_automatic = false
            val initResult = lame.lame_init_params(gfp)
            check(initResult >= 0) { "Failed to initialize LAME parameters: $initResult" }
        } catch (error: Exception) {
            lame.lame_close(gfp)
            closed = true
            throw error
        }
    }

    /**
     * Encodes interleaved 16-bit little-endian signed PCM into MP3 frames.
     */
    fun encodePcm(
        pcmBytes: ByteArray,
        offset: Int,
        length: Int,
        output: OutputStream,
    ) {
        check(!closed) { "LAME encoder is closed" }
        require(offset >= 0 && length >= 0 && offset + length <= pcmBytes.size) { "Invalid PCM range" }
        if (length < channelCount * 2) return

        val bytesPerFrame = channelCount * 2
        val samplesPerChannel = length / bytesPerFrame
        val left = IntArray(samplesPerChannel)
        val right = if (channelCount == 2) IntArray(samplesPerChannel) else left

        if (channelCount == 2) {
            for (i in 0 until samplesPerChannel) {
                val byteIdx = offset + i * 4
                left[i] = pcm16leSample(pcmBytes, byteIdx)
                right[i] = pcm16leSample(pcmBytes, byteIdx + 2)
            }
        } else {
            for (i in 0 until samplesPerChannel) {
                left[i] = pcm16leSample(pcmBytes, offset + i * 2)
            }
        }

        // LAME documents a worst-case output of 1.25 * samples + 7200 bytes.
        val requiredSize =
            LAME_ENCODE_OVERHEAD_BYTES + (samplesPerChannel.toLong() * 5L + 3L) / 4L + MP3_BUFFER_HEADROOM_BYTES
        check(requiredSize <= Int.MAX_VALUE.toLong()) { "PCM chunk is too large for LAME" }
        if (mp3Buffer.size < requiredSize.toInt()) {
            mp3Buffer = ByteArray(requiredSize.toInt())
        }

        val bytesWritten =
            lame.lame_encode_buffer_int(
                gfp,
                left,
                right,
                samplesPerChannel,
                mp3Buffer,
                0,
                mp3Buffer.size,
            )
        check(bytesWritten >= 0) { "LAME encoding failed with code $bytesWritten" }
        if (bytesWritten > 0) {
            output.write(mp3Buffer, 0, bytesWritten)
        }
    }

    /**
     * Flushes buffered MP3 frames and releases the LAME instance.
     */
    fun finish(output: OutputStream) {
        if (closed) return
        try {
            val bytesWritten = lame.lame_encode_flush(gfp, mp3Buffer, 0, mp3Buffer.size)
            check(bytesWritten >= 0) { "LAME flush failed with code $bytesWritten" }
            if (bytesWritten > 0) {
                output.write(mp3Buffer, 0, bytesWritten)
            }
        } finally {
            close()
        }
    }

    fun close() {
        if (closed) return
        closed = true
        lame.lame_close(gfp)
    }

    private fun pcm16leSample(
        bytes: ByteArray,
        index: Int,
    ): Int = ((bytes[index + 1].toInt() shl 24) or ((bytes[index].toInt() and 0xFF) shl 16))
}

private data class DecoderOutputFormat(
    val sampleRate: Int,
    val channelCount: Int,
    val pcmEncoding: Int,
)

private fun MediaFormat.toDecoderOutputFormat(): DecoderOutputFormat {
    val sampleRate =
        if (containsKey(MediaFormat.KEY_SAMPLE_RATE)) getInteger(MediaFormat.KEY_SAMPLE_RATE) else DEFAULT_SAMPLE_RATE
    val channelCount =
        if (containsKey(MediaFormat.KEY_CHANNEL_COUNT)) getInteger(MediaFormat.KEY_CHANNEL_COUNT) else DEFAULT_CHANNEL_COUNT
    val pcmEncoding =
        if (containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            getInteger(MediaFormat.KEY_PCM_ENCODING)
        } else {
            AudioFormat.ENCODING_PCM_16BIT
        }
    return DecoderOutputFormat(sampleRate, channelCount, pcmEncoding)
}

/**
 * Decodes a downloaded audio file with MediaCodec and re-encodes it as MP3 with ID3v2 tags and cover art.
 */
internal fun exportAudioToMp3(
    source: File,
    target: File,
    metadata: AudioExportMetadata,
    bitrateKbps: Int = MP3_BITRATE_KBPS,
    isCancelled: () -> Boolean = { false },
): Boolean =
    try {
        exportAudioToMp3OrThrow(source, target, metadata, bitrateKbps, isCancelled)
        true
    } catch (cancelled: CancellationException) {
        target.delete()
        throw cancelled
    } catch (error: Exception) {
        Timber.tag(MP3_EXPORTER_TAG).w(error, "MP3 export failed for %s", source.name)
        target.delete()
        false
    }

private fun exportAudioToMp3OrThrow(
    source: File,
    target: File,
    metadata: AudioExportMetadata,
    bitrateKbps: Int,
    isCancelled: () -> Boolean,
) {
    val extractor = MediaExtractor()
    var decoder: MediaCodec? = null
    try {
        extractor.setDataSource(source.absolutePath)
        val trackIndex =
            (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("No audio track")
        val trackFormat = extractor.getTrackFormat(trackIndex)
        val mimeType = trackFormat.getString(MediaFormat.KEY_MIME) ?: error("Audio track has no MIME type")

        extractor.selectTrack(trackIndex)
        trackFormat.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        val codec = MediaCodec.createDecoderByType(mimeType).also { decoder = it }
        codec.configure(trackFormat, null, null, 0)
        codec.start()

        BufferedOutputStream(target.outputStream()).use { output ->
            val id3Tag = buildId3v2Tag(metadata)
            if (id3Tag.isNotEmpty()) output.write(id3Tag)

            var encoder: LameMp3Encoder? = null
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT

            fun ensureEncoder(format: MediaFormat): LameMp3Encoder {
                val outputFormat = format.toDecoderOutputFormat()
                encoder?.let { existing ->
                    check(
                        existing.sampleRate == outputFormat.sampleRate &&
                            existing.channelCount == outputFormat.channelCount,
                    ) { "Decoder output format changed during MP3 export" }
                    pcmEncoding = outputFormat.pcmEncoding
                    return existing
                }
                pcmEncoding = outputFormat.pcmEncoding
                return LameMp3Encoder(
                    sampleRate = outputFormat.sampleRate,
                    channelCount = outputFormat.channelCount,
                    bitrateKbps = bitrateKbps,
                ).also { encoder = it }
            }

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            try {
                while (!outputDone) {
                    if (isCancelled()) throw CancellationException("MP3 export cancelled")
                    if (!inputDone) {
                        val inputIndex = codec.dequeueInputBuffer(DECODER_TIMEOUT_US)
                        if (inputIndex >= 0) {
                            val inputBuffer = codec.getInputBuffer(inputIndex) ?: error("No decoder input buffer")
                            inputBuffer.clear()
                            val sampleSize = extractor.readSampleData(inputBuffer, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(
                                    inputIndex,
                                    0,
                                    0,
                                    0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                )
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(
                                    inputIndex,
                                    0,
                                    sampleSize,
                                    extractor.sampleTime.coerceAtLeast(0L),
                                    0,
                                )
                                extractor.advance()
                            }
                        }
                    }

                    when (val outputIndex = codec.dequeueOutputBuffer(bufferInfo, DECODER_TIMEOUT_US)) {
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            ensureEncoder(codec.outputFormat)
                        }

                        else -> {
                            if (outputIndex >= 0) {
                                val hasEndOfStream = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                                if (bufferInfo.size > 0) {
                                    val mp3Encoder = ensureEncoder(codec.outputFormat)
                                    val outputBuffer =
                                        codec.getOutputBuffer(outputIndex) ?: error("No decoder output buffer")
                                    outputBuffer.position(bufferInfo.offset)
                                    outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                                    val pcmBytes = toPcm16le(outputBuffer, bufferInfo.size, pcmEncoding)
                                    mp3Encoder.encodePcm(pcmBytes, 0, pcmBytes.size, output)
                                }
                                codec.releaseOutputBuffer(outputIndex, false)
                                if (hasEndOfStream) outputDone = true
                            }
                        }
                    }
                }
                val mp3Encoder = encoder ?: error("Decoder produced no audio")
                mp3Encoder.finish(output)
            } catch (error: Exception) {
                encoder?.close()
                throw error
            }
        }
    } finally {
        decoder?.let { codec ->
            try {
                codec.stop()
            } catch (_: IllegalStateException) {
                // The decoder was never started or already stopped during cleanup.
            }
            codec.release()
        }
        extractor.release()
    }
}

private fun toPcm16le(
    buffer: ByteBuffer,
    size: Int,
    encoding: Int,
): ByteArray =
    when (encoding) {
        AudioFormat.ENCODING_PCM_16BIT -> {
            ByteArray(size).also(buffer::get)
        }

        AudioFormat.ENCODING_PCM_FLOAT -> {
            check(size % Float.SIZE_BYTES == 0) { "Misaligned float PCM buffer" }
            val samples = FloatArray(size / Float.SIZE_BYTES)
            buffer.order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(samples)
            val pcm = ByteArray(samples.size * 2)
            samples.forEachIndexed { index, sample ->
                val value = (sample.coerceIn(-1f, 1f) * Short.MAX_VALUE).roundToInt()
                pcm[index * 2] = (value and 0xFF).toByte()
                pcm[index * 2 + 1] = ((value shr 8) and 0xFF).toByte()
            }
            pcm
        }

        AudioFormat.ENCODING_PCM_8BIT -> {
            val pcm = ByteArray(size * 2)
            repeat(size) { index ->
                val value = ((buffer.get().toInt() and 0xFF) - 128) shl 8
                pcm[index * 2] = (value and 0xFF).toByte()
                pcm[index * 2 + 1] = ((value shr 8) and 0xFF).toByte()
            }
            pcm
        }

        else -> {
            error("Unsupported decoded PCM encoding $encoding")
        }
    }
