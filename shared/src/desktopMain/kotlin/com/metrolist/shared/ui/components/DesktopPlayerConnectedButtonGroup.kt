@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalComposeUiApi::class)

package com.metrolist.shared.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.takeOrElse
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cast
import com.metrolist.shared.generated.resources.close_miniplayer
import com.metrolist.shared.generated.resources.device_connect_title
import com.metrolist.shared.generated.resources.exit_fullscreen
import com.metrolist.shared.generated.resources.fullscreen
import com.metrolist.shared.generated.resources.lyrics
import com.metrolist.shared.generated.resources.open_miniplayer
import com.metrolist.shared.generated.resources.queue
import com.metrolist.shared.generated.resources.shuffle
import com.metrolist.shared.generated.resources.sleep_timer
import com.metrolist.shared.generated.resources.subtitles
import com.metrolist.shared.generated.resources.video_viewer
import com.metrolist.shared.generated.resources.volume
import com.metrolist.shared.model.RepeatMode
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.navigation.navigationPopupSource
import com.metrolist.shared.ui.utils.measureAtLookaheadSize
import org.jetbrains.compose.resources.stringResource

@Composable
fun DesktopPlayerConnectedButtonGroup(
    onQueueClick: (() -> Unit)?,
    onLyricsClick: (() -> Unit)?,
    isLyricsActive: Boolean = false,
    isQueueActive: Boolean = false,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    volume: Float = 1f,
    onVolumeChange: (Float) -> Unit = {},
    onMiniplayerClick: (() -> Unit)? = null,
    showMiniplayer: Boolean = false,
    onFullscreenClick: (() -> Unit)? = null,
    isFullscreen: Boolean = false,
    onShuffleClick: (() -> Unit)? = null,
    isShuffled: Boolean = false,
    onRepeatClick: (() -> Unit)? = null,
    repeatMode: RepeatMode = RepeatMode.OFF,
    onSleepTimerClick: (() -> Unit)? = null,
    isSleepTimerActive: Boolean = false,
    sleepTimerDisplay: String? = null,
    sleepTimerContentDescription: String? = null,
    onVideoClick: (() -> Unit)? = null,
    isVideoActive: Boolean = false,
    isVideoEnabled: Boolean = true,
    onSubtitleClick: (() -> Unit)? = null,
    isSubtitleActive: Boolean = false,
    onCastClick: (() -> Unit)? = null,
    isCasting: Boolean = false,
    onDeviceConnectClick: (() -> Unit)? = null,
    isDeviceConnectActive: Boolean = false,
    touchTarget: Dp = 40.dp,
    sectioned: Boolean = false,
) {
    val height = if (compact) 36.dp else touchTarget
    val iconSize = if (compact) 20.dp else 24.dp
    val leftActions =
        listOfNotNull(
            onQueueClick?.let {
                PlayerControlAction(
                    MetrolistIcons.AutoMirrored.Filled.QueueMusic,
                    stringResource(Res.string.queue),
                    it,
                    isQueueActive,
                )
            },
            onLyricsClick?.let {
                PlayerControlAction(
                    MetrolistIcons.Default.Lyrics,
                    stringResource(Res.string.lyrics),
                    it,
                    isLyricsActive,
                )
            },
            onShuffleClick?.let {
                PlayerControlAction(
                    MetrolistIcons.Rounded.Shuffle,
                    stringResource(Res.string.shuffle),
                    it,
                    isShuffled,
                )
            },
            onRepeatClick?.let {
                PlayerControlAction(
                    if (repeatMode ==
                        RepeatMode.ONE
                    ) {
                        MetrolistIcons.Rounded.RepeatOne
                    } else {
                        MetrolistIcons.Rounded.Repeat
                    },
                    repeatContentDescription(repeatMode),
                    it,
                    repeatMode != RepeatMode.OFF,
                )
            },
            onSleepTimerClick?.let {
                PlayerControlAction(
                    MetrolistIcons.Outlined.Bedtime,
                    sleepTimerContentDescription ?: stringResource(Res.string.sleep_timer),
                    it,
                    isSleepTimerActive,
                    text = sleepTimerDisplay,
                )
            },
        )
    val rightActions =
        listOfNotNull(
            onDeviceConnectClick?.let {
                PlayerControlAction(
                    MetrolistIcons.Outlined.Devices,
                    stringResource(Res.string.device_connect_title),
                    it,
                    isDeviceConnectActive,
                )
            },
            onCastClick
                ?.takeIf {
                    Settings.shared.isPlayerCastButtonVisible
                }?.let { PlayerControlAction(MetrolistIcons.Outlined.Cast, stringResource(Res.string.cast), it, isCasting) },
            onVideoClick?.takeIf { Settings.shared.showPlayerVideoButton }?.let {
                PlayerControlAction(
                    MetrolistIcons.Filled.Movie,
                    stringResource(Res.string.video_viewer),
                    it,
                    isVideoActive,
                    enabled = isVideoEnabled,
                )
            },
            onSubtitleClick?.let {
                PlayerControlAction(MetrolistIcons.Default.ClosedCaption, stringResource(Res.string.subtitles), it, isSubtitleActive)
            },
            onMiniplayerClick?.let {
                PlayerControlAction(
                    MetrolistIcons.Filled.PictureInPicture,
                    stringResource(if (showMiniplayer) Res.string.close_miniplayer else Res.string.open_miniplayer),
                    it,
                    showMiniplayer,
                )
            },
            onFullscreenClick?.let {
                PlayerControlAction(
                    if (isFullscreen) MetrolistIcons.Outlined.FullscreenExit else MetrolistIcons.Outlined.Fullscreen,
                    stringResource(if (isFullscreen) Res.string.exit_fullscreen else Res.string.fullscreen),
                    it,
                    isFullscreen,
                )
            },
        )
    val volumeLabel = stringResource(Res.string.volume)
    var previousVolume by remember { mutableStateOf(0.5f) }
    val volumeAction =
        PlayerControlAction(
            when {
                volume > 0.66f -> MetrolistIcons.AutoMirrored.Filled.VolumeUp
                volume > 0f -> MetrolistIcons.AutoMirrored.Filled.VolumeDown
                else -> MetrolistIcons.AutoMirrored.Filled.VolumeOff
            },
            volumeLabel,
            {
                if (volume > 0f) {
                    previousVolume = volume
                    onVolumeChange(0f)
                } else {
                    onVolumeChange(previousVolume)
                }
            },
            false,
        )
    val minimumTouchTarget = LocalMinimumInteractiveComponentSize.current.takeOrElse { 0.dp }

    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        val groups =
            if (sectioned) {
                listOf(leftActions, listOf(volumeAction) + rightActions)
            } else {
                listOf(leftActions + volumeAction + rightActions)
            }
        groups.forEachIndexed { groupIndex, actions ->
            if (groupIndex > 0) Spacer(Modifier.weight(1f))
            var measuredWidth by remember(groupIndex, sectioned) { mutableIntStateOf(0) }
            var overflowWidth by remember(groupIndex, sectioned) { mutableIntStateOf(0) }
            val density = LocalDensity.current
            val spacingPx = with(density) { ButtonGroupDefaults.ConnectedSpaceBetween.toPx() }
            val itemWidthPx = with(density) { playerGroupButtonWidth(height).coerceAtLeast(minimumTouchTarget).toPx() }
            val overflowWidthPx =
                if (overflowWidth > 0) {
                    overflowWidth.toFloat()
                } else {
                    with(density) { 40.dp.coerceAtLeast(minimumTouchTarget).toPx() }
                }
            val lastVisibleIndex =
                remember(measuredWidth, actions.size, itemWidthPx, spacingPx, overflowWidthPx) {
                    playerControlLastVisibleIndex(measuredWidth.toFloat(), actions.size, itemWidthPx, spacingPx, overflowWidthPx)
                }
            ButtonGroup(
                overflowIndicator = { menuState ->
                    ButtonGroupDefaults.OverflowIndicator(
                        menuState = menuState,
                        // Square, so it is a circle like the other icon-only buttons.
                        modifier = Modifier.size(height).onSizeChanged { size -> overflowWidth = size.width },
                        colors =
                            IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor =
                                    if (menuState.isShowing) {
                                        MaterialTheme.colorScheme.secondary
                                    } else {
                                        playerInactiveControlContainerColor()
                                    },
                                contentColor =
                                    if (menuState.isShowing) {
                                        MaterialTheme.colorScheme.onSecondary
                                    } else {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    },
                            ),
                    )
                },
                expandedRatio = 1f,
                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                verticalAlignment = Alignment.CenterVertically,
                modifier =
                    Modifier
                        .measureAtLookaheadSize()
                        .height(height)
                        .onSizeChanged { measuredWidth = it.width }
                        .then(if (sectioned) Modifier else Modifier.weight(1f, fill = false))
                        .playerControlBlend(),
            ) {
                actions.forEachIndexed { index, action ->
                    customItem(
                        buttonGroupContent = {
                            val interactionSource = remember { MutableInteractionSource() }
                            val startsSegment = index == 0
                            val endsSegment = index == lastVisibleIndex
                            val focusRequester = remember { FocusRequester() }
                            var focused by remember { mutableStateOf(false) }
                            // Capture focus before the position change replaces the toggle's focus target.
                            val restoreFocus = remember(endsSegment) { focused && action.enabled }
                            if (restoreFocus) {
                                LaunchedEffect(endsSegment) { focusRequester.requestFocus() }
                            }
                            val button: @Composable (Modifier) -> Unit = { volumeModifier ->
                                PlayerGroupToggleButton(
                                    checked = action.checked == true,
                                    interactionSource = interactionSource,
                                    onCheckedChange = { action.onClick() },
                                    enabled = action.enabled,
                                    leading = startsSegment,
                                    trailing = endsSegment,
                                    height = height,
                                    contentPadding = PaddingValues(horizontal = if (action.text != null) 8.dp else 0.dp),
                                    modifier =
                                        Modifier
                                            .focusRequester(focusRequester)
                                            .onFocusChanged { focused = it.isFocused }
                                            .navigationPopupSource()
                                            .then(
                                                if (action.text !=
                                                    null
                                                ) {
                                                    Modifier.widthIn(min = playerGroupButtonWidth(height))
                                                } else {
                                                    Modifier.width(playerGroupButtonWidth(height))
                                                },
                                            ).then(volumeModifier),
                                ) {
                                    if (action.text !=
                                        null
                                    ) {
                                        Text(
                                            action.text,
                                            maxLines = 1,
                                            modifier =
                                                Modifier.semantics {
                                                    contentDescription =
                                                        action.contentDescription
                                                },
                                        )
                                    } else {
                                        Icon(action.icon, action.contentDescription, Modifier.size(iconSize))
                                    }
                                }
                            }
                            if (action === volumeAction) {
                                DesktopVolumePopupAnchor(volume = volume, onVolumeChange = onVolumeChange, anchor = button)
                            } else {
                                button(Modifier)
                            }
                        },
                        menuContent = { menu ->
                            val overflowIndex = (index - lastVisibleIndex - 1).coerceAtLeast(0)
                            val overflowCount = (actions.size - lastVisibleIndex - 1).coerceAtLeast(1)
                            val shape = MenuDefaults.itemShape(overflowIndex, overflowCount).shape
                            DropdownMenuItem(
                                shape = shape,
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 2.dp)
                                        .background(MenuDefaults.groupStandardContainerColor, shape),
                                text = { Text(action.contentDescription) },
                                leadingIcon = { Icon(action.icon, null) },
                                trailingContent = {
                                    when {
                                        action.trailingText != null -> Text(action.trailingText)
                                        action.checked == true -> Icon(MetrolistIcons.Default.Check, null)
                                    }
                                },
                                onClick = {
                                    action.onClick()
                                    menu.dismiss()
                                },
                                enabled = action.enabled,
                            )
                        },
                    )
                }
            }
        }
    }
}
