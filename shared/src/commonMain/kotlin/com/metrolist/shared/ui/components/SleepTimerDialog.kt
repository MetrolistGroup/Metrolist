/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ScrollFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.close
import com.metrolist.shared.generated.resources.collapse
import com.metrolist.shared.generated.resources.expand
import com.metrolist.shared.generated.resources.ok
import com.metrolist.shared.generated.resources.reset
import com.metrolist.shared.generated.resources.sleep_timer
import com.metrolist.shared.generated.resources.sleep_timer_advanced_options
import com.metrolist.shared.generated.resources.sleep_timer_cancel
import com.metrolist.shared.generated.resources.sleep_timer_end_current_song
import com.metrolist.shared.generated.resources.sleep_timer_end_of_song
import com.metrolist.shared.generated.resources.sleep_timer_fade_out
import com.metrolist.shared.generated.resources.sleep_timer_fade_out_enabled
import com.metrolist.shared.generated.resources.sleep_timer_finish_current_song
import com.metrolist.shared.generated.resources.sleep_timer_hour
import com.metrolist.shared.generated.resources.sleep_timer_minute
import com.metrolist.shared.generated.resources.sleep_timer_remaining
import com.metrolist.shared.generated.resources.sleep_timer_separator
import com.metrolist.shared.generated.resources.sleep_timer_set_default
import com.metrolist.shared.playback.SleepTimerDefaults
import com.metrolist.shared.playback.SleepTimerState
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.playback.retainPlaybackKeyFocus
import com.metrolist.shared.ui.tv.tvFocusHighlight
import com.metrolist.shared.ui.utils.segmentedGroupShape
import com.metrolist.shared.utils.formatDuration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt
import kotlin.time.TimeMark
import kotlin.time.TimeSource

