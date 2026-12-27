/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.components.lyrics.words

import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositeShader
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.metrolist.shared.ui.utils.filteredImageShader
import com.metrolist.shared.ui.utils.finalizeMaskPixels
import com.metrolist.shared.utils.isDesktop
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

internal class TintFilterCache {
    private var color = Color.Unspecified
    private var filter: ColorFilter? = null

    fun get(target: Color): ColorFilter {
        val cached = filter
        if (cached != null && target == color) return cached
        return ColorFilter.tint(target).also {
            filter = it
            color = target
        }
    }
}

internal class SolidColorCache {
    private var color = Color.Unspecified
    private var brush: SolidColor? = null

    fun get(target: Color): SolidColor {
        val cached = brush
        if (cached != null && target == color) return cached
        return SolidColor(target).also {
            brush = it
            color = target
        }
    }
}

internal class ColorAlphaCache {
    private var baseColor = Color.Unspecified
    private var alpha = -1f
    private var cachedColor = Color.Unspecified

    fun get(
        base: Color,
        a: Float,
    ): Color {
        if (base == baseColor && a == alpha) return cachedColor
        val c = base.copy(alpha = a)
        baseColor = base
        alpha = a
        cachedColor = c
        return c
    }
}

internal class GlowShadowTable(
    val blurRadius: Float,
    private val steps: Int = 100,
) {
    private val table =
        Array(steps + 1) { i ->
            Shadow(
                color = Color.White.copy(alpha = i.toFloat() / steps),
                offset = Offset.Zero,
                blurRadius = blurRadius,
            )
        }

    fun get(alpha: Float): Shadow {
        val idx = (alpha * steps).toInt().coerceIn(0, steps)
        return table[idx]
    }
}

internal class ClusterMaskCache(
    count: Int,
    val padPx: Float,
) {
    private val bitmaps = arrayOfNulls<ImageBitmap>(count)
    private val scales = FloatArray(count)
    private val rasterScope = CanvasDrawScope()
    private val white = SolidColor(Color.White)
    private val maskConfig = if (isDesktop) ImageBitmapConfig.Argb8888 else ImageBitmapConfig.Alpha8

    private val glowBitmaps = arrayOfNulls<ImageBitmap>(count)
    private val glowScales = FloatArray(count)
    private val glowFill = SolidColor(Color.White.copy(alpha = 0f))
    val glowFilter: ColorFilter = ColorFilter.tint(Color.White)

    fun glowScaleOf(idx: Int): Float = glowScales[idx]

    fun hasGlow(idx: Int): Boolean = glowBitmaps[idx] != null

    fun peek(idx: Int): ImageBitmap? = bitmaps[idx]

    fun peekGlow(idx: Int): ImageBitmap? = glowBitmaps[idx]

    fun obtainGlow(
        idx: Int,
        layout: TextLayoutResult,
        blurRadius: Float,
        density: Density,
    ): ImageBitmap {
        val existing = glowBitmaps[idx]
        if (existing != null) return existing

        val lw = max(1f, layout.size.width + padPx * 2f)
        val lh = max(1f, layout.size.height + padPx * 2f)
        val s = min(GLOW_RASTER_SCALE, MAX_MASK_SIDE / max(lw, lh))
        val w = ceil(lw * s).toInt().coerceIn(1, MAX_MASK_SIDE.toInt())
        val h = ceil(lh * s).toInt().coerceIn(1, MAX_MASK_SIDE.toInt())

        val bmp = ImageBitmap(w, h, maskConfig)

        val fullW = ceil(lw).toInt().coerceIn(1, MAX_GLOW_FULL_SIDE)
        val fullH = ceil(lh).toInt().coerceIn(1, MAX_GLOW_FULL_SIDE)
        val full = ImageBitmap(fullW, fullH, maskConfig)
        rasterScope.draw(density, LayoutDirection.Ltr, Canvas(full), Size(fullW.toFloat(), fullH.toFloat())) {
            drawRect(color = Color.Transparent, blendMode = BlendMode.Clear)
            drawText(
                textLayoutResult = layout,
                topLeft = Offset(padPx, padPx),
                brush = glowFill,
                shadow = Shadow(color = Color.White, offset = Offset.Zero, blurRadius = blurRadius),
            )
        }
        rasterScope.draw(density, LayoutDirection.Ltr, Canvas(bmp), Size(w.toFloat(), h.toFloat())) {
            drawRect(color = Color.Transparent, blendMode = BlendMode.Clear)
            withTransform({ scale(s, s, Offset.Zero) }) {
                drawImage(
                    image = full,
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(fullW, fullH),
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(fullW, fullH),
                    filterQuality = FilterQuality.Medium,
                )
            }
        }
        val finalBmp = bmp.finalizeMaskPixels()
        glowBitmaps[idx] = finalBmp
        glowScales[idx] = s
        return finalBmp
    }

    val pastTint = TintFilterCache()
    val unlitTint = TintFilterCache()
    val inactiveTint = TintFilterCache()

    suspend fun prewarmSliced(
        count: Int,
        density: Density,
        layoutOf: (Int) -> TextLayoutResult,
        glowBlurOf: (Int) -> Float,
    ) {
        var mark = TimeSource.Monotonic.markNow()

        suspend fun yieldIfOverBudget() {
            if (mark.elapsedNow() >= PREWARM_FRAME_BUDGET) {
                withFrameNanos { }
                mark = TimeSource.Monotonic.markNow()
            }
        }
        for (idx in 0 until count) {
            obtain(idx, layoutOf(idx), density)
            yieldIfOverBudget()
            val blur = glowBlurOf(idx)
            if (blur > 0f && !hasGlow(idx)) {
                obtainGlow(idx, layoutOf(idx), blur, density)
                yieldIfOverBudget()
            }
        }
    }

    fun scaleOf(idx: Int): Float = scales[idx]

    fun obtain(
        idx: Int,
        layout: TextLayoutResult,
        density: Density,
    ): ImageBitmap {
        val existing = bitmaps[idx]
        if (existing != null) return existing

        val lw = max(1f, layout.size.width + padPx * 2f)
        val lh = max(1f, layout.size.height + padPx * 2f)
        val s = min(MASK_RASTER_SCALE, MAX_MASK_SIDE / max(lw, lh))
        val w = ceil(lw * s).toInt().coerceIn(1, MAX_MASK_SIDE.toInt())
        val h = ceil(lh * s).toInt().coerceIn(1, MAX_MASK_SIDE.toInt())

        val bmp = ImageBitmap(w, h, maskConfig)
        rasterScope.draw(density, LayoutDirection.Ltr, Canvas(bmp), Size(w.toFloat(), h.toFloat())) {
            drawRect(color = Color.Transparent, blendMode = BlendMode.Clear)
            withTransform({ scale(s, s, Offset.Zero) }) {
                drawText(
                    textLayoutResult = layout,
                    topLeft = Offset(padPx, padPx),
                    brush = white,
                    shadow = LyricsClearShadow,
                )
            }
        }
        val finalBmp = bmp.finalizeMaskPixels()
        bitmaps[idx] = finalBmp
        scales[idx] = s
        return finalBmp
    }

    private companion object {
        const val MAX_MASK_SIDE = 2048f
        const val MAX_GLOW_FULL_SIDE = 4096
    }
}

