package com.metrolist.shared.ui.glass

import com.metrolist.shared.ui.utils.PowerSaver
import com.metrolist.shared.settings.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.composed
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.shared.ui.utils.renderEffectBlurSupported

/** Holds a recording of the screen content that glass surfaces blur behind themselves. */
class GlassBackdrop(
    val layer: GraphicsLayer,
) {
    var origin by mutableStateOf(Offset.Zero)
}

val LocalGlassBackdrop = staticCompositionLocalOf<GlassBackdrop?> { null }

@Composable
fun rememberGlassBackdrop(): GlassBackdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { GlassBackdrop(layer) }
}

/** Marks the content that glass surfaces should blur. Put it on the main screen content only. */
fun Modifier.glassSource(backdrop: GlassBackdrop?): Modifier =
    if (backdrop == null) {
        this
    } else {
        this
            .onGloballyPositioned { backdrop.origin = it.positionInRoot() }
            .drawWithContent {
                backdrop.layer.record { this@drawWithContent.drawContent() }
                drawLayer(backdrop.layer)
            }
    }

/** Frosted glass: blurred backdrop, soft light tint and a thin bright rim. */
@Composable
fun Modifier.glass(
    shape: Shape,
    blurRadius: Dp = Settings.shared.glassBlurRadius.dp,
    tint: Color = Color.White.copy(alpha = Settings.shared.glassTintStrength),
): Modifier {
    val light = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    val backdrop = LocalGlassBackdrop.current
    val blurLayer = rememberGraphicsLayer()
    var position by remember { mutableStateOf(Offset.Zero) }
    val radiusPx = with(LocalDensity.current) { blurRadius.toPx() }
    val blurEffect = remember(radiusPx) { if (radiusPx > 0f) BlurEffect(radiusPx, radiusPx, TileMode.Clamp) else null }
    val canBlur = backdrop != null && renderEffectBlurSupported && Settings.shared.perfGlassBlur && !PowerSaver.reduceEffects && blurEffect != null
    if (!Settings.shared.liquidGlass) {
        return this.clip(shape).background(MaterialTheme.colorScheme.surfaceContainer)
    }
    return this
        .onGloballyPositioned { position = it.positionInRoot() }
        .clip(shape)
        .drawWithContent {
            val width = size.width.toInt()
            val height = size.height.toInt()
            if (canBlur && backdrop != null && blurEffect != null && width > 0 && height > 0) {
                blurLayer.renderEffect = blurEffect
                blurLayer.record(size = IntSize(width, height)) {
                    translate(left = backdrop.origin.x - position.x, top = backdrop.origin.y - position.y) {
                        drawLayer(backdrop.layer)
                    }
                }
                drawLayer(blurLayer)
                drawRect(if (light) Color.White.copy(alpha = 0.58f) else Color.Black.copy(alpha = 0.34f))
            } else {
                drawRect(if (light) Color(0xE6F2F2F7) else Color(0xE61C1C1E))
            }
            drawRect(
                Brush.verticalGradient(
                    listOf(tint.copy(alpha = tint.alpha * 1.6f), tint.copy(alpha = tint.alpha * 0.4f)),
                ),
            )
            drawContent()
            // Specular rim scaled by user's rim strength setting, so glass reads cleanly over black.
            val rimScale = Settings.shared.glassRimStrength.coerceIn(0f, 2f)
            drawOutline(
                outline = shape.createOutline(size, layoutDirection, this),
                brush =
                    Brush.linearGradient(
                        colors =
                            listOf(
                                Color.White.copy(alpha = (0.55f * rimScale).coerceIn(0f, 1f)),
                                if (light) Color.Black.copy(alpha = (0.12f * rimScale).coerceIn(0f, 1f)) else Color.White.copy(alpha = (0.04f * rimScale).coerceIn(0f, 1f)),
                                Color.White.copy(alpha = (0.30f * rimScale).coerceIn(0f, 1f)),
                            ),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height),
                    ),
                style = Stroke(width = 1.5.dp.toPx()),
            )
        }
}

