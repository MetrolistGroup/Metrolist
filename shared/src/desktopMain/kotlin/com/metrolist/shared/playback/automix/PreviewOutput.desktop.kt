package com.metrolist.shared.playback.automix

import com.metrolist.shared.playback.ffmpeg.LinuxAudioOutput
import com.metrolist.shared.settings.Settings
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.sound.sampled.AudioFormat

internal actual fun openPreviewOutput(sampleRate: Int): PreviewOutput {
    val format = AudioFormat(sampleRate.toFloat(), 16, 2, true, false)
    // A tenth of a second: small enough that edits are heard at once.
    val sink = LinuxAudioOutput.open(format, sampleRate * 4 / 10, Settings.shared.audioOutputDevice.ifEmpty { null })
    sink.start()
    return object : PreviewOutput {
        private var bytes = ByteArray(0)

        override val playedFrames: Long
            get() {
                check(sink.isOpen) { "Preview output closed" }
                return sink.longFramePosition
            }

        override fun write(
            samples: ShortArray,
            frames: Int,
            isStopped: () -> Boolean,
        ) {
            if (bytes.size < frames * 4) bytes = ByteArray(frames * 4)
            ByteBuffer
                .wrap(bytes)
                .order(ByteOrder.LITTLE_ENDIAN)
                .asShortBuffer()
                .put(samples, 0, frames * 2)
            var offset = 0
            while (offset < frames * 4 && !isStopped()) {
                check(sink.isOpen) { "Preview output closed" }
                val written = sink.write(bytes, offset, frames * 4 - offset)
                check(written >= 0) { "Preview output failed" }
                offset += written
                // PipeWire takes only what fits instead of waiting.
                if (written == 0) Thread.sleep(5)
            }
        }

        override fun close() {
            sink.stop()
            sink.flush()
            sink.close()
        }
    }
}

// Desktop has no audio focus.
internal actual fun requestPreviewFocus(onLost: () -> Unit): (() -> Unit)? = {}
