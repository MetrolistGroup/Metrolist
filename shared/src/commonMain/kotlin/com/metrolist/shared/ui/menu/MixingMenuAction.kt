package com.metrolist.shared.ui.menu

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.action_download
import com.metrolist.shared.generated.resources.automix_desc_download
import com.metrolist.shared.generated.resources.automix_download_components
import com.metrolist.shared.generated.resources.automix_download_confirm
import com.metrolist.shared.generated.resources.automix_download_disclosure
import com.metrolist.shared.generated.resources.automix_download_failed
import com.metrolist.shared.generated.resources.automix_downloading
import com.metrolist.shared.generated.resources.beta_tag
import com.metrolist.shared.generated.resources.brand_github
import com.metrolist.shared.generated.resources.brand_maven_central
import com.metrolist.shared.generated.resources.mixing_enable
import com.metrolist.shared.generated.resources.retry
import com.metrolist.shared.playback.automix.Automix
import com.metrolist.shared.playback.automix.AutomixComponentsState
import com.metrolist.shared.settings.MixedPlaylists
import com.metrolist.shared.ui.components.PlayerMenuAction
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.settings.SettingsConfirmDialog
import com.metrolist.shared.ui.utils.rememberFileSizeFormatter
import com.metrolist.shared.utils.isDesktop
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import org.jetbrains.compose.resources.stringResource

/**
 * The playlist menu's "Mix" switch, empty where transitions cannot run; it stays open on click so the switch animates. Until
 * the one-time download is installed it shows its size, progress or failure, with a retry under a mixed playlist.
 */
@Composable
fun mixingMenuActions(playlistId: String): List<PlayerMenuAction> {
    if (!Automix.isSupported) return emptyList()
    val mixed = MixedPlaylists.isMixed(playlistId)
    val state by Automix.componentsState.collectAsState()
    val downloadSize = rememberFileSizeFormatter()(Automix.downloadBytes)
    // What to do once the download is allowed; null while nothing is being asked.
    var confirmed by remember(playlistId) { mutableStateOf<(() -> Unit)?>(null) }

    fun download(then: () -> Unit) {
        val current = Automix.componentsState.value
        val needsDownload = current == AutomixComponentsState.NOT_INSTALLED || current == AutomixComponentsState.FAILED
        if (!needsDownload) return then()
        confirmed = then
    }
    confirmed?.let { start ->
        val network by PlaybackNetworkStateStore.state.collectAsState()
        val cellular = network.isCellular
        val source = stringResource(if (isDesktop) Res.string.brand_github else Res.string.brand_maven_central)
        val sizeMessage = if (cellular) Res.string.automix_download_confirm else Res.string.automix_desc_download
        SettingsConfirmDialog(
            title = stringResource(Res.string.mixing_enable),
            message = stringResource(Res.string.automix_download_disclosure, source) + "\n\n" + stringResource(sizeMessage, downloadSize),
            confirmLabel = stringResource(Res.string.action_download),
            onConfirm = {
                start()
                Automix.installComponents(allowCellular = cellular)
            },
            onDismiss = { confirmed = null },
        )
    }
    val switch =
        PlayerMenuAction(
            icon = MetrolistIcons.Outlined.Tune,
            title = "${stringResource(Res.string.mixing_enable)} ${stringResource(Res.string.beta_tag)}",
            description =
                when (state) {
                    AutomixComponentsState.READY -> null
                    AutomixComponentsState.DOWNLOADING -> stringResource(Res.string.automix_downloading, downloadSize)
                    AutomixComponentsState.FAILED -> stringResource(Res.string.automix_download_failed, downloadSize)
                    AutomixComponentsState.NOT_INSTALLED -> stringResource(Res.string.automix_desc_download, downloadSize)
                },
            selected = mixed,
            onClick = {
                if (mixed) {
                    MixedPlaylists.setMixed(playlistId, false)
                } else {
                    download { MixedPlaylists.setMixed(playlistId, true) }
                }
            },
        )
    val failed = state == AutomixComponentsState.FAILED
    if (!mixed || (!failed && state != AutomixComponentsState.NOT_INSTALLED)) return listOf(switch)
    val retry =
        PlayerMenuAction(
            icon = if (failed) MetrolistIcons.Outlined.Refresh else MetrolistIcons.Outlined.Download,
            title = stringResource(if (failed) Res.string.retry else Res.string.automix_download_components),
            onClick = { download {} },
        )
    return listOf(switch, retry)
}
