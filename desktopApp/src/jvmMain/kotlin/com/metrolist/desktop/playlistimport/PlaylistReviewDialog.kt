package com.metrolist.desktop.playlistimport

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.rememberDialogState
import com.metrolist.desktop.state.app.AppState
import com.metrolist.desktop.ui.DesktopDensityProvider
import com.metrolist.desktop.window.ClearWindowContentOnDispose
import com.metrolist.desktop.window.DesktopDialogWindow
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.all
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.edit
import com.metrolist.shared.generated.resources.favorites
import com.metrolist.shared.generated.resources.import_review_blocked
import com.metrolist.shared.generated.resources.import_review_choose
import com.metrolist.shared.generated.resources.import_review_desc
import com.metrolist.shared.generated.resources.import_review_empty
import com.metrolist.shared.generated.resources.import_review_existing
import com.metrolist.shared.generated.resources.import_review_filter
import com.metrolist.shared.generated.resources.import_review_group
import com.metrolist.shared.generated.resources.import_review_leave_pending
import com.metrolist.shared.generated.resources.import_review_match
import com.metrolist.shared.generated.resources.import_review_new_local
import com.metrolist.shared.generated.resources.import_review_no_pending
import com.metrolist.shared.generated.resources.import_review_no_skipped
import com.metrolist.shared.generated.resources.import_review_retry
import com.metrolist.shared.generated.resources.import_review_skipped
import com.metrolist.shared.generated.resources.import_review_summary
import com.metrolist.shared.generated.resources.import_review_synced
import com.metrolist.shared.generated.resources.import_review_title
import com.metrolist.shared.generated.resources.import_review_unavailable_choice
import com.metrolist.shared.generated.resources.import_review_unskip
import com.metrolist.shared.generated.resources.retry
import com.metrolist.shared.generated.resources.skip
import com.metrolist.shared.playlistimport.MatchReason
import com.metrolist.shared.playlistimport.PlaylistImportManager
import com.metrolist.shared.playlistimport.PlaylistImportManager.Destination
import com.metrolist.shared.playlistimport.ReviewChoice
import com.metrolist.shared.playlistimport.ReviewFilter
import com.metrolist.shared.playlistimport.ReviewGroup
import com.metrolist.shared.playlistimport.ReviewPlaylist
import com.metrolist.shared.playlistimport.ReviewRow
import com.metrolist.shared.playlistimport.ReviewSession
import com.metrolist.shared.playlistimport.ReviewStep
import com.metrolist.shared.playlistimport.ReviewWriter
import com.metrolist.shared.ui.utils.DragScrollableColumn
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun PlaylistReviewDialog(
    manager: PlaylistImportManager,
    writer: ReviewWriter,
    playlists: List<ReviewPlaylist>,
    onDismiss: () -> Unit,
    onStarted: () -> Unit,
) {
    val session =
        remember(playlists, writer, manager) {
            ReviewSession(playlists, manager)
        }
    LaunchedEffect(session) { session.prepare() }
    val title = stringResource(Res.string.import_review_title)

    fun confirm() {
        AppState.scope.launch {
            val accepted = session.confirm { batch, decisions -> ReviewImports.shared.start(writer, batch, decisions) }
            if (accepted) onStarted()
        }
    }

    DesktopDialogWindow(
        onCloseRequest = { if (session.step != ReviewStep.STAGING) onDismiss() },
        title = title,
        state = rememberDialogState(width = 820.dp, height = 690.dp),
        visible = true,
    ) {
        ClearWindowContentOnDispose(awtDialog)
        DesktopDensityProvider {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 18.dp)) {
                    Text(title, style = MaterialTheme.typography.headlineSmall)
                    session.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    when (session.step) {
                        ReviewStep.MATCHING -> {
                            ReviewProgress(session, onDismiss)
                        }

                        ReviewStep.READY, ReviewStep.STAGING -> {
                            ReviewChoices(session, onDismiss, ::confirm)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewProgress(
    session: ReviewSession,
    onDismiss: () -> Unit,
) {
    val total = session.totalTracks
    val scope = rememberCoroutineScope()
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (session.error == null) {
            Text(
                stringResource(
                    Res.string.import_review_match,
                    session.progress,
                    total,
                ),
            )
            LinearProgressIndicator(
                progress = { session.progress.toFloat() / total.coerceAtLeast(1) },
                modifier = Modifier.fillMaxWidth(0.7f),
            )
        } else {
            Button(onClick = { scope.launch { session.prepare() } }) { Text(stringResource(Res.string.retry)) }
        }
        TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) }
    }
}

@Composable
private fun ReviewChoices(
    session: ReviewSession,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    var filter by remember { mutableStateOf(ReviewFilter.ALL) }
    var picking by remember { mutableStateOf<ReviewRow?>(null) }
    val scope = rememberCoroutineScope()
    val groups = session.groups
    val selected = session.selectedCount
    val pending = session.pendingCount
    val skipped = session.skippedCount
    val ready = session.step == ReviewStep.READY
    Column(Modifier.fillMaxSize()) {
        Text(
            stringResource(Res.string.import_review_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReviewFilter.entries.forEach { option ->
                val label =
                    when (option) {
                        ReviewFilter.ALL -> Res.string.all
                        ReviewFilter.NEEDS_REVIEW -> Res.string.import_review_filter
                        ReviewFilter.SKIPPED -> Res.string.import_review_skipped
                    }
                FilterChip(filter == option, { filter = option }, { Text(stringResource(label)) })
            }
            Text(
                stringResource(Res.string.import_review_summary, selected, pending, skipped),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        HorizontalDivider()
        key(filter) {
            DragScrollableColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(vertical = 10.dp),
            ) {
                var hasVisibleGroup = false
                groups.forEachIndexed { groupIndex, group ->
                    val indices = group.indicesFor(filter)
                    if (indices != null && indices.isEmpty()) return@forEachIndexed
                    hasVisibleGroup = true
                    item(key = groupIndex) { ReviewGroupTitle(group) }
                    items(
                        count = indices?.size ?: group.rows.size,
                        key = { position -> "$groupIndex-${indices?.get(position) ?: position}" },
                    ) { position ->
                        val index = indices?.get(position) ?: position
                        val row = group.rows[index]
                        ReviewTrack(
                            row = row,
                            index = index,
                            enabled = ready,
                            onChoose = { picking = row },
                            onRetry = { scope.launch { row.retry(session.manager, group.playlist) } },
                        )
                    }
                }
                if (!hasVisibleGroup) {
                    item {
                        val message =
                            if (filter == ReviewFilter.SKIPPED) {
                                Res.string.import_review_no_skipped
                            } else {
                                Res.string.import_review_no_pending
                            }
                        Text(stringResource(message))
                    }
                }
            }
        }
        HorizontalDivider()
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
        ) {
            TextButton(onClick = onDismiss, enabled = ready) { Text(stringResource(Res.string.cancel)) }
            val label = session.confirmLabel
            Button(onClick = onConfirm, enabled = session.canConfirm) {
                Text(stringResource(label))
            }
        }
    }
    picking?.let { row ->
        RecordingPicker(
            review = row.review,
            selected = row.choiceIfIncluded.song,
            skipped = row.choice.skipped,
            onChoose = {
                row.choose(ReviewChoice(it))
                picking = null
            },
            onToggleSkip = {
                row.toggleSkip()
                picking = null
            },
            onDismiss = { picking = null },
        )
    }
}

@Composable
private fun ReviewGroupTitle(group: ReviewGroup) {
    val playlist = group.playlist
    val destination =
        when (val target = playlist.destination) {
            Destination.Favorites -> stringResource(Res.string.favorites)
            Destination.NewLocal -> stringResource(Res.string.import_review_new_local)
            Destination.NewSynced -> stringResource(Res.string.import_review_synced)
            is Destination.EXISTING -> stringResource(Res.string.import_review_existing, target.playlist.name)
        }
    Column(Modifier.padding(vertical = 10.dp)) {
        Text(
            stringResource(
                Res.string.import_review_group,
                playlist.name,
                group.selectedCount,
                playlist.tracks.size,
            ),
            style = MaterialTheme.typography.titleMedium,
        )
        when {
            playlist.blocked -> Text(stringResource(Res.string.import_review_blocked), color = MaterialTheme.colorScheme.error)
            group.rows.isEmpty() -> Text(stringResource(Res.string.import_review_empty))
            else -> Text(destination, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ReviewTrack(
    row: ReviewRow,
    index: Int,
    enabled: Boolean,
    onChoose: () -> Unit,
    onRetry: () -> Unit,
) {
    val track = row.review.source
    val selected = row.choice.song
    val skipped = row.choice.skipped
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (row.undecided) colors.secondaryContainer else colors.surfaceContainer,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text((index + 1).toString(), style = MaterialTheme.typography.labelMedium)
            Column(Modifier.weight(1f)) {
                Text(
                    listOf(track.title.ifBlank { track.videoId ?: track.directReference.orEmpty() }, track.artist)
                        .filter { it.isNotBlank() }
                        .joinToString(" · "),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall,
                )
                val label =
                    row.unavailableRecording?.let { stringResource(Res.string.import_review_unavailable_choice, it) }
                        ?: stringResource(row.statusLabel)
                Text(
                    if (selected == null) label else "$label · ${selected.title} · ${selected.artists.joinToString { it.name }}",
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (skipped) colors.onSurfaceVariant else colors.primary,
                )
            }
            if (row.undecided && row.review.reason == MatchReason.FAILED) {
                TextButton(onClick = onRetry, enabled = enabled && !row.retrying) {
                    Text(stringResource(Res.string.import_review_retry))
                }
            }
            TextButton(onClick = onChoose, enabled = enabled) {
                Text(stringResource(if (selected == null) Res.string.import_review_choose else Res.string.edit))
            }
            if (selected != null) {
                TextButton(onClick = { row.choose(ReviewChoice()) }, enabled = enabled) {
                    Text(stringResource(Res.string.import_review_leave_pending))
                }
            }
            TextButton(onClick = row::toggleSkip, enabled = enabled) {
                Text(stringResource(if (skipped) Res.string.import_review_unskip else Res.string.skip))
            }
        }
    }
}
