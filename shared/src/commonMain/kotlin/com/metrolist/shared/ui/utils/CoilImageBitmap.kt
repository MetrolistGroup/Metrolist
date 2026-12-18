package com.metrolist.shared.ui.utils

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shader
import coil3.Image
import coil3.request.ImageRequest

internal expect fun ImageRequest.Builder.configurePreparedArtwork(): ImageRequest.Builder

expect fun Image.toImageBitmap(): ImageBitmap

internal expect fun ImageBitmap.markPixelsImmutable()

/**
 * Clamped image shader with bilinear sampling, for masks drawn at a scale. Null when the platform
 * cannot keep that sampling inside a composed shader.
 */
internal expect fun ImageBitmap.filteredImageShader(): Shader?

/** Wraps non-premultiplied ARGB pixels in a bitmap so shared code can draw pixel work it computed itself. */
internal expect fun pixelsToImageBitmap(
    pixels: IntArray,
    width: Int,
    height: Int,
): ImageBitmap
