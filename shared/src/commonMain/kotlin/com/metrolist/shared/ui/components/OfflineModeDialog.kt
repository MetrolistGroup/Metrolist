@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.close
import com.metrolist.shared.generated.resources.offline_lyrics_desc
import com.metrolist.shared.generated.resources.offline_lyrics_download
import com.metrolist.shared.generated.resources.offline_lyrics_failed
import com.metrolist.shared.generated.resources.offline_lyrics_progress
import com.metrolist.shared.generated.resources.offline_lyrics_saved
import com.metrolist.shared.generated.resources.offline_mode
import com.metrolist.shared.generated.resources.offline_mode_no_internet
import com.metrolist.shared.generated.resources.offline_mode_no_internet_desc
import com.metrolist.shared.generated.resources.offline_mode_off
import com.metrolist.shared.generated.resources.offline_mode_sign_in
import com.metrolist.shared.generated.resources.offline_mode_turn_off
import com.metrolist.shared.generated.resources.offline_mode_wifi_only
import com.metrolist.shared.generated.resources.offline_mode_wifi_only_desc
import com.metrolist.shared.repository.OfflineLyricsDownload
import com.metrolist.shared.settings.OfflineMode
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.utils.verticalScrollWithDrag
import com.metrolist.shared.utils.isDesktop
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

internal fun OfflineMode.label(): StringResource =
    when (this) {
        OfflineMode.OFF -> Res.string.offline_mode_off
        OfflineMode.WIFI_ONLY -> Res.string.offline_mode_wifi_only
        OfflineMode.NO_INTERNET -> Res.string.offline_mode_no_internet
    }

private fun OfflineMode.description(): StringResource? =
    when (this) {
        OfflineMode.OFF -> null
        OfflineMode.WIFI_ONLY -> Res.string.offline_mode_wifi_only_desc
        OfflineMode.NO_INTERNET -> Res.string.offline_mode_no_internet_desc
    }

@Composable
internal fun OfflineModeDialog(onDismiss: () -> Unit) {
    val settings = Settings.shared
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.offline_mode)) },
        text = {
            Column(
                Modifier.verticalScrollWithDrag(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(Modifier.selectableGroup()) {
                    OfflineMode.entries
                        // Desktop networks are never reported as mobile data.
                        .filterNot { isDesktop && it == OfflineMode.WIFI_ONLY }
                        .forEach { mode ->
                            OfflineModeRow(mode, selected = settings.offlineMode == mode) { settings.offlineMode = mode }
                        }
                }
                OfflineLyricsSection()
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.close)) }
        },
    )
}

@Composable
private fun OfflineModeRow(
    mode: OfflineMode,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                stringResource(mode.label()),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            mode.description()?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

@Composable
private fun OfflineLyricsSection() {
    val state by OfflineLyricsDownload.state.collectAsState()
    val network by PlaybackNetworkStateStore.state.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val current = state
        Text(
            when (current) {
                OfflineLyricsDownload.State.Idle -> {
                    stringResource(Res.string.offline_lyrics_desc)
                }

                OfflineLyricsDownload.State.Failed -> {
                    stringResource(Res.string.offline_lyrics_failed)
                }

                is OfflineLyricsDownload.State.Finished -> {
                    pluralStringResource(Res.plurals.offline_lyrics_saved, current.saved, current.saved)
                }

                is OfflineLyricsDownload.State.Running -> {
                    current.total?.let { stringResource(Res.string.offline_lyrics_progress, current.checked, it) }
                        ?: stringResource(Res.string.offline_lyrics_desc)
                }
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        if (current is OfflineLyricsDownload.State.Running) {
            val total = current.total
            if (total == null || total == 0) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(progress = { current.checked.toFloat() / total }, modifier = Modifier.fillMaxWidth())
            }
            TextButton(onClick = OfflineLyricsDownload::cancel, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(Res.string.cancel))
            }
        } else {
            FilledTonalButton(
                onClick = OfflineLyricsDownload::start,
                enabled = network.connected,
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(stringResource(Res.string.offline_lyrics_download))
            }
        }
    }
}

/** Offers to turn offline mode off in place of a sign-in page, which cannot load. Returns whether the page must stay closed. */
@Composable
fun signInBlockedByOfflineMode(onDismiss: () -> Unit): Boolean {
    val blocked by PlaybackNetworkStateStore.blocked.collectAsState()
    if (blocked) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(Res.string.offline_mode)) },
            text = { Text(stringResource(Res.string.offline_mode_sign_in)) },
            confirmButton = {
                TextButton(onClick = { Settings.shared.offlineMode = OfflineMode.OFF }, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(Res.string.offline_mode_turn_off))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.cancel)) }
            },
        )
    }
    return blocked
}
