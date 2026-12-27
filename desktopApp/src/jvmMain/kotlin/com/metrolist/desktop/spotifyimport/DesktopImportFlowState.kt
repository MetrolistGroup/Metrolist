@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.desktop.spotifyimport

import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.metrolist.desktop.state.auth.AuthState
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.ok
import com.metrolist.shared.generated.resources.spotify_import_alert_title
import com.metrolist.shared.generated.resources.spotify_import_all_already_in_destination
import com.metrolist.shared.generated.resources.spotify_import_canceled
import com.metrolist.shared.generated.resources.spotify_import_error_import_failed
import com.metrolist.shared.generated.resources.spotify_import_error_no_matched_songs
import com.metrolist.shared.generated.resources.spotify_import_imported_all
import com.metrolist.shared.generated.resources.spotify_import_imported_none
import com.metrolist.shared.generated.resources.spotify_import_imported_partial
import com.metrolist.shared.playlistimport.ImportProgressState
import com.metrolist.shared.playlistimport.ImportSourceType
import com.metrolist.shared.playlistimport.PlaylistImportManager
import com.metrolist.shared.playlistimport.PlaylistImportManager.Destination
import com.metrolist.shared.playlistimport.PlaylistImportStatusManager
import com.metrolist.shared.spotifyimport.SpotifyImportManager
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.components.PopupContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import java.util.logging.Logger

internal enum class DesktopImportStage {
    LOGIN,
    PICKER,
    PREVIEW,
    DESTINATION,
}

/** What every account import shares: its stage, the reviewed playlists, and the one loading step that may run. */
internal class DesktopImportFlowState(
    private val scope: CoroutineScope,
) {
    var stage by mutableStateOf(DesktopImportStage.LOGIN)
    var selectedIds by mutableStateOf(emptySet<String>())
    var previewPlaylists by mutableStateOf(emptyList<SpotifyImportManager.LoadedPlaylist>())
        private set
    var previewedUri by mutableStateOf("")
    var destinationName by mutableStateOf("")
    var destination by mutableStateOf<Destination>(Destination.NewSynced)
    var errorMessage by mutableStateOf<String?>(null)
    private var operationJob by mutableStateOf<Job?>(null)
    val isLoading: Boolean get() = operationJob != null

    fun showPicker() {
        selectedIds = emptySet()
        stage = DesktopImportStage.PICKER
    }

    fun showPreview(playlists: List<SpotifyImportManager.LoadedPlaylist>) {
        previewedUri = playlists.first().uri
        previewPlaylists = playlists
        stage = DesktopImportStage.PREVIEW
    }

    /** Runs [load] as a tracked import. [onFailure] picks the message for the user, and [fallbackStage] the stage to return to. */
    fun launchStep(
        title: String,
        source: String,
        fallbackStage: () -> DesktopImportStage,
        onFailure: suspend (Exception) -> String,
        onStopped: () -> Unit = {},
        load: suspend (onProgress: (current: Int, total: Int) -> Unit) -> Unit,
    ) {
        operationJob =
            scope.launch {
                val statusId =
                    PlaylistImportStatusManager.startImport(
                        playlistTitle = title,
                        source = source,
                        job = currentCoroutineContext()[Job],
                    )
                try {
                    load { current, total ->
                        PlaylistImportStatusManager.updateProgress(
                            statusId,
                            ImportProgressState.LoadingTracks(source, current, total),
                        )
                    }
                    PlaylistImportStatusManager.complete(
                        statusId,
                        ImportProgressState.Completed(
                            playlistTitle = "",
                            totalSourceTracks = 0,
                            resolvedTracks = 0,
                            importedTracks = 0,
                            destinationName = "",
                            unresolvedTracks = emptyList(),
                        ),
                    )
                } catch (_: CancellationException) {
                    PlaylistImportStatusManager.cancel(statusId)
                    onStopped()
                    stage = fallbackStage()
                } catch (error: Exception) {
                    val message = onFailure(error)
                    PlaylistImportStatusManager.fail(statusId, ImportProgressState.Failed(message))
                    onStopped()
                    stage = fallbackStage()
                    errorMessage = message
                } finally {
                    operationJob = null
                }
            }
    }

    fun cancel() {
        operationJob?.cancel()
    }
}

