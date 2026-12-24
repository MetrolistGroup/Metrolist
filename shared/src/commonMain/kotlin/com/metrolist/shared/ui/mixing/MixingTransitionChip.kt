package com.metrolist.shared.ui.mixing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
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

// The middle of the artwork in the rows above and below.
private val ARTWORK_CENTER = 48.dp
private val LINK_LENGTH = 8.dp

// The rows' own gap, which the link has to cross too.
private val ROW_GAP = 2.dp

/** The link between two songs of a mixed playlist: how the first blends into the next, and the way into the editor. */
@Composable
fun MixingTransitionChip(
    from: SongItem,
    to: SongItem,
    custom: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(Res.string.mixing_transition_chip_description, from.title, to.title)
    val colors = MaterialTheme.colorScheme
    val link = colors.outlineVariant
    Box(
        modifier
            .fillMaxWidth()
            .drawBehind {
                val center = ARTWORK_CENTER.toPx()
                val x = if (layoutDirection == LayoutDirection.Rtl) size.width - center else center
                drawLine(link, Offset(x, -ROW_GAP.toPx()), Offset(x, size.height), strokeWidth = 3.dp.toPx())
            }.padding(start = ARTWORK_CENTER - CHIP_PADDING - ICON_SIZE / 2, top = LINK_LENGTH - ROW_GAP, bottom = LINK_LENGTH),
    ) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = if (custom) colors.primaryContainer else colors.surfaceContainerHigh,
            contentColor = if (custom) colors.onPrimaryContainer else colors.onSurfaceVariant,
            modifier = Modifier.height(32.dp).semantics { contentDescription = description },
        ) {
            Row(
                modifier = Modifier.padding(start = CHIP_PADDING, end = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = if (custom) MetrolistIcons.Outlined.Equalizer else MetrolistIcons.Outlined.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(ICON_SIZE),
                )
                Text(
                    text = stringResource(if (custom) Res.string.mixing_transition_custom else Res.string.mixing_transition_auto),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

private val CHIP_PADDING = 10.dp
private val ICON_SIZE = 18.dp
