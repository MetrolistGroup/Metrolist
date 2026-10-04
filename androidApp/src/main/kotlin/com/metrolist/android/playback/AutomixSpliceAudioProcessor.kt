package com.metrolist.android.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import com.metrolist.shared.playback.automix.AutomixSplicer
import com.metrolist.shared.playback.automix.AutomixTransition
import timber.log.Timber
import java.nio.ByteBuffer

/**
 * Splices an Automix transition into the outgoing track. The audio sink reports each buffer's media
 * position through [bufferStartUs], which stays exact across seeks and resumes, so nothing has to be
 * counted. With nothing armed it passes audio through.
 */
internal class AutomixSpliceAudioProcessor : BaseAudioProcessor() {
    @Volatile private var splicer: AutomixSplicer? = null

    /** Media position of the next buffer's first sample, set by [AutomixTimestampAudioSink]. */
    @Volatile var bufferStartUs = 0L

    /** The format this player feeds the splice; a transition must be rendered to match it. */
    @Volatile var configuredFormat: AudioProcessor.AudioFormat? = null
        private set

    fun arm(transition: AutomixTransition) {
        val previous = splicer
        splicer =
            AutomixSplicer(transition) { original, mix ->
                Timber.tag("MusicService").d("Automix splice entry level: played %.1f dB, mix %.1f dB", original, mix)
            }
        previous?.close()
    }

    fun disarm() {
        val previous = splicer
        splicer = null
        previous?.close()
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) return AudioProcessor.AudioFormat.NOT_SET
        configuredFormat = inputAudioFormat
        return inputAudioFormat
    }

    // Sink reconfiguration can reset the pipeline; the armed transition stays until disarm().
    override fun onReset() {
        configuredFormat = null
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val pcm = ByteArray(inputBuffer.remaining())
        inputBuffer.get(pcm)
        val splicer = splicer
        if (splicer != null && inputAudioFormat.channelCount == 2 && inputAudioFormat.sampleRate == splicer.transition.sampleRate) {
            splicer.apply(bufferStartUs * inputAudioFormat.sampleRate / C.MICROS_PER_SECOND, pcm)
        }
        replaceOutputBuffer(pcm.size).apply {
            put(pcm)
            flip()
        }
    }
}

/** Hands the media position of every buffer to the splice, which the processor chain cannot see. */
internal class AutomixTimestampAudioSink(
    sink: AudioSink,
    private val splice: AutomixSpliceAudioProcessor,
) : ForwardingAudioSink(sink) {
    private var streamOffsetUs = 0L

    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
        streamOffsetUs = outputStreamOffsetUs
        super.setOutputStreamOffsetUs(outputStreamOffsetUs)
    }

    override fun handleBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int,
    ): Boolean {
        // Renderer timestamps carry a constant offset on top of the media position.
        splice.bufferStartUs = presentationTimeUs - streamOffsetUs
        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }
}
