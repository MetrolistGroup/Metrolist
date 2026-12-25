package com.metrolist.android.playback

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessorChain
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioOutput
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import java.nio.ByteBuffer

internal class AudioPlayoutTracker {
    @Volatile var waitingForStart = false

    @Volatile var fade: PcmCrossfade.Fade? = null
    val pcmOutput: OutputProgress? get() = output?.takeIf { it.crossfade != null }

    internal class OutputProgress(
        val config: AudioOutputProvider.OutputConfig,
        val audioOutput: AudioOutput,
    ) {
        val crossfade =
            if (config.encoding == C.ENCODING_PCM_16BIT && !config.isOffload && !config.isTunneling) PcmCrossfade(this) else null

        @Volatile var writtenBytes = 0L

        @Volatile private var position = Position(-1L, playing = false)
        val positionUs: Long get() = position.us

        fun updatePosition(
            positionUs: Long,
            playing: Boolean = position.playing,
        ) {
            position = Position(positionUs, playing)
        }

        // Media3 can go 250 ms between position reads, so carry the last one forward. Paused or starved output does not advance.
        fun currentPositionUs(speed: Float): Long {
            val last = position
            if (last.us <= 0L || !last.playing) return last.us.coerceAtLeast(0L)
            val rate = if (config.usePlaybackParameters) speed else 1f
            val estimateUs = last.us + ((SystemClock.elapsedRealtime() - last.readAtMs) * 1_000L * rate).toLong()
            return minOf(estimateUs, writtenDurationUs() ?: estimateUs).coerceAtLeast(last.us)
        }

        // AudioTrack positions already count media time when it applies the playback speed itself.
        fun mediaUs(
            outputUs: Long,
            speed: Float,
        ): Float = if (config.usePlaybackParameters) outputUs.toFloat() else outputUs * speed

        fun writtenDurationUs(): Long? =
            if (Util.isEncodingLinearPcm(config.encoding)) {
                Util.sampleCountToDurationUs(
                    writtenBytes / Util.getPcmFrameSize(config.encoding, Integer.bitCount(config.channelMask)),
                    config.sampleRate,
                )
            } else {
                null
            }
    }

    private class Position(
        val us: Long,
        val playing: Boolean,
    ) {
        val readAtMs = SystemClock.elapsedRealtime()
    }

    internal class Checkpoint(
        val output: OutputProgress?,
        @Volatile var endUs: Long? = null,
    )

    @Volatile private var output: OutputProgress? = null
    private var processingParameters = PlaybackParameters.DEFAULT
    private var pendingCheckpoint: Checkpoint? = null

    fun checkpoint(parameters: PlaybackParameters): Checkpoint {
        val current = output
        return Checkpoint(current).also { checkpoint ->
            if (current?.config?.usePlaybackParameters == true || processingParameters == parameters) {
                checkpoint.endUs = current?.writtenDurationUs()
            } else {
                pendingCheckpoint = checkpoint
            }
        }
    }

    fun hasPlayed(checkpoint: Checkpoint): Boolean =
        checkpoint.output == null || checkpoint.output !== output ||
            checkpoint.endUs?.let { checkpoint.output.positionUs > it } == true

    fun wrap(processors: AudioProcessorChain): AudioProcessorChain =
        object : AudioProcessorChain by processors {
            override fun applyPlaybackParameters(playbackParameters: PlaybackParameters): PlaybackParameters =
                processors.applyPlaybackParameters(playbackParameters).also { applied ->
                    processingParameters = applied
                    // Media3 calls this only after writing the previous processors' tails to the output.
                    pendingCheckpoint?.let { checkpoint ->
                        checkpoint.endUs = output?.writtenDurationUs()
                        pendingCheckpoint = null
                    }
                }
        }

    fun wrap(provider: AudioOutputProvider): AudioOutputProvider =
        object : ForwardingAudioOutputProvider(provider) {
            override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput {
                val delegate = super.getAudioOutput(config)
                var progress = OutputProgress(config, delegate).also { output = it }
                return object : ForwardingAudioOutput(delegate) {
                    override fun write(
                        buffer: ByteBuffer,
                        encodedAccessUnitCount: Int,
                        presentationTimeUs: Long,
                    ): Boolean {
                        val before = buffer.position()
                        val handled =
                            progress.crossfade?.write(buffer, waitingForStart, fade, encodedAccessUnitCount, presentationTimeUs)
                                ?: super.write(buffer, encodedAccessUnitCount, presentationTimeUs)
                        progress.writtenBytes += buffer.position() - before
                        return handled
                    }

                    override fun getPositionUs(): Long = super.getPositionUs().also { progress.updatePosition(it) }

                    override fun play() {
                        super.play()
                        progress.updatePosition(super.getPositionUs(), playing = true)
                    }

                    override fun pause() {
                        super.pause()
                        progress.updatePosition(super.getPositionUs(), playing = false)
                    }

                    override fun flush() {
                        super.flush()
                        progress = OutputProgress(config, delegate).also { output = it }
                    }

                    override fun release() {
                        super.release()
                        if (output === progress) output = null
                    }
                }
            }
        }
}
