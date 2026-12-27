/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned

/**
 * Holds a live Compose [GraphicsLayer] capturing background content so floating Liquid Glass
 * surfaces (navigation bars, MiniPlayer, top bars, snackbars, live preview) actually blur, bend,
 * and refract real pixels scrolling underneath them at 60–120 Hz.
 */
@Stable
class LiquidGlassBackdropState internal constructor(
    val layer: GraphicsLayer,
) {
    var coordinates: LayoutCoordinates? by mutableStateOf(null)
    var hasRecordedContent by mutableStateOf(false)
}

val LocalLiquidGlassBackdrop = compositionLocalOf<LiquidGlassBackdropState?> { null }

/** Active global Liquid Glass configuration provided at the root of the app. */
val LocalLiquidGlassConfig = compositionLocalOf { LiquidGlassConfig() }

@Composable
fun rememberLiquidGlassBackdrop(): LiquidGlassBackdropState {
    val layer = rememberGraphicsLayer()
    return remember(layer) { LiquidGlassBackdropState(layer) }
}

/**
 * Records this composable's visual output into [state] while continuing to draw it normally.
 * Pair with [Modifier.drawLiquidGlassBackdrop] on floating glass siblings.
 */
fun Modifier.liquidGlassBackdropSource(
    state: LiquidGlassBackdropState,
    enabled: Boolean = true,
    backdropColor: Color = Color.Transparent,
): Modifier =
    if (!enabled) {
        this
    } else {
        onGloballyPositioned { state.coordinates = it }
            .drawWithContent {
                val layer = state.layer
                layer.record {
                    if (backdropColor != Color.Transparent) {
                        drawRect(backdropColor)
                    }
                    this@drawWithContent.drawContent()
                }
                state.hasRecordedContent = true
                drawLayer(layer)
            }
    }

/**
 * Draws the translated region of [backdrop]'s live recorded content aligned underneath this node.
 * Caller typically wraps this layer with blur + fused AGSL refraction shader.
 */
fun Modifier.drawLiquidGlassBackdrop(
    backdrop: LiquidGlassBackdropState?,
    enabled: Boolean = true,
): Modifier {
    if (!enabled || backdrop == null) return this
    var selfCoords: LayoutCoordinates? = null
    return onGloballyPositioned { selfCoords = it }
        .drawWithContent {
            val sourceCoords = backdrop.coordinates
            val currentSelf = selfCoords
            if (backdrop.hasRecordedContent && sourceCoords != null && sourceCoords.isAttached && currentSelf != null && currentSelf.isAttached) {
                val offset =
                    runCatching {
                        currentSelf.localPositionOf(sourceCoords, Offset.Zero)
                    }.getOrNull()
                if (offset != null) {
                    translate(left = offset.x, top = offset.y) {
                        drawLayer(backdrop.layer)
                    }
                }
            }
            drawContent()
        }
}
