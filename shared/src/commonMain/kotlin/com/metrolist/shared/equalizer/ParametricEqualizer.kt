/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.equalizer

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

const val MIN_AUDIO_PREAMP_DB = -12.0
const val MAX_AUDIO_BOOST_DB = 12.0

/** RBJ biquad chain; use one instance per audio pipeline because filter state is not thread-safe. */
class ParametricEqualizer(
    private val sampleRate: Int,
    private val channelCount: Int,
    initialBufferFrames: Int = sampleRate / 10,
) {
    private var profile: EqualizerProfile? = null

    // Per filter: b0, b1, b2, a1, a2 (normalized by a0).
    private var coefficients = emptyArray<DoubleArray>()
    private var appliedBands = emptyList<ParametricEqBand>()

    init {
        require(sampleRate > 0 && channelCount > 0)
    }

    private var activeFilters = IntArray(0)

    // Per filter: x1, x2, y1, y2 for each channel.
    private var state = emptyArray<DoubleArray>()
    private var preampGain = 1.0
    private var peakEnvelope = 0.0
    private var peakHoldFrames = 0
    private var sustainedOverloadRatio = 0.0
    private val peakHoldDuration = (sampleRate * PEAK_HOLD_SECONDS).toInt()
    private val sustainedOverloadDuration = (sampleRate * SUSTAIN_DETECTION_SECONDS).toInt().coerceAtLeast(1)
    private val sustainedOverloadAlpha = 1.0 / sustainedOverloadDuration
    private val releaseDecay = exp(-1.0 / (sampleRate * LIMITER_RELEASE_SECONDS))
    var gainReductionDb = 0.0
        private set
    private var processingBuffer = DoubleArray((initialBufferFrames * channelCount).coerceAtLeast(1))

    fun update(profile: EqualizerProfile?): Boolean {
        if (profile !== this.profile) {
            this.profile = profile
            val bands =
                profile?.bands.orEmpty().filter {
                    it.enabled && it.frequency > 0.0 && it.frequency < sampleRate / 2.0 &&
                        it.gain.isFinite() && it.q.isFinite() && it.q > 0.0
                }
            val previousBands = appliedBands
            val previousCoefficients = coefficients
            val sameTopology =
                bands.size == appliedBands.size &&
                    bands.indices.all { index ->
                        val before = appliedBands[index]
                        val after = bands[index]
                        before.filterType == after.filterType
                    }
            val active = bands.indices.filter { !bands[it].isIdentity() }.toIntArray()
            if (!sameTopology) {
                state = Array(bands.size) { DoubleArray(channelCount * 4) }
            } else {
                // A skipped band's state stopped advancing; restart it rather than replay stale history.
                for (index in active) if (index !in activeFilters) state[index].fill(0.0)
            }
            activeFilters = active
            coefficients =
                bands
                    .mapIndexed { index, band ->
                        if (previousBands.getOrNull(index) == band) previousCoefficients[index] else coefficientsFor(band)
                    }.toTypedArray()
            appliedBands = bands
            preampGain = 10.0.pow((profile?.preamp ?: 0.0) / 20.0)
            sustainedOverloadRatio = 0.0
        }
        return profile != null
    }

    fun process(
        sample: Double,
        channel: Int,
    ): Double {
        var x = sample
        for (i in activeFilters) {
            val c = coefficients[i]
            val s = state[i]
            val o = channel * 4
            val y = c[0] * x + c[1] * s[o] + c[2] * s[o + 1] - c[3] * s[o + 2] - c[4] * s[o + 3]
            s[o + 1] = s[o]
            s[o] = x
            s[o + 3] = s[o + 2]
            s[o + 2] = y
            x = y
        }
        return x * preampGain
    }

    fun responseDb(frequency: Double): Double {
        require(frequency in 0.0..sampleRate / 2.0)
        val w = 2.0 * PI * frequency / sampleRate
        var db = 20.0 * log10(preampGain)
        for (c in coefficients) {
            val realNumerator = c[0] + c[1] * cos(w) + c[2] * cos(2 * w)
            val imaginaryNumerator = c[1] * sin(w) + c[2] * sin(2 * w)
            val realDenominator = 1.0 + c[3] * cos(w) + c[4] * cos(2 * w)
            val imaginaryDenominator = c[3] * sin(w) + c[4] * sin(2 * w)
            db += 10.0 *
                log10(
                    (realNumerator * realNumerator + imaginaryNumerator * imaginaryNumerator) /
                        (realDenominator * realDenominator + imaginaryDenominator * imaginaryDenominator),
                )
        }
        return db
    }

    /** PCM16 cannot overshoot full scale, but an existing limiter hold or release must finish. */
    fun canBypassPcm16(outputGainDb: Double = 0.0): Boolean =
        activeFilters.isEmpty() && preampGain == 1.0 && outputGainDb == 0.0 &&
            peakEnvelope <= LIMITER_CEILING && sustainedOverloadRatio == 0.0

    /** Unity float PCM can bypass DSP when the limiter is idle and every sample stays within full scale. */
    fun canBypassUnityFloat(outputGainDb: Double = 0.0): Boolean = canBypassPcm16(outputGainDb) && peakHoldFrames == 0

    fun processPcm16(
        samples: ShortArray,
        count: Int = samples.size,
        outputGainDb: Double = 0.0,
    ) {
        if (canBypassPcm16(outputGainDb)) return
        val outputGain = 10.0.pow(outputGainDb.coerceIn(MIN_AUDIO_PREAMP_DB, MAX_AUDIO_BOOST_DB) / 20.0)
        val identityConfig = activeFilters.isEmpty() && preampGain == 1.0 && outputGain == 1.0
        if (processingBuffer.size < count) processingBuffer = DoubleArray(count)
        for (i in 0 until count) processingBuffer[i] = samples[i] / 32768.0
        filterBuffer(count)
        limitFrames(count, outputGain, identityConfig)
        for (i in 0 until count) {
            val y = processingBuffer[i] * 32768.0
            samples[i] = y.coerceIn(-32768.0, 32767.0).roundToInt().toShort()
        }
    }

    fun processPcmFloat(
        samples: FloatArray,
        count: Int = samples.size,
        outputGainDb: Double = 0.0,
    ) {
        if (canBypassUnityFloat(outputGainDb)) {
            var inRange = true
            for (i in 0 until count) {
                if (samples[i] !in -1f..1f) {
                    inRange = false
                    break
                }
            }
            if (inRange) {
                gainReductionDb = 0.0
                return
            }
        }
        val outputGain = 10.0.pow(outputGainDb.coerceIn(MIN_AUDIO_PREAMP_DB, MAX_AUDIO_BOOST_DB) / 20.0)
        val identityConfig = activeFilters.isEmpty() && preampGain == 1.0 && outputGain == 1.0
        if (processingBuffer.size < count) processingBuffer = DoubleArray(count)
        for (i in 0 until count) processingBuffer[i] = samples[i].toDouble()
        filterBuffer(count)
        limitFrames(count, outputGain, identityConfig)
        for (i in 0 until count) {
            val y = processingBuffer[i]
            samples[i] = y.coerceIn(-1.0, 1.0).toFloat()
        }
    }

    private fun filterBuffer(count: Int) {
        for (index in activeFilters) {
            val c = coefficients[index]
            val b0 = c[0]
            val b1 = c[1]
            val b2 = c[2]
            val a1 = c[3]
            val a2 = c[4]
            val s = state[index]
            for (channel in 0 until channelCount) {
                val o = channel * 4
                var x1 = s[o]
                var x2 = s[o + 1]
                var y1 = s[o + 2]
                var y2 = s[o + 3]
                var i = channel
                while (i < count) {
                    val x = processingBuffer[i]
                    val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
                    x2 = x1
                    x1 = x
                    y2 = y1
                    y1 = y
                    processingBuffer[i] = y
                    i += channelCount
                }
                s[o] = x1
                s[o + 1] = x2
                s[o + 2] = y1
                s[o + 3] = y2
            }
        }
        if (preampGain != 1.0) for (i in 0 until count) processingBuffer[i] *= preampGain
    }

    private fun limitFrames(
        count: Int,
        outputGain: Double,
        identityConfig: Boolean,
    ) {
        var frameStart = 0
        var lastGain = 1.0
        while (frameStart < count) {
            val frameEnd = minOf(frameStart + channelCount, count)
            var rawPeak = 0.0
            var saturatedPeak = 0.0
            for (i in frameStart until frameEnd) {
                val x = processingBuffer[i] * outputGain
                processingBuffer[i] = x
                rawPeak = maxOf(rawPeak, abs(x))
                saturatedPeak =
                    maxOf(saturatedPeak, abs(if (identityConfig) saturateOvershoot(x) else softClip(x)))
            }
            // A rolling overload fraction spans waveform cycles, so periodic peaks drive limiting without counting isolated transients.
            val overloadTarget =
                if (rawPeak > 1.0 || (!identityConfig && rawPeak > LIMITER_CEILING)) 1.0 else 0.0
            sustainedOverloadRatio += (overloadTarget - sustainedOverloadRatio) * sustainedOverloadAlpha
            if (overloadTarget == 0.0 && sustainedOverloadRatio < LIMITER_STATE_EPSILON) sustainedOverloadRatio = 0.0
            val sustained = sustainedOverloadRatio >= SUSTAINED_OVERLOAD_RATIO
            val peak = if (sustained) rawPeak else saturatedPeak
            // Unity EQ absorbs isolated overshoot continuously. Only sustained overload or a release
            // already in progress changes the gain applied to valid PCM.
            val gain =
                if (identityConfig && !sustained) {
                    limiterGain(LIMITER_CEILING, allowAttack = false)
                } else {
                    limiterGain(peak, allowAttack = true)
                }
            lastGain = gain
            for (i in frameStart until frameEnd) {
                val x = processingBuffer[i] * gain
                processingBuffer[i] = if (identityConfig) saturateOvershoot(x) else softClip(x)
            }
            frameStart = frameEnd
        }
        gainReductionDb = -20.0 * log10(lastGain)
    }

    private fun softClip(sample: Double): Double {
        val magnitude = abs(sample)
        if (magnitude <= SOFT_CLIP_THRESHOLD) return sample
        val diff = magnitude - SOFT_CLIP_THRESHOLD
        val range = 1.0 - SOFT_CLIP_THRESHOLD
        val compressed = SOFT_CLIP_THRESHOLD + range * tanh(diff / range)
        return if (sample < 0.0) -compressed else compressed
    }

    /** Continuous and monotonic at full scale: valid PCM is unchanged and overshoot saturates upward. */
    private fun saturateOvershoot(sample: Double): Double {
        val magnitude = abs(sample)
        if (magnitude <= 1.0) return sample
        val headroom = 1.0 - LIMITER_CEILING
        val compressed = 1.0 + headroom * (1.0 - exp(-(magnitude - 1.0) / headroom))
        return if (sample < 0.0) -compressed else compressed
    }

    private fun limiterGain(
        peak: Double,
        allowAttack: Boolean,
    ): Double {
        if (allowAttack && peak >= peakEnvelope) {
            peakEnvelope = peak
            peakHoldFrames = peakHoldDuration
        } else if (peakHoldFrames > 0) {
            peakHoldFrames--
        } else {
            peakEnvelope = peak + (peakEnvelope - peak) * releaseDecay
            // End the asymptotic release below PCM16 precision so unity processing can sleep.
            if (abs(peakEnvelope - peak) < LIMITER_STATE_EPSILON) peakEnvelope = peak
        }
        // Hold the detected peak across waveform cycles instead of reshaping each sample.
        return if (peakEnvelope > LIMITER_CEILING) LIMITER_CEILING / peakEnvelope else 1.0
    }

    fun reset() {
        state.forEach { it.fill(0.0) }
        peakEnvelope = 0.0
        peakHoldFrames = 0
        sustainedOverloadRatio = 0.0
        gainReductionDb = 0.0
    }

    private fun coefficientsFor(band: ParametricEqBand): DoubleArray {
        val a = 10.0.pow(band.gain / 40.0)
        val w = 2.0 * PI * band.frequency / sampleRate
        val cosW = cos(w)
        val alpha = sin(w) / (2.0 * band.q)
        val shelf = 2.0 * sqrt(a) * alpha
        val (b, aCoeffs) =
            when (band.filterType) {
                FilterType.PK -> {
                    doubleArrayOf(1 + alpha * a, -2 * cosW, 1 - alpha * a) to
                        doubleArrayOf(1 + alpha / a, -2 * cosW, 1 - alpha / a)
                }

                FilterType.LSC -> {
                    doubleArrayOf(
                        a * ((a + 1) - (a - 1) * cosW + shelf),
                        2 * a * ((a - 1) - (a + 1) * cosW),
                        a * ((a + 1) - (a - 1) * cosW - shelf),
                    ) to doubleArrayOf((a + 1) + (a - 1) * cosW + shelf, -2 * ((a - 1) + (a + 1) * cosW), (a + 1) + (a - 1) * cosW - shelf)
                }

                FilterType.HSC -> {
                    doubleArrayOf(
                        a * ((a + 1) + (a - 1) * cosW + shelf),
                        -2 * a * ((a - 1) + (a + 1) * cosW),
                        a * ((a + 1) + (a - 1) * cosW - shelf),
                    ) to doubleArrayOf((a + 1) - (a - 1) * cosW + shelf, 2 * ((a - 1) - (a + 1) * cosW), (a + 1) - (a - 1) * cosW - shelf)
                }

                FilterType.LPQ -> {
                    doubleArrayOf((1 - cosW) / 2, 1 - cosW, (1 - cosW) / 2) to doubleArrayOf(1 + alpha, -2 * cosW, 1 - alpha)
                }

                FilterType.HPQ -> {
                    doubleArrayOf((1 + cosW) / 2, -(1 + cosW), (1 + cosW) / 2) to doubleArrayOf(1 + alpha, -2 * cosW, 1 - alpha)
                }
            }
        val a0 = aCoeffs[0]
        return doubleArrayOf(b[0] / a0, b[1] / a0, b[2] / a0, aCoeffs[1] / a0, aCoeffs[2] / a0)
    }

    private companion object {
        const val LIMITER_CEILING = 0.98
        const val SOFT_CLIP_THRESHOLD = 0.88
        const val SUSTAIN_DETECTION_SECONDS = 0.005
        const val SUSTAINED_OVERLOAD_RATIO = 0.1
        const val PEAK_HOLD_SECONDS = 0.03
        const val LIMITER_RELEASE_SECONDS = 0.10
        const val LIMITER_STATE_EPSILON = 1e-9
    }
}
