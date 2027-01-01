package com.metrolist.shared.playback.automix

import com.metrolist.shared.playback.mix.smoothStep
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToLong
import kotlin.math.sqrt

private const val GRAIN_SECONDS = 0.04

// The full search spans a cycle down to 40 Hz.
private const val SEEK_SECONDS = 0.013
private const val LAG_STEP = 8

/**
 * Plays stereo audio along the mapping given by [sourceFrame] without changing its pitch (WSOLA).
 * Each grain starts near the mapped position that best continues the previous grain. Output starts at [origin].
 */
internal class TimeStretch(
    private val sampleRate: Int,
    private val origin: Long,
    private val end: Long,
    private val handoffStart: Long,
    private val sourceFrame: (Long) -> Long,
    private val source: (Long, Int) -> FloatArray,
) {
    private val hop = (sampleRate * GRAIN_SECONDS / 2).toInt()
    private val freeRun = (sampleRate * 0.006).toInt()
    private val seek = (sampleRate * SEEK_SECONDS).toInt()

    // Reserve twice the handoff length for the player's sub-millisecond seek correction.
    private val settle = origin + (handoffStart - origin - 2 * (end - handoffStart)).coerceAtLeast(0) / hop * hop
    private var correction = 0
    var nextStartMs: Long? = null
        private set

    // A periodic Hann window, which sums to one at half overlap.
    private val window = FloatArray(hop * 2) { (0.5 - 0.5 * cos(PI * it / hop)).toFloat() }
    private val tail = FloatArray(hop * 2)
    private val ready = FloatArray(hop * 2)
    private var used = hop
    private var frame = origin
    private var cursor = sourceFrame(origin)

    /** Writes the next [frames] frames into [output] from its frame [offset]. */
    fun read(
        output: FloatArray,
        offset: Int,
        frames: Int,
    ) {
        var done = 0
        while (done < frames) {
            if (used == hop) {
                if (frame >= settle) finish() else produce()
                frame += hop
                used = 0
            }
            val count = minOf(frames - done, hop - used)
            ready.copyInto(output, (offset + done) * 2, used * 2, (used + count) * 2)
            used += count
            done += count
        }
    }

    private fun produce() {
        val start = if (frame == origin) cursor else continuation(sourceFrame(frame))
        val grain = source(start, hop * 2)
        for (i in 0 until hop * 2) {
            // Nothing overlaps the first grain's start, so it isn't faded in.
            val rise = if (frame == origin) 1f else window[i / 2]
            ready[i] = tail[i] + grain[i] * rise
            tail[i] = grain[hop * 2 + i] * window[hop + i / 2]
        }
        cursor = start + hop
    }

    // Follow the last grain into the seek point so the dry fade never mixes two different positions.
    private fun finish() {
        val start = cursor
        cursor += hop
        if (frame == settle) {
            val resume = start + end - frame
            val ms = (resume * 1000.0 / sampleRate).roundToLong()
            nextStartMs = ms
            correction = ((ms * sampleRate / 1000.0).roundToLong() - resume).toInt()
        }
        if (correction == 0 || frame >= handoffStart || settle == origin) {
            source(start + correction, hop).copyInto(ready)
            return
        }

        // Read four frames around each fractional position for cubic interpolation.
        val pad = 1 - minOf(0, correction)
        val samples = source(start - pad, hop + abs(correction) + 3)
        for (i in 0 until hop) {
            val shift = correction * smoothStep((frame + i - settle).toFloat() / (handoffStart - settle))
            val whole = floor(shift).toInt()
            val t = shift - whole
            for (channel in 0..1) {
                val j = (pad + i + whole) * 2 + channel
                val a = samples[j - 2]
                val b = samples[j]
                val c = samples[j + 2]
                val d = samples[j + 4]
                ready[2 * i + channel] = b + 0.5f * t * (c - a + t * (2 * a - 5 * b + 4 * c - d + t * (3 * b - a - 3 * c + d)))
            }
        }
    }

    /** The grain start near [ideal] whose audio best matches what would follow the previous grain. */
    private fun continuation(ideal: Long): Long {
        // Correct small drift before a sharp attack can force us to defer the next jump.
        val distance = abs(cursor - ideal)
        if (distance <= freeRun) return cursor
        val around = source(ideal - seek, hop + seek * 2)
        // Defer a jump across a sharp attack, but keep the timing error within one hop.
        if (distance <= hop && hasAttack(around)) return cursor
        val wanted = source(cursor, hop)
        var best = seek
        var bestScore = -Float.MAX_VALUE

        fun consider(lag: Int) {
            var product = 0f
            var energy = 1e-9f
            var i = 0
            while (i < hop) {
                val j = 2 * (lag + i)
                val left = around[j]
                val right = around[j + 1]
                product += wanted[2 * i] * left + wanted[2 * i + 1] * right
                energy += left * left + right * right
                // A single stride can sample only zero crossings of a sustained tone.
                i += if (i < hop / 2) 7 else 9
            }
            // Prefer a closer grain when its correlation is within one percent of continuing.
            val correlation = product / sqrt(energy)
            val score = correlation - abs(correlation) * 0.01f * abs(lag - seek) / seek
            if (score > bestScore || (score == bestScore && abs(lag - seek) < abs(best - seek))) {
                bestScore = score
                best = lag
            }
        }
        // The coarse search can skip the exact continuation, especially on high frequencies.
        if (distance <= seek) consider(seek + (cursor - ideal).toInt())
        val radius = minOf(seek.toLong(), distance).toInt()
        for (lag in seek - radius..seek + radius step LAG_STEP) consider(lag)
        for (lag in maxOf(0, best - LAG_STEP + 1)..minOf(seek * 2, best + LAG_STEP - 1)) consider(lag)
        return ideal - seek + best
    }

    private fun hasAttack(samples: FloatArray): Boolean {
        var peak = 0f
        var energy = 0f
        for (i in 2 until samples.size step 2) {
            val left = samples[i] - samples[i - 2]
            val right = samples[i + 1] - samples[i - 1]
            val change = left * left + right * right
            peak = maxOf(peak, change)
            energy += change
        }
        // A sample-to-sample change over six times the RMS change stands out from sustained sound.
        return peak * (samples.size / 2 - 1) > 36 * energy
    }
}
