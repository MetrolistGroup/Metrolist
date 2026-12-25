package com.metrolist.shared.playlistimport

import com.metrolist.innertubex.InnerTubeHttpException
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * YouTube refuses every search from a network address for several minutes after a burst of them. Searching on only
 * prolongs that, so one refusal pauses all workers, and later imports remember it.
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
    private var revision = 0
    private val recentlyRefused: Boolean get() = lastRefusal?.let { it.elapsedNow() < REFUSAL_MEMORY } == true

    fun forImport(onPaused: () -> Unit) = SearchLimiter(this, onPaused)

    /** Waits out a pause and returns the state that the next request starts from. */
    suspend fun awaitOpen(): Int = gate.withLock { revision }

    /** After a refusal, searches go out one at a time. */
    suspend fun <T> send(request: suspend () -> T): T {
        val answer = if (recentlyRefused) single.withLock { request() } else request()
        refusals = 0
        return answer
    }

    /** Returns false when the pauses are used up. Requests that were already on their way share one pause. */
    suspend fun pause(
        startedAt: Int,
        onPaused: () -> Unit,
    ): Boolean =
        gate.withLock {
            if (startedAt != revision) return@withLock true
            revision++
            if (!recentlyRefused) refusals = 0
            lastRefusal = TimeSource.Monotonic.markNow()
            val pause = pauses.getOrNull(refusals) ?: return@withLock false
            refusals++
            onPaused()
            delay(pause)
            true
        }

    private companion object {
        val REFUSAL_MEMORY = 15.minutes
    }
}

/** Sends the lookups of one import. */
internal class SearchLimiter(
    private val limits: SearchLimits,
    private val onPaused: () -> Unit,
) {
    @Volatile
    private var refused: ImportException? = null

    suspend fun <T> run(request: suspend () -> T): T {
        var attempt = 0
        while (true) {
            val startedAt = limits.awaitOpen()
            refused?.let { throw it }
            try {
                return limits.send(request)
            } catch (error: CancellationException) {
                throw error
            } catch (error: InnerTubeHttpException) {
                if (error.status.value !in REFUSED_STATUSES) {
                    attempt = nextAttempt(attempt, error)
                } else if (!limits.pause(startedAt, onPaused)) {
                    throw ImportException(ImportErrorKey.SearchLimited, error).also { refused = it }
                }
            } catch (error: Exception) {
                attempt = nextAttempt(attempt, error)
            }
        }
    }

    private suspend fun nextAttempt(
        attempt: Int,
        error: Exception,
    ): Int {
        if (attempt + 1 >= ATTEMPTS) throw ImportException(ImportErrorKey.ResolutionFailed, error)
        delay(RETRY_DELAY * (attempt + 1))
        return attempt + 1
    }

    private companion object {
        const val ATTEMPTS = 3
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
        mutex.withLock { songs[key] }?.let { song ->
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
