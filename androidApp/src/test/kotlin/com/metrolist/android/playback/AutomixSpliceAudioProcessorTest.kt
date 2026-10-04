package com.metrolist.android.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.audio.AudioSink
import com.metrolist.shared.playback.automix.AutomixTransition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AutomixSpliceAudioProcessorTest {
    private fun pcm(
        frames: Int,
        value: Short,
    ): ByteBuffer =
        ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
            repeat(frames * 2) { putShort(value) }
            flip()
        }

    private fun left(output: ByteBuffer): List<Short> {
        val shorts = output.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return List(output.remaining() / 4) { shorts.get(it * 2) }
    }

    private fun configured(): AutomixSpliceAudioProcessor =
        AutomixSpliceAudioProcessor().apply {
            configure(AudioProcessor.AudioFormat(1_000, 2, C.ENCODING_PCM_16BIT))
            flush(AudioProcessor.StreamMetadata.DEFAULT)
        }

    @Test fun sinkSubtractsTheRendererStreamOffsetFromBufferTimestamps() {
        val processor = configured()
        val delegate =
            Proxy.newProxyInstance(javaClass.classLoader, arrayOf(AudioSink::class.java)) { _, method, _ ->
                when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    java.lang.Integer.TYPE -> 0
                    java.lang.Long.TYPE -> 0L
                    else -> null
                }
            } as AudioSink
        val sink = AutomixTimestampAudioSink(delegate, processor)
        sink.setOutputStreamOffsetUs(1_000_000_000_000L)
        sink.handleBuffer(pcm(1, 0), 1_000_000_095_000L, 1)
        assertEquals(95_000L, processor.bufferStartUs)
    }

    @Test fun passesAudioThroughUntilArmed() {
        val processor = configured()
        processor.queueInput(pcm(10, 1000))
        assertTrue(left(processor.output).all { it == 1000.toShort() })
    }

    @Test fun placesTheMixByTheBufferTimestampSoSeeksStayAligned() {
        val mix = File.createTempFile("automix-mix", ".pcm")
        try {
            mix.writeBytes(
                ByteArray(100 * 4).also {
                    ByteBuffer
                        .wrap(it)
                        .order(ByteOrder.LITTLE_ENDIAN)
                        .asShortBuffer()
                        .put(ShortArray(200) { 5000 })
                },
            )
            val processor = configured()
            processor.arm(AutomixTransition(1_000, 100, 200, mix, 0, 0, 0))
            // A seek to 95 ms: the sink reports the first buffered frame as media frame 95. The stream
            // offset ExoPlayer adds to renderer timestamps must not leak into the frame.
            processor.bufferStartUs = 95_000
            processor.queueInput(pcm(30, 1000))
            val result = left(processor.output)
            assertTrue(result.take(5).all { it == 1000.toShort() })
            assertEquals(1000, result[5].toInt())
            assertEquals(5000, result[20].toInt())
            processor.disarm()
            processor.bufferStartUs = 150_000
            processor.queueInput(pcm(5, 1000))
            assertTrue(left(processor.output).all { it == 1000.toShort() })
        } finally {
            mix.delete()
        }
    }
}
