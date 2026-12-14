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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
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
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.queue_current_paused
import com.metrolist.shared.generated.resources.queue_current_playing
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.theme.rememberReducedMotion
import com.metrolist.shared.ui.utils.settled
import com.metrolist.shared.ui.utils.toPolygonShape
import kotlinx.coroutines.flow.collectLatest
import org.jetbrains.compose.resources.stringResource
import kotlin.math.ceil
import kotlin.time.Duration.Companion.milliseconds

internal const val OVERLAY_SCRIM_ALPHA = 0.6f

internal const val ACTIVE_THUMBNAIL_SCRIM_ALPHA = 0.6f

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
    if (!hasBeenCurrent) return inactiveShape
    val reducedMotion = rememberReducedMotion()
    val spec = if (reducedMotion) snap() else MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val progressState = remember { Animatable(if (initialCurrent) 1f else 0f) }
    LaunchedEffect(isCurrent, spec) {
        val target = if (isCurrent) 1f else 0f
        if (progressState.targetValue != target) {
            progressState.animateTo(target, spec)
        }
    }
    val progress = progressState.value
    if (progress <= 0f) return inactiveShape
    val currentShape = currentSongArtworkShape()
    if (progress >= 1f) return currentShape
    return remember(progress, inactiveShape, currentShape) {
        object : Shape {
            override fun createOutline(
                size: Size,
                layoutDirection: LayoutDirection,
                density: Density,
            ): Outline {
                if (progress <= 0f || size.minDimension <= 0f) {
                    return inactiveShape.createOutline(size, layoutDirection, density)
                }
                if (progress >= 1f) return currentShape.createOutline(size, layoutDirection, density)
                val inactiveOutline = inactiveShape.createOutline(size, layoutDirection, density)
                val radius = (inactiveOutline as? Outline.Rounded)?.roundRect?.topLeftCornerRadius?.x ?: 0f
                val morph =
                    Morph(
                        RoundedPolygon
                            .rectangle(
                                rounding = CornerRounding((radius * 2f / size.minDimension).coerceIn(0f, 1f)),
                            ).normalized(),
                        MaterialShapes.Cookie9Sided,
                    )
                return Outline.Generic(
                    morph.toPath(progress).apply { transform(Matrix().apply { scale(size.width, size.height) }) }.settled(),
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
    LaunchedEffect(spinning, motionEnabled, motionScheme, visualWork, frameInterval, started) {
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
            if (!visible || !started) return@collectLatest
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
fun BoxScope.OverlayPlayButton(visible: Boolean) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.align(Alignment.Center),
    ) {
        OverlayPlayBadge(iconSize = 20.dp)
    }
}

@Composable
fun BoxScope.SongThumbnailPlayOverlay(
    isActive: Boolean,
    isPlaying: Boolean,
    shape: Shape,
) {
    if (Settings.shared.uiEnhancements) {
        NowPlayingBarsOverlay(isActive, isPlaying)
    } else if (isActive) {
        Box(
            modifier = Modifier.matchParentSize().clip(shape).background(Color.Black.copy(alpha = ACTIVE_THUMBNAIL_SCRIM_ALPHA)),
            contentAlignment = Alignment.Center,
        ) {
            if (isPlaying) {
                NowPlayingBars(isPlaying = true, color = Color.White)
            } else {
                Icon(
                    MetrolistIcons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    } else {
        OverlayPlayButton(visible = true)
    }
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

@Composable
fun BoxScope.AlbumPlayButton(
    visible: Boolean,
    onClick: () -> Unit,
) {
    if (Settings.shared.uiEnhancements) return
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
    ) {
        OverlayPlayBadge(onClick = onClick, iconSize = 24.dp)
    }
}

fun albumPlayOverlay(onClick: (() -> Unit)?): (@Composable BoxScope.() -> Unit)? =
    onClick?.let { click -> { AlbumPlayButton(visible = true, onClick = click) } }

@Composable
private fun OverlayPlayBadge(
    onClick: (() -> Unit)? = null,
    iconSize: Dp = 20.dp,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = OVERLAY_SCRIM_ALPHA))
                .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier),
    ) {
        Icon(
            MetrolistIcons.Rounded.PlayArrow,
            contentDescription = if (onClick != null) stringResource(Res.string.play) else null,
            tint = Color.White,
            modifier = Modifier.size(iconSize),
        )
    }
}
