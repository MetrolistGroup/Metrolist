@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.metrolist.desktop.state.app.AppState
import com.metrolist.desktop.state.app.UiState
import com.metrolist.desktop.state.content.ArtistState
import com.metrolist.desktop.state.playback.ListenTogetherState
import com.metrolist.desktop.state.playback.LyricsState
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.desktop.utils.WaylandScale
import com.metrolist.shared.api.lyrics.LyricsUtils
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.close_video_fullscreen
import com.metrolist.shared.generated.resources.copy_debug_info
import com.metrolist.shared.generated.resources.copy_url_at_current_time
import com.metrolist.shared.generated.resources.lyrics_menu
import com.metrolist.shared.generated.resources.lyrics_overlay_on_video
import com.metrolist.shared.generated.resources.next
import com.metrolist.shared.generated.resources.pause
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.previous
import com.metrolist.shared.generated.resources.stats_for_nerds
import com.metrolist.shared.generated.resources.switch_to_audio
import com.metrolist.shared.generated.resources.thumbnail
import com.metrolist.shared.model.RepeatMode
import com.metrolist.shared.model.isLive
import com.metrolist.shared.model.previewThumbnailUrl
import com.metrolist.shared.playback.PendingSeekPosition
import com.metrolist.shared.settings.PlayerType
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.displayName
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.ui.components.DesktopPlayerConnectedButtonGroup
import com.metrolist.shared.ui.components.LiveBadge
import com.metrolist.shared.ui.components.PlayerControlColors
import com.metrolist.shared.ui.components.PlayerLikeShareButtons
import com.metrolist.shared.ui.components.PlayerPrimaryControls
import com.metrolist.shared.ui.components.PopupVisibility
import com.metrolist.shared.ui.components.VintagePlayerControls
import com.metrolist.shared.ui.components.VintagePlayerControlsText
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.components.isLikedAsState
import com.metrolist.shared.ui.components.lyrics.LyricsOffsetEditor
import com.metrolist.shared.ui.components.lyrics.rememberCaptionLyricsPositionState
import com.metrolist.shared.ui.components.playbackMarquee
import com.metrolist.shared.ui.components.sliders.MetroProgressTransitionState
import com.metrolist.shared.ui.components.sliders.rememberPendingSeekPosition
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.menu.CursorDropdownMenu
import com.metrolist.shared.ui.menu.rememberCursorContextMenuState
import com.metrolist.shared.ui.navigation.AdaptiveWidthBreakpoint
import com.metrolist.shared.ui.navigation.navigationPopupSource
import com.metrolist.shared.ui.navigation.widthBreakpoint
import com.metrolist.shared.ui.theme.uiEnhanced
import com.metrolist.shared.utils.OsUtil
import com.metrolist.shared.utils.ShareUrls
import com.metrolist.shared.utils.formatDuration
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.stringResource
import java.awt.Point
import java.awt.Toolkit
import java.awt.image.BufferedImage
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun VideoFullscreenOverlay(
    colorScheme: ColorScheme,
    toggleWindowFullscreen: () -> Unit,
) {
    val visible = PlayerState.isExpanded && UiState.showVideoFullscreen && PlayerState.isVideoAvailable && PlayerState.currentTrack != null
    val visibility = remember { MutableTransitionState(false) }
    visibility.targetState = visible
    SideEffect { UiState.videoFullscreenObscuresPlayer = visibility.isIdle && visibility.currentState && visible }
    DisposableEffect(Unit) { onDispose { UiState.videoFullscreenObscuresPlayer = false } }
    val showQueue = UiState.showVideoFullscreenQueue
    val showLyrics = UiState.showVideoFullscreenLyrics
    var subtitleOffset by remember { mutableStateOf(IntOffset.Zero) }
    var showDetailsDialog by remember { mutableStateOf(false) }

    AnimatedVisibility(
        visibleState = visibility,
        enter = fadeIn(tween(220)),
        exit = fadeOut(tween(220)),
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize().background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            val availableWidth = maxWidth
            val preferredWidth =
                when (AdaptiveWidthBreakpoint.of(currentWindowAdaptiveInfoV2().windowSizeClass.minWidthDp.dp)) {
                    AdaptiveWidthBreakpoint.COMPACT -> 320.dp
                    AdaptiveWidthBreakpoint.MEDIUM -> 360.dp
                    else -> 420.dp
                }

            val drawerWidth = minOf(preferredWidth, (availableWidth - 260.dp).coerceAtLeast(260.dp))
            SideEffect {
                UiState.videoFullscreenPanels.canShowBoth = availableWidth - drawerWidth * 2 >= 480.dp
            }

            val animatedQueueWidth by animateDpAsState(
                targetValue = drawerWidth,
                animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f),
                label = "queueWidth",
            )

            val animatedLyricsWidth by animateDpAsState(
                targetValue = drawerWidth,
                animationSpec = tween(durationMillis = 280, easing = EaseOutCubic),
                label = "lyricsWidth",
            )

            val useLyricsVideoOverlay = Settings.shared.overlayLyricsOnVideo && !showQueue
            val totalActiveDrawerWidth =
                (if (showQueue) drawerWidth else 0.dp) +
                    (if (showLyrics && !useLyricsVideoOverlay) drawerWidth else 0.dp)
            val isOverlayMode =
                availableWidth.widthBreakpoint < AdaptiveWidthBreakpoint.EXPANDED || (availableWidth - totalActiveDrawerWidth) < 480.dp

            val targetVideoEndPadding = if (isOverlayMode) 0.dp else totalActiveDrawerWidth
            val animatedVideoEndPadding by animateDpAsState(
                targetValue = targetVideoEndPadding,
                animationSpec = tween(durationMillis = 280, easing = EaseOutCubic),
                label = "videoEndPadding",
            )

            val onQueueClickAction = {
                val showQueue = !UiState.showVideoFullscreenQueue
                UiState.showVideoFullscreenQueue = showQueue
            }
            val onLyricsClickAction = {
                val showLyrics = !UiState.showVideoFullscreenLyrics
                UiState.showVideoFullscreenLyrics = showLyrics
                if (showLyrics && LyricsState.currentLyricsEntries.isEmpty()) {
                    PlayerState.currentTrack?.let(LyricsState::fetchLyrics)
                }
            }

            Box(modifier = Modifier.fillMaxSize()) {
                VideoPlayerArea(
                    colorScheme = colorScheme,
                    showQueue = showQueue,
                    onQueueClick = onQueueClickAction,
                    showLyrics = showLyrics,
                    onLyricsClick = onLyricsClickAction,
                    showOverlayLyrics = showLyrics && useLyricsVideoOverlay,
                    overlayLyricsWidth = animatedLyricsWidth.coerceAtLeast(0.dp),
                    subtitleOffset = subtitleOffset,
                    onSubtitleOffsetChange = { subtitleOffset = it },
                    toggleWindowFullscreen = toggleWindowFullscreen,
                    onShowDetailsDialog = { showDetailsDialog = true },
                    modifier = Modifier.fillMaxSize().padding(end = animatedVideoEndPadding.coerceAtLeast(0.dp)),
                )

                Row(
                    modifier = Modifier.fillMaxHeight().align(Alignment.CenterEnd),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AnimatedVisibility(
                        visible = showQueue,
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
                            onDismiss = { UiState.showVideoFullscreenQueue = false },
                            colorScheme = colorScheme,
                            modifier = Modifier.width(animatedQueueWidth.coerceAtLeast(0.dp)),
                        )
                    }

                    LyricsDrawer(
                        drawerOpen = showLyrics && !useLyricsVideoOverlay,
                        animatedDrawerWidth = animatedLyricsWidth.coerceAtLeast(0.dp),
                        colorScheme = colorScheme,
                        onClose = { UiState.showVideoFullscreenLyrics = false },
                    )
                }
            }
        }
    }

    PopupVisibility(visible = showDetailsDialog) {
        MediaDetailsDialog(
            song = PlayerState.currentTrack,
            onDismiss = { showDetailsDialog = false },
        )
    }
}

