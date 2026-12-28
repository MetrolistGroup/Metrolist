/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ScrollField
import androidx.compose.material3.ScrollFieldDefaults
import androidx.compose.material3.ScrollFieldState
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.material3.rememberScrollFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.close
import com.metrolist.shared.generated.resources.reset
import com.metrolist.shared.generated.resources.saved
import com.metrolist.shared.generated.resources.sleep_timer
import com.metrolist.shared.generated.resources.sleep_timer_cancel
import com.metrolist.shared.generated.resources.sleep_timer_end_current_song
import com.metrolist.shared.generated.resources.sleep_timer_end_of_playlist
import com.metrolist.shared.generated.resources.sleep_timer_end_of_song
import com.metrolist.shared.generated.resources.sleep_timer_fade
import com.metrolist.shared.generated.resources.sleep_timer_fade_description
import com.metrolist.shared.generated.resources.sleep_timer_fade_out_enabled
import com.metrolist.shared.generated.resources.sleep_timer_finish_song
import com.metrolist.shared.generated.resources.sleep_timer_finish_song_description
import com.metrolist.shared.generated.resources.sleep_timer_hour
import com.metrolist.shared.generated.resources.sleep_timer_minute
import com.metrolist.shared.generated.resources.sleep_timer_remaining
import com.metrolist.shared.generated.resources.sleep_timer_separator
import com.metrolist.shared.generated.resources.sleep_timer_set_default
import com.metrolist.shared.generated.resources.start
import com.metrolist.shared.playback.SleepTimerDefaults
import com.metrolist.shared.playback.SleepTimerState
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.playback.retainPlaybackKeyFocus
import com.metrolist.shared.ui.theme.morphSafe
import com.metrolist.shared.ui.tv.tvFocusHighlight
import com.metrolist.shared.ui.utils.verticalScrollWithDrag
import com.metrolist.shared.utils.formatDuration
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

private enum class SleepTimerQuickStop { EndOfSong, EndOfPlaylist }

private const val MILLIS_PER_MINUTE = 60_000L

