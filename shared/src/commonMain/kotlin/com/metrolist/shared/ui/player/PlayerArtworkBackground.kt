/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.player

import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Scale
import com.metrolist.shared.api.artwork.YouTubeCanvasClip
import com.metrolist.shared.settings.PlayerBackgroundStyle
import com.metrolist.shared.ui.components.BlurredArtworkBackground
import com.metrolist.shared.ui.components.LiquidBackground
import com.metrolist.shared.ui.components.LocalVisualWorkActive
import com.metrolist.shared.ui.components.PrefetchPlayerArtwork
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.components.lyrics.lyricsContrastScrimAlpha
import com.metrolist.shared.ui.components.playbackAnimationDelayMillis
import com.metrolist.shared.ui.components.playbackAnimationOrigin
import com.metrolist.shared.ui.utils.artworkHorizontalProgressiveBlur
import com.metrolist.shared.ui.utils.supportsNativeBlur
import com.metrolist.shared.ui.utils.toImageBitmap
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

internal fun lerp(
    start: Float,
    stop: Float,
    fraction: Float,
): Float = start + fraction * (stop - start)

internal data class FullscreenTransitionBounds(
    val bottomTransitionStartFraction: Float,
    val bottomTransitionEndFraction: Float,
)

@OptIn(ExperimentalAnimationApi::class)
@Composable
internal fun PlayerBackgroundArtwork(
    thumbnailUrl: String,
    artworkCrossfade: PlayerArtworkCrossfade,
    snapTransition: Boolean = false,
    content: @Composable (String) -> Unit,
) {
    val prepared = LocalPlayerTrackArtwork.current
    val transitionState = remember { SeekableTransitionState(thumbnailUrl) }
    val transition = rememberTransition(transitionState)
    LaunchedEffect(thumbnailUrl, artworkCrossfade.nextArtworkUrl, artworkCrossfade.progress, snapTransition) {
        if (snapTransition) {
            transitionState.snapTo(thumbnailUrl)
            return@LaunchedEffect
        }
        when (val next = playerBackgroundTransition(thumbnailUrl, transitionState.targetState, artworkCrossfade)) {
            is PlayerBackgroundTransition.Animate -> transitionState.animateTo(next.artworkUrl)
            is PlayerBackgroundTransition.Snap -> transitionState.snapTo(next.artworkUrl)
            is PlayerBackgroundTransition.Seek -> transitionState.seekTo(next.fraction, next.artworkUrl)
        }
    }
    transition.Crossfade(
        modifier = Modifier.fillMaxSize(),
        animationSpec = tween(500, easing = LinearEasing),
    ) { currentUrl ->
        var retained by remember { mutableStateOf<PlayerTrackArtwork?>(null) }
        retained = retainPlayerBackgroundArtwork(currentUrl, prepared, retained)
        CompositionLocalProvider(LocalPlayerTrackArtwork provides retained) {
            content(currentUrl)
        }
    }
}

@Composable
internal fun LyricsPlayerBackground(
    playerBackground: PlayerBackgroundStyle,
    thumbnailUrl: String?,
    backgroundColor: Color,
    gradientColorStops: Array<Pair<Float, Color>>,
    alpha: Float,
    artworkCrossfade: PlayerArtworkCrossfade = PlayerArtworkCrossfade(),
) {
    if (alpha <= 0f) return

    when (playerBackground) {
        PlayerBackgroundStyle.BLURRED_ARTWORK -> {
            if (thumbnailUrl != null) {
                PlayerBackgroundArtwork(thumbnailUrl, artworkCrossfade) { currentUrl ->
                    PlayerBlurredArtworkBackground(
                        thumbnailUrl = currentUrl,
                        alpha = alpha,
                    )
                }
            } else {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .alpha(alpha)
                            .background(backgroundColor),
                )
            }
        }

        PlayerBackgroundStyle.GRADIENT,
        PlayerBackgroundStyle.ANIMATED_GRADIENT,
        -> {
            val stops =
                rememberAnimatedGradientStops(
                    gradientColorStops = gradientColorStops,
                    animate = playerBackground == PlayerBackgroundStyle.ANIMATED_GRADIENT,
                )
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .alpha(alpha)
                        .drawBehind {
                            drawRect(
                                if (gradientColorStops.isNotEmpty()) {
                                    Brush.verticalGradient(
                                        colorStops = stops(),
                                    )
                                } else {
                                    Brush.verticalGradient(listOf(backgroundColor, backgroundColor))
                                },
                            )
                        }.background(Color.Black.copy(alpha = 0.2f)),
            )
        }

        PlayerBackgroundStyle.SOLID -> {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .alpha(alpha)
                        .background(backgroundColor),
            )
        }

        PlayerBackgroundStyle.LIQUID -> {
            if (thumbnailUrl != null) {
                LiquidBackground(
                    artworkUrl = thumbnailUrl,
                    modifier = Modifier.fillMaxSize().alpha(alpha),
                    animate = LocalPlayerBackgroundAnimating.current,
                    isLyricsVisible = true,
                )
            } else {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .alpha(alpha)
                            .background(backgroundColor),
                )
            }
        }
    }
}

