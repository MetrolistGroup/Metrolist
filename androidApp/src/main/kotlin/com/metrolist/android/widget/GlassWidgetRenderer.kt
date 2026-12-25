package com.metrolist.android.widget

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.CornerPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.PowerManager
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.ColorUtils
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.utils.PowerSaver
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/*
 * Drawing toolkit for the Donnify liquid-glass home screen widgets.
 *
 * App widgets cannot blur what is behind them, so every glass widget is drawn into one bitmap:
 * a dark base, a blurred copy of the artwork, a soft top highlight, a colour glow and a light rim.
 * All coordinates are in dp. The canvas is scaled, so the same code stays sharp at any widget size.
 */

private const val PIXEL_BUDGET = 650_000f


internal val GlassInk: Int = 0xFF101014.toInt()
internal val GlassDefaultAccent: Int = 0xFF8AB4FF.toInt()

/** Facts about the screen and, for the Frosted style, the wallpaper picture. */
internal class GlassEnv(
    val density: Float,
    val screenWidthDp: Float,
    val screenHeightDp: Float,
    val wallpaper: Bitmap?,
    val reduceEffects: Boolean,
)

/** True when Battery Saver or the low-battery threshold asks widgets to skip heavy drawing. */
internal fun powerSaverActive(context: Context): Boolean {
    val systemSaver =
        try {
            context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        } catch (error: Exception) {
            false
        }
    return (systemSaver || PowerSaver.deviceLow) && Settings.shared.autoSaverOnPowerSave
}

internal fun glassEnv(
    context: Context,
    style: GlassStyle,
): GlassEnv {
    val metrics = context.resources.displayMetrics
    return GlassEnv(
        metrics.density,
        metrics.widthPixels / metrics.density,
        metrics.heightPixels / metrics.density,
        if (style.background == GlassBackground.FROSTED) GlassPrefs.wallpaper(context) else null,
        powerSaverActive(context),
    )
}

internal class GlassCanvas(
    val width: Float,
    val height: Float,
    val env: GlassEnv,
    val style: GlassStyle,
) {
    val bitmap: Bitmap
    val canvas: Canvas

    init {
        val budget = if (env.reduceEffects) 260_000f else PIXEL_BUDGET
        val minScale = if (env.reduceEffects) 0.75f else 1f
        val scale = min(env.density, sqrt(budget / (width * height))).coerceAtLeast(minScale)
        bitmap =
            Bitmap.createBitmap(
                (width * scale).roundToInt().coerceAtLeast(1),
                (height * scale).roundToInt().coerceAtLeast(1),
                Bitmap.Config.ARGB_8888,
            )
        canvas = Canvas(bitmap)
        canvas.scale(scale, scale)
    }
}

internal enum class GlassWeight { REGULAR, MEDIUM, BOLD }

internal fun glassPaint(
    color: Int,
    size: Float,
    weight: GlassWeight = GlassWeight.REGULAR,
    spacing: Float = 0f,
    font: GlassFont = GlassFont.CLEAN,
    shadow: Boolean = false,
): TextPaint =
    TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        textSize = size
        typeface = font.typeface(weight)
        letterSpacing = spacing
        if (shadow) setShadowLayer(2.6f, 0f, 1f, Color.argb(84, 0, 0, 0))
    }

internal enum class GlassInkRole { PRIMARY, SECONDARY, TERTIARY }

/** Text paint in the widget's own font and text colour, so every widget reads as one family. */
internal fun GlassCanvas.ink(
    role: GlassInkRole,
    size: Float,
    weight: GlassWeight = GlassWeight.REGULAR,
    spacing: Float = 0f,
): TextPaint {
    val color =
        when (role) {
            GlassInkRole.PRIMARY -> style.primary
            GlassInkRole.SECONDARY -> style.secondary
            GlassInkRole.TERTIARY -> style.tertiary
        }
    return glassPaint(color, size, weight, spacing, style.font, style.light && style.seeThrough)
}

