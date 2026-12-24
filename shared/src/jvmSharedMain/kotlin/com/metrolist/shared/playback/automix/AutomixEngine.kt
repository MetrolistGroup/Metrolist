package com.metrolist.shared.playback.automix

import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.playback.BEATS_PER_BAR
import com.metrolist.shared.playback.MixingTransitionSpec
import com.metrolist.shared.playback.barAlignedBeat
import com.metrolist.shared.playback.beatSeconds
import com.metrolist.shared.playback.crossfadeNextStartSeconds
import com.metrolist.shared.playback.downbeatSeconds
import com.metrolist.shared.playback.handoffSeconds
import com.metrolist.shared.playback.mix.MixAutomation
import com.metrolist.shared.playback.nearestIndex
import com.metrolist.shared.playback.pulseRatio
import com.metrolist.shared.utils.Logger
import org.metrolist.beatweave.BeatGrid
import org.metrolist.beatweave.BeatMixer
import org.metrolist.beatweave.MixCancelledException
import org.metrolist.beatweave.MixPlan
import org.metrolist.beatweave.PitchStretchEngine
import org.metrolist.beatweave.PreparedMix
import org.metrolist.beatweave.PreparedStereoPcm
import org.metrolist.beatweave.StereoPcm
import org.metrolist.beatweave.WarpSchedule
import org.metrolist.beatweave.learned.LocalSongAnalysis
import org.metrolist.beatweave.learned.LocalSongAnalyzer
import org.metrolist.beatweave.rubberband.RubberBandEngine
import java.io.Closeable
import java.io.File
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A rendered transition on the outgoing track's own timeline: the outgoing player plays [mixFile]
 * (S16LE stereo at [sampleRate]) in place of its frames [startFrame, endFrame), then the incoming
 * track continues from [nextStartMs].
 */
data class AutomixTransition(
    val sampleRate: Int,
    val startFrame: Long,
    val endFrame: Long,
    val mixFile: File,
    val nextStartMs: Long,
    val fadeStartMs: Long,
    val fadeEndMs: Long,
)

