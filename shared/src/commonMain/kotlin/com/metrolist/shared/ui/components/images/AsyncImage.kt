package com.metrolist.shared.ui.components.images

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.compose.rememberConstraintsSizeResolver
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Scale
import com.metrolist.shared.ui.player.ShareMiniPlayerArtwork
import com.metrolist.shared.utils.isDesktop
import com.metrolist.shared.utils.rememberCachedArtworkPreview

@Composable
fun AsyncImage(
    url: String?,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    contentScale: ContentScale = ContentScale.Crop,
    alignment: Alignment = Alignment.Center,
    shape: Shape? = null,
    error: Painter? = null,
    previewUrl: String? = null,
    saturation: Float = 1f,
    showPlaceholderBackground: Boolean = true,
    onImageLoaded: ((Boolean) -> Unit)? = null,
) {
    val context = LocalPlatformContext.current
    val sizeResolver = rememberConstraintsSizeResolver()
    val preview = rememberCachedArtworkPreview(url, previewUrl)
    val decodeScale = if (contentScale == ContentScale.Fit || contentScale == ContentScale.Inside) Scale.FIT else Scale.FILL
    val request =
        remember(url, context, sizeResolver, decodeScale, preview) {
            ImageRequest
                .Builder(context)
                .data(url)
                .placeholderMemoryCacheKey(preview?.first)
                .error(preview?.second?.image)
                .size(sizeResolver)
                .scale(decodeScale)
                .crossfade(true)
                .build()
        }
    val painter =
        rememberAsyncImagePainter(
            model = request,
            contentScale = contentScale,
            // A cached cover can be several times larger than its slot, and Low skips mipmaps on Skia.
            filterQuality = FilterQuality.Medium,
        )
    ShareMiniPlayerArtwork(url, painter)
    if (onImageLoaded != null) {
        LaunchedEffect(painter, url) {
            painter.state.collect { state ->
                onImageLoaded(state is AsyncImagePainter.State.Success)
            }
        }
    }

    val saturationFilter =
        remember(saturation) {
            if (saturation == 1f) null else ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(saturation) })
        }

    Box(
        modifier =
            (if (shape != null) modifier.clip(shape) else modifier)
                .then(sizeResolver)
                .then(
                    if (isDesktop && showPlaceholderBackground) {
                        Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    } else {
                        Modifier
                    },
                ),
    ) {
        if (showPlaceholderBackground && !url.isNullOrBlank() && preview == null) {
            AsyncImagePlaceholderOverlay(
                painter = painter,
                hasErrorPainter = error != null,
                url = url,
                previewUrl = previewUrl,
                contentScale = contentScale,
                alignment = alignment,
                saturation = saturation,
            )
        }
        if (error != null) {
            AsyncImageWithError(
                painter = painter,
                error = error,
                contentDescription = contentDescription,
                contentScale = contentScale,
                alignment = alignment,
                colorFilter = saturationFilter,
            )
        } else {
            Image(
                painter = painter,
                contentDescription = contentDescription,
                modifier = Modifier.fillMaxSize(),
                contentScale = contentScale,
                alignment = alignment,
                colorFilter = saturationFilter,
            )
        }
    }
}

@Composable
private fun AsyncImagePlaceholderOverlay(
    painter: AsyncImagePainter,
    hasErrorPainter: Boolean,
    url: String,
    previewUrl: String?,
    contentScale: ContentScale,
    alignment: Alignment,
    saturation: Float,
) {
    val state by painter.state.collectAsState()
    val showImage = state is AsyncImagePainter.State.Success || (hasErrorPainter && state is AsyncImagePainter.State.Error)
    if (showImage) return
    if (previewUrl != null && previewUrl != url) {
        AsyncImage(previewUrl, Modifier.fillMaxSize(), contentScale = contentScale, alignment = alignment, saturation = saturation)
    } else {
        ImageLoadingPlaceholder(
            modifier = Modifier.fillMaxSize(),
            animated = state is AsyncImagePainter.State.Loading,
        )
    }
}

@Composable
private fun AsyncImageWithError(
    painter: AsyncImagePainter,
    error: Painter,
    contentDescription: String?,
    contentScale: ContentScale,
    alignment: Alignment,
    colorFilter: ColorFilter?,
) {
    val state by painter.state.collectAsState()
    Image(
        painter = if (state is AsyncImagePainter.State.Error) error else painter,
        contentDescription = contentDescription,
        modifier = Modifier.fillMaxSize(),
        contentScale = contentScale,
        alignment = alignment,
        colorFilter = colorFilter,
    )
}
