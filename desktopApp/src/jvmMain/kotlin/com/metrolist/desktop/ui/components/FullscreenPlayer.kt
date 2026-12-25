@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.metrolist.desktop.state.app.UiState
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.close_fullscreen_player
import com.metrolist.shared.generated.resources.exit_expanded_mode
import com.metrolist.shared.generated.resources.lock_queue
import com.metrolist.shared.generated.resources.n_song
import com.metrolist.shared.generated.resources.playback_reconnecting
import com.metrolist.shared.generated.resources.queue
import com.metrolist.shared.generated.resources.recommended
import com.metrolist.shared.generated.resources.removed_from_queue
import com.metrolist.shared.generated.resources.repeat
import com.metrolist.shared.generated.resources.shuffle
import com.metrolist.shared.generated.resources.sleep_timer
import com.metrolist.shared.generated.resources.undo
import com.metrolist.shared.generated.resources.unlock_queue
import com.metrolist.shared.generated.resources.up_next
import com.metrolist.shared.model.RepeatMode
import com.metrolist.shared.model.previewThumbnailUrl
import com.metrolist.shared.settings.PlayerBackgroundStyle
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.ContainedLoadingIndicator
import com.metrolist.shared.ui.components.LiquidBackground
import com.metrolist.shared.ui.components.LocalPlayerControlBlendMode
import com.metrolist.shared.ui.components.PlayerControlColors
import com.metrolist.shared.ui.components.lyrics.LyricsContrastScrim
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.navigation.AdaptiveWidthBreakpoint
import com.metrolist.shared.ui.navigation.rememberNavigationMotion
import com.metrolist.shared.ui.navigation.widthBreakpoint
import com.metrolist.shared.ui.player.AutomixBackdrop
import com.metrolist.shared.ui.player.AutomixMotion
import com.metrolist.shared.ui.player.PlayerFullscreenArtworkBackground
import com.metrolist.shared.ui.player.PlayerGradientBackground
import com.metrolist.shared.ui.theme.getGradientColors
import com.metrolist.shared.ui.utils.ArtworkBlurStyle
import com.metrolist.shared.utils.OsUtil
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun FullscreenPlayerView(
    seedColor: Color,
    toggleFullscreen: () -> Unit,
    onFocus: (() -> Unit)? = null,
    onBackgroundFocusChanged: (Boolean) -> Unit = {},
) {
    val playerBackgroundStyle = Settings.shared.playerBackgroundStyle
    val currentTrack = PlayerState.currentTrack
    val fullscreenFocusRequester = remember { FocusRequester() }
    LaunchedEffect(PlayerState.isExpanded) {
        if (PlayerState.isExpanded) fullscreenFocusRequester.requestFocus()
    }

    val colorScheme = MaterialTheme.colorScheme

    fun closeExpandedPlayer() {
        PlayerState.exitExpanded()
    }
    val hasFullscreenArtwork = hasFullscreenPlayerArtwork()
    val lyricsFraction by animateFloatAsState(
        targetValue = if (UiState.showLyricsDrawer) 1f else 0f,
        animationSpec = tween(450, easing = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f)),
        label = "lyricsFraction",
    )
    val isSolid = playerBackgroundStyle == PlayerBackgroundStyle.SOLID
    val baseBackgroundColor = if (isSolid) colorScheme.surfaceContainer else Color.Black
    val iconTint =
        when {
            isSolid -> {
                colorScheme.onSurface.copy(alpha = 0.8f)
            }

            playerBackgroundStyle == PlayerBackgroundStyle.LIQUID && colorScheme.surface.luminance() >= 0.5f -> {
                Color.Black.copy(alpha = 0.8f)
            }

            else -> {
                Color.White.copy(alpha = 0.8f)
            }
        }
    val captionInsets =
        when {
            PlayerState.isFullscreen || UiState.isNativeFullscreen -> WindowInsets(0)
            OsUtil.isWindows -> LocalCaptionBarInsets.current.only(WindowInsetsSides.Top)
            !Settings.shared.enableSystemWindowFrame -> WindowInsets(top = 32.dp)
            else -> WindowInsets(0)
        }

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(baseBackgroundColor)
                .focusRequester(fullscreenFocusRequester)
                .onFocusChanged { onBackgroundFocusChanged(it.isFocused) }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
        ) {
            val availableWidth = maxWidth
            val windowSize = LocalWindowInfo.current.containerSize
            val preferredWidth =
                when (AdaptiveWidthBreakpoint.of(currentWindowAdaptiveInfoV2().windowSizeClass.minWidthDp.dp)) {
                    AdaptiveWidthBreakpoint.COMPACT -> 320.dp
                    AdaptiveWidthBreakpoint.MEDIUM -> 360.dp
                    else -> 420.dp
                }
            val queueDrawerOpen = UiState.showPersistentPlayerDrawer
            SideEffect {
                if (PlayerState.isExpanded) {
                    UiState.playerPanels.canShowBoth = availableWidth - preferredWidth > 900.dp
                }
            }
            val dockQueue = availableWidth.widthBreakpoint >= AdaptiveWidthBreakpoint.EXPANDED
            val queueDrawerWidth =
                if (queueDrawerOpen) {
                    minOf(preferredWidth, if (dockQueue) availableWidth - 480.dp else availableWidth)
                } else {
                    0.dp
                }
            val animatedQueueWidth by animateDpAsState(
                targetValue = queueDrawerWidth,
                animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f),
                label = "queueWidth",
            )
            val dockedQueueWidth = if (dockQueue) animatedQueueWidth.coerceAtLeast(0.dp) else 0.dp
            // The window's minimum width is above the breakpoint, so the window's shape decides the layout too.
            val isWide = availableWidth - dockedQueueWidth >= 760.dp && windowSize.width > windowSize.height
            // A wide player shows the artwork beside the controls, over the chosen background.
            val stackedArtwork = hasFullscreenArtwork && !isWide
            val bleedsArtwork = hasFullscreenArtwork && isWide
            if (!stackedArtwork) {
                FullscreenBackdropLayer(
                    playerBackgroundStyle = playerBackgroundStyle,
                    seedColor = seedColor,
                )
            }
            if (!isSolid && !stackedArtwork) {
                val hasArtwork =
                    playerBackgroundStyle == PlayerBackgroundStyle.BLURRED_ARTWORK ||
                        playerBackgroundStyle == PlayerBackgroundStyle.LIQUID
                LyricsContrastScrim(
                    backgroundColors =
                        when (playerBackgroundStyle) {
                            PlayerBackgroundStyle.BLURRED_ARTWORK -> listOf(colorScheme.surfaceContainerHigh)
                            PlayerBackgroundStyle.LIQUID -> listOf(baseBackgroundColor)
                            else -> getGradientColors(seedColor)
                        },
                    artworkUrl = PlayerState.currentArtworkUrl.takeIf { hasArtwork },
                    artworkScrimAlpha = 0.5f,
                    artworkSaturation = 1.25f,
                    isLiquid = playerBackgroundStyle == PlayerBackgroundStyle.LIQUID,
                    visible = UiState.showLyricsDrawer,
                    foregroundColor = iconTint.copy(alpha = 1f),
                )
            }
            var artworkCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(end = dockedQueueWidth)
                    .onGloballyPositioned { artworkCoordinates = it },
            ) {
                val artworkIconTint = if (stackedArtwork) Color.White.copy(alpha = 0.8f) else iconTint
                val controlsBackdrop = if (artworkIconTint.luminance() > 0.5f) Color.Black else Color.White
                val artworkUrl = PlayerState.currentArtworkUrl
                val animatedCoverUrl = PlayerState.animatedCoverUrl
                var metadataBounds by remember { mutableStateOf<Rect?>(null) }
                // The static artwork backdrop darkens behind its metadata, which stays white.
                val metadataColor = Color.White.takeIf { stackedArtwork && animatedCoverUrl == null }
                val motion = if (hasFullscreenArtwork) rememberDesktopArtworkMotion() else null
                val incomingCanvas = rememberIncomingCanvas(motion)

                if (stackedArtwork && artworkUrl != null) {
                    AutomixBackdrop(motion, currentTrack?.id, Modifier.matchParentSize().background(Color.Black)) { preview ->
                        val url = preview?.previewThumbnailUrl ?: artworkUrl
                        val canvas = if (preview == null) animatedCoverUrl else incomingCanvas
                        var hasAnimatedFrame by remember(canvas) { mutableStateOf(false) }
                        FullscreenArtworkBackdrop(
                            artworkUrl = url,
                            animatedCoverUrl = canvas,
                            playerBackgroundStyle = playerBackgroundStyle,
                            seedColor = seedColor,
                            metadataBounds = metadataBounds,
                            hasAnimatedFrame = hasAnimatedFrame,
                            onHasAnimatedFrameChanged = { hasAnimatedFrame = it },
                        )
                        if (canvas != null) {
                            val fadeHeight = with(LocalDensity.current) { 48.dp.toPx() }
                            Box(
                                Modifier.matchParentSize().drawBehind {
                                    val controlsTop = (metadataBounds?.top ?: size.height * 0.5f).coerceIn(0f, size.height)
                                    drawRect(
                                        Brush.verticalGradient(
                                            colors = listOf(Color.Transparent, controlsBackdrop.copy(alpha = 0.8f)),
                                            startY = controlsTop - fadeHeight,
                                            endY = controlsTop,
                                        ),
                                    )
                                },
                            )
                        }
                        if (lyricsFraction > 0f) {
                            BlurredArtworkBackdrop(Modifier.graphicsLayer { alpha = 0.88f * lyricsFraction }, url)
                        }
                    }
                }
                AnimatedVisibility(
                    visible = bleedsArtwork,
                    enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
                    exit = fadeOut(MaterialTheme.motionScheme.defaultEffectsSpec()),
                ) {
                    BleedingArtwork(
                        lyricsFraction = { lyricsFraction },
                        controlsTop = { metadataBounds?.top },
                        motion = motion.takeIf { bleedsArtwork },
                        incomingCanvas = incomingCanvas,
                    )
                }

                BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(captionInsets)) {
                    val content = @Composable {
                        // Non-solid backdrops are dark even in light theme; iconTint already tracks that.
                        PlayerControlColors(
                            LocalPlayerControlBlendMode provides BlendMode.SrcOver.takeIf { stackedArtwork },
                            LocalFullscreenArtworkTextColor provides metadataColor,
                            LocalFullscreenArtworkIsStacked provides stackedArtwork,
                            LocalPlayerMetadataPlaced provides { coordinates ->
                                val root = artworkCoordinates
                                if ((stackedArtwork || bleedsArtwork) && root?.isAttached == true && coordinates.isAttached) {
                                    metadataBounds = root.localBoundingBoxOf(coordinates, clipBounds = false)
                                }
                            },
                            darkBackdrop = (metadataColor ?: artworkIconTint).luminance() > 0.5f,
                        ) {
                            FullscreenContentLayout(
                                currentTrack = currentTrack,
                                availableHeight = maxHeight,
                                isWide = isWide,
                                bleedsArtwork = bleedsArtwork,
                                lyricsFraction = lyricsFraction,
                                toggleWindowFullscreen = toggleFullscreen,
                                closeExpandedPlayer = ::closeExpandedPlayer,
                                iconTint = artworkIconTint,
                                closeButtonContainerColor =
                                    if (stackedArtwork) {
                                        controlsBackdrop.copy(alpha = 0.8f)
                                    } else {
                                        Color.Transparent
                                    },
                            )
                        }
                    }

                    val closeButton = @Composable {
                        if (isWide) {
                            IconButton(
                                onClick = ::closeExpandedPlayer,
                                modifier =
                                    Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(24.dp)
                                        .size(48.dp),
                                shapes = IconButtonDefaults.shapes(),
                            ) {
                                Icon(
                                    imageVector = MetrolistIcons.Default.Close,
                                    contentDescription = stringResource(Res.string.close_fullscreen_player),
                                    tint = artworkIconTint,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        }
                    }

                    val backButton = @Composable {
                        if (isWide) {
                            IconButton(
                                onClick = {
                                    PlayerState.toggleExpandedMode()
                                },
                                modifier =
                                    Modifier
                                        .align(Alignment.TopStart)
                                        .padding(24.dp)
                                        .size(48.dp),
                                colors =
                                    IconButtonDefaults.iconButtonColors(
                                        containerColor =
                                            if (bleedsArtwork) {
                                                controlsBackdrop.copy(alpha = 0.8f)
                                            } else {
                                                Color.Transparent
                                            },
                                    ),
                                shapes = IconButtonDefaults.shapes(),
                            ) {
                                Icon(
                                    imageVector = MetrolistIcons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = stringResource(Res.string.exit_expanded_mode),
                                    tint = artworkIconTint,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        }
                    }

                    content()
                    if (!OsUtil.isWindows) {
                        if (PlayerState.isFullscreen) {
                            closeButton()
                        } else {
                            backButton()
                        }
                    }
                }
                if (PlayerState.isReconnecting) {
                    Text(
                        stringResource(Res.string.playback_reconnecting),
                        style = MaterialTheme.typography.labelLarge,
                        color = artworkIconTint.copy(alpha = 1f),
                        modifier = Modifier.align(Alignment.TopCenter).padding(8.dp),
                    )
                }
            }
            if (queueDrawerOpen && !dockQueue) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(colorScheme.scrim.copy(alpha = 0.4f))
                        .clickable { UiState.showPersistentPlayerDrawer = false },
                )
            }
            Row(
                modifier = Modifier.fillMaxHeight().windowInsetsPadding(captionInsets).align(Alignment.CenterEnd),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AnimatedVisibility(
                    visible = queueDrawerOpen,
                    modifier = Modifier.fillMaxHeight(),
                    enter =
                        expandHorizontally(
                            expandFrom = Alignment.End,
                            animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f),
                        ) +
                            slideInHorizontally(
                                initialOffsetX = { it },
                                animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f),
                            ) + fadeIn(),
                    exit =
                        shrinkHorizontally(
                            shrinkTowards = Alignment.End,
                            animationSpec = spring(dampingRatio = 0.88f, stiffness = 450f),
                        ) +
                            slideOutHorizontally(
                                targetOffsetX = { it },
                                animationSpec = spring(dampingRatio = 0.88f, stiffness = 450f),
                            ) + fadeOut(),
                ) {
                    DesktopQueueContent(
                        onDismiss = { UiState.showPersistentPlayerDrawer = false },
                        colorScheme = MaterialTheme.colorScheme,
                        modifier = Modifier.width(animatedQueueWidth.coerceAtLeast(0.dp)).padding(top = 8.dp, end = 8.dp, bottom = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun FullscreenBackdropLayer(
    playerBackgroundStyle: PlayerBackgroundStyle,
    seedColor: Color,
) {
    when (playerBackgroundStyle) {
        PlayerBackgroundStyle.GRADIENT -> {
            PlayerGradientBackground(
                getGradientColors(seedColor),
                animate = false,
                active = false,
            )
        }

        PlayerBackgroundStyle.ANIMATED_GRADIENT -> {
            PlayerGradientBackground(
                getGradientColors(seedColor),
                animate = true,
                active = PlayerState.isPlaying && !UiState.videoFullscreenObscuresPlayer,
            )
        }

        PlayerBackgroundStyle.BLURRED_ARTWORK -> {
            BlurredArtworkBackdrop()
        }

        PlayerBackgroundStyle.LIQUID -> {
            LiquidBackground(
                artworkUrl = PlayerState.currentArtworkUrl,
                animate = PlayerState.isPlaying && !UiState.videoFullscreenObscuresPlayer,
            )
        }

        PlayerBackgroundStyle.SOLID -> {
        }
    }
}

@Composable
private fun BlurredArtworkBackdrop(
    modifier: Modifier = Modifier,
    url: String? = PlayerState.currentArtworkUrl,
) {
    AsyncImage(
        url = url.orEmpty(),
        artworkPreview = PlayerState.artworkPreview.takeIf { url == PlayerState.currentArtworkUrl },
        modifier = modifier.fillMaxSize(),
        contentScale = ContentScale.Crop,
        maxDecodeWidth = 256,
        saturation = 1.25f,
        blur =
            ArtworkBlurStyle(
                radius = 64.dp,
                backgroundColor = Color.Black,
                scale = 1.6f,
                edgeTreatment = BlurredEdgeTreatment.Unbounded,
                scrimColor = Color.Black.copy(alpha = 0.5f),
            ),
    )
}

/**
 * A full-height cover on the start edge that fades into the player background beside it. As [lyricsFraction] goes to 1 it
 * shrinks towards the top corner and also fades out above [controlsTop], where the controls move to.
 */
@Composable
private fun BleedingArtwork(
    lyricsFraction: () -> Float,
    controlsTop: () -> Float?,
    motion: AutomixMotion?,
    incomingCanvas: String?,
) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxHeight()
                .width(bleedingArtworkWidth(maxWidth, maxHeight))
                .graphicsLayer {
                    compositingStrategy = CompositingStrategy.Offscreen
                    transformOrigin = TransformOrigin(if (rtl) 1f else 0f, 0f)
                    scaleX = lerp(1f, LYRICS_ARTWORK_SCALE, lyricsFraction())
                    scaleY = scaleX
                }.drawWithCache {
                    val fade =
                        Brush.horizontalGradient(
                            0.6f to Color.Black,
                            0.7f to Color.Black.copy(alpha = 0.9f),
                            0.82f to Color.Black.copy(alpha = 0.5f),
                            0.92f to Color.Black.copy(alpha = 0.15f),
                            1f to Color.Transparent,
                            startX = if (rtl) size.width else 0f,
                            endX = if (rtl) 0f else size.width,
                        )
                    // The controls reach the cover halfway through the transition.
                    val bottomFade = (2f * lyricsFraction() - 1f).coerceIn(0f, 1f)
                    val fadeEnd = (controlsTop() ?: (size.height * 0.6f)) / LYRICS_ARTWORK_SCALE
                    val controlsFade =
                        Brush.verticalGradient(
                            0f to Color.Black,
                            0.25f to Color.Black.copy(alpha = 1f - 0.12f * bottomFade),
                            0.5f to Color.Black.copy(alpha = 1f - 0.45f * bottomFade),
                            0.75f to Color.Black.copy(alpha = 1f - 0.82f * bottomFade),
                            1f to Color.Black.copy(alpha = 1f - bottomFade),
                            startY = fadeEnd * 0.55f,
                            endY = fadeEnd,
                        )
                    // Reaches past the cover, whose scaled edge would otherwise keep a line of unmasked pixels.
                    val maskOffset = Offset(-1f, -1f)
                    val maskSize = Size(size.width + 2f, size.height + 2f)
                    onDrawWithContent {
                        drawContent()
                        drawRect(fade, maskOffset, maskSize, blendMode = BlendMode.DstIn)
                        if (bottomFade > 0f) drawRect(controlsFade, maskOffset, maskSize, blendMode = BlendMode.DstIn)
                    }
                },
        ) {
            AutomixBackdrop(motion, PlayerState.currentTrack?.id) { preview ->
                val animatedCoverUrl = if (preview == null) PlayerState.animatedCoverUrl else incomingCanvas
                var hasAnimatedFrame by remember(animatedCoverUrl) { mutableStateOf(false) }
                Crossfade(
                    preview?.previewThumbnailUrl ?: PlayerState.currentArtworkUrl,
                    animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
                ) { url ->
                    AsyncImage(
                        url = url ?: "",
                        artworkPreview = PlayerState.artworkPreview.takeIf { url == PlayerState.currentArtworkUrl },
                        modifier = Modifier.fillMaxSize().alpha(if (hasAnimatedFrame) 0f else 1f),
                        contentScale = ContentScale.Crop,
                    )
                }
                AnimatedCover(
                    playerCanvas = true,
                    url = animatedCoverUrl,
                    active = PlayerState.isPlaying && !UiState.videoFullscreenObscuresPlayer && rememberNavigationMotion().enabled,
                    modifier = Modifier.fillMaxSize(),
                    onFrameAvailabilityChanged = { hasAnimatedFrame = it },
                )
            }
        }
    }
}

