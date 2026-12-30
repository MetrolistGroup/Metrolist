@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.android.spotifyimport

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.android.ui.component.TaskBottomSheet
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.back
import com.metrolist.shared.generated.resources.clear
import com.metrolist.shared.generated.resources.import_playlists
import com.metrolist.shared.generated.resources.select_all
import com.metrolist.shared.generated.resources.spotify_choose_playlists_supporting
import com.metrolist.shared.generated.resources.spotify_import_choose_destination
import com.metrolist.shared.generated.resources.spotify_import_picker_title
import com.metrolist.shared.generated.resources.spotify_import_review
import com.metrolist.shared.generated.resources.spotify_playlist_count
import com.metrolist.shared.generated.resources.spotify_playlist_track_count
import com.metrolist.shared.generated.resources.spotify_preview_summary
import com.metrolist.shared.generated.resources.spotify_selected_playlist_count
import com.metrolist.shared.generated.resources.spotify_track_limit_warning
import com.metrolist.shared.playlistimport.ImportPlaylistCheckbox
import com.metrolist.shared.playlistimport.ImportPlaylistSelection
import com.metrolist.shared.playlistimport.ImportRunningNotice
import com.metrolist.shared.playlistimport.ImportSongPicker
import com.metrolist.shared.playlistimport.ImportSongSelection
import com.metrolist.shared.playlistimport.PlaylistImportManager
import com.metrolist.shared.playlistimport.importSelectionCount
import com.metrolist.shared.spotifyimport.SpotifyImportManager
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.icons.MetrolistIcons
import meow.nyx.spotlib.PlaylistMeta
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.res.stringResource as androidStringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SpotifyPlaylistPickerSheet(
    title: String = stringResource(Res.string.spotify_import_picker_title),
    playlists: List<PlaylistMeta>,
    selectedUris: Set<String>,
    onSelectionChange: (Set<String>) -> Unit,
    onReview: () -> Unit,
    onDismiss: () -> Unit,
) {
    val allSelected = playlists.isNotEmpty() && selectedUris.size == playlists.size
    TaskBottomSheet(
        title = title,
        supportingText = stringResource(Res.string.spotify_choose_playlists_supporting),
        onDismissRequest = onDismiss,
        header = {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    pluralStringResource(
                        Res.plurals.spotify_selected_playlist_count,
                        selectedUris.size,
                        selectedUris.size,
                    ),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                TextButton(
                    onClick = {
                        onSelectionChange(
                            if (allSelected) emptySet() else playlists.mapTo(linkedSetOf(), PlaylistMeta::uri),
                        )
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(if (allSelected) Res.string.clear else Res.string.select_all))
                }
            }
        },
    ) {
        HorizontalDivider()
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(playlists, key = PlaylistMeta::uri) { playlist ->
                val selected = playlist.uri in selectedUris
                val rowShape = MaterialTheme.shapes.large
                Surface(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(rowShape)
                            .toggleable(
                                value = selected,
                                role = Role.Checkbox,
                            ) {
                                onSelectionChange(
                                    if (selected) selectedUris - playlist.uri else selectedUris + playlist.uri,
                                )
                            },
                    shape = rowShape,
                    color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SpotifyPlaylistArtwork(playlist.image, Modifier.size(52.dp))
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                playlist.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val details =
                                listOfNotNull(
                                    playlist.trackCount.takeIf { it > 0 }?.let {
                                        pluralStringResource(Res.plurals.spotify_playlist_track_count, it, it)
                                    },
                                    playlist.owner?.takeIf(String::isNotBlank),
                                    playlist.folderPath.takeIf(List<String>::isNotEmpty)?.joinToString(" /\u00a0"),
                                ).joinToString(" /\u00a0")
                            if (details.isNotBlank()) {
                                Text(
                                    details,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Checkbox(checked = selected, onCheckedChange = null)
                    }
                }
            }
        }
        HorizontalDivider()
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                Text(androidStringResource(android.R.string.cancel))
            }
            Spacer(Modifier.weight(1f))
            Button(onClick = onReview, enabled = selectedUris.isNotEmpty(), shapes = ButtonDefaults.shapes()) {
                Text(stringResource(Res.string.spotify_import_review, selectedUris.size))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SpotifyPlaylistPreviewSheet(
    title: String,
    playlists: List<SpotifyImportManager.LoadedPlaylist>,
    selection: ImportPlaylistSelection,
    manager: PlaylistImportManager,
    suggestedDestination: (Int) -> PlaylistEntity?,
    onBack: () -> Unit,
    onContinue: () -> Unit,
) {
    var index by remember(selection) { mutableIntStateOf(0) }
    val batch = playlists.size > 1
    TaskBottomSheet(
        title = title,
        supportingText =
            if (batch) {
                stringResource(
                    Res.string.spotify_preview_summary,
                    pluralStringResource(Res.plurals.spotify_playlist_count, selection.playlistCount, selection.playlistCount),
                    importSelectionCount(selection.selectedCount, selection.totalCount),
                )
            } else {
                null
            },
        onDismissRequest = onBack,
        modifier = Modifier.imePadding(),
    ) {
        if (batch) {
            ImportRunningNotice(Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(playlists) { position, playlist ->
                    PreviewPlaylistRow(
                        playlist = playlist,
                        selection = selection.selection(position),
                        active = position == index,
                        onSelect = { index = position },
                        modifier = Modifier.widthIn(max = 232.dp),
                    )
                }
            }
        } else {
            PreviewPlaylistRow(
                playlist = playlists.single(),
                selection = selection.selection(0),
                active = true,
                onSelect = null,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            )
        }
        if (playlists.any { it.reachedTrackLimit }) {
            Text(
                stringResource(Res.string.spotify_track_limit_warning),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        HorizontalDivider()
        ImportSongPicker(
            selection = selection.selection(index),
            manager = manager,
            suggestedDestination = suggestedDestination(index),
            modifier = Modifier.fillMaxWidth().weight(1f),
            showSummary = false,
        )
        HorizontalDivider()
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = onBack, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(Res.string.back))
            }
            Spacer(Modifier.weight(1f))
            Button(onClick = onContinue, enabled = selection.canImport, shapes = ButtonDefaults.shapes()) {
                Text(
                    if (batch) {
                        pluralStringResource(Res.plurals.import_playlists, selection.playlistCount)
                    } else {
                        stringResource(Res.string.spotify_import_choose_destination)
                    },
                )
            }
        }
    }
}

@Composable
private fun PreviewPlaylistRow(
    playlist: SpotifyImportManager.LoadedPlaylist,
    selection: ImportSongSelection,
    active: Boolean,
    onSelect: (() -> Unit)?,
    modifier: Modifier,
) {
    val highlight = active && onSelect != null
    Row(
        modifier =
            modifier
                .clip(MaterialTheme.shapes.medium)
                .background(if (highlight) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier =
                Modifier
                    .weight(1f)
                    .then(if (onSelect != null) Modifier.selectable(active, role = Role.Tab, onClick = onSelect) else Modifier)
                    .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SpotifyPlaylistArtwork(playlist.image, Modifier.size(40.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    playlist.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    importSelectionCount(selection.selectedCount, selection.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        ImportPlaylistCheckbox(selection, playlist.name)
    }
}

@Composable
private fun SpotifyPlaylistArtwork(
    imageUrl: String?,
    modifier: Modifier,
) {
    Box(
        modifier =
            modifier
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            MetrolistIcons.Outlined.LibraryMusic,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!imageUrl.isNullOrBlank()) {
            AsyncImage(
                url = imageUrl,
                modifier = Modifier.fillMaxSize(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
            )
        }
    }
}
