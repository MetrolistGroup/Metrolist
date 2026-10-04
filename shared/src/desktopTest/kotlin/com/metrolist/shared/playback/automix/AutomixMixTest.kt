package com.metrolist.shared.playback.automix

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AutomixMixTest {
    private fun render(
        outgoing: Float,
        incoming: Float,
        incomingGain: Float = 1f,
    ): List<Short> {
        val file = File.createTempFile("automix-render", ".pcm")
        try {
            writeMix(
                readOutgoing = { _, count -> FloatArray(count * 2) { outgoing } },
                readIncoming = { _, count -> FloatArray(count * 2) { incoming } },
                sampleRate = 100,
                startFrame = 0,
                endFrame = 100,
                fadeStartSeconds = 0.0,
                fadeEndSeconds = 1.0,
                incomingGain = incomingGain,
                output = file,
                isCancelled = { false },
            )
            val shorts = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            return List(100) { shorts.get(it * 2) }
        } finally {
            file.delete()
        }
    }

    @Test
    fun startsAsTheOutgoingTrackAndEndsAsTheIncomingOne() {
        val mix = render(outgoing = 0.5f, incoming = 0.25f, incomingGain = 2f)
        assertEquals((0.5f * Short.MAX_VALUE).toInt(), mix.first().toInt())
        assertTrue(abs(mix.last() - (0.5f * Short.MAX_VALUE).toInt()) < 400, "incoming level reaches its gain-matched value")
    }

    @Test
    fun limitsTheBlendBelowFullScaleWithoutTouchingQuietAudio() {
        val loud = render(outgoing = 1f, incoming = 1f)
        assertTrue(loud.all { abs(it.toInt()) <= (0.99f * Short.MAX_VALUE).toInt() })
        val quiet = render(outgoing = 0.2f, incoming = 0.2f)
        assertTrue(quiet.all { abs(it.toInt()) <= (0.2f * Short.MAX_VALUE * 1.45f).toInt() })
    }

    @Test
    fun levelMatchScalesTheIncomingSongToTheOutgoingLoudness() {
        val match = levelMatch({ _, count -> FloatArray(count * 2) { 0.2f } }, { _, count -> FloatArray(count * 2) { 0.4f } }, 0, 1000)
        assertEquals(0.5f, match, 1e-4f)
        assertEquals(1f, levelMatch({ _, count -> FloatArray(count * 2) }, { _, count -> FloatArray(count * 2) { 0.4f } }, 0, 1000))
    }
}
