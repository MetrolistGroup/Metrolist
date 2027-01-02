package com.metrolist.shared.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.app_name
import com.metrolist.shared.generated.resources.logo_foreground
import com.metrolist.shared.ui.components.blood.BloodPalette
import com.metrolist.shared.ui.components.blood.drawBloodEdgeDrips
import com.metrolist.shared.ui.components.blood.rememberBloodDripEnabled
import com.metrolist.shared.ui.components.blood.rememberBloodDripState
import com.metrolist.shared.ui.components.blood.rememberBloodVisualsEnabled
import com.metrolist.shared.ui.theme.rememberReducedMotion
import kotlinx.coroutines.delay
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.time.Clock

private enum class HolidaySeason {
    CHRISTMAS,
    NEW_YEAR,
}

private fun holidaySeason(date: LocalDate): HolidaySeason? {
    val month = date.month.number
    return when {
        (month == 12 && date.day == 31) || (month == 1 && date.day == 1) -> HolidaySeason.NEW_YEAR
        month == 12 -> HolidaySeason.CHRISTMAS
        else -> null
    }
}

private fun today(): LocalDate =
    Clock.System
        .now()
        .toLocalDateTime(TimeZoneContext.System.currentTimeZone())
        .date

@Composable
private fun rememberHolidaySeason(): HolidaySeason? {
    var date by remember { mutableStateOf(today()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                date = today()
                val midnight = date.plus(1, DateTimeUnit.DAY).atStartOfDayIn(TimeZoneContext.System.currentTimeZone())
                delay(midnight - Clock.System.now())
            }
        }
    }
    return holidaySeason(date)
}