@Composable
internal fun PlayerBlurredArtworkBackground(
    thumbnailUrl: String,
    alpha: Float,
    isLyricsVisible: Boolean = true,
) {
    val density = LocalDensity.current
    val playerBackgroundBlurRadiusPx = with(density) { 150.dp.toPx() }
    val lyricsBackgroundBlurRadiusPx = with(density) { 180.dp.toPx() }
    BlurredArtworkBackground(
        url = thumbnailUrl,
        modifier = Modifier.fillMaxSize(),
        blurRadiusPx = if (isLyricsVisible) lyricsBackgroundBlurRadiusPx else playerBackgroundBlurRadiusPx,
        scrimAlpha = 0.3f,
        lyricsGradient = isLyricsVisible,
        pendingScrimAlpha = 0.5f,
    )
}

@Composable
fun PlayerFullscreenArtworkBackground(
    thumbnailUrl: String,
    playerBackground: PlayerBackgroundStyle,
    backgroundColor: Color,
    gradientColors: List<Color>,
    isLandscape: Boolean,
    active: Boolean,
    textBounds: Rect?,
    canvasKey: Pair<String, String>?,
    canvasReady: Boolean,
    canvasContent: (@Composable (Modifier, ((ImageBitmap?) -> Unit)?) -> Unit)?,
    controlsBesideArtwork: Boolean = isLandscape,
    artworkOnEnd: Boolean = false,
    lyricsVisible: Boolean = false,
) {
    CompositionLocalProvider(LocalPlayerBackgroundAnimating provides active) {
        FullscreenThumbnailBackground(
            thumbnailUrl = thumbnailUrl,
            playerBackground = playerBackground,
            backgroundColor = backgroundColor,
            gradientColorStops = playerGradientStops(gradientColors),
            alpha = 1f,
            transitionBounds = null,
            isLandscape = isLandscape,
            controlsBesideArtwork = controlsBesideArtwork,
            artworkOnEnd = artworkOnEnd,
            lyricsVisible = lyricsVisible,
            textBounds = textBounds,
            canvasKey = canvasKey,
            canvasReady = canvasReady,
            canvasContent = canvasContent,
        )
    }
}