/** The most vivid colour of the artwork, lifted so it stays readable on a dark glass. */
internal fun dominantColor(bitmap: Bitmap?): Int? {
    if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
    return try {
        val software = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        val small = Bitmap.createScaledBitmap(software, 12, 12, true)
        val hsv = FloatArray(3)
        var best = 0
        var bestScore = -1f
        for (y in 0 until 12) {
            for (x in 0 until 12) {
                val pixel = small.getPixel(x, y)
                Color.colorToHSV(pixel, hsv)
                val score = hsv[1] * hsv[2]
                if (score > bestScore) {
                    bestScore = score
                    best = pixel
                }
            }
        }
        Color.colorToHSV(best, hsv)
        hsv[1] = hsv[1].coerceIn(0.35f, 0.9f)
        hsv[2] = hsv[2].coerceIn(0.75f, 1f)
        Color.HSVToColor(hsv)
    } catch (error: Exception) {
        null
    }
}

private fun softCover(art: Bitmap): Bitmap? =
    try {
        if (art.isRecycled || art.width <= 0 || art.height <= 0) {
            null
        } else {
            val software = art.copy(Bitmap.Config.ARGB_8888, false)
            if (software == null) null else boxBlur(Bitmap.createScaledBitmap(software, 36, 36, true), 3, 2)
        }
    } catch (error: Exception) {
        null
    }

