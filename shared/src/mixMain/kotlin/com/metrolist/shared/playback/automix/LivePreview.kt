package com.metrolist.shared.playback.automix

import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.playback.MixTempo
import com.metrolist.shared.playback.MixingTransitionSpec
import com.metrolist.shared.playback.normalizationBoostPcm16
import com.metrolist.shared.utils.Logger
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import org.metrolist.beatweave.MixCancelledException
import kotlin.concurrent.Volatile
import kotlin.math.roundToLong

private const val TAG = "MixPreview"
private const val PREVIEW_BLOCK_FRAMES = 1024
private const val LOOP_BARS = 2
private const val EDIT_FADE_SECONDS = 0.02

// Decoded on either side of what plays, so nudging a song doesn't decode it again.
private const val SPARE_SECONDS = 10.0

/** The audio output of the preview. [write] blocks while its buffer is full, until the preview is stopped. */
internal interface PreviewOutput : AutoCloseable {
    val playedFrames: Long

    fun write(
        samples: ShortArray,
        frames: Int,
        isStopped: () -> Boolean,
    )
}

/** One song of the preview, with only the part around the blend decoded. */
private class PreviewSong(
    source: MixPreviewSource,
) : SynchronizedObject() {
    private val file = MixFile(source.path)
    val gain = source.gain
    private var decoded: SongPcm? = null
    private var span = 0.0..0.0

    fun covering(
        from: Double,
        to: Double,
        rate: Int?,
        isCancelled: () -> Boolean,
    ): SongPcm =
        synchronized(this) {
            decoded?.let { if (from.coerceAtLeast(0.0) >= span.start && to <= span.endInclusive) return it }
            decoded = null
            val window = AutomixWindow.around(from..to, SPARE_SECONDS)
            return Automix.holdingAnalysis { decodeAutomixTrack(file, rate, window, isCancelled) }.also {
                decoded = it
                span = window.startSeconds!!..to + SPARE_SECONDS
            }
        }
}

internal actual fun mixingLivePreview(onFocusLost: () -> Unit): MixingLivePreview = LivePreview(onFocusLost)