@Composable
internal fun FullscreenThumbnailBackground(
    thumbnailUrl: String,
    playerBackground: PlayerBackgroundStyle,
    backgroundColor: Color,
    gradientColorStops: Array<Pair<Float, Color>>,
    alpha: Float,
    transitionBounds: FullscreenTransitionBounds?,
    isLandscape: Boolean,
    controlsBesideArtwork: Boolean = false,
    artworkOnEnd: Boolean = false,
    lyricsVisible: Boolean = false,
    animatedCoverUrl: String? = null,
    animatedCoverHeaders: Map<String, String> = emptyMap(),
    animatedCoverPlaybackResource: PlaybackResource? = null,
    animatedCoverClips: List<YouTubeCanvasClip> = emptyList(),
    animatedCoverCacheKey: String? = null,
    animatedCoverVideoBytes: ByteArray? = null,
    onAnimatedCoverError: (String) -> Unit = {},
    canvasContent: (@Composable (Modifier, ((ImageBitmap?) -> Unit)?) -> Unit)? = null,
    canvasReady: Boolean = false,
    canvasKey: Pair<String, String>? = null,
    canvasTall: Boolean = false,
    artworkCrossfade: PlayerArtworkCrossfade = PlayerArtworkCrossfade(),
    snapTransition: Boolean = false,
    textBounds: Rect? = null,
    favoriteBounds: Rect? = null,
) {
    if (isLandscape) {
        LandscapeFullscreenThumbnailBackground(
            thumbnailUrl = thumbnailUrl,
            playerBackground = playerBackground,
            backgroundColor = backgroundColor,
            gradientColorStops = gradientColorStops,
            alpha = alpha,
            controlsBesideArtwork = controlsBesideArtwork,
            artworkOnEnd = artworkOnEnd,
            lyricsVisible = lyricsVisible,
            animatedCoverUrl = animatedCoverUrl,
            animatedCoverHeaders = animatedCoverHeaders,
            animatedCoverPlaybackResource = animatedCoverPlaybackResource,
            animatedCoverClips = animatedCoverClips,
            animatedCoverCacheKey = animatedCoverCacheKey,
            animatedCoverVideoBytes = animatedCoverVideoBytes,
            onAnimatedCoverError = onAnimatedCoverError,
            canvasContent = canvasContent,
            canvasReady = canvasReady,
            canvasKey = canvasKey,
            artworkCrossfade = artworkCrossfade,
            snapTransition = snapTransition,
        )
        return
    }

    var coverReady by remember(thumbnailUrl, animatedCoverUrl) { mutableStateOf(false) }
    var canvasFrame by remember(animatedCoverUrl, canvasKey, canvasContent != null) { mutableStateOf<ImageBitmap?>(null) }
    // Reading the bitmap here would recompose the whole background for every video frame.
    val hasClipFrame by remember(animatedCoverUrl, canvasKey, canvasContent != null) { derivedStateOf { canvasFrame != null } }
    val clipBleedAlpha by animateFloatAsState(if (hasClipFrame) 1f else 0f, tween(CANVAS_CROSSFADE_DURATION_MS))
    val videoVisible by key(thumbnailUrl, canvasKey, animatedCoverUrl) {
        animateFloatAsState(if (canvasReady || coverReady) 1f else 0f, tween(CANVAS_CROSSFADE_DURATION_MS))
    }
    val hasVideo = animatedCoverUrl != null || canvasContent != null
    val rawStart = transitionBounds?.bottomTransitionStartFraction ?: 0.58f
    val rawEnd = transitionBounds?.bottomTransitionEndFraction ?: 0.66f
    val fadeStart = rawStart.coerceIn(0f, 0.75f)
    val mirrorSeam =
        rawEnd
            .coerceAtLeast(fadeStart + 0.06f)
            .coerceIn(0f, 0.85f)
    val statusBarFadeHeight = WindowInsets.systemBars.asPaddingValues().calculateTopPadding() + 56.dp

    fun fadeMask(
        start: Float,
        seam: Float,
    ) = Brush.verticalGradient(
        colorStops =
            arrayOf(
                0.0f to Color.Black,
                (start - 0.03f).coerceAtLeast(0f) to Color.Black,
                start to Color.Black,
                seam to Color.Transparent,
                1.0f to Color.Transparent,
            ),
    )
    BoxWithConstraints(
        modifier =
            Modifier
                .fillMaxSize()
                .clipToBounds()
                .alpha(alpha),
    ) {
        val density = LocalDensity.current
        val seam = if (canvasTall) (maxWidth * (4f / 3f) / maxHeight).coerceIn(0.3f, 0.85f) else mirrorSeam
        val seamFadeStart = if (canvasTall) (seam - (mirrorSeam - fadeStart)).coerceAtLeast(0f) else fadeStart
        val artworkFadeMask = fadeMask(seamFadeStart, seam)
        val artworkHeight = maxHeight * seam
        val artworkSize =
            with(density) {
                IntSize(maxWidth.roundToPx().coerceAtLeast(1), artworkHeight.roundToPx().coerceAtLeast(1))
            }
        val isStaticArtwork = !hasVideo && !canvasTall
        if (!isStaticArtwork) {
            when (playerBackground) {
                PlayerBackgroundStyle.GRADIENT,
                PlayerBackgroundStyle.ANIMATED_GRADIENT,
                -> {
                    val stops =
                        rememberAnimatedGradientStops(
                            gradientColorStops,
                            playerBackground == PlayerBackgroundStyle.ANIMATED_GRADIENT,
                        )
                    if (gradientColorStops.isNotEmpty()) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .drawBehind { drawRect(Brush.verticalGradient(colorStops = stops())) },
                        )
                    }
                }

                PlayerBackgroundStyle.LIQUID -> {
                    LiquidBackground(
                        artworkUrl = thumbnailUrl,
                        modifier = Modifier.fillMaxSize(),
                        animate = LocalPlayerBackgroundAnimating.current,
                    )
                }

                PlayerBackgroundStyle.SOLID,
                PlayerBackgroundStyle.BLURRED_ARTWORK,
                -> {}
            }
        }

        PlayerBackgroundArtwork(thumbnailUrl, artworkCrossfade, snapTransition = snapTransition) { currentUrl ->
            val artworkBitmap = rememberFullscreenArtworkBitmap(currentUrl, artworkSize)
            val fitWideArtwork = isStaticArtwork && artworkBitmap != null && artworkBitmap.width > artworkBitmap.height
            if (isStaticArtwork && !fitWideArtwork) {
                FullscreenArtworkBleed(
                    url = currentUrl,
                    artwork = artworkBitmap,
                    viewport = with(density) { IntSize(maxWidth.roundToPx(), maxHeight.roundToPx()) },
                    topInset = with(density) { statusBarFadeHeight.roundToPx() },
                    textBounds = textBounds.takeIf { currentUrl == thumbnailUrl },
                )
                return@PlayerBackgroundArtwork
            }
            val backdropBitmap = if (canvasTall) null else artworkBitmap
            if (backdropBitmap != null && (hasVideo || fitWideArtwork)) {
                FullscreenBlurredBackdropCanvas(
                    artwork = backdropBitmap,
                    scrimAlpha = if (fitWideArtwork) WideArtworkScrimAlpha else BLURRED_ARTWORK_SCRIM_ALPHA,
                    liveArtwork = { canvasFrame }.takeIf { !canvasTall && (canvasContent != null || animatedCoverUrl != null) },
                )
            }

            if (artworkBitmap != null) {
                Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = 1f - videoVisible }) {
                    if (fitWideArtwork) {
                        val fitHeight =
                            with(density) {
                                minOf(
                                    artworkHeight,
                                    textBounds?.takeUnless { it.isEmpty }?.top?.toDp() ?: artworkHeight,
                                    favoriteBounds?.takeUnless { it.isEmpty }?.top?.toDp() ?: artworkHeight,
                                ).coerceAtLeast(0.dp)
                            }
                        Image(
                            bitmap = artworkBitmap,
                            contentDescription = null,
                            modifier = Modifier.fillMaxWidth().height(fitHeight),
                            contentScale = ContentScale.Fit,
                            filterQuality = FilterQuality.High,
                        )
                    } else {
                        FullscreenSharpArtworkCanvas(
                            artwork = artworkBitmap,
                            mirrorSeamFraction = seam,
                            alphaMask = artworkFadeMask,
                        )
                    }
                }

                if (playerBackground == PlayerBackgroundStyle.BLURRED_ARTWORK) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .drawWithContent {
                                    drawRect(
                                        brush =
                                            Brush.verticalGradient(
                                                colorStops =
                                                    arrayOf(
                                                        0.0f to Color.Transparent,
                                                        seam to Color.Transparent,
                                                        0.92f to Color.Black.copy(alpha = 0.18f),
                                                        1.0f to Color.Black.copy(alpha = 0.38f),
                                                    ),
                                            ),
                                    )
                                },
                    )
                }

                if (canvasTall) {
                    FullscreenMirroredBlurCanvas(
                        artwork = artworkBitmap,
                        mirrorSeamFraction = seam,
                        mirrorFadeStart = seamFadeStart,
                        scrimAlpha = BLURRED_ARTWORK_SCRIM_ALPHA,
                    )
                    ClipFrameBleed(
                        frame = { canvasFrame },
                        alpha = { clipBleedAlpha },
                        seam = seam,
                        fadeStart = seamFadeStart,
                    )
                }
            } else {
                AsyncImage(
                    url = currentUrl,
                    contentDescription = null,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                            .drawWithContent {
                                drawContent()
                                drawRect(brush = artworkFadeMask, blendMode = BlendMode.DstIn)
                            },
                    contentScale = ContentScale.Crop,
                )
            }
        }

        if (animatedCoverUrl != null || canvasContent != null) {
            val videoModifier =
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        this.alpha = if (canvasContent != null) 1f else videoVisible
                        compositingStrategy = CompositingStrategy.Offscreen
                    }.drawWithContent {
                        drawContent()
                        drawRect(brush = artworkFadeMask, blendMode = BlendMode.DstIn)
                    }
            if (canvasContent != null && canvasTall) {
                Box(videoModifier) {
                    canvasContent(Modifier.fillMaxWidth().aspectRatio(3f / 4f).align(Alignment.TopCenter)) { canvasFrame = it }
                }
            } else if (canvasContent != null) {
                canvasContent(videoModifier) { canvasFrame = it }
            } else if (animatedCoverUrl != null) {
                AnimatedCoverVideo(
                    url = animatedCoverUrl,
                    cacheKey = animatedCoverCacheKey,
                    videoBytes = animatedCoverVideoBytes,
                    headers = animatedCoverHeaders,
                    playbackResource = animatedCoverPlaybackResource,
                    clips = animatedCoverClips,
                    onError = {
                        coverReady = false
                        canvasFrame = null
                        onAnimatedCoverError(animatedCoverUrl)
                    },
                    onReadyChanged = {
                        coverReady = it
                        if (!it) canvasFrame = null
                    },
                    onFrame = { canvasFrame = it },
                    modifier = videoModifier,
                )
            }
        }

        Box(
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(statusBarFadeHeight)
                    .background(
                        Brush.verticalGradient(
                            colorStops =
                                arrayOf(
                                    0.0f to Color.Black.copy(alpha = 0.52f),
                                    0.45f to Color.Black.copy(alpha = 0.20f),
                                    1.0f to Color.Transparent,
                                ),
                        ),
                    ),
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LandscapeFullscreenThumbnailBackground(
    thumbnailUrl: String,
    playerBackground: PlayerBackgroundStyle,
    backgroundColor: Color,
    gradientColorStops: Array<Pair<Float, Color>>,
    alpha: Float,
    controlsBesideArtwork: Boolean,
    artworkOnEnd: Boolean = false,
    lyricsVisible: Boolean = false,
    animatedCoverUrl: String? = null,
    animatedCoverHeaders: Map<String, String> = emptyMap(),
    animatedCoverPlaybackResource: PlaybackResource? = null,
    animatedCoverClips: List<YouTubeCanvasClip> = emptyList(),
    animatedCoverCacheKey: String? = null,
    animatedCoverVideoBytes: ByteArray? = null,
    onAnimatedCoverError: (String) -> Unit = {},
    canvasContent: (@Composable (Modifier, ((ImageBitmap?) -> Unit)?) -> Unit)? = null,
    canvasReady: Boolean = false,
    canvasKey: Pair<String, String>? = null,
    artworkCrossfade: PlayerArtworkCrossfade = PlayerArtworkCrossfade(),
    snapTransition: Boolean = false,
) {
    var coverReady by remember(thumbnailUrl, animatedCoverUrl) { mutableStateOf(false) }
    var canvasFrame by remember(animatedCoverUrl, canvasKey, canvasContent != null) { mutableStateOf<ImageBitmap?>(null) }
    val videoVisible by key(thumbnailUrl, canvasKey, animatedCoverUrl) {
        animateFloatAsState(if (canvasReady || coverReady) 1f else 0f, tween(CANVAS_CROSSFADE_DURATION_MS))
    }
    val hasVideo = animatedCoverUrl != null || canvasContent != null
    // Stacked tablet and queue layouts put the controls over the artwork; phone landscape keeps them in the right pane.
    val artworkScrimAlpha by animateFloatAsState(if (controlsBesideArtwork) 0f else LANDSCAPE_CONTROLS_SCRIM_ALPHA)
    val controlsScrimAlpha by animateFloatAsState(
        when {
            !controlsBesideArtwork -> LANDSCAPE_CONTROLS_SCRIM_ALPHA
            lyricsVisible -> LANDSCAPE_LYRICS_BESIDE_SCRIM_ALPHA
            else -> LANDSCAPE_CONTROLS_BESIDE_SCRIM_ALPHA
        },
    )

    BoxWithConstraints(
        modifier =
            Modifier
                .fillMaxSize()
                .clipToBounds()
                .alpha(alpha)
                .background(backgroundColor),
    ) {
        val density = LocalDensity.current
        val landscapeBackdropBlurPx = with(density) { maxOf(LandscapeBackdropBlurRadius.toPx(), maxHeight.toPx() * 0.08f) }

        if (playerBackground == PlayerBackgroundStyle.GRADIENT || playerBackground == PlayerBackgroundStyle.ANIMATED_GRADIENT) {
            val stops = rememberAnimatedGradientStops(gradientColorStops, playerBackground == PlayerBackgroundStyle.ANIMATED_GRADIENT)
            if (gradientColorStops.isNotEmpty()) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .drawBehind { drawRect(Brush.horizontalGradient(colorStops = stops())) },
                )
            }
        } else if (playerBackground == PlayerBackgroundStyle.LIQUID) {
            LiquidBackground(
                artworkUrl = thumbnailUrl,
                modifier = Modifier.fillMaxSize(),
                animate = LocalPlayerBackgroundAnimating.current,
            )
        }

        val foregroundIsDark = playerBackground == PlayerBackgroundStyle.LIQUID && MaterialTheme.colorScheme.surface.luminance() >= 0.5f
        val backdropScrim = if (foregroundIsDark) Color.White else Color.Black
        val layoutDirection = LocalLayoutDirection.current
        val cutoutPadding = WindowInsets.displayCutout.asPaddingValues()
        val cutoutOuter =
            if (artworkOnEnd) {
                cutoutPadding.calculateEndPadding(layoutDirection)
            } else {
                cutoutPadding.calculateStartPadding(layoutDirection)
            }

        val artWidth = maxOf(maxHeight * 1.12f, maxWidth * 0.56f).coerceAtMost(maxWidth * 0.60f)
        val artWidthFraction = if (maxWidth > 0.dp) (artWidth / maxWidth).coerceIn(0.4f, 0.9f) else 0.56f
        val artworkEndBias by animateFloatAsState(
            targetValue = if (artworkOnEnd) 1f else 0f,
            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
            label = "landscapeArtworkAlignment",
        )
        val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val physicalArtworkOnEnd = artworkOnEnd != isRtl
        val physicalArtworkEndBias = if (isRtl) 1f - artworkEndBias else artworkEndBias
        val seamOverlap = 0.08f
        val horizontalMirrorSeam =
            physicalArtworkEndBias * (1f - artWidthFraction + seamOverlap) +
                (1f - physicalArtworkEndBias) * (artWidthFraction - seamOverlap)
        val cutoutBlurFraction =
            if (cutoutOuter > 0.dp) {
                ((cutoutOuter + 24.dp) / artWidth).coerceIn(0.10f, 0.20f)
            } else {
                0f
            }

        PlayerBackgroundArtwork(thumbnailUrl, artworkCrossfade, snapTransition = snapTransition) { currentUrl ->
            BlurredArtworkBackground(
                url = currentUrl,
                modifier = Modifier.fillMaxSize(),
                blurRadiusPx = landscapeBackdropBlurPx,
                scrimAlpha = LANDSCAPE_BACKDROP_SCRIM_ALPHA,
                horizontalCropWidth = artWidthFraction,
                horizontalArtworkBias = physicalArtworkEndBias,
                horizontalMirrorSeam = horizontalMirrorSeam,
                horizontalMirrorFromEnd = physicalArtworkOnEnd,
                liveArtwork = { canvasFrame }.takeIf { canvasContent != null || animatedCoverUrl != null },
            )
        }

        val statusBarFadeHeight = WindowInsets.systemBars.asPaddingValues().calculateTopPadding() + 24.dp
        Box(
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(statusBarFadeHeight)
                    .background(
                        Brush.verticalGradient(
                            colorStops =
                                arrayOf(
                                    0.0f to Color.Black.copy(alpha = 0.35f),
                                    0.60f to Color.Black.copy(alpha = 0.12f),
                                    1.0f to Color.Transparent,
                                ),
                        ),
                    ),
        )

        Box(
            modifier =
                Modifier
                    .fillMaxHeight()
                    .width(artWidth)
                    .align(BiasAlignment(horizontalBias = lerp(-1f, 1f, artworkEndBias), verticalBias = 0f)),
        ) {
            val edgeBlurLeftEnd =
                when {
                    physicalArtworkOnEnd -> maxOf(0.28f, cutoutBlurFraction)
                    cutoutBlurFraction > 0f -> cutoutBlurFraction
                    else -> 0f
                }
            val edgeBlurRightStart =
                when {
                    !physicalArtworkOnEnd -> minOf(0.72f, if (cutoutBlurFraction > 0f) 1f - cutoutBlurFraction else 1f)
                    cutoutBlurFraction > 0f -> 1f - cutoutBlurFraction
                    else -> 1f
                }
            val edgeBlurModifier =
                Modifier.artworkHorizontalProgressiveBlur(
                    leftStartFraction = 0f,
                    leftEndFraction = edgeBlurLeftEnd,
                    rightStartFraction = edgeBlurRightStart,
                    rightEndFraction = 1f,
                    maxRadius = 28.dp,
                    enabled = true,
                )
            PlayerBackgroundArtwork(thumbnailUrl, artworkCrossfade, snapTransition = snapTransition) { currentUrl ->
                if (hasVideo) {
                    val videoReady = (canvasContent != null && canvasReady) || (animatedCoverUrl != null && coverReady)
                    if (!videoReady) {
                        AsyncImage(
                            url = currentUrl,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize().then(edgeBlurModifier).landscapeArtworkMask({ physicalArtworkEndBias }),
                            contentScale = ContentScale.Crop,
                        )
                    }
                } else {
                    AsyncImage(
                        url = currentUrl,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize().then(edgeBlurModifier).landscapeArtworkMask({ physicalArtworkEndBias }),
                        contentScale = ContentScale.Crop,
                    )
                }
            }

            if (animatedCoverUrl != null || canvasContent != null) {
                val videoModifier =
                    Modifier
                        .fillMaxSize()
                        .landscapeArtworkMask({ physicalArtworkEndBias }) { if (canvasContent != null) 1f else videoVisible }
                if (canvasContent != null) {
                    canvasContent(videoModifier) { canvasFrame = it }
                } else if (animatedCoverUrl != null) {
                    AnimatedCoverVideo(
                        url = animatedCoverUrl,
                        cacheKey = animatedCoverCacheKey,
                        videoBytes = animatedCoverVideoBytes,
                        headers = animatedCoverHeaders,
                        playbackResource = animatedCoverPlaybackResource,
                        clips = animatedCoverClips,
                        onError = {
                            coverReady = false
                            onAnimatedCoverError(animatedCoverUrl)
                        },
                        onReadyChanged = { coverReady = it },
                        modifier = videoModifier,
                        onFrame = { canvasFrame = it },
                    )
                }
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .landscapeControlsScrim(
                    backdropScrim,
                    { artworkScrimAlpha },
                    controlsScrimAlpha,
                    artworkEndBias = { artworkEndBias },
                ),
        )
    }
}

