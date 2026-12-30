package com.metrolist.shared.playlistimport

import com.metrolist.innertubex.InnerTubeHttpException
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.youtube.playback.RequestRetryAfter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * YouTube refuses every search from a network address for several minutes after a burst of them. Searching on only
 * prolongs that, so one refusal pauses all workers, and later imports remember it. Song lookups by ID have their own
 * instance, so that a successful one is not taken for the end of a search block.
 */
internal class SearchLimits(
    private val pauses: List<Duration> = listOf(30.seconds, 1.minutes, 2.minutes, 3.minutes, 4.minutes, 5.minutes),
) {
    private val gate = Mutex()
    private val single = Mutex()

    @Volatile
    private var refusals = 0

    @Volatile
    private var lastRefusal: TimeMark? = null

    private var opensAt: TimeMark? = null
    private var revision = 0
    val recentlyRefused: Boolean get() = lastRefusal?.let { it.elapsedNow() < REFUSAL_MEMORY } == true

    fun forImport(
        paced: Boolean,
        onPaused: () -> Unit,
    ) = SearchLimiter(this, paced, onPaused)

    /**
     * Waits out a pause and returns the state that the next request starts from. The pause outlives the import that
     * caused it, so cancelling that one does not let the others search too early.
     */
    suspend fun awaitOpen(onPaused: (Boolean) -> Unit): Int {
        var waitedFor: Int? = null
        while (true) {
            val (current, remaining) = gate.withLock { revision to (opensAt?.let { -it.elapsedNow() } ?: Duration.ZERO) }
            if (remaining > MAX_IMPORT_RETRY_AFTER) throw ImportException(ImportErrorKey.SearchLimited)
            if (current == waitedFor || remaining <= Duration.ZERO) return current
            onPaused(true)
            delay(remaining)
            onPaused(false)
            waitedFor = current
        }
    }

    /** After a refusal, searches go out one at a time. Each one waits for the pause that the previous one caused. */
    suspend fun <T> inTurn(attempt: suspend (alone: Boolean) -> T): T =
        if (recentlyRefused) single.withLock { attempt(true) } else attempt(false)

    fun answered() {
        refusals = 0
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
            if (!recentlyRefused) refusals = 0
            val now = TimeSource.Monotonic.markNow()
            val backoff = pauses.getOrNull(refusals) ?: 10.minutes.takeIf { paced && refusals == pauses.size }
            refusals++
            opensAt = now + maxOf(backoff ?: pauses.last(), retryAfter)
            lastRefusal = opensAt
            backoff != null && retryAfter <= MAX_IMPORT_RETRY_AFTER
        }

    private companion object {
        val REFUSAL_MEMORY = 15.minutes
    }
}

/** Sends the lookups of one import. */
internal class SearchLimiter(
    private val limits: SearchLimits,
    private val paced: Boolean,
    private val onPaused: () -> Unit,
) {
    @Volatile
    private var refused: ImportException? = null
    private var lastRequest: TimeMark? = null

    /** Whether this import is waiting, which other imports do not affect. */
    @Volatile
    var paused = false
        private set

    suspend fun <T> run(request: suspend () -> T): T {
        var attempt = 0
        while (true) {
            try {
                limits.inTurn { alone -> sendOnce(alone, request) }?.let { return it.value }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (error is ImportException && error.errorKey == ImportErrorKey.SearchLimited) throw error
                attempt = nextAttempt(attempt, error)
            }
        }
    }

    /** Returns null when the request must be repeated, after a refusal or to take its turn. */
    private suspend fun <T> sendOnce(
        alone: Boolean,
        request: suspend () -> T,
    ): Answer<T>? {
        refused?.let { throw it }
        val startedAt =
            limits.awaitOpen {
                paused = it
                onPaused()
            }
        refused?.let { throw it }
        if (!alone && limits.recentlyRefused) return null
        val retryAfter = RequestRetryAfter()
        if (paced) {
            val interval = if (alone) 1.seconds else 350.milliseconds
            lastRequest?.let { delay(interval - it.elapsedNow()) }
            lastRequest = TimeSource.Monotonic.markNow()
        }
        return try {
            Answer(withContext(retryAfter) { request() }).also { limits.answered() }
        } catch (error: InnerTubeHttpException) {
            val wait = retryAfter.delayMs?.milliseconds ?: Duration.ZERO
            if (error.status.value !in REFUSED_STATUSES && wait <= Duration.ZERO) throw error
            if (!limits.pause(startedAt, wait, paced)) {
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
        if (attempt + 1 >= ATTEMPTS) {
            val wait = if (paced) QUEUED_RETRIES.getOrNull(attempt + 1 - ATTEMPTS) else null
            if (wait == null) throw ImportException(ImportErrorKey.ResolutionFailed, error)
            paused = true
            onPaused()
            delay(wait)
            paused = false
            onPaused()
        } else {
            delay(RETRY_DELAY * (attempt + 1))
        }
        return attempt + 1
    }

    private companion object {
        const val ATTEMPTS = 3
        val QUEUED_RETRIES = listOf(15.seconds, 1.minutes)
        val RETRY_DELAY = 500.milliseconds

        // YouTube answers a burst with 429 or with Google's 403 "automated queries" page.
        val REFUSED_STATUSES = setOf(403, 429)
    }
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
    private val songs = LinkedHashMap<Key, SongItem>()

    suspend fun getOrFind(
        track: CsvTrack,
        previousId: String?,
        find: suspend () -> SongItem?,
    ): SongItem? {
        // The user can rename a song or block an artist between two attempts.
        val key = Key(track.copy(customTitle = null), previousId, Settings.shared.contentLanguage, Settings.shared.contentCountry)
        val recent =
            mutex.withLock {
                // Saving an import makes its matches the previous IDs of the next one.
                songs[key] ?: songs[key.copy(previousId = null)]?.takeIf { it.id == previousId }
            }
        recent?.let { song ->
            if (BlockedContent.filterItems(listOf(song)).isNotEmpty()) return song
        }
        return find()?.also { song ->
            mutex.withLock {
                val _ = songs.put(key, song)
                if (songs.size > LIMIT) songs.keys.firstOrNull()?.let(songs::remove)
            }
        }
    }

    private companion object {
        const val LIMIT = 5_000
    }
}
