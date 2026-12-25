package com.metrolist.shared.playback.automix

import ai.onnxruntime.OrtException
import com.metrolist.shared.db.entities.SONG_ANALYSIS_KEY_SUFFIX
import com.metrolist.shared.playback.BEATS_PER_BAR
import com.metrolist.shared.playback.MAX_BEATMATCH_STRETCH
import com.metrolist.shared.playback.MixTempo
import com.metrolist.shared.playback.MixingTransitionSpec
import com.metrolist.shared.playback.barAlignedBeat
import com.metrolist.shared.playback.crossfadeNextStartSeconds
import com.metrolist.shared.playback.crossfadeSeconds
import com.metrolist.shared.playback.fitTempo
import com.metrolist.shared.playback.nearestIndex
import com.metrolist.shared.playback.pulseRatio
import kotlinx.coroutines.suspendCancellableCoroutine
import org.metrolist.beatweave.BeatGrid
import org.metrolist.beatweave.MixCancelledException
import org.metrolist.beatweave.MixPlan
import org.metrolist.beatweave.WarpQuality
import org.metrolist.beatweave.WarpQualityLimits
import org.metrolist.beatweave.learned.BeatThisLogits
import org.metrolist.beatweave.learned.LocalSongAnalyzer
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * A rendered transition on the outgoing track's own timeline: the outgoing player plays [mixFile]
 * (S16LE stereo at [sampleRate]) in place of its frames [startFrame, endFrame), then the incoming
 * track continues from [nextStartMs].
 */
@Suppress("ArrayInDataClass")
data class AutomixTransition(
    val sampleRate: Int,
    val startFrame: Long,
    val endFrame: Long,
    val mixFile: File,
    val timeline: AutomixTimeline,
    val fadeStartMs: Long,
    val fadeEndMs: Long,
    /** Original stereo PCM centred on the resume frame, for packet rounding at a gapless join. */
    val resumePcm: FloatArray,
    /** The player restores this factor with its own normalization, after the PCM16 splice. */
    val headroom: Float,
) {
    val nextStartMs get() = timeline.nextStartMs
}

/** The installed model can't be opened, so it has to be downloaded again. */
internal class UnreadableModelException(
    cause: Throwable,
) : Exception(cause)

private val damagedModelCodes =
    setOf(
        OrtException.OrtErrorCode.ORT_NO_SUCHFILE,
        OrtException.OrtErrorCode.ORT_NO_MODEL,
        OrtException.OrtErrorCode.ORT_INVALID_PROTOBUF,
        OrtException.OrtErrorCode.ORT_INVALID_GRAPH,
    )

