/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 *
 * Blood pour-and-drain crossing transition adapted from BloodyTube (MIT License):
 * Copyright (c) 2026 Gustavo Quadri, harshabuddala
 * See shared/src/commonMain/composeResources/files/licenses/bloodytube/LICENSE
 */

package com.metrolist.shared.ui.components.blood

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.theme.rememberReducedMotion
import com.metrolist.shared.utils.isLowMemoryAndroidDevice
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin

private const val POUR_MS = 200f
private const val EMBLEM_AT_MS = 140f
private const val DRAIN_AT_MS = 460f
private const val DRAINED_MS = 760f
private const val CROSS_LONG_MS = 880f
private const val CALM_IN_MS = 45f
private const val CALM_LONG_MS = 140f
private const val MAX_FRAME_STEP_MS = 34f

private enum class CrossingKind { Pour, Calm, None }

private class CrossingRun(
    val kind: CrossingKind,
) {
    var ageMs by mutableFloatStateOf(if (kind == CrossingKind.Pour) 40f else 0f)
    var covered by mutableStateOf(kind == CrossingKind.Pour)
    val durationMs = if (kind == CrossingKind.Pour) CROSS_LONG_MS else CALM_LONG_MS

    fun step(deltaMs: Float) {
        ageMs =
            if (kind == CrossingKind.Pour && ageMs < POUR_MS) {
                (ageMs + deltaMs).coerceAtMost(POUR_MS)
            } else {
                ageMs + deltaMs.coerceAtMost(MAX_FRAME_STEP_MS)
            }
        covered = kind == CrossingKind.Pour && ageMs in POUR_MS..DRAIN_AT_MS
    }
}

/**
 * Full-screen liquid blood transition overlay triggered when [transitionKey] changes
 * (for example across top-level tabs). Falls back to a brief fade when Blood Effects are
 * disabled, reduced motion is active, or on low-memory devices.
 */
@Composable
fun BloodCrossingOverlay(
    transitionKey: Any?,
    modifier: Modifier = Modifier,
) {
    val visualsEnabled = Settings.shared.bloodEffectsEnabled
    val reducedMotion = rememberReducedMotion()
    val lowMemory = isLowMemoryAndroidDevice
    val initialKey = remember { arrayOf(transitionKey) }
    var activeKey by remember { mutableStateOf<Any?>(null) }

    LaunchedEffect(transitionKey) {
        if (transitionKey != initialKey[0]) {
            initialKey[0] = transitionKey
            activeKey = transitionKey
        }
    }

    val currentKey = activeKey ?: return
    val kind =
        remember(currentKey, visualsEnabled, reducedMotion, lowMemory) {
            when {
                !visualsEnabled -> CrossingKind.None
                reducedMotion || lowMemory -> CrossingKind.Calm
                else -> CrossingKind.Pour
            }
        }
    if (kind == CrossingKind.None) {
        LaunchedEffect(currentKey) { activeKey = null }
        return
    }

    val run = remember(currentKey, kind) { CrossingRun(kind) }
    LaunchedEffect(currentKey, kind) {
        try {
            var lastNanos = withFrameNanos { it }
            while (run.ageMs < run.durationMs) {
                withFrameNanos { nowNanos ->
                    run.step((nowNanos - lastNanos) / 1_000_000f)
                    lastNanos = nowNanos
                }
            }
        } finally {
            activeKey = null
        }
    }

    Box(modifier.fillMaxSize()) {
        Spacer(
            Modifier
                .fillMaxSize()
                .drawWithCache {
                    val scene = CrossingScene(size, density)
                    onDrawBehind {
                        when (run.kind) {
                            CrossingKind.Pour -> drawPourCrossing(scene, run.ageMs)
                            CrossingKind.Calm -> drawCalmFade(run.ageMs)
                            CrossingKind.None -> Unit
                        }
                    }
                },
        )
        if (run.covered) {
            Box(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent().changes.forEach { it.consume() }
                        }
                    }
                },
            )
        }
    }
}