/**
 * The logo followed by the app name. The logo wears a hat in December and gets fireworks around New Year.
 * Without [showName] the logo stands alone and is announced as the app name.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun HomeTitle(
    modifier: Modifier = Modifier,
    showName: Boolean = true,
) {
    val season = rememberHolidaySeason()
    val appName = stringResource(Res.string.app_name)
    val style = MaterialTheme.typography.titleLargeEmphasized
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        SeasonalLogo(
            season,
            Modifier
                // The snow and fireworks reach past the logo.
                .padding(end = if (season == null) 0.dp else 8.dp)
                // The artwork has empty margins, so this lines the glyph up with the content below.
                .offset(x = (-4).dp)
                .size(32.dp)
                .then(if (showName) Modifier else Modifier.semantics { contentDescription = appName }),
        )
        if (showName) {
            Text(
                text = appName,
                modifier = Modifier.weight(1f, fill = false),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                // The floating bar leaves little room beside its buttons on narrow phones.
                autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = style.fontSize),
                style = style,
            )
        }
    }
}

@Composable
private fun SeasonalLogo(
    season: HolidaySeason?,
    modifier: Modifier,
) {
    val logo = painterResource(Res.drawable.logo_foreground)
    val colorScheme = MaterialTheme.colorScheme
    val bloodVisuals = rememberBloodVisualsEnabled() && season == null
    val bloodAnimated = rememberBloodDripEnabled() && bloodVisuals
    val bloodState = rememberBloodDripState(seed = 1.7f, moves = bloodAnimated)
    val tint = if (bloodVisuals) BloodPalette.Accent else colorScheme.primary
    val onDark = LocalContentColor.current.luminance() > 0.5f
    val snow = if (onDark) LightIce else DarkIce
    val sparks = listOf(colorScheme.primary, colorScheme.tertiary, if (onDark) LightGold else DarkGold)
    val reducedMotion = rememberReducedMotion()
    // The effect plays once per visit and then rests, so an idle Home page draws no frames for it.
    val progress = remember(season) { Animatable(0f) }
    LaunchedEffect(season, reducedMotion) {
        if (season == null || reducedMotion) {
            progress.snapTo(1f)
        } else {
            progress.animateTo(1f, tween(EFFECT_MILLIS, easing = LinearEasing))
        }
    }
    val hat = remember { hatPath() }
    Canvas(
        modifier.drawWithCache {
            val dripPath = Path()
            val shinePath = Path()
            val crestPath =
                Path().apply {
                    moveTo(size.width * 0.24f, size.height * 0.22f)
                    cubicTo(
                        size.width * 0.36f,
                        size.height * 0.14f,
                        size.width * 0.64f,
                        size.height * 0.14f,
                        size.width * 0.76f,
                        size.height * 0.23f,
                    )
                    cubicTo(
                        size.width * 0.66f,
                        size.height * 0.31f,
                        size.width * 0.56f,
                        size.height * 0.24f,
                        size.width * 0.48f,
                        size.height * 0.30f,
                    )
                    cubicTo(
                        size.width * 0.39f,
                        size.height * 0.36f,
                        size.width * 0.32f,
                        size.height * 0.26f,
                        size.width * 0.24f,
                        size.height * 0.22f,
                    )
                    close()
                }
            onDrawBehind {
                if (bloodVisuals) {
                    drawBloodEdgeDrips(
                        into = dripPath,
                        shine = shinePath,
                        left = size.width * 0.20f,
                        right = size.width * 0.80f,
                        edgeY = size.height * 0.74f,
                        maxLength = size.height * 0.42f,
                        count = 3,
                        seed = 1.7f,
                        timeMs = bloodState.time.floatValue,
                        color = BloodPalette.Primary,
                        drops = bloodAnimated,
                    )
                    drawPath(crestPath, BloodPalette.DriedHem, alpha = 0.72f)
                }
            }
        },
    ) {
        when (season) {
            HolidaySeason.CHRISTMAS -> drawSnow(progress.value, snow)
            HolidaySeason.NEW_YEAR -> drawFireworks(progress.value, sparks)
            null -> Unit
        }
        with(logo) { draw(size, colorFilter = ColorFilter.tint(tint)) }
        if (season == HolidaySeason.CHRISTMAS) drawHat(hat)
    }
}

private const val EFFECT_MILLIS = 6_000

private val LightIce = Color(0xFFCFE8FF)
private val DarkIce = Color(0xFF4A8FC7)
private val LightGold = Color(0xFFFFD166)
private val DarkGold = Color(0xFFB27A00)
private val HatRed = Color(0xFFD32F2F)
private val HatTrim = Color(0xFFFAF7F2)
private val HatOutline = Color(0xFF7F1D1D)

/** The logo artwork's viewport, which the hat is drawn in. */
private const val LOGO_UNITS = 1000f

private fun hatPath() =
    Path().apply {
        moveTo(420f, 170f)
        cubicTo(430f, 0f, 520f, -130f, 650f, -120f)
        cubicTo(740f, -110f, 800f, -40f, 815f, 50f)
        cubicTo(770f, 0f, 730f, -5f, 690f, 10f)
        cubicTo(715f, 60f, 725f, 110f, 725f, 170f)
        close()
    }

private fun DrawScope.drawHat(hat: Path) {
    withTransform({
        scale(size.width / LOGO_UNITS, size.height / LOGO_UNITS, Offset.Zero)
        rotate(-8f, Offset(560f, 170f))
    }) {
        val outline = Stroke(width = 28f)
        val brimTopLeft = Offset(385f, 125f)
        val brimSize = Size(375f, 100f)
        val brimCorner = CornerRadius(50f)
        val pompom = Offset(815f, 65f)
        drawPath(hat, HatRed)
        drawPath(hat, HatOutline, style = outline)
        drawRoundRect(HatOutline, brimTopLeft, brimSize, brimCorner, style = outline)
        drawRoundRect(HatTrim, brimTopLeft, brimSize, brimCorner)
        drawCircle(HatOutline, 55f, pompom, style = outline)
        drawCircle(HatTrim, 55f, pompom)
    }
}

/** Where a flake rests, as a fraction of the logo from its top left, and how it falls. */
private class Snowflake(
    val x: Float,
    val y: Float,
    val radius: Float,
    val falls: Int,
)

