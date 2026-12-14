/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationEndReason
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.ScrollFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.close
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
import com.metrolist.shared.generated.resources.sleep_timer_mode_at
import com.metrolist.shared.generated.resources.sleep_timer_mode_in
import com.metrolist.shared.generated.resources.sleep_timer_pick_duration
import com.metrolist.shared.generated.resources.sleep_timer_remaining
import com.metrolist.shared.generated.resources.sleep_timer_separator
import com.metrolist.shared.generated.resources.sleep_timer_set_default
import com.metrolist.shared.generated.resources.sleep_timer_stop_playback
import com.metrolist.shared.generated.resources.sleep_timer_stops_at
import com.metrolist.shared.generated.resources.sleep_timer_stops_end_of_playlist
import com.metrolist.shared.generated.resources.sleep_timer_stops_end_of_song
import com.metrolist.shared.generated.resources.sleep_timer_stops_in
import com.metrolist.shared.generated.resources.sleep_timer_stops_tomorrow_in
import com.metrolist.shared.generated.resources.start
import com.metrolist.shared.playback.SleepTimerDefaults
import com.metrolist.shared.playback.SleepTimerState
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.playback.retainPlaybackKeyFocus
import com.metrolist.shared.ui.tv.tvFocusHighlight
import com.metrolist.shared.utils.formatDuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private enum class SleepTimerQuickStop { EndOfSong, EndOfPlaylist }

/** Which edge of a paired option touches its partner; that edge gets the smaller corners. */
private enum class PairedEdge { End, Start, Bottom, Top }

