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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.LayoutDirection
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
    val trainHeight = 22.dp
    val trainHeightPx = with(density) { trainHeight.toPx() }
    val trainWidthPx = trainHeightPx * 13.0f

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
                transitionState.isTransitioning = true
                try {
                    if (backward) {
                        // Going back to a previous track: fade out cleanly in place without shooting forward or moonwalking.
                        transitionState.headFraction.snapTo(transitionState.lastSongProgress.coerceIn(0f, 1f))
                        transitionState.alpha.snapTo(1f)
                        transitionState.alpha.animateTo(
                            targetValue = 0f,
                            animationSpec = tween(durationMillis = 200),
                        )
                        transitionState.headFraction.snapTo(0f)
                        transitionState.alpha.snapTo(1f)
                    } else {
                        // Track completion or skip forward: continue forward from current position, exit right, start at 0.0f.
                        val trackWidthPx = transitionState.trackWidthPx
                        val trainWidthFraction = if (trackWidthPx > 0f) trainWidthPx / trackWidthPx else 0.75f
                        val start = transitionState.lastSongProgress.coerceIn(0f, 1f)
                        val target = 1.0f + trainWidthFraction
                        val distance = (target - start).coerceAtLeast(0.15f)
                        val duration = (distance * 450f).toInt().coerceIn(280, 650)

                        transitionState.alpha.snapTo(1f)
                        transitionState.headFraction.snapTo(start)
                        transitionState.headFraction.animateTo(
                            targetValue = target,
                            animationSpec = tween(durationMillis = duration, easing = FastOutLinearInEasing),
                        )
                        transitionState.headFraction.snapTo(0f)
                    }
                } finally {
                    transitionState.currentTrackSongId = songId
                    transitionState.lastSongProgress = 0f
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
                .height(48.dp)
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
        val isRtl = layoutDirection == LayoutDirection.Rtl

        scale(scaleX = if (isRtl) -1f else 1f, scaleY = 1f) {
            val railY = size.height - 9.dp.toPx()
            val trackThickness = 4.dp.toPx()

            // Front nose of train aligns with current playback progress
            val headX = size.width * currentProgress
            val safeBuffered = (bufferedFraction().takeIf { it.isFinite() } ?: 0f).coerceIn(0f, 1f)
            val bufferedX = size.width * safeBuffered

            val playedTrackColor = color
            val inactiveTrackColor = color.copy(alpha = 0.28f)
            val bufferedTrackColor = color.copy(alpha = 0.45f)

            // 1. Played track (rail) behind the train
            val clampedHeadX = headX.coerceIn(0f, size.width)
            if (clampedHeadX > 0f) {
                drawLine(
                    color = playedTrackColor,
                    start = Offset(0f, railY),
                    end = Offset(clampedHeadX, railY),
                    strokeWidth = trackThickness,
                    cap = StrokeCap.Round,
                )
            }

            // 2. Buffered portion ahead of train
            if (bufferedX > clampedHeadX) {
                drawLine(
                    color = bufferedTrackColor,
                    start = Offset(clampedHeadX, railY),
                    end = Offset(bufferedX, railY),
                    strokeWidth = trackThickness,
                    cap = StrokeCap.Round,
                )
            }

            // 3. Inactive track ahead of train and buffer
            val remainingStartX = maxOf(clampedHeadX, bufferedX)
            if (remainingStartX < size.width) {
                drawLine(
                    color = inactiveTrackColor,
                    start = Offset(remainingStartX, railY),
                    end = Offset(size.width, railY),
                    strokeWidth = trackThickness,
                    cap = StrokeCap.Round,
                )
            }

            // 4. Train: at 00:00 (headX == 0), body is entirely to the left [-trainWidth, 0] so it is not visible.
            if (headX > 0f && trainAlpha > 0f) {
                val trainTopY = railY - trainHeightPx + 1.dp.toPx()
                val trainLeftX = headX - trainWidthPx

                clipRect(left = 0f, top = 0f, right = size.width, bottom = size.height) {
                    translate(left = trainLeftX, top = trainTopY) {
                        with(trainPainter) {
                            draw(size = Size(trainWidthPx, trainHeightPx), alpha = trainAlpha)
                        }
                    }
                }
            }
        }
    }
}
