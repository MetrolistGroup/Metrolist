package com.metrolist.shared.ui.mixing

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.mixing_bars
import com.metrolist.shared.generated.resources.mixing_move_back_bar
import com.metrolist.shared.generated.resources.mixing_move_back_beat
import com.metrolist.shared.generated.resources.mixing_move_forward_bar
import com.metrolist.shared.generated.resources.mixing_move_forward_beat
import com.metrolist.shared.generated.resources.mixing_preview
import com.metrolist.shared.generated.resources.mixing_stop_preview
import com.metrolist.shared.generated.resources.mixing_time_position
import com.metrolist.shared.playback.BEATS_PER_BAR
import com.metrolist.shared.playback.MIXING_WAVEFORM_PER_SECOND
import com.metrolist.shared.playback.automix.MIXING_PEAKS_PER_SECOND
import com.metrolist.shared.playback.automix.MixPreviewPlayhead
import com.metrolist.shared.playback.automix.MixPreviewStatus
import com.metrolist.shared.playback.automix.MixPreviewWaveforms
import com.metrolist.shared.playback.mix.Curve
import com.metrolist.shared.playback.mix.CurvePoint
import com.metrolist.shared.playback.mix.toCurve
import com.metrolist.shared.playback.nearestIndex
import com.metrolist.shared.ui.components.focusOutline
import com.metrolist.shared.ui.haptics.HapticEvent
import com.metrolist.shared.ui.haptics.MetrolistHaptics
import com.metrolist.shared.ui.haptics.rememberMetrolistHaptics
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.menu.ExpressiveSelectionMenu
import com.metrolist.shared.ui.playback.retainPlaybackKeyFocus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/** The preview as the stage shows and drives it. */
internal class StageAudio(
    val status: State<MixPreviewStatus>,
    val playhead: State<MixPreviewPlayhead?>,
    val waveforms: State<MixPreviewWaveforms>,
    val matched: State<Boolean>,
    val toggle: () -> Unit,
    val playSong: (incoming: Boolean, fromSeconds: Double) -> Unit,
    val stop: () -> Unit,
)

private val LANE_HEIGHT = 84.dp
private val MIDDLE_HEIGHT = 40.dp
private val INCOMING_TOP = LANE_HEIGHT + MIDDLE_HEIGHT
private val STAGE_HEIGHT = INCOMING_TOP + LANE_HEIGHT
private val WAVE_COLUMN = 3.5.dp
private val WAVE_STROKE = 2.dp
private val HANDLE_WIDTH = 4.dp
private val HANDLE_HEIGHT = 28.dp
private val HANDLE_REACH = 24.dp
private val BOX_RADIUS = 8.dp
private val POINT_RADIUS = 6.dp
private val CURVE_INSET = 10.dp

// Each side of the blend shows this share of its length.
private const val MARGIN_SHARE = 0.18
private const val MIN_ZOOM = 0.5f
private const val MAX_ZOOM = 4f

// One notch of Ctrl + scroll.
private const val SCROLL_ZOOM = 1.1f
private val MIN_FLING = 200.dp
private const val UNHEARD_ALPHA = 0.2f
private const val GAIN_STEPS = 256

/** The stage's time axis, in seconds from the blend's start: the blend's middle is in the middle. */
private class Axis(
    val width: Float,
    val overlap: Double,
    span: Double,
) {
    val perSecond = (width / span).toFloat()

    fun x(seconds: Double) = width / 2 + ((seconds - overlap / 2) * perSecond).toFloat()

    fun seconds(x: Float) = overlap / 2 + (x - width / 2) / perSecond
}

/** A song's loudness as the stage draws it: [perSecond] values a second, [shape] giving each byte's height. */
private class Peaks(
    val values: ByteArray,
    val perSecond: Int,
    val shape: FloatArray,
)

private val LINEAR_SHAPE = FloatArray(256) { it / 255f }

// The stored envelope holds peaks, so it gets the curve the decoded one already has.
private val STORED_SHAPE = FloatArray(256) { (it / 255f).pow(1.5f) }

private fun peaksOf(
    decoded: ByteArray?,
    analysis: SongAnalysisEntity?,
): Peaks? =
    decoded?.let { Peaks(it, MIXING_PEAKS_PER_SECOND, LINEAR_SHAPE) }
        ?: analysis?.waveform?.let { Peaks(it, MIXING_WAVEFORM_PER_SECOND, STORED_SHAPE) }

