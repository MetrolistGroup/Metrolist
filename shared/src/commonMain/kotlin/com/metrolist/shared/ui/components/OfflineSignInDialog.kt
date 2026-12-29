@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.components

import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.offline_mode
import com.metrolist.shared.generated.resources.offline_mode_sign_in
import com.metrolist.shared.generated.resources.offline_mode_turn_off
import com.metrolist.shared.settings.OfflineMode
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import org.jetbrains.compose.resources.stringResource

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
