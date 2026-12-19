/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.components.lyrics.words

import androidx.compose.runtime.RememberObserver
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
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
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
import com.metrolist.shared.ui.utils.glyphMaskAtlasSupported
import com.metrolist.shared.ui.utils.sealAtlasPage
import com.metrolist.shared.utils.isDesktop
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

// Atlas pages are square. 1 MiB as Alpha8, so a page re-upload after new masks land stays cheap.
private const val ATLAS_PAGE_SIDE = 1024

// Edge-extruded border around every mask. Bilinear taps reach one texel past the source rect and the platform
// may not clamp them to it, so the border carries the same texels a standalone clamped bitmap would return.
private const val ATLAS_GUTTER = 2
private const val ATLAS_MAX_BYTES = 16L * 1024L * 1024L
private const val ATLAS_SHELF_ROUNDING = 8

// Longest mask side; the same bound ClusterMaskCache applies, so both paths pick identical raster scales.
private const val MASK_MAX_SIDE = 2048f

private val sharedGlyphMaskAtlas by lazy { GlyphMaskAtlas() }

/** The process-wide atlas, or null where the platform keeps standalone mask bitmaps. */
internal fun defaultGlyphMaskAtlas(): GlyphMaskAtlas? = if (glyphMaskAtlasSupported) sharedGlyphMaskAtlas else null

private fun atlasMaskConfig(): ImageBitmapConfig = if (isDesktop) ImageBitmapConfig.Argb8888 else ImageBitmapConfig.Alpha8

/** A mask's pixels inside an atlas page, without its gutter. */
internal class GlyphMaskSlice(
    val page: GlyphMaskAtlasPage,
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
) {
    internal var released = false
}

internal class GlyphMaskAtlasPage(
    val side: Int,
    config: ImageBitmapConfig,
) {
    private class Shelf(
        val top: Int,
        val height: Int,
    ) {
        var cursor = 0
    }

    var image: ImageBitmap = ImageBitmap(side, side, config)
        private set

    var canvas: Canvas? = Canvas(image)
        private set

    var sealed = false
        private set

    var liveSlices = 0

    private val shelves = ArrayList<Shelf>()
    private var nextShelfTop = 0
    private var epoch = 0
    private var shader: Shader? = null
    private var shaderEpoch = -1

    /** Reserves a slot; the slot's top-left corner, or null when this page has no room. */
    fun allocate(
        slotWidth: Int,
        slotHeight: Int,
    ): IntOffset? {
        if (sealed) return null
        var best: Shelf? = null
        val maxShelfHeight = slotHeight + max(ATLAS_SHELF_ROUNDING, slotHeight / 4)
        for (shelf in shelves) {
            // Reuse a shelf only when it wastes little height.
            if (shelf.height < slotHeight || shelf.height > maxShelfHeight) continue
            if (shelf.cursor + slotWidth > side) continue
            if (best == null || shelf.height < best.height) best = shelf
        }
        if (best == null) {
            val shelfHeight = min(roundUp(slotHeight, ATLAS_SHELF_ROUNDING), side - nextShelfTop)
            if (shelfHeight < slotHeight) return null
            best = Shelf(nextShelfTop, shelfHeight)
            shelves += best
            nextShelfTop += shelfHeight
        }
        val left = best.cursor
        best.cursor += slotWidth
        return IntOffset(left, best.top)
    }

    fun markChanged() {
        epoch++
    }

    /** The page takes no further writes, so the platform may treat its pixels as final. */
    fun seal() {
        if (sealed) return
        image = image.sealAtlasPage()
        // The cached shader still samples the previous mutable bitmap; drop it so filteredShader() rebuilds.
        shader = null
        canvas = null
        sealed = true
        epoch++
    }

    // One sampling shader serves every mask on the page. It is rebuilt only after a write, because a shader made
    // before the write may not see the new pixels.
    fun filteredShader(): Shader? {
        if (shaderEpoch != epoch) {
            shader = image.filteredImageShader()
            shaderEpoch = epoch
        }
        return shader
    }

    private fun roundUp(
        value: Int,
        multiple: Int,
    ) = (value + multiple - 1) / multiple * multiple
}

