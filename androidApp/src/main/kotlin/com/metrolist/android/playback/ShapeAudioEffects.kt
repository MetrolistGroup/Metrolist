package com.metrolist.android.playback

import android.media.audiofx.BassBoost
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import timber.log.Timber

/**
 * Hardware-style effects for "Atur suara": penguat bass, keliling (virtualizer) and gema (preset reverb).
 * Support differs per device, so every call is guarded and an unsupported effect is simply skipped.
 */
internal class ShapeAudioEffects {
    private var sessionId = 0
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var reverb: PresetReverb? = null

    fun update(
        audioSessionId: Int,
        bassStrength: Int,
        surroundStrength: Int,
        reverbLevel: Int,
    ) {
        if (audioSessionId <= 0) return
        if (audioSessionId != sessionId) {
            release()
            sessionId = audioSessionId
        }
        bassBoost = configure(bassBoost, bassStrength > 0, { BassBoost(0, sessionId) }) {
            it.setStrength(bassStrength.coerceIn(0, 1000).toShort())
        }
        virtualizer = configure(virtualizer, surroundStrength > 0, { Virtualizer(0, sessionId) }) {
            it.setStrength(surroundStrength.coerceIn(0, 1000).toShort())
        }
        reverb = configure(reverb, reverbLevel > 0, { PresetReverb(0, sessionId) }) {
            it.preset = reverbPreset(reverbLevel)
        }
    }

    fun release() {
        runCatching { bassBoost?.release() }
        runCatching { virtualizer?.release() }
        runCatching { reverb?.release() }
        bassBoost = null
        virtualizer = null
        reverb = null
        sessionId = 0
    }

    private fun reverbPreset(level: Int): Short =
        when (level) {
            1 -> PresetReverb.PRESET_MEDIUMROOM
            2 -> PresetReverb.PRESET_MEDIUMHALL
            else -> PresetReverb.PRESET_LARGEHALL
        }

    private fun <T : android.media.audiofx.AudioEffect> configure(
        current: T?,
        wanted: Boolean,
        create: () -> T,
        apply: (T) -> Unit,
    ): T? {
        if (!wanted) {
            current?.let { runCatching { it.enabled = false } }
            return current
        }
        return try {
            val effect = current ?: create()
            apply(effect)
            effect.enabled = true
            effect
        } catch (error: Exception) {
            Timber.w(error, "Sound shape effect unavailable on this device")
            null
        }
    }
}
