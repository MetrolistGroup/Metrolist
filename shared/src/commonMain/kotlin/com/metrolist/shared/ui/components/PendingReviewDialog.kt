package com.metrolist.shared.ui.components

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.import_review_check_creation
import com.metrolist.shared.generated.resources.import_review_creation_unknown
import com.metrolist.shared.generated.resources.import_review_later
import com.metrolist.shared.generated.resources.import_review_retry_creation
import com.metrolist.shared.playlistimport.ReviewPlaylist
import org.jetbrains.compose.resources.stringResource

/** Ask about each lost create response separately. Confirmation still happens in the regular review. */
@Composable
fun PendingReviewDialog(
    playlists: List<ReviewPlaylist>,
    onDismiss: () -> Unit,
    onReview: (List<ReviewPlaylist>) -> Unit,
) {
    val uncertain = remember(playlists) { playlists.filter { it.creationUncertain } }
    var decisions by remember(playlists) { mutableStateOf(emptyMap<String?, Boolean>()) }
    val current = uncertain[decisions.size]

    fun decide(retry: Boolean) {
        val next = decisions + (current.pendingId to retry)
        if (next.size < uncertain.size) {
            decisions = next
            return
        }
        onDismiss()
        val ready =
            playlists.mapNotNull { playlist ->
                when (next[playlist.pendingId]) {
                    true -> playlist.copy(blocked = false)
                    false -> null
                    null -> playlist
                }
            }
        if (ready.isNotEmpty()) onReview(ready)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.import_review_check_creation)) },
        text = { Text(stringResource(Res.string.import_review_creation_unknown, current.name)) },
        confirmButton = {
            TextButton(onClick = { decide(true) }) { Text(stringResource(Res.string.import_review_retry_creation)) }
        },
        dismissButton = {
            TextButton(onClick = { decide(false) }) { Text(stringResource(Res.string.import_review_later)) }
        },
    )
}
