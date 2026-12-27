package com.metrolist.shared.playback.ffmpeg

import com.metrolist.shared.equalizer.AudioSpectrumMeter
import com.metrolist.shared.equalizer.EqualizerConfiguration
import com.metrolist.shared.equalizer.EqualizerProfile
import com.metrolist.shared.equalizer.EqualizerProfiles
import com.metrolist.shared.equalizer.MAX_AUDIO_BOOST_DB
import com.metrolist.shared.equalizer.MIN_AUDIO_PREAMP_DB
import com.metrolist.shared.equalizer.ParametricEqualizer
import com.metrolist.shared.playback.automix.AUTOMIX_HANDOFF_TOLERANCE_MS
import com.metrolist.shared.playback.automix.AutomixSplicer
import com.metrolist.shared.playback.automix.AutomixTransition
import com.metrolist.shared.playback.normalizationBoostPcm16
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import java.util.ArrayDeque
import java.util.concurrent.Executors
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.SourceDataLine
import kotlin.math.abs
import kotlin.math.exp

private data class RenderedAudioChunk(
    val data: ByteArray,
    val playbackSpeed: Float,
)

private val audioLineControlExecutor =
    Executors.newCachedThreadPool { task ->
        Thread(task, "AudioLineControl-Worker").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY + 2
        }
    }

