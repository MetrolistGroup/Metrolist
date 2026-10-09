package com.metrolist.shared.playback.automix

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.metrolist.beatweave.MixCancelledException
import org.metrolist.beatweave.learned.BeatThisModelVariant
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToLong

private const val KEPT_WINDOWS = 6

// BeatWeave's evaluation finds fewer wrong bars with final0 than small0, which decide where a blend lands.
private val modelVariant = BeatThisModelVariant.FINAL0
internal val modelArtifact =
    AutomixArtifact(
        // This release publishes final0 inside the model distribution, not as a standalone asset.
        url = "https://github.com/adrielGGmotion/BeatWeave/releases/download/v0.10.0/BeatWeave-models-0.10.0.zip",
        sha256 = "7222c2f0421f559b8a2f12e9fb3a74918c74097c3a00fc1c32a244ff4d2b7a5b",
        maxBytes = 100L * 1024 * 1024,
        format = AutomixArtifactFormat.ZIP,
        fileName = modelVariant.assetFileName,
        entryPath = "learned-beats/models/${modelVariant.assetFileName}",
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
class AutomixWindow(
    val fromEnd: Boolean,
    val seconds: Double,
) {
    val tag get() = if (fromEnd) "tail" else "head"

    companion object {
        val TAIL = AutomixWindow(fromEnd = true, seconds = 90.0)
        val HEAD = AutomixWindow(fromEnd = false, seconds = 100.0)
    }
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
        MutableStateFlow(
            if (installedFiles() !=
                null
            ) {
                AutomixComponentsState.READY
            } else {
                AutomixComponentsState.NOT_INSTALLED
            },
        )
    }
    private var engine: AutomixEngine? = null

    actual val isSupported: Boolean get() = platform != null
    actual val componentsState: StateFlow<AutomixComponentsState> get() = state.asStateFlow()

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
     * Blocking: decodes both tracks, analyzes them and renders the transition. Returns null when the
     * components are missing or BeatWeave declines the pair, so the caller keeps a gapless change.
     */
    fun prepareTransition(
        outgoingId: String,
        outgoingFile: File,
        incomingId: String,
        incomingFile: File,
        incomingGain: Float,
        isCancelled: () -> Boolean,
        onProgress: (String) -> Unit = {},
    ): AutomixTransition? =
        try {
            prepare(outgoingId, outgoingFile, incomingId, incomingFile, incomingGain, isCancelled, onProgress)
        } catch (error: MixCancelledException) {
            throw CancellationException("Automix preparation cancelled", error)
        }

    private fun prepare(
        outgoingId: String,
        outgoingFile: File,
        incomingId: String,
        incomingFile: File,
        incomingGain: Float,
        isCancelled: () -> Boolean,
        onProgress: (String) -> Unit,
    ): AutomixTransition? {
        val engine = engine() ?: return null
        val workDirectory = platform!!.workDirectory.apply { mkdirs() }
        val keep = mutableSetOf<File>()
        val outgoing = windowTrack(engine, workDirectory, outgoingId, outgoingFile, null, AutomixWindow.TAIL, isCancelled, onProgress)
        try {
            keep += outgoing.files
            val incoming =
                windowTrack(
                    engine,
                    workDirectory,
                    incomingId,
                    incomingFile,
                    outgoing.track.pcm.sampleRate,
                    AutomixWindow.HEAD,
                    isCancelled,
                    onProgress,
                )
            try {
                keep += incoming.files
                val mixFile = File(workDirectory, "mix-${System.nanoTime()}.pcm")
                keep += mixFile
                trimWorkDirectory(workDirectory, keep)
                return engine.renderTransition(
                    outgoing.analysis,
                    outgoing.track.pcm,
                    outgoing.track.startSeconds,
                    incoming.analysis,
                    incoming.track.pcm,
                    incomingGain,
                    mixFile,
                    isCancelled,
                ) ?: run {
                    mixFile.delete()
                    null
                }
            } finally {
                incoming.track.pcm.close()
            }
        } finally {
            outgoing.track.pcm.close()
        }
    }

    /**
     * Decodes and analyzes [song]'s outro ahead of time, while the song before it still plays, so
     * its own transition only pays for the next song's intro. Blocking; failures are not reported.
     */
    fun prepareTail(
        songId: String,
        file: File,
        isCancelled: () -> Boolean,
        onProgress: (String) -> Unit = {},
    ) {
        try {
            val engine = engine() ?: return
            val workDirectory = platform!!.workDirectory.apply { mkdirs() }
            val tail = windowTrack(engine, workDirectory, songId, file, null, AutomixWindow.TAIL, isCancelled, onProgress)
            tail.track.pcm.close()
            trimWorkDirectory(workDirectory, tail.files.toSet())
        } catch (_: MixCancelledException) {
            // Cancelled with the song; the next transition simply decodes it again.
        }
    }

    private class WindowTrack(
        val track: DecodedAutomixTrack,
        val analysis: org.metrolist.beatweave.learned.LocalSongAnalysis,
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
        val key = id.replace(Regex("[^A-Za-z0-9._-]"), "_") + "." + window.tag
        val analysisKey = "$id#${window.tag}"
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
        val monoFile = reusable?.let { File(it.first.path.removeSuffix(".f32") + ".mono") }
        val reusableMono = if (cached == null) monoFile?.takeIf { it.isFile }?.let(::readMono) else null
        val decoded =
            if (reusable != null && (cached != null || reusableMono != null)) {
                DecodedAutomixTrack(FileStereoPcm(reusable.first, reusable.second!!), reusableMono, reusable.third!! / 1000.0)
            } else {
                val staging = File(workDirectory, "$key.decoding")
                val result = decodeAutomixTrack(source, rate, staging, withAnalysisAudio = cached == null, window, isCancelled)
                val target = File(workDirectory, "$key@${result.pcm.sampleRate}@${(result.startSeconds * 1000).roundToLong()}.f32")
                result.pcm.close()
                staging.renameTo(target)
                result.mono22050?.let { writeMono(File(target.path.removeSuffix(".f32") + ".mono"), it) }
                DecodedAutomixTrack(FileStereoPcm(target, result.pcm.sampleRate), result.mono22050, result.startSeconds)
            }
        onProgress("decoded $id ${window.tag} in ${(System.nanoTime() - startedAt) / 1_000_000} ms")
        val analysisStartedAt = System.nanoTime()
        val analysis = cached ?: engine.analyze(analysisKey, decoded.mono22050!!, isCancelled)
        onProgress("analyzed $id ${window.tag} in ${(System.nanoTime() - analysisStartedAt) / 1_000_000} ms")
        return WindowTrack(
            decoded,
            analysis,
            listOf(
                decoded.pcm.file,
                File(
                    decoded.pcm.file.path
                        .removeSuffix(".f32") + ".mono",
                ),
            ),
        )
    }

    /** Drops stale renders and partial decodes; keeps the newest windows for the songs coming up. */
    private fun trimWorkDirectory(
        workDirectory: File,
        keep: Set<File>,
    ) {
        val files = workDirectory.listFiles().orEmpty()
        files.filter { (it.name.startsWith("mix-") || it.name.endsWith(".decoding")) && it !in keep }.forEach(File::delete)
        files
            .filter { it.name.endsWith(".f32") && it !in keep }
            .sortedByDescending(File::lastModified)
            .drop(KEPT_WINDOWS)
            .forEach {
                it.delete()
                File(it.path.removeSuffix(".f32") + ".mono").delete()
            }
    }
}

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