internal const val MASK_RASTER_SCALE = 1.25f
internal const val GLOW_RASTER_SCALE = 0.5f
internal val PREWARM_FRAME_BUDGET = 3.milliseconds

internal const val WIPE_PAST = 0
internal const val WIPE_UNLIT = 1
internal const val WIPE_BAND = 2

internal class WipeResult {
    var mode = WIPE_UNLIT
    var bandStart = 0f
    var bandEnd = 0f
}

internal fun computeWipe(
    vc: VisualCluster,
    isRtlLine: Boolean,
    lineStart: Float,
    lineWidth: Float,
    localStart: Float,
    localEnd: Float,
    activeSylIdx: Int,
    activeLineIdx: Int,
    curGX: Float,
    isActiveSylLastOfLine: Boolean,
    activeSylProgress: Float,
    gradientWidth: Float,
    out: WipeResult,
) = computeWipe(
    syllableIndex = vc.syllableIndex,
    lastSyllableIndex = vc.lastSyllableIndex,
    clusterLineIdx = vc.lineIdx,
    clusterWidth = vc.width,
    isRtlLine = isRtlLine,
    lineStart = lineStart,
    lineWidth = lineWidth,
    localStart = localStart,
    localEnd = localEnd,
    activeSylIdx = activeSylIdx,
    activeLineIdx = activeLineIdx,
    curGX = curGX,
    isActiveSylLastOfLine = isActiveSylLastOfLine,
    activeSylProgress = activeSylProgress,
    gradientWidth = gradientWidth,
    out = out,
)

