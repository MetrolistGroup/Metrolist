package com.metrolist.shared.ui.menu

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.action_download
import com.metrolist.shared.generated.resources.automix
import com.metrolist.shared.generated.resources.automix_download_confirm
import com.metrolist.shared.generated.resources.mixing_enable
import com.metrolist.shared.playback.automix.Automix
import com.metrolist.shared.playback.automix.AutomixComponentsState
import com.metrolist.shared.settings.MixedPlaylists
import com.metrolist.shared.ui.components.PlayerMenuAction
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.settings.SettingsConfirmDialog
import com.metrolist.shared.ui.utils.rememberFileSizeFormatter
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import org.jetbrains.compose.resources.stringResource

/** The playlist menu's "Enable Mixing" switch, null where Automix cannot run; stays open on click so the switch animates. */
@Composable
fun mixingMenuAction(playlistId: String): PlayerMenuAction? {
    if (!Automix.isSupported) return null
    val mixed = MixedPlaylists.isMixed(playlistId)
    val downloadSize = rememberFileSizeFormatter()(Automix.downloadBytes)
    var confirmDownload by remember { mutableStateOf(false) }

    fun enable() {
        MixedPlaylists.setMixed(playlistId, true)
        // Turning Mixing on also retries a model download that failed earlier.
        Automix.installComponents()
    }
    if (confirmDownload) {
        SettingsConfirmDialog(
            title = stringResource(Res.string.automix),
            message = stringResource(Res.string.automix_download_confirm, downloadSize),
            confirmLabel = stringResource(Res.string.action_download),
            onConfirm = ::enable,
            onDismiss = { confirmDownload = false },
        )
    }
    return PlayerMenuAction(
        icon = MetrolistIcons.Outlined.Tune,
        title = stringResource(Res.string.mixing_enable),
        selected = mixed,
        onClick = {
            val state = Automix.componentsState.value
            val needsDownload = state == AutomixComponentsState.NOT_INSTALLED || state == AutomixComponentsState.FAILED
            when {
                mixed -> MixedPlaylists.setMixed(playlistId, false)
                needsDownload && PlaybackNetworkStateStore.current.isCellular -> confirmDownload = true
                else -> enable()
            }
        },
    )
}
