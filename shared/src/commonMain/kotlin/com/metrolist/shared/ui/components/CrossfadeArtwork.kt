@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.rectangle
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.compose.rememberConstraintsSizeResolver
import coil3.decode.DataSource
import coil3.request.ImageRequest
import coil3.size.Scale
import com.metrolist.shared.ui.utils.orPlain
import com.metrolist.shared.ui.utils.squigglyShapesEnabled
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.player.LocalPlayerTrackArtwork
import com.metrolist.shared.ui.player.ShareMiniPlayerArtwork
import com.metrolist.shared.ui.theme.rememberReducedMotion
import kotlinx.coroutines.flow.collectLatest

/** How long each of the two moves of a Mix blend takes. */
private const val MIX_MOVE_MS = 700
private const val MIX_COVER_SIZE = 0.64f

/** Shows [currentUrl] and fades to [nextUrl]. A [mix] blend shows both covers as cookies until it is nearly over. */
@Composable
fun CrossfadeArtwork(
    currentUrl: String?,
    nextUrl: String?,
    progress: () -> Float,
    contentDescription: String?,
    contentScale: ContentScale,
    modifier: Modifier,
    animate: Boolean = true,
    mix: Boolean = false,
) {
    val covers = if (mix && nextUrl != null) rememberMixCovers(progress) else null
    val crossfadeProgress = { if (nextUrl == null) 0f else progress().coerceIn(0f, 1f) }
    Box(modifier, contentAlignment = Alignment.Center) {
        LoadingArtwork(
            url = currentUrl,
            shareMiniPlayerArtwork = true,
            animate = animate,
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier =
                Modifier.matchParentSize().graphicsLayer {
                    if (covers == null) alpha = 1f - crossfadeProgress() else covers.place(this, incoming = false)
                },
        )
        if (nextUrl != null) {
            LoadingArtwork(
                url = nextUrl,
                animate = animate,
                contentDescription = null,
                contentScale = contentScale,
                modifier =
                    Modifier.matchParentSize().graphicsLayer {
                        if (covers == null) alpha = crossfadeProgress() else covers.place(this, incoming = true)
                    },
            )
        }
    }
}

/**
 * Places the two covers of a Mix blend: the outgoing one shrinks into the bottom left while the incoming one appears in
 * the top right, and later the incoming one takes the whole place. Between the two moves nothing changes, so nothing redraws.
 */
private class MixCovers(
    /** 0 is the outgoing cover alone, 1 both covers, 2 the incoming cover alone. */
    val stage: Animatable<Float, AnimationVector1D>,
) {
    private val morph =
        Morph(
            RoundedPolygon.rectangle(width = 1f, height = 1f, rounding = CornerRounding(0.06f)).normalized(),
            MaterialShapes.Cookie12Sided.orPlain(MaterialShapes.Square),
        )

    fun place(
        scope: GraphicsLayerScope,
        incoming: Boolean,
    ) = with(scope) {
        val arrive = stage.value.coerceIn(0f, 1f)
        val leave = (stage.value - 1f).coerceIn(0f, 1f)
        val apart = if (incoming) 1f - leave else arrive
        val direction = if (incoming) 1f else -1f
        scaleX = 1f - (1f - MIX_COVER_SIZE) * apart
        scaleY = scaleX
        translationX = direction * size.width * (1f - scaleX) / 2f
        translationY = -direction * size.height * (1f - scaleY) / 2f
        alpha = if (incoming) arrive else 1f - leave
        clip = apart > 0f
        shape = if (clip) CookieShape(morph, apart) else RectangleShape
    }
}

/** A cover's own rectangle at 0 and a cookie centred in it at 1. */
private class CookieShape(
    private val morph: Morph,
    private val progress: Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val width = lerp(size.width, size.minDimension, progress)
        val height = lerp(size.height, size.minDimension, progress)
        val matrix = Matrix()
        matrix.translate((size.width - width) / 2f, (size.height - height) / 2f)
        matrix.scale(width, height)
        return Outline.Generic(morph.toPath(progress, Path()).apply { transform(matrix) })
    }
}

