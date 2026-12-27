package com.metrolist.shared.playback.automix

import com.metrolist.shared.ui.components.PITCH_CLASSES
import org.metrolist.beatweave.MixCancelledException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// Long enough that a bin is narrower than a semitone from the bottom of the range up.
private const val FRAME = 8192

// Frames sit side by side. Overlapping them doubled the work and gave the same keys.
private const val HOP = FRAME
private const val MIN_HZ = 100.0
private const val MAX_HZ = 2000.0

// Temperley's key profiles, from the tonic up.
private val MAJOR_PROFILE = doubleArrayOf(.748, .06, .488, .082, .67, .46, .096, .715, .104, .366, .057, .4)
private val MINOR_PROFILE = doubleArrayOf(.712, .084, .474, .618, .049, .46, .105, .747, .404, .067, .133, .33)

/**
 * The key of a mono signal, from its spectral peaks alone: the song's own tuning is removed and every frame counts the same.
 * Returns the key as "A minor" / "C# major" with how well the song's pitch classes correlate with it (0..1), or null for a
 * signal without pitched content.
 */
internal fun detectKey(
    mono: MonoPcm,
    sampleRate: Int,
    isCancelled: () -> Boolean = { false },
): Pair<String, Double>? {
    val window = DoubleArray(FRAME) { 0.5 - 0.5 * cos(2 * PI * it / (FRAME - 1)) }
    val cosines = DoubleArray(FRAME / 2) { cos(-2 * PI * it / FRAME) }
    val sines = DoubleArray(FRAME / 2) { sin(-2 * PI * it / FRAME) }
    val real = DoubleArray(FRAME)
    val imaginary = DoubleArray(FRAME)
    val magnitudes = DoubleArray(FRAME / 2 + 1)
    val lowBin = (MIN_HZ * FRAME / sampleRate).toInt()
    val highBin = (MAX_HZ * FRAME / sampleRate).toInt()
    // Pitches and weights of each frame's peaks.
    val frames = ArrayList<Pair<DoubleArray, DoubleArray>>()
    var tuningReal = 0.0
    var tuningImaginary = 0.0
    val pitches = DoubleArray(highBin - lowBin)
    val weights = DoubleArray(highBin - lowBin)
    val frameCount = if (mono.size < FRAME) 0 else (mono.size - FRAME) / HOP + 1
    for (frame in 0 until frameCount) {
        // One complex transform carries two real frames, which halves the work.
        val second = frame % 2 == 1
        if (!second) {
            if (isCancelled()) throw MixCancelledException()
            val start = frame * HOP
            for (i in 0 until FRAME) real[i] = mono[start + i] * window[i]
            if (frame + 1 < frameCount) {
                for (i in 0 until FRAME) imaginary[i] = mono[start + HOP + i] * window[i]
            } else {
                imaginary.fill(0.0)
            }
            fft(real, imaginary, cosines, sines)
        }
        val loudest = splitMagnitudes(real, imaginary, second, magnitudes)
        if (!loudest.isFinite()) continue
        var count = 0
        for (bin in lowBin until highBin) {
            val below = magnitudes[bin - 1]
            val peak = magnitudes[bin]
            val above = magnitudes[bin + 1]
            if (peak <= below || peak < above || peak <= 0.02 * loudest + 1e-6) continue
            val a = ln(below + 1e-9)
            val b = ln(peak + 1e-9)
            val c = ln(above + 1e-9)
            val curvature = a - 2 * b + c
            if (curvature >= 0.0) continue
            val offset = (0.5 * (a - c) / curvature).coerceIn(-0.5, 0.5)
            // In semitones, MIDI numbering, so a whole number mod 12 is the pitch class from C.
            val pitch = 69 + 12 * log2((bin + offset) * sampleRate / FRAME / 440)
            val weight = sqrt(peak)
            tuningReal += weight * cos(2 * PI * pitch)
            tuningImaginary += weight * sin(2 * PI * pitch)
            pitches[count] = pitch
            weights[count] = weight
            count++
        }
        if (count > 0) frames += pitches.copyOf(count) to weights.copyOf(count)
    }

    val tuning = atan2(tuningImaginary, tuningReal) / (2 * PI)
    val chroma = DoubleArray(12)
    val frameChroma = DoubleArray(12)
    for ((framePitches, frameWeights) in frames) {
        frameChroma.fill(0.0)
        for (i in framePitches.indices) {
            val pitch = framePitches[i] - tuning
            val note = pitch.roundToInt()
            // A peak halfway between two notes says nothing about either.
            frameChroma[note.mod(12)] += frameWeights[i] * max(0.0, 1 - 2 * abs(pitch - note))
        }
        val total = frameChroma.sum()
        if (total > 0) for (i in 0 until 12) chroma[i] += frameChroma[i] / total
    }
    if (chroma.all { it == 0.0 }) return null

    var best: Pair<String, Double>? = null
    for (tonic in 0 until 12) {
        for ((profile, mode) in listOf(MAJOR_PROFILE to "major", MINOR_PROFILE to "minor")) {
            val score = correlation(DoubleArray(12) { profile[(it - tonic).mod(12)] }, chroma)
            if (best == null || score > best.second) best = "${PITCH_CLASSES[tonic]} $mode" to score
        }
    }
    return best?.let { it.first to it.second.coerceIn(0.0, 1.0) }
}