@Composable
private fun VideoLyricsOverlay(
    width: Dp,
    bottomClearance: Dp,
    colorScheme: ColorScheme,
    showControls: Boolean,
    showLyricsMenu: Boolean,
    onShowLyricsMenuChange: (Boolean) -> Unit,
    controlsInteractionSource: MutableInteractionSource,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(
        PlayerState.currentTrack?.id,
        Settings.shared.lyricsProviderOrder,
        Settings.shared.lyricsEnabledProviders,
        Settings.shared.lyricsYoutubeCaptionsEnabled,
    ) {
        PlayerState.currentTrack?.let(LyricsState::refreshLyricsForSettings)
    }

    Box(
        modifier =
            modifier
                .width(width)
                .fillMaxHeight(),
    ) {
        Spacer(
            modifier =
                Modifier
                    .matchParentSize()
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                    .drawWithCache {
                        val height = size.height
                        if (height <= 0f) return@drawWithCache onDrawBehind {}
                        val clearPx = bottomClearance.toPx()
                        val fadeEnd = ((height - clearPx) / height).coerceIn(0f, 1f)
                        if (fadeEnd <= 0f) return@drawWithCache onDrawBehind {}
                        val fadeStart = ((height - clearPx - 72.dp.toPx()) / height).coerceIn(0f, fadeEnd)
                        val horizontalScrim =
                            Brush.horizontalGradient(
                                0f to Color.Transparent,
                                0.22f to Color.Black.copy(alpha = 0.25f),
                                1f to Color.Black.copy(alpha = 0.58f),
                            )
                        val verticalMask =
                            Brush.verticalGradient(
                                0f to Color.Black,
                                fadeStart to Color.Black,
                                fadeEnd to Color.Transparent,
                                1f to Color.Transparent,
                            )
                        onDrawBehind {
                            drawRect(horizontalScrim)
                            drawRect(brush = verticalMask, blendMode = BlendMode.DstIn)
                        }
                    },
        )
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(top = 56.dp, bottom = bottomClearance, start = 16.dp, end = 24.dp),
        ) {
            Box(modifier = Modifier.weight(1f)) {
                DesktopLyricsContent(
                    textColor = Color.White,
                    isVisible = true,
                )
            }
            AnimatedVisibility(
                visible = LyricsState.showLyricsOffsetEditor,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                LyricsOffsetEditor(
                    offsetMs = LyricsState.currentLyricsOffsetMs,
                    onOffsetChange = { LyricsState.updateLyricsOffset(it) },
                    onDone = { LyricsState.showLyricsOffsetEditor = false },
                    contentColor = Color.White,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
        AnimatedVisibility(
            visible = showControls || showLyricsMenu,
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 64.dp, end = 16.dp),
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(200)),
        ) {
            Box {
                IconButton(
                    onClick = { onShowLyricsMenuChange(!showLyricsMenu) },
                    modifier =
                        Modifier
                            .hoverable(controlsInteractionSource)
                            .background(Color.Black.copy(alpha = 0.5f), CircleShape)
                            .size(36.dp)
                            .navigationPopupSource(),
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        imageVector = MetrolistIcons.Outlined.MoreVert,
                        contentDescription = stringResource(Res.string.lyrics_menu),
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
                LyricsActionsMenuCard(
                    expanded = showLyricsMenu,
                    colorScheme = colorScheme,
                    onDismiss = { onShowLyricsMenuChange(false) },
                    onShowLyricsOffset = {
                        onShowLyricsMenuChange(false)
                        LyricsState.showLyricsOffsetEditor = true
                    },
                )
            }
        }
    }
}

@Composable
private fun VideoPlayerArea(
    colorScheme: ColorScheme,
    showQueue: Boolean,
    onQueueClick: () -> Unit,
    showLyrics: Boolean,
    onLyricsClick: () -> Unit,
    showOverlayLyrics: Boolean,
    overlayLyricsWidth: Dp,
    subtitleOffset: IntOffset,
    onSubtitleOffsetChange: (IntOffset) -> Unit,
    toggleWindowFullscreen: () -> Unit,
    onShowDetailsDialog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isControlsVisible by remember { mutableStateOf(true) }
    var lastActivityTime by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var isDraggingSeekbar by remember { mutableStateOf(false) }
    var controlsHeight by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    val bottomControlsInteractionSource = remember { MutableInteractionSource() }
    val isBottomControlsHovered by bottomControlsInteractionSource.collectIsHoveredAsState()
    val topControlsInteractionSource = remember { MutableInteractionSource() }
    val isTopControlsHovered by topControlsInteractionSource.collectIsHoveredAsState()
    var showOverlayLyricsMenu by remember { mutableStateOf(false) }

    LaunchedEffect(showOverlayLyrics) {
        if (!showOverlayLyrics) showOverlayLyricsMenu = false
    }

    val areControlsVisible =
        isControlsVisible ||
            !PlayerState.isPlaying ||
            isDraggingSeekbar ||
            isBottomControlsHovered ||
            isTopControlsHovered ||
            showOverlayLyricsMenu

    val resetInactivity =
        remember {
            {
                isControlsVisible = true
                lastActivityTime = System.currentTimeMillis()
            }
        }

    LaunchedEffect(Unit) {
        resetInactivity()
    }

    LaunchedEffect(isBottomControlsHovered, isTopControlsHovered) {
        if (isBottomControlsHovered || isTopControlsHovered) {
            resetInactivity()
        }
    }

    LaunchedEffect(
        isControlsVisible,
        PlayerState.isPlaying,
        isDraggingSeekbar,
        isBottomControlsHovered,
        isTopControlsHovered,
        showOverlayLyricsMenu,
    ) {
        if (!isControlsVisible ||
            !PlayerState.isPlaying ||
            isDraggingSeekbar ||
            isBottomControlsHovered ||
            isTopControlsHovered ||
            showOverlayLyricsMenu
        ) {
            return@LaunchedEffect
        }
        while (true) {
            delay(250.milliseconds)
            if (System.currentTimeMillis() - lastActivityTime >= 2500L) {
                isControlsVisible = false
                break
            }
        }
    }

    val blankCursor =
        remember {
            if (WaylandScale.isNativeWaylandActive()) {
                PointerIcon.Default
            } else {
                try {
                    val img = BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB)
                    val cursor = Toolkit.getDefaultToolkit().createCustomCursor(img, Point(0, 0), "blank_cursor")
                    PointerIcon(cursor)
                } catch (_: Exception) {
                    PointerIcon.Default
                }
            }
        }

    val currentPointerIcon = if (!areControlsVisible) blankCursor else PointerIcon.Default

    Box(
        modifier =
            modifier
                .pointerHoverIcon(currentPointerIcon)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            when (event.type) {
                                PointerEventType.Move,
                                PointerEventType.Enter,
                                PointerEventType.Press,
                                PointerEventType.Release,
                                PointerEventType.Scroll,
                                -> {
                                    resetInactivity()
                                }

                                PointerEventType.Exit -> {
                                }
                            }
                        }
                    }
                },
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            VideoFullscreenDisplay(
                onTogglePlay = {
                    resetInactivity()
                    PlayerState.togglePlay()
                },
                modifier = Modifier.fillMaxSize(),
            )

            if (PlayerState.isVideoResolving) {
                LoadingIndicator(
                    modifier = Modifier.size(48.dp),
                    color = Color.White,
                )
            }

            if (PlayerState.isSubtitleActive && !showLyrics) {
                val castFlags =
                    remember {
                        PlayerState.castManager.state
                            .map { it.isConnected to it.isBuffering }
                            .distinctUntilChanged()
                    }
                val castState = PlayerState.castManager.state.value
                val castStatus by castFlags.collectAsState(castState.isConnected to castState.isBuffering)
                val smoothPosition =
                    rememberCaptionLyricsPositionState(
                        lyrics = LyricsState.currentLyricsEntries,
                        currentPositionFlow = PlayerState.playbackPosition,
                        positionReader = PlayerState::currentMediaPositionMs,
                        playbackSpeed =
                            PlayerState.player.playbackSpeed
                                .collectAsState()
                                .value,
                        timingOffsetMs = LyricsState.currentLyricsOffsetMs,
                        isPlaying = PlayerState.isPlaying,
                        songId = PlayerState.currentTrack?.id,
                        isCasting = castStatus.first,
                        isBuffering = castStatus.second,
                        finalLineDurationMs = LyricsUtils.FINAL_DYNAMIC_LINE_DURATION_MS,
                    )
                val animatedBottomPadding by animateDpAsState(
                    targetValue =
                        if (areControlsVisible) {
                            if (Settings.shared.playerType == PlayerType.CLASSIC) controlsHeight.coerceAtLeast(220.dp) else 220.dp
                        } else {
                            120.dp
                        },
                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f),
                    label = "subtitleBottomPadding",
                )
                SubtitleOverlay(
                    lyricsPositionState = smoothPosition,
                    offset = subtitleOffset,
                    onOffsetChange = onSubtitleOffsetChange,
                    bottomPadding = animatedBottomPadding.coerceAtLeast(0.dp),
                )
            }

            if (UiState.showVideoStatsForNerds) {
                VideoStatsForNerdsOverlay(
                    modifier =
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 16.dp, top = 68.dp),
                    onClose = { UiState.showVideoStatsForNerds = false },
                )
            }
        }

        AnimatedVisibility(
            visible = showOverlayLyrics,
            modifier = Modifier.fillMaxHeight().align(Alignment.CenterEnd),
            enter =
                fadeIn(tween(240)) +
                    slideInHorizontally(initialOffsetX = { it / 6 }, animationSpec = tween(260, easing = EaseOutCubic)),
            exit =
                fadeOut(tween(180)) +
                    slideOutHorizontally(targetOffsetX = { it / 6 }, animationSpec = tween(200, easing = EaseOutCubic)),
        ) {
            VideoLyricsOverlay(
                width = overlayLyricsWidth,
                bottomClearance = (controlsHeight - 48.dp).coerceAtLeast(148.dp),
                colorScheme = colorScheme,
                showControls = areControlsVisible,
                showLyricsMenu = showOverlayLyricsMenu,
                onShowLyricsMenuChange = {
                    resetInactivity()
                    showOverlayLyricsMenu = it
                },
                controlsInteractionSource = topControlsInteractionSource,
            )
        }

        if (!OsUtil.isWindows) {
            AnimatedVisibility(
                visible = areControlsVisible,
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 16.dp, end = if (PlayerState.isFullscreen) 64.dp else 16.dp),
                enter = fadeIn(tween(200)),
                exit = fadeOut(tween(200)),
            ) {
                IconButton(
                    onClick = PlayerState::toggleFullscreenVideo,
                    modifier =
                        Modifier
                            .hoverable(topControlsInteractionSource)
                            .background(Color.Black.copy(alpha = 0.5f), CircleShape)
                            .size(40.dp),
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(MetrolistIcons.Outlined.MusicNote, stringResource(Res.string.switch_to_audio), tint = Color.White)
                }
            }

            if (PlayerState.isFullscreen) {
                AnimatedVisibility(
                    visible = areControlsVisible,
                    modifier = Modifier.align(Alignment.TopEnd).padding(16.dp),
                    enter = fadeIn(tween(200)),
                    exit = fadeOut(tween(200)),
                ) {
                    IconButton(
                        onClick = {
                            toggleWindowFullscreen()
                        },
                        modifier =
                            Modifier
                                .hoverable(topControlsInteractionSource)
                                .background(Color.Black.copy(alpha = 0.5f), CircleShape)
                                .size(40.dp),
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Icon(
                            imageVector = MetrolistIcons.Default.Close,
                            contentDescription = stringResource(Res.string.close_video_fullscreen),
                            tint = Color.White,
                        )
                    }
                }
            } else {
                AnimatedVisibility(
                    visible = areControlsVisible,
                    modifier = Modifier.align(Alignment.TopStart).padding(16.dp),
                    enter = fadeIn(tween(200)),
                    exit = fadeOut(tween(200)),
                ) {
                    IconButton(
                        onClick = {
                            UiState.showVideoFullscreen = false
                            PlayerState.exitExpanded()
                        },
                        modifier =
                            Modifier
                                .hoverable(topControlsInteractionSource)
                                .background(Color.Black.copy(alpha = 0.5f), CircleShape)
                                .size(40.dp),
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Icon(
                            imageVector = MetrolistIcons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(Res.string.close_video_fullscreen),
                            tint = Color.White,
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = areControlsVisible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(200)),
        ) {
            FullscreenVideoControls(
                colorScheme = colorScheme,
                showQueue = showQueue,
                onQueueClick = {
                    resetInactivity()
                    onQueueClick()
                },
                showLyrics = showLyrics,
                onLyricsClick = {
                    resetInactivity()
                    onLyricsClick()
                },
                onDraggingChange = { isDraggingSeekbar = it },
                onUserInteract = resetInactivity,
                modifier =
                    Modifier
                        .hoverable(bottomControlsInteractionSource)
                        .onSizeChanged { controlsHeight = with(density) { it.height.toDp() } },
                toggleWindowFullscreen = toggleWindowFullscreen,
                onShowDetailsDialog = onShowDetailsDialog,
            )
        }
    }
}