@Composable
private fun rememberMixCovers(progress: () -> Float): MixCovers {
    val latest by rememberUpdatedState(progress)
    val reducedMotion = rememberReducedMotion()
    val covers = remember(squigglyShapesEnabled) { MixCovers(Animatable(if (progress() < 0.1f) 0f else 1f)) }
    LaunchedEffect(covers, reducedMotion) {
        snapshotFlow { if (latest() < 0.9f) 1f else 2f }.collectLatest { target ->
            covers.stage.animateTo(target, if (reducedMotion) snap() else tween(MIX_MOVE_MS, easing = FastOutSlowInEasing))
        }
    }
    return covers
}

@Composable
private fun LoadingArtwork(
    url: String?,
    contentDescription: String?,
    contentScale: ContentScale,
    modifier: Modifier,
    animate: Boolean = true,
    shareMiniPlayerArtwork: Boolean = false,
) {
    val prepared = LocalPlayerTrackArtwork.current?.takeIf { it.url == url }
    if (prepared != null) {
        Box(modifier, contentAlignment = Alignment.Center) {
            val bitmap = prepared.bitmap
            if (bitmap != null) {
                Image(
                    painter = remember(bitmap) { BitmapPainter(bitmap, filterQuality = FilterQuality.Medium) },
                    contentDescription = contentDescription,
                    contentScale = contentScale,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = MetrolistIcons.Outlined.MusicNote,
                    contentDescription = contentDescription,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(28.dp),
                )
            }
        }
        return
    }
    val context = LocalPlatformContext.current
    val sizeResolver = rememberConstraintsSizeResolver()
    val decodeScale = if (contentScale == ContentScale.Fit || contentScale == ContentScale.Inside) Scale.FIT else Scale.FILL
    val request =
        remember(url, context, sizeResolver, decodeScale) {
            ImageRequest
                .Builder(context)
                .data(url)
                .size(sizeResolver)
                .scale(decodeScale)
                .build()
        }
    var artworkSize by remember { mutableStateOf(IntSize.Zero) }
    PrefetchPlayerArtwork(request, artworkSize)
    var preview by remember { mutableStateOf<Painter?>(null) }
    val painter =
        rememberAsyncImagePainter(
            model = request,
            onState = { state ->
                when (state) {
                    is AsyncImagePainter.State.Success -> preview = state.painter
                    is AsyncImagePainter.State.Error -> preview = null
                    else -> Unit
                }
            },
            filterQuality = FilterQuality.Medium,
        )
    val state by painter.state.collectAsState()
    if (shareMiniPlayerArtwork) ShareMiniPlayerArtwork(url, painter)
    val loading = state is AsyncImagePainter.State.Empty || state is AsyncImagePainter.State.Loading
    val previewPainter = preview.takeUnless { url.isNullOrBlank() }
    val loaded = !loading || previewPainter != null || url.isNullOrBlank()
    val imageAlpha by animateFloatAsState(
        targetValue = if (loaded) 1f else 0f,
        animationSpec =
            if (!animate || (state as? AsyncImagePainter.State.Success)?.result?.dataSource ==
                DataSource.MEMORY_CACHE
            ) {
                snap()
            } else {
                tween(220)
            },
        label = "miniPlayerArtworkFade",
    )
    Box(modifier.then(sizeResolver).onSizeChanged { artworkSize = it }, contentAlignment = Alignment.Center) {
        Image(
            painter = previewPainter ?: painter,
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = imageAlpha },
        )
        if (state is AsyncImagePainter.State.Error) {
            Icon(
                imageVector = MetrolistIcons.Outlined.MusicNote,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(28.dp),
            )
        }
        if (!loaded && animate) ContainedLoadingIndicator(Modifier.size(32.dp).alpha(1f - imageAlpha))
    }
}