class AutomixEngine(
    modelFile: File,
    private val workDirectory: File,
) : Closeable {
    // Only analysis needs the model; rendering a transition doesn't load it.
    private val backend =
        lazy { OnnxBeatThisBackend(modelFile, threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)) }
    private val analyzer by lazy { LocalSongAnalyzer(backend.value) }

    /** Safe to call concurrently: the backend serializes each model chunk, and the analyzer keeps no state. */
    fun analyze(
        mono22050: FloatArray,
        isCancelled: () -> Boolean,
    ): LocalSongAnalysis = analyzer.analyze(mono22050, cancellationCheck = { if (isCancelled()) throw MixCancelledException() })

    /**
     * Blends at [spec]'s points, beat-matched when it asks for that and both tempos allow it, else as a timed crossfade,
     * and hands the outgoing song over right after the blend. Returns null when the points leave nothing to blend; the caller
     * then keeps the gapless change. [incomingGain] is the incoming loudness gain relative to the outgoing track's, because
     * the outgoing player's normalization applies to the whole spliced output.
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
        onProgress: (String) -> Unit = {},
    ): AutomixTransition? {
        val rate = outgoingPcm.sampleRate
        val automation = spec.automation()
        val outgoingStart = spec.outgoingStartMs / 1000.0 - outgoingOffsetSeconds
        val incomingStart = spec.incomingStartMs / 1000.0 - incomingOffsetSeconds
        val mix =
            if (spec.beatMatch && outgoingTempo != null && incomingTempo != null) {
                planBeatMatched(outgoingTempo, incomingTempo, outgoingStart, incomingStart, spec.bars, rate)
            } else {
                null
            }
        val chosen =
            when {
                mix != null -> "Transition beat-matched (${mix.firstBeatsPerCycle}:${mix.secondBeatsPerCycle})"
                !spec.beatMatch -> "Transition as a timed crossfade: beat-matching is off"
                else -> "Transition as a timed crossfade: ${outgoingTempo?.bpm} → ${incomingTempo?.bpm} BPM not beat-matchable here"
            }
        Logger.d(TAG, chosen)
        onProgress(chosen)
        if (mix != null && mix.fadeEndSeconds + RELEASE_SECONDS <= outgoingPcm.durationSeconds) {
            val handoff = handoffSeconds(mix.fadeEndSeconds, RELEASE_SECONDS, outgoingPcm.durationSeconds)
            renderBeatMatched(
                mix,
                { stretch -> BeatMixer(stretch).prepare(outgoingPcm, incomingPcm, mix, isCancelled) },
                outgoingPcm,
                outgoingOffsetSeconds,
                incomingPcm,
                incomingOffsetSeconds,
                handoff,
                incomingGain,
                automation,
                outgoingTempo?.bpm,
                output,
                isCancelled,
                onProgress,
            )?.let { return it }
        }
        return renderCrossfade(
            outgoingPcm,
            outgoingOffsetSeconds,
            outgoingStart,
            outgoingTempo?.bpm,
            incomingPcm,
            incomingOffsetSeconds,
            incomingStart,
            spec,
            incomingGain,
            automation,
            output,
            isCancelled,
            onProgress,
        )
    }

    /** Hands the outgoing song over at [handoffSeconds] on its window's clock (its end for Auto). */
    private fun renderBeatMatched(
        mix: MixPlan,
        prepare: (PitchStretchEngine) -> PreparedMix,
        outgoingPcm: FileStereoPcm,
        outgoingOffsetSeconds: Double,
        incomingPcm: FileStereoPcm,
        incomingOffsetSeconds: Double,
        handoffSeconds: Double,
        incomingGain: Float,
        automation: MixAutomation,
        outgoingBpm: Double?,
        output: File,
        isCancelled: () -> Boolean,
        onProgress: (String) -> Unit,
    ): AutomixTransition? {
        val rate = outgoingPcm.sampleRate
        val startFrame = floor(mix.startSeconds * rate).toLong()
        val endFrame = floor(handoffSeconds * rate).toLong().coerceAtMost(outgoingPcm.frameCount)
        if (startFrame <= 0 || startFrame >= endFrame) return null
        val incomingHandoffSeconds = mix.secondSourceTime(endFrame.toDouble() / rate)
        // The incoming window must cover the handoff, since the stretched stem ends there.
        if (incomingHandoffSeconds + HANDOFF_HEADROOM_SECONDS > incomingPcm.durationSeconds) return null
        val stretchSeconds = (incomingHandoffSeconds + STRETCH_MARGIN_SECONDS).coerceAtMost(incomingPcm.durationSeconds)
        val stretchStartedAt = System.nanoTime()
        val prepared =
            try {
                prepare(HandoffStretchEngine(RubberBandEngine(workDirectory), mix, stretchSeconds))
            } catch (error: MixCancelledException) {
                throw error
            } catch (error: Exception) {
                onProgress("beat-matched render failed, falling back: $error")
                return null
            }
        onProgress(
            "stretched ${"%.1f".format(stretchSeconds)} s of the incoming song in ${(System.nanoTime() - stretchStartedAt) / 1_000_000} ms",
        )
        // The incoming player resumes the original PCM here; the stretched stem is only similar to it.
        val handoffFrame = (incomingHandoffSeconds * rate).roundToLong()
        val blendStart = endFrame - rate / 10
        val readOutgoing = { frame: Long, count: Int -> outgoingPcm.readFrames(frame, count, rate) }
        val readIncoming = { frame: Long, count: Int ->
            val stem = prepared.readIncoming(frame, count)
            if (frame + count > blendStart) {
                val original = incomingPcm.readFrames(handoffFrame - (endFrame - frame), count, rate)
                for (i in 0 until count) {
                    val weight = ((frame + i - blendStart).toFloat() / (endFrame - blendStart)).coerceIn(0f, 1f)
                    stem[2 * i] += (original[2 * i] - stem[2 * i]) * weight
                    stem[2 * i + 1] += (original[2 * i + 1] - stem[2 * i + 1]) * weight
                }
            }
            stem
        }
        try {
            val blendFrames = floor(mix.fadeEndSeconds * rate).toLong().coerceAtMost(endFrame)
            val levelStartedAt = System.nanoTime()
            val startGain = levelMatch(readOutgoing, readIncoming, startFrame, blendFrames)
            onProgress("level-matched in ${(System.nanoTime() - levelStartedAt) / 1_000_000} ms")
            val mixStartedAt = System.nanoTime()
            writeAutomatedMix(
                readOutgoing = readOutgoing,
                readIncoming = readIncoming,
                incomingStartGain = startGain,
                sampleRate = rate,
                startFrame = startFrame,
                endFrame = endFrame,
                fadeStartSeconds = mix.startSeconds,
                fadeEndSeconds = mix.fadeEndSeconds,
                incomingGain = incomingGain,
                output = output,
                isCancelled = isCancelled,
                automation = automation,
                outgoingBpm = outgoingBpm,
            )
            onProgress(
                "mixed ${"%.1f".format(
                    (endFrame - startFrame).toDouble() / rate,
                )} s in ${(System.nanoTime() - mixStartedAt) / 1_000_000} ms",
            )
        } finally {
            prepared.close()
        }
        return transition(
            rate,
            outgoingOffsetSeconds,
            startFrame,
            endFrame,
            output,
            nextStartSeconds = incomingOffsetSeconds + incomingHandoffSeconds,
            fadeStartSeconds = mix.startSeconds,
            fadeEndSeconds = mix.fadeEndSeconds,
        )
    }

    /** Not beat-matched: the incoming song's original audio, placed so [incomingStart] plays at [outgoingStart]. */
    private fun renderCrossfade(
        outgoingPcm: FileStereoPcm,
        outgoingOffsetSeconds: Double,
        outgoingStart: Double,
        outgoingBpm: Double?,
        incomingPcm: FileStereoPcm,
        incomingOffsetSeconds: Double,
        incomingStart: Double,
        spec: MixingTransitionSpec,
        incomingGain: Float,
        automation: MixAutomation,
        output: File,
        isCancelled: () -> Boolean,
        onProgress: (String) -> Unit,
    ): AutomixTransition? {
        val rate = outgoingPcm.sampleRate
        val fadeEnd = outgoingStart + spec.blendSeconds(outgoingBpm)
        val handoff = handoffSeconds(fadeEnd, 0.0, outgoingPcm.durationSeconds)
        val startFrame = floor(outgoingStart * rate).toLong()
        val endFrame = floor(handoff * rate).toLong()
        if (startFrame <= 0 || startFrame >= endFrame) return null
        val shiftFrames = ((incomingStart - outgoingStart) * rate).roundToLong()
        val readOutgoing = { frame: Long, count: Int -> outgoingPcm.readFrames(frame, count, rate) }
        val readIncoming = { frame: Long, count: Int -> incomingPcm.readFrames(frame + shiftFrames, count, rate) }
        val mixStartedAt = System.nanoTime()
        writeAutomatedMix(
            readOutgoing = readOutgoing,
            readIncoming = readIncoming,
            incomingStartGain = levelMatch(readOutgoing, readIncoming, startFrame, endFrame),
            sampleRate = rate,
            startFrame = startFrame,
            endFrame = endFrame,
            fadeStartSeconds = outgoingStart,
            fadeEndSeconds = fadeEnd,
            incomingGain = incomingGain,
            output = output,
            isCancelled = isCancelled,
            automation = automation,
            outgoingBpm = outgoingBpm,
        )
        onProgress(
            "mixed ${"%.1f".format((endFrame - startFrame).toDouble() / rate)} s in ${(System.nanoTime() - mixStartedAt) / 1_000_000} ms",
        )
        val next = crossfadeNextStartSeconds(outgoingStart, incomingStart, endFrame.toDouble() / rate)
        return transition(rate, outgoingOffsetSeconds, startFrame, endFrame, output, incomingOffsetSeconds + next, outgoingStart, fadeEnd)
    }

    /** The mix is rendered on the analyzed windows' clocks; report it on the whole tracks'. */
    private fun transition(
        rate: Int,
        outgoingOffsetSeconds: Double,
        startFrame: Long,
        endFrame: Long,
        output: File,
        nextStartSeconds: Double,
        fadeStartSeconds: Double,
        fadeEndSeconds: Double,
    ): AutomixTransition {
        val offsetFrames = (outgoingOffsetSeconds * rate).roundToLong()
        return AutomixTransition(
            sampleRate = rate,
            startFrame = offsetFrames + startFrame,
            endFrame = offsetFrames + endFrame,
            mixFile = output,
            nextStartMs = (nextStartSeconds * 1000).roundToLong(),
            fadeStartMs = ((outgoingOffsetSeconds + fadeStartSeconds) * 1000).roundToLong(),
            fadeEndMs = ((outgoingOffsetSeconds + fadeEndSeconds) * 1000).roundToLong(),
        )
    }

    override fun close() {
        if (backend.isInitialized()) backend.value.close()
    }
}