@Composable
fun SleepTimerDialog(
    state: SleepTimerState,
    onDismiss: () -> Unit,
    onStart: (durationMs: Long, fadeOut: Boolean, finishCurrentSong: Boolean) -> Unit,
    onStopAfterCurrentSong: (fadeOut: Boolean) -> Unit,
    onCancelTimer: () -> Unit,
    allowEndOfSong: Boolean = true,
) {
    val popupSession = LocalPopupSession.current
    var displayedState by remember { mutableStateOf(state) }
    if (popupSession == null || popupSession.state.targetVisible) {
        displayedState = state
    }
    val defaults = remember { Settings.shared.sleepTimerDefaults }
    val hours = rememberWheelPickerState(24, defaults.durationMinutes / 60)
    val minutes = rememberWheelPickerState(60, defaults.durationMinutes % 60)
    var finishCurrentSong by rememberSaveable { mutableStateOf(defaults.finishCurrentSong) }
    var fadeOut by rememberSaveable { mutableStateOf(defaults.fadeOut) }
    var expanded by rememberSaveable { mutableStateOf(true) }
    val durationMs = ((hours.targetOption * 60L + minutes.targetOption) * 60_000L).takeIf { it > 0L }

    SleepTimerDialogWindow(onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = AlertDialogDefaults.shape,
            color = AlertDialogDefaults.containerColor,
            tonalElevation = AlertDialogDefaults.TonalElevation,
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Icon(MetrolistIcons.Outlined.Bedtime, contentDescription = null, tint = AlertDialogDefaults.iconContentColor)
                Text(stringResource(Res.string.sleep_timer), style = MaterialTheme.typography.headlineSmall)
                Column(
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (displayedState.isActive) {
                        Text(
                            if (displayedState.stopAfterCurrentSong) {
                                stringResource(Res.string.sleep_timer_end_current_song)
                            } else {
                                stringResource(Res.string.sleep_timer_remaining, formatSleepTimerRemaining(displayedState.remainingMs))
                            },
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        if (displayedState.finishCurrentSong) Text(stringResource(Res.string.sleep_timer_finish_current_song))
                        if (displayedState.fadeOut) Text(stringResource(Res.string.sleep_timer_fade_out_enabled))
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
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
                        if (allowEndOfSong) {
                            FilledTonalButton(
                                onClick = {
                                    onStopAfterCurrentSong(fadeOut)
                                    onDismiss()
                                },
                                modifier = Modifier.tvFocusHighlight(CircleShape),
                                shapes = ButtonDefaults.shapes(),
                            ) { Text(stringResource(Res.string.sleep_timer_end_of_song)) }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Surface(
                                shape = segmentedGroupShape(true, !expanded, false),
                                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        stringResource(Res.string.sleep_timer_advanced_options),
                                        Modifier.weight(1f),
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    val rotation by animateFloatAsState(
                                        if (expanded) 180f else 0f,
                                        MaterialTheme.motionScheme.fastSpatialSpec(),
                                    )
                                    FilledTonalIconButton(
                                        onClick = { expanded = !expanded },
                                        modifier = Modifier.tvFocusHighlight(CircleShape),
                                        shapes = IconButtonDefaults.shapes(),
                                    ) {
                                        Icon(
                                            MetrolistIcons.Outlined.KeyboardArrowDown,
                                            stringResource(if (expanded) Res.string.collapse else Res.string.expand),
                                            Modifier.rotate(rotation),
                                        )
                                    }
                                }
                            }
                            AnimatedVisibility(
                                visible = expanded,
                                enter =
                                    expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()) +
                                        fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()),
                                exit =
                                    shrinkVertically(MaterialTheme.motionScheme.defaultSpatialSpec()) +
                                        fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    TimerCheckboxRow(
                                        text = stringResource(Res.string.sleep_timer_finish_current_song),
                                        checked = finishCurrentSong,
                                        enabled = allowEndOfSong,
                                        last = false,
                                        onCheckedChange = { finishCurrentSong = it },
                                    )
                                    TimerCheckboxRow(
                                        text = stringResource(Res.string.sleep_timer_fade_out),
                                        checked = fadeOut,
                                        last = true,
                                        onCheckedChange = { fadeOut = it },
                                    )
                                }
                            }
                        }
                        Surface(
                            onClick = {
                                durationMs?.let {
                                    Settings.shared.sleepTimerDefaults =
                                        SleepTimerDefaults((it / 60_000L).toInt(), finishCurrentSong, fadeOut)
                                }
                            },
                            enabled = durationMs != null,
                            modifier = Modifier.fillMaxWidth().tvFocusHighlight(MaterialTheme.shapes.extraLarge),
                            shape = MaterialTheme.shapes.extraLarge,
                            color = MaterialTheme.colorScheme.surfaceContainerLowest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ) {
                            Text(
                                stringResource(Res.string.sleep_timer_set_default),
                                Modifier.padding(16.dp),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!displayedState.isActive) {
                        OutlinedButton(
                            onClick = {
                                val saved = Settings.shared.sleepTimerDefaults
                                hours.requestOption(saved.durationMinutes / 60)
                                minutes.requestOption(saved.durationMinutes % 60)
                                finishCurrentSong = saved.finishCurrentSong
                                fadeOut = saved.fadeOut
                            },
                            modifier = Modifier.tvFocusHighlight(CircleShape),
                            shapes = ButtonDefaults.shapes(),
                        ) { Text(stringResource(Res.string.reset)) }
                    }
                    Spacer(Modifier.weight(1f))
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.tvFocusHighlight(CircleShape),
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Text(stringResource(if (displayedState.isActive) Res.string.close else Res.string.cancel))
                    }
                    Button(
                        onClick = {
                            if (displayedState.isActive) {
                                onCancelTimer()
                            } else {
                                durationMs?.let {
                                    onStart(
                                        it,
                                        fadeOut,
                                        finishCurrentSong && allowEndOfSong,
                                    )
                                }
                            }
                            onDismiss()
                        },
                        enabled = displayedState.isActive || durationMs != null,
                        modifier = Modifier.tvFocusHighlight(CircleShape),
                        shapes = ButtonDefaults.shapes(),
                    ) { Text(stringResource(if (displayedState.isActive) Res.string.sleep_timer_cancel else Res.string.ok)) }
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
            // Keep the window fixed while the options animate inside it.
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
) {
    private val clampedInitial = initialOption.coerceIn(0, itemCount - 1)

    var position by mutableFloatStateOf(clampedInitial.toFloat())
    var velocity by mutableFloatStateOf(0f)
    var targetOption by mutableIntStateOf(clampedInitial)
    var hasFixedTarget by mutableStateOf(false)
    var requestedOption by mutableIntStateOf(clampedInitial)
        private set
    var requestVersion by mutableIntStateOf(0)
        private set

    fun requestOption(option: Int) {
        val wrapped = wrapOption(option)
        requestedOption = wrapped
        targetOption = wrapped
        hasFixedTarget = true
        requestVersion++
    }

    fun wrapOption(index: Int): Int = ((index % itemCount) + itemCount) % itemCount

    companion object {
        val Saver: Saver<WheelPickerState, List<Int>> =
            Saver(
                save = { listOf(it.itemCount, it.targetOption) },
                restore = { WheelPickerState(it[0], it[1]) },
            )
    }
}

