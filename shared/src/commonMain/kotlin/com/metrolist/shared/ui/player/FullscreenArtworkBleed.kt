/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.metrolist.shared.ui.components.lyrics.lyricsContrastScrimAlpha
import com.metrolist.shared.ui.theme.contrastRatio
import com.metrolist.shared.ui.utils.pixelsToImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random
import androidx.compose.ui.graphics.Canvas as GraphicsCanvas

// Blur radii in px at REFERENCE_WIDTH. The steps are fine at the low end so the first blurred rows are not a visible band.
private val BLUR_RADII = floatArrayOf(0f, 1f, 2f, 3.5f, 5.5f, 8f, 11f, 15f, 20f, 27f, 36f, 48f, 63f, 82f, 105f, 135f, 170f, 210f, 250f)
private const val REFERENCE_WIDTH = 1080f
private const val BLUR_START = 0.84f
private const val BLUR_END = 1.60f

// A steep start keeps the first blurred rows indistinguishable from the sharp art.
private const val BLUR_CURVE = 1.8f
private const val BLUR_PASSES = 3
private const val TONE_START = 0.90f
private const val TONE_SPAN = 0.95f
private const val TONE_STRENGTH = 0.90f
private const val SHADOW_LOW = 0.10f
private const val SHADOW_HIGH = 0.45f

// Small blur radii need full resolution; everything below DETAIL_END is blurred enough for a quarter-width render.
private const val DETAIL_HEIGHT = 0.40f
private const val SOFT_DIVISOR = 4

// Blur strengths (in canvas px) from which a half or quarter size copy is indistinguishable from a full size one.
private const val HALF_RES_SIGMA = 4f
private const val QUARTER_RES_SIGMA = 8f
private const val GRAIN_TILE = 64
private const val GRAIN_ALPHA = 3
private const val BLEED_CACHE_SIZE = 4

// Only the cover's bottom rows feed the area below it, so no large shape can be reflected there.
private const val BLEED_SOURCE = 0.18f
private const val CROSSFADE_ROWS = 48

// The cover reaches this share of the player height, cropping its sides, within MAX_COVER_ZOOM.
private const val COVER_HEIGHT_FRACTION = 0.64f
private const val MAX_COVER_ZOOM = 1.6f

// How much faster the blur grows above the cover than below it, so the short band under the status bar still ends soft.
private const val TOP_BLUR_RATE = 3f

private data class BleedKey(
    val url: String,
    val container: IntSize,
    val topRows: Int,
)

private class FullscreenBleed(
    val tone: Color,
    val preview: ImageBitmap?,
    val detail: ImageBitmap?,
    val soft: ImageBitmap?,
    val sourceWidth: Int,
    val topPreview: ImageBitmap?,
    val top: ImageBitmap?,
)

// Only touched from the main thread, so a plain map is enough.
private val bleedCache = LinkedHashMap<BleedKey, FullscreenBleed>()

// Crossfading covers share the rendering budget, including work finishing after cancellation.
private val bleedRenderMutex = Mutex()

private val grainBrush: ShaderBrush by lazy {
    val random = Random(0)
    val pixels = IntArray(GRAIN_TILE * GRAIN_TILE) { (GRAIN_ALPHA shl 24) or if (random.nextBoolean()) 0xFFFFFF else 0 }
    ShaderBrush(ImageShader(pixelsToImageBitmap(pixels, GRAIN_TILE, GRAIN_TILE), TileMode.Repeated, TileMode.Repeated))
}

internal data class FullscreenArtworkContrast(
    val textColor: Color,
    val favoriteColor: Color?,
    val favoriteScrimColor: Color?,
)

/**
 * Static artwork for the portrait Full screen style: the cover starts [topInset] below the top and is zoomed so it fills
 * most of the player, continuing below into a stretched copy of its bottom rows under a progressive blur, so no sharp
 * layer ghosts over the blur. Above it a mirrored copy of its top rows blurs out under the status bar and top buttons.
 * The bleed is built at the zoomed width and centered, which crops the cover's sides.
 */
