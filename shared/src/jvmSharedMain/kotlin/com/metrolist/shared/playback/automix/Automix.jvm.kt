package com.metrolist.shared.playback.automix

import com.metrolist.shared.db.daos.DatabaseDao
import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.db.entities.isPartial
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.AnalysisDeferredException
import com.metrolist.shared.playback.MixSong
import com.metrolist.shared.playback.MixingAnalysisQueue
import com.metrolist.shared.playback.MixingPair
import com.metrolist.shared.playback.MixingTransitionSpec
import com.metrolist.shared.playback.MusicQueueState
import com.metrolist.shared.playback.UnsupportedMixSongException
import com.metrolist.shared.playback.autoMixSpec
import com.metrolist.shared.playback.ffmpeg.DirectPlaybackCache
import com.metrolist.shared.playback.loudnessEnvelope
import com.metrolist.shared.playback.normalizationGain
import com.metrolist.shared.playback.toMixSong
import com.metrolist.shared.settings.MixedPlaylists
import com.metrolist.shared.state.keepLastOnDatabaseFailure
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.metrolist.beatweave.MixCancelledException
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong

private const val KEPT_WINDOWS = 6
private const val TAG = "Automix"

/** An armed splice must be in place this long before the mix starts. */
const val AUTOMIX_ARM_LEAD_MS = 1_000L

/** Allow the player time to replace the plain preload before the splice deadline. */
const val AUTOMIX_REPLACE_LEAD_MS = 1_500L

/** A mix ending closer than this to the track's end needs no early handoff. */
const val AUTOMIX_HANDOFF_TOLERANCE_MS = 500L
private const val PLAYBACK_YIELD_POLL_MS = 100L

// BeatWeave evaluated full-precision final0. The smaller int8 model's accuracy has not been measured.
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
    val pauseReason: (urgent: Boolean) -> Flow<AnalysisWait?> = { flowOf(null) },
    val urgentThreads: Int = MODEL_THREADS,
    val urgentAffinity: String = "",
    /** Lowers the calling thread's priority; the returned function restores it. */
    val enterBackground: () -> () -> Unit = { {} },
    val consentDirectory: File = storageDirectory,
)

/** Null where the ONNX Runtime native is unavailable. */
internal expect fun automixPlatform(): AutomixPlatform?

