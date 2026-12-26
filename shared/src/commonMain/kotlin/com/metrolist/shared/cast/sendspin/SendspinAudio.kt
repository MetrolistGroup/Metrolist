package com.metrolist.shared.cast.sendspin

import com.metrolist.shared.cast.CastMedia
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64

internal const val SENDSPIN_CHUNK_MS = 20

/** Decoded audio as interleaved 16-bit stereo. [read] and [close] are never called at the same time. */
internal interface SendspinPcm {
    /** Fills [target] from [offset] with up to [count] samples. Blocks, and returns -1 after the last sample. */
    fun read(
        target: ShortArray,
        offset: Int,
        count: Int,
    ): Int

    /** Makes a blocked [read] fail. May be called from any thread. */
    fun abort()

    fun close()
}

internal interface SendspinDecoder {
    /** Opens the audio at [mediaUrl], which this device serves, at [positionMs] and resamples it to [sampleRate]. Blocks. */
    fun open(
        mediaUrl: String,
        media: CastMedia,
        positionMs: Long,
        sampleRate: Int,
    ): SendspinPcm

    /** Also makes a blocked [open] fail where that can take long. */
    fun close() = Unit
}

internal expect fun platformSendspinDecoder(): SendspinDecoder

/** Whether [platformSendspinDecoder] reads YouTube's Opus streams. */
internal expect val canDecodeSendspinWebm: Boolean

internal data class SendspinFormat(
    val codec: String,
    val sampleRate: Int,
    val channels: Int,
    val bitDepth: Int,
) {
    val isProducible: Boolean
        get() = codec in setOf("flac", "pcm") && sampleRate in setOf(44_100, 48_000) && channels in 1..2 && bitDepth in setOf(16, 24)

    fun toJson(codecHeader: ByteArray?): JsonObject =
        buildJsonObject {
            put("codec", codec)
            put("sample_rate", sampleRate)
            put("channels", channels)
            put("bit_depth", bitDepth)
            codecHeader?.let { put("codec_header", Base64.encode(it)) }
        }

    companion object {
        fun parse(value: JsonObject): SendspinFormat? {
            val codec = value.string("codec")
            if (codec !in setOf("flac", "pcm")) return null
            return SendspinFormat(codec, value.int("sample_rate"), value.int("channels"), value.int("bit_depth"))
        }
    }
}

/** Splits the decoder's samples into chunks and encodes them. */
internal class SendspinEncoder(
    val format: SendspinFormat,
) {
    val framesPerChunk = format.sampleRate * SENDSPIN_CHUNK_MS / 1_000
    private val flac = if (format.codec == "flac") FlacEncoder(format, framesPerChunk) else null
    val codecHeader: ByteArray? = flac?.header

    /** The largest chunk [encode] returns. */
    val maxChunkBytes = framesPerChunk * format.channels * format.bitDepth / 8 + if (flac == null) 0 else FlacEncoder.MAX_OVERHEAD

    /** Encodes [framesPerChunk] stereo frames. */
    fun encode(stereo: ShortArray): ByteArray {
        val samples =
            if (format.channels == 2) stereo else ShortArray(framesPerChunk) { ((stereo[2 * it] + stereo[2 * it + 1]) / 2).toShort() }
        flac?.let { return it.encode(samples) }
        val padding = format.bitDepth / 8 - 2
        val bytes = ByteArray(samples.size * (2 + padding))
        var index = 0
        for (sample in samples) {
            index += padding
            bytes[index++] = sample.toByte()
            bytes[index++] = (sample.toInt() shr 8).toByte()
        }
        return bytes
    }
}

/** Fills [chunk], padding the end of the track with silence. Null when nothing is left. */
internal fun SendspinPcm.readChunk(samples: Int): ShortArray? {
    val chunk = ShortArray(samples)
    var filled = 0
    while (filled < samples) {
        val count = read(chunk, filled, samples - filled)
        if (count < 0) break
        filled += count
    }
    return chunk.takeIf { filled > 0 }
}
