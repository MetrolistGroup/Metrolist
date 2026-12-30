package com.metrolist.shared.playlistimport

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.already_in_playlist
import com.metrolist.shared.generated.resources.import_cancel
import com.metrolist.shared.generated.resources.import_compare_failed
import com.metrolist.shared.generated.resources.import_select_missing
import com.metrolist.shared.generated.resources.import_select_results
import com.metrolist.shared.generated.resources.import_selection_count
import com.metrolist.shared.generated.resources.import_track_metadata_pair
import com.metrolist.shared.generated.resources.import_update_local
import com.metrolist.shared.generated.resources.import_update_playlist
import com.metrolist.shared.generated.resources.import_update_synced
import com.metrolist.shared.generated.resources.import_updating_playlist
import com.metrolist.shared.generated.resources.search_no_results
import com.metrolist.shared.generated.resources.search_songs
import com.metrolist.shared.generated.resources.select_all
import com.metrolist.shared.generated.resources.undo
import com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.components.InlineSearchField
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.utils.DragScrollableColumn
import com.metrolist.shared.utils.formatDuration
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
fun importSelectionCount(
    selected: Int,
    total: Int,
): String = stringResource(Res.string.import_selection_count, selected, total)

@Composable
internal fun importTrackDetails(vararg parts: String?): String {
    var details = ""
    for (part in parts) {
        if (part.isNullOrBlank()) continue
        details = if (details.isEmpty()) part else stringResource(Res.string.import_track_metadata_pair, details, part)
    }
    return details
}

@Composable
internal fun ImportPlaylistCover(url: String?) {
    if (!url.isNullOrBlank()) {
        AsyncImage(url, Modifier.padding(end = 10.dp).size(36.dp), shape = MaterialTheme.shapes.small)
    }
}

private fun selectionState(
    selected: Int,
    total: Int,
) = when (selected) {
    0 -> ToggleableState.Off
    total -> ToggleableState.On
    else -> ToggleableState.Indeterminate
}

@Composable
fun ImportPlaylistCheckbox(
    selection: ImportSongSelection,
    label: String,
    enabled: Boolean = true,
) {
    TriStateCheckbox(
        state = selectionState(selection.selectedCount, selection.size),
        onClick = { selection.selectAll(!selection.allSelected) },
        modifier = Modifier.semantics { contentDescription = label },
        enabled = enabled && !selection.comparing && selection.size > 0,
    )
}