/**
 * Always-on frosted panel for popups: it blurs whatever the surrounding [glassSource] recorded,
 * regardless of the Liquid Glass switch, and keeps a dark tint so white text stays readable.
 */
@Composable
fun Modifier.glassPanel(
    shape: Shape,
    blurRadius: Dp = 36.dp,
): Modifier {
    val backdrop = LocalGlassBackdrop.current
    val blurLayer = rememberGraphicsLayer()
    var position by remember { mutableStateOf(Offset.Zero) }
    val radiusPx = with(LocalDensity.current) { blurRadius.toPx() }
    val blurEffect = remember(radiusPx) { if (radiusPx > 0f) BlurEffect(radiusPx, radiusPx, TileMode.Clamp) else null }
    val canBlur = backdrop != null && renderEffectBlurSupported && Settings.shared.perfGlassBlur && !PowerSaver.reduceEffects && blurEffect != null
    return this
        .onGloballyPositioned { position = it.positionInRoot() }
        .clip(shape)
        .drawWithContent {
            val width = size.width.toInt()
            val height = size.height.toInt()
            if (canBlur && backdrop != null && blurEffect != null && width > 0 && height > 0) {
                blurLayer.renderEffect = blurEffect
                blurLayer.record(size = IntSize(width, height)) {
                    translate(left = backdrop.origin.x - position.x, top = backdrop.origin.y - position.y) {
                        drawLayer(backdrop.layer)
                    }
                }
                drawLayer(blurLayer)
                drawRect(Color.Black.copy(alpha = 0.38f))
            } else {
                drawRect(Color(0xE61C1C1E))
            }
            drawRect(
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.14f), Color.White.copy(alpha = 0.03f))),
            )
            drawContent()
            val panelRimScale = Settings.shared.glassRimStrength.coerceIn(0f, 2f)
            drawOutline(
                outline = shape.createOutline(size, layoutDirection, this),
                brush =
                    Brush.linearGradient(
                        colors =
                            listOf(
                                Color.White.copy(alpha = (0.55f * panelRimScale).coerceIn(0f, 1f)),
                                Color.White.copy(alpha = (0.06f * panelRimScale).coerceIn(0f, 1f)),
                                Color.White.copy(alpha = (0.30f * panelRimScale).coerceIn(0f, 1f)),
                            ),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height),
                    ),
                style = Stroke(width = 1.2.dp.toPx()),
            )
        }
}

/**
 * Lens bubble: a clear glass drop that magnifies the backdrop slightly and has a bright specular rim.
 * Meant for the selected item of the floating navigation bar, drawn on top of a frosted [glass] surface.
 */
