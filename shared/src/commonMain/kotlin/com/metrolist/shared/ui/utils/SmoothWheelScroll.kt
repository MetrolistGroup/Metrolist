package com.metrolist.shared.ui.utils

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
import androidx.compose.ui.MotionDurationScale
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.metrolist.shared.ui.theme.rememberReducedMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sign

/** Forward scroll distance in pixels of a mouse-wheel [PointerEvent], or null to leave the event to Foundation. */
fun interface WheelStep {
    fun Density.wheelPixels(
        event: PointerEvent,
        bounds: IntSize,
    ): Offset?
}

/** Provided only on platforms that animate wheel input with [smoothWheelScroll]. */
val LocalSmoothWheelStep = staticCompositionLocalOf<WheelStep?> { null }

/**
 * Whether a [smoothWheelScroll] container of size [bounds] claimed this wheel event. The platform scroll
 * config reports no distance for it so the container's own Foundation scrollable does not scroll as well.
 * A scrollable of another size is nested inside the container and still takes the event first.
 */
fun isSmoothWheelClaimed(
    event: PointerEvent,
    bounds: IntSize,
): Boolean = WheelOwner.claim?.bounds == bounds && WheelOwner.event == event.wheelKey()

// Rate of the critically damped spring that follows the wheel: a notch covers 90% of its distance in 150 ms.
private const val SPRING_RATE = 26f

// The first frame has no previous one to measure from. Counting it as one 60 Hz frame shows the notch at once.
private const val FIRST_FRAME_SECONDS = 1f / 60f
private const val SETTLED_PX = 0.5f

/**
 * Animates mouse-wheel input on [state] instead of Foundation's linear wheel animation. Place it before the
 * container's scroll modifier, or on the Lazy layout's modifier.
 */
@Composable
fun Modifier.smoothWheelScroll(
    state: ScrollableState,
    orientation: Orientation,
): Modifier {
    val step = LocalSmoothWheelStep.current ?: return this
    val scope = rememberCoroutineScope()
    val motionScale = scope.coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
    val animate = motionScale > 0f && !rememberReducedMotion()
    val layoutDirection = LocalLayoutDirection.current
    val rtl = layoutDirection == LayoutDirection.Rtl
    val dispatcher = remember { NestedScrollDispatcher() }
    val connection = remember { object : NestedScrollConnection {} }
    val animator =
        remember(state, scope, orientation, layoutDirection, animate) {
            WheelScrollAnimator(state, scope, dispatcher, orientation, layoutDirection, animate)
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
                    val pixels = with(step) { wheelPixels(event, size) } ?: continue
                    val amount = wheelAmount(pixels, event.keyboardModifiers.isShiftPressed, orientation, rtl)
                    val canScroll = (amount > 0f && state.canScrollForward) || (amount < 0f && state.canScrollBackward)
                    if (canScroll) {
                        // Initial runs outermost first, so the last claimant is the innermost container that can scroll.
                        WheelOwner.event = event.wheelKey()
                        WheelOwner.claim = WheelClaim(animator, amount, size)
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

private fun wheelAmount(
    pixels: Offset,
    shift: Boolean,
    orientation: Orientation,
    rtl: Boolean,
): Float =
    when (orientation) {
        Orientation.Vertical -> {
            if (shift) 0f else pixels.y
        }

        Orientation.Horizontal -> {
            val horizontal =
                if (pixels.x != 0f) {
                    pixels.x
                } else if (shift) {
                    pixels.y
                } else {
                    0f
                }
            if (rtl) -horizontal else horizontal
        }
    }

// Identifies one wheel event across passes; each node receives its own PointerEvent wrapper.
private fun PointerEvent.wheelKey(): Pair<Long, PointerId>? = changes.firstOrNull()?.let { it.uptimeMillis to it.id }

private class WheelClaim(
    val animator: WheelScrollAnimator,
    val amount: Float,
    val bounds: IntSize,
)

// Pointer input runs on the UI thread, one event at a time.
private object WheelOwner {
    var event: Pair<Long, PointerId>? = null
    var claim: WheelClaim? = null
}

/**
 * Follows the wheel's target with a critically damped spring. Speed stays continuous while notches arrive,
 * and the target is exactly the distance the wheel asked for, so the scroll never runs past it.
 */
private class WheelScrollAnimator(
    private val state: ScrollableState,
    private val scope: CoroutineScope,
    private val dispatcher: NestedScrollDispatcher,
    private val orientation: Orientation,
    layoutDirection: LayoutDirection,
    private val animate: Boolean,
) {
    // Nested scroll uses physical motion, while scrollBy uses positive deltas for forward movement.
    private val nestedScrollSign =
        if (ScrollableDefaults.reverseDirection(layoutDirection, orientation, reverseScrolling = false)) -1f else 1f

    // Owned by the frame loop, so a notch arriving after the last frame starts a new animation.
    private var running = false
    private var generation = 0
    private var remaining = 0f
    private var velocity = 0f

    fun scrollBy(delta: Float) {
        if (running) {
            if (sign(delta) == sign(remaining)) {
                remaining += delta
            } else {
                // A reversal drops what is left of the old direction and starts from rest.
                remaining = delta
                velocity = 0f
            }
            return
        }
        running = true
        remaining = delta
        velocity = 0f
        val launched = ++generation
        scope.launch {
            try {
                state.scroll(MutatePriority.UserInput) { followWheel() }
            } finally {
                // A newer animation may have replaced this one; leave its flag alone.
                if (generation == launched) running = false
            }
        }
    }

    private suspend fun ScrollScope.followWheel() {
        var lastFrameNanos: Long? = null
        while (running) {
            withFrameNanos { now ->
                val seconds = lastFrameNanos?.let { (now - it) / 1_000_000_000f } ?: FIRST_FRAME_SECONDS
                lastFrameNanos = now
                if (!scrollWithParents(advance(seconds))) running = false
            }
        }
    }

    /** Moves the spring on by [seconds] and returns the distance to scroll. */
    private fun advance(seconds: Float): Float {
        val before = remaining
        val decay = exp(-SPRING_RATE * seconds)
        val pull = SPRING_RATE * before - velocity
        remaining = (before + pull * seconds) * decay
        velocity = (velocity + SPRING_RATE * pull * seconds) * decay
        if (!animate || abs(remaining) < SETTLED_PX) {
            remaining = 0f
            running = false
        }
        return before - remaining
    }

    /** Scrolls by [wanted] through nested scrolling; returns false when nothing could take the whole distance. */
    private fun ScrollScope.scrollWithParents(wanted: Float): Boolean {
        val preConsumed = dispatcher.dispatchPreScroll(wanted.toOffset(), NestedScrollSource.UserInput).toAxis()
        val consumed = scrollBy(wanted - preConsumed)
        val left = wanted - preConsumed - consumed
        val postConsumed = dispatcher.dispatchPostScroll(consumed.toOffset(), left.toOffset(), NestedScrollSource.UserInput).toAxis()
        return abs(left - postConsumed) <= SETTLED_PX
    }

    private fun Float.toOffset(): Offset {
        val delta = this * nestedScrollSign
        return if (orientation == Orientation.Vertical) Offset(0f, delta) else Offset(delta, 0f)
    }

    private fun Offset.toAxis(): Float = (if (orientation == Orientation.Vertical) y else x) * nestedScrollSign
}
