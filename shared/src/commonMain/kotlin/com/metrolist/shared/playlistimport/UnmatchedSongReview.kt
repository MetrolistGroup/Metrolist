package com.metrolist.shared.playlistimport

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlistimport.PlaylistImportManager.Destination
import com.metrolist.shared.playlistimport.PlaylistImportManager.Resolution
import com.metrolist.shared.playlistimport.PlaylistImportManager.TrackResolution
import com.metrolist.shared.playlistimport.PlaylistImportManager.TrackResolution.Matched
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Compare recording IDs within each destination, even when several playlists share one review. */
private inline fun Resolution.repeatedMatches(
    destination: Destination,
    headings: Map<Int, ImportedPlaylistData>,
    selected: (Int) -> Boolean = { true },
    outcome: (Int) -> TrackResolution = { outcomes[it] },
): Map<Int, Int> {
    if (!destination.isRemote) return emptyMap()
    val first = mutableMapOf<String, Int>()
    val repeats = mutableMapOf<Int, Int>()
    for (index in outcomes.indices) {
        if (index in headings) first.clear()
        val id = (outcome(index) as? Matched)?.song?.id ?: continue
        val previous = first[id]
        if (previous != null) {
            repeats[index] = previous
        } else if (selected(index)) {
            first[id] = index
        }
    }
    return repeats
}

internal fun Resolution.withoutRepeats(
    destination: Destination,
    headings: Map<Int, ImportedPlaylistData> = emptyMap(),
): Resolution {
    val repeats = repeatedMatches(destination, headings)
    if (repeats.isEmpty()) return this
    // Preserve source positions so batch imports can still split the review into playlists.
    val unique =
        outcomes.mapIndexed { index, item ->
            if (index in repeats) TrackResolution.Skipped(item.track) else item
        }
    return Resolution(unique, session)
}

/** Lives with the import, independently of whether the review is currently on screen. */
internal class ReviewRetry(
    val indices: List<Int>,
    private val pending: (Int) -> Boolean,
) {
    var job: Job? = null
    var currentIndex = -1
    var completed by mutableIntStateOf(0)
    var retryAfterSeconds by mutableIntStateOf(0)
    var waitingForNetwork by mutableStateOf(false)

    fun stillNeeded() = pending(currentIndex)

    fun hasPending() = (completed until indices.size).any { pending(indices[it]) }

    fun queued(index: Int) = indices.binarySearch(index) >= completed && pending(index)
}

