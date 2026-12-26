package com.metrolist.android.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader

private const val WIDTH = 320
private const val HEIGHT = 160
private const val CORNER = 24f

/**
 * Frosted background for the glass widget: a heavily blurred, saturated copy of the album art with a
 * tint, a top highlight and a thin rim. It is opaque on purpose, so the wallpaper does not show through
 * and the colour always follows the cover. [strength] (0..1) sets how strong the tint is.
 */
internal fun buildGlassBackground(
    art: Bitmap?,
    tint: String,
    strength: Float,
): Bitmap? {
    if (art == null || art.isRecycled || art.width <= 0 || art.height <= 0) return null
    return try {
        // Software copy, then the middle band of the cover to match the 2:1 widget.
        val source = art.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        val cropHeight = minOf(source.height, maxOf(1, source.width / 2))
        val band = Bitmap.createBitmap(source, 0, (source.height - cropHeight) / 2, source.width, cropHeight)
        val soft = blur(Bitmap.createScaledBitmap(band, 40, 20, true), radius = 3, passes = 3)

        val out = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val bounds = RectF(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat())

        // Draw everything through a shader so the rounded corners are part of the bitmap.
        val artPaint =
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                shader =
                    android.graphics.BitmapShader(
                        Bitmap.createScaledBitmap(soft, WIDTH, HEIGHT, true),
                        Shader.TileMode.CLAMP,
                        Shader.TileMode.CLAMP,
                    )
                colorFilter =
                    ColorMatrixColorFilter(
                        ColorMatrix().apply { setSaturation(if (tint == "OBSIDIAN") 0.08f else 1.35f) },
                    )
            }
        canvas.drawRoundRect(bounds, CORNER, CORNER, artPaint)

        val alpha = (50 + 120 * strength.coerceIn(0f, 1f)).toInt()
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        fill.color =
            when (tint) {
                "LIGHT" -> Color.argb(alpha, 255, 255, 255)
                "ACCENT" -> Color.argb(alpha / 3, 0, 0, 0)
                "OBSIDIAN" -> Color.argb((alpha + 40).coerceAtMost(235), 10, 10, 13)
                else -> Color.argb(alpha, 0, 0, 0)
            }
        canvas.drawRoundRect(bounds, CORNER, CORNER, fill)

        fill.color = Color.WHITE
        val topHighlight =
            if (tint == "OBSIDIAN") Color.argb(30, 245, 245, 247) else Color.argb(42, 255, 255, 255)
        fill.shader = LinearGradient(0f, 0f, 0f, HEIGHT * 0.6f, topHighlight, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(bounds, CORNER, CORNER, fill)

        val rim =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.5f
                color = if (tint == "OBSIDIAN") Color.argb(82, 245, 245, 247) else Color.argb(70, 255, 255, 255)
            }
        bounds.inset(0.75f, 0.75f)
        canvas.drawRoundRect(bounds, CORNER, CORNER, rim)
        out
    } catch (error: Exception) {
        null
    }
}

/** Repeated box blur on a tiny bitmap, which comes close to a Gaussian and works on every API level. */
private fun blur(
    bitmap: Bitmap,
    radius: Int,
    passes: Int,
): Bitmap {
    val w = bitmap.width
    val h = bitmap.height
    var input = IntArray(w * h).also { bitmap.getPixels(it, 0, w, 0, 0, w, h) }
    repeat(passes * 2) { pass ->
        val horizontal = pass % 2 == 0
        val output = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var r = 0
                var g = 0
                var b = 0
                for (d in -radius..radius) {
                    val sx = if (horizontal) (x + d).coerceIn(0, w - 1) else x
                    val sy = if (horizontal) y else (y + d).coerceIn(0, h - 1)
                    val c = input[sy * w + sx]
                    r += Color.red(c)
                    g += Color.green(c)
                    b += Color.blue(c)
                }
                val n = radius * 2 + 1
                output[y * w + x] = Color.rgb(r / n, g / n, b / n)
            }
        }
        input = output
    }
    return Bitmap.createBitmap(input, w, h, Bitmap.Config.ARGB_8888)
}
