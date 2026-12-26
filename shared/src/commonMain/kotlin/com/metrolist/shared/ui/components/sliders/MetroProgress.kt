/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.components.sliders

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.metro_train
import com.metrolist.shared.ui.sound.MetroEasterEggState
import org.jetbrains.compose.resources.imageResource

@Stable
class MetroProgressTransitionState {
    internal var previousSongId: String? = null
    internal var currentTrackSongId: String? = null
    internal var lastSeenSkip = MetroEasterEggState.latestSkip
    internal var lastSongProgress: Float = 0f
    internal var isTransitioning by mutableStateOf(false)
    internal val headFraction = Animatable(0f)
    internal val alpha = Animatable(1f)
    internal var trackWidthPx: Float = 0f
}

@Composable
internal fun MetroProgress(
    progress: () -> Float,
    bufferedFraction: () -> Float,
    color: Color,
    isDragging: Boolean,
    animate: Boolean,
    songId: String? = null,
    transitionState: MetroProgressTransitionState = remember { MetroProgressTransitionState() },
    modifier: Modifier = Modifier,
) {
    val trainBitmap = imageResource(Res.drawable.metro_train)
    val trainPainter =
        remember(trainBitmap) {
            BitmapPainter(image = trainBitmap, filterQuality = FilterQuality.High)
        }

    val density = LocalDensity.current
    val containerHeight = 48.dp
    val trainHeight = 22.dp
    val trackThicknessDp = 4.dp
    val containerHeightPx = with(density) { containerHeight.toPx() }
    val trackThicknessPx = with(density) { trackThicknessDp.toPx() }
    val railTopPx = (containerHeightPx / 2f) - (trackThicknessPx / 2f)
    val trainHeightPx = with(density) { trainHeight.toPx() }
    val trainAspectRatio = trainBitmap.width.toFloat() / trainBitmap.height.coerceAtLeast(1).toFloat()
    val effectiveTrainHeightPx = minOf(trainHeightPx, railTopPx.coerceAtLeast(0f))
    val effectiveTrainWidthPx = effectiveTrainHeightPx * trainAspectRatio

    val railPath = remember { Path() }
    val layerPaint = remember { Paint() }
    val edgeFadeMaxPx = with(density) { 16.dp.toPx() }
    val edgeMaskState = remember(edgeFadeMaxPx) { arrayOfNulls<Brush>(1) }
    val edgeMaskWidth = remember(edgeFadeMaxPx) { floatArrayOf(-1f) }

    LaunchedEffect(isDragging) {
        if (isDragging && transitionState.isTransitioning) {
            transitionState.headFraction.stop()
            transitionState.alpha.stop()
            transitionState.alpha.snapTo(1f)
            transitionState.isTransitioning = false
        }
    }

    LaunchedEffect(songId) {
        // The queue key can arrive after the song during restoration or a track change.
        songId ?: return@LaunchedEffect
        val prev = transitionState.previousSongId
        transitionState.previousSongId = songId
        if (prev != null && prev != songId) {
            val skip = MetroEasterEggState.latestSkip
            val backward = skip !== transitionState.lastSeenSkip && skip.backwardDestination == songId
            transitionState.lastSeenSkip = skip
            if (animate && !isDragging) {
                val startPosition = transitionState.lastSongProgress
                var completed = false
                transitionState.isTransitioning = true
                try {
                    if (backward) {
                        // Going back to a previous track: fade out cleanly in place without shooting forward or moonwalking.
                        transitionState.headFraction.snapTo(startPosition)
                        transitionState.alpha.snapTo(1f)
                        transitionState.alpha.animateTo(
                            targetValue = 0f,
                            animationSpec = tween(durationMillis = 200),
                        )
                        transitionState.headFraction.snapTo(0f)
                        transitionState.alpha.snapTo(1f)
                    } else if (transitionState.trackWidthPx > 0f) {
                        // Track completion or skip forward: continue forward from current position, exit right, start at 0.0f.
                        val trainWidthFraction = effectiveTrainWidthPx / transitionState.trackWidthPx
                        val target = 1.0f + trainWidthFraction
                        if (startPosition < target) {
                            val distance = (target - startPosition).coerceAtLeast(0.15f)
                            val duration = (distance * 450f).toInt().coerceIn(280, 650)

                            transitionState.alpha.snapTo(1f)
                            transitionState.headFraction.snapTo(startPosition)
                            transitionState.headFraction.animateTo(
                                targetValue = target,
                                animationSpec = tween(durationMillis = duration, easing = FastOutLinearInEasing),
                            )
                        }
                        transitionState.headFraction.snapTo(0f)
                    } else {
                        transitionState.headFraction.snapTo(0f)
                        transitionState.alpha.snapTo(1f)
                    }
                    completed = true
                } finally {
                    // A rapid skip cancels this before its own transition starts, and that one continues from here.
                    transitionState.currentTrackSongId = songId
                    transitionState.lastSongProgress = if (completed) 0f else transitionState.headFraction.value
                    transitionState.isTransitioning = false
                }
            } else {
                transitionState.currentTrackSongId = songId
                transitionState.lastSongProgress = 0f
            }
        } else {
            transitionState.currentTrackSongId = songId
        }
    }

    Canvas(
        modifier =
            modifier
                .fillMaxWidth()
                .height(containerHeight)
                .onSizeChanged { size ->
                    transitionState.trackWidthPx = size.width.toFloat()
                },
    ) {
        val currentProgress =
            if (!isDragging && transitionState.isTransitioning) {
                transitionState.headFraction.value
            } else {
                val p = progress().coerceIn(0f, 1f)
                if (songId == transitionState.currentTrackSongId) {
                    transitionState.lastSongProgress = p
                }
                p
            }
        val trainAlpha = if (!isDragging && transitionState.isTransitioning) transitionState.alpha.value else 1f

        val railY = size.height / 2f
        val trackThickness = trackThicknessPx

        // Front nose of train aligns with current playback progress
        val headX = size.width * currentProgress
        val safeBuffered = (bufferedFraction().takeIf { it.isFinite() } ?: 0f).coerceIn(0f, 1f)
        val bufferedX = size.width * safeBuffered

        val playedTrackColor = color
        val inactiveTrackColor = color.copy(alpha = 0.28f)
        val bufferedTrackColor = color.copy(alpha = 0.45f)

        // Rail clipped to a single pill so outer ends are rounded and internal segment joins stay flush.
        val clampedHeadX = headX.coerceIn(0f, size.width)
        val railTop = railY - trackThickness / 2f
        railPath.reset()
        railPath.addRoundRect(
            RoundRect(
                left = 0f,
                top = railTop,
                right = size.width,
                bottom = railTop + trackThickness,
                cornerRadius = CornerRadius(trackThickness / 2f),
            ),
        )

        clipPath(railPath) {
            // 1. Played track (rail) behind the train
            if (clampedHeadX > 0f) {
                drawRect(
                    color = playedTrackColor,
                    topLeft = Offset(0f, railTop),
                    size = Size(clampedHeadX, trackThickness),
                )
            }

            // 2. Buffered portion ahead of train
            if (bufferedX > clampedHeadX) {
                drawRect(
                    color = bufferedTrackColor,
                    topLeft = Offset(clampedHeadX, railTop),
                    size = Size(bufferedX - clampedHeadX, trackThickness),
                )
            }

            // 3. Inactive track ahead of train and buffer
            val remainingStartX = maxOf(clampedHeadX, bufferedX)
            if (remainingStartX < size.width) {
                drawRect(
                    color = inactiveTrackColor,
                    topLeft = Offset(remainingStartX, railTop),
                    size = Size(size.width - remainingStartX, trackThickness),
                )
            }
        }

        // 4. Train: at 00:00 (headX == 0), body is entirely to the left [-trainWidth, 0] so it is not visible.
        if (headX > 0f && trainAlpha > 0f && size.width > 0f) {
            val trainTopY = railTop - effectiveTrainHeightPx
            val trainLeftX = headX - effectiveTrainWidthPx
            val edgeFadePx = minOf(edgeFadeMaxPx, size.width / 2f)
            val needsEdgeFade = trainLeftX < edgeFadePx || headX > size.width - edgeFadePx

            clipRect(left = 0f, top = 0f, right = size.width, bottom = size.height) {
                if (!needsEdgeFade) {
                    translate(left = trainLeftX, top = trainTopY) {
                        with(trainPainter) {
                            draw(size = Size(effectiveTrainWidthPx, effectiveTrainHeightPx), alpha = trainAlpha)
                        }
                    }
                } else {
                    if (edgeMaskWidth[0] != size.width || edgeMaskState[0] == null) {
                        val fadeFraction = (edgeFadePx / size.width).coerceIn(0f, 0.5f)
                        edgeMaskState[0] =
                            Brush.horizontalGradient(
                                0f to Color.Transparent,
                                fadeFraction to Color.Black,
                                1f - fadeFraction to Color.Black,
                                1f to Color.Transparent,
                                startX = 0f,
                                endX = size.width,
                            )
                        edgeMaskWidth[0] = size.width
                    }
                    val edgeMask = edgeMaskState[0]!!
                    val layerLeft = trainLeftX.coerceIn(0f, size.width)
                    val layerRight = headX.coerceIn(layerLeft, size.width)
                    val layerTop = trainTopY.coerceIn(0f, size.height)
                    val layerBottom = (trainTopY + effectiveTrainHeightPx).coerceIn(layerTop, size.height)
                    val canvas = drawContext.canvas
                    canvas.saveLayer(
                        bounds = Rect(layerLeft, layerTop, layerRight, layerBottom),
                        paint = layerPaint,
                    )
                    translate(left = trainLeftX, top = trainTopY) {
                        with(trainPainter) {
                            draw(size = Size(effectiveTrainWidthPx, effectiveTrainHeightPx), alpha = trainAlpha)
                        }
                    }
                    drawRect(
                        brush = edgeMask,
                        topLeft = Offset(layerLeft, layerTop),
                        size = Size(layerRight - layerLeft, layerBottom - layerTop),
                        blendMode = BlendMode.DstIn,
                    )
                    canvas.restore()
                }
            }
        }
    }
}
