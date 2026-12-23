package com.metrolist.shared.playback.automix

import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.playback.BEATS_PER_BAR
import com.metrolist.shared.playback.MixingTransitionSpec
import com.metrolist.shared.playback.availableBars
import com.metrolist.shared.playback.barAlignedBeat
import com.metrolist.shared.playback.beatSeconds
import com.metrolist.shared.playback.crossfadeNextStartSeconds
import com.metrolist.shared.playback.crossfadeSeconds
import com.metrolist.shared.playback.downbeatSeconds
import com.metrolist.shared.playback.handoffSeconds
import com.metrolist.shared.playback.mix.MixAutomation
import com.metrolist.shared.playback.nearestIndex
import com.metrolist.shared.playback.playbackCrossfadeGains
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
import org.metrolist.beatweave.learned.LocalMixPlan
import org.metrolist.beatweave.learned.LocalMixPlanner
import org.metrolist.beatweave.learned.LocalSongAnalysis
import org.metrolist.beatweave.learned.LocalSongAnalyzer
import org.metrolist.beatweave.learned.OrtBeatThisBackend
import org.metrolist.beatweave.rubberband.RubberBandEngine
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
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
    private val backend = OrtBeatThisBackend(modelFile, threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4))
    private val analyzer = LocalSongAnalyzer(backend)
    private val analyses =
        object : LinkedHashMap<String, LocalSongAnalysis>(4, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LocalSongAnalysis>) = size > 4
        }

    @Synchronized
    fun cachedAnalysis(key: String): LocalSongAnalysis? = analyses[key]

    fun analyze(
        key: String,
        mono22050: FloatArray,
        isCancelled: () -> Boolean,
    ): LocalSongAnalysis {
        cachedAnalysis(key)?.let { return it }
        val analysis = analyzeUncached(mono22050, isCancelled)
        synchronized(this) { analyses[key] = analysis }
        return analysis
    }

    /** Safe alongside playback's analyses: the backend serializes each model chunk, and the analyzer keeps no state. */
    fun analyzeUncached(
        mono22050: FloatArray,
        isCancelled: () -> Boolean,
    ): LocalSongAnalysis = analyzer.analyze(mono22050, cancellationCheck = { if (isCancelled()) throw MixCancelledException() })

    /**
     * Returns null when BeatWeave declines the pair; the caller then keeps the normal gapless
     * transition. [incomingGain] is the incoming loudness gain relative to the outgoing track's,
     * because the outgoing player's normalization applies to the whole spliced output. Without a
     * [spec] the transition is Auto (an outro blend that lasts to the outgoing song's end); with one
     * it blends at the spec's points, beat-matched when BeatWeave accepts the span and as a timed
     * crossfade otherwise, and hands the outgoing song over right after the blend. A [mix] transition (a playlist's Mix)
     * without a [spec] is built from the two songs' tempos instead, and always plays: it never waits on BeatWeave's planner.
     */
    fun renderTransition(
        outgoing: LocalSongAnalysis?,
        outgoingPcm: FileStereoPcm,
        outgoingOffsetSeconds: Double,
        incoming: LocalSongAnalysis?,
        incomingPcm: FileStereoPcm,
        incomingOffsetSeconds: Double,
        incomingGain: Float,
        output: File,
        isCancelled: () -> Boolean,
        spec: MixingTransitionSpec? = null,
        mix: Boolean = false,
        outgoingTempo: MixTempo? = outgoing?.toTempo(),
        incomingTempo: MixTempo? = incoming?.toTempo(),
        onProgress: (String) -> Unit = {},
    ): AutomixTransition? {
        val rate = outgoingPcm.sampleRate
        if (spec == null && !mix) {
            if (outgoing == null || incoming == null) return null
            val plan = planOutro(outgoing, incoming, outgoingPcm.durationSeconds, rate, isCancelled) ?: return null
            return renderBeatMatched(
                plan.mixPlan,
                { stretch -> plan.prepare(outgoingPcm, incomingPcm, stretch, isCancelled) },
                outgoingPcm,
                outgoingOffsetSeconds,
                incomingPcm,
                incomingOffsetSeconds,
                handoffSeconds = outgoingPcm.durationSeconds,
                incomingGain,
                null,
                outgoing.audio.bpm,
                output,
                isCancelled,
                onProgress,
            )
        }
        // A blend needs only the songs' tempos and beats: the analysis windows' (BeatWeave's) or the stored whole-song ones.
        if (outgoingTempo == null || incomingTempo == null) return null
        val spec =
            spec ?: autoMixSpec(outgoingTempo, incomingTempo, outgoingPcm.durationSeconds, outgoingOffsetSeconds, incomingOffsetSeconds)
        val automation = spec.automation()
        val outgoingStart = spec.outgoingStartMs / 1000.0 - outgoingOffsetSeconds
        val incomingStart = spec.incomingStartMs / 1000.0 - incomingOffsetSeconds
        val mix = if (spec.beatMatch) planBeatMatched(outgoingTempo, incomingTempo, outgoingStart, incomingStart, spec.bars, rate) else null
        val chosen =
            when {
                mix != null -> "Custom transition beat-matched (${mix.firstBeatsPerCycle}:${mix.secondBeatsPerCycle})"
                !spec.beatMatch -> "Custom transition as a timed crossfade: beat-matching is off"
                else -> "Custom transition as a timed crossfade: ${outgoingTempo.bpm} → ${incomingTempo.bpm} BPM not beat-matchable here"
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
                outgoingTempo.bpm,
                output,
                isCancelled,
                onProgress,
            )?.let { return it }
        }
        return renderCrossfade(
            outgoingPcm,
            outgoingOffsetSeconds,
            outgoingStart,
            outgoingTempo.bpm,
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
        automation: MixAutomation?,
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
            writeMix(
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
        val fadeEnd = outgoingStart + crossfadeSeconds(spec.bars, outgoingBpm)
        val handoff = handoffSeconds(fadeEnd, 0.0, outgoingPcm.durationSeconds)
        val startFrame = floor(outgoingStart * rate).toLong()
        val endFrame = floor(handoff * rate).toLong()
        if (startFrame <= 0 || startFrame >= endFrame) return null
        val shiftFrames = ((incomingStart - outgoingStart) * rate).roundToLong()
        val readOutgoing = { frame: Long, count: Int -> outgoingPcm.readFrames(frame, count, rate) }
        val readIncoming = { frame: Long, count: Int -> incomingPcm.readFrames(frame + shiftFrames, count, rate) }
        val mixStartedAt = System.nanoTime()
        writeMix(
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

    override fun close() = backend.close()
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

// Eight bars is a full phrase; shorter blends are fallbacks when no phrase-length span fits.
private val AUTOMIX_BAR_COUNTS = listOf(8, 4, 2)
private const val AUTOMIX_OUTRO_WINDOW_SECONDS = 60.0
private val AUTOMIX_INTRO_WINDOWS_SECONDS = listOf(12.0, 45.0)

/** BeatWeave eases the stretched incoming song back to its original tempo over about two seconds. */
private const val RELEASE_SECONDS = 2.5

/**
 * BeatWeave's automatic search prefers the earliest compatible span, which can cut minutes from
 * the outgoing song. Like Apple Music, transitions here only use its outro: the latest accepted
 * bar span starting within the last [AUTOMIX_OUTRO_WINDOW_SECONDS], entering the incoming song on
 * a bar near its start, widening to [AUTOMIX_INTRO_WINDOWS_SECONDS] only when nothing fits there.
 */
internal fun planOutro(
    outgoing: LocalSongAnalysis,
    incoming: LocalSongAnalysis,
    outgoingDurationSeconds: Double,
    sampleRate: Int,
    isCancelled: () -> Boolean,
): LocalMixPlan? {
    val bars =
        runCatching { outgoing.barTracking?.grid() ?: outgoing.bars() }
            .onFailure { Logger.d(TAG, "Outro declined: outgoing song has no bar grid (${it.message})") }
            .getOrNull() ?: return null
    val beatTimes = bars.beats.times
    val incomingBars =
        runCatching { incoming.barTracking?.grid() ?: incoming.bars() }
            .onFailure { Logger.d(TAG, "Outro declined: incoming song has no bar grid (${it.message})") }
            .getOrNull() ?: return null
    val incomingBeatTimes = incomingBars.beats.times
    val earliestStart = outgoingDurationSeconds - AUTOMIX_OUTRO_WINDOW_SECONDS
    // Why each candidate span was turned down, reported once nothing fits.
    val declines = mutableMapOf<String, Int>()
    // Prefer entering the incoming song near its start, and widen only when nothing fits there.
    for (introSeconds in AUTOMIX_INTRO_WINDOWS_SECONDS) {
        val incomingStartBars =
            (0 until incomingBars.barCount).takeWhile { incomingBeatTimes[incomingBars.boundary(it)] <= introSeconds }
        for (barCount in AUTOMIX_BAR_COUNTS) {
            for (incomingBar in incomingStartBars) {
                for (startBar in bars.barCount - barCount downTo 0) {
                    if (beatTimes[bars.boundary(startBar)] < earliestStart) break
                    if (isCancelled()) throw MixCancelledException()
                    try {
                        val plan =
                            LocalMixPlanner.transition(
                                outgoing,
                                incoming,
                                outgoingStartBar = startBar,
                                incomingStartBar = incomingBar,
                                outgoingBars = barCount,
                                outputSampleRate = sampleRate,
                                isCancelled = isCancelled,
                            )
                        // The incoming song must be back at its natural tempo before the outgoing song's PCM
                        // ends, because the real track takes over from the original audio there.
                        if (plan.mixPlan.fadeEndSeconds + RELEASE_SECONDS <= outgoingDurationSeconds) return plan
                        declines.merge("blend ends too close to the outgoing song's end", 1, Int::plus)
                    } catch (error: MixCancelledException) {
                        throw error
                    } catch (error: Exception) {
                        declines.merge(error.message?.substringBefore('\n')?.take(160) ?: error::class.simpleName.orEmpty(), 1, Int::plus)
                    }
                }
            }
        }
    }
    val topDeclines =
        declines.entries
            .sortedByDescending { it.value }
            .take(4)
            .joinToString { "${it.value}× ${it.key}" }
            .ifEmpty { "no candidate spans" }
    Logger.d(
        TAG,
        "Outro declined: outgoing ${bars.barCount} bars (outro from ${earliestStart.roundToLong()} s), " +
            "incoming ${incomingBars.barCount} bars; $topDeclines",
    )
    return null
}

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

/**
 * A Mix pair's Auto blend, on the analyzed windows' clocks: as late in the outgoing song as its tempo and the tempo release
 * allow, on a downbeat, entering the incoming song on its first downbeat. Eight bars when they fit (a full phrase).
 */
internal fun autoMixSpec(
    outgoing: MixTempo,
    incoming: MixTempo,
    outgoingDurationSeconds: Double,
    outgoingOffsetSeconds: Double,
    incomingOffsetSeconds: Double,
): MixingTransitionSpec {
    val fits = availableBars(outgoing.bpm, 0.0)
    val bars = if (8 in fits) 8 else fits.last()
    val latest = (outgoingDurationSeconds - crossfadeSeconds(bars, outgoing.bpm) - RELEASE_SECONDS).coerceAtLeast(0.0)
    val outgoingStart =
        outgoing.downbeats.lastOrNull { it <= latest }
            ?: outgoing.beats.lastOrNull { it <= latest }
            ?: latest
    val incomingStart = incoming.downbeats.firstOrNull { it >= 0.0 } ?: 0.0
    return MixingTransitionSpec(
        outgoingStartMs = ((outgoingOffsetSeconds + outgoingStart) * 1000).roundToLong(),
        incomingStartMs = ((incomingOffsetSeconds + incomingStart) * 1000).roundToLong(),
        bars = bars,
    )
}

/** A song's tempo and beat positions in seconds, on the clock of the audio window a blend renders from. */
class MixTempo(
    val bpm: Double?,
    val beats: DoubleArray,
    val downbeats: DoubleArray,
)

internal fun LocalSongAnalysis.toTempo() =
    MixTempo(
        audio.bpm.takeIf { it.isFinite() && it > 0.0 },
        audio.beats.map { it.seconds }.toDoubleArray(),
        audio.downbeatSeconds.toDoubleArray(),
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

private const val BASS_CROSSOVER_HZ = 160.0

/** Two cascaded one-pole filters; `x - low(x)` is the complementary high band, so the bands sum back exactly. */
private class BassSplitter(
    sampleRate: Int,
) {
    private val coefficient = (1.0 - exp(-2.0 * PI * BASS_CROSSOVER_HZ / sampleRate)).toFloat()
    private val state = FloatArray(4)

    /** Returns the low band of [input] on [channel] (0 or 1). */
    fun low(
        channel: Int,
        input: Float,
    ): Float {
        state[2 * channel] += coefficient * (input - state[2 * channel])
        state[2 * channel + 1] += coefficient * (state[2 * channel] - state[2 * channel + 1])
        return state[2 * channel + 1]
    }
}

/**
 * DJ-style blend written as S16LE stereo for the player's PCM path. The cross-fade is held at each
 * end and equal-power in the middle; the bass changes hands once, mid-blend, instead of stacking both
 * songs' low end. The incoming song starts at level [incomingStartGain] (matching the outgoing song's
 * loudness) and eases to [incomingGain], its normal level, which is where the real track takes over.
 */
internal fun writeMix(
    readOutgoing: (Long, Int) -> FloatArray,
    readIncoming: (Long, Int) -> FloatArray,
    sampleRate: Int,
    startFrame: Long,
    endFrame: Long,
    fadeStartSeconds: Double,
    fadeEndSeconds: Double,
    incomingGain: Float,
    output: File,
    isCancelled: () -> Boolean,
    incomingStartGain: Float = incomingGain,
    automation: MixAutomation? = null,
    outgoingBpm: Double? = null,
) {
    if (automation != null) {
        writeAutomatedMix(
            readOutgoing,
            readIncoming,
            sampleRate,
            startFrame,
            endFrame,
            fadeStartSeconds,
            fadeEndSeconds,
            incomingGain,
            incomingStartGain,
            automation,
            outgoingBpm,
            output,
            isCancelled,
        )
        return
    }
    val bytes = ByteBuffer.allocate(BLOCK_FRAMES * 4).order(ByteOrder.LITTLE_ENDIAN)
    val fadeLength = (fadeEndSeconds - fadeStartSeconds).coerceAtLeast(1e-6)
    val bassA = BassSplitter(sampleRate)
    val bassB = BassSplitter(sampleRate)
    val limiter = PeakLimiter(sampleRate)
    val out = FloatArray(2)
    BufferedOutputStream(output.outputStream(), 1 shl 16).use { stream ->
        var frame = startFrame
        while (frame < endFrame) {
            if (isCancelled()) throw MixCancelledException()
            val count = minOf(BLOCK_FRAMES.toLong(), endFrame - frame).toInt()
            val a = readOutgoing(frame, count)
            val b = readIncoming(frame, count)
            bytes.clear()
            for (i in 0 until count) {
                val progress = (((frame + i).toDouble() / sampleRate - fadeStartSeconds) / fadeLength).toFloat()
                val shaped = smoothstep((progress - AUTOMIX_FADE_HOLD) / (1f - 2f * AUTOMIX_FADE_HOLD))
                val (gainA, gainB) = playbackCrossfadeGains(shaped)
                val swapA = 1f - smoothstep((progress - 0.5f) / BASS_SWAP_WIDTH + 0.5f)
                val swapB = 1f - swapA
                val level = incomingStartGain + (incomingGain - incomingStartGain) * smoothstep(progress)
                for (channel in 0..1) {
                    val sa = a[2 * i + channel]
                    val sb = b[2 * i + channel]
                    val lowA = bassA.low(channel, sa)
                    val lowB = bassB.low(channel, sb)
                    out[channel] = (sa - lowA) * gainA + lowA * swapA + ((sb - lowB) * gainB + lowB * swapB) * level
                }
                val limiterGain = limiter.next(maxOf(abs(out[0]), abs(out[1])))
                for (channel in 0..1) bytes.putShort(s16(out[channel] * limiterGain))
            }
            stream.write(bytes.array(), 0, bytes.position())
            frame += count
        }
    }
}

private const val BASS_SWAP_WIDTH = 0.12f

/** Share of Automix's blend at each end where its cross-fade holds still. */
private const val AUTOMIX_FADE_HOLD = 0.2f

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