private class CrossingScene(
    val size: Size,
    val dp: Float,
) {
    val mid = Offset(size.width / 2f, size.height / 2f)
    val pour = BloodSheet(size, dp, 3.1f)
    val drain = BloodSheet(size, dp, 7.5f)
    val brush =
        Brush.verticalGradient(
            listOf(BloodPalette.Accent, BloodPalette.Primary, BloodPalette.DeepBlood, BloodPalette.Dark),
            startY = 0f,
            endY = size.height,
        )
    val splat =
        Path().apply {
            val radius = min(size.minDimension * 0.14f, 68f * dp)
            appendSplat(this, mid.x, mid.y, radius, 4.2f)
            for (i in 0 until 4) {
                appendBloodDrip(
                    path = this,
                    x = mid.x + radius * (-0.42f + 0.27f * i),
                    fromY = mid.y + radius * 0.35f,
                    toY = mid.y + radius * (0.95f + 0.6f * bloodChance(i, 2.9f)),
                    half = radius * (0.04f + 0.035f * bloodChance(i, 6.7f)),
                    flare = 2f,
                )
            }
        }
    val stains =
        Path().apply {
            for (i in 0 until 7) {
                val x = size.width * (i + 0.15f + 0.7f * bloodChance(i, 1.4f)) / 7f
                val y = size.height * (0.12f + ((i * 0.618f + 0.3f) % 1f) * 0.7f)
                val r = (7f + 15f * bloodChance(i, 8.8f)) * dp
                appendSplat(this, x, y, r, i + 11f)
                appendBloodDrip(this, x, y, y + r * (1.8f + 2.6f * bloodChance(i, 2.9f)), r * 0.2f)
            }
        }
    val moving = Path()
}

private class BloodSheet(
    private val size: Size,
    dp: Float,
    private val seed: Float,
) {
    private val points = 56
    val lanes = (size.width / (32f * dp)).toInt().coerceIn(8, 24)
    val x = FloatArray(lanes) { (it + 0.5f + (bloodChance(it, seed + 3f) - 0.5f) * 0.6f) * size.width / lanes }
    val wide = FloatArray(lanes) { size.width / lanes * (0.34f + 0.46f * bloodChance(it, seed)) }
    private val lag = FloatArray(lanes) { bloodChance(it, seed + 9f) * 0.45f }
    private val pull =
        FloatArray((points + 1) * lanes) { idx ->
            val i = idx % lanes
            val d = (across(idx / lanes) - x[i]) / wide[i]
            exp(-d * d * 1.6f)
        }
    private val edge = FloatArray(points + 1)
    val tip = FloatArray(lanes)
    private val spare = size.height * 0.05f + 40f * dp
    var brim = 0f
        private set

    private fun across(k: Int) = size.width * k / points

    private fun fallen(
        t: Float,
        lagValue: Float,
    ): Float {
        val q = (t * 1.65f - lagValue * 0.65f).coerceIn(0f, 1f)
        return q * q * (1.9f - 0.9f * q) * (size.height + spare * 2f) - spare
    }

    private fun shape(
        t: Float,
        brimLag: Float,
        laneLag: Float,
        way: Float,
    ) {
        brim = fallen(t, brimLag)
        for (i in 0 until lanes) {
            val longest = size.height * (0.1f + 0.24f * bloodChance(i, seed + 6f))
            tip[i] = fallen(t, laneLag + lag[i]).coerceIn(brim - longest, brim + longest)
        }
        val sway = 4f * t * (1f - t) * size.height * 0.05f
        for (k in 0..points) {
            val base = brim + sin(k.toFloat() / points * 8.2f + seed) * sway
            var bulge = 0f
            for (i in 0 until lanes) {
                bulge += pull[k * lanes + i] * ((tip[i] - base) * way * 0.5f).coerceIn(0f, wide[i] * 0.8f)
            }
            edge[k] = base + bulge * way
        }
    }

    private fun near(i: Int) = edge[(x[i] / size.width * points).toInt().coerceIn(0, points)]

    fun pour(
        path: Path,
        t: Float,
    ) {
        shape(t, 0.5f, 0f, 1f)
        path.rewind()
        path.moveTo(-spare, -spare * 2f)
        path.lineTo(size.width + spare, -spare * 2f)
        path.lineTo(size.width + spare, edge[points])
        path.lineTo(size.width, edge[points])
        for (k in points downTo 1) {
            path.quadraticTo(across(k), edge[k], (across(k) + across(k - 1)) / 2f, (edge[k] + edge[k - 1]) / 2f)
        }
        path.lineTo(-spare, edge[0])
        path.close()
        for (i in 0 until lanes) {
            val edgeY = near(i)
            if (tip[i] > edgeY) appendBloodDrip(path, x[i], edgeY - wide[i] * 0.5f, tip[i], wide[i] * 0.42f, 1.5f)
        }
    }

    fun drain(
        path: Path,
        t: Float,
    ) {
        shape(t, 0.3f, 0.5f, -1f)
        path.rewind()
        path.moveTo(-spare, edge[0])
        path.lineTo(0f, edge[0])
        for (k in 0 until points) {
            path.quadraticTo(across(k), edge[k], (across(k) + across(k + 1)) / 2f, (edge[k] + edge[k + 1]) / 2f)
        }
        path.lineTo(size.width + spare, edge[points])
        path.lineTo(size.width + spare, size.height + spare * 2f)
        path.lineTo(-spare, size.height + spare * 2f)
        path.close()
        for (i in 0 until lanes) {
            val edgeY = near(i)
            if (tip[i] < edgeY) appendBloodDrip(path, x[i], edgeY + wide[i] * 0.4f, tip[i], wide[i] * 0.3f, 2f)
        }
    }
}