@Composable
internal fun FullscreenArtworkBleed(
    url: String,
    artwork: ImageBitmap?,
    viewport: IntSize,
    topInset: Int,
    textBounds: Rect?,
    favoriteBounds: Rect?,
    onContrastChanged: (String, FullscreenArtworkContrast?) -> Unit,
) {
    val onContrast by rememberUpdatedState(onContrastChanged)
    if (artwork == null) {
        LaunchedEffect(url) { onContrast(url, null) }
        return
    }
    if (viewport.width <= 0 || viewport.height <= 0) return
    val coverHeight = viewport.width * artwork.height / artwork.width.toFloat()
    val inset = topInset.coerceIn(0, viewport.height / 4)
    // The cover's bottom stays where it was without the inset, so moving it down zooms and crops it less.
    val zoom = ((viewport.height * COVER_HEIGHT_FRACTION - inset) / coverHeight).coerceIn(1f, MAX_COVER_ZOOM)
    val displayWidth = (viewport.width * zoom).roundToInt()
    val displayArtHeight = (displayWidth * artwork.height / artwork.width.toFloat()).roundToInt().coerceAtLeast(1)
    // Bound every intermediate canvas, including tall covers, independently of display density.
    val renderScale = min(1f, REFERENCE_WIDTH / maxOf(displayWidth, viewport.height, displayArtHeight))
    // A multiple of SOFT_DIVISOR keeps the quarter-size preview of the band aligned with the cover.
    val topRows = (inset * renderScale / SOFT_DIVISOR).roundToInt() * SOFT_DIVISOR
    // The container is the part from the cover's top edge down; the band above it is rendered separately.
    val container =
        IntSize(
            (displayWidth * renderScale).roundToInt().coerceAtLeast(1),
            ((viewport.height * renderScale).roundToInt() - topRows).coerceAtLeast(1),
        )
    val displayScale = displayWidth / container.width.toFloat()
    val coverTop = topRows * displayScale
    val key = BleedKey(url, container, topRows)
    val artHeight = (displayArtHeight * renderScale).roundToInt().coerceAtLeast(1)
    // Both bitmaps start on a multiple of SOFT_DIVISOR so the quarter-width part lines up with the detail part.
    val detailTop = fullscreenArtworkDetailTop(container.width, artHeight)
    val softTop = detailTop + ceil(DETAIL_HEIGHT * container.width / SOFT_DIVISOR).toInt() * SOFT_DIVISOR
    var bleed by remember(key) { mutableStateOf(bleedCache[key]) }
    LaunchedEffect(key, artwork) {
        // The mini player's smaller image can arrive first; a bleed built from it would keep the cover blurry, so rebuild
        // once the full-size one lands.
        val current = bleed
        if (container.height <= detailTop || (current?.detail != null && current.sourceWidth >= artwork.width)) return@LaunchedEffect
        val coarse =
            current ?: withContext(Dispatchers.Default) {
                bleedRenderMutex.withLock { renderCoarseBleed(artwork, container, artHeight, detailTop, topRows) }
            }
        bleed = coarse
        bleed =
            withContext(Dispatchers.Default) {
                bleedRenderMutex.withLock {
                    val art = artwork.downscaled(container.width, artHeight)
                    renderBleedBitmaps(art, container, artHeight, detailTop, softTop, topRows, coarse, artwork.width)
                }
            }.also {
                bleedCache[key] = it
                if (bleedCache.size > BLEED_CACHE_SIZE) bleedCache.remove(bleedCache.keys.first())
            }
    }
    val preview = bleed?.preview
    val tone = bleed?.tone
    // The blurred continuation can be bright even when the artwork palette excludes its white border.
    LaunchedEffect(url, artwork, preview, textBounds, favoriteBounds, displayScale, coverTop) {
        if (preview == null || tone == null || textBounds == null || textBounds.isEmpty) {
            onContrast(url, null)
            return@LaunchedEffect
        }
        val contrast =
            withContext(Dispatchers.Default) {
                fun samples(bounds: Rect): List<Color> {
                    val pxs =
                        List(8) { x ->
                            (bounds.left + bounds.width * (x + 0.5f) / 8 + (displayWidth - viewport.width) / 2f) /
                                displayScale
                        }
                    val pys = List(8) { y -> (bounds.top + bounds.height * (y + 0.5f) / 8 - coverTop) / displayScale }
                    val source =
                        artwork.sampleGrid(
                            pxs.map { (it * artwork.width / container.width).toInt() },
                            pys.map { (it * artwork.height / artHeight).toInt() },
                        )
                    val continuation =
                        pys.filter { it >= detailTop }.takeIf { it.isNotEmpty() }?.let { rows ->
                            preview.sampleGrid(
                                pxs.map { (it / SOFT_DIVISOR).toInt() },
                                rows.map { ((it - detailTop) / SOFT_DIVISOR).toInt() },
                            )
                        }
                    val firstContinuationRow = pys.indexOfFirst { it >= detailTop }
                    return buildList {
                        repeat(8) { y ->
                            repeat(8) { x ->
                                val sourceColor = source(x, y).compositeOver(tone)
                                add(
                                    if (continuation != null && y >= firstContinuationRow) {
                                        continuation(x, y - firstContinuationRow).compositeOver(sourceColor)
                                    } else {
                                        sourceColor
                                    },
                                )
                            }
                        }
                    }
                }
                computeFullscreenArtworkContrast(
                    textBackgrounds = samples(textBounds),
                    favoriteBackgrounds = favoriteBounds?.takeUnless { it.isEmpty }?.let(::samples),
                )
            }
        onContrast(url, contrast)
    }
    val previewAlpha by animateFloatAsState(if (bleed?.preview != null) 1f else 0f, tween(CANVAS_CROSSFADE_DURATION_MS))
    val bleedAlpha by animateFloatAsState(if (bleed?.detail != null) 1f else 0f, tween(CANVAS_CROSSFADE_DURATION_MS))

    Canvas(Modifier.fillMaxSize()) {
        bleed?.let { drawRect(it.tone) }
        translate(left = (size.width - displayWidth) / 2f) {
            translate(top = coverTop) {
                drawImage(artwork, dstSize = IntSize(displayWidth, displayArtHeight), filterQuality = FilterQuality.High)
                scale(displayScale, displayScale, pivot = Offset.Zero) {
                    drawBleed(container.width, detailTop, softTop, bleed, previewAlpha, bleedAlpha)
                }
            }
            // The band starts at the top edge and overlaps the cover's first rows, where it fades out.
            scale(displayScale, displayScale, pivot = Offset.Zero) {
                bleed?.topPreview?.let {
                    drawImage(
                        it,
                        dstSize = IntSize(it.width * SOFT_DIVISOR, it.height * SOFT_DIVISOR),
                        alpha = previewAlpha * (1f - bleedAlpha),
                        filterQuality = FilterQuality.Low,
                    )
                }
                bleed?.top?.let { drawImage(it, alpha = bleedAlpha) }
            }
        }
    }
}

