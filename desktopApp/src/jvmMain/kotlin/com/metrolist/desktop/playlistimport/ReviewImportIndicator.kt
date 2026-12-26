package com.metrolist.desktop.playlistimport

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.desktop.state.app.UiState
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.dismiss
import com.metrolist.shared.generated.resources.import_notification_in_progress
import com.metrolist.shared.generated.resources.import_review_blocked
import com.metrolist.shared.generated.resources.import_review_empty
import com.metrolist.shared.generated.resources.import_review_pending
import com.metrolist.shared.generated.resources.import_review_placement
import com.metrolist.shared.generated.resources.import_review_result
import com.metrolist.shared.generated.resources.import_review_save_error
import com.metrolist.shared.generated.resources.import_review_saved
import com.metrolist.shared.generated.resources.import_review_saving
import com.metrolist.shared.generated.resources.import_status_saving_tracks
import com.metrolist.shared.playlistimport.PlaylistImportProgressIndicator
import com.metrolist.shared.playlistimport.PlaylistImportStatusManager
import com.metrolist.shared.playlistimport.PlaylistResult
import com.metrolist.shared.playlistimport.ReviewImportStatus
import com.metrolist.shared.ui.icons.MetrolistIcons
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.seconds

@Composable
internal fun ReviewImportIndicator(
    modifier: Modifier = Modifier,
    onOpenPending: () -> Unit = {
        UiState.openPlaylistImportRequested = true
        UiState.showSettings = true
    },
) {
    val imports = ReviewImports.shared
    val current by imports.status.collectAsState()
    val active by PlaylistImportStatusManager.activeImport.collectAsState()
    val status = current
    if (status == null || (status is ReviewImportStatus.Finished && active?.isRunning == true)) {
        PlaylistImportProgressIndicator(modifier)
        return
    }

    var expanded by remember { mutableStateOf(false) }
    val finished = status as? ReviewImportStatus.Finished
    LaunchedEffect(finished, expanded) {
        if (finished != null && !expanded && !finished.needsAttention) {
            delay(8.seconds)
            imports.dismiss(finished)
        }
    }
    val colors = MaterialTheme.colorScheme
    Box(modifier) {
        Surface(
            onClick = { expanded = true },
            shape = CircleShape,
            color = colors.primaryContainer,
            contentColor = colors.onPrimaryContainer,
            modifier = Modifier.height(32.dp).padding(horizontal = 4.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                when (status) {
                    is ReviewImportStatus.Saving -> {
                        Icon(
                            MetrolistIcons.AutoMirrored.Outlined.PlaylistAdd,
                            contentDescription = stringResource(Res.string.import_notification_in_progress, status.name),
                            modifier = Modifier.size(16.dp),
                        )
                        val bar = Modifier.width(56.dp)
                        val fraction = status.fraction
                        if (fraction == null) {
                            LinearProgressIndicator(modifier = bar)
                        } else {
                            LinearProgressIndicator(progress = { fraction }, modifier = bar)
                        }
                    }

                    is ReviewImportStatus.Finished -> {
                        Icon(
                            if (status.needsAttention) MetrolistIcons.Outlined.Info else MetrolistIcons.Default.Check,
                            contentDescription = stringResource(Res.string.import_review_saved),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.width(320.dp).heightIn(max = 360.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (status) {
                    is ReviewImportStatus.Saving -> {
                        Text(status.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(stringResource(Res.string.import_review_saving, status.number, status.count))
                        if (status.selected > 0) {
                            Text(stringResource(Res.string.import_status_saving_tracks, status.saved, status.selected))
                        }
                    }

                    is ReviewImportStatus.Finished -> {
                        Text(stringResource(Res.string.import_review_saved), style = MaterialTheme.typography.titleMedium)
                        status.results.forEach { result ->
                            HorizontalDivider()
                            PlaylistResultSummary(result)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            if (status.results.any { it.pending > 0 || it.failed || it.blocked }) {
                                TextButton(onClick = {
                                    expanded = false
                                    imports.dismiss(status)
                                    onOpenPending()
                                }) { Text(stringResource(Res.string.import_review_pending)) }
                            }
                            TextButton(onClick = {
                                expanded = false
                                imports.dismiss(status)
                            }) { Text(stringResource(Res.string.dismiss)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistResultSummary(result: PlaylistResult) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(result.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        when {
            result.blocked -> {
                Text(stringResource(Res.string.import_review_blocked))
            }

            result.empty -> {
                Text(stringResource(Res.string.import_review_empty))
            }

            else -> {
                Text(stringResource(Res.string.import_review_result, result.added, result.pending))
                if (result.failed) Text(stringResource(Res.string.import_review_save_error), color = MaterialTheme.colorScheme.error)
                if (result.placementFailed) Text(stringResource(Res.string.import_review_placement))
            }
        }
    }
}
