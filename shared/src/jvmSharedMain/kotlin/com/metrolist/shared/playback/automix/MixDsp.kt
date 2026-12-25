package com.metrolist.shared.playback.automix

import com.metrolist.shared.playback.mix.AUTO_BASS_HZ
import com.metrolist.shared.playback.mix.Curve
import com.metrolist.shared.playback.mix.MixAutomation
import org.metrolist.beatweave.MixCancelledException
import java.io.BufferedOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

internal const val BLOCK_FRAMES = 4096

/** Controls are re-read every this many frames (under a millisecond); the shortest native ramps span several of these. */
private const val CONTROL_FRAMES = 32
private const val LIMITER_CEILING = 0.985f
private const val BUTTERWORTH_Q = 0.70710677
private const val LOW_CROSSOVER_HZ = 300.0
private const val HIGH_CROSSOVER_HZ = 4000.0

internal fun isNeutral(control: Double) = abs(control - 0.5) < 1e-6

/** The EQ control (0..1, 0.5 neutral) as linear gain: 0 kills the band, 0.5 is unity. */
internal fun eqGain(control: Double): Double {
    val v = control.coerceIn(0.0, 1.0)
    if (v == 0.0) return 0.0
    if (isNeutral(v)) return 1.0
    val db =
        when {
            v < 0.5 -> -3.0 * 2.0.pow(10.0 * (0.5 - v) - 1.0)
            else -> 6.0.pow((10.0 * (v - 0.5) - 1.0) / 4.0)
        }
    return 10.0.pow(db / 20.0) * minOf(1.0, v / 0.02)
}

/** The filter control's cutoff: low-pass below 0.5, high-pass above, null (bypass) at 0.5. */
internal fun filterCutoffHz(control: Double): Pair<Boolean, Int>? {
    val u = control.coerceIn(0.0, 1.0)
    return when {
        abs(u - 0.5) < 1e-4 -> null
        u < 0.5 -> true to (120.0 * 133.333328.pow(2 * u)).toInt()
        else -> false to (20.0 * 450.0.pow(2 * (u - 0.5))).toInt()
    }
}

/** The filter's quality factor along its sweep: 0.707 at the ends, up to 2 in between. */
internal fun filterQ(control: Double): Double {
    val u = control.coerceIn(0.0, 1.0)
    val p = if (u < 0.5) 2 * u else 2 * (u - 0.5)
    if (p <= 0.1) return 0.707
    val z = (p - 0.1) / 0.9
    return if (z < 0.7) {
        0.707 + 1.293 * 0.5 * (1 - cos(PI * z / 0.7))
    } else {
        0.707 + 1.293 * 0.5 * (1 + cos(PI * (z - 0.7) / 0.3))
    }
}

/** Second-order section (RBJ low-/high-pass) with its state for both channels. */
internal class Biquad(
    private val sampleRate: Int,
) {
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0
    private val x1 = DoubleArray(2)
    private val x2 = DoubleArray(2)
    private val y1 = DoubleArray(2)
    private val y2 = DoubleArray(2)

    fun set(
        lowPass: Boolean,
        hz: Double,
        q: Double,
    ) {
        val w = 2 * PI * hz.coerceIn(10.0, sampleRate * 0.45) / sampleRate
        val alpha = sin(w) / (2 * q)
        val c = cos(w)
        val a0 = 1 + alpha
        if (lowPass) {
            b0 = (1 - c) / 2 / a0
            b1 = (1 - c) / a0
        } else {
            b0 = (1 + c) / 2 / a0
            b1 = -(1 + c) / a0
        }
        b2 = b0
        a1 = -2 * c / a0
        a2 = (1 - alpha) / a0
    }

    fun process(
        channel: Int,
        x: Double,
    ): Double {
        val y = b0 * x + b1 * x1[channel] + b2 * x2[channel] - a1 * y1[channel] - a2 * y2[channel]
        x2[channel] = x1[channel]
        x1[channel] = x
        y2[channel] = y1[channel]
        y1[channel] = y
        return y
    }
}

/** Two cascaded sections: a Linkwitz-Riley filter, so complementary bands sum back flat. */
private class Cascade(
    sampleRate: Int,
    lowPass: Boolean,
    hz: Double,
) {
    private val first = Biquad(sampleRate).apply { set(lowPass, hz, BUTTERWORTH_Q) }
    private val second = Biquad(sampleRate).apply { set(lowPass, hz, BUTTERWORTH_Q) }

    fun process(
        channel: Int,
        x: Double,
    ) = second.process(channel, first.process(channel, x))
}

