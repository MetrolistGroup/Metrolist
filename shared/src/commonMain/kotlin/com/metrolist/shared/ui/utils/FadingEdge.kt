/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.utils

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp

private val transparentToBlack = listOf(Color.Transparent, Color.Black)
private val blackToTransparent = listOf(Color.Black, Color.Transparent)

fun Modifier.fadingEdge(
    left: Dp? = null,
    top: Dp? = null,
    right: Dp? = null,
    bottom: Dp? = null,
    blendMode: BlendMode = BlendMode.SrcOver,
) = graphicsLayer {
    alpha = 0.99f
    this.blendMode = blendMode
}.drawWithCache {
    val topPx = top?.toPx()?.coerceAtLeast(0f)
    val topBrush =
        topPx?.takeIf { it > 0f }?.let {
            Brush.verticalGradient(colors = transparentToBlack, startY = 0f, endY = it)
        }
    val bottomPx = bottom?.toPx()?.coerceAtLeast(0f)
    val bottomBrush =
        bottomPx?.takeIf { it > 0f }?.let {
            Brush.verticalGradient(colors = blackToTransparent, startY = size.height - it, endY = size.height)
        }
    val leftBrush =
        left?.let {
            Brush.horizontalGradient(colors = blackToTransparent, startX = 0f, endX = it.toPx())
        }
    val rightBrush =
        right?.let {
            Brush.horizontalGradient(colors = transparentToBlack, startX = size.width - it.toPx(), endX = size.width)
        }
    onDrawWithContent {
        drawContent()
        if (topBrush != null && topPx != null) {
            drawRect(
                brush = topBrush,
                topLeft = Offset.Zero,
                size = Size(size.width, topPx.coerceAtMost(size.height)),
                blendMode = BlendMode.DstIn,
            )
        }
        if (bottomBrush != null && bottomPx != null) {
            val stripHeight = bottomPx.coerceAtMost(size.height)
            drawRect(
                brush = bottomBrush,
                topLeft = Offset(0f, (size.height - stripHeight).coerceAtLeast(0f)),
                size = Size(size.width, stripHeight),
                blendMode = BlendMode.DstIn,
            )
        }
        if (leftBrush != null) {
            drawRect(brush = leftBrush, blendMode = BlendMode.DstIn)
        }
        if (rightBrush != null) {
            drawRect(brush = rightBrush, blendMode = BlendMode.DstIn)
        }
    }
}

fun Modifier.fadingEdge(
    horizontal: Dp? = null,
    vertical: Dp? = null,
    blendMode: BlendMode = BlendMode.SrcOver,
) = fadingEdge(
    left = horizontal,
    right = horizontal,
    top = vertical,
    bottom = vertical,
    blendMode = blendMode,
)
