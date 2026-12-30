@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.add_to_favorites
import com.metrolist.shared.generated.resources.add_to_playlist
import com.metrolist.shared.generated.resources.loading
import com.metrolist.shared.generated.resources.mini_player_subscribe_artist
import com.metrolist.shared.generated.resources.mini_player_unsubscribe_artist
import com.metrolist.shared.generated.resources.next
import com.metrolist.shared.generated.resources.pause
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.previous
import com.metrolist.shared.generated.resources.remove_from_favorites
import com.metrolist.shared.settings.MiniPlayerButton
import com.metrolist.shared.settings.MiniPlayerLayout
import com.metrolist.shared.ui.haptics.HapticEvent
import com.metrolist.shared.ui.haptics.MetrolistHaptics
import com.metrolist.shared.ui.haptics.rememberMetrolistHaptics
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.tv.tvFocusHighlight
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/** Playback state and actions behind the mini player's buttons. A null action is unavailable for the current song. */
@Immutable
data class MiniPlayerControls(
    val isPlaying: Boolean,
    val isLoading: Boolean = false,
    val playbackEnabled: Boolean = true,
    val canSkipNext: Boolean = true,
    val canSkipPrevious: Boolean = true,
    val isLiked: Boolean = false,
    val isArtistSubscribed: Boolean = false,
    val onTogglePlay: () -> Unit = {},
    val onSkipNext: () -> Unit = {},
    val onSkipPrevious: () -> Unit = {},
    val onAddToPlaylist: (() -> Unit)? = null,
    val onSubscribeToggle: (() -> Unit)? = null,
    val onLike: (() -> Unit)? = null,
    // A Listen Together guest gets mute and unmute here instead of play and pause.
    val playbackActionLabel: String? = null,
    val playbackActionIcon: ImageVector? = null,
)

private class MiniPlayerButtonState(
    val icon: ImageVector,
    val label: String,
    val selected: Boolean = false,
    val onClick: (() -> Unit)?,
)

/** The title keeps the rest of the row, so it stays readable however many buttons are on. */
private const val MAX_BUTTONS_WIDTH_FRACTION = 0.68f

/** Most buttons that keep the normal gap. More of them move closer together before the row starts to scroll. */
private const val MAX_SPACED_BUTTONS = 3