/** The part of a song Automix works on: the transition only uses its outro and its intro. */
class AutomixWindow(
    val fromEnd: Boolean,
    val seconds: Double,
    /** Where a window that doesn't start from the end begins, on the song's clock. */
    val startSeconds: Double = 0.0,
) {
    val tag get() = if (fromEnd) "tail" else "head"

    companion object {
        // The model works in blocks of about 29.8 s, so 89 s needs one run less than 90 s.
        val TAIL = AutomixWindow(fromEnd = true, seconds = 89.0)
        val HEAD = AutomixWindow(fromEnd = false, seconds = 100.0)
        val WHOLE = AutomixWindow(fromEnd = false, seconds = Double.MAX_VALUE)

        // Room for an 8-bar blend at slow tempos, the tempo release and the stretcher's margin.
        private const val CUSTOM_AFTER_SECONDS = 70.0

        /** A Custom transition's window around [seconds] on the song's clock. */
        fun around(seconds: Double): AutomixWindow {
            val start = (seconds - 20.0).coerceAtLeast(0.0)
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
    urgent: Boolean,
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

    /** A render already running owns its staging files until it exits. */
    fun clearAudioCache(root: File): Boolean {
        val cleared = AutomixCache.clear(root)
        if (!workLock.tryLock()) {
            scope.launch { workLock.withLock { AutomixCache.clearRenders(root) } }
            return cleared
        }
        return try {
            AutomixCache.clearRenders(root) && cleared
        } finally {
            workLock.unlock()
        }
    }

    private data class RenderKey(
        val outgoing: File,
        val incoming: File,
        val outgoingAnalysis: Long?,
        val incomingAnalysis: Long?,
        val gain: Float,
        val outputSampleRate: Int,
        val spec: MixingTransitionSpec,
    )

    /** Reuse the one finished mix we already keep if an edit snapped back to the same beats. */
    private var latestMix: Pair<RenderKey?, AutomixTransition>? = null

    // Playback transitions in progress; Mixing's background analysis waits for them so a transition is never prepared too late.
    private val playbackPreparations = AtomicInteger()

    /** Where the editor's live preview keeps its decoded songs; null where Automix is unsupported. */
    internal val previewDirectory: File? get() = platform?.let { File(it.workDirectory, "preview") }

    // The editor closes on save. Keep its last two completed decodes briefly, with independent playback readers.
    private val previews = mutableMapOf<File, Pair<DecodedAutomixTrack, AutomixWindow>>()

    internal fun sharePreview(
        source: File,
        track: DecodedAutomixTrack,
        window: AutomixWindow,
    ) {
        synchronized(previews) { previews[source] = track to window }
    }

    internal fun releasePreview(files: List<File>) {
        val retained = synchronized(previews) { previews.values.map { it.first.pcm.file }.filter { it in files } }
        files.filterNot { it in retained }.forEach(File::delete)
        if (retained.isEmpty()) return
        scope.launch {
            delay(60_000)
            synchronized(previews) { previews.entries.removeAll { it.value.first.pcm.file in retained } }
            retained.forEach(File::delete)
        }
    }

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

    actual fun installComponents(allowCellular: Boolean) = installMissing(allowCellular, confirmed = true)

    @Volatile private var waitingForNetwork = false
    private var approved = false

    @Synchronized
    private fun installMissing(
        allowCellular: Boolean = false,
        confirmed: Boolean = false,
    ) {
        val platform = platform ?: return
        val installer = installer ?: return
        if (confirmed) state.compareAndSet(AutomixComponentsState.FAILED, AutomixComponentsState.NOT_INSTALLED)
        if (state.value != AutomixComponentsState.NOT_INSTALLED) return
        val consent = File(platform.consentDirectory, ".approved-${modelArtifact.sha256}-${platform.runtimeArtifact.sha256}")
        // Background callers need an earlier approval of these exact files on this device.
        if (!confirmed && !approved && !consent.isFile) return
        approved = true
        if (confirmed) {
            scope.launch {
                try {
                    platform.consentDirectory.mkdirs()
                    consent.createNewFile()
                } catch (error: IOException) {
                    // This download was approved. Without the marker the next launch asks again.
                    Logger.w(TAG, "Could not save component download approval", error)
                }
            }
        }
        if (!PlaybackNetworkStateStore.current.allowsComponents(allowCellular)) {
            if (waitingForNetwork) return
            waitingForNetwork = true
            scope.launch {
                PlaybackNetworkStateStore.state.first { it.allowsComponents(allowCellular = false) }
                synchronized(this@Automix) { waitingForNetwork = false }
                if (MixedPlaylists.hasAny()) installMissing()
            }
            return
        }
        state.value = AutomixComponentsState.DOWNLOADING
        scope.launch {
            try {
                val ready =
                    installer.install(modelArtifact, allowCellular) != null &&
                        installer.install(platform.runtimeArtifact, allowCellular) != null
                state.value = if (ready) AutomixComponentsState.READY else AutomixComponentsState.FAILED
            } catch (_: ComponentDownloadDeferred) {
                state.value = AutomixComponentsState.NOT_INSTALLED
                if (MixedPlaylists.hasAny()) installMissing()
            } catch (error: SecurityException) {
                state.value = AutomixComponentsState.FAILED
                Logger.w(TAG, "Cannot install Mix components", error)
            }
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
        if (state.value != AutomixComponentsState.READY) return null
        engine?.let { return it }
        val platform = platform ?: return null
        val (model, runtime) =
            installedFiles() ?: run {
                state.value = AutomixComponentsState.FAILED
                return null
            }
        return try {
            platform.loadRuntime(runtime)
            AutomixEngine(model).also { engine = it }
        } catch (error: Throwable) {
            if (error !is LinkageError && error !is SecurityException && error !is IllegalStateException) throw error
            componentFailed(platform, error)
            null
        }
    }

    @Synchronized
    private fun componentFailed(
        platform: AutomixPlatform,
        error: Throwable,
        artifact: AutomixArtifact = platform.runtimeArtifact,
    ) {
        engine = null
        runCatching { installer?.invalidate(artifact) }
        state.value = AutomixComponentsState.FAILED
        Logger.w(TAG, "Cannot load ${artifact.fileName}", error)
    }

    /**
     * Why playback can't render a transition now, or null when it can. Starts an approved download off mobile
     * data and waits for a retry from the playlist menu after a failure.
     */
    fun unavailableReason(): String? =
        when {
            !isSupported -> {
                "unsupported device"
            }

            state.value != AutomixComponentsState.READY -> {
                installMissing()
                "components not ready (${state.value})"
            }

            else -> {
                null
            }
        }

    /** Seeking back can make a late blend playable again. Keep the ordinary preload until the mix is ready. */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun renderForQueue(
        current: PlaybackResource,
        outgoingFile: File,
        next: PlaybackResource,
        incomingFile: File,
        pair: MixingPair?,
        playbackPosition: StateFlow<Long>,
        positionMs: () -> Long,
        isCurrent: () -> Boolean = { true },
        lead: Long = AUTOMIX_REPLACE_LEAD_MS,
        outputSampleRate: Int,
        incomingGain: Float = next.normalizationGain() / current.normalizationGain(),
    ): AutomixTransition? {
        try {
            val (planned, timing) =
                withContext(Dispatchers.Default) {
                    val spec =
                        pair?.spec ?: if (pair?.outgoing?.waveform != null && pair.incoming?.waveform != null) {
                            autoMixSpec(pair.outgoing.toMixSong(0.0), pair.incoming.toMixSong(0.0))
                        } else {
                            null
                        }
                    spec to spec?.let { timingOf(it, pair?.outgoing?.tempo, pair?.incoming?.tempo) }
                }
            val deadline = timing?.let { (it.fadeStart * 1000).roundToLong() - lead } ?: Long.MAX_VALUE

            suspend fun render(): AutomixTransition? =
                withContext(Dispatchers.Default) {
                    Logger.d(TAG, "Preparing ${current.videoId} -> ${next.videoId}")
                    workLock.withLock {
                        val job = coroutineContext.job
                        holdingAnalysis {
                            prepareTransition(
                                current.videoId,
                                outgoingFile,
                                next.videoId,
                                incomingFile,
                                incomingGain,
                                outputSampleRate,
                                { !job.isActive },
                                pair,
                                planned,
                                timing,
                            )
                        }
                    }
                }

            val strain = platform?.pauseReason(true) ?: return null
            val transition =
                playbackPosition
                    .combine(strain) { position, reason -> position < deadline && reason == null }
                    .distinctUntilChanged()
                    .transformLatest { inTime -> if (inTime) emit(render()) }
                    .first() ?: return null
            return transition.takeIf { isCurrent() && positionMs() < it.fadeStartMs - lead }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            Logger.w(TAG, "Preparation failed", error)
            return null
        }
    }

    private fun prepareTransition(
        outgoingId: String,
        outgoingFile: File,
        incomingId: String,
        incomingFile: File,
        incomingGain: Float,
        outputSampleRate: Int,
        isCancelled: () -> Boolean,
        pair: MixingPair?,
        planned: MixingTransitionSpec?,
        timing: Timing?,
    ): AutomixTransition? {
        val started = System.nanoTime()
        val key =
            if (planned != null && timing != null) {
                val effective =
                    planned.copy(
                        outgoingStartMs = (timing.fadeStart * 1000).roundToLong(),
                        incomingStartMs = (timing.incomingStart * 1000).roundToLong(),
                        beatMatch = timing.plan != null,
                    )
                RenderKey(
                    outgoingFile,
                    incomingFile,
                    pair?.outgoing?.analyzedAt,
                    pair?.incoming?.analyzedAt,
                    incomingGain,
                    outputSampleRate,
                    effective,
                )
            } else {
                null
            }
        val previous = latestMix
        if (key != null && previous?.first == key) {
            val mix = previous.second
            if (AutomixCache.available(mix.mixFile) && mix.mixFile.length() == (mix.endFrame - mix.startFrame) * 4) {
                Logger.d(TAG, "Ready in ${(System.nanoTime() - started) / 1_000_000} ms: decode 0 ms, level 0 ms, mix 0 ms (reused)")
                return mix
            }
        }
        val engine = engine() ?: return null
        val directory = platform!!.workDirectory.apply { mkdirs() }
        val outgoingWindow = timing?.let { it.fadeStart..it.handoff }
        val incomingWindow = timing?.let { it.incomingStart..it.incomingSeconds(it.handoff) }
        val mixFile = File(directory, "mix-${System.nanoTime()}.pcm")
        try {
            val outgoing =
                windowTrack(directory, outgoingId, outgoingFile, outputSampleRate, AutomixWindow.TAIL, outgoingWindow, isCancelled)
            outgoing.pcm.use { a ->
                val incoming =
                    windowTrack(directory, incomingId, incomingFile, a.sampleRate, AutomixWindow.HEAD, incomingWindow, isCancelled)
                incoming.pcm.use { b ->
                    trimWorkDirectory(directory, setOf(a.file, b.file))
                    val spec = planned ?: autoMixSpec(outgoing.mixSong(pair?.outgoing), incoming.mixSong(pair?.incoming))
                    val decoded = System.nanoTime()
                    var leveled = decoded
                    val transition =
                        engine.renderTransition(
                            spec,
                            a,
                            outgoing.startSeconds,
                            b,
                            incoming.startSeconds,
                            incomingGain,
                            mixFile,
                            isCancelled,
                            pair?.outgoing?.tempo,
                            pair?.incoming?.tempo,
                        ) {
                            leveled = System.nanoTime()
                        } ?: return null
                    if (isCancelled()) throw MixCancelledException()
                    latestMix = key to transition
                    val done = System.nanoTime()
                    Logger.d(
                        TAG,
                        "Ready in ${(done - started) / 1_000_000} ms: decode ${(decoded - started) / 1_000_000} ms, " +
                            "level ${(leveled - decoded) / 1_000_000} ms, mix ${(done - leveled) / 1_000_000} ms, " +
                            "${transition.fadeStartMs}..${transition.fadeEndMs} ms, next resumes at ${transition.nextStartMs} ms",
                    )
                    return transition
                }
            }
        } catch (error: MixCancelledException) {
            throw CancellationException("Automix preparation cancelled", error)
        } finally {
            if (latestMix?.second?.mixFile != mixFile) mixFile.delete()
        }
    }

    /** Playback and the playlist share one worker, including its download and the two passes of a song. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun analysisQueue(
        scope: CoroutineScope,
        dao: DatabaseDao,
        queue: StateFlow<MusicQueueState>,
        localAudio: Flow<Collection<String>> = dao.cachedAudioIds().keepLastOnDatabaseFailure(),
        source: suspend (SongItem, Boolean) -> File?,
    ) = MixingAnalysisQueue(
        scope = scope,
        isAnalyzed = dao::hasSongAnalysis,
        analyze = analyze@{ song, urgent, full, isWanted, publish ->
            val device = platform ?: return@analyze null
            val partial = dao.songAnalysis(song.id)?.takeIf { it.isPartial }
            if (!full && partial != null) {
                partial
            } else {
                // A heat change also interrupts a pending download or native inference.
                val waits = mutableSetOf<String>()
                AnalysisStatus.waiting.remove(song.id)?.let { waits += it.name }
                AnalysisStatus.active = song.id
                try {
                    device
                        .pauseReason(urgent)
                        .distinctUntilChanged()
                        .transformLatest { reason ->
                            AnalysisStatus.paused = reason
                            if (reason != null) {
                                waits += reason.name
                            } else {
                                if (!isWanted()) throw AnalysisDeferredException()
                                val result =
                                    analyzeSong(song.id, urgent, full, partial, waits, publish) {
                                        if (!isWanted()) throw AnalysisDeferredException()
                                        source(song, urgent)
                                    }
                                emit(result)
                            }
                        }.first()
                } finally {
                    AnalysisStatus.active = null
                    AnalysisStatus.paused = null
                }
            }
        },
        store = { dao.upsert(it) },
        onError = { song, error -> Logger.w(TAG, "Analysis of ${song.id} failed", error) },
        onFailed = { AnalysisStatus.waiting[it.id] = AnalysisWait.FAILED },
        onAbandoned = { AnalysisStatus.waiting.remove(it.id) },
        localSources =
            merge(
                DirectPlaybackCache.completions.map { setOf(it) },
                flow {
                    var previous = emptySet<String>()
                    localAudio.collect { ids ->
                        val current = ids.toSet()
                        if (current != previous) emit(current - previous)
                        previous = current
                    }
                },
            ),
        upNext =
            queue.map { state ->
                val index = state.currentIndex
                if (index < 0) return@map emptyList()
                (index..index + 1).mapNotNull {
                    state.entries
                        .getOrNull(it)
                        ?.song
                        ?.id
                }
            },
        retry = merge(componentsState.filter { it == AutomixComponentsState.READY }, automixDownloadsAvailable()),
    )

    private suspend fun analyzeSong(
        songId: String,
        urgent: Boolean,
        full: Boolean,
        partial: SongAnalysisEntity?,
        waits: MutableSet<String>,
        publish: suspend (SongAnalysisEntity) -> Unit,
        source: suspend () -> File?,
    ): SongAnalysisEntity? =
        withContext(Dispatchers.IO) {
            val platform = platform ?: return@withContext null
            val job = coroutineContext.job
            var waited = 0L

            fun activeTime() = System.nanoTime() - waited

            fun cancelled(): Boolean {
                while (job.isActive && playbackPreparations.get() != 0) {
                    val start = System.nanoTime()
                    waits += "playback"
                    Thread.sleep(PLAYBACK_YIELD_POLL_MS)
                    waited += System.nanoTime() - start
                }
                return !job.isActive
            }

            fun defer(): Nothing {
                val components = componentsState.value
                when {
                    components == AutomixComponentsState.FAILED -> {
                        AnalysisStatus.waiting[songId] = AnalysisWait.FAILED
                    }

                    // Without approval the user must start the download from the playlist menu.
                    (components == AutomixComponentsState.NOT_INSTALLED && waitingForNetwork) ||
                        (components == AutomixComponentsState.READY && !automixCanDownload()) -> {
                        AnalysisStatus.waiting[songId] = AnalysisWait.WIFI
                    }
                }
                throw AnalysisDeferredException()
            }

            if (cancelled()) throw CancellationException()
            if (componentsState.value == AutomixComponentsState.NOT_INSTALLED) installMissing()
            if (componentsState.value != AutomixComponentsState.READY) defer()
            val engine = engine() ?: defer()
            val generation = AutomixCache.generation
            val directory = File(platform.workDirectory, "analysis").apply { mkdirs() }
            val saved = File(directory, songId.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".mono")
            val resumed = saved.isFile
            val sourceStart = activeTime()
            val file = if (resumed) null else source()
            if (!resumed && file == null) {
                if (!automixCanDownload()) defer()
                return@withContext null
            }
            val previous = partial?.takeIf { resumed }
            val threads = if (urgent) platform.urgentThreads else MODEL_THREADS
            val affinity = if (urgent) platform.urgentAffinity else ""
            val restore = if (urgent) null else platform.enterBackground()
            try {
                val started = activeTime()
                val mono = if (file == null) readMono(saved) else decodeAutomixMono(file, urgent, ::cancelled)
                if (mono.size < 3 * AUTOMIX_ANALYSIS_SAMPLE_RATE) {
                    // A truncated checkpoint says nothing about the original song.
                    if (resumed) throw IOException("Incomplete analysis audio")
                    throw UnsupportedMixSongException()
                }
                val decoded = activeTime()
                // Save only interrupted or unfinished work. A completed full pass needs no PCM on disk.
                var finished = false
                try {
                    val pulse =
                        try {
                            engine.analyze(mono, quick = !full, threads, affinity, ::cancelled)
                        } catch (error: LinkageError) {
                            // On desktop the native library is loaded on the first inference.
                            componentFailed(platform, error)
                            defer()
                        } catch (error: UnreadableModelException) {
                            componentFailed(platform, error, modelArtifact)
                            defer()
                        }
                    val analyzed = activeTime()
                    val row =
                        SongAnalysisEntity(
                            songId = songId,
                            bpm = pulse.bpm,
                            tempoConfidence = pulse.confidence,
                            keyName = null,
                            keyConfidence = 0.0,
                            beatsJson = Json.encodeToString(pulse.beats),
                            downbeatsJson = Json.encodeToString(pulse.downbeats),
                            detectorId = pulse.detectorId,
                            analyzedAt = System.currentTimeMillis(),
                            waveform = previous?.waveform ?: loudnessEnvelope(mono, AUTOMIX_ANALYSIS_SAMPLE_RATE),
                        )
                    if (row.isPartial) publish(row)
                    val ready = activeTime()
                    val key =
                        try {
                            previous?.keyName?.let { it to previous.keyConfidence }
                                ?: detectKey(mono, AUTOMIX_ANALYSIS_SAMPLE_RATE, ::cancelled)
                        } catch (error: Exception) {
                            if (error is MixCancelledException || error is CancellationException) throw error
                            Logger.w(TAG, "Key detection failed for $songId", error)
                            null
                        }
                    val keyed = activeTime()
                    finished = !row.isPartial
                    val step = if (finished) "full" else "edges"
                    Logger.d(
                        TAG,
                        "Analyzed $songId $step urgent=$urgent resumed=$resumed threads=$threads blocks=${engine.modelBlocks} " +
                            "priority=${if (urgent) "normal" else "background"} affinity=${affinity.ifEmpty { "os" }} " +
                            "source ${(started - sourceStart) / 1_000_000} ms, decode ${(decoded - started) / 1_000_000} ms, " +
                            "model ${(analyzed - decoded) / 1_000_000} ms, " +
                            "ready ${(ready - started) / 1_000_000} ms, key ${(keyed - ready) / 1_000_000} ms, playbackWait=${waited / 1_000_000} ms, waitedFor=$waits",
                    )
                    row.copy(keyName = key?.first, keyConfidence = key?.second ?: 0.0)
                } finally {
                    if (finished) {
                        saved.delete()
                    } else if (!resumed) {
                        saveAnalysisAudio(saved, mono, generation)
                    }
                }
            } catch (error: UnsupportedMixSongException) {
                throw error
            } catch (error: MixCancelledException) {
                throw CancellationException("Song analysis cancelled", error)
            } catch (error: CancellationException) {
                throw error
            } catch (error: AnalysisDeferredException) {
                throw error
            } catch (error: Throwable) {
                saved.delete()
                Logger.w(TAG, "Analysis of $songId failed", error)
                null
            } finally {
                restore?.invoke()
            }
        }

    private fun saveAnalysisAudio(
        file: File,
        mono: FloatArray,
        generation: Long,
    ) {
        val temp = File(file.path + ".tmp")
        try {
            writeMono(temp, mono)
            if (AutomixCache.publish(temp, file, generation)) {
                AutomixCache
                    .audioFiles(file.parentFile ?: return)
                    .sortedByDescending(File::lastModified)
                    .drop(3)
                    .forEach(File::delete)
            }
        } catch (error: IOException) {
            Logger.w(TAG, "Could not save analysis audio", error)
        } finally {
            temp.delete()
        }
    }

    /** The song as Auto sees it: its stored analysis, else what this window's audio shows. */
    private fun DecodedAutomixTrack.mixSong(analysis: SongAnalysisEntity?): MixSong =
        if (analysis?.waveform != null) {
            analysis.toMixSong(0.0)
        } else {
            MixSong(
                durationSeconds = startSeconds + pcm.durationSeconds,
                envelope = mono22050?.let { loudnessEnvelope(it, AUTOMIX_ANALYSIS_SAMPLE_RATE) },
                envelopeStartSeconds = startSeconds,
            )
        }

    /** One window of a song, decoded, reusing whatever an earlier run left behind. */
    private fun windowTrack(
        workDirectory: File,
        id: String,
        source: File,
        rate: Int,
        unplanned: AutomixWindow,
        span: ClosedFloatingPointRange<Double>?,
        isCancelled: () -> Boolean,
    ): DecodedAutomixTrack {
        if (isCancelled()) throw MixCancelledException()
        val song = id.replace(Regex("[^A-Za-z0-9._-]"), "_")

        // Match the actual span, not its padding: even a move across a grid boundary can reuse the same PCM.
        fun covers(
            start: Double,
            end: Double,
        ) = span != null && start <= span.start && end > span.endInclusive + AUTOMIX_HANDOFF_TOLERANCE_MS / 1000.0

        if (span != null) {
            val preview = synchronized(previews) { previews[source] }
            if (preview != null) {
                val (track, window) = preview
                if (rate == track.pcm.sampleRate && covers(track.startSeconds, track.startSeconds + window.seconds)) {
                    val pcm = runCatching { FileStereoPcm(track.pcm.file, track.pcm.sampleRate) }.getOrNull()
                    if (pcm != null) return DecodedAutomixTrack(pcm, null, track.startSeconds)
                }
            }
        }

        for (file in workDirectory.listFiles().orEmpty()) {
            if (file.extension != "f32" || !file.name.startsWith("$song.")) continue
            val parts = file.nameWithoutExtension.split('@')
            if (parts.size != 3 || parts[0].substringBeforeLast('.') != song) continue
            val existingRate = parts[1].toIntOrNull() ?: continue
            if (existingRate <= 0 || existingRate != rate) continue
            val start = (parts[2].toLongOrNull() ?: continue) / 1000.0
            val duration = file.length() / (existingRate * 8.0)
            if (duration < 1.0) continue
            val tag = parts[0].substringAfterLast('.')
            if (span == null) {
                if (tag != unplanned.tag || !monoSibling(file).isFile) continue
            } else {
                // A decode that hit EOF still covers a release which will be clipped to that EOF.
                val end = if (tag == "eof" || tag == "tail") Double.MAX_VALUE else start + duration
                if (!covers(start, end)) continue
            }
            val mono = if (span == null) readMono(monoSibling(file)) else null
            return DecodedAutomixTrack(FileStereoPcm(file, existingRate), mono, start)
        }

        val window =
            if (span == null) {
                unplanned
            } else {
                val from = (floor(span.start) - 1).coerceAtLeast(0.0)
                AutomixWindow(false, ceil(span.endInclusive) + 1 - from, from)
            }
        val staging = File(workDirectory, "$song.decoding")
        try {
            val result = decodeAutomixTrack(source, rate, staging, withAnalysisAudio = span == null, window, isCancelled)
            result.pcm.close()
            check(result.pcm.frameCount >= result.pcm.sampleRate) { "Decoded almost no audio from $id" }
            val tag =
                when {
                    span == null -> window.tag
                    result.pcm.durationSeconds < window.seconds - 0.05 -> "eof"
                    else -> "blend"
                }
            val target = File(workDirectory, "$song.$tag@${result.pcm.sampleRate}@${(result.startSeconds * 1000).roundToLong()}.f32")
            check(staging.renameTo(target)) { "Couldn't cache decoded audio for $id" }
            result.mono22050?.let { writeMono(monoSibling(target), it) }
            return DecodedAutomixTrack(FileStereoPcm(target, result.pcm.sampleRate), result.mono22050, result.startSeconds)
        } finally {
            staging.delete()
        }
    }

    /**
     * Drops stale renders and partial decodes and keeps the newest windows for the songs coming up.
     * Only called under [workLock], so every partial decode it finds is abandoned.
     */
    private fun trimWorkDirectory(
        workDirectory: File,
        keep: Set<File>,
    ) {
        val files = AutomixCache.audioFiles(workDirectory)
        files
            .filter {
                ((it.name.startsWith("mix-") && it.extension == "pcm") || it.name.endsWith(".decoding")) && it !in keep &&
                    it != latestMix?.second?.mixFile
            }.forEach { AutomixCache.deleteIfIdle(it) }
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
    // An interrupted song can be ten minutes long. Keep the extra allocation bounded.
    val bytes = ByteArray(64 * 1024)
    val floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    file.outputStream().use { output ->
        for (offset in samples.indices step floats.capacity()) {
            val count = minOf(floats.capacity(), samples.size - offset)
            floats.clear()
            floats.put(samples, offset, count)
            output.write(bytes, 0, count * 4)
        }
    }
}

private fun readMono(file: File): FloatArray {
    val samples = FloatArray((file.length() / 4).toInt())
    val bytes = ByteArray(64 * 1024)
    val floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    DataInputStream(file.inputStream()).use { input ->
        for (offset in samples.indices step floats.capacity()) {
            val count = minOf(floats.capacity(), samples.size - offset)
            input.readFully(bytes, 0, count * 4)
            floats.clear()
            floats.get(samples, offset, count)
        }
    }
    return samples
}
