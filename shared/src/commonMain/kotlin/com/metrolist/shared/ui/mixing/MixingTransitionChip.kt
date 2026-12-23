package com.metrolist.shared.ui.mixing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.MixingTransitionEntity
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.mixing_transition_auto
import com.metrolist.shared.generated.resources.mixing_transition_chip_description
import com.metrolist.shared.generated.resources.mixing_transition_custom
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.mixingPlaylistKey
import com.metrolist.shared.ui.icons.MetrolistIcons
import org.jetbrains.compose.resources.stringResource
import org.koin.mp.KoinPlatform

/** The playlist's Custom transitions keyed by (outgoing song id, incoming song id); empty while [enabled] is false. */
@Composable
fun rememberMixingTransitions(
    playlistId: String?,
    enabled: Boolean,
): Map<Pair<String, String>, MixingTransitionEntity> {
    var transitions by remember(playlistId) { mutableStateOf(emptyMap<Pair<String, String>, MixingTransitionEntity>()) }
    LaunchedEffect(playlistId, enabled) {
        if (!enabled || playlistId == null) {
            transitions = emptyMap()
            return@LaunchedEffect
        }
        KoinPlatform
            .getKoin()
            .get<MusicDatabase>()
            .dao()
            .mixingTransitions(mixingPlaylistKey(playlistId))
            .collect { rows -> transitions = rows.associateBy { it.fromSongId to it.toSongId } }
    }
    return transitions
}

/** The chip under a song of a mixed playlist: how it blends into the next one, and the way into the editor. */
@Composable
fun MixingTransitionChip(
    from: SongItem,
    to: SongItem,
    custom: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(Res.string.mixing_transition_chip_description, from.title, to.title)
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.height(28.dp).semantics { contentDescription = description },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (custom) MetrolistIcons.Outlined.Equalizer else MetrolistIcons.Outlined.AutoAwesome,
                contentDescription = null,
                tint = if (custom) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = stringResource(if (custom) Res.string.mixing_transition_custom else Res.string.mixing_transition_auto),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}
