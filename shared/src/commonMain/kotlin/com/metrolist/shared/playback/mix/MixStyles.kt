package com.metrolist.shared.playback.mix

/**
 * Every automation of one blend, on normalized time 0..1. A is the outgoing song, B the incoming one. EQ and filter values
 * are control positions where 0.5 is neutral; effect values are dry/wet controls (0 dry); volume is linear gain.
 */
class MixAutomation(
    val volumeOut: Curve,
    val volumeIn: Curve,
    val eqLowOut: Curve,
    val eqMidOut: Curve,
    val eqHighOut: Curve,
    val eqLowIn: Curve,
    val eqMidIn: Curve,
    val eqHighIn: Curve,
    val cutoffOut: Curve,
    val cutoffIn: Curve,
    val noiseColorOut: Curve,
    val echoWet: Curve,
    val reverbWet: Curve,
    val delayWet: Curve,
    /** Beats the echo or delay repeats at, when the effect style is one of those. */
    val effectBeats: Double,
    /**
     * Auto's recipe: the bass, split off at [AUTO_BASS_HZ], follows the low EQ curves alone (0.5 is full level, linearly),
     * and the volume curves move only what is above it.
     */
    val splitBass: Boolean = false,
    /** Round off peaks near the limiter ceiling. */
    val softClip: Boolean = false,
) {
    companion object {
        fun of(
            bars: Int,
            volume: Int,
            eq: Int,
            filter: Int,
            fx: Int,
            custom: CustomCurves? = null,
        ): MixAutomation {
            val width = rampWidth(bars)
            val (volumeOut, volumeIn) = custom?.volume?.curves() ?: volumeCurves(volume, width)
            // A Custom EQ draws the low band, the one the native styles swap; mid and high stay neutral.
            val bands = custom?.eq?.curves()?.let { (out, into) -> EqCurves(out, into) } ?: eqCurves(eq, width)
            val (cutoffOut, cutoffIn, noise) =
                custom?.filter?.curves()?.let { (out, into) -> Triple(out, into, neutral) } ?: filterCurves(filter, width)
            val effect = FX_STYLES[fx]
            val dry = Curve.constant(0.0)

            fun wet(kind: FxKind) = if (effect?.kind == kind) effect.envelope(width) else dry
            return MixAutomation(
                volumeOut,
                volumeIn,
                bands.lowOut,
                bands.midOut,
                bands.highOut,
                bands.lowIn,
                bands.midIn,
                bands.highIn,
                cutoffOut,
                cutoffIn,
                noise,
                wet(FxKind.ECHO),
                wet(FxKind.REVERB),
                wet(FxKind.DELAY),
                effect?.beats ?: 1.0,
                splitBass = volume == AUTO_VOLUME && eq == AUTO_EQ && custom?.volume == null && custom?.eq == null,
                softClip = volume == AUTO_VOLUME || volume == EQUAL_POWER_VOLUME,
            )
        }
    }
}

/** Native ramps are a quarter beat wide: 1/(16 × bars) of the blend, with the bar count clamped to 2..32. */
internal fun rampWidth(bars: Int): Double = 1.0 / (16 * bars.coerceIn(2, 32))

private const val NEUTRAL = 0.5
private val neutral = Curve.constant(NEUTRAL)

/** Auto's own volume and EQ styles, beside the native ids. */
const val AUTO_VOLUME = 12
const val EQUAL_POWER_VOLUME = 13
const val AUTO_EQ = 16

const val AUTO_BASS_HZ = 170.0

/** Where Auto's incoming song reaches full level and its outgoing one starts to leave: 1.5 bars before the end of four. */
private const val AUTO_HANDOVER = 0.625

private fun CustomCurve.curves() = outgoing.toCurve() to incoming.toCurve()

