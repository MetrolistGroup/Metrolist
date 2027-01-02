package com.metrolist.shared.ui.utils

import androidx.compose.animation.core.DecayAnimation
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.metrolist.shared.utils.isDesktop
import kotlin.math.abs

/** Now on the frame clock's time base, or null where that base is not known. */
internal expect fun frameClockNowNanos(): Long?

/** Calls [onFrame] with each frame's time, inside that frame, until it returns false. */
internal expect suspend fun awaitEachFrame(onFrame: (frameTimeNanos: Long) -> Boolean)

/**
 * The default spline fling, timed from the last drag frame instead of the first frame after release.
 *
 * The default fling starts its decay clock on its first frame, so the frame where the finger lifts
 * moves less than the drag frames before it and the list looks like it catches. Timing the decay
 * from the last drag frame keeps the first fling frame at the drag's speed.
 */
@Composable
fun rememberReleaseTimedFlingBehavior(smoother: DragReleaseSmoother? = null): FlingBehavior {
    // Foundation skips the fling after a wheel or touchpad scroll only for its own default behavior.
    if (isDesktop) return ScrollableDefaults.flingBehavior()
    val decay = rememberSplineBasedDecay<Float>()
    return remember(decay, smoother) { ReleaseTimedFlingBehavior(decay, smoother) }
}

private class ReleaseTimedFlingBehavior(
    private val decay: DecayAnimationSpec<Float>,
    private val smoother: DragReleaseSmoother?,
) : FlingBehavior {
    override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
        if (abs(initialVelocity) <= 1f) return initialVelocity
        val animation = DecayAnimation(decay, Float.VectorConverter, 0f, initialVelocity)
        val durationNanos = animation.durationNanos
        var startNanos = smoother?.flingStartNanos() ?: frameClockNowNanos()
        var lastValue = 0f
        var velocityLeft = 0f
        awaitEachFrame { frameNanos ->
            val start = startNanos ?: frameNanos.also { startNanos = it }
            val playNanos = (frameNanos - start).coerceIn(0L, durationNanos)
            val value = animation.getValueFromNanos(playNanos)
            val delta = value - lastValue
            val consumed = scrollBy(delta)
            lastValue = value
            when {
                abs(delta - consumed) > 0.5f -> {
                    velocityLeft = animation.getVelocityVectorFromNanos(playNanos).value
                    false
                }

                else -> {
                    playNanos < durationNanos
                }
            }
        }
        return velocityLeft
    }
}