class AutomixEngine(
    private val modelFile: File,
) : Closeable {
    // ORT fixes the thread pool at session creation. Keep just one session and reuse logits across profiles.
    private val chunks = LinkedHashMap<ByteBuffer, BeatThisLogits>(32, 0.75f, true)
    private var backend: OnnxBeatThisBackend? = null
    internal val modelBlocks get() = backend?.blocks ?: 0

    private fun model(
        threads: Int,
        affinity: String,
    ): OnnxBeatThisBackend {
        backend?.let {
            if (it.threads == threads && it.affinity == affinity) return it
            it.close()
            backend = null
        }
        return try {
            OnnxBeatThisBackend(modelFile, threads, affinity, chunks).also { backend = it }
        } catch (error: OrtException) {
            // Running out of memory says nothing about the file.
            throw if (error.code in damagedModelCodes) UnreadableModelException(error) else error
        }
    }

    /** Called by the single analysis worker. A skip can interrupt native inference between operators. */
    internal suspend fun analyze(
        mono: FloatArray,
        quick: Boolean,
        threads: Int = MODEL_THREADS,
        affinity: String = "",
        isCancelled: () -> Boolean,
    ): TransitionPulse =
        suspendCancellableCoroutine { continuation ->
            val model = model(threads, affinity)
            model.terminate(false)
            continuation.invokeOnCancellation { model.terminate(true) }

            fun checkCancelled() {
                if (isCancelled()) throw MixCancelledException()
            }
            continuation.resumeWith(
                runCatching {
                    val early = if (quick) model.transitionPulse(mono, ::checkCancelled) else null
                    early ?: run {
                        val audio = LocalSongAnalyzer(model).analyze(mono, cancellationCheck = ::checkCancelled).audio
                        val beats = audio.beats.map { it.seconds }
                        TransitionPulse(
                            fitTempo(beats.toDoubleArray(), audio.bpm)?.bpm,
                            audio.tempoConfidence,
                            beats,
                            audio.downbeatSeconds,
                            audio.detectorId + SONG_ANALYSIS_KEY_SUFFIX,
                        )
                    }
                },
            )
        }

    /**
     * Blends at [spec]'s points, beat-matched when it asks for that and both tempos allow it, else as a timed crossfade,
     * and hands the outgoing song over right after the blend. Returns null when the points leave nothing to blend; the caller
     * then keeps the gapless change. [incomingGain] is the incoming loudness gain relative to the outgoing track's, because
     * the player's normalization applies to the whole spliced output.
     */
    fun renderTransition(
        spec: MixingTransitionSpec,
        outgoingPcm: FileStereoPcm,
        outgoingOffsetSeconds: Double,
        incomingPcm: FileStereoPcm,
        incomingOffsetSeconds: Double,
        incomingGain: Float,
        output: File,
        isCancelled: () -> Boolean,
        outgoingTempo: MixTempo?,
        incomingTempo: MixTempo?,
        onLevels: (AutomixTransition) -> Unit = {},
    ): AutomixTransition? {
        val rate = outgoingPcm.sampleRate
        val outgoingOffset = (outgoingOffsetSeconds * rate).roundToLong()
        val incomingOffset = (incomingOffsetSeconds * rate).roundToLong()
        val timing = timingOf(spec, outgoingTempo, incomingTempo)
        val outgoing = { frame: Long, count: Int -> outgoingPcm.readFrames(frame - outgoingOffset, count, rate) }
        val incoming = { frame: Long, count: Int -> incomingPcm.readFrames(frame - incomingOffset, count, rate) }
        val blend = Blend(timing, rate, outgoingOffset + outgoingPcm.frameCount, incoming)
        if (blend.start <= 0 || blend.start < outgoingOffset || blend.start >= blend.end) return null
        if (blend.incomingFrame(blend.start) < incomingOffset || blend.resumeFrame >= incomingOffset + incomingPcm.frameCount) return null
        val gain = blend.levelMatch(outgoing, isCancelled)
        val automation = spec.automation()
        val transition =
            AutomixTransition(
                sampleRate = rate,
                startFrame = blend.start,
                endFrame = blend.end,
                mixFile = output,
                timeline =
                    AutomixTimeline(
                        handoffMs = (blend.end * 1000.0 / rate).roundToLong(),
                        nextStartMs = blend.nextStartMs,
                        volumeOut = automation.volumeOut,
                        volumeIn = automation.volumeIn,
                        incomingPosition = timing.positionMapping(blend.start, rate),
                    ),
                fadeStartMs = (timing.fadeStart * 1000).roundToLong(),
                fadeEndMs = (timing.fadeEnd * 1000).roundToLong(),
                resumePcm = incoming(blend.resumeFrame - rate / 10, rate / 5),
                headroom = incomingGain.coerceAtLeast(1f),
            )
        onLevels(transition)
        val mix =
            AutomatedMix(
                rate,
                timing.fadeStart,
                timing.fadeEnd,
                incomingGain,
                gain,
                automation,
                outgoingTempo?.at(timing.fadeStart)?.bpm,
            )
        writeAutomatedMix(mix, blend, outgoing, incomingGain.coerceAtMost(1f), output, isCancelled)
        return transition
    }

    override fun close() {
        backend?.close()
    }
}

/**
 * The blend's place in both songs, in seconds: it runs from [fadeStart] to [fadeEnd] on the outgoing song's clock, the
 * incoming song follows [plan] from [incomingStart], and the outgoing one is gone after [handoff].
 */
internal class Timing(
    val fadeStart: Double,
    val fadeEnd: Double,
    val handoff: Double,
    val incomingStart: Double,
    val plan: MixPlan?,
    val bar: Double,
) {
    fun incomingSeconds(seconds: Double) = plan?.secondSourceTime(seconds) ?: crossfadeNextStartSeconds(fadeStart, incomingStart, seconds)

    fun incomingFrame(
        offset: Long,
        rate: Int,
    ): Long = (incomingSeconds(fadeStart + offset.toDouble() / rate) * rate).roundToLong()

    fun positionMapping(
        start: Long,
        rate: Int,
    ): (Long) -> Long =
        { positionMs ->
            val frame = (positionMs * rate / 1000.0).roundToLong().coerceAtLeast(start)
            (incomingFrame(frame - start, rate) * 1000.0 / rate).roundToLong()
        }
}