/** Out then in. Ids are the native volume styles. */
private fun volumeCurves(
    id: Int,
    r: Double,
): Pair<Curve, Curve> {
    val tiny = r / 16

    fun fadeOutFrom(from: Double) = curveOf(line(0.0, from, 1.0, 1.0), line(from, 1.0, 1.0, 0.0))

    val slowIn = curveOf(line(0.0, 0.5, 0.0, 1.0), line(0.5, 1.0, 1.0, 1.0))
    val fastIn = curveOf(line(0.0, 0.5 - r, 0.0, 0.0), line(0.5 - r, 0.5, 0.0, 1.0), line(0.5, 1.0, 1.0, 1.0))
    val tinyIn = curveOf(bezier(0.0, tiny, 0.5, 0.5, 0.0, 1.0), line(tiny, 1.0, 1.0, 1.0))
    val cutOut = curveOf(line(0.0, 0.5, 1.0, 1.0), line(0.5, 0.5 + r, 1.0, 0.0), line(0.5 + r, 1.0, 0.0, 0.0))
    val lateOut = curveOf(line(0.0, 1.0 - tiny, 1.0, 1.0), bezier(1.0 - tiny, 1.0, 0.5, 0.5, 1.0, 0.0))
    val autoOut = curveOf(line(0.0, AUTO_HANDOVER, 1.0, 1.0), equalPower(AUTO_HANDOVER, 1.0, rising = false))
    val autoIn = curveOf(equalPower(0.0, AUTO_HANDOVER, rising = true), line(AUTO_HANDOVER, 1.0, 1.0, 1.0))
    return when (id) {
        1 -> cutOut to fastIn
        2 -> curveOf(line(0.0, 1.0, 1.0, 0.0)) to curveOf(line(0.0, 1.0, 0.0, 1.0))
        5 -> fadeOutFrom(0.5) to slowIn
        7 -> lateOut to tinyIn
        9 -> lateOut to slowIn
        10 -> fadeOutFrom(0.5) to tinyIn
        11 -> fadeOutFrom(1.0 - 16 * r) to slowIn
        AUTO_VOLUME -> autoOut to autoIn
        EQUAL_POWER_VOLUME -> curveOf(equalPower(0.0, 1.0, rising = false)) to curveOf(equalPower(0.0, 1.0, rising = true))
        else -> curveOf(bezier(0.0, 1.0, 0.6, 0.6, 1.0, 0.0)) to curveOf(bezier(0.0, 1.0, 0.4, 0.4, 0.0, 1.0))
    }
}

/** [low] and its mid/high at [e]: [from] holds until a ramp [w] wide that ends at [e], then [to] holds. */
private fun exchange(
    e: Double,
    w: Double,
    from: Double,
    to: Double,
) = curveOf(line(0.0, e - w, from, from), bezier(e - w, e, 0.5, 0.5, from, to), line(e, 1.0, to, to))

private class EqCurves(
    val lowOut: Curve,
    val lowIn: Curve,
    val midOut: Curve = neutral,
    val midIn: Curve = neutral,
    val highOut: Curve = neutral,
    val highIn: Curve = neutral,
)

/** Ids are the native EQ styles. */
private fun eqCurves(
    id: Int,
    r: Double,
): EqCurves {
    fun swap(
        at: Double,
        width: Double,
    ) = EqCurves(exchange(at, width, NEUTRAL, 0.0), exchange(at, width, 0.0, NEUTRAL))

    val tiny = r / 16
    val inFromCut = curveOf(line(0.0, 1.0 - r, 0.0, 0.0), bezier(1.0 - r, 1.0, 0.5, 0.5, 0.0, NEUTRAL))
    val fadeOut = curveOf(bezier(0.0, 0.5, 0.75, 0.75, NEUTRAL, 0.0), line(0.5, 1.0, 0.0, 0.0))
    // The basses swap at the very end and never play together: a quarter beat's half out, a little less in.
    val cut = 1.0 - r / 2
    val rise = 1.0 - r * 3 / 8
    val autoOut = curveOf(line(0.0, cut, NEUTRAL, NEUTRAL), line(cut, 1.0, NEUTRAL, 0.0))
    val autoIn = curveOf(line(0.0, rise, 0.0, 0.0), line(rise, 1.0, 0.0, NEUTRAL))
    return when (id) {
        1 -> swapAllBands(r)
        4 -> swap(0.5, r)
        10 -> swap(1.0, r)
        11 -> swap(tiny, tiny)
        12 -> EqCurves(exchange(1.0 - 15 * r, r, NEUTRAL, 0.0), inFromCut)
        13 -> EqCurves(exchange(tiny, tiny, NEUTRAL, 0.0), inFromCut)
        15 -> EqCurves(fadeOut, neutral)
        AUTO_EQ -> EqCurves(autoOut, autoIn)
        else -> EqCurves(neutral, neutral)
    }
}

