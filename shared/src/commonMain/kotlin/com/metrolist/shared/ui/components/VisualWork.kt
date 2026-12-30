package com.metrolist.shared.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.metrolist.shared.ui.navigation.LocalContentObscured
import com.metrolist.shared.ui.navigation.LocalRootContentActive
import com.metrolist.shared.ui.theme.rememberMotionDurationScale
import com.metrolist.shared.ui.theme.rememberReducedMotion
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Duration

private val alwaysVisible: StateFlow<Boolean> = MutableStateFlow(true)

val LocalVisualWorkActive = compositionLocalOf { alwaysVisible }

// Zero keeps the platform's existing display-rate animation outside desktop windows.
val LocalDecorativeAnimationInterval = compositionLocalOf { Duration.ZERO }

@Composable
internal fun rememberDecorativeAnimationPhase(
    cycleMillis: Int,
    running: Boolean = true,
    reverse: Boolean = false,
): State<Float> {
    val interval = LocalDecorativeAnimationInterval.current
    val shown by LocalVisualWorkActive.current.collectAsState()
    val active =
        running && !rememberReducedMotion() && cycleMillis > 0 && shown && LocalRootContentActive.current && !LocalContentObscured.current
    val phase = remember { mutableFloatStateOf(0f) }
    var elapsed by remember { mutableDoubleStateOf(0.0) }
    val scale = rememberMotionDurationScale()
    if (interval == Duration.ZERO && active) {
        return rememberInfiniteTransition(label = "DecorativePhase").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec =
                infiniteRepeatable(
                    tween(cycleMillis, easing = LinearEasing),
                    repeatMode = if (reverse) RepeatMode.Reverse else RepeatMode.Restart,
                ),
            label = "DecorativePhase",
        )
    }
    LaunchedEffect(active, interval, cycleMillis, reverse, scale) {
        if (!active || interval <= Duration.ZERO || scale <= 0f) return@LaunchedEffect
        var previous = playbackAnimationOrigin.elapsedNow().inWholeMilliseconds
        while (true) {
            withPlaybackAnimationFrame(interval) { now ->
                elapsed += (now - previous) / (cycleMillis.toDouble() * scale)
                previous = now
                val cycle = elapsed % if (reverse) 2.0 else 1.0
                phase.floatValue = (if (cycle > 1.0) 2.0 - cycle else cycle).toFloat()
            }
        }
    }
    return phase
}
