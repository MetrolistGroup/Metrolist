/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.metrolist.shared.ui.navigation.LocalContentObscured
import com.metrolist.shared.ui.navigation.LocalRootContentActive
import com.metrolist.shared.ui.theme.rememberReducedMotion
import com.valentinilk.shimmer.ShimmerBounds
import com.valentinilk.shimmer.defaultShimmerTheme
import com.valentinilk.shimmer.rememberShimmer
import com.valentinilk.shimmer.shimmer
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

private const val ENTRANCE_STAGGER_MS = 70L

private const val RESTING_ALPHA = 0.6f

private val LoadingShimmerTheme =
    defaultShimmerTheme.copy(
        animationSpec = infiniteRepeatable(tween(durationMillis = 1_600, easing = LinearEasing)),
        // Smoothstep from the resting alpha to full and back, so the band has no visible edge or ridge.
        shaderColors =
            listOf(0f, 0.16f, 0.5f, 0.84f, 1f, 0.84f, 0.5f, 0.16f, 0f).map { strength ->
                Color.White.copy(alpha = RESTING_ALPHA + (1f - RESTING_ALPHA) * strength)
            },
        shaderColorStops = null,
        shimmerWidth = 480.dp,
    )

@Composable
internal fun loadingMotionEnabled(): Boolean {
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val reducedMotion = rememberReducedMotion()
    return lifecycleState == Lifecycle.State.RESUMED && !reducedMotion &&
        LocalRootContentActive.current && !LocalContentObscured.current
}

/** Sweeps a highlight over placeholder shapes. They rest at the same opacity while the sweep is off. */
@Composable
fun Modifier.loadingShimmer(): Modifier = loadingShimmer(loadingMotionEnabled())

@Composable
internal fun Modifier.loadingShimmer(animate: Boolean): Modifier =
    if (animate) shimmer(rememberShimmer(ShimmerBounds.View, LoadingShimmerTheme)) else alpha(RESTING_ALPHA)

@Composable
fun Modifier.expressiveEntrance(index: Int = 0): Modifier {
    val progress = remember { Animatable(0f) }
    val spatial = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    LaunchedEffect(Unit) {
        delay((index * ENTRANCE_STAGGER_MS).milliseconds)
        progress.animateTo(1f, spatial)
    }
    val rise = 24.dp
    return graphicsLayer {
        val value = progress.value
        alpha = value.coerceIn(0f, 1f)
        translationY = (1f - value) * rise.toPx()
        val scale = 0.96f + 0.04f * value
        scaleX = scale
        scaleY = scale
    }
}