private fun Modifier.landscapeArtworkMask(
    artworkEndBias: () -> Float,
    alpha: () -> Float = { 1f },
): Modifier =
    graphicsLayer {
        this.alpha = alpha()
        compositingStrategy = CompositingStrategy.Offscreen
    }.drawWithContent {
        val bias = artworkEndBias().coerceIn(0f, 1f)
        val mask = landscapeArtworkFadeMask(size = size, artworkEndBias = bias)
        val cx = lerp(size.width * 0.18f, size.width * 0.82f, bias)
        val scaleY = maxOf(1f, size.height / (size.width * 1.15f).coerceAtLeast(1f))
        drawContent()
        if (scaleY > 1.001f) {
            withTransform({ scale(scaleX = 1f, scaleY = scaleY, pivot = Offset(cx, size.height / 2f)) }) {
                drawRect(brush = mask, blendMode = BlendMode.DstIn)
            }
        } else {
            drawRect(brush = mask, blendMode = BlendMode.DstIn)
        }
    }

internal fun landscapeArtworkFadeMask(
    size: Size,
    artworkOnEnd: Boolean = false,
    artworkEndBias: Float = if (artworkOnEnd) 1f else 0f,
): Brush {
    // Anchor a large circle inside the artwork's sharp half so its outer arc bows smoothly across the feathered edge only.
    val cx = lerp(size.width * 0.18f, size.width * 0.82f, artworkEndBias.coerceIn(0f, 1f))
    val radius = maxOf(size.width * 0.82f, 1f)
    return Brush.radialGradient(
        0.00f to Color.Black,
        0.42f to Color.Black,
        0.55f to Color.Black.copy(alpha = 0.88f),
        0.68f to Color.Black.copy(alpha = 0.64f),
        0.80f to Color.Black.copy(alpha = 0.36f),
        0.91f to Color.Black.copy(alpha = 0.12f),
        1.00f to Color.Transparent,
        center = Offset(cx, size.height / 2f),
        radius = radius,
    )
}

