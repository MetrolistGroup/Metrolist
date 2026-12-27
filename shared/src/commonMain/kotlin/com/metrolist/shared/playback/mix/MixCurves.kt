package com.metrolist.shared.playback.mix

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * One piece of an automation curve over the blend's normalized time [start, end]. [xs]/[ys] are the segment-local control
 * points (x across 0..1): two points are a straight line, four a cubic Bezier whose x controls shape the timing too.
 */
class CurveSegment(
    val start: Double,
    val end: Double,
    private val xs: DoubleArray,
    private val ys: DoubleArray,
) {
    fun at(u: Double): Double {
        val x = if (end > start) ((u - start) / (end - start)).coerceIn(0.0, 1.0) else 1.0
        if (xs.size == 2) return ys[0] + (ys[1] - ys[0]) * x
        // Solve the Bezier's x(t) = x by bisection (x(t) is monotonic for these controls), then read y. 16 steps leave
        // an error under 0.00002, far below what can be heard.
        var low = 0.0
        var high = 1.0
        repeat(16) {
            val mid = (low + high) / 2
            if (cubic(xs, mid) < x) low = mid else high = mid
        }
        return cubic(ys, (low + high) / 2)
    }

    private fun cubic(
        p: DoubleArray,
        t: Double,
    ): Double {
        val s = 1 - t
        return s * s * s * p[0] + 3 * s * s * t * p[1] + 3 * s * t * t * p[2] + t * t * t * p[3]
    }
}

class Curve(
    val segments: List<CurveSegment>,
) {
    /** The curve's value at normalized time [u]; the first and last segments extend to either side of 0..1. */
    fun at(u: Double): Double {
        val clamped = u.coerceIn(0.0, 1.0)
        val segment = segments.firstOrNull { clamped < it.end } ?: segments.last()
        return segment.at(clamped)
    }

    companion object {
        fun constant(value: Double) = Curve(listOf(line(0.0, 1.0, value, value)))
    }
}

internal fun line(
    start: Double,
    end: Double,
    from: Double,
    to: Double,
) = CurveSegment(start, end, doubleArrayOf(0.0, 1.0), doubleArrayOf(from, to))

/** A cubic from [from] to [to] with its two x controls at [x1] and [x2]; y holds its end values at the controls. */
internal fun bezier(
    start: Double,
    end: Double,
    x1: Double,
    x2: Double,
    from: Double,
    to: Double,
) = CurveSegment(start, end, doubleArrayOf(0.0, x1, x2, 1.0), doubleArrayOf(from, from, to, to))

/**
 * A quarter sine up (or a quarter cosine down), so two crossing songs keep their combined power. The cubic is within
 * 0.2 dB of the true curve.
 */
internal fun equalPower(
    start: Double,
    end: Double,
    rising: Boolean,
) = CurveSegment(
    start,
    end,
    doubleArrayOf(0.0, 1.0 / 3, 2.0 / 3, 1.0),
    if (rising) doubleArrayOf(0.0, PI / 6, 1.0, 1.0) else doubleArrayOf(1.0, 1.0, PI / 6, 0.0),
)

/** Segments that don't have zero width, as a curve. */
internal fun curveOf(vararg segments: CurveSegment) = Curve(segments.filter { abs(it.end - it.start) > 0.0 })

/** A hand-placed point of a Custom curve: [u] across the blend (0..1) and the control [value] there (0..1). */
@Serializable
data class CurvePoint(
    val u: Double,
    val value: Double,
) {
    companion object {
        /** A point within 0..1 on both axes, to a thousandth, which is finer than a drag can place it. */
        fun of(
            u: Double,
            value: Double,
        ) = CurvePoint(u.coerceIn(0.0, 1.0).thousandths(), value.coerceIn(0.0, 1.0).thousandths())

        private fun Double.thousandths() = (this * 1000).roundToLong() / 1000.0
    }
}

/** One ingredient drawn by hand: the outgoing song's points and the incoming song's, each from u = 0 to u = 1 in time order. */
@Serializable
data class CustomCurve(
    val outgoing: List<CurvePoint>,
    val incoming: List<CurvePoint>,
) {
    fun side(incoming: Boolean) = if (incoming) this.incoming else outgoing

    fun withSide(
        incoming: Boolean,
        points: List<CurvePoint>,
    ) = if (incoming) copy(incoming = points) else copy(outgoing = points)

    companion object {
        /** A Custom curve starting where [outgoing] and [incoming] start and end. */
        fun from(
            outgoing: Curve,
            incoming: Curve,
        ) = CustomCurve(outgoing.endpoints(), incoming.endpoints())

        private fun Curve.endpoints() = listOf(CurvePoint.of(0.0, at(0.0)), CurvePoint.of(1.0, at(1.0)))
    }
}

/** The ingredients drawn by hand; each one set replaces its native style. Effects have no Custom curve. */
@Serializable
data class CustomCurves(
    val volume: CustomCurve? = null,
    val eq: CustomCurve? = null,
    val filter: CustomCurve? = null,
) {
    val isEmpty: Boolean get() = volume == null && eq == null && filter == null
}

/** Straight lines through the points; flat at neutral when they don't span any time. */
internal fun List<CurvePoint>.toCurve(): Curve {
    val segments = zipWithNext { a, b -> line(a.u, b.u, a.value, b.value) }.filter { it.end > it.start }
    return if (segments.isEmpty()) Curve.constant(0.5) else Curve(segments)
}

internal fun smoothStep(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
