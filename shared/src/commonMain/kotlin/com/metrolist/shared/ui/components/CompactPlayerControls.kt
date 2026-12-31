/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.action_like
import com.metrolist.shared.generated.resources.add_to_playlist
import com.metrolist.shared.generated.resources.loading
import com.metrolist.shared.generated.resources.next
import com.metrolist.shared.generated.resources.pause
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.previous
import com.metrolist.shared.generated.resources.unlike
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.haptics.rememberMetrolistHaptics
import com.metrolist.shared.ui.icons.MetrolistIcons
import org.jetbrains.compose.resources.stringResource

/**
 * Compact 5-button transport row:
 * Like (24dp) · Previous (28dp) · Play/Pause circle (64dp / 32dp icon) · Next (28dp) · Add to playlist (24dp).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CompactPlayerTransportControls(
    isPlaying: Boolean,
    isLoading: Boolean,
    isLiked: Boolean,
    onToggleLike: () -> Unit,
    onSkipPrevious: (() -> Unit)?,
    onTogglePlay: () -> Unit,
    onSkipNext: (() -> Unit)?,
    onAddToPlaylist: (() -> Unit)?,
    iconTint: Color,
    playContainerColor: Color,
    playContentColor: Color,
    modifier: Modifier = Modifier,
    showLoadingIndicator: Boolean = true,
    onLongSkipPrevious: (() -> Unit)? = null,
    onLongSkipNext: (() -> Unit)? = null,
    likedTint: Color =
        if (Settings.shared.monochromePlayerControls) {
            iconTint
        } else {
            MaterialTheme.colorScheme.error
        },
    playPauseFocusRequester: FocusRequester? = null,
) {
    val likeDesc = stringResource(if (isLiked) Res.string.unlike else Res.string.action_like)
    val previousDesc = stringResource(Res.string.previous)
    val nextDesc = stringResource(Res.string.next)
    val playPauseDesc = stringResource(if (isPlaying) Res.string.pause else Res.string.play)
    val loadingDesc = stringResource(Res.string.loading)
    val addToPlaylistDesc = stringResource(Res.string.add_to_playlist)
    val haptics = rememberMetrolistHaptics()

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val availableWidth = if (constraints.hasBoundedWidth) maxWidth else 256.dp
        val scale = (availableWidth.value / 256f).coerceIn(0.5f, 1f)
        val playSize = 64.dp * scale
        val sideSize = ((availableWidth - playSize) / 4).coerceIn(28.dp, 48.dp)
        val playIconSize = 32.dp * scale
        val skipIconSize = 28.dp * scale
        val actionIconSize = 24.dp * scale

        Row(
            modifier = Modifier.fillMaxWidth().height(playSize),
            horizontalArrangement = Arrangement.Absolute.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconToggleButton(
                checked = isLiked,
                onCheckedChange = { onToggleLike() },
                colors =
                    IconButtonDefaults.iconToggleButtonColors(
                        contentColor = iconTint,
                        checkedContentColor = likedTint,
                    ),
                modifier = Modifier.size(sideSize),
            ) {
                Icon(
                    imageVector = if (isLiked) MetrolistIcons.Filled.Favorite else MetrolistIcons.Outlined.FavoriteBorder,
                    contentDescription = likeDesc,
                    modifier = Modifier.size(actionIconSize),
                )
            }

            Box(
                modifier =
                    Modifier
                        .size(sideSize)
                        .clip(CircleShape)
                        .episodeLongPress(onSkipPrevious != null, forward = false, action = onLongSkipPrevious)
                        .clickable(enabled = onSkipPrevious != null) { onSkipPrevious?.invoke() }
                        .alpha(if (onSkipPrevious != null) 1f else 0.38f)
                        .semantics {
                            role = Role.Button
                            contentDescription = previousDesc
                        },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MetrolistIcons.Rounded.SkipPrevious,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(skipIconSize),
                )
            }

            Surface(
                onClick = {
                    haptics.toggle(!isPlaying)
                    onTogglePlay()
                },
                shape = CircleShape,
                color = playContainerColor,
                contentColor = playContentColor,
                modifier =
                    Modifier
                        .size(playSize)
                        .let { if (playPauseFocusRequester != null) it.focusRequester(playPauseFocusRequester) else it }
                        .semantics {
                            role = Role.Button
                            contentDescription = if (isLoading && showLoadingIndicator) loadingDesc else playPauseDesc
                        },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (isLoading && showLoadingIndicator) {
                        LoadingIndicator(
                            modifier = Modifier.size(playIconSize),
                            color = playContentColor,
                        )
                    } else {
                        Icon(
                            imageVector = if (isPlaying) MetrolistIcons.Rounded.Pause else MetrolistIcons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = playContentColor,
                            modifier = Modifier.size(playIconSize),
                        )
                    }
                }
            }

            Box(
                modifier =
                    Modifier
                        .size(sideSize)
                        .clip(CircleShape)
                        .episodeLongPress(onSkipNext != null, forward = true, action = onLongSkipNext)
                        .clickable(enabled = onSkipNext != null) { onSkipNext?.invoke() }
                        .alpha(if (onSkipNext != null) 1f else 0.38f)
                        .semantics {
                            role = Role.Button
                            contentDescription = nextDesc
                        },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MetrolistIcons.Rounded.SkipNext,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(skipIconSize),
                )
            }

            IconButton(
                onClick = { onAddToPlaylist?.invoke() },
                enabled = onAddToPlaylist != null,
                modifier = Modifier.size(sideSize).alpha(if (onAddToPlaylist != null) 1f else 0.38f),
            ) {
                Icon(
                    imageVector = MetrolistIcons.Outlined.AddCircle,
                    contentDescription = addToPlaylistDesc,
                    tint = iconTint,
                    modifier = Modifier.size(actionIconSize),
                )
            }
        }
    }
}
