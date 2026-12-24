package com.metrolist.shared.playback.automix

import com.metrolist.shared.db.entities.TRANSITION_ANALYSIS_SUFFIX
import com.metrolist.shared.playback.BEATS_PER_BAR
import com.metrolist.shared.playback.TempoFit
import com.metrolist.shared.playback.fitTempo
import org.metrolist.beatweave.learned.BeatThisAnalyzer
import org.metrolist.beatweave.learned.BeatThisBackend
import org.metrolist.beatweave.learned.BeatThisFrontend
import org.metrolist.beatweave.learned.BeatThisFrontend.Companion.BINS
import kotlin.math.abs
import kotlin.math.roundToInt

internal class TransitionPulse(
    val bpm: Double?,
    val confidence: Double,
    val beats: List<Double>,
    val downbeats: List<Double>,
    val detectorId: String,
)

// Match BeatThisAnalyzer's first and last inputs exactly, including the six context frames.
// The full pass can then reuse both inferences. The FFT needs two extra hops at the cut.
private const val CHUNK = 1500
private const val BORDER = 6

internal fun BeatThisBackend.transitionPulse(
    mono: FloatArray,
    checkCancelled: () -> Unit,
): TransitionPulse? {
    val duration = mono.size.toDouble() / AUTOMIX_ANALYSIS_SAMPLE_RATE
    if (duration <= 60) return null
    val frontend = BeatThisFrontend()

    fun edge(tail: Boolean): Pair<List<Double>, List<Double>> {
        val count = CHUNK - BORDER
        val start = if (tail) 1 + mono.size / BeatThisFrontend.HOP - count else 0
        val from = (start - 2).coerceAtLeast(0)
        val to = if (tail) mono.size else (count + 2) * BeatThisFrontend.HOP
        val mel = frontend.transform(mono.copyOfRange(from * BeatThisFrontend.HOP, to), checkCancelled)
        val input = FloatArray(CHUNK * BINS)
        val offset = if (tail) 0 else BORDER
        val skip = (start - from) * BINS
        mel.values.copyInto(input, offset * BINS, skip, skip + count * BINS)
        val (beats, bars) = BeatThisAnalyzer.postprocess(infer(input, CHUNK))
        checkCancelled()
        val origin = (start - offset) * BeatThisFrontend.HOP.toDouble() / AUTOMIX_ANALYSIS_SAMPLE_RATE
        // Ignore padding, and the very start and fade where detectors often follow a different subdivision.
        val range = if (tail) duration - 29..duration - 11 else 11.0..29.0
        return beats.map { origin + it.seconds }.filter { it in range } to bars.map { origin + it }.filter { it in range }
    }

    return transitionPulse(duration, edge(false), edge(true), modelId)
}

internal fun transitionPulse(
    duration: Double,
    head: Pair<List<Double>, List<Double>>,
    tail: Pair<List<Double>, List<Double>>,
    modelId: String,
): TransitionPulse? {
    fun fit(times: List<Double>): TempoFit? {
        if (times.size < 16 || times.last() - times.first() < 12) return null
        val spans = times.windowed(9).map { it.last() - it.first() }.sorted()
        val estimate = 480 / spans[spans.size / 2]
        val fit = fitTempo(times.toDoubleArray(), estimate) ?: return null
        return fit.takeIf { fit.agreement >= 0.9 }
    }

    val a = fit(head.first) ?: return null
    val b = fit(tail.first) ?: return null
    val period = 120 / (a.bpm + b.bpm)
    // Count beats with the independent local estimates before fitting a common clock. A search across
    // the gap alone can "fix" a half-beat disagreement simply by changing the tempo.
    val times = head.first + tail.first
    val first = times.first()
    val slots = times.map { ((it - first) / period).roundToInt() }
    if ((1..slots.lastIndex).any { slots[it] <= slots[it - 1] }) return null
    if (abs(a.bpm - b.bpm) * (times.last() - first) / 60 > 0.5) return null
    if (times.indices.any { abs((times[it] - first) / period - slots[it]) > 0.2 }) return null
    val mean = slots.average()
    val center = times.average()
    val step = slots.indices.sumOf { (slots[it] - mean) * (times[it] - center) } / slots.sumOf { (it - mean) * (it - mean) }
    val phase = center - mean * step
    if (times.indices.any { abs(times[it] - phase - slots[it] * step) > 0.05 }) return null

    fun barOffset(bars: List<Double>): Int? {
        if (bars.size < 3) return null
        val votes = bars.groupingBy { ((it - phase) / step).roundToInt().mod(BEATS_PER_BAR) }.eachCount()
        return votes.keys.firstOrNull { votes.getValue(it) * 2 > bars.size }
    }
    val bar = barOffset(head.second) ?: return null
    if (barOffset(tail.second) != bar) return null
    val start = -(phase / step).toInt()
    val beats = (start..((duration - phase) / step).toInt()).map { phase + it * step }
    val downbeats = beats.filterIndexed { i, _ -> (start + i).mod(BEATS_PER_BAR) == bar }
    return TransitionPulse(60 / step, minOf(a.agreement, b.agreement), beats, downbeats, modelId + TRANSITION_ANALYSIS_SUFFIX)
}