/** Darkens the half of a landscape player that holds the controls, leaving [artworkAlpha] over the artwork half. */
internal fun Modifier.landscapeControlsScrim(
    color: Color,
    artworkAlpha: () -> Float,
    controlsAlpha: Float,
    artworkOnEnd: Boolean = false,
    artworkEndBias: () -> Float = { if (artworkOnEnd) 1f else 0f },
): Modifier =
    drawBehind {
        val art = artworkAlpha()
        val rawBias = artworkEndBias().coerceIn(0f, 1f)
        val rtl = layoutDirection == LayoutDirection.Rtl
        val bias = if (rtl) 1f - rawBias else rawBias
        val startColor = color.copy(alpha = lerp(art, controlsAlpha, bias))
        val midColor = color.copy(alpha = (art + controlsAlpha) * 0.5f)
        val endColor = color.copy(alpha = lerp(controlsAlpha, art, bias))
        drawRect(
            Brush.horizontalGradient(
                0f to startColor,
                0.35f to startColor,
                0.60f to midColor,
                0.85f to endColor,
                1f to endColor,
                startX = 0f,
                endX = size.width,
            ),
        )
    }

@Composable
private fun rememberFullscreenArtworkBitmap(
    thumbnailUrl: String,
    targetSize: IntSize,
): ImageBitmap? {
    LocalPlayerTrackArtwork.current?.takeIf { it.url == thumbnailUrl }?.let { return it.bitmap }
    val context = LocalPlatformContext.current
    var artwork by remember(thumbnailUrl) { mutableStateOf<ImageBitmap?>(null) }

    val request =
        remember(context, thumbnailUrl, targetSize) {
            ImageRequest
                .Builder(context)
                .data(thumbnailUrl)
                .size(targetSize.width, targetSize.height)
                .scale(Scale.FILL)
                .build()
        }
    PrefetchPlayerArtwork(request, targetSize)
    LaunchedEffect(request) {
        val loaded =
            withContext(Dispatchers.IO) {
                val result = runCatching { SingletonImageLoader.get(context).execute(request) }.getOrNull()
                (result as? SuccessResult)?.image?.toImageBitmap()
            }
        if (loaded != null) {
            artwork = loaded
        }
    }

    return artwork
}