private fun boxBlur(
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

/**
 * The liquid-glass surface.
 *
 * Clear and Tinted leave the card transparent, so the real wallpaper shows through and always lines up.
 * Frosted cuts the matching piece out of a wallpaper picture and blurs it. Dark is the opaque variant.
 */
internal fun GlassCanvas.drawGlassBase(
    art: Bitmap?,
    accent: Int,
    corner: Float = style.corner.toFloat(),
    rim: Boolean = true,
) {
    val resolvedAccent = style.accentColor(accent)
    val rect = RectF(0f, 0f, width, height)
    val clip = Path().apply { addRoundRect(rect, corner, corner, Path.Direction.CW) }
    val layerAlpha = ((100 - style.transparency.coerceIn(0, 100)) * 255 / 100).coerceIn(0, 255)
    val layered = layerAlpha < 255
    if (layered) canvas.saveLayerAlpha(0f, 0f, width, height, layerAlpha)
    canvas.save()
    canvas.clipPath(clip)

    val mode = if (style.background == GlassBackground.FROSTED && env.wallpaper == null) GlassBackground.CLEAR else style.background
    val strength = style.strength.coerceIn(0, 100)
    val bodyAlpha = (6 + strength * 0.34f).toInt()

    when (mode) {
        GlassBackground.DARK -> {
            val base = Paint(Paint.ANTI_ALIAS_FLAG)
            base.shader =
                LinearGradient(
                    0f,
                    0f,
                    width,
                    height,
                    ColorUtils.blendARGB(resolvedAccent, 0xFF0A0A0D.toInt(), 0.80f),
                    0xFF08080A.toInt(),
                    Shader.TileMode.CLAMP,
                )
            canvas.drawRect(rect, base)
            val soft = if (env.reduceEffects) null else art?.let { softCover(it) }
            if (soft != null) {
                val blurPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                blurPaint.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.4f) })
                blurPaint.alpha = 190
                canvas.drawBitmap(soft, null, rect, blurPaint)
                val veil = Paint()
                veil.color = Color.argb(105, 0, 0, 0)
                canvas.drawRect(rect, veil)
            }
        }

        GlassBackground.FROSTED -> {
            val piece = env.wallpaper?.let { frostedPiece(it) }
            if (piece != null) {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(piece, null, rect, paint)
            }
            val veil = Paint()
            veil.color = Color.argb(bodyAlpha, 255, 255, 255)
            canvas.drawRect(rect, veil)
        }

        GlassBackground.TINT -> {
            val body = Paint(Paint.ANTI_ALIAS_FLAG)
            val strong = ColorUtils.setAlphaComponent(resolvedAccent, (30 + strength * 0.9f).toInt().coerceAtMost(200))
            val weak = ColorUtils.setAlphaComponent(resolvedAccent, (10 + strength * 0.3f).toInt())
            body.shader = LinearGradient(width, height, 0f, 0f, strong, weak, Shader.TileMode.CLAMP)
            canvas.drawRect(rect, body)
            val veil = Paint()
            veil.color = Color.argb(bodyAlpha / 2, 255, 255, 255)
            canvas.drawRect(rect, veil)
        }

        GlassBackground.CLEAR -> {
            val veil = Paint()
            veil.color = Color.argb(if (style.light) bodyAlpha else (bodyAlpha * 1.5f).toInt(), 255, 255, 255)
            canvas.drawRect(rect, veil)
        }
    }

    val seeThrough = mode != GlassBackground.DARK
    val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    sheen.shader =
        RadialGradient(
            width * 0.15f,
            0f,
            width * 0.75f,
            Color.argb(if (seeThrough) 40 else 46, 255, 255, 255),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
    canvas.drawRect(rect, sheen)

    val spec = Paint(Paint.ANTI_ALIAS_FLAG)
    spec.shader =
        LinearGradient(
            0f,
            0f,
            0f,
            height * 0.5f,
            Color.argb(if (seeThrough) 50 else 54, 255, 255, 255),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
    canvas.drawRect(RectF(0f, 0f, width, height * 0.5f), spec)

    val shade = Paint(Paint.ANTI_ALIAS_FLAG)
    shade.shader =
        LinearGradient(
            0f,
            height * 0.55f,
            0f,
            height,
            Color.TRANSPARENT,
            Color.argb(if (seeThrough) 38 else 70, 0, 0, 0),
            Shader.TileMode.CLAMP,
        )
    canvas.drawRect(RectF(0f, height * 0.55f, width, height), shade)

    if (mode == GlassBackground.DARK) {
        val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        glow.shader =
            RadialGradient(
                width * 0.92f,
                height,
                width * 0.65f,
                ColorUtils.setAlphaComponent(resolvedAccent, 70),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
        canvas.drawRect(rect, glow)
    }

    canvas.restore()
    if (rim) drawGlassRim(corner)
    if (layered) canvas.restore()
}

/** Cuts the part of the wallpaper that sits behind this widget and blurs it. */
private fun GlassCanvas.frostedPiece(wallpaper: Bitmap): Bitmap? =
    try {
        val sw = env.screenWidthDp
        val sh = env.screenHeightDp
        val factor = max(sw / wallpaper.width, sh / wallpaper.height)
        val offX = (sw - wallpaper.width * factor) / 2f
        val offY = (sh - wallpaper.height * factor) / 2f
        val left = style.posX.coerceIn(0, 100) / 100f * (sw - width).coerceAtLeast(0f)
        val top = style.posY.coerceIn(0, 100) / 100f * (sh - height).coerceAtLeast(0f)
        val srcW = (width / factor).coerceIn(2f, wallpaper.width.toFloat())
        val srcH = (height / factor).coerceIn(2f, wallpaper.height.toFloat())
        val srcL = ((left - offX) / factor).coerceIn(0f, wallpaper.width - srcW)
        val srcT = ((top - offY) / factor).coerceIn(0f, wallpaper.height - srcH)
        val cut = Bitmap.createBitmap(wallpaper, srcL.toInt(), srcT.toInt(), srcW.toInt().coerceAtLeast(1), srcH.toInt().coerceAtLeast(1))
        val blur = style.blur.coerceIn(0, 100)
        val target = if (env.reduceEffects) 36 else (120 - blur).coerceAtLeast(14)
        val small = Bitmap.createScaledBitmap(cut, target, (target * srcH / srcW).toInt().coerceAtLeast(2), true)
        if (blur > 0 && !env.reduceEffects) boxBlur(small, 2, 2) else small
    } catch (error: Exception) {
        null
    }

internal fun GlassCanvas.drawGlassRim(corner: Float = style.corner.toFloat()) {
    val outer = Paint(Paint.ANTI_ALIAS_FLAG)
    outer.style = Paint.Style.STROKE
    outer.strokeWidth = 1.2f
    outer.shader =
        LinearGradient(
            0f,
            0f,
            width,
            height,
            intArrayOf(Color.argb(160, 255, 255, 255), Color.argb(20, 255, 255, 255), Color.argb(20, 255, 255, 255), Color.argb(96, 255, 255, 255)),
            floatArrayOf(0f, 0.35f, 0.65f, 1f),
            Shader.TileMode.CLAMP,
        )
    val outerRect = RectF(0.6f, 0.6f, width - 0.6f, height - 0.6f)
    canvas.drawRoundRect(outerRect, corner - 0.6f, corner - 0.6f, outer)

    val inner = Paint(Paint.ANTI_ALIAS_FLAG)
    inner.style = Paint.Style.STROKE
    inner.strokeWidth = 2.6f
    inner.color = Color.argb(16, 255, 255, 255)
    val innerRect = RectF(2.4f, 2.4f, width - 2.4f, height - 2.4f)
    canvas.drawRoundRect(innerRect, max(corner - 2.4f, 1f), max(corner - 2.4f, 1f), inner)
}

internal fun GlassCanvas.withRoundedClip(
    rect: RectF,
    radius: Float,
    block: () -> Unit,
) {
    canvas.save()
    canvas.clipPath(Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) })
    block()
    canvas.restore()
}

