package com.metrolist.shared.ui.glass

import androidx.compose.material3.ColorScheme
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
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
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
    blurRadius: Dp = 28.dp,
    tint: Color = Color.White.copy(alpha = 0.10f),
): Modifier {
    val backdrop = LocalGlassBackdrop.current
    val blurLayer = rememberGraphicsLayer()
    var position by remember { mutableStateOf(Offset.Zero) }
    val radiusPx = with(LocalDensity.current) { blurRadius.toPx() }
    val canBlur = backdrop != null && renderEffectBlurSupported
    return this
        .onGloballyPositioned { position = it.positionInRoot() }
        .clip(shape)
        .drawWithContent {
            if (canBlur && backdrop != null) {
                blurLayer.renderEffect = BlurEffect(radiusPx, radiusPx, TileMode.Clamp)
                blurLayer.record(size = IntSize(size.width.toInt(), size.height.toInt())) {
                    translate(left = backdrop.origin.x - position.x, top = backdrop.origin.y - position.y) {
                        drawLayer(backdrop.layer)
                    }
                }
                drawLayer(blurLayer)
                drawRect(Color.Black.copy(alpha = 0.28f))
            } else {
                drawRect(Color(0xE61C1C1E))
            }
            drawRect(
                Brush.verticalGradient(
                    listOf(tint.copy(alpha = tint.alpha * 1.6f), tint.copy(alpha = tint.alpha * 0.4f)),
                ),
            )
            drawContent()
        }
}

/** Neutral iOS-style dark palette: pure black screens, dark gray cards, white accents. */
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
