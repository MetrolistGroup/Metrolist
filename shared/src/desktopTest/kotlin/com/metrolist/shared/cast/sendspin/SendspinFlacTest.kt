package com.metrolist.shared.cast.sendspin

import com.metrolist.shared.playback.ffmpeg.FFmpegFrameGrabber
import org.bytedeco.ffmpeg.global.avutil.AV_SAMPLE_FMT_S16
import java.io.ByteArrayInputStream
import java.nio.ShortBuffer
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals

class SendspinFlacTest {
    @Test
    fun ffmpegDecodesTheEncodedSamplesUnchanged() {
        for (rate in listOf(44_100, 48_000)) {
            for (channels in 1..2) {
                for (bitDepth in listOf(16, 24)) {
                    val encoder = FlacEncoder(SendspinFormat("flac", rate, channels, bitDepth), rate / 50)
                    val chunks = signals(rate / 50 * channels)
                    val stream = chunks.fold(encoder.header) { bytes, chunk -> bytes + encoder.encode(chunk) }
                    val expected = chunks.flatMap(ShortArray::asList).toShortArray()
                    assertContentEquals(expected, decode(stream), "$rate Hz, $channels channels, $bitDepth bits")
                }
            }
        }
    }

    /** Each signal takes another path through the encoder: silence, noise that does not compress, and predictable audio. */
    private fun signals(size: Int): List<ShortArray> {
        val random = Random(1)
        return listOf(
            ShortArray(size),
            ShortArray(size) { random.nextInt(Short.MIN_VALUE.toInt(), Short.MAX_VALUE + 1).toShort() },
            ShortArray(size) { if (it % 2 == 0) Short.MIN_VALUE else Short.MAX_VALUE },
            ShortArray(size) { (sin(it * 2 * PI / 100) * 30_000).toInt().toShort() },
            ShortArray(size) { if (it == size / 2) Short.MIN_VALUE else 3 },
            ShortArray(size) { random.nextInt(-20, 20).toShort() },
        )
    }

    private fun decode(stream: ByteArray): ShortArray {
        val samples = mutableListOf<Short>()
        FFmpegFrameGrabber(ByteArrayInputStream(stream)).use { grabber ->
            grabber.sampleFormat = AV_SAMPLE_FMT_S16
            grabber.start()
            while (true) {
                val buffer = checkNotNull((grabber.grabSamples() ?: break).samples).first() as ShortBuffer
                while (buffer.hasRemaining()) samples += buffer.get()
            }
        }
        return samples.toShortArray()
    }
}
