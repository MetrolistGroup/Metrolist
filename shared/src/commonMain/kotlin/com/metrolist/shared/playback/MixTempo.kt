package com.metrolist.shared.playback

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Fit once on the song clock. Cutting the audio into windows must never change a beat's position. */
class MixTempo internal constructor(
    estimate: Double?,
    detected: DoubleArray,
    bars: DoubleArray,
    songSeconds: Double,
    internal val partial: Boolean = false,
) {
    // Local grids already contain fitted beats. Smoothing or covering the song would fill the unknown middle.
    private val fit = if (partial) null else fitTempo(detected, estimate)
    val bpm = if (partial) estimate else fit?.bpm
    private val split = if (partial) (1..detected.lastIndex).firstOrNull { detected[it] - detected[it - 1] > EDGE_GAP_SECONDS } else null

    fun edge(outgoing: Boolean): MixTempo {
        val boundary = split ?: return this
        val local = if (outgoing) beats.copyOfRange(boundary, beats.size) else beats.copyOfRange(0, boundary)
        if (local.size < 2) return MixTempo(null, doubleArrayOf(), doubleArrayOf(), 0.0, partial = true)
        val tempo = 60 * local.lastIndex / (local.last() - local.first())
        val meter = downbeats.filter { it in local.first()..local.last() }.toDoubleArray()
        return MixTempo(tempo, local, meter, 0.0, partial = true)
    }

    fun at(seconds: Double): MixTempo? {
        if (!partial) return this
        val local = edge(split != null && seconds >= beats[split] - 0.001)
        return local.takeIf { it.beats.isNotEmpty() && seconds in it.beats.first() - 0.001..it.beats.last() + 0.001 }
    }

    val beats by lazy {
        if (fit == null || detected.size < 4) return@lazy detected
        val grid = if (fit.steady) fit.localBeats(detected) else fillGaps(detected, 60 / fit.bpm)
        // Two centred averages give a triangular window. The 20 ms detector steps shouldn't modulate playback speed.
        coverSong(if (fit.steady) smooth(smooth(grid)) else followTempo(grid), songSeconds)
    }

    val downbeats by lazy {
        if (partial || beats.isEmpty()) return@lazy bars
        val indices = bars.map { nearestIndex(beats, it) }.distinct()
        // Offbeat detections can land on either side of a beat. Only restore bars when the meter is unambiguous.
        if (fit?.steady == true && indices.size >= BEATS_PER_BAR) {
            val votes = IntArray(BEATS_PER_BAR)
            for (index in indices) votes[index % BEATS_PER_BAR]++
            val first = votes.indices.maxBy { votes[it] }
            if (votes[first] >= indices.size * 0.8) return@lazy beats.filterIndexed { i, _ -> i % BEATS_PER_BAR == first }.toDoubleArray()
        }
        val gaps = indices.zipWithNext { a, b -> b - a }
        if (gaps.count { it == BEATS_PER_BAR } * 2 <= gaps.size) return@lazy DoubleArray(indices.size) { beats[indices[it]] }
        // A song in four that also reports half bars, as over a slowing outro, keeps its whole ones.
        var last = -BEATS_PER_BAR
        val whole = indices.filter { index -> (index - last >= BEATS_PER_BAR).also { if (it) last = index } }
        DoubleArray(whole.size) { beats[whole[it]] }
    }
}

internal class TempoFit(
    val bpm: Double,
    val phase: Double,
    val agreement: Double,
) {
    val steady get() = agreement >= 0.65
}

/**
 * Maximize phase agreement near the detector's estimate. A missing beat doesn't shift later beat numbers,
 * and a section tracked on the offbeat votes against the pulse without biasing its period.
 */
internal fun fitTempo(
    beats: DoubleArray,
    estimate: Double?,
): TempoFit? {
    if (estimate == null || !estimate.isFinite() || estimate <= 0) return null
    if (beats.size < 4) return TempoFit(estimate, 0.0, 0.0)
    val span = beats.last() - beats.first()
    // Corrupt or sparse timestamps must not size a search or a reconstructed grid.
    if (span * estimate / 60 !in 1.0..beats.size * 4.0 || (1..beats.lastIndex).any { beats[it] <= beats[it - 1] }) return null
    if (beats.size < 8) return TempoFit(estimate, 0.0, 0.0)
    // Start a quarter of a beat apart over the track, then zoom in on the strongest peak.
    val samples = if (beats.size <= 1024) beats else DoubleArray(1024) { beats[(it.toLong() * beats.size / 1024).toInt()] }
    var step = 60 / (4 * span)
    var radius = ceil(estimate * 0.02 / step).toInt()
    var best = TempoFit(estimate, 0.0, 0.0)
    repeat(3) {
        val center = best.bpm
        for (i in -radius..radius) {
            val bpm = center + i * step
            val frequency = 2 * PI * bpm / 60
            var x = 0.0
            var y = 0.0
            for (beat in samples) {
                x += cos(beat * frequency)
                y += sin(beat * frequency)
            }
            val agreement = sqrt(x * x + y * y) / samples.size
            if (agreement > best.agreement) best = TempoFit(bpm, atan2(y, x) / frequency, agreement)
        }
        step /= 8
        radius = 5
    }
    return best
}