@Composable
fun Modifier.glassLens(
    shape: Shape,
    magnification: Float = 1.22f,
    blurRadius: Dp = 2.dp,
): Modifier {
    val light = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    val backdrop = LocalGlassBackdrop.current
    val lensLayer = rememberGraphicsLayer()
    var position by remember { mutableStateOf(Offset.Zero) }
    val radiusPx = with(LocalDensity.current) { blurRadius.toPx() }
    val blurEffect = remember(radiusPx) { if (radiusPx > 0f) BlurEffect(radiusPx, radiusPx, TileMode.Clamp) else null }
    val canMagnify = backdrop != null && renderEffectBlurSupported && Settings.shared.perfGlassLens && !PowerSaver.reduceEffects && blurEffect != null
    if (!Settings.shared.liquidGlass) {
        return this.clip(shape).background(MaterialTheme.colorScheme.secondaryContainer)
    }
    return this
        .onGloballyPositioned { position = it.positionInRoot() }
        .clip(shape)
        .drawWithContent {
            val width = size.width.toInt()
            val height = size.height.toInt()
            if (canMagnify && backdrop != null && blurEffect != null && width > 0 && height > 0) {
                lensLayer.renderEffect = blurEffect
                lensLayer.record(size = IntSize(width, height)) {
                    scale(magnification, pivot = Offset(size.width / 2f, size.height / 2f)) {
                        translate(left = backdrop.origin.x - position.x, top = backdrop.origin.y - position.y) {
                            drawLayer(backdrop.layer)
                        }
                    }
                }
                drawLayer(lensLayer)
                // Slight dimming keeps white labels readable over bright artwork.
                drawRect(if (light) Color.White.copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.14f))
            } else {
                drawRect(if (light) Color.Black.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.20f))
            }
            // Light pools at the top edge and thins out at the bottom, which gives the drop its volume.
            drawRect(
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = 0.24f),
                        Color.Transparent,
                        Color.White.copy(alpha = 0.08f),
                    ),
                ),
            )
            // Specular rim, brightest at the top-left and bottom-right like a real lens.
            drawOutline(
                outline = shape.createOutline(size, layoutDirection, this),
                brush =
                    Brush.linearGradient(
                        colors =
                            listOf(
                                Color.White.copy(alpha = 0.90f),
                                Color.White.copy(alpha = 0.06f),
                                Color.White.copy(alpha = 0.55f),
                            ),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height),
                    ),
                style = Stroke(width = 2.dp.toPx()),
            )
            drawContent()
        }
}

/**
 * iOS-like type scale on top of the app's own typography: semibold titles and the tracking values
 * Apple uses per size. Pass a different [family] to change the typeface (see [IosFontFamily]).
 */
fun Typography.iosStyle(family: FontFamily = IosFontFamily): Typography =
    copy(
        displayLarge = displayLarge.ios(family, 0.37f, FontWeight.Bold),
        displayMedium = displayMedium.ios(family, 0.37f, FontWeight.Bold),
        displaySmall = displaySmall.ios(family, 0.37f, FontWeight.Bold),
        headlineLarge = headlineLarge.ios(family, 0.37f, FontWeight.Bold),
        headlineMedium = headlineMedium.ios(family, 0.36f, FontWeight.Bold),
        headlineSmall = headlineSmall.ios(family, 0.35f, FontWeight.Bold),
        titleLarge = titleLarge.ios(family, 0.35f, FontWeight.SemiBold),
        titleMedium = titleMedium.ios(family, -0.41f, FontWeight.SemiBold),
        titleSmall = titleSmall.ios(family, -0.24f, FontWeight.SemiBold),
        bodyLarge = bodyLarge.ios(family, -0.41f, FontWeight.Normal),
        bodyMedium = bodyMedium.ios(family, -0.24f, FontWeight.Normal),
        bodySmall = bodySmall.ios(family, -0.08f, FontWeight.Normal),
        labelLarge = labelLarge.ios(family, -0.24f, FontWeight.Medium),
        labelMedium = labelMedium.ios(family, 0f, FontWeight.Medium),
        labelSmall = labelSmall.ios(family, 0.06f, FontWeight.Medium),
    )

/**
 * Typeface used by [iosStyle]. SF Pro is licensed for Apple platforms only, so this is the system sans
 * until an open alternative such as Inter is bundled and assigned here.
 */
val IosFontFamily: FontFamily = FontFamily.SansSerif

private fun TextStyle.ios(
    family: FontFamily,
    tracking: Float,
    weight: FontWeight,
): TextStyle = copy(fontFamily = fontFamily?.takeIf { it != FontFamily.Default } ?: family, letterSpacing = tracking.sp, fontWeight = weight)

/**
 * iOS material without backdrop sampling: translucent fill, soft light at the top and a thin rim.
 * For bars and cards that live inside the scrolling content, where [glass] would sample its own screen.
 */
