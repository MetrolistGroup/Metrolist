/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 *
 * Blood drip geometry and animation timing adapted from BloodyTube (MIT License):
 * Copyright (c) 2026 Gustavo Quadri, harshabuddala
 * See shared/src/commonMain/composeResources/files/licenses/bloodytube/LICENSE
 */

package com.metrolist.shared.ui.components.blood

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.theme.rememberReducedMotion
import com.metrolist.shared.utils.isLowMemoryAndroidDevice
import kotlinx.coroutines.delay
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

private const val BLEED_DURATION_MS = 3400f
private const val BLEED_REST_MS = 3800L
private const val POUR_IN_DURATION_MS = 1200

/** When false, animated blood drips pause cleanly without scheduling frames. */
val LocalBloodDripsActive = compositionLocalOf { true }

/** Holds draw-phase-only animation state for one surface's dripping blood. */
@Stable
class BloodDripState internal constructor(
    internal val seed: Float,
) {
    internal val time = mutableFloatStateOf(0f)
    internal val grown = Animatable(1f)
}

/**
 * Returns whether animated blood effects should run, respecting the user toggle,
 * system/app reduced-motion preferences, and optionally low-memory devices.
 */
@Composable
fun rememberBloodDripEnabled(respectLowMemory: Boolean = true): Boolean {
    val reducedMotion = rememberReducedMotion()
    return Settings.shared.bloodEffectsEnabled &&
        !reducedMotion &&
        (!respectLowMemory || !isLowMemoryAndroidDevice)
}

/**
 * Returns whether static blood visuals (dried hem, non-animated drips) should render.
 * Stays visible when reduced motion is enabled if the user left Blood Effects turned on.
 */
@Composable
fun rememberBloodVisualsEnabled(): Boolean = Settings.shared.bloodEffectsEnabled

/**
 * Creates a [BloodDripState] that periodically swells and releases droplets, then rests
 * between cycles so idle screens do not continuously redraw.
 */
@Composable
fun rememberBloodDripState(
    seed: Float,
    moves: Boolean = true,
    fresh: Boolean = false,
): BloodDripState {
    val state = remember(seed) { BloodDripState(seed) }
    val visualsEnabled = rememberBloodVisualsEnabled()
    val animated = moves && LocalBloodDripsActive.current && rememberBloodDripEnabled()

    LaunchedEffect(fresh, animated, visualsEnabled) {
        if (fresh && animated) {
            state.grown.snapTo(0f)
            state.grown.animateTo(1f, tween(POUR_IN_DURATION_MS, delayMillis = 160, easing = LinearEasing))
        } else {
            state.grown.snapTo(1f)
        }
    }

    LaunchedEffect(animated) {
        state.time.floatValue = 0f
        if (!animated) return@LaunchedEffect
        delay((1500f * bloodChance(3, seed)).toLong())
        while (true) {
            val startedAt = withFrameMillis { it }
            while (state.time.floatValue < BLEED_DURATION_MS) {
                withFrameMillis { now ->
                    state.time.floatValue = min((now - startedAt).toFloat(), BLEED_DURATION_MS)
                }
            }
            state.time.floatValue = 0f
            delay(BLEED_REST_MS)
        }
    }
    return state
}

/**
 * Standalone reusable blood drip overlay along the bottom edge of a container or top bar.
 * Renders without consuming pointer events and collapses cleanly when Blood Effects are disabled.
 */
@Composable
fun BloodDripEffect(
    modifier: Modifier = Modifier,
    seed: Float = 2.4f,
    cellWidth: Dp = 28.dp,
    maxDripLength: Dp = 20.dp,
    fillBody: Boolean = false,
    fresh: Boolean = false,
    showHighlights: Boolean = true,
    showDrops: Boolean = true,
    topColor: Color = BloodPalette.Bright,
    midColor: Color = BloodPalette.Accent,
    bottomColor: Color = BloodPalette.Primary,
) {
    if (!rememberBloodVisualsEnabled()) return
    val state = rememberBloodDripState(seed = seed, fresh = fresh)
    val lowMemory = isLowMemoryAndroidDevice
    Spacer(
        modifier =
            modifier.drawWithCache {
                val renderer = BloodMeltRenderer(state, topColor, midColor, bottomColor)
                val cellPx = cellWidth.toPx()
                val maxLongPx = maxDripLength.toPx()
                onDrawBehind {
                    val baseY = if (fillBody) size.height * bloodSoft(min(1f, state.grown.value * 1.7f)) else 0f
                    renderer.begin()
                    renderer.fill.moveTo(0f, 0f)
                    renderer.fill.lineTo(size.width, 0f)
                    renderer.fill.lineTo(size.width, baseY)
                    renderer.traceEdge(
                        scope = this,
                        left = 0f,
                        right = size.width,
                        cell = cellPx,
                        maxLength = maxLongPx,
                        baseY = baseY,
                        showHighlights = showHighlights && !lowMemory,
                        showDrops = showDrops && !lowMemory,
                    )
                    renderer.fill.close()
                    renderer.draw(
                        scope = this,
                        top = 0f,
                        bottom = baseY + maxLongPx,
                        alpha = 1f,
                    )
                }
            },
    )
}