private data class FullscreenCropTransform(
    val offsetX: Float,
    val offsetY: Float,
    val width: Float,
    val height: Float,
)

private fun calculateFullscreenCropTransform(
    imageWidth: Float,
    imageHeight: Float,
    dstWidth: Float,
    dstHeight: Float,
): FullscreenCropTransform {
    val scale = max(dstWidth / imageWidth, dstHeight / imageHeight)
    val width = imageWidth * scale
    val height = imageHeight * scale
    return FullscreenCropTransform(
        offsetX = (dstWidth - width) / 2f,
        offsetY = (dstHeight - height) / 2f,
        width = width,
        height = height,
    )
}

private fun DrawScope.drawFullscreenCrop(
    artwork: ImageBitmap,
    transform: FullscreenCropTransform,
) {
    drawImage(
        image = artwork,
        dstOffset = IntOffset(transform.offsetX.roundToInt(), transform.offsetY.roundToInt()),
        dstSize = IntSize(transform.width.roundToInt(), transform.height.roundToInt()),
    )
}

@Composable
private fun FullscreenBlurredBackdropCanvas(
    artwork: ImageBitmap,
    blurRadius: Dp = FullscreenBackdropBlurRadius,
    scrimAlpha: Float = 0f,
    cropOverride: FloatArray? = null,
    liveArtwork: (() -> ImageBitmap?)? = null,
) {
    BlurredArtworkBackground(
        artwork = artwork,
        modifier = Modifier.fillMaxSize(),
        blurRadiusPx = with(LocalDensity.current) { blurRadius.toPx() },
        scrimAlpha = if (supportsNativeBlur()) scrimAlpha else max(scrimAlpha, 0.34f),
        cropOverride = cropOverride,
        liveArtwork = liveArtwork,
    )
}

