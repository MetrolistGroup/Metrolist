package com.metrolist.shared.playback.automix

import com.metrolist.shared.playback.playbackCrossfadeGains
import com.metrolist.shared.utils.Logger
import org.metrolist.beatweave.MixCancelledException
import org.metrolist.beatweave.MixPlan
import org.metrolist.beatweave.PitchStretchEngine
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
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToLong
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
        val analysis = analyzer.analyze(mono22050, cancellationCheck = { if (isCancelled()) throw MixCancelledException() })
        synchronized(this) { analyses[key] = analysis }
        return analysis
    }

    /**
     * Returns null when BeatWeave declines the pair; the caller then keeps the normal gapless
     * transition. The mix lasts to the outgoing song's end. [incomingGain] is the incoming loudness
     * gain relative to the outgoing track's, because the outgoing player's normalization applies to
     * the whole spliced output. [outgoingOffsetSeconds] is where the outgoing window starts on its song.
     */
    fun renderTransition(
        outgoing: LocalSongAnalysis,
        outgoingPcm: FileStereoPcm,
        outgoingOffsetSeconds: Double,
        incoming: LocalSongAnalysis,
        incomingPcm: FileStereoPcm,
        incomingGain: Float,
        output: File,
        isCancelled: () -> Boolean,
        onProgress: (String) -> Unit = {},
    ): AutomixTransition? {
        val rate = outgoingPcm.sampleRate
        val plan = planOutro(outgoing, incoming, outgoingPcm.durationSeconds, rate, isCancelled) ?: return null
        val mix = plan.mixPlan
        val startFrame = floor(mix.startSeconds * rate).toLong()
        val endFrame = floor(outgoingPcm.durationSeconds * rate).toLong().coerceAtMost(outgoingPcm.frameCount)
        if (startFrame <= 0 || startFrame >= endFrame) return null
        val incomingHandoffSeconds = mix.secondSourceTime(endFrame.toDouble() / rate)
        // The incoming window must cover the handoff, since the stretched stem ends there.
        if (incomingHandoffSeconds + HANDOFF_HEADROOM_SECONDS > incomingPcm.durationSeconds) return null
        val stretchSeconds = (incomingHandoffSeconds + STRETCH_MARGIN_SECONDS).coerceAtMost(incomingPcm.durationSeconds)
        val stretchStartedAt = System.nanoTime()
        val prepared =
            try {
                plan.prepare(
                    outgoingPcm,
                    incomingPcm,
                    HandoffStretchEngine(RubberBandEngine(workDirectory), mix, stretchSeconds),
                    isCancelled,
                )
            } catch (error: MixCancelledException) {
                throw error
            } catch (error: Exception) {
                onProgress("beat-matched render failed: $error")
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
            val startGain = levelMatch(readOutgoing, readIncoming, startFrame, blendFrames)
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
            )
            onProgress(
                "mixed ${"%.1f".format(
                    (endFrame - startFrame).toDouble() / rate,
                )} s in ${(System.nanoTime() - mixStartedAt) / 1_000_000} ms",
            )
        } finally {
            prepared.close()
        }
        // The mix is rendered on the outgoing window's clock; report it on the whole track's.
        val offsetFrames = (outgoingOffsetSeconds * rate).roundToLong()
        return AutomixTransition(
            sampleRate = rate,
            startFrame = offsetFrames + startFrame,
            endFrame = offsetFrames + endFrame,
            mixFile = output,
            nextStartMs = (incomingHandoffSeconds * 1000).roundToLong(),
            fadeStartMs = ((outgoingOffsetSeconds + mix.startSeconds) * 1000).roundToLong(),
            fadeEndMs = ((outgoingOffsetSeconds + mix.fadeEndSeconds) * 1000).roundToLong(),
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
) {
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

private const val BLOCK_FRAMES = 4096
private const val LIMITER_CEILING = 0.985f

private class PeakLimiter(
    sampleRate: Int,
) {
    private val release = (1.0 - exp(-1.0 / (0.2 * sampleRate))).toFloat()
    private val attack = (1.0 - exp(-1.0 / (0.0005 * sampleRate))).toFloat()
    private var gain = 1f

    fun next(peak: Float): Float {
        val target = if (peak > LIMITER_CEILING) LIMITER_CEILING / peak else 1f
        gain += (target - gain) * (if (target < gain) attack else release)
        return gain
    }
}

private fun smoothstep(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** A float sample as clipped S16. */
private fun s16(sample: Float): Short = (sample.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
