/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationEndReason
import androidx.compose.animation.core.DecayAnimationSpec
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.roundToInt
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
    val durationMs = ((hours.selectedOption * 60L + minutes.selectedOption) * 60_000L).takeIf { it > 0L }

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
                        if (displayedState.fadeOut &&
                            state.isFadeOutAvailable
                        ) {
                            Text(stringResource(Res.string.sleep_timer_fade_out_enabled))
                        }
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
                                    onStopAfterCurrentSong(fadeOut && state.isFadeOutAvailable)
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
                                        checked = fadeOut && state.isFadeOutAvailable,
                                        enabled = state.isFadeOutAvailable,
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
                                        fadeOut && state.isFadeOutAvailable,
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
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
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
                        .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)),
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
                            MaterialTheme.colorScheme.onSurface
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