private val Snowflakes =
    listOf(
        Snowflake(0.06f, 0.16f, 2.6f, 2),
        Snowflake(-0.06f, 0.78f, 1.8f, 2),
        Snowflake(1.02f, 0.10f, 1.8f, 3),
        Snowflake(1.16f, 0.50f, 2.6f, 2),
        Snowflake(0.88f, 0.86f, 2.1f, 2),
    )

private fun DrawScope.drawSnow(
    progress: Float,
    color: Color,
) {
    // Flakes fall through the bar's height and wrap, a whole number of times so they end where they rest.
    val top = -0.35f
    val height = 1.6f
    Snowflakes.forEach { flake ->
        val y = top + (flake.y - top + progress * flake.falls * height).mod(height)
        val edge = minOf(y - top, top + height - y) / 0.2f
        val sway = 0.05f * sin(progress * flake.falls * 2f * PI.toFloat())
        val center = Offset((flake.x + sway) * size.width, y * size.height)
        // Three crossed strokes make the six arms.
        repeat(3) { arm ->
            val angle = PI.toFloat() * (arm / 3f + 0.5f)
            val reach = Offset(cos(angle), sin(angle)) * flake.radius.dp.toPx()
            drawLine(
                color = color,
                start = center - reach,
                end = center + reach,
                strokeWidth = 0.9.dp.toPx(),
                cap = StrokeCap.Round,
                alpha = edge.coerceIn(0f, 1f),
            )
        }
    }
}

/** A firework around the logo. [center] and [radius] are fractions of the logo; bursts run from [start] to [end]. */
private class Firework(
    val center: Offset,
    val radius: Float,
    val rays: Int,
    val color: Int,
    val start: Float,
    val end: Float,
    val rests: Boolean = false,
)

private val Fireworks =
    listOf(
        Firework(Offset(1.02f, 0.14f), 0.34f, 9, 2, 0f, 0.28f),
        Firework(Offset(0.02f, 0.24f), 0.30f, 8, 1, 0.14f, 0.42f),
        Firework(Offset(1.08f, 0.72f), 0.28f, 8, 0, 0.30f, 0.58f),
        Firework(Offset(0.20f, 0.12f), 0.32f, 9, 2, 0.46f, 0.74f),
        Firework(Offset(0.98f, 0.10f), 0.34f, 9, 2, 0.62f, 0.90f, rests = true),
        Firework(Offset(0.02f, 0.28f), 0.26f, 8, 1, 0.70f, 0.96f, rests = true),
        Firework(Offset(1.10f, 0.70f), 0.22f, 7, 0, 0.76f, 1f, rests = true),
    )

/** How far a resting burst has opened: far enough to read as a firework, before it fades. */
private const val RESTING_BURST = 0.55f

private fun DrawScope.drawFireworks(
    progress: Float,
    colors: List<Color>,
) {
    Fireworks.forEach { firework ->
        val elapsed = ((progress - firework.start) / (firework.end - firework.start)).coerceIn(0f, 1f)
        val burst = if (firework.rests) elapsed * RESTING_BURST else elapsed
        if (burst <= 0f || burst >= 1f) return@forEach
        val radius = firework.radius * size.width
        val center = Offset(firework.center.x * size.width, firework.center.y * size.height)
        // Sparks shoot out fast and slow down, and their tails catch up as they fade.
        val head = 1f - (1f - burst) * (1f - burst)
        val tail = burst * burst
        val alpha = ((1f - burst) / 0.4f).coerceAtMost(1f)
        repeat(firework.rays) { ray ->
            val angle = 2f * PI.toFloat() * ray / firework.rays - PI.toFloat() / 2f
            val direction = Offset(cos(angle), sin(angle)) * radius
            drawLine(
                color = colors[firework.color],
                start = center + direction * tail.coerceAtLeast(0.25f * head),
                end = center + direction * head,
                strokeWidth = 1.5.dp.toPx(),
                cap = StrokeCap.Round,
                alpha = alpha,
            )
        }
    }
}
