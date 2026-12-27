package com.metrolist.shared.playback.automix

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

private const val GRAIN_SECONDS = 0.04
private const val SEEK_SECONDS = 0.003
private const val LAG_STEP = 2
private const val COMPARE_STEP = 8

/**
 * Plays stereo audio along the mapping given by [sourceFrame] without changing its pitch (WSOLA).
 * Each grain starts near the mapped position that best continues the previous grain. Output starts at [origin].
 */
internal class TimeStretch(
    sampleRate: Int,
    private val origin: Long,
    private val sourceFrame: (Long) -> Long,
    private val source: (Long, Int) -> FloatArray,
) {
    private val hop = (sampleRate * GRAIN_SECONDS / 2).toInt()
    private val seek = (sampleRate * SEEK_SECONDS).toInt()

    // A periodic Hann window, which sums to one at half overlap.
    private val window = FloatArray(hop * 2) { (0.5 - 0.5 * cos(PI * it / hop)).toFloat() }
    private val tail = FloatArray(hop * 2)
    private val ready = FloatArray(hop * 2)
    private var used = hop
    private var grains = 0L
    private var previous = 0L

    /** Writes the next [frames] frames into [output] from its frame [offset]. */
    fun read(
        output: FloatArray,
        offset: Int,
        frames: Int,
    ) {
        var done = 0
        while (done < frames) {
            if (used == hop) produce()
            val count = minOf(frames - done, hop - used)
            ready.copyInto(output, (offset + done) * 2, used * 2, (used + count) * 2)
            used += count
            done += count
        }
    }

    private fun produce() {
        val ideal = sourceFrame(origin + grains * hop)
        val start = if (grains == 0L) ideal else continuation(ideal)
        val grain = source(start, hop * 2)
        for (i in 0 until hop * 2) {
            // Nothing overlaps the first grain's start, so it isn't faded in.
            val rise = if (grains == 0L) 1f else window[i / 2]
            ready[i] = tail[i] + grain[i] * rise
            tail[i] = grain[hop * 2 + i] * window[hop + i / 2]
        }
        previous = start
        grains++
        used = 0
    }

    /** The grain start near [ideal] whose audio best matches what would follow the previous grain. */
    private fun continuation(ideal: Long): Long {
        // The exact continuation already has perfect correlation when it is in range.
        if (abs(previous + hop - ideal) <= seek) return previous + hop
        val wanted = source(previous + hop, hop)
        val around = source(ideal - seek, hop + seek * 2)
        var best = seek
        var bestScore = -Float.MAX_VALUE
        for (lag in 0..seek * 2 step LAG_STEP) {
            var product = 0f
            var energy = 1e-9f
            for (i in 0 until hop step COMPARE_STEP) {
                val x = wanted[2 * i] + wanted[2 * i + 1]
                val y = around[2 * (lag + i)] + around[2 * (lag + i) + 1]
                product += x * y
                energy += y * y
            }
            val score = product / sqrt(energy)
            if (score > bestScore) {
                bestScore = score
                best = lag
            }
        }
        return ideal - seek + best
    }
}