// The crossover rotates phase even at unity. Keep it warm, but fade across bypass so long
// neutral sections (including the splice boundaries) still have the original phase.
private class CrossoverBypass(
    sampleRate: Int,
) {
    private val step = 1.0 / (sampleRate * 0.01)
    private var wet = 0.0

    fun blend(
        channel: Int,
        dry: Double,
        filtered: Double,
        neutral: Boolean,
    ): Double {
        if (neutral && wet == 0.0) return dry
        if (!neutral && wet == 1.0) return filtered
        if (channel == 0) wet = (wet + if (neutral) -step else step).coerceIn(0.0, 1.0)
        return dry + (filtered - dry) * wet
    }
}

/** Splits at 300 Hz and 4 kHz into three bands, each with its own gain. */
internal class ThreeBandEq(
    sampleRate: Int,
) {
    private val bypass = CrossoverBypass(sampleRate)
    private val highPass4k = Cascade(sampleRate, false, HIGH_CROSSOVER_HZ)
    private val lowPass4k = Cascade(sampleRate, true, HIGH_CROSSOVER_HZ)
    private val highPass300 = Cascade(sampleRate, false, LOW_CROSSOVER_HZ)
    private val lowPass300 = Cascade(sampleRate, true, LOW_CROSSOVER_HZ)
    private var neutral = true
    private var lowGain = 1.0
    private var midGain = 1.0
    private var highGain = 1.0

    fun setControls(
        low: Double,
        mid: Double,
        high: Double,
    ) {
        neutral = isNeutral(low) && isNeutral(mid) && isNeutral(high)
        // Fade from the last band gains. The EQ curve itself jumps to unity at neutral.
        if (neutral) return
        lowGain = eqGain(low)
        midGain = eqGain(mid)
        highGain = eqGain(high)
    }

    fun process(
        channel: Int,
        x: Double,
    ): Double {
        val highBand = highPass4k.process(channel, x)
        val rest = lowPass4k.process(channel, x)
        val midBand = highPass300.process(channel, rest)
        val lowBand = lowPass300.process(channel, rest)
        val filtered = lowBand * lowGain + midBand * midGain + highBand * highGain
        return bypass.blend(channel, x, filtered, neutral)
    }
}

/** Splits at [hz] into bass and the rest, each with its own gain. */
internal class BassSplit(
    sampleRate: Int,
    hz: Double,
) {
    private val bypass = CrossoverBypass(sampleRate)
    private val lowPass = Cascade(sampleRate, true, hz)
    private val highPass = Cascade(sampleRate, false, hz)

    fun process(
        channel: Int,
        x: Double,
        bass: Double,
        rest: Double,
    ): Double {
        val low = lowPass.process(channel, x)
        val high = highPass.process(channel, x)
        return bypass.blend(channel, x * rest, low * bass + high * rest, abs(bass - rest) < 1e-6)
    }
}

/** Keep both histories warm. A low-pass section's output is not a valid starting state for a 20 Hz high-pass. */
internal class SweepFilter(
    sampleRate: Int,
) {
    private val lowPass = Biquad(sampleRate)
    private val highPass = Biquad(sampleRate)
    private var lowHz = 0
    private var highHz = 0
    private var wet = 0.0

    fun setControl(control: Double) {
        val cutoff = filterCutoffHz(control)
        val low = if (cutoff?.first == true) cutoff.second else 16000
        val high = if (cutoff?.first == false) cutoff.second else 20
        if (low != lowHz) {
            lowHz = low
            lowPass.set(true, low.toDouble(), if (control < 0.5) filterQ(control) else BUTTERWORTH_Q)
        }
        if (high != highHz) {
            highHz = high
            highPass.set(false, high.toDouble(), if (control > 0.5) filterQ(control) else BUTTERWORTH_Q)
        }
        wet = if (cutoff == null) 0.0 else ((control - 0.5) / 0.005).coerceIn(-1.0, 1.0)
    }

    fun process(
        channel: Int,
        x: Double,
    ): Double {
        val low = lowPass.process(channel, x)
        val high = highPass.process(channel, x)
        return if (wet < 0) x + (x - low) * wet else x + (high - x) * wet
    }
}

