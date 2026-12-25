package com.metrolist.shared.playback.automix

import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.playback.MixTempo
import com.metrolist.shared.playback.MixingTransitionSpec
import com.metrolist.shared.playback.normalizationBoostPcm16
import com.metrolist.shared.utils.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import org.metrolist.beatweave.MixCancelledException
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

private const val TAG = "MixPreview"
private const val PREVIEW_BLOCK_FRAMES = 1024
private const val LOOP_BARS = 2
private const val EDIT_FADE_SECONDS = 0.02

// What a new mix is run over first, so its filters and effect tails are where the old ones were.
private const val WARM_UP_SECONDS = 2.0
private const val WAIT_MS = 20L

/** The audio output of the preview. [write] blocks while its buffer is full, until the preview is stopped. */
internal interface PreviewOutput : AutoCloseable {
    val playedFrames: Long

    fun write(
        samples: ShortArray,
        frames: Int,
        isStopped: () -> Boolean,
    )
}

/** Interleaved 16-bit stereo at [sampleRate]. */
internal expect fun openPreviewOutput(sampleRate: Int): PreviewOutput

/** Takes audio focus where the platform has it, calling [onLost] to stop; returns how to give it up, or null when refused. */
internal expect fun requestPreviewFocus(onLost: () -> Unit): (() -> Unit)?

/** A decoded part of a song, or all of it, on the song's own frames. */
private class PreviewTrack(
    val pcm: FileStereoPcm,
    private val offsetFrames: Long,
    val complete: Boolean,
) {
    val endFrame get() = offsetFrames + pcm.frameCount

    fun covers(
        from: Long,
        to: Long,
    ) = complete || (from >= offsetFrames && to <= endFrame)

    fun read(
        frame: Long,
        count: Int,
    ) = pcm.readFrames(frame - offsetFrames, count, pcm.sampleRate)
}