internal fun computeWipe(
    syllableIndex: Int,
    lastSyllableIndex: Int,
    clusterLineIdx: Int,
    clusterWidth: Float,
    isRtlLine: Boolean,
    lineStart: Float,
    lineWidth: Float,
    localStart: Float,
    localEnd: Float,
    activeSylIdx: Int,
    activeLineIdx: Int,
    curGX: Float,
    isActiveSylLastOfLine: Boolean,
    activeSylProgress: Float,
    gradientWidth: Float,
    out: WipeResult,
) {
    val halfGradientWidth = gradientWidth / 2f

    val lastSylIdx = if (lastSyllableIndex != -1) lastSyllableIndex else syllableIndex
    val isPartOfActiveSyl = syllableIndex != -1 && activeSylIdx in syllableIndex..lastSylIdx
    val effectiveLineIdx = if (isPartOfActiveSyl) clusterLineIdx else activeLineIdx

    val rawLocalX = curGX - lineStart
    if (syllableIndex != -1 && activeSylIdx >= 0 && lastSylIdx < activeSylIdx) {
        out.mode = WIPE_PAST
        return
    }
    val brushShift =
        if (clusterLineIdx == effectiveLineIdx && isActiveSylLastOfLine) {
            activeSylProgress * halfGradientWidth
        } else {
            0f
        }

    val localX =
        when {
            activeSylIdx == -1 -> -gradientWidth * 2f
            isPartOfActiveSyl -> rawLocalX + brushShift
            clusterLineIdx < activeLineIdx -> lineWidth + gradientWidth * 2f
            clusterLineIdx > activeLineIdx -> -gradientWidth * 2f
            else -> rawLocalX + brushShift
        }

    if (localX >= localEnd + halfGradientWidth) {
        out.mode = WIPE_PAST
        return
    }
    if (localX <= localStart - halfGradientWidth) {
        out.mode = WIPE_UNLIT
        return
    }

    out.mode = WIPE_BAND
    val relWiperX = localX - localStart
    if (localX < halfGradientWidth) {
        val growProgress = (localX / halfGradientWidth).coerceIn(0f, 1f)
        val growWidth = max(0.1f, gradientWidth * growProgress)
        if (isRtlLine) {
            out.bandStart = clusterWidth + localStart
            out.bandEnd = clusterWidth + localStart - growWidth
        } else {
            out.bandStart = -localStart
            out.bandEnd = growWidth - localStart
        }
    } else {
        if (isRtlLine) {
            out.bandStart = clusterWidth - (relWiperX - halfGradientWidth)
            out.bandEnd = clusterWidth - (relWiperX + halfGradientWidth)
        } else {
            out.bandStart = relWiperX - halfGradientWidth
            out.bandEnd = relWiperX + halfGradientWidth
        }
    }
}

internal fun DrawScope.drawMaskTinted(
    mask: ImageBitmap,
    maskScale: Float,
    padPx: Float,
    filter: ColorFilter,
    alpha: Float = 1f,
    blendMode: BlendMode = BlendMode.SrcOver,
) {
    val inv = 1f / maskScale
    val padM = padPx * maskScale
    withTransform({
        scale(inv, inv, Offset.Zero)
        translate(-padM, -padM)
    }) {
        drawImage(
            image = mask,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(mask.width, mask.height),
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(mask.width, mask.height),
            alpha = alpha,
            colorFilter = filter,
            blendMode = blendMode,
            filterQuality = FilterQuality.Low,
        )
    }
}

internal fun DrawScope.drawMaskBand(
    mask: ImageBitmap,
    maskScale: Float,
    padPx: Float,
    wipe: WipeResult,
    lit: Color,
    unlit: Color,
) = drawMaskGradient(mask, maskScale, padPx, wipe.bandStart, wipe.bandEnd, listOf(lit, lit, unlit, unlit), BAND_STOPS)

private val BAND_STOPS = listOf(0f, 0.1f, 0.9f, 1f)

// Masks the gradient in one shader. saveLayer + BlendMode.SrcIn drew the band as a solid box on Direct3D.
// Platforms without a filtered mask shader fall back to that layer.
internal fun DrawScope.drawMaskGradient(
    mask: ImageBitmap,
    maskScale: Float,
    padPx: Float,
    startX: Float,
    endX: Float,
    colors: List<Color>,
    stops: List<Float>? = null,
    alpha: Float = 1f,
) {
    val inv = 1f / maskScale
    val padM = padPx * maskScale
    val gradient =
        LinearGradientShader(
            from = Offset(startX * maskScale + padM, 0f),
            to = Offset(endX * maskScale + padM, 0f),
            colors = colors,
            colorStops = stops,
        )
    val maskShader = mask.filteredImageShader()
    val size = Size(mask.width.toFloat(), mask.height.toFloat())
    withTransform({
        scale(inv, inv, Offset.Zero)
        translate(-padM, -padM)
    }) {
        if (maskShader != null) {
            val shader = CompositeShader(dst = maskShader, src = gradient, blendMode = BlendMode.SrcIn)
            drawRect(brush = ShaderBrush(shader), size = size, alpha = alpha)
        } else {
            val canvas = drawContext.canvas
            maskLayerPaint.alpha = alpha
            canvas.saveLayer(Rect(Offset.Zero, size), maskLayerPaint)
            drawImage(
                image = mask,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(mask.width, mask.height),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(mask.width, mask.height),
                filterQuality = FilterQuality.Low,
            )
            drawRect(brush = ShaderBrush(gradient), size = size, blendMode = BlendMode.SrcIn)
            canvas.restore()
        }
    }
}

private val maskLayerPaint = Paint()
