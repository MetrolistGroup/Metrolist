package com.metrolist.shared.ui.mobile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.metrolist.shared.api.playlistSongs
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.export_as_format
import com.metrolist.shared.generated.resources.export_collection
import com.metrolist.shared.generated.resources.exporting_collection
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.ui.components.CircularWavyProgressIndicator
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.utils.CollectionExportFormat
import com.metrolist.shared.utils.runCatchingCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** Unlike the playback loader, this fails when the full list is unavailable, so an export never silently misses songs. */
private suspend fun loadPlaylistExportSongs(
    playlist: PlaylistItem,
    database: MusicDatabase,
): List<SongItem> =
    when {
        playlist.id == "auto:liked" -> {
            checkNotNull(SongLikeState.awaitCompleteLikes()) { "Could not load complete liked songs" }
        }

        playlist.isLocal -> {
            loadPlaylistMenuSongs(playlist, database)
        }

        else -> {
            val sections =
                GlobalYouTubeRepository.instance
                    .getPlaylistResult(
                        playlist.id,
                        applyContentFilters = false,
                        allowOfflineFallback = false,
                        useLocalCache = true,
                    ).getOrThrow()
            val songs = sections.playlistSongs()
            // An unavailable playlist can load as a page with no header and no songs.
            check(songs.isNotEmpty() || sections["header"]?.firstOrNull() is PlaylistItem) { "Playlist is unavailable" }
            songs
        }
    }

/** Asks for a format and loads the songs. [onLoaded] receives the outcome after the dialog is dismissed. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun MobilePlaylistExportDialog(
    playlist: PlaylistItem,
    database: MusicDatabase,
    onDismiss: () -> Unit,
    onLoaded: (CollectionExportFormat, Result<List<SongItem>>) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var loading by remember(playlist) { mutableStateOf<Job?>(null) }

    AlertDialog(
        onDismissRequest = {
            loading?.cancel()
            onDismiss()
        },
        icon = { Icon(MetrolistIcons.Outlined.Share, contentDescription = null) },
        title = { Text(stringResource(Res.string.export_collection, playlist.title)) },
        text = {
            if (loading != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularWavyProgressIndicator()
                    Text(stringResource(Res.string.exporting_collection, playlist.title))
                }
            } else {
                Column(Modifier.fillMaxWidth()) {
                    CollectionExportFormat.entries.forEach { format ->
                        Text(
                            text = stringResource(Res.string.export_as_format, format.extension),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable(role = Role.Button) {
                                        loading =
                                            scope.launch {
                                                val songs = runCatchingCancellable { loadPlaylistExportSongs(playlist, database) }
                                                onDismiss()
                                                onLoaded(format, songs)
                                            }
                                    }.padding(vertical = 12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = {
                    loading?.cancel()
                    onDismiss()
                },
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(Res.string.cancel)) }
        },
    )
}
