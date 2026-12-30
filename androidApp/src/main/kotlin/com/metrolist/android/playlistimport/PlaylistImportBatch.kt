package com.metrolist.android.playlistimport

import com.metrolist.shared.playlistimport.ImportProgressState
import com.metrolist.shared.playlistimport.ImportSourceType
import com.metrolist.shared.playlistimport.ImportedPlaylistData
import com.metrolist.shared.playlistimport.PlaylistImportManager
import com.metrolist.shared.spotifyimport.SpotifyImportManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal fun preparePlaylistBatch(
    playlists: List<SpotifyImportManager.LoadedPlaylist>,
    source: String,
    provider: ImportSourceType,
): List<ImportedPlaylistData> =
    playlists.map { playlist ->
        ImportedPlaylistData(
            title = playlist.name,
            tracks = playlist.tracks.map(SpotifyImportManager.ImportTrack::toCsvTrack),
            source = source,
            provider = provider,
            coverUrl = playlist.image,
        )
    }

internal fun preparePlaylistPreview(
    playlist: SpotifyImportManager.LoadedPlaylist?,
    fallbackTitle: String,
    source: String,
    provider: ImportSourceType,
): ImportedPlaylistData =
    if (playlist == null) {
        ImportedPlaylistData(fallbackTitle, emptyList(), source = source, provider = provider, sourcePlaylistCount = 0)
    } else {
        preparePlaylistBatch(listOf(playlist), source, provider).single()
    }

internal data class PlaylistImportBatchResult(
    val completed: List<ImportProgressState.Completed>,
    val failures: List<Pair<String, Throwable>>,
    val importedTracks: Int,
)

internal suspend fun executePlaylistBatch(
    playlists: List<ImportedPlaylistData>,
    title: String,
    onStateUpdate: (ImportProgressState) -> Unit,
    importPlaylist: suspend (ImportedPlaylistData, (ImportProgressState) -> Unit) -> Result<ImportProgressState.Completed>,
): PlaylistImportBatchResult {
    val completed = mutableListOf<ImportProgressState.Completed>()
    val failures = mutableListOf<Pair<String, Throwable>>()
    var importedTracks = 0
    var processed = 0
    val total = playlists.sumOf { it.tracks.size }
    for (playlist in playlists) {
        var checked = 0
        try {
            currentCoroutineContext().ensureActive()
            val result =
                importPlaylist(playlist) { state ->
                    // Keep the service request running until every playlist has been attempted.
                    when (state) {
                        is ImportProgressState.Importing -> {
                            checked = state.checked
                            onStateUpdate(
                                state.copy(checked = processed + state.checked, total = total, saved = importedTracks + state.saved),
                            )
                        }

                        is ImportProgressState.Completed, is ImportProgressState.Failed, is ImportProgressState.Cancelled -> {
                            Unit
                        }

                        else -> {
                            onStateUpdate(state)
                        }
                    }
                }.getOrThrow()
            completed += result
            importedTracks += result.importedTracks
        } catch (error: CancellationException) {
            val saved = importedTracks + ((error as? PlaylistImportManager.CancelledImportException)?.importedSongCount ?: 0)
            if (saved > 0) onStateUpdate(ImportProgressState.Cancelled(saved, title))
            throw error
        } catch (error: Exception) {
            importedTracks += (error as? PlaylistImportManager.IncompleteImportException)?.importedSongCount ?: 0
            failures += playlist.title to error
        }
        processed += checked
    }
    return PlaylistImportBatchResult(completed, failures, importedTracks)
}
