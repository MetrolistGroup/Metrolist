package com.metrolist.android.playback

import android.media.AudioFormat
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import com.google.common.primitives.ImmutableIntArray
import timber.log.Timber
import java.nio.ByteBuffer

/** Keep the sink on PCM even on routes that offer encoded passthrough without offload. */
internal class AutomixAudioSink(
    sink: AudioSink,
    private val splice: AutomixSpliceAudioProcessor,
) : ForwardingAudioSink(sink) {
    private var streamOffsetUs = 0L
    private var entryUs = 0L

    override fun supportsFormat(format: Format): Boolean =
        (!splice.mixing || format.sampleMimeType == MimeTypes.AUDIO_RAW) && super.supportsFormat(format)

    override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport =
        if (splice.mixing) AudioOffloadSupport.DEFAULT_UNSUPPORTED else super.getFormatOffloadSupport(format)

    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
        streamOffsetUs = outputStreamOffsetUs
        super.setOutputStreamOffsetUs(outputStreamOffsetUs)
    }

    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
        entryUs = 0L
        val format = audioSinkConfig.format
        if (!splice.mixing || format.sampleMimeType != MimeTypes.AUDIO_RAW) return super.configure(audioSinkConfig)

        val timeline = audioSinkConfig.timeline
        val uid = audioSinkConfig.mediaPeriodId?.periodUid
        if (uid != null && !timeline.isEmpty) {
            val period = timeline.getPeriodByUid(uid, Timeline.Period())
            val window = timeline.getWindow(period.windowIndex, Timeline.Window())
            if (!window.isLive && window.defaultPositionUs > 0 && splice.hasPendingEntry(uid, window.mediaItem.localConfiguration?.tag)) {
                entryUs = window.defaultPositionUs - period.positionInWindowUs
            }
        }
        // A mid-song entry has already passed encoder priming. Keep end padding for natural EOF.
        val pcm = if (entryUs > 0) format.buildUpon().setEncoderDelay(0).build() else format
        val mapping = if (format.channelCount == 1) ImmutableIntArray.of(0, 0) else audioSinkConfig.outputChannelMapping
        super.configure(
            AudioSink.AudioSinkConfig
                .Builder(pcm)
                .setOutputChannelMapping(mapping)
                .setOriginalMimeType(audioSinkConfig.originalMimeType)
                .setTimeline(timeline)
                .setMediaPeriodId(audioSinkConfig.mediaPeriodId)
                .build(),
        )
    }

    override fun handleBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int,
    ): Boolean {
        if (entryUs > 0) {
            // WebM can seek to a much earlier cluster. Decode it, but never advance the sink clock with it.
            val positionUs = presentationTimeUs - streamOffsetUs
            if (positionUs < entryUs) {
                buffer.position(buffer.limit())
                return true
            }
            splice.incomingPcm(positionUs)
            Timber.tag("Automix").d("Incoming PCM ready at %d us, outgoing pending=%b", positionUs, hasPendingData())
            entryUs = 0L
        }
        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }

    override fun flush() {
        entryUs = 0L
        splice.onSinkFlush()
        super.flush()
    }
}

/** Reserve a second of real PCM for decoder replacement, including on plain gapless preloads. */
internal class AutomixOutputProvider(
    provider: AudioOutputProvider,
    private val splice: AutomixSpliceAudioProcessor,
) : ForwardingAudioOutputProvider(provider) {
    override fun getOutputConfig(formatConfig: AudioOutputProvider.FormatConfig): AudioOutputProvider.OutputConfig {
        val config = super.getOutputConfig(formatConfig)
        if (!splice.mixing || config.encoding != C.ENCODING_PCM_16BIT || formatConfig.format.channelCount != 2) return config
        return config
            .buildUpon()
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .setBufferSize(maxOf(config.bufferSize, config.sampleRate * 4))
            .build()
    }
}
