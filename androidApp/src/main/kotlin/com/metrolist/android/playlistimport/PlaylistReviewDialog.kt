/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.android.playlistimport

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.metrolist.android.ui.component.DensityAwareDialog
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.edit
import com.metrolist.shared.generated.resources.favorites
import com.metrolist.shared.generated.resources.import_review_blocked
import com.metrolist.shared.generated.resources.import_review_choose
import com.metrolist.shared.generated.resources.import_review_desc
import com.metrolist.shared.generated.resources.import_review_empty
import com.metrolist.shared.generated.resources.import_review_existing
import com.metrolist.shared.generated.resources.import_review_group
import com.metrolist.shared.generated.resources.import_review_leave_pending
import com.metrolist.shared.generated.resources.import_review_match
import com.metrolist.shared.generated.resources.import_review_new_local
import com.metrolist.shared.generated.resources.import_review_retry
import com.metrolist.shared.generated.resources.import_review_skipped
import com.metrolist.shared.generated.resources.import_review_summary
import com.metrolist.shared.generated.resources.import_review_synced
import com.metrolist.shared.generated.resources.import_review_title
import com.metrolist.shared.generated.resources.import_review_unavailable_choice
import com.metrolist.shared.generated.resources.import_review_unskip
import com.metrolist.shared.generated.resources.import_status_search_paused
import com.metrolist.shared.generated.resources.retry
import com.metrolist.shared.generated.resources.skip
import com.metrolist.shared.playlistimport.MatchReason
import com.metrolist.shared.playlistimport.PlaylistImportManager.Destination
import com.metrolist.shared.playlistimport.ReviewChoice
import com.metrolist.shared.playlistimport.ReviewFilter
import com.metrolist.shared.playlistimport.ReviewGroup
import com.metrolist.shared.playlistimport.ReviewRow
import com.metrolist.shared.playlistimport.ReviewSession
import com.metrolist.shared.playlistimport.ReviewStep
import com.metrolist.shared.settings.displayNames
import com.metrolist.shared.ui.components.ChipShelf
import com.metrolist.shared.ui.components.ReviewCheckbox
import com.metrolist.shared.ui.components.ReviewSelectionActions
import com.metrolist.shared.ui.components.SheetCloseButton
import com.metrolist.shared.ui.components.SheetHeader
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun PlaylistReviewDialog(
    session: ReviewSession,
    repository: YouTubeRepository,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val staging = session.step == ReviewStep.STAGING
    var filter by rememberSaveable(session) { mutableStateOf(ReviewFilter.ALL) }
    val listState = key(session, filter) { rememberLazyListState() }
    // Occurrence indices distinguish duplicates and keep a picker open across rotation.
    var picking by rememberSaveable(session) { mutableStateOf<IntArray?>(null) }
    val row =
        picking?.let {
            session.groups
                .getOrNull(it[0])
                ?.rows
                ?.getOrNull(it[1])
        }

    DensityAwareDialog(
        onDismissRequest = {
            if (row != null) {
                picking = null
            } else if (!staging) {
                onDismiss()
            }
        },
        properties =
            DialogProperties(
                dismissOnBackPress = !staging,
                dismissOnClickOutside = false,
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
                    if (row != null) {
                        PlaylistReviewPicker(row, repository) { picking = null }
                    } else {
                        SheetHeader(
                            title = stringResource(Res.string.import_review_title),
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                            supportingText =
                                if (session.step == ReviewStep.MATCHING) {
                                    null
                                } else {
                                    stringResource(
                                        Res.string.import_review_summary,
                                        session.selectedCount,
                                        session.pendingCount,
                                        session.skippedCount,
                                    )
                                },
                            actions = { SheetCloseButton(onDismiss, enabled = !staging) },
                        )
                        if (session.step == ReviewStep.MATCHING) {
                            MatchingProgress(session) { scope.launch { session.prepare() } }
                        } else {
                            ReviewChoices(
                                session = session,
                                filter = filter,
                                onFilter = { filter = it },
                                listState = listState,
                                onPick = { group, index -> picking = intArrayOf(group, index) },
                                onRetry = { group, item -> scope.launch { item.retry(session.manager, group.playlist) } },
                                onConfirm = onConfirm,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MatchingProgress(
    session: ReviewSession,
    onRetry: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        val error = session.error
        if (error != null) {
            Text(error, color = MaterialTheme.colorScheme.error)
            Button(onClick = onRetry, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.retry)) }
        } else {
            Text(
                stringResource(
                    if (session.searchPaused) Res.string.import_status_search_paused else Res.string.import_review_match,
                    session.progress,
                    session.totalTracks,
                ),
            )
            LinearProgressIndicator(
                progress = { session.progress.toFloat() / session.totalTracks.coerceAtLeast(1) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ColumnScope.ReviewChoices(
    session: ReviewSession,
    filter: ReviewFilter,
    onFilter: (ReviewFilter) -> Unit,
    listState: LazyListState,
    onPick: (Int, Int) -> Unit,
    onRetry: (ReviewGroup, ReviewRow) -> Unit,
    onConfirm: () -> Unit,
) {
    val ready = session.step == ReviewStep.READY
    val scope = rememberCoroutineScope()
    ChipShelf(
        options = ReviewFilter.entries,
        selectedOption = filter,
        selectionRequired = true,
        onSelectionChange = { it?.let(onFilter) },
        label = { stringResource(it.label) },
    )
    HorizontalDivider()
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxWidth().weight(1f),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item(key = "description") {
            Text(
                stringResource(Res.string.import_review_desc),
                modifier = Modifier.padding(horizontal = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        var visible = false
        session.groups.forEachIndexed { groupIndex, group ->
            val indices = group.indicesFor(filter)
            if (indices != null && indices.isEmpty()) return@forEachIndexed
            visible = true
            item(key = groupIndex) {
                GroupHeading(group)
                if (filter == ReviewFilter.ALL) {
                    ReviewSelectionActions(group, ready) { scope.launch { group.selectNew(session.manager) } }
                }
            }
            items(
                count = indices?.size ?: group.rows.size,
                key = { "$groupIndex-${indices?.get(it) ?: it}" },
            ) { position ->
                val index = indices?.get(position) ?: position
                val row = group.rows[index]
                ReviewTrack(
                    index = index,
                    row = row,
                    enabled = ready && !group.checkingDestination && !row.retrying,
                    onPick = { onPick(groupIndex, index) },
                    onRetry = { onRetry(group, row) },
                )
            }
        }
        if (!visible) {
            item {
                Text(
                    stringResource(filter.emptyMessage),
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
    }
    HorizontalDivider()
    session.error?.let {
        Text(it, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
    val label = session.confirmLabel
    Button(
        onClick = onConfirm,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp).fillMaxWidth(),
        enabled = session.canConfirm,
        shapes = ButtonDefaults.shapes(),
    ) {
        if (ready) Text(stringResource(label)) else CircularProgressIndicator(Modifier.size(22.dp))
    }
}

@Composable
private fun GroupHeading(group: ReviewGroup) {
    val playlist = group.playlist
    val description =
        when {
            playlist.blocked -> {
                stringResource(Res.string.import_review_blocked)
            }

            group.rows.isEmpty() -> {
                stringResource(Res.string.import_review_empty)
            }

            else -> {
                when (val destination = playlist.destination) {
                    Destination.Favorites -> stringResource(Res.string.favorites)
                    Destination.NewLocal -> stringResource(Res.string.import_review_new_local)
                    Destination.NewSynced -> stringResource(Res.string.import_review_synced)
                    is Destination.EXISTING -> stringResource(Res.string.import_review_existing, destination.playlist.name)
                }
            }
        }
    Column(Modifier.padding(8.dp)) {
        Text(
            stringResource(Res.string.import_review_group, playlist.name, group.selectedCount, playlist.tracks.size),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            description,
            color = if (playlist.blocked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun ReviewTrack(
    index: Int,
    row: ReviewRow,
    enabled: Boolean,
    onPick: () -> Unit,
    onRetry: () -> Unit,
) {
    val source = row.review.source
    val selected = row.choice.song
    val skipped = row.choice.skipped
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = if (row.undecided) colors.secondaryContainer else colors.surfaceContainer,
    ) {
        Column(Modifier.padding(start = 12.dp, top = 12.dp, end = 12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ReviewCheckbox(row, enabled)
                Text((index + 1).toString(), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 3.dp))
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    val title = source.title.ifBlank { source.videoId ?: source.directReference.orEmpty() }
                    Text(
                        listOf(title, source.artist).filter(String::isNotBlank).joinToString(" · "),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        listOfNotNull(
                            row.unavailableRecording?.let { stringResource(Res.string.import_review_unavailable_choice, it) }
                                ?: stringResource(row.statusLabel),
                            selected?.title,
                            selected?.artists?.displayNames(),
                        ).filter(String::isNotBlank)
                            .joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (row.undecided) colors.onSecondaryContainer else colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (row.undecided && row.review.reason == MatchReason.FAILED) {
                    TextButton(onClick = onRetry, enabled = enabled) {
                        if (row.retrying) {
                            CircularProgressIndicator(
                                Modifier.size(18.dp),
                            )
                        } else {
                            Text(stringResource(Res.string.import_review_retry))
                        }
                    }
                }
                if (selected != null && !row.committed) {
                    TextButton(onClick = { row.choose(ReviewChoice()) }, enabled = enabled) {
                        Text(stringResource(Res.string.import_review_leave_pending))
                    }
                }
                TextButton(onClick = row::toggleSkip, enabled = enabled) {
                    Text(stringResource(if (skipped) Res.string.import_review_unskip else Res.string.skip))
                }
                if (!row.committed) {
                    TextButton(onClick = onPick, enabled = enabled) {
                        Text(stringResource(if (selected == null) Res.string.import_review_choose else Res.string.edit))
                    }
                }
            }
        }
    }
}
