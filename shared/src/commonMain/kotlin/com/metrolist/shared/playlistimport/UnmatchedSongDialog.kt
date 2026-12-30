package com.metrolist.shared.playlistimport

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.back
import com.metrolist.shared.generated.resources.deselect_all
import com.metrolist.shared.generated.resources.explicit
import com.metrolist.shared.generated.resources.import_cancel
import com.metrolist.shared.generated.resources.import_review_change
import com.metrolist.shared.generated.resources.import_review_choose
import com.metrolist.shared.generated.resources.import_review_confirm_partial
import com.metrolist.shared.generated.resources.import_review_failed
import com.metrolist.shared.generated.resources.import_review_hide
import com.metrolist.shared.generated.resources.import_review_hint
import com.metrolist.shared.generated.resources.import_review_import
import com.metrolist.shared.generated.resources.import_review_keep_reviewing
import com.metrolist.shared.generated.resources.import_review_matches
import com.metrolist.shared.generated.resources.import_review_needs
import com.metrolist.shared.generated.resources.import_review_no_match
import com.metrolist.shared.generated.resources.import_review_no_suggestions
import com.metrolist.shared.generated.resources.import_review_none_pending
import com.metrolist.shared.generated.resources.import_review_none_ready
import com.metrolist.shared.generated.resources.import_review_none_skipped
import com.metrolist.shared.generated.resources.import_review_preview
import com.metrolist.shared.generated.resources.import_review_preview_failed
import com.metrolist.shared.generated.resources.import_review_queued
import com.metrolist.shared.generated.resources.import_review_ready
import com.metrolist.shared.generated.resources.import_review_repeat_entry
import com.metrolist.shared.generated.resources.import_review_replacement
import com.metrolist.shared.generated.resources.import_review_retry
import com.metrolist.shared.generated.resources.import_review_retry_countdown
import com.metrolist.shared.generated.resources.import_review_retry_countdown_short
import com.metrolist.shared.generated.resources.import_review_retry_failed
import com.metrolist.shared.generated.resources.import_review_retry_offline
import com.metrolist.shared.generated.resources.import_review_retry_offline_short
import com.metrolist.shared.generated.resources.import_review_search
import com.metrolist.shared.generated.resources.import_review_search_limited
import com.metrolist.shared.generated.resources.import_review_skipped
import com.metrolist.shared.generated.resources.import_review_skipped_track
import com.metrolist.shared.generated.resources.import_review_stop_preview
import com.metrolist.shared.generated.resources.import_review_stop_retry
import com.metrolist.shared.generated.resources.import_review_use_recording
import com.metrolist.shared.generated.resources.import_status_matching_tracks_short
import com.metrolist.shared.generated.resources.restore
import com.metrolist.shared.generated.resources.search
import com.metrolist.shared.generated.resources.search_no_results
import com.metrolist.shared.generated.resources.search_online_failed
import com.metrolist.shared.generated.resources.select_all
import com.metrolist.shared.generated.resources.skip
import com.metrolist.shared.generated.resources.suggestions
import com.metrolist.shared.generated.resources.undo
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YouTubeRequestError
import com.metrolist.shared.playlistimport.PlaylistImportManager.TrackResolution
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.components.InlineSearchField
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.localizedYouTubeRequestError
import com.metrolist.shared.ui.toYouTubeRequestError
import com.metrolist.shared.ui.utils.DragScrollableColumn
import com.metrolist.shared.utils.formatDuration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import org.jetbrains.compose.resources.stringResource

@Composable
fun PlaylistImportReviewHost() {
    val current by PlaylistImportStatusManager.activeImport.collectAsState()
    val active = current ?: return
    val review = active.state as? UnmatchedSongReview ?: return
    key(review) {
        ReviewDialog(review) { PlaylistImportStatusManager.cancel(active.id) }
    }
}

