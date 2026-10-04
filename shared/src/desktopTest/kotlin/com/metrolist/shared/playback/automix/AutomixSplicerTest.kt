package com.metrolist.shared.playback.automix

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AutomixSplicerTest {
    private fun stereo(
        frames: Int,
        value: Short,
    ): ByteArray {
        val buffer = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        repeat(frames * 2) { buffer.putShort(value) }
        return buffer.array()
    }

    private fun samples(pcm: ByteArray): List<Short> {
        val shorts = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return List(pcm.size / 4) { shorts.get(it * 2) }
    }

    // 1 kHz makes the 10 ms entry blend exactly 10 frames.
    private fun withSplicer(block: (AutomixSplicer) -> Unit) {
        val mix = File.createTempFile("automix-mix", ".pcm")
        try {
            mix.writeBytes(stereo(100, 5000))
            AutomixSplicer(AutomixTransition(1000, 100, 200, mix, 0, 0, 0)).use(block)
        } finally {
            mix.delete()
        }
    }

    @Test
    fun leavesFramesBeforeTheMixUntouched() =
        withSplicer { splicer ->
            val pcm = stereo(50, 1000)
            splicer.apply(frame = 0, pcm = pcm)
            assertTrue(samples(pcm).all { it == 1000.toShort() })
        }

    @Test
    fun blendsIntoTheMixThenPlaysItAndSilencesWhatFollows() =
        withSplicer { splicer ->
            val pcm = stereo(150, 1000)
            splicer.apply(frame = 90, pcm = pcm)
            val result = samples(pcm)
            assertTrue(result.take(10).all { it == 1000.toShort() }, "before the mix")
            assertEquals(1000, result[10].toInt(), "blend starts at the original")
            assertEquals(1400, result[11].toInt() - 0, "blend moves a tenth of the way per frame")
            assertTrue(result.subList(20, 110).all { it == 5000.toShort() }, "inside the mix")
            assertTrue(result.drop(110).all { it == 0.toShort() }, "past the mix")
        }

    @Test
    fun seekingIntoTheMixPlaysItsMatchingOffset() =
        withSplicer { splicer ->
            val mix = File.createTempFile("automix-offset", ".pcm")
            try {
                mix.writeBytes(
                    ByteBuffer
                        .allocate(100 * 4)
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .also { buffer -> repeat(100) { frame -> repeat(2) { buffer.putShort(frame.toShort()) } } }
                        .array(),
                )
                AutomixSplicer(AutomixTransition(1000, 100, 200, mix, 0, 0, 0)).use { ramp ->
                    val pcm = stereo(5, 0)
                    ramp.apply(frame = 150, pcm = pcm)
                    assertEquals(listOf<Short>(50, 51, 52, 53, 54), samples(pcm))
                }
            } finally {
                mix.delete()
            }
        }
}
