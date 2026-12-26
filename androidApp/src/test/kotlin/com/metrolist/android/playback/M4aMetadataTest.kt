package com.metrolist.android.playback

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.sin

class M4aMetadataTest {
    @Test
    fun tagsPreserveMediaOffsetsAndMoviePayloadForFrontAndTrailingMovieBoxes() {
        val file = Files.createTempFile("m4a-tags", ".m4a").toFile()
        val metadata = AudioExportMetadata("夜の歌 🎵", "Björk", "Álbum")
        val moviePayload =
            box(
                "trak",
                box(
                    "stco",
                    ByteBuffer
                        .allocate(12)
                        .putInt(0)
                        .putInt(1)
                        .putInt(512)
                        .array(),
                ),
            )
        val media = box("mdat", ByteArray(128) { it.toByte() })
        try {
            for (front in listOf(false, true)) {
                for (extended in listOf(false, true)) {
                    val movie = box("moov", moviePayload, extended)
                    val original = if (front) movie + media else media + movie
                    file.writeBytes(original)
                    tagMuxedM4a(file, metadata)
                    val result = file.readBytes()
                    val mediaOffset = if (front) movie.size else 0
                    assertArrayEquals(media, result.copyOfRange(mediaOffset, mediaOffset + media.size))
                    val top = boxes(result)
                    assertEquals(1, top.count { it.first == "moov" })
                    val tagged = top.single { it.first == "moov" }.second
                    assertArrayEquals(moviePayload, tagged.copyOfRange(0, moviePayload.size))
                    assertEquals(mapOf("©nam" to metadata.title, "©ART" to metadata.artist, "©alb" to metadata.album), tags(tagged))
                    if (front || extended) assertEquals(1, top.count { it.first == "free" })
                }
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun trailingZeroSizeBoxesStayBoundedWhenMetadataIsAppended() {
        val file = Files.createTempFile("m4a-tags", ".m4a").toFile()
        try {
            for (movieLast in listOf(false, true)) {
                val movie = box("moov", box("trak", byteArrayOf()))
                val media = box("mdat", byteArrayOf(1, 2, 3, 4))
                val last = (if (movieLast) movie else media).copyOf().apply { fill(0, 0, 4) }
                file.writeBytes((if (movieLast) media else movie) + last)
                tagMuxedM4a(file, AudioExportMetadata("Title", "Artist", " "))
                val top = boxes(file.readBytes())
                assertArrayEquals(byteArrayOf(1, 2, 3, 4), top.single { it.first == "mdat" }.second)
                assertEquals(mapOf("©nam" to "Title", "©ART" to "Artist"), tags(top.single { it.first == "moov" }.second))
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun malformedAndFragmentedFilesCannotBeReportedAsTagged() {
        val file = Files.createTempFile("m4a-invalid", ".m4a").toFile()
        val movie = box("moov", byteArrayOf())
        try {
            val invalid =
                listOf(
                    byteArrayOf(),
                    movie.copyOf(7),
                    movie.copyOf().apply { this[3] = 7 },
                    movie.copyOf().apply { this[3] = 32 },
                    box("moov", byteArrayOf(), extended = true).copyOf(12),
                    movie + movie,
                    box("mdat", byteArrayOf(1)),
                    movie + box("moof", byteArrayOf()),
                )
            for (bytes in invalid) {
                file.writeBytes(bytes)
                assertThrows(IllegalStateException::class.java) {
                    tagMuxedM4a(file, AudioExportMetadata("Title", "Artist", null))
                }
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun adtsHeaderEncodesMpeg4FieldsAndRejectsOutOfRangeValues() {
        assertArrayEquals(
            byteArrayOf(0xFF.toByte(), 0xF1.toByte(), 0x50, 0x80.toByte(), 0x0D, 0x7F, 0xFC.toByte()),
            buildAdtsHeader(packetSize = 100, profile = 2, freqIdx = 4, chanCfg = 2),
        )

        val maxHeader = buildAdtsHeader(packetSize = 0x1FFF - 7, profile = 2, freqIdx = 12, chanCfg = 7)
        val totalSize =
            ((maxHeader[3].toInt() and 0x03) shl 11) or
                ((maxHeader[4].toInt() and 0xFF) shl 3) or
                ((maxHeader[5].toInt() and 0xE0) shr 5)
        assertEquals(0x1FFF, totalSize)
        assertEquals(2, ((maxHeader[2].toInt() shr 6) and 0x03) + 1)
        assertEquals(12, (maxHeader[2].toInt() shr 2) and 0x0F)
        assertEquals(7, ((maxHeader[2].toInt() and 1) shl 2) or ((maxHeader[3].toInt() shr 6) and 0x03))

        assertThrows(IllegalArgumentException::class.java) { buildAdtsHeader(packetSize = 0) }
        assertThrows(IllegalArgumentException::class.java) { buildAdtsHeader(packetSize = 0x1FFF - 6) }
        assertThrows(IllegalArgumentException::class.java) { buildAdtsHeader(packetSize = 100, profile = 4) }
        assertThrows(IllegalArgumentException::class.java) { buildAdtsHeader(packetSize = 100, freqIdx = 13) }
        assertThrows(IllegalArgumentException::class.java) { buildAdtsHeader(packetSize = 100, chanCfg = 8) }
    }

    @Test
    fun audioSpecificConfigParserExtractsCoreAdtsParameters() {
        // AAC-LC, 44.1 kHz (index 4), stereo (2)
        assertEquals(AacAudioConfig(2, 4, 2), parseAacAudioSpecificConfig(byteArrayOf(0x12, 0x10)))
        // HE-AAC (SBR, AOT 5), core 22.05 kHz (index 7), stereo (2)
        assertEquals(AacAudioConfig(5, 7, 2), parseAacAudioSpecificConfig(byteArrayOf(0x2B, 0x92.toByte(), 0x08, 0x00)))
        // Truncated, escape frequency (index 15), and PCE channel config (0)
        assertNull(parseAacAudioSpecificConfig(byteArrayOf(0x12)))
        assertNull(parseAacAudioSpecificConfig(byteArrayOf(0x17, 0x90.toByte())))
        assertNull(parseAacAudioSpecificConfig(byteArrayOf(0x12, 0x00)))
    }

    @Test
    fun id3TagCarriesUtf16TextFramesAndCoverArt() {
        val artwork = AudioExportArtwork(byteArrayOf(1, 2, 3, 4), 10, 20)
        val metadata = AudioExportMetadata("夜の歌 🎵", "Björk", "Álbum", artwork)
        val tag = buildId3v2Tag(metadata)
        assertArrayEquals("ID3".toByteArray(Charsets.ISO_8859_1), tag.copyOfRange(0, 3))
        assertEquals(3, tag[3].toInt())
        assertEquals(0, tag[4].toInt())
        assertEquals(0, tag[5].toInt())
        val declaredSize = (6..9).fold(0) { size, index -> (size shl 7) or (tag[index].toInt() and 0x7F) }
        assertEquals(tag.size - 10, declaredSize)

        val frames = mutableMapOf<String, ByteArray>()
        var offset = 10
        while (offset < tag.size) {
            assertEquals(0, tag[offset + 8].toInt())
            assertEquals(0, tag[offset + 9].toInt())
            val id = tag.copyOfRange(offset, offset + 4).toString(Charsets.ISO_8859_1)
            val size = ByteBuffer.wrap(tag, offset + 4, 4).order(ByteOrder.BIG_ENDIAN).int
            assertTrue(size > 0)
            frames[id] = tag.copyOfRange(offset + 10, offset + 10 + size)
            offset += 10 + size
        }
        assertEquals(tag.size, offset)
        assertEquals(setOf("TIT2", "TPE1", "TALB", "APIC"), frames.keys)

        val textFrames =
            mapOf(
                "TIT2" to metadata.title,
                "TPE1" to metadata.artist,
                "TALB" to metadata.album!!,
            )
        for ((id, expected) in textFrames) {
            val payload = frames.getValue(id)
            assertEquals(1, payload[0].toInt())
            assertEquals(0xFF, payload[1].toInt() and 0xFF)
            assertEquals(0xFE, payload[2].toInt() and 0xFF)
            assertEquals(expected, payload.copyOfRange(3, payload.size).toString(Charsets.UTF_16LE))
        }

        val apic = frames.getValue("APIC")
        assertEquals(0, apic[0].toInt())
        assertArrayEquals("image/png".toByteArray(Charsets.ISO_8859_1), apic.copyOfRange(1, 10))
        assertEquals(0, apic[10].toInt())
        assertEquals(3, apic[11].toInt())
        assertEquals(0, apic[12].toInt())
        assertArrayEquals(artwork.png, apic.copyOfRange(13, apic.size))
    }

    @Test
    fun pureJvmLameEncoderWrites192KbpsMp3Frames() {
        val output = ByteArrayOutputStream()
        val encoder = LameMp3Encoder(sampleRate = 44_100, channelCount = 2, bitrateKbps = MP3_BITRATE_KBPS)
        val sampleCount = 22_050
        val pcm = ByteArray(sampleCount * 4)
        for (i in 0 until sampleCount) {
            val sample = (sin(2.0 * PI * 440.0 * i / 44_100.0) * Short.MAX_VALUE * 0.5).toInt().toShort()
            pcm[i * 4] = (sample.toInt() and 0xFF).toByte()
            pcm[i * 4 + 1] = ((sample.toInt() shr 8) and 0xFF).toByte()
            pcm[i * 4 + 2] = pcm[i * 4]
            pcm[i * 4 + 3] = pcm[i * 4 + 1]
        }
        try {
            encoder.encodePcm(pcm, 0, pcm.size, output)
            encoder.finish(output)
        } finally {
            encoder.close()
        }

        val bytes = output.toByteArray()
        assertTrue(bytes.size > 1_000)
        assertEquals(0xFF, bytes[0].toInt() and 0xFF)
        assertEquals(0xFB, bytes[1].toInt() and 0xFF)
        assertEquals(0xB0, bytes[2].toInt() and 0xF0)
    }

    private fun tags(movie: ByteArray): Map<String, String> {
        val udta = boxes(movie).single { it.first == "udta" }.second
        val meta = boxes(udta).single { it.first == "meta" }.second
        assertEquals(0, ByteBuffer.wrap(meta).int)
        val children = boxes(meta.copyOfRange(4, meta.size))
        val handler = children.single { it.first == "hdlr" }.second
        assertEquals("mdir", handler.copyOfRange(8, 12).toString(Charsets.ISO_8859_1))
        return boxes(children.single { it.first == "ilst" }.second).associate { (type, payload) ->
            val data = boxes(payload).single()
            assertEquals("data", data.first)
            val buffer = ByteBuffer.wrap(data.second)
            assertEquals(1, buffer.int)
            assertEquals(0, buffer.int)
            type to ByteArray(buffer.remaining()).also(buffer::get).decodeToString()
        }
    }

    private fun boxes(bytes: ByteArray): List<Pair<String, ByteArray>> =
        buildList {
            val buffer = ByteBuffer.wrap(bytes)
            while (buffer.hasRemaining()) {
                val size = buffer.int
                val type = ByteArray(4).also(buffer::get).toString(Charsets.ISO_8859_1)
                val payloadSize = if (size == 1) buffer.long.toInt() - 16 else size - 8
                add(type to ByteArray(payloadSize).also(buffer::get))
            }
        }

    private fun box(
        type: String,
        payload: ByteArray,
        extended: Boolean = false,
    ): ByteArray {
        val size = payload.size + if (extended) 16 else 8
        return ByteBuffer
            .allocate(size)
            .apply {
                putInt(if (extended) 1 else size)
                put(type.toByteArray(Charsets.ISO_8859_1))
                if (extended) putLong(size.toLong())
                put(payload)
            }.array()
    }
}
