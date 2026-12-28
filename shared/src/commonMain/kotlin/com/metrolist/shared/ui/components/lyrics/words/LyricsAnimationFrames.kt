package com.metrolist.shared.ui.components.lyrics.words

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.metrolist.shared.ui.components.LocalVisualWorkActive
import com.metrolist.shared.ui.components.playbackAnimationDelayMillis
import com.metrolist.shared.ui.components.playbackAnimationOrigin
import com.metrolist.shared.utils.pacesLyricsFrames
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

internal val LocalLyricsAnimationVisible = compositionLocalOf { true }

@Composable
internal fun rememberLyricsAnimationVisibility(): Flow<Boolean> {
    val visible = LocalLyricsAnimationVisible.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val windowVisible = LocalVisualWorkActive.current
    return remember(visible, lifecycle, windowVisible) {
        combine(lifecycle.currentStateFlow, windowVisible) { state, shown ->
            visible && shown && state.isAtLeast(Lifecycle.State.STARTED)
        }.distinctUntilChanged()
    }
}

internal suspend fun animateLyricsFrames(
    visibility: Flow<Boolean>,
    shouldAnimate: () -> Boolean = { true },
    onFrame: (Long) -> Unit,
) {
    visibility.collectLatest { visible ->
        if (visible) {
            withLyricsMotion {
                do {
                    withFrameNanos { onFrame(it / 1_000_000L) }
                } while (shouldAnimate())
            }
        }
    }
}

private const val LYRICS_FRAME_INTERVAL_MS = 16L

// Three frames within this time mean a display above about 83 Hz. A single short gap can follow a late frame.
private const val FAST_DISPLAY_TWO_GAPS_NANOS = 24_000_000L

// Desktop repaints the whole window per frame, so on fast displays lyrics motion steps on the 16 ms position grid
// instead of every vsync (a 180 Hz panel otherwise triples the rendering work). Slower displays step on every vsync,
// because also waiting for the grid would miss some of them.
private class PacedLyricsFrameClock(
    private val parent: MonotonicFrameClock,
) : MonotonicFrameClock {
    private var fastDisplay = false
    private var previousFrameNanos: Long? = null
    private var lastFrameNanos: Long? = null
    private var lastFrameMs = 0L

    override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
        if (fastDisplay) {
            // Count from the last frame: a busy UI thread resumes this late, and a wait counted from now would skip a frame.
            val nextStepMs = lastFrameMs + playbackAnimationDelayMillis(lastFrameMs, LYRICS_FRAME_INTERVAL_MS)
            delay(nextStepMs - playbackAnimationOrigin.elapsedNow().inWholeMilliseconds)
        }
        return parent.withFrameNanos { frameTimeNanos ->
            // Animations started in the same block share this clock and arrive here in the same frame.
            if (frameTimeNanos != lastFrameNanos) recordFrame(frameTimeNanos)
            onFrame(frameTimeNanos)
        }
    }

    private fun recordFrame(frameTimeNanos: Long) {
        previousFrameNanos?.let { if (frameTimeNanos - it < FAST_DISPLAY_TWO_GAPS_NANOS) fastDisplay = true }
        previousFrameNanos = lastFrameNanos
        lastFrameNanos = frameTimeNanos
        lastFrameMs = playbackAnimationOrigin.elapsedNow().inWholeMilliseconds
    }
}

internal suspend fun <T> withLyricsMotion(block: suspend CoroutineScope.() -> T): T {
    val clock = currentCoroutineContext()[MonotonicFrameClock]
    val context =
        if (pacesLyricsFrames && clock != null && clock !is PacedLyricsFrameClock) {
            FixedMotionDurationScale + PacedLyricsFrameClock(clock)
        } else {
            FixedMotionDurationScale
        }
    return withContext(context, block)
}
