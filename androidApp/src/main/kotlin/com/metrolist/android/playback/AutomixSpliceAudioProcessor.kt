package com.metrolist.android.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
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
@OptIn(UnstableApi::class)
internal class AutomixSpliceAudioProcessor : BaseAudioProcessor() {
    private class Armed(
        val splicer: AutomixSplicer,
        val videoId: String,
    )

    @Volatile private var armed: Armed? = null

    /** Media position of the next buffer's first sample, set by [AutomixTimestampAudioSink]. */
    @Volatile var bufferStartUs = 0L

    @Volatile private var configuredFormat: AudioProcessor.AudioFormat? = null

    /** The song whose PCM is flowing, which leads the player's current item on a gapless change. */
    @Volatile private var streamVideoId: String? = null

    val isArmed: Boolean get() = armed != null

    /** Whether this player's format is the mix's. */
    fun accepts(transition: AutomixTransition): Boolean =
        configuredFormat?.let { it.channelCount == 2 && it.sampleRate == transition.sampleRate } == true

    /** Splices [transition] into [videoId]'s PCM; false when this player's format differs from the mix. */
    fun arm(
        transition: AutomixTransition,
        videoId: String,
    ): Boolean {
        if (!accepts(transition)) return false
        val splicer =
            AutomixSplicer(transition) { original, mix ->
                Timber.tag("MusicService").d("Automix splice entry level: played %.1f dB, mix %.1f dB", original, mix)
            }
        val previous = armed
        armed = Armed(splicer, videoId)
        previous?.splicer?.close()
        return true
    }

    fun disarm() {
        val previous = armed
        armed = null
        previous?.splicer?.close()
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            configuredFormat = null
            return AudioProcessor.AudioFormat.NOT_SET
        }
        configuredFormat = inputAudioFormat
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        streamVideoId = streamMetadata.playbackResource()?.videoId
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val output = replaceOutputBuffer(size)
        val active =
            armed?.takeIf {
                it.videoId == streamVideoId && inputAudioFormat.channelCount == 2 &&
                    inputAudioFormat.sampleRate == it.splicer.transition.sampleRate
            }
        if (active == null) {
            output.put(inputBuffer)
        } else {
            val pcm = ByteArray(size)
            inputBuffer.get(pcm)
            active.splicer.apply(bufferStartUs * inputAudioFormat.sampleRate / C.MICROS_PER_SECOND, pcm)
            output.put(pcm)
        }
        output.flip()
    }
}

/** Hands the media position of every buffer to the splice, which the processor chain cannot see. */
@OptIn(UnstableApi::class)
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
