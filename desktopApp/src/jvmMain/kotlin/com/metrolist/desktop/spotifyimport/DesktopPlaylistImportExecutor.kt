package com.metrolist.desktop.spotifyimport

import com.metrolist.desktop.state.app.AppState
import com.metrolist.desktop.state.auth.AuthState
import com.metrolist.desktop.state.content.LibraryContentState
import com.metrolist.shared.api.YouTubeRepository.PlaybackTrackingSession
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.favorites
import com.metrolist.shared.generated.resources.import_error_search_limited
import com.metrolist.shared.generated.resources.import_notification_partial
import com.metrolist.shared.generated.resources.import_unresolved_songs
import com.metrolist.shared.generated.resources.playlist_import_success
import com.metrolist.shared.playlistimport.ImportErrorKey
import com.metrolist.shared.playlistimport.ImportException
import com.metrolist.shared.playlistimport.ImportProgressState
import com.metrolist.shared.playlistimport.ImportSourceType
import com.metrolist.shared.playlistimport.PlaylistImportManager
import com.metrolist.shared.playlistimport.PlaylistImportManager.Destination
import com.metrolist.shared.playlistimport.PlaylistImportStatusManager
import com.metrolist.shared.playlistimport.UnifiedPlaylistImporter
import com.metrolist.shared.playlistimport.importErrorMessage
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
    private val canceled: String,
    private val allAlreadyInDestination: String,
) {
    fun importBatch(sourcePlaylists: List<SpotifyImportManager.LoadedPlaylist>) {
        val session = playlistManager.importSession()
        onDismissRequest()
        AppState.scope.launch {
            if (!SpotifyImportOperationGate.tryStart()) return@launch
            var importedPlaylists = 0
            var importedSongs = 0
            var unresolvedSongs = 0
            var failedPlaylists = 0
            var searchLimited = false
            val batchDestination = if (AuthState.isSignedIn) Destination.NewSynced else Destination.NewLocal
            try {
                sourcePlaylists.forEachIndexed { index, playlist ->
                    val statusId =
                        PlaylistImportStatusManager.startImport(
                            playlistTitle = playlist.name,
                            source = "$providerName (${index + 1}/${sourcePlaylists.size})",
                            job = currentCoroutineContext()[Job],
                        )

                    try {
                        val completed = importPlaylist(statusId, playlist, batchDestination, playlist.name, session)
                        unresolvedSongs += completed.unresolvedTracks.size
                        importedSongs += completed.importedTracks
                        importedPlaylists++
                        searchLimited = searchLimited || completed.searchLimited
                    } catch (error: CancellationException) {
                        PlaylistImportStatusManager.finishCancellation(statusId, error)
                        throw error
                    } catch (error: Exception) {
                        logger.warning(
                            "Failed to import playlist '${playlist.name}' (${index + 1}/${sourcePlaylists.size}): ${error.message}",
                        )
                        (error as? PlaylistImportManager.IncompleteImportException)?.let {
                            importedSongs += it.importedSongCount
                            unresolvedSongs += it.unresolvedCount
                        }
                        PlaylistImportStatusManager.fail(
                            statusId,
                            ImportProgressState.Failed(importFailureMessage(error)),
                        )
                        failedPlaylists++
                        searchLimited = searchLimited || (error as? ImportException)?.errorKey == ImportErrorKey.SearchLimited
                    }
                }
                if (importedPlaylists > 0 || importedSongs > 0) LibraryContentState.fetchLibraryData(force = true)
                val summary =
                    when {
                        importedPlaylists == sourcePlaylists.size -> {
                            formatResource(importedAll, importedPlaylists, importedSongs)
                        }

                        importedPlaylists > 0 -> {
                            formatResource(importedPartial, importedPlaylists, sourcePlaylists.size, importedSongs, failedPlaylists)
                        }

                        else -> {
                            importedNone
                        }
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
            } catch (_: CancellationException) {
                if (importedPlaylists > 0) {
                    LibraryContentState.fetchLibraryData(force = true)
                    onStatus(formatResource(canceled, importedPlaylists, sourcePlaylists.size))
                }
            } finally {
                SpotifyImportOperationGate.finish()
            }
        }
    }

    fun importSingle(
        sourcePlaylists: List<SpotifyImportManager.LoadedPlaylist>,
        destination: Destination,
        name: String,
    ) {
        val source = sourcePlaylists.singleOrNull() ?: return
        val session = playlistManager.importSession()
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
                val completed = importPlaylist(statusId, source, destination, destinationName, session)
                val importedSongs = completed.importedTracks
                LibraryContentState.fetchLibraryData(force = true)
                onStatus(
                    if (completed.unresolvedTracks.isNotEmpty()) {
                        val partial =
                            getString(
                                Res.string.import_notification_partial,
                                importedSongs,
                                destinationName,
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
            } catch (error: Exception) {
                logger.warning("Failed to import playlist '$name': ${error.message}")
                PlaylistImportStatusManager.fail(
                    statusId,
                    ImportProgressState.Failed(importFailureMessage(error)),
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

    private suspend fun importPlaylist(
        statusId: String,
        source: SpotifyImportManager.LoadedPlaylist,
        destination: Destination,
        destinationName: String,
        session: PlaybackTrackingSession,
    ): ImportProgressState.Completed =
        UnifiedPlaylistImporter
            .executeImport(
                manager = playlistManager,
                title = destinationName,
                tracks = source.tracks.map(SpotifyImportManager.ImportTrack::toCsvTrack),
                destination = destination,
                provider = provider,
                coverUrl = source.image,
                session = session,
            ) { state ->
                PlaylistImportStatusManager.updateProgress(statusId, state)
            }.getOrThrow()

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
