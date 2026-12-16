package com.metrolist.shared.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.metrolist.shared.ui.glass.GlassBackdrop
import com.metrolist.shared.ui.glass.LocalGlassBackdrop
import com.metrolist.shared.ui.glass.glassPanel
import com.metrolist.shared.ui.glass.playerTopGlass
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.ux_adjust_sound
import com.metrolist.shared.generated.resources.ux_all_options
import com.metrolist.shared.generated.resources.ux_ambient_mode
import com.metrolist.shared.generated.resources.ux_more_options
import org.jetbrains.compose.resources.stringResource
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.playback.LocalPlaybackController

/** Three-dot button for the top-right corner of the player. */
@Composable
internal fun PlayerTopMenuButton(
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(36.dp).playerTopGlass(CircleShape),
    ) {
        Icon(MetrolistIcons.Default.MoreVert, contentDescription = stringResource(Res.string.ux_more_options), tint = Color.White, modifier = Modifier.size(20.dp))
    }
}

/**
 * Glass menu drawn inside the player's own composition. Because it is not a separate popup window it can
 * blur the player behind it: the player records itself into [backdrop] and [glassPanel] samples that.
 */
@Composable
internal fun PlayerGlassMenuHost(
    visible: Boolean,
    backdrop: GlassBackdrop,
    onDismiss: () -> Unit,
    onAllOptions: () -> Unit,
) {
    val playback = LocalPlaybackController.current
    val state by playback.state.collectAsState()
    val song = state.currentSong
    var sound by remember { mutableStateOf(false) }
    var ambient by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(28.dp)

    if (visible) {
        Box(
            Modifier.fillMaxSize().clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        ) {
            CompositionLocalProvider(LocalGlassBackdrop provides backdrop) {
                Column(
                    Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(top = 56.dp, end = 12.dp)
                        .width(300.dp)
                        .glassPanel(shape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        ).padding(vertical = 8.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AsyncImage(
                            model = song?.thumbnail,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)),
                        )
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(
                                song?.title.orEmpty(),
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                song?.artists?.joinToString { it.name }.orEmpty(),
                                color = Color.White.copy(alpha = 0.7f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Color.White.copy(alpha = 0.14f))
                    GlassMenuRow(stringResource(Res.string.ux_adjust_sound), MetrolistIcons.Outlined.Tune) {
                        onDismiss()
                        sound = true
                    }
                    GlassMenuRow(stringResource(Res.string.ux_ambient_mode), MetrolistIcons.Outlined.Palette) {
                        onDismiss()
                        ambient = true
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = Color.White.copy(alpha = 0.14f))
                    GlassMenuRow(stringResource(Res.string.ux_all_options), MetrolistIcons.Default.MoreVert) {
                        onDismiss()
                        onAllOptions()
                    }
                }
            }
        }
    }
    if (sound) SoundShapeScreen { sound = false }
    if (ambient) AmbientScreen { ambient = false }
}

@Composable
private fun GlassMenuRow(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = Color.White, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
    }
}
