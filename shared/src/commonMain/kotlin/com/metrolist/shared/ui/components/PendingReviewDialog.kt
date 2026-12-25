package com.metrolist.shared.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.import_review_adopt
import com.metrolist.shared.generated.resources.import_review_check_creation
import com.metrolist.shared.generated.resources.import_review_creation_unknown
import com.metrolist.shared.generated.resources.import_review_later
import com.metrolist.shared.generated.resources.import_review_retry_creation
import com.metrolist.shared.playlistimport.PlaylistImportManager.Destination
import com.metrolist.shared.playlistimport.ReviewPlaylist
import org.jetbrains.compose.resources.stringResource

/** Ask about each lost create response separately. Confirmation still happens in the regular review. */
@Composable
fun PendingReviewDialog(
    playlists: List<ReviewPlaylist>,
    destinations: List<PlaylistEntity>,
    onDismiss: () -> Unit,
    onReview: (List<ReviewPlaylist>) -> Unit,
) {
    val uncertain = remember(playlists) { playlists.filter { it.creationUncertain } }
    var decisions by remember(playlists) { mutableStateOf(emptyMap<String?, Destination?>()) }
    val current = uncertain[decisions.size]

    fun decide(destination: Destination?) {
        val next = decisions + (current.pendingId to destination)
        if (next.size < uncertain.size) {
            decisions = next
            return
        }
        onDismiss()
        val ready =
            playlists.mapNotNull { playlist ->
                if (playlist.pendingId !in next) {
                    playlist
                } else {
                    next[playlist.pendingId]?.let { target ->
                        playlist.copy(
                            destination = target,
                            name = (target as? Destination.EXISTING)?.playlist?.name ?: playlist.name,
                            blocked = false,
                        )
                    }
                }
            }
        if (ready.isNotEmpty()) onReview(ready)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.import_review_check_creation)) },
        text = {
            Column {
                Text(stringResource(Res.string.import_review_creation_unknown, current.name))
                LazyColumn(Modifier.heightIn(max = 180.dp)) {
                    items(destinations.filter { it.isEditable && !it.isLocal && !it.browseId.isNullOrBlank() }, key = { it.id }) { target ->
                        TextButton(onClick = { decide(Destination.EXISTING(target)) }) {
                            Text(stringResource(Res.string.import_review_adopt, target.name, checkNotNull(target.browseId)))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { decide(Destination.NewSynced) }) { Text(stringResource(Res.string.import_review_retry_creation)) }
        },
        dismissButton = {
            TextButton(onClick = { decide(null) }) { Text(stringResource(Res.string.import_review_later)) }
        },
    )
}
