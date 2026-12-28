package com.metrolist.shared.playback.ffmpeg

import com.metrolist.shared.playback.SeekableMediaSource
import com.metrolist.shared.playback.automix.AutomixTransition
import com.metrolist.shared.playback.instantSilenceSeekTarget
import java.io.InputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToLong

internal enum class AudioPlayerFailureSource {
    DECODER,
    RENDERER,
    STREAM,
}

class AudioPlayer(
    private val onPlaybackCompleted: (AudioPlayer) -> Unit = {},
    private val onPlaybackFailed: (AudioPlayer, Throwable) -> Unit = { _, _ -> },
    private val onStateChanged: () -> Unit = {},
    private val rendererFactory: (Int, Int, Any?) -> AudioRenderer = ::AudioRenderer,
    // Returns the player that should continue on this player's output when its stream ends.
    private val gaplessSuccessor: (AudioPlayer) -> AudioPlayer? = { null },
) {
    @Volatile
    private var decoder: AudioDecoder? = null

    @Volatile
    private var renderer: AudioRenderer? = null

    private val workerSignal = PlaybackWorkerSignal()

    private fun signalStateChanged() {
        workerSignal.signal()
        onStateChanged()
    }

    private val preparationLock = Any()
    private var preparationGeneration = 0L
    private var preparingInputStream: InputStream? = null

    private var decodeThread: Thread? = null
    private var renderThread: Thread? = null
    private var seekThread: Thread? = null

    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
    private val seekLock = Object()
    private var pendingSeek: Pair<Long, Long>? = null

    @Volatile
    private var seekRequestVersion = 0L
    private var completedSeekVersion = 0L
    private var seekFailure: Throwable? = null

    @Volatile
    private var isRunning = false

    @Volatile
    private var isPaused = false

    @Volatile
    private var playbackWasRequested = false

    @Volatile
    private var isSeeking = false

    @Volatile
    private var activeSeekPosition: Long? = null

    @Volatile
    private var acceptingSeeks = false

    @Volatile
    private var atEnd = false

    // The seek version whose playback already completed. Playing again always starts with a new seek.
    @Volatile
    private var endedSeekVersion = -1L

    // The stream is fully decoded and only the output has audio left, so a standing position is not a stall.
    @Volatile
    private var draining = false

    // This player's stream ended and its output now belongs to the next song's player.
    @Volatile
    private var outputHandedOff = false

    /** Whether this player took over a previous player's running output instead of opening its own. */
    @Volatile
    internal var adoptedOutput = false
        private set

    /** The last completion came from a mix handing over mid-song, not from the audio running out. */
    @Volatile
    internal var endedAtAutomixHandoff = false
        private set

    // Set by the owner while the queue can promote this player; checked again when it adopts an output.
    private var outputAdoptionAllowed = false

    private var startPending = false
    private var startGeneration = 0L
    private var pendingRendererPositionMs: Long? = null

    @Volatile
    private var frameQueue = LinkedBlockingQueue<QueuedAudioFrame>(15)

    private val ptsLock = Any()

    @Volatile
    private var anchorAudioPtsMs: Long? = null

    @Volatile
    private var anchorPlayedMs: Long = 0L

    fun currentAudioPtsMs(): Long? {
        val r = renderer ?: return null
        synchronized(ptsLock) {
            val anchorPts = anchorAudioPtsMs ?: return null
            val anchorPlayed = anchorPlayedMs
            val currentPlayed = r.getFastPlayedPositionMs()
            return anchorPts + (currentPlayed - anchorPlayed).coerceAtLeast(0L)
        }
    }

    private data class QueuedAudioFrame(
        val data: ByteArray?,
        val seekVersion: Long,
        val ptsMs: Long? = null,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (javaClass != other?.javaClass) return false

            other as QueuedAudioFrame

            if (seekVersion != other.seekVersion) return false
            if (ptsMs != other.ptsMs) return false
            if (!data.contentEquals(other.data)) return false

            return true
        }

        override fun hashCode(): Int {
            var result = seekVersion.hashCode()
            result = 31 * result + (ptsMs?.hashCode() ?: 0)
            result = 31 * result + (data?.contentHashCode() ?: 0)
            return result
        }
    }

    private var currentVolume = 1.0f
    private var normalizationGain = 1f
    private var audioOutputEnabled = true
    private var preferredDevice: Any? = null
    private var currentPlaybackPitch = 1f
    private var currentPlaybackSpeed = 1f
    private val playbackFailed = AtomicBoolean(false)
    private val closeStarted = AtomicBoolean(false)

    @Volatile
    private var stallReported = false

    var videoFrameListener: ((Frame) -> Unit)? = null
    var videoEnabled = false
        set(value) {
            field = value
            decoder?.wantVideo = value
        }

    @Volatile
    private var lastPrepareFailure: Throwable? = null

    internal val hasFailed: Boolean
        get() = playbackFailed.get()

    internal val prepareFailure: Throwable?
        get() = lastPrepareFailure

    @Volatile
    internal var failureSource: AudioPlayerFailureSource? = null
        private set

    fun prepareFile(
        path: String,
        headers: Map<String, String> = emptyMap(),
        startPaused: Boolean = true,
        outputFormat: AudioOutputFormat? = null,
    ): Boolean = prepareDecoder(startPaused, null) { AudioDecoder(path, headers, outputFormat) }

    internal fun prepareStream(
        inputStream: InputStream,
        maximumSize: Int,
        startPaused: Boolean = true,
        outputFormat: AudioOutputFormat? = null,
    ): Boolean {
        val prepared = prepareDecoder(startPaused, inputStream) { AudioDecoder(inputStream, maximumSize, outputFormat) }
        if (!prepared) {
            (inputStream as? PlaybackPositionInput)?.streamFailure?.let { lastPrepareFailure = it }
            val _ = runCatching { inputStream.close() }
        }
        return prepared
    }

    private inline fun prepareDecoder(
        startPaused: Boolean,
        inputStream: InputStream?,
        createDecoder: () -> AudioDecoder,
    ): Boolean {
        close()
        closeStarted.set(false)
        outputHandedOff = false
        adoptedOutput = false
        frameQueue = LinkedBlockingQueue(15)
        synchronized(ptsLock) {
            anchorAudioPtsMs = null
            anchorPlayedMs = 0L
        }
        playbackFailed.set(false)
        lastPrepareFailure = null
        failureSource = null
        val generation =
            synchronized(preparationLock) {
                preparingInputStream = inputStream
                ++preparationGeneration
            }
        var preparedDecoder: AudioDecoder? = null
        var preparedRenderer: AudioRenderer? = null
        return try {
            val d = createDecoder()
            preparedDecoder = d
            if (startPaused) {
                preparedRenderer = createRenderer(d).also { it.pause() }
            }
            val committed =
                synchronized(preparationLock) {
                    if (preparationGeneration != generation) {
                        false
                    } else {
                        preparedRenderer?.setPreferredDevice(preferredDevice)
                        preparingInputStream = null
                        decoder = d
                        renderer = preparedRenderer
                        preparedRenderer?.setVolume(effectiveVolume())
                        preparedRenderer?.normalizationGain = normalizationGain
                        isPaused = startPaused
                        isRunning = false
                        acceptingSeeks = true
                        true
                    }
                }
            if (!committed) {
                val _ = runCatching { preparedRenderer?.close() }
                val _ = runCatching { d.close() }
            }
            signalStateChanged()
            committed
        } catch (error: Exception) {
            val _ = runCatching { preparedRenderer?.close() }
            val _ = runCatching { preparedDecoder?.close() }
            synchronized(preparationLock) {
                if (preparationGeneration == generation) {
                    preparingInputStream = null
                    isRunning = false
                    lastPrepareFailure = error
                }
            }
            false
        }
    }

    private fun createRenderer(decoder: AudioDecoder): AudioRenderer =
        rendererFactory(decoder.sampleRate, decoder.audioChannels, synchronized(preparationLock) { preferredDevice }).also {
            synchronized(preparationLock) {
                it.setVolume(effectiveVolume())
                it.normalizationGain = normalizationGain
                it.setPreferredDevice(preferredDevice)
            }
            it.setPlaybackSpeed(currentPlaybackSpeed)
            it.setPlaybackPitch(currentPlaybackPitch)
        }

    private fun ensureRenderer(decoder: AudioDecoder): AudioRenderer? =
        synchronized(preparationLock) {
            if (closeStarted.get() || this.decoder !== decoder) return@synchronized null
            renderer?.let { return@synchronized it }
            try {
                val created = createRenderer(decoder)
                val published =
                    synchronized(seekLock) {
                        if (closeStarted.get() || this.decoder !== decoder) {
                            false
                        } else {
                            pendingRendererPositionMs?.let { pos ->
                                created.resetPosition(pos)
                                pendingRendererPositionMs = null
                            }
                            renderer = created
                            true
                        }
                    }
                if (!published) {
                    val _ = runCatching { created.close() }
                    return@synchronized null
                }
                created
            } catch (error: Exception) {
                if (!closeStarted.get()) {
                    lastPrepareFailure = error
                    reportPlaybackFailure(error, AudioPlayerFailureSource.RENDERER)
                }
                null
            }
        }

    fun play() {
        if (outputHandedOff || decodeThread?.isAlive == true || renderThread?.isAlive == true) return

        val d = decoder ?: return
        val r = ensureRenderer(d) ?: return
        isPaused = false
        playbackWasRequested = true
        startWorkers(d, r)
    }

    private fun startWorkers(
        d: AudioDecoder,
        r: AudioRenderer,
    ) {
        if (decodeThread?.isAlive == true || renderThread?.isAlive == true) return
        if (closeStarted.get() || hasFailed || !playbackWasRequested || isPaused || decoder !== d) {
            r.pause()
            return
        }

        isRunning = true
        r.resume()
        if (closeStarted.get() || !playbackWasRequested || isPaused) {
            r.pause()
        }
        signalStateChanged()
        val playbackQueue = frameQueue

        decodeThread =
            Thread {
                WindowsAudioScheduling.prioritizeCurrentThread()
                try {
                    while (isRunning && decoder === d) {
                        val decodeSeekVersion = seekRequestVersion
                        val reachedEnd =
                            try {
                                playDecodedFrames(
                                    isRunning = { isRunning && decoder === d && seekRequestVersion == decodeSeekVersion },
                                    readFrame = {
                                        workerSignal.awaitWhile { isRunning && decoder === d && (isSeeking || isPaused) }
                                        if (isRunning && decoder === d && seekRequestVersion == decodeSeekVersion) {
                                            d.readPCMFrame(videoFrameListener)
                                        } else {
                                            null
                                        }
                                    },
                                    writeFrame = { frame ->
                                        enqueueDecodedFrame(
                                            isCurrent = {
                                                isRunning && decoder === d && !isSeeking &&
                                                    seekRequestVersion == decodeSeekVersion
                                            },
                                            isPaused = { isPaused },
                                            awaitResume = {
                                                workerSignal.awaitWhile {
                                                    isRunning && decoder === d && isPaused &&
                                                        seekRequestVersion == decodeSeekVersion
                                                }
                                            },
                                            offer = {
                                                playbackQueue.offer(
                                                    QueuedAudioFrame(frame, decodeSeekVersion, d.lastDecodedPtsMs),
                                                    50,
                                                    TimeUnit.MILLISECONDS,
                                                )
                                            },
                                        )
                                    },
                                )
                            } catch (e: Exception) {
                                // The song already finished without its last moments. Stay available for a replay.
                                if (e is InterruptedException || endedSeekVersion != decodeSeekVersion) throw e
                                true
                            }
                        if (reachedEnd) {
                            if (decoder !== d) return@Thread
                            d.streamFailure?.takeIf { endedSeekVersion != decodeSeekVersion }?.let { error ->
                                reportPlaybackFailure(error, AudioPlayerFailureSource.STREAM)
                                return@Thread
                            }
                            enqueueDecodedFrame(
                                isCurrent = { isRunning && decoder === d && seekRequestVersion == decodeSeekVersion },
                                isPaused = { isPaused },
                                offer = { playbackQueue.offer(QueuedAudioFrame(null, decodeSeekVersion), 50, TimeUnit.MILLISECONDS) },
                                awaitResume = {
                                    workerSignal.awaitWhile {
                                        isRunning && decoder === d && isPaused && seekRequestVersion == decodeSeekVersion
                                    }
                                },
                            )
                            workerSignal.awaitWhile { isRunning && decoder === d && seekRequestVersion == decodeSeekVersion }
                        }
                    }
                } catch (_: InterruptedException) {
                } catch (e: Exception) {
                    if (decoder === d && isRunning) {
                        val streamFailure = d.streamFailure
                        reportPlaybackFailure(
                            streamFailure ?: e,
                            if (streamFailure != null) AudioPlayerFailureSource.STREAM else AudioPlayerFailureSource.DECODER,
                        )
                    }
                }
            }.apply {
                priority = Thread.NORM_PRIORITY + 2
                name = "AudioDecoder-Thread"
                start()
            }

        renderThread =
            Thread {
                WindowsAudioScheduling.prioritizeCurrentThread()
                var silenceSinceNs = 0L
                var nextSilenceSeekNs = 0L
                var silenceSeekVersion = seekRequestVersion
                try {
                    while (isRunning && renderer === r) {
                        workerSignal.awaitWhile { isRunning && renderer === r && (isPaused || isSeeking) }
                        if (!isRunning || renderer !== r) break

                        val frame = playbackQueue.poll(50, TimeUnit.MILLISECONDS) ?: continue
                        if (frame.seekVersion != seekRequestVersion) continue

                        if (frame.data != null && frame.data.isNotEmpty()) {
                            if (frame.ptsMs != null) {
                                synchronized(ptsLock) {
                                    val played = r.getFastPlayedPositionMs()
                                    val currentAnchorPts = anchorAudioPtsMs
                                    val currentAnchorPlayed = anchorPlayedMs
                                    if (currentAnchorPts == null ||
                                        kotlin.math.abs((frame.ptsMs - currentAnchorPts) - (played - currentAnchorPlayed)) > 2000L
                                    ) {
                                        anchorAudioPtsMs = frame.ptsMs
                                        anchorPlayedMs = played
                                    }
                                }
                            }
                            r.writePcmData(frame.data) { frame.seekVersion == seekRequestVersion && !isSeeking }
                            if (silenceSeekVersion != seekRequestVersion || !r.isLongSilence()) {
                                silenceSinceNs = 0L
                                silenceSeekVersion = seekRequestVersion
                            } else if (silenceSinceNs == 0L) {
                                silenceSinceNs = System.nanoTime()
                            } else if (System.nanoTime() - silenceSinceNs >= TimeUnit.MILLISECONDS.toNanos(200)) {
                                if (!isPaused && !isSeeking) {
                                    if (System.nanoTime() >= nextSilenceSeekNs) {
                                        instantSilenceSeekTarget(getCurrentPosition(), getDuration())?.let { target ->
                                            if (requestSeek(target) >= 0L) {
                                                nextSilenceSeekNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(350)
                                            }
                                        }
                                    }
                                }
                                silenceSinceNs = 0L
                            }
                        }

                        // A Custom transition can end mid-song; the track then ends there instead of at the decoder's end.
                        val atAutomixHandoff = frame.data != null && r.isAutomixArmed && r.automixHandoffReached(getDuration())
                        if (frame.data == null || atAutomixHandoff) {
                            endedAtAutomixHandoff = atAutomixHandoff
                            val completionSeekVersion = frame.seekVersion
                            synchronized(seekLock) { draining = true }
                            val drained =
                                try {
                                    if (handOffOutput(r, completionSeekVersion)) {
                                        if (!closeStarted.get()) onPlaybackCompleted(this)
                                        break
                                    }
                                    r.drain {
                                        isRunning && renderer === r && !isSeeking && seekRequestVersion == completionSeekVersion
                                    }
                                } finally {
                                    draining = false
                                }
                            if (drained && claimCompletion(completionSeekVersion, r)) {
                                signalStateChanged()
                                if (!closeStarted.get()) onPlaybackCompleted(this)
                            }
                            if (!isRunning || renderer !== r) break
                            continue
                        }
                    }
                } catch (_: InterruptedException) {
                } catch (e: Exception) {
                    if (renderer === r && isRunning) reportPlaybackFailure(e, AudioPlayerFailureSource.RENDERER)
                } finally {
                    if (renderer === r) {
                        isRunning = false
                        signalStateChanged()
                    }
                }
            }.apply {
                priority = Thread.NORM_PRIORITY + 2
                name = "AudioRenderer-Thread"
                start()
            }
    }

    /**
     * Gives this player's running output to the next song's player, so the next song's first sample follows this
     * song's last one in the same device buffer. Returns false when the stream should drain as usual instead.
     */
    private fun handOffOutput(
        r: AudioRenderer,
        seekVersion: Long,
    ): Boolean {
        fun current() = isRunning && renderer === r && !isSeeking && seekRequestVersion == seekVersion && !closeStarted.get()
        while (current()) {
            workerSignal.awaitWhile { current() && isPaused }
            if (!current()) return false
            val successor = gaplessSuccessor(this)?.takeIf { it !== this && it.canAdoptOutput(r) } ?: return false
            if (!r.finishStream(::current)) return false
            val handedOff =
                synchronized(preparationLock) {
                    synchronized(seekLock) {
                        // pause() takes seekLock, so a pause either lands before this check or reaches the successor.
                        if (!current() || isPaused) return@synchronized false
                        if (!successor.adoptOutput(r)) return false
                        renderer = null
                        outputHandedOff = true
                        atEnd = true
                        isPaused = true
                        playbackWasRequested = false
                        acceptingSeeks = false
                        isRunning = false
                        true
                    }
                }
            if (handedOff) {
                signalStateChanged()
                return true
            }
        }
        return false
    }

    /**
     * Allows or revokes adopting a finishing player's output. Revoking takes seekLock, so once it returns an adoption
     * has either finished or can no longer happen.
     */
    internal fun setOutputAdoptionAllowed(allowed: Boolean) {
        synchronized(seekLock) { outputAdoptionAllowed = allowed }
    }

    private fun canAdoptOutput(output: AudioRenderer): Boolean {
        val d = decoder ?: return false
        return outputAdoptionAllowed && !closeStarted.get() && !hasFailed && !isRunning && !startPending && !isSeeking &&
            decodeThread?.isAlive != true && renderThread?.isAlive != true && d.outputFormat == output.outputFormat
    }

    /** Starts playback on [output] after the audio it already holds, replacing this player's idle output. */
    private fun adoptOutput(output: AudioRenderer): Boolean {
        val previous =
            synchronized(preparationLock) {
                synchronized(seekLock) {
                    val d = decoder ?: return false
                    if (!canAdoptOutput(output) || pendingSeek != null) return false
                    val idle = renderer
                    val startMs = idle?.getMeasuredPlayedPositionMs() ?: pendingRendererPositionMs ?: 0L
                    output.setVolume(effectiveVolume())
                    output.setPreferredDevice(preferredDevice)
                    output.setPlaybackSpeed(currentPlaybackSpeed)
                    output.setPlaybackPitch(currentPlaybackPitch)
                    if (!output.continueStream(startMs, normalizationGain)) return false
                    pendingRendererPositionMs = null
                    renderer = output
                    adoptedOutput = true
                    isPaused = false
                    playbackWasRequested = true
                    startWorkers(d, output)
                    idle
                }
            }
        // Closing a device line can block, and the outgoing player still holds its locks.
        previous?.let {
            Thread({ val _ = runCatching { it.close() } }, "AudioClose-Thread").apply {
                isDaemon = true
                start()
            }
        }
        return true
    }

    private fun claimCompletion(
        expectedSeekVersion: Long,
        expectedRenderer: AudioRenderer,
    ): Boolean =
        synchronized(seekLock) {
            if (
                !isRunning ||
                renderer !== expectedRenderer ||
                isSeeking ||
                seekRequestVersion != expectedSeekVersion ||
                endedSeekVersion == expectedSeekVersion ||
                draining ||
                closeStarted.get()
            ) {
                false
            } else {
                atEnd = true
                endedSeekVersion = expectedSeekVersion
                isPaused = true
                playbackWasRequested = false
                expectedRenderer.pause()
                true
            }
        }

    fun pause() {
        synchronized(seekLock) {
            isPaused = true
            playbackWasRequested = false
            renderer?.pause()
        }
        signalStateChanged()
    }

    internal fun setOutputWarm(warm: Boolean) {
        val r = renderer ?: return
        if (warm) {
            r.warmOutput()
        } else if (isPaused) {
            r.pause()
        }
    }

    internal fun pauseForHandoff() {
        synchronized(seekLock) {
            isPaused = true
            renderer?.pause()
        }
        signalStateChanged()
    }

    fun resume() {
        var asyncStart: Pair<AudioDecoder, Long>? = null
        synchronized(seekLock) {
            if (outputHandedOff) return
            playbackWasRequested = true
            val dur = getDuration()
            if (!hasFailed && (atEnd || (dur > 0L && getFastCurrentPosition() >= dur && getCurrentPosition() >= dur))) {
                requestSeek(0L)
            }
            if (!hasFailed && decodeThread?.isAlive != true && renderThread?.isAlive != true) {
                val existingRenderer = renderer
                val currentDecoder = decoder
                if (existingRenderer != null && currentDecoder != null) {
                    isPaused = false
                    startWorkers(currentDecoder, existingRenderer)
                } else if (currentDecoder != null && !closeStarted.get()) {
                    isPaused = false
                    if (!startPending) {
                        startPending = true
                        asyncStart = currentDecoder to ++startGeneration
                    }
                }
            } else {
                renderer?.resume()
                isPaused = false
            }
        }
        asyncStart?.let { (targetDecoder, gen) ->
            Thread({
                try {
                    val shouldOpen =
                        synchronized(seekLock) {
                            val active =
                                !closeStarted.get() && !hasFailed &&
                                    startGeneration == gen &&
                                    decoder === targetDecoder &&
                                    playbackWasRequested && !isPaused &&
                                    decodeThread?.isAlive != true && renderThread?.isAlive != true
                            if (!active && startGeneration == gen) startPending = false
                            active
                        }
                    if (!shouldOpen) return@Thread
                    // Open audio output outside seekLock so seeks and pauses never block on device initialization.
                    val r = ensureRenderer(targetDecoder) ?: return@Thread
                    synchronized(seekLock) {
                        if (startGeneration == gen) startPending = false
                        val shouldPlay =
                            !closeStarted.get() && !hasFailed &&
                                startGeneration == gen &&
                                decoder === targetDecoder &&
                                playbackWasRequested && !isPaused
                        if (shouldPlay) {
                            if (decodeThread?.isAlive != true && renderThread?.isAlive != true) {
                                startWorkers(targetDecoder, r)
                            }
                        } else if (renderer === r && (closeStarted.get() || hasFailed || !playbackWasRequested || isPaused)) {
                            r.pause()
                        }
                    }
                } finally {
                    synchronized(seekLock) {
                        if (startGeneration == gen) startPending = false
                    }
                }
            }, "AudioStart-Thread").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY + 2
                start()
            }
        }
        signalStateChanged()
    }

    fun seekTo(position: Long): Boolean = requestSeek(position) >= 0L

    fun seekToAwait(
        position: Long,
        timeoutMs: Long,
    ): Boolean {
        require(timeoutMs > 0L) { "Seek timeout must be positive" }
        val requestVersion = requestSeek(position)
        if (requestVersion <= 0L) return false
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        synchronized(seekLock) {
            while (decoder != null && completedSeekVersion < requestVersion && seekFailure == null) {
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0L) {
                    (decoder?.streamFailure ?: seekFailure)?.let { lastPrepareFailure = it }
                    return false
                }
                seekLock.wait(TimeUnit.NANOSECONDS.toMillis(remaining).coerceAtLeast(1L))
            }
            val succeeded = completedSeekVersion >= requestVersion && seekFailure == null
            if (!succeeded) {
                (decoder?.streamFailure ?: seekFailure)?.let { lastPrepareFailure = it }
            }
            return succeeded
        }
    }

    private fun requestSeek(position: Long): Long {
        val d = decoder ?: return -1L
        val boundedPosition = position.coerceAtLeast(0L)
        val playbackQueue = frameQueue
        val dur = getDuration()
        var requestVersion = -1L
        if (dur == 0L || boundedPosition <= dur) {
            synchronized(seekLock) {
                if (!acceptingSeeks || decoder !== d) return -1L
                // Native seeks can land on the last packet before the requested end.
                atEnd = dur > 0L && boundedPosition == dur
                requestVersion = ++seekRequestVersion
                seekFailure = null
                d.updatePlaybackSeekTarget(boundedPosition)
                activeSeekPosition = boundedPosition
                pendingRendererPositionMs = null
                pendingSeek = boundedPosition to requestVersion
                if (seekThread?.isAlive != true) {
                    isSeeking = true
                    seekThread =
                        Thread {
                            try {
                                while (!Thread.currentThread().isInterrupted) {
                                    var shouldExit = false
                                    val request =
                                        synchronized(seekLock) {
                                            pendingSeek.also { pendingSeek = null }
                                                ?: run {
                                                    seekThread = null
                                                    isSeeking = false
                                                    shouldExit = true
                                                    0L to 0L
                                                }
                                        }
                                    if (shouldExit) {
                                        signalStateChanged()
                                        return@Thread
                                    }
                                    val (target, requestVersion) = request
                                    if (decoder !== d) return@Thread
                                    playbackQueue.clear()
                                    renderer?.flush()
                                    d.seekTo(target, managePlaybackPosition = false)
                                    if (decoder !== d) return@Thread
                                    playbackQueue.clear()
                                    renderer?.flush()
                                    synchronized(seekLock) {
                                        if (seekRequestVersion == requestVersion && decoder === d) {
                                            d.finishPlaybackSeek()
                                            val seekedPos = d.getCurrentPosition()
                                            val currentRenderer = renderer
                                            if (currentRenderer != null) {
                                                currentRenderer.resetPosition(seekedPos)
                                                pendingRendererPositionMs = null
                                            } else {
                                                pendingRendererPositionMs = seekedPos
                                            }
                                            completedSeekVersion = requestVersion
                                            activeSeekPosition = null
                                            synchronized(ptsLock) {
                                                anchorAudioPtsMs = null
                                                anchorPlayedMs = 0L
                                            }
                                            seekLock.notifyAll()
                                        }
                                    }
                                }
                            } catch (_: InterruptedException) {
                                Thread.currentThread().interrupt()
                            } catch (error: Exception) {
                                val streamFailure = d.streamFailure
                                val effectiveFailure = streamFailure ?: error
                                if (decoder === d && isRunning) {
                                    reportPlaybackFailure(
                                        effectiveFailure,
                                        if (streamFailure != null) AudioPlayerFailureSource.STREAM else AudioPlayerFailureSource.DECODER,
                                    )
                                }
                                synchronized(seekLock) {
                                    if (decoder === d) {
                                        seekFailure = effectiveFailure
                                        if (!isRunning) lastPrepareFailure = effectiveFailure
                                        activeSeekPosition = null
                                    }
                                    seekLock.notifyAll()
                                }
                            } finally {
                                synchronized(seekLock) {
                                    if (seekThread === Thread.currentThread()) {
                                        seekThread = null
                                        isSeeking = false
                                    }
                                }
                                signalStateChanged()
                            }
                        }.apply {
                            name = "AudioSeek-Thread"
                            isDaemon = true
                            start()
                        }
                }
            }
        }
        signalStateChanged()
        return requestVersion
    }

    internal val isAutomixArmed: Boolean get() = synchronized(preparationLock) { renderer?.isAutomixArmed == true }

    fun armAutomix(
        transition: AutomixTransition,
        incomingGain: Float,
    ): Boolean = synchronized(preparationLock) { renderer?.armAutomix(transition, incomingGain) == true }

    fun disarmAutomix(onlyIfPending: Boolean = false): Boolean =
        synchronized(preparationLock) { renderer?.disarmAutomix(onlyIfPending) != false }

    fun setNormalizationGain(gain: Float) {
        synchronized(preparationLock) {
            normalizationGain = gain
            renderer?.normalizationGain = normalizationGain
        }
    }

    fun setVolume(
        volume: Float,
        endOfFade: Boolean = false,
    ) {
        synchronized(preparationLock) {
            currentVolume = volume
            renderer?.setVolume(effectiveVolume(), endOfFade)
        }
    }

    fun setAudioOutputEnabled(enabled: Boolean) {
        synchronized(preparationLock) {
            if (audioOutputEnabled == enabled) return
            audioOutputEnabled = enabled
            renderer?.setVolume(effectiveVolume())
        }
    }

    fun setPlaybackPitch(pitch: Float) {
        require(pitch.isFinite() && pitch in 0.5f..2f)
        // Adoption copies this value under the same lock, so the adopted output never keeps a stale one.
        synchronized(preparationLock) {
            currentPlaybackPitch = pitch
            renderer?.setPlaybackPitch(pitch)
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        require(speed.isFinite() && speed in 0.5f..2f)
        synchronized(preparationLock) {
            currentPlaybackSpeed = speed
            renderer?.setPlaybackSpeed(speed)
        }
    }

    fun getVolume(): Float = synchronized(preparationLock) { renderer?.getVolume() ?: effectiveVolume() }

    private fun effectiveVolume(): Float = if (audioOutputEnabled) currentVolume else 0f

    fun setPreferredDevice(device: Any?) {
        synchronized(preparationLock) {
            preferredDevice = device
            renderer?.setPreferredDevice(device)
        }
    }

    fun reopenOutput() {
        synchronized(preparationLock) { renderer?.reopenOutput() }
    }

    fun getAudioSessionId(): Int = renderer?.getAudioSessionId() ?: 0

    fun getDuration(): Long = decoder?.duration ?: 0L

    internal val outputFormat: AudioOutputFormat? get() = decoder?.outputFormat

    val streamFailure: Throwable? get() = decoder?.streamFailure

    /** Lock-free position read suitable for the UI thread, lyrics, and metadata observers. */
    fun getFastCurrentPosition(): Long {
        activeSeekPosition?.let { return it }
        renderer?.let { return it.getFastPlayedPositionMs().coerceAtLeast(0L) }
        return decoder?.getCurrentPosition()?.coerceAtLeast(0L) ?: 0L
    }

    /** Lock-free last hardware-measured position without wall-clock extrapolation, for reporting boundaries. */
    internal fun getMeasuredCurrentPosition(): Long {
        activeSeekPosition?.let { return it }
        renderer?.let { return it.getMeasuredPlayedPositionMs().coerceAtLeast(0L) }
        return decoder?.getCurrentPosition()?.coerceAtLeast(0L) ?: 0L
    }

    fun getCurrentPosition(): Long {
        activeSeekPosition?.let { return it }
        renderer?.let {
            val position = it.getPlayedPositionMs().coerceAtLeast(0L)
            (decoder?.inputStream as? PlaybackPositionInput)?.updatePlaybackPosition(position)
            return position
        }
        return decoder?.getCurrentPosition()?.coerceAtLeast(0L) ?: 0L
    }

    fun getBufferedPositionMs(): Long {
        val d = decoder ?: return 0L
        val dur = d.duration
        if (dur <= 0L) return 0L
        val source = d.inputStream as? SeekableMediaSource
        if (source != null) {
            val totalSize = source.mediaSize ?: 0L
            if (totalSize > 0L) {
                val bufferedBytes = source.bufferedBytePosition
                val fraction = (bufferedBytes.toDouble() / totalSize.toDouble()).coerceIn(0.0, 1.0)
                return (fraction * dur).toLong().coerceIn(0L, dur)
            }
            return getCurrentPosition().coerceIn(0L, dur)
        }
        return dur
    }

    internal fun prebuffer(
        frameCount: Int = DEFAULT_PREBUFFER_FRAMES,
        startPositionMs: Long = 0L,
    ): Boolean {
        require(frameCount > 0) { "Prebuffer frame count must be positive" }
        val currentDecoder = decoder ?: return false
        if (isRunning || decodeThread?.isAlive == true || renderThread?.isAlive == true) return false
        return try {
            repeat(frameCount) {
                val frame = currentDecoder.readPCMFrame(null)
                if (frame == null) {
                    // FFmpeg can report a failed media-source read as EOF.
                    val streamError = currentDecoder.streamFailure
                    lastPrepareFailure = streamError
                    return streamError == null && frameQueue.isNotEmpty()
                }
                if (it == 0 && startPositionMs > 0) {
                    // Match Blend.resumeFrame. Truncating the difference repeats a sample at 44.1 kHz.
                    val rate = currentDecoder.sampleRate
                    val resumeFrame = (startPositionMs * rate / 1000.0).roundToLong()
                    val packetFrame = (currentDecoder.frameGrabber.timestamp * rate / 1_000_000.0).roundToLong()
                    val skip = (resumeFrame - packetFrame) * currentDecoder.audioChannels * 2
                    if (skip !in 0L..frame.size.toLong()) return false
                    val tail =
                        if (skip == frame.size.toLong()) {
                            currentDecoder.readPCMFrame(null) ?: return false
                        } else {
                            frame.copyOfRange(skip.toInt(), frame.size)
                        }
                    renderer?.resetPosition(startPositionMs)
                    frameQueue.put(QueuedAudioFrame(tail, seekRequestVersion, startPositionMs))
                } else {
                    frameQueue.put(QueuedAudioFrame(frame, seekRequestVersion, currentDecoder.lastDecodedPtsMs))
                }
            }
            true
        } catch (error: Exception) {
            lastPrepareFailure = currentDecoder.streamFailure ?: error
            false
        }
    }

    fun queuedOutputMs(): Long = renderer?.queuedOutputMs() ?: 0L

    fun renderedOutputMs(): Long = renderer?.renderedOutputMs() ?: 0L

    fun isPlaying(): Boolean = isRunning && !isPaused && (renderer?.isPlaying() ?: false)

    internal val reachedEnd: Boolean
        get() = atEnd

    internal fun reportPlaybackStall(error: Throwable) {
        if (!hasFailed) stallReported = true
        reportPlaybackFailure(error, AudioPlayerFailureSource.STREAM)
    }

    /** Ends a song whose last moments never arrived the way its end of stream would. */
    internal fun finishStalledPlayback(): Boolean {
        val r = renderer ?: return false
        // The song may have ended or been paused since the stall was observed.
        if (!synchronized(seekLock) { needsProgressSampling && claimCompletion(seekRequestVersion, r) }) return false
        failureSource = null
        playbackFailed.set(false)
        signalStateChanged()
        onPlaybackCompleted(this)
        return true
    }

    internal val shouldResumeAfterFailure: Boolean
        get() = playbackWasRequested

    /** Forgets a reported stall if this stream can still carry on, so that its next failure is reported again. */
    internal fun clearPlaybackStall(): Boolean {
        if (!stallReported || !isRunning || streamFailure != null || decodeThread?.isAlive != true) return false
        stallReported = false
        failureSource = null
        playbackFailed.set(false)
        signalStateChanged()
        return true
    }

    internal val wantsPlayback: Boolean
        get() = playbackWasRequested

    internal val needsProgressSampling: Boolean
        get() = isRunning && !isPaused && playbackWasRequested

    internal val waitsForStream: Boolean
        get() = needsProgressSampling && !draining

    internal val isPrepared: Boolean
        get() = decoder != null

    fun close() {
        if (!beginClose()) return
        finishClose()
    }

    fun closeAsync() {
        if (!beginClose()) return
        Thread(::finishClose).apply {
            name = "AudioClose-Thread"
            isDaemon = true
            start()
        }
    }

    private fun beginClose(): Boolean {
        // A handover holds seekLock, so close either stops it or finds the output already handed off.
        synchronized(seekLock) {
            if (!closeStarted.compareAndSet(false, true)) return false
            acceptingSeeks = false
            isRunning = false
            isPaused = false
            playbackWasRequested = false
            renderer?.pause()
        }
        signalStateChanged()
        return true
    }

    private fun finishClose() {
        val pendingInput =
            synchronized(preparationLock) {
                preparationGeneration++
                preparingInputStream.also { preparingInputStream = null }
            }
        val _ = runCatching { pendingInput?.close() }
        val activeSeek =
            synchronized(seekLock) {
                pendingSeek = null
                atEnd = false
                startPending = false
                startGeneration++
                seekRequestVersion++
                activeSeekPosition = null
                pendingRendererPositionMs = null
                seekThread?.also { it.interrupt() }
            }
        val activeDecoder = decodeThread?.also { it.interrupt() }
        val activeRenderer = renderThread?.also { it.interrupt() }
        val currentDecoder = decoder
        val currentRenderer = renderer
        currentDecoder?.cancelPendingReads()

        frameQueue.clear()
        synchronized(ptsLock) {
            anchorAudioPtsMs = null
            anchorPlayedMs = 0L
        }

        try {
            val deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(1)
            listOfNotNull(activeSeek, activeDecoder, activeRenderer).forEach { thread ->
                if (thread !== Thread.currentThread()) {
                    val remainingMillis = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime()).coerceAtLeast(1L)
                    thread.join(remainingMillis)
                }
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }

        val activeWorkers = listOfNotNull(activeSeek, activeDecoder, activeRenderer).filter { it.isAlive }
        if (activeWorkers.isEmpty()) {
            currentRenderer?.close()
            currentDecoder?.close()
        } else {
            Thread {
                activeWorkers.forEach { val _ = runCatching { it.join() } }
                val _ = runCatching { currentRenderer?.close() }
                val _ = runCatching { currentDecoder?.close() }
            }.apply {
                name = "AudioCleanup-Thread"
                isDaemon = true
                start()
            }
        }

        renderer = null
        decoder = null
        decodeThread = null
        renderThread = null
        synchronized(seekLock) {
            if (seekThread === activeSeek) seekThread = null
            isSeeking = false
            activeSeekPosition = null
            seekFailure = null
            seekLock.notifyAll()
        }
    }

    private fun reportPlaybackFailure(
        error: Throwable,
        source: AudioPlayerFailureSource,
    ) {
        // A song that finished without its last moments still has a read waiting for them.
        if (endedSeekVersion == seekRequestVersion && source != AudioPlayerFailureSource.RENDERER) return
        if (playbackFailed.compareAndSet(false, true)) {
            failureSource = source
            if (source != AudioPlayerFailureSource.STREAM) {
                isRunning = false
                renderer?.pause()
            }
            signalStateChanged()
            onPlaybackFailed(this, error)
        }
    }
}

