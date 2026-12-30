package com.metrolist.shared.ui.utils

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.metrolist.shared.settings.Settings
import kotlin.math.ceil

enum class ContentBlurAvailability {
    AVAILABLE,

    /** The system asks apps for fewer effects, through Battery Saver on Android or Reduce Transparency on iOS. */
    PAUSED,
    UNSUPPORTED,
}

/** Whether the app can blur its own live content, which needs more than [supportsNativeBlur]. */
@Composable
expect fun rememberContentBlurAvailability(): ContentBlurAvailability

/** Live app content that one element above it can draw blurred. */
@Stable
class ContentBackdrop internal constructor(
    internal val content: GraphicsLayer,
    internal val blurred: GraphicsLayer,
) {
    internal var coordinates by mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy())
}

/** The backdrop an element should draw behind itself, or null when it should stay opaque. */
val LocalContentBackdrop = compositionLocalOf<ContentBackdrop?> { null }

/** Share of its own color that an element keeps over the blurred content, so its text stays readable. */
internal const val CONTENT_BACKDROP_TINT_ALPHA = 0.75f

private val ContentBackdropBlurRadius = 24.dp

@Composable
fun rememberContentBackdrop(enabled: Boolean): ContentBackdrop? {
    if (!enabled || !Settings.shared.allowsContentBlur ||
        rememberContentBlurAvailability() != ContentBlurAvailability.AVAILABLE
    ) {
        return null
    }
    // Android stops tracking repaints of a recorded layer across an activity stop, so record a new one after each start.
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    if (!lifecycleState.isAtLeast(Lifecycle.State.STARTED)) return null
    val content = rememberGraphicsLayer()
    val blurred = rememberGraphicsLayer()
    return remember(content, blurred) { ContentBackdrop(content, blurred) }
}

/** Captures what this modifier wraps for [backdrop]. The element that draws the backdrop must be outside of it. */
fun Modifier.contentBackdropSource(backdrop: ContentBackdrop?): Modifier =
    if (backdrop == null) {
        this
    } else {
        onGloballyPositioned { backdrop.coordinates = it }.drawWithContent {
            backdrop.content.record { this@drawWithContent.drawContent() }
            drawLayer(backdrop.content)
        }
    }

/** Draws the blurred content behind [bounds], which are relative to [coordinates] like the current draw scope. */
internal fun DrawScope.drawContentBackdrop(
    backdrop: ContentBackdrop,
    coordinates: LayoutCoordinates?,
    bounds: Rect,
) {
    val source = backdrop.coordinates?.takeIf { it.isAttached } ?: return
    val target = coordinates?.takeIf { it.isAttached } ?: return
    if (bounds.isEmpty) return
    val origin = source.localPositionOf(target, bounds.topLeft)
    val end = source.localPositionOf(target, bounds.bottomRight)
    if (end.x <= origin.x || end.y <= origin.y) return
    val radius = ContentBackdropBlurRadius.toPx()
    val blurred = backdrop.blurred
    blurred.renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
    blurred.record(IntSize(ceil(bounds.width).toInt(), ceil(bounds.height).toInt())) {
        // The settings preview shrinks the player, so its pixels can be smaller than those of the content.
        scale(bounds.width / (end.x - origin.x), bounds.height / (end.y - origin.y), pivot = Offset.Zero) {
            translate(-origin.x, -origin.y) { drawLayer(backdrop.content) }
        }
    }
    translate(bounds.left, bounds.top) { drawLayer(blurred) }
}
