/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.playlistimport

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.desktop.ui.components.AsyncImage
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.clear_search
import com.metrolist.shared.generated.resources.explicit
import com.metrolist.shared.generated.resources.import_picker_invalid_link
import com.metrolist.shared.generated.resources.import_picker_lookup_error
import com.metrolist.shared.generated.resources.import_picker_no_suggestions
import com.metrolist.shared.generated.resources.import_picker_preview
import com.metrolist.shared.generated.resources.import_picker_preview_stop
import com.metrolist.shared.generated.resources.import_picker_query
import com.metrolist.shared.generated.resources.import_picker_search_error
import com.metrolist.shared.generated.resources.import_picker_suggestions
import com.metrolist.shared.generated.resources.import_picker_title
import com.metrolist.shared.generated.resources.import_picker_use
import com.metrolist.shared.generated.resources.import_review_unskip
import com.metrolist.shared.generated.resources.search
import com.metrolist.shared.generated.resources.search_no_results
import com.metrolist.shared.generated.resources.skip
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlistimport.TrackReview
import com.metrolist.shared.playlistimport.searchReviewRecordings
import com.metrolist.shared.playlistimport.suggestions
import com.metrolist.shared.settings.displayNames
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.theme.ComponentShapes
import com.metrolist.shared.ui.theme.MdSpacing
import com.metrolist.shared.ui.utils.DragScrollableColumn
import com.metrolist.shared.utils.formatDuration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun RecordingPicker(
    review: TrackReview,
    selected: SongItem?,
    skipped: Boolean,
    onChoose: (SongItem) -> Unit,
    onToggleSkip: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val preview = remember { RecordingPreview(scope) }
    val suggestions =
        remember(review, selected) {
            review.suggestions(selected)
        }
    var choice by remember { mutableStateOf(selected) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<SongItem>?>(null) }
    var error by remember { mutableStateOf<StringResource?>(null) }
    var searching by remember { mutableStateOf(false) }
    var request by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(preview) {
        onDispose {
            request?.cancel()
            preview.stop()
        }
    }

    fun changeQuery(text: String) {
        request?.cancel()
        request = null
        if (results != null) preview.stop()
        searching = false
        error = null
        query = text
        results = null
    }

    fun submit() {
        val text = query.trim()
        if (text.isEmpty()) return
        changeQuery(text)
        preview.stop()
        searching = true
        request =
            scope.launch(start = CoroutineStart.LAZY) {
                try {
                    val found = searchReviewRecordings(GlobalYouTubeRepository.instance, text)
                    ensureActive()
                    results = found
                    if (found.isEmpty()) error = Res.string.search_no_results
                } catch (e: CancellationException) {
                    throw e
                } catch (failure: Exception) {
                    ensureActive()
                    error =
                        when (failure) {
                            is IllegalArgumentException -> Res.string.import_picker_invalid_link
                            is NoSuchElementException -> Res.string.import_picker_lookup_error
                            else -> Res.string.import_picker_search_error
                        }
                } finally {
                    if (request === coroutineContext[Job]) searching = false
                }
            }
        request?.start()
    }

    val recordings = results ?: suggestions
    val picked = choice?.takeIf { song -> !searching && recordings.any { it.id == song.id } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.import_picker_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MdSpacing.sm)) {
                val source = review.source
                RecordingDescription(
                    title = source.title,
                    artist = source.artist,
                    album = source.album,
                    duration = source.durationSeconds,
                )
                OutlinedTextField(
                    value = query,
                    onValueChange = ::changeQuery,
                    label = {
                        Text(stringResource(Res.string.import_picker_query), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .onPreviewKeyEvent { event ->
                                if (event.key == Key.Enter && event.type == KeyEventType.KeyDown) {
                                    submit()
                                    true
                                } else {
                                    false
                                }
                            },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }),
                    trailingIcon = {
                        Row {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = {
                                    preview.stop()
                                    changeQuery("")
                                }) {
                                    Icon(MetrolistIcons.Default.Clear, stringResource(Res.string.clear_search))
                                }
                            }
                            IconButton(onClick = ::submit, enabled = query.isNotBlank() && !searching) {
                                Icon(MetrolistIcons.Default.Search, stringResource(Res.string.search))
                            }
                        }
                    },
                )
                (error ?: preview.error)?.let {
                    Text(stringResource(it), color = MaterialTheme.colorScheme.error)
                }
                if (searching) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                } else {
                    if (results == null) {
                        Text(
                            stringResource(
                                if (recordings.isEmpty()) Res.string.import_picker_no_suggestions else Res.string.import_picker_suggestions,
                            ),
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                    key(recordings) {
                        DragScrollableColumn(
                            modifier = Modifier.heightIn(max = 344.dp),
                            verticalArrangement = Arrangement.spacedBy(MdSpacing.xxs),
                        ) {
                            items(recordings, key = { it.id }) { song ->
                                RecordingOption(song, picked?.id == song.id, preview) {
                                    if (song.id != preview.activeId) preview.stop()
                                    choice = song
                                }
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onToggleSkip) {
                    Text(stringResource(if (skipped) Res.string.import_review_unskip else Res.string.skip))
                }
                TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) }
            }
        },
        confirmButton = {
            Button(enabled = picked != null, onClick = { picked?.let(onChoose) }) {
                Text(stringResource(Res.string.import_picker_use))
            }
        },
    )
}

@Composable
private fun RecordingOption(
    song: SongItem,
    selected: Boolean,
    preview: RecordingPreview,
    onSelect: () -> Unit,
) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.small,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier =
                    Modifier
                        .weight(1f)
                        .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
                        .padding(MdSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MdSpacing.sm),
            ) {
                RadioButton(selected, onClick = null)
                song.thumbnail?.let {
                    AsyncImage(url = it, modifier = Modifier.size(42.dp).clip(ComponentShapes.SmallThumbnailShape))
                }
                RecordingDescription(
                    title = song.title,
                    artist = song.artists.displayNames(),
                    album = song.album?.name,
                    duration = song.duration,
                    explicit = song.isExplicit,
                )
            }
            val active = preview.activeId == song.id
            IconButton(onClick = { preview.toggle(song) }) {
                when {
                    active && preview.loading -> CircularProgressIndicator(Modifier.size(20.dp))
                    active -> Icon(MetrolistIcons.Default.Pause, stringResource(Res.string.import_picker_preview_stop))
                    else -> Icon(MetrolistIcons.Default.PlayArrow, stringResource(Res.string.import_picker_preview, song.title))
                }
            }
        }
    }
}

@Composable
private fun RecordingDescription(
    title: String,
    artist: String,
    album: String?,
    duration: Long?,
    explicit: Boolean = false,
) {
    val details =
        listOfNotNull(
            artist.takeIf { it.isNotBlank() },
            album?.takeIf { it.isNotBlank() },
            duration?.let { formatDuration(it * 1000) },
            if (explicit) stringResource(Res.string.explicit) else null,
        )
    Column {
        Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
        if (details.isNotEmpty()) {
            Text(
                details.joinToString(" · "),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
