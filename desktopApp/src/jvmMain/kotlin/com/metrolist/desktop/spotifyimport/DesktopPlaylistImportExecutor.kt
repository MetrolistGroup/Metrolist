package com.metrolist.desktop.spotifyimport

import com.metrolist.desktop.state.app.AppState
import com.metrolist.desktop.state.auth.AuthState
import com.metrolist.desktop.state.content.LibraryContentState
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.favorites
import com.metrolist.shared.generated.resources.import_error_search_limited
import com.metrolist.shared.generated.resources.import_notification_partial
import com.metrolist.shared.generated.resources.import_playlists
import com.metrolist.shared.generated.resources.import_unresolved_songs
import com.metrolist.shared.generated.resources.playlist_import_success
import com.metrolist.shared.playlistimport.ImportException
import com.metrolist.shared.playlistimport.ImportProgressState
import com.metrolist.shared.playlistimport.ImportSourceType
import com.metrolist.shared.playlistimport.ImportedPlaylistData
import com.metrolist.shared.playlistimport.PlaylistImportManager
import com.metrolist.shared.playlistimport.PlaylistImportManager.Destination
import com.metrolist.shared.playlistimport.PlaylistImportStatusManager
import com.metrolist.shared.playlistimport.UnifiedPlaylistImporter
import com.metrolist.shared.playlistimport.importErrorMessage
import com.metrolist.shared.playlistimport.importPlaylistBatch
import com.metrolist.shared.spotifyimport.SpotifyImportManager
import com.metrolist.shared.spotifyimport.SpotifyImportOperationGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import java.util.Locale
import java.util.logging.Logger

internal fun SpotifyImportManager.LoadedPlaylist.importTracks() = tracks.map(SpotifyImportManager.ImportTrack::toCsvTrack)

