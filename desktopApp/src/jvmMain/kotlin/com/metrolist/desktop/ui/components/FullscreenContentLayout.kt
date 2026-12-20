@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.desktop.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.metrolist.desktop.state.app.AppState
import com.metrolist.desktop.state.app.UiState
import com.metrolist.desktop.state.content.ArtistState
import com.metrolist.desktop.state.content.PlaylistAlbumState
import com.metrolist.desktop.state.playback.ListenTogetherState
import com.metrolist.desktop.state.playback.LyricsState
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.desktop.utils.SkiaCacheCleaner
import com.metrolist.desktop.utils.saveImage
import com.metrolist.shared.api.lyrics.LyricsUtils
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.close_fullscreen_player
import com.metrolist.shared.generated.resources.copy
import com.metrolist.shared.generated.resources.fullscreen
import com.metrolist.shared.generated.resources.local
import com.metrolist.shared.generated.resources.lyrics_auto_scroll_btn
import com.metrolist.shared.generated.resources.lyrics_provided_by
import com.metrolist.shared.generated.resources.lyrics_share_filename
import com.metrolist.shared.generated.resources.lyrics_share_save_image
import com.metrolist.shared.generated.resources.no_lyrics_for_this_track
import com.metrolist.shared.model.LyricsTranslationProgress
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.lyricsCuratorUrl
import com.metrolist.shared.model.lyricsProviderUrl
import com.metrolist.shared.repository.isLocalLyricsProvider
import com.metrolist.shared.settings.PlayerBackgroundStyle
import com.metrolist.shared.settings.PlayerType
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.lyrics.LyricsOffsetEditor
import com.metrolist.shared.ui.components.lyrics.LyricsSelectionState
import com.metrolist.shared.ui.components.lyrics.LyricsShareDialog
import com.metrolist.shared.ui.components.lyrics.LyricsView
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.menu.CursorContextMenuState
import com.metrolist.shared.ui.menu.cursorContextMenu
import com.metrolist.shared.ui.menu.rememberCursorContextMenuState
import com.metrolist.shared.ui.navigation.blockInput
import com.metrolist.shared.ui.navigation.rememberNavigationMotion
import com.metrolist.shared.ui.player.LandscapeCompactTransportControls
import com.metrolist.shared.ui.player.LandscapeLyricsFullscreenShell
import com.metrolist.shared.ui.player.LandscapeTitleArtistHeader
import com.metrolist.shared.ui.player.coverOverlayBloom
import com.metrolist.shared.ui.utils.nativeBlurCompat
import com.metrolist.shared.ui.utils.verticalScrollWithDrag
import com.metrolist.shared.utils.OsUtil
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.stringResource

@Composable
fun FullscreenContentLayout(
    currentTrack: SongItem?,
    availableHeight: Dp,
    isWide: Boolean,
    toggleWindowFullscreen: () -> Unit,
    closeExpandedPlayer: () -> Unit,
    iconTint: Color,
    closeButtonContainerColor: Color,
    queueOpen: Boolean = false,
    modernLandscape: Boolean = false,
    lyricsOnLeft: Boolean = true,
    onLyricsOnLeftChange: (Boolean) -> Unit = {},
    onEnterFullscreenLyrics: () -> Unit = {},
    onExitFullscreenLyrics: () -> Unit = {},
    onArtworkPositioned: (LayoutCoordinates) -> Unit = {},
    dockedQueueWidth: Dp = 0.dp,
    queueTransitionProgress: Float = 0f,
    useQueueOverlayTransition: Boolean = false,
    onControlsVisibleChanged: (Boolean) -> Unit = {},
) {
    if (isWide) {
        WidePlayerLayout(
            currentTrack = currentTrack,
            toggleWindowFullscreen = toggleWindowFullscreen,
            queueOpen = queueOpen,
            modernLandscape = modernLandscape,
            lyricsOnLeft = lyricsOnLeft,
            onLyricsOnLeftChange = onLyricsOnLeftChange,
            onEnterFullscreenLyrics = onEnterFullscreenLyrics,
            onExitFullscreenLyrics = onExitFullscreenLyrics,
            onArtworkPositioned = onArtworkPositioned,
            dockedQueueWidth = dockedQueueWidth,
            queueTransitionProgress = queueTransitionProgress,
            useQueueOverlayTransition = useQueueOverlayTransition,
            onControlsVisibleChanged = onControlsVisibleChanged,
        )
        return
    }
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val scale = fullscreenPlayerScale(maxWidth, availableHeight)
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScrollWithDrag(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(24.dp))

            IconButton(
                onClick = closeExpandedPlayer,
                modifier =
                    Modifier
                        .align(Alignment.End)
                        .padding(end = 24.dp)
                        .size(48.dp),
                colors = IconButtonDefaults.iconButtonColors(containerColor = closeButtonContainerColor),
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    imageVector = MetrolistIcons.Default.Close,
                    contentDescription = stringResource(Res.string.close_fullscreen_player),
                    tint = iconTint,
                    modifier = Modifier.size(24.dp),
                )
            }

            Spacer(Modifier.height(16.dp))

            PlayerCoreContent(
                currentTrack = currentTrack,
                availableHeight = (availableHeight - 144.dp).coerceAtLeast(0.dp),
                scale = scale,
                toggleWindowFullscreen = toggleWindowFullscreen,
            )

            Spacer(Modifier.height(24.dp))

            AnimatedVisibility(
                visible = UiState.showLyricsDrawer,
                enter =
                    expandVertically(
                        animationSpec = spring(dampingRatio = 0.8f, stiffness = 380f),
                    ) + fadeIn(spring(dampingRatio = 0.8f, stiffness = 380f)),
                exit =
                    shrinkVertically(
                        animationSpec = spring(dampingRatio = 0.88f, stiffness = 450f),
                    ) + fadeOut(spring(dampingRatio = 0.88f, stiffness = 450f)),
            ) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp)
                            .heightIn(min = 200.dp, max = 400.dp),
                ) {
                    LyricsSection()
                }
            }

            Spacer(Modifier.height(32.dp))
        }
    }
}