@Composable
internal fun rememberDesktopImportFlowState(): DesktopImportFlowState {
    val scope = rememberCoroutineScope()
    return remember { DesktopImportFlowState(scope) }
}

/** Shows the sign-in, picker, preview or destination dialog for the current stage, and any error over it. */
@Composable
internal fun DesktopImportStages(
    state: DesktopImportFlowState,
    database: MusicDatabase,
    providerName: String,
    provider: ImportSourceType,
    logger: Logger,
    onDismissRequest: () -> Unit,
    onStatus: (String) -> Unit,
    includeFavorites: Boolean = false,
    loginContent: @Composable () -> Unit,
    pickerContent: @Composable () -> Unit,
) {
    val playlistManager = remember(database) { PlaylistImportManager(database, GlobalYouTubeRepository.instance) }
    val playlists by remember(database) { database.dao().allPlaylists() }.collectAsState(emptyList())
    val importExecutor =
        DesktopPlaylistImportExecutor(
            playlistManager = playlistManager,
            providerName = providerName,
            provider = provider,
            logger = logger,
            onDismissRequest = onDismissRequest,
            onStatus = onStatus,
            noMatchedSongs = stringResource(Res.string.spotify_import_error_no_matched_songs),
            importFailed = stringResource(Res.string.spotify_import_error_import_failed),
            importedAll = stringResource(Res.string.spotify_import_imported_all),
            importedPartial = stringResource(Res.string.spotify_import_imported_partial),
            importedNone = stringResource(Res.string.spotify_import_imported_none),
            canceled = stringResource(Res.string.spotify_import_canceled),
            allAlreadyInDestination = stringResource(Res.string.spotify_import_all_already_in_destination),
        )

    when (state.stage) {
        DesktopImportStage.LOGIN -> {
            loginContent()
        }

        DesktopImportStage.PICKER -> {
            pickerContent()
        }

        DesktopImportStage.PREVIEW -> {
            SpotifyPlaylistPreviewDialog(
                playlists = state.previewPlaylists,
                selectedUri = state.previewedUri,
                onPlaylistSelected = { state.previewedUri = it },
                onBack = { state.stage = DesktopImportStage.PICKER },
                onContinue = {
                    val single = state.previewPlaylists.singleOrNull()
                    if (single != null) {
                        state.destinationName = single.name
                        state.destination = if (AuthState.isSignedIn) Destination.NewSynced else Destination.NewLocal
                        state.stage = DesktopImportStage.DESTINATION
                    } else {
                        importExecutor.importBatch(state.previewPlaylists)
                    }
                },
                onDismissRequest = onDismissRequest,
            )
        }

        DesktopImportStage.DESTINATION -> {
            SpotifyDestinationDialog(
                playlistName = state.destinationName,
                existingPlaylists = playlists.filter { it.isEditable && !it.isLocal && !it.browseId.isNullOrBlank() },
                selectedDestination = state.destination,
                includeFavorites = includeFavorites,
                onNameChange = { state.destinationName = it },
                onDestinationSelected = { state.destination = it },
                onImport = { importExecutor.importSingle(state.previewPlaylists, state.destination, state.destinationName) },
                onBack = { state.stage = DesktopImportStage.PREVIEW },
                onDismissRequest = onDismissRequest,
            )
        }
    }

    PopupContent(state.errorMessage) { message ->
        AlertDialog(
            onDismissRequest = { state.errorMessage = null },
            title = { Text(stringResource(Res.string.spotify_import_alert_title)) },
            text = { Text(message) },
            confirmButton = {
                TextButton(
                    onClick = { state.errorMessage = null },
                    shapes = ButtonDefaults.shapes(),
                ) { Text(stringResource(Res.string.ok)) }
            },
        )
    }
}
