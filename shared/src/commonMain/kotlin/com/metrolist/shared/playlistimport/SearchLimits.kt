package com.metrolist.shared.playlistimport

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.InnerTubeHttpException
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import com.metrolist.shared.youtube.playback.RequestRetryAfter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private suspend fun waitForRetry(duration: Duration) {
    val offline = withTimeoutOrNull(duration) { PlaybackNetworkStateStore.state.first { !it.connected } }
    if (offline != null) throw ImportException(ImportErrorKey.ResolutionFailed)
}

/** Start short imports promptly, then space out sustained searches. A single success must not erase a recent block. */
private class SearchPacing(
    private val minimum: Duration,
) {
    private val sustained = maxOf(minimum, 950.milliseconds)
    private var interval = minimum
    private var successes = 0
    private var lastStart: TimeMark? = null

    suspend fun awaitStart(recentlyRefused: Boolean) {
        lastStart?.let {
            val elapsed = it.elapsedNow()
            if (!recentlyRefused && elapsed >= 30.seconds) {
                interval = minimum
                successes = 0
            }
            val remaining = interval - elapsed
            if (remaining.isPositive()) waitForRetry(remaining)
        }
        lastStart = TimeSource.Monotonic.markNow()
    }

    fun answered() {
        if (interval == sustained) return
        val recovering = interval > sustained
        val step = if (recovering) 12 else 6
        if (++successes < step) return
        successes = 0
        interval =
            if (recovering) {
                maxOf(sustained, interval - 250.milliseconds)
            } else {
                minOf(sustained, interval + 150.milliseconds)
            }
    }

    fun refused() {
        successes = 0
        interval = maxOf(minimum, (interval * 2).coerceIn(2.seconds, 5.seconds))
    }
}

/**
 * YouTube refuses every search from a network address for several minutes after a burst of them. Searching on only
 * prolongs that, so one refusal pauses all workers, and later imports remember it. Song lookups by ID have their own
 * instance, so that a successful one is not taken for the end of a search block.
 */