@Composable
fun MiniPlayerButtons(
    layout: MiniPlayerLayout,
    buttons: List<MiniPlayerButton>,
    controls: MiniPlayerControls,
    contentColor: Color,
    modifier: Modifier = Modifier,
    borderColor: Color = contentColor.copy(alpha = 0.25f),
    vintageIconSize: Dp = 24.dp,
    vintageSpacing: Dp = 4.dp,
) {
    val haptics = rememberMetrolistHaptics()
    val visible =
        buttons
            .map { it to controls.state(it, haptics) }
            // The outlined styles leave out an action the song does not have, such as subscribing without an artist page.
            // Skip buttons only turn off, so the row does not move at the ends of the queue.
            .filter { (button, state) -> state.onClick != null || button.isTransport || !layout.outlined }
            .ifEmpty { return }
    val leftToRight = visible.any { (button, _) -> button.isTransport }
    val spacing =
        when {
            layout.outlined -> 4.dp
            layout == MiniPlayerLayout.EXPRESSIVE -> if (visible.size > MAX_SPACED_BUTTONS) 4.dp else 8.dp
            else -> if (visible.size > MAX_SPACED_BUTTONS) 0.dp else vintageSpacing
        }
    val scrollState = rememberScrollState()
    Row(
        modifier =
            modifier
                .maxWidthFraction(MAX_BUTTONS_WIDTH_FRACTION)
                .horizontalScroll(
                    state = scrollState,
                    // A row that fits leaves horizontal swipes to the player, which changes tracks with them.
                    enabled = scrollState.maxValue > 0,
                    // An overflowing left-to-right row starts at its left end in RTL languages too.
                    reverseScrolling = leftToRight && LocalLayoutDirection.current == LayoutDirection.Rtl,
                ),
        horizontalArrangement = if (leftToRight) Arrangement.Absolute.spacedBy(spacing) else Arrangement.spacedBy(spacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        visible.forEach { (button, state) ->
            key(button) {
                val tagged =
                    when (button) {
                        MiniPlayerButton.PLAY_PAUSE -> Modifier.testTag("mini_player_play")
                        MiniPlayerButton.NEXT -> Modifier.testTag("mini_player_skip_next")
                        else -> Modifier
                    }
                val loading = button == MiniPlayerButton.PLAY_PAUSE && controls.isLoading
                when (layout) {
                    MiniPlayerLayout.EXPRESSIVE -> {
                        ExpressiveMiniPlayerButton(button, state, tagged)
                    }

                    MiniPlayerLayout.MODERN, MiniPlayerLayout.WIDE -> {
                        OutlinedMiniPlayerButton(button, state, contentColor, borderColor, tagged)
                    }

                    MiniPlayerLayout.VINTAGE -> {
                        VintageMiniPlayerButton(button, state, loading, contentColor, vintageIconSize, tagged)
                    }
                }
            }
        }
    }
}

private val MiniPlayerLayout.outlined: Boolean
    get() = this == MiniPlayerLayout.MODERN || this == MiniPlayerLayout.WIDE

private fun Modifier.maxWidthFraction(fraction: Float): Modifier =
    layout { measurable, constraints ->
        val maxWidth = if (constraints.hasBoundedWidth) (constraints.maxWidth * fraction).roundToInt() else constraints.maxWidth
        val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = maxWidth))
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }

@Composable
private fun MiniPlayerControls.state(
    button: MiniPlayerButton,
    haptics: MetrolistHaptics,
): MiniPlayerButtonState =
    when (button) {
        MiniPlayerButton.PREVIOUS -> {
            MiniPlayerButtonState(
                icon = MetrolistIcons.Rounded.SkipPrevious,
                label = stringResource(Res.string.previous),
                onClick = onSkipPrevious.takeIf { canSkipPrevious },
            )
        }

        MiniPlayerButton.PLAY_PAUSE -> {
            MiniPlayerButtonState(
                icon = playbackActionIcon ?: if (isPlaying) MetrolistIcons.Rounded.Pause else MetrolistIcons.Rounded.PlayArrow,
                label = playbackActionLabel ?: stringResource(if (isPlaying) Res.string.pause else Res.string.play),
                onClick = onTogglePlay.takeIf { playbackEnabled },
            )
        }

        MiniPlayerButton.NEXT -> {
            MiniPlayerButtonState(
                icon = MetrolistIcons.Rounded.SkipNext,
                label = stringResource(Res.string.next),
                onClick = onSkipNext.takeIf { canSkipNext },
            )
        }

        MiniPlayerButton.PLAYLIST -> {
            MiniPlayerButtonState(
                icon = MetrolistIcons.AutoMirrored.Outlined.PlaylistAdd,
                label = stringResource(Res.string.add_to_playlist),
                onClick =
                    onAddToPlaylist?.let { action ->
                        {
                            haptics.perform(HapticEvent.PRESS)
                            action()
                        }
                    },
            )
        }

        MiniPlayerButton.SUBSCRIBE -> {
            MiniPlayerButtonState(
                icon = if (isArtistSubscribed) MetrolistIcons.Filled.PersonRemove else MetrolistIcons.Filled.PersonAdd,
                label =
                    stringResource(
                        if (isArtistSubscribed) Res.string.mini_player_unsubscribe_artist else Res.string.mini_player_subscribe_artist,
                    ),
                selected = isArtistSubscribed,
                onClick =
                    onSubscribeToggle?.let { action ->
                        {
                            haptics.toggle(!isArtistSubscribed)
                            action()
                        }
                    },
            )
        }

        MiniPlayerButton.LIKE -> {
            MiniPlayerButtonState(
                icon = if (isLiked) MetrolistIcons.Filled.Favorite else MetrolistIcons.Outlined.FavoriteBorder,
                label = stringResource(if (isLiked) Res.string.remove_from_favorites else Res.string.add_to_favorites),
                selected = isLiked,
                onClick =
                    onLike?.let { action ->
                        {
                            haptics.toggle(!isLiked)
                            action()
                        }
                    },
            )
        }
    }

