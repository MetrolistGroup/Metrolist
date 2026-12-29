package com.metrolist.shared.playlistimport

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.back
import com.metrolist.shared.generated.resources.deselect_all
import com.metrolist.shared.generated.resources.explicit
import com.metrolist.shared.generated.resources.import_cancel
import com.metrolist.shared.generated.resources.import_review_all
import com.metrolist.shared.generated.resources.import_review_change
import com.metrolist.shared.generated.resources.import_review_choose
import com.metrolist.shared.generated.resources.import_review_failed
import com.metrolist.shared.generated.resources.import_review_hide
import com.metrolist.shared.generated.resources.import_review_hint
import com.metrolist.shared.generated.resources.import_review_import
import com.metrolist.shared.generated.resources.import_review_no_match
import com.metrolist.shared.generated.resources.import_review_no_suggestions
import com.metrolist.shared.generated.resources.import_review_preview
import com.metrolist.shared.generated.resources.import_review_preview_failed
import com.metrolist.shared.generated.resources.import_review_queued
import com.metrolist.shared.generated.resources.import_review_repeat_entry
import com.metrolist.shared.generated.resources.import_review_repeat_hint
import com.metrolist.shared.generated.resources.import_review_repeats
import com.metrolist.shared.generated.resources.import_review_replacement
import com.metrolist.shared.generated.resources.import_review_retry
import com.metrolist.shared.generated.resources.import_review_retry_countdown
import com.metrolist.shared.generated.resources.import_review_retry_countdown_short
import com.metrolist.shared.generated.resources.import_review_retry_failed
import com.metrolist.shared.generated.resources.import_review_retry_offline
import com.metrolist.shared.generated.resources.import_review_retry_offline_short
import com.metrolist.shared.generated.resources.import_review_search
import com.metrolist.shared.generated.resources.import_review_search_limited
import com.metrolist.shared.generated.resources.import_review_show_matches
import com.metrolist.shared.generated.resources.import_review_songs
import com.metrolist.shared.generated.resources.import_review_stop_preview
import com.metrolist.shared.generated.resources.import_review_stop_retry
import com.metrolist.shared.generated.resources.import_review_summary
import com.metrolist.shared.generated.resources.import_review_unmatched
import com.metrolist.shared.generated.resources.import_status_matching_tracks_short
import com.metrolist.shared.generated.resources.search
import com.metrolist.shared.generated.resources.search_no_results
import com.metrolist.shared.generated.resources.search_online_failed
import com.metrolist.shared.generated.resources.select_all
import com.metrolist.shared.generated.resources.suggestions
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

