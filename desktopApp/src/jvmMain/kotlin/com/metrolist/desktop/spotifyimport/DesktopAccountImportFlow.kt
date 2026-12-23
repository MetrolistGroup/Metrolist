package com.metrolist.desktop.spotifyimport

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.import_error_generic
import com.metrolist.shared.generated.resources.import_error_load_failed
import com.metrolist.shared.generated.resources.import_error_no_tracks_to_import
import com.metrolist.shared.playlistimport.ImportErrorKey
import com.metrolist.shared.playlistimport.ImportException
import com.metrolist.shared.playlistimport.ImportSourceType
import com.metrolist.shared.playlistimport.ReviewPlaylist
import com.metrolist.shared.spotifyimport.SpotifyImportManager
import org.jetbrains.compose.resources.getString
import java.util.logging.Logger

@Composable
@Suppress("FunctionName")
internal fun DesktopAccountImportFlow(
    database: MusicDatabase,
    providerName: String,
    provider: ImportSourceType,
    logger: Logger,
    authenticationTitle: String,
    playlistLoadingTitle: String,
    noPlaylists: String,
    signInFailed: String,
    authenticationFailureLog: String,
    playlistFailureLog: String,
    onDismissRequest: () -> Unit,
    onReviewReady: (List<ReviewPlaylist>) -> Unit,
    onClose: () -> Unit = {},
    loginContent: @Composable (
        onCredentials: (suspend () -> Unit, suspend () -> List<DesktopImportPlaylist>) -> Unit,
    ) -> Unit,
    playlistPicker: @Composable (
        playlists: List<DesktopImportPlaylist>,
        selectedIds: Set<String>,
        onSelectionChange: (Set<String>) -> Unit,
        onReview: () -> Unit,
        onDismissRequest: () -> Unit,
    ) -> Unit,
    loadSelectedPlaylists: suspend (
        List<DesktopImportPlaylist>,
        (current: Int, total: Int) -> Unit,
    ) -> List<SpotifyImportManager.LoadedPlaylist>,
) {
    val state = rememberDesktopImportFlowState()
    var providerPlaylists by remember { mutableStateOf<List<DesktopImportPlaylist>>(emptyList()) }

    DisposableEffect(Unit) {
        onDispose {
            state.cancel()
            onClose()
        }
    }

    fun authenticate(
        authenticate: suspend () -> Unit,
        loadPlaylists: suspend () -> List<DesktopImportPlaylist>,
    ) = state.launchStep(
        title = authenticationTitle,
        source = providerName,
        fallbackStage = { DesktopImportStage.LOGIN },
        onFailure = { error ->
            logger.warning("$authenticationFailureLog: ${error.message}")
            if (error is ImportException) resolveAccountImportError(error) else error.message ?: signInFailed
        },
    ) { onProgress ->
        authenticate()
        onProgress(0, 0)
        providerPlaylists = loadPlaylists()
        check(providerPlaylists.isNotEmpty()) { noPlaylists }
        state.showPicker()
    }

    fun loadSelected() {
        val selected = state.selectedIds.mapNotNull { id -> providerPlaylists.firstOrNull { it.id == id } }
        if (selected.isEmpty()) return
        state.launchStep(
            title = playlistLoadingTitle,
            source = providerName,
            fallbackStage = { DesktopImportStage.PICKER },
            onFailure = { error ->
                logger.warning("$playlistFailureLog: ${error.message}")
                resolveAccountImportError(error)
            },
        ) { onProgress -> state.showPreview(loadSelectedPlaylists(selected, onProgress)) }
    }

    DesktopImportStages(
        state = state,
        database = database,
        providerName = providerName,
        provider = provider,
        onDismissRequest = onDismissRequest,
        onReviewReady = onReviewReady,
        loginContent = { loginContent(::authenticate) },
        pickerContent = {
            playlistPicker(
                providerPlaylists,
                state.selectedIds,
                { state.selectedIds = it },
                ::loadSelected,
                onDismissRequest,
            )
        },
    )
}

private suspend fun resolveAccountImportError(error: Exception): String =
    when ((error as? ImportException)?.errorKey) {
        ImportErrorKey.NoTracksToImport -> getString(Res.string.import_error_no_tracks_to_import)
        null -> error.message ?: getString(Res.string.import_error_load_failed, "")
        else -> getString(Res.string.import_error_generic)
    }
