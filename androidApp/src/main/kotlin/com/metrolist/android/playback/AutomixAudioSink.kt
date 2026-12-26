package com.metrolist.android.playback

import android.media.AudioFormat
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Timeline
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import com.google.common.primitives.ImmutableIntArray
import timber.log.Timber
import java.nio.ByteBuffer
import kotlin.math.roundToLong

/** Keep the sink on PCM even on routes that offer encoded passthrough without offload. */
internal class AutomixAudioSink(
    sink: AudioSink,
    private val splice: AutomixSpliceAudioProcessor,
) : ForwardingAudioSink(sink) {
    private class Entry(
        val uid: Any,
        val startUs: Long,
        val offsetUs: Long,
        val skipPackets: Boolean,
    ) {
        var firstUs = C.TIME_UNSET
        var format: Format? = null
        var ready = false
    }

    private var entry: Entry? = null

    val awaitingEntry: Boolean get() = entry?.ready == false && splice.mixing

    override fun supportsFormat(format: Format): Boolean =
        (!splice.mixing || format.sampleMimeType == MimeTypes.AUDIO_RAW) && super.supportsFormat(format)

    override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport =
        if (splice.mixing) AudioOffloadSupport.DEFAULT_UNSUPPORTED else super.getFormatOffloadSupport(format)

    // The output offset can still belong to the previous stream while the new decoder emits preroll.
    fun onStreamChanged(
        timeline: Timeline,
        uid: Any,
        startUs: Long,
        offsetUs: Long,
        mime: String?,
    ) {
        entry = null
        if (!splice.mixing || !splice.isArmed || startUs <= offsetUs) return
        val index = timeline.getIndexOfPeriod(uid)
        if (index == C.INDEX_UNSET) return
        val period = timeline.getPeriod(index, Timeline.Period())
        val window = timeline.getWindow(period.windowIndex, Timeline.Window())
        if (window.isLive || window.defaultPositionUs != startUs - offsetUs + period.positionInWindowUs) return
        if (splice.hasPendingEntry(uid, window.mediaItem.localConfiguration?.tag)) {
            entry = Entry(uid, startUs, offsetUs, mime == MimeTypes.AUDIO_OPUS || mime == MimeTypes.AUDIO_AAC)
        }
    }

    fun skipPreroll(timeUs: Long): Boolean {
        val next = entry ?: return false
        if (next.ready || !next.skipPackets || !splice.mixing) return false
        if (next.firstUs == C.TIME_UNSET) next.firstUs = timeUs
        // Retain at least 80 ms of decoder history even with a 120 ms Opus packet across the cut.
        return timeUs < next.startUs - 200_000L
    }

    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
        val format = audioSinkConfig.format
        if (!splice.mixing || format.sampleMimeType != MimeTypes.AUDIO_RAW) return super.configure(audioSinkConfig)

        val next = entry?.takeIf { it.uid == audioSinkConfig.mediaPeriodId?.periodUid }
        next?.format = format
        // A mid-song entry has already passed encoder priming. Keep end padding for natural EOF.
        val pcm = if (next != null) format.buildUpon().setEncoderDelay(0).build() else format
        val mapping = if (format.channelCount == 1) ImmutableIntArray.of(0, 0) else audioSinkConfig.outputChannelMapping
        super.configure(
            AudioSink.AudioSinkConfig
                .Builder(pcm)
                .setOutputChannelMapping(mapping)
                .setOriginalMimeType(audioSinkConfig.originalMimeType)
                .setTimeline(audioSinkConfig.timeline)
                .setMediaPeriodId(audioSinkConfig.mediaPeriodId)
                .build(),
        )
    }

    override fun handleBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int,
    ): Boolean {
        val next = entry
        val format = next?.format
        if (format == null || !splice.mixing) return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        val keptUs = maxOf(presentationTimeUs, next.startUs)
        if (!next.ready) {
            if (!buffer.hasRemaining()) return true
            if (next.firstUs == C.TIME_UNSET) next.firstUs = presentationTimeUs
            if (presentationTimeUs < next.startUs) {
                val rate = format.sampleRate
                val entryFrame = ((next.startUs - next.offsetUs) * rate / 1_000_000.0).roundToLong()
                val packetFrame = ((presentationTimeUs - next.offsetUs) * rate / 1_000_000.0).roundToLong()
                val bytes = (entryFrame - packetFrame) * Util.getPcmFrameSize(format.pcmEncoding, format.channelCount)
                buffer.position(buffer.position() + minOf(bytes, buffer.remaining().toLong()).toInt())
                if (!buffer.hasRemaining()) return true
            }
            next.ready = true
            val positionUs = keptUs - next.offsetUs
            super.setOutputStreamOffsetUs(next.offsetUs)
            super.handleDiscontinuity()
            splice.incomingPcm(positionUs)
            Timber.tag("Automix").d(
                "Incoming PCM ready at %d us, outgoing pending=%b, dropped %.3f ms preroll",
                positionUs,
                hasPendingData(),
                (next.startUs - next.firstUs).coerceAtLeast(0L) / 1000.0,
            )
        }
        // A full output can require retries with the same buffer and its original timestamp.
        return super.handleBuffer(buffer, keptUs, encodedAccessUnitCount)
    }

    override fun flush() {
        entry = null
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
