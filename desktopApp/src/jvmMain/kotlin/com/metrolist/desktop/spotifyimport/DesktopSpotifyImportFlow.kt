package com.metrolist.desktop.spotifyimport

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.import_error_track_limit
import com.metrolist.shared.generated.resources.import_provider_spotify
import com.metrolist.shared.generated.resources.spotify_import_error_load_playlists
import com.metrolist.shared.generated.resources.spotify_import_error_no_playlists
import com.metrolist.shared.generated.resources.spotify_import_error_sign_in_failed
import com.metrolist.shared.generated.resources.spotify_import_loading_library
import com.metrolist.shared.generated.resources.spotify_import_loading_playlists
import com.metrolist.shared.generated.resources.spotify_import_skipped_playlists
import com.metrolist.shared.network.sharedHttpEngine
import com.metrolist.shared.playlistimport.ImportErrorKey
import com.metrolist.shared.playlistimport.ImportException
import com.metrolist.shared.playlistimport.ImportSourceType
import com.metrolist.shared.playlistimport.PlaylistImportManager
import com.metrolist.shared.playlistimport.ReviewPlaylist
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.spotifyimport.SpotifyImportManager
import meow.nyx.spotlib.LogLevel
import meow.nyx.spotlib.PlaylistMeta
import meow.nyx.spotlib.SpotifyClient
import meow.nyx.spotlib.SpotifyConfig
import meow.nyx.spotlib.SpotifyLogger
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import java.util.logging.Logger

@Composable
internal fun DesktopSpotifyImportFlow(
    database: MusicDatabase,
    onDismissRequest: () -> Unit,
    onReviewReady: (List<ReviewPlaylist>) -> Unit,
) {
    val loadingLibrary = stringResource(Res.string.spotify_import_loading_library)
    val loadingPlaylists = stringResource(Res.string.spotify_import_loading_playlists)
    val noPlaylists = stringResource(Res.string.spotify_import_error_no_playlists)
    val signInFailed = stringResource(Res.string.spotify_import_error_sign_in_failed)
    val providerName = stringResource(Res.string.import_provider_spotify)
    val loadPlaylistsFailed = stringResource(Res.string.spotify_import_error_load_playlists)
    val logger = remember { Logger.getLogger("SpotifyImport") }
    val spotifyManager =
        remember {
            SpotifyImportManager(clientFactory = {
                SpotifyClient.create(
                    SpotifyConfig(
                        engine = sharedHttpEngine,
                        logLevel = LogLevel.SUMMARY,
                        logger = SpotifyLogger { _, message -> logger.fine(message) },
                    ),
                )
            }, loadStoredSession = { Settings.shared.spotifySession }, saveStoredSession = { Settings.shared.spotifySession = it })
        }
    val state = rememberDesktopImportFlowState()
    var spotifyPlaylists by remember { mutableStateOf<List<PlaylistMeta>>(emptyList()) }
    var authenticationFailed by remember { mutableStateOf(false) }

    DisposableEffect(spotifyManager) {
        onDispose {
            state.cancel()
            spotifyManager.close()
        }
    }

    fun authenticate(cookie: String) {
        if (state.isLoading) return
        authenticationFailed = false
        state.launchStep(
            title = loadingLibrary,
            source = providerName,
            fallbackStage = { DesktopImportStage.LOGIN },
            onFailure = { error ->
                logger.warning("Spotify authentication failed: ${error.message}")
                error.message ?: signInFailed
            },
            onStopped = { authenticationFailed = true },
        ) { onProgress ->
            spotifyManager.authenticate(cookie)
            onProgress(0, 0)
            spotifyPlaylists = spotifyManager.loadPlaylists()
            check(spotifyPlaylists.isNotEmpty()) { noPlaylists }
            state.showPicker()
        }
    }

    fun loadSelectedPlaylists() {
        val selected = state.selectedIds.mapNotNull { uri -> spotifyPlaylists.firstOrNull { it.uri == uri } }
        if (selected.isEmpty()) return
        state.launchStep(
            title = loadingPlaylists,
            source = providerName,
            fallbackStage = { if (spotifyManager.isAuthenticated) DesktopImportStage.PICKER else DesktopImportStage.LOGIN },
            onFailure = { error ->
                logger.warning("Failed to load selected playlists: ${error.message}")
                if ((error as? ImportException)?.errorKey == ImportErrorKey.TooManyTracks) {
                    getString(Res.string.import_error_track_limit, PlaylistImportManager.MAX_PLAYLIST_TRACKS)
                } else {
                    error.message ?: loadPlaylistsFailed
                }
            },
        ) { onProgress ->
            val result =
                spotifyManager.loadPlaylistsForImport(
                    selected,
                    onProgress = onProgress,
                    onError = { playlist, error ->
                        logger.warning("Failed to load Spotify playlist '${playlist.name}': ${error.message}")
                    },
                )
            if (result.failedCount > 0) {
                val details = result.failures.joinToString("\n") { "• ${it.playlistName}: ${it.reason}" }
                logger.warning("Skipped ${result.failedCount} playlists: $details")
                val summary =
                    getPluralString(
                        Res.plurals.spotify_import_skipped_playlists,
                        result.failedCount,
                        result.failedCount,
                    )
                state.errorMessage = "$summary\n\n$details"
            }
            state.showPreview(result.playlists)
        }
    }

    DesktopImportStages(
        state = state,
        database = database,
        providerName = providerName,
        provider = ImportSourceType.SPOTIFY,
        onDismissRequest = onDismissRequest,
        onReviewReady = onReviewReady,
        includeFavorites = true,
        loginContent = {
            SpotifyLoginDialog(
                isAuthenticating = state.isLoading,
                authenticationFailed = authenticationFailed,
                onDismissRequest = onDismissRequest,
                onSessionCookie = ::authenticate,
            )
        },
        pickerContent = {
            SpotifyPlaylistPickerDialog(
                playlists = spotifyPlaylists,
                selectedUris = state.selectedIds,
                onSelectionChange = { state.selectedIds = it },
                onReview = ::loadSelectedPlaylists,
                onDismissRequest = onDismissRequest,
            )
        },
    )
}
