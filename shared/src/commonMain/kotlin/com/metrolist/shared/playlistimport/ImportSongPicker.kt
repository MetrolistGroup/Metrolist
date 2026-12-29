package com.metrolist.shared.playlistimport

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.apply
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.deselect_all
import com.metrolist.shared.generated.resources.import_compare_failed
import com.metrolist.shared.generated.resources.import_select_missing
import com.metrolist.shared.generated.resources.import_select_songs
import com.metrolist.shared.generated.resources.search_no_results
import com.metrolist.shared.generated.resources.search_songs
import com.metrolist.shared.generated.resources.select_all
import com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.components.InlineSearchField
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.utils.DragScrollableColumn
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

// Index by source position so repeated recordings can be checked independently.
class ImportSongSelection(
    val tracks: List<CsvTrack>,
) {
    internal var checked by mutableStateOf(BooleanArray(tracks.size) { true })
    val selectedCount by derivedStateOf { checked.count { it } }
    val hasSelection get() = selectedCount > 0
    internal val allSelected get() = selectedCount == tracks.size
    val selectedTracks get() = if (allSelected) tracks else tracks.filterIndexed { index, _ -> checked[index] }

    fun applyTo(data: ImportedPlaylistData): ImportedPlaylistData =
        if (allSelected) data else data.copy(tracks = selectedTracks, sourceYouTubePlaylistId = null)
}

@Composable
internal fun ImportPlaylistCover(url: String?) {
    if (!url.isNullOrBlank()) {
        AsyncImage(url, Modifier.padding(end = 10.dp).size(36.dp), shape = MaterialTheme.shapes.small)
    }
}

@Composable
fun ImportSongPicker(
    selection: ImportSongSelection,
    manager: PlaylistImportManager,
    destination: PlaylistEntity?,
    enabled: Boolean = true,
    coverUrl: String? = null,
) {
    var open by remember(selection) { mutableStateOf(false) }
    val tracks = selection.tracks
    TextButton(onClick = { open = true }, enabled = enabled) {
        ImportPlaylistCover(coverUrl)
        Text(stringResource(Res.string.import_select_songs, selection.selectedCount, tracks.size))
    }
    if (!open) return

    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var checked by remember(selection) { mutableStateOf(selection.checked) }
    var query by remember { mutableStateOf("") }
    var comparing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val count = remember(checked) { checked.count { it } }
    val visible =
        remember(tracks, query) {
            tracks.indices.filter { index ->
                val track = tracks[index]
                query.isBlank() || track.title.contains(query, true) || track.artist.contains(query, true) ||
                    track.album.contains(query, true) || track.customTitle?.contains(query, true) == true
            }
        }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(Res.string.import_select_songs, count, tracks.size)) },
        text = {
            Column {
                InlineSearchField(
                    query = query,
                    onQueryChange = {
                        query = it
                        listState.requestScrollToItem(0)
                    },
                    placeholder = stringResource(Res.string.search_songs),
                )
                FlowRow {
                    val all = visible.isNotEmpty() && visible.all { checked[it] }
                    TextButton(
                        onClick = { checked = checked.copyOf().also { copy -> visible.forEach { copy[it] = !all } } },
                        enabled = !comparing && visible.isNotEmpty(),
                    ) {
                        Text(stringResource(if (all) Res.string.deselect_all else Res.string.select_all))
                    }
                    if (destination != null && query.isBlank()) {
                        TextButton(
                            enabled = !comparing,
                            onClick = {
                                comparing = true
                                failed = false
                                scope.launch {
                                    try {
                                        checked = manager.missingSongs(destination, tracks)
                                        if (query.isBlank()) listState.requestScrollToItem(checked.indexOfFirst { it }.coerceAtLeast(0))
                                    } catch (_: Exception) {
                                        ensureActive()
                                        failed = true
                                    } finally {
                                        comparing = false
                                    }
                                }
                            },
                        ) { Text(stringResource(Res.string.import_select_missing)) }
                    }
                }
                if (comparing) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (failed) Text(stringResource(Res.string.import_compare_failed), color = MaterialTheme.colorScheme.error)
                if (visible.isEmpty()) Text(stringResource(Res.string.search_no_results))
                DragScrollableColumn(Modifier.heightIn(max = 360.dp), state = listState) {
                    items(visible, key = { it }) { index ->
                        val track = tracks[index]
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .toggleable(checked[index], enabled = !comparing, role = Role.Checkbox) { value ->
                                        checked = checked.copyOf().also { it[index] = value }
                                    }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked[index], onCheckedChange = null, enabled = !comparing)
                            Column(Modifier.padding(start = 12.dp)) {
                                Text(track.customTitle ?: track.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                val details = listOf(track.artist, track.album).filter(String::isNotBlank).joinToString(" · ")
                                if (details.isNotBlank()) {
                                    Text(
                                        details,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text(stringResource(Res.string.cancel)) } },
        confirmButton = {
            TextButton(
                enabled = !comparing,
                onClick = {
                    selection.checked = checked
                    open = false
                },
            ) { Text(stringResource(Res.string.apply)) }
        },
    )
}
