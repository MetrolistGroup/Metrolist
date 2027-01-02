package com.metrolist.shared.deviceconnect

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.device_connect_playing_on
import com.metrolist.shared.generated.resources.device_connect_playing_on_with_artists
import com.metrolist.shared.ui.components.playerAccentContentColor
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.player.focusedPlayerBorder
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import org.jetbrains.compose.resources.stringResource

/** Name of the device whose playback this one follows, or null while playback is local. */
val LocalFollowedDeviceName = compositionLocalOf<String?> { null }

@Composable
fun rememberFollowedDeviceName(manager: DeviceConnectManager?): String? {
    val name by remember(manager) {
        if (manager == null) {
            flowOf(null)
        } else {
            combine(manager.remote.state, manager.state) { sync, devices ->
                val target = sync.targetId?.takeIf { it != devices.localDeviceId }
                devices.peers.firstOrNull { it.id == target }?.let { peer -> peer.name.ifBlank { peer.id } }
            }.distinctUntilChanged()
        }
    }.collectAsState(null)
    return name
}

/** Opens the device picker of the surrounding player. */
val LocalOpenDevicePicker = staticCompositionLocalOf<() -> Unit> { {} }

/**
 * Names the followed device below the playback controls and opens the device picker, or shows nothing while playback is
 * local. It stays away from the artist names, which are links that are easy to hit by mistake.
 */
@Composable
fun FollowedDeviceButton(
    modifier: Modifier = Modifier,
    color: Color = playerAccentContentColor(),
    onClick: () -> Unit = LocalOpenDevicePicker.current,
) {
    val device = LocalFollowedDeviceName.current ?: return
    val description = stringResource(Res.string.device_connect_playing_on, device)
    Surface(
        onClick = onClick,
        modifier = modifier.focusedPlayerBorder(CircleShape),
        shape = CircleShape,
        color = Color.Transparent,
        contentColor = color,
    ) {
        Row(
            modifier =
                Modifier
                    .heightIn(min = 32.dp)
                    .padding(horizontal = 8.dp)
                    .clearAndSetSemantics { contentDescription = description },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(MetrolistIcons.Outlined.Devices, null, Modifier.size(18.dp))
            Text(device, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Strip along the bottom of the desktop window that names the followed device, or nothing while playback is local. */
@Composable
fun FollowedDeviceBar(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val device = LocalFollowedDeviceName.current ?: return
    // The strip spans the window, so it needs no extra touch target that would show as empty space around it.
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        Surface(
            onClick = onClick,
            modifier = modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ) {
            Row(
                modifier = Modifier.heightIn(min = 28.dp).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(MetrolistIcons.Outlined.Devices, null, Modifier.size(16.dp))
                Text(
                    text = stringResource(Res.string.device_connect_playing_on, device),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The mini player's second line. The device comes first so a long artist list cannot push it out of view. */
@Composable
fun miniPlayerSubtitle(artists: String): String {
    val device = LocalFollowedDeviceName.current ?: return artists
    return if (artists.isBlank()) {
        stringResource(Res.string.device_connect_playing_on, device)
    } else {
        stringResource(Res.string.device_connect_playing_on_with_artists, device, artists)
    }
}
