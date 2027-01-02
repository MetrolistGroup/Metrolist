/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 *
 * Blood plate and splash droplet effects adapted from BloodyTube (MIT License):
 * Copyright (c) 2026 Gustavo Quadri, harshabuddala
 * See shared/src/commonMain/composeResources/files/licenses/bloodytube/LICENSE
 */

package com.metrolist.shared.ui.components.blood

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private const val SPLASH_DURATION_MS = 520f

/**
 * Draws radial droplets thrown outward from [origin] that arc downward under gravity and shrink.
 */
internal fun DrawScope.drawBloodSplashDrops(
    origin: Offset,
    ageMs: Float,
    lifeMs: Float,
    reachPx: Float,
    beadPx: Float,
    count: Int,
    alpha: Float = 1f,
    color: Color = BloodPalette.Bright,
) {
    val q = ageMs / lifeMs
    if (q <= 0f || q >= 1f) return
    val t = ageMs / 1000f
    for (k in 0 until count) {
        val angle = (k + bloodChance(k, 2.3f)) / count * 2f * PI.toFloat()
        val speed = reachPx * (0.7f + 1.4f * bloodChance(k, 3.3f))
        val vx = cos(angle) * speed
        val vy = sin(angle) * speed - reachPx * 0.5f
        val gravity = reachPx * 3f
        val pos = Offset(origin.x + vx * t, origin.y + vy * t + gravity * t * t / 2f)
        val radius = beadPx * (1f - q * 0.7f) * (0.6f + 0.8f * bloodChance(k, 4.3f))
        val dropAlpha = alpha * (1f - q * q)
        drawLine(
            color = color,
            start = Offset(pos.x - vx * 0.03f, pos.y - (vy + gravity * t) * 0.03f),
            end = pos,
            strokeWidth = radius * 0.9f,
            cap = StrokeCap.Round,
            alpha = dropAlpha,
        )
        drawCircle(color = color, radius = radius, center = pos, alpha = dropAlpha)
    }
}

/**
 * Renders a rounded blood plate with a dried-blood top hem, glossy bottom drip runs,
 * and a brief splash burst when [selected] transitions to true.
 */
@Composable
fun Modifier.bloodActiveIndicator(
    selected: Boolean,
    seed: Float = 3.2f,
    dripLength: Dp = 8.dp,
    splashOnSelect: Boolean = true,
): Modifier {
    val visualsEnabled = rememberBloodVisualsEnabled()
    val animated = rememberBloodDripEnabled()
    if (!visualsEnabled || !selected) return this

    val state = rememberBloodDripState(seed = seed, moves = animated)
    val splash = remember { Animatable(SPLASH_DURATION_MS) }
    val previouslySelected = remember { booleanArrayOf(selected) }

    LaunchedEffect(selected, animated, splashOnSelect) {
        val wasSelected = previouslySelected[0]
        previouslySelected[0] = selected
        if (selected && !wasSelected && animated && splashOnSelect) {
            splash.snapTo(0f)
            splash.animateTo(SPLASH_DURATION_MS, tween(SPLASH_DURATION_MS.toInt(), easing = LinearEasing))
        }
    }

    return drawWithCache {
        val corner = size.height / 2f
        val plate =
            Path().apply {
                addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(corner)))
            }
        val hem = buildDriedTopHem(size.width, size.height, corner, seed)
        val runs = Path()
        val shine = Path()
        val dripPx = dripLength.toPx()
        val lanes = (size.width / 18.dp.toPx()).roundToInt().coerceIn(2, 5)
        val plateBrush =
            Brush.verticalGradient(
                listOf(BloodPalette.Accent, BloodPalette.Primary, BloodPalette.DeepBlood),
                startY = 0f,
                endY = size.height + dripPx,
            )

        onDrawBehind {
            drawBloodEdgeDrips(
                into = runs,
                shine = shine,
                left = corner * 0.45f,
                right = size.width - corner * 0.45f,
                edgeY = size.height - 2.dp.toPx(),
                maxLength = dripPx,
                count = lanes,
                seed = seed,
                timeMs = state.time.floatValue,
                color = BloodPalette.Primary,
                drops = animated,
            )
            drawPath(plate, plateBrush)
            drawPath(hem, BloodPalette.DriedHem)
            if (animated) {
                drawBloodSplashDrops(
                    origin = Offset(size.width / 2f, size.height / 2f),
                    ageMs = splash.value,
                    lifeMs = SPLASH_DURATION_MS,
                    reachPx = 95.dp.toPx(),
                    beadPx = 2.dp.toPx(),
                    count = 10,
                )
            }
        }
    }
}

/**
 * Adds subtle organic blood drips hanging from the lower edge of primary buttons and FABs
 * without covering icons or labels.
 */
@Composable
fun Modifier.bloodAccentDrips(
    seed: Float = 5.1f,
    dripLength: Dp = 7.dp,
    count: Int = 3,
    enabled: Boolean = true,
    color: Color = BloodPalette.Primary,
): Modifier {
    val visualsEnabled = rememberBloodVisualsEnabled()
    if (!enabled || !visualsEnabled) return this
    val state = rememberBloodDripState(seed = seed)
    return drawWithCache {
        val runs = Path()
        val shine = Path()
        val inset = (size.width * 0.16f).coerceAtMost(size.height * 0.3f)
        val dripPx = dripLength.toPx()
        onDrawBehind {
            drawBloodEdgeDrips(
                into = runs,
                shine = shine,
                left = inset,
                right = size.width - inset,
                edgeY = size.height - 2.dp.toPx(),
                maxLength = dripPx,
                count = count,
                seed = seed,
                timeMs = state.time.floatValue,
                color = color,
                drops = false,
            )
        }
    }
}

/** Builds a dark dried-blood hem hugging the rounded top edge of a plate or mark. */
internal fun buildDriedTopHem(
    wide: Float,
    tall: Float,
    round: Float,
    seed: Float,
): Path {
    fun cornerOffset(x: Float): Float {
        val d = max(round - x, x - (wide - round))
        return if (d <= 0f) 0f else round - sqrt(max(round * round - d * d, 0f))
    }

    val steps = 24
    return Path().apply {
        moveTo(0f, cornerOffset(0f))
        for (k in 1..steps) {
            val x = wide * k / steps
            lineTo(x, cornerOffset(x))
        }
        for (k in steps downTo 0) {
            val x = wide * k / steps
            val near = (minOf(x, wide - x) / (tall * 0.2f)).coerceIn(0f, 1f)
            lineTo(x, cornerOffset(x) + near * tall * (0.05f + 0.035f * sin(x / max(tall, 1f) * 9f + seed)))
        }
        close()
        appendBloodDrip(this, wide * 0.22f, cornerOffset(wide * 0.22f) + tall * 0.02f, tall * 0.3f, tall * 0.03f)
        appendBloodDrip(this, wide * 0.78f, cornerOffset(wide * 0.78f) + tall * 0.02f, tall * 0.23f, tall * 0.026f)
    }
}
