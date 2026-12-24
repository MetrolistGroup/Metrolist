package com.metrolist.shared.playback.automix

import com.metrolist.shared.db.entities.SONG_ANALYSIS_KEY_SUFFIX
import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.playback.MixSong
import com.metrolist.shared.playback.MixingPair
import com.metrolist.shared.playback.autoMixSpec
import com.metrolist.shared.playback.fitTempo
import com.metrolist.shared.playback.loudnessEnvelope
import com.metrolist.shared.playback.normalizationGain
import com.metrolist.shared.playback.toMixSong
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.metrolist.beatweave.MixCancelledException
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToLong

private const val KEPT_WINDOWS = 6
private const val TAG = "Automix"

/** An armed splice must be in place this long before the mix starts. */
const val AUTOMIX_ARM_LEAD_MS = 1_000L

/** A mix ending closer than this to the track's end needs no early handoff. */
const val AUTOMIX_HANDOFF_TOLERANCE_MS = 500L
private const val PLAYBACK_YIELD_POLL_MS = 100L

// The int8 build of final0: BeatWeave's evaluation finds fewer wrong bars with it than with small0,
// which decide where a blend lands, at about a quarter of final0's size.
internal val modelArtifact =
    AutomixArtifact(
        url = "https://github.com/adrielGGmotion/BeatWeave/releases/download/model-final0-int8/beat-this-final0-int8.onnx",
        sha256 = "6ac6b5f0321abfcac4a62d73253d95c883894409c36aef145d5eb7fd31a4bb9f",
        bytes = 22_742_176,
        maxBytes = 30L * 1024 * 1024,
        format = AutomixArtifactFormat.FILE,
        fileName = "beat-this-final0-int8.onnx",
    )

/** Platform storage, the ONNX Runtime native for this process, and how to load it before first use. */
internal class AutomixPlatform(
    val storageDirectory: File,
    val workDirectory: File,
    val runtimeArtifact: AutomixArtifact,
    val loadRuntime: (File) -> Unit,
    /** Why background analysis should wait now, or null. */
    val pauseReason: () -> String? = { null },
    /** Lowers the calling thread's priority; the returned function restores it. */
    val enterBackground: () -> () -> Unit = { {} },
)

/** Null where BeatWeave's Rubber Band or ONNX Runtime natives are unavailable. */
internal expect fun automixPlatform(): AutomixPlatform?

/** The part of a song Automix works on: the transition only uses its outro and its intro. */
class AutomixWindow(
    val fromEnd: Boolean,
    val seconds: Double,
    /** Where a window that doesn't start from the end begins, on the song's clock. */
    val startSeconds: Double = 0.0,
) {
    val tag
        get() =
            when {
                fromEnd -> "tail"
                startSeconds > 0.0 -> "at${(startSeconds * 1000).roundToLong()}"
                else -> "head"
            }

    companion object {
        // The model works in blocks of about 29.8 s, so 89 s needs one run less than 90 s.
        val TAIL = AutomixWindow(fromEnd = true, seconds = 89.0)
        val HEAD = AutomixWindow(fromEnd = false, seconds = 100.0)
        val WHOLE = AutomixWindow(fromEnd = false, seconds = Double.MAX_VALUE)

        // Room for an 8-bar blend at slow tempos, the tempo release and the stretcher's margin.
        private const val CUSTOM_BEFORE_SECONDS = 20.0
        private const val CUSTOM_AFTER_SECONDS = 70.0

        /** The incoming song is time-stretched from its window's start, so it only gets a short run-up to its entry point. */
        const val INCOMING_BEFORE_SECONDS = 4.0

        /** A Custom transition's window around [seconds] on the song's clock. */
        fun around(
            seconds: Double,
            beforeSeconds: Double = CUSTOM_BEFORE_SECONDS,
        ): AutomixWindow {
            val start = (seconds - beforeSeconds).coerceAtLeast(0.0)
            return AutomixWindow(fromEnd = false, seconds = seconds - start + CUSTOM_AFTER_SECONDS, startSeconds = start)
        }
    }
}

/** A window's end in µs; [Long.MAX_VALUE] (to the end of the song) for windows like [AutomixWindow.WHOLE]. */
internal fun saturatingEndUs(
    startUs: Long,
    seconds: Double,
): Long {
    val lengthUs = (seconds * 1_000_000).toLong()
    return if (lengthUs >= Long.MAX_VALUE - startUs) Long.MAX_VALUE else startUs + lengthUs
}

