/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicatorDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.WavyProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.loading
import com.metrolist.shared.ui.components.sliders.rememberWavePhase
import com.metrolist.shared.ui.theme.rememberReducedMotion
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import androidx.compose.material3.ContainedLoadingIndicator as MaterialContainedLoadingIndicator

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ContainedLoadingIndicator(
    modifier: Modifier = Modifier,
    containerColor: Color = LoadingIndicatorDefaults.containedContainerColor,
    indicatorColor: Color = LoadingIndicatorDefaults.containedIndicatorColor,
    label: String = stringResource(Res.string.loading),
) {
    MaterialContainedLoadingIndicator(
        modifier =
            modifier.semantics {
                contentDescription = label
                liveRegion = LiveRegionMode.Polite
            },
        containerColor = containerColor,
        indicatorColor = indicatorColor,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ContainedLoadingIndicator(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    containerColor: Color = LoadingIndicatorDefaults.containedContainerColor,
    indicatorColor: Color = LoadingIndicatorDefaults.containedIndicatorColor,
    label: String = stringResource(Res.string.loading),
) {
    MaterialContainedLoadingIndicator(
        progress = progress,
        modifier =
            modifier.semantics {
                contentDescription = label
                liveRegion = LiveRegionMode.Polite
            },
        containerColor = containerColor,
        indicatorColor = indicatorColor,
    )
}

@Composable
fun LoadingScreen(
    modifier: Modifier = Modifier,
    label: String = stringResource(Res.string.loading),
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        ContainedLoadingIndicator(label = label)
    }
}

private val CircularWavyStrokeWidth = 4.dp
private val CircularWavyMaxAmplitude = 1.6.dp
private val CircularWavyGapSize = 4.dp
private const val OUTLINE_SAMPLES = 1440

/** Distance from [center] to a star-shaped [path] at each whole degree, clockwise from 3 o'clock. */
private fun radiiByDegree(
    path: Path,
    center: Offset,
): FloatArray {
    val measure = PathMeasure().apply { setPath(path, false) }
    val sums = FloatArray(360)
    val counts = IntArray(360)
    for (i in 0 until OUTLINE_SAMPLES) {
        val point = measure.getPosition(measure.length * i / OUTLINE_SAMPLES) - center
        val degree = (atan2(point.y, point.x) * (180.0 / PI).toFloat()).mod(360f).toInt() % 360
        sums[degree] += hypot(point.x, point.y)
        counts[degree]++
    }
    return FloatArray(360) { if (counts[it] > 0) sums[it] / counts[it] else center.x }
}

/**
 * A wavy progress ring. With an [outline] the ring follows that star-shaped outline instead, turned by
 * [outlineRotation] degrees, while progress still starts at 12 o'clock.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WavyCircularProgressIndicator(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    animate: Boolean = true,
    outline: Shape? = null,
    outlineRotation: () -> Float = { 0f },
) {
    // Drive the wave at 30 Hz via rememberWavePhase instead of Material 3's display-rate frame clock,
    // and respect disabled system animations / reduced motion.
    val motionScale = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
    val motionEnabled = motionScale > 0f && !rememberReducedMotion()
    val waveAnimating = animate && motionEnabled && outline == null
    val phase = rememberWavePhase(running = waveAnimating, cycleMillis = 1_000L)
    val amplitudeFactor =
        animateFloatAsState(
            targetValue = if (waveAnimating) 1f else 0f,
            animationSpec = if (motionEnabled) spring() else snap(),
            label = "circularWaveAmplitude",
        )
    val wavePath = remember { Path() }
    val wavelength = WavyProgressIndicatorDefaults.CircularWavelength

    Spacer(
        modifier
            .semantics(mergeDescendants = true) {
                val coerced = progress().takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
                progressBarRangeInfo = ProgressBarRangeInfo(coerced, 0f..1f)
            }.size(WavyProgressIndicatorDefaults.CircularContainerSize)
            .drawWithCache {
                val strokeWidth = CircularWavyStrokeWidth.toPx()
                val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
                val maxAmp = min(CircularWavyMaxAmplitude.toPx(), strokeWidth * 0.45f)
                val diameter = min(size.width, size.height)
                val baseRadius = ((diameter - strokeWidth) / 2f - maxAmp).coerceAtLeast(1f)
                val wavelengthPx = wavelength.toPx().coerceAtLeast(1f)
                val waveCount = ((2.0 * PI * baseRadius) / wavelengthPx).roundToInt().coerceAtLeast(4)
                val gapPx = CircularWavyGapSize.toPx() + strokeWidth
                val gapDeg = ((gapPx / baseRadius) * (180.0 / PI)).toFloat()
                val centerX = size.width / 2f
                val centerY = size.height / 2f
                val arcTopLeft = Offset(centerX - baseRadius, centerY - baseRadius)
                val arcSize = Size(baseRadius * 2f, baseRadius * 2f)
                val radii =
                    outline?.let {
                        val side = diameter - strokeWidth - maxAmp
                        val path = Path().apply { addOutline(it.createOutline(Size(side, side), layoutDirection, this@drawWithCache)) }
                        radiiByDegree(path, Offset(side / 2f, side / 2f))
                    }

                fun DrawScope.drawRing(
                    ringColor: Color,
                    startDeg: Float,
                    sweepDeg: Float,
                ) {
                    if (radii == null) {
                        drawArc(
                            color = ringColor,
                            startAngle = startDeg,
                            sweepAngle = sweepDeg,
                            useCenter = false,
                            topLeft = arcTopLeft,
                            size = arcSize,
                            style = stroke,
                        )
                        return
                    }
                    val rotation = outlineRotation()
                    val steps = (sweepDeg / 3f).roundToInt().coerceAtLeast(2)
                    wavePath.rewind()
                    for (i in 0..steps) {
                        val degrees = startDeg + sweepDeg * i / steps
                        val local = (degrees - rotation).mod(360f)
                        val index = local.toInt() % 360
                        val r = radii[index] + (radii[(index + 1) % 360] - radii[index]) * (local - local.toInt())
                        val angle = degrees * (PI / 180.0)
                        val x = (centerX + r * cos(angle)).toFloat()
                        val y = (centerY + r * sin(angle)).toFloat()
                        if (i == 0) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
                    }
                    drawPath(wavePath, color = ringColor, style = stroke)
                }

                onDrawBehind {
                    val p = progress().takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
                    val sweepDeg = p * 360f
                    val startDeg = -90f

                    // Draw inactive track arc with gap clearance when not full.
                    if (p < 1f) {
                        val trackGap = if (sweepDeg > 0.1f) gapDeg else 0f
                        val trackStart = startDeg + sweepDeg + trackGap
                        val trackSweep = (360f - sweepDeg - trackGap * 2f).coerceAtLeast(0f)
                        if (trackSweep > 0.5f) drawRing(trackColor, trackStart, trackSweep)
                    }

                    if (sweepDeg <= 0.1f) return@onDrawBehind

                    // Taper wave amplitude smoothly to zero near 0% and 100% progress.
                    val edgeTaper = min((p / 0.1f).coerceIn(0f, 1f), ((1f - p) / 0.05f).coerceIn(0f, 1f))
                    val effectiveAmp = maxAmp * amplitudeFactor.value * edgeTaper

                    if (radii != null || effectiveAmp < 0.05f) {
                        drawRing(color, startDeg, sweepDeg)
                    } else {
                        val startRad = startDeg * (PI / 180.0)
                        val sweepRad = sweepDeg * (PI / 180.0)
                        val phaseRad = phase.value * 2.0 * PI
                        val steps = (sweepDeg / 4f).roundToInt().coerceIn(8, 96)
                        wavePath.rewind()
                        for (i in 0..steps) {
                            val t = i.toDouble() / steps
                            val angle = startRad + sweepRad * t
                            val r = baseRadius + effectiveAmp * sin(angle * waveCount - phaseRad)
                            val x = (centerX + r * cos(angle)).toFloat()
                            val y = (centerY + r * sin(angle)).toFloat()
                            if (i == 0) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
                        }
                        drawPath(wavePath, color = color, style = stroke)
                    }
                }
            },
    )
}
