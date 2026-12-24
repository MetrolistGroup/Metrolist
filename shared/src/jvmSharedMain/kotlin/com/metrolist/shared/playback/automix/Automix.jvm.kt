package com.metrolist.shared.playback.automix

import com.metrolist.shared.playback.normalizationGain
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.metrolist.beatweave.MixCancelledException
import org.metrolist.beatweave.learned.LocalSongAnalysis
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.roundToLong

private const val KEPT_WINDOWS = 6
private const val TAG = "Automix"

/** An armed splice must be in place this long before the mix starts. */
const val AUTOMIX_ARM_LEAD_MS = 1_000L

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
)

/** Null where BeatWeave's Rubber Band or ONNX Runtime natives are unavailable. */
internal expect fun automixPlatform(): AutomixPlatform?

/** The part of a song Automix works on: the transition only uses its outro and its intro. */
enum class AutomixWindow(
    val fromEnd: Boolean,
    val seconds: Double,
) {
    // The model works in blocks of about 29.8 s, so 89 s needs one run less than 90 s.
    TAIL(fromEnd = true, seconds = 89.0),
    HEAD(fromEnd = false, seconds = 100.0),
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

    private class Tail(
        val songId: String,
        val job: Job,
    )

    /** The background outro preparation; a transition joins or cancels it before taking [workLock]. */
    @Volatile private var tail: Tail? = null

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
     * logged) keeps the gapless change. While [next] plays, its own outro is prepared on [scope] so its transition only waits
     * for the following intro. A blend ready later than [AUTOMIX_ARM_LEAD_MS] before it starts at [positionMs] is dropped.
     */
    suspend fun renderForQueue(
        scope: CoroutineScope,
        current: PlaybackResource,
        outgoingFile: File,
        next: PlaybackResource,
        incomingFile: File,
        positionMs: () -> Long,
        isCurrent: () -> Boolean = { true },
    ): AutomixTransition? {
        Logger.d(TAG, "Preparing ${current.videoId} -> ${next.videoId}")
        val startedAt = System.nanoTime()
        // This transition comes first: wait for background work that already covers it, stop anything else.
        tail?.let { if (it.songId == current.videoId) it.job.join() else it.job.cancelAndJoin() }
        val transition =
            try {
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
                        )
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                // Includes native link errors from the runtime download. A file that failed to decode isn't prepared again below.
                Logger.w(TAG, "Preparation failed", error)
                return null
            }
        tail = Tail(next.videoId, scope.launch(Dispatchers.Default) { prepareTail(next.videoId, incomingFile) })
        if (transition == null) {
            Logger.d(TAG, "Skipped ${next.videoId}: pair declined by BeatWeave")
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
     * Blocking: decodes both tracks, analyzes them and renders the transition. Returns null when the
     * components are missing or BeatWeave declines the pair, so the caller keeps a gapless change.
     */
    private fun prepareTransition(
        outgoingId: String,
        outgoingFile: File,
        incomingId: String,
        incomingFile: File,
        incomingGain: Float,
        isCancelled: () -> Boolean,
        onProgress: (String) -> Unit,
    ): AutomixTransition? {
        try {
            val engine = engine() ?: return null
            val workDirectory = platform!!.workDirectory.apply { mkdirs() }
            val outgoing =
                windowTrack(engine, workDirectory, outgoingId, outgoingFile, null, AutomixWindow.TAIL, isCancelled, onProgress)
            try {
                val rate = outgoing.track.pcm.sampleRate
                val incoming =
                    windowTrack(engine, workDirectory, incomingId, incomingFile, rate, AutomixWindow.HEAD, isCancelled, onProgress)
                try {
                    val mixFile = File(workDirectory, "mix-${System.nanoTime()}.pcm")
                    trimWorkDirectory(workDirectory, (outgoing.files + incoming.files).toSet())
                    val transition =
                        engine.renderTransition(
                            outgoing.analysis,
                            outgoing.track.pcm,
                            outgoing.track.startSeconds,
                            incoming.analysis,
                            incoming.track.pcm,
                            incomingGain,
                            mixFile,
                            isCancelled,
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

    /**
     * Decodes and analyzes a song's outro ahead of time, while the song before it still plays, so
     * its own transition only pays for the next song's intro. Failures are only logged.
     */
    private suspend fun prepareTail(
        songId: String,
        file: File,
    ) {
        workLock.withLock {
            val job = currentCoroutineContext().job
            try {
                val engine = engine() ?: return
                val workDirectory = platform!!.workDirectory.apply { mkdirs() }
                val window =
                    windowTrack(engine, workDirectory, songId, file, null, AutomixWindow.TAIL, { !job.isActive }) {
                        Logger.d(TAG, it)
                    }
                window.track.pcm.close()
                trimWorkDirectory(workDirectory, window.files.toSet())
            } catch (_: MixCancelledException) {
                // A transition that needs something else comes first.
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                Logger.w(TAG, "Outro preparation failed", error)
            }
        }
    }

    private class WindowTrack(
        val track: DecodedAutomixTrack,
        val analysis: LocalSongAnalysis,
        val files: List<File>,
    )

    /** One window of a song, decoded and analyzed, reusing whatever an earlier run left behind. */
    private fun windowTrack(
        engine: AutomixEngine,
        workDirectory: File,
        id: String,
        source: File,
        rate: Int?,
        window: AutomixWindow,
        isCancelled: () -> Boolean,
        onProgress: (String) -> Unit,
    ): WindowTrack {
        val startedAt = System.nanoTime()
        val tag = window.name.lowercase(Locale.ROOT)
        val key = id.replace(Regex("[^A-Za-z0-9._-]"), "_") + "." + tag
        val analysisKey = "$id#$tag"
        val cached = engine.cachedAnalysis(analysisKey)
        // Window files are named "<key>@<rate>@<startMs>.f32" with the analysis audio beside them.
        val existing =
            workDirectory.listFiles().orEmpty().firstNotNullOfOrNull { file ->
                val parts = file.name.removeSuffix(".f32").split('@')
                file.takeIf { file.name.endsWith(".f32") && parts.size == 3 && parts[0] == key }?.let {
                    Triple(it, parts[1].toIntOrNull(), parts[2].toLongOrNull())
                }
            }
        val reusable =
            existing?.takeIf { (_, existingRate, startMs) ->
                existingRate != null && startMs != null &&
                    (rate == null || existingRate == rate)
            }
        val reusableMono =
            if (cached == null) {
                reusable
                    ?.first
                    ?.let(::monoSibling)
                    ?.takeIf { it.isFile }
                    ?.let(::readMono)
            } else {
                null
            }
        val decoded =
            if (reusable != null && (cached != null || reusableMono != null)) {
                DecodedAutomixTrack(FileStereoPcm(reusable.first, reusable.second!!), reusableMono, reusable.third!! / 1000.0)
            } else {
                val staging = File(workDirectory, "$key.decoding")
                val result = decodeAutomixTrack(source, rate, staging, withAnalysisAudio = cached == null, window, isCancelled)
                val target = File(workDirectory, "$key@${result.pcm.sampleRate}@${(result.startSeconds * 1000).roundToLong()}.f32")
                result.pcm.close()
                staging.renameTo(target)
                result.mono22050?.let { writeMono(monoSibling(target), it) }
                DecodedAutomixTrack(FileStereoPcm(target, result.pcm.sampleRate), result.mono22050, result.startSeconds)
            }
        onProgress("decoded $id $tag in ${(System.nanoTime() - startedAt) / 1_000_000} ms")
        val analysisStartedAt = System.nanoTime()
        val analysis = cached ?: engine.analyze(analysisKey, decoded.mono22050!!, isCancelled)
        onProgress("analyzed $id $tag in ${(System.nanoTime() - analysisStartedAt) / 1_000_000} ms")
        return WindowTrack(
            decoded,
            analysis,
            listOf(decoded.pcm.file, monoSibling(decoded.pcm.file)),
        )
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