/**
 * Computes metadata and favorite contrast for wide static artwork rendered over a center-cropped blurred backdrop.
 */
@Composable
internal fun FullscreenBackdropContrastEffect(
    url: String,
    artwork: ImageBitmap?,
    viewport: IntSize,
    scrimAlpha: Float,
    bottomGradientSeam: Float?,
    textBounds: Rect?,
    favoriteBounds: Rect?,
    onContrastChanged: (String, FullscreenArtworkContrast?) -> Unit,
) {
    val onContrast by rememberUpdatedState(onContrastChanged)
    if (artwork == null || artwork.width <= 0 || artwork.height <= 0 || textBounds == null || textBounds.isEmpty) {
        LaunchedEffect(url, artwork, textBounds) { onContrast(url, null) }
        return
    }
    if (viewport.width <= 0 || viewport.height <= 0) return

    LaunchedEffect(url, artwork, viewport, scrimAlpha, bottomGradientSeam, textBounds, favoriteBounds) {
        val contrast =
            withContext(Dispatchers.Default) {
                val ratio = artwork.width.toFloat() / artwork.height
                val imageHeight = max(viewport.height.toFloat(), viewport.width / ratio)
                val imageWidth = imageHeight * ratio
                val cropX = (viewport.width - imageWidth) / 2f
                val cropY = (viewport.height - imageHeight) / 2f
                val blurRadius = (artwork.height / 32).coerceAtLeast(1)

                fun samples(bounds: Rect): List<Color> {
                    val vxs = List(8) { x -> bounds.left + bounds.width * (x + 0.5f) / 8f }
                    val vys = List(8) { y -> bounds.top + bounds.height * (y + 0.5f) / 8f }
                    val grid =
                        artwork.sampleBlurredGrid(
                            xs = vxs.map { ((it - cropX) / imageWidth * artwork.width).toInt() },
                            ys = vys.map { ((it - cropY) / imageHeight * artwork.height).toInt() },
                            radius = blurRadius,
                        )
                    return buildList(64) {
                        repeat(8) { y ->
                            val verticalFraction = (vys[y] / viewport.height).coerceIn(0f, 1f)
                            val gradientAlpha =
                                bottomGradientSeam?.let { seam ->
                                    when {
                                        verticalFraction <= seam -> {
                                            0f
                                        }

                                        verticalFraction < 0.92f -> {
                                            0.18f * (verticalFraction - seam) / (0.92f - seam).coerceAtLeast(0.001f)
                                        }

                                        else -> {
                                            0.18f + 0.20f * (verticalFraction - 0.92f) / 0.08f
                                        }
                                    }
                                } ?: 0f
                            repeat(8) { x ->
                                val baseColor = grid(x, y).compositeOver(Color.Black)
                                val scrimmed = Color.Black.copy(alpha = scrimAlpha).compositeOver(baseColor)
                                add(
                                    if (gradientAlpha > 0f) {
                                        Color.Black.copy(alpha = gradientAlpha).compositeOver(scrimmed)
                                    } else {
                                        scrimmed
                                    },
                                )
                            }
                        }
                    }
                }

                computeFullscreenArtworkContrast(
                    textBackgrounds = samples(textBounds),
                    favoriteBackgrounds = favoriteBounds?.takeUnless { it.isEmpty }?.let(::samples),
                )
            }
        onContrast(url, contrast)
    }
}

