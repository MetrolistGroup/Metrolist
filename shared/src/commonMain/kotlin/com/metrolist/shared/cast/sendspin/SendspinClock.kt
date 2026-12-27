package com.metrolist.shared.cast.sendspin

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sign
import kotlin.time.TimeSource

private val clockStart = TimeSource.Monotonic.markNow()

internal fun sendspinNowUs(): Long = clockStart.elapsedNow().inWholeMicroseconds

/** The two-dimensional Kalman filter of the Sendspin spec, section 9.1. It maps our clock to the server's. */
internal class SendspinTimeFilter {
    private var offset = 0.0
    private var drift = 0.0
    private var offsetVariance = Double.POSITIVE_INFINITY
    private var covariance = 0.0
    private var driftVariance = 0.0
    private var lastUpdate = 0L
    private var count = 0
    private var usesDrift = false

    val isReady: Boolean
        get() = count > 0

    fun update(
        measurement: Long,
        maxError: Long,
        timeAdded: Long,
    ) {
        if (timeAdded <= lastUpdate || maxError <= 0) return
        val dt = (timeAdded - lastUpdate).toDouble()
        lastUpdate = timeAdded
        val noise = (MAX_ERROR_SCALE * maxError).let { it * it }
        if (count < 2) {
            if (count == 1) {
                drift = (measurement - offset) / dt
                driftVariance = (offsetVariance + noise) / (dt * dt)
            }
            offset = measurement.toDouble()
            offsetVariance = noise
            count++
            return
        }
        val predictedOffset = offset + drift * dt
        var oo = offsetVariance + 2 * covariance * dt + driftVariance * dt * dt
        var od = covariance + driftVariance * dt
        var dd = driftVariance + DRIFT_PROCESS_STD_DEV * DRIFT_PROCESS_STD_DEV * dt
        val residual = measurement - predictedOffset
        if (count < MIN_SAMPLES) {
            count++
        } else if (abs(residual) > ADAPTIVE_CUTOFF * maxError) {
            oo *= FORGET_FACTOR * FORGET_FACTOR
            od *= FORGET_FACTOR * FORGET_FACTOR
            dd *= FORGET_FACTOR * FORGET_FACTOR
        }
        val offsetGain = oo / (oo + noise)
        val driftGain = od / (oo + noise)
        offset = predictedOffset + offsetGain * residual
        drift += driftGain * residual
        offsetVariance = oo - offsetGain * oo
        covariance = od - driftGain * oo
        driftVariance = dd - driftGain * od
        usesDrift = drift * drift > DRIFT_SIGNIFICANCE * DRIFT_SIGNIFICANCE * driftVariance
    }

    fun serverTime(clientTime: Long): Long {
        val shift = offset + if (usesDrift) drift * (clientTime - lastUpdate) else 0.0
        return clientTime + (sign(shift) * floor(abs(shift) + 0.5)).toLong()
    }

    private companion object {
        const val DRIFT_PROCESS_STD_DEV = 1e-11
        const val FORGET_FACTOR = 2.0
        const val ADAPTIVE_CUTOFF = 3.0
        const val MIN_SAMPLES = 100
        const val DRIFT_SIGNIFICANCE = 2.0
        const val MAX_ERROR_SCALE = 0.5
    }
}