/**
 * Draws thick melting liquid blood covering the receiver and dripping organically
 * past its bottom edge by up to [maxDripLength].
 */
fun Modifier.bloodMeltOver(
    state: BloodDripState,
    cellWidth: Dp = 28.dp,
    maxDripLength: Dp = 18.dp,
    enabled: Boolean = true,
    fillBody: Boolean = true,
    alpha: Float = 1f,
    showHighlights: Boolean = true,
    showDrops: Boolean = true,
    topColor: Color = BloodPalette.Primary,
    midColor: Color = BloodPalette.Accent,
    bottomColor: Color = BloodPalette.DeepBlood,
): Modifier {
    if (!enabled) return this
    val lowMemory = isLowMemoryAndroidDevice
    return drawWithCache {
        val renderer = BloodMeltRenderer(state, topColor, midColor, bottomColor)
        val cellPx = cellWidth.toPx()
        val maxLongPx = maxDripLength.toPx()
        onDrawBehind {
            val baseY = if (fillBody) size.height * bloodSoft(min(1f, state.grown.value * 1.7f)) else size.height
            renderer.begin()
            renderer.fill.moveTo(0f, 0f)
            renderer.fill.lineTo(size.width, 0f)
            renderer.fill.lineTo(size.width, baseY)
            renderer.traceEdge(
                scope = this,
                left = 0f,
                right = size.width,
                cell = cellPx,
                maxLength = maxLongPx,
                baseY = baseY,
                showHighlights = showHighlights && !lowMemory,
                showDrops = showDrops && !lowMemory,
            )
            renderer.fill.close()
            renderer.draw(
                scope = this,
                top = 0f,
                bottom = baseY + maxLongPx,
                alpha = alpha,
            )
        }
    }
}

/** Draws subtle organic dripping blood along a horizontal edge without filling the full surface. */
fun DrawScope.drawBloodEdgeDrips(
    into: Path,
    shine: Path?,
    left: Float,
    right: Float,
    edgeY: Float,
    maxLength: Float,
    count: Int,
    seed: Float,
    timeMs: Float,
    color: Color = BloodPalette.Accent,
    highlightAlpha: Float = 0.34f,
    drops: Boolean = true,
) {
    if (count <= 0 || right <= left || maxLength <= 0f) return
    val span = right - left
    into.rewind()
    shine?.rewind()
    for (i in 0 until count) {
        val frac = (i + 0.25f + 0.5f * bloodChance(i, seed)) / count
        val x = left + frac * span
        val half = (span / (count * 6.5f)).coerceIn(1.2.dp.toPx(), 4.2.dp.toPx()) * (0.72f + 0.55f * bloodChance(i, seed + 1f))
        val baseLength = maxLength * (0.28f + 0.72f * bloodChance(i, seed + 5f))
        val beginMs = 1300f * bloodChance(i, seed + 7f)
        val swellFactor = 0.78f + 0.32f * bloodSwell(timeMs, beginMs)
        val tipY = edgeY + baseLength * swellFactor
        appendBloodDrip(into, x, edgeY - half * 0.5f, tipY, half, flare = 1.25f)
        if (shine != null && baseLength * swellFactor > half * 1.4f) {
            appendBloodDrip(
                path = shine,
                x = x - half * 0.38f,
                fromY = edgeY,
                toY = tipY - half * 0.22f,
                half = half * 0.18f,
            )
        }
        if (drops && i % 2 == 0) {
            drawGravityDrop(
                into = into,
                x = x,
                fromY = tipY,
                half = half * 0.78f,
                fall = bloodPart(timeMs, beginMs + 750f, beginMs + 1900f),
            )
        }
    }
    drawPath(into, color)
    if (shine != null) {
        drawPath(shine, BloodPalette.Shine, alpha = highlightAlpha)
    }
}

