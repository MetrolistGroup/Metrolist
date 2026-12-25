package com.metrolist.shared.ui.components

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.deselect_all
import com.metrolist.shared.generated.resources.import_review_check_failed
import com.metrolist.shared.generated.resources.import_review_include
import com.metrolist.shared.generated.resources.import_review_select_new
import com.metrolist.shared.generated.resources.select_all
import com.metrolist.shared.playlistimport.ReviewGroup
import com.metrolist.shared.playlistimport.ReviewRow
import org.jetbrains.compose.resources.stringResource

@Composable
fun ReviewSelectionActions(
    group: ReviewGroup,
    enabled: Boolean,
    onSelectNew: () -> Unit,
) {
    if (group.rows.isEmpty()) return
    val available = enabled && !group.busy
    FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { group.setAllIncluded(true) }, enabled = available && group.rows.any { it.choice.skipped }) {
            Text(stringResource(Res.string.select_all))
        }
        TextButton(onClick = { group.setAllIncluded(false) }, enabled = available && group.rows.any { !it.choice.skipped }) {
            Text(stringResource(Res.string.deselect_all))
        }
        if (group.canCheckDestination) {
            TextButton(onClick = onSelectNew, enabled = available) {
                if (group.checkingDestination) CircularProgressIndicator(Modifier.size(18.dp))
                Text(stringResource(Res.string.import_review_select_new))
            }
        }
    }
    if (group.checkFailed) {
        Text(
            stringResource(Res.string.import_review_check_failed),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
fun ReviewCheckbox(
    row: ReviewRow,
    enabled: Boolean,
) {
    val source = row.review.source
    val title = source.title.ifBlank { source.videoId ?: source.directReference.orEmpty() }
    val label =
        stringResource(Res.string.import_review_include, listOf(title, source.artist).filter(String::isNotBlank).joinToString(" · "))
    val status = stringResource(row.statusLabel)
    TriStateCheckbox(
        state =
            when {
                row.choice.skipped -> ToggleableState.Off
                row.undecided -> ToggleableState.Indeterminate
                else -> ToggleableState.On
            },
        onClick = row::toggleSkip,
        enabled = enabled,
        modifier =
            Modifier.semantics {
                contentDescription = label
                if (row.undecided) stateDescription = status
            },
    )
}