@Composable
internal fun ReopenSongReview(
    review: UnmatchedSongReview,
    modifier: Modifier = Modifier,
) {
    TextButton(
        onClick = { review.visible = true },
        modifier = modifier.widthIn(max = 180.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                stringResource(Res.string.import_review_matches),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (review.retrying) RetryStatus(review, compact = true)
        }
    }
}

@Composable
private fun RetryStatus(
    review: UnmatchedSongReview,
    compact: Boolean,
) {
    val status =
        when {
            review.waitingForNetwork -> {
                stringResource(if (compact) Res.string.import_review_retry_offline_short else Res.string.import_review_retry_offline)
            }

            review.retryAfterSeconds > 0 -> {
                stringResource(
                    if (compact) Res.string.import_review_retry_countdown_short else Res.string.import_review_retry_countdown,
                    formatDuration(review.retryAfterSeconds * 1000L),
                )
            }

            else -> {
                stringResource(Res.string.import_status_matching_tracks_short, review.retryCompleted, review.retryTotal)
            }
        }
    Text(
        status,
        style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodySmall,
        maxLines = if (compact) 1 else Int.MAX_VALUE,
        overflow = TextOverflow.Ellipsis,
    )
}

private enum class ReviewTab {
    NeedsReview,
    Ready,
    Skipped,
}

@Composable
private fun ReviewDialog(
    review: UnmatchedSongReview,
    cancel: () -> Unit,
) {
    var tab by remember { mutableStateOf(ReviewTab.NeedsReview) }
    var choosing by remember { mutableStateOf<Int?>(null) }
    var undoSkip by remember { mutableStateOf<Int?>(null) }
    var confirmPartial by remember { mutableStateOf(false) }
    val pendingState = rememberLazyListState()
    val readyState = rememberLazyListState()
    val skippedState = rememberLazyListState()
    if (!review.visible) return
    choosing?.let { index ->
        ChooseRecording(review, index, cancel) { choosing = null }
        return
    }
    if (confirmPartial) {
        AlertDialog(
            onDismissRequest = { confirmPartial = false },
            title = { Text(stringResource(Res.string.import_review_matches)) },
            text = { Text(stringResource(Res.string.import_review_confirm_partial, review.readyCount)) },
            dismissButton = {
                TextButton(onClick = { confirmPartial = false }) { Text(stringResource(Res.string.import_review_keep_reviewing)) }
            },
            confirmButton = { ConfirmImportButton(review, review::confirm) },
        )
        return
    }

    val (positions, listState) =
        when (tab) {
            ReviewTab.NeedsReview -> review.needsReview to pendingState
            ReviewTab.Ready -> review.ready to readyState
            ReviewTab.Skipped -> review.skipped to skippedState
        }
    val headings = remember(review, positions) { review.headingsFor(positions) }
    AlertDialog(
        onDismissRequest = { review.visible = false },
        title = { Text(stringResource(Res.string.import_review_matches)) },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ImportPlaylistCover(review.coverUrl)
                    Text(
                        review.title,
                        Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    TextButton(onClick = { review.visible = false }) { Text(stringResource(Res.string.import_review_hide)) }
                }
                ReviewTabs(review, tab) {
                    tab = it
                    undoSkip = null
                }
                undoSkip?.let { index ->
                    val track = review.outcome(index).track
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(Res.string.import_review_skipped_track, track.customTitle ?: track.title),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TextButton(onClick = {
                            review.restore(index)
                            undoSkip = null
                        }) { Text(stringResource(Res.string.undo)) }
                    }
                }
                BoxWithConstraints(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    val compact = maxWidth < 350.dp
                    DragScrollableColumn(state = listState, desktopScrollbar = true) {
                        if (tab == ReviewTab.NeedsReview && positions.isNotEmpty()) {
                            item { RetryControls(review) }
                        }
                        if (positions.isEmpty()) {
                            item {
                                val message =
                                    when (tab) {
                                        ReviewTab.NeedsReview -> Res.string.import_review_none_pending
                                        ReviewTab.Ready -> Res.string.import_review_none_ready
                                        ReviewTab.Skipped -> Res.string.import_review_none_skipped
                                    }
                                Text(stringResource(message), Modifier.padding(vertical = 24.dp))
                            }
                        }
                        items(positions, key = { it }) { index ->
                            headings[index]?.let { playlist ->
                                Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    ImportPlaylistCover(playlist.coverUrl)
                                    Text(playlist.title, style = MaterialTheme.typography.titleMedium)
                                }
                            }
                            ReviewSongRow(
                                review = review,
                                index = index,
                                tab = tab,
                                compact = compact,
                                skip = {
                                    review.skip(index)
                                    undoSkip = index
                                },
                                choose = {
                                    undoSkip = null
                                    choosing = index
                                },
                            )
                        }
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = cancel) { Text(stringResource(Res.string.import_cancel)) } },
        confirmButton = {
            ConfirmImportButton(review) {
                if (review.needsReview.isEmpty()) review.confirm() else confirmPartial = true
            }
        },
    )
}

