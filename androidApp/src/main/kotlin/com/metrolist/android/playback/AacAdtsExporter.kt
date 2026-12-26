package com.metrolist.android.playback

import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer

/**
 * Exports an AAC track as a standalone ADTS stream for players that do not read MP4 containers.
 * The stream carries ID3v2 metadata and cover art ahead of the first ADTS frame.
 */
internal fun exportAacAdts(
    source: File,
    target: File,
    metadata: AudioExportMetadata,
    isCancelled: () -> Boolean = { false },
): Boolean =
    try {
        exportAacAdtsOrThrow(source, target, metadata, isCancelled)
        true
    } catch (cancelled: CancellationException) {
        target.delete()
        throw cancelled
    } catch (error: Exception) {
        Timber.tag(AAC_ADTS_EXPORTER_TAG).w(error, "AAC ADTS export failed for %s", source.name)
        target.delete()
        false
    }

private fun exportAacAdtsOrThrow(
    source: File,
    target: File,
    metadata: AudioExportMetadata,
    isCancelled: () -> Boolean,
) {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(source.absolutePath)
        val track =
            (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_AAC
            } ?: error("No AAC track")
        val format = extractor.getTrackFormat(track)
        extractor.selectTrack(track)

        val csdConfig =
            if (format.containsKey("csd-0")) {
                format.getByteBuffer("csd-0")?.duplicate()?.let { csd ->
                    val bytes = ByteArray(csd.remaining())
                    csd.get(bytes)
                    parseAacAudioSpecificConfig(bytes)
                }
            } else {
                null
            }
        val sampleRate =
            if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                44_100
            }
        val freqIdx =
            csdConfig?.freqIdx
                ?: ADTS_SAMPLE_RATES.indexOf(sampleRate).also {
                    check(it >= 0) { "Unsupported AAC sample rate $sampleRate" }
                }
        val channelCount =
            csdConfig?.chanCfg
                ?: if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else {
                    2
                }
        val aacProfile =
            csdConfig?.audioObjectType
                ?: if (format.containsKey(MediaFormat.KEY_AAC_PROFILE)) {
                    format.getInteger(MediaFormat.KEY_AAC_PROFILE)
                } else {
                    MediaCodecInfo.CodecProfileLevel.AACObjectLC
                }
        val profile =
            adtsProfile(aacProfile)
                ?: error("Unsupported AAC profile $aacProfile for ADTS")

        val buffer = ByteBuffer.allocateDirect(1024 * 1024)
        var samples = 0

        BufferedOutputStream(target.outputStream()).use { output ->
            val id3Tag = buildId3v2Tag(metadata)
            if (id3Tag.isNotEmpty()) output.write(id3Tag)

            while (true) {
                if (isCancelled()) throw CancellationException("AAC export cancelled")
                buffer.clear()
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                check(sampleSize > 0 && sampleSize <= buffer.capacity()) { "Invalid AAC sample size" }
                check(extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED == 0) { "Encrypted AAC sample" }

                val adtsHeader = buildAdtsHeader(sampleSize, profile, freqIdx, channelCount)
                output.write(adtsHeader)
                val sampleBytes = ByteArray(sampleSize)
                buffer.position(0)
                buffer.get(sampleBytes)
                output.write(sampleBytes)

                samples++
                if (!extractor.advance()) break
            }
        }
        check(samples > 0) { "No AAC samples to export" }
        check(target.length() > 0L)
    } finally {
        extractor.release()
    }
}

internal data class AacAudioConfig(
    val audioObjectType: Int,
    val freqIdx: Int,
    val chanCfg: Int,
)

/**
 * Reads the core AAC-LC parameters from an ISO/IEC 14496-3 AudioSpecificConfig (`csd-0`).
 * For HE-AAC (SBR/PS), the first frequency index is the core rate required by ADTS headers.
 */
internal fun parseAacAudioSpecificConfig(csd0: ByteArray): AacAudioConfig? {
    var bitOffset = 0

    fun readBits(count: Int): Int? {
        if (bitOffset + count > csd0.size * 8) return null
        var value = 0
        repeat(count) {
            val byte = csd0[bitOffset / 8].toInt() and 0xFF
            val bit = (byte shr (7 - (bitOffset % 8))) and 1
            value = (value shl 1) or bit
            bitOffset++
        }
        return value
    }

    val baseObjectType = readBits(5) ?: return null
    val audioObjectType =
        if (baseObjectType == 31) {
            32 + (readBits(6) ?: return null)
        } else {
            baseObjectType
        }
    val freqIdx = readBits(4) ?: return null
    if (freqIdx !in ADTS_SAMPLE_RATES.indices) return null
    val chanCfg = readBits(4) ?: return null
    if (chanCfg !in 1..7) return null
    return AacAudioConfig(audioObjectType, freqIdx, chanCfg)
}

private fun adtsProfile(aacObjectType: Int): Int? =
    when (aacObjectType) {
        MediaCodecInfo.CodecProfileLevel.AACObjectMain -> 1

        MediaCodecInfo.CodecProfileLevel.AACObjectLC -> 2

        MediaCodecInfo.CodecProfileLevel.AACObjectSSR -> 3

        // ADTS has no dedicated object type for HE-AAC; the payload carries an AAC-LC core.
        MediaCodecInfo.CodecProfileLevel.AACObjectHE,
        MediaCodecInfo.CodecProfileLevel.AACObjectHE_PS,
        -> 2

        else -> null
    }

