package com.metrolist.shared.playback.automix

import com.metrolist.shared.playback.normalizationBoostPcm16
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val ENTRY_BLEND_MS = 10

internal fun entryBlendFrames(sampleRate: Int) = sampleRate * ENTRY_BLEND_MS / 1000

private fun normalized(
    sample: Short,
    gain: Float,
) = if (gain < 1f) (sample * gain).toInt().toShort() else normalizationBoostPcm16(sample, gain)

/**
 * Replaces an outgoing track's S16LE stereo PCM with an [AutomixTransition]'s rendered mix. The mix
 * shares the track's timeline, so the caller only reports each chunk's media frame.
 */
class AutomixSplicer(
    val transition: AutomixTransition,
) {
    private val mix = ByteBuffer.wrap(transition.pcm).order(ByteOrder.LITTLE_ENDIAN)

    /**
     * Rewrites [pcm] (S16LE stereo starting at media frame [frame]) in place. Returns the number
     * of valid frames. Never send the unused end of a decoder packet to the output.
     */
    fun apply(
        frame: Long,
        pcm: ByteArray,
        outgoingGain: Float,
    ): Int {
        val frames = (transition.endFrame - frame).coerceIn(0L, pcm.size / 4L).toInt()
        val from = maxOf(frame, transition.startFrame)
        if (from >= frame + frames) return frames
        val mixEnd = minOf(frame + frames, transition.endFrame)
        val data = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        // The packet can start before the ramp, so dry and rendered audio are normalized separately.
        if (outgoingGain != 1f) {
            for (offset in 0 until frames * 4 step 2) {
                data.putShort(offset, normalized(data.getShort(offset), outgoingGain))
            }
        }
        val blendFrames = entryBlendFrames(transition.sampleRate)
        val mixGain = outgoingGain * transition.headroom
        for (f in from until mixEnd) {
            val offset = ((f - frame) * 4).toInt()
            val mixOffset = ((f - transition.startFrame) * 4).toInt()
            val blend = ((f - transition.startFrame).toFloat() / blendFrames).coerceAtMost(1f)
            for (byte in 0..2 step 2) {
                val original = data.getShort(offset + byte)
                val replacement = normalized(mix.getShort(mixOffset + byte), mixGain)
                data.putShort(offset + byte, (original + (replacement - original) * blend).toInt().toShort())
            }
        }
        return frames
    }
}
