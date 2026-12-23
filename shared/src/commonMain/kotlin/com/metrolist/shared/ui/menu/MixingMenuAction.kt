package com.metrolist.shared.ui.menu

import androidx.compose.runtime.Composable
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.mixing_enable
import com.metrolist.shared.playback.automix.Automix
import com.metrolist.shared.settings.MixedPlaylists
import com.metrolist.shared.ui.components.PlayerMenuAction
import com.metrolist.shared.ui.icons.MetrolistIcons
import org.jetbrains.compose.resources.stringResource

/** The playlist menu's "Enable Mixing" switch, null where Automix cannot run; stays open on click so the switch animates. */
@Composable
fun mixingMenuAction(playlistId: String): PlayerMenuAction? {
    if (!Automix.isSupported) return null
    val mixed = MixedPlaylists.isMixed(playlistId)
    return PlayerMenuAction(
        icon = MetrolistIcons.Outlined.Tune,
        title = stringResource(Res.string.mixing_enable),
        selected = mixed,
        onClick = {
            MixedPlaylists.setMixed(playlistId, !mixed)
            // Turning Mixing on also retries a model download that failed earlier.
            if (!mixed) Automix.installComponents()
        },
    )
}