@Composable
private fun FullscreenVideoControls(
    colorScheme: ColorScheme,
    showQueue: Boolean,
    onQueueClick: () -> Unit,
    showLyrics: Boolean,
    onLyricsClick: () -> Unit,
    onDraggingChange: (Boolean) -> Unit,
    onUserInteract: () -> Unit,
    toggleWindowFullscreen: () -> Unit,
    onShowDetailsDialog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isDragging by remember { mutableStateOf(false) }
    var dragProgress by remember { mutableStateOf(0f) }
    val duration by PlayerState.player.duration.collectAsState(0L)
    val isLive = playerIsLiveStream()
    val isListenTogetherGuest = ListenTogetherState.isListenTogetherGuest()
    var sliderWidthPx by remember { mutableIntStateOf(0) }
    val smoothPosition = rememberPlayerProgressPosition(duration, sliderWidthPx, isLive)
    var pendingSeek by rememberPendingSeekPosition(
        songId = PlayerState.currentTrack?.id,
        durationMs = duration,
        enabled = !isListenTogetherGuest && !isLive && duration > 0L,
        position = { PlayerState.playbackPosition.value },
        renderedPosition = { smoothPosition.longValue },
    )
    // Read the initial slider value without subscribing this row to position samples.
    val sampledProgress = if (duration > 0L) PlayerState.playbackPosition.value.toFloat() / duration else 0f
    val playerMenu = rememberCursorContextMenuState()
    val swapControls = PlayerState.swapPlayerControls

    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.7f),
                            Color.Black.copy(alpha = 0.9f),
                        ),
                    ),
                ).padding(top = 48.dp),
    ) {
        val controlsWidth = maxWidth
        // Component fit: the vintage and classic wide controls need 960 dp of bar.
        val isWideControls = controlsWidth >= 960.dp
        val isClassic = Settings.shared.playerType == PlayerType.CLASSIC
        val stackClassicControls = isClassic && !isListenTogetherGuest && !isWideControls
        val horizontalPadding = if (stackClassicControls) ((controlsWidth - 280.dp) / 2).coerceIn(0.dp, 40.dp) else 40.dp

        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = horizontalPadding, vertical = 32.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val canSeek = !isListenTogetherGuest && !isLive
                val metroTransitionState = remember { MetroProgressTransitionState() }
                val currentOccurrenceId = PlayerState.currentTrackOccurrenceId

                if (isLive) {
                    LiveBadge()
                    LiveProgressBar(
                        modifier = Modifier.weight(1f),
                        color = colorScheme.primary,
                        songId = currentOccurrenceId,
                        metroTransitionState = metroTransitionState,
                    )
                    val elapsedPosition = PlayerState.player.currentPosition.collectAsState(0L)
                    PlayerProgressTime(
                        positionProvider = { elapsedPosition.value },
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.9f),
                    )
                } else {
                    PlayerProgressTime(
                        positionProvider = {
                            if (isDragging) (dragProgress * duration).toLong() else pendingSeek?.targetMs ?: smoothPosition.longValue
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.9f),
                    )
                    PlayerSlider(
                        songId = currentOccurrenceId,
                        metroTransitionState = metroTransitionState,
                        value =
                            if (isDragging || pendingSeek != null) dragProgress else sampledProgress.coerceIn(0f, 1f),
                        valueProvider = {
                            when {
                                isDragging -> dragProgress
                                pendingSeek != null -> pendingSeek!!.targetMs.toFloat() / duration
                                duration > 0L -> (smoothPosition.longValue.toFloat() / duration).coerceIn(0f, 1f)
                                else -> 0f
                            }
                        },
                        onValueChange = {
                            if (canSeek) {
                                pendingSeek = null
                                isDragging = true
                                onDraggingChange(true)
                                dragProgress = it
                                onUserInteract()
                            }
                        },
                        onValueChangeFinished = {
                            if (canSeek) {
                                pendingSeek = PendingSeekPosition((dragProgress * duration).toLong(), PlayerState.playbackPosition.value)
                                isDragging = false
                                onDraggingChange(false)
                                PlayerState.seekTo(dragProgress)
                                onUserInteract()
                            }
                        },
                        style = Settings.shared.sliderStyle,
                        isPlaying = PlayerState.isPlaying,
                        color = colorScheme.primary,
                        bufferedValue = PlayerState.bufferedProgress,
                        enabled = canSeek,
                        modifier = Modifier.weight(1f).onSizeChanged { sliderWidthPx = it.width },
                    )
                    Text(
                        text = formatDuration(duration),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.9f),
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            if (stackClassicControls) {
                PlayerControlColors(darkBackdrop = true) {
                    ClassicPlayerTransportControls(
                        isPlaying = PlayerState.isPlaying,
                        buttonHeight = 52.dp,
                        modifier = Modifier.widthIn(max = 400.dp).align(Alignment.CenterHorizontally),
                        onUserInteract = onUserInteract,
                    )
                }
                Spacer(Modifier.height(8.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth().height(64.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val infoSection: @Composable (Modifier) -> Unit = { sectionModifier ->
                    Row(
                        modifier = sectionModifier,
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = if (swapControls) Arrangement.Center else Arrangement.Start,
                    ) {
                        val track = PlayerState.currentTrack
                        if (track != null) {
                            AsyncImage(
                                url = track.previewThumbnailUrl,
                                contentDescription = stringResource(Res.string.thumbnail),
                                modifier = Modifier.size(48.dp).clip(RoundedCornerShape(uiEnhanced(4.dp, 8.dp))),
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f, fill = false).padding(end = 12.dp)) {
                                Text(
                                    track.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier =
                                        Modifier.playbackMarquee(
                                            iterations = 1,
                                            initialDelayMillis = 1500,
                                            velocity = 30.dp,
                                        ),
                                )
                                Row(
                                    modifier =
                                        Modifier.playbackMarquee(
                                            iterations = 1,
                                            initialDelayMillis = 1500,
                                            velocity = 30.dp,
                                        ),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    track.artists.forEachIndexed { idx, artist ->
                                        Text(
                                            artist.displayName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = Color.White.copy(alpha = 0.7f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier =
                                                Modifier.clickable(
                                                    enabled = artist.id != null,
                                                    indication = null,
                                                    interactionSource = remember { MutableInteractionSource() },
                                                ) {
                                                    onUserInteract()
                                                    artist.id?.let {
                                                        UiState.showVideoFullscreen = false
                                                        PlayerState.exitExpanded()
                                                        ArtistState
                                                            .fetchArtistData(it)
                                                    }
                                                },
                                        )
                                        if (idx < track.artists.lastIndex) {
                                            Text(
                                                ", ",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = Color.White.copy(alpha = 0.7f),
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                            if (isWideControls) {
                                Spacer(Modifier.width(16.dp))
                                val isLiked = SongLikeState.isLikedAsState(track.id)
                                Box {
                                    if (isClassic && !isListenTogetherGuest) {
                                        ClassicPlayerActionButtons(
                                            onShareClick = {
                                                onUserInteract()
                                                AppState.shareLink(ShareUrls.song(track.id), track.title)
                                            },
                                            onShowPlayerMenu = {
                                                onUserInteract()
                                                playerMenu.openAnchored()
                                            },
                                        )
                                    } else {
                                        PlayerLikeShareButtons(
                                            isLiked = isLiked,
                                            onLikeClick = {
                                                onUserInteract()
                                                PlayerState.toggleLike(track)
                                            },
                                            onShareClick = {
                                                onUserInteract()
                                                AppState.shareLink(ShareUrls.song(track.id), track.title)
                                            },
                                            onAltShareClick = { onCopied ->
                                                onUserInteract()
                                                AppState.shareLink(ShareUrls.song(track.id), track.title, onCopied)
                                            },
                                            onMoreClick = {
                                                onUserInteract()
                                                playerMenu.openAnchored()
                                            },
                                            isMoreActive = playerMenu.expanded,
                                            groupHeight = 36.dp,
                                            iconSize = 18.dp,
                                        )
                                    }

                                    PlayerMenuPanel(
                                        expanded = playerMenu.expanded,
                                        offset = playerMenu.offset,
                                        onDismiss = playerMenu::dismiss,
                                        onShowAddToPlaylistDialog = {
                                            PlayerState.currentTrack?.let { song ->
                                                PlayerState.showAddToPlaylistSong = song
                                            }
                                            playerMenu.dismiss()
                                        },
                                        onShowDetailsDialog = {
                                            playerMenu.dismiss()
                                            onShowDetailsDialog()
                                        },
                                        onShowSleepTimerDialog = null,
                                    )
                                }
                            }
                        }
                    }
                }

                val primaryControlsSection: @Composable (Modifier) -> Unit = { sectionModifier ->
                    Box(
                        modifier = sectionModifier,
                        contentAlignment = if (swapControls) Alignment.CenterStart else Alignment.Center,
                    ) {
                        if (!isListenTogetherGuest) {
                            if (isClassic) {
                                PlayerControlColors(darkBackdrop = true) {
                                    ClassicPlayerTransportControls(
                                        isPlaying = PlayerState.isPlaying,
                                        buttonHeight = 64.dp,
                                        modifier = Modifier.fillMaxWidth(),
                                        onUserInteract = onUserInteract,
                                    )
                                }
                            } else if (Settings.shared.playerType == PlayerType.VINTAGE) {
                                VintagePlayerControls(
                                    text =
                                        VintagePlayerControlsText(
                                            previous = stringResource(Res.string.previous),
                                            play = stringResource(Res.string.play),
                                            pause = stringResource(Res.string.pause),
                                            next = stringResource(Res.string.next),
                                        ),
                                    isPlaying = PlayerState.isPlaying,
                                    isLoading = PlayerState.isPlaybackLoading,
                                    onSkipPrevious =
                                        if (PlayerState.canSkipPrevious) {
                                            {
                                                onUserInteract()
                                                PlayerState.skipPrevious()
                                            }
                                        } else {
                                            null
                                        },
                                    onTogglePlay = {
                                        onUserInteract()
                                        PlayerState.togglePlay()
                                    },
                                    onSkipNext = {
                                        onUserInteract()
                                        PlayerState.skipNext()
                                    },
                                    buttonSize = if (isWideControls) 64.dp else 52.dp,
                                    playButtonSize = if (isWideControls) 72.dp else 60.dp,
                                    iconSize = if (isWideControls) 48.dp else 38.dp,
                                    playIconSize = if (isWideControls) 56.dp else 46.dp,
                                    spacing = if (isWideControls) 20.dp else 12.dp,
                                    modifier = Modifier.widthIn(max = if (isWideControls) 320.dp else 240.dp),
                                )
                            } else {
                                PlayerPrimaryControls(
                                    isPlaying = PlayerState.isPlaying,
                                    isLoading = PlayerState.isPlaybackLoading,
                                    playText = stringResource(Res.string.play),
                                    pauseText = stringResource(Res.string.pause),
                                    onSkipPrevious =
                                        if (PlayerState.canSkipPrevious) {
                                            {
                                                onUserInteract()
                                                PlayerState.skipPrevious()
                                            }
                                        } else {
                                            null
                                        },
                                    onTogglePlay = {
                                        onUserInteract()
                                        PlayerState.togglePlay()
                                    },
                                    onSkipNext = {
                                        onUserInteract()
                                        PlayerState.skipNext()
                                    },
                                    modifier = Modifier.widthIn(max = if (isWideControls) 280.dp else 200.dp),
                                    buttonHeight = 52.dp,
                                    showLabels = isWideControls,
                                    useRoundedRect = Settings.shared.useRoundedRectPlayButton,
                                )
                            }
                        }
                    }
                }

                val primaryControlsModifier =
                    if (isClassic && !isListenTogetherGuest) {
                        Modifier.width(320.dp)
                    } else {
                        Modifier.weight(1f)
                    }
                if (swapControls) {
                    if (!stackClassicControls) primaryControlsSection(primaryControlsModifier)
                    infoSection(Modifier.weight(1.35f))
                } else {
                    infoSection(Modifier.weight(1.35f))
                    if (!stackClassicControls) primaryControlsSection(primaryControlsModifier)
                }

                Row(
                    modifier = Modifier.weight(1.15f),
                    horizontalArrangement = Arrangement.End,
                ) {
                    DesktopPlayerConnectedButtonGroup(
                        onQueueClick = {
                            onUserInteract()
                            onQueueClick()
                        },
                        onLyricsClick = {
                            onUserInteract()
                            onLyricsClick()
                        },
                        isLyricsActive = showLyrics,
                        isQueueActive = showQueue,
                        modifier = Modifier,
                        compact = false,
                        volume = PlayerState.volume,
                        onVolumeChange = {
                            onUserInteract()
                            PlayerState.setVolumeLevel(it)
                        },
                        onMiniplayerClick = {
                            onUserInteract()
                            PlayerState.showMiniplayer = !PlayerState.showMiniplayer
                        },
                        showMiniplayer = PlayerState.showMiniplayer,
                        onFullscreenClick = {
                            onUserInteract()
                            val leavingFullscreen = PlayerState.isFullscreen || UiState.isNativeFullscreen
                            toggleWindowFullscreen()
                            if (leavingFullscreen) PlayerState.closeFullscreenPlayer()
                        },
                        isFullscreen = PlayerState.isFullscreen,
                        onShuffleClick =
                            if (!isListenTogetherGuest) {
                                {
                                    onUserInteract()
                                    PlayerState.toggleShuffle()
                                }
                            } else {
                                null
                            },
                        isShuffled = PlayerState.shuffleEnabled,
                        onRepeatClick =
                            if (!isListenTogetherGuest && !isClassic) {
                                {
                                    onUserInteract()
                                    PlayerState.repeatMode = RepeatMode.entries[(PlayerState.repeatMode.ordinal + 1) % 3]
                                }
                            } else {
                                null
                            },
                        repeatMode = PlayerState.repeatMode,
                        onSleepTimerClick = null,
                        isSleepTimerActive = false,
                        sleepTimerContentDescription = null,
                        onVideoClick = {
                            onUserInteract()
                            PlayerState.toggleFullscreenVideo()
                        },
                        isVideoActive = true,
                        onSubtitleClick = {
                            onUserInteract()
                            PlayerState.isSubtitleActive = !PlayerState.isSubtitleActive
                            if (PlayerState.isSubtitleActive && LyricsState.currentLyricsEntries.isEmpty()) {
                                PlayerState.currentTrack?.let(LyricsState::fetchLyrics)
                            }
                        },
                        isSubtitleActive = PlayerState.isSubtitleActive,
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoFullscreenDisplay(
    onTogglePlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var videoViewport by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(videoViewport) {
        if (videoViewport.width > 0 && videoViewport.height > 0) {
            delay(320)
            PlayerState.setVideoTargetSize(videoViewport.width, videoViewport.height)
        }
    }

    var showContextMenu by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(DpOffset.Zero) }
    val density = LocalDensity.current
    var windowOrigin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }

    Box(
        modifier =
            modifier
                .onGloballyPositioned { coordinates ->
                    windowOrigin = coordinates.localToWindow(androidx.compose.ui.geometry.Offset.Zero)
                }.pointerInput(density, windowOrigin) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            if (event.type == PointerEventType.Press) {
                                val change = event.changes.firstOrNull() ?: continue
                                if (event.buttons.isSecondaryPressed) {
                                    menuOffset =
                                        with(density) {
                                            DpOffset(
                                                (windowOrigin.x + change.position.x).toDp(),
                                                (windowOrigin.y + change.position.y).toDp(),
                                            )
                                        }
                                    showContextMenu = true
                                    continue
                                }

                                val startTime = System.currentTimeMillis()
                                val startPos = change.position
                                val slop = viewConfiguration.touchSlop
                                var isDrag = false

                                while (true) {
                                    val nextEvent = awaitPointerEvent(PointerEventPass.Main)
                                    val nextChange = nextEvent.changes.firstOrNull() ?: break
                                    if (nextEvent.type == PointerEventType.Release || !nextChange.pressed) {
                                        val elapsed = System.currentTimeMillis() - startTime
                                        if (!isDrag && elapsed <= 350L && nextEvent.type == PointerEventType.Release) {
                                            onTogglePlay()
                                        }
                                        break
                                    } else {
                                        val dist = (nextChange.position - startPos).getDistance()
                                        if (dist > slop || (System.currentTimeMillis() - startTime) > 350L) {
                                            isDrag = true
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
    ) {
        VideoRenderer(
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
            onViewportSizeChanged = { width, height -> videoViewport = IntSize(width, height) },
        )

        VideoContextMenu(
            expanded = showContextMenu,
            offset = menuOffset,
            onDismiss = { showContextMenu = false },
        )
    }
}

@Composable
fun VideoContextMenu(
    expanded: Boolean,
    offset: DpOffset,
    onDismiss: () -> Unit,
) {
    CursorDropdownMenu(
        expanded = expanded,
        offset = offset,
        onDismissRequest = onDismiss,
        modifier = Modifier.width(220.dp),
    ) {
        DropdownMenuItem(
            text = { Text(stringResource(Res.string.stats_for_nerds)) },
            leadingIcon = {
                Icon(
                    imageVector = MetrolistIcons.Default.Info,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            trailingIcon = {
                if (UiState.showVideoStatsForNerds) {
                    Icon(
                        imageVector = MetrolistIcons.Default.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            },
            onClick = {
                UiState.showVideoStatsForNerds = !UiState.showVideoStatsForNerds
                onDismiss()
            },
        )

        DropdownMenuItem(
            text = { Text(stringResource(Res.string.lyrics_overlay_on_video)) },
            leadingIcon = {
                Icon(
                    imageVector = MetrolistIcons.Outlined.Lyrics,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            trailingIcon = {
                if (Settings.shared.overlayLyricsOnVideo) {
                    Icon(
                        imageVector = MetrolistIcons.Default.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            },
            onClick = {
                Settings.shared.overlayLyricsOnVideo = !Settings.shared.overlayLyricsOnVideo
                onDismiss()
            },
        )

        DropdownMenuItem(
            text = { Text(stringResource(Res.string.copy_debug_info)) },
            leadingIcon = {
                Icon(
                    imageVector = MetrolistIcons.Outlined.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            onClick = {
                PlayerState.copyVideoDebugInfo()
                onDismiss()
            },
        )

        val track = PlayerState.currentTrack
        if (track != null && !track.isLive) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.copy_url_at_current_time)) },
                leadingIcon = {
                    Icon(
                        imageVector = MetrolistIcons.Outlined.Share,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    val sec = (PlayerState.player.currentPosition.value / 1000L).coerceAtLeast(0L)
                    AppState.copyToClipboard(ShareUrls.song(track.id, startSeconds = sec))
                    onDismiss()
                },
            )
        }
    }
}