@Composable
private fun rememberWheelPickerState(
    itemCount: Int,
    initialOption: Int,
): WheelPickerState =
    rememberSaveable(itemCount, saver = WheelPickerState.Saver) {
        WheelPickerState(itemCount, initialOption)
    }

@Composable
private fun DurationField(
    state: WheelPickerState,
    label: String,
    modifier: Modifier,
) {
    val focusManager = LocalFocusManager.current
    val hapticFeedback = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val fieldHeight = ScrollFieldDefaults.ScrollFieldHeight
    val itemHeightDp = fieldHeight / 3f
    val itemHeightPx = with(density) { itemHeightDp.toPx() }
    val focusInteractionSource = remember { MutableInteractionSource() }
    val isFocused by focusInteractionSource.collectIsFocusedAsState()
    var animationJob by remember { mutableStateOf<Job?>(null) }
    var activeTarget by remember { mutableStateOf<Float?>(null) }

    val centeredOption by remember(state) {
        derivedStateOf { state.wrapOption(state.position.roundToInt()) }
    }
    var lastHapticOption by remember { mutableIntStateOf(centeredOption) }
    LaunchedEffect(centeredOption) {
        if (centeredOption != lastHapticOption) {
            lastHapticOption = centeredOption
            if (!state.hasFixedTarget) {
                state.targetOption = centeredOption
            }
            hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    fun normalizeSettledPosition(settledIndex: Int) {
        val wrapped = state.wrapOption(settledIndex)
        state.position = wrapped.toFloat()
        state.velocity = 0f
        state.targetOption = wrapped
        state.hasFixedTarget = false
        activeTarget = null
    }

    fun animateToTarget(
        destination: Int,
        stiffness: Float = 360f,
        dampingRatio: Float = 0.86f,
        preserveVelocity: Boolean = true,
    ) {
        val initialVelocity = if (preserveVelocity) state.velocity else 0f
        animationJob?.cancel()
        activeTarget = destination.toFloat()
        state.hasFixedTarget = true
        state.targetOption = state.wrapOption(destination)
        animationJob =
            coroutineScope.launch {
                try {
                    animate(
                        initialValue = state.position,
                        targetValue = destination.toFloat(),
                        initialVelocity = initialVelocity,
                        animationSpec = spring(dampingRatio = dampingRatio, stiffness = stiffness),
                    ) { value, velocity ->
                        state.position = value
                        state.velocity = velocity
                    }
                    normalizeSettledPosition(destination)
                } catch (_: CancellationException) {
                }
            }
    }

    fun animateBySteps(steps: Int) {
        if (steps == 0) {
            animateToTarget(state.position.roundToInt(), preserveVelocity = false)
            return
        }
        val isReversing =
            (state.velocity > 0.1f && steps < 0) ||
                (state.velocity < -0.1f && steps > 0)
        if (isReversing) {
            state.velocity = 0f
        }
        val base =
            if (isReversing) {
                state.position.roundToInt()
            } else {
                activeTarget?.roundToInt() ?: state.position.roundToInt()
            }
        animateToTarget(base + steps, preserveVelocity = !isReversing)
    }

    LaunchedEffect(state.requestVersion) {
        if (state.requestVersion == 0) return@LaunchedEffect
        val currentIndex = state.position.roundToInt()
        val currentWrapped = state.wrapOption(currentIndex)
        var delta = state.requestedOption - currentWrapped
        if (delta > state.itemCount / 2) delta -= state.itemCount
        if (delta < -state.itemCount / 2) delta += state.itemCount
        animateToTarget(currentIndex + delta, stiffness = 420f, dampingRatio = 0.88f, preserveVelocity = false)
    }

    Column(
        modifier =
            modifier
                .pointerInput(state, itemHeightPx) {
                    val velocityTracker = VelocityTracker()
                    val decay = exponentialDecay<Float>(frictionMultiplier = 1.45f)
                    var lastDragMark: TimeMark? = null
                    var dragStartRequestVersion = state.requestVersion
                    var dragSuperseded = false
                    detectVerticalDragGestures(
                        onDragStart = {
                            dragStartRequestVersion = state.requestVersion
                            dragSuperseded = false
                            animationJob?.cancel()
                            activeTarget = null
                            state.hasFixedTarget = false
                            state.velocity = 0f
                            focusManager.clearFocus()
                            velocityTracker.resetTracking()
                            lastDragMark = null
                        },
                        onDragCancel = {
                            velocityTracker.resetTracking()
                            lastDragMark = null
                            if (dragSuperseded || state.requestVersion != dragStartRequestVersion) {
                                return@detectVerticalDragGestures
                            }
                            animateToTarget(state.position.roundToInt())
                        },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            if (dragSuperseded || state.requestVersion != dragStartRequestVersion) {
                                dragSuperseded = true
                                return@detectVerticalDragGestures
                            }
                            if (lastDragMark == null) {
                                velocityTracker.addPosition(change.previousUptimeMillis, change.previousPosition)
                            }
                            velocityTracker.addPointerInputChange(change)
                            lastDragMark = TimeSource.Monotonic.markNow()
                            state.position += -dragAmount / itemHeightPx
                        },
                        onDragEnd = {
                            val wasSuperseded = dragSuperseded || state.requestVersion != dragStartRequestVersion
                            val isRecentDrag = lastDragMark?.elapsedNow()?.inWholeMilliseconds?.let { it < 120L } == true
                            val velocityY = if (isRecentDrag && !wasSuperseded) velocityTracker.calculateVelocity().y else 0f
                            velocityTracker.resetTracking()
                            lastDragMark = null
                            if (wasSuperseded) return@detectVerticalDragGestures
                            val velocityItemsPerSec = (-velocityY / itemHeightPx).coerceIn(-65f, 65f)
                            animationJob?.cancel()
                            activeTarget = null
                            state.hasFixedTarget = false
                            animationJob =
                                coroutineScope.launch {
                                    try {
                                        var currentVelocity = velocityItemsPerSec
                                        if (abs(currentVelocity) > 3.2f) {
                                            val animState =
                                                AnimationState(
                                                    initialValue = state.position,
                                                    initialVelocity = currentVelocity,
                                                )
                                            animState.animateDecay(decay) {
                                                state.position = value
                                                state.velocity = velocity
                                                currentVelocity = velocity
                                                if (abs(velocity) <= 3.2f) {
                                                    cancelAnimation()
                                                }
                                            }
                                        }
                                        val nearest =
                                            if (abs(currentVelocity) > 0.6f) {
                                                (state.position + currentVelocity * 0.08f).roundToInt()
                                            } else {
                                                state.position.roundToInt()
                                            }
                                        activeTarget = nearest.toFloat()
                                        state.hasFixedTarget = true
                                        state.targetOption = state.wrapOption(nearest)
                                        animate(
                                            initialValue = state.position,
                                            targetValue = nearest.toFloat(),
                                            initialVelocity = currentVelocity,
                                            animationSpec = spring(dampingRatio = 0.86f, stiffness = 320f),
                                        ) { value, velocity ->
                                            state.position = value
                                            state.velocity = velocity
                                        }
                                        normalizeSettledPosition(nearest)
                                    } catch (_: CancellationException) {
                                    }
                                }
                        },
                    )
                }.pointerInput(state) {
                    var accumulatedScroll = 0f
                    var lastScrollMark: TimeMark? = null
                    var lastDirection = 0f
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.type == PointerEventType.Scroll) {
                                val scrollY = event.changes.fold(0f) { acc, change -> acc + change.scrollDelta.y }
                                if (scrollY != 0f) {
                                    event.changes.forEach { it.consume() }
                                    val now = TimeSource.Monotonic.markNow()
                                    val elapsedMs = lastScrollMark?.elapsedNow()?.inWholeMilliseconds ?: Long.MAX_VALUE
                                    val direction = scrollY.sign
                                    val reversed = lastDirection != 0f && direction != lastDirection
                                    if (reversed) {
                                        accumulatedScroll = 0f
                                        animationJob?.cancel()
                                        activeTarget = null
                                        state.hasFixedTarget = false
                                        state.velocity = 0f
                                    }
                                    val isFractionalPrecision = abs(scrollY) < 1f
                                    val normalizedScroll =
                                        if (isFractionalPrecision) {
                                            scrollY
                                        } else {
                                            direction * (1f + (abs(scrollY) - 1f) * 0.25f).coerceAtMost(1.5f)
                                        }
                                    val speedMultiplier =
                                        if (isFractionalPrecision || reversed || elapsedMs > 65L) {
                                            1f
                                        } else {
                                            val rapidity = ((65f - elapsedMs.toFloat()) / 65f).coerceIn(0f, 1f)
                                            1f + sqrt(rapidity) * 0.85f
                                        }
                                    lastScrollMark = now
                                    lastDirection = direction

                                    accumulatedScroll += normalizedScroll * speedMultiplier
                                    val steps = accumulatedScroll.toInt().coerceIn(-2, 2)
                                    if (steps != 0) {
                                        accumulatedScroll = (accumulatedScroll - steps).coerceIn(-1f, 1f)
                                        val base = activeTarget?.roundToInt() ?: state.position.roundToInt()
                                        val destination = base + steps
                                        val wheelStiffness = if (speedMultiplier > 1.35f) 320f else 440f
                                        animateToTarget(
                                            destination = destination,
                                            stiffness = wheelStiffness,
                                            dampingRatio = 0.88f,
                                            preserveVelocity = !reversed,
                                        )
                                    } else if (reversed) {
                                        animateToTarget(
                                            destination = state.position.roundToInt(),
                                            stiffness = 440f,
                                            dampingRatio = 0.88f,
                                            preserveVelocity = false,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }.padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val currentTarget = state.targetOption
        val formattedTarget = currentTarget.toString().padStart(2, '0')
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(fieldHeight)
                    .tvFocusHighlight(MaterialTheme.shapes.large, scale = 1f)
                    .clip(MaterialTheme.shapes.large)
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .then(
                        if (isFocused) {
                            Modifier.border(2.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.large)
                        } else {
                            Modifier
                        },
                    ).clipToBounds()
                    .retainPlaybackKeyFocus()
                    .semantics(mergeDescendants = true) {
                        contentDescription = label
                        stateDescription = formattedTarget
                        progressBarRangeInfo =
                            ProgressBarRangeInfo(
                                current = currentTarget.toFloat(),
                                range = 0f..(state.itemCount - 1).toFloat(),
                                steps = (state.itemCount - 2).coerceAtLeast(0),
                            )
                        setProgress { targetValue ->
                            val clamped = targetValue.roundToInt().coerceIn(0, state.itemCount - 1)
                            if (clamped == state.targetOption) {
                                false
                            } else {
                                state.requestOption(clamped)
                                true
                            }
                        }
                    }.onKeyEvent { event ->
                        when (event.key) {
                            Key.DirectionUp -> {
                                if (event.type == KeyEventType.KeyDown) animateBySteps(-1)
                                true
                            }

                            Key.DirectionDown -> {
                                if (event.type == KeyEventType.KeyDown) animateBySteps(1)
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
                            val centerY = size.height / 2f
                            val deltaFromCenter = tapOffset.y - centerY
                            when {
                                deltaFromCenter < -itemHeightPx * 0.45f -> animateBySteps(-1)
                                deltaFromCenter > itemHeightPx * 0.45f -> animateBySteps(1)
                            }
                        }
                    },
            contentAlignment = Alignment.Center,
        ) {
            // Subtle center selection pill matching M3 Expressive styling
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .height(itemHeightDp)
                        .clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)),
            )

            val currentPos = state.position
            val baseIndex = currentPos.roundToInt()
            val fractional = currentPos - baseIndex

            for (relativeSlot in -2..2) {
                val itemIndex = baseIndex + relativeSlot
                val distanceFromCenter = relativeSlot - fractional
                val normalizedDistance = (distanceFromCenter / 1.6f).coerceIn(-1f, 1f)
                val absDist = abs(distanceFromCenter)

                val alpha = (1f - absDist * 0.42f).coerceIn(0.18f, 1f)
                val scale = (1f - absDist * 0.14f).coerceIn(0.76f, 1f)
                val rotationDegrees = (normalizedDistance * -34f).coerceIn(-48f, 48f)
                val translationYPx = distanceFromCenter * itemHeightPx * 0.92f
                val isCenter = absDist < 0.45f

                val optionValue = state.wrapOption(itemIndex)
                Text(
                    text = optionValue.toString().padStart(2, '0'),
                    style =
                        MaterialTheme.typography.displayMedium.copy(
                            fontWeight = if (isCenter) FontWeight.SemiBold else FontWeight.Normal,
                            textAlign = TextAlign.Center,
                        ),
                    color =
                        if (isCenter) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    maxLines = 1,
                    modifier =
                        Modifier
                            .clearAndSetSemantics {}
                            .graphicsLayer {
                                translationY = translationYPx
                                scaleX = scale
                                scaleY = scale
                                rotationX = rotationDegrees
                                cameraDistance = 12f * density.density
                                this.alpha = alpha
                            },
                )
            }
        }
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TimerCheckboxRow(
    text: String,
    checked: Boolean,
    last: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    Surface(
        shape = segmentedGroupShape(false, last, pressed),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = checked,
                        enabled = enabled,
                        role = Role.Checkbox,
                        interactionSource = interactionSource,
                        indication = ripple(),
                        onValueChange = onCheckedChange,
                    ).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
            Text(text, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

fun formatSleepTimerRemaining(remainingMs: Long?): String = remainingMs?.let { formatDuration(it, hideLeadingZeroUnits = true) } ?: "--:--"