/** One pending decision per playlist. Positions distinguish repeated occurrences of the same track. */
class UnmatchedSongReview internal constructor(
    internal val title: String,
    private val manager: PlaylistImportManager,
    private val initial: Resolution,
    private val destination: Destination,
    private val provider: ImportSourceType?,
    internal val headings: Map<Int, ImportedPlaylistData> = emptyMap(),
    internal val coverUrl: String? = null,
) : ImportProgressState {
    private val allPositions = initial.outcomes.indices.toList()
    private val unresolved = allPositions.filter { initial.outcomes[it] !is Matched }

    // An unchecked search is still pending. Only an explicit skip should remove it from review.
    private val omitted = mutableStateMapOf<Int, Boolean>()
    private val starts = headings.keys.sorted()
    private val decision = CompletableDeferred<Resolution>()
    private val lock = SynchronizedObject()
    private val retrySuggestions = mutableStateMapOf<Int, List<SongItem>>()
    private val attempts = mutableStateMapOf<Int, TrackResolution>()
    private val interrupted =
        unresolved.filter { index ->
            val item = initial.outcomes[index]
            item.isSearchLimited || (item is TrackResolution.Failed && !PlaybackNetworkStateStore.current.connected)
        }
    private var selected by mutableStateOf<Set<Int>>(
        allPositions.filterTo(mutableSetOf()) { initial.outcomes[it] is Matched } + interrupted,
    )
    private var owner: CoroutineScope? = null
    private var active by mutableStateOf<ReviewRetry?>(null)
    internal val retryJob get() = active?.job
    internal val retrying get() = retryJob != null

    internal fun queued(index: Int) = active?.queued(index) == true

    internal val retryCompleted get() = active?.completed ?: 0
    internal val retryTotal get() = active?.indices?.size ?: 0
    internal val retryAfterSeconds get() = active?.retryAfterSeconds ?: 0
    internal val waitingForNetwork get() = active?.waitingForNetwork == true
    internal var retryFailed by mutableStateOf(false)
        private set

    internal var checked: Set<Int>
        get() = selected
        set(value) = updateChecked { value }
    internal var visible by mutableStateOf(true)

    internal val needsReview by derivedStateOf { unresolved.filter { it !in omitted && outcome(it) !is Matched } }
    internal val retryPositions by derivedStateOf { needsReview.filter { it in checked } }

    private val repeats by derivedStateOf {
        initial.repeatedMatches(destination, headings, { it in checked }, ::outcome)
    }
    internal val skipped by derivedStateOf {
        allPositions.filter { it in omitted || (outcome(it) is Matched && (it !in checked || it in repeats)) }
    }
    internal val ready by derivedStateOf {
        allPositions.filter { it in checked && outcome(it) is Matched && it !in repeats }
    }
    internal val readyCount get() = ready.size

    private inline fun updateChecked(change: () -> Set<Int>) {
        synchronized(lock) {
            if (decision.isCompleted) return
            selected = change()
        }
        if (active?.hasPending() == false) stopRetry()
    }

    internal fun selectForRetry(
        indices: List<Int>,
        enabled: Boolean,
    ) = updateChecked {
        // A retry can finish between drawing a checkbox and handling the click.
        val pending = indices.filterTo(mutableSetOf()) { it !in omitted && outcome(it) !is Matched }
        if (enabled) checked + pending else checked - pending
    }

    internal fun skip(index: Int) =
        updateChecked {
            if (index !in omitted) omitted[index] = index in checked
            checked - index
        }

    internal fun restore(index: Int) =
        updateChecked {
            val wasChecked = omitted.remove(index) == true
            if (wasChecked || outcome(index) is Matched) checked + index else checked
        }

    private fun playlistStart(index: Int): Int {
        val match = starts.binarySearch(index)
        return starts.getOrNull(if (match >= 0) match else -match - 2) ?: 0
    }

    internal fun headingsFor(positions: List<Int>): Map<Int, ImportedPlaylistData> =
        buildMap {
            if (headings.isEmpty()) return@buildMap
            var previous = -1
            for (index in positions) {
                val start = playlistStart(index)
                if (start != previous) headings[start]?.let { put(index, it) }
                previous = start
            }
        }

    internal fun repeatOf(index: Int) = repeats[index]

    internal fun entryNumber(index: Int) = index - playlistStart(index) + 1

    internal fun outcome(index: Int) = attempts[index] ?: initial.outcomes[index]

    internal fun suggestions(index: Int): List<SongItem> {
        manager.checkSession(initial)
        val original = initial.outcomes[index]
        val current = outcome(index)
        val recordings =
            listOfNotNull((current as? Matched)?.song, (original as? Matched)?.song) +
                retrySuggestions[index].orEmpty() + original.suggestions
        return BlockedContent.filterPlayableSongs(recordings.distinctBy { it.id })
    }

    internal suspend fun search(
        index: Int,
        query: String,
    ): PlaylistImportManager.RecordingSearch {
        val result = manager.searchReplacements(query, initial)
        val track = initial.outcomes[index].track
        if (!query.equals(track.reviewQuery, ignoreCase = true)) return result
        // Keep the full result list for an explicit search, with the closest recordings first.
        return result.copy(songs = (suggestedRecordings(track, result.songs) + result.songs).distinctBy { it.id })
    }

    internal fun choose(
        index: Int,
        song: SongItem,
    ) = updateChecked {
        attempts[index] = manager.matchedTrack(initial.outcomes[index].track, song)
        omitted.remove(index)
        checked + index
    }

    internal fun startRetry() = startRetry(retryPositions)

    private fun startRetry(indices: List<Int>) {
        val task = ReviewRetry(indices) { index -> !decision.isCompleted && index in checked && outcome(index) !is Matched }
        val job =
            synchronized(lock) {
                val scope = owner ?: return
                if (indices.isEmpty() || active != null || decision.isCompleted) return
                retryFailed = false
                scope
                    .launch(start = CoroutineStart.LAZY) {
                        try {
                            retry(task) { done, _ -> task.completed = done }
                        } catch (error: CancellationException) {
                            ensureActive()
                            // A changed account invalidates the entire decision. Stopping just this job does not.
                            decision.cancel(error)
                        } catch (_: Exception) {
                            if (active === task) retryFailed = true
                        } finally {
                            synchronized(lock) { if (active === task) active = null }
                        }
                    }.also {
                        task.job = it
                        active = task
                    }
            }
        job.start()
    }

    internal fun stopRetry() {
        val job =
            synchronized(lock) {
                val running = active
                active = null
                running?.job
            }
        job?.cancel()
    }

    internal suspend fun retry(
        task: ReviewRetry? = null,
        onProgress: (completed: Int, total: Int) -> Unit,
    ) {
        if (task == null && retrying) return
        val indices = task?.indices ?: retryPositions
        if (indices.isEmpty()) return
        var completed = 0
        manager.retryReviewedTracks(initial, indices, destination, provider, task).collect { (index, item) ->
            manager.checkSession(initial)
            synchronized(lock) {
                if (decision.isCompleted || (task != null && active !== task)) return@collect
                if (item != null && index in checked && outcome(index) !is Matched) {
                    if (item is Matched || item.suggestions.isNotEmpty()) {
                        val fresh = listOfNotNull((item as? Matched)?.song) + item.suggestions
                        retrySuggestions[index] =
                            if (item is TrackResolution.Failed) {
                                (fresh + retrySuggestions[index].orEmpty()).distinctBy { it.id }.take(MAX_SUGGESTIONS * 2)
                            } else {
                                fresh
                            }
                    }
                    attempts[index] = item
                }
            }
            onProgress(++completed, indices.size)
        }
    }

    internal fun confirm() {
        if (readyCount == 0) return
        stopRetry()
        val choices =
            initial.outcomes.mapIndexed { index, original ->
                val item = outcome(index)
                when {
                    index in omitted -> TrackResolution.Skipped(original.track)
                    index !in checked && (original.isSearchLimited || item.isSearchLimited) -> TrackResolution.Skipped(original.track)
                    index in checked || item !is Matched -> item
                    original is Matched || repeatOf(index) != null -> TrackResolution.Skipped(original.track)
                    original is TrackResolution.Failed -> TrackResolution.Unmatched(original.track, original.suggestions)
                    else -> original
                }
            }
        // Keeping every original match still permits the verified whole-playlist copy.
        val selected = if (choices == initial.outcomes) initial else Resolution(choices, initial.session)
        decision.complete(selected.withoutRepeats(destination, headings))
    }

    internal suspend fun awaitChoices(update: (ImportProgressState) -> Unit): Resolution =
        coroutineScope {
            synchronized(lock) { owner = this }
            try {
                startRetry(interrupted)
                update(this@UnmatchedSongReview)
                val choices = decision.await()
                manager.checkSession(initial)
                choices
            } finally {
                synchronized(lock) { owner = null }
                stopRetry()
                decision.cancel()
            }
        }
}

internal val PlaylistImportManager.CsvTrack.reviewQuery: String
    get() = if (canSearchByMetadata) "$title $artist".trim() else ""