/** Use the fitted pulse to number beats across gaps and half-beat slips, but take the phase from nearby beats. */
private fun TempoFit.localBeats(times: DoubleArray): DoubleArray {
    val period = 60 / bpm

    fun slot(time: Double) = round((time - phase) / period)

    fun offset(time: Double) = time - phase - slot(time) * period
    val first = slot(times.first())
    val anchors = times.filter { abs(offset(it)) < period / 5 }
    val offsets = DoubleArray(anchors.size) { offset(anchors[it]) }
    // A local median over eight bars either side rejects short bursts of late onsets in quiet passages.
    val width = minOf(offsets.size, 2 * 8 * BEATS_PER_BAR + 1)
    val local = DoubleArray(width)
    var next = 0
    return DoubleArray((slot(times.last()) - first).toInt() + 1) { index ->
        val beat = first + index
        while (next < anchors.size && slot(anchors[next]) < beat) next++
        val start = (next - width / 2).coerceIn(0, offsets.size - width)
        offsets.copyInto(local, startIndex = start, endIndex = start + width)
        local.sort()
        phase + beat * period + local[width / 2]
    }
}

/** With a changing tempo keep the measured clock, interpolating only missing beats between its anchors. */
private fun fillGaps(
    times: DoubleArray,
    period: Double,
): DoubleArray =
    buildList {
        add(times.first())
        for (i in 1..times.lastIndex) {
            val gap = times[i] - times[i - 1]
            val count = (gap / period).roundToInt().coerceAtLeast(1)
            for (j in 1 until count) add(times[i - 1] + gap * j / count)
            add(times[i])
        }
    }.toDoubleArray()

/**
 * Trackers stop where the drums do, often well before the song ends. The pulse goes on at the tempo it had there, so a
 * blend that reaches into the intro or outro stays matched.
 */
private fun coverSong(
    times: DoubleArray,
    songSeconds: Double,
): DoubleArray {
    val span = minOf(4 * BEATS_PER_BAR, times.lastIndex)
    val head = (times[span] - times.first()) / span
    val tail = (times.last() - times[times.lastIndex - span]) / span
    val before = (times.first() / head).toInt().coerceAtLeast(0)
    val after = ((songSeconds - times.last()) / tail).toInt().coerceAtLeast(0)
    return DoubleArray(before + times.size + after) {
        val index = it - before
        when {
            index < 0 -> times.first() + index * head
            index > times.lastIndex -> times.last() + (index - times.lastIndex) * tail
            else -> times[index]
        }
    }
}

/** Wide averages round off a tempo change and leave its beats early or late, so there the pulse follows nearby beats instead. */
private fun followTempo(times: DoubleArray): DoubleArray {
    val wide = smooth(smooth(times))
    val near = smooth(times, reach = 2)
    return DoubleArray(times.size) { i ->
        val around = maxOf(0, i - BEATS_PER_BAR)..minOf(times.lastIndex, i + BEATS_PER_BAR)
        val away = abs(around.sumOf { near[it] - wide[it] } / around.count())
        val weight = ((away - 0.04) / 0.04).coerceIn(0.0, 1.0)
        wide[i] + (near[i] - wide[i]) * weight
    }
}

private fun smooth(
    times: DoubleArray,
    reach: Int = 2 * BEATS_PER_BAR,
): DoubleArray {
    val radius = minOf(reach, times.lastIndex)
    val last = times.lastIndex
    val head = (times[radius] - times.first()) / radius
    val tail = (times.last() - times[last - radius]) / radius
    return DoubleArray(times.size) { i ->
        var sum = 0.0
        for (j in i - radius..i + radius) {
            sum +=
                when {
                    j < 0 -> times.first() + j * head
                    j > last -> times.last() + (j - last) * tail
                    else -> times[j]
                }
        }
        sum / (2 * radius + 1)
    }
}
