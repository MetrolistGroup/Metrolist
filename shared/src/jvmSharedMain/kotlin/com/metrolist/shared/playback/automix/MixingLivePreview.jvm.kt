package com.metrolist.shared.playback.automix

import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.playback.BEATS_PER_BAR
import com.metrolist.shared.playback.MIXING_WAVEFORM_PER_SECOND
import com.metrolist.shared.playback.MixingTransitionSpec
import com.metrolist.shared.playback.crossfadeSeconds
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
import kotlin.math.abs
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
private const val SAME_TEMPO = 0.001
private const val WAIT_MS = 20L

/** The audio output of the preview. [write] blocks while its buffer is full. */
internal interface PreviewOutput : AutoCloseable {
    val playedFrames: Long

    fun write(
        samples: ShortArray,
        frames: Int,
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

/**
 * The blend's place in both songs, in seconds: it runs from [fadeStart] to [fadeEnd] on the outgoing song's clock, the
 * incoming song plays from [incomingStart] at [ratio] times its speed, and the outgoing one is gone after [handoff].
 */
private data class Timing(
    val fadeStart: Double,
    val fadeEnd: Double,
    val handoff: Double,
    val incomingStart: Double,
    val ratio: Double,
    val bar: Double,
)

actual class MixingLivePreview actual constructor() {
    private val statusState = MutableStateFlow(MixPreviewStatus.STOPPED)
    private val playheadState = MutableStateFlow<MixPreviewPlayhead?>(null)
    actual val status: StateFlow<MixPreviewStatus> = statusState.asStateFlow()
    actual val playhead: StateFlow<MixPreviewPlayhead?> = playheadState.asStateFlow()
    private val waveformState = MutableStateFlow(MixPreviewWaveforms())
    actual val waveforms: StateFlow<MixPreviewWaveforms> = waveformState.asStateFlow()

    @Volatile private var outgoing: PreviewTrack? = null

    @Volatile private var incoming: PreviewTrack? = null

    @Volatile private var spec: MixingTransitionSpec? = null

    @Volatile private var loadFailed = false

    @Volatile private var closed = false
    private var outgoingBpm: Double? = null
    private var outgoingTempo: MixTempo? = null
    private var incomingTempo: MixTempo? = null
    private var outgoingGain = 1f
    private var incomingGain = 1f
    private var timing: Timing? = null
    private var session: Session? = null
    private var abandonFocus: (() -> Unit)? = null

    // Every file this preview wrote, closed and deleted by close().
    private val files = mutableListOf<File>()
    private val opened = mutableListOf<FileStereoPcm>()

    actual suspend fun load(
        outgoing: MixPreviewSource,
        incoming: MixPreviewSource,
        outgoingAnalysis: SongAnalysisEntity?,
        incomingAnalysis: SongAnalysisEntity?,
        spec: MixingTransitionSpec,
    ) {
        outgoingBpm = outgoingAnalysis?.bpm
        outgoingTempo = outgoingAnalysis?.wholeSongTempo()
        incomingTempo = incomingAnalysis?.wholeSongTempo()
        outgoingGain = outgoing.gain
        incomingGain = incoming.gain
        // An edit made while the sources were being fetched wins over the spec they were fetched with.
        val current = synchronized(this) { (this.spec ?: spec).also(::apply) }
        withContext(Dispatchers.IO) {
            val job = coroutineContext.job
            val isCancelled = { closed || !job.isActive }
            try {
                val directory = checkNotNull(Automix.previewDirectory) { "Automix is unsupported" }
                // Only one editor previews at a time, so anything here is left from a process that died.
                directory.mkdirs()
                directory.listFiles().orEmpty().forEach(File::delete)
                val outgoingFile = File(outgoing.path)
                val incomingFile = File(incoming.path)
                val outgoingPart = AutomixWindow.around(current.outgoingStartMs / 1000.0)
                val incomingPart = AutomixWindow.around(current.incomingStartMs / 1000.0)
                val first = decode(directory, outgoingFile, null, outgoingPart, isCancelled)
                val rate = first.pcm.sampleRate
                this@MixingLivePreview.outgoing = first
                this@MixingLivePreview.incoming = decode(directory, incomingFile, rate, incomingPart, isCancelled)
                val wholeOutgoing = decode(directory, outgoingFile, rate, AutomixWindow.WHOLE, isCancelled)
                this@MixingLivePreview.outgoing = wholeOutgoing
                waveformState.value = MixPreviewWaveforms(outgoing = loudnessPeaks(wholeOutgoing.pcm, isCancelled))
                val wholeIncoming = decode(directory, incomingFile, rate, AutomixWindow.WHOLE, isCancelled)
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
            }
        }
    }

    private fun decode(
        directory: File,
        source: File,
        rate: Int?,
        window: AutomixWindow,
        isCancelled: () -> Boolean,
    ): PreviewTrack {
        val file = File(directory, "${System.nanoTime()}.f32")
        synchronized(files) { files += file }
        try {
            val decoded =
                Automix.holdingAnalysis {
                    decodeAutomixTrack(source, rate, file, withAnalysisAudio = false, window, isCancelled)
                }
            synchronized(files) { opened += decoded.pcm }
            return PreviewTrack(
                decoded.pcm,
                (decoded.startSeconds * decoded.pcm.sampleRate).roundToLong(),
                complete = window === AutomixWindow.WHOLE,
            )
        } finally {
            // close() may have run while this was being written.
            if (closed) file.delete()
        }
    }

    @Synchronized
    actual fun update(spec: MixingTransitionSpec) {
        val before = timing
        val playing = session?.takeIf { it.incomingAlone == null }
        if (playing != null && timingOf(spec) != before) {
            apply(spec)
            play(leadBars = 1)
        } else {
            apply(spec)
        }
    }

    private fun apply(spec: MixingTransitionSpec) {
        timing = timingOf(spec)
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
                loseFocus()
                running
            }
        // The thread reads the files being closed.
        last?.thread?.join(500)
        synchronized(files) {
            opened.forEach { runCatching { it.close() } }
            files.forEach(File::delete)
        }
    }

    /** Beat-matched exactly when the render would be, with the same snapped points. */
    private fun timingOf(spec: MixingTransitionSpec): Timing {
        val outgoingTempo = outgoingTempo
        val incomingTempo = incomingTempo
        val outgoingStart = spec.outgoingStartMs / 1000.0
        val incomingStart = spec.incomingStartMs / 1000.0
        val bar = crossfadeSeconds(1, outgoingBpm, fallbackSeconds = spec.blendSeconds(outgoingBpm) / spec.bars)
        val plan =
            if (spec.beatMatch && outgoingTempo?.bpm != null && incomingTempo?.bpm != null) {
                planBeatMatched(outgoingTempo, incomingTempo, outgoingStart, incomingStart, spec.bars, AUTOMIX_ANALYSIS_SAMPLE_RATE)
            } else {
                null
            }
        if (plan == null) {
            val end = outgoingStart + spec.blendSeconds(outgoingBpm)
            return Timing(outgoingStart, end, end, incomingStart, 1.0, bar)
        }
        val ratio =
            plan.secondBeatsPerCycle * outgoingTempo!!.bpm!! / (plan.firstBeatsPerCycle * incomingTempo!!.bpm!!)
        return Timing(
            fadeStart = plan.startSeconds,
            fadeEnd = plan.fadeEndSeconds,
            handoff = plan.fadeEndSeconds + RELEASE_SECONDS,
            incomingStart = plan.secondSourceTime(plan.startSeconds),
            ratio = if (abs(ratio - 1.0) < SAME_TEMPO) 1.0 else ratio,
            bar = 60.0 * BEATS_PER_BAR / outgoingTempo.bpm!!,
        )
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
            val fadeStart = (at.fadeStart * rate).roundToLong()
            val fadeEnd = (at.fadeEnd * rate).roundToLong()
            val handoff = (at.handoff * rate).roundToLong()
            val incomingStart = (at.incomingStart * rate).roundToLong()
            val bar = (at.bar * rate).roundToLong()
            val loopStart = (fadeStart - LOOP_BARS * bar).coerceAtLeast(0L)
            val loopEnd = fadeEnd + LOOP_BARS * bar
            var position = (fadeStart - leadBars * bar).coerceAtLeast(0L)

            fun incomingFrame(frame: Long) = incomingStart + ((frame - fadeStart) * at.ratio).roundToLong()
            val ready = {
                outgoing!!.covers(minOf(position, loopStart), loopEnd) &&
                    incoming!!.covers(incomingStart, incomingFrame(loopEnd) + rate / 10)
            }
            if (!await(ready)) return

            val startGain =
                levelMatch(
                    { frame, count -> outgoing!!.read(frame, count) },
                    { frame, count -> incoming!!.read(incomingFrame(frame), count) },
                    fadeStart,
                    fadeEnd,
                )

            fun mixOf(spec: MixingTransitionSpec) =
                AutomatedMix(
                    rate,
                    at.fadeStart,
                    at.fadeEnd,
                    incomingGain / outgoingGain,
                    startGain,
                    spec.automation(),
                    outgoingBpm,
                )

            fun stretcher() =
                if (at.ratio == 1.0) null else TimeStretch(at.ratio, rate, incomingStart) { frame, count -> incoming!!.read(frame, count) }

            var current = first
            var mix = mixOf(current)
            var stretch = stretcher()
            val history = ArrayDeque<Triple<Long, FloatArray, FloatArray>>()
            val editFade = (EDIT_FADE_SECONDS * rate).toInt()
            var fadeIn = true
            val mixed = FloatArray(PREVIEW_BLOCK_FRAMES * 2)
            val replaced = FloatArray(PREVIEW_BLOCK_FRAMES * 2)
            Playback(rate).use { playback ->
                while (!stopped) {
                    val count = minOf(PREVIEW_BLOCK_FRAMES.toLong(), loopEnd - position).toInt()
                    val a = outgoing!!.read(position, count)
                    if (position + count > handoff) a.fill(0f, ((handoff - position).coerceAtLeast(0L) * 2).toInt(), count * 2)
                    val b = FloatArray(count * 2)
                    // The incoming song is silent until the blend starts, then comes in from its start point.
                    val silent = (fadeStart - position).coerceIn(0L, count.toLong()).toInt()
                    if (silent < count) {
                        val stretched = stretch
                        if (stretched != null) {
                            stretched.read(b, silent, count - silent)
                        } else {
                            incoming!!.read(incomingFrame(position + silent), count - silent).copyInto(b, silent * 2)
                        }
                    }

                    val next = spec!!
                    var old: AutomatedMix? = null
                    // An edit that moved the blend replaces this session instead.
                    if (next !== current && !stopped) {
                        old = mix
                        mix = mixOf(next)
                        for ((frame, earlierA, earlierB) in history) mix.process(frame, earlierA, earlierB, earlierA.size / 2, replaced)
                        current = next
                    }
                    mix.process(position, a, b, count, mixed)
                    if (old != null) {
                        old.process(position, a, b, count, replaced)
                        for (i in 0 until minOf(count, editFade) * 2) {
                            mixed[i] = replaced[i] + (mixed[i] - replaced[i]) * ((i / 2).toFloat() / editFade)
                        }
                    }
                    if (fadeIn) {
                        for (i in 0 until minOf(count, editFade) * 2) mixed[i] *= (i / 2).toFloat() / editFade
                        fadeIn = false
                    }
                    if (position + count == loopEnd) {
                        for (i in 0 until minOf(count, editFade) * 2) mixed[count * 2 - 1 - i] *= (i / 2).toFloat() / editFade
                    }

                    val from = position
                    playback.write(mixed, count, outgoingGain) { into ->
                        val frame = from + into
                        MixPreviewPlayhead(
                            outgoingSeconds = if (frame < handoff) frame.toDouble() / rate else null,
                            incomingSeconds =
                                if (frame >= fadeStart) (incomingStart + (frame - fadeStart) * at.ratio) / rate else null,
                        )
                    }

                    history.addLast(Triple(position, a, b))
                    while (history.size * PREVIEW_BLOCK_FRAMES > WARM_UP_SECONDS * rate) history.removeFirst()
                    position += count
                    if (position >= loopEnd) {
                        position = loopStart
                        mix = mixOf(current)
                        stretch = stretcher()
                        history.clear()
                        fadeIn = true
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

            fun write(
                audio: FloatArray,
                frames: Int,
                gain: Float,
                head: (Long) -> MixPreviewPlayhead,
            ) {
                for (i in 0 until frames * 2) samples[i] = s16(audio[i] * gain)
                pending.addLast(written to head)
                output.write(samples, frames)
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

/** The stored beats of the whole song, as a beat-matched blend uses them. */
private fun SongAnalysisEntity.wholeSongTempo(): MixTempo? {
    val seconds = waveform?.let { it.size.toDouble() / MIXING_WAVEFORM_PER_SECOND } ?: return null
    return toTempo(0.0, seconds)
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