class AudioRenderer internal constructor(
    private val sampleRate: Int,
    private val channelCount: Int,
    private val lineFactory: ((AudioFormat, Int) -> SourceDataLine)?,
    private val configuration: () -> EqualizerConfiguration,
    private val silenceSettings: () -> Pair<Boolean, Boolean>,
    initialDevice: Any? = null,
) {
    constructor(sampleRate: Int, channelCount: Int, preferredDevice: Any? = null) :
        this(sampleRate, channelCount, null, { EqualizerProfiles.configuration }, {
            Settings.shared.skipSilence to
                Settings.shared.skipSilenceInstant
        }, preferredDevice)

    internal constructor(
        sampleRate: Int,
        channelCount: Int,
        line: SourceDataLine,
        silenceSettings: () -> Pair<Boolean, Boolean> = { false to false },
        activeEqualizer: () -> EqualizerProfile? = { null },
    ) : this(
        sampleRate,
        channelCount,
        { _, _ -> line },
        { EqualizerConfiguration(activeEqualizer(), Settings.shared.audioBoostDb.toDouble()) },
        silenceSettings,
    )

    private companion object {
        // Longer than the step between two position updates of any output.
        const val OUTPUT_HOLD_NS = 250_000_000L
    }

    private val audioFormat = AudioFormat(sampleRate.toFloat(), 16, channelCount, true, false)
    internal val outputFormat = AudioOutputFormat(sampleRate, channelCount)

    @Volatile
    private var line: AudioSink
    private var preferredDevice: String? =
        when (initialDevice) {
            is String -> initialDevice.takeIf { it.isNotBlank() }
            is Number -> initialDevice.toString()
            else -> null
        }
    private val lineBufferSize = (0.15 * audioFormat.sampleRate * audioFormat.frameSize).toInt()

    @Volatile
    private var volume = 1.0f

    // Gain reaches written PCM through a 10 ms one-pole ramp, so stepped volume and crossfade updates do not click.
    @Volatile
    private var appliedVolume = 1.0f
    private val volumeSmoothing = 1f - exp(-1.0 / (0.01 * sampleRate)).toFloat()

    @Volatile
    private var endingFade = false

    @Volatile
    private var fadeEndFrame = Long.MAX_VALUE

    @Volatile
    var normalizationGain = 1f

    @Volatile
    private var isPlaying = false

    @Volatile
    private var hasWrittenAudio = false

    @Volatile
    private var desiredLineActive = true
    private var deviceSwitchPending = false

    private class ClockSnapshot(
        val positionMs: Long,
        val sampledAtNs: Long,
        val speed: Float,
        val playing: Boolean,
        val maxPositionMs: Long,
    )

    @Volatile
    private var clockSnapshot = ClockSnapshot(0L, System.nanoTime(), 1f, false, 0L)

    private var playbackSpeed = 1f
    private var playbackPitch = 1f
    private var processorSpeed = 1f
    private var processorPitch = 1f
    private var positionSpeed = 1f
    private var writtenFrameCount = 0L

    @Volatile
    private var automixSplicer: AutomixSplicer? = null
    private var automixGainRatio = 1f

    // Output frames whose samples already include the track gain. The end stays open while the mix is being written.
    @Volatile private var normalizedFrom = Long.MAX_VALUE

    @Volatile private var normalizedUntil = Long.MAX_VALUE

    // Media frame of the next input chunk, kept so an Automix mix lands on the track's own timeline.
    private var sourceFrame = 0L

    // First output frame of the current stream; earlier frames still queued belong to the previous song.
    private var streamStartFrame = 0L

    // Retain the unplayed tail so a replacement line can replay frames accepted by a closed device.
    private val pendingOutputChunks = ArrayDeque<ByteArray>()
    private var pendingOutputChunkOffset = 0
    private var pendingOutputBaseFrame = 0L
    private var lineFrameOffset = 0L
    private var lastValidOutputFrame = 0L
    private var clockFrame = 0L
    private var clockFrameAtNs = System.nanoTime()
    private var replayOutputChunks = emptyList<ByteArray>()
    private var replayOutputChunkIndex = 0
    private var replayOutputChunkOffset = 0
    private var replayOutputFrame = 0L
    private var expectingOutput = false
    private var lastWriteAtNs = 0L
    private var lastUnderrunAtNs = 0L
    private var underrunCount = 0L

    @Volatile
    private var outputGeneration = 0L

    @Volatile
    private var closed = false
    private var tempoProcessor: AudioTempoProcessor? = null
    private val equalizer = ParametricEqualizer(sampleRate, channelCount)
    private val positionClock = AudioPositionClock(audioFormat.sampleRate)
    private val silenceSkipper = PcmSilenceSkipper(sampleRate, channelCount)

    @Volatile
    private var longSilenceActive = false

    fun isLongSilence(): Boolean = longSilenceActive

    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
    private val safeLock = Object()
    private val lineControlLock = Any()
    private val lineSyncStateLock = Any()
    private var lineSyncRunning = false
    private var lineSyncPending = false

    init {
        line = createOutputLine(start = true, device = preferredDevice)
        isPlaying = true
        desiredLineActive = true
    }

    fun writePcmData(
        data: ByteArray?,
        isCurrent: () -> Boolean = { true },
    ) {
        if (data == null || data.isEmpty()) return
        if (!closed && isCurrent() && !line.isOpen) {
            reopenOutputLine(forceReopen = false)
        }
        val (output, generation) =
            synchronized(safeLock) {
                if (closed) return
                if (!isCurrent()) return
                val current = configuration()
                equalizer.update(current.profile)
                val boostDb = current.preampDb.coerceIn(MIN_AUDIO_PREAMP_DB, MAX_AUDIO_BOOST_DB)
                val mix = automixSplicer?.transition
                val normalizes = mix != null && mix.headroom > 1f && sourceFrame + data.size / 4 > mix.startFrame
                val normalizing = normalizedFrom != Long.MAX_VALUE && normalizedUntil == Long.MAX_VALUE
                val previousTail =
                    if (normalizes != normalizing) {
                        // The tempo filter can still hold samples from before the change. Keep their output gain.
                        val tail = takeStreamTailLocked()
                        tempoProcessor?.close()
                        tempoProcessor = null
                        val boundary = writtenFrameCount + tail.sumOf { it.data.size.toLong() } / audioFormat.frameSize
                        if (normalizes) {
                            normalizedUntil = Long.MAX_VALUE
                            normalizedFrom = boundary
                        } else {
                            normalizedUntil = boundary
                        }
                        tail
                    } else {
                        null
                    }
                val equalized = equalize(splice(data), boostDb)
                val (enabled, instant) = silenceSettings()
                val input = silenceSkipper.process(equalized, enabled, instant, positionClock::skipSilence)
                longSilenceActive = enabled && instant && silenceSkipper.isLongSilence
                val chunks =
                    buildList {
                        if (previousTail != null) addAll(previousTail)
                        if (
                            tempoProcessor != null &&
                            (
                                processorPitch != playbackPitch ||
                                    (playbackSpeed == 1f && playbackPitch == 1f) ||
                                    tempoProcessor?.requiresRebuild(playbackSpeed, playbackPitch) == true
                            )
                        ) {
                            val previousSpeed = processorSpeed
                            tempoProcessor?.process(null) { add(RenderedAudioChunk(it, previousSpeed)) }
                            tempoProcessor?.close()
                            tempoProcessor = null
                        }
                        if ((playbackSpeed != 1f || playbackPitch != 1f) && tempoProcessor == null && AudioTempoProcessor.available) {
                            tempoProcessor = AudioTempoProcessor(sampleRate, channelCount, playbackSpeed, playbackPitch)
                            processorSpeed = playbackSpeed
                            processorPitch = playbackPitch
                        }
                        if (tempoProcessor != null && processorSpeed != playbackSpeed) {
                            tempoProcessor?.setSpeed(playbackSpeed)
                            processorSpeed = playbackSpeed
                        }
                        if (input.isNotEmpty()) {
                            tempoProcessor?.process(input) { add(RenderedAudioChunk(it, processorSpeed)) }
                                ?: add(RenderedAudioChunk(input, 1f))
                        }
                    }
                chunks to outputGeneration
            }
        if (output.isNotEmpty()) recordOutputUnderrun(generation)
        for (chunk in output) {
            if (!writeOutput(chunk.data, generation, chunk.playbackSpeed, isCurrent)) return
        }
    }

    private fun splice(data: ByteArray): ByteArray {
        val splicer = automixSplicer
        val frame = sourceFrame
        sourceFrame += data.size / (2 * channelCount)
        if (splicer == null || channelCount != 2 || sampleRate != splicer.transition.sampleRate) return data
        if (sourceFrame <= splicer.transition.startFrame) return data
        // The next decoder starts at the handoff, without the zero padding of a partial final packet.
        val bytes = ((splicer.transition.endFrame - frame) * 4).coerceIn(0L, data.size.toLong()).toInt()
        val gain = if (splicer.transition.headroom > 1f) normalizationGain else 1f
        return data.copyOf(bytes).also { splicer.apply(frame, it, gain) }
    }

    val isAutomixArmed: Boolean get() = automixSplicer != null

    /** Splices [transition] into the current stream; false when its format does not match the mix. */
    fun armAutomix(
        transition: AutomixTransition,
        incomingGain: Float,
    ): Boolean =
        synchronized(safeLock) {
            if (closed || channelCount != 2 || sampleRate != transition.sampleRate || sourceFrame > transition.startFrame) return false
            disarmAutomix()
            automixSplicer = AutomixSplicer(transition)
            automixGainRatio = incomingGain
            true
        }

    /** True once a mix that ends mid-song has been written: the outgoing track ends there. */
    fun automixHandoffReached(durationMs: Long): Boolean =
        synchronized(safeLock) {
            val transition = automixSplicer?.transition ?: return false
            sourceFrame >= transition.endFrame &&
                transition.endFrame * 1000 / transition.sampleRate < durationMs - AUTOMIX_HANDOFF_TOLERANCE_MS
        }

    fun disarmAutomix(onlyIfPending: Boolean = false): Boolean =
        synchronized(safeLock) {
            val previous = automixSplicer ?: return true
            // PCM already written into the device buffer can be ahead of the reported position.
            if (onlyIfPending && sourceFrame > previous.transition.startFrame) return false
            // Frames of the mix can still wait for the device. The next packet ends the normalized range.
            automixSplicer = null
            true
        }

    private fun writeOutput(
        data: ByteArray,
        generation: Long,
        outputSpeed: Float,
        isCurrent: () -> Boolean = { true },
    ): Boolean {
        var offset = 0
        while (offset < data.size) {
            val activeLine =
                synchronized(safeLock) {
                    while (!closed && generation == outputGeneration && !isPlaying) {
                        try {
                            safeLock.wait()
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            return false
                        }
                    }
                    if (closed || generation != outputGeneration || !isCurrent()) return false
                    line
                }
            if (!activeLine.isOpen) {
                reopenOutputLine(forceReopen = false)
                continue
            }
            if (isPlaying && !activeLine.isActive) {
                ensureLineStarted(activeLine)
            }
            val hasReplay = synchronized(safeLock) { replayOutputChunkIndex < replayOutputChunks.size }
            if (hasReplay) {
                val replayed = writePendingReplayOutput(activeLine, generation, isCurrent)
                if (replayed == 0) {
                    if (activeLine is PipeWireAudioSink) {
                        activeLine.awaitWritable { !closed && generation == outputGeneration && isPlaying && isCurrent() }
                    } else {
                        synchronized(safeLock) {
                            if (!closed && generation == outputGeneration && isPlaying && isCurrent()) {
                                try {
                                    safeLock.wait(10L)
                                } catch (_: InterruptedException) {
                                    Thread.currentThread().interrupt()
                                    return false
                                }
                            }
                        }
                    }
                }
                continue
            }
            if (activeLine is PipeWireAudioSink) {
                val result =
                    synchronized(safeLock) {
                        if (closed || generation != outputGeneration || !isCurrent()) return false
                        if (line !== activeLine || !activeLine.isOpen) return@synchronized OutputWriteResult(inputBytesWritten = 0)
                        val availableBytes =
                            try {
                                activeLine.available()
                            } catch (error: Exception) {
                                if (!activeLine.isOpen) return@synchronized OutputWriteResult(inputBytesWritten = 0)
                                throw error
                            }
                        val writableBytes =
                            minOf(data.size - offset, availableBytes) / audioFormat.frameSize * audioFormat.frameSize
                        if (writableBytes == 0) {
                            OutputWriteResult(inputBytesWritten = 0, waitingSink = activeLine)
                        } else {
                            if (outputSpeed != positionSpeed) {
                                positionClock.changeSpeed(writtenFrameCount, outputSpeed)
                                positionSpeed = outputSpeed
                            }
                            // Scale only the span the line accepts now; waits and partial writes must not rescale the chunk.
                            val boost = normalizationGain
                            val scaled = appliedVolume != 1f || volume != 1f || boost > 1f
                            val outputData = if (scaled) applyVolume(data, offset, writableBytes, boost) else data
                            try {
                                activeLine.write(outputData, if (scaled) 0 else offset, writableBytes)
                            } catch (error: Exception) {
                                if (!activeLine.isOpen) return@synchronized OutputWriteResult(inputBytesWritten = 0)
                                throw error
                            }.let { writtenBytes ->
                                if (writtenBytes > 0) {
                                    rememberWrittenOutput(data, offset, writtenBytes)
                                    writtenFrameCount += writtenBytes / audioFormat.frameSize
                                    discardPlayedOutputLocked(activeLine.longFramePosition)
                                    hasWrittenAudio = true
                                    expectingOutput = true
                                    lastWriteAtNs = System.nanoTime()
                                    publishClockSnapshotLocked(positionClock.position(lastValidOutputFrame))
                                }
                                OutputWriteResult(inputBytesWritten = writtenBytes)
                            }
                        }
                    }
                if (result.inputBytesWritten > 0) {
                    offset += result.inputBytesWritten
                }
                result.waitingSink?.awaitWritable { !closed && generation == outputGeneration && isPlaying && isCurrent() }
            } else {
                var waitMs = 0L
                var writtenBytes = 0
                var hwFrame: Long? = null
                synchronized(lineControlLock) {
                    if (closed || generation != outputGeneration || !isCurrent() || line !== activeLine) return@synchronized
                    if (!activeLine.isOpen) return@synchronized
                    val availableBytes =
                        try {
                            activeLine.available()
                        } catch (error: Exception) {
                            if (!activeLine.isOpen) return@synchronized
                            throw error
                        }
                    val writableBytes =
                        minOf(data.size - offset, availableBytes) / audioFormat.frameSize * audioFormat.frameSize
                    if (writableBytes == 0) {
                        val bufferedFrames = (activeLine.bufferSize - availableBytes).coerceAtLeast(0) / audioFormat.frameSize
                        waitMs = (bufferedFrames * 500L / sampleRate).coerceIn(1L, 20L)
                    } else {
                        val boost = normalizationGain
                        val scaled = appliedVolume != 1f || volume != 1f || boost > 1f
                        val outputData = if (scaled) applyVolume(data, offset, writableBytes, boost) else data
                        writtenBytes =
                            try {
                                activeLine.write(outputData, if (scaled) 0 else offset, writableBytes)
                            } catch (error: Exception) {
                                if (!activeLine.isOpen) return@synchronized
                                throw error
                            }
                        if (writtenBytes > 0 && activeLine.isOpen) {
                            hwFrame = runCatching { activeLine.longFramePosition }.getOrNull()
                        }
                    }
                }
                if (writtenBytes > 0) {
                    synchronized(safeLock) {
                        if (!closed && generation == outputGeneration && line === activeLine) {
                            if (outputSpeed != positionSpeed) {
                                positionClock.changeSpeed(writtenFrameCount, outputSpeed)
                                positionSpeed = outputSpeed
                            }
                            rememberWrittenOutput(data, offset, writtenBytes)
                            writtenFrameCount += writtenBytes / audioFormat.frameSize
                            discardPlayedOutputLocked(hwFrame)
                            hasWrittenAudio = true
                            expectingOutput = true
                            lastWriteAtNs = System.nanoTime()
                            publishClockSnapshotLocked(positionClock.position(lastValidOutputFrame))
                        }
                    }
                    offset += writtenBytes
                } else if (waitMs > 0L) {
                    synchronized(safeLock) {
                        if (!closed && generation == outputGeneration && isPlaying && isCurrent()) {
                            try {
                                safeLock.wait(waitMs)
                            } catch (_: InterruptedException) {
                                Thread.currentThread().interrupt()
                                return false
                            }
                        }
                    }
                }
            }
        }
        return true
    }

    private data class OutputWriteResult(
        val inputBytesWritten: Int,
        val waitingSink: PipeWireAudioSink? = null,
    )

    private fun recordOutputUnderrun(generation: Long) {
        val currentLine = line
        if (!currentLine.isOpen) return
        val bufferBytes = currentLine.bufferSize
        val availableBytes = runCatching { currentLine.available() }.getOrDefault(0)
        if (bufferBytes <= 0 || availableBytes < bufferBytes) return
        val hwFrame = runCatching { currentLine.longFramePosition }.getOrNull()
        val details =
            synchronized(safeLock) {
                if (generation != outputGeneration || line !== currentLine || !currentLine.isOpen || !isPlaying || !expectingOutput) return
                val currentFrame = updateOutputFrameLocked(hwFrame)
                if (currentLine is PipeWireAudioSink && currentFrame < writtenFrameCount) return
                expectingOutput = false
                underrunCount++
                val now = System.nanoTime()
                if (lastUnderrunAtNs != 0L && now - lastUnderrunAtNs < 1_000_000_000L) return
                lastUnderrunAtNs = now
                mapOf(
                    "rendererId" to System.identityHashCode(this).toString(),
                    "underrunCount" to underrunCount.toString(),
                    "audioBufferBytes" to bufferBytes.toString(),
                    "audioBufferMs" to (bufferBytes * 1_000L / audioFormat.frameSize / sampleRate).toString(),
                    "lastAudioWriteMs" to ((now - lastWriteAtNs) / 1_000_000L).toString(),
                    "lineActive" to currentLine.isActive.toString(),
                    "lineRunning" to currentLine.isRunning.toString(),
                    "lineFramePosition" to currentFrame.toString(),
                    "writtenFrames" to writtenFrameCount.toString(),
                    "sampleRate" to sampleRate.toString(),
                    "channels" to channelCount.toString(),
                    "renderThreadPriority" to Thread.currentThread().priority.toString(),
                )
            }
        PlaybackEventLog.warn(PlaybackEventKind.PLAYER, "Desktop audio output buffer emptied between writes.", details = details)
    }

    private fun createOutputLine(
        start: Boolean,
        device: String?,
    ): AudioSink =
        (
            lineFactory?.let { factory ->
                JavaSoundSink(
                    factory(audioFormat, lineBufferSize).apply {
                        if (!isOpen) open(audioFormat, lineBufferSize)
                    },
                )
            } ?: LinuxAudioOutput.open(audioFormat, lineBufferSize, device)
        ).apply {
            try {
                if (start) start()
            } catch (error: Throwable) {
                close()
                throw error
            }
        }

    private fun reopenOutputLine(forceReopen: Boolean) {
        val (oldLine, targetDevice, shouldStart) =
            synchronized(safeLock) {
                if (closed) return
                if (!forceReopen && line.isOpen) return
                if (forceReopen) deviceSwitchPending = false
                Triple(line, preferredDevice, isPlaying || desiredLineActive)
            }
        var replacement: AudioSink? = null
        var replacementFrame = 0L
        var oldFrame: Long? = null
        synchronized(lineControlLock) {
            if (closed || line !== oldLine) return
            if (!forceReopen && oldLine.isOpen) return
            oldFrame = if (oldLine.isOpen) runCatching { oldLine.longFramePosition }.getOrNull() else null
            (oldLine as? PipeWireAudioSink)?.failure?.let(LinuxAudioOutput::fallBack)
            val _ = runCatching { oldLine.close() }
            val created = createOutputLine(start = shouldStart, device = targetDevice)
            replacement = created
            replacementFrame = runCatching { created.longFramePosition }.getOrDefault(0L)
        }
        val created = replacement ?: return
        var discardReplacement = false
        var syncNeeded = false
        synchronized(safeLock) {
            if (closed || line !== oldLine) {
                discardReplacement = true
            } else {
                val playedFrame = updateOutputFrameLocked(oldFrame).coerceIn(0L, writtenFrameCount)
                discardPlayedOutputLocked(oldFrame)
                line = created
                lineFrameOffset = playedFrame - replacementFrame
                lastValidOutputFrame = playedFrame
                replayOutputChunks =
                    pendingOutputChunks.mapIndexed { index, chunk ->
                        if (index == 0 &&
                            pendingOutputChunkOffset > 0
                        ) {
                            chunk.copyOfRange(pendingOutputChunkOffset, chunk.size)
                        } else {
                            chunk.copyOf()
                        }
                    }
                replayOutputChunkIndex = 0
                replayOutputChunkOffset = 0
                replayOutputFrame = playedFrame
                expectingOutput = pendingOutputChunks.isNotEmpty()
                val targetActive = isPlaying || desiredLineActive
                desiredLineActive = targetActive
                syncNeeded = targetActive != shouldStart
                publishClockSnapshotLocked(positionClock.position(lastValidOutputFrame))
            }
        }
        if (discardReplacement) {
            synchronized(lineControlLock) {
                val _ = runCatching { created.close() }
            }
        } else if (syncNeeded) {
            scheduleLineSync()
        }
    }

    private fun rememberWrittenOutput(
        data: ByteArray,
        offset: Int,
        length: Int,
    ) {
        if (pendingOutputChunks.isEmpty()) {
            pendingOutputChunkOffset = 0
            pendingOutputBaseFrame = writtenFrameCount
        }
        pendingOutputChunks.addLast(data.copyOfRange(offset, offset + length))
    }

    private fun discardPlayedOutputLocked(hwFrame: Long? = null) {
        val currentFrame = updateOutputFrameLocked(hwFrame)
        if (pendingOutputChunks.isEmpty()) {
            pendingOutputBaseFrame = writtenFrameCount
            pendingOutputChunkOffset = 0
            return
        }
        val playedFrames = (currentFrame.coerceAtMost(writtenFrameCount) - pendingOutputBaseFrame).coerceAtLeast(0L)
        var bytesToDiscard = (playedFrames * audioFormat.frameSize).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        while (bytesToDiscard > 0 && pendingOutputChunks.isNotEmpty()) {
            val first = pendingOutputChunks.first()
            val available = first.size - pendingOutputChunkOffset
            val discarded = minOf(bytesToDiscard, available)
            pendingOutputChunkOffset += discarded
            bytesToDiscard -= discarded
            if (pendingOutputChunkOffset == first.size) {
                pendingOutputChunks.removeFirst()
                pendingOutputChunkOffset = 0
            }
        }
        val discardedFrames = playedFrames - bytesToDiscard / audioFormat.frameSize
        pendingOutputBaseFrame += discardedFrames
        if (pendingOutputChunks.isEmpty()) {
            pendingOutputBaseFrame = writtenFrameCount
            pendingOutputChunkOffset = 0
        }
    }

    private fun writePendingReplayOutput(
        activeLine: AudioSink,
        generation: Long,
        isCurrent: () -> Boolean,
    ): Int {
        if (activeLine is PipeWireAudioSink) {
            return synchronized(safeLock) {
                if (closed || generation != outputGeneration || !isCurrent() || line !== activeLine || !activeLine.isOpen) return 0
                val chunk = replayOutputChunks.getOrNull(replayOutputChunkIndex) ?: return 0
                val chunkOffset = replayOutputChunkOffset
                val baseFrame = replayOutputFrame
                val availableBytes =
                    try {
                        activeLine.available()
                    } catch (error: Exception) {
                        if (!activeLine.isOpen) return 0
                        throw error
                    }
                val writableBytes = minOf(chunk.size - chunkOffset, availableBytes) / audioFormat.frameSize * audioFormat.frameSize
                if (writableBytes <= 0) return 0
                val boost = normalizationGain
                val scaled = appliedVolume != 1f || volume != 1f || boost > 1f
                val outputData = if (scaled) applyVolume(chunk, chunkOffset, writableBytes, boost, baseFrame) else chunk
                val writtenBytes =
                    try {
                        activeLine.write(outputData, if (scaled) 0 else chunkOffset, writableBytes)
                    } catch (error: Exception) {
                        if (!activeLine.isOpen) return 0
                        throw error
                    }
                if (writtenBytes > 0) {
                    replayOutputFrame += writtenBytes / audioFormat.frameSize
                    replayOutputChunkOffset += writtenBytes
                    if (replayOutputChunkOffset >= chunk.size) {
                        replayOutputChunkIndex++
                        replayOutputChunkOffset = 0
                    }
                    discardPlayedOutputLocked(activeLine.longFramePosition)
                    expectingOutput = replayOutputChunkIndex < replayOutputChunks.size || pendingOutputChunks.isNotEmpty()
                    lastWriteAtNs = System.nanoTime()
                    publishClockSnapshotLocked(positionClock.position(lastValidOutputFrame))
                }
                writtenBytes
            }
        }
        val (chunk, chunkOffset, baseFrame) =
            synchronized(safeLock) {
                if (closed || generation != outputGeneration || !isCurrent() || line !== activeLine) return 0
                val next = replayOutputChunks.getOrNull(replayOutputChunkIndex) ?: return 0
                Triple(next, replayOutputChunkOffset, replayOutputFrame)
            }
        var writtenBytes = 0
        var hwFrame: Long? = null
        synchronized(lineControlLock) {
            if (closed || generation != outputGeneration || !isCurrent() || line !== activeLine || !activeLine.isOpen) return 0
            val availableBytes =
                try {
                    activeLine.available()
                } catch (error: Exception) {
                    if (!activeLine.isOpen) return 0
                    throw error
                }
            val writableBytes = minOf(chunk.size - chunkOffset, availableBytes) / audioFormat.frameSize * audioFormat.frameSize
            if (writableBytes <= 0) return 0
            val boost = normalizationGain
            val scaled = appliedVolume != 1f || volume != 1f || boost > 1f
            val outputData = if (scaled) applyVolume(chunk, chunkOffset, writableBytes, boost, baseFrame) else chunk
            writtenBytes =
                try {
                    activeLine.write(outputData, if (scaled) 0 else chunkOffset, writableBytes)
                } catch (error: Exception) {
                    if (!activeLine.isOpen) return 0
                    throw error
                }
            if (writtenBytes > 0 && activeLine.isOpen) {
                hwFrame = runCatching { activeLine.longFramePosition }.getOrNull()
            }
        }
        if (writtenBytes > 0) {
            synchronized(safeLock) {
                if (!closed && generation == outputGeneration && line === activeLine) {
                    replayOutputFrame += writtenBytes / audioFormat.frameSize
                    replayOutputChunkOffset += writtenBytes
                    if (replayOutputChunkOffset >= chunk.size) {
                        replayOutputChunkIndex++
                        replayOutputChunkOffset = 0
                    }
                    discardPlayedOutputLocked(hwFrame)
                    expectingOutput = replayOutputChunkIndex < replayOutputChunks.size || pendingOutputChunks.isNotEmpty()
                    lastWriteAtNs = System.nanoTime()
                    publishClockSnapshotLocked(positionClock.position(lastValidOutputFrame))
                }
            }
        }
        return writtenBytes
    }

    private fun updateOutputFrameLocked(hwFrame: Long?): Long {
        if (hwFrame != null) {
            lastValidOutputFrame = maxOf(lastValidOutputFrame, lineFrameOffset + hwFrame)
        }
        return lastValidOutputFrame
    }

    private fun publishClockSnapshotLocked(positionMs: Long) {
        val queuedFrames = (writtenFrameCount - maxOf(lastValidOutputFrame, streamStartFrame)).coerceAtLeast(0L)
        val queuedMs = (queuedFrames * 1_000.0 * positionSpeed / sampleRate).toLong()
        val now = System.nanoTime()
        if (lastValidOutputFrame != clockFrame || !isPlaying) {
            clockFrame = lastValidOutputFrame
            clockFrameAtNs = now
        }
        clockSnapshot =
            ClockSnapshot(
                positionMs = positionMs,
                sampledAtNs = now,
                speed = positionSpeed,
                // The clock holds at the stream start until the previous song's queued tail has played. It also holds
                // while the output plays nothing: PCM short of a whole device period can stay queued for a whole stall.
                playing =
                    isPlaying && hasWrittenAudio && !closed && lastValidOutputFrame >= streamStartFrame &&
                        now - clockFrameAtNs < OUTPUT_HOLD_NS,
                maxPositionMs = positionMs + queuedMs,
            )
    }

    private fun sampleHardwareFrame(currentLine: AudioSink): Long? =
        if (currentLine.isOpen) runCatching { currentLine.longFramePosition }.getOrNull() else null

    private fun refreshClockFromHardware(currentLine: AudioSink) {
        val hwFrame = sampleHardwareFrame(currentLine)
        synchronized(safeLock) {
            if (closed || line !== currentLine) return
            val frame = updateOutputFrameLocked(hwFrame)
            val pos = runCatching { positionClock.position(frame) }.getOrDefault(clockSnapshot.positionMs)
            publishClockSnapshotLocked(pos)
        }
    }

    private fun ensureLineStarted(currentLine: AudioSink) {
        synchronized(lineControlLock) {
            if (!closed && isPlaying && line === currentLine && currentLine.isOpen && !currentLine.isActive) {
                try {
                    currentLine.start()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun scheduleLineSync() {
        val start =
            synchronized(lineSyncStateLock) {
                lineSyncPending = true
                if (lineSyncRunning) {
                    false
                } else {
                    lineSyncRunning = true
                    true
                }
            }
        if (start) {
            audioLineControlExecutor.execute(::drainLineSync)
        }
    }

    private fun drainLineSync() {
        var ownsWorker = true
        try {
            while (true) {
                synchronized(lineSyncStateLock) {
                    if (!lineSyncPending || closed) {
                        lineSyncRunning = false
                        if (closed) lineSyncPending = false
                        ownsWorker = false
                        return
                    }
                    lineSyncPending = false
                }
                val needsReopen =
                    synchronized(safeLock) {
                        if (closed) false else deviceSwitchPending
                    }
                if (needsReopen) {
                    try {
                        reopenOutputLine(forceReopen = true)
                    } catch (_: Exception) {
                    }
                }
                if (closed) continue
                val currentLine = line
                synchronized(lineControlLock) {
                    if (!closed && line === currentLine && currentLine.isOpen) {
                        val targetActive = desiredLineActive
                        if (targetActive && !currentLine.isActive) {
                            try {
                                currentLine.start()
                            } catch (_: Exception) {
                            }
                        } else if (!targetActive && currentLine.isActive) {
                            try {
                                currentLine.stop()
                            } catch (_: Exception) {
                            }
                        }
                    }
                }
                refreshClockFromHardware(currentLine)
            }
        } finally {
            if (ownsWorker) {
                synchronized(lineSyncStateLock) {
                    lineSyncRunning = false
                    if (closed) lineSyncPending = false
                }
            }
        }
    }

    private var equalizerSamples = ShortArray(0)
    private var equalizerOutput = ByteArray(0)

    private fun equalize(
        data: ByteArray,
        outputBoostDb: Double,
    ): ByteArray {
        val count = data.size / 2
        if (equalizer.canBypassPcm16(outputBoostDb)) {
            AudioSpectrumMeter.accept(data, count, channelCount, sampleRate)
            return data
        }
        if (equalizerSamples.size < count) equalizerSamples = ShortArray(count)
        if (equalizerOutput.size != data.size) equalizerOutput = ByteArray(data.size)
        for (i in 0 until count) {
            equalizerSamples[i] = ((data[2 * i].toInt() and 0xff) or (data[2 * i + 1].toInt() shl 8)).toShort()
        }
        equalizer.processPcm16(equalizerSamples, count, outputBoostDb)
        AudioSpectrumMeter.accept(equalizerSamples, count, channelCount, sampleRate, equalizer.gainReductionDb.toFloat())
        // The loop below rewrites every whole sample; only a trailing odd byte needs copying.
        if (data.size % 2 != 0) equalizerOutput[data.size - 1] = data[data.size - 1]
        for (i in 0 until count) {
            equalizerOutput[2 * i] = equalizerSamples[i].toByte()
            equalizerOutput[2 * i + 1] = (equalizerSamples[i].toInt() shr 8).toByte()
        }
        return equalizerOutput
    }

    private var volumeBuffer = ByteArray(0)

    /** Scales [length] bytes of [data] from [offset] into a reused buffer that starts at index 0. */
    private fun applyVolume(
        data: ByteArray,
        offset: Int,
        length: Int,
        boost: Float,
        firstFrame: Long = writtenFrameCount,
    ): ByteArray {
        if (volumeBuffer.size < length) {
            volumeBuffer = ByteArray(length)
        }
        val result = volumeBuffer
        // The splice already includes the track gain. Keep only user volume and its ramp.
        val normalized = firstFrame in normalizedFrom..<normalizedUntil
        val outputBoost = if (normalized) 1f else boost
        val requested = volume
        val target = if (normalized && boost < 1f) requested / boost else requested
        val frameSize = audioFormat.frameSize
        var gain = if (normalized && boost < 1f) appliedVolume / boost else appliedVolume
        var firstSilentByte = 0
        var byteIdx = 0
        val len = length - 1
        while (byteIdx < len) {
            if (gain != target && byteIdx % frameSize == 0) {
                gain += (target - gain) * volumeSmoothing
                if (abs(target - gain) < 0.0001f) {
                    gain = target
                    if (gain == 0f) firstSilentByte = byteIdx
                }
            }
            val low = data[offset + byteIdx].toInt() and 0xFF
            val high = data[offset + byteIdx + 1].toInt()
            val sample = (high shl 8) or low
            val scaled =
                (
                    normalizationBoostPcm16(
                        sample.toShort(),
                        outputBoost,
                    ) * gain
                ).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            result[byteIdx] = (scaled and 0xFF).toByte()
            result[byteIdx + 1] = ((scaled shr 8) and 0xFF).toByte()
            byteIdx += 2
        }
        // The ramp can still produce audible frames after the target reaches zero.
        if (endingFade && gain == 0f) fadeEndFrame = minOf(fadeEndFrame, firstFrame + firstSilentByte / frameSize)
        appliedVolume = if (normalized && boost < 1f) (if (gain == target) requested else gain * boost) else gain
        return result
    }

    fun resetPosition(mediaMs: Long) {
        val currentLine = line
        val hwFrame = sampleHardwareFrame(currentLine)
        synchronized(safeLock) {
            outputGeneration++
            expectingOutput = false
            safeLock.notifyAll()
            val lineFrame = if (line === currentLine) updateOutputFrameLocked(hwFrame) else lastValidOutputFrame
            writtenFrameCount = lineFrame
            streamStartFrame = lineFrame
            pendingOutputChunks.clear()
            pendingOutputChunkOffset = 0
            pendingOutputBaseFrame = lineFrame
            replayOutputChunks = emptyList()
            replayOutputChunkIndex = 0
            replayOutputChunkOffset = 0
            positionSpeed = playbackSpeed
            positionClock.reset(mediaMs, lineFrame, playbackSpeed)
            silenceSkipper.reset()
            sourceFrame = mediaMs * sampleRate / 1000
            normalizedFrom = Long.MAX_VALUE
            normalizedUntil = Long.MAX_VALUE
            longSilenceActive = false
            hasWrittenAudio = false
            publishClockSnapshotLocked(mediaMs.coerceAtLeast(0L))
        }
    }

    /** Lock-free last hardware-measured position without wall-clock extrapolation. */
    fun getMeasuredPlayedPositionMs(): Long = clockSnapshot.positionMs

    /** Lock-free position estimate interpolated from the latest hardware frame sample. */
    fun getFastPlayedPositionMs(): Long {
        val snapshot = clockSnapshot
        if (!snapshot.playing) return snapshot.positionMs
        val elapsedMs = ((System.nanoTime() - snapshot.sampledAtNs).coerceAtLeast(0L) * snapshot.speed / 1_000_000.0).toLong()
        return (snapshot.positionMs + elapsedMs).coerceIn(snapshot.positionMs, maxOf(snapshot.positionMs, snapshot.maxPositionMs))
    }

    fun getPlayedPositionMs(): Long {
        val currentLine = line
        val hwFrame = sampleHardwareFrame(currentLine)
        return synchronized(safeLock) {
            val frame = if (line === currentLine) updateOutputFrameLocked(hwFrame) else lastValidOutputFrame
            val pos = runCatching { positionClock.position(frame) }.getOrDefault(positionClock.position(0L))
            publishClockSnapshotLocked(pos)
            pos
        }
    }

    fun pause() {
        val shouldSync =
            synchronized(safeLock) {
                isPlaying = false
                desiredLineActive = false
                expectingOutput = false
                val currentPos =
                    runCatching { positionClock.position(lastValidOutputFrame) }.getOrDefault(clockSnapshot.positionMs)
                publishClockSnapshotLocked(currentPos)
                safeLock.notifyAll()
                !closed
            }
        if (shouldSync) scheduleLineSync()
    }

    // A PipeWire stream plays two graph cycles of silence after it starts, so a player about to take over
    // output starts its idle stream early. Paused output that still holds audio stays stopped.
    fun warmOutput() {
        val currentLine = line as? PipeWireAudioSink ?: return
        if (!currentLine.isOpen || currentLine.isActive || currentLine.available() < currentLine.bufferSize) return
        val hwFrame = currentLine.longFramePosition
        val shouldSync =
            synchronized(safeLock) {
                if (closed || isPlaying || line !== currentLine) return
                if (updateOutputFrameLocked(hwFrame) < writtenFrameCount) return
                desiredLineActive = true
                true
            }
        if (shouldSync) scheduleLineSync()
    }

    fun resume() {
        val shouldSync =
            synchronized(safeLock) {
                if (closed) return
                isPlaying = true
                desiredLineActive = true
                publishClockSnapshotLocked(clockSnapshot.positionMs)
                safeLock.notifyAll()
                true
            }
        if (shouldSync) scheduleLineSync()
    }

    fun flush() {
        val currentLine =
            synchronized(safeLock) {
                outputGeneration++
                expectingOutput = false
                safeLock.notifyAll()
                pendingOutputChunks.clear()
                pendingOutputChunkOffset = 0
                pendingOutputBaseFrame = writtenFrameCount
                replayOutputChunks = emptyList()
                replayOutputChunkIndex = 0
                replayOutputChunkOffset = 0
                tempoProcessor?.close()
                tempoProcessor = null
                equalizer.reset()
                silenceSkipper.reset()
                line
            }
        synchronized(lineControlLock) {
            if (!closed && line === currentLine && currentLine.isOpen) {
                currentLine.flush()
            }
        }
        refreshClockFromHardware(currentLine)
    }

    fun setPlaybackPitch(pitch: Float) {
        require(pitch.isFinite() && pitch in 0.5f..2f)
        synchronized(safeLock) { playbackPitch = pitch }
    }

    fun setPlaybackSpeed(speed: Float) {
        require(speed.isFinite() && speed in 0.5f..2f)
        synchronized(safeLock) {
            if (speed != playbackSpeed) {
                val processor = tempoProcessor
                if (processor != null && !processor.requiresRebuild(speed, playbackPitch)) {
                    processor.setSpeed(speed)
                    processorSpeed = speed
                }
                playbackSpeed = speed
            }
        }
    }

    fun drain(shouldContinue: () -> Boolean): Boolean {
        val (pending, generation) =
            synchronized(safeLock) {
                if (closed || !shouldContinue()) return false
                expectingOutput = false
                takeStreamTailLocked() to outputGeneration
            }
        for (chunk in pending) {
            if (!shouldContinue() || !writeOutput(chunk.data, generation, chunk.playbackSpeed)) return false
        }
        return drainOutput(generation, shouldContinue)
    }

    /** Samples the silence skipper and tempo filter still hold at the end of a stream. */
    private fun takeStreamTailLocked(): List<RenderedAudioChunk> =
        buildList {
            val tail = silenceSkipper.drain()
            if (tail.isNotEmpty()) {
                tempoProcessor?.process(tail) { add(RenderedAudioChunk(it, processorSpeed)) }
                    ?: add(RenderedAudioChunk(tail, 1f))
            }
            tempoProcessor?.process(null) { add(RenderedAudioChunk(it, processorSpeed)) }
        }

    /** Queues the end of the current stream without waiting for the device to play it. */
    internal fun finishStream(shouldContinue: () -> Boolean): Boolean {
        val (pending, generation) =
            synchronized(safeLock) {
                if (closed || !shouldContinue()) return false
                val tail = takeStreamTailLocked()
                // The next stream starts a fresh filter instead of inheriting this one's latency.
                tempoProcessor?.close()
                tempoProcessor = null
                tail to outputGeneration
            }
        for (chunk in pending) {
            if (!shouldContinue() || !writeOutput(chunk.data, generation, chunk.playbackSpeed, shouldContinue)) return false
        }
        return synchronized(safeLock) { !closed && generation == outputGeneration && shouldContinue() }
    }

    /**
     * Starts a new stream directly after the audio already queued. Its position reads [mediaMs] until the device
     * reaches the first new frame, then advances from there.
     */
    internal fun continueStream(
        mediaMs: Long,
        nextNormalizationGain: Float,
    ): Boolean =
        synchronized(safeLock) {
            if (closed) return false
            streamStartFrame = writtenFrameCount
            positionSpeed = playbackSpeed
            positionClock.reset(mediaMs, streamStartFrame, playbackSpeed)
            silenceSkipper.reset()
            // Continue at the level already heard in the splice. The ramp carries any pending volume or gain change.
            if (automixSplicer != null) {
                appliedVolume *= automixGainRatio * normalizationGain.coerceAtLeast(1f) / nextNormalizationGain.coerceAtLeast(1f)
            }
            normalizationGain = nextNormalizationGain
            // The splice belongs to the stream that just ended; the next one counts from where it starts.
            disarmAutomix()
            sourceFrame = mediaMs * sampleRate / 1000
            endingFade = false
            fadeEndFrame = Long.MAX_VALUE
            publishClockSnapshotLocked(mediaMs.coerceAtLeast(0L))
            true
        }

    private tailrec fun drainOutput(
        generation: Long,
        shouldContinue: () -> Boolean,
    ): Boolean {
        var drainingSink: PipeWireAudioSink? = null
        while (true) {
            val activeLine =
                synchronized(safeLock) {
                    if (closed || generation != outputGeneration || !shouldContinue()) return false
                    while (!isPlaying && !closed && generation == outputGeneration && shouldContinue()) safeLock.wait()
                    if (closed || generation != outputGeneration || !shouldContinue()) return false
                    line
                }
            if (!activeLine.isOpen) {
                reopenOutputLine(forceReopen = false)
                continue
            }
            if (isPlaying && !activeLine.isActive) {
                ensureLineStarted(activeLine)
            }
            val replayPending =
                synchronized(safeLock) {
                    if (closed || generation != outputGeneration || !shouldContinue()) return false
                    if (line !== activeLine) {
                        true
                    } else if (replayOutputChunkIndex < replayOutputChunks.size) {
                        true
                    } else {
                        (activeLine as? PipeWireAudioSink)?.also {
                            positionClock.finishSilence(writtenFrameCount, silenceSkipper.outputFrames)
                            it.beginDrain()
                            drainingSink = it
                        }
                        false
                    }
                }
            if (!replayPending) break
            val written = writePendingReplayOutput(activeLine, generation, shouldContinue)
            if (written == 0) {
                if (activeLine is PipeWireAudioSink) {
                    activeLine.awaitWritable { !closed && generation == outputGeneration && isPlaying && shouldContinue() }
                } else {
                    synchronized(safeLock) {
                        if (!closed && generation == outputGeneration && isPlaying && shouldContinue()) {
                            safeLock.wait(10L)
                        }
                    }
                }
            }
        }
        val pipeWireDrain = drainingSink
        if (pipeWireDrain != null) {
            val drained =
                try {
                    pipeWireDrain.awaitDrain { !closed && generation == outputGeneration && shouldContinue() }
                } catch (error: LineUnavailableException) {
                    if (pipeWireDrain.failure !== error) throw error
                    false
                }
            if (!closed && generation == outputGeneration && shouldContinue() && line === pipeWireDrain && !pipeWireDrain.isOpen) {
                reopenOutputLine(forceReopen = false)
            }
            val replaced =
                synchronized(safeLock) {
                    if (closed || generation != outputGeneration || !shouldContinue()) return false
                    line !== pipeWireDrain
                }
            return if (replaced) drainOutput(generation, shouldContinue) else drained
        }
        if (!closed && generation == outputGeneration && shouldContinue() && !line.isOpen) {
            reopenOutputLine(forceReopen = false)
        }
        val drainLine = line
        val bufferedBytes =
            if (drainLine.isOpen) {
                runCatching { (drainLine.bufferSize.toLong() - drainLine.available()).coerceAtLeast(0L) }.getOrDefault(0L)
            } else {
                0L
            }
        val drainTimeoutMs =
            synchronized(safeLock) {
                if (closed || generation != outputGeneration || !shouldContinue()) return false
                expectingOutput = false
                positionClock.finishSilence(writtenFrameCount, silenceSkipper.outputFrames)
                val bytesPerSecond = sampleRate.toLong() * audioFormat.frameSize
                (bufferedBytes * 1_000L + bytesPerSecond - 1L) / bytesPerSecond + 250L
            }
        // SourceDataLine.drain() cannot be interrupted reliably on every mixer.
        // Some Linux mixers never report an empty buffer, so allow the queued duration plus scheduling margin.
        val drained =
            awaitAudioDrain(
                timeoutMs = drainTimeoutMs,
                shouldContinue = { generation == outputGeneration && line === drainLine && shouldContinue() },
                awaitResume = {
                    synchronized(safeLock) {
                        while (generation == outputGeneration && line.isOpen && !isPlaying && shouldContinue()) safeLock.wait()
                    }
                },
                hasPendingAudio = {
                    drainLine.isOpen && runCatching { drainLine.available() < drainLine.bufferSize }.getOrDefault(false)
                },
            )
        // A device switch closes the draining line. Its replacement still has to play the unheard ending.
        val replaced =
            synchronized(safeLock) {
                if (closed || generation != outputGeneration || !shouldContinue()) return false
                line !== drainLine || !drainLine.isOpen || replayOutputChunkIndex < replayOutputChunks.size
            }
        return if (replaced) drainOutput(generation, shouldContinue) else drained
    }

    fun setVolume(
        volume: Float,
        endOfFade: Boolean = false,
    ) {
        val clampedVol = volume.coerceIn(0.0f, 1.0f)
        synchronized(safeLock) {
            if (closed) return
            this.volume = clampedVol
            // Start a stream at its first requested gain instead of ramping from full volume.
            if (writtenFrameCount == 0L) appliedVolume = clampedVol
            if (endOfFade) endingFade = true
        }
    }

    fun getVolume(): Float = this.volume

    /** Audio already accepted by the output but not yet played, which still carries the gain it was written with. */
    fun queuedOutputMs(): Long {
        val currentLine = line
        if (closed || !currentLine.isOpen) return 0L
        val hwFrame = sampleHardwareFrame(currentLine)
        return synchronized(safeLock) {
            if (closed || line !== currentLine || !currentLine.isOpen) return 0L
            (writtenFrameCount - updateOutputFrameLocked(hwFrame)).coerceAtLeast(0L) * 1_000L / sampleRate
        }
    }

    fun isPlaying(): Boolean = isPlaying && hasWrittenAudio

    /** Count queued audio as the device consumes it, up to the first silent frame of a completed fade. */
    fun renderedOutputMs(): Long {
        val currentLine = line
        if (closed) return 0L
        val hwFrame = sampleHardwareFrame(currentLine)
        return synchronized(safeLock) {
            if (closed) return 0L
            val frame = if (line === currentLine) updateOutputFrameLocked(hwFrame) else lastValidOutputFrame
            minOf(frame, fadeEndFrame) * 1_000L / sampleRate
        }
    }

    fun getAudioSessionId(): Int = 0

    fun setPreferredDevice(device: Any?) {
        val target =
            when (device) {
                null -> null
                is String -> device.takeIf { it.isNotBlank() }
                is Number -> device.toString()
                else -> return
            }
        val shouldSwitch =
            synchronized(safeLock) {
                if (closed || preferredDevice == target) return
                preferredDevice = target
                deviceSwitchPending = lineFactory == null
                deviceSwitchPending
            }
        if (shouldSwitch) scheduleLineSync()
    }

    /** Opens the output again after the chosen device disconnected or came back. Unplayed audio moves with it. */
    fun reopenOutput() {
        synchronized(safeLock) {
            if (closed || lineFactory != null) return
            deviceSwitchPending = true
        }
        scheduleLineSync()
    }

    fun close() {
        disarmAutomix()
        val currentLine =
            synchronized(safeLock) {
                if (closed) return
                closed = true
                outputGeneration++
                safeLock.notifyAll()
                pendingOutputChunks.clear()
                pendingOutputChunkOffset = 0
                isPlaying = false
                desiredLineActive = false
                hasWrittenAudio = false
                tempoProcessor?.close()
                tempoProcessor = null
                publishClockSnapshotLocked(clockSnapshot.positionMs)
                line
            }
        synchronized(lineControlLock) {
            try {
                if (currentLine.isOpen) {
                    currentLine.flush()
                    currentLine.stop()
                }
            } finally {
                currentLine.close()
            }
        }
    }
}

internal class AudioPositionClock(
    private val sampleRate: Float,
) {
    private data class Segment(
        val lineFrame: Long,
        val mediaMs: Long,
        val speed: Float,
    )

    private val segments = mutableListOf(Segment(0L, 0L, 1f))
    private var lastPositionMs = 0L
    private var anchorMs = 0L
    private var skippedFrames = 0L
    private val silenceOffsets = mutableListOf<Pair<Long, Long>>()

    @Synchronized
    fun skipSilence(
        outputFrames: Long,
        frames: Long,
    ) {
        skippedFrames += frames
        val boundary = anchorMs + (outputFrames * 1_000.0 / sampleRate).toLong()
        if (silenceOffsets.lastOrNull()?.first == boundary) silenceOffsets.removeAt(silenceOffsets.lastIndex)
        silenceOffsets += boundary to skippedFrames
    }

    @Synchronized
    fun finishSilence(
        lineFrame: Long,
        outputFrames: Long,
    ) {
        if (skippedFrames == 0L) return
        // Anchor trailing silence at the actual output boundary because tempo filters round frame counts.
        segments += Segment(lineFrame, anchorMs + (outputFrames * 1_000.0 / sampleRate).toLong(), segments.last().speed)
    }

    @Synchronized
    fun reset(
        mediaMs: Long,
        lineFrame: Long,
        playbackSpeed: Float,
    ) {
        lastPositionMs = mediaMs.coerceAtLeast(0L)
        anchorMs = lastPositionMs
        skippedFrames = 0
        silenceOffsets.clear()
        segments.clear()
        segments += Segment(lineFrame, lastPositionMs, playbackSpeed)
    }

    @Synchronized
    fun changeSpeed(
        firstFrameAtNewSpeed: Long,
        playbackSpeed: Float,
    ) {
        val previous = segments.last()
        segments +=
            Segment(
                lineFrame = firstFrameAtNewSpeed,
                mediaMs = positionIn(previous, firstFrameAtNewSpeed),
                speed = playbackSpeed,
            )
    }

    @Synchronized
    fun position(lineFrame: Long): Long {
        if (sampleRate <= 0f) return lastPositionMs
        val segmentIndex = segments.indexOfLast { lineFrame >= it.lineFrame }.coerceAtLeast(0)
        val position = positionIn(segments[segmentIndex], lineFrame)
        if (segmentIndex > 0) segments.subList(0, segmentIndex).clear()
        val silenceIndex = silenceOffsets.indexOfLast { position >= it.first }
        val removedMs = if (silenceIndex >= 0) silenceOffsets[silenceIndex].second * 1_000.0 / sampleRate else 0.0
        if (silenceIndex > 0) silenceOffsets.subList(0, silenceIndex).clear()
        lastPositionMs = (position + removedMs).toLong().coerceAtLeast(lastPositionMs)
        return lastPositionMs
    }

    private fun positionIn(
        segment: Segment,
        lineFrame: Long,
    ): Long =
        segment.mediaMs +
            (((lineFrame - segment.lineFrame).coerceAtLeast(0L) * 1_000.0 * segment.speed) / sampleRate).toLong()
}