private fun appendSplat(
    path: Path,
    cx: Float,
    cy: Float,
    radius: Float,
    seed: Float,
) {
    val points = 60
    val fingers = 11
    val turn = 2f * PI.toFloat()
    val angles = FloatArray(fingers) { turn * (it + 0.7f * bloodChance(it, seed)) / fingers }
    val widths = FloatArray(fingers) { 0.12f + 0.12f * bloodChance(it, seed + 2f) }
    val heights = FloatArray(fingers) { 0.3f * bloodChance(it, seed + 1f) * bloodChance(it, seed + 6f) }

    fun reach(angle: Float): Float {
        var far = 0.7f + 0.04f * sin(angle * 3f + seed)
        for (j in 0 until fingers) {
            val off = angle - angles[j]
            val d = (off - turn * round(off / turn)) / widths[j]
            far += exp(-d * d) * heights[j]
        }
        return far * radius
    }

    val rim = FloatArray(points) { reach(turn * it / points) }
    fun px(k: Int) = cx + cos(turn * k / points) * rim[k % points]
    fun py(k: Int) = cy + sin(turn * k / points) * rim[k % points]

    path.moveTo((px(0) + px(1)) / 2f, (py(0) + py(1)) / 2f)
    for (k in 1..points) {
        path.quadraticTo(px(k), py(k), (px(k) + px(k + 1)) / 2f, (py(k) + py(k + 1)) / 2f)
    }
    path.close()
    for (j in 0 until fingers step 2) {
        val angle = angles[j]
        val far = radius * (1.06f + 0.34f * bloodChance(j, seed + 3f))
        val dropR = radius * (0.025f + 0.05f * bloodChance(j, seed + 4f))
        path.addOval(Rect(Offset(cx + cos(angle) * far, cy + sin(angle) * far), dropR), Path.Direction.Clockwise)
    }
}

