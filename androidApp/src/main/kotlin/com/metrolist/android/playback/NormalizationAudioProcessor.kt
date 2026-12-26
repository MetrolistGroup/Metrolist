package com.metrolist.android.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.metrolist.shared.playback.normalizationBoostPcm16
import com.metrolist.shared.youtube.playback.PlaybackResource
import java.nio.ByteBuffer

@OptIn(UnstableApi::class)
internal class NormalizationAudioProcessor(
    private val gain: (PlaybackResource?) -> Float,
) : BaseAudioProcessor() {
    var resource: PlaybackResource? = null
        @Synchronized set(value) {
            if (field === value) return
            field = value
            refreshGain()
        }

    @Volatile
    var normalizationGain: Float = 1f
        private set

    private var streamResource: PlaybackResource? = null

    @Volatile private var streamGain = 1f
    private var pendingInput = AudioProcessor.EMPTY_BUFFER
    private var pendingOutput = AudioProcessor.EMPTY_BUFFER
    private val passthrough = PassthroughView()

    @Synchronized
    fun refreshGain() {
        normalizationGain = gain(resource)
        streamGain = if (streamResource == null || streamResource === resource) normalizationGain else gain(streamResource)
    }

    @Synchronized
    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        pendingInput = AudioProcessor.EMPTY_BUFFER
        pendingOutput = AudioProcessor.EMPTY_BUFFER
        // The next item's PCM can reach the sink before the playlist transition reaches the app.
        val nextStreamResource = streamMetadata.playbackResource()
        if (streamResource !== nextStreamResource) {
            streamResource = nextStreamResource
            refreshGain()
        }
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        // Bypass non-PCM16 output instead of failing sink configuration.
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) return AudioProcessor.AudioFormat.NOT_SET
        return inputAudioFormat
    }

    var applyAtSplice = false

    val spliceGain get() = if (applyAtSplice) streamGain else 1f

    fun normalizeMix(pcm: ByteBuffer) {
        val gain = spliceGain
        if (gain == 1f) return
        for (offset in pcm.position() until pcm.limit() step 2) {
            pcm.putShort(offset, normalize(pcm.getShort(offset), gain))
        }
    }

    private fun normalize(
        sample: Short,
        gain: Float,
    ) = if (gain < 1f) (sample * gain).toInt().toShort() else normalizationBoostPcm16(sample, gain)

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (pendingOutput.hasRemaining()) return
        if (pendingInput !== AudioProcessor.EMPTY_BUFFER) {
            pendingInput.position(pendingInput.limit())
            pendingInput = AudioProcessor.EMPTY_BUFFER
            pendingOutput = AudioProcessor.EMPTY_BUFFER
        }
        // An empty replaceOutputBuffer() can return the shared EMPTY_BUFFER that is also our input.
        if (!inputBuffer.hasRemaining()) return
        val gain = if (applyAtSplice) 1f else streamGain
        if (gain == 1f) {
            pendingInput = inputBuffer
            pendingOutput = passthrough.of(inputBuffer)
            return
        }
        val output = replaceOutputBuffer(inputBuffer.remaining())
        while (inputBuffer.hasRemaining()) {
            output.putShort(normalize(inputBuffer.short, gain))
        }
        output.flip()
    }

    override fun getOutput(): ByteBuffer {
        if (pendingInput !== AudioProcessor.EMPTY_BUFFER) {
            super.getOutput()
            return pendingOutput
        }
        return super.getOutput()
    }

    override fun isEnded(): Boolean = super.isEnded() && !pendingOutput.hasRemaining()

    override fun onQueueEndOfStream() {
        if (!pendingOutput.hasRemaining() && pendingInput !== AudioProcessor.EMPTY_BUFFER) {
            pendingInput.position(pendingInput.limit())
            pendingInput = AudioProcessor.EMPTY_BUFFER
            pendingOutput = AudioProcessor.EMPTY_BUFFER
        }
    }

    override fun onReset() {
        applyAtSplice = false
        pendingInput = AudioProcessor.EMPTY_BUFFER
        pendingOutput = AudioProcessor.EMPTY_BUFFER
        passthrough.reset()
    }
}

/** The resource of the item whose PCM this stream carries. */
@OptIn(UnstableApi::class)
internal fun AudioProcessor.StreamMetadata.playbackResource(): PlaybackResource? {
    val uid = periodUid?.takeUnless { timeline.isEmpty } ?: return null
    val windowIndex = timeline.getPeriodByUid(uid, Timeline.Period()).windowIndex
    return timeline
        .getWindow(windowIndex, Timeline.Window())
        .mediaItem.localConfiguration
        ?.tag as? PlaybackResource
}
