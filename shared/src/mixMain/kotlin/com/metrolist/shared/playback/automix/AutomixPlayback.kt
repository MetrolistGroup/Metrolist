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
import com.metrolist.shared.playback.loudnessEnvelope
import com.metrolist.shared.playback.normalizationGain
import com.metrolist.shared.playback.toMixSong
import com.metrolist.shared.state.keepLastOnDatabaseFailure
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.atomicfu.atomic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.metrolist.beatweave.MixCancelledException
import kotlin.math.roundToLong
import kotlin.time.Clock
import kotlin.time.TimeSource

private const val TAG = "Automix"

/** An armed splice must be in place this long before the mix starts. */
const val AUTOMIX_ARM_LEAD_MS = 1_000L

/** Allow the player time to replace the plain preload before the splice deadline. */
const val AUTOMIX_REPLACE_LEAD_MS = 1_500L

/** A mix ending closer than this to the track's end needs no early handoff. */
const val AUTOMIX_HANDOFF_TOLERANCE_MS = 500L
private const val PLAYBACK_YIELD_POLL_MS = 100L

/** What analysis and rendering need from the platform. */
internal class AutomixPlatform(
    /** Why the pair that plays next, or a background song, should wait now; null when it can run. */
    val pauseReason: (urgent: Boolean) -> Flow<AnalysisWait?> = { flowOf(null) },
    /** Whether to analyze songs that nothing is waiting for yet. */
    val analyzeAhead: Flow<Boolean> = flowOf(true),
    /** Lowers the calling thread's priority; the returned function restores it. */
    val enterBackground: () -> () -> Unit = { {} },
)

/** A part of a song: [seconds] of it from [startSeconds], or up to its end when [startSeconds] is null. */
internal class AutomixWindow(
    val startSeconds: Double?,
    val seconds: Double,
) {
    val fromEnd get() = startSeconds == null

    companion object {
        // Where the outro and the intro are looked for in songs without an analysis.
        val TAIL = AutomixWindow(null, seconds = 89.0)
        val HEAD = AutomixWindow(0.0, seconds = 100.0)

        /** What [span] needs, with [margin] seconds on either side. */
        fun around(
            span: ClosedFloatingPointRange<Double>,
            margin: Double,
        ): AutomixWindow {
            val start = (span.start - margin).coerceAtLeast(0.0)
            return AutomixWindow(start, span.endInclusive + margin - start)
        }
    }
}