@Composable
fun ImportSongPicker(
    selection: ImportSongSelection,
    manager: PlaylistImportManager? = null,
    destination: PlaylistEntity? = null,
    suggestedDestination: PlaylistEntity? = null,
    enabled: Boolean = true,
    coverUrl: String? = null,
    modifier: Modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
    showSummary: Boolean = true,
    header: @Composable (() -> Unit)? = null,
) {
    key(selection) {
        val tracks = selection.tracks
        val listState = rememberLazyListState()
        var query by remember { mutableStateOf("") }
        val visible =
            remember(query) {
                val text = query.trim()
                if (text.isEmpty()) {
                    null
                } else {
                    tracks.indices.filter { index ->
                        val track = tracks[index]
                        track.title.contains(text, true) || track.artist.contains(text, true) ||
                            track.album.contains(text, true) || track.customTitle?.contains(text, true) == true
                    }
                }
            }
        val count = visible?.size ?: selection.size
        val checked = selection.checked
        val selected = if (visible == null) selection.selectedCount else remember(visible, checked) { visible.count { checked[it] } }
        val state = selectionState(selected, count)
        val editable = enabled && !selection.comparing
        val target = destination ?: selection.updateTarget ?: suggestedDestination
        val comparison = selection.comparison?.takeIf { it.playlist.id == target?.id }
        var failed by remember(target?.id) { mutableStateOf(false) }
        // Keep the comparison alive while scrolling, but cancel on a playlist or destination change.
        val scope = key(target?.id, manager) { rememberCoroutineScope() }
        BoxWithConstraints(modifier) {
            val scrollControls = maxHeight < 236.dp
            val controls: @Composable () -> Unit = {
                Column(Modifier.fillMaxWidth()) {
                    if (showSummary) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ImportPlaylistCover(coverUrl)
                            Text(importSelectionCount(selection.selectedCount, selection.size), style = MaterialTheme.typography.titleSmall)
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = if (header == null) 4.dp else 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (header != null) Box(Modifier.weight(1f)) { header() }
                        InlineSearchField(
                            query = query,
                            onQueryChange = {
                                query = it
                                listState.requestScrollToItem(0)
                            },
                            placeholder = stringResource(Res.string.search_songs),
                            modifier = if (header == null) Modifier.fillMaxWidth() else Modifier.fillMaxWidth(0.42f),
                        )
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            Modifier
                                .triStateToggleable(
                                    state = state,
                                    enabled = editable && count > 0,
                                    role = Role.Checkbox,
                                    onClick = { selection.setVisible(visible, state != ToggleableState.On) },
                                ).heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            TriStateCheckbox(state, onClick = null, enabled = editable && count > 0)
                            Text(
                                stringResource(if (visible == null) Res.string.select_all else Res.string.import_select_results),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                        if (manager != null && target != null && (visible == null || comparison != null)) {
                            MissingSongsAction(
                                target = target,
                                enabled = editable && tracks.isNotEmpty(),
                                confirmUpdate = destination == null,
                                canUndo = comparison != null,
                                onUndo = selection::undoComparison,
                                onCompare = {
                                    if (!selection.comparing) {
                                        scope.launch {
                                            selection.comparing = true
                                            failed = false
                                            try {
                                                val result = manager.missingSongs(target, tracks)
                                                ensureActive()
                                                selection.selectMissing(target, result, updateExisting = destination == null)
                                                if (query.isBlank() && !scrollControls) {
                                                    listState.requestScrollToItem(result.indexOfFirst { it }.coerceAtLeast(0))
                                                }
                                            } catch (_: Exception) {
                                                ensureActive()
                                                failed = true
                                            } finally {
                                                selection.comparing = false
                                            }
                                        }
                                    }
                                },
                            )
                        }
                    }
                    if (selection.comparing) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (failed) {
                        Text(
                            stringResource(Res.string.import_compare_failed),
                            Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    HorizontalDivider()
                }
            }
            Column(Modifier.fillMaxWidth()) {
                if (!scrollControls) controls()
                DragScrollableColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    state = listState,
                    desktopScrollbar = true,
                ) {
                    if (scrollControls) item(key = "controls") { controls() }
                    if (count == 0) item { Text(stringResource(Res.string.search_no_results), Modifier.padding(16.dp)) }
                    items(count, key = { visible?.get(it) ?: it }) { position ->
                        val index = visible?.get(position) ?: position
                        ImportSongRow(tracks[index], index, checked[index], editable, comparison?.missing?.get(index) == false) {
                            selection.setChecked(index, it)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MissingSongsAction(
    target: PlaylistEntity,
    enabled: Boolean,
    confirmUpdate: Boolean,
    canUndo: Boolean,
    onUndo: () -> Unit,
    onCompare: () -> Unit,
) {
    if (canUndo) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (confirmUpdate) {
                Text(
                    stringResource(Res.string.import_updating_playlist, target.name),
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            TextButton(enabled = enabled, onClick = onUndo) { Text(stringResource(Res.string.undo)) }
        }
        return
    }
    var confirm by remember(target.id) { mutableStateOf(false) }
    TextButton(
        enabled = enabled,
        onClick = { if (confirmUpdate) confirm = true else onCompare() },
    ) { Text(stringResource(Res.string.import_select_missing)) }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(Res.string.import_update_playlist, target.name)) },
            text = { Text(stringResource(if (target.isLocal) Res.string.import_update_local else Res.string.import_update_synced)) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    onCompare()
                }) { Text(stringResource(Res.string.import_select_missing)) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text(stringResource(Res.string.import_cancel)) }
            },
        )
    }
}

@Composable
private fun ImportSongRow(
    track: CsvTrack,
    index: Int,
    checked: Boolean,
    enabled: Boolean,
    alreadyAdded: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onToggle)
                .heightIn(min = 52.dp)
                .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Text(
            (index + 1).toString(),
            modifier = Modifier.width(34.dp),
            textAlign = TextAlign.End,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.weight(1f)) {
            Text(track.customTitle ?: track.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val details = importTrackDetails(track.artist, track.album)
            if (details.isNotBlank()) {
                Text(
                    details,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (alreadyAdded) {
                Text(
                    stringResource(Res.string.already_in_playlist),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        track.durationSeconds?.takeIf { it > 0L }?.let { seconds ->
            Text(
                formatDuration(seconds * 1000),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