private const val STRETCH_MARGIN_SECONDS = 3.0
private const val HANDOFF_HEADROOM_SECONDS = 1.0

/**
 * Rubber Band otherwise stretches the whole incoming song, though playback hands off to the real
 * track at the outgoing song's end. Stretch only up to the handoff plus a margin for the
 * stretcher's edge, and zero-pad the rest of the duration BeatWeave expects.
 */
internal class HandoffStretchEngine(
    private val delegate: PitchStretchEngine,
    private val plan: MixPlan,
    private val stretchSeconds: Double,
) : PitchStretchEngine {
    override fun prepare(
        source: StereoPcm,
        schedule: WarpSchedule,
        progress: (Double) -> Unit,
    ): PreparedStereoPcm {
        val stretched = delegate.prepare(source, WarpSchedule.from(plan, stretchSeconds), progress)
        val stretchedFrames = (stretched.durationSeconds * schedule.sampleRate).roundToLong()
        return object : PreparedStereoPcm {
            override val durationSeconds = schedule.outputFrames.toDouble() / schedule.sampleRate

            override fun read(
                startSeconds: Double,
                frames: Int,
                outputSampleRate: Int,
            ) = readFrames((startSeconds * outputSampleRate).roundToLong(), frames, outputSampleRate)

            override fun readFrames(
                startFrame: Long,
                frames: Int,
                outputSampleRate: Int,
            ): FloatArray {
                val available = (stretchedFrames - startFrame).coerceIn(0L, frames.toLong()).toInt()
                if (available == frames) return stretched.readFrames(startFrame, frames, outputSampleRate)
                return FloatArray(frames * 2).also { padded ->
                    if (available > 0) stretched.readFrames(startFrame, available, outputSampleRate).copyInto(padded)
                }
            }

            override fun close() = stretched.close()
        }
    }
}