// Reads only the sampled region, once per bitmap: a full-size pixel copy ran small-heap phones out of
// memory, and on Android every readPixels call copies a whole hardware bitmap.
private fun ImageBitmap.sampleGrid(
    xs: List<Int>,
    ys: List<Int>,
): (Int, Int) -> Color {
    val cx = xs.map { it.coerceIn(0, width - 1) }
    val cy = ys.map { it.coerceIn(0, height - 1) }
    val left = cx.min()
    val top = cy.min()
    val regionWidth = cx.max() - left + 1
    val pixels = IntArray(regionWidth * (cy.max() - top + 1))
    readPixels(pixels, left, top, regionWidth, pixels.size / regionWidth)
    return { x, y -> Color(pixels[(cy[y] - top) * regionWidth + cx[x] - left]) }
}

private fun ImageBitmap.sampleBlurredGrid(
    xs: List<Int>,
    ys: List<Int>,
    radius: Int,
): (Int, Int) -> Color {
    val cx = xs.map { it.coerceIn(0, width - 1) }
    val cy = ys.map { it.coerceIn(0, height - 1) }
    val left = (cx.min() - radius).coerceAtLeast(0)
    val top = (cy.min() - radius).coerceAtLeast(0)
    val right = (cx.max() + radius).coerceAtMost(width - 1)
    val bottom = (cy.max() + radius).coerceAtMost(height - 1)
    val regionWidth = right - left + 1
    val pixels = IntArray(regionWidth * (bottom - top + 1))
    readPixels(pixels, left, top, regionWidth, pixels.size / regionWidth)
    return { x, y ->
        var rSum = 0f
        var gSum = 0f
        var bSum = 0f
        var aSum = 0f
        for (dy in -1..1) {
            val py = (cy[y] + dy * radius).coerceIn(top, bottom) - top
            for (dx in -1..1) {
                val px = (cx[x] + dx * radius).coerceIn(left, right) - left
                val c = Color(pixels[py * regionWidth + px])
                rSum += c.red
                gSum += c.green
                bSum += c.blue
                aSum += c.alpha
            }
        }
        Color(rSum / 9f, gSum / 9f, bSum / 9f, aSum / 9f)
    }
}

private fun computeFullscreenArtworkContrast(
    textBackgrounds: List<Color>,
    favoriteBackgrounds: List<Color>?,
): FullscreenArtworkContrast {
    val darkAlpha = lyricsContrastScrimAlpha(Color.Black, textBackgrounds)
    val lightAlpha = lyricsContrastScrimAlpha(Color.White, textBackgrounds)
    val lightText = lightAlpha <= darkAlpha
    val favoriteContrast =
        favoriteBackgrounds?.let { backgrounds ->
            val foreground =
                if (backgrounds.minOf { contrastRatio(Color.Black, it) } >
                    backgrounds.minOf { contrastRatio(Color.White, it) }
                ) {
                    Color.Black
                } else {
                    Color.White
                }
            val scrim = if (foreground == Color.Black) Color.White else Color.Black
            foreground to scrim.copy(alpha = lyricsContrastScrimAlpha(foreground, backgrounds))
        }
    return FullscreenArtworkContrast(
        textColor = if (lightText) Color.White else Color.Black,
        favoriteColor = favoriteContrast?.first,
        favoriteScrimColor = favoriteContrast?.second,
    )
}

internal fun fullscreenArtworkDetailTop(
    width: Int,
    artHeight: Int,
): Int {
    // Wide video thumbnails can end before the usual blur start; overlap the fade with their bottom edge.
    val start = min(BLUR_START * width, (artHeight - CROSSFADE_ROWS).coerceAtLeast(0).toFloat())
    return (start / SOFT_DIVISOR).toInt() * SOFT_DIVISOR
}

private fun DrawScope.drawBleed(
    width: Int,
    detailTop: Int,
    softTop: Int,
    bleed: FullscreenBleed?,
    previewAlpha: Float,
    bleedAlpha: Float,
) {
    bleed?.preview?.let {
        drawImage(
            it,
            dstOffset = IntOffset(0, detailTop),
            dstSize = IntSize(it.width * SOFT_DIVISOR, it.height * SOFT_DIVISOR),
            alpha = previewAlpha,
            filterQuality = FilterQuality.Low,
        )
    }
    bleed?.detail?.let { detail ->
        drawImage(detail, dstOffset = IntOffset(0, detailTop), alpha = bleedAlpha)
        bleed.soft?.let {
            drawImage(
                it,
                dstOffset = IntOffset(0, softTop),
                dstSize = IntSize(it.width * SOFT_DIVISOR, it.height * SOFT_DIVISOR),
                alpha = bleedAlpha,
                filterQuality = FilterQuality.Low,
            )
        }
        drawRect(
            grainBrush,
            topLeft = Offset(0f, detailTop.toFloat()),
            size = Size(width.toFloat(), size.height - detailTop),
            alpha = bleedAlpha,
        )
    }
}

