@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.desktop.spotifyimport

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.rememberDialogState
import com.metrolist.desktop.ui.DesktopDensityProvider
import com.metrolist.desktop.window.ClearWindowContentOnDispose
import com.metrolist.desktop.window.DesktopDialogWindow
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.action_import
import com.metrolist.shared.generated.resources.back
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.clear_selection
import com.metrolist.shared.generated.resources.favorites
import com.metrolist.shared.generated.resources.import_playlists
import com.metrolist.shared.generated.resources.import_playlists_notice
import com.metrolist.shared.generated.resources.import_review_playlists
import com.metrolist.shared.generated.resources.n_song
import com.metrolist.shared.generated.resources.playlist_name
import com.metrolist.shared.generated.resources.select_all
import com.metrolist.shared.generated.resources.spotify_import_choose_destination
import com.metrolist.shared.generated.resources.spotify_import_create_new_local_playlist
import com.metrolist.shared.generated.resources.spotify_import_create_new_playlist
import com.metrolist.shared.generated.resources.spotify_import_destination_description
import com.metrolist.shared.generated.resources.spotify_import_existing_playlists
import com.metrolist.shared.generated.resources.spotify_import_limit_warning
import com.metrolist.shared.generated.resources.spotify_import_picker_description
import com.metrolist.shared.generated.resources.spotify_import_picker_title
import com.metrolist.shared.generated.resources.spotify_import_playlist_label
import com.metrolist.shared.generated.resources.spotify_import_review
import com.metrolist.shared.generated.resources.spotify_import_selected_count
import com.metrolist.shared.generated.resources.spotify_playlist_count
import com.metrolist.shared.generated.resources.spotify_playlist_track_count
import com.metrolist.shared.generated.resources.spotify_preview_summary
import com.metrolist.shared.playlistimport.ImportPlaylistCheckbox
import com.metrolist.shared.playlistimport.ImportPlaylistSelection
import com.metrolist.shared.playlistimport.ImportRunningNotice
import com.metrolist.shared.playlistimport.ImportSongPicker
import com.metrolist.shared.playlistimport.ImportSongSelection
import com.metrolist.shared.playlistimport.PlaylistImportManager
import com.metrolist.shared.playlistimport.PlaylistImportManager.Destination
import com.metrolist.shared.playlistimport.importSelectionCount
import com.metrolist.shared.spotifyimport.SpotifyImportManager
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.utils.DragScrollableColumn
import meow.nyx.spotlib.PlaylistMeta
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun SpotifyPlaylistPickerDialog(
    title: String = stringResource(Res.string.spotify_import_picker_title),
    playlists: List<PlaylistMeta>,
    selectedUris: Set<String>,
    onSelectionChange: (Set<String>) -> Unit,
    onReview: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    DesktopDialogWindow(
        onCloseRequest = onDismissRequest,
        title = title,
        state = rememberDialogState(width = 760.dp, height = 720.dp),
        visible = true,
    ) {
        ClearWindowContentOnDispose(awtDialog)
        DesktopDensityProvider {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 22.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            title,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            stringResource(Res.string.spotify_import_picker_description),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(Res.string.spotify_import_selected_count, selectedUris.size),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            TextButton(
                                onClick = {
                                    onSelectionChange(
                                        if (selectedUris.size ==
                                            playlists.size
                                        ) {
                                            emptySet()
                                        } else {
                                            playlists.mapTo(linkedSetOf()) { it.uri }
                                        },
                                    )
                                },
                                shapes = ButtonDefaults.shapes(),
                            ) {
                                Text(
                                    stringResource(
                                        if (selectedUris.size ==
                                            playlists.size
                                        ) {
                                            Res.string.clear_selection
                                        } else {
                                            Res.string.select_all
                                        },
                                    ),
                                )
                            }
                        }
                    }
                    HorizontalDivider()
                    DragScrollableColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentPadding = PaddingValues(20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(playlists, key = PlaylistMeta::uri) { playlist ->
                            val selected = playlist.uri in selectedUris
                            val shape = RoundedCornerShape(14.dp)
                            Surface(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(shape)
                                        .toggleable(
                                            value = selected,
                                            role = Role.Checkbox,
                                            onValueChange = {
                                                onSelectionChange(
                                                    if (selected) selectedUris - playlist.uri else selectedUris + playlist.uri,
                                                )
                                            },
                                        ),
                                shape = shape,
                                color =
                                    if (selected) {
                                        MaterialTheme.colorScheme.secondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLow
                                    },
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    SpotifyArtwork(playlist.image, playlist.name)
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(
                                            playlist.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            listOfNotNull(
                                                playlist.owner?.takeIf(String::isNotBlank),
                                                playlist.trackCount.takeIf { it > 0 }?.let {
                                                    pluralStringResource(Res.plurals.spotify_playlist_track_count, it, it)
                                                },
                                            ).joinToString(" /\u00a0").ifBlank { stringResource(Res.string.spotify_import_playlist_label) },
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Checkbox(checked = selected, onCheckedChange = null)
                                }
                            }
                        }
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = onDismissRequest, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.cancel)) }
                        Spacer(Modifier.width(12.dp))
                        Button(enabled = selectedUris.isNotEmpty(), onClick = onReview, shapes = ButtonDefaults.shapes()) {
                            Text(stringResource(Res.string.spotify_import_review, selectedUris.size))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SpotifyPlaylistPreviewDialog(
    providerName: String,
    playlists: List<SpotifyImportManager.LoadedPlaylist>,
    choices: ImportPlaylistSelection,
    manager: PlaylistImportManager,
    destination: PlaylistEntity?,
    suggestedDestination: PlaylistEntity?,
    selectedIndex: Int,
    onPlaylistSelected: (Int) -> Unit,
    onBack: () -> Unit,
    onContinue: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    val current = playlists[selectedIndex]
    val title = pluralStringResource(Res.plurals.import_review_playlists, playlists.size, providerName)
    DesktopDialogWindow(
        onCloseRequest = onDismissRequest,
        title = title,
        state = rememberDialogState(width = 980.dp, height = 760.dp),
        visible = true,
    ) {
        ClearWindowContentOnDispose(awtDialog)
        DesktopDensityProvider {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text(
                            stringResource(
                                Res.string.spotify_preview_summary,
                                pluralStringResource(Res.plurals.spotify_playlist_count, playlists.size, playlists.size),
                                pluralStringResource(Res.plurals.spotify_playlist_track_count, choices.totalCount, choices.totalCount),
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        ImportRunningNotice()
                    }
                    HorizontalDivider()
                    Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
                        DragScrollableColumn(
                            modifier = Modifier.fillMaxWidth(0.28f).fillMaxHeight(),
                            contentPadding = PaddingValues(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            desktopScrollbar = true,
                        ) {
                            itemsIndexed(playlists) { index, playlist ->
                                val selected = index == selectedIndex
                                val selection = choices.selection(index)
                                val colors = MaterialTheme.colorScheme
                                Row(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(if (selected) colors.primary.copy(alpha = 0.14f) else colors.surface),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(
                                        modifier =
                                            Modifier
                                                .weight(1f)
                                                .selectable(
                                                    selected = selected,
                                                    role = Role.Tab,
                                                    onClick = { onPlaylistSelected(index) },
                                                ).padding(start = 12.dp, top = 10.dp, bottom = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        SpotifyArtwork(playlist.image, playlist.name, 44)
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                playlist.name,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                previewTrackCount(selection),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    ImportPlaylistCheckbox(selection, playlist.name)
                                }
                            }
                        }
                        VerticalDivider()
                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            if (current.reachedTrackLimit) {
                                Text(
                                    stringResource(Res.string.spotify_import_limit_warning),
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            key(selectedIndex) {
                                val selection = choices.selection(selectedIndex)
                                ImportSongPicker(
                                    selection = selection,
                                    manager = manager,
                                    destination = destination,
                                    suggestedDestination = suggestedDestination,
                                    modifier = Modifier.fillMaxWidth().weight(1f),
                                    showSummary = false,
                                    header = { ImportSourceHeader(current.name, current.image, selection) },
                                )
                            }
                        }
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                importSelectionCount(choices.selectedCount, choices.totalCount),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                pluralStringResource(Res.plurals.spotify_playlist_count, choices.playlistCount, choices.playlistCount),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        OutlinedButton(onClick = onBack, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.back)) }
                        Spacer(Modifier.width(12.dp))
                        Button(onClick = onContinue, enabled = choices.canImport, shapes = ButtonDefaults.shapes()) {
                            Text(
                                if (playlists.size == 1) {
                                    stringResource(Res.string.spotify_import_choose_destination)
                                } else {
                                    pluralStringResource(Res.plurals.import_playlists, choices.playlistCount)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun previewTrackCount(selection: ImportSongSelection): String {
    val total = selection.size
    return if (selection.selectedCount == total) {
        pluralStringResource(Res.plurals.spotify_playlist_track_count, total, total)
    } else {
        importSelectionCount(selection.selectedCount, total)
    }
}

@Composable
private fun ImportSourceHeader(
    title: String,
    image: String?,
    selection: ImportSongSelection,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        SpotifyArtwork(image, title)
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(previewTrackCount(selection), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun DesktopImportDestinationDialog(
    selection: ImportSongSelection,
    manager: PlaylistImportManager,
    sourceName: String,
    coverUrl: String?,
    playlistName: String,
    existingPlaylists: List<PlaylistEntity>,
    selectedDestination: Destination,
    includeFavorites: Boolean = false,
    includeSynced: Boolean = true,
    sourcePlaylistCount: Int = 1,
    showRunningNotice: Boolean = false,
    enabled: Boolean = true,
    onNameChange: (String) -> Unit,
    onDestinationSelected: (Destination) -> Unit,
    onImport: () -> Unit,
    onBack: (() -> Unit)? = null,
    onDismissRequest: () -> Unit,
) {
    val title =
        if (onBack != null) {
            stringResource(Res.string.spotify_import_choose_destination)
        } else {
            pluralStringResource(Res.plurals.import_playlists, sourcePlaylistCount)
        }
    val existing = (selectedDestination as? Destination.EXISTING)?.playlist
    val creating = selectedDestination == Destination.NewSynced || selectedDestination == Destination.NewLocal
    DesktopDialogWindow(
        onCloseRequest = onDismissRequest,
        title = title,
        state = rememberDialogState(width = 940.dp, height = 680.dp),
        visible = true,
    ) {
        ClearWindowContentOnDispose(awtDialog)
        DesktopDensityProvider {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        if (showRunningNotice) {
                            ImportRunningNotice()
                        } else if (selection.selectedCount >= 1000) {
                            Text(
                                pluralStringResource(
                                    Res.plurals.import_playlists_notice,
                                    sourcePlaylistCount,
                                    pluralStringResource(Res.plurals.n_song, selection.selectedCount, selection.selectedCount),
                                    sourcePlaylistCount,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        } else if (includeSynced) {
                            Text(
                                stringResource(Res.string.spotify_import_destination_description),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth().weight(1f)) {
                        DragScrollableColumn(
                            modifier = Modifier.fillMaxWidth(0.38f).fillMaxHeight(),
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            desktopScrollbar = true,
                        ) {
                            item {
                                DestinationOption(
                                    stringResource(Res.string.spotify_import_create_new_local_playlist),
                                    selectedDestination == Destination.NewLocal,
                                ) { onDestinationSelected(Destination.NewLocal) }
                            }
                            if (includeSynced) {
                                item {
                                    DestinationOption(
                                        stringResource(Res.string.spotify_import_create_new_playlist),
                                        selectedDestination == Destination.NewSynced,
                                    ) { onDestinationSelected(Destination.NewSynced) }
                                }
                            }
                            if (creating) {
                                item {
                                    OutlinedTextField(
                                        value = playlistName,
                                        onValueChange = onNameChange,
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                        singleLine = true,
                                        label = { Text(stringResource(Res.string.playlist_name)) },
                                    )
                                }
                            }
                            if (includeFavorites) {
                                item {
                                    DestinationOption(stringResource(Res.string.favorites), selectedDestination == Destination.Favorites) {
                                        onDestinationSelected(Destination.Favorites)
                                    }
                                }
                            }
                            if (existingPlaylists.isNotEmpty()) {
                                item {
                                    Text(
                                        stringResource(Res.string.spotify_import_existing_playlists),
                                        modifier = Modifier.padding(start = 10.dp, top = 12.dp, bottom = 4.dp),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            items(existingPlaylists, key = PlaylistEntity::id) { playlist ->
                                DestinationOption(playlist.name, existing?.id == playlist.id) {
                                    onDestinationSelected(Destination.EXISTING(playlist))
                                }
                            }
                        }
                        VerticalDivider()
                        ImportSongPicker(
                            selection = selection,
                            manager = manager,
                            destination = existing,
                            enabled = enabled,
                            modifier = Modifier.fillMaxHeight().weight(1f),
                            showSummary = false,
                            header = { ImportSourceHeader(sourceName, coverUrl, selection) },
                        )
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            importSelectionCount(selection.selectedCount, selection.size),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        OutlinedButton(onClick = onBack ?: onDismissRequest, shapes = ButtonDefaults.shapes()) {
                            Text(stringResource(if (onBack != null) Res.string.back else Res.string.cancel))
                        }
                        Spacer(Modifier.width(12.dp))
                        Button(
                            enabled = enabled && selection.canImport && (!creating || playlistName.isNotBlank()),
                            onClick = onImport,
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Text(stringResource(Res.string.action_import))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DestinationOption(
    label: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
                .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, modifier = Modifier.padding(start = 10.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SpotifyArtwork(
    imageUrl: String?,
    name: String,
    size: Int = 52,
) {
    Surface(
        modifier = Modifier.size(size.dp),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                name
                    .trim()
                    .firstOrNull()
                    ?.uppercase()
                    .orEmpty(),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            if (!imageUrl.isNullOrBlank()) {
                AsyncImage(
                    url = imageUrl,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}
