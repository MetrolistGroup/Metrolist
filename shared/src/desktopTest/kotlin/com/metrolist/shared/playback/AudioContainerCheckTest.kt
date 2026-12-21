package com.metrolist.shared.playback

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Rejecting intact files would stop songs from being cached at all, and accepting corrupt ones stores unplayable songs. */
class AudioContainerCheckTest {
    private val mp4 =
        box("ftyp", ByteArray(8)) + box("moov", ByteArray(40)) + box("moof", ByteArray(16)) + box("mdat", ByteArray(64) { 7 })

    private val cluster = element("1F43B675", element("E7", byteArrayOf(0)) + element("A3", ByteArray(90) { 9 }))
    private val webm =
        element("1A45DFA3", ByteArray(4)) +
            element("18538067", element("1549A966", ByteArray(6)) + element("1654AE6B", ByteArray(20)) + cluster + cluster)

    @Test
    fun acceptsWholeFiles() {
        assertTrue(isIntact(mp4))
        assertTrue(isIntact(webm))
        assertTrue(isIntact("ID3".encodeToByteArray() + ByteArray(64)))
    }

    @Test
    fun rejectsTruncatedAndMixedFiles() {
        for (file in listOf(mp4, webm)) {
            assertFalse(isIntact(file.copyOf(file.size - 5)))
            assertFalse(isIntact(file.copyOf(file.size - 100) + ByteArray(100) { (it * 37 + 5).toByte() }))
        }
    }

    private fun isIntact(bytes: ByteArray): Boolean {
        val file = File.createTempFile("container", ".tmp")
        return try {
            file.writeBytes(bytes)
            hasIntactAudioContainer(file)
        } finally {
            file.delete()
        }
    }

    private fun box(
        type: String,
        body: ByteArray,
    ) = byteArrayOf(0, 0, 0, (body.size + 8).toByte()) + type.encodeToByteArray() + body

    private fun element(
        id: String,
        body: ByteArray,
    ) = id.chunked(2).map { it.toInt(16).toByte() }.toByteArray() +
        byteArrayOf((0x40 or (body.size shr 8)).toByte(), body.size.toByte()) + body
}