private val UnmatchedSongReview.reviewTitle
    get() =
        when {
            !hasRepeats -> Res.string.import_review_unmatched
            hasUnmatched -> Res.string.import_review_songs
            else -> Res.string.import_review_repeats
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
                stringResource(review.reviewTitle),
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

@Composable
private fun ReviewDialog(
    review: UnmatchedSongReview,
    cancel: () -> Unit,
) {
    var showMatches by remember { mutableStateOf(false) }
    val unmatchedState = rememberLazyListState()
    val allState = rememberLazyListState()
    val positions = if (showMatches) review.allPositions else review.positions
    val headings = if (showMatches) review.headings else review.reviewHeadings
    var choosing by remember { mutableStateOf<Int?>(null) }
    if (!review.visible) return
    choosing?.let { index ->
        ChooseRecording(review, index, cancel) { choosing = null }
        return
    }

    val all = positions.all { it in review.checked }
    AlertDialog(
        onDismissRequest = { review.visible = false },
        title = { Text(stringResource(if (showMatches) Res.string.import_review_all else review.reviewTitle)) },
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
                Text(
                    stringResource(Res.string.import_review_summary, review.readyCount, review.skippedCount),
                    color = MaterialTheme.colorScheme.primary,
                )
                if (review.positions.size < review.allPositions.size) {
                    Row(
                        Modifier.fillMaxWidth().toggleable(showMatches, role = Role.Checkbox) { showMatches = it }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(showMatches, onCheckedChange = null)
                        Text(stringResource(Res.string.import_review_show_matches), Modifier.padding(start = 12.dp))
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(
                        onClick = { review.checked = if (all) review.checked - positions.toSet() else review.checked + positions },
                    ) {
                        Text(stringResource(if (all) Res.string.deselect_all else Res.string.select_all))
                    }
                    if (review.retrying) {
                        TextButton(onClick = { review.stopRetry() }) { Text(stringResource(Res.string.import_review_stop_retry)) }
                    } else if (review.hasUnmatched) {
                        val retryCount = review.retryPositions.size
                        TextButton(
                            enabled = retryCount > 0,
                            onClick = { review.startRetry() },
                        ) { Text(stringResource(Res.string.import_review_retry, retryCount)) }
                    }
                }
                if (review.retrying) {
                    LinearProgressIndicator(
                        progress = { (review.retryCompleted.toFloat() / review.retryTotal.coerceAtLeast(1)).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    RetryStatus(review, compact = false)
                }
                if (review.retryFailed) {
                    Text(
                        stringResource(Res.string.import_review_retry_failed),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                DragScrollableColumn(Modifier.heightIn(max = 380.dp), state = if (showMatches) allState else unmatchedState) {
                    if (review.hasRepeats) {
                        item { Text(stringResource(Res.string.import_review_repeat_hint), style = MaterialTheme.typography.bodySmall) }
                    }
                    if (review.hasUnmatched) {
                        item { Text(stringResource(Res.string.import_review_hint), style = MaterialTheme.typography.bodySmall) }
                    }
                    items(positions, key = { it }) { index ->
                        headings[index]?.let { playlist ->
                            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                ImportPlaylistCover(playlist.coverUrl)
                                Text(playlist.title, style = MaterialTheme.typography.titleMedium)
                            }
                        }
                        ReviewSongRow(review, index) { choosing = index }
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = cancel) { Text(stringResource(Res.string.import_cancel)) } },
        confirmButton = {
            Button(
                onClick = { review.confirm() },
                enabled = review.readyCount > 0,
            ) {
                Text(stringResource(Res.string.import_review_import, review.readyCount))
            }
        },
    )
}

@Composable
private fun ReviewSongRow(
    review: UnmatchedSongReview,
    index: Int,
    choose: () -> Unit,
) {
    val item = review.outcome(index)
    val checked = index in review.checked
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f)
                .toggleable(checked, role = Role.Checkbox) {
                    review.checked = if (it) review.checked + index else review.checked - index
                }.padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked, onCheckedChange = null)
            Column(Modifier.padding(start = 12.dp)) {
                Text(item.track.customTitle ?: item.track.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (item.track.artist.isNotBlank()) {
                    Text(
                        item.track.artist,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                review.repeatOf(index)?.let { first ->
                    Text(
                        stringResource(Res.string.import_review_repeat_entry, review.entryNumber(index), review.entryNumber(first)),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
                val status =
                    when {
                        item is TrackResolution.Matched -> {
                            stringResource(
                                Res.string.import_review_replacement,
                                item.song.label(),
                            )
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
                Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
        TextButton(onClick = choose) {
            Text(
                stringResource(
                    if (item is TrackResolution.Matched) Res.string.import_review_change else Res.string.import_review_choose,
                ),
            )
        }
    }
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
    val results = manual ?: suggestions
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
                val duration = track.durationSeconds?.takeIf { it > 0 }?.let { formatDuration(it * 1000) }
                val details = listOfNotNull(track.artist, track.album, duration).filter(String::isNotBlank).joinToString(" · ")
                if (details.isNotEmpty()) {
                    Text(details, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                InlineSearchField(query, { query = it }, stringResource(Res.string.import_review_search), onSearch = ::search)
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
                                    .clickable(role = Role.Button) {
                                        review.choose(index, song)
                                        back()
                                    }.padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AsyncImage(song.thumbnail, Modifier.size(44.dp), shape = MaterialTheme.shapes.small)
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
            TextButton(onClick = { search(query) }, enabled = query.isNotBlank() && (!busy || query.trim() != submitted)) {
                Text(stringResource(Res.string.search))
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
