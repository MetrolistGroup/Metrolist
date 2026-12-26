package com.metrolist.shared.playlistimport

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.all
import com.metrolist.shared.generated.resources.import_review_all_skipped
import com.metrolist.shared.generated.resources.import_review_ambiguous
import com.metrolist.shared.generated.resources.import_review_apply
import com.metrolist.shared.generated.resources.import_review_chosen
import com.metrolist.shared.generated.resources.import_review_confirm
import com.metrolist.shared.generated.resources.import_review_defer
import com.metrolist.shared.generated.resources.import_review_direct
import com.metrolist.shared.generated.resources.import_review_empty
import com.metrolist.shared.generated.resources.import_review_exact
import com.metrolist.shared.generated.resources.import_review_failed
import com.metrolist.shared.generated.resources.import_review_filter
import com.metrolist.shared.generated.resources.import_review_later
import com.metrolist.shared.generated.resources.import_review_missing
import com.metrolist.shared.generated.resources.import_review_no_pending
import com.metrolist.shared.generated.resources.import_review_no_selected
import com.metrolist.shared.generated.resources.import_review_no_skipped
import com.metrolist.shared.generated.resources.import_review_skipped
import com.metrolist.shared.generated.resources.import_review_stage_error
import com.metrolist.shared.generated.resources.import_review_uncertain
import com.metrolist.shared.generated.resources.import_review_version
import com.metrolist.shared.model.SongItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString

enum class ReviewFilter(
    val label: StringResource,
    val emptyMessage: StringResource,
) {
    ALL(Res.string.all, Res.string.import_review_empty),
    SELECTED(Res.string.import_review_chosen, Res.string.import_review_no_selected),
    NEEDS_REVIEW(Res.string.import_review_filter, Res.string.import_review_no_pending),
    SKIPPED(Res.string.import_review_skipped, Res.string.import_review_no_skipped),
    ;

    fun includes(row: ReviewRow): Boolean =
        when (this) {
            ALL -> true

            SELECTED -> row.choice.song != null

            // Skipping a pending row must leave it in place so the user can undo it.
            NEEDS_REVIEW -> row.choiceIfIncluded.song == null

            SKIPPED -> row.choice.skipped
        }
}

fun TrackReview.suggestions(selected: SongItem?): List<SongItem> =
    (listOfNotNull(selected, match) + candidates).filterNot { it.isUnavailable }.distinctBy { it.id }

class ReviewRow(
    review: TrackReview,
    resumed: Boolean,
    private val selectedId: String? = null,
    private val selectedLabel: String? = null,
    val committed: Boolean = false,
) {
    var review by mutableStateOf(review)
        private set
    private val deferred = resumed && selectedId == null
    private var edited = false
    var choice by mutableStateOf(restoredChoice(review))
        private set
    var retrying by mutableStateOf(false)
        private set

    val undecided get() = choice.song == null && !choice.skipped
    val unavailableRecording get() = choice.unavailableId?.let { selectedLabel ?: it }

    private fun restoredChoice(result: TrackReview): ReviewChoice =
        when {
            deferred -> ReviewChoice()
            selectedId != null && result.match?.id != selectedId -> ReviewChoice(unavailableId = selectedId)
            else -> ReviewChoice(result.match)
        }

    val statusLabel: StringResource
        get() =
            when {
                choice.skipped -> {
                    Res.string.import_review_skipped
                }

                choice.song != null && choice.song?.id != review.match?.id -> {
                    Res.string.import_review_chosen
                }

                choice.song == null && review.match != null -> {
                    Res.string.import_review_later
                }

                else -> {
                    when (review.reason) {
                        MatchReason.DIRECT -> Res.string.import_review_direct
                        MatchReason.EXACT -> Res.string.import_review_exact
                        MatchReason.AMBIGUOUS -> Res.string.import_review_ambiguous
                        MatchReason.VERSION -> Res.string.import_review_version
                        MatchReason.UNCERTAIN -> Res.string.import_review_uncertain
                        MatchReason.MISSING -> Res.string.import_review_missing
                        MatchReason.FAILED -> Res.string.import_review_failed
                    }
                }
            }

    private var beforeSkip = choice
    val choiceIfIncluded get() = if (choice.skipped) beforeSkip else choice

    fun toggleSkip() {
        if (choice.skipped) {
            choice = beforeSkip
        } else {
            beforeSkip = choice
            choice = ReviewChoice(skipped = true)
        }
    }

    fun choose(value: ReviewChoice) {
        edited = true
        choice = value
    }

    suspend fun retry(
        manager: PlaylistImportManager,
        playlist: ReviewPlaylist,
    ) {
        if (retrying) return
        retrying = true
        try {
            val result =
                withContext(Dispatchers.Default) {
                    manager.resolveForReview(listOf(review.source), playlist.destination, playlist.provider, listOf(selectedId)).single()
                }
            review = result
            // Search may finish after the user picked a recording or explicitly skipped the row.
            if (!edited && !choice.skipped) choice = restoredChoice(result)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            review = review.copy(reason = MatchReason.FAILED, match = null)
        } finally {
            retrying = false
        }
    }
}