/** A stereo ring buffer: [read] is the sample written [length] frames ago. */
private class Delay(
    frames: Int,
) {
    private val length = frames.coerceAtLeast(1)
    private val buffer = FloatArray(length * 2)
    private var position = 0

    fun read(channel: Int) = buffer[position * 2 + channel]

    fun write(
        channel: Int,
        value: Float,
    ) {
        buffer[position * 2 + channel] = value
    }

    fun advance() {
        position = (position + 1) % length
    }
}

/** Feedback echo (or, without feedback, a single repeat) whose tone darkens on each pass. */
private class EchoDelay(
    sampleRate: Int,
    seconds: Double,
    private val feedback: Float,
) {
    private val delay = Delay((seconds * sampleRate).roundToInt().coerceIn(1, 5 * sampleRate))
    private val damping = (1.0 - exp(-2.0 * PI * 4000.0 / sampleRate)).toFloat()
    private val tone = FloatArray(2)

    fun process(
        channel: Int,
        x: Float,
    ): Float {
        val echoed = delay.read(channel)
        tone[channel] += damping * (echoed - tone[channel])
        delay.write(channel, x + tone[channel] * feedback)
        return echoed
    }

    fun advance() = delay.advance()
}

/** Four parallel combs into two all-passes per channel; a small, generic room. */
private class Reverb(
    sampleRate: Int,
) {
    private val scale = sampleRate / 44100.0
    private val combs = Array(2) { ch -> COMB_TUNING.map { Comb(((it + ch * 23) * scale).roundToInt()) } }
    private val allPasses = Array(2) { ch -> ALLPASS_TUNING.map { AllPass(((it + ch * 23) * scale).roundToInt()) } }

    fun process(
        channel: Int,
        x: Float,
    ): Float {
        val input = x * 0.3f
        var sum = 0f
        for (comb in combs[channel]) sum += comb.process(input)
        for (allPass in allPasses[channel]) sum = allPass.process(sum)
        return sum
    }

    private class Comb(
        size: Int,
    ) {
        private val buffer = FloatArray(size.coerceAtLeast(1))
        private var index = 0
        private var damped = 0f

        fun process(x: Float): Float {
            val out = buffer[index]
            damped = out * (1 - DAMPING) + damped * DAMPING
            buffer[index] = x + damped * FEEDBACK
            index = (index + 1) % buffer.size
            return out
        }
    }

    private class AllPass(
        size: Int,
    ) {
        private val buffer = FloatArray(size.coerceAtLeast(1))
        private var index = 0

        fun process(x: Float): Float {
            val held = buffer[index]
            buffer[index] = x + held * 0.5f
            index = (index + 1) % buffer.size
            return held - x
        }
    }

    private companion object {
        val COMB_TUNING = listOf(1116, 1188, 1277, 1356)
        val ALLPASS_TUNING = listOf(556, 441)
        const val FEEDBACK = 0.84f
        const val DAMPING = 0.2f
    }
}

/** Dry and wet gain for a dry/wet control: 0.5 is full dry plus full wet, as the native mix does. */
private fun dryGain(control: Double) = if (control <= 0.5) 1.0 else 2 * (1 - control)

private fun wetGain(control: Double) = if (control <= 0.5) 2 * control else 1.0

/** Whether the curve rises above [floor] anywhere, so an effect that never does can be left out. */
private fun Curve.exceeds(floor: Double) = (0..40).any { at(it / 40.0) > floor }

// EQ and filter segments are lines or monotone ramps, including short hand-drawn ones.
private fun Curve.staysNeutral() = segments.all { isNeutral(it.at(it.start)) && isNeutral(it.at(it.end)) }

/** Peak limiter shared by the blends: instant attack, 200 ms release. */
internal class PeakLimiter(
    sampleRate: Int,
) {
    private val release = (1.0 - exp(-1.0 / (0.2 * sampleRate))).toFloat()
    private var gain = 1f

    fun next(peak: Float): Float {
        val target = if (peak > LIMITER_CEILING) LIMITER_CEILING / peak else 1f
        gain = if (target < gain) target else gain + (target - gain) * release
        return gain
    }
}

/** Bends what is over [SOFT_CLIP_KNEE] towards full scale instead of cutting it off. */
private fun softClip(sample: Float): Float {
    val over = abs(sample) - SOFT_CLIP_KNEE
    if (over <= 0f) return sample
    val bent = SOFT_CLIP_KNEE + (1f - SOFT_CLIP_KNEE) * tanh(over / (1f - SOFT_CLIP_KNEE))
    return if (sample < 0f) -bent else bent
}