/** BeatWeave eases the stretched incoming song back to its original tempo over about two seconds. */
private const val RELEASE_SECONDS = 2.5

private const val TAG = "AutomixEngine"

/**
 * A Custom transition's beat-matched clock: the incoming song warped beat by beat onto the outgoing song's beats from the
 * snapped entry points, [bars] bars long, easing back to its own tempo afterwards. Unlike BeatWeave's bar planner it needs
 * no matching bar structure, only both beat grids and tempos close enough to pair ([pulseRatio]); null otherwise.
 */
internal fun planBeatMatched(
    outgoing: MixTempo,
    incoming: MixTempo,
    outgoingStartSeconds: Double,
    incomingStartSeconds: Double,
    bars: Int,
    sampleRate: Int,
): MixPlan? {
    val (outgoingBeatsPerCycle, incomingBeatsPerCycle) = pulseRatio(outgoing.bpm, incoming.bpm) ?: return null
    val outgoingBeats = outgoing.beats
    val incomingBeats = incoming.beats
    if (outgoingBeats.size < 4 || incomingBeats.size < 4) return null
    // The outgoing start is the beat the editor (or Auto) chose, any beat of a bar; the incoming one keeps the bars together.
    val firstBeat = nearestIndex(outgoingBeats, outgoingStartSeconds)
    val secondBeat =
        barAlignedBeat(
            outgoingBeats,
            outgoing.downbeats,
            firstBeat,
            incomingBeats,
            incoming.downbeats,
            nearestIndex(incomingBeats, incomingStartSeconds),
            outgoingBeatsPerCycle to incomingBeatsPerCycle,
        )
    val crossfadeBeats = bars * BEATS_PER_BAR
    if (firstBeat < 0 || secondBeat < 0 || firstBeat + crossfadeBeats >= outgoingBeats.size) return null
    return runCatching {
        MixPlan(
            first = BeatGrid(outgoingBeats),
            second = BeatGrid(incomingBeats),
            firstBeat = firstBeat,
            secondBeat = secondBeat,
            crossfadeBeats = crossfadeBeats,
            outputSampleRate = sampleRate,
            firstBeatsPerCycle = outgoingBeatsPerCycle,
            secondBeatsPerCycle = incomingBeatsPerCycle,
            releaseAfterFade = true,
        )
    }.getOrNull()
}

