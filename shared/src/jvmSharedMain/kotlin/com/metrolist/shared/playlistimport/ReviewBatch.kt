package com.metrolist.shared.playlistimport

import com.metrolist.shared.playlistimport.PlaylistImportManager.Destination
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

sealed interface ReviewImportStatus {
    data class Saving(
        val name: String,
        val number: Int,
        val count: Int,
        val saved: Int,
        val selected: Int,
        val previous: Int,
        val total: Int,
        val previousAdded: Int = 0,
    ) : ReviewImportStatus {
        // Creation, bulk copy and restoring track positions can run without a song callback.
        val fraction: Float?
            get() =
                if (total == 0 || (previous == 0 && saved == 0) || previous + saved >= total) {
                    null
                } else {
                    (previous + saved).toFloat() / total
                }
    }

    class Finished(
        val results: List<PlaylistResult>,
    ) : ReviewImportStatus {
        val needsAttention = results.any { it.blocked || it.failed || it.placementFailed || it.pending > 0 }
    }
}

data class PlaylistResult(
    val name: String,
    val blocked: Boolean,
    val empty: Boolean,
    val added: Int = 0,
    val pending: Int = 0,
    val failed: Boolean = false,
    val placementFailed: Boolean = false,
)

/** Both hosts stage the full batch before closing review and save from a longer-lived scope. */
class ReviewBatch(
    private val playlists: List<ReviewPlaylist>,
    private val choices: List<List<ReviewChoice>>,
) {
    private val sizes =
        playlists.mapIndexed { index, playlist ->
            val selected = choices[index].filterNot { it.skipped }.mapNotNull { it.song?.id }
            if (playlist.destination == Destination.Favorites) selected.distinct().size else selected.size
        }

    val initial: ReviewImportStatus.Saving

    init {
        val first = playlists.indexOfFirst { !it.blocked && it.tracks.isNotEmpty() }
        require(first >= 0)
        initial = ReviewImportStatus.Saving(playlists[first].name, first + 1, playlists.size, 0, sizes[first], 0, sizes.sum())
    }

    fun deferredTracks(): List<PlaylistImportManager.CsvTrack> =
        playlists.flatMapIndexed { index, playlist ->
            if (playlist.blocked) return@flatMapIndexed emptyList()
            playlist.tracks.filterIndexed { row, _ ->
                val choice = choices[index][row]
                !choice.skipped && choice.song == null
            }
        }

    suspend fun stage(writer: ReviewWriter): Staged = Staged(writer, writer.stageBatch(playlists, choices))

    inner class Staged internal constructor(
        private val writer: ReviewWriter,
        private val staged: List<ReviewPlaylist>,
    ) {
        suspend fun save(onProgress: (ReviewImportStatus.Saving) -> Unit): ReviewImportStatus.Finished =
            withContext(Dispatchers.IO) {
                var completed = 0
                var added = 0
                val results =
                    staged.mapIndexed { index, playlist ->
                        currentCoroutineContext().ensureActive()
                        val empty = playlist.tracks.isEmpty()
                        if (playlist.blocked || empty) {
                            return@mapIndexed PlaylistResult(playlist.name, playlist.blocked, empty)
                        }
                        val progress =
                            initial.copy(
                                name = playlist.name,
                                number = index + 1,
                                previous = completed,
                                selected = sizes[index],
                                previousAdded = added,
                            )
                        onProgress(progress)
                        val outcome =
                            try {
                                writer.save(playlist, choices[index]) { saved, _, _ ->
                                    // The writer reports a cumulative count within this playlist.
                                    onProgress(progress.copy(saved = saved))
                                }
                            } catch (failure: CancellationException) {
                                // An account change may interrupt a playlist even while the owner is active.
                                if (!currentCoroutineContext().isActive) {
                                    if (failure is PlaylistImportManager.CancelledImportException) {
                                        onProgress(progress.copy(saved = failure.importedSongCount))
                                    }
                                    throw failure
                                }
                                val committed = (failure as? PlaylistImportManager.CancelledImportException)?.importedSongCount ?: 0
                                val remaining = (choices[index].count { !it.skipped } - committed).coerceAtLeast(0)
                                ReviewOutcome(committed, remaining, failure)
                            }
                        completed += sizes[index]
                        added += outcome.imported
                        PlaylistResult(
                            name = playlist.name,
                            blocked = false,
                            empty = false,
                            added = outcome.imported,
                            pending = outcome.pending,
                            failed = outcome.error != null,
                            placementFailed = outcome.placementFailed,
                        )
                    }
                ReviewImportStatus.Finished(results)
            }
    }
}
