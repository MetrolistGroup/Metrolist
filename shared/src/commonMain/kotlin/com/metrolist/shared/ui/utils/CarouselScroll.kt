package com.metrolist.shared.ui.utils

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.carousel.CarouselDefaults
import androidx.compose.material3.carousel.CarouselState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.utils.isDesktop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class CarouselScrollSettler(
    private val scope: CoroutineScope,
    private val settle: suspend () -> Unit,
) {
    private var job: Job? = null

    fun schedule() {
        cancel()
        job =
            scope.launch {
                // Wheel gestures have no release event.
                delay(150)
                settle()
            }
    }

    fun cancel() {
        job?.cancel()
    }
}

// Per second; spline decay at this speed travels about 400dp, a few gallery items.
private val GalleryMaxFlingVelocity = 1500.dp

private class RestrainedFlingBehavior(
    private val delegate: FlingBehavior,
    private val maxVelocity: Float,
) : TargetedFlingBehavior {
    override suspend fun ScrollScope.performFling(
        initialVelocity: Float,
        onRemainingDistanceUpdated: (Float) -> Unit,
    ): Float {
        val velocity = initialVelocity.coerceIn(-maxVelocity, maxVelocity)
        return if (delegate is TargetedFlingBehavior) {
            with(delegate) { performFling(velocity, onRemainingDistanceUpdated) }
        } else {
            with(delegate) { performFling(velocity) }
        }
    }
}

/** Caps fling speed so a hard swipe moves an item gallery a few items instead of to its end. */
@Composable
fun rememberGalleryFlingBehavior(delegate: FlingBehavior = ScrollableDefaults.flingBehavior()): TargetedFlingBehavior {
    val maxVelocity = with(LocalDensity.current) { GalleryMaxFlingVelocity.toPx() }
    return remember(delegate, maxVelocity) { RestrainedFlingBehavior(delegate, maxVelocity) }
}

/**
 * Fling for a plain lazy row's own scrollable. Foundation skips the fling after wheel scrolling only for its
 * default behavior, so desktop keeps it there; desktop drags still use this behavior through [carouselScroll].
 */
@Composable
fun FlingBehavior.forLazyRow(): FlingBehavior = if (isDesktop) ScrollableDefaults.flingBehavior() else this

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Modifier.carouselScroll(
    state: CarouselState,
    flingBehavior: FlingBehavior = CarouselDefaults.singleAdvanceFlingBehavior(state),
    enabled: Boolean = true,
): Modifier = carouselScroll(state as ScrollableState, flingBehavior, enabled)

@Composable
fun Modifier.carouselScroll(
    state: ScrollableState,
    flingBehavior: FlingBehavior? = null,
    enabled: Boolean = true,
): Modifier {
    val layoutDirection = LocalLayoutDirection.current
    val dragFlingBehavior = flingBehavior ?: ScrollableDefaults.flingBehavior()
    val wheelScope = rememberCoroutineScope()
    val settling =
        remember(state, flingBehavior) {
            CarouselScrollSettler(wheelScope) {
                if (flingBehavior != null) state.scroll { with(flingBehavior) { performFling(0f) } }
            }
        }
    DisposableEffect(settling, enabled) {
        onDispose { settling.cancel() }
    }
    if (!enabled) return this

    // Desktop containers animate wheel input and settle snapping through Compose Foundation.
    val wheelModifier =
        if (isDesktop) {
            // Carousels and pagers snap, so they keep Foundation's wheel handling, which settles the snap.
            if (state is PagerState || state is CarouselState) this else smoothWheelScroll(state, Orientation.Horizontal)
        } else {
            mouseWheelScroll(horizontal = true) { delta ->
                if ((delta > 0f && state.canScrollForward) || (delta < 0f && state.canScrollBackward)) {
                    settling.cancel()
                    wheelScope.launch { state.scroll(MutatePriority.UserInput) { scrollBy(delta) } }
                    if (flingBehavior != null) {
                        settling.schedule()
                    }
                    delta
                } else {
                    0f
                }
            }
        }
    return wheelModifier
        // The scroll container is a focus group of its own, and a second one around it would hide its focused item from the restorer.
        .then(if (LocalIsTv.current) Modifier.focusRestorer() else Modifier.focusGroup())
        .mouseDragScroll(
            state = state,
            horizontal = true,
            reverseDirection = layoutDirection == LayoutDirection.Rtl,
            flingBehavior = dragFlingBehavior,
        ).desktopArrowScroll(state, horizontal = true)
}