@Composable
fun SleepTimerDialog(
    state: SleepTimerState,
    onDismiss: () -> Unit,
    onStart: (durationMs: Long, fadeOut: Boolean, finishCurrentSong: Boolean) -> Unit,
    onStopAfterCurrentSong: (fadeOut: Boolean) -> Unit,
    onStopAtEndOfPlaylist: (fadeOut: Boolean) -> Unit,
    onCancelTimer: () -> Unit,
    allowEndOfSong: Boolean = true,
) {
    val popupSession = LocalPopupSession.current
    var displayedState by remember { mutableStateOf(state) }
    if (popupSession == null || popupSession.state.targetVisible) {
        displayedState = state
    }
    val defaults = Settings.shared.sleepTimerDefaults
    val scope = rememberCoroutineScope()
    val hours = rememberScrollFieldState(itemCount = 24, index = defaults.durationMinutes / 60)
    val minutes = rememberScrollFieldState(itemCount = 60, index = defaults.durationMinutes % 60)
    val wheelMinutes = hours.selectedOption * 60 + minutes.selectedOption
    var quickStopIndex by rememberSaveable { mutableIntStateOf(-1) }
    val quickStop = SleepTimerQuickStop.entries.getOrNull(quickStopIndex).takeIf { allowEndOfSong }
    var finishCurrentSong by rememberSaveable { mutableStateOf(defaults.finishCurrentSong) }
    var fadeOut by rememberSaveable { mutableStateOf(defaults.fadeOut) }
    val fadeOutSelected = fadeOut && state.isFadeOutAvailable
    val selection =
        if (!displayedState.isActive && quickStop == null && wheelMinutes > 0) {
            SleepTimerDefaults(
                durationMinutes = wheelMinutes,
                finishCurrentSong = finishCurrentSong && allowEndOfSong,
                fadeOut = fadeOutSelected,
            )
        } else {
            null
        }
    var defaultSaved by remember(selection) { mutableStateOf(false) }
    val canSetDefault = selection != null && selection != defaults
    val canStart = quickStop != null || wheelMinutes > 0
    val canReset = quickStop != null || wheelMinutes != defaults.durationMinutes

    LaunchedEffect(hours, minutes) {
        // Turning a wheel means the user wants a timer again, not the selected quick stop.
        snapshotFlow { hours.selectedOption * 60 + minutes.selectedOption }.drop(1).collect { quickStopIndex = -1 }
    }

    SleepTimerDialogWindow(onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = AlertDialogDefaults.shape,
            color = AlertDialogDefaults.containerColor,
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Icon(MetrolistIcons.Outlined.Bedtime, contentDescription = null, tint = AlertDialogDefaults.iconContentColor)
                Text(
                    stringResource(Res.string.sleep_timer),
                    style = MaterialTheme.typography.headlineSmall,
                    color = AlertDialogDefaults.titleContentColor,
                    textAlign = TextAlign.Center,
                )
                Column(
                    modifier = Modifier.weight(1f, fill = false).verticalScrollWithDrag(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (displayedState.isActive) {
                        ActiveTimerSummary(displayedState, state.isFadeOutAvailable)
                    } else {
                        val wheelAlpha by animateFloatAsState(
                            if (quickStop == null) 1f else 0.38f,
                            MaterialTheme.motionScheme.fastEffectsSpec(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = wheelAlpha },
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            DurationField(hours, stringResource(Res.string.sleep_timer_hour), Modifier.weight(1f))
                            Text(
                                stringResource(Res.string.sleep_timer_separator),
                                style = MaterialTheme.typography.displayMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            DurationField(minutes, stringResource(Res.string.sleep_timer_minute), Modifier.weight(1f))
                        }
                        if (allowEndOfSong) {
                            Row(
                                modifier = Modifier.fillMaxWidth().selectableGroup(),
                                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                            ) {
                                QuickStopButton(
                                    icon = MetrolistIcons.Outlined.MusicNote,
                                    text = stringResource(Res.string.sleep_timer_end_of_song),
                                    checked = quickStop == SleepTimerQuickStop.EndOfSong,
                                    shapes = ButtonGroupDefaults.connectedLeadingButtonShapes().morphSafe(),
                                    onClick = { quickStopIndex = quickStop.toggled(SleepTimerQuickStop.EndOfSong) },
                                    modifier = Modifier.weight(1f),
                                )
                                QuickStopButton(
                                    icon = MetrolistIcons.AutoMirrored.Outlined.QueueMusic,
                                    text = stringResource(Res.string.sleep_timer_end_of_playlist),
                                    checked = quickStop == SleepTimerQuickStop.EndOfPlaylist,
                                    shapes = ButtonGroupDefaults.connectedTrailingButtonShapes().morphSafe(),
                                    onClick = { quickStopIndex = quickStop.toggled(SleepTimerQuickStop.EndOfPlaylist) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                            SleepTimerOption(
                                index = 0,
                                count = 2,
                                title = stringResource(Res.string.sleep_timer_finish_song),
                                description = stringResource(Res.string.sleep_timer_finish_song_description),
                                checked = finishCurrentSong && allowEndOfSong,
                                enabled = allowEndOfSong && quickStop == null,
                                onCheckedChange = { finishCurrentSong = it },
                            )
                            SleepTimerOption(
                                index = 1,
                                count = 2,
                                title = stringResource(Res.string.sleep_timer_fade),
                                description = stringResource(Res.string.sleep_timer_fade_description),
                                checked = fadeOutSelected,
                                enabled = state.isFadeOutAvailable,
                                onCheckedChange = { fadeOut = it },
                            )
                        }
                    }
                }
                // Long translations wrap Cancel and Start onto their own line instead of squeezing their labels.
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!displayedState.isActive) {
                        OutlinedButton(
                            onClick = {
                                quickStopIndex = -1
                                scope.launch { hours.animateScrollToOption(defaults.durationMinutes / 60) }
                                scope.launch { minutes.animateScrollToOption(defaults.durationMinutes % 60) }
                            },
                            enabled = canReset,
                            modifier = Modifier.tvFocusHighlight(CircleShape),
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Text(stringResource(Res.string.reset), maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = {
                                selection?.let { selected ->
                                    Settings.shared.sleepTimerDefaults = selected
                                    defaultSaved = true
                                }
                            },
                            enabled = canSetDefault,
                            modifier = Modifier.tvFocusHighlight(CircleShape),
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            if (defaultSaved) {
                                Icon(
                                    MetrolistIcons.Filled.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(ButtonDefaults.IconSize),
                                )
                                Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                            }
                            Text(
                                stringResource(if (defaultSaved) Res.string.saved else Res.string.sleep_timer_set_default),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier.tvFocusHighlight(CircleShape),
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Text(
                                stringResource(if (displayedState.isActive) Res.string.close else Res.string.cancel),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        Button(
                            onClick = {
                                if (displayedState.isActive) {
                                    onCancelTimer()
                                } else {
                                    when (quickStop) {
                                        SleepTimerQuickStop.EndOfSong -> {
                                            onStopAfterCurrentSong(fadeOutSelected)
                                        }

                                        SleepTimerQuickStop.EndOfPlaylist -> {
                                            onStopAtEndOfPlaylist(fadeOutSelected)
                                        }

                                        null -> {
                                            if (wheelMinutes > 0) {
                                                onStart(
                                                    wheelMinutes * MILLIS_PER_MINUTE,
                                                    fadeOutSelected,
                                                    finishCurrentSong && allowEndOfSong,
                                                )
                                            }
                                        }
                                    }
                                }
                                onDismiss()
                            },
                            enabled = displayedState.isActive || canStart,
                            modifier = Modifier.tvFocusHighlight(CircleShape),
                            shapes = ButtonDefaults.shapes(),
                        ) {
                            Text(
                                stringResource(if (displayedState.isActive) Res.string.sleep_timer_cancel else Res.string.start),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun SleepTimerQuickStop?.toggled(option: SleepTimerQuickStop): Int = if (this == option) -1 else option.ordinal

@Composable
private fun ActiveTimerSummary(
    state: SleepTimerState,
    isFadeOutAvailable: Boolean,
) {
    Text(
        when {
            state.stopAtEndOfPlaylist && !state.stopAfterCurrentSong -> {
                stringResource(Res.string.sleep_timer_end_of_playlist)
            }

            state.stopAfterCurrentSong && !state.stopAtEndOfPlaylist -> {
                stringResource(Res.string.sleep_timer_end_current_song)
            }

            else -> {
                stringResource(Res.string.sleep_timer_remaining, formatSleepTimerRemaining(state.remainingMs))
            }
        },
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center,
    )
    if (state.finishCurrentSong) Text(stringResource(Res.string.sleep_timer_finish_song), textAlign = TextAlign.Center)
    if (state.fadeOut && isFadeOutAvailable) Text(stringResource(Res.string.sleep_timer_fade_out_enabled), textAlign = TextAlign.Center)
}

@Composable
private fun DurationField(
    state: ScrollFieldState,
    label: String,
    modifier: Modifier,
) {
    val shape = ScrollFieldDefaults.shape
    ScrollField(
        state = state,
        contentDescription = label,
        // ScrollField is a VerticalPager without its own height; the dialog's scrolling column would give it infinite height.
        modifier =
            modifier
                .height(ScrollFieldDefaults.ScrollFieldHeight)
                .tvFocusHighlight(shape, outlined = true)
                .tvWheelExit()
                .retainPlaybackKeyFocus(),
    )
}

/** Up and Down turn a focused wheel, so on TV OK, and Right on the last wheel, are the way on to the rest of the dialog. */
@Composable
private fun Modifier.tvWheelExit(): Modifier {
    if (!LocalIsTv.current) return this
    val focusManager = LocalFocusManager.current
    val inward = if (LocalLayoutDirection.current == LayoutDirection.Ltr) FocusDirection.Right else FocusDirection.Left
    val inwardKey = if (inward == FocusDirection.Right) Key.DirectionRight else Key.DirectionLeft
    return onPreviewKeyEvent { event ->
        when (event.key) {
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                // Moving on key down would let a held OK press the next button too.
                if (event.type == KeyEventType.KeyUp) focusManager.moveFocus(FocusDirection.Next)
                true
            }

            inwardKey -> {
                event.type == KeyEventType.KeyDown &&
                    (focusManager.moveFocus(inward) || focusManager.moveFocus(FocusDirection.Next))
            }

            else -> {
                false
            }
        }
    }
}

@Composable
private fun QuickStopButton(
    icon: ImageVector,
    text: String,
    checked: Boolean,
    shapes: ToggleButtonShapes,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FilledTonalToggleButton(
        checked = checked,
        onCheckedChange = { onClick() },
        shapes = shapes,
        modifier = modifier.tvFocusHighlight(shapes.shape),
    ) {
        Icon(
            if (checked) MetrolistIcons.Filled.Check else icon,
            contentDescription = null,
            modifier = Modifier.size(ButtonDefaults.IconSize),
        )
        Spacer(Modifier.size(ButtonDefaults.IconSpacing))
        Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SleepTimerOption(
    index: Int,
    count: Int,
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val shapes = ListItemDefaults.segmentedShapes(index, count)
    SegmentedListItem(
        checked = checked,
        onCheckedChange = onCheckedChange,
        shapes = shapes,
        modifier = Modifier.fillMaxWidth().tvFocusHighlight(shapes.shape),
        enabled = enabled,
        supportingContent = { Text(description) },
        trailingContent = { Checkbox(checked = checked, onCheckedChange = null, enabled = enabled) },
    ) {
        Text(title)
    }
}

@Composable
private fun SleepTimerDialogWindow(
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    if (LocalIsTv.current) {
        BasicAlertDialog(onDismissRequest = onDismiss) {
            Box(Modifier.width(360.dp)) { content() }
        }
    } else {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            val backProgress = rememberSheetBackProgress(LocalPopupSession.current?.state?.acceptsInput != false) { onDismiss() }
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .pointerInput(onDismiss) { detectTapGestures { onDismiss() } }
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.widthIn(max = 560.dp).fillMaxWidth().graphicsLayer {
                        scaleX = 1f - 0.1f * backProgress.value
                        scaleY = scaleX
                    },
                ) { content() }
            }
        }
    }
}

fun formatSleepTimerRemaining(remainingMs: Long?): String = remainingMs?.let { formatDuration(it, hideLeadingZeroUnits = true) } ?: "--:--"
