package com.metrolist.shared.playback.automix

import com.metrolist.shared.playback.normalizationBoostPcm16
import java.io.Closeable
import java.io.IOException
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
) : Closeable {
    private val channel = AutomixCache.openPcm(transition.mixFile)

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
        // The packet can start before the ramp. Normalize dry and rendered audio separately, including
        // the dry fallback if a concurrent close interrupts the read.
        if (outgoingGain != 1f) {
            for (offset in 0 until frames * 4 step 2) {
                data.putShort(offset, normalized(data.getShort(offset), outgoingGain))
            }
        }
        if (mixEnd > from) {
            val mix = ByteBuffer.allocate(((mixEnd - from) * 4).toInt()).order(ByteOrder.LITTLE_ENDIAN)
            try {
                var position = (from - transition.startFrame) * 4
                while (mix.hasRemaining()) {
                    val read = channel.read(mix, position)
                    if (read < 0) return frames
                    position += read
                }
            } catch (_: Exception) {
                return frames // Closed mid-read; keep the original audio.
            }
            mix.flip()
            val blendFrames = entryBlendFrames(transition.sampleRate)
            val mixGain = outgoingGain * transition.headroom
            for (f in from until mixEnd) {
                val offset = ((f - frame) * 4).toInt()
                val mixOffset = ((f - from) * 4).toInt()
                val blend = ((f - transition.startFrame).toFloat() / blendFrames).coerceAtMost(1f)
                for (channel in 0..1) {
                    val original = data.getShort(offset + channel * 2)
                    val replacement = normalized(mix.getShort(mixOffset + channel * 2), mixGain)
                    data.putShort(offset + channel * 2, (original + (replacement - original) * blend).toInt().toShort())
                }
            }
        }
        return frames
    }

    override fun close() = channel.close()

    companion object {
        fun open(transition: AutomixTransition): AutomixSplicer? =
            try {
                AutomixSplicer(transition)
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
    }
}