/** A song's tempo and beat positions in seconds, on the clock of the audio window a blend renders from. */
class MixTempo(
    val bpm: Double?,
    val beats: DoubleArray,
    val downbeats: DoubleArray,
)

/**
 * The stored whole-song analysis, cut to the window of [windowSeconds] that starts at [windowStartSeconds]. Beat trackers
 * wander on some songs (a synth intro can read as beats 0.1 to 0.9 s apart); the tempo is steadier, so an uneven grid is
 * rebuilt as an even one at the tempo, in step with the beats that do agree with it.
 */
internal fun SongAnalysisEntity.toTempo(
    windowStartSeconds: Double,
    windowSeconds: Double,
): MixTempo? {
    fun DoubleArray.inWindow() = map { it - windowStartSeconds }.filter { it in 0.0..windowSeconds }.toDoubleArray()
    val tempo = bpm?.takeIf { it.isFinite() && it > 0.0 } ?: return null
    val beats = beatSeconds().inWindow()
    if (beats.size < 4) return null
    val downbeats = downbeatSeconds().inWindow()
    val period = 60.0 / tempo
    if (beats.toList().zipWithNext { a, b -> b - a }.all { it in period * 0.75..period * 1.25 }) return MixTempo(tempo, beats, downbeats)
    val even = evenBeats(beats, period, windowSeconds)
    return MixTempo(tempo, even, downbeats.map { downbeat -> even[nearestIndex(even, downbeat)] }.distinct().toDoubleArray())
}

/** Beats every [period] seconds up to [windowSeconds], on the phase most of [beats] agree with. */
private fun evenBeats(
    beats: DoubleArray,
    period: Double,
    windowSeconds: Double,
): DoubleArray {
    // Circular mean of each beat's position within a period: a beat a whole number of periods away counts the same.
    var sin = 0.0
    var cos = 0.0
    for (beat in beats) {
        val angle = 2 * PI * (beat / period)
        sin += sin(angle)
        cos += cos(angle)
    }
    var phase = atan2(sin, cos) / (2 * PI) * period
    if (phase < 0) phase += period
    return DoubleArray(((windowSeconds - phase) / period).toInt().coerceAtLeast(0) + 1) { phase + it * period }
}

/** RMS of both tracks over the blend, so the incoming song can start at the outgoing song's loudness. */
internal fun levelMatch(
    readOutgoing: (Long, Int) -> FloatArray,
    readIncoming: (Long, Int) -> FloatArray,
    fromFrame: Long,
    toFrame: Long,
): Float {
    var sumA = 0.0
    var sumB = 0.0
    var frame = fromFrame
    while (frame < toFrame) {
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
