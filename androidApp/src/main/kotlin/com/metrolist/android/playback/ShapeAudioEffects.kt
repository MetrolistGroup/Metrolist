package com.metrolist.android.playback

import android.media.audiofx.AudioEffect
import android.media.audiofx.BassBoost
import android.media.audiofx.PresetReverb
import android.media.audiofx.Virtualizer
import androidx.media3.common.AuxEffectInfo
import timber.log.Timber

/**
 * Hardware-style effects for "Atur suara": penguat bass, keliling (virtualizer) and gema (preset reverb).
 * Support differs per device, so every call is guarded and an unsupported effect is simply skipped.
 */
internal class ShapeAudioEffects(
    private val setAuxEffect: (effectId: Int, sendLevel: Float) -> Unit,
) {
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
        updateReverb(reverbLevel)
    }

    /**
     * A preset reverb only behaves as an auxiliary send. Attached as an insert on the player
     * session it adds its own gain and ignores the volume, so it is routed through the player instead.
     */
    private fun updateReverb(level: Int) {
        if (level <= 0) {
            if (reverb != null) {
                setAuxEffect(AuxEffectInfo.NO_AUX_EFFECT_ID, 0f)
                runCatching { reverb?.release() }
                reverb = null
            }
            return
        }
        try {
            val effect = reverb ?: PresetReverb(0, 0).also { reverb = it }
            effect.preset = reverbPreset(level)
            effect.enabled = true
            setAuxEffect(effect.id, reverbSendLevel(level))
        } catch (error: Exception) {
            Timber.w(error, "Reverb unavailable on this device")
            setAuxEffect(AuxEffectInfo.NO_AUX_EFFECT_ID, 0f)
            runCatching { reverb?.release() }
            reverb = null
        }
    }

    private fun reverbSendLevel(level: Int): Float =
        when (level) {
            1 -> 0.3f
            2 -> 0.4f
            else -> 0.5f
        }

    fun release() {
        runCatching { bassBoost?.release() }
        runCatching { virtualizer?.release() }
        if (reverb != null) {
            runCatching { setAuxEffect(AuxEffectInfo.NO_AUX_EFFECT_ID, 0f) }
            runCatching { reverb?.release() }
        }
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

    private fun <T : AudioEffect> configure(
        current: T?,
        wanted: Boolean,
        create: () -> T,
        apply: (T) -> Unit,
    ): T? {
        if (!wanted) {
            current?.let { runCatching { it.enabled = false } }
            return current
        }
        var effect = current
        return try {
            effect = effect ?: create()
            apply(effect)
            effect.enabled = true
            effect
        } catch (error: Exception) {
            Timber.w(error, "Sound shape effect unavailable on this device")
            runCatching { effect?.release() }
            null
        }
    }
}