private const val SOFT_CLIP_KNEE = 0.95f

internal fun smoothstep(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** A float sample as clipped S16. */
internal fun s16(sample: Float): Short = (sample.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()

/**
 * Mixes a blend from its [automation], block by block, for the offline render and the editor's live preview alike. Each song runs through its own 3-band EQ
 * and sweep filter and its volume curve; the outgoing song then feeds its reverb, echo and delay after the fader, so their
 * tails ring on once it has gone. The incoming song starts at level [incomingStartGain] (matching the outgoing song's
 * loudness) and eases to [incomingGain], its normal level, which is where the real track takes over.
 */
internal class AutomatedMix(
    private val sampleRate: Int,
    private val fadeStartSeconds: Double,
    fadeEndSeconds: Double,
    private val incomingGain: Float,
    private val incomingStartGain: Float,
    private val automation: MixAutomation,
    outgoingBpm: Double?,
) {
    private val fadeLength = (fadeEndSeconds - fadeStartSeconds).coerceAtLeast(1e-6)
    private val eqA = eq(automation.eqLowOut, automation.eqMidOut, automation.eqHighOut)
    private val eqB = eq(automation.eqLowIn, automation.eqMidIn, automation.eqHighIn)
    private val filterA = if (automation.cutoffOut.staysNeutral()) null else SweepFilter(sampleRate)
    private val filterB = if (automation.cutoffIn.staysNeutral()) null else SweepFilter(sampleRate)
    private val splitA = if (automation.splitBass) BassSplit(sampleRate, AUTO_BASS_HZ) else null
    private val splitB = if (automation.splitBass) BassSplit(sampleRate, AUTO_BASS_HZ) else null
    private var bassA = 1.0
    private var bassB = 0.0

    // Keep the louder side at unity in PCM16. The player applies its gain to the entire splice.
    private val scale = 1.0 / incomingGain.coerceAtLeast(1f)
    private val limiter = PeakLimiter(sampleRate)
    private val beatSeconds = 60.0 / (outgoingBpm?.takeIf { it.isFinite() && it > 0 } ?: 120.0)
    private val echo = if (automation.echoWet.exceeds(0.0)) EchoDelay(sampleRate, automation.effectBeats * beatSeconds, 0.45f) else null
    private val delay = if (automation.delayWet.exceeds(0.0)) EchoDelay(sampleRate, automation.effectBeats * beatSeconds, 0f) else null
    private val reverb = if (automation.reverbWet.exceeds(0.0)) Reverb(sampleRate) else null
    private val noise = if (automation.noiseColorOut.exceeds(0.5)) NoiseSource(sampleRate) else null
    private val sampleOut = DoubleArray(2)
    private var volumeA = 1.0
    private var volumeB = 0.0
    private var levelB = incomingGain.toDouble()
    private var dry = 1.0
    private var echoWet = 0.0
    private var delayWet = 0.0
    private var reverbWet = 0.0
    private var noiseLevel = 0.0

    private fun eq(
        low: Curve,
        mid: Curve,
        high: Curve,
    ) = if (automation.splitBass || (low.staysNeutral() && mid.staysNeutral() && high.staysNeutral())) null else ThreeBandEq(sampleRate)

    /** Mixes [count] frames of both songs from [frame] of the outgoing song's clock into [output], as float stereo. */
    fun process(
        frame: Long,
        a: FloatArray,
        b: FloatArray,
        count: Int,
        output: FloatArray,
    ) {
        for (i in 0 until count) {
            if (i % CONTROL_FRAMES == 0) {
                val seconds = (frame + i + CONTROL_FRAMES / 2).toDouble() / sampleRate
                val u = ((seconds - fadeStartSeconds) / fadeLength).coerceIn(0.0, 1.0)
                volumeA = automation.volumeOut.at(u)
                volumeB = automation.volumeIn.at(u)
                levelB = incomingStartGain + (incomingGain - incomingStartGain) * smoothstep(u.toFloat()).toDouble()
                if (automation.splitBass) {
                    bassA = 2 * automation.eqLowOut.at(u)
                    bassB = 2 * automation.eqLowIn.at(u)
                } else {
                    eqA?.setControls(automation.eqLowOut.at(u), automation.eqMidOut.at(u), automation.eqHighOut.at(u))
                    eqB?.setControls(automation.eqLowIn.at(u), automation.eqMidIn.at(u), automation.eqHighIn.at(u))
                }
                filterA?.setControl(automation.cutoffOut.at(u))
                filterB?.setControl(automation.cutoffIn.at(u))
                val echoControl = automation.echoWet.at(u)
                val delayControl = automation.delayWet.at(u)
                val reverbControl = automation.reverbWet.at(u)
                dry = dryGain(echoControl) * dryGain(delayControl) * dryGain(reverbControl)
                echoWet = wetGain(echoControl)
                delayWet = wetGain(delayControl)
                reverbWet = wetGain(reverbControl)
                val color = automation.noiseColorOut.at(u)
                noiseLevel = NOISE_LEVEL * ((color - 0.5) / 0.33).coerceIn(0.0, 1.0)
                noise?.setColor(color)
            }
            for (channel in 0..1) {
                val sa = a[2 * i + channel].toDouble()
                val sb = b[2 * i + channel].toDouble()
                val aEq = splitA?.process(channel, sa, bassA, volumeA) ?: eqA?.process(channel, sa) ?: sa
                val bEq = splitB?.process(channel, sb, bassB, volumeB) ?: eqB?.process(channel, sb) ?: sb
                val outgoing = (filterA?.process(channel, aEq) ?: aEq) * (if (splitA == null) volumeA else 1.0)
                val incoming = (filterB?.process(channel, bEq) ?: bEq) * (if (splitB == null) volumeB else 1.0) * levelB
                var wet = 0.0
                echo?.let { wet += it.process(channel, outgoing.toFloat()) * echoWet }
                delay?.let { wet += it.process(channel, outgoing.toFloat()) * delayWet }
                reverb?.let { wet += it.process(channel, outgoing.toFloat()) * reverbWet }
                sampleOut[channel] = (outgoing * dry + wet + incoming + (noise?.sample(channel) ?: 0.0) * noiseLevel) * scale
            }
            echo?.advance()
            delay?.advance()
            val gain = limiter.next(maxOf(abs(sampleOut[0]), abs(sampleOut[1])).toFloat())
            for (channel in 0..1) {
                val sample = sampleOut[channel].toFloat() * gain
                output[2 * i + channel] = if (automation.softClip) softClip(sample) else sample
            }
        }
    }
}

/** Renders a blend as S16LE stereo for the player's PCM path; see [AutomatedMix]. */
internal fun writeAutomatedMix(
    mix: AutomatedMix,
    blend: Blend,
    readOutgoing: (Long, Int) -> FloatArray,
    incomingGain: Float,
    output: File,
    isCancelled: () -> Boolean,
) {
    val bytes = ByteBuffer.allocate(BLOCK_FRAMES * 4).order(ByteOrder.LITTLE_ENDIAN)
    val mixed = FloatArray(BLOCK_FRAMES * 2)
    BufferedOutputStream(output.outputStream(), 1 shl 16).use { stream ->
        var frame = blend.start
        while (frame < blend.end) {
            if (isCancelled()) throw MixCancelledException()
            val count = minOf(BLOCK_FRAMES.toLong(), blend.end - frame).toInt()
            mix.process(frame, readOutgoing(frame, count), blend.readIncoming(frame, count), count, mixed)
            blend.handoff(frame, count, mixed, incomingGain)
            bytes.clear()
            for (i in 0 until count * 2) bytes.putShort(s16(mixed[i]))
            stream.write(bytes.array(), 0, bytes.position())
            frame += count
        }
    }
}

private const val NOISE_LEVEL = 0.12

/** White noise through a one-pole low-pass that closes as the color control rises. */
private class NoiseSource(
    private val sampleRate: Int,
) {
    private var seed = 0x2545F491
    private var coefficient = 1.0
    private val state = DoubleArray(2)

    fun setColor(control: Double) {
        val hz = 16000.0 * (1 - 0.8 * ((control - 0.5) / 0.33).coerceIn(0.0, 1.0))
        coefficient = 1.0 - exp(-2.0 * PI * hz / sampleRate)
    }

    fun sample(channel: Int): Double {
        seed = seed * 1664525 + 1013904223
        val white = seed / Int.MAX_VALUE.toDouble()
        state[channel] += coefficient * (white - state[channel])
        return state[channel]
    }
}