@Composable
private fun FullscreenMirroredBlurCanvas(
    artwork: ImageBitmap,
    mirrorSeamFraction: Float,
    mirrorFadeStart: Float,
    blurRadius: Dp = FullscreenBottomBlurRadius,
    scrimAlpha: Float = 0f,
) {
    BlurredArtworkBackground(
        artwork = artwork,
        modifier = Modifier.fillMaxSize(),
        blurRadiusPx = with(LocalDensity.current) { blurRadius.toPx() },
        scrimAlpha = if (supportsNativeBlur()) scrimAlpha else max(scrimAlpha, 0.24f),
        mirrorSeam = mirrorSeamFraction,
        mirrorFadeStart = mirrorFadeStart,
    )
}

@Composable
private fun ClipFrameBleed(
    frame: () -> ImageBitmap?,
    alpha: () -> Float,
    seam: Float,
    fadeStart: Float,
) {
    val bitmap = frame() ?: return
    Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha() }) {
        FullscreenMirroredBlurCanvas(
            artwork = bitmap,
            mirrorSeamFraction = seam,
            mirrorFadeStart = fadeStart,
            scrimAlpha = BLURRED_ARTWORK_SCRIM_ALPHA,
        )
    }
}

@Composable
private fun FullscreenSharpArtworkCanvas(
    artwork: ImageBitmap,
    mirrorSeamFraction: Float,
    alphaMask: Brush,
) {
    BoxWithConstraints(
        modifier =
            Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(
                        brush = alphaMask,
                        blendMode = BlendMode.DstIn,
                    )
                },
    ) {
        val density = LocalDensity.current
        val fullWidthPx = with(density) { maxWidth.toPx() }
        val fullHeightPx = with(density) { maxHeight.toPx() }
        val zoneHeightPx = fullHeightPx * mirrorSeamFraction
        val artworkTransform =
            remember(artwork, fullWidthPx, zoneHeightPx) {
                calculateFullscreenCropTransform(
                    imageWidth = artwork.width.toFloat(),
                    imageHeight = artwork.height.toFloat(),
                    dstWidth = fullWidthPx,
                    dstHeight = zoneHeightPx,
                )
            }

        Canvas(modifier = Modifier.fillMaxSize()) {
            drawFullscreenCrop(artwork, artworkTransform)
        }
    }
}