private fun swapAllBands(r: Double) =
    EqCurves(
        lowOut = exchange(0.5, r, NEUTRAL, 0.0),
        lowIn = exchange(0.5, r, 0.0, NEUTRAL),
        midOut = curveOf(bezier(0.0, 1.0, 0.5, 0.5, NEUTRAL, 0.2)),
        midIn = curveOf(bezier(0.0, 1.0, 0.5, 0.5, 0.2, NEUTRAL)),
        highOut = curveOf(bezier(0.0, 0.5, 0.5, 0.5, NEUTRAL, 0.2), line(0.5, 1.0, 0.2, 0.2)),
        highIn = curveOf(bezier(0.0, 0.5, 0.5, 0.5, 0.2, NEUTRAL), line(0.5, 1.0, NEUTRAL, NEUTRAL)),
    )

/** Cutoff out, cutoff in, noise color out. Ids are the native filter styles; below 0.5 is low-pass, above is high-pass. */
private fun filterCurves(
    id: Int,
    r: Double,
): Triple<Curve, Curve, Curve> {
    fun sweep(
        out: Double = NEUTRAL,
        into: Double = NEUTRAL,
    ) = Triple(
        if (out == NEUTRAL) neutral else curveOf(line(0.0, 0.5, NEUTRAL, NEUTRAL), line(0.5, 1.0, NEUTRAL, out)),
        if (into == NEUTRAL) neutral else curveOf(line(0.0, 0.5, into, NEUTRAL), line(0.5, 1.0, NEUTRAL, NEUTRAL)),
        neutral,
    )
    val late = curveOf(line(0.0, 0.5, NEUTRAL, NEUTRAL), line(0.5, 1.0, 0.664268585, 0.83))
    val noise = curveOf(line(0.0, 0.5, NEUTRAL, NEUTRAL), line(0.5, 0.5 + 4 * r, NEUTRAL, 0.62), line(0.5 + 4 * r, 1.0, 0.62, 0.83))
    return when (id) {
        5 -> sweep(into = 1.0)
        6 -> sweep(out = 1.0)
        7 -> sweep(out = 1.0, into = 1.0)
        9 -> sweep(into = 0.0)
        10 -> sweep(out = 0.0)
        11 -> sweep(out = 0.0, into = 0.0)
        12 -> sweep(out = 0.0, into = 1.0)
        13 -> sweep(out = 1.0, into = 0.0)
        14 -> Triple(late, neutral, neutral)
        15 -> Triple(neutral, neutral, noise)
        else -> sweep()
    }
}

enum class FxKind { REVERB, ECHO, DELAY }

internal enum class FxEnvelope { CENTER, CUT_END, OUT_END }

internal class FxStyle(
    val kind: FxKind,
    val beats: Double,
    private val shape: FxEnvelope,
) {
    fun envelope(rampWidth: Double): Curve {
        val cut = 1.0 - rampWidth / 8 // 1/32 beat, about 16 ms at 120 BPM.
        return when (shape) {
            FxEnvelope.CENTER -> curveOf(line(0.0, 0.5, 0.0, 0.5), line(0.5, 1.0, 0.5, 0.5))
            FxEnvelope.CUT_END -> curveOf(line(0.0, 0.5, 0.0, 0.0), line(0.5, cut, 0.0, 0.5), line(cut, 1.0, 0.5, 0.0))
            FxEnvelope.OUT_END -> curveOf(line(0.0, 0.5, 0.0, 0.0), line(0.5, 1.0, 0.0, 0.5))
        }
    }
}

// The echo and delay divisions are read as beats at the outgoing song's tempo: the blend's wet curves don't say.
private val FX_STYLES =
    mapOf(
        1 to FxStyle(FxKind.REVERB, 0.0, FxEnvelope.CENTER),
        2 to FxStyle(FxKind.REVERB, 0.0, FxEnvelope.CUT_END),
        3 to FxStyle(FxKind.REVERB, 0.0, FxEnvelope.OUT_END),
        4 to FxStyle(FxKind.ECHO, 0.5, FxEnvelope.CUT_END),
        5 to FxStyle(FxKind.ECHO, 0.5, FxEnvelope.OUT_END),
        6 to FxStyle(FxKind.ECHO, 0.75, FxEnvelope.CUT_END),
        7 to FxStyle(FxKind.ECHO, 0.75, FxEnvelope.OUT_END),
        8 to FxStyle(FxKind.DELAY, 0.5, FxEnvelope.CUT_END),
        9 to FxStyle(FxKind.DELAY, 0.75, FxEnvelope.CUT_END),
        10 to FxStyle(FxKind.ECHO, 1.0, FxEnvelope.CUT_END),
        11 to FxStyle(FxKind.ECHO, 1.0, FxEnvelope.OUT_END),
    )