/** One lane's loudness per column, reused between frames. */
private class LaneShapes {
    private var levels = FloatArray(0)
    private var cached: Peaks? = null
    private var cachedPerSecond = 0f
    private var cachedFirst = 0L

    /** How loud each column from [first] on is, between its average and its peak so single hits stay visible, at [perSecond] columns a second; -1 outside the song. */
    fun levels(
        peaks: Peaks,
        perSecond: Float,
        first: Long,
        count: Int,
    ): FloatArray {
        if (levels.size == count && cached === peaks && cachedPerSecond == perSecond && cachedFirst == first) return levels
        if (levels.size != count) levels = FloatArray(count)
        cached = peaks
        cachedPerSecond = perSecond
        cachedFirst = first
        val perColumn = peaks.perSecond / perSecond.toDouble()
        for (i in 0 until count) {
            val column = first + i
            val from = floor(column * perColumn).toInt()
            if (column < 0 || from >= peaks.values.size) {
                levels[i] = -1f
                continue
            }
            var loudest = 0f
            var sum = 0f
            val to = max(from + 1, floor((column + 1) * perColumn).toInt()).coerceAtMost(peaks.values.size)
            for (index in from until to) {
                val level = peaks.shape[peaks.values[index].toInt() and 0xFF]
                loudest = max(loudest, level)
                sum += level
            }
            levels[i] = (loudest + sum / (to - from)) / 2
        }
        return levels
    }
}

private class Lane(
    val incoming: Boolean,
) {
    val shapes = LaneShapes()
    val curve = Path()
    val focus = FocusRequester()
}

/**
 * Both songs on one time axis around the blend: the outgoing song above, the incoming one below, each standing on its
 * lane's floor at the height its volume gives it, so a volume curve runs along the tops. What isn't heard is faint. A drag
 * slides a song under the blend box, a handle changes the blend's length, a pinch zooms and a long press plays one song alone.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TransitionStage(
    state: TransitionEditorState,
    audio: StageAudio?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val density = LocalDensity.current
    val haptics = rememberMetrolistHaptics()
    val scope = rememberCoroutineScope()
    var zoom by remember(state) { mutableFloatStateOf(1f) }
    // The axis holds still while a handle is dragged, so the box can be seen growing under the finger.
    var heldSpan by remember(state) { mutableStateOf<Double?>(null) }
    var dragged by remember(state) { mutableStateOf<Boolean?>(null) }
    var pinching by remember(state) { mutableStateOf(false) }

    val span = heldSpan ?: (state.overlapSeconds * (1 + 2 * MARGIN_SHARE) / zoom)
    val shownSpan by animateFloatAsState(span.toFloat(), if (pinching) snap() else motion.fastSpatialSpec())
    val shownOverlap by animateFloatAsState(state.overlapSeconds.toFloat(), motion.fastSpatialSpec())
    val follow = if (state.isInteracting) snap<Float>() else motion.fastSpatialSpec()
    val outgoingStart by animateFloatAsState(state.outgoingStart.toFloat(), follow)
    val incomingStart by animateFloatAsState(state.incomingStart.toFloat(), follow)

    val lanes = remember { listOf(Lane(incoming = false), Lane(incoming = true)) }
    val waveforms = audio?.waveforms?.value
    val outgoingPeaks = remember(waveforms?.outgoing, state.outgoing) { peaksOf(waveforms?.outgoing, state.outgoing) }
    val incomingPeaks = remember(waveforms?.incoming, state.incoming) { peaksOf(waveforms?.incoming, state.incoming) }
    val spec = state.toSpec()
    val automation = remember(spec) { spec.automation() }
    // Without a blend the songs change over gaplessly, at full volume.
    val outgoingGain = remember(automation, state.isNone) { gainTable(automation.volumeOut, state.isNone) }
    val incomingGain = remember(automation, state.isNone) { gainTable(automation.volumeIn, state.isNone) }
    val curveStroke = remember(density) { with(density) { Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round) } }
    val pointStroke = remember(density) { with(density) { Stroke(2.dp.toPx()) } }
    val editing = state.editing?.takeUnless { state.isNone }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(modifier.fillMaxWidth().height(STAGE_HEIGHT)) {
            val width = constraints.maxWidth.toFloat()
            val axis = Axis(width, shownOverlap.toDouble(), shownSpan.toDouble())
            val gestures =
                rememberUpdatedState(
                    StageGestures(
                        state = state,
                        audio = audio,
                        // Gestures act on where things are going, not on where the animation is.
                        axis = Axis(width, state.overlapSeconds, span),
                        editing = editing != null,
                        lanes = lanes,
                        haptics = haptics,
                        scope = scope,
                        zoomBy = { factor -> zoom = (zoom * factor).coerceIn(MIN_ZOOM, MAX_ZOOM) },
                        resetZoom = { zoom = 1f },
                        holdSpan = { heldSpan = it },
                        onDragged = { dragged = it },
                        onPinching = { pinching = it },
                    ),
                )
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(state) { stageGestures { gestures.value } }
                    .pointerInput(state) { scrollZoom { gestures.value.zoomBy(it) } },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    drawBlendBox(axis, colors.surfaceContainerHighest)
                    drawSong(
                        lanes[0].shapes,
                        outgoingPeaks,
                        axis,
                        outgoingStart.toDouble(),
                        curvePlot(axis, incoming = false),
                        colors.primary,
                        outgoingGain,
                        before = outgoingGain.first(),
                        after = 0f,
                    )
                    drawSong(
                        lanes[1].shapes,
                        incomingPeaks,
                        axis,
                        incomingStart.toDouble(),
                        curvePlot(axis, incoming = true),
                        colors.tertiary,
                        incomingGain,
                        // The incoming song is silent until the blend starts.
                        before = if (state.isNone) 1f else 0f,
                        after = incomingGain.last(),
                    )
                    drawBeatTicks(state, axis, colors.onSurfaceVariant)
                    if (editing != null) {
                        for (lane in lanes) {
                            val curve =
                                when (editing) {
                                    CustomIngredient.VOLUME -> if (lane.incoming) automation.volumeIn else automation.volumeOut
                                    CustomIngredient.EQ -> if (lane.incoming) automation.eqLowIn else automation.eqLowOut
                                    CustomIngredient.FILTER -> if (lane.incoming) automation.cutoffIn else automation.cutoffOut
                                }
                            val plot = curvePlot(axis, lane.incoming)
                            drawCurve(lane.curve, curve, plot, colors.onSurface, curveStroke)
                            drawPoints(state.points(lane.incoming), plot, colors.onSurface, colors.surfaceContainerHighest, pointStroke)
                        }
                    }
                    drawHandles(axis, colors.onSurface)
                }
                if (audio != null) {
                    Canvas(Modifier.fillMaxSize()) {
                        // Read here, so a moving playhead redraws only this layer.
                        val heard = audio.playhead.value ?: return@Canvas
                        val seconds =
                            heard.outgoingSeconds?.minus(state.outgoingStart)
                                ?: heard.incomingSeconds?.minus(state.incomingStart)
                                ?: return@Canvas
                        val x = axis.x(seconds)
                        val line = 2.dp.toPx()
                        if (x in 0f..size.width) {
                            drawRoundRect(
                                colors.onSurface,
                                Offset(x - line / 2, 0f),
                                Size(line, size.height),
                                CornerRadius(line / 2),
                            )
                        }
                    }
                }
                for (lane in lanes) {
                    LaneFocus(state, lane, Modifier.offset(y = if (lane.incoming) INCOMING_TOP else 0.dp))
                }
                dragged?.let { incoming ->
                    TimePill(state, incoming, Modifier.align(Alignment.TopCenter).offset(y = if (incoming) INCOMING_TOP + 4.dp else 4.dp))
                }
            }
        }
    }
}

/** What a touch on the stage reads and changes, as of the last composition. */
private class StageGestures(
    val state: TransitionEditorState,
    val audio: StageAudio?,
    val axis: Axis,
    val editing: Boolean,
    val lanes: List<Lane>,
    val haptics: MetrolistHaptics,
    val scope: CoroutineScope,
    val zoomBy: (Float) -> Unit,
    val resetZoom: () -> Unit,
    val holdSpan: (Double?) -> Unit,
    val onDragged: (incoming: Boolean?) -> Unit,
    val onPinching: (Boolean) -> Unit,
)

private fun TransitionEditorState.startOf(incoming: Boolean) = if (incoming) incomingStart else outgoingStart

private fun TransitionEditorState.moveStart(
    incoming: Boolean,
    deltaSeconds: Double,
    snap: Boolean,
    toBar: Boolean = false,
) = if (incoming) moveIncoming(deltaSeconds, snap, toBar) else moveOutgoing(deltaSeconds, snap, toBar)

/** The index of the bar line at or before a song's blend start. */
private fun TransitionEditorState.barAt(incoming: Boolean): Int {
    val downbeats = if (incoming) incomingDownbeats else outgoingDownbeats
    val nearest = nearestIndex(downbeats, startOf(incoming))
    return if (nearest >= 0 && downbeats[nearest] > startOf(incoming)) nearest - 1 else nearest
}

/** Slides a song by [deltaPx] of the stage, with a haptic tick for every bar line that passes. */
private fun StageGestures.slide(
    incoming: Boolean,
    deltaPx: Float,
) {
    val bar = state.barAt(incoming)
    // Dragging the song right brings an earlier moment of it under the blend box.
    state.moveStart(incoming, -deltaPx / axis.perSecond.toDouble(), snap = false)
    if (state.barAt(incoming) != bar) haptics.perform(HapticEvent.SEGMENT_TICK)
}

private suspend fun PointerInputScope.scrollZoom(zoomBy: (Float) -> Unit) =
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            if (event.type != PointerEventType.Scroll || !event.keyboardModifiers.isCtrlPressed) continue
            zoomBy(
                SCROLL_ZOOM.pow(
                    -event.changes
                        .first()
                        .scrollDelta.y,
                ),
            )
            event.changes.forEach(PointerInputChange::consume)
        }
    }

private suspend fun PointerInputScope.stageGestures(current: () -> StageGestures) {
    var fling: Job? = null
    var tappedAt = 0L
    awaitEachGesture {
        val down = awaitFirstDown()
        fling?.cancel()
        val stage = current()
        val state = stage.state
        val position = down.position
        val handleTop = LANE_HEIGHT.toPx()
        val onHandle =
            position.y in handleTop..handleTop + MIDDLE_HEIGHT.toPx() &&
                minOf(abs(position.x - stage.axis.x(0.0)), abs(position.x - stage.axis.x(state.overlapSeconds))) <=
                HANDLE_REACH.toPx()
        if (onHandle) {
            dragHandle(down, current)
            return@awaitEachGesture
        }
        val incoming =
            when {
                position.y < LANE_HEIGHT.toPx() -> false
                position.y >= INCOMING_TOP.toPx() -> true
                else -> null
            }
        val plot = incoming?.let { curvePlot(stage.axis, it) }
        val points = incoming?.takeIf { stage.editing }?.let(state::points).orEmpty()
        val point =
            points.indices
                .map { it to (plot!!.offset(points[it]) - position).getDistance() }
                .filter { it.second <= HANDLE_REACH.toPx() }
                .minByOrNull { it.second }
                ?.first
        if (incoming != null) stage.lanes[if (incoming) 1 else 0].focus.requestFocus()

        var travel = Offset.Zero
        var released = false
        // Null once the finger moved or lifted, or a second one came down; a timeout is a long press.
        val settled =
            withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.changes.count { it.pressed } > 1) break
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed) break
                    if (!change.pressed) {
                        released = !change.isOutOfBounds(size, extendedTouchPadding)
                        break
                    }
                    travel += change.positionChange()
                    if (travel.getDistance() > viewConfiguration.touchSlop) break
                }
            }
        val pinch = currentEvent.changes.count { it.pressed } > 1
        val audio = stage.audio
        when {
            pinch -> {
                pinch(current)
            }

            settled == null && incoming != null && point == null && audio != null -> {
                val second = state.startOf(incoming) + stage.axis.seconds(position.x)
                audio.playSong(incoming, second.coerceAtLeast(0.0))
                stage.haptics.perform(HapticEvent.LONG_PRESS)
                try {
                    do {
                        val event = awaitPointerEvent()
                        event.changes.forEach(PointerInputChange::consume)
                    } while (event.changes.any { it.pressed })
                } finally {
                    audio.stop()
                }
            }

            released -> {
                val x = position.x
                when {
                    point != null -> {
                        state.removePoint(incoming!!, point)
                    }

                    points.isNotEmpty() && x in plot!!.x(0.0)..plot.x(1.0) &&
                        abs(plot.y(points.toCurve().at(plot.u(x))) - position.y) <= HANDLE_REACH.toPx() -> {
                        // Only a tap on the curve itself adds a point there.
                        state.addPoint(incoming, plot.u(x), plot.value(position.y))
                    }

                    down.uptimeMillis - tappedAt < viewConfiguration.doubleTapTimeoutMillis -> {
                        stage.resetZoom()
                    }

                    else -> {
                        tappedAt = down.uptimeMillis
                    }
                }
            }

            // A point held past the long press before it moves is still being dragged.
            incoming != null && (travel != Offset.Zero || (point != null && settled == null)) -> {
                // A mostly vertical drag belongs to the editor's scroll.
                if (point == null && abs(travel.y) > abs(travel.x)) return@awaitEachGesture
                val velocity = VelocityTracker()
                state.isInteracting = true
                var dragging = true
                try {
                    if (point == null) {
                        stage.onDragged(incoming)
                        current().slide(incoming, travel.x)
                    }
                    // A point owns the movement that crossed touch slop, before the parent scroll sees it.
                    var event = if (point != null && settled != null) currentEvent else awaitPointerEvent()
                    while (true) {
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed || !change.pressed) break
                        velocity.addPosition(change.uptimeMillis, change.position)
                        val delta = change.positionChange()
                        change.consume()
                        if (point != null) {
                            val live = curvePlot(current().axis, incoming)
                            state.movePoint(incoming, point, live.u(change.position.x), live.value(change.position.y))
                        } else {
                            current().slide(incoming, delta.x)
                        }
                        event = awaitPointerEvent()
                    }
                    dragging = false
                } finally {
                    // Cancelled mid-drag, the stage is gone or rebuilt; nothing is left to settle.
                    if (dragging || point != null) {
                        state.isInteracting = false
                        stage.onDragged(null)
                    }
                }
                if (point == null) {
                    val speed = velocity.calculateVelocity().x
                    fling = stage.scope.launch { flingSong(current, incoming, speed.takeIf { abs(it) > MIN_FLING.toPx() } ?: 0f) }
                }
            }
        }
    }
}

/** A flicked song keeps going and slows down, then settles on a beat; a new touch stops it where it is. */
private suspend fun flingSong(
    current: () -> StageGestures,
    incoming: Boolean,
    velocity: Float,
) {
    val state = current().state
    try {
        var last = 0f
        if (velocity != 0f) {
            AnimationState(0f, velocity).animateDecay(exponentialDecay()) {
                val before = state.startOf(incoming)
                val delta = value - last
                last = value
                current().slide(incoming, delta)
                // At the start's limit there is nowhere left to go.
                if (delta != 0f && state.startOf(incoming) == before) cancelAnimation()
            }
        }
    } finally {
        state.moveStart(incoming, 0.0, snap = true, toBar = true)
        state.isInteracting = false
        current().onDragged(null)
    }
}

/** Either handle changes the blend's length to the offered bar count nearest to where it is dragged. */
private suspend fun AwaitPointerEventScope.dragHandle(
    down: PointerInputChange,
    current: () -> StageGestures,
) {
    val state = current().state
    val held = current().axis.width / current().axis.perSecond.toDouble()
    down.consume()
    current().holdSpan(held)
    state.isInteracting = true
    try {
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) break
            change.consume()
            val axis = current().axis
            val wanted = abs(change.position.x - axis.width / 2) * 2 / axis.perSecond
            val barSeconds = state.overlapSeconds / state.bars
            val bars = state.barOptions.minByOrNull { abs(it * barSeconds - wanted) } ?: state.bars
            if (bars != state.bars) {
                state.selectBars(bars)
                current().haptics.perform(HapticEvent.SEGMENT_TICK)
            }
        }
    } finally {
        state.isInteracting = false
        current().holdSpan(null)
    }
}

private suspend fun AwaitPointerEventScope.pinch(current: () -> StageGestures) {
    current().onPinching(true)
    try {
        do {
            val event = awaitPointerEvent()
            val zoom = event.calculateZoom()
            if (zoom != 1f) current().zoomBy(zoom)
            event.changes.forEach(PointerInputChange::consume)
        } while (event.changes.any { it.pressed })
    } finally {
        current().onPinching(false)
    }
}

/**
 * A song's lane for the keyboard and screen readers: arrows step a beat (a second without beat matching; a bar for the
 * incoming song, whose start keeps the bars together), Shift or Page Up/Down four times that (ten seconds), Alt 10 ms,
 * Home/End the start's limits.
 */
@Composable
private fun LaneFocus(
    state: TransitionEditorState,
    lane: Lane,
    modifier: Modifier = Modifier,
) {
    val incoming = lane.incoming
    val analysis = if (incoming) state.incoming else state.outgoing
    val perBeat = analysis?.tempo?.bpm?.let { 60.0 / it }
    // The incoming song only starts on beats that keep the bars together.
    val barsOnly = incoming && state.beatMatched
    val keySeconds = perBeat?.let { if (barsOnly) it * BEATS_PER_BAR else it }
    val title = if (incoming) state.to.title else state.from.title
    val time = timeCode(state.startOf(incoming))
    val beat = perBeat?.takeIf { state.beatMatched } ?: 1.0
    val bar = perBeat?.let { it * BEATS_PER_BAR } ?: 10.0
    val steps =
        listOfNotNull(
            (Res.string.mixing_move_back_beat to -beat).takeUnless { barsOnly },
            (Res.string.mixing_move_forward_beat to beat).takeUnless { barsOnly },
            Res.string.mixing_move_back_bar to -bar,
            Res.string.mixing_move_forward_bar to bar,
        )
    val actions =
        steps.map { (label, seconds) ->
            CustomAccessibilityAction(stringResource(label)) {
                state.moveStart(incoming, seconds, snap = state.beatMatched)
                true
            }
        }
    Box(
        modifier
            .fillMaxWidth()
            .height(LANE_HEIGHT)
            .focusOutline(RoundedCornerShape(BOX_RADIUS))
            .focusRequester(lane.focus)
            .retainPlaybackKeyFocus()
            .onKeyEvent { event ->
                val step = keyboardStep(event, state.beatMatched, keySeconds) ?: return@onKeyEvent false
                if (event.type == KeyEventType.KeyDown) state.moveStart(incoming, step.first, step.second)
                true
            }.focusable()
            .semantics {
                contentDescription = title
                stateDescription = time
                customActions = actions
            },
    )
}

/** What a key press does to a start: seconds to move by, and whether it then snaps; null for other keys. */
private fun keyboardStep(
    event: KeyEvent,
    beatMatched: Boolean,
    beatSeconds: Double?,
): Pair<Double, Boolean>? {
    val beat = beatSeconds?.takeIf { beatMatched } ?: 1.0
    val bar = if (beatSeconds != null && beatMatched) beat * BEATS_PER_BAR else 10.0
    val direction =
        when (event.key) {
            Key.DirectionRight, Key.PageDown -> 1.0
            Key.DirectionLeft, Key.PageUp -> -1.0
            else -> 0.0
        }
    return when {
        event.key == Key.MoveHome -> -KEY_TO_LIMIT to false
        event.key == Key.MoveEnd -> KEY_TO_LIMIT to false
        direction == 0.0 -> null
        event.isAltPressed -> direction * 0.01 to false
        event.isShiftPressed || event.key == Key.PageUp || event.key == Key.PageDown -> direction * bar to beatMatched
        else -> direction * beat to beatMatched
    }
}

private const val KEY_TO_LIMIT = 1e6

/** 3:07.1 */
private fun timeCode(seconds: Double): String {
    val tenths = (seconds * 10).roundToInt().coerceAtLeast(0)
    return "${tenths / 600}:${(tenths / 10 % 60).toString().padStart(2, '0')}.${tenths % 10}"
}

/** The time a song's blend starts at, and its bar and beat where the song's bars are known. */
@Composable
private fun TimePill(
    state: TransitionEditorState,
    incoming: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val start = state.startOf(incoming)
    val beats = if (incoming) state.incomingBeats else state.outgoingBeats
    val downbeats = if (incoming) state.incomingDownbeats else state.outgoingDownbeats
    // Half a beat early still counts as on it.
    val beat = nearestIndex(beats, start)
    val bar = downbeats.indexOfLast { it <= start + 0.05 }
    val text =
        if (bar >= 0 && beat >= 0) {
            val inBar = (beat - nearestIndex(beats, downbeats[bar])).coerceIn(0, BEATS_PER_BAR - 1)
            stringResource(Res.string.mixing_time_position, timeCode(start), bar + 1, inBar + 1)
        } else {
            timeCode(start)
        }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(CHIP_CORNER),
        color = if (incoming) colors.tertiaryContainer else colors.primaryContainer,
        contentColor = if (incoming) colors.onTertiaryContainer else colors.onPrimaryContainer,
    ) {
        Text(text, style = MaterialTheme.typography.labelLargeEmphasized, modifier = Modifier.padding(12.dp, 6.dp))
    }
}

/** Under the stage: the blend's length and the preview, out of the way of what they change. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TransitionControls(
    state: TransitionEditorState,
    audio: StageAudio?,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)) {
            FilledTonalButton(
                onClick = { expanded = true },
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.fillMaxWidth().height(CONTROL_HEIGHT),
            ) {
                Text(
                    pluralStringResource(Res.plurals.mixing_bars, state.bars, state.bars),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                )
                Icon(MetrolistIcons.Outlined.KeyboardArrowDown, contentDescription = null, modifier = Modifier.padding(start = 4.dp))
            }
            ExpressiveSelectionMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                options = state.barOptions,
                selectedOption = state.bars,
                onOptionSelected = state::selectBars,
                optionLabel = { pluralStringResource(Res.plurals.mixing_bars, it, it) },
            )
        }
        if (audio != null) {
            val status = audio.status.value
            val playing = status != MixPreviewStatus.STOPPED
            Button(
                onClick = audio.toggle,
                enabled = playing || !state.isNone,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.weight(1f).height(CONTROL_HEIGHT),
            ) {
                if (status == MixPreviewStatus.LOADING) {
                    LoadingIndicator(Modifier.size(24.dp), color = MaterialTheme.colorScheme.onPrimary)
                } else {
                    Icon(if (playing) MetrolistIcons.Filled.Stop else MetrolistIcons.Filled.PlayArrow, contentDescription = null)
                }
                Text(
                    text = stringResource(if (playing) Res.string.mixing_stop_preview else Res.string.mixing_preview),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
    }
}

private val CONTROL_HEIGHT = 56.dp

private fun gainTable(
    volume: Curve,
    full: Boolean,
) = FloatArray(GAIN_STEPS + 1) { if (full) 1f else volume.at(it.toDouble() / GAIN_STEPS).toFloat().coerceIn(0f, 1f) }

private fun DrawScope.drawBlendBox(
    axis: Axis,
    color: Color,
) {
    val start = axis.x(0.0)
    drawRoundRect(color, Offset(start, 0f), Size(axis.x(axis.overlap) - start, size.height), CornerRadius(BOX_RADIUS.toPx()))
}

/**
 * The song from [songStart] at the blend's start, as columns on the lane's floor: as high as the volume leaves them,
 * [before] ahead of the blend, [gain] through it and [after] behind it, or at full height and faint where it is silent.
 */
private fun DrawScope.drawSong(
    shapes: LaneShapes,
    peaks: Peaks?,
    axis: Axis,
    songStart: Double,
    plot: CurvePlot,
    color: Color,
    gain: FloatArray,
    before: Float,
    after: Float,
) {
    val floor = plot.y(0.0)
    val reach = floor - plot.y(1.0)
    val stroke = WAVE_STROKE.toPx()
    val unheard = color.copy(alpha = UNHEARD_ALPHA)
    if (peaks == null) {
        drawLine(unheard, Offset(0f, floor), Offset(size.width, floor), strokeWidth = stroke)
        return
    }
    // Columns are fixed to the song, so its shape doesn't shimmer as it slides.
    val column = WAVE_COLUMN.toPx()
    val perSecond = axis.perSecond / column
    val left = (songStart + axis.seconds(0f)) * perSecond
    val first = floor(left).toLong()
    val levels = shapes.levels(peaks, perSecond, first, (size.width / column).toInt() + 2)
    val start = axis.x(0.0)
    val blend = axis.x(axis.overlap) - start
    for (i in levels.indices) {
        if (levels[i] < 0) continue
        val x = ((first + i - left) * column).toFloat()
        val u = (x - start) / blend
        val volume =
            when {
                u < 0f -> before
                u > 1f -> after
                else -> gain[(u * GAIN_STEPS).toInt()]
            }
        val silent = volume == 0f && u !in 0f..1f
        val height = levels[i] * reach * if (silent) 1f else volume
        drawLine(
            if (silent) unheard else color,
            Offset(x, floor),
            Offset(x, floor - height),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

/** The blend's grid between the songs: a dot on each bar, and smaller ones on the beats once there is room for them. */
private fun DrawScope.drawBeatTicks(
    state: TransitionEditorState,
    axis: Axis,
    color: Color,
) {
    val beat = axis.overlap / (state.bars * BEATS_PER_BAR)
    val scale = axis.overlap / state.overlapSeconds
    val middle = (LANE_HEIGHT + MIDDLE_HEIGHT / 2).toPx()
    val showBeats = beat * axis.perSecond >= 8.dp.toPx()
    for (index in ceil(axis.seconds(0f) / beat).toInt()..floor(axis.seconds(size.width) / beat).toInt()) {
        val bar = index.mod(BEATS_PER_BAR) == 0
        // The blend's ends have their handles.
        if ((!bar && !showBeats) || index == 0 || index == state.bars * BEATS_PER_BAR) continue
        val inside = index in 0..state.bars * BEATS_PER_BAR
        drawCircle(
            color.copy(alpha = if (inside) 0.8f else 0.3f),
            (if (bar) 2.dp else 1.dp).toPx(),
            Offset(axis.x(state.beatOffset(index) * scale), middle),
        )
    }
}

private fun DrawScope.drawHandles(
    axis: Axis,
    color: Color,
) {
    val width = HANDLE_WIDTH.toPx()
    val height = HANDLE_HEIGHT.toPx()
    val top = (LANE_HEIGHT + MIDDLE_HEIGHT / 2).toPx() - height / 2
    for (edge in 0..1) {
        val x = axis.x(if (edge == 0) 0.0 else axis.overlap)
        drawRoundRect(color, Offset(x - width / 2, top), Size(width, height), CornerRadius(width / 2))
    }
}

/** A curve's (u, value) on a lane: u across the blend box, value 1 at the lane's top and 0 at its bottom. */
private class CurvePlot(
    private val boxStart: Float,
    private val boxEnd: Float,
    private val top: Float,
    private val bottom: Float,
) {
    fun x(u: Double) = boxStart + (boxEnd - boxStart) * u.toFloat()

    fun y(value: Double) = bottom - (bottom - top) * value.toFloat().coerceIn(0f, 1f)

    fun offset(point: CurvePoint) = Offset(x(point.u), y(point.value))

    fun u(x: Float) = ((x - boxStart) / (boxEnd - boxStart)).toDouble().coerceIn(0.0, 1.0)

    fun value(y: Float) = ((bottom - y) / (bottom - top)).toDouble().coerceIn(0.0, 1.0)
}

private fun Density.curvePlot(
    axis: Axis,
    incoming: Boolean,
): CurvePlot {
    val top = if (incoming) INCOMING_TOP.toPx() else 0f
    return CurvePlot(axis.x(0.0), axis.x(axis.overlap), top + CURVE_INSET.toPx(), top + (LANE_HEIGHT - CURVE_INSET).toPx())
}

private fun DrawScope.drawCurve(
    path: Path,
    curve: Curve,
    plot: CurvePlot,
    color: Color,
    stroke: Stroke,
) {
    path.reset()
    val steps = 96
    for (step in 0..steps) {
        val u = step.toDouble() / steps
        if (step == 0) path.moveTo(plot.x(u), plot.y(curve.at(u))) else path.lineTo(plot.x(u), plot.y(curve.at(u)))
    }
    drawPath(path, color, style = stroke)
}

/** The points of the curve drawn by hand; the two ends, fixed in time, are filled. */
private fun DrawScope.drawPoints(
    points: List<CurvePoint>,
    plot: CurvePlot,
    color: Color,
    fill: Color,
    stroke: Stroke,
) {
    val radius = POINT_RADIUS.toPx()
    for (index in points.indices) {
        val center = plot.offset(points[index])
        drawCircle(if (index == 0 || index == points.lastIndex) color else fill, radius, center)
        drawCircle(color, radius, center, style = stroke)
    }
}
