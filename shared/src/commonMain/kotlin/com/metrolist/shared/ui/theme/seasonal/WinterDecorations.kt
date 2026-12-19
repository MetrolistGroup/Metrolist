package com.metrolist.shared.ui.theme.seasonal

import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotateRad
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.shared.ui.components.LocalDecorativeAnimationInterval
import com.metrolist.shared.ui.components.LocalVisualWorkActive
import com.metrolist.shared.ui.components.playbackAnimationOrigin
import com.metrolist.shared.ui.components.withPlaybackAnimationFrame
import com.metrolist.shared.ui.navigation.LocalContentObscured
import com.metrolist.shared.ui.navigation.LocalRootContentActive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

internal object SeasonalSessionSeed {
    val value: Int = Random.nextInt()
}

private const val TWO_PI = 2f * PI.toFloat()
private const val PILE_MAX_HEIGHT_DP = 10.5f

private const val SHAPE_SOFT = 0
private const val SHAPE_CRYSTAL = 1

private fun smoothStep(value: Float): Float {
    val t = value.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private class SnowLayer(
    count: Int,
    minSizeDp: Float,
    maxSizeDp: Float,
    minDurationSec: Float,
    maxDurationSec: Float,
    minAlpha: Float,
    maxAlpha: Float,
    minSwayDp: Float,
    maxSwayDp: Float,
    crystalRatio: Float,
    rng: Random,
) {
    val xFraction = FloatArray(count)
    val sizeDp = FloatArray(count)
    val durationSec = FloatArray(count)
    val cycleOffset = FloatArray(count)
    val alpha = FloatArray(count)
    val swayDp = FloatArray(count)
    val swayHz = FloatArray(count)
    val phase = FloatArray(count)
    val shape = IntArray(count)
    val spin = FloatArray(count)
    val spinSpeed = FloatArray(count)
    val windFactor = FloatArray(count)

    init {
        for (i in 0 until count) {
            xFraction[i] = rng.nextFloat()
            sizeDp[i] = minSizeDp + (maxSizeDp - minSizeDp) * rng.nextFloat()
            durationSec[i] = minDurationSec + (maxDurationSec - minDurationSec) * rng.nextFloat()
            cycleOffset[i] = rng.nextFloat()
            alpha[i] = minAlpha + (maxAlpha - minAlpha) * rng.nextFloat()
            swayDp[i] = minSwayDp + (maxSwayDp - minSwayDp) * rng.nextFloat()
            swayHz[i] = 0.06f + 0.10f * rng.nextFloat()
            phase[i] = rng.nextFloat() * TWO_PI
            shape[i] = if (rng.nextFloat() < crystalRatio) SHAPE_CRYSTAL else SHAPE_SOFT
            spin[i] = rng.nextFloat() * TWO_PI
            spinSpeed[i] = (if (rng.nextBoolean()) 1f else -1f) * (0.08f + 0.22f * rng.nextFloat())
            windFactor[i] = 0.5f + 0.8f * rng.nextFloat()
        }
    }
}

private class StyleSpec(
    val densityScale: Float,
    val speedScale: Float,
    val windStrength: Float,
    val crystalRatio: Float,
)

private val gentleSpec =
    StyleSpec(
        densityScale = 0.62f,
        speedScale = 0.72f,
        windStrength = 0.45f,
        crystalRatio = 0.08f,
    )

private const val CLUMP_VARIANT_COUNT = 8

private fun buildClumpPath(seed: Int): Path {
    val rng = Random(seed)
    val vertices = 9 + rng.nextInt(5)
    val p1 = rng.nextFloat() * TWO_PI
    val p2 = rng.nextFloat() * TWO_PI
    val stretchX = 0.85f + rng.nextFloat() * 0.30f
    val stretchY = 0.85f + rng.nextFloat() * 0.30f
    val path = Path()
    for (i in 0 until vertices) {
        val angle = (i.toFloat() / vertices) * TWO_PI
        val rough =
            0.78f +
                0.20f * sin(angle * 3f + p1) +
                0.15f * cos(angle * 5f + p2) +
                (rng.nextFloat() - 0.5f) * 0.24f
        val r = rough.coerceIn(0.55f, 1.18f)
        val x = cos(angle) * r * stretchX
        val y = sin(angle) * r * stretchY
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    return path
}

private class SnowfallState(
    seed: Int,
    private val spec: StyleSpec,
) {
    private val rng = Random(seed)
    private fun scaled(count: Int): Int = (count * spec.densityScale).toInt().coerceAtLeast(5)

    val clumpPaths: Array<Path> = Array(CLUMP_VARIANT_COUNT) { idx -> buildClumpPath(seed xor (idx * 0x9E37)) }

    val far =
        SnowLayer(
            scaled(36), 2.2f, 3.2f,
            26f / spec.speedScale, 42f / spec.speedScale,
            0.24f, 0.42f, 4f, 9f, spec.crystalRatio * 0.4f, rng,
        )
    val mid =
        SnowLayer(
            scaled(24), 3.2f, 4.5f,
            18f / spec.speedScale, 28f / spec.speedScale,
            0.42f, 0.62f, 6f, 12f, spec.crystalRatio, rng,
        )
    val near =
        SnowLayer(
            scaled(11), 4.6f, 6.0f,
            12f / spec.speedScale, 20f / spec.speedScale,
            0.58f, 0.78f, 9f, 16f, spec.crystalRatio * 1.1f, rng,
        )
}

private fun DrawScope.drawFlake(
    shape: Int,
    clumpPath: Path,
    center: Offset,
    radius: Float,
    flakeAlpha: Float,
    spin: Float,
    spinSpeed: Float,
    timeSec: Float,
    color: Color,
    highlight: Color,
) {
    when (shape) {
        SHAPE_CRYSTAL -> {
            val rotation = spin + timeSec * spinSpeed * TWO_PI * 0.30f
            val arm = radius * 1.35f
            val stroke = (radius * 0.28f).coerceAtLeast(0.85f)
            val tickLen = arm * 0.36f
            val branchSpread = PI.toFloat() / 4.2f
            for (k in 0 until 3) {
                val angle = rotation + k * (PI.toFloat() / 3f)
                val cosA = cos(angle)
                val sinA = sin(angle)
                val dx = cosA * arm
                val dy = sinA * arm
                drawLine(
                    color = color.copy(alpha = flakeAlpha * 0.80f),
                    start = Offset(center.x - dx, center.y - dy),
                    end = Offset(center.x + dx, center.y + dy),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
                for (sign in intArrayOf(1, -1)) {
                    val dir = if (sign == 1) angle else angle + PI.toFloat()
                    val anchorX = center.x + cosA * arm * 0.58f * sign
                    val anchorY = center.y + sinA * arm * 0.58f * sign
                    for (side in intArrayOf(1, -1)) {
                        val bAngle = dir + branchSpread * side
                        drawLine(
                            color = color.copy(alpha = flakeAlpha * 0.62f),
                            start = Offset(anchorX, anchorY),
                            end = Offset(anchorX + cos(bAngle) * tickLen, anchorY + sin(bAngle) * tickLen),
                            strokeWidth = (stroke * 0.70f).coerceAtLeast(0.75f),
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
            drawCircle(color = highlight.copy(alpha = flakeAlpha * 0.78f), radius = (radius * 0.28f).coerceAtLeast(0.75f), center = center)
        }
        else -> {
            // Irregular rough snow clump silhouette (zero per-frame Path allocations)
            val rotation = spin + timeSec * spinSpeed * TWO_PI * 0.25f
            translate(left = center.x, top = center.y) {
                rotateRad(radians = rotation, pivot = Offset.Zero) {
                    scale(scaleX = radius * 1.24f, scaleY = radius * 1.24f, pivot = Offset.Zero) {
                        drawPath(path = clumpPath, color = color.copy(alpha = flakeAlpha * 0.20f))
                    }
                    scale(scaleX = radius, scaleY = radius, pivot = Offset.Zero) {
                        drawPath(path = clumpPath, color = color.copy(alpha = flakeAlpha * 0.82f))
                    }
                    scale(scaleX = radius * 0.55f, scaleY = radius * 0.55f, pivot = Offset.Zero) {
                        drawPath(path = clumpPath, color = highlight.copy(alpha = flakeAlpha * 0.45f))
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawSnowLayer(
    layer: SnowLayer,
    clumpPaths: Array<Path>,
    timeSec: Float,
    color: Color,
    highlight: Color,
    windPx: Float,
    bottomLimitY: Float,
    surfaceLift: ((Float) -> Float)? = null,
) {
    val w = size.width
    val floorY = bottomLimitY.coerceIn(0f, size.height)
    for (i in 0 until layer.xFraction.size) {
        val cycle = ((timeSec / layer.durationSec[i]) + layer.cycleOffset[i]) % 1f
        if (cycle < 0f) continue

        val radius = layer.sizeDp[i].dp.toPx() * 0.5f
        val y = -radius * 3f + cycle * (floorY + radius * 3f)
        if (y > floorY) continue
        val sway = sin((timeSec * layer.swayHz[i] + layer.phase[i]) * TWO_PI) * layer.swayDp[i].dp.toPx()
        val margin = radius * 3f
        val span = w + margin * 2f
        val rawX = layer.xFraction[i] * w + windPx * layer.windFactor[i] + sway
        val x = ((rawX + margin) % span + span) % span - margin
        val lift = surfaceLift?.invoke(x) ?: 0f
        val landingY = (floorY - lift).coerceAtLeast(0f)
        if (y >= landingY) continue
        val touchFadePx = radius * 1.8f + 1.5.dp.toPx()
        val edge = smoothStep(cycle / 0.03f) * smoothStep((landingY - y) / touchFadePx)
        if (edge <= 0.01f) continue
        val center = Offset(x, y)
        val flakeAlpha = layer.alpha[i] * edge
        if (flakeAlpha <= 0.01f) continue
        drawFlake(
            shape = layer.shape[i],
            clumpPath = clumpPaths[i % clumpPaths.size],
            center = center,
            radius = radius,
            flakeAlpha = flakeAlpha,
            spin = layer.spin[i],
            spinSpeed = layer.spinSpeed[i],
            timeSec = timeSec,
            color = color,
            highlight = highlight,
        )
    }
}

private class SnowPileLump(
    val center: Float,
    val width: Float,
    val amplitude: Float,
)

private class SnowPileProfile(
    seed: Int,
) {
    private val phase1: Float
    private val phase2: Float
    private val phase3: Float
    private val phase4: Float
    private val lipPhase1: Float
    private val lipPhase2: Float
    private val maxRawHeight: Float
    private val lumps: List<SnowPileLump>

    init {
        val rng = Random(seed xor 0x5F3A)
        phase1 = rng.nextFloat() * TWO_PI
        phase2 = rng.nextFloat() * TWO_PI
        phase3 = rng.nextFloat() * TWO_PI
        phase4 = rng.nextFloat() * TWO_PI
        lipPhase1 = rng.nextFloat() * TWO_PI
        lipPhase2 = rng.nextFloat() * TWO_PI
        val count = 11
        lumps =
            List(count) { i ->
                val c = ((i + 0.5f) / count + (rng.nextFloat() - 0.5f) * 0.08f).coerceIn(0.04f, 0.96f)
                SnowPileLump(
                    center = c,
                    width = 0.045f + rng.nextFloat() * 0.055f,
                    amplitude = 0.22f + rng.nextFloat() * 0.48f,
                )
            }
        var peak = 0.001f
        for (i in 0..200) {
            val v = rawHeightAt(i / 200f)
            if (v > peak) peak = v
        }
        maxRawHeight = peak
    }

    private fun rawHeightAt(t: Float): Float {
        var value = 0.18f + 0.05f * sin(t * 5.3f + phase1)
        for (lump in lumps) {
            val d = (t - lump.center) / lump.width
            value += lump.amplitude * exp(-d * d)
        }
        // Multi-octave roughness for jagged, wind-packed powder silhouette
        val med = 0.075f * sin(t * 37f + phase2) + 0.045f * sin(t * 61f + phase3)
        val fine = 0.032f * sin(t * 119f + phase4) + 0.022f * cos(t * 193f + phase2 * 0.7f)
        val rough = value + med + fine
        val edge = smoothStep(t / 0.045f) * smoothStep((1f - t) / 0.045f)
        return rough.coerceAtLeast(0f) * edge
    }

    fun heightAt(t: Float): Float = (rawHeightAt(t) / maxRawHeight).coerceIn(0f, 1f)

    fun lipDropFractionAt(t: Float): Float {
        val edge = smoothStep(t / 0.06f) * smoothStep((1f - t) / 0.06f)
        val wave =
            0.42f +
                0.26f * sin(t * 19f + lipPhase1) +
                0.18f * cos(t * 43f + lipPhase2) +
                0.14f * sin(t * 89f + phase3)
        return wave.coerceIn(0.05f, 1f) * edge
    }
}

private class CachedSnowPile(
    val profile: SnowPileProfile,
) {
    private var lastWidth = -1f
    private var lastTopY = -1f
    private var lastInset = -1f
    private var lastDensity = -1f
    val fillPath = Path()

    fun pathFor(
        width: Float,
        topY: Float,
        horizontalInset: Float,
        density: Float,
        maxHeightPx: Float,
        maxLipPx: Float,
    ): Path {
        if (
            lastWidth == width &&
            lastTopY == topY &&
            lastInset == horizontalInset &&
            lastDensity == density
        ) {
            return fillPath
        }
        lastWidth = width
        lastTopY = topY
        lastInset = horizontalInset
        lastDensity = density

        val left = horizontalInset
        val right = width - horizontalInset
        val span = (right - left).coerceAtLeast(0f)
        fillPath.reset()
        if (span <= 0f) return fillPath

        val steps = (span / (1.8f * density)).toInt().coerceIn(24, 520)
        for (i in 0..steps) {
            val t = i / steps.toFloat()
            val x = left + span * t
            val y = topY - maxHeightPx * profile.heightAt(t)
            if (i == 0) fillPath.moveTo(x, y) else fillPath.lineTo(x, y)
        }
        // Irregular scalloped underside so the snow drapes onto the bar instead of cutting off flat
        for (i in steps downTo 0) {
            val t = i / steps.toFloat()
            val x = left + span * t
            val y = topY + maxLipPx * profile.lipDropFractionAt(t)
            fillPath.lineTo(x, y)
        }
        fillPath.close()
        return fillPath
    }
}

private fun DrawScope.drawSnowPile(
    topY: Float,
    horizontalInset: Float,
    cache: CachedSnowPile,
    isDark: Boolean,
) {
    val span = size.width - horizontalInset * 2f
    if (span <= 0f) return
    val maxHeight = PILE_MAX_HEIGHT_DP.dp.toPx()
    val maxLip = 3.2.dp.toPx()
    val fill =
        cache.pathFor(
            width = size.width,
            topY = topY,
            horizontalInset = horizontalInset,
            density = density,
            maxHeightPx = maxHeight,
            maxLipPx = maxLip,
        )

    val snowTop = Color(0xFFFFFFFF)
    val snowMid = if (isDark) Color(0xFFEEF5FC) else Color(0xFFF3F8FF)
    val snowBase = if (isDark) Color(0xFFCADBF0) else Color(0xFFBDCEE6)
    val snowMeltEdge = if (isDark) Color(0xFFAABED9) else Color(0xFF9CB6D6)

    // Main snow body with natural top-to-bottom shading and soft frosted melt into the bar
    drawPath(
        path = fill,
        brush =
            Brush.verticalGradient(
                0f to snowTop,
                0.48f to snowMid,
                0.76f to snowBase,
                0.92f to snowMeltEdge.copy(alpha = if (isDark) 0.72f else 0.62f),
                1f to snowMeltEdge.copy(alpha = 0f),
                startY = topY - maxHeight,
                endY = topY + maxLip,
            ),
    )
}

@Composable
fun SnowfallOverlay(
    visible: Boolean,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    pileTopInsetFromBottom: Dp? = null,
    pileHorizontalInset: Dp = 0.dp,
) {
    val overlayAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec =
            tween(
                durationMillis = if (visible) 900 else 1100,
                easing = if (visible) FastOutSlowInEasing else FastOutLinearInEasing,
            ),
        label = "snowfallAlpha",
    )
    if (!visible && overlayAlpha <= 0.001f) return

    val frameInterval = LocalDecorativeAnimationInterval.current
    val visualWorkActive by LocalVisualWorkActive.current.collectAsState()
    val motionScale = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
    val active = visualWorkActive && LocalRootContentActive.current && !LocalContentObscured.current && motionScale > 0f

    val spec = gentleSpec
    val state = remember { SnowfallState(SeasonalSessionSeed.value, spec) }
    val pileCache = remember { CachedSnowPile(SnowPileProfile(SeasonalSessionSeed.value)) }
    val elapsedSec = remember { mutableFloatStateOf(0f) }

    LaunchedEffect(active, frameInterval, motionScale) {
        if (!active) return@LaunchedEffect
        var previousMillis = playbackAnimationOrigin.elapsedNow().inWholeMilliseconds
        while (true) {
            withPlaybackAnimationFrame(frameInterval) { nowMillis ->
                val dt = ((nowMillis - previousMillis) / 1_000f).coerceIn(0f, 0.25f) / motionScale
                previousMillis = nowMillis
                elapsedSec.floatValue += dt
            }
        }
    }

    val flakeColor = if (isDark) Color(0xFFEAF4FF) else Color(0xFF8FB4D9)
    val highlightColor = if (isDark) Color(0xFFFFFFFF) else Color(0xFFEBF4FF)

    Canvas(
        modifier =
            modifier
                .fillMaxSize()
                .graphicsLayer { alpha = overlayAlpha },
    ) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val t = elapsedSec.floatValue
        val gust = sin(t * 0.23f) * 0.6f + sin(t * 0.61f + 1.3f) * 0.4f
        val windPx = gust * spec.windStrength * 48f.dp.toPx()
        val pileTop = pileTopInsetFromBottom?.toPx()
        val hasPile = pileTop != null && pileTop > 0f && pileTop < size.height
        val floorY = if (hasPile) size.height - pileTop else size.height
        val pileLeft = pileHorizontalInset.toPx()
        val pileWidth = size.width - pileLeft * 2f
        val pileSurface: ((Float) -> Float)? =
            if (hasPile && pileWidth > 0f) {
                { x ->
                    val tPile = ((x - pileLeft) / pileWidth).coerceIn(0f, 1f)
                    PILE_MAX_HEIGHT_DP.dp.toPx() * pileCache.profile.heightAt(tPile)
                }
            } else {
                null
            }
        drawSnowLayer(state.far, state.clumpPaths, t, flakeColor, highlightColor, windPx * 0.5f, floorY, pileSurface)
        drawSnowLayer(state.mid, state.clumpPaths, t, flakeColor, highlightColor, windPx * 0.8f, floorY, pileSurface)
        drawSnowLayer(state.near, state.clumpPaths, t, flakeColor, highlightColor, windPx, floorY, pileSurface)
        if (hasPile) {
            drawSnowPile(
                topY = floorY,
                horizontalInset = pileHorizontalInset.toPx(),
                cache = pileCache,
                isDark = isDark,
            )
        }
    }
}