/**
 * Packs glyph masks from many clusters and lines into a few shared bitmap pages, so the active lines bind a handful
 * of textures instead of one per cluster.
 *
 * Pages fill in order. A full page is sealed and never written again; only the newest page takes writes. A page is
 * dropped as soon as every slice on it is released, and the bitmap lives on only while a recorded frame still draws
 * it. Allocation is bounded by [maxBytes]; a mask that is too large or arrives once the budget is spent gets no
 * slice and the caller keeps a standalone bitmap for it.
 *
 * Not thread safe: use from the main thread.
 */
internal class GlyphMaskAtlas(
    val config: ImageBitmapConfig = atlasMaskConfig(),
    private val pageSide: Int = ATLAS_PAGE_SIDE,
    maxBytes: Long = ATLAS_MAX_BYTES,
) {
    private val bytesPerPixel = if (config == ImageBitmapConfig.Alpha8) 1L else 4L
    private val maxPages = max(1L, maxBytes / (pageSide.toLong() * pageSide * bytesPerPixel)).toInt()
    private val pages = ArrayList<GlyphMaskAtlasPage>()
    private var openPage: GlyphMaskAtlasPage? = null
    private val rasterScope = CanvasDrawScope()

    fun allocate(
        width: Int,
        height: Int,
    ): GlyphMaskSlice? {
        val slotWidth = width + ATLAS_GUTTER * 2
        val slotHeight = height + ATLAS_GUTTER * 2
        if (slotWidth > pageSide || slotHeight > pageSide) return null
        // A mask taking over a quarter of a page would strand the shelves around it.
        if (slotWidth.toLong() * slotHeight * 4L > pageSide.toLong() * pageSide) return null

        val open = openPage
        val openSlot = open?.allocate(slotWidth, slotHeight)
        if (open != null && openSlot != null) return sliceAt(open, openSlot, width, height)

        if (pages.size >= maxPages) return null
        open?.seal()
        val fresh = GlyphMaskAtlasPage(pageSide, config)
        val freshSlot = fresh.allocate(slotWidth, slotHeight) ?: return null
        pages += fresh
        openPage = fresh
        return sliceAt(fresh, freshSlot, width, height)
    }

    private fun sliceAt(
        page: GlyphMaskAtlasPage,
        slot: IntOffset,
        width: Int,
        height: Int,
    ): GlyphMaskSlice {
        page.liveSlices++
        return GlyphMaskSlice(page, slot.x + ATLAS_GUTTER, slot.y + ATLAS_GUTTER, width, height)
    }

    fun release(slice: GlyphMaskSlice) {
        if (slice.released) return
        slice.released = true
        val page = slice.page
        page.liveSlices--
        if (page.liveSlices == 0) {
            pages.remove(page)
            if (openPage === page) openPage = null
        }
    }

    /**
     * Copies [source], exactly the slice's width by height, into the slice and extrudes its edge texels
     * into the gutter.
     */
    fun write(
        slice: GlyphMaskSlice,
        source: ImageBitmap,
        density: Density,
    ) {
        val page = slice.page
        val pageCanvas = checkNotNull(page.canvas) { "Glyph mask atlas page is sealed" }
        val l = slice.left
        val t = slice.top
        val w = slice.width
        val h = slice.height
        val g = ATLAS_GUTTER
        rasterScope.draw(density, LayoutDirection.Ltr, pageCanvas, Size(page.side.toFloat(), page.side.toFloat())) {
            blit(source, 0, 0, w, h, l, t, w, h)
            blit(source, 0, 0, w, 1, l, t - g, w, g)
            blit(source, 0, h - 1, w, 1, l, t + h, w, g)
            blit(source, 0, 0, 1, h, l - g, t, g, h)
            blit(source, w - 1, 0, 1, h, l + w, t, g, h)
            blit(source, 0, 0, 1, 1, l - g, t - g, g, g)
            blit(source, w - 1, 0, 1, 1, l + w, t - g, g, g)
            blit(source, 0, h - 1, 1, 1, l - g, t + h, g, g)
            blit(source, w - 1, h - 1, 1, 1, l + w, t + h, g, g)
        }
        page.markChanged()
    }

    // Nearest sampling at integer rects copies texels exactly; stretching a one texel strip replicates it.
    private fun DrawScope.blit(
        source: ImageBitmap,
        srcX: Int,
        srcY: Int,
        srcW: Int,
        srcH: Int,
        dstX: Int,
        dstY: Int,
        dstW: Int,
        dstH: Int,
    ) = drawImage(
        image = source,
        srcOffset = IntOffset(srcX, srcY),
        srcSize = IntSize(srcW, srcH),
        dstOffset = IntOffset(dstX, dstY),
        dstSize = IntSize(dstW, dstH),
        blendMode = BlendMode.Src,
        filterQuality = FilterQuality.None,
    )
}

