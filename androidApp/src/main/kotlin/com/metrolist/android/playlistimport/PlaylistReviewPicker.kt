/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.android.playlistimport

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.clear_search
import com.metrolist.shared.generated.resources.explicit
import com.metrolist.shared.generated.resources.import_picker_invalid_link
import com.metrolist.shared.generated.resources.import_picker_lookup_error
import com.metrolist.shared.generated.resources.import_picker_no_suggestions
import com.metrolist.shared.generated.resources.import_picker_preview
import com.metrolist.shared.generated.resources.import_picker_preview_error
import com.metrolist.shared.generated.resources.import_picker_preview_shared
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
import com.metrolist.shared.playlistimport.ReviewChoice
import com.metrolist.shared.playlistimport.ReviewRow
import com.metrolist.shared.playlistimport.searchReviewRecordings
import com.metrolist.shared.playlistimport.suggestions
import com.metrolist.shared.settings.displayNames
import com.metrolist.shared.ui.components.SheetHeader
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.utils.formatDuration
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ColumnScope.PlaylistReviewPicker(
    row: ReviewRow,
    repository: YouTubeRepository,
    onDismiss: () -> Unit,
) {
    val preview = rememberRecordingPreview()
    val focus = LocalFocusManager.current
    val current = row.choiceIfIncluded.song
    val source = row.review.source
    val suggestions =
        remember(row.review, current) {
            row.review.suggestions(current)
        }
    var selectedId by rememberSaveable { mutableStateOf(current?.id) }
    val field = rememberTextFieldState()
    val query = field.text.toString()
    var submitted by rememberSaveable { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var found by remember(submitted, attempt) { mutableStateOf<List<SongItem>?>(null) }
    var searchError by remember(submitted, attempt) { mutableStateOf<StringResource?>(null) }
    val searching = submitted != null && found == null && searchError == null
    val recordings = if (submitted == null) suggestions else found.orEmpty()
    val selected = recordings.firstOrNull { it.id == selectedId }

    LaunchedEffect(submitted, attempt) {
        val text = submitted ?: return@LaunchedEffect
        try {
            val results = searchReviewRecordings(repository, text)
            found = results
            if (results.isEmpty()) searchError = Res.string.search_no_results
        } catch (e: CancellationException) {
            throw e
        } catch (_: IllegalArgumentException) {
            searchError = Res.string.import_picker_invalid_link
        } catch (_: NoSuchElementException) {
            searchError = Res.string.import_picker_lookup_error
        } catch (_: Exception) {
            searchError = Res.string.import_picker_search_error
        }
    }

    LaunchedEffect(query) {
        if (submitted != null && submitted != query.trim()) {
            preview.stop()
            submitted = null
        }
    }

    fun submit() {
        if (query.isBlank() || searching) return
        focus.clearFocus()
        preview.stop()
        submitted = query.trim()
        attempt++
    }

    val keyboardVisible = WindowInsets.ime.asPaddingValues().calculateBottomPadding() > 0.dp
    if (!keyboardVisible) {
        SheetHeader(
            title = stringResource(Res.string.import_picker_title),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            actions = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) } },
        )
    }
    LazyColumn(
        modifier = Modifier.weight(1f).fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            RecordingDescription(
                title = source.title.ifBlank { source.videoId ?: source.directReference.orEmpty() },
                artist = source.artist,
                album = source.album,
                duration = source.durationSeconds,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
        item {
            OutlinedTextField(
                state = field,
                label = { Text(stringResource(Res.string.search)) },
                supportingText = { Text(stringResource(Res.string.import_picker_query)) },
                lineLimits = TextFieldLineLimits.SingleLine,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                onKeyboardAction = { submit() },
                trailingIcon = {
                    Row {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { field.clearText() }) {
                                Icon(MetrolistIcons.Default.Clear, stringResource(Res.string.clear_search))
                            }
                        }
                        IconButton(onClick = ::submit, enabled = query.isNotBlank() && !searching) {
                            Icon(MetrolistIcons.Default.Search, stringResource(Res.string.search))
                        }
                    }
                },
            )
        }
        if (searching) {
            item { CircularProgressIndicator(Modifier.padding(8.dp).size(24.dp)) }
        } else if (submitted == null) {
            item {
                Text(
                    stringResource(
                        if (recordings.isEmpty()) Res.string.import_picker_no_suggestions else Res.string.import_picker_suggestions,
                    ),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }
        searchError?.let { message ->
            item {
                Text(
                    stringResource(message),
                    modifier = Modifier.padding(horizontal = 8.dp),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        items(recordings, key = { it.id }) { song ->
            RecordingOption(song, selectedId == song.id, preview) {
                focus.clearFocus()
                if (song.id != preview.playingId && song.id != preview.loadingId) preview.stop()
                selectedId = song.id
            }
        }
    }
    if (!keyboardVisible) {
        HorizontalDivider()
        if (preview.failed) {
            Text(
                stringResource(
                    if (preview.sharedPlayback) Res.string.import_picker_preview_shared else Res.string.import_picker_preview_error,
                ),
                modifier = Modifier.padding(horizontal = 16.dp),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(onClick = {
                row.toggleSkip()
                onDismiss()
            }) {
                Text(stringResource(if (row.choice.skipped) Res.string.import_review_unskip else Res.string.skip))
            }
            Button(
                modifier = Modifier.weight(1f),
                shapes = ButtonDefaults.shapes(),
                enabled = selected != null,
                onClick = {
                    selected?.let {
                        row.choose(ReviewChoice(it))
                        onDismiss()
                    }
                },
            ) {
                Text(stringResource(Res.string.import_picker_use))
            }
        }
    }
}

@Composable
private fun RecordingOption(
    song: SongItem,
    selected: Boolean,
    preview: RecordingPreview,
    onSelect: () -> Unit,
) {
    val active = preview.playingId == song.id || preview.loadingId == song.id
    Surface(
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.large,
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier =
                    Modifier
                        .weight(1f)
                        .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
                        .padding(horizontal = 10.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected, onClick = null)
                AsyncImage(url = song.thumbnail, modifier = Modifier.size(44.dp), shape = MaterialTheme.shapes.small)
                RecordingDescription(
                    title = song.title,
                    artist = song.artists.displayNames(),
                    album = song.album?.name,
                    duration = song.duration,
                    explicit = song.isExplicit,
                    modifier = Modifier.weight(1f),
                )
            }
            IconButton(onClick = { preview.toggle(song) }) {
                when {
                    preview.loadingId == song.id -> CircularProgressIndicator(Modifier.size(20.dp))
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
    modifier: Modifier = Modifier,
    explicit: Boolean = false,
) {
    val details =
        listOfNotNull(
            artist.takeIf(String::isNotBlank),
            album?.takeIf(String::isNotBlank),
            duration?.takeIf { it > 0 }?.let { formatDuration(it * 1000) },
            if (explicit) stringResource(Res.string.explicit) else null,
        )
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (details.isNotEmpty()) {
            Text(
                details.joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