private suspend fun renderBleedBitmaps(
    art: IntArray,
    container: IntSize,
    artHeight: Int,
    detailTop: Int,
    softTop: Int,
    topRows: Int,
    coarse: FullscreenBleed,
    sourceWidth: Int,
): FullscreenBleed {
    val tone = coarse.tone.toArgb()
    val width = container.width
    val top = topBand(art, width, artHeight, topRows, width.toFloat(), tone, CROSSFADE_ROWS)
    val canvas = bleedCanvas(art, width, artHeight, container.height)
    val detailBottom = min(softTop, container.height)
    val detailRows = renderBleedRows(canvas, width, container.height, width.toFloat(), detailTop, detailBottom - 1, tone)
    fadeInTopRows(detailRows, width, CROSSFADE_ROWS)
    val detail = pixelsToImageBitmap(detailRows, width, detailBottom - detailTop)
    if (container.height <= softTop) return FullscreenBleed(coarse.tone, coarse.preview, detail, null, sourceWidth, coarse.topPreview, top)

    val softWidth = (width + SOFT_DIVISOR - 1) / SOFT_DIVISOR
    val softHeight = (container.height + SOFT_DIVISOR - 1) / SOFT_DIVISOR
    val softCanvas = canvas.downsampled(width, container.height, 0, container.height - 1, SOFT_DIVISOR)
    val soft = softBitmap(softCanvas, softWidth, softHeight, width, softTop / SOFT_DIVISOR, tone, 0)
    return FullscreenBleed(coarse.tone, coarse.preview, detail, soft, sourceWidth, coarse.topPreview, top)
}

// A bleed from a quarter-size copy of the cover, ready within a few frames, so the cover's bottom edge is never shown bare
// while the detailed version is still being generated.
private suspend fun renderCoarseBleed(
    artwork: ImageBitmap,
    container: IntSize,
    artHeight: Int,
    detailTop: Int,
    topRows: Int,
): FullscreenBleed {
    val width = (container.width + SOFT_DIVISOR - 1) / SOFT_DIVISOR
    val artRows = (artHeight + SOFT_DIVISOR - 1) / SOFT_DIVISOR
    val height = (container.height + SOFT_DIVISOR - 1) / SOFT_DIVISOR
    val small = artwork.downscaled(width, artRows)
    val tone = bleedTone(small)
    val canvas = bleedCanvas(small, width, artRows, height)
    val preview = softBitmap(canvas, width, height, container.width, detailTop / SOFT_DIVISOR, tone, CROSSFADE_ROWS / SOFT_DIVISOR)
    val unit = container.width.toFloat() / SOFT_DIVISOR
    val top = topBand(small, width, artRows, topRows / SOFT_DIVISOR, unit, tone, CROSSFADE_ROWS / SOFT_DIVISOR)
    return FullscreenBleed(Color(tone), preview, null, null, 0, top, null)
}

/**
 * The cover's top rows mirrored upward over [rows] rows, blurring toward the top edge, plus [fadeRows] of the cover
 * itself that fade into the sharp cover. Built by running the bottom bleed on the vertically flipped cover.
 */
private suspend fun topBand(
    art: IntArray,
    width: Int,
    artHeight: Int,
    rows: Int,
    unit: Float,
    tone: Int,
    fadeRows: Int,
): ImageBitmap? {
    if (rows <= 0) return null
    val height = artHeight + rows
    val canvas = bleedCanvas(art.flippedRows(width), width, artHeight, height)
    val first = (artHeight - fadeRows).coerceAtLeast(0)
    val band =
        renderBleedRows(canvas, width, height, unit, first, height - 1, tone) { row ->
            BLUR_START + (row - first) / unit * TOP_BLUR_RATE
        }
    fadeInTopRows(band, width, artHeight - first)
    return pixelsToImageBitmap(band.flippedRows(width), width, height - first)
}

private fun IntArray.flippedRows(width: Int): IntArray {
    val rows = size / width
    val out = IntArray(size)
    for (y in 0 until rows) copyInto(out, (rows - 1 - y) * width, y * width, (y + 1) * width)
    return out
}

// Rows [firstRow].. of a quarter-size canvas, with the top [fadeRows] fading in from transparent.
private suspend fun softBitmap(
    canvas: IntArray,
    width: Int,
    height: Int,
    containerWidth: Int,
    firstRow: Int,
    tone: Int,
    fadeRows: Int,
): ImageBitmap {
    val rows = renderBleedRows(canvas, width, height, containerWidth.toFloat() / SOFT_DIVISOR, firstRow, height - 1, tone)
    fadeInTopRows(rows, width, fadeRows)
    return pixelsToImageBitmap(rows, width, height - firstRow)
}

