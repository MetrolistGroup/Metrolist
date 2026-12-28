package com.metrolist.shared.ui.utils

import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.decode.DecodeResult
import coil3.decode.DecodeUtils
import coil3.decode.Decoder
import coil3.decode.ImageSource
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.request.maxBitmapSize
import coil3.size.Precision
import coil3.util.component1
import coil3.util.component2
import okio.use
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.impl.use
import kotlin.math.roundToInt

/** Replaces Coil's Skia decoder, which resizes with nearest-neighbor sampling and leaves artwork jagged. */
class FilteredSkiaImageDecoder(
    private val source: ImageSource,
    private val options: Options,
) : Decoder {
    override suspend fun decode(): DecodeResult {
        val bytes = source.source().use { it.readByteArray() }
        return Image.makeFromEncoded(bytes).use { image ->
            val bitmap = image.resized()
            DecodeResult(
                image = bitmap.asImage(),
                isSampled = bitmap.width < image.width || bitmap.height < image.height,
            )
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    private fun Image.resized(): Bitmap {
        val (targetWidth, targetHeight) =
            DecodeUtils.computeDstSize(
                srcWidth = width,
                srcHeight = height,
                targetSize = options.size,
                scale = options.scale,
                maxSize = options.maxBitmapSize,
            )
        val multiplier =
            DecodeUtils
                .computeSizeMultiplier(
                    srcWidth = width,
                    srcHeight = height,
                    dstWidth = targetWidth,
                    dstHeight = targetHeight,
                    scale = options.scale,
                    maxSize = options.maxBitmapSize,
                ).let { if (options.precision == Precision.INEXACT) it.coerceAtMost(1.0) else it }
        val outputWidth = (width * multiplier).roundToInt().coerceAtLeast(1)
        val outputHeight = (height * multiplier).roundToInt().coerceAtLeast(1)

        val bitmap = Bitmap()
        check(bitmap.allocN32Pixels(outputWidth, outputHeight)) { "Cannot allocate a ${outputWidth}x$outputHeight bitmap" }
        val samplingMode =
            if (outputWidth == width && outputHeight == height) {
                SamplingMode.DEFAULT
            } else {
                FilterMipmap(FilterMode.LINEAR, MipmapMode.NEAREST)
            }
        Canvas(bitmap).use { canvas ->
            canvas.drawImageRect(
                image = this,
                src = Rect.makeWH(width.toFloat(), height.toFloat()),
                dst = Rect.makeWH(outputWidth.toFloat(), outputHeight.toFloat()),
                samplingMode = samplingMode,
                paint = null,
                strict = false,
            )
        }
        return bitmap.setImmutable()
    }

    class Factory : Decoder.Factory {
        override fun create(
            result: SourceFetchResult,
            options: Options,
            imageLoader: ImageLoader,
        ): Decoder = FilteredSkiaImageDecoder(result.source, options)
    }
}