private fun DrawScope.drawPourCrossing(
    scene: CrossingScene,
    ageMs: Float,
) {
    val drainProgress = bloodPart(ageMs, DRAIN_AT_MS, DRAINED_MS)
    if (drainProgress > 0f) {
        drawPath(
            path = scene.stains,
            color = BloodPalette.Primary,
            alpha = 0.8f * (1f - bloodSoft(bloodPart(ageMs, DRAINED_MS - 100f, CROSS_LONG_MS))),
        )
    }
    if (drainProgress >= 1f) return
    when {
        ageMs < POUR_MS -> {
            scene.pour.pour(scene.moving, ageMs / POUR_MS)
            translate(top = 3f * scene.dp) { drawPath(scene.moving, BloodPalette.Bright) }
            drawPath(scene.moving, scene.brush)
            val sheet = scene.pour
            for (i in 0 until sheet.lanes) {
                val w = sheet.wide[i]
                val x = sheet.x[i] - w * 0.14f
                val y = sheet.tip[i]
                if (y > sheet.brim + w) {
                    drawLine(
                        color = BloodPalette.Shine,
                        start = Offset(x, y - w * 0.95f),
                        end = Offset(x, y - w * 0.4f),
                        strokeWidth = w * 0.09f,
                        cap = StrokeCap.Round,
                        alpha = 0.72f,
                    )
                }
            }
        }

        drainProgress > 0f -> {
            scene.drain.drain(scene.moving, drainProgress)
            translate(top = -3f * scene.dp) { drawPath(scene.moving, BloodPalette.Bright) }
            drawPath(scene.moving, scene.brush)
        }

        else -> {
            drawRect(scene.brush)
        }
    }

    val floor = if (ageMs < POUR_MS) scene.pour.brim else size.height
    val roof = if (drainProgress > 0f) scene.drain.brim else 0f
    for (i in 0 until scene.pour.lanes step 2) {
        val at = (ageMs * (0.0005f + 0.0004f * bloodChance(i, 1.7f)) + bloodChance(i, 5f)) % 1f
        val low = min(at * size.height * 1.25f, floor - scene.pour.wide[i])
        val high = max(low - size.height * 0.14f, roof + scene.pour.wide[i])
        if (low - high < 12f * scene.dp) continue
        drawLine(
            color = BloodPalette.Bright,
            start = Offset(scene.pour.x[i], high),
            end = Offset(scene.pour.x[i], low),
            strokeWidth = scene.pour.wide[i] * 0.3f,
            cap = StrokeCap.Round,
            alpha = 0.2f,
        )
    }

    if (ageMs > EMBLEM_AT_MS) {
        val seen = bloodPart(ageMs, EMBLEM_AT_MS, EMBLEM_AT_MS + 70f) * (1f - bloodSoft(bloodPart(drainProgress, 0.05f, 0.42f)))
        if (seen > 0f) {
            translate(top = drainProgress * drainProgress * size.height * 0.28f) {
                val p = bloodPart(ageMs, EMBLEM_AT_MS, EMBLEM_AT_MS + 240f) - 1f
                val settle = 1f + 2.4f * p * p * p + 1.4f * p * p
                scale(0.6f + 0.4f * settle, scene.mid) {
                    drawPath(scene.splat, BloodPalette.Clot, alpha = seen * 0.85f)
                }
                drawBloodSplashDrops(
                    origin = scene.mid,
                    ageMs = ageMs - EMBLEM_AT_MS,
                    lifeMs = 560f,
                    reachPx = min(size.minDimension * 0.45f, 210f * scene.dp),
                    beadPx = 3.2f * scene.dp,
                    count = 16,
                    alpha = seen,
                )
            }
        }
    }
}

private fun DrawScope.drawCalmFade(ageMs: Float) {
    val alpha = bloodPart(ageMs, 0f, CALM_IN_MS) * (1f - bloodPart(ageMs, CALM_IN_MS, CALM_LONG_MS))
    drawRect(BloodPalette.Background, alpha = alpha * 0.72f)
}