class ReviewGroup(
    val playlist: ReviewPlaylist,
    val rows: List<ReviewRow>,
) {
    val selectedCount by derivedStateOf { rows.count { it.choice.song != null } }
    var checkingDestination by mutableStateOf(false)
        private set
    var checkFailed by mutableStateOf(false)
        private set
    val busy by derivedStateOf { checkingDestination || rows.any { it.retrying } }
    val canCheckDestination = playlist.destination is PlaylistImportManager.Destination.EXISTING && playlist.pendingId == null

    fun setAllIncluded(included: Boolean) {
        if (busy) return
        checkFailed = false
        for (row in rows) {
            if (row.choice.skipped == included) row.toggleSkip()
        }
    }

    suspend fun selectNew(manager: PlaylistImportManager) {
        if (busy || !canCheckDestination) return
        checkingDestination = true
        checkFailed = false
        try {
            val existing = withContext(Dispatchers.Default) { manager.existingRecordingIds(playlist) }
            for (row in rows) {
                // Unknown and deferred recordings cannot be compared with the destination.
                val song = row.choiceIfIncluded.song ?: continue
                if (row.choice.skipped != (song.id in existing)) row.toggleSkip()
            }
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            checkFailed = true
        } finally {
            checkingDestination = false
        }
    }

    // A null index list lets lazy lists show the entire group without allocating a second list.
    fun indicesFor(filter: ReviewFilter): List<Int>? =
        if (filter == ReviewFilter.ALL) null else rows.indices.filter { filter.includes(rows[it]) }
}

enum class ReviewStep { MATCHING, READY, STAGING }

class ReviewSession(
    private val playlists: List<ReviewPlaylist>,
    val manager: PlaylistImportManager,
) {
    private val preparing = Mutex()
    var step by mutableStateOf(ReviewStep.MATCHING)
        private set
    var searchPaused by mutableStateOf(false)
        private set
    var progress by mutableIntStateOf(0)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var groups by mutableStateOf<List<ReviewGroup>>(emptyList())
        private set

    val totalTracks = playlists.filterNot { it.blocked }.sumOf { it.tracks.size }

    val selectedCount by derivedStateOf { groups.sumOf { it.selectedCount } }
    val pendingCount by derivedStateOf { groups.sumOf { group -> group.rows.count { it.undecided } } }
    val skippedCount get() = if (step == ReviewStep.MATCHING) 0 else totalTracks - selectedCount - pendingCount
    val canConfirm by derivedStateOf {
        step == ReviewStep.READY && totalTracks > 0 && groups.none { it.busy }
    }

    val confirmLabel: StringResource
        get() =
            when {
                selectedCount > 0 -> Res.string.import_review_confirm
                groups.any { it.playlist.pendingId != null } -> Res.string.import_review_apply
                pendingCount > 0 -> Res.string.import_review_defer
                else -> Res.string.import_review_all_skipped
            }

    suspend fun prepare() {
        // A replacement screen can start before the old matching coroutine finishes cancelling.
        preparing.lock()
        try {
            if (step != ReviewStep.MATCHING) return
            error = null
            searchPaused = false
            progress = 0
            groups =
                withContext(Dispatchers.Default) {
                    var completed = 0
                    playlists.map { playlist ->
                        check(isCurrentReviewAccount(playlist.account))
                        val rows =
                            if (playlist.blocked || playlist.tracks.isEmpty()) {
                                emptyList()
                            } else {
                                manager
                                    .resolveForReview(
                                        playlist.tracks,
                                        playlist.destination,
                                        playlist.provider,
                                        playlist.selectedIds,
                                        onSearchPaused = { searchPaused = it },
                                    ) { count, _, _ ->
                                        progress = completed + count
                                    }.mapIndexed { index, review ->
                                        ReviewRow(
                                            review,
                                            playlist.pendingId != null,
                                            playlist.selectedIds.getOrNull(index),
                                            playlist.selectedLabels.getOrNull(index),
                                            index in playlist.committedIndices,
                                        )
                                    }
                            }
                        completed += rows.size
                        ReviewGroup(playlist, rows)
                    }
                }
            step = ReviewStep.READY
        } catch (failure: Exception) {
            // A session change can cancel a lookup while the review screen is still open.
            currentCoroutineContext().ensureActive()
            error = importErrorMessage(failure)
        } finally {
            preparing.unlock()
        }
    }

    /** Snapshot the choices once. The host returns from submit when it has secured the batch. */
    suspend fun confirm(submit: suspend (List<ReviewPlaylist>, List<List<ReviewChoice>>) -> Unit): Boolean {
        if (!canConfirm) return false
        step = ReviewStep.STAGING
        error = null
        try {
            submit(playlists, groups.map { group -> group.rows.map { it.choice } })
            return true
        } catch (cancelled: CancellationException) {
            step = ReviewStep.READY
            throw cancelled
        } catch (_: Exception) {
            error = getString(Res.string.import_review_stage_error)
            step = ReviewStep.READY
            return false
        }
    }
}