@Composable
private fun FullscreenArtworkBackdrop(
    artworkUrl: String,
    animatedCoverUrl: String?,
    playerBackgroundStyle: PlayerBackgroundStyle,
    seedColor: Color,
    metadataBounds: Rect?,
    hasAnimatedFrame: Boolean,
    onHasAnimatedFrameChanged: (Boolean) -> Unit,
) {
    val artworkAnimating = PlayerState.isPlaying && !UiState.videoFullscreenObscuresPlayer && rememberNavigationMotion().enabled
    PlayerFullscreenArtworkBackground(
        thumbnailUrl = artworkUrl,
        playerBackground = playerBackgroundStyle,
        backgroundColor = Color.Black,
        gradientColors = getGradientColors(seedColor),
        active = artworkAnimating,
        textBounds = metadataBounds,
        canvasKey = animatedCoverUrl?.let { artworkUrl to it },
        canvasReady = hasAnimatedFrame,
        canvasContent =
            animatedCoverUrl?.let { url ->
                @Composable { modifier ->
                    AnimatedCover(
                        playerCanvas = true,
                        url = url,
                        modifier = modifier,
                        active = artworkAnimating,
                        onFrameAvailabilityChanged = onHasAnimatedFrameChanged,
                    )
                }
            },
    )
}