internal fun timingOf(
    spec: MixingTransitionSpec,
    outgoingTempo: MixTempo?,
    incomingTempo: MixTempo?,
): Timing {
    val outgoingStart = spec.outgoingStartMs / 1000.0
    val incomingStart = spec.incomingStartMs / 1000.0
    val outgoing = outgoingTempo?.at(outgoingStart)
    val incoming = incomingTempo?.at(incomingStart)
    // Without beats at the start the blend isn't matched, but it still lasts as many bars as chosen.
    val outgoingBpm = (outgoing ?: outgoingTempo?.edge(outgoing = true))?.bpm ?: outgoingTempo?.bpm
    val bar = crossfadeSeconds(1, outgoingBpm, fallbackSeconds = spec.blendSeconds(outgoingBpm) / spec.bars)
    val plan =
        if (spec.beatMatch && outgoing != null && incoming != null) {
            planBeatMatched(outgoing, incoming, spec, AUTOMIX_ANALYSIS_SAMPLE_RATE)
        } else {
            null
        }
    if (plan == null) {
        val end = outgoingStart + spec.blendSeconds(outgoingBpm)
        return Timing(outgoingStart, end, end, incomingStart, null, bar)
    }
    return Timing(
        fadeStart = plan.startSeconds,
        fadeEnd = plan.fadeEndSeconds,
        handoff = plan.fadeEndSeconds + RELEASE_SECONDS,
        incomingStart = plan.secondSourceTime(plan.startSeconds),
        plan = plan,
        bar = (plan.fadeEndSeconds - plan.startSeconds) / spec.bars,
    )
}

/** Both players read on the whole songs' clocks. A loop starts with a fresh stretcher. */
internal class Blend(
    private val timing: Timing,
    private val rate: Int,
    outgoingEnd: Long,
    private val incoming: (Long, Int) -> FloatArray,
) {
    val start = (timing.fadeStart * rate).roundToLong()
    val fadeEnd = (timing.fadeEnd * rate).roundToLong()

    // Both players leave the last fraction of a second to natural EOF instead of scheduling an early cut.
    private val handoff = (timing.handoff * rate).roundToLong()
    val end = if (outgoingEnd - handoff <= rate * AUTOMIX_HANDOFF_TOLERANCE_MS / 1000) outgoingEnd else handoff
    val nextStartMs = (incomingFrame(end) * 1000.0 / rate).roundToLong()
    val resumeFrame = (nextStartMs * rate / 1000.0).roundToLong()
    private val stretch = timing.plan?.let { TimeStretch(rate, start, ::incomingFrame, incoming) }

    fun incomingFrame(frame: Long): Long = timing.incomingFrame(frame - start, rate)

    fun levelMatch(
        outgoing: (Long, Int) -> FloatArray,
        isCancelled: () -> Boolean,
    ) = levelMatch(outgoing, { frame, count -> incoming(incomingFrame(frame), count) }, start, minOf(fadeEnd, end), isCancelled)

    fun readIncoming(
        frame: Long,
        count: Int,
    ): FloatArray {
        val silent = (start - frame).coerceIn(0L, count.toLong()).toInt()
        if (frame >= end) return incoming(resumeFrame + frame - end, count)
        if (stretch == null && silent == 0) return incoming(incomingFrame(frame), count)
        val samples = FloatArray(count * 2)
        if (silent < count) {
            if (stretch != null) {
                stretch.read(samples, silent, count - silent)
            } else {
                incoming(incomingFrame(frame + silent), count - silent).copyInto(samples, silent * 2)
            }
        }
        return samples
    }

    // Fade the complete output (including effects) to the exact PCM before the player's millisecond seek.
    fun handoff(
        frame: Long,
        count: Int,
        mixed: FloatArray,
        gain: Float,
    ) {
        val from = maxOf(start, end - rate / 10)
        if (frame + count <= from) return
        val original = incoming(resumeFrame + frame - end, count)
        for (i in maxOf(0L, from - frame).toInt() until count) {
            val weight = smoothstep((frame + i - from + 1).toFloat() / (end - from).coerceAtLeast(1))
            for (k in 2 * i..2 * i + 1) mixed[k] = mixed[k] * (1f - weight) + original[k] * gain * weight
        }
    }
}

/** BeatWeave eases the stretched incoming song back to its original tempo over about two seconds. */
internal const val RELEASE_SECONDS = 2.5

/**
 * Match the songs from their snapped entry points for the requested number of bars, then release to normal speed.
 * Requires both beat grids and tempos close enough to pair ([pulseRatio]).
 */