fun Modifier.iosMaterial(
    shape: Shape,
    fill: Color = Color.Unspecified,
): Modifier =
    composed {
        val light = MaterialTheme.colorScheme.surface.luminance() > 0.5f
        val base =
            when {
                fill != Color.Unspecified -> fill
                light -> Color.White.copy(alpha = 0.78f)
                else -> Color(0xFF2C2C2E).copy(alpha = 0.72f)
            }
        if (Settings.shared.liquidGlass) {
            clip(shape).background(base, shape).glassRim(shape)
        } else {
            clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHigh, shape)
        }
    }

/** Thin bright rim that follows the light or dark theme. */
fun Modifier.glassRim(shape: Shape): Modifier =
    composed {
        val light = MaterialTheme.colorScheme.surface.luminance() > 0.5f
        if (!Settings.shared.liquidGlass) return@composed Modifier
        val rim = Settings.shared.glassRimStrength
        border(
            1.dp,
            Brush.verticalGradient(
                if (light) {
                    listOf(Color.White, Color.Black.copy(alpha = (0.12f * rim).coerceIn(0f, 1f)))
                } else {
                    listOf(
                        Color.White.copy(alpha = (0.40f * rim).coerceIn(0f, 1f)),
                        Color.White.copy(alpha = (0.08f * rim).coerceIn(0f, 1f)),
                    )
                },
            ),
            shape,
        )
    }

fun ColorScheme.iosGlassDark(): ColorScheme =
    copy(
        primary = Color.White,
        onPrimary = Color.Black,
        primaryContainer = Color(0xFF2C2C2E),
        onPrimaryContainer = Color.White,
        secondary = Color(0xFFE5E5EA),
        onSecondary = Color.Black,
        secondaryContainer = Color(0xFF2C2C2E),
        onSecondaryContainer = Color.White,
        tertiary = Color(0xFFE5E5EA),
        onTertiary = Color.Black,
        tertiaryContainer = Color(0xFF2C2C2E),
        onTertiaryContainer = Color.White,
        background = Color.Black,
        onBackground = Color.White,
        surface = Color.Black,
        onSurface = Color.White,
        surfaceVariant = Color(0xFF1C1C1E),
        onSurfaceVariant = Color(0xFFAEAEB2),
        surfaceDim = Color.Black,
        surfaceBright = Color(0xFF2C2C2E),
        surfaceContainerLowest = Color.Black,
        surfaceContainerLow = Color(0xFF0B0B0D),
        surfaceContainer = Color(0xFF141416),
        surfaceContainerHigh = Color(0xFF1C1C1E),
        surfaceContainerHighest = Color(0xFF2C2C2E),
        outline = Color(0xFF636366),
        outlineVariant = Color(0xFF2C2C2E),
        surfaceTint = Color.White,
    )

/**
 * Frosted look for small round buttons that sit on top of artwork (player top bar).
 * It does not sample a backdrop, so it works anywhere: a dark translucent fill keeps the white icons
 * readable on bright covers, with a soft light gradient and a bright rim so it still reads as glass.
 */
fun Modifier.playerTopGlass(shape: Shape): Modifier =
    clip(shape)
        .background(Color.Black.copy(alpha = 0.52f), shape)
        .background(
            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0.04f))),
            shape,
        ).border(
            1.dp,
            Brush.linearGradient(
                listOf(Color.White.copy(alpha = 0.60f), Color.White.copy(alpha = 0.08f), Color.White.copy(alpha = 0.34f)),
            ),
            shape,
        )

/**
 * Selected-item bubble for the player's Audio / Video pill. [glassLens] samples the main screen
 * backdrop, which is not what sits behind the player, so the bubble looked see-through there. This one
 * is a solid light fill with the same specular rim and works over any cover or video.
 */
fun Modifier.playerTopLens(shape: Shape): Modifier =
    clip(shape)
        .background(Color.White.copy(alpha = 0.30f), shape)
        .background(
            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.26f), Color.Transparent, Color.White.copy(alpha = 0.08f))),
            shape,
        ).border(
            1.5.dp,
            Brush.linearGradient(
                listOf(Color.White.copy(alpha = 0.90f), Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.55f)),
            ),
            shape,
        )