private class LivePreview(
    private val onFocusLost: () -> Unit,
) : SynchronizedObject(),
    MixingLivePreview {
    @Volatile override var volume: Float = 0f
    override val status = MutableStateFlow(MixPreviewStatus.STOPPED)
    override val playhead = MutableStateFlow<MixPreviewPlayhead?>(null)
    override val matched = MutableStateFlow(true)

    @Volatile private var songs: Pair<PreviewSong, PreviewSong>? = null

    @Volatile private var spec: MixingTransitionSpec? = null
    private var timing: Timing? = null
    private var outgoingTempo: MixTempo? = null
    private var incomingTempo: MixTempo? = null
    private var session: Session? = null
    private var abandonFocus: (() -> Unit)? = null

    override suspend fun load(
        outgoing: MixPreviewSource,
        incoming: MixPreviewSource,
    ): Boolean =
        withContext(mixIoDispatcher) {
            val job = coroutineContext.job
            val pair = PreviewSong(outgoing) to PreviewSong(incoming)
            try {
                synchronized(this@LivePreview) { timing }?.let { decode(pair, it) { !job.isActive } }
                songs = pair
                true
            } catch (error: MixCancelledException) {
                throw CancellationException("Preview closed", error)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Logger.w(TAG, "Couldn't decode the preview", error)
                false
            }
        }

    /** Both songs through the blend and [LOOP_BARS] on either side. */
    private fun decode(
        songs: Pair<PreviewSong, PreviewSong>,
        at: Timing,
        isCancelled: () -> Boolean,
    ): Pair<SongPcm, SongPcm> {
        val spare = LOOP_BARS * at.bar
        val outgoing = songs.first.covering(at.fadeStart - spare, at.fadeEnd + spare, null, isCancelled)
        val end = at.incomingSeconds(at.fadeEnd + spare) + 0.1
        return outgoing to songs.second.covering(at.incomingStart, end, outgoing.sampleRate, isCancelled)
    }

    override fun update(spec: MixingTransitionSpec): Unit =
        synchronized(this) {
            val before = this.spec
            // Style and curve edits keep the running clock and stretcher.
            if (before != null && before.outgoingStartMs == spec.outgoingStartMs && before.incomingStartMs == spec.incomingStartMs &&
                before.bars == spec.bars && before.beatMatch == spec.beatMatch && before.timedSeconds == spec.timedSeconds
            ) {
                this.spec = spec
            } else {
                replace(spec)
            }
        }

    override fun retime(
        outgoingAnalysis: SongAnalysisEntity?,
        incomingAnalysis: SongAnalysisEntity?,
        spec: MixingTransitionSpec,
    ): Unit =
        synchronized(this) {
            val before = outgoingTempo to incomingTempo
            outgoingTempo = outgoingAnalysis?.tempo
            incomingTempo = incomingAnalysis?.tempo
            // A row can also be rewritten just to add the key.
            if (before.first.sameBeats(outgoingTempo) && before.second.sameBeats(incomingTempo)) update(spec) else replace(spec)
        }

    private fun MixTempo?.sameBeats(other: MixTempo?) =
        this?.bpm == other?.bpm && this?.beats.contentEquals(other?.beats) && this?.downbeats.contentEquals(other?.downbeats)

    private fun replace(spec: MixingTransitionSpec) {
        timing = timingOf(spec, outgoingTempo, incomingTempo).also { matched.value = it.plan != null }
        this.spec = spec
        if (session != null) play(leadBars = 1)
    }

    override fun play(leadBars: Int): Unit =
        synchronized(this) {
            val songs = songs ?: return
            if (abandonFocus == null) abandonFocus = requestPreviewFocus(::loseFocus) ?: return
            session?.stopped = true
            status.value = MixPreviewStatus.LOADING
            val next = Session(songs, spec ?: return, timing ?: return, outgoingTempo, leadBars)
            session = next
            startPreviewWorker { next.run() }
        }

    private fun loseFocus(): Unit =
        synchronized(this) {
            if (abandonFocus == null) return
            close()
            onFocusLost()
        }

    override fun stop(): Unit =
        synchronized(this) {
            session?.stopped = true
            session = null
            status.value = MixPreviewStatus.STOPPED
            playhead.value = null
        }

    override fun close(): Unit =
        synchronized(this) {
            stop()
            abandonFocus?.invoke()
            abandonFocus = null
        }

    /** One playback on its own thread and output, from a Play to a Stop or the next one. */
    private inner class Session(
        private val songs: Pair<PreviewSong, PreviewSong>,
        private var current: MixingTransitionSpec,
        private val at: Timing,
        private val tempo: MixTempo?,
        private val leadBars: Int,
    ) {
        @Volatile var stopped = false

        fun run() {
            try {
                playBlend()
            } catch (error: Exception) {
                if (!stopped) Logger.w(TAG, "Preview failed", error)
            } finally {
                synchronized(this@LivePreview) { if (session === this) stop() }
            }
        }

        private fun playBlend() {
            val (outgoing, incoming) = decode(songs, at) { stopped }
            val rate = outgoing.sampleRate
            val outgoingGain = songs.first.gain
            val gain = songs.second.gain / outgoingGain
            val mixGain = maxOf(outgoingGain, songs.second.gain)

            fun newBlend() = Blend(at, rate, outgoing.endFrame, incoming::read)
            var blend = newBlend()
            val fadeStart = blend.start
            val bar = (at.bar * rate).roundToLong()
            val loopStart = (fadeStart - LOOP_BARS * bar).coerceAtLeast(0L)
            val loopEnd = blend.fadeEnd + LOOP_BARS * bar
            val startGain = blend.levelMatch(outgoing::read) { stopped }

            fun mixOf(spec: MixingTransitionSpec) =
                AutomatedMix(rate, at.fadeStart, at.fadeEnd, gain, startGain, spec.automation(), tempo?.at(at.fadeStart)?.bpm)

            var mix = mixOf(current)
            var replacedMix: AutomatedMix? = null
            var editStart = 0L
            val editFade = (EDIT_FADE_SECONDS * rate).toInt()
            var position = (fadeStart - leadBars * bar).coerceAtLeast(0L)
            var passStart = position
            val mixed = FloatArray(PREVIEW_BLOCK_FRAMES * 2)
            val replaced = FloatArray(PREVIEW_BLOCK_FRAMES * 2)

            /** Fades from [original] into the mix over [length] frames, [elapsed] of which are over. */
            fun fadeFrom(
                original: FloatArray,
                elapsed: Long,
                length: Int,
                count: Int,
            ) {
                for (i in 0 until (length - elapsed).coerceIn(0L, count.toLong()).toInt() * 2) {
                    mixed[i] = original[i] + (mixed[i] - original[i]) * ((elapsed + i / 2).toFloat() / length)
                }
            }

            Playback(rate).use { playback ->
                while (!stopped) {
                    // Start both the stretcher and the DSP exactly where the queue render starts.
                    val blockEnd = if (position < fadeStart) fadeStart else loopEnd
                    val count = minOf(PREVIEW_BLOCK_FRAMES.toLong(), blockEnd - position).toInt()
                    val a = outgoing.read(position, count)
                    if (position < fadeStart) {
                        a.normalize(outgoingGain)
                        a.copyInto(mixed)
                    } else {
                        val b = blend.readIncoming(position, count)
                        val next = spec ?: current
                        // Finish one edit's fade before picking up the latest edit.
                        if (replacedMix == null && next !== current) {
                            replacedMix = mix
                            editStart = position
                            mix = mixOf(next)
                            current = next
                        }
                        mix.process(position, a, b, count, mixed)
                        replacedMix?.let {
                            it.process(position, a, b, count, replaced)
                            fadeFrom(replaced, position - editStart, editFade, count)
                            if (position + count >= editStart + editFade) replacedMix = null
                        }
                        blend.handoff(position, count, mixed, gain.coerceAtMost(1f))
                        mixed.normalize(mixGain)
                        a.normalize(outgoingGain)
                        fadeFrom(a, position - fadeStart, entryBlendFrames(rate), count)
                    }
                    if (position - passStart < editFade || loopEnd - position - count < editFade) {
                        for (i in 0 until count * 2) {
                            val distance = minOf(position + i / 2 - passStart, loopEnd - 1 - position - i / 2)
                            mixed[i] *= (distance.toFloat() / editFade).coerceAtMost(1f)
                        }
                    }

                    val from = position
                    playback.write(mixed, count) { into ->
                        val frame = from + into
                        MixPreviewPlayhead(
                            outgoingSeconds = frame.toDouble() / rate,
                            incomingSeconds = if (frame >= fadeStart) blend.incomingFrame(frame).toDouble() / rate else null,
                        )
                    }

                    position += count
                    if (position >= loopEnd) {
                        position = loopStart
                        passStart = position
                        replacedMix = null
                        mix = mixOf(current)
                        blend = newBlend()
                    }
                }
            }
        }

        /** The player's normalization, limiter included. */
        private fun FloatArray.normalize(gain: Float) {
            if (gain == 1f) return
            for (i in indices) this[i] = if (gain > 1f) normalizationBoostPcm16(s16(this[i]), gain) / 32768f else this[i] * gain
        }

        /** The output, with the playhead of what it is playing rather than of what was last written. */
        private inner class Playback(
            private val rate: Int,
        ) : AutoCloseable {
            private val output = openPreviewOutput(rate)
            private val pending = ArrayDeque<Pair<Long, (Long) -> MixPreviewPlayhead>>()
            private val samples = ShortArray(PREVIEW_BLOCK_FRAMES * 2)
            private var written = 0L
            private var level = volume

            fun write(
                audio: FloatArray,
                frames: Int,
                head: (Long) -> MixPreviewPlayhead,
            ) {
                val target = volume
                val ramp = minOf(frames, rate / 100)
                for (i in 0 until frames * 2) {
                    val scale = level + (target - level) * (i / 2 + 1).coerceAtMost(ramp) / ramp
                    samples[i] = s16(audio[i] * scale)
                }
                level = target
                output.write(samples, frames) { stopped }
                // A stalled output clock must not retain an unbounded number of blend callbacks.
                check(pending.size < 128) { "Preview output stalled" }
                pending.addLast(written to head)
                written += frames
                val played = output.playedFrames
                while (pending.size > 1 && pending[1].first <= played) pending.removeFirst()
                val (start, shown) = pending.first()
                synchronized(this@LivePreview) {
                    if (session === this@Session) {
                        status.value = MixPreviewStatus.PLAYING
                        playhead.value = shown((played - start).coerceAtLeast(0L))
                    }
                }
            }

            override fun close() = output.close()
        }
    }
}
