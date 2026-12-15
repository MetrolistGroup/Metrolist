package com.metrolist.shared.ui.components

import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboard
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.add_anyway
import com.metrolist.shared.generated.resources.added_songs_to_playlist
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.copied
import com.metrolist.shared.generated.resources.copy_error
import com.metrolist.shared.generated.resources.dismiss
import com.metrolist.shared.generated.resources.duplicates
import com.metrolist.shared.generated.resources.playlist_add_progress
import com.metrolist.shared.generated.resources.playlist_cache_failed
import com.metrolist.shared.generated.resources.playlist_save_failed
import com.metrolist.shared.generated.resources.playlist_save_pending
import com.metrolist.shared.generated.resources.playlist_save_skipped
import com.metrolist.shared.generated.resources.playlist_save_stopped
import com.metrolist.shared.generated.resources.retry
import com.metrolist.shared.generated.resources.skip
import com.metrolist.shared.generated.resources.skip_all
import com.metrolist.shared.generated.resources.song_already_in_named_playlist
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlist.DuplicateChoice
import com.metrolist.shared.playlist.PlaylistSaves
import com.metrolist.shared.ui.utils.setText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

class PlaylistDuplicatePrompt {
    private class Question(
        val song: SongItem,
        val name: String,
    ) {
        val answer = CompletableDeferred<DuplicateChoice>()
    }

    private var question by mutableStateOf<Question?>(null)

    suspend fun choose(
        song: SongItem,
        name: String,
    ): DuplicateChoice {
        val current = Question(song, name)
        question = current
        return try {
            current.answer.await()
        } finally {
            question = null
        }
    }

    @Composable
    fun Dialog() {
        val current = question ?: return
        AlertDialog(
            onDismissRequest = { current.answer.complete(DuplicateChoice.Skip) },
            title = { Text(stringResource(Res.string.duplicates)) },
            text = { Text(stringResource(Res.string.song_already_in_named_playlist, current.song.title, current.name)) },
            confirmButton = {
                TextButton(onClick = { current.answer.complete(DuplicateChoice.Add) }) { Text(stringResource(Res.string.add_anyway)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { current.answer.complete(DuplicateChoice.SkipAll) }) { Text(stringResource(Res.string.skip_all)) }
                    TextButton(onClick = { current.answer.complete(DuplicateChoice.Skip) }) { Text(stringResource(Res.string.skip)) }
                }
            },
        )
    }
}

class PlaylistFailureVisuals(
    override val message: String,
    override val actionLabel: String,
    val details: String,
) : SnackbarVisuals {
    override val duration = SnackbarDuration.Indefinite
    override val withDismissAction = true
}

@Composable
fun PlaylistFailureSnackbar(data: SnackbarData) {
    val visuals = data.visuals as PlaylistFailureVisuals
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember(data) { mutableStateOf(false) }
    Snackbar(
        actionOnNewLine = true,
        action = {
            FlowRow {
                TextButton(onClick = data::dismiss) {
                    Text(stringResource(Res.string.dismiss), color = MaterialTheme.colorScheme.inverseOnSurface)
                }
                TextButton(onClick = {
                    scope.launch {
                        clipboard.setText(visuals.details)
                        copied = true
                    }
                }) {
                    Text(
                        stringResource(if (copied) Res.string.copied else Res.string.copy_error),
                        color = MaterialTheme.colorScheme.inversePrimary,
                    )
                }
                TextButton(onClick = data::performAction) { Text(visuals.actionLabel, color = MaterialTheme.colorScheme.inversePrimary) }
            }
        },
    ) { Text(visuals.message) }
}

@Composable
fun PlaylistSaveFeedback(host: SnackbarHostState) {
    val notices by PlaylistSaves.notices.collectAsState()
    val notice = notices.firstOrNull() ?: return
    val progress = notice.progress
    val completed = progress?.completed?.collectAsState()?.value
    LaunchedEffect(host, notice, completed) {
        when {
            progress != null -> {
                val result =
                    host.showSnackbar(
                        getString(Res.string.playlist_add_progress, progress.completed.value, progress.total),
                        actionLabel = getString(Res.string.cancel),
                        duration = SnackbarDuration.Indefinite,
                    )
                if (result == SnackbarResult.ActionPerformed) progress.cancelled.value = true
            }

            notice.error != null -> {
                val message =
                    getString(
                        when {
                            notice.stopped -> Res.string.playlist_save_stopped
                            notice.refreshOnly -> Res.string.playlist_cache_failed
                            else -> Res.string.playlist_save_failed
                        },
                        notice.name,
                    )
                val result = host.showSnackbar(PlaylistFailureVisuals(message, getString(Res.string.retry), "$message\n${notice.error}"))
                if (result == SnackbarResult.ActionPerformed) notice.retry?.invoke()
            }

            notice.pending -> {
                host.showSnackbar(getString(Res.string.playlist_save_pending, notice.name))
            }

            notice.added == 0 -> {
                host.showSnackbar(getString(Res.string.playlist_save_skipped, notice.name))
            }

            else -> {
                host.showSnackbar(getPluralString(Res.plurals.added_songs_to_playlist, notice.added, notice.added, notice.name))
            }
        }
        PlaylistSaves.notices.update { it - notice }
    }
}