actual class MixingLivePreview actual constructor(
    private val onFocusLost: () -> Unit,
) {
    @Volatile actual var volume: Float = 0f
    private val readyState = MutableStateFlow(false)
    actual val ready: StateFlow<Boolean> = readyState.asStateFlow()
    private val statusState = MutableStateFlow(MixPreviewStatus.STOPPED)
    private val playheadState = MutableStateFlow<MixPreviewPlayhead?>(null)
    actual val status: StateFlow<MixPreviewStatus> = statusState.asStateFlow()
    actual val playhead: StateFlow<MixPreviewPlayhead?> = playheadState.asStateFlow()
    private val waveformState = MutableStateFlow(MixPreviewWaveforms())
    actual val waveforms: StateFlow<MixPreviewWaveforms> = waveformState.asStateFlow()
    private val matchedState = MutableStateFlow(true)
    actual val matched: StateFlow<Boolean> = matchedState.asStateFlow()

    @Volatile private var outgoing: PreviewTrack? = null

    @Volatile private var incoming: PreviewTrack? = null

    @Volatile private var spec: MixingTransitionSpec? = null

    @Volatile private var loadFailed = false

    @Volatile private var closed = false
    private var outgoingTempo: MixTempo? = null
    private var incomingTempo: MixTempo? = null
    private var outgoingGain = 1f
    private var incomingGain = 1f
    private var timing: Timing? = null
    private var session: Session? = null
    private var abandonFocus: (() -> Unit)? = null

    // Playback may briefly reuse completed decodes after the editor closes.
    private val files = mutableListOf<File>()
    private val opened = mutableListOf<FileStereoPcm>()

    actual suspend fun load(
        outgoing: MixPreviewSource,
        incoming: MixPreviewSource,
        outgoingAnalysis: SongAnalysisEntity?,
        incomingAnalysis: SongAnalysisEntity?,
        spec: MixingTransitionSpec,
    ): Boolean {
        outgoingTempo = outgoingAnalysis?.tempo
        incomingTempo = incomingAnalysis?.tempo
        outgoingGain = outgoing.gain
        incomingGain = incoming.gain
        // An edit made while the sources were being fetched wins over the spec they were fetched with.
        val current = synchronized(this) { (this.spec ?: spec).also(::apply) }
        withContext(Dispatchers.IO) {
            val job = coroutineContext.job
            val isCancelled = { closed || !job.isActive }
            val generation = AutomixCache.generation
            try {
                val directory = checkNotNull(Automix.previewDirectory) { "Automix is unsupported" }
                // Only one editor previews at a time. Drop the previous session, including any abandoned files.
                directory.mkdirs()
                AutomixCache.audioFiles(directory).forEach(File::delete)
                val outgoingFile = File(outgoing.path)
                val incomingFile = File(incoming.path)
                val outgoingPart = AutomixWindow.around(current.outgoingStartMs / 1000.0)
                val incomingPart = AutomixWindow.around(current.incomingStartMs / 1000.0)
                val first = decode(directory, outgoingFile, null, outgoingPart, generation, isCancelled)
                val rate = first.pcm.sampleRate
                this@MixingLivePreview.outgoing = first
                this@MixingLivePreview.incoming = decode(directory, incomingFile, rate, incomingPart, generation, isCancelled)
                readyState.value = true
                val wholeOutgoing = decode(directory, outgoingFile, rate, AutomixWindow.WHOLE, generation, isCancelled)
                this@MixingLivePreview.outgoing = wholeOutgoing
                waveformState.value = MixPreviewWaveforms(outgoing = loudnessPeaks(wholeOutgoing.pcm, isCancelled))
                val wholeIncoming = decode(directory, incomingFile, rate, AutomixWindow.WHOLE, generation, isCancelled)
                this@MixingLivePreview.incoming = wholeIncoming
                waveformState.value =
                    MixPreviewWaveforms(waveformState.value.outgoing, loudnessPeaks(wholeIncoming.pcm, isCancelled))
            } catch (error: MixCancelledException) {
                throw CancellationException("Preview closed", error)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                Logger.w(TAG, "Couldn't decode the preview", error)
                loadFailed = true
                readyState.value = false
            }
        }
        return !loadFailed
    }

    private fun decode(
        directory: File,
        source: File,
        rate: Int?,
        window: AutomixWindow,
        generation: Long,
        isCancelled: () -> Boolean,
    ): PreviewTrack {
        val file = File(directory, "${System.nanoTime()}.f32")
        synchronized(files) {
            if (closed) throw MixCancelledException()
            files += file
        }
        val decoded =
            try {
                Automix.holdingAnalysis {
                    decodeAutomixTrack(source, rate, file, withAnalysisAudio = false, window, isCancelled)
                }
            } catch (error: Throwable) {
                file.delete()
                throw error
            }
        synchronized(files) {
            if (closed) {
                decoded.pcm.close()
                file.delete()
                throw MixCancelledException()
            }
            opened += decoded.pcm
            Automix.sharePreview(source, decoded, window, generation)
        }
        return PreviewTrack(
            decoded.pcm,
            (decoded.startSeconds * decoded.pcm.sampleRate).roundToLong(),
            complete = window === AutomixWindow.WHOLE,
        )
    }

    @Synchronized
    actual fun update(spec: MixingTransitionSpec) {
        val before = this.spec
        // Style and curve edits keep the running clock, stretcher and filter history.
        if (before != null && before.outgoingStartMs == spec.outgoingStartMs && before.incomingStartMs == spec.incomingStartMs &&
            before.bars == spec.bars && before.beatMatch == spec.beatMatch && before.timedSeconds == spec.timedSeconds
        ) {
            this.spec = spec
            return
        }
        apply(spec)
        if (session?.let { it.incomingAlone == null } == true) play(leadBars = 1)
    }

    @Synchronized
    actual fun retime(
        outgoingAnalysis: SongAnalysisEntity?,
        incomingAnalysis: SongAnalysisEntity?,
        spec: MixingTransitionSpec,
    ) {
        val before = outgoingTempo to incomingTempo
        outgoingTempo = outgoingAnalysis?.tempo
        incomingTempo = incomingAnalysis?.tempo
        // A row can also be rewritten just to add the key.
        if (before.first.sameBeats(outgoingTempo) && before.second.sameBeats(incomingTempo)) return update(spec)
        apply(spec)
        if (session?.let { it.incomingAlone == null } == true) play(leadBars = 1)
    }

    private fun MixTempo?.sameBeats(other: MixTempo?) =
        this?.bpm == other?.bpm && this?.beats.contentEquals(other?.beats) && this?.downbeats.contentEquals(other?.downbeats)

    private fun apply(spec: MixingTransitionSpec) {
        timing = timingOf(spec, outgoingTempo, incomingTempo).also { matchedState.value = it.plan != null }
        this.spec = spec
    }

    @Synchronized
    actual fun play(leadBars: Int) {
        start(Session(leadBars = leadBars, incomingAlone = null, fromSeconds = 0.0))
    }

    @Synchronized
    actual fun playSong(
        incoming: Boolean,
        fromSeconds: Double,
    ) {
        start(Session(leadBars = 0, incomingAlone = incoming, fromSeconds = fromSeconds))
    }

    private fun start(next: Session) {
        if (closed || loadFailed) return
        if (abandonFocus == null) abandonFocus = requestPreviewFocus(::loseFocus) ?: return
        session?.stopped = true
        session = next
        statusState.value = MixPreviewStatus.LOADING
        next.thread = thread(name = TAG) { next.run() }
    }

    @Synchronized
    private fun loseFocus() {
        if (closed || abandonFocus == null) return
        releaseFocus()
        onFocusLost()
    }

    @Synchronized
    actual fun releaseFocus() {
        stop()
        abandonFocus?.invoke()
        abandonFocus = null
    }

    @Synchronized
    actual fun stop() {
        session?.stopped = true
        session = null
        statusState.value = MixPreviewStatus.STOPPED
        playheadState.value = null
    }

    actual fun close() {
        closed = true
        val last =
            synchronized(this) {
                val running = session
                releaseFocus()
                running
            }
        // The thread reads the files being closed.
        last?.thread?.join(500)
        synchronized(files) {
            opened.forEach { runCatching { it.close() } }
            Automix.releasePreview(files)
        }
    }

    /** One playback on its own thread and output, from a Play to a Stop or the next one. */
    private inner class Session(
        val leadBars: Int,
        val incomingAlone: Boolean?,
        val fromSeconds: Double,
    ) {
        @Volatile var stopped = false
        var thread: Thread? = null

        fun run() {
            try {
                if (incomingAlone == null) playBlend() else playAlone(incomingAlone)
            } catch (error: Throwable) {
                if (!stopped) Logger.w(TAG, "Preview failed", error)
            } finally {
                synchronized(this@MixingLivePreview) { if (session === this) stop() }
            }
        }

        /** Waits until [ready]; false when stopped or the audio can't be decoded. */
        private fun await(ready: () -> Boolean): Boolean {
            while (!stopped && !loadFailed) {
                if (ready()) return true
                Thread.sleep(WAIT_MS)
            }
            return false
        }

        private fun publish(
            state: MixPreviewStatus,
            head: MixPreviewPlayhead?,
        ) = synchronized(this@MixingLivePreview) {
            if (session === this) {
                statusState.value = state
                playheadState.value = head
            }
        }

        private fun playAlone(incomingSong: Boolean) {
            fun track() = if (incomingSong) incoming else outgoing
            val rate = if (await { track() != null }) track()!!.pcm.sampleRate else return
            var frame = (fromSeconds * rate).toLong().coerceAtLeast(0L)
            if (!await { track()!!.covers(frame, frame + rate) }) return
            val gain = if (incomingSong) incomingGain else outgoingGain
            Playback(rate).use { playback ->
                while (!stopped) {
                    if (!await { track()!!.covers(frame, frame + PREVIEW_BLOCK_FRAMES) }) return
                    val track = track()!!
                    if (track.complete && frame >= track.endFrame) break
                    val samples = track.read(frame, PREVIEW_BLOCK_FRAMES)
                    val from = frame
                    playback.write(samples, PREVIEW_BLOCK_FRAMES, gain) { into ->
                        val seconds = (from + into).toDouble() / rate
                        MixPreviewPlayhead(seconds.takeUnless { incomingSong }, seconds.takeIf { incomingSong })
                    }
                    frame += PREVIEW_BLOCK_FRAMES
                }
                playback.drain()
            }
        }

        private fun playBlend() {
            if (!await { outgoing != null && incoming != null }) return
            val rate = outgoing!!.pcm.sampleRate
            val (first, at) = synchronized(this@MixingLivePreview) { spec!! to timing!! }

            fun newBlend() = Blend(at, rate, outgoing!!.endFrame) { frame, count -> incoming!!.read(frame, count) }
            var blend = newBlend()
            val fadeStart = blend.start
            val fadeEnd = blend.fadeEnd
            val bar = (at.bar * rate).roundToLong()
            val loopStart = (fadeStart - LOOP_BARS * bar).coerceAtLeast(0L)
            val loopEnd = fadeEnd + LOOP_BARS * bar
            var position = (fadeStart - leadBars * bar).coerceAtLeast(0L)
            if (!await {
                    outgoing!!.covers(minOf(position, loopStart), loopEnd) &&
                        incoming!!.covers(blend.incomingFrame(fadeStart), blend.incomingFrame(loopEnd) + rate / 10)
                }
            ) {
                return
            }
            // The whole song may have replaced the first window while we waited.
            blend = newBlend()
            val startGain = blend.levelMatch({ frame, count -> outgoing!!.read(frame, count) }, { stopped })
            val gain = incomingGain / outgoingGain
            val mixGain = maxOf(outgoingGain, incomingGain)

            fun normalized(
                sample: Float,
                gain: Float,
            ): Float = if (gain > 1f) normalizationBoostPcm16(s16(sample), gain) / 32768f else sample * gain

            fun mixOf(spec: MixingTransitionSpec) =
                AutomatedMix(
                    rate,
                    at.fadeStart,
                    at.fadeEnd,
                    gain,
                    startGain,
                    spec.automation(),
                    outgoingTempo?.at(at.fadeStart)?.bpm,
                )

            var current = first
            var mix = mixOf(current)
            val history = ArrayDeque<Triple<Long, FloatArray, FloatArray>>()
            val editFade = (EDIT_FADE_SECONDS * rate).toInt()
            val entryFade = entryBlendFrames(rate)
            var passStart = position
            var old: AutomatedMix? = null
            var editStart = 0L
            val mixed = FloatArray(PREVIEW_BLOCK_FRAMES * 2)
            val replaced = FloatArray(PREVIEW_BLOCK_FRAMES * 2)

            fun fadeFrom(
                original: FloatArray,
                elapsed: Long,
                length: Int,
                count: Int,
                originalGain: Float = 1f,
            ) {
                if (elapsed >= length) return
                for (i in 0 until minOf(count, length - elapsed.toInt()) * 2) {
                    val source = normalized(original[i], originalGain)
                    mixed[i] = source + (mixed[i] - source) * ((elapsed + i / 2).toFloat() / length)
                }
            }

            Playback(rate).use { playback ->
                while (!stopped) {
                    // Start both the stretcher and the DSP exactly where the queue render starts.
                    val blockEnd = if (position < fadeStart) fadeStart else loopEnd
                    val count = minOf(PREVIEW_BLOCK_FRAMES.toLong(), blockEnd - position).toInt()
                    val a = outgoing!!.read(position, count)
                    if (position < fadeStart) {
                        for (i in 0 until count * 2) mixed[i] = normalized(a[i], outgoingGain)
                    } else {
                        val b = blend.readIncoming(position, count)
                        val next = spec!!
                        // Finish one edit fade before picking up the latest edit.
                        if (old == null && next !== current && !stopped) {
                            if (position > fadeStart) old = mix
                            editStart = position
                            mix = mixOf(next)
                            for ((frame, earlierA, earlierB) in history) mix.process(frame, earlierA, earlierB, earlierA.size / 2, replaced)
                            current = next
                        }
                        mix.process(position, a, b, count, mixed)
                        old?.let {
                            it.process(position, a, b, count, replaced)
                            fadeFrom(replaced, position - editStart, editFade, count)
                            if (position + count >= editStart + editFade) old = null
                        }
                        blend.handoff(position, count, mixed, gain.coerceAtMost(1f))
                        if (mixGain != 1f) {
                            for (i in 0 until count * 2) mixed[i] = normalized(mixed[i], mixGain)
                        }
                        fadeFrom(a, position - fadeStart, entryFade, count, outgoingGain)
                        history.addLast(Triple(position, a, b))
                        while (history.size * PREVIEW_BLOCK_FRAMES > WARM_UP_SECONDS * rate) history.removeFirst()
                    }
                    if (position - passStart < editFade || loopEnd - position - count < editFade) {
                        for (i in 0 until count) {
                            val distance = minOf(position + i - passStart, loopEnd - 1 - position - i)
                            val scale = (distance.toFloat() / editFade).coerceAtMost(1f)
                            mixed[2 * i] *= scale
                            mixed[2 * i + 1] *= scale
                        }
                    }

                    val from = position
                    playback.write(mixed, count, 1f) { into ->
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
                        old = null
                        mix = mixOf(current)
                        blend = newBlend()
                        history.clear()
                    }
                }
            }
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
                gain: Float,
                head: (Long) -> MixPreviewPlayhead,
            ) {
                val target = volume
                val ramp = if (level == target) 0 else minOf(frames, rate / 100)
                for (frame in 0 until ramp) {
                    val scale = gain * (level + (target - level) * (frame + 1) / ramp)
                    val i = frame * 2
                    samples[i] = s16(audio[i] * scale)
                    samples[i + 1] = s16(audio[i + 1] * scale)
                }
                level = target
                val scale = gain * level
                for (i in ramp * 2 until frames * 2) samples[i] = s16(audio[i] * scale)
                output.write(samples, frames) { stopped }
                // A stalled output clock must not retain an unbounded number of blend callbacks.
                check(pending.size < 128) { "Preview output stalled" }
                pending.addLast(written to head)
                written += frames
                report()
            }

            private fun report() {
                val played = output.playedFrames
                while (pending.size > 1 && pending[1].first <= played) pending.removeFirst()
                val (start, head) = pending.firstOrNull() ?: return
                publish(MixPreviewStatus.PLAYING, head((played - start).coerceAtLeast(0L)))
            }

            fun drain() {
                while (!stopped && output.playedFrames < written) {
                    report()
                    Thread.sleep(WAIT_MS)
                }
            }

            override fun close() = output.close()
        }
    }
}

