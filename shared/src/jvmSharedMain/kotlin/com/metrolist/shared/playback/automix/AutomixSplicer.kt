package com.metrolist.shared.playback.automix

import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import kotlin.math.log10

private const val ENTRY_BLEND_MS = 10

/**
 * Replaces an outgoing track's S16LE stereo PCM with an [AutomixTransition]'s rendered mix. The mix
 * shares the track's timeline, so the caller only reports each chunk's media frame.
 */
class AutomixSplicer(
    val transition: AutomixTransition,
    private val onEntryLevels: ((originalDb: Double, mixDb: Double) -> Unit)? = null,
) : Closeable {
    private val channel = FileChannel.open(transition.mixFile.toPath(), StandardOpenOption.READ)
    private var entryFrames = 0L
    private var entryOriginalEnergy = 0.0
    private var entryMixEnergy = 0.0

    /**
     * Rewrites [pcm] (S16LE stereo starting at media frame [frame]) in place. Frames past the mix
     * are silenced: if the caller's frame count runs early, the unmixed end of the outgoing song
     * must not play at full level.
     */
    fun apply(
        frame: Long,
        pcm: ByteArray,
    ) {
        val frames = pcm.size / 4
        val from = maxOf(frame, transition.startFrame)
        if (from >= frame + frames) return
        val mixEnd = minOf(frame + frames, transition.endFrame)
        val data = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        if (mixEnd > from) {
            val mix = ByteBuffer.allocate(((mixEnd - from) * 4).toInt()).order(ByteOrder.LITTLE_ENDIAN)
            try {
                var position = (from - transition.startFrame) * 4
                while (mix.hasRemaining()) {
                    val read = channel.read(mix, position)
                    if (read < 0) return
                    position += read
                }
            } catch (_: Exception) {
                return // Closed mid-read; keep the original audio.
            }
            mix.flip()
            val blendFrames = transition.sampleRate * ENTRY_BLEND_MS / 1000
            for (f in from until mixEnd) {
                val offset = ((f - frame) * 4).toInt()
                val mixOffset = ((f - from) * 4).toInt()
                val blend = ((f - transition.startFrame).toFloat() / blendFrames).coerceAtMost(1f)
                for (channel in 0..1) {
                    val original = data.getShort(offset + channel * 2)
                    val replacement = mix.getShort(mixOffset + channel * 2)
                    if (onEntryLevels != null && entryFrames < transition.sampleRate) {
                        entryOriginalEnergy += original.toDouble() * original
                        entryMixEnergy += replacement.toDouble() * replacement
                    }
                    data.putShort(offset + channel * 2, (original + (replacement - original) * blend).toInt().toShort())
                }
                if (onEntryLevels != null && entryFrames < transition.sampleRate && ++entryFrames == transition.sampleRate.toLong()) {
                    // Played audio and the rendered mix come from different decoders; a level gap here is audible.
                    val count = entryFrames * 2.0
                    onEntryLevels(
                        10 * log10(entryOriginalEnergy / count / (32768.0 * 32768.0) + 1e-12),
                        10 * log10(entryMixEnergy / count / (32768.0 * 32768.0) + 1e-12),
                    )
                }
            }
        }
        val silenceFrom = maxOf(from, transition.endFrame)
        if (silenceFrom < frame + frames) {
            java.util.Arrays.fill(pcm, ((silenceFrom - frame) * 4).toInt(), frames * 4, 0)
        }
    }

    override fun close() = channel.close()
}
