@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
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
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
import com.metrolist.shared.settings.PlayerThumbnailStyle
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
import com.metrolist.shared.ui.player.PlayerFullscreenArtworkBackground
import com.metrolist.shared.ui.player.PlayerGradientBackground
import com.metrolist.shared.ui.theme.getGradientColors
import com.metrolist.shared.ui.utils.ArtworkBlurStyle
import com.metrolist.shared.utils.OsUtil
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.hypot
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
    val captionInsets =
        when {
            PlayerState.isFullscreen || UiState.isNativeFullscreen -> WindowInsets(0)
            OsUtil.isWindows -> LocalCaptionBarInsets.current.only(WindowInsetsSides.Top)
            !Settings.shared.enableSystemWindowFrame -> WindowInsets(top = 32.dp)
            else -> WindowInsets(0)
        }
    val desktopLyricsOnLeft = Settings.shared.landscapeLyricsOnLeft

    BoxWithConstraints(
        modifier =
            Modifier
                .fillMaxSize()
                .focusRequester(fullscreenFocusRequester)
                .onFocusChanged { onBackgroundFocusChanged(it.isFocused) }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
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
        val isWideWindow = availableWidth >= 760.dp && windowSize.width > windowSize.height
        var showFullscreenLyrics by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(UiState.showLyricsDrawer, isWideWindow, queueDrawerOpen, PlayerState.isExpanded) {
            if (!UiState.showLyricsDrawer || !isWideWindow || queueDrawerOpen || !PlayerState.isExpanded) {
                showFullscreenLyrics = false
            }
        }
        val fullscreenLyricsActive = isWideWindow && UiState.showLyricsDrawer && showFullscreenLyrics && !queueDrawerOpen
        val modernLandscapeMode = fullscreenLyricsActive
        val hasArtwork = !PlayerState.currentArtworkUrl.isNullOrBlank()
        val showWideFeatheredArtwork = fullscreenLyricsActive && hasArtwork
        val fullscreenArtwork =
            showWideFeatheredArtwork ||
                (
                    Settings.shared.playerThumbnailStyle == PlayerThumbnailStyle.FULLSCREEN &&
                        !UiState.showLyricsDrawer &&
                        hasArtwork
                )
        val isSolid = playerBackgroundStyle == PlayerBackgroundStyle.SOLID && !fullscreenArtwork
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

        var rootBoxCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
        var artworkRevealOrigin by remember { mutableStateOf<Offset?>(null) }
        val artworkUrl = PlayerState.currentArtworkUrl
        val motionEnabled = rememberNavigationMotion().enabled
        val showFeatheredBackdrop = fullscreenArtwork && artworkUrl != null
        val fullscreenRevealProgress by animateFloatAsState(
            targetValue = if (showFeatheredBackdrop) 1f else 0f,
            animationSpec =
                if (!motionEnabled) {
                    snap()
                } else if (showFeatheredBackdrop) {
                    tween(durationMillis = 560, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
                } else {
                    tween(durationMillis = 420, easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f))
                },
            label = "fullscreenArtworkWaterReveal",
        )
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(baseBackgroundColor)
                    .onGloballyPositioned { rootBoxCoordinates = it },
        ) {
            if (!showFeatheredBackdrop || fullscreenRevealProgress < 0.999f) {
                FullscreenBackdropLayer(
                    playerBackgroundStyle = playerBackgroundStyle,
                    seedColor = seedColor,
                )
            }
            // Keeps lyrics readable over bright artwork or gradients; fullscreen lyrics draw a second one over the artwork backdrop.
            val lyricsContrastScrim: @Composable (Boolean) -> Unit = { visible ->
                if (!isSolid) {
                    val hasArtworkLayer =
                        playerBackgroundStyle == PlayerBackgroundStyle.BLURRED_ARTWORK ||
                            playerBackgroundStyle == PlayerBackgroundStyle.LIQUID
                    LyricsContrastScrim(
                        backgroundColors =
                            when (playerBackgroundStyle) {
                                PlayerBackgroundStyle.BLURRED_ARTWORK -> listOf(colorScheme.surfaceContainerHigh)
                                PlayerBackgroundStyle.LIQUID -> listOf(baseBackgroundColor)
                                else -> getGradientColors(seedColor)
                            },
                        artworkUrl = PlayerState.currentArtworkUrl.takeIf { hasArtworkLayer },
                        artworkScrimAlpha = 0.5f,
                        artworkSaturation = 1.25f,
                        isLiquid = playerBackgroundStyle == PlayerBackgroundStyle.LIQUID,
                        visible = visible,
                        foregroundColor = iconTint.copy(alpha = 1f),
                    )
                }
            }
            lyricsContrastScrim(UiState.showLyricsDrawer && !fullscreenArtwork)
            SideEffect {
                if (PlayerState.isExpanded) {
                    UiState.playerPanels.canShowBoth = availableWidth - preferredWidth > 900.dp
                }
            }
            val dockQueue = availableWidth.widthBreakpoint >= AdaptiveWidthBreakpoint.EXPANDED
            val targetQueueWidth = minOf(preferredWidth, if (dockQueue) availableWidth - 480.dp else availableWidth)
            val queueDrawerWidth = if (queueDrawerOpen) targetQueueWidth else 0.dp
            val animatedQueueWidth by animateDpAsState(
                targetValue = queueDrawerWidth,
                animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f),
                label = "queueWidth",
            )
            val useDesktopQueueOverlay = modernLandscapeMode && dockQueue && !UiState.showLyricsDrawer
            val queueTransitionProgress by animateFloatAsState(
                targetValue = if (useDesktopQueueOverlay && queueDrawerOpen) 1f else 0f,
                animationSpec = spring(dampingRatio = 0.84f, stiffness = 340f),
                label = "desktopQueueOverlayProgress",
            )
            // A docked queue narrows the player, so the artwork backdrop and the controls share these bounds and orientation.
            val playerEndPadding = if (dockQueue && !useDesktopQueueOverlay) animatedQueueWidth.coerceAtLeast(0.dp) else 0.dp
            val isWidePlayer =
                modernLandscapeMode || (availableWidth - playerEndPadding >= 760.dp && windowSize.width > windowSize.height)
            val animatedCoverUrl = PlayerState.animatedCoverUrl
            var artworkCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
            var metadataBounds by remember { mutableStateOf<Rect?>(null) }
            var metadataColor by remember(artworkUrl, animatedCoverUrl, fullscreenArtwork, isWidePlayer) {
                mutableStateOf<Color?>(null)
            }
            var hasAnimatedFrame by remember(animatedCoverUrl, isWidePlayer) { mutableStateOf(false) }
            val artworkAnimating =
                PlayerState.isPlaying && !UiState.videoFullscreenObscuresPlayer && rememberNavigationMotion().enabled
            val sharedAnimatedCover =
                rememberAnimatedCoverState(
                    url = animatedCoverUrl,
                    active = artworkAnimating,
                    sampleBlur = isWideWindow || fullscreenArtwork,
                )
            val artworkIconTint = if (fullscreenArtwork && !isWidePlayer) Color.White.copy(alpha = 0.8f) else iconTint
            val controlsBackdrop = if (artworkIconTint.luminance() > 0.5f) Color.Black else Color.White

            val keepAnimatedBackdropWarm =
                isWideWindow && UiState.showLyricsDrawer && animatedCoverUrl != null && !queueDrawerOpen
            if ((fullscreenRevealProgress > 0.001f || keepAnimatedBackdropWarm) && artworkUrl != null) {
                Box(
                    Modifier
                        .matchParentSize()
                        .padding(end = playerEndPadding)
                        .onGloballyPositioned { artworkCoordinates = it }
                        .then(
                            if (fullscreenRevealProgress <= 0.001f) {
                                Modifier.graphicsLayer { alpha = 0f }
                            } else if (fullscreenRevealProgress < 0.999f) {
                                Modifier
                                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                                    .drawWithContent {
                                        drawContent()
                                        val p = fullscreenRevealProgress.coerceIn(0f, 1f)
                                        val origin =
                                            artworkRevealOrigin ?: Offset(size.width * 0.72f, size.height * 0.42f)
                                        val maxRadius =
                                            hypot(
                                                maxOf(origin.x, size.width - origin.x),
                                                maxOf(origin.y, size.height - origin.y),
                                            ).coerceAtLeast(1f)
                                        val outerRadius = (maxRadius * 1.18f * p).coerceAtLeast(1f)
                                        val featherWidth = maxRadius * 0.26f
                                        val innerStop = ((outerRadius - featherWidth) / outerRadius).coerceIn(0f, 0.94f)
                                        drawRect(
                                            brush =
                                                Brush.radialGradient(
                                                    0f to Color.Black,
                                                    innerStop to Color.Black,
                                                    1f to Color.Transparent,
                                                    center = origin,
                                                    radius = outerRadius,
                                                ),
                                            blendMode = BlendMode.DstIn,
                                        )
                                    }
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    FullscreenArtworkBackdrop(
                        artworkUrl = artworkUrl,
                        animatedCoverUrl = animatedCoverUrl,
                        playerBackgroundStyle = playerBackgroundStyle,
                        baseBackgroundColor = baseBackgroundColor,
                        seedColor = seedColor,
                        isWide = isWidePlayer,
                        metadataBounds = metadataBounds,
                        hasAnimatedFrame = hasAnimatedFrame,
                        onHasAnimatedFrameChanged = { hasAnimatedFrame = it },
                        onTextColorChanged = { url, color -> if (url == artworkUrl) metadataColor = color },
                        controlsBesideArtwork = isWidePlayer,
                        artworkOnEnd = isWidePlayer && !queueDrawerOpen && UiState.showLyricsDrawer && desktopLyricsOnLeft,
                        lyricsVisible = isWidePlayer && UiState.showLyricsDrawer,
                        sharedAnimatedCover = sharedAnimatedCover,
                        updateTargetSize = fullscreenRevealProgress > 0.001f,
                    )
                    lyricsContrastScrim(modernLandscapeMode)
                    if (!isWidePlayer && animatedCoverUrl != null) {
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
                }
            }

            BoxWithConstraints(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(end = playerEndPadding),
            ) {
                val isWide = isWidePlayer

                BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(captionInsets)) {
                    var chromeControlsVisible by remember { mutableStateOf(true) }
                    val content = @Composable {
                        // Non-solid backdrops are dark even in light theme; iconTint already tracks that.
                        PlayerControlColors(
                            LocalPlayerControlBlendMode provides BlendMode.SrcOver.takeIf { fullscreenArtwork },
                            LocalFullscreenArtworkTextColor provides metadataColor,
                            LocalFullscreenArtworkIsStacked provides (fullscreenArtwork && !isWide),
                            LocalUsesFullscreenPlayerArtwork provides fullscreenArtwork,
                            LocalSharedAnimatedCoverState provides sharedAnimatedCover,
                            LocalPlayerMetadataPlaced provides { coordinates ->
                                val root = artworkCoordinates
                                if (fullscreenArtwork && root?.isAttached == true && coordinates.isAttached) {
                                    metadataBounds = root.localBoundingBoxOf(coordinates, clipBounds = false)
                                }
                            },
                            darkBackdrop = (metadataColor ?: artworkIconTint).luminance() > 0.5f,
                        ) {
                            FullscreenContentLayout(
                                currentTrack = currentTrack,
                                availableHeight = maxHeight,
                                isWide = isWide,
                                toggleWindowFullscreen = toggleFullscreen,
                                closeExpandedPlayer = ::closeExpandedPlayer,
                                iconTint = artworkIconTint,
                                closeButtonContainerColor =
                                    if (fullscreenArtwork && artworkUrl != null) {
                                        controlsBackdrop.copy(alpha = 0.36f)
                                    } else {
                                        Color.Transparent
                                    },
                                queueOpen = queueDrawerOpen,
                                modernLandscape = modernLandscapeMode,
                                lyricsOnLeft = desktopLyricsOnLeft,
                                onLyricsOnLeftChange = { Settings.shared.landscapeLyricsOnLeft = it },
                                onEnterFullscreenLyrics = {
                                    // Fullscreen lyrics replace the queue, so entering them closes it.
                                    UiState.showPersistentPlayerDrawer = false
                                    showFullscreenLyrics = true
                                },
                                onExitFullscreenLyrics = { showFullscreenLyrics = false },
                                onArtworkPositioned = { coords ->
                                    val root = rootBoxCoordinates
                                    if (root?.isAttached == true && coords.isAttached) {
                                        artworkRevealOrigin = root.localBoundingBoxOf(coords, clipBounds = false).center
                                    }
                                },
                                dockedQueueWidth = if (useDesktopQueueOverlay) targetQueueWidth else 0.dp,
                                queueTransitionProgress = queueTransitionProgress,
                                useQueueOverlayTransition = useDesktopQueueOverlay,
                                onControlsVisibleChanged = { chromeControlsVisible = it },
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
                            AnimatedVisibility(
                                visible = chromeControlsVisible,
                                enter = fadeIn(animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec()),
                                exit = fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
                                modifier = Modifier.align(Alignment.TopStart).padding(24.dp),
                            ) {
                                IconButton(
                                    onClick = {
                                        PlayerState.toggleExpandedMode()
                                    },
                                    modifier = Modifier.size(48.dp),
                                    colors =
                                        IconButtonDefaults.iconButtonColors(
                                            containerColor =
                                                if (fullscreenArtwork && artworkUrl != null) {
                                                    controlsBackdrop.copy(alpha = 0.36f)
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
                    }

                    content()
                    if (!OsUtil.isWindows) {
                        if (PlayerState.isFullscreen) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .padding(end = if (useDesktopQueueOverlay) targetQueueWidth * queueTransitionProgress else 0.dp),
                            ) {
                                closeButton()
                            }
                        } else {
                            backButton()
                        }
                    }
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
                        if (useDesktopQueueOverlay) {
                            slideInVertically(
                                initialOffsetY = { it },
                                animationSpec = spring(dampingRatio = 0.84f, stiffness = 340f),
                            ) + fadeIn(tween(220))
                        } else {
                            expandHorizontally(
                                expandFrom = Alignment.End,
                                animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f),
                            ) +
                                slideInHorizontally(
                                    initialOffsetX = { it },
                                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f),
                                ) + fadeIn()
                        },
                    exit =
                        if (useDesktopQueueOverlay) {
                            slideOutVertically(
                                targetOffsetY = { it },
                                animationSpec = spring(dampingRatio = 0.90f, stiffness = 420f),
                            ) + fadeOut(tween(180))
                        } else {
                            shrinkHorizontally(
                                shrinkTowards = Alignment.End,
                                animationSpec = spring(dampingRatio = 0.88f, stiffness = 450f),
                            ) +
                                slideOutHorizontally(
                                    targetOffsetX = { it },
                                    animationSpec = spring(dampingRatio = 0.88f, stiffness = 450f),
                                ) + fadeOut()
                        },
                ) {
                    val desktopQueueCardColor =
                        if (colorScheme.surface.luminance() < 0.5f) {
                            colorScheme.surfaceContainer.copy(alpha = 0.72f)
                        } else {
                            colorScheme.surfaceContainerLow.copy(alpha = 0.78f)
                        }
                    DesktopQueueContent(
                        onDismiss = { UiState.showPersistentPlayerDrawer = false },
                        colorScheme = MaterialTheme.colorScheme,
                        shape = RoundedCornerShape(24.dp),
                        containerColor = desktopQueueCardColor,
                        tonalElevation = 0.dp,
                        expressiveRows = true,
                        modifier =
                            Modifier
                                .width(
                                    if (useDesktopQueueOverlay) {
                                        targetQueueWidth
                                    } else {
                                        animatedQueueWidth.coerceAtLeast(0.dp)
                                    },
                                ).padding(top = 8.dp, end = 8.dp, bottom = 8.dp),
                    )
                }
            }
        }
        if (PlayerState.isReconnecting) {
            Text(
                stringResource(Res.string.playback_reconnecting),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.align(Alignment.TopCenter).padding(8.dp),
            )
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
            Box(modifier = Modifier.fillMaxSize()) {
                AsyncImage(
                    url = PlayerState.currentArtworkUrl ?: "",
                    artworkPreview = PlayerState.artworkPreview,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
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
private fun FullscreenArtworkBackdrop(
    artworkUrl: String,
    animatedCoverUrl: String?,
    playerBackgroundStyle: PlayerBackgroundStyle,
    baseBackgroundColor: Color,
    seedColor: Color,
    isWide: Boolean,
    metadataBounds: Rect?,
    hasAnimatedFrame: Boolean,
    onHasAnimatedFrameChanged: (Boolean) -> Unit,
    onTextColorChanged: (String, Color?) -> Unit,
    controlsBesideArtwork: Boolean,
    artworkOnEnd: Boolean,
    lyricsVisible: Boolean,
    sharedAnimatedCover: AnimatedCoverState,
    updateTargetSize: Boolean,
) {
    val artworkAnimating = PlayerState.isPlaying && !UiState.videoFullscreenObscuresPlayer && rememberNavigationMotion().enabled
    PlayerFullscreenArtworkBackground(
        thumbnailUrl = artworkUrl,
        playerBackground = playerBackgroundStyle,
        backgroundColor = baseBackgroundColor,
        gradientColors = getGradientColors(seedColor),
        isLandscape = isWide,
        active = artworkAnimating,
        textBounds = metadataBounds,
        canvasKey = animatedCoverUrl?.let { artworkUrl to it },
        canvasReady = hasAnimatedFrame,
        controlsBesideArtwork = controlsBesideArtwork,
        artworkOnEnd = artworkOnEnd,
        lyricsVisible = lyricsVisible,
        canvasContent =
            animatedCoverUrl?.let { url ->
                @Composable { modifier, onFrame ->
                    AnimatedCover(
                        url = url,
                        modifier = modifier,
                        active = artworkAnimating,
                        onFrameAvailabilityChanged = onHasAnimatedFrameChanged,
                        onFrame = onFrame,
                        sharedState = sharedAnimatedCover,
                        updateTargetSize = updateTargetSize,
                    )
                }
            },
    )
}
