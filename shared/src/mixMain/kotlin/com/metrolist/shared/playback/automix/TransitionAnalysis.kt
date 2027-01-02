package com.metrolist.shared.playback.automix

import com.metrolist.shared.db.entities.TRANSITION_ANALYSIS_SUFFIX
import com.metrolist.shared.playback.BEATS_PER_BAR
import com.metrolist.shared.playback.EDGE_GAP_SECONDS
import com.metrolist.shared.playback.LOCAL_GRID_SUFFIX
import com.metrolist.shared.playback.TempoFit
import com.metrolist.shared.playback.fitTempo
import org.metrolist.beatweave.learned.BeatThisAnalyzer
import org.metrolist.beatweave.learned.BeatThisBackend
import org.metrolist.beatweave.learned.BeatThisFrontend
import org.metrolist.beatweave.learned.BeatThisFrontend.Companion.BINS
import kotlin.math.abs
import kotlin.math.roundToInt

@Suppress("ArrayInDataClass")
internal data class TransitionPulse(
    val bpm: Double?,
    val confidence: Double,
    val beats: List<Double>,
    val downbeats: List<Double>,
    val detectorId: String,
    val vocals: ByteArray? = null,
)

// Match BeatThisAnalyzer's first and last inputs exactly, including the six context frames.
// The full pass can then reuse both inferences. The FFT needs two extra hops at the cut.
internal const val CHUNK = 1500
internal const val BORDER = 6

private fun BeatThisFrontend.window(
    mono: MonoPcm,
    start: Int,
    checkCancelled: () -> Unit,
): FloatArray {
    val hop = BeatThisFrontend.HOP
    val frames = 1 + mono.size / hop
    val from = (start - 2).coerceAtLeast(0)
    val to = minOf(mono.size, (start + CHUNK + 2) * hop)
    val mel = transform(mono.read(from * hop, to), checkCancelled)
    val input = FloatArray(CHUNK * BINS)
    val skip = (start - from).coerceAtLeast(0) * BINS
    val offset = (-start).coerceAtLeast(0) * BINS
    val count = minOf(frames, start + CHUNK) - start.coerceAtLeast(0)
    mel.values.copyInto(input, offset, skip, skip + count * BINS)
    checkCancelled()
    return input
}

// A saved beat grid only needs the two outer spectrograms to fill in missing vocals.
internal fun MixVocalModel.analyzeVocals(
    mono: MonoPcm,
    checkCancelled: () -> Unit,
): ByteArray {
    val frontend = BeatThisFrontend()
    val frames = 1 + mono.size / BeatThisFrontend.HOP
    val head = frontend.window(mono, -BORDER, checkCancelled)
    val last = if (frames > CHUNK - 2 * BORDER) frontend.window(mono, frames - CHUNK + BORDER, checkCancelled) else null
    return envelope(head, last, mono.size, checkCancelled)
}

internal suspend fun BeatThisBackend.transitionPulse(
    mono: MonoPcm,
    barModel: MixBarModel?,
    checkCancelled: () -> Unit,
): TransitionPulse? {
    val duration = mono.size.toDouble() / AUTOMIX_ANALYSIS_SAMPLE_RATE
    val frontend = BeatThisFrontend()

    val hop = BeatThisFrontend.HOP
    val frames = 1 + mono.size / hop
    val step = hop.toDouble() / AUTOMIX_ANALYSIS_SAMPLE_RATE

    val windows = VocalWindows(this)

    fun edge(
        tail: Boolean,
        inner: Boolean = false,
    ): Pair<List<Double>, List<Double>> {
        val shift = if (inner) CHUNK - 2 * BORDER else 0
        val start = if (tail) frames - CHUNK + BORDER - shift else shift - BORDER
        val input = frontend.window(mono, start, checkCancelled)
        val backend = if (inner) this else windows
        val logits = backend.infer(input, CHUNK)
        val (peaks, downbeats) = BeatThisAnalyzer.postprocess(logits)
        val beats = peaks.map { it.seconds }
        val bars = barModel?.refine(logits, beats, downbeats) ?: downbeats
        checkCancelled()
        val origin = start * step
        val range = origin + 0.5..origin + 29.5
        return beats.map { origin + it }.filter { it in range } to bars.map { origin + it }.filter { it in range }
    }

    val detector = if (barModel == null) modelId else "$modelId+bars1"
    val pulse = transitionPulse(duration, edge(false), edge(true), detector) { edge(it, inner = true) } ?: return null
    return pulse.copy(vocals = windows.envelope(mono.size, checkCancelled))
}

internal fun transitionPulse(
    duration: Double,
    head: Pair<List<Double>, List<Double>>,
    tail: Pair<List<Double>, List<Double>>,
    modelId: String,
    inner: (Boolean) -> Pair<List<Double>, List<Double>>? = { null },
): TransitionPulse? {
    fun central(
        points: Pair<List<Double>, List<Double>>,
        range: ClosedFloatingPointRange<Double>,
    ) = points.first.filter { it in range } to points.second.filter { it in range }

    // Retain the strict whole-song fit when both ends really share a clock.
    val intro = central(head, 11.0..29.0)
    val outro = central(tail, duration - 29..duration - 11)
    commonPulse(duration, intro, outro, modelId)?.let { return it }

    // An edit near the start or fade can shift the phase. Try the stable part of the same block first.
    val a = localPulse(central(head, 3.0..29.0)) ?: localPulse(intro) ?: inner(false)?.let(::localPulse) ?: return null
    val b = localPulse(central(tail, duration - 29..duration - 3)) ?: localPulse(outro) ?: inner(true)?.let(::localPulse) ?: return null
    if (a.beats.last() >= b.beats.first() - EDGE_GAP_SECONDS) return null
    val label = if (a.support >= b.support) a else b
    return TransitionPulse(
        label.fit.bpm,
        minOf(a.fit.agreement, b.fit.agreement),
        a.beats + b.beats,
        a.bars + b.bars,
        modelId + LOCAL_GRID_SUFFIX,
    )
}

private class LocalPulse(
    val fit: TempoFit,
    val beats: List<Double>,
    val bars: List<Double>,
    val support: Double,
)

/** Extra subdivisions should not move a live drummer's pulse or disqualify the other end of the song. */
private fun localPulse(points: Pair<List<Double>, List<Double>>): LocalPulse? {
    val (times, downbeats) = points
    if (times.size < 12) return null
    val spans = times.windowed(3).map { it.last() - it.first() }.sorted()
    val estimate = 120 / spans[spans.size / 2]
    if (estimate !in 45.0..240.0) return null
    val initial = fitTempo(times.toDoubleArray(), estimate)?.takeIf { it.steady } ?: return null
    val anchors =
        times.filter {
            val beat = (it - initial.phase) * initial.bpm / 60
            abs(beat - beat.roundToInt()) <= 0.2
        }
    if (anchors.size < 12 || anchors.last() - anchors.first() < 10) return null
    val fit = fitTempo(anchors.toDoubleArray(), initial.bpm)?.takeIf { it.agreement >= 0.85 } ?: return null
    val period = 60 / fit.bpm

    fun slot(time: Double) = ((time - fit.phase) / period).roundToInt()
    val first = slot(anchors.first())
    val last = slot(anchors.last())
    val support = anchors.map(::slot).distinct().size
    if (support < (last - first + 1) * 0.6) return null
    val beats = (first..last).map { fit.phase + it * period }
    val bars =
        downbeats
            .map(::slot)
            .distinct()
            .filter { it in first..last }
            .map { beats[it - first] }
    return LocalPulse(fit, beats, bars, support * period)
}

private fun commonPulse(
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
