package com.metrolist.desktop.ui.components

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal const val RECOMMENDATION_COVER_SIZE = 792
private const val STORY_WIDTH = 1080
private const val STORY_HEIGHT = 1920

internal fun renderRecommendationCard(
    cover: ImageBitmap?,
    mediaLabel: String,
    title: String,
    artist: String,
    ratingHalves: Int?,
    appName: String,
    measurer: TextMeasurer,
    direction: LayoutDirection,
): ImageBitmap {
    val bitmap = ImageBitmap(STORY_WIDTH, STORY_HEIGHT)
    val ink = Color(18, 20, 32)
    val accent = cover?.toPixelMap()?.let { it[it.width / 2, it.height / 2] } ?: Color(89, 93, 157)
    val muted = Color(213, 216, 231)
    val density = Density(1f)
    val center = STORY_WIDTH / 2f
    CanvasDrawScope().draw(density, direction, Canvas(bitmap), Size(STORY_WIDTH.toFloat(), STORY_HEIGHT.toFloat())) {
        drawRect(
            Brush.linearGradient(
                listOf(lerp(ink, accent, .38f), ink),
                Offset(0f, 100f),
                Offset(STORY_WIDTH.toFloat(), STORY_HEIGHT.toFloat()),
            ),
        )
        val left = (STORY_WIDTH - RECOMMENDATION_COVER_SIZE) / 2f
        val top = 294f
        val side = RECOMMENDATION_COVER_SIZE.toFloat()
        val mask = Path().apply { addRoundRect(RoundRect(left, top, left + side, top + side, CornerRadius(44f))) }
        clipPath(mask) {
            if (cover != null) {
                val sourceSide = minOf(cover.width, cover.height)
                drawImage(
                    cover,
                    srcOffset = IntOffset((cover.width - sourceSide) / 2, (cover.height - sourceSide) / 2),
                    srcSize = IntSize(sourceSide, sourceSide),
                    dstOffset = IntOffset(left.toInt(), top.toInt()),
                    dstSize = IntSize(RECOMMENDATION_COVER_SIZE, RECOMMENDATION_COVER_SIZE),
                )
            } else {
                drawRect(lerp(ink, accent, .55f), Offset(left, top), Size(side, side))
                val discCenter = Offset(center, top + side / 2)
                drawCircle(lerp(ink, accent, .26f), 230f, discCenter)
                drawCircle(lerp(ink, accent, .70f), 77f, discCenter)
                drawCircle(ink, 13f, discCenter)
            }
        }

        fun textAt(
            text: String,
            y: Float,
            size: Int,
            color: Color,
            bold: Boolean,
            lines: Int = 1,
        ): Int {
            val layout =
                measurer.measure(
                    text,
                    style =
                        TextStyle(
                            color = color,
                            fontSize = size.sp,
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
                            textAlign = TextAlign.Center,
                            textDirection =
                                if (direction ==
                                    LayoutDirection.Rtl
                                ) {
                                    TextDirection.ContentOrRtl
                                } else {
                                    TextDirection.ContentOrLtr
                                },
                        ),
                    maxLines = lines,
                    overflow = TextOverflow.Ellipsis,
                    constraints = Constraints(minWidth = 848, maxWidth = 848),
                    density = density,
                    layoutDirection = direction,
                )
            drawText(layout, topLeft = Offset((STORY_WIDTH - 848) / 2f, y))
            return layout.size.height
        }

        textAt(mediaLabel, 194f, 34, muted, true)
        val titleHeight = textAt(title, 1160f, 76, Color.White, true, 2)
        val artistTop = 1160f + titleHeight + 16f
        val artistHeight = if (artist.isBlank()) 0 else textAt(artist, artistTop, 43, muted, false, 2)
        if (ratingHalves != null) {
            val y = artistTop + artistHeight + 70f
            for (index in 0 until 5) {
                val x = center + (index - 2) * 59f
                val star = storyStar(x, y)
                val halves = ratingHalves - index * 2
                val filled = Color(255, 205, 114)
                drawPath(star, if (halves >= 2) filled else Color(111, 116, 140))
                if (halves == 1) {
                    clipRect(right = x) { drawPath(star, filled) }
                }
            }
        }
        textAt(appName, 1640f, 34, muted, true)
    }
    return bitmap
}

private fun storyStar(
    x: Float,
    y: Float,
): Path =
    Path().apply {
        for (point in 0 until 10) {
            val angle = point * PI / 5 - PI / 2
            val radius = if (point % 2 == 0) 23f else 10f
            val tipX = x + (cos(angle) * radius).toFloat()
            val tipY = y + (sin(angle) * radius).toFloat()
            if (point == 0) moveTo(tipX, tipY) else lineTo(tipX, tipY)
        }
        close()
    }
