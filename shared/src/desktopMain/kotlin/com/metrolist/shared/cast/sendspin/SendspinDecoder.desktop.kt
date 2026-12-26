package com.metrolist.shared.cast.sendspin

import com.metrolist.shared.cast.CastMedia
import com.metrolist.shared.playback.ffmpeg.FFmpegFrameGrabber
import com.metrolist.shared.playback.ffmpeg.SeekableMediaInput
import org.bytedeco.ffmpeg.global.avutil.AV_SAMPLE_FMT_S16
import java.io.IOException
import java.io.InputStream
import java.nio.ShortBuffer

internal actual fun platformSendspinDecoder(): SendspinDecoder = FfmpegSendspinDecoder

internal actual val canDecodeSendspinWebm = true

private object FfmpegSendspinDecoder : SendspinDecoder {
    override fun open(
        mediaUrl: String,
        media: CastMedia,
        positionMs: Long,
        sampleRate: Int,
    ): SendspinPcm = FfmpegPcm(SendspinInputStream(SendspinHttpInput(mediaUrl)), positionMs * 1_000, sampleRate)
}

/** swresample converts to interleaved 16-bit stereo at the requested rate. */
private class FfmpegPcm(
    private val input: SendspinInputStream,
    private val startUs: Long,
    sampleRate: Int,
) : SendspinPcm {
    private val grabber = FFmpegFrameGrabber(input)
    private var pending: ShortBuffer = ShortBuffer.allocate(0)

    init {
        try {
            grabber.videoStream = -2
            grabber.sampleFormat = AV_SAMPLE_FMT_S16
            grabber.audioChannels = 2
            grabber.sampleRate = sampleRate
            grabber.start()
            if (startUs > 0) grabber.setTimestamp(startUs, true)
        } catch (error: Exception) {
            close()
            throw error
        }
    }

    override fun read(
        target: ShortArray,
        offset: Int,
        count: Int,
    ): Int {
        while (!pending.hasRemaining()) {
            val frame = grabber.grabFrame(true, false, true, false, false)
            if (frame == null) {
                input.failure?.let { throw it }
                return -1
            }
            val samples = frame.samples?.firstOrNull() as? ShortBuffer ?: continue
            // Seeking lands on an earlier packet.
            val early = ((startUs - frame.timestamp) * grabber.sampleRate / 1_000_000).coerceIn(0, samples.remaining() / 2L).toInt()
            samples.position(samples.position() + early * 2)
            pending = samples
        }
        val length = minOf(count, pending.remaining())
        pending.get(target, offset, length)
        return length
    }

    override fun abort() = input.close()

    override fun close() {
        input.close()
        val _ = runCatching { grabber.stop() }
        val _ = runCatching { grabber.release() }
    }
}

private class SendspinInputStream(
    private val source: SendspinHttpInput,
) : InputStream(),
    SeekableMediaInput {
    override var mediaPosition = 0L
        private set

    /** FFmpeg reports a failed read as the end of the file. */
    @Volatile
    var failure: IOException? = null
        private set

    override val mediaSize: Long?
        get() {
            if (source.size < 0) {
                val probe = ByteArray(1)
                val _ = readAtMediaPosition(mediaPosition, probe, 0, 1)
            }
            return source.size.takeIf { it >= 0 }
        }

    override fun read(): Int {
        val byte = ByteArray(1)
        return if (read(byte, 0, 1) < 0) -1 else byte[0].toInt() and 0xFF
    }

    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int = readAtMediaPosition(mediaPosition, buffer, offset, length).also { if (it > 0) mediaPosition += it }

    override fun readAtMediaPosition(
        position: Long,
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int =
        try {
            source.read(position, buffer, offset, length)
        } catch (error: Exception) {
            throw IOException("Media input failed", error).also { failure = it }
        }

    override fun seekToMediaPosition(position: Long): Long {
        mediaPosition = position
        return position
    }

    override fun updatePlaybackPosition(positionMs: Long) = Unit

    override fun close() = source.abort()
}
