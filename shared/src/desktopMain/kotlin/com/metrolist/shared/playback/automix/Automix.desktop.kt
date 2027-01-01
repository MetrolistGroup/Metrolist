package com.metrolist.shared.playback.automix

import com.metrolist.shared.playback.UnsupportedMixSongException
import com.metrolist.shared.playback.ffmpeg.FFmpegFrameGrabber
import org.bytedeco.ffmpeg.global.avutil.AV_SAMPLE_FMT_FLT
import org.metrolist.beatweave.MixCancelledException
import java.io.File
import java.nio.FloatBuffer

// The longest automatic window is 100 seconds. Leave room for preview loops and high-rate output.
private const val MAX_WINDOW_FRAMES = 120L * 192_000

internal actual fun automixPlatform(): AutomixPlatform? = AutomixPlatform()

internal actual fun decodeAutomixTrack(
    source: File,
    sampleRate: Int?,
    window: AutomixWindow,
    isCancelled: () -> Boolean,
): SongPcm {
    val start = window.startSeconds ?: (songSeconds(source) - window.seconds).coerceAtLeast(0.0)
    val startUs = (start * 1_000_000).toLong()
    val endUs = startUs + (window.seconds * 1_000_000).toLong()
    var pcm: SongPcm? = null
    decodeFloat(source, sampleRate, channels = 2, startUs, endUs, isCancelled) { samples, rate ->
        val limit = (window.seconds + 1) * rate
        if (limit !in 1.0..MAX_WINDOW_FRAMES.toDouble()) throw UnsupportedMixSongException()
        val target = pcm ?: SongPcm(rate, start, window.seconds).also { pcm = it }
        if (target.endFrame - target.startFrame + samples.remaining() / 2 > limit) throw UnsupportedMixSongException()
        target.add(ShortArray(samples.remaining()) { s16(samples.get()) })
    }
    return checkNotNull(pcm) { "No decoded audio" }
}

internal actual fun decodeAutomixMono(
    source: File,
    urgent: Boolean,
    isCancelled: () -> Boolean,
): MonoPcm {
    val mono = MonoPcm()
    decodeFloat(source, AUTOMIX_ANALYSIS_SAMPLE_RATE, channels = 1, 0L, MAX_DECODED_SECONDS * 1_000_000L, isCancelled, wholeTrack = true) {
        samples,
        _,
        ->
        while (samples.hasRemaining()) mono.add(s16(samples.get()))
    }
    return mono
}

private fun songSeconds(source: File): Double {
    val grabber = FFmpegFrameGrabber(source.absolutePath)
    return try {
        grabber.videoStream = -2
        grabber.start()
        val length = grabber.getLengthInTime()
        check(length > 0) { "Unknown duration" }
        length / 1_000_000.0
    } finally {
        runCatching { grabber.stop() }
        runCatching { grabber.release() }
    }
}

/** swresample converts to interleaved float at the requested rate and channel count. */
private fun decodeFloat(
    source: File,
    sampleRate: Int?,
    channels: Int,
    startUs: Long,
    endUs: Long,
    isCancelled: () -> Boolean,
    wholeTrack: Boolean = false,
    onSamples: (FloatBuffer, rate: Int) -> Unit,
) {
    val grabber = FFmpegFrameGrabber(source.absolutePath)
    try {
        grabber.videoStream = -2
        grabber.sampleFormat = AV_SAMPLE_FMT_FLT
        grabber.audioChannels = channels
        if (sampleRate != null) grabber.sampleRate = sampleRate
        grabber.start()
        if (wholeTrack && grabber.getLengthInTime() > endUs) throw UnsupportedMixSongException()
        if (startUs > 0) grabber.setTimestamp(startUs, true)
        while (true) {
            if (isCancelled()) throw MixCancelledException()
            val frame = grabber.grabFrame(true, false, true, false, false) ?: break
            val samples = frame.samples?.firstOrNull() as? FloatBuffer ?: continue
            val rate = grabber.sampleRate
            val allFrames = samples.remaining() / channels
            // Seeking lands on an earlier packet; trim to the exact window.
            val first = ((startUs - frame.timestamp) * rate / 1_000_000).coerceIn(0L, allFrames.toLong()).toInt()
            val last = ((endUs - frame.timestamp) * rate / 1_000_000).coerceIn(0L, allFrames.toLong()).toInt()
            // Never publish a partial beat grid as a whole song.
            if (wholeTrack && last < allFrames) throw UnsupportedMixSongException()
            if (last > first) {
                samples.position(samples.position() + first * channels)
                samples.limit(samples.position() + (last - first) * channels)
                onSamples(samples, rate)
            }
            if (last < allFrames) break
        }
    } finally {
        runCatching { grabber.stop() }
        runCatching { grabber.release() }
    }
}