// The blur starts at radius 0, so processed rows begin identical to the cover; fading them in hides any resampling difference.
private fun fadeInTopRows(
    pixels: IntArray,
    width: Int,
    fadeRows: Int,
) {
    for (row in 0 until min(fadeRows, pixels.size / width)) {
        val alpha = (smootherstep((row + 0.5f) / fadeRows) * 255).roundToInt()
        for (i in row * width until (row + 1) * width) pixels[i] = (alpha shl 24) or (pixels[i] and 0xFFFFFF)
    }
}

private fun ImageBitmap.downscaled(
    width: Int,
    height: Int,
): IntArray {
    val target = ImageBitmap(width, height)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, GraphicsCanvas(target), Size(width.toFloat(), height.toFloat())) {
        drawImage(this@downscaled, dstSize = IntSize(width, height), filterQuality = FilterQuality.High)
    }
    return IntArray(width * height).also { target.readPixels(it) }
}

private fun smootherstep(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * t * (t * (t * 6f - 15f) + 10f)
}

private fun luminance(argb: Int): Int = 299 * ((argb shr 16) and 0xFF) + 587 * ((argb shr 8) and 0xFF) + 114 * (argb and 0xFF)

/** The cover's shadow colour, kept dark and muted so the bleed stays behind white controls on any cover. */
internal fun bleedTone(art: IntArray): Int {
    val byLuminance = art.sortedBy(::luminance)
    val from = (art.size * SHADOW_LOW).toInt()
    val to = max((art.size * SHADOW_HIGH).toInt(), from + 1)
    var red = 0L
    var green = 0L
    var blue = 0L
    for (pixel in byLuminance.subList(from, to)) {
        red += (pixel shr 16) and 0xFF
        green += (pixel shr 8) and 0xFF
        blue += pixel and 0xFF
    }
    val count = (to - from) * 255f
    val r = red / count
    val g = green / count
    val b = blue / count
    val high = maxOf(r, g, b)
    val low = minOf(r, g, b)
    val delta = high - low
    val lightness = (high + low) / 2f
    val saturation = if (delta == 0f) 0f else delta / (1f - abs(2f * lightness - 1f))
    val hue =
        when {
            delta == 0f -> 0f
            high == r -> 60f * (((g - b) / delta + 6f) % 6f)
            high == g -> 60f * ((b - r) / delta + 2f)
            else -> 60f * ((r - g) / delta + 4f)
        }
    return Color.hsl(hue, min(saturation, 0.5f), (lightness * 1.15f).coerceIn(0.07f, 0.30f)).toArgb()
}

/**
 * The cover followed by its bottom rows flipped and stretched down to [height]. The first row below the cover is the
 * cover's last row, so the seam is continuous, and stretching turns whatever is there into soft colour fields.
 */
internal fun bleedCanvas(
    art: IntArray,
    width: Int,
    artHeight: Int,
    height: Int,
): IntArray {
    val canvas = IntArray(width * height)
    art.copyInto(canvas, 0, 0, width * min(artHeight, height))
    val stripRows = (artHeight * BLEED_SOURCE).roundToInt().coerceIn(minOf(2, artHeight), artHeight)
    val below = height - artHeight
    for (y in artHeight until height) {
        // Position in the flipped strip, where 0 is the cover's last row; Catmull-Rom between the four nearest strip rows.
        val at = (y - artHeight) * (stripRows - 1f) / below
        val base = at.toInt()
        val t = at - base
        val weights =
            floatArrayOf(
                ((-0.5f * t + 1f) * t - 0.5f) * t,
                (1.5f * t - 2.5f) * t * t + 1f,
                ((-1.5f * t + 2f) * t + 0.5f) * t,
                (0.5f * t - 0.5f) * t * t,
            )
        for (x in 0 until width) {
            var red = 0f
            var green = 0f
            var blue = 0f
            for (tap in 0..3) {
                val row = artHeight - 1 - (base - 1 + tap).coerceIn(0, stripRows - 1)
                val p = art[row * width + x]
                red += weights[tap] * ((p shr 16) and 0xFF)
                green += weights[tap] * ((p shr 8) and 0xFF)
                blue += weights[tap] * (p and 0xFF)
            }
            canvas[y * width + x] =
                (0xFF shl 24) or
                (red.roundToInt().coerceIn(0, 255) shl 16) or
                (green.roundToInt().coerceIn(0, 255) shl 8) or
                blue.roundToInt().coerceIn(0, 255)
        }
    }
    return canvas
}

// Box-averages rows [top]..[bottom] by [factor]; the output grid is anchored at [top], so callers keep it on a multiple of [factor].
private fun IntArray.downsampled(
    width: Int,
    height: Int,
    top: Int,
    bottom: Int,
    factor: Int,
): IntArray {
    val outWidth = (width + factor - 1) / factor
    val outHeight = (bottom - top + factor) / factor
    val out = IntArray(outWidth * outHeight)
    for (y in 0 until outHeight) {
        for (x in 0 until outWidth) {
            var red = 0
            var green = 0
            var blue = 0
            var count = 0
            for (sy in top + y * factor until min(top + (y + 1) * factor, min(bottom + 1, height))) {
                for (sx in x * factor until min((x + 1) * factor, width)) {
                    val p = this[sy * width + sx]
                    red += (p shr 16) and 0xFF
                    green += (p shr 8) and 0xFF
                    blue += p and 0xFF
                    count++
                }
            }
            out[y * outWidth + x] = (0xFF shl 24) or ((red / count) shl 16) or ((green / count) shl 8) or (blue / count)
        }
    }
    return out
}

