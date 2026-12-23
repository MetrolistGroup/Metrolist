package com.metrolist.desktop.playlistimport

import com.metrolist.desktop.state.app.AppState
import com.metrolist.desktop.state.content.LibraryContentState
import com.metrolist.shared.playlistimport.ReviewBatch
import com.metrolist.shared.playlistimport.ReviewChoice
import com.metrolist.shared.playlistimport.ReviewImportStatus
import com.metrolist.shared.playlistimport.ReviewPlaylist
import com.metrolist.shared.playlistimport.ReviewWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Confirmed writes must outlive Settings and must not be cancelled by a new metadata lookup. */
internal class ReviewImports(
    private val scope: CoroutineScope,
    private val refreshLibrary: () -> Unit,
) {
    private val current = MutableStateFlow<ReviewImportStatus?>(null)
    val status = current.asStateFlow()

    fun dismiss(result: ReviewImportStatus.Finished) {
        current.compareAndSet(result, null)
    }

    // Only the local journal write must succeed before we let the review window release its choices.
    suspend fun start(
        writer: ReviewWriter,
        playlists: List<ReviewPlaylist>,
        choices: List<List<ReviewChoice>>,
    ): Job {
        val batch = ReviewBatch(playlists, choices)
        val initial = batch.initial
        val previous = current.value
        check(previous !is ReviewImportStatus.Saving && current.compareAndSet(previous, initial))
        val staged =
            try {
                batch.stage(writer)
            } catch (error: Exception) {
                current.compareAndSet(initial, previous)
                throw error
            }

        return scope.launch {
            current.value = staged.save { current.value = it }
            refreshLibrary()
        }
    }

    companion object {
        val shared by lazy { ReviewImports(AppState.scope) { LibraryContentState.fetchLibraryData(force = true) } }
    }
}
