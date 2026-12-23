package com.metrolist.shared.ui.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.graphics.shapes.Morph
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

/** Morph's matched cubics keep the exact Material silhouette while a soft wave reveals its lobes. */
internal class ProgressiveCookieOutline(
    morph: Morph,
) {
    private val square = morph.asCubics(0f)
    private val cookie = morph.asCubics(1f)
    private val sourceCenterX =
        FloatArray(square.size) { index ->
            val cubic = square[index]
            (cubic.anchor0X + cubic.control0X + cubic.control1X + cubic.anchor1X) / 4f
        }
    private val sourceCenterY =
        FloatArray(square.size) { index ->
            val cubic = square[index]
            (cubic.anchor0Y + cubic.control0Y + cubic.control1Y + cubic.anchor1Y) / 4f
        }
    private val phases =
        FloatArray(cookie.size) { index ->
            val anchor = cookie[index]
            val angle = atan2(anchor.anchor0Y - .5f, anchor.anchor0X - .5f) + PI.toFloat() / 2f
            ((angle + 2f * PI.toFloat()) % (2f * PI.toFloat())) / (2f * PI.toFloat())
        }

    fun shape(
        progress: Float,
        rotationDegrees: Float = 0f,
    ): Shape =
        object : Shape {
            override fun createOutline(
                size: Size,
                layoutDirection: LayoutDirection,
                density: Density,
            ): Outline {
                val side = minOf(size.width, size.height)
                val extraWidth = size.width - side
                val extraHeight = size.height - side
                val weights =
                    FloatArray(cookie.size) { index ->
                        val t = ((progress.coerceIn(0f, 1f) * 1.25f - phases[index]) / .25f).coerceIn(0f, 1f)
                        t * t * (3f - 2f * t)
                    }
                val path = Path()
                for (index in cookie.indices) {
                    val start = square[index]
                    val end = cookie[index]
                    val next = (index + 1) % cookie.size
                    val w0 = weights[index]
                    val w1 = weights[next]

                    fun x(
                        source: Float,
                        target: Float,
                        weight: Float,
                        segment: Int = index,
                    ): Float = project(source, target, weight, side, extraWidth, sourceCenterX[segment])

                    fun y(
                        source: Float,
                        target: Float,
                        weight: Float,
                        segment: Int = index,
                    ): Float = project(source, target, weight, side, extraHeight, sourceCenterY[segment])
                    if (index == 0) {
                        path.moveTo(
                            x(start.anchor0X, end.anchor0X, w0),
                            y(start.anchor0Y, end.anchor0Y, w0),
                        )
                    }
                    // The next cubic owns this anchor, including the closing seam.
                    val endX = x(square[next].anchor0X, cookie[next].anchor0X, w1)
                    val endY = y(square[next].anchor0Y, cookie[next].anchor0Y, w1)
                    path.cubicTo(
                        x(start.control0X, end.control0X, w0),
                        y(start.control0Y, end.control0Y, w0),
                        x(start.control1X, end.control1X, w1),
                        y(start.control1Y, end.control1Y, w1),
                        endX,
                        endY,
                    )
                    val nextX = x(square[next].anchor0X, cookie[next].anchor0X, w1, next)
                    val nextY = y(square[next].anchor0Y, cookie[next].anchor0Y, w1, next)
                    // A fully rounded square has collapsed center edges. Extend those edges rather
                    // than stretching either adjoining corner; the bridge vanishes at the cookie.
                    if (endX != nextX || endY != nextY) path.lineTo(nextX, nextY)
                }
                path.close()
                val rotation = rotationDegrees % 360f
                if (rotation != 0f) {
                    path.translate(Offset(-size.width / 2f, -size.height / 2f))
                    path.transform(Matrix().apply { rotateZ(rotation) })
                    path.translate(Offset(size.width / 2f, size.height / 2f))
                }
                return Outline.Generic(path)
            }
        }
}

private fun project(
    source: Float,
    target: Float,
    progress: Float,
    side: Float,
    extra: Float,
    sourceCenter: Float,
): Float {
    val sourceOffset =
        if (abs(source - .5f) < .000001f) {
            if (sourceCenter >= .5f) extra else 0f
        } else {
            if (source >= .5f) extra else 0f
        }
    val start = source * side + sourceOffset
    val end = target * side + extra / 2f
    return when {
        progress <= 0f -> start
        progress >= 1f -> end
        else -> start + (end - start) * progress
    }
}