private fun blurRadiusAt(row: Float): Float {
    if (row <= BLUR_START) return 0f
    return BLUR_RADII.last() * ((row - BLUR_START) / (BLUR_END - BLUR_START)).coerceAtMost(1f).pow(BLUR_CURVE)
}

/**
 * Renders rows [firstRow]..[lastRow] of [canvas]: each row is blended between the two pre-blurred levels nearest its
 * radius, then pulled toward [tone]. [unit] is how many canvas pixels one container width spans; [position] maps a row
 * to the distance, in container widths, that sets its blur and toning.
 */
internal suspend fun renderBleedRows(
    canvas: IntArray,
    width: Int,
    height: Int,
    unit: Float,
    firstRow: Int,
    lastRow: Int,
    tone: Int,
    position: (Int) -> Float = { it / unit },
): IntArray {
    val rows = lastRow - firstRow + 1
    val radii = FloatArray(rows) { blurRadiusAt(position(firstRow + it)) }
    val upper = IntArray(rows) { BLUR_RADII.indexOfFirst { level -> level >= radii[it] } }
    val lower = IntArray(rows) { max(upper[it] - 1, 0) }
    // A level only feeds the rows between its neighbours, so blur just those rows rather than the whole region.
    val usedFirst = IntArray(upper.max() + 1) { Int.MAX_VALUE }
    val usedLast = IntArray(usedFirst.size) { -1 }
    for (row in 0 until rows) {
        for (level in intArrayOf(lower[row], upper[row])) {
            usedFirst[level] = min(usedFirst[level], firstRow + row)
            usedLast[level] = max(usedLast[level], firstRow + row)
        }
    }
    val levels =
        coroutineScope {
            usedFirst.indices
                .map { level ->
                    async(Dispatchers.Default) {
                        val top = usedFirst[level]
                        if (usedLast[level] < 0) {
                            IntArray(0)
                        } else if (level == 0) {
                            canvas.copyOfRange(top * width, (usedLast[level] + 1) * width)
                        } else {
                            blurredRows(canvas, width, height, top, usedLast[level], BLUR_RADII[level] * unit / REFERENCE_WIDTH / 2f)
                        }
                    }
                }.awaitAll()
        }

    val toneRed = (tone shr 16) and 0xFF
    val toneGreen = (tone shr 8) and 0xFF
    val toneBlue = tone and 0xFF
    val out = IntArray(rows * width)
    for (row in 0 until rows) {
        val low = lower[row]
        val high = upper[row]
        val mix = if (high == low) 0f else (radii[row] - BLUR_RADII[low]) / (BLUR_RADII[high] - BLUR_RADII[low])
        val lowerLevel = levels[low]
        val upperLevel = levels[high]
        val lowerStart = (firstRow + row - usedFirst[low]) * width
        val upperStart = (firstRow + row - usedFirst[high]) * width
        val toneMix = TONE_STRENGTH * smootherstep((position(firstRow + row) - TONE_START) / TONE_SPAN)
        for (x in 0 until width) {
            val a = lowerLevel[lowerStart + x]
            val b = upperLevel[upperStart + x]
            out[row * width + x] =
                (0xFF shl 24) or
                (towards(blend(a shr 16, b shr 16, mix), toneRed, toneMix) shl 16) or
                (towards(blend(a shr 8, b shr 8, mix), toneGreen, toneMix) shl 8) or
                towards(blend(a, b, mix), toneBlue, toneMix)
        }
    }
    return out
}

private fun blend(
    from: Int,
    to: Int,
    amount: Float,
): Float = (from and 0xFF) + ((to and 0xFF) - (from and 0xFF)) * amount

private fun towards(
    value: Float,
    target: Int,
    amount: Float,
): Int = (value + (target - value) * amount).roundToInt().coerceIn(0, 255)