internal const val FULLSCREEN_TITLE_TRANSITION_OFFSET_FRACTION = 0.08f
internal const val FULLSCREEN_MIN_FADE_SPAN_FRACTION = 0.18f
internal val LandscapePlayerHorizontalPadding = 28.dp
internal val LandscapePlayerVerticalPadding = 20.dp
internal val LandscapePlayerArtworkSize = 392.dp
private const val LANDSCAPE_CONTROLS_SCRIM_ALPHA = 0.48f
private const val LANDSCAPE_LYRICS_BESIDE_SCRIM_ALPHA = 0.22f
private const val LANDSCAPE_CONTROLS_BESIDE_SCRIM_ALPHA = 0.20f
private const val LANDSCAPE_BACKDROP_SCRIM_ALPHA = 0.04f
internal val PlayerArtworkCornerRadius = 12.dp
val PlayerArtworkShape = RoundedCornerShape(PlayerArtworkCornerRadius)

// Even a white poster must leave enough contrast behind the controls after platform blur.
private val WideArtworkScrimAlpha = lyricsContrastScrimAlpha(Color.White, listOf(Color.White))
private val FullscreenBackdropBlurRadius = 48.dp
private val LandscapeBackdropBlurRadius = 28.dp
private val FullscreenBottomBlurRadius = 24.dp
private const val BLURRED_ARTWORK_SCRIM_ALPHA = 0.12f

@Composable
fun PlayerGradientBackground(
    colors: List<Color>,
    animate: Boolean,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    content: @Composable () -> Unit = {},
) {
    val stops = rememberAnimatedGradientStops(remember(colors) { playerGradientStops(colors) }, animate, active)
    Box(
        modifier.fillMaxSize().drawBehind {
            val colorStops = stops()
            if (colorStops.isNotEmpty()) drawRect(Brush.verticalGradient(colorStops = colorStops))
        },
    ) {
        content()
    }
}

internal fun playerGradientStops(colors: List<Color>): Array<Pair<Float, Color>> =
    when {
        colors.size >= 3 -> arrayOf(0.0f to colors[0], 0.5f to colors[1], 1.0f to colors[2])
        colors.isNotEmpty() -> arrayOf(0.0f to colors[0], 0.6f to colors[0].copy(alpha = 0.7f), 1.0f to Color.Black)
        else -> emptyArray()
    }

@Composable
internal fun rememberAnimatedGradientStops(
    gradientColorStops: Array<Pair<Float, Color>>,
    animate: Boolean,
    active: Boolean = true,
): () -> Array<Pair<Float, Color>> {
    val transitioningStops =
        gradientColorStops
            .map { (position, color) ->
                val animatedColor by animateColorAsState(color, tween(500))
                position to animatedColor
            }.toTypedArray()
    if (!animate || transitioningStops.size < 2) return { transitioningStops }
    val motionEnabled = LocalPlayerBackgroundAnimating.current && active
    val visibility = LocalVisualWorkActive.current

    val colors = transitioningStops.map { it.second }
    var gradientPhase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(colors.size, motionEnabled, visibility) {
        if (!motionEnabled) return@LaunchedEffect
        visibility.collectLatest { shown ->
            if (!shown) return@collectLatest
            var lastUpdateTime = playbackAnimationOrigin.elapsedNow().inWholeMilliseconds
            while (true) {
                // Step on the playback clock's grid, like Liquid, so these repaints can share frames with other ticks.
                delay(playbackAnimationDelayMillis(playbackAnimationOrigin.elapsedNow().inWholeMilliseconds, 50L))
                val updateTime = playbackAnimationOrigin.elapsedNow().inWholeMilliseconds
                val elapsedMillis = (updateTime - lastUpdateTime).coerceIn(0L, 100L)
                gradientPhase = (gradientPhase + elapsedMillis * 0.00025f) % colors.size
                lastUpdateTime = updateTime
            }
        }
    }

    return {
        val baseIndex = gradientPhase.toInt()
        val fraction = gradientPhase - baseIndex

        fun colorAt(offset: Int): Color {
            val start = colors[(baseIndex + offset) % colors.size]
            val stop = colors[(baseIndex + offset + 1) % colors.size]
            return interpolatePlayerGradientColor(start, stop, fraction)
        }

        arrayOf(
            0.0f to colorAt(0),
            0.5f to colorAt(1),
            1.0f to colorAt(2),
        )
    }
}

internal const val ALBUM_ART_SHARED_KEY = "player_album_art"

internal fun Shape.asStaticShape(): Shape =
    object : Shape {
        override fun createOutline(
            size: Size,
            layoutDirection: LayoutDirection,
            density: Density,
        ): Outline = this@asStaticShape.createOutline(size, layoutDirection, density)
    }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun staticConnectedLeadingButtonShapes(): ToggleButtonShapes {
    val shape = ButtonGroupDefaults.connectedLeadingButtonShape.asStaticShape()
    val pressShape = ButtonGroupDefaults.connectedLeadingButtonPressShape.asStaticShape()
    return ButtonGroupDefaults.connectedLeadingButtonShapes(
        shape = shape,
        pressedShape = pressShape,
        checkedShape = shape,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun staticConnectedTrailingButtonShapes(): ToggleButtonShapes {
    val shape = ButtonGroupDefaults.connectedTrailingButtonShape.asStaticShape()
    val pressShape = ButtonGroupDefaults.connectedTrailingButtonPressShape.asStaticShape()
    return ButtonGroupDefaults.connectedTrailingButtonShapes(
        shape = shape,
        pressedShape = pressShape,
        checkedShape = shape,
    )
}
