package com.metrolist.android.playback

import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.metrolist.shared.playback.automix.AutomixSplicer
import com.metrolist.shared.playback.automix.AutomixTransition
import com.metrolist.shared.youtube.playback.PlaybackResource
import timber.log.Timber
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToLong

/** The stream clock resets on a seek. Between flushes count frames, not rounded packet timestamps. */
@OptIn(UnstableApi::class)
internal class AutomixSpliceAudioProcessor(
    private val normalization: NormalizationAudioProcessor,
) : BaseAudioProcessor() {
    var mixing by mutableStateOf(false)

    private class Armed(
        val splicer: AutomixSplicer,
        val outgoingPeriod: Any,
        val next: PlaybackResource,
    ) {
        var writtenUntil = 0L
        var firstPositionUs = C.TIME_UNSET
        val reported = AtomicBoolean()

        fun skipped(reason: String) {
            if (reported.compareAndSet(false, true)) {
                Timber.tag("Automix").d("Handed over to %s PCM join skipped: %s", next.videoId, reason)
            }
        }
    }

    @Volatile private var armed: Armed? = null

    @Volatile private var configuredFormat: AudioProcessor.AudioFormat? = null
    private var periodUid: Any? = null

    @Volatile private var frame = 0L
    private var incomingStream: Armed? = null
    private var join: AutomixJoin? = null

    // Keep the AudioTrack even when the next song has a different sample rate.
    val resampler = SonicAudioProcessor()
    private var outputRate = SonicAudioProcessor.SAMPLE_RATE_NO_CHANGE

    val isArmed: Boolean get() = armed != null

    private fun pendingEntry(uid: Any?): Armed? =
        armed?.takeIf { uid != null && uid != it.outgoingPeriod && it.writtenUntil > 0L && !it.reported.get() }

    fun hasPendingEntry(
        uid: Any,
        tag: Any?,
    ): Boolean = tag != null && tag === pendingEntry(uid)?.next

    fun onSinkFlush() {
        // A seek discards queued audio. A gapless period change only flushes the processors.
        armed?.writtenUntil = 0L
    }

    fun incomingPcm(positionUs: Long) {
        // TrimmingAudioProcessor subtracts end padding from StreamMetadata even at a mid-track entry.
        armed?.firstPositionUs = positionUs
    }

    val spliceSampleRate: Int?
        get() = configuredFormat?.takeIf { mixing && it.channelCount == 2 && it.sampleRate > 0 }?.sampleRate

    fun accepts(transition: AutomixTransition): Boolean = spliceSampleRate == transition.sampleRate && frame < transition.startFrame

    fun arm(
        transition: AutomixTransition,
        outgoingPeriod: Any,
        next: PlaybackResource,
    ): Boolean {
        if (!accepts(transition)) return false
        val splicer =
            AutomixSplicer.open(transition) { original, mix ->
                Timber.tag("MusicService").d("Automix splice entry level: played %.1f dB, mix %.1f dB", original, mix)
            } ?: return false
        // Playback may have passed the start while the mix was opened.
        if (!accepts(transition)) {
            splicer.close()
            return false
        }
        disarm()
        armed = Armed(splicer, outgoingPeriod, next)
        return true
    }

    fun disarm(reason: String = "preload cancelled") {
        val previous = armed ?: return
        armed = null
        previous.skipped(reason)
        previous.splicer.close()
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            configuredFormat = null
            return AudioProcessor.AudioFormat.NOT_SET
        }
        if (!mixing) {
            outputRate = SonicAudioProcessor.SAMPLE_RATE_NO_CHANGE
        } else if (outputRate == SonicAudioProcessor.SAMPLE_RATE_NO_CHANGE) {
            outputRate = inputAudioFormat.sampleRate
        }
        resampler.setOutputSampleRateHz(outputRate)
        configuredFormat = inputAudioFormat
        return inputAudioFormat
    }

    override fun onReset() {
        configuredFormat = null
        outputRate = SonicAudioProcessor.SAMPLE_RATE_NO_CHANGE
        incomingStream = null
        join = null
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        // Sonic can buffer frames across the splice. Apply the gain to the exact packet before resampling.
        normalization.applyAtSplice = mixing
        periodUid = streamMetadata.periodUid
        val rate = inputAudioFormat.sampleRate
        frame = (streamMetadata.positionOffsetUs * rate / 1_000_000.0).roundToLong()
        join = null
        // The sink can flush twice before the first buffer, or flush the old period during reset.
        incomingStream =
            pendingEntry(periodUid)?.also {
                if (streamMetadata.playbackResource() !== it.next) it.skipped("unexpected stream tag")
            }
    }

    private fun startIncoming(
        active: Armed,
        input: ByteBuffer,
    ) {
        val rate = inputAudioFormat.sampleRate
        val transition = active.splicer.transition
        val shortfall = transition.endFrame - active.writtenUntil
        if (inputAudioFormat.channelCount != 2) return active.skipped("channels=${inputAudioFormat.channelCount}")
        if (shortfall !in 0L..transition.sampleRate / 10L) return active.skipped("outgoing shortfall=$shortfall frames")
        if (active.firstPositionUs != C.TIME_UNSET) {
            frame = (active.firstPositionUs * rate / 1_000_000.0).roundToLong()
        }
        val resume = (transition.nextStartMs * rate / 1000.0).roundToLong()
        if (abs(frame - resume) > rate / 20) return active.skipped("seek or skip, offset=${frame - resume} frames")
        if (!active.reported.compareAndSet(false, true)) return
        val actual = if (rate == transition.sampleRate) transition.alignPacket(input, frame - resume) else frame - resume
        frame = resume + actual
        val joiner = AutomixJoin(transition, rate, shortfall, frame)
        val gap = frame - joiner.expected
        active.writtenUntil = 0
        join = joiner
        Timber.tag("Automix").d("Handed over to %s PCM gap=%d frames correction=%d frames rate=%d", active.next.videoId, gap, -gap, rate)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val active = armed
        if (active != null && incomingStream === active && !active.reported.get()) startIncoming(active, inputBuffer)
        incomingStream = null
        val start = frame
        frame += size / inputAudioFormat.bytesPerFrame
        val incoming = join
        if (incoming != null) {
            val output = replaceOutputBuffer(size + incoming.prefixFrames(start) * 4)
            incoming.write(start, inputBuffer, output)
            output.flip()
            normalization.normalizeMix(output)
            if (incoming.done) join = null
        } else if (active != null && periodUid == active.outgoingPeriod && inputAudioFormat.channelCount == 2 &&
            inputAudioFormat.sampleRate == active.splicer.transition.sampleRate && frame > active.splicer.transition.startFrame
        ) {
            // A seek back can discard a join already queued ahead of the playback head.
            if (active.reported.get()) {
                active.firstPositionUs = C.TIME_UNSET
                active.reported.set(false)
            }
            val pcm = ByteArray(size)
            inputBuffer.get(pcm)
            val written = active.splicer.apply(start, pcm, normalization.spliceGain)
            if (written > 0) active.writtenUntil = start + written
            replaceOutputBuffer(size).put(pcm, 0, written * 4).flip()
        } else {
            val output = replaceOutputBuffer(size)
            output.put(inputBuffer).flip()
            normalization.normalizeMix(output)
        }
    }
}