private class BloodMeltRenderer(
    private val state: BloodDripState,
    private val topColor: Color,
    private val midColor: Color,
    private val bottomColor: Color,
) {
    val fill = Path()
    private val shine = Path()
    private val drops = Path()

    fun begin() {
        fill.rewind()
        shine.rewind()
        drops.rewind()
    }

    fun draw(
        scope: DrawScope,
        top: Float,
        bottom: Float,
        alpha: Float,
    ) = with(scope) {
        val brush = Brush.verticalGradient(listOf(topColor, midColor, bottomColor), startY = top, endY = bottom)
        drawPath(fill, brush, alpha = alpha)
        drawPath(drops, midColor, alpha = alpha)
        drawPath(shine, BloodPalette.Shine, alpha = 0.36f * alpha)
    }

    /** Traces right-to-left drips of varied lengths with soft cubic hollows between them. */
    fun traceEdge(
        scope: DrawScope,
        left: Float,
        right: Float,
        cell: Float,
        maxLength: Float,
        baseY: Float,
        showHighlights: Boolean,
        showDrops: Boolean,
    ) {
        val count = ((right - left) / cell).roundToInt().coerceAtLeast(2)
        val step = (right - left) / count
        var cursorX = right
        for (i in count - 1 downTo 0) {
            val seed = state.seed + 30f
            val half = step * (0.18f + 0.14f * bloodChance(i, seed))
            val middle = left + (i + 0.5f + 0.22f * (bloodChance(i, seed + 1f) - 0.5f)) * step
            appendHollow(cursorX, middle + half, baseY)
            cursorX = middle - half
            appendEdgeDrip(scope, i, middle, half, maxLength, baseY, showHighlights, showDrops)
        }
        appendHollow(cursorX, left, baseY)
    }

    private fun appendHollow(
        fromX: Float,
        toX: Float,
        baseY: Float,
    ) {
        val gap = (fromX - toX).coerceAtLeast(0f)
        fill.cubicTo(
            fromX - gap * 0.08f,
            baseY - gap * 0.52f,
            toX + gap * 0.08f,
            baseY - gap * 0.52f,
            toX,
            baseY,
        )
    }

    private fun appendEdgeDrip(
        scope: DrawScope,
        index: Int,
        middleX: Float,
        half: Float,
        maxLength: Float,
        baseY: Float,
        showHighlights: Boolean,
        showDrops: Boolean,
    ) {
        val seed = state.seed + 40f
        val beginMs = 1300f * bloodChance(index, seed + 7f)
        val magnitude = bloodChance(index, seed + 2f)
        val grown = bloodSoft(bloodPart(state.grown.value, 0.35f + 0.3f * bloodChance(index, seed + 3f), 1f))
        val reach = maxLength * (0.14f + 0.86f * magnitude * magnitude) * grown * (0.8f + 0.2f * bloodSwell(state.time.floatValue, beginMs))
        val turnY = baseY + reach

        fill.lineTo(middleX + half, turnY)
        fill.cubicTo(
            middleX + half,
            turnY + half * 1.333f,
            middleX - half,
            turnY + half * 1.333f,
            middleX - half,
            turnY,
        )
        fill.lineTo(middleX - half, baseY)

        if (showHighlights && reach > half) {
            appendBloodDrip(
                path = shine,
                x = middleX - half * 0.4f,
                fromY = baseY - half * 0.25f,
                toY = turnY + half * 0.1f,
                half = half * 0.17f,
            )
        }
        if (showDrops && index % 4 == 1) {
            with(scope) {
                drawGravityDrop(
                    into = drops,
                    x = middleX,
                    fromY = turnY + half,
                    half = half * 0.52f,
                    fall = bloodPart(state.time.floatValue, beginMs + 750f, beginMs + 1900f),
                )
            }
        }
    }
}

private fun DrawScope.drawGravityDrop(
    into: Path,
    x: Float,
    fromY: Float,
    half: Float,
    fall: Float,
) {
    if (fall <= 0f || fall >= 1f) return
    val y = fromY + fall * fall * 30.dp.toPx()
    val radius = half * (1f - bloodSoft(bloodPart(fall, 0.55f, 1f)))
    appendBloodDrip(into, x, y - radius * (2f + 4f * fall), y + radius, radius)
}

/**
 * Appends one organic drip of blood from [fromY] to its rounded bead tip at [toY].
 * Supports both downward and upward orientations; [flare] widens the root where it meets a surface.
 * Always wound clockwise so overlapping runs and sheets union cleanly.
 */
internal fun appendBloodDrip(
    path: Path,
    x: Float,
    fromY: Float,
    toY: Float,
    half: Float,
    flare: Float = 1f,
) {
    val way = sign(toY - fromY)
    if (way == 0f || half <= 0f) return
    val s = way * half
    val neck = s * 0.58f
    val bead = s * 0.84f
    val turn = toY - bead
    val bend = (toY - fromY) * 0.35f
    path.moveTo(x - s * flare, fromY)
    path.lineTo(x + s * flare, fromY)
    path.cubicTo(x + neck, fromY + bend, x + neck, turn - bend, x + bead, turn)
    path.cubicTo(x + bead, turn + bead * 1.333f, x - bead, turn + bead * 1.333f, x - bead, turn)
    path.cubicTo(x - neck, turn - bend, x - neck, fromY + bend, x - s * flare, fromY)
    path.close()
}

internal fun bloodChance(
    index: Int,
    seed: Float,
): Float {
    val n = sin(index * 12.9898f + seed * 78.233f) * 437.585f
    return n - floor(n)
}

internal fun bloodPart(
    at: Float,
    from: Float,
    to: Float,
): Float = ((at - from) / (to - from)).coerceIn(0f, 1f)

internal fun bloodSoft(q: Float): Float = q * q * (3f - 2f * q)

private fun bloodSwell(
    timeMs: Float,
    beginMs: Float,
): Float = bloodSoft(bloodPart(timeMs, beginMs, beginMs + 900f)) * (1f - bloodSoft(bloodPart(timeMs, beginMs + 950f, beginMs + 2000f)))