private const val LOUD_PERCENTILE = 0.98
private const val PEAK_POWER = 1.5f

/** The RMS of every 1/[MIXING_PEAKS_PER_SECOND] s of [pcm] against its 98th percentile, to the power of 1.5, as 0–255. */
private fun loudnessPeaks(
    pcm: FileStereoPcm,
    isCancelled: () -> Boolean,
): ByteArray {
    // The bins' length in frames needn't be whole, so each starts where its own time falls.
    fun firstFrame(bin: Int) = bin.toLong() * pcm.sampleRate / MIXING_PEAKS_PER_SECOND
    val rms = FloatArray((pcm.frameCount * MIXING_PEAKS_PER_SECOND / pcm.sampleRate).toInt())
    var bin = 0
    while (bin < rms.size) {
        if (isCancelled()) throw MixCancelledException()
        val last = minOf(bin + MIXING_PEAKS_PER_SECOND, rms.size)
        val from = firstFrame(bin)
        val samples = pcm.readFrames(from, (firstFrame(last) - from).toInt(), pcm.sampleRate)
        while (bin < last) {
            val start = (firstFrame(bin) - from).toInt() * 2
            val end = (firstFrame(bin + 1) - from).toInt() * 2
            var sum = 0f
            for (i in start until end) sum += samples[i] * samples[i]
            rms[bin++] = sqrt(sum / (end - start).coerceAtLeast(1))
        }
    }
    val sorted = rms.copyOf().apply { sort() }
    val loud = sorted.getOrElse((sorted.size * LOUD_PERCENTILE).toInt()) { 0f }.takeIf { it > 0f } ?: return ByteArray(rms.size)
    return ByteArray(rms.size) { ((rms[it] / loud).coerceAtMost(1f).pow(PEAK_POWER) * 255f).roundToInt().toByte() }
}
