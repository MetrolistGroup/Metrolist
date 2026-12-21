package com.metrolist.android.cover

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.LruCache

/**
 * Turns a cover into a soft colour wash. The picture is shrunk to a handful of pixels and stretched
 * back, which keeps the colours and mood but no recognisable detail. A title and artist are drawn on top
 * when the cover is large enough to read them.
 */
object CoverRenderer {
    private const val OUT_MAX = 512
    private const val TINY_MAX = 10
    private const val TEXT_MIN = 256

    private val cache = LruCache<String, Bitmap>(32)

    fun clearCache() = cache.evictAll()

    fun render(
        url: String,
        source: Bitmap,
        label: CoverLabel?,
    ): Bitmap {
        val cacheKey = "$url|${source.width}x${source.height}|${label?.title}|${label?.artist}"
        cache.get(cacheKey)?.let { return it }
        val result = render(source, label)
        cache.put(cacheKey, result)
        return result
    }

    fun render(
        source: Bitmap,
        label: CoverLabel?,
    ): Bitmap {
        var current =
            if (source.config == Bitmap.Config.HARDWARE) {
                // copy() can return null when memory is short. Never fall back to the real cover.
                source.copy(Bitmap.Config.ARGB_8888, false) ?: return neutralTile(source)
            } else {
                source
            }
        val scale = minOf(1f, OUT_MAX.toFloat() / maxOf(source.width, source.height))
        val outW = maxOf(1, (source.width * scale).toInt())
        val outH = maxOf(1, (source.height * scale).toInt())

        // Halve until tiny, so every pixel is an average of many source pixels.
        var w = current.width
        var h = current.height
        while (maxOf(w, h) > TINY_MAX) {
            w = maxOf(1, w / 2)
            h = maxOf(1, h / 2)
            current = Bitmap.createScaledBitmap(current, w, h, true)
        }
        // Grow back in steps so the smoothing stays soft.
        while (w < outW || h < outH) {
            w = minOf(outW, maxOf(w + 1, w * 4))
            h = minOf(outH, maxOf(h + 1, h * 4))
            current = Bitmap.createScaledBitmap(current, w, h, true)
        }

        val out = current.copy(Bitmap.Config.ARGB_8888, true)
        if (label != null && maxOf(outW, outH) >= TEXT_MIN) drawLabel(out, label)
        return out
    }

    private fun neutralTile(source: Bitmap): Bitmap {
        val side = minOf(OUT_MAX, maxOf(1, maxOf(source.width, source.height)))
        return Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.rgb(48, 48, 56)) }
    }

    private fun drawLabel(
        bitmap: Bitmap,
        label: CoverLabel,
    ) {
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.argb(110, 0, 0, 0))
        val width = bitmap.width.toFloat()
        val pad = width * 0.1f
        val textWidth = (width - 2 * pad).toInt().coerceAtLeast(1)

        fun layout(
            text: String,
            size: Float,
            color: Int,
            bold: Boolean,
            maxLines: Int,
        ): StaticLayout? {
            if (text.isBlank()) return null
            val paint =
                TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color
                    textSize = size
                    typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    setShadowLayer(size * 0.15f, 0f, 0f, Color.argb(160, 0, 0, 0))
                }
            return StaticLayout.Builder
                .obtain(text, 0, text.length, paint, textWidth)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setMaxLines(maxLines)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build()
        }

        val title = layout(label.title, width * 0.095f, Color.WHITE, true, 3)
        val artist = layout(label.artist, width * 0.07f, Color.argb(225, 255, 255, 255), false, 2)
        val gap = width * 0.04f
        val total = (title?.height ?: 0) + (if (title != null && artist != null) gap else 0f) + (artist?.height ?: 0)
        var y = (bitmap.height - total) / 2f
        for (block in listOfNotNull(title, artist)) {
            canvas.save()
            canvas.translate(pad, y)
            block.draw(canvas)
            canvas.restore()
            y += block.height + gap
        }
    }
}
