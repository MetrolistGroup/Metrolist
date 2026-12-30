package com.metrolist.shared.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.dismiss
import com.metrolist.shared.generated.resources.upload_action
import com.metrolist.shared.generated.resources.upload_channel_unavailable
import com.metrolist.shared.generated.resources.upload_failed
import com.metrolist.shared.generated.resources.upload_failures
import com.metrolist.shared.generated.resources.upload_progress
import com.metrolist.shared.generated.resources.upload_sign_in_required
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.SongUploadQueue
import com.metrolist.shared.ui.icons.MetrolistIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

@Composable
fun rememberUploadAction(
    onError: suspend (String) -> Unit,
    pick: suspend (String) -> Unit,
): () -> Unit {
    val scope = rememberCoroutineScope()
    return {
        scope.launch {
            try {
                val account = SongUploadQueue.pickerAccount()
                when {
                    account != null -> pick(account)
                    GlobalYouTubeRepository.instance.canManagePlaylists() -> onError(getString(Res.string.upload_channel_unavailable))
                    else -> onError(getString(Res.string.upload_sign_in_required))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                onError(getString(Res.string.upload_failed))
            }
        }
    }
}

@Composable
fun UploadQueuePanel(onUpload: (() -> Unit)? = null) {
    val state by SongUploadQueue.state.collectAsState()
    if (state.total == 0 && onUpload == null) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            if (state.total > 0) {
                Text(stringResource(Res.string.upload_progress, state.completed, state.total))
                if (state.active) {
                    LinearProgressIndicator(
                        progress = { state.progress / (state.total * 100f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                state.error?.let { error ->
                    val message by produceState("", error) { value = error.localizedErrorMessage() }
                    Text(stringResource(Res.string.upload_failures, state.failed, message))
                }
            }
        }
        if (state.total > 0) {
            if (state.active) {
                TextButton(onClick = SongUploadQueue::cancel) { Text(stringResource(Res.string.cancel)) }
            } else {
                TextButton(onClick = SongUploadQueue::dismiss) { Text(stringResource(Res.string.dismiss)) }
            }
        }
        if (onUpload != null) {
            TextButton(onClick = onUpload) {
                Icon(MetrolistIcons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(Res.string.upload_action))
            }
        }
    }
}