// Same sizes as the Android landscape player (PlayerLayout): full-size controls unless the window is short.
private val COMPACT_PLAYER_HEIGHT = 720.dp
private val TRANSPORT_HEIGHT = 104.dp
private val COMPACT_TRANSPORT_HEIGHT = 64.dp

/**
 * Artwork on the left with controls or lyrics on the right. With lyrics open, the controls move under
 * the artwork so the lyrics get the whole right pane.
 */
@Composable
private fun WidePlayerLayout(
    currentTrack: SongItem?,
    toggleWindowFullscreen: () -> Unit,
    queueOpen: Boolean,
    modernLandscape: Boolean,
    lyricsOnLeft: Boolean,
    onLyricsOnLeftChange: (Boolean) -> Unit,
    onEnterFullscreenLyrics: () -> Unit,
    onExitFullscreenLyrics: () -> Unit,
    onArtworkPositioned: (LayoutCoordinates) -> Unit,
    dockedQueueWidth: Dp,
    queueTransitionProgress: Float,
    useQueueOverlayTransition: Boolean,
    onControlsVisibleChanged: (Boolean) -> Unit,
) {
    val playerMenu = rememberCursorContextMenuState()
    val dialogs = remember { PlayerDialogState() }
    val textColor = playerContentColor()
    val modeScaleSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val modeFastScaleSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()

    AnimatedContent(
        targetState = modernLandscape,
        transitionSpec = {
            if (targetState) {
                (
                    fadeIn(
                        tween(
                            durationMillis = 380,
                            delayMillis = 120,
                            easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f),
                        ),
                    ) +
                        scaleIn(initialScale = 0.985f, animationSpec = modeScaleSpec)
                ).togetherWith(
                    fadeOut(tween(durationMillis = 200, easing = CubicBezierEasing(0.4f, 0f, 1f, 1f))),
                ).using(SizeTransform(clip = false))
            } else {
                (
                    fadeIn(
                        tween(
                            durationMillis = 320,
                            delayMillis = 100,
                            easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f),
                        ),
                    ) +
                        scaleIn(initialScale = 0.985f, animationSpec = modeScaleSpec)
                ).togetherWith(
                    fadeOut(tween(durationMillis = 180, easing = CubicBezierEasing(0.4f, 0f, 1f, 1f))),
                ).using(SizeTransform(clip = false))
            }
        },
        label = "desktopFullscreenLyricsMode",
        modifier = Modifier.fillMaxSize(),
    ) { isFullscreenLyrics ->
        if (isFullscreenLyrics) {
            var showLyricsMenu by remember { mutableStateOf(false) }
            val isListenTogetherGuest = ListenTogetherState.isListenTogetherGuest()
            val isPlaybackLoading = PlayerState.isPlaybackLoading && !UiState.videoFullscreenObscuresPlayer
            val lyricsTopPadding = if (!OsUtil.isWindows && !PlayerState.isFullscreen) 56.dp else 20.dp
            val paneState =
                when {
                    queueOpen && !useQueueOverlayTransition -> 0
                    UiState.showLyricsDrawer -> 1
                    else -> 2
                }
            val clampedQueueProgress = if (useQueueOverlayTransition) queueTransitionProgress.coerceIn(0f, 1f) else 0f
            val showQueueOverlay = useQueueOverlayTransition && (queueOpen || clampedQueueProgress > 0.01f)
            val rightControlsBlurRadiusPx =
                with(LocalDensity.current) { 22.dp.toPx() } * (clampedQueueProgress * 1.4f).coerceIn(0f, 1f)
            val rightControlsAlpha = 1f - ((clampedQueueProgress - 0.15f) / 0.75f).coerceIn(0f, 1f)
            val leftActiveLyricAlpha = (1f - clampedQueueProgress * 1.35f).coerceIn(0f, 1f)
            val paneEnterFade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
            val paneExitFade = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
            val paneScaleSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
            var showBottomButtons by remember { mutableStateOf(true) }
            var interactionNonce by remember { mutableIntStateOf(0) }
            val keepBottomButtonsVisible =
                playerMenu.expanded || showLyricsMenu || dialogs.showCast || dialogs.showDetails || dialogs.showSleep
            LaunchedEffect(showBottomButtons, interactionNonce, keepBottomButtonsVisible) {
                if (showBottomButtons && !keepBottomButtonsVisible) {
                    delay(5_000L)
                    showBottomButtons = false
                }
            }
            // The outgoing pane stays composed during its exit fade and must not hide the back button after leaving.
            val isTargetPane by rememberUpdatedState(modernLandscape)
            LaunchedEffect(showBottomButtons) {
                if (isTargetPane) onControlsVisibleChanged(showBottomButtons)
            }
            val bottomButtonsAlpha by animateFloatAsState(
                targetValue = if (showBottomButtons) 1f else 0f,
                animationSpec = if (showBottomButtons) paneEnterFade else paneExitFade,
                label = "desktopBottomButtonsAlpha",
            )

            // Only the controls pane hosts the player menu panel, so other panes must not open or keep it.
            val playerMenuHosted = paneState == 2
            LaunchedEffect(playerMenuHosted) {
                if (!playerMenuHosted) playerMenu.dismiss()
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .then(if (playerMenuHosted) Modifier.cursorContextMenu(playerMenu) else Modifier)
                    .onPreviewKeyEvent { event ->
                        showBottomButtons = true
                        interactionNonce++
                        if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                            showLyricsMenu = false
                            onExitFullscreenLyrics()
                            true
                        } else {
                            false
                        }
                    }.pointerInput(Unit) {
                        var lastInteractionMs = 0L
                        var lastPosition: Offset? = null
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.type == PointerEventType.Move) {
                                    val pos = event.changes.firstOrNull()?.position
                                    val prev = lastPosition
                                    val moved = pos != null && (prev == null || (pos - prev).getDistanceSquared() > 1f)
                                    if (moved) {
                                        lastPosition = pos
                                        val nowMs = System.currentTimeMillis()
                                        if (!showBottomButtons || nowMs - lastInteractionMs >= 500L) {
                                            lastInteractionMs = nowMs
                                            showBottomButtons = true
                                            interactionNonce++
                                        }
                                    }
                                }
                            }
                        }
                    },
            ) {
                AnimatedContent(
                    targetState = paneState,
                    transitionSpec = {
                        val isLyricsTransition =
                            (initialState == 2 && targetState == 1) || (initialState == 1 && targetState == 2)
                        if (isLyricsTransition) {
                            (
                                fadeIn(tween(durationMillis = 280, delayMillis = 80, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f))) +
                                    scaleIn(initialScale = 0.97f, animationSpec = paneScaleSpec)
                            ).togetherWith(
                                fadeOut(tween(durationMillis = 160, easing = CubicBezierEasing(0.3f, 0f, 1f, 1f))) +
                                    scaleOut(targetScale = 0.96f, animationSpec = paneScaleSpec),
                            ).using(SizeTransform(clip = false))
                        } else {
                            (fadeIn(paneEnterFade) + scaleIn(initialScale = 0.96f, animationSpec = paneScaleSpec))
                                .togetherWith(fadeOut(paneExitFade))
                                .using(SizeTransform(clip = false))
                        }
                    },
                    label = "desktopModernLandscapePane",
                    modifier = Modifier.fillMaxSize(),
                ) { state ->
                    when (state) {
                        0 -> {
                            DesktopQueuePlayerPane(
                                currentTrack = currentTrack,
                                isPlaying = PlayerState.isPlaying,
                                isPlaybackLoading = isPlaybackLoading,
                                isListenTogetherGuest = isListenTogetherGuest,
                                textColor = textColor,
                                lyricsTopPadding = lyricsTopPadding,
                            )
                        }

                        1 -> {
                            LandscapeLyricsFullscreenShell(
                                contentColor = textColor,
                                songKey = currentTrack?.id,
                                title = currentTrack?.title,
                                trackId = currentTrack?.id,
                                artists = currentTrack?.artists,
                                isExplicit = currentTrack?.isExplicit == true,
                                isPlaying = PlayerState.isPlaying,
                                isLoading = isPlaybackLoading,
                                canControlPlayback = !isListenTogetherGuest,
                                showLyricsOffsetEditor = LyricsState.showLyricsOffsetEditor,
                                lyricsOnLeft = lyricsOnLeft,
                                onLyricsOnLeftChange = onLyricsOnLeftChange,
                                onAlbumClick =
                                    currentTrack?.let { song ->
                                        {
                                            PlayerState.exitExpanded()
                                            PlaylistAlbumState.openSongAlbum(song)
                                        }
                                    },
                                onNavigateToArtist = { id ->
                                    PlayerState.exitExpanded()
                                    ArtistState.fetchArtistData(id)
                                },
                                onTogglePlay = PlayerState::togglePlay,
                                onSkipPrevious = PlayerState::skipPrevious,
                                onSkipNext = PlayerState::skipNext,
                                onCollapseLyrics = {
                                    showLyricsMenu = false
                                    onExitFullscreenLyrics()
                                },
                                onShowLyricsMenu = { showLyricsMenu = !showLyricsMenu },
                                keepControlsVisible = keepBottomButtonsVisible,
                                isLiked = currentTrack?.id?.let(PlayerState::isLiked) == true,
                                lyricsMenuOverlay = {
                                    LyricsActionsMenuCard(
                                        expanded = showLyricsMenu,
                                        colorScheme = MaterialTheme.colorScheme,
                                        onDismiss = { showLyricsMenu = false },
                                        onShowLyricsOffset = {
                                            showLyricsMenu = false
                                            LyricsState.showLyricsOffsetEditor = true
                                        },
                                    )
                                },
                                lyricsPane = { paneModifier ->
                                    Box(modifier = paneModifier.padding(top = (lyricsTopPadding - 12.dp).coerceAtLeast(0.dp))) {
                                        LyricsSection(textSizeMultiplier = 1.3f)
                                    }
                                },
                                progressBar = { barModifier ->
                                    Box(barModifier) {
                                        PlayerProgressSection(timerBloom = true)
                                    }
                                },
                                externalInteractionNonce = interactionNonce,
                                autoHideDelayMs = 5_000L,
                                onSecondaryButtonsVisibleChanged = { visible ->
                                    showBottomButtons = visible
                                    if (isTargetPane) onControlsVisibleChanged(visible)
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        else -> {
                            BoxWithConstraints(Modifier.fillMaxSize()) {
                                val horizontalPadding = (maxWidth * 0.06f).coerceIn(24.dp, 96.dp)
                                val paneGap = (maxWidth * 0.04f).coerceIn(24.dp, 64.dp)
                                Row(
                                    modifier =
                                        Modifier
                                            .fillMaxSize()
                                            .blockInput(showQueueOverlay && clampedQueueProgress > 0.1f)
                                            .padding(horizontal = horizontalPadding, vertical = 48.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier =
                                            Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                                .graphicsLayer { alpha = leftActiveLyricAlpha },
                                        contentAlignment = Alignment.BottomCenter,
                                    ) {
                                        ActiveLyricsLine(
                                            overArtwork = true,
                                            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                                        )
                                    }
                                    Spacer(Modifier.width(paneGap))
                                    Box(
                                        modifier =
                                            Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                                .nativeBlurCompat(
                                                    radiusPx = rightControlsBlurRadiusPx,
                                                    enabled = rightControlsBlurRadiusPx > 0.5f && rightControlsAlpha > 0.01f,
                                                ).graphicsLayer { alpha = rightControlsAlpha },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Box(Modifier.widthIn(max = 620.dp).verticalScrollWithDrag(rememberScrollState())) {
                                            WidePlayerControls(
                                                currentTrack = currentTrack,
                                                textColor = textColor,
                                                playerMenu = playerMenu,
                                                dialogs = dialogs,
                                                toggleWindowFullscreen = toggleWindowFullscreen,
                                                large = true,
                                                bottomButtonsVisible = showBottomButtons,
                                                bottomButtonsAlpha = bottomButtonsAlpha,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (showQueueOverlay && paneState == 2) {
                    val queueOverlayAlpha = ((clampedQueueProgress - 0.15f) / 0.85f).coerceIn(0f, 1f)
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .padding(end = dockedQueueWidth)
                                .blockInput(clampedQueueProgress <= 0.1f)
                                .graphicsLayer { alpha = queueOverlayAlpha },
                    ) {
                        DesktopQueuePlayerPane(
                            currentTrack = currentTrack,
                            isPlaying = PlayerState.isPlaying,
                            isPlaybackLoading = isPlaybackLoading,
                            isListenTogetherGuest = isListenTogetherGuest,
                            textColor = textColor,
                            lyricsTopPadding = lyricsTopPadding,
                        )
                    }
                }
            }
        } else {
            LaunchedEffect(Unit) {
                onControlsVisibleChanged(true)
            }
            val lyricsOpen = UiState.showLyricsDrawer
            val progress by animateFloatAsState(
                targetValue = if (lyricsOpen) 1f else 0f,
                animationSpec =
                    if (rememberNavigationMotion().enabled) {
                        tween(420, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f))
                    } else {
                        snap()
                    },
                label = "wideLyricsProgress",
            )
            val lyricsSideProgress by animateFloatAsState(
                targetValue = if (lyricsOnLeft) 1f else 0f,
                animationSpec =
                    if (rememberNavigationMotion().enabled) {
                        tween(360, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f))
                    } else {
                        snap()
                    },
                label = "wideLyricsSideProgress",
            )
            val swipeThresholdPx = with(LocalDensity.current) { 72.dp.toPx() }
            // Panes are placed relative to the layout direction, so RTL mirrors which physical drag swaps them.
            val dragDirection = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
            val ratio = playerArtworkRatio(currentTrack)

            BoxWithConstraints(Modifier.fillMaxSize().cursorContextMenu(playerMenu)) {
                val horizontalPadding = (maxWidth * 0.08f).coerceIn(32.dp, 160.dp)
                val paneGap = (maxWidth * 0.05f).coerceIn(32.dp, 96.dp)

                Layout(
                    modifier = Modifier.fillMaxSize().padding(horizontal = horizontalPadding, vertical = 72.dp),
                    content = {
                        FullscreenArtwork(
                            currentTrack = currentTrack,
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .onGloballyPositioned(onArtworkPositioned)
                                    .then(
                                        if (lyricsOpen) {
                                            Modifier.pointerInput(lyricsOnLeft, swipeThresholdPx, dragDirection) {
                                                var dragAccumulatedPx = 0f
                                                detectHorizontalDragGestures(
                                                    onDragStart = { dragAccumulatedPx = 0f },
                                                    onHorizontalDrag = { _, dragAmount -> dragAccumulatedPx += dragAmount * dragDirection },
                                                    onDragEnd = {
                                                        if (lyricsOnLeft && dragAccumulatedPx < -swipeThresholdPx) {
                                                            onLyricsOnLeftChange(false)
                                                        } else if (!lyricsOnLeft && dragAccumulatedPx > swipeThresholdPx) {
                                                            onLyricsOnLeftChange(true)
                                                        }
                                                        dragAccumulatedPx = 0f
                                                    },
                                                    onDragCancel = { dragAccumulatedPx = 0f },
                                                )
                                            }
                                        } else {
                                            Modifier
                                        },
                                    ),
                        ) {
                            if (progress < 1f) {
                                ActiveLyricsLine(
                                    overArtwork = true,
                                    modifier =
                                        Modifier
                                            .align(Alignment.BottomCenter)
                                            .fillMaxWidth()
                                            .graphicsLayer {
                                                alpha = (1f - progress * 2.5f).coerceIn(0f, 1f)
                                            },
                                )
                            }
                        }
                        Box(Modifier.widthIn(max = 640.dp).verticalScrollWithDrag(rememberScrollState())) {
                            WidePlayerControls(currentTrack, textColor, playerMenu, dialogs, toggleWindowFullscreen)
                        }
                        if (lyricsOpen || progress > 0.001f) {
                            var isLyricsHovered by remember { mutableStateOf(false) }
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .blockInput(!lyricsOpen || progress < 1f)
                                    .pointerInput(lyricsOnLeft, swipeThresholdPx, dragDirection) {
                                        var dragAccumulatedPx = 0f
                                        detectHorizontalDragGestures(
                                            onDragStart = { dragAccumulatedPx = 0f },
                                            onHorizontalDrag = { _, dragAmount -> dragAccumulatedPx += dragAmount * dragDirection },
                                            onDragEnd = {
                                                if (lyricsOnLeft && dragAccumulatedPx > swipeThresholdPx) {
                                                    onLyricsOnLeftChange(false)
                                                } else if (!lyricsOnLeft && dragAccumulatedPx < -swipeThresholdPx) {
                                                    onLyricsOnLeftChange(true)
                                                }
                                                dragAccumulatedPx = 0f
                                            },
                                            onDragCancel = { dragAccumulatedPx = 0f },
                                        )
                                    }.pointerInput(Unit) {
                                        awaitPointerEventScope {
                                            while (true) {
                                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                                when (event.type) {
                                                    PointerEventType.Enter -> isLyricsHovered = true
                                                    PointerEventType.Exit -> isLyricsHovered = false
                                                }
                                            }
                                        }
                                    },
                            ) {
                                LyricsSection(textSizeMultiplier = 1.3f)
                                if (lyricsOpen) {
                                    // Stays composed so keyboard focus can reach it; hover or focus reveals it.
                                    var fullscreenButtonFocused by remember { mutableStateOf(false) }
                                    val revealed = isLyricsHovered || fullscreenButtonFocused
                                    val fullscreenButtonAlpha by animateFloatAsState(
                                        targetValue = if (revealed) 1f else 0f,
                                        animationSpec =
                                            if (revealed) {
                                                MaterialTheme.motionScheme.defaultEffectsSpec()
                                            } else {
                                                MaterialTheme.motionScheme.fastEffectsSpec()
                                            },
                                        label = "fullscreenLyricsButtonAlpha",
                                    )
                                    IconButton(
                                        onClick = onEnterFullscreenLyrics,
                                        modifier =
                                            Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(8.dp)
                                                .graphicsLayer { alpha = fullscreenButtonAlpha }
                                                .onFocusChanged { fullscreenButtonFocused = it.isFocused }
                                                .size(44.dp),
                                        colors =
                                            IconButtonDefaults.iconButtonColors(
                                                containerColor = textColor.copy(alpha = 0.14f),
                                                contentColor = textColor,
                                            ),
                                        shapes = IconButtonDefaults.shapes(),
                                    ) {
                                        Icon(
                                            imageVector = MetrolistIcons.Default.Fullscreen,
                                            contentDescription = stringResource(Res.string.fullscreen),
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                }
                            }
                        }
                    },
                ) { measurables, constraints ->
                    val h = constraints.maxHeight
                    val gapPx = paneGap.roundToPx()
                    val paneW = ((constraints.maxWidth - gapPx) / 2).coerceAtLeast(0)
                    val maxArtW = (720.dp * ratio).roundToPx()
                    val controlsGap = 24.dp.roundToPx()
                    val liftT = (progress / 0.55f).coerceIn(0f, 1f)
                    val horizontalT = ((progress - 0.55f) / 0.45f).coerceIn(0f, 1f)

                    val controls = measurables[1].measure(Constraints(maxWidth = minOf(paneW, 640.dp.roundToPx()), maxHeight = h))
                    val closedW = minOf(paneW, (h * ratio).toInt(), maxArtW).coerceAtLeast(0)
                    val openW =
                        minOf(paneW, ((h - controls.height - controlsGap).coerceAtLeast(0) * ratio).toInt(), maxArtW).coerceAtLeast(0)
                    val artW = lerp(closedW.toFloat(), openW.toFloat(), liftT).toInt().coerceAtLeast(0)
                    val artH = (artW / ratio).toInt().coerceAtLeast(0)
                    val openH = (openW / ratio).toInt().coerceAtLeast(0)
                    val artwork = measurables[0].measure(Constraints.fixed(artW, artH))
                    val lyrics = measurables.getOrNull(2)?.measure(Constraints.fixed(paneW, h))

                    layout(constraints.maxWidth, h) {
                        val dirSign = if (layoutDirection == LayoutDirection.Rtl) 1f else -1f
                        val leftCenter = paneW / 2f
                        val rightCenter = paneW + gapPx + paneW / 2f
                        val openTop = ((h - (openH + controlsGap + controls.height)) / 2f).coerceAtLeast(0f)
                        val closedControlsY = ((h - controls.height) / 2f).coerceAtLeast(0f)
                        val openMediaCenter = lerp(leftCenter, rightCenter, lyricsSideProgress)
                        val lyricsCenter = lerp(rightCenter, leftCenter, lyricsSideProgress)
                        val lyricsSlideDir = if (lyricsSideProgress >= 0.5f) dirSign else -dirSign

                        lyrics?.placeRelativeWithLayer((lyricsCenter - paneW / 2f).toInt(), 0) {
                            alpha = progress
                            translationX = lyricsSlideDir * paneW * 0.14f * (1f - progress)
                        }
                        artwork.placeRelative(
                            x = (lerp(leftCenter, openMediaCenter, horizontalT) - artW / 2f).toInt(),
                            y = lerp((h - artH) / 2f, openTop, liftT).toInt(),
                        )
                        controls.placeRelative(
                            x = (lerp(rightCenter, openMediaCenter, horizontalT) - controls.width / 2f).toInt(),
                            y = lerp(closedControlsY, openTop + openH + controlsGap, liftT).toInt(),
                        )
                    }
                }
            }
        }
    }
    PlayerDialogs(dialogs)
}

@Composable
private fun DesktopQueuePlayerPane(
    currentTrack: SongItem?,
    isPlaying: Boolean,
    isPlaybackLoading: Boolean,
    isListenTogetherGuest: Boolean,
    textColor: Color,
    lyricsTopPadding: Dp,
) {
    val queueFadeSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val queueExitFadeSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val queueScaleSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    AnimatedContent(
        targetState = UiState.showLyricsDrawer,
        transitionSpec = {
            (fadeIn(queueFadeSpec) + scaleIn(initialScale = 0.96f, animationSpec = queueScaleSpec))
                .togetherWith(fadeOut(queueExitFadeSpec))
                .using(SizeTransform(clip = false))
        },
        label = "desktopQueueLeftPane",
        modifier = Modifier.fillMaxSize(),
    ) { lyricsVisible ->
        if (lyricsVisible) {
            Column(
                modifier = Modifier.fillMaxSize().padding(start = 24.dp, end = 16.dp, top = lyricsTopPadding, bottom = 16.dp),
            ) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    LyricsSection(textSizeMultiplier = 1.2f)
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    LandscapeTitleArtistHeader(
                        title = currentTrack?.title,
                        trackId = currentTrack?.id,
                        artists = currentTrack?.artists,
                        isExplicit = currentTrack?.isExplicit == true,
                        textColor = textColor,
                        onAlbumClick =
                            currentTrack?.let { song ->
                                {
                                    PlayerState.exitExpanded()
                                    PlaylistAlbumState.openSongAlbum(song)
                                }
                            },
                        onNavigateToArtist = { id ->
                            PlayerState.exitExpanded()
                            ArtistState.fetchArtistData(id)
                        },
                        compact = false,
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                    )
                    LandscapeCompactTransportControls(
                        isPlaying = isPlaying,
                        isLoading = isPlaybackLoading,
                        canControlPlayback = !isListenTogetherGuest,
                        textColor = textColor,
                        onTogglePlay = PlayerState::togglePlay,
                        onSkipPrevious = PlayerState::skipPrevious,
                        onSkipNext = PlayerState::skipNext,
                        pillWidth = 64.dp,
                        pillHeight = 46.dp,
                        skipWidth = 40.dp,
                        skipHeight = 46.dp,
                        iconSize = 24.dp,
                        spacing = 4.dp,
                    )
                }
            }
        } else {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val isLargeQueuePane = maxWidth >= 520.dp && maxHeight >= 520.dp
                Column(
                    modifier =
                        Modifier
                            .align(Alignment.BottomStart)
                            .widthIn(max = if (isLargeQueuePane) 520.dp else 380.dp)
                            .padding(start = 28.dp, end = 24.dp, bottom = 28.dp)
                            .coverOverlayBloom(),
                ) {
                    LandscapeTitleArtistHeader(
                        title = currentTrack?.title,
                        trackId = currentTrack?.id,
                        artists = currentTrack?.artists,
                        isExplicit = currentTrack?.isExplicit == true,
                        textColor = Color.White,
                        onAlbumClick =
                            currentTrack?.let { song ->
                                {
                                    PlayerState.exitExpanded()
                                    PlaylistAlbumState.openSongAlbum(song)
                                }
                            },
                        onNavigateToArtist = { id ->
                            PlayerState.exitExpanded()
                            ArtistState.fetchArtistData(id)
                        },
                        compact = false,
                        large = isLargeQueuePane,
                    )
                    Spacer(Modifier.height(if (isLargeQueuePane) 14.dp else 10.dp))
                    LandscapeCompactTransportControls(
                        isPlaying = isPlaying,
                        isLoading = isPlaybackLoading,
                        canControlPlayback = !isListenTogetherGuest,
                        textColor = Color.White,
                        onTogglePlay = PlayerState::togglePlay,
                        onSkipPrevious = PlayerState::skipPrevious,
                        onSkipNext = PlayerState::skipNext,
                        pillWidth = if (isLargeQueuePane) 84.dp else 64.dp,
                        pillHeight = if (isLargeQueuePane) 56.dp else 46.dp,
                        skipWidth = if (isLargeQueuePane) 50.dp else 40.dp,
                        skipHeight = if (isLargeQueuePane) 56.dp else 46.dp,
                        iconSize = if (isLargeQueuePane) 28.dp else 24.dp,
                        spacing = if (isLargeQueuePane) 8.dp else 4.dp,
                    )
                }
            }
        }
    }
}

/** Title, seek bar, transport and one inline row of the remaining actions. */
@Composable
private fun WidePlayerControls(
    currentTrack: SongItem?,
    textColor: Color,
    playerMenu: CursorContextMenuState,
    dialogs: PlayerDialogState,
    toggleWindowFullscreen: () -> Unit,
    large: Boolean = false,
    bottomButtonsVisible: Boolean = true,
    bottomButtonsAlpha: Float = 1f,
) {
    val isClassic = Settings.shared.playerType == PlayerType.CLASSIC
    val isListenTogetherGuest = ListenTogetherState.isListenTogetherGuest()
    Column(Modifier.fillMaxWidth()) {
        PlayerTrackHeader(
            currentTrack = currentTrack,
            textColor = textColor,
            titleStyle =
                if (large) {
                    MaterialTheme.typography.headlineMedium.copy(
                        fontSize = 32.sp,
                        lineHeight = 38.sp,
                        fontWeight = FontWeight.Bold,
                    )
                } else {
                    MaterialTheme.typography.headlineMedium
                },
            artistStyle =
                if (large) {
                    MaterialTheme.typography.titleMedium.copy(
                        fontSize = 18.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Medium,
                    )
                } else {
                    MaterialTheme.typography.titleMedium
                },
            actionHeight = if (large) 46.dp else 40.dp,
            actionWidth = if (large) 56.dp else 48.dp,
            actionIconSize = if (large) 22.dp else 20.dp,
            actions =
                if (isClassic && !isListenTogetherGuest) {
                    { ClassicPlayerHeaderActions(playerMenu, dialogs) }
                } else {
                    null
                },
        )
        Spacer(Modifier.height(16.dp))
        PlayerProgressSection()
        if (!isListenTogetherGuest) {
            Spacer(Modifier.height(if (large) 20.dp else 16.dp))
            PlayerTransportControls(
                buttonHeight = if (large) 72.dp else 64.dp,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(if (large) 22.dp else 20.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .blockInput(!bottomButtonsVisible)
                    .graphicsLayer { alpha = bottomButtonsAlpha },
        ) {
            PlayerSecondaryButtons(
                dialogs = dialogs,
                toggleWindowFullscreen = toggleWindowFullscreen,
                modifier = Modifier.weight(1f),
                sectioned = false,
                touchTarget = if (large) 46.dp else 40.dp,
            )
            if (!isClassic || isListenTogetherGuest) {
                PlayerMoreMenu(
                    playerMenu = playerMenu,
                    dialogs = dialogs,
                    buttonHeight = if (large) 46.dp else 40.dp,
                    buttonWidth = if (large) 54.dp else 48.dp,
                    iconSize = if (large) 22.dp else 20.dp,
                )
            }
        }
        if (isClassic) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .blockInput(!bottomButtonsVisible)
                        .graphicsLayer { alpha = bottomButtonsAlpha },
            ) {
                ClassicPlayerBottomBar(dialogs)
            }
        }
    }
}

@Composable
private fun LyricsSection(textSizeMultiplier: Float = 1.2f) {
    val colorScheme = MaterialTheme.colorScheme
    val isSolid = Settings.shared.playerBackgroundStyle == PlayerBackgroundStyle.SOLID && !usesFullscreenPlayerArtwork()
    val lightLiquid =
        Settings.shared.playerBackgroundStyle == PlayerBackgroundStyle.LIQUID && colorScheme.surface.luminance() >= 0.5f
    val lyricsTextColor by animateColorAsState(
        targetValue =
            if (isSolid) {
                colorScheme.onSurface
            } else if (lightLiquid) {
                Color.Black
            } else {
                Color.White
            },
        label = "LyricsSectionTextColor",
    )
    Column(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.weight(1f)) {
            DesktopLyricsContent(
                textColor = lyricsTextColor,
                textSizeMultiplier = textSizeMultiplier,
                isVisible = UiState.showLyricsDrawer && !UiState.videoFullscreenObscuresPlayer,
            )
        }
        AnimatedVisibility(
            visible = LyricsState.showLyricsOffsetEditor,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            LyricsOffsetEditor(
                offsetMs = LyricsState.currentLyricsOffsetMs,
                onOffsetChange = { offset ->
                    LyricsState.updateLyricsOffset(offset)
                },
                onDone = { LyricsState.showLyricsOffsetEditor = false },
                contentColor = lyricsTextColor,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

@Suppress("ktlint:standard:function-naming")
@Composable
internal fun DesktopLyricsContent(
    textColor: Color,
    textSizeMultiplier: Float = 1.0f,
    isVisible: Boolean = true,
) {
    val currentSongId = PlayerState.currentTrack?.id
    val isMatchingTrack = currentSongId != null && currentSongId == LyricsState.currentLyricsSongId
    val lyricsRaw = if (isMatchingTrack) LyricsState.currentLyrics ?: "" else ""
    val castFlags =
        remember {
            PlayerState.castManager.state
                .map { it.isConnected to it.isBuffering }
                .distinctUntilChanged()
        }
    val castState = PlayerState.castManager.state.value
    val castStatus by castFlags.collectAsState(castState.isConnected to castState.isBuffering)
    val lyricsDoc = remember(lyricsRaw) { LyricsUtils.parseMlxDocument(lyricsRaw) }
    val enrichedLyrics = if (isMatchingTrack) LyricsState.currentLyricsEntries else emptyList()
    val lyrics =
        remember(lyricsDoc, enrichedLyrics, isMatchingTrack) {
            if (!isMatchingTrack) {
                emptyList()
            } else {
                enrichedLyrics.ifEmpty {
                    lyricsDoc?.lines ?: LyricsUtils.parseLyrics(lyricsRaw)
                }
            }
        }
    val selection = remember(currentSongId, lyrics) { LyricsSelectionState() }
    var selectedText by remember(currentSongId) { mutableStateOf<String?>(null) }
    val cancelSelection = remember(selection) { { selection.clear() } }
    DisposableEffect(selection.isActive) {
        if (selection.isActive) {
            LyricsState.cancelSelection?.takeIf { it !== cancelSelection }?.invoke()
            LyricsState.cancelSelection = cancelSelection
        }
        onDispose { if (LyricsState.cancelSelection === cancelSelection) LyricsState.cancelSelection = null }
    }
    val saveTitle = stringResource(Res.string.lyrics_share_save_image)
    val filename = stringResource(Res.string.lyrics_share_filename)
    val track = PlayerState.currentTrack
    selectedText?.let { text ->
        if (track != null) {
            LyricsShareDialog(
                text = text,
                songId = track.id,
                title = track.title,
                artist = track.artists.joinToString { it.name },
                artworkUrl = PlayerState.currentArtworkUrl,
                isLocal = track.isLocal,
                exportLabel = saveTitle,
                onExport = { saveImage(it, saveTitle, filename) },
                onShareText = AppState::copyToClipboard,
                onDismiss = { selectedText = null },
            )
        }
    }
    val lyricsProvidedByFmt = stringResource(Res.string.lyrics_provided_by)

    Box(modifier = Modifier.fillMaxSize()) {
        LyricsView(
            noLyricsText = stringResource(Res.string.no_lyrics_for_this_track),
            translationProgress = if (isMatchingTrack) LyricsState.translationProgress else LyricsTranslationProgress(),
            autoScrollText = stringResource(Res.string.lyrics_auto_scroll_btn),
            lyricsProvidedBy = { provider -> String.format(lyricsProvidedByFmt, provider) },
            providerUrl =
                if (isMatchingTrack) {
                    lyricsProviderUrl(LyricsState.currentLyricsProvider, lyricsDoc?.meta?.sourceId, lyricsDoc?.meta?.lyricSource)
                } else {
                    null
                },
            lyricsMeta = if (isMatchingTrack) lyricsDoc?.meta else null,
            lyricsCuratorUrl =
                if (isMatchingTrack) {
                    lyricsCuratorUrl(LyricsState.currentLyricsProvider, lyricsDoc?.meta?.lyricsCuratorId, lyricsDoc?.meta?.lyricSource)
                } else {
                    null
                },
            lyrics = lyrics,
            songwriters =
                if (isMatchingTrack) {
                    lyricsDoc?.song?.songwriters?.takeIf { it.isNotEmpty() } ?: LyricsState.currentLyricsSongwriters
                } else {
                    emptyList()
                },
            agents = if (isMatchingTrack) lyricsDoc?.agents ?: LyricsState.currentLyricsAgents else emptyMap(),
            provider =
                if (isMatchingTrack) {
                    if (isLocalLyricsProvider(LyricsState.currentLyricsProvider)) {
                        stringResource(Res.string.local)
                    } else {
                        LyricsState.currentLyricsProvider
                    }
                } else {
                    null
                },
            currentPositionFlow = PlayerState.playbackPosition,
            positionReader = PlayerState::currentMediaPositionMs,
            playbackSpeed =
                PlayerState.player.playbackSpeed
                    .collectAsState()
                    .value,
            timingOffsetMs = if (isMatchingTrack) LyricsState.currentLyricsOffsetMs else 0,
            isPlaying = PlayerState.isPlaying,
            isVisible = isVisible,
            lyricsRetimed = isMatchingTrack && LyricsState.mvLyricsRetimed,
            onSeek = { pos, source -> if (Settings.shared.lyricsClickToSeek) PlayerState.seekToPosition(pos, source) },
            isLoading = LyricsState.isLyricsLoading || (currentSongId != null && currentSongId != LyricsState.currentLyricsSongId),
            onLyricsClosed = { SkiaCacheCleaner.schedulePurge() },
            textSizeMultiplier = textSizeMultiplier,
            songId = PlayerState.currentTrack?.id,
            isCasting = castStatus.first,
            isBuffering = castStatus.second,
            selectionState = selection,
            onShareSelection = { selectedText = it },
            textColor = textColor,
        )
    }
}
