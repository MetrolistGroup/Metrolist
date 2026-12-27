/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.theme

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.abs

@Composable
actual fun rememberLiquidGlassTilt(
    enabled: Boolean,
    sensitivity: Float,
): State<Offset> {
    val tilt = remember { mutableStateOf(Offset.Zero) }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val reducedMotion = rememberReducedMotion()

    DisposableEffect(context, lifecycleOwner, enabled, sensitivity, reducedMotion) {
        if (!enabled || reducedMotion || sensitivity <= 0.01f) {
            tilt.value = Offset.Zero
            return@DisposableEffect onDispose {}
        }
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (powerManager?.isPowerSaveMode == true) {
            tilt.value = Offset.Zero
            return@DisposableEffect onDispose {}
        }
        val sensorManager =
            context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
                ?: return@DisposableEffect onDispose {}
        val sensor =
            sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
                ?: sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
                ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                ?: return@DisposableEffect onDispose {}

        val rotationMatrix = FloatArray(9)
        val orientation = FloatArray(3)
        var smoothX = 0f
        var smoothY = 0f
        var registered = false

        val listener =
            object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    val rawX: Float
                    val rawY: Float
                    when (event.sensor.type) {
                        Sensor.TYPE_ROTATION_VECTOR -> {
                            SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                            SensorManager.getOrientation(rotationMatrix, orientation)
                            // Roll & pitch centered around comfortable handheld viewing angle (~35 deg).
                            rawX = (orientation[2] / 0.85f).coerceIn(-1f, 1f)
                            rawY = ((orientation[1] + 0.6f) / 0.85f).coerceIn(-1f, 1f)
                        }

                        else -> {
                            rawX = (-event.values[0] / 7.5f).coerceIn(-1f, 1f)
                            rawY = ((event.values[1] - 5.2f) / 7.5f).coerceIn(-1f, 1f)
                        }
                    }
                    // Low-pass filter prevents micro-jitter while preserving silky fluid reflection drift.
                    val alpha = 0.12f
                    smoothX += (rawX * sensitivity - smoothX) * alpha
                    smoothY += (rawY * sensitivity - smoothY) * alpha
                    if (abs(smoothX - tilt.value.x) > 0.008f || abs(smoothY - tilt.value.y) > 0.008f) {
                        tilt.value = Offset(smoothX.coerceIn(-1f, 1f), smoothY.coerceIn(-1f, 1f))
                    }
                }

                override fun onAccuracyChanged(
                    sensor: Sensor?,
                    accuracy: Int,
                ) = Unit
            }

        fun updateRegistration(started: Boolean) {
            if (started && !registered) {
                sensorManager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
                registered = true
            } else if (!started && registered) {
                sensorManager.unregisterListener(listener)
                registered = false
            }
        }

        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> updateRegistration(true)
                    Lifecycle.Event.ON_PAUSE -> updateRegistration(false)
                    else -> Unit
                }
            }
        updateRegistration(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            updateRegistration(false)
        }
    }
    return tilt
}