actual object Automix {
    private val platform by lazy { automixPlatform() }
    private val engine = AutomixEngine()

    // One render at a time.
    private val renderLock = Mutex()

    /** The last mix and what it was made from. Seeking or saving an unchanged transition asks for the same one again. */
    private var latestMix: Pair<List<Any?>, AutomixTransition>? = null

    // Playback transitions in progress; Mixing's background analysis waits for them so a transition is never prepared too late.
    private val playbackPreparations = atomic(0)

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

    /**
     * Renders the change from [current] to [next] into the playing song's outro. Null keeps the ordinary gapless preload:
     * nothing to blend, no local audio, or a render that finished too late.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun renderForQueue(
        current: PlaybackResource?,
        next: PlaybackResource,
        pair: suspend () -> MixingPair?,
        outgoingFile: suspend (PlaybackResource) -> MixFile?,
        incomingFile: suspend () -> MixFile?,
        playbackPosition: StateFlow<Long>,
        positionMs: () -> Long,
        isCurrent: () -> Boolean,
        lead: Long,
        outputSampleRate: () -> Int?,
        incomingGain: Float = next.normalizationGain() / current.normalizationGain(),
    ): AutomixTransition? {
        fun skip(reason: String): AutomixTransition? {
            Logger.d(TAG, "Mix skipped for ${next.videoId}: $reason")
            return null
        }
        val pauseReason = platform?.pauseReason ?: return skip("unsupported device")
        if (current == null) return skip("nothing playing")
        if (current.hasVideo || current.isLive || next.isLive) return skip("video or live playback")
        try {
            val songs = pair()
            if (songs?.spec?.preset?.isNone == true) return skip("no transition set for this pair")
            if (!isCurrent()) return skip("queue changed")
            val outgoing = outgoingFile(current) ?: return skip("no local audio for current song")
            val incoming = incomingFile() ?: return skip("no local audio for next song")
            if (!isCurrent()) return skip("queue changed")
            val sampleRate = outputSampleRate() ?: return skip("no active output")
            val (planned, timing) =
                withContext(Dispatchers.Default) {
                    val spec =
                        songs?.spec ?: if (songs?.outgoing?.waveform != null && songs.incoming?.waveform != null) {
                            autoMixSpec(songs.outgoing.toMixSong(0.0), songs.incoming.toMixSong(0.0))
                        } else {
                            null
                        }
                    spec to spec?.let { timingOf(it, songs?.outgoing?.tempo, songs?.incoming?.tempo) }
                }
            val deadline = timing?.let { (it.fadeStart * 1000).roundToLong() - lead } ?: Long.MAX_VALUE

            suspend fun render(): AutomixTransition? =
                withContext(Dispatchers.Default) {
                    Logger.d(TAG, "Preparing ${current.videoId} -> ${next.videoId}")
                    renderLock.withLock {
                        val job = coroutineContext.job
                        holdingAnalysis {
                            prepareTransition(
                                outgoing,
                                incoming,
                                incomingGain,
                                sampleRate,
                                { !job.isActive },
                                songs,
                                planned,
                                timing,
                            )
                        }
                    }
                }

            // Seeking back can make a late blend playable again.
            val transition =
                playbackPosition
                    .combine(pauseReason(true)) { position, reason -> position < deadline && reason == null }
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
        outgoingFile: MixFile,
        incomingFile: MixFile,
        incomingGain: Float,
        outputSampleRate: Int,
        isCancelled: () -> Boolean,
        pair: MixingPair?,
        planned: MixingTransitionSpec?,
        timing: Timing?,
    ): AutomixTransition? {
        val started = TimeSource.Monotonic.markNow()
        val key =
            listOf(
                outgoingFile,
                incomingFile,
                pair?.outgoing?.analyzedAt,
                pair?.incoming?.analyzedAt,
                incomingGain,
                outputSampleRate,
                planned,
            )
        latestMix?.takeIf { it.first == key }?.let { return it.second }
        try {
            val outgoingWindow = timing?.let { AutomixWindow.around(it.fadeStart..it.handoff, margin = 1.0) } ?: AutomixWindow.TAIL
            val incomingWindow =
                timing?.let { AutomixWindow.around(it.incomingStart..it.incomingSeconds(it.handoff), margin = 1.0) } ?: AutomixWindow.HEAD
            val outgoing = decodeAutomixTrack(outgoingFile, outputSampleRate, outgoingWindow, isCancelled)
            val incoming = decodeAutomixTrack(incomingFile, outputSampleRate, incomingWindow, isCancelled)
            val spec = planned ?: autoMixSpec(outgoing.mixSong(pair?.outgoing), incoming.mixSong(pair?.incoming))
            val transition =
                engine.renderTransition(
                    spec,
                    outgoing,
                    incoming,
                    incomingGain,
                    isCancelled,
                    pair?.outgoing?.tempo,
                    pair?.incoming?.tempo,
                ) ?: return null
            if (isCancelled()) throw MixCancelledException()
            latestMix = key to transition
            Logger.d(
                TAG,
                "Mixed in ${started.elapsedNow().inWholeMilliseconds} ms: ${transition.fadeStartMs}..${transition.fadeEndMs} ms, " +
                    "next resumes at ${transition.nextStartMs} ms",
            )
            return transition
        } catch (error: MixCancelledException) {
            throw CancellationException("Automix preparation cancelled", error)
        }
    }

    /** Playback and the playlist share one worker, including its download and the two passes of a song. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun analysisQueue(
        scope: CoroutineScope,
        dao: DatabaseDao,
        queue: StateFlow<MusicQueueState>,
        localAudio: Flow<Collection<String>> = dao.cachedAudioIds().keepLastOnDatabaseFailure(),
        source: suspend (SongItem, Boolean) -> MixFile?,
    ) = MixingAnalysisQueue(
        scope = scope,
        fullAnalysisHasVocals = dao::fullAnalysisHasVocals,
        analyze = analyze@{ song, urgent, full, vocalsOnly, isWanted, publish ->
            val device = platform ?: return@analyze null
            val saved = dao.songAnalysis(song.id)?.takeIf { it.isPartial || it.waveform != null }
            if (vocalsOnly && saved == null) throw AnalysisDeferredException()
            if (vocalsOnly && saved?.vocals != null) return@analyze saved
            if (!full && !vocalsOnly && saved != null) {
                saved
            } else {
                // A heat change also interrupts a pending download or native inference.
                AnalysisStatus.waiting.remove(song.id)
                AnalysisStatus.active = song.id
                try {
                    device
                        .pauseReason(urgent)
                        .distinctUntilChanged()
                        .transformLatest { reason ->
                            AnalysisStatus.paused = reason
                            if (reason != null) return@transformLatest
                            if (!isWanted()) throw AnalysisDeferredException()
                            val result =
                                analyzeSong(song.id, urgent, full, vocalsOnly, saved, publish) {
                                    if (!isWanted()) throw AnalysisDeferredException()
                                    source(song, urgent)
                                }
                            emit(result)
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
                mixCompletions.map { setOf(it) },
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
                val current = state.entries.getOrNull(index)?.song ?: return@map emptyList()
                // Repeat-all can enqueue the first song as the last one's partner.
                val next =
                    state.entries.getOrNull(index + 1)
                        ?: state.entries.firstOrNull()?.takeIf { current.queuePlaylist?.mixingOrigin != null }
                listOfNotNull(current.id, next?.song?.id)
            },
        retry = automixDownloadsAvailable(),
        analyzeAhead = platform?.analyzeAhead ?: flowOf(false),
    )

    private suspend fun analyzeSong(
        songId: String,
        urgent: Boolean,
        full: Boolean,
        vocalsOnly: Boolean,
        saved: SongAnalysisEntity?,
        publish: suspend (SongAnalysisEntity) -> Unit,
        source: suspend () -> MixFile?,
    ): SongAnalysisEntity? =
        withContext(mixIoDispatcher) {
            val platform = platform ?: return@withContext null
            val job = coroutineContext.job

            fun cancelled(): Boolean {
                while (job.isActive && playbackPreparations.value != 0) waitForMix(PLAYBACK_YIELD_POLL_MS)
                return !job.isActive
            }

            if (cancelled()) throw CancellationException()
            val file = source()
            if (file == null) {
                // Songs nothing is waiting for are never downloaded, only analyzed once they are cached.
                if (!urgent) throw AnalysisDeferredException()
                if (automixCanDownload()) return@withContext null
                AnalysisStatus.waiting[songId] = AnalysisWait.WIFI
                throw AnalysisDeferredException()
            }
            val model = if (vocalsOnly) loadVocalModel() ?: throw AnalysisDeferredException() else null
            val restore = if (urgent) null else platform.enterBackground()
            try {
                val started = TimeSource.Monotonic.markNow()
                val mono = decodeAutomixMono(file, urgent, ::cancelled)
                if (mono.size < 3 * AUTOMIX_ANALYSIS_SAMPLE_RATE) throw UnsupportedMixSongException()
                if (model != null && saved != null) {
                    val vocals = model.analyzeVocals(mono) { if (cancelled()) throw MixCancelledException() }
                    if (vocals.size != saved.waveform?.size) return@withContext null
                    return@withContext saved.copy(vocals = vocals, analyzedAt = Clock.System.now().toEpochMilliseconds())
                }
                val waveform =
                    saved?.waveform ?: loudnessEnvelope(mono.size, AUTOMIX_ANALYSIS_SAMPLE_RATE) { mono[it] }

                fun rowOf(pulse: TransitionPulse) =
                    SongAnalysisEntity(
                        songId = songId,
                        bpm = pulse.bpm,
                        tempoConfidence = pulse.confidence,
                        keyName = null,
                        keyConfidence = 0.0,
                        beatsJson = Json.encodeToString(pulse.beats),
                        downbeatsJson = Json.encodeToString(pulse.downbeats),
                        detectorId = pulse.detectorId,
                        analyzedAt = Clock.System.now().toEpochMilliseconds(),
                        waveform = waveform,
                        vocals = pulse.vocals ?: saved?.vocals,
                    )
                val edges = if (full) null else engine.analyzeEdges(mono, ::cancelled)?.let(::rowOf)
                if (edges?.isPartial == true) publish(edges)
                val key =
                    try {
                        saved?.keyName?.let { it to saved.keyConfidence }
                            ?: detectKey(mono, AUTOMIX_ANALYSIS_SAMPLE_RATE, ::cancelled)
                    } catch (error: Exception) {
                        if (error is MixCancelledException || error is CancellationException) throw error
                        Logger.w(TAG, "Key detection failed for $songId", error)
                        null
                    }
                // Last, because it takes the samples out of the smaller buffer the other steps read.
                val row = edges ?: rowOf(engine.analyzeWhole(mono.drain(), ::cancelled))
                Logger
                    .d(
                        TAG,
                        "Analyzed $songId ${if (row.isPartial) "edges" else "full"} in ${started.elapsedNow().inWholeMilliseconds} ms, urgent=$urgent",
                    )
                row.copy(keyName = key?.first, keyConfidence = key?.second ?: 0.0)
            } catch (error: AnalysisDeferredException) {
                AnalysisStatus.waiting[songId] = AnalysisWait.WIFI
                throw error
            } catch (error: MixCancelledException) {
                throw CancellationException("Song analysis cancelled", error)
            } catch (error: Throwable) {
                if (error is UnsupportedMixSongException || error is CancellationException) throw error
                Logger.w(TAG, "Analysis of $songId failed", error)
                null
            } finally {
                restore?.invoke()
            }
        }

    /** The song as Auto sees it: its stored analysis, else what its decoded part shows. */
    private fun SongPcm.mixSong(analysis: SongAnalysisEntity?): MixSong =
        if (analysis?.waveform != null) {
            analysis.toMixSong(0.0)
        } else {
            MixSong(
                durationSeconds = endFrame.toDouble() / sampleRate,
                envelope = loudness(),
                envelopeStartSeconds = startFrame.toDouble() / sampleRate,
            )
        }
}