private const val MINUTES_PER_DAY = 24 * 60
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
    val defaults = remember { Settings.shared.sleepTimerDefaults }
    val now by rememberCurrentInstant()
    var atTimeOfDay by rememberSaveable { mutableStateOf(defaults.stopAtTimeOfDay) }
    // The wheels show the active mode; the other mode keeps its last value here.
    var durationMinutes by rememberSaveable { mutableIntStateOf(defaults.durationMinutes) }
    var timeOfDayMinutes by rememberSaveable {
        mutableIntStateOf(defaults.timeOfDayMinutes ?: ((now.localTime().minuteOfDay() + defaults.durationMinutes) % MINUTES_PER_DAY))
    }
    val initialMinutes = if (atTimeOfDay) timeOfDayMinutes else durationMinutes
    val hours = rememberWheelPickerState(24, initialMinutes / 60)
    val minutes = rememberWheelPickerState(60, initialMinutes % 60)
    val wheelMinutes = hours.selectedOption * 60 + minutes.selectedOption
    val selectedDuration = if (atTimeOfDay) durationMinutes else wheelMinutes
    val selectedTimeOfDay = if (atTimeOfDay) wheelMinutes else timeOfDayMinutes
    var quickStopIndex by rememberSaveable { mutableIntStateOf(-1) }
    val quickStop = SleepTimerQuickStop.entries.getOrNull(quickStopIndex).takeIf { allowEndOfSong }
    var finishCurrentSong by rememberSaveable { mutableStateOf(defaults.finishCurrentSong) }
    var fadeOut by rememberSaveable { mutableStateOf(defaults.fadeOut) }
    val fadeOutSelected = fadeOut && state.isFadeOutAvailable
    val canStart = quickStop != null || atTimeOfDay || wheelMinutes > 0

    LaunchedEffect(hours, minutes) {
        // Turning a wheel means the user wants a timer again, not the selected chip.
        snapshotFlow { hours.selectedOption * 60 + minutes.selectedOption }.drop(1).collect { quickStopIndex = -1 }
    }

    fun selectMode(timeOfDay: Boolean) {
        if (timeOfDay == atTimeOfDay) return
        if (atTimeOfDay) timeOfDayMinutes = wheelMinutes else durationMinutes = wheelMinutes
        atTimeOfDay = timeOfDay
        val target = if (timeOfDay) timeOfDayMinutes else durationMinutes
        hours.requestOption(target / 60)
        minutes.requestOption(target % 60)
    }

    SleepTimerDialogWindow(onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = AlertDialogDefaults.shape,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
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
                    textAlign = TextAlign.Center,
                )
                Column(
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (displayedState.isActive) {
                        ActiveTimerSummary(displayedState, state.isFadeOutAvailable)
                    } else {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(stringResource(Res.string.sleep_timer_stop_playback), style = MaterialTheme.typography.titleLarge)
                            Row(
                                modifier = Modifier.selectableGroup(),
                                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                            ) {
                                SleepTimerModeButton(
                                    text = stringResource(Res.string.sleep_timer_mode_in),
                                    checked = !atTimeOfDay,
                                    shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                                    onClick = { selectMode(false) },
                                )
                                SleepTimerModeButton(
                                    text = stringResource(Res.string.sleep_timer_mode_at),
                                    checked = atTimeOfDay,
                                    shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                                    onClick = { selectMode(true) },
                                )
                            }
                        }
                        val wheelAlpha by animateFloatAsState(
                            if (quickStop == null) 1f else 0.38f,
                            MaterialTheme.motionScheme.fastEffectsSpec(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = wheelAlpha },
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            DurationField(hours, stringResource(Res.string.sleep_timer_hour), Modifier.weight(1f))
                            Box(
                                Modifier.padding(vertical = 10.dp).height(ScrollFieldDefaults.ScrollFieldHeight),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(stringResource(Res.string.sleep_timer_separator), style = MaterialTheme.typography.displayMedium)
                            }
                            DurationField(minutes, stringResource(Res.string.sleep_timer_minute), Modifier.weight(1f))
                        }
                        Text(
                            sleepTimerSummary(quickStop, atTimeOfDay, wheelMinutes, now),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        if (allowEndOfSong) {
                            Row(
                                modifier = Modifier.fillMaxWidth().selectableGroup(),
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                SleepTimerChip(
                                    icon = MetrolistIcons.Outlined.MusicNote,
                                    text = stringResource(Res.string.sleep_timer_end_of_song),
                                    selected = quickStop == SleepTimerQuickStop.EndOfSong,
                                    edge = PairedEdge.End,
                                    onClick = { quickStopIndex = quickStop.toggled(SleepTimerQuickStop.EndOfSong) },
                                    modifier = Modifier.weight(1f),
                                )
                                SleepTimerChip(
                                    icon = MetrolistIcons.AutoMirrored.Outlined.QueueMusic,
                                    text = stringResource(Res.string.sleep_timer_end_of_playlist),
                                    selected = quickStop == SleepTimerQuickStop.EndOfPlaylist,
                                    edge = PairedEdge.Start,
                                    onClick = { quickStopIndex = quickStop.toggled(SleepTimerQuickStop.EndOfPlaylist) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            SleepTimerOption(
                                icon = MetrolistIcons.Outlined.MusicNote,
                                title = stringResource(Res.string.sleep_timer_finish_song),
                                description = stringResource(Res.string.sleep_timer_finish_song_description),
                                checked = finishCurrentSong && allowEndOfSong,
                                enabled = allowEndOfSong && quickStop == null,
                                edge = PairedEdge.Bottom,
                                onCheckedChange = { finishCurrentSong = it },
                            )
                            SleepTimerOption(
                                icon = MetrolistIcons.AutoMirrored.Outlined.VolumeDown,
                                title = stringResource(Res.string.sleep_timer_fade),
                                description = stringResource(Res.string.sleep_timer_fade_description),
                                checked = fadeOutSelected,
                                enabled = state.isFadeOutAvailable,
                                edge = PairedEdge.Top,
                                onCheckedChange = { fadeOut = it },
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!displayedState.isActive) {
                        val selection =
                            SleepTimerDefaults(
                                durationMinutes = selectedDuration.takeIf { it > 0 } ?: defaults.durationMinutes,
                                finishCurrentSong = finishCurrentSong,
                                fadeOut = fadeOut,
                                stopAtTimeOfDay = atTimeOfDay,
                                timeOfDayMinutes = selectedTimeOfDay,
                            ).takeIf { atTimeOfDay || selectedDuration > 0 }
                        var saved by remember(selection) { mutableStateOf(false) }
                        val saveLabel = stringResource(if (saved) Res.string.saved else Res.string.sleep_timer_set_default)
                        OutlinedIconButton(
                            onClick = {
                                if (selection != null) {
                                    Settings.shared.sleepTimerDefaults = selection
                                    saved = true
                                }
                            },
                            enabled = selection != null && !saved,
                            shapes = IconButtonDefaults.shapes(),
                            modifier =
                                Modifier.tvFocusHighlight(CircleShape).semantics {
                                    contentDescription = saveLabel
                                    liveRegion = LiveRegionMode.Polite
                                },
                        ) {
                            Icon(
                                if (saved) MetrolistIcons.Filled.Bookmark else MetrolistIcons.Outlined.Bookmark,
                                contentDescription = null,
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f).tvFocusHighlight(CircleShape),
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Text(stringResource(if (displayedState.isActive) Res.string.close else Res.string.cancel), maxLines = 1)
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
                                        val durationMs =
                                            if (atTimeOfDay) {
                                                millisUntilTimeOfDay(Clock.System.now(), wheelMinutes)
                                            } else {
                                                wheelMinutes * MILLIS_PER_MINUTE
                                            }
                                        if (durationMs > 0L) {
                                            onStart(durationMs, fadeOutSelected, finishCurrentSong && allowEndOfSong)
                                        }
                                    }
                                }
                            }
                            onDismiss()
                        },
                        enabled = displayedState.isActive || canStart,
                        modifier = Modifier.weight(1f).tvFocusHighlight(CircleShape),
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Text(
                            stringResource(if (displayedState.isActive) Res.string.sleep_timer_cancel else Res.string.start),
                            maxLines = 1,
                        )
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
private fun sleepTimerSummary(
    quickStop: SleepTimerQuickStop?,
    atTimeOfDay: Boolean,
    wheelMinutes: Int,
    now: Instant,
): String =
    when {
        quickStop == SleepTimerQuickStop.EndOfSong -> {
            stringResource(Res.string.sleep_timer_stops_end_of_song)
        }

        quickStop == SleepTimerQuickStop.EndOfPlaylist -> {
            stringResource(Res.string.sleep_timer_stops_end_of_playlist)
        }

        atTimeOfDay -> {
            val minutesLeft = ((millisUntilTimeOfDay(now, wheelMinutes) + MILLIS_PER_MINUTE - 1) / MILLIS_PER_MINUTE)
            val left = totalDurationText(minutesLeft * 60L)
            // A time earlier in the day than now can only mean tomorrow.
            if (wheelMinutes.toLocalTime() <= now.localTime()) {
                stringResource(Res.string.sleep_timer_stops_tomorrow_in, left)
            } else {
                stringResource(Res.string.sleep_timer_stops_in, left)
            }
        }

        wheelMinutes == 0 -> {
            stringResource(Res.string.sleep_timer_pick_duration)
        }

        else -> {
            val separator = stringResource(Res.string.sleep_timer_separator)
            val end = (now + wheelMinutes.minutes).localTime().minuteOfDay()
            val clock = (end / 60).toString().padStart(2, '0') + separator + (end % 60).toString().padStart(2, '0')
            stringResource(Res.string.sleep_timer_stops_at, clock)
        }
    }

private fun Instant.localTime(): LocalTime = toLocalDateTime(TimeZone.currentSystemDefault()).time

private fun LocalTime.minuteOfDay(): Int = hour * 60 + minute

private fun Int.toLocalTime(): LocalTime = LocalTime(this / 60, this % 60)

/** Goes through the time zone so a daylight-saving change between now and the target is counted. */
private fun millisUntilTimeOfDay(
    now: Instant,
    targetMinuteOfDay: Int,
): Long {
    val zone = TimeZone.currentSystemDefault()
    val local = now.toLocalDateTime(zone)
    val target = targetMinuteOfDay.toLocalTime()
    if (target > local.time) {
        val today = LocalDateTime(local.date, target)
        val earlier = today.toInstant(zone)
        if (earlier > now) return (earlier - now).inWholeMilliseconds
        // During a repeated hour after clocks fall back, the time may still come again under the current offset.
        val later = today.toInstant(zone.offsetAt(now))
        if (later > now && later.toLocalDateTime(zone) == today) return (later - now).inWholeMilliseconds
    }
    return (LocalDateTime(local.date.plus(1, DateTimeUnit.DAY), target).toInstant(zone) - now).inWholeMilliseconds
}

@Composable
private fun rememberCurrentInstant(): State<Instant> =
    produceState(Clock.System.now()) {
        while (true) {
            delay(MILLIS_PER_MINUTE - value.localTime().toMillisecondOfDay() % MILLIS_PER_MINUTE)
            value = Clock.System.now()
        }
    }

@Composable
private fun SleepTimerModeButton(
    text: String,
    checked: Boolean,
    shapes: ToggleButtonShapes,
    onClick: () -> Unit,
) {
    ToggleButton(
        checked = checked,
        onCheckedChange = { onClick() },
        shapes = shapes,
        modifier = Modifier.tvFocusHighlight(shapes.shape).semantics { role = Role.RadioButton },
    ) {
        Text(text, maxLines = 1)
    }
}

/** Option and chip corners: 4dp off, 12dp on, halved on the edge that touches the paired option. */
@Composable
private fun pairedOptionShape(
    selected: Boolean,
    edge: PairedEdge,
): Shape {
    val spec = MaterialTheme.motionScheme.defaultSpatialSpec<Dp>()
    val outer by animateDpAsState(if (selected) 12.dp else 4.dp, spec, label = "pairedOuter")
    val inner by animateDpAsState(if (selected) 6.dp else 2.dp, spec, label = "pairedInner")
    return when (edge) {
        PairedEdge.End -> RoundedCornerShape(topStart = outer, bottomStart = outer, topEnd = inner, bottomEnd = inner)
        PairedEdge.Start -> RoundedCornerShape(topStart = inner, bottomStart = inner, topEnd = outer, bottomEnd = outer)
        PairedEdge.Bottom -> RoundedCornerShape(topStart = outer, topEnd = outer, bottomStart = inner, bottomEnd = inner)
        PairedEdge.Top -> RoundedCornerShape(topStart = inner, topEnd = inner, bottomStart = outer, bottomEnd = outer)
    }
}

@Composable
private fun SleepTimerChip(
    icon: ImageVector,
    text: String,
    selected: Boolean,
    edge: PairedEdge,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val shape = pairedOptionShape(selected, edge)
    val containerColor by animateColorAsState(
        if (selected) colors.secondaryContainer else colors.secondaryContainer.copy(alpha = 0f),
        MaterialTheme.motionScheme.fastEffectsSpec(),
    )
    Surface(
        selected = selected,
        onClick = onClick,
        modifier = modifier.heightIn(min = 40.dp).tvFocusHighlight(shape),
        shape = shape,
        color = containerColor,
        contentColor = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
        border = if (selected) null else BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (selected) MetrolistIcons.Filled.Check else icon,
                contentDescription = null,
                modifier = Modifier.size(FilterChipDefaults.IconSize),
            )
            Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun SleepTimerOption(
    icon: ImageVector,
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean,
    edge: PairedEdge,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = pairedOptionShape(checked, edge)
    val effects = MaterialTheme.motionScheme.fastEffectsSpec<Color>()
    val containerColor by animateColorAsState(if (checked) colors.primary else colors.surfaceContainerHigh, effects)
    val contentColor by animateColorAsState(if (checked) colors.onPrimary else colors.onSurface, effects)
    Surface(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        modifier =
            Modifier
                .fillMaxWidth()
                .tvFocusHighlight(shape)
                .graphicsLayer { alpha = if (enabled) 1f else 0.38f },
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(description, style = MaterialTheme.typography.bodySmall, color = contentColor.copy(alpha = 0.75f))
            }
            Box(
                modifier =
                    Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(if (checked) contentColor else Color.Transparent)
                        .then(if (checked) Modifier else Modifier.border(2.dp, contentColor.copy(alpha = 0.5f), CircleShape)),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Icon(
                        MetrolistIcons.Filled.Check,
                        contentDescription = null,
                        tint = containerColor,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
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

@Stable
private class WheelPickerState(
    val itemCount: Int,
    initialOption: Int,
    private val scope: CoroutineScope,
) {
    val animatable = Animatable(wrapOption(initialOption).toFloat())
    private var pendingTarget by mutableStateOf<Int?>(null)
    private var generation = 0
    private var settlingFromOpposingGen = -1
    private var settlingFromOpposingDir = 0
    var requestVersion = 0
        private set
    val selectedOption: Int by derivedStateOf { wrapOption(pendingTarget ?: animatable.value.roundToInt()) }

    fun wrapOption(index: Int): Int = ((index % itemCount) + itemCount) % itemCount

    fun stop() {
        generation++
        pendingTarget = null
        scope.launch(start = CoroutineStart.UNDISPATCHED) { animatable.stop() }
    }

    fun dragBy(deltaItems: Float) {
        generation++
        pendingTarget = null
        scope.launch(start = CoroutineStart.UNDISPATCHED) { animatable.snapTo(animatable.value + deltaItems) }
    }

    fun isOpposing(delta: Float): Boolean {
        if (delta == 0f) return false
        val velocity = animatable.velocity
        val remaining = (pendingTarget?.toFloat() ?: animatable.targetValue) - animatable.value
        return (abs(velocity) > 0.1f && (velocity > 0f) != (delta > 0f)) ||
            (abs(remaining) > 0.05f && (remaining > 0f) != (delta > 0f))
    }

    fun stopOpposing(delta: Float) {
        val dir = if (delta > 0f) 1 else -1
        if (!isOpposing(delta) || (generation == settlingFromOpposingGen && dir == settlingFromOpposingDir)) return
        val gen = ++generation
        settlingFromOpposingGen = gen
        settlingFromOpposingDir = dir
        val target = animatable.value.roundToInt()
        pendingTarget = target
        scope.launch { settleTo(gen, target, stiffness = 420f, dampingRatio = 0.88f, initialVelocity = 0f) }
    }

    private suspend fun settleTo(
        gen: Int,
        index: Int,
        stiffness: Float,
        dampingRatio: Float,
        initialVelocity: Float = animatable.velocity,
    ) {
        if (generation != gen) return
        pendingTarget = index
        val result =
            animatable.animateTo(
                targetValue = index.toFloat(),
                animationSpec = spring(dampingRatio = dampingRatio, stiffness = stiffness),
                initialVelocity = initialVelocity,
            )
        if (generation == gen && result.endReason == AnimationEndReason.Finished) {
            animatable.snapTo(wrapOption(index).toFloat())
            pendingTarget = null
        }
    }

    fun animateTo(
        index: Int,
        stiffness: Float = 380f,
        dampingRatio: Float = 0.88f,
        initialVelocity: Float = animatable.velocity,
    ) {
        val gen = ++generation
        pendingTarget = index
        scope.launch { settleTo(gen, index, stiffness, dampingRatio, initialVelocity) }
    }

    fun stepBy(
        steps: Int,
        stiffness: Float = 420f,
    ) {
        if (steps == 0) {
            animateTo(animatable.value.roundToInt(), stiffness = stiffness, initialVelocity = 0f)
            return
        }
        val reversing = isOpposing(steps.toFloat())
        val base = if (reversing) animatable.value.roundToInt() else (pendingTarget ?: animatable.value.roundToInt())
        animateTo(
            index = base + steps,
            stiffness = stiffness,
            initialVelocity = if (reversing) 0f else animatable.velocity,
        )
    }

    fun fling(
        velocityItemsPerSec: Float,
        decay: DecayAnimationSpec<Float>,
    ) {
        val gen = ++generation
        pendingTarget = null
        scope.launch {
            if (generation != gen) return@launch
            var remainingVelocity = velocityItemsPerSec
            if (abs(velocityItemsPerSec) > 2.5f) {
                val decayResult = animatable.animateDecay(velocityItemsPerSec, decay)
                if (generation != gen || decayResult.endReason != AnimationEndReason.Finished) return@launch
                remainingVelocity = decayResult.endState.velocity
            }
            if (generation == gen) {
                settleTo(
                    gen = gen,
                    index = (animatable.value + remainingVelocity * 0.08f).roundToInt(),
                    stiffness = 320f,
                    dampingRatio = 0.86f,
                    initialVelocity = remainingVelocity,
                )
            }
        }
    }

    fun requestOption(option: Int) {
        requestVersion++
        val current = animatable.value.roundToInt()
        var delta = wrapOption(option) - wrapOption(current)
        if (delta > itemCount / 2) delta -= itemCount
        if (delta < -itemCount / 2) delta += itemCount
        animateTo(current + delta, stiffness = 420f, initialVelocity = 0f)
    }
}

@Composable
private fun rememberWheelPickerState(
    itemCount: Int,
    initialOption: Int,
): WheelPickerState {
    val scope = rememberCoroutineScope()
    return rememberSaveable(
        itemCount,
        saver =
            Saver(
                save = { listOf(it.itemCount, it.selectedOption) },
                restore = { WheelPickerState(it[0], it[1], scope) },
            ),
    ) {
        WheelPickerState(itemCount, initialOption, scope)
    }
}

@Composable
private fun DurationField(
    state: WheelPickerState,
    label: String,
    modifier: Modifier,
) {
    val focusManager = LocalFocusManager.current
    val hapticFeedback = LocalHapticFeedback.current
    val density = LocalDensity.current
    val fieldHeight = ScrollFieldDefaults.ScrollFieldHeight
    val itemHeightDp = fieldHeight / 3f
    val itemHeightPx = with(density) { itemHeightDp.toPx() }
    val focusInteractionSource = remember { MutableInteractionSource() }
    val isFocused by focusInteractionSource.collectIsFocusedAsState()

    val baseIndex by remember(state) { derivedStateOf { state.animatable.value.roundToInt() } }
    val centeredOption by remember(state) { derivedStateOf { state.wrapOption(baseIndex) } }
    var lastHapticOption by remember { mutableIntStateOf(centeredOption) }
    LaunchedEffect(centeredOption) {
        if (centeredOption != lastHapticOption) {
            lastHapticOption = centeredOption
            hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    Column(
        modifier =
            modifier
                .pointerInput(state, itemHeightPx) {
                    val velocityTracker = VelocityTracker()
                    val decay = exponentialDecay<Float>(frictionMultiplier = 1.6f, absVelocityThreshold = 2.5f)
                    var lastDragMark: TimeMark? = null
                    var dragRequestVersion = -1
                    detectVerticalDragGestures(
                        onDragStart = {
                            dragRequestVersion = state.requestVersion
                            state.stop()
                            focusManager.clearFocus()
                            velocityTracker.resetTracking()
                            lastDragMark = null
                        },
                        onDragCancel = {
                            velocityTracker.resetTracking()
                            lastDragMark = null
                            if (dragRequestVersion == state.requestVersion) {
                                state.stepBy(0)
                            }
                        },
                        onVerticalDrag = { change, dragAmount ->
                            if (dragRequestVersion != state.requestVersion) return@detectVerticalDragGestures
                            change.consume()
                            if (lastDragMark == null) {
                                velocityTracker.addPosition(change.previousUptimeMillis, change.previousPosition)
                            }
                            velocityTracker.addPointerInputChange(change)
                            lastDragMark = TimeSource.Monotonic.markNow()
                            state.dragBy(-dragAmount / itemHeightPx)
                        },
                        onDragEnd = {
                            val isRecent = lastDragMark?.elapsedNow()?.inWholeMilliseconds?.let { it < 120L } == true
                            val velocityY = if (isRecent) velocityTracker.calculateVelocity().y else 0f
                            velocityTracker.resetTracking()
                            lastDragMark = null
                            if (dragRequestVersion == state.requestVersion) {
                                state.fling((-velocityY / itemHeightPx).coerceIn(-65f, 65f), decay)
                            }
                        },
                    )
                }.pointerInput(state) {
                    var accumulatedScroll = 0f
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.type == PointerEventType.Scroll) {
                                val scrollY = event.changes.fold(0f) { acc, change -> acc + change.scrollDelta.y }
                                if (scrollY != 0f) {
                                    event.changes.forEach { it.consume() }
                                    if (accumulatedScroll != 0f && (accumulatedScroll > 0f) != (scrollY > 0f)) {
                                        accumulatedScroll = 0f
                                    }
                                    accumulatedScroll +=
                                        if (abs(scrollY) < 1f) scrollY else scrollY.coerceIn(-1.5f, 1.5f)
                                    val steps = accumulatedScroll.toInt()
                                    if (steps != 0) {
                                        accumulatedScroll -= steps
                                        state.stepBy(steps.coerceIn(-3, 3))
                                    } else {
                                        state.stopOpposing(scrollY)
                                    }
                                }
                            }
                        }
                    }
                }.padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val currentTarget = state.selectedOption
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(fieldHeight)
                    .tvFocusHighlight(MaterialTheme.shapes.large, scale = 1f)
                    .clip(MaterialTheme.shapes.large)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .then(
                        if (isFocused) {
                            Modifier.border(2.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.large)
                        } else {
                            Modifier
                        },
                    ).retainPlaybackKeyFocus()
                    .semantics(mergeDescendants = true) {
                        contentDescription = label
                        stateDescription = currentTarget.toString().padStart(2, '0')
                        progressBarRangeInfo =
                            ProgressBarRangeInfo(
                                current = currentTarget.toFloat(),
                                range = 0f..(state.itemCount - 1).toFloat(),
                                steps = (state.itemCount - 2).coerceAtLeast(0),
                            )
                        setProgress { targetValue ->
                            val clamped = targetValue.roundToInt().coerceIn(0, state.itemCount - 1)
                            if (clamped == state.selectedOption) {
                                false
                            } else {
                                state.requestOption(clamped)
                                true
                            }
                        }
                    }.onKeyEvent { event ->
                        when (event.key) {
                            Key.DirectionUp -> {
                                if (event.type == KeyEventType.KeyDown) state.stepBy(-1)
                                true
                            }

                            Key.DirectionDown -> {
                                if (event.type == KeyEventType.KeyDown) state.stepBy(1)
                                true
                            }

                            Key.DirectionCenter, Key.Enter -> {
                                if (event.type == KeyEventType.KeyUp) focusManager.moveFocus(FocusDirection.Down)
                                true
                            }

                            else -> {
                                false
                            }
                        }
                    }.focusable(interactionSource = focusInteractionSource)
                    .pointerInput(state, itemHeightPx) {
                        detectTapGestures { tapOffset ->
                            val tappedIndex =
                                (state.animatable.value + (tapOffset.y - size.height / 2f) / (itemHeightPx * 0.92f))
                                    .roundToInt()
                            if (tappedIndex != state.animatable.value.roundToInt() || state.animatable.isRunning) {
                                state.animateTo(tappedIndex, stiffness = 420f, initialVelocity = 0f)
                            }
                        }
                    },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .height(itemHeightDp)
                        .clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.secondaryContainer),
            )

            for (relativeSlot in -2..2) {
                val optionValue = state.wrapOption(baseIndex + relativeSlot)
                val isCenter = relativeSlot == 0
                Text(
                    text = optionValue.toString().padStart(2, '0'),
                    style =
                        MaterialTheme.typography.displayMedium.copy(
                            fontWeight = if (isCenter) FontWeight.SemiBold else FontWeight.Normal,
                            textAlign = TextAlign.Center,
                        ),
                    color =
                        if (isCenter) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    maxLines = 1,
                    modifier =
                        Modifier
                            .clearAndSetSemantics {}
                            .graphicsLayer {
                                var offset = state.animatable.value - baseIndex
                                if (abs(offset) > state.itemCount / 2f) {
                                    offset -= (offset / state.itemCount).roundToInt() * state.itemCount
                                }
                                val distance = relativeSlot - offset
                                val absDist = abs(distance)
                                val scale = (1f - absDist * 0.14f).coerceIn(0.76f, 1f)
                                translationY = distance * itemHeightPx * 0.92f
                                scaleX = scale
                                scaleY = scale
                                rotationX = ((distance / 1.6f).coerceIn(-1f, 1f) * -34f).coerceIn(-48f, 48f)
                                cameraDistance = 12f * density.density
                                alpha = (1f - absDist * 0.42f).coerceIn(0.18f, 1f)
                            },
                )
            }
        }
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

fun formatSleepTimerRemaining(remainingMs: Long?): String = remainingMs?.let { formatDuration(it, hideLeadingZeroUnits = true) } ?: "--:--"
