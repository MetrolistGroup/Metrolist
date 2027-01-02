package com.metrolist.shared.playback

import androidx.compose.runtime.snapshotFlow
import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.db.entities.isPartial
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.settings.MixedPlaylists
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlin.concurrent.Volatile

// Whole-song analysis holds the decoded audio in memory. Skip longer or unknown-length songs.
internal const val MAX_ANALYZED_SECONDS = 10 * 60L

/** Long enough to fade in and out, analyzed or not. */
internal val SongItem.canMix get() = !isPodcast && (duration ?: 0L) >= 3L

internal val SongItem.canAnalyzeMix get() = canMix && !isLocal && duration!! <= MAX_ANALYZED_SECONDS

/** A song that never gets an analysis, but is long enough to fade in and out without one. */
internal val SongItem.fadesWithoutAnalysis get() = canMix && !canAnalyzeMix

/** A song that can be analyzed later, once what it is waiting for is there. */
class AnalysisDeferredException : Exception()

class UnsupportedMixSongException : Exception()

/**
 * One analysis at a time: the playing song, the next one and an edited pair. While [analyzeAhead] allows it, the rest of the
 * playlist follows in order.
 */
class MixingAnalysisQueue(
    scope: CoroutineScope,
    private val fullAnalysisHasVocals: suspend (String) -> Boolean?,
    private val analyze: suspend (
        song: SongItem,
        urgent: Boolean,
        full: Boolean,
        vocalsOnly: Boolean,
        isWanted: () -> Boolean,
        publish: suspend (SongAnalysisEntity) -> Unit,
    ) -> SongAnalysisEntity?,
    private val store: suspend (SongAnalysisEntity) -> Unit,
    retry: Flow<*>,
    upNext: Flow<List<String>>,
    private val isWanted: (playlistId: String) -> Boolean = MixedPlaylists::isMixed,
    private val onError: (SongItem, Throwable) -> Unit = { _, _ -> },
    private val onFailed: (SongItem) -> Unit = {},
    private val onAbandoned: (SongItem) -> Unit = {},
    localSources: Flow<Set<String>> = emptyFlow(),
    analyzeAhead: Flow<Boolean> = flowOf(true),
) {
    private class Entry(
        val song: SongItem,
    ) {
        // The analysis task rechecks the current owners when a paused download resumes.
        @Volatile var playlists = emptySet<String>()
        var partial = false
        var needsVocals = false
        var deferred = false
        var retryGeneration = 0
        var backingOff = false
        var failures = 0
        val waiters = mutableMapOf<String, CompletableJob>()
        val runnable get() = !deferred && !backingOff

        fun retry() {
            retryGeneration++
            deferred = false
        }

        fun waiter(
            playlistId: String,
            parent: Job,
        ): Job? {
            if (partial || playlistId !in playlists) return null
            return waiters.getOrPut(playlistId) { Job(parent) }
        }

        fun complete() {
            waiters.values.forEach { it.complete() }
        }
    }

    private enum class Outcome { DONE, PARTIAL, MISSING_VOCALS, VOCALS_PENDING, DEFERRED, FAILED, UNSUPPORTED }

    // Only the worker mutates the queue, even while the decoder runs or a download waits.
    private val requests = Channel<() -> Unit>(Channel.UNLIMITED)
    private val pending = linkedMapOf<String, Entry>()
    private val done = mutableSetOf<String>()
    private val unavailable = mutableSetOf<String>()
    private var priority = emptyList<String>()
    private var focused = emptyList<String>()
    private var ahead = false

    init {
        scope.launch {
            retry.collect { requests.send { pending.values.forEach { it.retry() } } }
        }
        scope.launch {
            localSources.collect { ids -> requests.send { ids.forEach { pending[it]?.retry() } } }
        }
        scope.launch {
            snapshotFlow { Settings.shared.mixedPlaylistsJson }.collect { requests.send { prune() } }
        }
        scope.launch {
            upNext.map { it.take(2) }.distinctUntilChanged().collect { ids ->
                requests.send {
                    priority = ids
                    // Now worth a download, which it was not while it only waited in the playlist.
                    ids.forEach { pending[it]?.retry() }
                }
            }
        }
        scope.launch {
            analyzeAhead.distinctUntilChanged().collect { requests.send { ahead = it } }
        }
    }

    private fun prune() {
        val removed = pending.values.flatMapTo(mutableSetOf()) { it.playlists }.filterNot(isWanted)
        if (removed.isEmpty()) return
        pending.values.removeAll { entry ->
            entry.playlists -= removed
            removed.forEach { entry.waiters.remove(it)?.complete() }
            if (entry.playlists.isEmpty()) onAbandoned(entry.song)
            entry.playlists.isEmpty()
        }
    }

    private fun urgent() = (priority + focused).firstNotNullOfOrNull { id -> pending[id]?.takeIf { it.runnable && !it.partial } }

    // A Custom blend can start anywhere, so an edited pair needs the beats of the whole song and not only of its ends.
    private fun edited() = focused.firstNotNullOfOrNull { id -> pending[id]?.takeIf { it.runnable && it.partial } }

    // Finish the pair first, while its decoded audio is still cached.
    private fun nextAhead() =
        priority.firstNotNullOfOrNull { id -> pending[id]?.takeIf { it.runnable } } ?: pending.values.firstOrNull { it.runnable }

    // Even with ahead analysis disabled, the playing pair can use vocals from cached audio.
    private fun vocalRetry() = priority.firstNotNullOfOrNull { id -> pending[id]?.takeIf { it.runnable && it.needsVocals } }

    private val worker =
        scope.launch {
            while (isActive) {
                while (true) (requests.tryReceive().getOrNull() ?: break).invoke()
                val quick = urgent()
                val first = quick ?: edited()
                val retryVocals = first == null && !ahead
                val entry = first ?: if (retryVocals) vocalRetry() else nextAhead()
                if (entry == null) {
                    requests.receive().invoke()
                    continue
                }
                val id = entry.song.id
                if (entry.playlists.none(isWanted)) {
                    prune()
                    continue
                }
                val generation = entry.retryGeneration

                fun preempted(): Boolean {
                    if ((urgent() ?: edited()) !== first) return true
                    if (retryVocals) return ahead || vocalRetry() !== entry
                    return first == null && !ahead
                }

                val task = async { runAnalysis(entry, urgent = first != null, full = quick == null && !retryVocals) }
                while (!task.isCompleted) {
                    select<Unit> {
                        task.onJoin {}
                        requests.onReceive { it() }
                    }
                    if (pending[id] !== entry || preempted()) task.cancelAndJoin()
                }
                if (pending[id] !== entry) continue
                if (task.isCancelled && preempted()) continue
                val outcome = if (task.isCancelled) Outcome.FAILED else task.await()
                // Refresh an edited pair as soon as the full grid arrives, even if vocals have to wait.
                if (entry.partial && id in focused && (outcome == Outcome.DONE || outcome == Outcome.VOCALS_PENDING)) {
                    MixingTransitionChanges.notifyAnalyzed(id)
                }
                when (outcome) {
                    Outcome.DONE -> {
                        pending.remove(id)
                        done += id
                    }

                    Outcome.PARTIAL, Outcome.MISSING_VOCALS, Outcome.VOCALS_PENDING -> {
                        entry.partial = true
                        entry.needsVocals = outcome != Outcome.PARTIAL
                        entry.deferred = outcome == Outcome.VOCALS_PENDING && generation == entry.retryGeneration
                        entry.failures = 0
                    }

                    Outcome.DEFERRED -> {
                        // A local copy, network or model may have arrived during this attempt.
                        if (generation != entry.retryGeneration) continue
                        entry.deferred = true
                        continue
                    }

                    Outcome.FAILED, Outcome.UNSUPPORTED -> {
                        if (outcome == Outcome.FAILED && ++entry.failures < 3) {
                            entry.backingOff = true
                            launch {
                                delay(if (entry.failures == 1) 2_000L else 8_000L)
                                requests.send { entry.backingOff = false }
                            }
                            continue
                        }
                        pending.remove(id)
                        unavailable += id
                        if (outcome == Outcome.FAILED) {
                            launch {
                                delay(30_000L)
                                requests.send { unavailable -= id }
                            }
                        }
                        onFailed(entry.song)
                    }
                }
                entry.complete()
                entry.waiters.clear()
            }
        }

    private suspend fun runAnalysis(
        entry: Entry,
        urgent: Boolean,
        full: Boolean,
    ): Outcome {
        val song = entry.song
        var vocalsOnly = false
        try {
            val hasVocals = fullAnalysisHasVocals(song.id)
            if (hasVocals == true) return Outcome.DONE
            // A null result means the song still needs a full beat grid.
            vocalsOnly = hasVocals == false || (!full && entry.partial)
            if (vocalsOnly && !entry.partial) return Outcome.MISSING_VOCALS
            val analysis =
                analyze(song, urgent && !vocalsOnly, full, vocalsOnly, { entry.playlists.any(isWanted) }) { pulse ->
                    store(pulse)
                    // Let playback render as soon as both grids exist, even if key detection is still running.
                    requests.send { entry.complete() }
                } ?: return if (vocalsOnly) Outcome.DEFERRED else Outcome.FAILED
            if (vocalsOnly && analysis.vocals == null) return Outcome.DEFERRED
            store(analysis)
            return when {
                !full && analysis.isPartial -> if (analysis.vocals == null) Outcome.MISSING_VOCALS else Outcome.PARTIAL
                analysis.vocals == null -> Outcome.VOCALS_PENDING
                else -> Outcome.DONE
            }
        } catch (_: AnalysisDeferredException) {
            return Outcome.DEFERRED
        } catch (_: UnsupportedMixSongException) {
            return if (vocalsOnly) Outcome.DEFERRED else Outcome.UNSUPPORTED
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            onError(song, error)
            return if (vocalsOnly) Outcome.DEFERRED else Outcome.FAILED
        }
    }

    private fun add(
        playlistId: String,
        songs: List<SongItem>,
    ) {
        if (!isWanted(playlistId)) return
        for (song in songs) {
            if (song.id in done || song.id in unavailable || !song.canAnalyzeMix) continue
            val entry = pending.getOrPut(song.id) { Entry(song) }
            entry.playlists += playlistId
            entry.retry()
        }
    }

    fun enqueue(
        playlistId: String,
        songs: List<SongItem>,
    ) {
        requests.trySend { add(playlistId, songs) }
    }

    /** Analyzes the pair open in the transition editor first, and to the end unless [unfocus] is called. */
    fun focus(
        playlistId: String,
        songs: List<SongItem>,
    ) {
        requests.trySend {
            add(playlistId, songs)
            focused = songs.map { it.id }
        }
    }

    /** The editor closed without a Custom transition, so its pair is an ordinary one again. */
    fun unfocus(songs: List<SongItem>) {
        val ids = songs.map { it.id }
        // Another pair may already be open.
        requests.trySend { if (focused == ids) focused = emptyList() }
    }

    /** Keep the gapless preload while waiting for usable rows, including across network changes. Cancelling playback leaves the playlist request intact. */
    suspend fun enqueueAndAwait(
        playlistId: String,
        songs: List<SongItem>,
    ) {
        val added = CompletableDeferred<List<Job>>(worker)
        requests.send {
            add(playlistId, songs)
            added.complete(songs.mapNotNull { pending[it.id]?.waiter(playlistId, worker) })
        }
        added.await().joinAll()
    }
}