internal class DesktopPlaylistImportExecutor(
    private val playlistManager: PlaylistImportManager,
    private val providerName: String,
    private val provider: ImportSourceType,
    private val logger: Logger,
    private val onDismissRequest: () -> Unit,
    private val onStatus: (String) -> Unit,
    private val importFailed: String,
    private val importedAll: String,
    private val importedPartial: String,
    private val importedNone: String,
    private val allAlreadyInDestination: String,
) {
    fun importBatch(sourcePlaylists: List<SpotifyImportManager.LoadedPlaylist>) {
        onDismissRequest()
        AppState.scope.launch {
            if (!SpotifyImportOperationGate.tryStart()) return@launch
            var statusId: String? = null
            try {
                val title = getPluralString(Res.plurals.import_playlists, sourcePlaylists.size)
                val id = PlaylistImportStatusManager.startImport(title, providerName, currentCoroutineContext()[Job])
                statusId = id
                val destination = if (AuthState.isSignedIn) Destination.NewSynced else Destination.NewLocal
                val inputs =
                    sourcePlaylists.map { source ->
                        ImportedPlaylistData(
                            source.name,
                            source.importTracks(),
                            source = providerName,
                            provider = provider,
                            coverUrl = source.image,
                        )
                    }
                val result =
                    importPlaylistBatch(playlistManager, inputs, title, destination) { state ->
                        PlaylistImportStatusManager.updateProgress(id, state)
                    }
                val importedPlaylists = result.completedCount
                val importedSongs = result.summary.importedTracks
                val unresolvedSongs = result.summary.unresolvedTracks.size
                val failedPlaylists = result.failures.size
                val searchLimited = result.summary.searchLimited
                result.failures.forEach { (name, error) -> logger.warning("Could not import '$name': ${error.message}") }
                if (importedPlaylists > 0 || importedSongs > 0) LibraryContentState.fetchLibraryData(force = true)
                val summary =
                    when {
                        failedPlaylists == 0 -> {
                            formatResource(importedAll, importedPlaylists, importedSongs)
                        }

                        importedPlaylists > 0 || importedSongs > 0 -> {
                            formatResource(importedPartial, importedPlaylists, sourcePlaylists.size, importedSongs, failedPlaylists)
                        }

                        else -> {
                            importedNone
                        }
                    }
                if (failedPlaylists == 0) {
                    PlaylistImportStatusManager.complete(id, result.summary)
                } else {
                    PlaylistImportStatusManager.fail(id, ImportProgressState.Failed(summary, result.exception(summary)))
                }
                onStatus(
                    buildString {
                        append(summary)
                        if (unresolvedSongs > 0) {
                            append('\n')
                            append(getPluralString(Res.plurals.import_unresolved_songs, unresolvedSongs, unresolvedSongs))
                        }
                        if (searchLimited) {
                            append('\n')
                            append(getString(Res.string.import_error_search_limited))
                        }
                    },
                )
            } catch (error: CancellationException) {
                statusId?.let { PlaylistImportStatusManager.finishCancellation(it, error) }
                LibraryContentState.fetchLibraryData(force = true)
                throw error
            } catch (error: Exception) {
                val message = importFailureMessage(error)
                statusId?.let { PlaylistImportStatusManager.fail(it, ImportProgressState.Failed(message, error)) }
                onStatus(message)
            } finally {
                SpotifyImportOperationGate.finish()
            }
        }
    }

    fun importSingle(
        source: SpotifyImportManager.LoadedPlaylist,
        tracks: List<PlaylistImportManager.CsvTrack>,
        destination: Destination,
        name: String,
    ) {
        onDismissRequest()
        AppState.scope.launch {
            if (!SpotifyImportOperationGate.tryStart()) return@launch
            val statusId =
                PlaylistImportStatusManager.startImport(
                    playlistTitle = source.name,
                    source = providerName,
                    job = currentCoroutineContext()[Job],
                )
            try {
                val destinationName =
                    when (destination) {
                        Destination.Favorites -> getString(Res.string.favorites)
                        is Destination.EXISTING -> destination.playlist.name
                        else -> name
                    }
                val completed =
                    UnifiedPlaylistImporter
                        .executeImport(
                            manager = playlistManager,
                            title = destinationName,
                            tracks = tracks,
                            destination = destination,
                            provider = provider,
                            coverUrl = source.image,
                            reviewUnmatched = true,
                        ) { state -> PlaylistImportStatusManager.updateProgress(statusId, state) }
                        .getOrThrow()
                val importedSongs = completed.importedTracks
                LibraryContentState.fetchLibraryData(force = true)
                onStatus(
                    if (completed.unresolvedTracks.isNotEmpty()) {
                        val partial =
                            getString(
                                Res.string.import_notification_partial,
                                importedSongs,
                                completed.destinationName,
                                completed.unresolvedTracks.size,
                            )
                        if (completed.searchLimited) partial + "\n" + getString(Res.string.import_error_search_limited) else partial
                    } else if (importedSongs == 0) {
                        allAlreadyInDestination
                    } else {
                        getPluralString(Res.plurals.playlist_import_success, importedSongs, importedSongs)
                    },
                )
            } catch (error: CancellationException) {
                PlaylistImportStatusManager.finishCancellation(statusId, error)
                if (error is PlaylistImportManager.CancelledImportException && error.importedSongCount > 0) {
                    LibraryContentState.fetchLibraryData(force = true)
                }
                throw error
            } catch (error: Exception) {
                logger.warning("Failed to import playlist '$name': ${error.message}")
                PlaylistImportStatusManager.fail(
                    statusId,
                    ImportProgressState.Failed(importFailureMessage(error), error),
                )
                (error as? PlaylistImportManager.IncompleteImportException)?.let {
                    if (it.importedSongCount > 0) LibraryContentState.fetchLibraryData(force = true)
                }
                onStatus(importFailureMessage(error))
            } finally {
                SpotifyImportOperationGate.finish()
            }
        }
    }

    private suspend fun importFailureMessage(error: Exception): String =
        if (error is ImportException || error is PlaylistImportManager.IncompleteImportException) {
            importErrorMessage(error)
        } else {
            error.message ?: importFailed
        }

    private fun formatResource(
        template: String,
        vararg values: Any,
    ) = String.format(Locale.getDefault(), template, *values)
}