private fun correlation(
    first: DoubleArray,
    second: DoubleArray,
): Double {
    val firstMean = first.average()
    val secondMean = second.average()
    var product = 0.0
    var firstSquares = 0.0
    var secondSquares = 0.0
    for (i in first.indices) {
        val x = first[i] - firstMean
        val y = second[i] - secondMean
        product += x * y
        firstSquares += x * x
        secondSquares += y * y
    }
    return product / sqrt(firstSquares * secondSquares + 1e-12)
}

/**
 * The spectrum of the real or, for [second], the imaginary half of a transformed pair of real frames. Returns its loudest bin.
 */
private fun splitMagnitudes(
    real: DoubleArray,
    imaginary: DoubleArray,
    second: Boolean,
    magnitudes: DoubleArray,
): Double {
    val sign = if (second) -1 else 1
    var loudest = 0.0
    for (i in magnitudes.indices) {
        val mirror = (FRAME - i) % FRAME
        val x = real[i] + sign * real[mirror]
        val y = imaginary[i] - sign * imaginary[mirror]
        magnitudes[i] = sqrt(x * x + y * y) / 2
        loudest = max(loudest, magnitudes[i])
    }
    return loudest
}

/** In-place radix-2 FFT; the size is a power of two and [cosines] / [sines] hold its first half of twiddles. */
private fun fft(
    real: DoubleArray,
    imaginary: DoubleArray,
    cosines: DoubleArray,
    sines: DoubleArray,
) {
    val size = real.size
    var reversed = 0
    for (i in 1 until size) {
        var bit = size shr 1
        while (reversed and bit != 0) {
            reversed = reversed xor bit
            bit = bit shr 1
        }
        reversed = reversed or bit
        if (i < reversed) {
            real[i] = real[reversed].also { real[reversed] = real[i] }
            imaginary[i] = imaginary[reversed].also { imaginary[reversed] = imaginary[i] }
        }
    }
    var length = 2
    while (length <= size) {
        val half = length / 2
        val stride = size / length
        for (start in 0 until size step length) {
            for (k in 0 until half) {
                val low = start + k
                val high = low + half
                val cosine = cosines[k * stride]
                val sine = sines[k * stride]
                val x = real[high] * cosine - imaginary[high] * sine
                val y = real[high] * sine + imaginary[high] * cosine
                real[high] = real[low] - x
                imaginary[high] = imaginary[low] - y
                real[low] += x
                imaginary[low] += y
            }
        }
        length *= 2
    }
}
