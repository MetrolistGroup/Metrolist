@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)

package com.metrolist.shared.ui.components

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.VerticalSlider
import androidx.compose.material3.rememberSliderState
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.takeOrElse
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cast
import com.metrolist.shared.generated.resources.close_miniplayer
import com.metrolist.shared.generated.resources.control_with_shortcut
import com.metrolist.shared.generated.resources.device_connect_title
import com.metrolist.shared.generated.resources.exit_fullscreen
import com.metrolist.shared.generated.resources.fullscreen
import com.metrolist.shared.generated.resources.lyrics
import com.metrolist.shared.generated.resources.open_miniplayer
import com.metrolist.shared.generated.resources.queue
import com.metrolist.shared.generated.resources.shortcut_key_device_connect
import com.metrolist.shared.generated.resources.shortcut_key_fullscreen
import com.metrolist.shared.generated.resources.shortcut_key_lyrics
import com.metrolist.shared.generated.resources.shortcut_key_queue
import com.metrolist.shared.generated.resources.shortcut_key_repeat
import com.metrolist.shared.generated.resources.shortcut_key_shuffle
import com.metrolist.shared.generated.resources.shortcut_key_subtitles
import com.metrolist.shared.generated.resources.shortcut_key_video
import com.metrolist.shared.generated.resources.shuffle
import com.metrolist.shared.generated.resources.sleep_timer
import com.metrolist.shared.generated.resources.subtitles
import com.metrolist.shared.generated.resources.video_viewer
import com.metrolist.shared.generated.resources.volume
import com.metrolist.shared.model.RepeatMode
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.navigation.navigationPopupSource
import com.metrolist.shared.ui.theme.currentAppLocaleList
import com.metrolist.shared.ui.utils.measureAtLookaheadSize
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import java.text.NumberFormat
import java.util.Locale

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
    showVideoShortcut: Boolean = true,
    showFullscreenShortcut: Boolean = true,
    onSubtitleClick: (() -> Unit)? = null,
    isSubtitleActive: Boolean = false,
    onCastClick: (() -> Unit)? = null,
    isCasting: Boolean = false,
    onDeviceConnectClick: (() -> Unit)? = null,
    isDeviceConnectActive: Boolean = false,
    touchTarget: Dp = 40.dp,
    sectioned: Boolean = false,
    onPopupOpenChange: (Boolean) -> Unit = {},
) {
    val height = if (compact) 36.dp else touchTarget
    val iconSize = if (compact) 20.dp else touchTarget * 0.6f
    val leftActions =
        listOfNotNull(
            onQueueClick?.let {
                PlayerControlAction(
                    MetrolistIcons.AutoMirrored.Filled.QueueMusic,
                    stringResource(Res.string.queue),
                    it,
                    isQueueActive,
                    shortcut = stringResource(Res.string.shortcut_key_queue),
                )
            },
            onLyricsClick?.let {
                PlayerControlAction(
                    MetrolistIcons.Default.Lyrics,
                    stringResource(Res.string.lyrics),
                    it,
                    isLyricsActive,
                    shortcut = stringResource(Res.string.shortcut_key_lyrics),
                )
            },
            onShuffleClick?.let {
                PlayerControlAction(
                    MetrolistIcons.Rounded.Shuffle,
                    stringResource(Res.string.shuffle),
                    it,
                    isShuffled,
                    shortcut = stringResource(Res.string.shortcut_key_shuffle),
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
                    shortcut = stringResource(Res.string.shortcut_key_repeat),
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
                    shortcut = stringResource(Res.string.shortcut_key_device_connect),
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
                    shortcut = if (showVideoShortcut) stringResource(Res.string.shortcut_key_video) else null,
                )
            },
            onSubtitleClick?.let {
                PlayerControlAction(
                    MetrolistIcons.Default.ClosedCaption,
                    stringResource(Res.string.subtitles),
                    it,
                    isSubtitleActive,
                    shortcut = stringResource(Res.string.shortcut_key_subtitles),
                )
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
                    shortcut = if (showFullscreenShortcut) stringResource(Res.string.shortcut_key_fullscreen) else null,
                )
            },
        )
    val volumeLabel = stringResource(Res.string.volume)
    val volumeLocale = currentAppLocaleList()[0].toLanguageTag()
    val volumeFormat = remember(volumeLocale) { NumberFormat.getPercentInstance(Locale.forLanguageTag(volumeLocale)) }
    val volumeHover = remember { MutableInteractionSource() }
    val popupHover = remember { MutableInteractionSource() }
    val sliderInteraction = remember { MutableInteractionSource() }
    val hovered by volumeHover.collectIsHoveredAsState()
    val popupHovered by popupHover.collectIsHoveredAsState()
    val dragging by sliderInteraction.collectIsDraggedAsState()
    var keyboardVolume by remember { mutableStateOf(false) }
    var showVolume by remember { mutableStateOf(false) }
    var previousVolume by remember { mutableStateOf(0.5f) }
    LaunchedEffect(hovered, popupHovered, dragging) {
        delay(if (hovered || popupHovered || dragging) 200 else 300)
        showVolume = hovered || popupHovered || dragging
    }
    var overflowOpen by remember { mutableStateOf(false) }
    val popupOpen = showVolume || keyboardVolume || overflowOpen
    LaunchedEffect(popupOpen) { onPopupOpenChange(popupOpen) }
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
    val sliderState = rememberSliderState(value = volume)
    sliderState.value = volume
    val volumeScrollModifier =
        Modifier.onPointerEvent(PointerEventType.Scroll) { event ->
            val delta =
                event.changes
                    .firstOrNull()
                    ?.scrollDelta
                    ?.y ?: 0f
            onVolumeChange((volume - delta * 0.05f).coerceIn(0f, 1f))
            event.changes.forEach { it.consume() }
        }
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
            // Rounded like the layout does, or a fractional button size counts the last button as overflowing.
            val spacingPx = with(density) { ButtonGroupDefaults.ConnectedSpaceBetween.roundToPx().toFloat() }
            val itemWidthPx = with(density) { playerGroupButtonWidth(height).coerceAtLeast(minimumTouchTarget).roundToPx().toFloat() }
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
                    DisposableEffect(menuState.isShowing) {
                        overflowOpen = menuState.isShowing
                        onDispose { overflowOpen = false }
                    }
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
                            // Volume opens its own hover popup, so it gets no tooltip.
                            val tooltipLabel =
                                when {
                                    action === volumeAction -> {
                                        null
                                    }

                                    action.shortcut != null -> {
                                        stringResource(Res.string.control_with_shortcut, action.contentDescription, action.shortcut)
                                    }

                                    else -> {
                                        action.contentDescription
                                    }
                                }
                            Box {
                                PlayerControlTooltip(
                                    label = tooltipLabel,
                                    interactionSource = interactionSource,
                                    focused = focused,
                                ) {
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
                                                ).then(
                                                    if (action ===
                                                        volumeAction
                                                    ) {
                                                        Modifier
                                                            .onPreviewKeyEvent { event ->
                                                                if (event.key in
                                                                    listOf(Key.DirectionUp, Key.DirectionDown, Key.Enter, Key.Spacebar)
                                                                ) {
                                                                    if (event.type == KeyEventType.KeyDown) keyboardVolume = true
                                                                    true
                                                                } else {
                                                                    false
                                                                }
                                                            }.hoverable(
                                                                volumeHover,
                                                            ).then(volumeScrollModifier)
                                                    } else {
                                                        Modifier
                                                    },
                                                ),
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
                                    // Fade and scale like the app's other popups instead of appearing at once.
                                    PopupVisibility(visible = showVolume || keyboardVolume) {
                                        Popup(
                                            popupPositionProvider = remember { VolumePopupPosition },
                                            onDismissRequest = {
                                                showVolume = false
                                                keyboardVolume = false
                                            },
                                            properties = PopupProperties(focusable = keyboardVolume),
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(20.dp),
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(0.75f),
                                                contentColor = MaterialTheme.colorScheme.onSurface,
                                                modifier =
                                                    Modifier
                                                        .popupMotion()
                                                        .hoverable(popupHover)
                                                        .padding(bottom = 8.dp)
                                                        .then(volumeScrollModifier),
                                            ) {
                                                Column(
                                                    modifier = Modifier.padding(12.dp),
                                                    horizontalAlignment = Alignment.CenterHorizontally,
                                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                                ) {
                                                    Text(
                                                        text = volumeFormat.format(sliderState.value.toDouble()),
                                                        style = MaterialTheme.typography.labelLarge,
                                                        maxLines = 1,
                                                    )
                                                    VerticalSlider(
                                                        state = sliderState,
                                                        onValueChange = onVolumeChange,
                                                        topToBottom = false,
                                                        interactionSource = sliderInteraction,
                                                        modifier =
                                                            Modifier.height(200.dp).semantics {
                                                                contentDescription =
                                                                    volumeLabel
                                                            },
                                                        track = {
                                                            SliderDefaults.Track(
                                                                sliderState = it,
                                                                trackCornerSize = Dp.Unspecified,
                                                                modifier = Modifier.width(32.dp),
                                                            )
                                                        },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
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

private object VolumePopupPosition : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset =
        IntOffset(
            (anchorBounds.left + (anchorBounds.width - popupContentSize.width) / 2).coerceIn(
                0,
                (windowSize.width - popupContentSize.width).coerceAtLeast(0),
            ),
            (anchorBounds.top - popupContentSize.height).coerceAtLeast(0),
        )
}

private const val TOOLTIP_HOVER_DELAY_MILLIS = 1000L

/** Material tooltip shown after a 1s hover or on keyboard focus; Escape closes it while focused. */
@Composable
private fun PlayerControlTooltip(
    label: String?,
    interactionSource: MutableInteractionSource,
    focused: Boolean,
    content: @Composable () -> Unit,
) {
    if (label == null) {
        content()
        return
    }
    val tooltipState = rememberTooltipState(isPersistent = true)
    // Track hover on the anchor so disabled controls still show their tooltip.
    val hoverInteraction = remember { MutableInteractionSource() }
    val hovered by hoverInteraction.collectIsHoveredAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    var dismissed by remember { mutableStateOf(false) }

    LaunchedEffect(pressed) {
        if (pressed) dismissed = true
    }
    LaunchedEffect(hovered, focused) {
        if (!hovered && !focused) dismissed = false
    }
    LaunchedEffect(hovered, focused, pressed, dismissed) {
        if (pressed || dismissed) {
            tooltipState.dismiss()
            return@LaunchedEffect
        }
        when {
            focused -> {
                tooltipState.show(MutatePriority.Default)
            }

            hovered -> {
                delay(TOOLTIP_HOVER_DELAY_MILLIS)
                tooltipState.show(MutatePriority.Default)
            }

            else -> {
                tooltipState.dismiss()
            }
        }
    }

    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } },
        state = tooltipState,
        onDismissRequest = {
            dismissed = true
            tooltipState.dismiss()
        },
        focusable = false,
        enableUserInput = false,
        modifier =
            Modifier
                .hoverable(hoverInteraction)
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Escape && tooltipState.isVisible) {
                        dismissed = true
                        tooltipState.dismiss()
                        true
                    } else {
                        false
                    }
                },
        content = content,
    )
}
