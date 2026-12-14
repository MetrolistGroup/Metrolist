package com.metrolist.shared.ui.utils

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/** Distance of one mouse-wheel notch, or null when the platform keeps Foundation's wheel handling. */
val LocalSmoothWheelStep = staticCompositionLocalOf<Dp?> { null }

// Ported from Chromium's wheel scroll animation (cc/animation/scroll_offset_animation_curve.cc).
private const val EaseX1 = 0.42f
private const val EaseX2 = 0.58f
private const val FramesPerSecond = 60f
private const val MinDurationFrames = 6f
private const val MaxDurationFrames = 12f
private const val ShortDistanceDp = 120f
private const val LongDistanceDp = 480f
private const val VelocityDurationFactor = 2.5f
private const val MaxInitialSlope = 1000f
private const val SlopeSampleStep = 0.001f

/**
 * Animates mouse-wheel input on [state] with Chromium's eased, retargeting curve instead of
 * Foundation's linear wheel animation. Place it before the container's scroll modifier, or on
 * the Lazy layout's modifier, so it handles the wheel event first.
 */
@Composable
fun Modifier.smoothWheelScroll(
    state: ScrollableState,
    orientation: Orientation,
): Modifier {
    val step = LocalSmoothWheelStep.current ?: return this
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val animator = remember(state, scope, density) { WheelScrollAnimator(state, scope, density.density) }
    val stepPx = with(density) { step.toPx() }
    return pointerInput(animator, orientation, rtl, stepPx) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type != PointerEventType.Scroll) continue
                val delta = event.changes.fold(Offset.Zero) { sum, change -> sum + change.scrollDelta }
                val shift = event.keyboardModifiers.isShiftPressed
                val notches =
                    when (orientation) {
                        Orientation.Vertical -> if (shift) 0f else delta.y
                        Orientation.Horizontal -> (if (delta.x != 0f) delta.x else if (shift) delta.y else 0f) * if (rtl) -1f else 1f
                    }
                val amount = notches * stepPx
                val canScroll = (amount > 0f && state.canScrollForward) || (amount < 0f && state.canScrollBackward)
                if (amount != 0f && canScroll) {
                    // Initial runs outermost first, so the last claimant is the innermost container
                    // that can scroll. Consuming here keeps Foundation's wheel handling out.
                    WheelOwner.event = event.wheelKey()
                    WheelOwner.claim = animator to amount
                    event.changes.forEach { it.consume() }
                }
            }
        }
    }.pointerInput(animator) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val claim = WheelOwner.claim
                if (event.type != PointerEventType.Scroll || WheelOwner.event != event.wheelKey() || claim?.first !== animator) continue
                WheelOwner.claim = null
                animator.scrollBy(claim.second)
            }
        }
    }
}

// Identifies one wheel event across passes; each node receives its own PointerEvent wrapper.
private fun PointerEvent.wheelKey(): Pair<Long, PointerId>? = changes.firstOrNull()?.let { it.uptimeMillis to it.id }

// Pointer input runs on the UI thread, one event at a time.
private object WheelOwner {
    var event: Pair<Long, PointerId>? = null
    var claim: Pair<WheelScrollAnimator, Float>? = null
}

private class WheelScrollAnimator(
    private val state: ScrollableState,
    private val scope: CoroutineScope,
    private val density: Float,
) {
    private var job: Job? = null
    private var frameNanos = 0L
    private var segmentStartNanos = 0L
    private var segmentSeconds = 0f
    private var initial = 0f
    private var target = 0f
    private var applied = 0f
    private var easing = CubicBezierEasing(EaseX1, 0f, EaseX2, 1f)

    fun scrollBy(delta: Float) {
        if (job?.isActive == true) {
            retarget(target + delta)
            return
        }
        initial = 0f
        applied = 0f
        target = delta
        easing = CubicBezierEasing(EaseX1, 0f, EaseX2, 1f)
        segmentSeconds = segmentDuration(delta)
        segmentStartNanos = -1L
        job = scope.launch { run() }
    }

    private suspend fun run() {
        state.scroll(MutatePriority.UserInput) {
            while (true) {
                val done =
                    withFrameNanos { now ->
                        frameNanos = now
                        if (segmentStartNanos < 0L) segmentStartNanos = now
                        val progress = progressAt(now)
                        val value = initial + (target - initial) * easing.transform(progress)
                        val wanted = value - applied
                        val consumed = scrollBy(wanted)
                        applied += consumed
                        progress >= 1f || abs(wanted - consumed) > 0.5f
                    }
                if (done) break
            }
        }
    }

    private fun progressAt(nanos: Long): Float {
        if (segmentSeconds <= 0f) return 1f
        return ((nanos - segmentStartNanos) / 1_000_000_000f / segmentSeconds).coerceIn(0f, 1f)
    }

    // Keeps the current velocity across notches, as Chromium's UpdateTarget does.
    private fun retarget(newTarget: Float) {
        val now = if (segmentStartNanos < 0L) 0L else frameNanos
        val progress = if (segmentStartNanos < 0L) 0f else progressAt(now)
        val current = initial + (target - initial) * easing.transform(progress)
        val slope = (easing.transform(progress + SlopeSampleStep) - easing.transform(progress)) / SlopeSampleStep
        val velocity = if (segmentSeconds > 0f) slope * (target - initial) / segmentSeconds else 0f
        val remaining = newTarget - current
        target = newTarget
        if (abs(remaining) < 0.01f) return
        var seconds = segmentDuration(remaining)
        if (velocity != 0f && sign(velocity) == sign(remaining)) {
            seconds = minOf(seconds, remaining / velocity * VelocityDurationFactor)
        }
        val initialSlope = (velocity * seconds / remaining).coerceIn(-MaxInitialSlope, MaxInitialSlope)
        easing = CubicBezierEasing(EaseX1, EaseX1 * initialSlope, EaseX2, 1f)
        initial = current
        segmentSeconds = seconds
        if (segmentStartNanos >= 0L) segmentStartNanos = now
    }

    // 200 ms for short distances, falling linearly to 100 ms at 480 dp and beyond.
    private fun segmentDuration(deltaPx: Float): Float {
        val distanceDp = abs(deltaPx) / density
        val frames =
            MaxDurationFrames +
                (distanceDp - ShortDistanceDp) * (MinDurationFrames - MaxDurationFrames) / (LongDistanceDp - ShortDistanceDp)
        return frames.coerceIn(MinDurationFrames, MaxDurationFrames) / FramesPerSecond
    }
}
