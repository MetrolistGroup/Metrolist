package com.metrolist.shared.ui.utils

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.sign

@Composable
fun rememberDragReleaseSmoother(): DragReleaseSmoother {
    val density = LocalDensity.current
    return remember(density) { DragReleaseSmoother(with(density) { 4.dp.toPx() }) }
}

/**
 * Keeps the list's last drag step in line with the ones before it.
 *
 * A fast flick speeds up as the finger leaves the glass, and the last move before the finger lifts
 * can run ahead of where it lifts. The list took that whole step at once, about two and a half times
 * the steps before it, and then flung slower than that step. This lets a drag step grow by at most a
 * quarter plus a small margin over the one before, pays the held-back distance back on later steps
 * while the finger is down, and remembers when the last drag frame ran so the fling carries on from
 * that frame.
 *
 * Only steps made while a finger or stylus is down are limited. Wheel and touchpad scrolls pass
 * through untouched, because their steps are not drags and nothing would pay back what was held.
 * [trackDragPointers] tells the smoother when such a pointer is down.
 */
class DragReleaseSmoother internal constructor(
    private val marginPx: Float,
) : NestedScrollConnection {
    private var lastDragNanos: Long? = null
    private var lastStep = 0f
    private var heldBack = 0f
    private var dragPointerDown = false

    internal fun onPointerEvent(event: PointerEvent) {
        // The release event still counts, in case it carries the drag's last step.
        dragPointerDown = event.changes.any { it.type.isDragPointer() && (it.pressed || it.previousPressed) }
    }

    override fun onPreScroll(
        available: Offset,
        source: NestedScrollSource,
    ): Offset {
        if (source != NestedScrollSource.UserInput || available.y == 0f) return Offset.Zero
        if (!dragPointerDown) {
            reset()
            lastDragNanos = null
            return Offset.Zero
        }
        // Without frame times the fling can't carry on from the last drag frame, so leave the steps as they are.
        val now = frameClockNowNanos() ?: return Offset.Zero
        val previous = lastDragNanos
        if (previous != null && now - previous > NEW_GESTURE_GAP_NANOS) reset()
        lastDragNanos = now
        val step = available.y
        if (lastStep != 0f && sign(step) != sign(lastStep)) reset()
        val wanted = step + heldBack
        val limit = abs(lastStep) * 1.25f + marginPx
        val allowed = if (lastStep != 0f && abs(wanted) > limit) sign(wanted) * limit else wanted
        heldBack = wanted - allowed
        lastStep = allowed
        return Offset(0f, step - allowed)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        dragPointerDown = false
        reset()
        return Velocity.Zero
    }

    private fun reset() {
        lastStep = 0f
        heldBack = 0f
    }

    internal fun flingStartNanos(): Long? {
        val now = frameClockNowNanos() ?: return null
        val drag = lastDragNanos ?: return now
        return if (now - drag < MAX_HANDOFF_NANOS) drag else now
    }

    private companion object {
        const val NEW_GESTURE_GAP_NANOS = 100_000_000L
        const val MAX_HANDOFF_NANOS = 34_000_000L
    }
}

private fun PointerType.isDragPointer(): Boolean = this == PointerType.Touch || this == PointerType.Stylus || this == PointerType.Eraser

/** Lets [smoother] see which pointers are down, before the list's own gesture handling runs. */
internal fun Modifier.trackDragPointers(smoother: DragReleaseSmoother): Modifier =
    pointerInput(smoother) {
        awaitPointerEventScope {
            while (true) {
                smoother.onPointerEvent(awaitPointerEvent(PointerEventPass.Initial))
            }
        }
    }