/**
 * Per-line mask store for Braccato: the same masks [ClusterMaskCache] builds, placed in the shared [atlas] when
 * it has room and otherwise kept as a standalone bitmap, exactly as before. Slices go back to the atlas when the
 * owning composition forgets this object.
 */
internal class AtlasClusterMasks(
    private val clusterCount: Int,
    val padPx: Float,
    private val atlas: GlyphMaskAtlas? = defaultGlyphMaskAtlas(),
) : RememberObserver {
    private val slices = arrayOfNulls<GlyphMaskSlice>(clusterCount)
    private val scales = FloatArray(clusterCount)
    private var standalone: ClusterMaskCache? = null
    private var released = false
    private val rasterScope = CanvasDrawScope()
    private val white = SolidColor(Color.White)

    val pastTint = TintFilterCache()
    val inactiveTint = TintFilterCache()

    fun has(idx: Int): Boolean = slices[idx] != null || standalone?.peek(idx) != null

    fun sliceOf(idx: Int): GlyphMaskSlice? = slices[idx]

    fun standaloneMask(idx: Int): ImageBitmap? = standalone?.peek(idx)

    fun scaleOf(idx: Int): Float = if (slices[idx] != null) scales[idx] else standalone?.scaleOf(idx) ?: 0f

    fun obtain(
        idx: Int,
        layout: TextLayoutResult,
        density: Density,
    ) {
        if (released || has(idx)) return
        if (atlas != null && obtainFromAtlas(atlas, idx, layout, density)) return
        val cache = standalone ?: ClusterMaskCache(clusterCount, padPx).also { standalone = it }
        cache.obtain(idx, layout, density)
    }

    private fun obtainFromAtlas(
        atlas: GlyphMaskAtlas,
        idx: Int,
        layout: TextLayoutResult,
        density: Density,
    ): Boolean {
        // Same sizing and raster as ClusterMaskCache.obtain, so a mask looks identical wherever it lives.
        val lw = max(1f, layout.size.width + padPx * 2f)
        val lh = max(1f, layout.size.height + padPx * 2f)
        val s = min(MASK_RASTER_SCALE, MASK_MAX_SIDE / max(lw, lh))
        val w = ceil(lw * s).toInt().coerceIn(1, MASK_MAX_SIDE.toInt())
        val h = ceil(lh * s).toInt().coerceIn(1, MASK_MAX_SIDE.toInt())

        val slice = atlas.allocate(w, h) ?: return false
        val raster = ImageBitmap(w, h, atlas.config)
        rasterScope.draw(density, LayoutDirection.Ltr, Canvas(raster), Size(w.toFloat(), h.toFloat())) {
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
        atlas.write(slice, raster, density)
        slices[idx] = slice
        scales[idx] = s
        return true
    }

    private fun release() {
        if (released) return
        released = true
        val owner = atlas ?: return
        for (i in slices.indices) {
            slices[i]?.let(owner::release)
            slices[i] = null
        }
    }

    override fun onRemembered() = Unit

    override fun onForgotten() = release()

    override fun onAbandoned() = release()
}

/** Draws cluster [idx]'s mask like [drawMaskTinted]; draws nothing when the cluster has no mask yet. */
internal fun DrawScope.drawClusterMaskTinted(
    masks: AtlasClusterMasks,
    idx: Int,
    filter: ColorFilter,
    alpha: Float = 1f,
    blendMode: BlendMode = BlendMode.SrcOver,
) {
    val slice = masks.sliceOf(idx)
    if (slice == null) {
        val mask = masks.standaloneMask(idx) ?: return
        drawMaskTinted(mask, masks.scaleOf(idx), masks.padPx, filter, alpha, blendMode)
        return
    }
    val inv = 1f / masks.scaleOf(idx)
    val padM = masks.padPx * masks.scaleOf(idx)
    withTransform({
        scale(inv, inv, Offset.Zero)
        translate(-padM, -padM)
    }) {
        drawImage(
            image = slice.page.image,
            srcOffset = IntOffset(slice.left, slice.top),
            srcSize = IntSize(slice.width, slice.height),
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(slice.width, slice.height),
            alpha = alpha,
            colorFilter = filter,
            blendMode = blendMode,
            filterQuality = FilterQuality.Low,
        )
    }
}

/** Draws cluster [idx]'s mask like [drawMaskGradient]; draws nothing when the cluster has no mask yet. */
internal fun DrawScope.drawClusterMaskGradient(
    masks: AtlasClusterMasks,
    idx: Int,
    startX: Float,
    endX: Float,
    colors: List<Color>,
    stops: List<Float>? = null,
    alpha: Float = 1f,
) {
    val slice = masks.sliceOf(idx)
    if (slice == null) {
        val mask = masks.standaloneMask(idx) ?: return
        drawMaskGradient(mask, masks.scaleOf(idx), masks.padPx, startX, endX, colors, stops, alpha)
        return
    }
    val maskScale = masks.scaleOf(idx)
    val inv = 1f / maskScale
    val padM = masks.padPx * maskScale
    val left = slice.left.toFloat()
    val top = slice.top.toFloat()
    val size = Size(slice.width.toFloat(), slice.height.toFloat())
    val maskShader = slice.page.filteredShader()
    if (maskShader != null) {
        // The page shader samples in atlas texels, so shift the local space until this mask's texels land where a
        // standalone mask's would, and shift the gradient with it.
        val gradient =
            LinearGradientShader(
                from = Offset(startX * maskScale + padM + left, 0f),
                to = Offset(endX * maskScale + padM + left, 0f),
                colors = colors,
                colorStops = stops,
            )
        withTransform({
            scale(inv, inv, Offset.Zero)
            translate(-padM - left, -padM - top)
        }) {
            val shader = CompositeShader(dst = maskShader, src = gradient, blendMode = BlendMode.SrcIn)
            drawRect(brush = ShaderBrush(shader), topLeft = Offset(left, top), size = size, alpha = alpha)
        }
    } else {
        val gradient =
            LinearGradientShader(
                from = Offset(startX * maskScale + padM, 0f),
                to = Offset(endX * maskScale + padM, 0f),
                colors = colors,
                colorStops = stops,
            )
        withTransform({
            scale(inv, inv, Offset.Zero)
            translate(-padM, -padM)
        }) {
            val canvas = drawContext.canvas
            atlasMaskLayerPaint.alpha = alpha
            canvas.saveLayer(Rect(Offset.Zero, size), atlasMaskLayerPaint)
            drawImage(
                image = slice.page.image,
                srcOffset = IntOffset(slice.left, slice.top),
                srcSize = IntSize(slice.width, slice.height),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(slice.width, slice.height),
                filterQuality = FilterQuality.Low,
            )
            drawRect(brush = ShaderBrush(gradient), size = size, blendMode = BlendMode.SrcIn)
            canvas.restore()
        }
    }
}

private val atlasMaskLayerPaint = Paint()