/**
 * Builds a 7-byte MPEG-4 AAC ADTS header without CRC.
 */
internal fun buildAdtsHeader(
    packetSize: Int,
    profile: Int = MediaCodecInfo.CodecProfileLevel.AACObjectLC,
    freqIdx: Int = 4,
    chanCfg: Int = 2,
): ByteArray {
    val totalSize = packetSize + ADTS_HEADER_SIZE
    require(packetSize > 0) { "ADTS payload must not be empty" }
    require(profile in 1..3) { "Unsupported ADTS profile $profile" }
    require(freqIdx in ADTS_SAMPLE_RATES.indices) { "Invalid ADTS frequency index $freqIdx" }
    require(chanCfg in 1..7) { "Invalid ADTS channel configuration $chanCfg" }
    require(totalSize <= ADTS_MAX_FRAME_SIZE) { "AAC frame is too large for ADTS: $packetSize bytes" }

    val header = ByteArray(ADTS_HEADER_SIZE)
    // 12-bit syncword 0xFFF, MPEG-4 (ID=0), layer 00, protection_absent=1 (no CRC).
    header[0] = 0xFF.toByte()
    header[1] = 0xF1.toByte()
    // profile (2), sampling_frequency_index (4), private (1), channel_configuration high bit (1).
    header[2] = (((profile - 1) shl 6) or (freqIdx shl 2) or ((chanCfg shr 2) and 1)).toByte()
    // channel_configuration low bits (2), original/home/copyright bits (4), frame_length high bits (2).
    header[3] = (((chanCfg and 3) shl 6) or ((totalSize shr 11) and 3)).toByte()
    // frame_length middle bits (8).
    header[4] = ((totalSize shr 3) and 0xFF).toByte()
    // frame_length low bits (3), buffer_fullness high bits (5) set to all ones.
    header[5] = (((totalSize and 7) shl 5) or 0x1F).toByte()
    // buffer_fullness low bits (6) set to all ones, raw_data_blocks (2) = 0.
    header[6] = 0xFC.toByte()
    return header
}

/**
 * Builds an ID3v2.3 tag with UTF-16 text frames when needed and an embedded PNG cover.
 */
internal fun buildId3v2Tag(metadata: AudioExportMetadata): ByteArray {
    fun frame(
        id: String,
        content: ByteArray,
    ): ByteArray =
        ByteArrayOutputStream()
            .apply {
                DataOutputStream(this).use { data ->
                    data.write(id.toByteArray(Charsets.ISO_8859_1))
                    data.writeInt(content.size)
                    data.writeShort(0)
                    data.write(content)
                }
            }.toByteArray()

    fun textFrame(
        id: String,
        text: String,
    ): ByteArray {
        val isAscii = text.all { it.code < 128 }
        val payload =
            if (isAscii) {
                byteArrayOf(0) + text.toByteArray(Charsets.ISO_8859_1)
            } else {
                byteArrayOf(1, 0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)
            }
        return frame(id, payload)
    }

    val frames = ByteArrayOutputStream()
    if (metadata.title.isNotBlank()) frames.write(textFrame("TIT2", metadata.title))
    if (metadata.artist.isNotBlank()) frames.write(textFrame("TPE1", metadata.artist))
    metadata.album?.takeIf(String::isNotBlank)?.let { frames.write(textFrame("TALB", it)) }
    metadata.artwork?.let { artwork ->
        val apic =
            ByteArrayOutputStream()
                .apply {
                    write(0) // ISO-8859-1 for the MIME type and description
                    write("image/png".toByteArray(Charsets.ISO_8859_1))
                    write(0)
                    write(3) // Cover (front)
                    write(0) // Empty description
                    write(artwork.png)
                }.toByteArray()
        frames.write(frame("APIC", apic))
    }

    val body = frames.toByteArray()
    if (body.isEmpty()) return ByteArray(0)
    check(body.size <= ID3_MAX_TAG_SIZE) { "ID3 tag is too large" }

    val header = ByteArray(ID3_HEADER_SIZE)
    header[0] = 'I'.code.toByte()
    header[1] = 'D'.code.toByte()
    header[2] = '3'.code.toByte()
    header[3] = 3 // ID3v2.3
    header[4] = 0
    header[5] = 0
    var size = body.size
    header[9] = (size and 0x7F).toByte()
    size = size shr 7
    header[8] = (size and 0x7F).toByte()
    size = size shr 7
    header[7] = (size and 0x7F).toByte()
    size = size shr 7
    header[6] = (size and 0x7F).toByte()
    return header + body
}

private const val AAC_ADTS_EXPORTER_TAG = "AacAdtsExporter"
private const val ADTS_HEADER_SIZE = 7
private const val ADTS_MAX_FRAME_SIZE = 0x1FFF
private const val ID3_HEADER_SIZE = 10
private const val ID3_MAX_TAG_SIZE = 0x0FFFFFFF
private val ADTS_SAMPLE_RATES =
    intArrayOf(
        96_000,
        88_200,
        64_000,
        48_000,
        44_100,
        32_000,
        24_000,
        22_050,
        16_000,
        12_000,
        11_025,
        8_000,
        7_350,
    )
