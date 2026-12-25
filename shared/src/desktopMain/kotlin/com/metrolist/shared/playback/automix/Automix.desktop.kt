package com.metrolist.shared.playback.automix

import com.metrolist.shared.playback.ffmpeg.FFmpegFrameGrabber
import com.metrolist.shared.utils.XdgUtils
import org.bytedeco.ffmpeg.global.avutil.AV_SAMPLE_FMT_FLT
import org.metrolist.beatweave.MixCancelledException
import java.io.File
import java.nio.FloatBuffer

internal actual fun automixPlatform(): AutomixPlatform? {
    // Nobody has tested the transitions on the other desktop systems yet.
    if (!System.getProperty("os.name").lowercase().contains("linux")) return null
    return AutomixPlatform(workDirectory = File(XdgUtils.getXdgCacheHome(), "metrolist/automix"))
}

internal actual fun decodeAutomixTrack(
    source: File,
    sampleRate: Int?,
    stereoOut: File,
    withAnalysisAudio: Boolean,
    window: AutomixWindow,
    isCancelled: () -> Boolean,
): DecodedAutomixTrack {
    val startUs =
        if (window.fromEnd) {
            val durationUs = probeDurationUs(source)
            check(durationUs > 0) { "Unknown duration" }
            (durationUs - (window.seconds * 1_000_000).toLong()).coerceAtLeast(0L)
        } else {
            (window.startSeconds * 1_000_000).toLong()
        }
    val endUs = if (window.fromEnd) Long.MAX_VALUE else saturatingEndUs(startUs, window.seconds)
    val writer = AutomixPcmWriter(stereoOut)
    val rate =
        writer.use {
            decodeFloat(source, sampleRate, channels = 2, startUs, endUs, isCancelled) { samples ->
                val chunk = FloatArray(samples.remaining())
                samples.get(chunk)
                writer.writeStereo(chunk)
            }
        }
    val mono =
        if (withAnalysisAudio) {
            decodeMono(source, startUs, endUs, isCancelled).toAnalysisArray(writer.frames, rate)
        } else {
            null
        }
    return DecodedAutomixTrack(FileStereoPcm(stereoOut, rate), mono, startUs / 1_000_000.0)
}

internal actual fun decodeAutomixMono(
    source: File,
    urgent: Boolean,
    isCancelled: () -> Boolean,
): FloatArray {
    val mono = decodeMono(source, 0L, Long.MAX_VALUE, isCancelled)
    return mono.toAnalysisArray(mono.size.toLong(), AUTOMIX_ANALYSIS_SAMPLE_RATE)
}

private fun decodeMono(
    source: File,
    startUs: Long,
    endUs: Long,
    isCancelled: () -> Boolean,
): MonoPcmBuffer {
    val buffer = MonoPcmBuffer()
    decodeFloat(source, AUTOMIX_ANALYSIS_SAMPLE_RATE, channels = 1, startUs, endUs, isCancelled) { samples ->
        while (samples.hasRemaining()) buffer.add(samples.get())
    }
    return buffer
}

private fun probeDurationUs(source: File): Long {
    val grabber = FFmpegFrameGrabber(source.absolutePath)
    return try {
        grabber.videoStream = -2
        grabber.start()
        grabber.getLengthInTime()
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
    onSamples: (FloatBuffer) -> Unit,
): Int {
    val grabber = FFmpegFrameGrabber(source.absolutePath)
    try {
        grabber.videoStream = -2
        grabber.sampleFormat = AV_SAMPLE_FMT_FLT
        grabber.audioChannels = channels
        if (sampleRate != null) grabber.sampleRate = sampleRate
        grabber.start()
        if (startUs > 0) grabber.setTimestamp(startUs, true)
        while (true) {
            if (isCancelled()) throw MixCancelledException()
            val frame = grabber.grabFrame(true, false, true, false, false) ?: break
            val samples = frame.samples?.firstOrNull() as? FloatBuffer ?: continue
            val rate = grabber.sampleRate
            val allFrames = samples.remaining() / channels
            // Seeking lands on an earlier packet; trim to the exact window.
            val first = ((startUs - frame.timestamp) * rate / 1_000_000).coerceIn(0L, allFrames.toLong()).toInt()
            val last =
                if (endUs ==
                    Long.MAX_VALUE
                ) {
                    allFrames
                } else {
                    ((endUs - frame.timestamp) * rate / 1_000_000).coerceIn(0L, allFrames.toLong()).toInt()
                }
            if (last > first) {
                samples.position(samples.position() + first * channels)
                samples.limit(samples.position() + (last - first) * channels)
                onSamples(samples)
            }
            if (last < allFrames) break
        }
        return grabber.sampleRate
    } finally {
        runCatching { grabber.stop() }
        runCatching { grabber.release() }
    }
}