@Composable
private fun ConfirmImportButton(
    review: UnmatchedSongReview,
    onClick: () -> Unit,
) {
    Button(onClick = onClick, enabled = review.readyCount > 0) {
        Text(stringResource(Res.string.import_review_import, review.readyCount))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReviewTabs(
    review: UnmatchedSongReview,
    selected: ReviewTab,
    select: (ReviewTab) -> Unit,
) {
    PrimaryTabRow(selectedTabIndex = selected.ordinal, containerColor = Color.Transparent) {
        ReviewTab.entries.forEach { tab ->
            val label =
                when (tab) {
                    ReviewTab.NeedsReview -> stringResource(Res.string.import_review_needs, review.needsReview.size)
                    ReviewTab.Ready -> stringResource(Res.string.import_review_ready, review.readyCount)
                    ReviewTab.Skipped -> stringResource(Res.string.import_review_skipped, review.skipped.size)
                }
            Tab(
                selected = selected == tab,
                onClick = { select(tab) },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(label, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun RetryControls(review: UnmatchedSongReview) {
    val pending = review.needsReview
    val count = review.retryPositions.size
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        val all = count == pending.size
        TextButton(onClick = { review.selectForRetry(pending, !all) }) {
            Text(stringResource(if (all) Res.string.deselect_all else Res.string.select_all))
        }
        if (review.retrying) {
            TextButton(onClick = { review.stopRetry() }) { Text(stringResource(Res.string.import_review_stop_retry)) }
        } else {
            TextButton(enabled = count > 0, onClick = { review.startRetry() }) {
                Text(stringResource(Res.string.import_review_retry, count))
            }
        }
    }
    if (review.retrying) {
        LinearProgressIndicator(
            progress = { (review.retryCompleted.toFloat() / review.retryTotal.coerceAtLeast(1)).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
        )
        RetryStatus(review, compact = false)
    } else if (review.retryFailed) {
        Text(stringResource(Res.string.import_review_retry_failed), color = MaterialTheme.colorScheme.error)
    } else {
        Text(stringResource(Res.string.import_review_hint), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ReviewSongRow(
    review: UnmatchedSongReview,
    index: Int,
    tab: ReviewTab,
    compact: Boolean,
    skip: () -> Unit,
    choose: () -> Unit,
) {
    val item = review.outcome(index)
    val checked = index in review.checked
    val repeat = review.repeatOf(index)
    val actions: @Composable () -> Unit = {
        if (tab == ReviewTab.Skipped && !checked) {
            TextButton(onClick = { review.restore(index) }) { Text(stringResource(Res.string.restore)) }
        } else {
            if (tab != ReviewTab.Skipped) {
                TextButton(onClick = skip) { Text(stringResource(Res.string.skip)) }
            }
            FilledTonalButton(onClick = choose, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)) {
                Text(
                    stringResource(
                        if (item is TrackResolution.Matched) Res.string.import_review_change else Res.string.import_review_choose,
                    ),
                )
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val needsReview = tab == ReviewTab.NeedsReview
            val toggle =
                if (needsReview) {
                    Modifier.toggleable(checked, role = Role.Checkbox) {
                        review.selectForRetry(listOf(index), it)
                    }
                } else {
                    Modifier
                }
            Row(
                Modifier.weight(1f).then(toggle).heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (needsReview) Checkbox(checked, onCheckedChange = null)
                Column(Modifier.weight(1f)) {
                    Text(item.track.customTitle ?: item.track.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val details = item.track.details()
                    if (details.isNotBlank()) {
                        Text(
                            details,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val status =
                        when {
                            repeat != null && checked -> {
                                stringResource(Res.string.import_review_repeat_entry, review.entryNumber(index), review.entryNumber(repeat))
                            }

                            tab == ReviewTab.Skipped -> {
                                stringResource(
                                    Res.string.import_review_skipped_track,
                                    (item as? TrackResolution.Matched)?.song?.label() ?: item.track.customTitle ?: item.track.title,
                                )
                            }

                            item is TrackResolution.Matched -> {
                                stringResource(Res.string.import_review_replacement, item.song.label())
                            }

                            review.queued(index) -> {
                                stringResource(Res.string.import_review_queued)
                            }

                            item.isSearchLimited -> {
                                stringResource(Res.string.import_review_search_limited)
                            }

                            item is TrackResolution.Failed -> {
                                stringResource(Res.string.import_review_failed)
                            }

                            else -> {
                                stringResource(Res.string.import_review_no_match)
                            }
                        }
                    Text(
                        status,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        overflow = TextOverflow.Ellipsis,
                        maxLines = 3,
                    )
                }
            }
            if (!compact) actions()
        }
        if (compact) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { actions() }
        }
    }
}

private fun PlaylistImportManager.CsvTrack.details(): String {
    val duration = durationSeconds?.takeIf { it > 0 }?.let { formatDuration(it * 1000) }
    return listOfNotNull(artist, album, duration).filter(String::isNotBlank).joinToString(" · ")
}

@Composable
private fun ChooseRecording(
    review: UnmatchedSongReview,
    index: Int,
    cancel: () -> Unit,
    back: () -> Unit,
) {
    val item = review.outcome(index)
    val track = item.track
    val suggestions =
        remember(review, index, item) {
            try {
                review.suggestions(index)
            } catch (_: CancellationException) {
                null
            }
        }
    if (suggestions == null) {
        LaunchedEffect(review) { cancel() }
        return
    }
    val preview = rememberRecordingPreview()
    var query by remember { mutableStateOf(track.reviewQuery) }
    var submitted by remember { mutableStateOf("") }
    var request by remember { mutableIntStateOf(0) }
    var manual by remember(request) { mutableStateOf<List<SongItem>?>(null) }
    var selected by remember(request) { mutableStateOf((item as? TrackResolution.Matched)?.song?.id) }
    val results = manual ?: suggestions
    val choice = results.firstOrNull { it.id == selected }
    val resultsState = rememberLazyListState()
    var busy by remember(request) { mutableStateOf(submitted.isNotEmpty()) }
    var searchError by remember(request) { mutableStateOf<YouTubeRequestError?>(null) }

    LaunchedEffect(results) {
        if (preview.activeId != null && results.none { it.id == preview.activeId }) preview.stop()
    }

    fun search(text: String) {
        if (text.isBlank() || (busy && text.trim() == submitted)) return
        preview.stop()
        submitted = text.trim()
        request++
    }

    LaunchedEffect(request) {
        resultsState.requestScrollToItem(0)
        if (submitted.isEmpty()) return@LaunchedEffect
        try {
            val result = review.search(index, submitted)
            ensureActive()
            searchError = result.onlineError
            if (result.songs.isNotEmpty() || result.onlineError == null) {
                manual = result.songs
                resultsState.requestScrollToItem(0)
            }
        } catch (error: Exception) {
            ensureActive()
            if (error is CancellationException) cancel() else searchError = error.toYouTubeRequestError()
        } finally {
            busy = false
        }
    }

    AlertDialog(
        onDismissRequest = back,
        title = {
            Column {
                Text(track.customTitle ?: track.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val details = track.details()
                if (details.isNotEmpty()) {
                    Text(details, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    InlineSearchField(
                        query,
                        { query = it },
                        stringResource(Res.string.import_review_search),
                        modifier = Modifier.weight(1f),
                        onSearch = ::search,
                    )
                    IconButton(onClick = { search(query) }, enabled = query.isNotBlank() && (!busy || query.trim() != submitted)) {
                        Icon(MetrolistIcons.Default.Search, contentDescription = stringResource(Res.string.search))
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                searchError?.let {
                    Text(it.localizedYouTubeRequestError(Res.string.search_online_failed), color = MaterialTheme.colorScheme.error)
                }
                if (manual != null && suggestions.isNotEmpty()) {
                    TextButton(onClick = {
                        preview.stop()
                        query = track.reviewQuery
                        submitted = ""
                        request++
                    }) { Text(stringResource(Res.string.suggestions)) }
                } else if (suggestions.isNotEmpty()) {
                    Text(stringResource(Res.string.suggestions))
                }
                if (preview.failed && results.isNotEmpty()) {
                    Text(stringResource(Res.string.import_review_preview_failed), color = MaterialTheme.colorScheme.error)
                }
                if (!busy && results.isEmpty() && searchError == null) {
                    Text(stringResource(if (manual == null) Res.string.import_review_no_suggestions else Res.string.search_no_results))
                }
                DragScrollableColumn(Modifier.heightIn(max = 360.dp), state = resultsState) {
                    items(results, key = { it.id }) { song ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Row(
                                Modifier
                                    .weight(1f)
                                    .selectable(selected == song.id, role = Role.RadioButton) { selected = song.id }
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = selected == song.id, onClick = null, modifier = Modifier.padding(end = 10.dp))
                                AsyncImage(song.thumbnail, Modifier.size(40.dp), shape = MaterialTheme.shapes.small)
                                Column(Modifier.padding(start = 12.dp)) {
                                    Text(song.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(song.details(), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            PreviewButton(song, preview)
                        }
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = back) { Text(stringResource(Res.string.back)) } },
        confirmButton = {
            Button(
                onClick = {
                    if (choice != null) {
                        review.choose(index, choice)
                        back()
                    }
                },
                enabled = choice != null && !busy,
            ) {
                Text(stringResource(Res.string.import_review_use_recording))
            }
        },
    )
}

@Composable
private fun PreviewButton(
    song: SongItem,
    preview: RecordingPreview,
) {
    val active = preview.activeId == song.id
    IconButton(onClick = { preview.toggle(song) }) {
        Box(contentAlignment = Alignment.Center) {
            if (active && preview.loading) CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 2.dp)
            Icon(
                if (active) MetrolistIcons.Filled.Stop else MetrolistIcons.Filled.PlayArrow,
                stringResource(if (active) Res.string.import_review_stop_preview else Res.string.import_review_preview, song.label()),
            )
        }
    }
}

@Composable
private fun SongItem.details() =
    listOfNotNull(
        artists.joinToString { it.name }.takeIf(String::isNotBlank),
        album?.name?.takeIf(String::isNotBlank),
        duration?.takeIf { it > 0 }?.let { formatDuration(it * 1000) },
        if (isExplicit) stringResource(Res.string.explicit) else null,
    ).joinToString(" · ")

@Composable
private fun SongItem.label() = listOf(canonicalTitle ?: title, details()).filter(String::isNotBlank).joinToString(" · ")