// Blurs only the rows asked for, plus the margin the blur reaches into, so low-radius levels stay cheap. A strong blur
// has no fine detail left to lose, so it runs on a reduced copy and is scaled back up, which makes it far cheaper.
private fun blurredRows(
    canvas: IntArray,
    width: Int,
    height: Int,
    firstRow: Int,
    lastRow: Int,
    sigma: Float,
): IntArray {
    val factor =
        when {
            sigma >= QUARTER_RES_SIGMA -> 4
            sigma >= HALF_RES_SIGMA -> 2
            else -> 1
        }
    // Half-width of each box pass whose combined variance over BLUR_PASSES equals sigma squared.
    val scaled = sigma / factor
    val half = (sqrt(1f + 4f * scaled * scaled) - 1f) / 2f
    val margin = (ceil(BLUR_PASSES * half).toInt() + 1) * factor
    val sliceTop = max(firstRow - margin, 0) / factor * factor
    val sliceBottom = min(lastRow + margin, height - 1)
    val sliceWidth = (width + factor - 1) / factor
    val sliceHeight = (sliceBottom - sliceTop + factor) / factor
    var slice = canvas.downsampled(width, height, sliceTop, sliceBottom, factor)
    repeat(BLUR_PASSES) {
        val horizontal = IntArray(slice.size)
        blurPass(slice, horizontal, lines = sliceHeight, length = sliceWidth, stride = 1, lineStride = sliceWidth, half = half)
        val vertical = IntArray(slice.size)
        blurPass(horizontal, vertical, lines = sliceWidth, length = sliceHeight, stride = sliceWidth, lineStride = 1, half = half)
        slice = vertical
    }
    return upsampledRows(slice, sliceWidth, sliceHeight, width, firstRow - sliceTop, lastRow - sliceTop, factor)
}

// Bilinear: rows [first]..[last] of the full-size image that [small] was reduced from by [factor].
private fun upsampledRows(
    small: IntArray,
    smallWidth: Int,
    smallHeight: Int,
    width: Int,
    first: Int,
    last: Int,
    factor: Int,
): IntArray {
    val left = IntArray(width)
    val right = IntArray(width)
    val rightWeight = FloatArray(width)
    for (x in 0 until width) {
        val at = ((x + 0.5f) / factor - 0.5f).coerceIn(0f, smallWidth - 1f)
        left[x] = at.toInt()
        right[x] = min(left[x] + 1, smallWidth - 1)
        rightWeight[x] = at - left[x]
    }
    val out = IntArray((last - first + 1) * width)
    for (row in first..last) {
        val at = ((row + 0.5f) / factor - 0.5f).coerceIn(0f, smallHeight - 1f)
        val top = at.toInt() * smallWidth
        val bottom = min(at.toInt() + 1, smallHeight - 1) * smallWidth
        val bottomWeight = at - at.toInt()
        for (x in 0 until width) {
            val a = small[top + left[x]]
            val b = small[top + right[x]]
            val c = small[bottom + left[x]]
            val d = small[bottom + right[x]]
            val wx = rightWeight[x]
            out[(row - first) * width + x] =
                (0xFF shl 24) or
                (bilinear(a shr 16, b shr 16, c shr 16, d shr 16, wx, bottomWeight) shl 16) or
                (bilinear(a shr 8, b shr 8, c shr 8, d shr 8, wx, bottomWeight) shl 8) or
                bilinear(a, b, c, d, wx, bottomWeight)
        }
    }
    return out
}

private fun bilinear(
    a: Int,
    b: Int,
    c: Int,
    d: Int,
    x: Float,
    y: Float,
): Int {
    val top = blend(a, b, x)
    val bottom = blend(c, d, x)
    return (top + (bottom - top) * y).roundToInt().coerceIn(0, 255)
}

// Running-sum box blur along one axis with clamped edges; the fractional part of [half] weights the two outer samples
// so the radius, and with it the blur strength, changes continuously.
private fun blurPass(
    src: IntArray,
    dst: IntArray,
    lines: Int,
    length: Int,
    stride: Int,
    lineStride: Int,
    half: Float,
) {
    val whole = half.toInt()
    val edge = half - whole
    val norm = 1f / (2 * whole + 1 + 2f * edge)
    for (line in 0 until lines) {
        val start = line * lineStride
        var red = 0
        var green = 0
        var blue = 0
        for (i in -whole..whole) {
            val p = src[start + i.coerceIn(0, length - 1) * stride]
            red += (p shr 16) and 0xFF
            green += (p shr 8) and 0xFF
            blue += p and 0xFF
        }
        for (i in 0 until length) {
            val before = src[start + max(i - whole - 1, 0) * stride]
            val after = src[start + min(i + whole + 1, length - 1) * stride]
            val r = ((red + edge * (((before shr 16) and 0xFF) + ((after shr 16) and 0xFF))) * norm).roundToInt()
            val g = ((green + edge * (((before shr 8) and 0xFF) + ((after shr 8) and 0xFF))) * norm).roundToInt()
            val b = ((blue + edge * ((before and 0xFF) + (after and 0xFF))) * norm).roundToInt()
            dst[start + i * stride] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            val leaving = src[start + max(i - whole, 0) * stride]
            red += ((after shr 16) and 0xFF) - ((leaving shr 16) and 0xFF)
            green += ((after shr 8) and 0xFF) - ((leaving shr 8) and 0xFF)
            blue += (after and 0xFF) - (leaving and 0xFF)
        }
    }
}