internal class SearchLimits(
    private val pauses: List<Duration> = listOf(30.seconds, 1.minutes, 2.minutes, 3.minutes, 4.minutes, 5.minutes),
    minimumInterval: Duration = Duration.ZERO,
) {
    private val gate = Mutex()
    private val single = Mutex()
    private val paceAll = minimumInterval.isPositive()
    private val pacing = SearchPacing(if (paceAll) minimumInterval else 350.milliseconds)

    private var refusals = 0

    @Volatile
    private var lastRefusal: TimeMark? = null

    private var opensAt: TimeMark? = null
    private var revision = 0
    private val recentlyRefused: Boolean get() = lastRefusal?.let { it.elapsedNow() < REFUSAL_MEMORY } == true

    fun forImport(
        paced: Boolean = false,
        onPaused: () -> Unit,
    ) = SearchLimiter(this, onPaused, waitForCooldown = true, paced = paced)

    fun forReview() = SearchLimiter(this, {}, waitForCooldown = false)

    fun forRecovery(countdown: (Int) -> Unit) = SearchLimiter(this, {}, waitForCooldown = true, countdown = countdown)

    private fun pauseLeft(): Duration = opensAt?.let { (-it.elapsedNow()).coerceAtLeast(Duration.ZERO) } ?: Duration.ZERO

    /**
     * Waits out a pause and returns the state that the next request starts from. The pause outlives the import that
     * caused it, so cancelling that one does not let the others search too early.
     */
    suspend fun awaitOpen(
        waitForCooldown: Boolean,
        countdown: ((Int) -> Unit)?,
        onPaused: (Boolean) -> Unit,
    ): Int {
        var waitedFor: Int? = null
        while (true) {
            val (current, remaining) = gate.withLock { revision to pauseLeft() }
            if (current == waitedFor || remaining <= Duration.ZERO) return current
            if (!waitForCooldown || remaining > MAX_IMPORT_RETRY_AFTER) throw ImportException(ImportErrorKey.SearchLimited)
            onPaused(true)
            try {
                if (countdown == null) {
                    waitForRetry(remaining)
                } else {
                    var left = remaining
                    val start = TimeSource.Monotonic.markNow()
                    while (left.isPositive()) {
                        countdown(((left.inWholeMilliseconds.coerceAtLeast(1) - 1) / 1000 + 1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                        val tick = minOf(left, 1.seconds)
                        waitForRetry(tick)
                        left = minOf(left - tick, remaining - start.elapsedNow())
                    }
                }
            } finally {
                countdown?.invoke(0)
                onPaused(false)
            }
            waitedFor = current
        }
    }

    /** Share the minimum start interval across imports. Time spent on the request counts toward it. */
    suspend fun <T> inTurn(
        startedAt: Int,
        paced: Boolean,
        attempt: suspend () -> T,
    ): T? {
        if (!paceAll && !paced && !recentlyRefused) return attempt()
        return single.withLock {
            if (gate.withLock { startedAt != revision }) return@withLock null
            if (paceAll || paced) {
                pacing.awaitStart(recentlyRefused)
                // An outstanding ID lookup can be refused while a queued lookup waits its turn.
                if (!paceAll && gate.withLock { startedAt != revision }) return@withLock null
            }
            attempt()
        }
    }

    suspend fun answered(
        startedAt: Int,
        paced: Boolean,
    ) {
        gate.withLock {
            // A successful request sent before a newer refusal says nothing about that pause.
            if (startedAt != revision) return@withLock
            refusals = 0
            if (paceAll || paced) pacing.answered()
        }
    }

    /** Starts a pause, or returns false when they are used up. Requests that were already on their way share one pause. */
    suspend fun pause(
        startedAt: Int,
        retryAfter: Duration,
        paced: Boolean,
    ): Boolean =
        gate.withLock {
            if (startedAt != revision) return@withLock true
            revision++
            pacing.refused()
            if (!recentlyRefused) refusals = 0
            val now = TimeSource.Monotonic.markNow()
            // Exhausting this import's retries still leaves a cooldown for subsequent imports.
            val nextPause = pauses.getOrNull(refusals) ?: 10.minutes.takeIf { paced && pauses.isNotEmpty() && refusals == pauses.size }
            opensAt = now + maxOf(nextPause ?: pauses.lastOrNull() ?: Duration.ZERO, retryAfter)
            lastRefusal = opensAt
            if (nextPause != null) refusals++
            nextPause != null && retryAfter <= MAX_IMPORT_RETRY_AFTER
        }

    private companion object {
        val REFUSAL_MEMORY = 15.minutes
    }
}

/** Sends the lookups of one import. */
internal class SearchLimiter(
    private val limits: SearchLimits,
    private val onPaused: () -> Unit,
    private val waitForCooldown: Boolean,
    private val paced: Boolean = false,
    private val countdown: ((Int) -> Unit)? = null,
) {
    @Volatile
    private var refused: ImportException? = null

    /** Whether this import is waiting, which other imports do not affect. */
    @Volatile
    var paused = false
        private set

    suspend fun <T> run(request: suspend () -> T): T {
        var attempt = 0
        while (true) {
            // The caller can recover a downloaded recording by ID without waiting for the network.
            if (!PlaybackNetworkStateStore.current.connected) throw ImportException(ImportErrorKey.ResolutionFailed)
            try {
                refused?.let { throw it }
                val startedAt =
                    limits.awaitOpen(waitForCooldown, countdown) {
                        paused = it
                        onPaused()
                    }
                limits.inTurn(startedAt, paced) { sendOnce(startedAt, request) }?.let { return it.value }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (!paced && error is ImportException && error.errorKey == ImportErrorKey.ResolutionFailed) throw error
                if (error is ImportException && error.errorKey == ImportErrorKey.SearchLimited) {
                    refused = error
                    throw error
                }
                attempt = nextAttempt(attempt, error)
            }
        }
    }

    /** Returns null when the request must be repeated, after a refusal or to take its turn. */
    private suspend fun <T> sendOnce(
        startedAt: Int,
        request: suspend () -> T,
    ): Answer<T>? {
        refused?.let { throw it }
        val lookup = RequestRetryAfter()
        return try {
            Answer(withContext(lookup) { request() }).also { limits.answered(startedAt, paced) }
        } catch (error: InnerTubeHttpException) {
            // A 403 for one recording must not pause the whole import.
            val status = error.status.value
            val wait = lookup.delayMs?.milliseconds ?: Duration.ZERO
            if (status != 429 && !(status == 403 && lookup.automatedQueries) && !wait.isPositive()) throw error
            Logger.w("PlaylistImport", "Automatic lookup refused status=$status")
            if (!limits.pause(startedAt, wait, paced) || !waitForCooldown) {
                throw ImportException(ImportErrorKey.SearchLimited, error).also { refused = it }
            }
            null
        }
    }

    private class Answer<T>(
        val value: T,
    )

    private suspend fun nextAttempt(
        attempt: Int,
        error: Exception,
    ): Int {
        val permanent = error is InnerTubeHttpException && error.status.value in 400..499 && error.status.value !in setOf(408, 425, 429)
        if (permanent || !PlaybackNetworkStateStore.current.connected) {
            throw ImportException(ImportErrorKey.ResolutionFailed, error)
        }
        if (attempt + 1 >= ATTEMPTS) {
            val wait = if (paced) QUEUED_RETRIES.getOrNull(attempt + 1 - ATTEMPTS) else null
            if (wait == null) throw ImportException(ImportErrorKey.ResolutionFailed, error)
            paused = true
            onPaused()
            try {
                waitForRetry(wait)
            } finally {
                paused = false
                onPaused()
            }
        } else {
            waitForRetry(RETRY_DELAY * (attempt + 1))
        }
        return attempt + 1
    }

    private companion object {
        const val ATTEMPTS = 3
        val QUEUED_RETRIES = listOf(15.seconds, 1.minutes)
        val RETRY_DELAY = 500.milliseconds
    }
}

/** Repeated tracks can reach different workers before either has finished matching. */
internal class ImportSearches {
    private class Entry {
        val mutex = Mutex()
        var results: List<SongItem>? = null
    }

    private val mutex = Mutex()
    private val queries = linkedMapOf<Triple<String, String, String>, Entry>()

    suspend fun results(
        query: String,
        search: suspend () -> List<SongItem>,
    ): List<SongItem> {
        val key = Triple(query.lowercase(), Settings.shared.contentLanguage, Settings.shared.contentCountry)
        val entry =
            mutex.withLock {
                queries.getOrPut(key) { Entry() }.also {
                    if (queries.size > 128) queries.remove(queries.keys.first())
                }
            }
        return entry.mutex.withLock {
            entry.results?.let { return@withLock BlockedContent.filterSongs(it) }
            search().also { entry.results = it }
        }
    }
}

internal class RecordingMatches(
    val song: SongItem?,
    val suggestions: List<SongItem> = emptyList(),
)

/** One set of gates and matches per app process, shared even when an import screen is reopened. */
internal class ImportLookups(
    val text: SearchLimits = SearchLimits(minimumInterval = 350.milliseconds),
    val ids: SearchLimits = SearchLimits(),
    val saved: ImportMatchCache = ImportMatchCache(),
) {
    val recent = RecentMatches()
}

/** Keeps the latest search matches, so repeating an interrupted import continues where the searches stopped. */
internal class RecentMatches {
    private data class Key(
        val track: CsvTrack,
        val previousId: String?,
        val language: String,
        val country: String,
    )

    private val mutex = Mutex()
    private val songs = LinkedHashMap<Key, RecordingMatches>()
    private var session: InnerTube.SessionSnapshot? = null

    suspend fun getOrFind(
        track: CsvTrack,
        previousId: String?,
        currentSession: InnerTube.SessionSnapshot,
        find: suspend () -> RecordingMatches,
    ): RecordingMatches {
        // The user can rename a song or block an artist between two attempts.
        val key = Key(track.copy(customTitle = null), previousId, Settings.shared.contentLanguage, Settings.shared.contentCountry)
        val recent =
            mutex.withLock {
                if (session != currentSession) {
                    songs.clear()
                    session = currentSession
                }
                // Saving an import makes its matches the previous IDs of the next one.
                songs[key] ?: songs[key.copy(previousId = null)]?.takeIf { it.song?.id == previousId }
            }
        recent?.song?.let { song ->
            if (BlockedContent.filterItems(listOf(song)).isNotEmpty()) {
                return RecordingMatches(song, BlockedContent.filterSongs(recent.suggestions))
            }
        }
        val result = find()
        if (result.song != null) {
            mutex.withLock {
                if (session != currentSession) return@withLock
                songs[key] = result
                if (songs.size > LIMIT) songs.keys.firstOrNull()?.let(songs::remove)
            }
        }
        return result
    }

    private companion object {
        const val LIMIT = 5_000
    }
}
