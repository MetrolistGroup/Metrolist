/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.sound

import kotlin.math.PI
import kotlin.math.sin

internal object MetroSoundSynthesizer {
    const val SAMPLE_RATE = 22050
    private const val DURATION_SECONDS = 0.35f

    val pcmData: ByteArray by lazy {
        val totalSamples = (SAMPLE_RATE * DURATION_SECONDS).toInt()
        val bytes = ByteArray(totalSamples * 2)

        val f1 = 311.13 // Eb4
        val f2 = 370.00 // Gb4
        val f3 = 466.16 // Bb4

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / SAMPLE_RATE
            val attack = 0.035
            val release = 0.08
            val env =
                when {
                    t < attack -> t / attack
                    t > DURATION_SECONDS - release -> (DURATION_SECONDS - t) / release
                    else -> 1.0
                }

            val v1 = sin(2 * PI * f1 * t) + 0.5 * sin(4 * PI * f1 * t) + 0.25 * sin(6 * PI * f1 * t)
            val v2 = sin(2 * PI * f2 * t) + 0.5 * sin(4 * PI * f2 * t) + 0.25 * sin(6 * PI * f2 * t)
            val v3 = 0.8 * sin(2 * PI * f3 * t) + 0.4 * sin(4 * PI * f3 * t)

            val sample = ((v1 + v2 + v3) / 2.7 * env * 0.75).coerceIn(-1.0, 1.0)
            val shortVal = (sample * 32767).toInt().toShort()

            bytes[i * 2] = (shortVal.toInt() and 0xFF).toByte()
            bytes[i * 2 + 1] = ((shortVal.toInt() shr 8) and 0xFF).toByte()
        }
        bytes
    }
}
