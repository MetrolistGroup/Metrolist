package com.metrolist.shared.playback

import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.db.entities.isPartial
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.settings.MixedPlaylists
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

// Whole-song analysis holds the decoded audio in memory. Skip longer or unknown-length songs.
private const val MAX_ANALYZED_SECONDS = 10 * 60L

internal val SongItem.canAnalyzeMix get() = !isLocal && !isPodcast && (duration ?: Long.MAX_VALUE) <= MAX_ANALYZED_SECONDS

/** A song that can be analyzed later, once what it is waiting for is there. */
class AnalysisDeferredException : Exception()

/** One analysis at a time. The playing song and the next one preempt work in playlist order. */
class MixingAnalysisQueue(
    scope: CoroutineScope,
    private val isAnalyzed: suspend (String) -> Boolean,
    private val analyze: suspend (song: SongItem, urgent: Boolean, publish: suspend (SongAnalysisEntity) -> Unit) -> SongAnalysisEntity?,
    private val store: suspend (SongAnalysisEntity) -> Unit,
    retry: Flow<*>,
    upNext: Flow<List<String>>,
    private val isWanted: (playlistId: String) -> Boolean = MixedPlaylists::isMixed,
    private val onError: (SongItem, Throwable) -> Unit = { _, _ -> },
    private val onFailed: (SongItem) -> Unit = {},
) {
    private class Entry(
        val song: SongItem,
    ) {
        val playlists = mutableSetOf<String>()
        var partial = false
        var deferred = false
        var backingOff = false
        var failures = 0
        var ready: CompletableJob? = null
        val runnable get() = !deferred && !backingOff

        fun waiter(parent: Job): Job? {
            if (partial) return null
            return ready ?: Job(parent).also { ready = it }
        }
    }

    private enum class Outcome { DONE, PARTIAL, DEFERRED, FAILED }

    // Only the worker mutates the queue, even while the decoder runs or a download waits.
    private val requests = Channel<() -> Unit>(Channel.UNLIMITED)
    private val pending = linkedMapOf<String, Entry>()
    private val done = mutableSetOf<String>()
    private var priority = emptyList<String>()
    private var retryGeneration = 0

    init {
        scope.launch {
            retry.collect {
                requests.send {
                    retryGeneration++
                    pending.values.forEach { it.deferred = false }
                }
            }
        }
        scope.launch {
            upNext.map { it.take(2) }.distinctUntilChanged().collect { ids -> requests.send { priority = ids } }
        }
    }

    private fun urgent() = priority.firstNotNullOfOrNull { id -> pending[id]?.takeIf { it.runnable && !it.partial } }

    private val worker =
        scope.launch {
            while (isActive) {
                while (true) (requests.tryReceive().getOrNull() ?: break).invoke()
                val first = urgent()
                // Finish the pair while its PCM and model chunks are still cached.
                val entry =
                    first ?: priority.firstNotNullOfOrNull { pending[it]?.takeIf { it.runnable } }
                        ?: pending.values.firstOrNull { it.runnable }
                if (entry == null) {
                    requests.receive().invoke()
                    continue
                }
                val id = entry.song.id
                if (entry.playlists.none(isWanted)) {
                    pending.remove(id)
                    entry.ready?.complete()
                    continue
                }
                val generation = retryGeneration
                val task = async { runAnalysis(entry.song, first != null) }
                while (!task.isCompleted) {
                    select<Unit> {
                        task.onJoin {}
                        requests.onReceive { it() }
                    }
                    if (urgent() !== first) task.cancelAndJoin()
                }
                if (task.isCancelled) continue
                when (task.await()) {
                    Outcome.DONE -> {
                        done += id
                    }

                    Outcome.PARTIAL -> {
                        entry.partial = true
                        entry.failures = 0
                    }

                    Outcome.DEFERRED -> {
                        // The network or model may already have become available during this attempt.
                        if (generation != retryGeneration) continue
                        entry.deferred = true
                        continue
                    }

                    Outcome.FAILED -> {
                        if (++entry.failures < 3) {
                            entry.backingOff = true
                            launch {
                                delay(if (entry.failures == 1) 2_000L else 8_000L)
                                requests.send { entry.backingOff = false }
                            }
                            continue
                        }
                        done += id
                        onFailed(entry.song)
                    }
                }
                if (id in done) pending.remove(id)
                entry.ready?.complete()
                entry.ready = null
            }
        }

    private suspend fun runAnalysis(
        song: SongItem,
        urgent: Boolean,
    ): Outcome {
        try {
            if (isAnalyzed(song.id)) return Outcome.DONE
            val analysis =
                analyze(song, urgent) { pulse ->
                    store(pulse)
                    // Let playback render as soon as both grids exist, even if key detection is still running.
                    requests.send { pending[song.id]?.ready?.complete() }
                } ?: return Outcome.FAILED
            store(analysis)
            return if (urgent && analysis.isPartial) Outcome.PARTIAL else Outcome.DONE
        } catch (_: AnalysisDeferredException) {
            return Outcome.DEFERRED
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            onError(song, error)
            return Outcome.FAILED
        }
    }

    private fun add(
        playlistId: String,
        songs: List<SongItem>,
    ) {
        for (song in songs) {
            if (song.id in done || !song.canAnalyzeMix) continue
            pending.getOrPut(song.id) { Entry(song) }.playlists += playlistId
        }
    }

    fun enqueue(
        playlistId: String,
        songs: List<SongItem>,
    ) {
        requests.trySend { add(playlistId, songs) }
    }

    /** Keep the gapless preload while waiting for usable rows, including across network changes. Cancelling playback leaves the playlist request intact. */
    suspend fun enqueueAndAwait(
        playlistId: String,
        songs: List<SongItem>,
    ) {
        val added = CompletableDeferred<List<Job>>(worker)
        requests.send {
            add(playlistId, songs)
            added.complete(songs.mapNotNull { pending[it.id]?.waiter(worker) })
        }
        added.await().joinAll()
    }
}