class DecodedAutomixTrack(
    val pcm: FileStereoPcm,
    val mono22050: FloatArray?,
    /** Where the window starts on the whole song's clock. */
    val startSeconds: Double = 0.0,
)

/**
 * Decodes [window] of [source] to stereo float32 at [sampleRate] (or its native rate when null) into
 * [stereoOut]. [withAnalysisAudio] also returns 22050 Hz mono from the same decode pass.
 */
internal expect fun decodeAutomixTrack(
    source: File,
    sampleRate: Int?,
    stereoOut: File,
    withAnalysisAudio: Boolean,
    window: AutomixWindow,
    isCancelled: () -> Boolean,
): DecodedAutomixTrack

/** The whole of [source] as 22050 Hz mono, on the same clock as [decodeAutomixTrack]'s, without writing its stereo PCM. */
internal expect fun decodeAutomixMono(
    source: File,
    isCancelled: () -> Boolean,
): FloatArray

actual object Automix {
    private val platform by lazy { automixPlatform() }
    private val installer by lazy { platform?.let { AutomixArtifactInstaller(it.storageDirectory) } }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val state by lazy {
        MutableStateFlow(if (installedFiles() != null) AutomixComponentsState.READY else AutomixComponentsState.NOT_INSTALLED)
    }
    private var engine: AutomixEngine? = null

    /** Held by whoever uses the work directory, so no two runs write one file or trim each other's. */
    private val workLock = Mutex()

    /** The newest render, the only one a player can have armed or be about to arm. */
    private var latestMix: File? = null

    // Playback transitions in progress; Mixing's background analysis waits for them so a transition is never prepared too late.
    private val playbackPreparations = AtomicInteger()

    /** Where the editor's live preview keeps its decoded songs; null where Automix is unsupported. */
    internal val previewDirectory: File? get() = platform?.let { File(it.workDirectory, "preview") }

    /** Runs [block] with background analysis paused, for audio someone is waiting on. */
    internal fun <T> holdingAnalysis(block: () -> T): T {
        playbackPreparations.incrementAndGet()
        return try {
            block()
        } finally {
            playbackPreparations.decrementAndGet()
        }
    }

    actual val isSupported: Boolean get() = platform != null
    actual val componentsState: StateFlow<AutomixComponentsState> get() = state.asStateFlow()
    actual val downloadBytes: Long get() = platform?.let { modelArtifact.bytes + it.runtimeArtifact.bytes } ?: 0L

    actual fun installComponents() {
        val platform = platform ?: return
        val installer = installer ?: return
        synchronized(this) {
            if (state.value == AutomixComponentsState.DOWNLOADING || state.value == AutomixComponentsState.READY) return
            state.value = AutomixComponentsState.DOWNLOADING
        }
        scope.launch {
            val ready = installer.install(modelArtifact) != null && installer.install(platform.runtimeArtifact) != null
            state.value = if (ready) AutomixComponentsState.READY else AutomixComponentsState.FAILED
        }
    }

    private fun installedFiles(): Pair<File, File>? {
        val platform = platform ?: return null
        val installer = installer ?: return null
        val model = installer.installedFile(modelArtifact) ?: return null
        val runtime = installer.installedFile(platform.runtimeArtifact) ?: return null
        return model to runtime
    }

    /** Null until the components are installed; never waits for a download. */
    @Synchronized
    private fun engine(): AutomixEngine? {
        engine?.let { return it }
        val platform = platform ?: return null
        val (model, runtime) = installedFiles() ?: return null
        platform.loadRuntime(runtime)
        return AutomixEngine(model, platform.workDirectory).also { engine = it }
    }

    /**
     * Why playback can't render a transition now, or null when it can. Starts the missing download, but only off mobile
     * data and only once: after a failure it waits for the user to retry from the setting.
     */
    fun unavailableReason(): String? =
        when {
            !isSupported -> {
                "unsupported device"
            }

            state.value != AutomixComponentsState.READY -> {
                val network = PlaybackNetworkStateStore.current
                if (state.value == AutomixComponentsState.NOT_INSTALLED && network.connected && !network.isCellular) {
                    installComponents()
                }
                "components not ready (${state.value})"
            }

            else -> {
                null
            }
        }

    /**
     * Renders the playing [current] song's blend into [next] off the main thread, for a player to arm; null (with the reason
     * logged) keeps the gapless change. [pair] is the mixed playlist's transition and analyses. A blend ready later than
     * [AUTOMIX_ARM_LEAD_MS] before it starts at [positionMs] is dropped.
     */
    suspend fun renderForQueue(
        current: PlaybackResource,
        outgoingFile: File,
        next: PlaybackResource,
        incomingFile: File,
        pair: MixingPair?,
        positionMs: () -> Long,
        isCurrent: () -> Boolean = { true },
    ): AutomixTransition? {
        Logger.d(TAG, "Preparing ${current.videoId} -> ${next.videoId} (custom=${pair?.spec})")
        val startedAt = System.nanoTime()
        val transition =
            try {
                playbackPreparations.incrementAndGet()
                workLock.withLock {
                    withContext(Dispatchers.Default) {
                        val job = coroutineContext.job
                        prepareTransition(
                            outgoingId = current.videoId,
                            outgoingFile = outgoingFile,
                            incomingId = next.videoId,
                            incomingFile = incomingFile,
                            incomingGain = next.normalizationGain() / current.normalizationGain(),
                            isCancelled = { !job.isActive },
                            onProgress = { Logger.d(TAG, it) },
                            pair = pair,
                        )
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                // Includes native link errors from the runtime download.
                Logger.w(TAG, "Preparation failed", error)
                return null
            } finally {
                playbackPreparations.decrementAndGet()
            }
        if (transition == null) {
            Logger.d(TAG, "Skipped ${next.videoId}: the pair can't be blended")
            return null
        }
        // Splicing after the mix has started would jump into the middle of it.
        if (!isCurrent() || positionMs() >= transition.fadeStartMs - AUTOMIX_ARM_LEAD_MS) {
            Logger.d(TAG, "Skipped ${next.videoId}: prepared too late")
            return null
        }
        Logger.d(
            TAG,
            "Ready in ${(System.nanoTime() - startedAt) / 1_000_000} ms: mix ${transition.fadeStartMs}..${transition.fadeEndMs} ms, " +
                "next resumes at ${transition.nextStartMs} ms",
        )
        return transition
    }

    /**
     * Blocking: decodes both tracks' ends and renders the transition between them. Returns null when the components are
     * missing or the two can't be blended, so the caller keeps a gapless change.
     */
    private fun prepareTransition(
        outgoingId: String,
        outgoingFile: File,
        incomingId: String,
        incomingFile: File,
        incomingGain: Float,
        isCancelled: () -> Boolean,
        onProgress: (String) -> Unit,
        pair: MixingPair?,
    ): AutomixTransition? {
        try {
            val engine = engine() ?: return null
            val workDirectory = platform!!.workDirectory.apply { mkdirs() }
            val keep = mutableSetOf<File>()
            val outgoingAnalysis = pair?.outgoing
            val incomingAnalysis = pair?.incoming
            // With both songs analyzed the blend is known before decoding; otherwise the decoded audio shows the silence.
            val planned =
                pair?.spec
                    ?: if (outgoingAnalysis?.waveform != null && incomingAnalysis?.waveform != null) {
                        autoMixSpec(outgoingAnalysis.toMixSong(0.0), incomingAnalysis.toMixSong(0.0))
                    } else {
                        null
                    }
            val outgoingWindow = planned?.let { AutomixWindow.around(it.outgoingStartMs / 1000.0) } ?: AutomixWindow.TAIL
            val incomingWindow =
                planned?.let { AutomixWindow.around(it.incomingStartMs / 1000.0, AutomixWindow.INCOMING_BEFORE_SECONDS) }
                    ?: AutomixWindow.HEAD
            val outgoing =
                windowTrack(
                    workDirectory,
                    outgoingId,
                    outgoingFile,
                    null,
                    outgoingWindow,
                    isCancelled,
                    onProgress,
                    withMono = planned == null,
                )
            try {
                keep += outgoing.files
                val incoming =
                    windowTrack(
                        workDirectory,
                        incomingId,
                        incomingFile,
                        outgoing.track.pcm.sampleRate,
                        incomingWindow,
                        isCancelled,
                        onProgress,
                        withMono = planned == null,
                    )
                try {
                    keep += incoming.files
                    val mixFile = File(workDirectory, "mix-${System.nanoTime()}.pcm")
                    trimWorkDirectory(workDirectory, keep)
                    val transition =
                        engine.renderTransition(
                            planned ?: autoMixSpec(outgoing.mixSong(outgoingAnalysis), incoming.mixSong(incomingAnalysis)),
                            outgoing.track.pcm,
                            outgoing.track.startSeconds,
                            incoming.track.pcm,
                            incoming.track.startSeconds,
                            incomingGain,
                            mixFile,
                            isCancelled,
                            outgoingAnalysis?.tempo,
                            incomingAnalysis?.tempo,
                            onProgress,
                        )
                    if (transition == null) mixFile.delete() else latestMix = mixFile
                    return transition
                } finally {
                    incoming.track.pcm.close()
                }
            } finally {
                outgoing.track.pcm.close()
            }
        } catch (error: MixCancelledException) {
            throw CancellationException("Automix preparation cancelled", error)
        }
    }

    actual fun analyzeSong(
        songId: String,
        path: String,
        isCancelled: () -> Boolean,
    ): SongAnalysisEntity? {
        // The decoder and BeatWeave poll this often, so background analysis pauses mid-song while playback prepares a
        // transition, the device is hot or battery saver is on.
        var pausedFor: String? = null
        val yieldingCancel = {
            while (!isCancelled()) {
                val reason = platform?.pauseReason?.invoke()
                if (reason != pausedFor) {
                    Logger.d(TAG, reason?.let { "Analysis paused: $it" } ?: "Analysis continues")
                    pausedFor = reason
                }
                if (reason == null && playbackPreparations.get() == 0) break
                Thread.sleep(PLAYBACK_YIELD_POLL_MS)
            }
            isCancelled()
        }
        var leaveBackground: (() -> Unit)? = null
        return try {
            val engine = engine() ?: return null
            // Before the model loads, so its threads start at this priority too.
            leaveBackground = platform?.enterBackground?.invoke()
            val startedAt = System.nanoTime()
            val mono = decodeAutomixMono(File(path), yieldingCancel)
            val decodedAt = System.nanoTime()
            val audio = engine.analyze(mono, yieldingCancel).audio
            Logger.d(
                TAG,
                "Analyzed $songId: decode ${(decodedAt - startedAt) / 1_000_000} ms, " +
                    "model ${(System.nanoTime() - decodedAt) / 1_000_000} ms",
            )
            val beats = audio.beats.map { it.seconds }
            val key =
                try {
                    detectKey(mono, AUTOMIX_ANALYSIS_SAMPLE_RATE, yieldingCancel)
                } catch (error: Exception) {
                    if (error is MixCancelledException || error is CancellationException) throw error
                    Logger.w(TAG, "Key detection failed for $songId", error)
                    null
                }
            SongAnalysisEntity(
                songId = songId,
                bpm = fitTempo(beats.toDoubleArray(), audio.bpm)?.bpm,
                tempoConfidence = audio.tempoConfidence,
                keyName = key?.first,
                keyConfidence = key?.second ?: 0.0,
                beatsJson = Json.encodeToString(beats),
                downbeatsJson = Json.encodeToString(audio.downbeatSeconds),
                detectorId = audio.detectorId + SONG_ANALYSIS_KEY_SUFFIX,
                analyzedAt = System.currentTimeMillis(),
                waveform = loudnessEnvelope(mono, AUTOMIX_ANALYSIS_SAMPLE_RATE),
            )
        } catch (error: MixCancelledException) {
            throw CancellationException("Song analysis cancelled", error)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            // Includes native link errors from the runtime download, and running out of memory on the decoded song.
            Logger.w(TAG, "Analysis of $songId failed", error)
            null
        } finally {
            leaveBackground?.invoke()
        }
    }

    private class WindowTrack(
        val track: DecodedAutomixTrack,
        val files: List<File>,
    ) {
        /** The song as Auto sees it: its stored analysis, else what this window's audio shows. */
        fun mixSong(analysis: SongAnalysisEntity?): MixSong =
            if (analysis?.waveform != null) {
                analysis.toMixSong(0.0)
            } else {
                MixSong(
                    durationSeconds = track.startSeconds + track.pcm.durationSeconds,
                    envelope = track.mono22050?.let { loudnessEnvelope(it, AUTOMIX_ANALYSIS_SAMPLE_RATE) },
                    envelopeStartSeconds = track.startSeconds,
                )
            }
    }

    /** One window of a song, decoded, reusing whatever an earlier run left behind. */
    private fun windowTrack(
        workDirectory: File,
        id: String,
        source: File,
        rate: Int?,
        window: AutomixWindow,
        isCancelled: () -> Boolean,
        onProgress: (String) -> Unit,
        withMono: Boolean,
    ): WindowTrack {
        val startedAt = System.nanoTime()
        val key = id.replace(Regex("[^A-Za-z0-9._-]"), "_") + "." + window.tag
        // Window files are named "<key>@<rate>@<startMs>.f32" with the analysis audio beside them.
        val existing =
            workDirectory.listFiles().orEmpty().firstNotNullOfOrNull { file ->
                val parts = file.name.removeSuffix(".f32").split('@')
                file.takeIf { file.name.endsWith(".f32") && parts.size == 3 && parts[0] == key }?.let {
                    Triple(it, parts[1].toIntOrNull(), parts[2].toLongOrNull())
                }
            }
        val reusable =
            existing?.takeIf { (file, existingRate, startMs) ->
                existingRate != null && startMs != null &&
                    (rate == null || existingRate == rate) &&
                    file.length() >= existingRate * 8L
            }
        val reusableMono =
            if (withMono) {
                reusable
                    ?.first
                    ?.let(::monoSibling)
                    ?.takeIf { it.isFile }
                    ?.let(::readMono)
            } else {
                null
            }
        val decoded =
            if (reusable != null && (!withMono || reusableMono != null)) {
                DecodedAutomixTrack(FileStereoPcm(reusable.first, reusable.second!!), reusableMono, reusable.third!! / 1000.0)
            } else {
                val staging = File(workDirectory, "$key.decoding")
                val result = decodeAutomixTrack(source, rate, staging, withAnalysisAudio = withMono, window, isCancelled)
                val target = File(workDirectory, "$key@${result.pcm.sampleRate}@${(result.startSeconds * 1000).roundToLong()}.f32")
                result.pcm.close()
                // Under a second is a broken decode: blending it would be silence, and keeping it would repeat that.
                if (result.pcm.frameCount < result.pcm.sampleRate) {
                    staging.delete()
                    error("Decoded almost no audio from $id")
                }
                staging.renameTo(target)
                result.mono22050?.let { writeMono(monoSibling(target), it) }
                DecodedAutomixTrack(FileStereoPcm(target, result.pcm.sampleRate), result.mono22050, result.startSeconds)
            }
        onProgress("decoded $id ${window.tag} in ${(System.nanoTime() - startedAt) / 1_000_000} ms")
        return WindowTrack(decoded, listOf(decoded.pcm.file, monoSibling(decoded.pcm.file)))
    }

    /**
     * Drops stale renders and partial decodes and keeps the newest windows for the songs coming up.
     * Only called under [workLock], so every partial decode it finds is abandoned.
     */
    private fun trimWorkDirectory(
        workDirectory: File,
        keep: Set<File>,
    ) {
        val files = workDirectory.listFiles().orEmpty()
        files
            .filter { (it.name.startsWith("mix-") || it.name.endsWith(".decoding")) && it !in keep && it != latestMix }
            .forEach(File::delete)
        files
            .filter { it.name.endsWith(".f32") && it !in keep }
            .sortedByDescending(File::lastModified)
            .drop(KEPT_WINDOWS)
            .forEach {
                it.delete()
                monoSibling(it).delete()
            }
    }
}

/** The analysis audio stored beside a window's ".f32" PCM. */
private fun monoSibling(pcm: File) = File(pcm.path.removeSuffix(".f32") + ".mono")

private fun writeMono(
    file: File,
    samples: FloatArray,
) {
    val buffer = ByteBuffer.allocate(samples.size * 4).order(ByteOrder.LITTLE_ENDIAN)
    buffer.asFloatBuffer().put(samples)
    file.writeBytes(buffer.array())
}

private fun readMono(file: File): FloatArray {
    val buffer = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    return FloatArray(buffer.remaining()).also(buffer::get)
}