internal fun GlassCanvas.glassCircle(
    cx: Float,
    cy: Float,
    r: Float,
    strength: Int = 34,
    emphasis: Boolean = false,
) {
    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    fill.color = Color.argb(if (emphasis) strength + 22 else strength, 255, 255, 255)
    canvas.drawCircle(cx, cy, r, fill)
    val hi = Paint(Paint.ANTI_ALIAS_FLAG)
    hi.shader =
        LinearGradient(
            cx,
            cy - r,
            cx,
            cy + r,
            Color.argb(if (emphasis) 96 else 70, 255, 255, 255),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
    canvas.drawCircle(cx, cy, r, hi)
    val rim = Paint(Paint.ANTI_ALIAS_FLAG)
    rim.style = Paint.Style.STROKE
    rim.strokeWidth = if (emphasis) 1.3f else 1f
    rim.color = Color.argb(if (emphasis) 130 else 84, 255, 255, 255)
    canvas.drawCircle(cx, cy, r - 0.5f, rim)
}

internal fun GlassCanvas.glassRect(
    rect: RectF,
    radius: Float,
    strength: Int = 30,
) {
    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    fill.color = Color.argb(strength, 255, 255, 255)
    canvas.drawRoundRect(rect, radius, radius, fill)
    val hi = Paint(Paint.ANTI_ALIAS_FLAG)
    hi.shader = LinearGradient(0f, rect.top, 0f, rect.bottom, Color.argb(56, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
    canvas.drawRoundRect(rect, radius, radius, hi)
    val rim = Paint(Paint.ANTI_ALIAS_FLAG)
    rim.style = Paint.Style.STROKE
    rim.strokeWidth = 1f
    rim.color = Color.argb(72, 255, 255, 255)
    val inset = RectF(rect.left + 0.5f, rect.top + 0.5f, rect.right - 0.5f, rect.bottom - 0.5f)
    canvas.drawRoundRect(inset, max(radius - 0.5f, 0f), max(radius - 0.5f, 0f), rim)
}

internal fun GlassCanvas.text(
    value: String,
    x: Float,
    baseline: Float,
    paint: TextPaint,
    maxWidth: Float,
    align: Paint.Align = Paint.Align.LEFT,
) {
    if (value.isEmpty() || maxWidth <= 4f) return
    val fitted = TextUtils.ellipsize(value, paint, maxWidth, TextUtils.TruncateAt.END).toString()
    paint.textAlign = align
    canvas.drawText(fitted, x, baseline, paint)
    paint.textAlign = Paint.Align.LEFT
}

/** Draws up to [maxLines] wrapped lines and returns the height they used. */
internal fun GlassCanvas.paragraph(
    value: String,
    x: Float,
    top: Float,
    maxWidth: Float,
    paint: TextPaint,
    maxLines: Int,
): Float {
    if (value.isEmpty() || maxWidth <= 4f) return 0f
    val layout =
        StaticLayout.Builder
            .obtain(value, 0, value.length, paint, maxWidth.toInt())
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .build()
    canvas.save()
    canvas.translate(x, top)
    layout.draw(canvas)
    canvas.restore()
    return layout.height.toFloat()
}

/** A small glass pill with a label. Returns the x where the pill ends. */
internal fun GlassCanvas.pill(
    label: String,
    x: Float,
    centerY: Float,
    paint: TextPaint,
    strength: Int = 34,
    maxWidth: Float = 200f,
    padX: Float = 9f,
    padY: Float = 4.5f,
): Float {
    val textWidth = min(paint.measureText(label), maxWidth - 2 * padX)
    val boxHeight = paint.textSize + 2 * padY
    val box = RectF(x, centerY - boxHeight / 2, x + textWidth + 2 * padX, centerY + boxHeight / 2)
    glassRect(box, boxHeight / 2, strength)
    text(label, x + padX, centerY + paint.textSize * 0.35f, paint, textWidth)
    return box.right
}

internal fun GlassCanvas.roundImage(
    bitmap: Bitmap?,
    rect: RectF,
    radius: Float,
    accent: Int,
    placeholder: String = "\u266A",
) {
    val resolvedAccent = style.accentColor(accent)
    if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        fill.shader =
            LinearGradient(
                rect.left,
                rect.top,
                rect.right,
                rect.bottom,
                ColorUtils.setAlphaComponent(resolvedAccent, 150),
                ColorUtils.setAlphaComponent(resolvedAccent, 60),
                Shader.TileMode.CLAMP,
            )
        canvas.drawRoundRect(rect, radius, radius, fill)
        val mark = glassPaint(Color.argb(220, 255, 255, 255), rect.height() * 0.46f, GlassWeight.MEDIUM)
        text(placeholder, rect.centerX(), rect.centerY() + mark.textSize * 0.34f, mark, rect.width(), Paint.Align.CENTER)
        return
    }
    val bs = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    val factor = max(rect.width() / bitmap.width, rect.height() / bitmap.height)
    val matrix = Matrix()
    matrix.setScale(factor, factor)
    matrix.postTranslate(
        rect.left + (rect.width() - bitmap.width * factor) / 2f,
        rect.top + (rect.height() - bitmap.height * factor) / 2f,
    )
    bs.setLocalMatrix(matrix)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    paint.shader = bs
    canvas.drawRoundRect(rect, radius, radius, paint)
    val edge = Paint(Paint.ANTI_ALIAS_FLAG)
    edge.style = Paint.Style.STROKE
    edge.strokeWidth = 1f
    edge.color = Color.argb(60, 255, 255, 255)
    val inset = RectF(rect.left + 0.5f, rect.top + 0.5f, rect.right - 0.5f, rect.bottom - 0.5f)
    canvas.drawRoundRect(inset, max(radius - 0.5f, 0f), max(radius - 0.5f, 0f), edge)
}

internal fun GlassCanvas.circleImage(
    bitmap: Bitmap?,
    cx: Float,
    cy: Float,
    r: Float,
    accent: Int,
    ring: Int = Color.argb(120, 255, 255, 255),
    ringWidth: Float = 1.5f,
    placeholder: String = "\u266A",
) {
    roundImage(bitmap, RectF(cx - r, cy - r, cx + r, cy + r), r, accent, placeholder)
    val stroke = Paint(Paint.ANTI_ALIAS_FLAG)
    stroke.style = Paint.Style.STROKE
    stroke.strokeWidth = ringWidth
    stroke.color = ring
    canvas.drawCircle(cx, cy, r + ringWidth / 2f, stroke)
}

internal enum class GlassIcon { PLAY, PAUSE, NEXT, PREVIOUS, HEART }

internal fun GlassCanvas.icon(
    kind: GlassIcon,
    cx: Float,
    cy: Float,
    size: Float,
    color: Int,
) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.color = color
    paint.style = Paint.Style.FILL
    paint.pathEffect = CornerPathEffect(size * 0.1f)
    when (kind) {
        GlassIcon.PLAY -> {
            val path = Path()
            path.moveTo(cx - size * 0.26f, cy - size * 0.38f)
            path.lineTo(cx - size * 0.26f, cy + size * 0.38f)
            path.lineTo(cx + size * 0.40f, cy)
            path.close()
            canvas.drawPath(path, paint)
        }

        GlassIcon.PAUSE -> {
            val barWidth = size * 0.22f
            val barHeight = size * 0.72f
            canvas.drawRoundRect(
                RectF(cx - size * 0.28f, cy - barHeight / 2, cx - size * 0.28f + barWidth, cy + barHeight / 2),
                barWidth / 3,
                barWidth / 3,
                paint,
            )
            canvas.drawRoundRect(
                RectF(cx + size * 0.28f - barWidth, cy - barHeight / 2, cx + size * 0.28f, cy + barHeight / 2),
                barWidth / 3,
                barWidth / 3,
                paint,
            )
        }

        GlassIcon.NEXT -> {
            val path = Path()
            path.moveTo(cx - size * 0.38f, cy - size * 0.34f)
            path.lineTo(cx - size * 0.38f, cy + size * 0.34f)
            path.lineTo(cx + size * 0.20f, cy)
            path.close()
            canvas.drawPath(path, paint)
            canvas.drawRoundRect(
                RectF(cx + size * 0.26f, cy - size * 0.34f, cx + size * 0.38f, cy + size * 0.34f),
                size * 0.04f,
                size * 0.04f,
                paint,
            )
        }

        GlassIcon.PREVIOUS -> {
            canvas.save()
            canvas.scale(-1f, 1f, cx, cy)
            icon(GlassIcon.NEXT, cx, cy, size, color)
            canvas.restore()
        }

        GlassIcon.HEART -> {
            val x = cx - size / 2
            val y = cy - size / 2
            val path = Path()
            path.moveTo(cx, y + size * 0.92f)
            path.cubicTo(x - size * 0.12f, y + size * 0.55f, x + size * 0.0f, y + size * 0.1f, x + size * 0.28f, y + size * 0.1f)
            path.cubicTo(x + size * 0.42f, y + size * 0.1f, cx, y + size * 0.2f, cx, y + size * 0.32f)
            path.cubicTo(cx, y + size * 0.2f, x + size * 0.58f, y + size * 0.1f, x + size * 0.72f, y + size * 0.1f)
            path.cubicTo(x + size * 1.0f, y + size * 0.1f, x + size * 1.12f, y + size * 0.55f, cx, y + size * 0.92f)
            path.close()
            canvas.drawPath(path, paint)
        }
    }
}

private fun flamePath(
    cx: Float,
    cy: Float,
    w: Float,
    h: Float,
): Path {
    val path = Path()
    path.moveTo(cx, cy - h / 2)
    path.cubicTo(cx + w * 0.15f, cy - h * 0.2f, cx + w * 0.5f, cy, cx + w * 0.5f, cy + h * 0.22f)
    path.cubicTo(cx + w * 0.5f, cy + h * 0.42f, cx + w * 0.28f, cy + h / 2, cx, cy + h / 2)
    path.cubicTo(cx - w * 0.28f, cy + h / 2, cx - w * 0.5f, cy + h * 0.42f, cx - w * 0.5f, cy + h * 0.22f)
    path.cubicTo(cx - w * 0.5f, cy - h * 0.02f, cx - w * 0.1f, cy - h * 0.25f, cx, cy - h / 2)
    path.close()
    return path
}

internal fun GlassCanvas.flame(
    cx: Float,
    cy: Float,
    w: Float,
    h: Float,
    top: Int,
    bottom: Int,
    alpha: Int = 255,
) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.shader = LinearGradient(cx, cy - h / 2, cx, cy + h / 2, top, bottom, Shader.TileMode.CLAMP)
    paint.alpha = alpha
    canvas.drawPath(flamePath(cx, cy, w, h), paint)
    val core = Paint(Paint.ANTI_ALIAS_FLAG)
    core.color = Color.argb((110 * alpha) / 255, 255, 255, 255)
    canvas.drawPath(flamePath(cx, cy + h * 0.2f, w * 0.48f, h * 0.5f), core)
}

/** A thin rounded progress bar. */
internal fun GlassCanvas.progressBar(
    left: Float,
    top: Float,
    barWidth: Float,
    barHeight: Float,
    fraction: Float,
    startColor: Int,
    endColor: Int,
) {
    val track = Paint(Paint.ANTI_ALIAS_FLAG)
    track.color = Color.argb(46, 255, 255, 255)
    canvas.drawRoundRect(RectF(left, top, left + barWidth, top + barHeight), barHeight / 2, barHeight / 2, track)
    val filled = barWidth * fraction.coerceIn(0f, 1f)
    if (filled > 0.5f) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        fill.shader = LinearGradient(left, 0f, left + max(filled, 1f), 0f, startColor, endColor, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(RectF(left, top, left + filled, top + barHeight), barHeight / 2, barHeight / 2, fill)
    }
}