@Composable
private fun ExpressiveMiniPlayerButton(
    button: MiniPlayerButton,
    state: MiniPlayerButtonState,
    modifier: Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val primary = button == MiniPlayerButton.PLAY_PAUSE
    val tint =
        when {
            primary -> scheme.onPrimary
            button == MiniPlayerButton.LIKE && state.selected -> scheme.error
            else -> scheme.primary
        }
    Box(
        modifier =
            modifier
                .size(36.dp)
                .tvFocusHighlight(CircleShape, scale = 1f, outlined = true)
                .clip(CircleShape)
                .background(if (primary) scheme.primary else scheme.onPrimary)
                .clickable(enabled = state.onClick != null, role = Role.Button) { state.onClick?.invoke() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = state.icon,
            contentDescription = state.label,
            tint = if (state.onClick != null) tint else tint.copy(alpha = 0.38f),
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun OutlinedMiniPlayerButton(
    button: MiniPlayerButton,
    state: MiniPlayerButtonState,
    contentColor: Color,
    borderColor: Color,
    modifier: Modifier,
) {
    val subscribed = button == MiniPlayerButton.SUBSCRIBE && state.selected
    OutlinedIconButton(
        onClick = { state.onClick?.invoke() },
        enabled = state.onClick != null,
        modifier = modifier.size(48.dp).tvFocusHighlight(CircleShape, scale = 1f, borderWidth = 4.dp),
        shapes = IconButtonDefaults.shapes(shape = CircleShape),
        border = BorderStroke(1.dp, if (subscribed) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else borderColor),
        colors =
            IconButtonDefaults.outlinedIconButtonColors(
                contentColor = selectedColor(button, state, contentColor),
                disabledContentColor = contentColor.copy(alpha = 0.38f),
            ),
    ) {
        Icon(state.icon, contentDescription = state.label, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun VintageMiniPlayerButton(
    button: MiniPlayerButton,
    state: MiniPlayerButtonState,
    loading: Boolean,
    contentColor: Color,
    iconSize: Dp,
    modifier: Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val skips = button == MiniPlayerButton.PREVIOUS || button == MiniPlayerButton.NEXT
    IconButton(
        onClick = { state.onClick?.invoke() },
        enabled = state.onClick != null,
        modifier = modifier.tvFocusHighlight(CircleShape, scale = 1f),
        shapes = IconButtonDefaults.shapes(),
        colors =
            if (skips) {
                IconButtonDefaults.iconButtonColors(
                    containerColor = scheme.secondaryContainer,
                    contentColor = scheme.onSecondaryContainer,
                )
            } else {
                IconButtonDefaults.iconButtonColors(
                    contentColor = selectedColor(button, state, contentColor),
                    disabledContentColor = contentColor.copy(alpha = 0.38f),
                )
            },
    ) {
        if (loading) {
            val loadingText = stringResource(Res.string.loading)
            LoadingIndicator(
                modifier = Modifier.size(iconSize + 4.dp).semantics { contentDescription = loadingText },
                color = contentColor,
            )
        } else {
            Icon(state.icon, contentDescription = state.label, modifier = Modifier.size(iconSize))
        }
    }
}

@Composable
private fun selectedColor(
    button: MiniPlayerButton,
    state: MiniPlayerButtonState,
    contentColor: Color,
): Color =
    when {
        !state.selected -> contentColor
        button == MiniPlayerButton.LIKE -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }
