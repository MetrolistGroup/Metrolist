package com.metrolist.shared.ui.utils

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollDispatcher
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sign
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Distance in pixels of one wheel notch for [event], or null to leave the event to Foundation. */
fun interface WheelStep {
    fun Density.notchPixels(event: PointerEvent): Float?
}

/** Provided only on platforms that animate wheel input with [smoothWheelScroll]. */
val LocalSmoothWheelStep = staticCompositionLocalOf<WheelStep?> { null }

/**
 * Whether a [smoothWheelScroll] container claimed this wheel event. The platform scroll config
 * reports no distance for claimed events so Foundation's wheel handling does not scroll as well,
 * while child controls that handle the wheel themselves can still consume it first.
 */
fun isSmoothWheelClaimed(event: PointerEvent): Boolean = WheelOwner.claim != null && WheelOwner.event == event.wheelKey()

// Ported from Chromium's wheel scroll animation (cc/animation/scroll_offset_animation_curve.cc).
private const val EASE_X1 = 0.42f
private const val EASE_X2 = 0.58f
private const val FRAMES_PER_SECOND = 60f
private const val MIN_DURATION_FRAMES = 6f
private const val MAX_DURATION_FRAMES = 12f
private const val SHORT_DISTANCE_DP = 120f
private const val LONG_DISTANCE_DP = 480f
private const val VELOCITY_DURATION_FACTOR = 2.5f
private const val MAX_INITIAL_SLOPE = 1000f
private const val SLOPE_SAMPLE_STEP = 0.001f
private const val UNCONSUMED_STOP_PX = 0.5f
private const val SAME_POSITION_PX = 0.01f

// Kinetic glide after a quick flick of the wheel: notches closer than STREAK_GAP_MS continue the flick, and after
// MIN_STREAK_NOTCHES of them the scroll keeps moving at the flick's speed and decays like a touchpad fling.
private const val STREAK_GAP_MS = 120L
private const val MIN_STREAK_NOTCHES = 3
private const val MIN_STREAK_SECONDS = 0.05f
private const val GLIDE_GAIN = 0.6f
private const val GLIDE_DECAY_SECONDS = 0.3f
private const val MAX_GLIDE_DP_PER_SECOND = 6000f
private const val MIN_GLIDE_DP_PER_SECOND = 40f

/**
 * Animates mouse-wheel input on [state] with Chromium's eased, retargeting curve instead of
 * Foundation's linear wheel animation. Place it before the container's scroll modifier, or on
 * the Lazy layout's modifier.
 */
@Composable
fun Modifier.smoothWheelScroll(
    state: ScrollableState,
    orientation: Orientation,
): Modifier {
    val step = LocalSmoothWheelStep.current ?: return this
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val rtl = layoutDirection == LayoutDirection.Rtl
    val dispatcher = remember { NestedScrollDispatcher() }
    val connection = remember { object : NestedScrollConnection {} }
    val animator =
        remember(state, scope, density, orientation, layoutDirection) {
            WheelScrollAnimator(state, scope, density.density, dispatcher, orientation, layoutDirection)
        }
    return nestedScroll(connection, dispatcher)
        .pointerInput(animator, step, rtl) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type != PointerEventType.Scroll) continue
                    // Drop a claim left by a container detached before its Main pass.
                    if (WheelOwner.event != event.wheelKey()) WheelOwner.claim = null
                    if (event.changes.any { it.isConsumed }) continue
                    val notchPixels = with(step) { notchPixels(event) } ?: continue
                    val amount = wheelNotches(event, orientation, rtl) * notchPixels
                    val canScroll = (amount > 0f && state.canScrollForward) || (amount < 0f && state.canScrollBackward)
                    if (amount != 0f && canScroll) {
                        // Initial runs outermost first, so the last claimant is the innermost container that can scroll.
                        WheelOwner.event = event.wheelKey()
                        WheelOwner.claim = WheelClaim(animator, amount)
                    }
                }
            }
        }.pointerInput(animator) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val claim = WheelOwner.claim
                    if (event.type != PointerEventType.Scroll || claim?.animator !== animator || WheelOwner.event != event.wheelKey()) {
                        continue
                    }
                    WheelOwner.claim = null
                    // Main runs innermost first: a child control that handled the wheel keeps it.
                    if (event.changes.any { it.isConsumed }) continue
                    animator.scrollBy(claim.amount)
                    event.changes.forEach { it.consume() }
                }
            }
        }
}

private fun wheelNotches(
    event: PointerEvent,
    orientation: Orientation,
    rtl: Boolean,
): Float {
    val delta = event.changes.fold(Offset.Zero) { sum, change -> sum + change.scrollDelta }
    val shift = event.keyboardModifiers.isShiftPressed
    return when (orientation) {
        Orientation.Vertical -> {
            if (shift) 0f else delta.y
        }

        Orientation.Horizontal -> {
            val horizontal =
                if (delta.x != 0f) {
                    delta.x
                } else if (shift) {
                    delta.y
                } else {
                    0f
                }
            if (rtl) -horizontal else horizontal
        }
    }
}

// Identifies one wheel event across passes; each node receives its own PointerEvent wrapper.
private fun PointerEvent.wheelKey(): Pair<Long, PointerId>? = changes.firstOrNull()?.let { it.uptimeMillis to it.id }

private class WheelClaim(
    val animator: WheelScrollAnimator,
    val amount: Float,
)

// Pointer input runs on the UI thread, one event at a time.
private object WheelOwner {
    var event: Pair<Long, PointerId>? = null
    var claim: WheelClaim? = null
}

private class WheelScrollAnimator(
    private val state: ScrollableState,
    private val scope: CoroutineScope,
    private val density: Float,
    private val dispatcher: NestedScrollDispatcher,
    private val orientation: Orientation,
    layoutDirection: LayoutDirection,
) {
    // Nested scroll uses physical motion, while scrollBy uses positive deltas for forward movement.
    private val nestedScrollSign =
        if (ScrollableDefaults.reverseDirection(layoutDirection, orientation, reverseScrolling = false)) -1f else 1f

    // Owned by the frame loop, so a notch arriving after the last frame starts a new animation.
    private var running = false
    private var generation = 0
    private var frameNanos = 0L
    private var segmentStartNanos = 0L
    private var segmentSeconds = 0f
    private var initial = 0f
    private var target = 0f
    private var applied = 0f
    private var easing = CubicBezierEasing(EASE_X1, 0f, EASE_X2, 1f)

    // Kinetic glide state; target stays equal to applied while gliding.
    private var gliding = false
    private var glideVelocity = 0f
    private var lastFrameNanos = 0L
    private val clock = TimeSource.Monotonic
    private var lastNotch: TimeMark? = null
    private var streakStart: TimeMark? = null
    private var streakNotches = 0
    private var streakDistance = 0f
    private var flickQualified = false

    fun scrollBy(delta: Float) {
        trackStreak(delta)
        if (running) {
            if (gliding && sign(delta) != sign(glideVelocity)) {
                // An opposite notch stops the glide where it is, then scrolls back from rest.
                gliding = false
                glideVelocity = 0f
                initial = applied
                target = applied
                segmentSeconds = 0f
            }
            retarget(target + delta)
            return
        }
        // A drag can cancel a glide mid-flight and skip its resets, so a fresh animation starts from a clean state.
        resetGlide()
        running = true
        initial = 0f
        applied = 0f
        target = delta
        easing = CubicBezierEasing(EASE_X1, 0f, EASE_X2, 1f)
        segmentSeconds = segmentDuration(delta)
        segmentStartNanos = -1L
        val launched = ++generation
        scope.launch {
            try {
                run()
            } finally {
                // A newer animation may have replaced this one; leave its flag alone.
                if (generation == launched) {
                    resetGlide()
                    running = false
                }
            }
        }
    }

    private suspend fun run() {
        state.scroll(MutatePriority.UserInput) {
            while (running) {
                withFrameNanos { now ->
                    val elapsedSeconds = if (lastFrameNanos == 0L) 0f else (now - lastFrameNanos) / 1_000_000_000f
                    lastFrameNanos = now
                    frameNanos = now
                    if (gliding) {
                        // Exact displacement of an exponentially decaying velocity over the elapsed frame interval,
                        // so a stalled frame cannot apply the old speed for its whole length.
                        val decay = exp(-elapsedSeconds / GLIDE_DECAY_SECONDS)
                        val wanted = glideVelocity * GLIDE_DECAY_SECONDS * (1f - decay)
                        glideVelocity *= decay
                        val stuck = applyScroll(wanted)
                        target = applied
                        initial = applied
                        if (stuck || abs(glideVelocity) < MIN_GLIDE_DP_PER_SECOND * density) {
                            gliding = false
                            running = false
                        }
                        return@withFrameNanos
                    }
                    if (segmentStartNanos < 0L) segmentStartNanos = now
                    val progress = progressAt(now)
                    val stuck = applyScroll(valueAt(progress) - applied)
                    if (stuck) {
                        running = false
                    } else if (progress >= 1f && !startGlide()) {
                        running = false
                    }
                }
            }
            lastFrameNanos = 0L
            gliding = false
        }
    }

    /** Scrolls by [wanted] through nested scrolling; returns true when the content could not move as far as asked. */
    private fun ScrollScope.applyScroll(wanted: Float): Boolean {
        val preConsumed = dispatcher.dispatchPreScroll(wanted.toOffset(), NestedScrollSource.UserInput).toAxis()
        val consumed = scrollBy(wanted - preConsumed)
        val left = wanted - preConsumed - consumed
        val postConsumed =
            dispatcher.dispatchPostScroll(consumed.toOffset(), left.toOffset(), NestedScrollSource.UserInput).toAxis()
        applied += preConsumed + consumed + postConsumed
        return abs(left - postConsumed) > UNCONSUMED_STOP_PX
    }

    private fun trackStreak(delta: Float) {
        val now = clock.markNow()
        val continues =
            lastNotch?.let { it.elapsedNow().inWholeMilliseconds < STREAK_GAP_MS } == true &&
                sign(delta) == sign(streakDistance)
        if (continues) {
            streakNotches++
            streakDistance += delta
            if (streakNotches >= MIN_STREAK_NOTCHES) flickQualified = true
        } else {
            streakNotches = 1
            streakDistance = delta
            streakStart = now
            flickQualified = false
        }
        lastNotch = now
    }

    private fun resetGlide() {
        gliding = false
        glideVelocity = 0f
        lastFrameNanos = 0L
    }

    /** Continues a quick flick as a decaying glide once its eased segment ends; returns whether it started. */
    private fun startGlide(): Boolean {
        // Eligibility was decided when the flick's notches arrived, because the final eased segment can outlast the gap.
        if (!flickQualified) return false
        flickQualified = false
        val seconds = (streakStart?.elapsedNow()?.inWholeMicroseconds ?: 0L) / 1_000_000f
        val speed = streakDistance / seconds.coerceAtLeast(MIN_STREAK_SECONDS) * GLIDE_GAIN
        val limit = MAX_GLIDE_DP_PER_SECOND * density
        glideVelocity = speed.coerceIn(-limit, limit)
        streakNotches = 0
        gliding = abs(glideVelocity) >= MIN_GLIDE_DP_PER_SECOND * density
        return gliding
    }

    private fun Float.toOffset(): Offset {
        val delta = this * nestedScrollSign
        return if (orientation == Orientation.Vertical) Offset(0f, delta) else Offset(delta, 0f)
    }

    private fun Offset.toAxis(): Float = (if (orientation == Orientation.Vertical) y else x) * nestedScrollSign

    private fun valueAt(progress: Float): Float = initial + (target - initial) * easing.transform(progress)

    private fun progressAt(nanos: Long): Float {
        if (segmentSeconds <= 0f) return 1f
        return ((nanos - segmentStartNanos) / 1_000_000_000f / segmentSeconds).coerceIn(0f, 1f)
    }

    // Keeps the current velocity across notches, as Chromium's UpdateTarget does.
    private fun retarget(newTarget: Float) {
        val started = segmentStartNanos >= 0L
        val fromGlide = gliding
        val progress = if (started && !fromGlide) progressAt(frameNanos) else 0f
        val current = if (fromGlide) applied else valueAt(progress)
        val sample = progress.coerceAtMost(1f - SLOPE_SAMPLE_STEP)
        val slope = (easing.transform(sample + SLOPE_SAMPLE_STEP) - easing.transform(sample)) / SLOPE_SAMPLE_STEP
        val velocity =
            when {
                // A notch during a glide takes over from the glide's speed.
                fromGlide -> glideVelocity

                segmentSeconds > 0f -> slope * (target - initial) / segmentSeconds

                else -> 0f
            }
        gliding = false
        val remaining = newTarget - current
        initial = current
        target = newTarget
        if (started) segmentStartNanos = frameNanos
        if (abs(remaining) < SAME_POSITION_PX) {
            // The new target is where the scroll already is: settle there instead of replaying the old segment.
            segmentSeconds = 0f
            return
        }
        var seconds = segmentDuration(remaining)
        val sameDirection = velocity != 0f && sign(velocity) == sign(remaining)
        if (sameDirection) {
            seconds = minOf(seconds, remaining / velocity * VELOCITY_DURATION_FACTOR)
        }
        // A reversing notch starts from rest; a negative slope would keep moving the old way first.
        val initialSlope = if (sameDirection) (velocity * seconds / remaining).coerceAtMost(MAX_INITIAL_SLOPE) else 0f
        easing = CubicBezierEasing(EASE_X1, EASE_X1 * initialSlope, EASE_X2, 1f)
        segmentSeconds = seconds
    }

    // 200 ms for short distances, falling linearly to 100 ms at 480 dp and beyond.
    private fun segmentDuration(deltaPx: Float): Float {
        val distanceDp = abs(deltaPx) / density
        val frames =
            MAX_DURATION_FRAMES +
                (distanceDp - SHORT_DISTANCE_DP) * (MIN_DURATION_FRAMES - MAX_DURATION_FRAMES) / (LONG_DISTANCE_DP - SHORT_DISTANCE_DP)
        return frames.coerceIn(MIN_DURATION_FRAMES, MAX_DURATION_FRAMES) / FRAMES_PER_SECOND
    }
}