/** Media3 clips compressed packets. Trim duplicate frames or supply the missing prefix from the render's source. */
internal class AutomixJoin(
    private val transition: AutomixTransition,
    private val rate: Int,
    shortfall: Long,
    firstFrame: Long,
) {
    private val resume = (transition.nextStartMs * rate / 1000.0).roundToLong()
    val expected = resume - (shortfall * rate.toDouble() / transition.sampleRate).roundToLong()
    private var cursor = expected
    private val fadeStart = maxOf(expected, firstFrame)
    private val fade = rate / 100
    val done get() = cursor >= fadeStart + fade

    fun prefixFrames(start: Long) = (start - cursor).coerceAtLeast(0L).toInt()

    fun write(
        start: Long,
        input: ByteBuffer,
        output: ByteBuffer,
    ) {
        val skip = (cursor - start).coerceIn(0L, input.remaining() / 4L).toInt()
        input.position(input.position() + skip * 4)
        while (cursor < start || (!done && input.hasRemaining())) {
            val source = ((cursor - resume) * transition.sampleRate.toDouble() / rate).roundToLong()
            val index = (transition.resumePcm.size / 4 + source).toInt().coerceIn(0, transition.resumePcm.size / 2 - 1) * 2
            val weight = ((cursor - fadeStart + 1).toFloat() / fade).coerceAtMost(1f)
            for (channel in 0..1) {
                val original = (transition.resumePcm[index + channel] * 32768f).toInt().coerceIn(-32768, 32767)
                val decoded = if (cursor < start) original else input.short.toInt()
                output.putShort((original + (decoded - original) * weight).toInt().toShort())
            }
            cursor++
        }
        output.put(input)
    }
}

/** Codec priming can differ between MediaCodec and the playback decoder. Trust the clock on quiet or unrelated PCM. */
internal fun AutomixTransition.alignPacket(
    input: ByteBuffer,
    offset: Long,
): Long {
    val count = minOf(input.remaining() / 4, 256, sampleRate / 100)
    if (count < 64) return offset
    val samples = FloatArray(count / 4) { input.getShort(input.position() + it * 16) / 32768f }
    var error = 0f
    for (sample in samples) error += sample * sample
    if (error < samples.size * 1e-6f) return offset
    error *= 0.05f
    var best = offset
    val radius = sampleRate * 30 / 1000
    for (delta in -radius..radius) {
        val start = (resumePcm.size / 4 + offset.toInt() + delta) * 2
        var difference = 0f
        for (i in samples.indices) {
            val residual = samples[i] - resumePcm[start + i * 8]
            difference += residual * residual
            if (difference > error) break
        }
        if (difference < error || (difference == error && abs(delta.toLong()) < abs(best - offset))) {
            error = difference
            best = offset + delta
        }
    }
    return best
}