private const val DEFAULT_PREBUFFER_FRAMES = 3

internal fun awaitAudioDrain(
    timeoutMs: Long,
    shouldContinue: () -> Boolean,
    awaitResume: () -> Unit = {},
    nanoTime: () -> Long = System::nanoTime,
    sleep: (Long) -> Unit = Thread::sleep,
    hasPendingAudio: () -> Boolean,
): Boolean {
    var remainingNs = TimeUnit.MILLISECONDS.toNanos(timeoutMs)
    while (shouldContinue()) {
        awaitResume()
        if (!shouldContinue()) return false
        val startedAtNs = nanoTime()
        if (!hasPendingAudio() || remainingNs <= 0L) return shouldContinue()
        sleep(5)
        remainingNs -= nanoTime() - startedAtNs
    }
    return false
}

internal inline fun playDecodedFrames(
    isRunning: () -> Boolean,
    readFrame: () -> ByteArray?,
    writeFrame: (ByteArray) -> Unit,
): Boolean {
    while (isRunning()) {
        val data = readFrame() ?: return isRunning()
        writeFrame(data)
    }
    return false
}

internal inline fun enqueueDecodedFrame(
    isCurrent: () -> Boolean,
    isPaused: () -> Boolean,
    offer: () -> Boolean,
    awaitResume: () -> Unit,
) {
    while (isCurrent()) {
        if (isPaused()) {
            awaitResume()
        } else if (offer()) {
            return
        }
    }
}
