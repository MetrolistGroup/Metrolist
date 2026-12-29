/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.rectangle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.queue_current_paused
import com.metrolist.shared.generated.resources.queue_current_playing
import com.metrolist.shared.ui.utils.squigglyShapesEnabled
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.navigation.LocalContentObscured
import com.metrolist.shared.ui.navigation.LocalRootContentActive
import com.metrolist.shared.ui.theme.rememberReducedMotion
import com.metrolist.shared.ui.utils.settled
import com.metrolist.shared.ui.utils.toPolygonShape
import kotlinx.coroutines.flow.collectLatest
import org.jetbrains.compose.resources.stringResource
import kotlin.math.ceil
import kotlin.time.Duration.Companion.milliseconds

private val ZeroFloatState: State<Float> = mutableFloatStateOf(0f)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun currentSongArtworkShape(): Shape = MaterialShapes.Cookie9Sided.toPolygonShape()

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun animatedCurrentSongArtworkShape(
    isCurrent: Boolean,
    inactiveShape: Shape,
): Shape {
    val initialCurrent = remember { isCurrent }
    var hasBeenCurrent by remember { mutableStateOf(initialCurrent) }
    if (isCurrent) hasBeenCurrent = true
    if (!hasBeenCurrent || !squigglyShapesEnabled) return inactiveShape
    val reducedMotion = rememberReducedMotion()
    val spec = if (reducedMotion) snap() else MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val progressState = remember { Animatable(if (initialCurrent) 1f else 0f) }
    LaunchedEffect(isCurrent, spec) {
        val target = if (isCurrent) 1f else 0f
        if (progressState.value != target) {
            progressState.animateTo(target, spec)
        }
    }
    val currentShape = currentSongArtworkShape()
    return remember(progressState, inactiveShape, currentShape) {
        object : Shape {
            private var cachedMinDim = Float.NaN
            private var cachedRadius = Float.NaN
            private var cachedMorph: Morph? = null
            private val matrix = Matrix()

            override fun createOutline(
                size: Size,
                layoutDirection: LayoutDirection,
                density: Density,
            ): Outline {
                val progress = progressState.value
                if (progress <= 0f || size.minDimension <= 0f) {
                    return inactiveShape.createOutline(size, layoutDirection, density)
                }
                if (progress >= 1f) return currentShape.createOutline(size, layoutDirection, density)
                val inactiveOutline = inactiveShape.createOutline(size, layoutDirection, density)
                val radius = (inactiveOutline as? Outline.Rounded)?.roundRect?.topLeftCornerRadius?.x ?: 0f
                val morph =
                    if (cachedMorph != null && cachedMinDim == size.minDimension && cachedRadius == radius) {
                        cachedMorph!!
                    } else {
                        Morph(
                            RoundedPolygon
                                .rectangle(
                                    rounding = CornerRounding((radius * 2f / size.minDimension).coerceIn(0f, 1f)),
                                ).normalized(),
                            MaterialShapes.Cookie9Sided,
                        ).also {
                            cachedMinDim = size.minDimension
                            cachedRadius = radius
                            cachedMorph = it
                        }
                    }
                matrix.reset()
                matrix.scale(size.width, size.height)
                return Outline.Generic(
                    morph.toPath(progress).apply { transform(matrix) }.settled(),
                )
            }
        }
    }
}

internal const val CURRENT_SONG_ARTWORK_ROTATION_CYCLE_MILLIS = 20_000L
private const val ARTWORK_SHAPE_SYMMETRY_DEGREES = 40f

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun rememberArtworkShapeRotation(
    spinning: Boolean,
    motionEnabled: Boolean,
): State<Float> {
    if (!squigglyShapesEnabled) return ZeroFloatState
    var hasAnimated by remember { mutableStateOf(spinning && motionEnabled) }
    if (spinning && motionEnabled) hasAnimated = true
    if (!hasAnimated) return ZeroFloatState
    val angle = remember { Animatable(0f) }
    val motionScheme = MaterialTheme.motionScheme
    val visualWork = LocalVisualWorkActive.current
    val frameInterval = maxOf(50.milliseconds, LocalDecorativeAnimationInterval.current)
    // Steps no longer wait on the frame clock, which was what paused them on Android once stopped.
    val started =
        LocalLifecycleOwner.current.lifecycle
            .currentStateAsState()
            .value
            .isAtLeast(Lifecycle.State.STARTED)
    val uncovered = started && LocalRootContentActive.current && !LocalContentObscured.current
    LaunchedEffect(spinning, motionEnabled, motionScheme, visualWork, frameInterval, uncovered) {
        if (!motionEnabled) {
            angle.snapTo(0f)
            return@LaunchedEffect
        }
        if (!spinning) {
            val target = ceil(angle.value / ARTWORK_SHAPE_SYMMETRY_DEGREES) * ARTWORK_SHAPE_SYMMETRY_DEGREES
            if (target != angle.value) {
                angle.animateTo(
                    targetValue = target,
                    animationSpec = motionScheme.defaultSpatialSpec(),
                )
            }
            return@LaunchedEffect
        }
        visualWork.collectLatest { visible ->
            if (!visible || !uncovered) return@collectLatest
            // Stepped on the shared playback clock: a display-rate spin repaints the whole queue
            // list, including its shader blur, on every frame.
            val origin =
                playbackAnimationOrigin.elapsedNow().inWholeMilliseconds -
                    (angle.value % 360f / 360f * CURRENT_SONG_ARTWORK_ROTATION_CYCLE_MILLIS).toLong()
            var frameMillis = 0L
            while (true) {
                withPlaybackAnimationFrame(frameInterval) { frameMillis = it }
                angle.snapTo(
                    (frameMillis - origin).mod(CURRENT_SONG_ARTWORK_ROTATION_CYCLE_MILLIS) * 360f /
                        CURRENT_SONG_ARTWORK_ROTATION_CYCLE_MILLIS,
                )
            }
        }
    }
    return angle.asState()
}

@Composable
fun rememberCurrentSongArtworkRotation(
    isCurrent: Boolean,
    isPlaying: Boolean,
): State<Float> {
    var hasBeenCurrent by remember { mutableStateOf(isCurrent) }
    if (isCurrent) hasBeenCurrent = true
    if (!hasBeenCurrent) return ZeroFloatState
    val motionScale = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
    return rememberArtworkShapeRotation(
        spinning = isCurrent && isPlaying,
        motionEnabled = isCurrent && motionScale > 0f && !rememberReducedMotion(),
    )
}

@Composable
fun BoxScope.SongThumbnailPlayOverlay(
    isActive: Boolean,
    isPlaying: Boolean,
) {
    NowPlayingBarsOverlay(isActive, isPlaying)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun BoxScope.SongThumbnailPlayingIndicator(
    isActive: Boolean,
    isPlaying: Boolean,
    shape: Shape,
) {
    AnimatedVisibility(
        visible = isActive,
        enter = fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()),
        exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
        modifier = Modifier.matchParentSize(),
    ) {
        Box(Modifier.fillMaxSize().clip(shape)) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomEnd)
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isPlaying) MetrolistIcons.Rounded.PlayArrow else MetrolistIcons.Default.Pause,
                    contentDescription =
                        stringResource(
                            if (isPlaying) Res.string.queue_current_playing else Res.string.queue_current_paused,
                        ),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun BoxScope.NowPlayingBarsOverlay(
    isActive: Boolean,
    isPlaying: Boolean,
) {
    if (!isActive) return
    Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.4f)), contentAlignment = Alignment.Center) {
        NowPlayingBars(isPlaying, Color.White)
    }
}
