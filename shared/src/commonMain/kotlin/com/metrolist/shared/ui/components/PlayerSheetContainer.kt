package com.metrolist.shared.ui.components

import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.metrolist.shared.ui.design.expressive.theme.ExpressiveMiniPlayerShape
import com.metrolist.shared.ui.utils.CONTENT_BACKDROP_TINT_ALPHA
import com.metrolist.shared.ui.utils.ContentBackdrop
import com.metrolist.shared.ui.utils.LocalContentBackdrop
import com.metrolist.shared.ui.utils.drawContentBackdrop
import com.metrolist.shared.ui.utils.settled

internal val LocalPlayerSheetContainer = staticCompositionLocalOf<PlayerSheetContainerState?> { null }

internal class PlayerSheetContainerState {
    var coordinates: LayoutCoordinates? = null
    var bounds by mutableStateOf<Rect?>(null)
    var style by mutableStateOf<PlayerSheetContainerStyle?>(null)
}

internal data class PlayerSheetContainerStyle(
    val color: Color,
    val cornerRadius: Dp,
    val expressive: Boolean,
    val elevation: Dp,
    val border: BorderStroke?,
    val backdrop: ContentBackdrop? = null,
) {
    fun shape(progress: Float): Shape {
        val clamped = progress.coerceIn(0f, 1f)
        val radius = cornerRadius * (1f - clamped)
        return if (expressive && clamped < EXPRESSIVE_SHAPE_MAX_PROGRESS) {
            val smoothing = EXPRESSIVE_SHAPE_SMOOTHNESS_PERCENT * (1f - clamped / EXPRESSIVE_SHAPE_MAX_PROGRESS)
            ExpressiveMiniPlayerShape(radius, smoothnessPercent = smoothing.toInt())
        } else {
            RoundedCornerShape(radius)
        }
    }
}

private const val EXPRESSIVE_SHAPE_MAX_PROGRESS = 0.2f

private const val EXPRESSIVE_SHAPE_SMOOTHNESS_PERCENT = 60

@Composable
fun PlayerSheetSurface(
    modifier: Modifier = Modifier,
    color: Color,
    cornerRadius: Dp,
    elevation: Dp,
    border: BorderStroke? = null,
    expressive: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val container = LocalPlayerSheetContainer.current
    val backdrop = LocalContentBackdrop.current
    // A shadow would show through the translucent container.
    val visibleElevation = if (backdrop == null) elevation else 0.dp
    val style =
        remember(color, cornerRadius, expressive, visibleElevation, border, backdrop) {
            PlayerSheetContainerStyle(color, cornerRadius, expressive, visibleElevation, border, backdrop)
        }
    SideEffect { container?.style = style }
    val shape = remember(style) { style.shape(0f) }
    val surfaceModifier =
        modifier.then(if (onClick != null) Modifier.focusOutline(shape) else Modifier).then(
            if (container == null) {
                if (backdrop == null) Modifier else Modifier.playerSheetBackdrop(backdrop, color, shape)
            } else {
                Modifier.onGloballyPositioned { child ->
                    container.coordinates?.takeIf { it.isAttached }?.let { parent ->
                        container.bounds =
                            Rect(
                                parent.localPositionOf(child, Offset.Zero),
                                parent.localPositionOf(child, Offset(child.size.width.toFloat(), child.size.height.toFloat())),
                            )
                    }
                }
            },
        )
    val surfaceColor = if (container == null && backdrop == null) color else Color.Transparent
    val surfaceElevation = if (container == null) visibleElevation else 0.dp
    val surfaceBorder = if (container == null) border else null
    if (onClick == null) {
        Surface(
            modifier = surfaceModifier,
            shape = shape,
            color = surfaceColor,
            shadowElevation = surfaceElevation,
            border = surfaceBorder,
            content = content,
        )
    } else {
        Surface(
            onClick = onClick,
            modifier = surfaceModifier,
            shape = shape,
            color = surfaceColor,
            shadowElevation = surfaceElevation,
            border = surfaceBorder,
            content = content,
        )
    }
}

@Composable
private fun Modifier.playerSheetBackdrop(
    backdrop: ContentBackdrop,
    color: Color,
    shape: Shape,
): Modifier {
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    return clip(shape).onGloballyPositioned { coordinates = it }.drawBehind {
        drawRect(color)
        drawContentBackdrop(backdrop, coordinates, size.toRect())
        drawRect(color, alpha = CONTENT_BACKDROP_TINT_ALPHA)
    }
}

internal fun playerSheetBounds(
    collapsed: Rect,
    expanded: Size,
    progress: Float,
): Rect = lerp(collapsed, Rect(Offset.Zero, expanded), progress.coerceIn(0f, 1f))

internal class PlayerSheetClipShape(
    private val bounds: Rect,
    private val style: PlayerSheetContainerStyle,
    private val progress: Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val rect = playerSheetBounds(bounds, size, progress)
        return when (val outline = style.shape(progress).createOutline(rect.size, layoutDirection, density)) {
            is Outline.Rectangle -> {
                Outline.Rectangle(outline.rect.translate(rect.topLeft))
            }

            is Outline.Rounded -> {
                Outline.Rounded(
                    with(outline.roundRect) {
                        RoundRect(rect, topLeftCornerRadius, topRightCornerRadius, bottomRightCornerRadius, bottomLeftCornerRadius)
                    },
                )
            }

            is Outline.Generic -> {
                // Copy instead of translating the inner shape's path, which that shape may reuse.
                Outline.Generic(Path().apply { addPath(outline.path, rect.topLeft) }.settled())
            }
        }
    }
}

internal class PlayerSheetMotion(
    scheme: MotionScheme,
) {
    private val effects = TargetBasedAnimation(scheme.fastEffectsSpec(), Float.VectorConverter, 0f, 1f)

    private fun alpha(phase: Float): Float =
        effects.getValueFromNanos((phase.coerceIn(0f, 1f) * effects.durationNanos).toLong()).coerceIn(0f, 1f)

    fun expandedAlpha(progress: Float): Float = alpha((progress - 0.5f) * 2f)

    fun collapsedAlpha(progress: Float): Float = alpha(1f - progress * 2f)
}