internal fun planBeatMatched(
    outgoing: MixTempo,
    incoming: MixTempo,
    spec: MixingTransitionSpec,
    sampleRate: Int,
): MixPlan? {
    val (outgoingBeatsPerCycle, incomingBeatsPerCycle) = pulseRatio(outgoing.bpm, incoming.bpm) ?: return null
    val outgoingBeats = outgoing.beats
    val incomingBeats = incoming.beats
    if (outgoingBeats.size < 4 || incomingBeats.size < 4) return null
    // The outgoing start is the beat the editor (or Auto) chose, any beat of a bar; the incoming one keeps the bars together.
    val firstBeat = nearestIndex(outgoingBeats, spec.outgoingStartMs / 1000.0)
    val crossfadeBeats = spec.bars * BEATS_PER_BAR
    val required = crossfadeBeats * incomingBeatsPerCycle / outgoingBeatsPerCycle
    val target = nearestIndex(incomingBeats, spec.incomingStartMs / 1000.0)
    if (incoming.partial && target + required >= incomingBeats.size) return null
    val secondBeat =
        barAlignedBeat(
            outgoingBeats,
            outgoing.downbeats,
            firstBeat,
            incomingBeats,
            incoming.downbeats,
            target,
            outgoingBeatsPerCycle to incomingBeatsPerCycle,
        ) { !incoming.partial || it + required < incomingBeats.size }
    if (firstBeat < 0 || secondBeat < 0 || firstBeat + crossfadeBeats >= outgoingBeats.size) return null

    fun plan(
        first: DoubleArray,
        stretch: Double = MAX_BEATMATCH_STRETCH,
    ) = runCatching {
        MixPlan(
            first = BeatGrid(first),
            second = BeatGrid(incomingBeats),
            firstBeat = firstBeat,
            secondBeat = secondBeat,
            crossfadeBeats = crossfadeBeats,
            outputSampleRate = sampleRate,
            firstBeatsPerCycle = outgoingBeatsPerCycle,
            secondBeatsPerCycle = incomingBeatsPerCycle,
            releaseAfterFade = true,
        ).takeIf { WarpQuality.assess(it, limits = warpLimits(stretch)).accepted }
    }.getOrNull()
    plan(outgoingBeats)?.let { return it }

    // A song that slows down as it fades out shouldn't cost the whole blend its match.
    val second = BeatGrid(incomingBeats)

    fun paired(beat: Int) = second.at(secondBeat + (beat - firstBeat).toDouble() * incomingBeatsPerCycle / outgoingBeatsPerCycle)

    fun eased(stretch: Double): DoubleArray? {
        val beats = outgoingBeats.copyOf()
        for (beat in firstBeat until outgoingBeats.lastIndex) {
            val interval = paired(beat + 1) - paired(beat)
            val within = interval / (1 + stretch)..interval / (1 - stretch)
            beats[beat + 1] = beats[beat] + (outgoingBeats[beat + 1] - outgoingBeats[beat]).coerceIn(within)
            // Both songs are loud up to the middle, so the beats must really meet until then.
            if (beat < firstBeat + crossfadeBeats / 2 && abs(beats[beat + 1] - outgoingBeats[beat + 1]) > MAX_EASED_SECONDS) return null
        }
        return beats
    }
    return listOf(MAX_BEATMATCH_STRETCH, MAX_SLOWING_STRETCH).firstNotNullOfOrNull { stretch ->
        eased(stretch - EASED_MARGIN)?.let { plan(it, stretch) }
    }
}

// The curve between two beats can overshoot their average speed a little.
private const val EASED_MARGIN = 0.005
private const val MAX_EASED_SECONDS = 0.04

// Songs with matching tempos can still slow down further for a moment. Follow that rather than let the beats drift apart.
private const val MAX_SLOWING_STRETCH = 0.15

// The fitted BPM can hide a faster or slower passage. Limit local speed without imposing an acceleration policy.
private fun warpLimits(stretch: Double) =
    WarpQualityLimits(
        minimumPlaybackSpeed = 1.0 - stretch,
        maximumPlaybackSpeed = 1.0 + stretch,
        maximumLogSpeedChangePerSecond = Double.MAX_VALUE,
    )

/** RMS of both tracks over the blend, so the incoming song can start at the outgoing song's loudness. */
internal fun levelMatch(
    readOutgoing: (Long, Int) -> FloatArray,
    readIncoming: (Long, Int) -> FloatArray,
    fromFrame: Long,
    toFrame: Long,
    isCancelled: () -> Boolean,
): Float {
    var sumA = 0.0
    var sumB = 0.0
    var frame = fromFrame
    while (frame < toFrame) {
        if (isCancelled()) throw MixCancelledException()
        val count = minOf(BLOCK_FRAMES.toLong(), toFrame - frame).toInt()
        val a = readOutgoing(frame, count)
        val b = readIncoming(frame, count)
        for (i in a.indices) {
            sumA += a[i] * a[i]
            sumB += b[i] * b[i]
        }
        frame += count
    }
    if (sumA <= 0.0 || sumB <= 0.0) return 1f
    return sqrt(sumA / sumB).toFloat().coerceIn(MIN_LEVEL_MATCH, MAX_LEVEL_MATCH)
}

private const val MIN_LEVEL_MATCH = 0.5f
private const val MAX_LEVEL_MATCH = 1.5f
