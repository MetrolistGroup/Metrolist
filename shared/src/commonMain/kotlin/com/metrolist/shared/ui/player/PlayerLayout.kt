/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.mandatorySystemGestures
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilledTonalToggleButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.metrolist.shared.api.lyrics.LyricsUtils
import com.metrolist.shared.cast.CastState
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.action_like
import com.metrolist.shared.generated.resources.album_art
import com.metrolist.shared.generated.resources.cast
import com.metrolist.shared.generated.resources.close
import com.metrolist.shared.generated.resources.collapse
import com.metrolist.shared.generated.resources.expand
import com.metrolist.shared.generated.resources.local
import com.metrolist.shared.generated.resources.lyrics
import com.metrolist.shared.generated.resources.lyrics_auto_scroll_btn
import com.metrolist.shared.generated.resources.lyrics_not_found
import com.metrolist.shared.generated.resources.lyrics_provided_by
import com.metrolist.shared.generated.resources.more_lyrics_options
import com.metrolist.shared.generated.resources.more_options
import com.metrolist.shared.generated.resources.next
import com.metrolist.shared.generated.resources.pause
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.previous
import com.metrolist.shared.generated.resources.queue
import com.metrolist.shared.generated.resources.repeat
import com.metrolist.shared.generated.resources.share
import com.metrolist.shared.generated.resources.sleep_timer
import com.metrolist.shared.generated.resources.small_album_art
import com.metrolist.shared.generated.resources.song
import com.metrolist.shared.generated.resources.unknown
import com.metrolist.shared.generated.resources.unlike
import com.metrolist.shared.generated.resources.video
import com.metrolist.shared.model.AgentInfo
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.LyricsEntry
import com.metrolist.shared.model.RepeatMode
import com.metrolist.shared.model.lyricsCuratorUrl
import com.metrolist.shared.model.lyricsProviderUrl
import com.metrolist.shared.playback.LocalPlayerSession
import com.metrolist.shared.playback.PlaybackSeekSource
import com.metrolist.shared.playback.SleepTimerState
import com.metrolist.shared.repository.isLocalLyricsProvider
import com.metrolist.shared.settings.PlayerBackgroundStyle
import com.metrolist.shared.settings.PlayerType
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.components.CrossfadeArtwork
import com.metrolist.shared.ui.components.ExplicitBadge
import com.metrolist.shared.ui.components.PlayerConnectedButtonGroup
import com.metrolist.shared.ui.components.PlayerLikeShareButtons
import com.metrolist.shared.ui.components.PlayerPrimaryControls
import com.metrolist.shared.ui.components.VintageAudioVideoModeSwitcher
import com.metrolist.shared.ui.components.VintageClassicActionButtons
import com.metrolist.shared.ui.components.VintageClassicBottomBar
import com.metrolist.shared.ui.components.VintageClassicControls
import com.metrolist.shared.ui.components.VintageClassicControlsText
import com.metrolist.shared.ui.components.VintagePlayerControls
import com.metrolist.shared.ui.components.VintagePlayerControlsText
import com.metrolist.shared.ui.components.classicPlayerControlContainerColor
import com.metrolist.shared.ui.components.classicPlayerControlContentColor
import com.metrolist.shared.ui.components.episodeLongPress
import com.metrolist.shared.ui.components.formatSleepTimerRemaining
import com.metrolist.shared.ui.components.hasPreviousTrack
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.components.isLightPlayerAppTheme
import com.metrolist.shared.ui.components.lyrics.ActiveLyricsLineContent
import com.metrolist.shared.ui.components.lyrics.LocalCompactPlayerLyrics
import com.metrolist.shared.ui.components.lyrics.LyricsOffsetEditor
import com.metrolist.shared.ui.components.lyrics.LyricsView
import com.metrolist.shared.ui.components.lyrics.contextLyricsText
import com.metrolist.shared.ui.components.lyrics.rememberCaptionLyricsPositionState
import com.metrolist.shared.ui.components.lyrics.resolveLyricsTextColor
import com.metrolist.shared.ui.components.nextArtworkUrl
import com.metrolist.shared.ui.components.playbackMarquee
import com.metrolist.shared.ui.components.playerAccentContainerColor
import com.metrolist.shared.ui.components.playerAccentContentColor
import com.metrolist.shared.ui.components.playerControlBlend
import com.metrolist.shared.ui.components.playerControlContentColor
import com.metrolist.shared.ui.components.playerInactiveControlContainerColor
import com.metrolist.shared.ui.components.playerOnAccentContentColor
import com.metrolist.shared.ui.components.previousArtworkUrl
import com.metrolist.shared.ui.components.rememberTrackMarquee
import com.metrolist.shared.ui.components.usesAdaptiveMonochromePlayerControls
import com.metrolist.shared.ui.haptics.HapticEvent
import com.metrolist.shared.ui.haptics.rememberMetrolistHaptics
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.navigation.blockInput
import com.metrolist.shared.ui.navigation.navigationPopupSource
import com.metrolist.shared.ui.theme.ComponentShapes
import com.metrolist.shared.ui.tv.tvFocusHighlight
import com.metrolist.shared.ui.utils.nativeBlurCompat
import com.metrolist.shared.ui.utils.verticalScrollWithDrag
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.viewmodels.PlayerViewModel
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import kotlin.math.hypot
import kotlin.math.max

// Header, metadata, actions, playback controls, fixed bottom row and outer padding.
private val TabletPlayerChromeHeight = 574.dp
private val TabletPlayerCompactChromeHeight = 460.dp

@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal fun TabletPlayerContent(
    viewModel: PlayerViewModel,
    artworkOverlay: @Composable (Modifier) -> Unit,
    onToggleFullscreen: (() -> Unit)?,
    showLyricsOffsetEditor: Boolean,
    onLyricsOffsetChange: (Int) -> Unit,
    onDoneLyricsOffset: () -> Unit,
    currentSong: PlayerViewModel.SongUiModel?,
    replacementArtworkReady: Boolean,
    crossfadeNextArtworkUrl: String?,
    artworkCrossfadeProgress: () -> Float,
    isPlaying: Boolean,
    duration: Long,
    isLiked: Boolean,
    uiState: PlayerViewModel.PlayerUiState,
    textBackgroundColor: Color,
    sideButtonContainerColor: Color,
    sideButtonContentColor: Color,
    onNavigateToArtist: (String) -> Unit,
    onNavigateToAlbum: (String) -> Unit,
    sleepTimerState: SleepTimerState,
    onShowSleepTimer: () -> Unit,
    onShowLyricsMenu: () -> Unit,
    onOpenQueue: () -> Unit,
    onShowPlayerMenu: () -> Unit,
    onIsLyricsVisibleChange: (Boolean) -> Unit,
    onShareSong: () -> Unit,
    onAltShareSong: ((onCopied: () -> Unit) -> Unit)? = null,
    onToggleLike: () -> Unit,
    isListenTogetherGuest: Boolean,
    artworkSwipeEnabled: Boolean,
    artworkSwipeSensitivity: Float,
    onArtworkSeek: (Long) -> Unit,
    seekFeedback: SeekFeedback?,
    seekFeedbackVisible: Boolean,
    playerType: PlayerType = Settings.shared.playerType,
    playPauseFocusRequester: FocusRequester? = null,
    showVideoSurface: Boolean = false,
    prepareVideoSurface: Boolean = false,
    onOpenCast: () -> Unit,
    onClose: () -> Unit,
    castState: CastState,
    showVideoButton: Boolean,
    isVideoModeActive: Boolean,
    isVideoModeResolving: Boolean,
    usesFullscreenThumbnail: Boolean = false,
    usesCanvasThumbnail: Boolean = false,
    lyricsOnLeft: Boolean = false,
    onLyricsOnLeftChange: (Boolean) -> Unit = {},
) {
    val repeatMode = uiState.repeatMode
    val isShuffleOn = uiState.isShuffleOn
    val isTv = LocalIsTv.current
    val hapticManager = rememberMetrolistHaptics()
    val platform = LocalPlayerPlatform.current
    val playerConnection = LocalPlayerSession.current
    val isPlaybackLoading by viewModel.isPlaybackLoading.collectWhilePlayerActive()
    val artworkSeekStepMs = Settings.shared.seekDurationSeconds * 1000L

    BoxWithConstraints(
        modifier =
            Modifier
                .fillMaxSize()
                .landscapePlayerInsets(),
    ) {
        val compactHeight = maxHeight < 720.dp
        val compactWidth = maxWidth < 600.dp
        val primaryControlSize = if (compactHeight) 64.dp else 104.dp
        val horizontalPadding =
            if (compactWidth) {
                8.dp
            } else if (compactHeight) {
                16.dp
            } else {
                LandscapePlayerHorizontalPadding
            }
        val verticalPadding = if (compactHeight) 8.dp else LandscapePlayerVerticalPadding
        val sectionGap = if (compactHeight) 12.dp else 28.dp
        val artworkSize =
            minOf(
                LandscapePlayerArtworkSize,
                (maxHeight - if (compactHeight) TabletPlayerCompactChromeHeight else TabletPlayerChromeHeight)
                    .coerceAtLeast(160.dp),
                (maxWidth - horizontalPadding * 2).coerceAtLeast(0.dp),
            )
        val topButtonSize = 48.dp
        val lyricsFraction by animateFloatAsState(
            targetValue = if (uiState.isLyricsVisible && !compactWidth) 1f else 0f,
            animationSpec =
                tween(
                    durationMillis = 300,
                    easing = FastOutSlowInEasing,
                ),
            label = "tabletLyricsDrawer",
        )
        val lyricsSideSign by animateFloatAsState(
            targetValue = if (lyricsOnLeft) -1f else 1f,
            animationSpec =
                tween(
                    durationMillis = 300,
                    easing = FastOutSlowInEasing,
                ),
            label = "tabletLyricsSide",
        )
        val swipeThresholdPx = with(LocalDensity.current) { 72.dp.toPx() }

        val drawerWidth = (maxWidth - horizontalPadding * 2f) / 2f
        val drawerWidthPx = with(LocalDensity.current) { drawerWidth.toPx() }
        val drawerDirection = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
        val contentHorizontalPadding = if (compactWidth) 0.dp else 32.dp
        val contentMaxWidth = if (uiState.isLyricsVisible && !compactWidth) drawerWidth else 760.dp

        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = horizontalPadding, vertical = verticalPadding)
                    .focusGroup(),
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationX = -lyricsFraction * drawerWidthPx * 0.5f * drawerDirection * lyricsSideSign
                        },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier =
                        Modifier
                            .weight(1f)
                            .verticalScrollWithDrag(rememberScrollState()),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.widthIn(max = contentMaxWidth).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Row(
                                modifier =
                                    Modifier
                                        .then(if (compactWidth) Modifier.fillMaxWidth() else Modifier)
                                        .padding(bottom = sectionGap)
                                        .zIndex(1f)
                                        .focusProperties { if (isTv && playPauseFocusRequester != null) down = playPauseFocusRequester },
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                LandscapePlayerCollapseButton(
                                    isClassic = playerType == PlayerType.CLASSIC,
                                    buttonSize = topButtonSize,
                                    onClick = {
                                        hapticManager.perform(HapticEvent.PRESS)
                                        onClose()
                                    },
                                )
                                // Beside the queue the row spans the player, so close stays at the start and cast
                                // at the end like the portrait player instead of pairing up in the middle.
                                if (compactWidth) Spacer(Modifier.weight(1f))
                                if (showVideoButton) {
                                    if (playerType == PlayerType.CLASSIC) {
                                        VintageAudioVideoModeSwitcher(
                                            songDescription = stringResource(Res.string.song),
                                            videoDescription = stringResource(Res.string.video),
                                            isVideoActive = isVideoModeActive,
                                            isResolving = isVideoModeResolving,
                                            onSongClick = {
                                                hapticManager.perform(HapticEvent.PRESS)
                                                playerConnection?.setVideoMode(false)
                                            },
                                            onVideoClick = {
                                                hapticManager.perform(HapticEvent.PRESS)
                                                playerConnection?.setVideoMode(true)
                                            },
                                        )
                                    } else {
                                        LandscapePlayerModeSwitcher(
                                            isVideoActive = isVideoModeActive,
                                            isResolving = isVideoModeResolving,
                                            buttonHeight = topButtonSize,
                                            onSongClick = {
                                                hapticManager.perform(HapticEvent.PRESS)
                                                playerConnection?.setVideoMode(false)
                                            },
                                            onVideoClick = {
                                                hapticManager.perform(HapticEvent.PRESS)
                                                playerConnection?.setVideoMode(true)
                                            },
                                            modifier = Modifier.playerControlBlend(),
                                        )
                                    }
                                }
                                if (compactWidth) Spacer(Modifier.weight(1f))
                                if (!isTv && !isListenTogetherGuest && platform.supportsCasting &&
                                    Settings.shared.isPlayerCastButtonVisible
                                ) {
                                    LandscapePlayerCastButton(
                                        isCasting = castState.isConnected,
                                        isClassic = playerType == PlayerType.CLASSIC,
                                        buttonSize = topButtonSize,
                                        onClick = {
                                            hapticManager.perform(HapticEvent.PRESS)
                                            onOpenCast()
                                        },
                                    )
                                }
                            }

                            if (compactWidth && uiState.isLyricsVisible) {
                                LyricsViewWithPosition(
                                    viewModel = viewModel,
                                    lyrics = uiState.lyrics,
                                    songwriters = uiState.lyricsSongwriters,
                                    agents = uiState.lyricsAgents,
                                    provider = uiState.lyricsProvider,
                                    timingOffsetMs = uiState.lyricsOffsetMs,
                                    onSeek = viewModel::seekToPosition,
                                    isLoading = uiState.isLyricsLoading,
                                    textColor = textBackgroundColor,
                                    isCasting = castState.isConnected,
                                    isBuffering = castState.isBuffering,
                                    modifier = Modifier.fillMaxWidth().height(artworkSize),
                                )
                                if (showLyricsOffsetEditor) {
                                    LyricsOffsetEditor(
                                        offsetMs = uiState.lyricsOffsetMs,
                                        onOffsetChange = onLyricsOffsetChange,
                                        onDone = onDoneLyricsOffset,
                                        contentColor = textBackgroundColor,
                                    )
                                }
                            } else if (currentSong?.displayThumbnail != null || showVideoSurface) {
                                ArtworkSwipeBox(
                                    enabled = artworkSwipeEnabled,
                                    sensitivity = artworkSwipeSensitivity,
                                    canNavigatePrevious = uiState.hasPreviousTrack(),
                                    canNavigateNext = uiState.canSkipNext,
                                    previousArtworkUrl = uiState.previousArtworkUrl(),
                                    nextArtworkUrl = uiState.nextArtworkUrl(),
                                    trackKey =
                                        uiState.queueItems.getOrNull(uiState.currentQueueIndex)?.id?.let { id ->
                                            "$id#${uiState.queueEntryKeys.getOrNull(uiState.currentQueueIndex)}"
                                        },
                                    trackArtworkUrl = uiState.queueItems.getOrNull(uiState.currentQueueIndex)?.thumbnail,
                                    replacementArtworkReady = replacementArtworkReady,
                                    currentPositionFlow = viewModel.currentPosition,
                                    playbackTrackKey = viewModel::currentTrackKey,
                                    onPrevious = viewModel::previousTrack,
                                    onNext = viewModel::nextTrack,
                                    modifier =
                                        Modifier
                                            .requiredSize(artworkSize)
                                            .artworkSeekGestures(
                                                seekEnabled = !isListenTogetherGuest,
                                                stepMs = artworkSeekStepMs,
                                                onTap = null,
                                                tapLabel = null,
                                                progressive = Settings.shared.seekExtraSeconds,
                                                onSeek = onArtworkSeek,
                                            ),
                                    overlay = {
                                        SeekFeedbackOverlay(
                                            feedback = seekFeedback,
                                            visible = seekFeedbackVisible,
                                        )
                                    },
                                    adjacentArtwork = { url ->
                                        AsyncImage(
                                            url = url,
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(PlayerArtworkCornerRadius)),
                                        )
                                    },
                                ) {
                                    if (!showVideoSurface) {
                                        CrossfadeArtwork(
                                            animate = LocalPlayerContentActive.current,
                                            currentUrl = requireNotNull(currentSong?.displayThumbnail),
                                            nextUrl = crossfadeNextArtworkUrl,
                                            progress = artworkCrossfadeProgress,
                                            contentDescription = stringResource(Res.string.album_art),
                                            modifier =
                                                Modifier
                                                    .requiredSize(artworkSize)
                                                    .clip(RoundedCornerShape(PlayerArtworkCornerRadius)),
                                            contentScale = ContentScale.Crop,
                                        )
                                        artworkOverlay(
                                            Modifier.requiredSize(artworkSize).clip(RoundedCornerShape(PlayerArtworkCornerRadius)),
                                        )
                                    }
                                    if (showVideoSurface || prepareVideoSurface) {
                                        platform.MusicVideoSurface(
                                            modifier = Modifier.requiredSize(artworkSize),
                                            cornerRadius = PlayerArtworkCornerRadius,
                                            fillContainer = true,
                                            showControls = showVideoSurface,
                                            showPlaceholder = showVideoSurface,
                                            onFullscreenClick = onToggleFullscreen,
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(24.dp))

                            Column(verticalArrangement = Arrangement.spacedBy((-2).dp)) {
                                Text(
                                    text = currentSong?.title ?: stringResource(Res.string.unknown),
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = textBackgroundColor,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .clipToBounds()
                                            .clickable(enabled = currentSong?.albumId != null) {
                                                currentSong?.albumId?.let(onNavigateToAlbum)
                                            }.then(
                                                currentSong?.let { song ->
                                                    rememberTrackMarquee(
                                                        trackId = song.id,
                                                        enabled = LocalPlayerContentActive.current,
                                                        initialDelayMillis = 3000L,
                                                    )
                                                } ?: Modifier,
                                            ),
                                )

                                PlayerArtistLine(
                                    artists = currentSong?.artists,
                                    onNavigateToArtist = onNavigateToArtist,
                                    iterations = if (LocalPlayerContentActive.current) 1 else 0,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = textBackgroundColor.copy(alpha = 0.72f),
                                    centered = true,
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .padding(bottom = 4.dp),
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))
                            PlayerLikeShareButtons(
                                isLiked = isLiked,
                                onLikeClick = onToggleLike,
                                onShareClick = onShareSong,
                                onAltShareClick = onAltShareSong,
                                groupHeight = if (compactWidth) 40.dp else 48.dp,
                                buttonWidth = if (compactWidth) 48.dp else 56.dp,
                                iconSize = if (compactWidth) 20.dp else 24.dp,
                            )
                            Spacer(modifier = Modifier.height(sectionGap))

                            Column(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = contentHorizontalPadding),
                            ) {
                                PlayerProgressSlider(
                                    viewModel = viewModel,
                                    duration = duration,
                                    isPlaying = isPlaying,
                                    textBackgroundColor = textBackgroundColor,
                                    canSeek = !isListenTogetherGuest,
                                    isCasting = castState.isConnected,
                                    songId = currentSong?.id,
                                    timerTextStyle = MaterialTheme.typography.labelLarge,
                                    isLive = uiState.isLive,
                                )

                                Spacer(modifier = Modifier.height(if (compactHeight) 4.dp else 8.dp))

                                if (!isListenTogetherGuest) {
                                    if (playerType == PlayerType.VINTAGE || playerType == PlayerType.CLASSIC) {
                                        VintagePlayerControls(
                                            playPauseFocusRequester = playPauseFocusRequester,
                                            text = vintagePlayerControlsText(),
                                            buttonSize = if (compactHeight || compactWidth) 56.dp else 88.dp,
                                            iconSize = if (compactHeight || compactWidth) 42.dp else 68.dp,
                                            playButtonSize = primaryControlSize,
                                            playIconSize = if (compactHeight) 48.dp else 84.dp,
                                            spacing = if (compactWidth) 8.dp else 40.dp,
                                            isPlaying = isPlaying,
                                            isLoading = isPlaybackLoading && LocalPlayerContentActive.current,
                                            showLoadingIndicator = !(showVideoButton && isVideoModeResolving),
                                            onSkipPrevious = {
                                                Logger.d("Haptics", "Trigger PlayerScreen previous click")
                                                hapticManager.perform(HapticEvent.PRESS)
                                                viewModel.previous()
                                            },
                                            onTogglePlay = {
                                                Logger.d("Haptics", "Trigger PlayerScreen play pause click isPlaying=$isPlaying")
                                                viewModel.togglePlayPause()
                                            },
                                            onSkipNext = {
                                                Logger.d("Haptics", "Trigger PlayerScreen next click")
                                                hapticManager.perform(HapticEvent.PRESS)
                                                viewModel.next()
                                            },
                                            onLongSkipPrevious = {
                                                Logger.d("Haptics", "Trigger PlayerScreen previous long click")
                                                hapticManager.perform(HapticEvent.PRESS)
                                                viewModel.previousTrack()
                                            },
                                            onLongSkipNext = {
                                                Logger.d("Haptics", "Trigger PlayerScreen next long click")
                                                hapticManager.perform(HapticEvent.PRESS)
                                                viewModel.nextTrack()
                                            },
                                            sideButtonColor = playerAccentContentColor(),
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    } else {
                                        PlayerPrimaryControls(
                                            isPlaying = isPlaying,
                                            isLoading = isPlaybackLoading && LocalPlayerContentActive.current,
                                            showLoadingIndicator = !(showVideoButton && isVideoModeResolving),
                                            playText = stringResource(Res.string.play),
                                            pauseText = stringResource(Res.string.pause),
                                            onSkipPrevious = {
                                                Logger.d("Haptics", "Trigger PlayerScreen previous click")
                                                hapticManager.perform(HapticEvent.PRESS)
                                                viewModel.previous()
                                            },
                                            onTogglePlay = {
                                                Logger.d("Haptics", "Trigger PlayerScreen play pause click isPlaying=$isPlaying")
                                                viewModel.togglePlayPause()
                                            },
                                            onSkipNext = {
                                                Logger.d("Haptics", "Trigger PlayerScreen next click")
                                                hapticManager.perform(HapticEvent.PRESS)
                                                viewModel.next()
                                            },
                                            onLongSkipPrevious = {
                                                Logger.d("Haptics", "Trigger PlayerScreen previous long click")
                                                hapticManager.perform(HapticEvent.PRESS)
                                                viewModel.previousTrack()
                                            },
                                            onLongSkipNext = {
                                                Logger.d("Haptics", "Trigger PlayerScreen next long click")
                                                hapticManager.perform(HapticEvent.PRESS)
                                                viewModel.nextTrack()
                                            },
                                            showLabels = true,
                                            sideButtonContainerColor = sideButtonContainerColor,
                                            sideButtonContentColor = sideButtonContentColor,
                                            useRoundedRect = Settings.shared.useRoundedRectPlayButton,
                                            modifier = Modifier.fillMaxWidth(),
                                            buttonHeight = primaryControlSize,
                                            playPauseFocusRequester = playPauseFocusRequester,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(sectionGap))

                Column(
                    modifier = Modifier.widthIn(max = minOf(360.dp, contentMaxWidth)).fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    PlayerBottomControls(
                        sleepTimerState = sleepTimerState,
                        onShowSleepTimer = onShowSleepTimer,
                        isShuffleOn = isShuffleOn,
                        onToggleShuffle = viewModel::toggleShuffle.takeUnless { playerType == PlayerType.CLASSIC },
                        repeatMode = repeatMode,
                        onToggleRepeat = viewModel::toggleRepeat,
                        showQueueHandle = false,
                        navigationBarBottomPadding = 0.dp,
                        onOpenQueue = onOpenQueue,
                        onShowPlayerMenu = onShowPlayerMenu,
                        isLyricsVisible = uiState.isLyricsVisible,
                        onIsLyricsVisibleChange = onIsLyricsVisibleChange,
                        isVideoAvailable = uiState.isVideoAvailable,
                        modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth(),
                        isListenTogetherGuest = isListenTogetherGuest,
                        controlHeight = if (compactHeight) 48.dp else 56.dp,
                        touchTarget = if (compactWidth) 40.dp else 48.dp,
                    )
                }
            }

            Box(
                modifier =
                    Modifier
                        .align(Alignment.Center)
                        .width(drawerWidth)
                        .fillMaxHeight()
                        .graphicsLayer {
                            translationX =
                                (lyricsSideSign * 0.5f + (1f - lyricsFraction) * lyricsSideSign) * drawerWidthPx * drawerDirection
                            alpha = lyricsFraction
                        }.then(
                            if (uiState.isLyricsVisible && !compactWidth) {
                                Modifier.pointerInput(lyricsOnLeft, swipeThresholdPx, drawerDirection) {
                                    var dragAccumulatedPx = 0f
                                    detectHorizontalDragGestures(
                                        onDragStart = { dragAccumulatedPx = 0f },
                                        onHorizontalDrag = { _, dragAmount -> dragAccumulatedPx += dragAmount * drawerDirection },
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
                                }
                            } else {
                                Modifier
                            },
                        ),
            ) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(top = 72.dp, bottom = 24.dp, end = 32.dp, start = 8.dp),
                ) {
                    if ((!compactWidth && uiState.isLyricsVisible) || lyricsFraction > 0f) {
                        LyricsViewWithPosition(
                            viewModel = viewModel,
                            lyrics = uiState.lyrics,
                            songwriters = uiState.lyricsSongwriters,
                            agents = uiState.lyricsAgents,
                            provider = uiState.lyricsProvider,
                            timingOffsetMs = uiState.lyricsOffsetMs,
                            onSeek = viewModel::seekToPosition,
                            isLoading = uiState.isLyricsLoading,
                            textColor = textBackgroundColor,
                            isCasting = castState.isConnected,
                            isBuffering = castState.isBuffering,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    AnimatedVisibility(visible = showLyricsOffsetEditor) {
                        LyricsOffsetEditor(
                            offsetMs = uiState.lyricsOffsetMs,
                            onOffsetChange = onLyricsOffsetChange,
                            onDone = onDoneLyricsOffset,
                            contentColor = textBackgroundColor,
                        )
                    }
                }
            }
        }
    }
}

/** Mandatory gesture insets persist with hidden system bars and would shift centered content upward. */
@Composable
private fun Modifier.landscapePlayerInsets(): Modifier = windowInsetsPadding(WindowInsets.safeDrawing)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LandscapePlayerModeSwitcher(
    isVideoActive: Boolean,
    isResolving: Boolean,
    buttonHeight: Dp,
    onSongClick: () -> Unit,
    onVideoClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val songText =
        stringResource(Res.string.song)
    val videoText =
        stringResource(Res.string.video)
    val colors =
        ToggleButtonDefaults.colors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            checkedContainerColor = MaterialTheme.colorScheme.primary,
            checkedContentColor = MaterialTheme.colorScheme.onPrimary,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        )

    Row(
        modifier = modifier.height(buttonHeight),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        val songSelected = !isVideoActive
        ToggleButton(
            checked = songSelected,
            enabled = !isResolving,
            onCheckedChange = { onSongClick() },
            shapes = staticConnectedLeadingButtonShapes(),
            contentPadding = PaddingValues(0.dp),
            colors = colors,
            modifier =
                Modifier.size(width = 46.dp, height = buttonHeight).tvFocusHighlight(
                    staticConnectedLeadingButtonShapes().shape,
                    color = if (songSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
                ),
        ) {
            if (isResolving && isVideoActive && LocalPlayerContentActive.current) {
                LoadingIndicator(
                    modifier = Modifier.size(18.dp),
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                Icon(
                    imageVector = if (songSelected) MetrolistIcons.Filled.Headphones else MetrolistIcons.Outlined.Headphones,
                    contentDescription = songText,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        ToggleButton(
            checked = isVideoActive,
            enabled = !isResolving,
            onCheckedChange = { onVideoClick() },
            shapes = staticConnectedTrailingButtonShapes(),
            contentPadding = PaddingValues(0.dp),
            colors = colors,
            modifier =
                Modifier.size(width = 46.dp, height = buttonHeight).tvFocusHighlight(
                    staticConnectedTrailingButtonShapes().shape,
                    color = if (isVideoActive) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
                ),
        ) {
            if (isResolving && !isVideoActive && LocalPlayerContentActive.current) {
                LoadingIndicator(
                    modifier = Modifier.size(18.dp),
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                Icon(
                    imageVector =
                        if (isVideoActive) MetrolistIcons.Filled.SmartDisplay else MetrolistIcons.Outlined.SmartDisplay,
                    contentDescription = videoText,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun LandscapePlayerCollapseButton(
    isClassic: Boolean,
    buttonSize: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val useLightClassicColors = isClassic && Settings.shared.monochromePlayerControls && isLightPlayerAppTheme()
    FilledIconButton(
        onClick = onClick,
        shapes = IconButtonDefaults.shapes(shape = CircleShape),
        colors =
            IconButtonDefaults.filledIconButtonColors(
                containerColor =
                    if (isClassic) {
                        classicPlayerControlContainerColor()
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                    },
                contentColor =
                    if (isClassic) {
                        classicPlayerControlContentColor()
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    },
            ),
        modifier =
            modifier
                .size(buttonSize)
                .tvFocusHighlight(CircleShape)
                .then(if (useLightClassicColors) Modifier else Modifier.playerControlBlend()),
    ) {
        Icon(
            imageVector = MetrolistIcons.Default.Close,
            contentDescription = stringResource(Res.string.close),
            modifier = Modifier.size(24.dp),
        )
    }
}

@Composable
private fun LandscapePlayerCastButton(
    isCasting: Boolean,
    isClassic: Boolean,
    buttonSize: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val useLightClassicColors = isClassic && Settings.shared.monochromePlayerControls && isLightPlayerAppTheme()
    FilledIconButton(
        onClick = onClick,
        shapes = IconButtonDefaults.shapes(shape = CircleShape),
        colors =
            IconButtonDefaults.filledIconButtonColors(
                containerColor =
                    when {
                        isCasting -> playerAccentContainerColor()
                        isClassic -> classicPlayerControlContainerColor()
                        usesAdaptiveMonochromePlayerControls() -> playerInactiveControlContainerColor()
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    },
                contentColor =
                    when {
                        isCasting -> playerOnAccentContentColor()
                        isClassic -> classicPlayerControlContentColor()
                        usesAdaptiveMonochromePlayerControls() -> playerControlContentColor()
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
            ),
        modifier =
            modifier
                .size(buttonSize)
                .tvFocusHighlight(
                    CircleShape,
                    color =
                        when {
                            isCasting -> playerOnAccentContentColor()
                            isClassic -> classicPlayerControlContentColor()
                            else -> MaterialTheme.colorScheme.primary
                        },
                ).then(if (useLightClassicColors) Modifier else Modifier.playerControlBlend()),
    ) {
        Icon(
            imageVector = if (isCasting) MetrolistIcons.Filled.Cast else MetrolistIcons.Outlined.Cast,
            contentDescription = stringResource(Res.string.cast),
            modifier = Modifier.size(20.dp),
        )
    }
}

private val LandscapeRightPaneStartGap = 24.dp
private val LandscapeRightPaneEndGap = 32.dp
private val LandscapeOverlayTransportWidth = 160.dp
private const val BIG_COVER_CONTROLS_TIMEOUT_MS = 15_000L
private val ControlActivationKeys = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter)
private const val LANDSCAPE_CHROME_TIMEOUT_MS = 15_000L

/** Hides neighboring landscape artwork; keep padding below the 32.dp pane gap. */
private val LandscapeArtworkSwipeEdgePadding = 24.dp

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun LandscapePlayerContent(
    viewModel: PlayerViewModel,
    artworkOverlay: @Composable (Modifier) -> Unit,
    onToggleFullscreen: (() -> Unit)?,
    adaptControlsToWidth: Boolean,
    canExpandLyrics: Boolean,
    showLyricsOffsetEditor: Boolean,
    onLyricsOffsetChange: (Int) -> Unit,
    onDoneLyricsOffset: () -> Unit,
    currentSong: PlayerViewModel.SongUiModel?,
    replacementArtworkReady: Boolean,
    crossfadeNextArtworkUrl: String?,
    artworkCrossfadeProgress: () -> Float,
    isPlaying: Boolean,
    duration: Long,
    isLiked: Boolean,
    uiState: PlayerViewModel.PlayerUiState,
    textBackgroundColor: Color,
    sideButtonContainerColor: Color,
    sideButtonContentColor: Color,
    onNavigateToArtist: (String) -> Unit,
    onNavigateToAlbum: (String) -> Unit,
    sleepTimerState: SleepTimerState,
    onShowSleepTimer: () -> Unit,
    onShowLyricsMenu: () -> Unit,
    onOpenQueue: () -> Unit,
    onShowPlayerMenu: () -> Unit,
    onIsLyricsVisibleChange: (Boolean) -> Unit,
    onShareSong: () -> Unit,
    onAltShareSong: ((onCopied: () -> Unit) -> Unit)? = null,
    onToggleLike: () -> Unit,
    isListenTogetherGuest: Boolean,
    artworkSwipeEnabled: Boolean,
    artworkSwipeSensitivity: Float,
    onArtworkSeek: (Long) -> Unit,
    seekFeedback: SeekFeedback?,
    seekFeedbackVisible: Boolean,
    playerType: PlayerType = Settings.shared.playerType,
    playPauseFocusRequester: FocusRequester? = null,
    showVideoSurface: Boolean = false,
    prepareVideoSurface: Boolean = false,
    castState: CastState = CastState(),
    showVideoButton: Boolean = false,
    isVideoModeActive: Boolean = false,
    isVideoModeResolving: Boolean = false,
    usesFullscreenThumbnail: Boolean = false,
    usesCanvasThumbnail: Boolean = false,
    fullscreenSwipeState: FullscreenArtworkSwipeState? = null,
    onClose: (() -> Unit)? = null,
    // Overlays compact controls on a fullscreen canvas and on the cover beside fullscreen lyrics.
    overlayControls: Boolean = false,
    controlsTransitionProgress: Float = 0f,
    onExpandLyricsButtonPositioned: ((LayoutCoordinates) -> Unit)? = null,
    lyricsOnLeft: Boolean = true,
    onLyricsOnLeftChange: (Boolean) -> Unit = {},
) {
    val clampedTransitionProgress = controlsTransitionProgress.coerceIn(0f, 1f)
    val rightControlsBlurRadiusPx =
        with(LocalDensity.current) { 22.dp.toPx() } * (clampedTransitionProgress * 1.4f).coerceIn(0f, 1f)
    val rightControlsAlpha = 1f - ((clampedTransitionProgress - 0.15f) / 0.75f).coerceIn(0f, 1f)
    val leftLyricsAlpha = (1f - clampedTransitionProgress * 1.35f).coerceIn(0f, 1f)
    val repeatMode = uiState.repeatMode
    val isShuffleOn = uiState.isShuffleOn
    val isTv = LocalIsTv.current
    val playerBackground = Settings.shared.playerBackgroundStyle
    val artworkBehindControls = playerBackground != PlayerBackgroundStyle.SOLID && currentSong?.displayThumbnail != null
    val liquidBehindControls =
        artworkBehindControls && playerBackground == PlayerBackgroundStyle.LIQUID &&
            (!usesFullscreenThumbnail || uiState.isLyricsVisible)
    val controlsColor =
        if (isTv) {
            val color by animateColorAsState(
                if (artworkBehindControls) textBackgroundColor else MaterialTheme.colorScheme.onSurface,
                MaterialTheme.motionScheme.defaultEffectsSpec(),
            )
            color
        } else {
            textBackgroundColor
        }
    val controlsSurface by animateColorAsState(
        if (artworkBehindControls) {
            (if (controlsColor.luminance() < 0.5f) Color.White else Color.Black).copy(alpha = 0.6f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        MaterialTheme.motionScheme.defaultEffectsSpec(),
    )
    val hapticManager = rememberMetrolistHaptics()
    val platform = LocalPlayerPlatform.current
    val lyricsExpanded = canExpandLyrics && uiState.isLyricsVisible && uiState.isLyricsExpanded
    val controlsVisible = !uiState.isLyricsExpanded || !Settings.shared.lyricsHideStatusBarInFullscreen
    val playerConnection = LocalPlayerSession.current
    val artworkSeekStepMs = Settings.shared.seekDurationSeconds * 1000L
    val isPlaybackLoading by viewModel.isPlaybackLoading.collectWhilePlayerActive()
    val volume by playerConnection?.volume?.collectWhilePlayerActive() ?: remember { mutableFloatStateOf(1f) }
    val canvasOverlay = overlayControls && usesCanvasThumbnail && !uiState.isLyricsVisible && !showVideoSurface
    val lyricsBesideCover = overlayControls && lyricsExpanded
    val chromeLayout = canvasOverlay || lyricsBesideCover
    val autoHideChrome =
        chromeLayout && isPlaying && LocalPlayerContentActive.current &&
            !platform.isTouchExplorationEnabled()
    var chromeTouches by remember { mutableIntStateOf(0) }
    var chromePointerDown by remember { mutableStateOf(false) }
    var chromeVisible by remember { mutableStateOf(true) }
    val accessibilityManager = LocalAccessibilityManager.current
    LaunchedEffect(autoHideChrome, chromeTouches, chromePointerDown) {
        chromeVisible = true
        // A held pointer may be dragging the seek bar, so the countdown starts after release.
        if (!autoHideChrome || chromePointerDown) return@LaunchedEffect
        delay(
            accessibilityManager?.calculateRecommendedTimeoutMillis(
                LANDSCAPE_CHROME_TIMEOUT_MS,
                containsIcons = true,
                containsText = true,
                containsControls = true,
            ) ?: LANDSCAPE_CHROME_TIMEOUT_MS,
        )
        chromeVisible = false
    }

    BoxWithConstraints(
        modifier =
            Modifier
                .fillMaxSize()
                .landscapePlayerInsets()
                .onPreviewKeyEvent {
                    chromeTouches++
                    false
                }.pointerInput(chromeLayout) {
                    // Tracks touches while paused too, so a finger held when playback resumes still delays hiding.
                    if (!chromeLayout) return@pointerInput
                    // Observe without consuming so the touch still reaches the control under it.
                    try {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.type == PointerEventType.Press) chromeTouches++
                                chromePointerDown = event.changes.any { it.pressed }
                            }
                        }
                    } finally {
                        // Backgrounding mid-drag cancels the observer without a release event.
                        chromePointerDown = false
                    }
                },
    ) {
        val compactHeight = maxHeight < 520.dp
        val readingLyrics = LocalCompactPlayerLyrics.current
        val centerControls = !isTv
        val controlWidth = if (readingLyrics) (maxWidth * 0.4f).coerceAtLeast(268.dp).coerceAtMost(maxWidth / 2) else maxWidth / 2
        // Include the pane gaps and Vintage row padding when sizing the controls.
        val compactControlPane = adaptControlsToWidth && controlWidth < if (readingLyrics) 400.dp else 456.dp
        val paneStartGap = if (compactControlPane) 12.dp else LandscapeRightPaneStartGap
        val paneEndGap = if (compactControlPane) 16.dp else LandscapeRightPaneEndGap
        val compactControls = compactHeight || compactControlPane
        val primaryControlSize =
            if (readingLyrics) {
                48.dp
            } else if (compactControls) {
                64.dp
            } else {
                104.dp
            }
        val horizontalPadding = if (compactHeight) 16.dp else LandscapePlayerHorizontalPadding
        val verticalPadding = if (compactHeight) 8.dp else LandscapePlayerVerticalPadding
        val topButtonSize = if (compactHeight) 36.dp else 40.dp
        // Phones keep cast and the audio/video switch in the player menu; only TV has room for the switch on top.
        val showTopVideoSwitch = showVideoButton && isTv
        // Only the TV audio/video switcher sits above the controls.
        val controlsTopPadding =
            if (showTopVideoSwitch) {
                topButtonSize + if (compactHeight) 4.dp else 16.dp
            } else {
                0.dp
            }
        val rightPaneWidth = controlWidth - paneStartGap - paneEndGap
        val isClassic = playerType == PlayerType.CLASSIC
        val isVintage = playerType == PlayerType.VINTAGE

        val overflowButton: @Composable () -> Unit = {
            FilledIconButton(
                onClick = {
                    hapticManager.perform(HapticEvent.PRESS)
                    onShowPlayerMenu()
                },
                shapes = IconButtonDefaults.shapes(shape = CircleShape),
                colors =
                    IconButtonDefaults.filledIconButtonColors(
                        containerColor = playerInactiveControlContainerColor(),
                        contentColor = playerControlContentColor(),
                    ),
                modifier =
                    Modifier
                        .size(if (compactHeight) 36.dp else 40.dp)
                        .tvFocusHighlight(CircleShape, bringIntoView = false)
                        .navigationPopupSource()
                        .playerControlBlend(),
            ) {
                Icon(
                    MetrolistIcons.Default.MoreVert,
                    contentDescription = stringResource(Res.string.more_options),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        val buttonGroup: @Composable (Modifier) -> Unit = { modifier ->
            PlayerConnectedButtonGroup(
                onQueueClick = onOpenQueue,
                onLyricsClick = {
                    hapticManager.perform(HapticEvent.PRESS)
                    onIsLyricsVisibleChange(!uiState.isLyricsVisible)
                },
                isLyricsActive = uiState.isLyricsVisible,
                isQueueActive = false,
                modifier = modifier,
                compact = compactHeight,
                volume = volume,
                onVolumeChange = { newVolume -> playerConnection?.setVolume(newVolume) },
                onShuffleClick =
                    if (!isListenTogetherGuest) {
                        {
                            hapticManager.toggle(!isShuffleOn)
                            viewModel.toggleShuffle()
                        }
                    } else {
                        null
                    },
                isShuffled = isShuffleOn,
                onRepeatClick =
                    {
                        hapticManager.perform(HapticEvent.PRESS)
                        viewModel.toggleRepeat()
                    }.takeUnless { isListenTogetherGuest },
                repeatMode =
                    when (repeatMode) {
                        1 -> RepeatMode.ONE
                        2 -> RepeatMode.ALL
                        else -> RepeatMode.OFF
                    },
                onSleepTimerClick =
                    if (!isListenTogetherGuest) {
                        {
                            hapticManager.perform(HapticEvent.PRESS)
                            onShowSleepTimer()
                        }
                    } else {
                        null
                    },
                isSleepTimerActive = sleepTimerState.isActive,
                sleepTimerDisplay =
                    sleepTimerState.remainingMs
                        ?.takeIf { sleepTimerState.isActive }
                        ?.let(::formatSleepTimerRemaining),
                sleepTimerContentDescription = sleepTimerContentDescription(sleepTimerState),
                touchTarget = if (compactHeight) 36.dp else 40.dp,
            )
        }
        // Title, artist and small transport placed over the canvas or the cover beside fullscreen lyrics.
        val overlayNowPlaying: @Composable (Modifier) -> Unit = { modifier ->
            Column(
                modifier = modifier,
                verticalArrangement = Arrangement.spacedBy((-2).dp),
            ) {
                Text(
                    text = currentSong?.title ?: stringResource(Res.string.unknown),
                    style = if (compactHeight) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier =
                        Modifier.clickable(enabled = currentSong?.albumId != null) {
                            currentSong?.albumId?.let(onNavigateToAlbum)
                        },
                )
                PlayerArtistLine(
                    artists = currentSong?.artists,
                    isExplicit = currentSong?.isExplicit == true,
                    onNavigateToArtist = onNavigateToArtist,
                    iterations = if (LocalPlayerContentActive.current) 1 else 0,
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.White.copy(alpha = 0.9f),
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).padding(bottom = 2.dp),
                )
                if (!isListenTogetherGuest && controlsVisible) {
                    Spacer(Modifier.height(8.dp))
                    PlayerPrimaryControls(
                        isPlaying = isPlaying,
                        isLoading = isPlaybackLoading && LocalPlayerContentActive.current,
                        playText = stringResource(Res.string.play),
                        pauseText = stringResource(Res.string.pause),
                        onSkipPrevious = {
                            hapticManager.perform(HapticEvent.PRESS)
                            viewModel.previous()
                        },
                        onTogglePlay = viewModel::togglePlayPause,
                        onSkipNext = {
                            hapticManager.perform(HapticEvent.PRESS)
                            viewModel.next()
                        },
                        onLongSkipPrevious = viewModel::previousTrack,
                        onLongSkipNext = viewModel::nextTrack,
                        showLabels = false,
                        sideButtonContainerColor = Color.Transparent,
                        sideButtonContentColor = Color.White,
                        useRoundedRect = Settings.shared.useRoundedRectPlayButton,
                        buttonHeight = 40.dp,
                        modifier = Modifier.width(LandscapeOverlayTransportWidth),
                    )
                }
            }
        }
        val bottomControls: @Composable () -> Unit = {
            AnimatedVisibility(
                visible = controlsVisible,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (isClassic) {
                    VintageClassicBottomBar(
                        queueText = stringResource(Res.string.queue),
                        sleepTimerText = stringResource(Res.string.sleep_timer),
                        sleepTimerRemaining =
                            sleepTimerState.remainingMs
                                ?.takeIf { sleepTimerState.isActive }
                                ?.let(::formatSleepTimerRemaining),
                        isSleepTimerEnabled = sleepTimerState.isActive,
                        sleepTimerDescription = sleepTimerContentDescription(sleepTimerState),
                        onSleepTimerClick =
                            if (!isListenTogetherGuest) {
                                {
                                    hapticManager.perform(HapticEvent.PRESS)
                                    onShowSleepTimer()
                                }
                            } else {
                                null
                            },
                        lyricsText = stringResource(Res.string.lyrics),
                        onQueueClick = {
                            hapticManager.perform(HapticEvent.PRESS)
                            onOpenQueue()
                        },
                        onLyricsClick = {
                            hapticManager.perform(HapticEvent.PRESS)
                            onIsLyricsVisibleChange(!uiState.isLyricsVisible)
                        },
                        iconColor = playerAccentContentColor(),
                        labelColor = playerControlContentColor(),
                        horizontalPadding = 0.dp,
                        verticalPadding = if (compactHeight) 0.dp else 12.dp,
                    )
                } else {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = if (compactHeight) 6.dp else 12.dp)
                                .height(if (compactHeight) 44.dp else 48.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        buttonGroup(Modifier.weight(1f, fill = false))

                        Box(modifier = Modifier.padding(start = 8.dp)) {
                            overflowButton()
                        }
                    }
                }
            }
        }

        if (isTv && !liquidBehindControls) {
            Box(
                Modifier.fillMaxSize().drawBehind {
                    val start = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width
                    val controlsStart = (size.width / 2 + LandscapeRightPaneStartGap.toPx()) / size.width
                    val fadeStart = 0.25f
                    val fadeLength = controlsStart - fadeStart
                    drawRect(
                        Brush.horizontalGradient(
                            0f to Color.Transparent,
                            fadeStart to Color.Transparent,
                            (fadeStart + fadeLength * 0.45f) to controlsSurface.copy(alpha = 0.18f),
                            (fadeStart + fadeLength * 0.8f) to controlsSurface.copy(alpha = 0.55f),
                            controlsStart to controlsSurface,
                            1f to controlsSurface,
                            startX = start,
                            endX = size.width - start,
                        ),
                    )
                },
            )
        }

        if (showTopVideoSwitch) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = verticalPadding, end = paneEndGap)
                        .width(rightPaneWidth)
                        .zIndex(1f)
                        .focusProperties { if (isTv && playPauseFocusRequester != null) down = playPauseFocusRequester },
                contentAlignment = Alignment.TopCenter,
            ) {
                if (isClassic) {
                    VintageAudioVideoModeSwitcher(
                        songDescription = stringResource(Res.string.song),
                        videoDescription = stringResource(Res.string.video),
                        isVideoActive = isVideoModeActive,
                        isResolving = isVideoModeResolving,
                        onSongClick = {
                            hapticManager.perform(HapticEvent.PRESS)
                            playerConnection?.setVideoMode(false)
                        },
                        onVideoClick = {
                            hapticManager.perform(HapticEvent.PRESS)
                            playerConnection?.setVideoMode(true)
                        },
                    )
                } else {
                    LandscapePlayerModeSwitcher(
                        isVideoActive = isVideoModeActive,
                        isResolving = isVideoModeResolving,
                        buttonHeight = topButtonSize,
                        onSongClick = {
                            hapticManager.perform(HapticEvent.PRESS)
                            playerConnection?.setVideoMode(false)
                        },
                        onVideoClick = {
                            hapticManager.perform(HapticEvent.PRESS)
                            playerConnection?.setVideoMode(true)
                        },
                        modifier = Modifier.playerControlBlend(),
                    )
                }
            }
        }

        onClose?.let { close ->
            LandscapePlayerCollapseButton(
                isClassic = isClassic,
                buttonSize = topButtonSize,
                onClick = {
                    hapticManager.perform(HapticEvent.PRESS)
                    close()
                },
                modifier =
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(start = horizontalPadding, top = verticalPadding)
                        .zIndex(1f),
            )
        }

        val lyricsSwipeThresholdPx = with(LocalDensity.current) { 72.dp.toPx() }
        // Lyrics sides are logical, so RTL mirrors which physical drag moves them.
        val lyricsDragDirection = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
        val showLyricsRight = uiState.isLyricsVisible && !lyricsOnLeft && !lyricsBesideCover && !lyricsExpanded && !canvasOverlay

        val primaryPane: @Composable (Modifier) -> Unit = { paneModifier ->
            BoxWithConstraints(
                modifier =
                    paneModifier
                        .padding(horizontal = if (readingLyrics) 8.dp else horizontalPadding),
                contentAlignment = Alignment.Center,
            ) {
                val tvArtworkSize = minOf(LandscapePlayerArtworkSize, maxHeight, maxWidth)
                Column(modifier = Modifier.fillMaxSize()) {
                    if (isTv && canExpandLyrics && uiState.isLyricsVisible && !overlayControls) {
                        FilledIconButton(
                            onClick = {
                                hapticManager.perform(HapticEvent.PRESS)
                                viewModel.setLyricsExpanded(!lyricsExpanded)
                            },
                            modifier = Modifier.align(Alignment.End).playerControlBlend(),
                            colors =
                                IconButtonDefaults.filledIconButtonColors(
                                    containerColor = Color.Transparent,
                                    contentColor = textBackgroundColor,
                                ),
                        ) {
                            Icon(
                                if (lyricsExpanded) MetrolistIcons.Default.FullscreenExit else MetrolistIcons.Default.Fullscreen,
                                contentDescription = stringResource(if (lyricsExpanded) Res.string.collapse else Res.string.expand),
                            )
                        }
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                        val artworkSize = if (isTv) tvArtworkSize else minOf(maxHeight, maxWidth)
                        // Limit swipes to the artwork lane in landscape.
                        val artworkSwipeEdgePadding =
                            if (usesFullscreenThumbnail || usesCanvasThumbnail) {
                                0.dp
                            } else {
                                minOf(
                                    LandscapeArtworkSwipeEdgePadding,
                                    ((maxWidth - artworkSize) / 2).coerceAtLeast(0.dp),
                                )
                            }
                        AnimatedContent(
                            targetState = uiState.isLyricsVisible,
                            transitionSpec = { fadeIn() togetherWith fadeOut() },
                            label = "landscapeLyricsToggle",
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) { showLyrics ->
                            if (showLyrics) {
                                Box(
                                    modifier =
                                        Modifier
                                            .fillMaxSize()
                                            .then(
                                                if (!lyricsExpanded) {
                                                    Modifier.pointerInput(lyricsOnLeft, lyricsSwipeThresholdPx, lyricsDragDirection) {
                                                        var dragAccumulatedPx = 0f
                                                        detectHorizontalDragGestures(
                                                            onDragStart = { dragAccumulatedPx = 0f },
                                                            onHorizontalDrag = { _, dragAmount ->
                                                                dragAccumulatedPx += dragAmount * lyricsDragDirection
                                                            },
                                                            onDragEnd = {
                                                                if (lyricsOnLeft && dragAccumulatedPx > lyricsSwipeThresholdPx) {
                                                                    onLyricsOnLeftChange(false)
                                                                } else if (!lyricsOnLeft && dragAccumulatedPx < -lyricsSwipeThresholdPx) {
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
                                    LyricsViewWithPosition(
                                        viewModel = viewModel,
                                        lyrics = uiState.lyrics,
                                        songwriters = uiState.lyricsSongwriters,
                                        agents = uiState.lyricsAgents,
                                        provider = uiState.lyricsProvider,
                                        timingOffsetMs = uiState.lyricsOffsetMs,
                                        onSeek = viewModel::seekToPosition,
                                        isLoading = uiState.isLyricsLoading,
                                        textColor = textBackgroundColor,
                                        isCasting = castState.isConnected,
                                        isBuffering = castState.isBuffering,
                                        modifier = Modifier.graphicsLayer { alpha = leftLyricsAlpha },
                                    )
                                }
                            } else if (showVideoSurface || currentSong?.displayThumbnail != null) {
                                ArtworkSwipeBox(
                                    enabled = artworkSwipeEnabled,
                                    sensitivity = artworkSwipeSensitivity,
                                    canNavigatePrevious = uiState.hasPreviousTrack(),
                                    canNavigateNext = uiState.canSkipNext,
                                    previousArtworkUrl = uiState.previousArtworkUrl(),
                                    nextArtworkUrl = uiState.nextArtworkUrl(),
                                    trackKey =
                                        uiState.queueItems.getOrNull(uiState.currentQueueIndex)?.id?.let { id ->
                                            "$id#${uiState.queueEntryKeys.getOrNull(uiState.currentQueueIndex)}"
                                        },
                                    trackArtworkUrl = uiState.queueItems.getOrNull(uiState.currentQueueIndex)?.thumbnail,
                                    replacementArtworkReady = replacementArtworkReady,
                                    currentPositionFlow = viewModel.currentPosition,
                                    playbackTrackKey = viewModel::currentTrackKey,
                                    onPrevious = viewModel::previousTrack,
                                    onNext = viewModel::nextTrack,
                                    swipeEdgePadding = artworkSwipeEdgePadding,
                                    fullscreenSwipeState = fullscreenSwipeState,
                                    modifier =
                                        (
                                            if (usesFullscreenThumbnail || usesCanvasThumbnail) {
                                                Modifier.fillMaxSize()
                                            } else {
                                                Modifier.requiredSize(
                                                    width = artworkSize + artworkSwipeEdgePadding * 2,
                                                    height = artworkSize,
                                                )
                                            }
                                        ).clipToBounds().artworkSeekGestures(
                                            seekEnabled = !isListenTogetherGuest,
                                            stepMs = artworkSeekStepMs,
                                            onTap = null,
                                            tapLabel = null,
                                            progressive = Settings.shared.seekExtraSeconds,
                                            onSeek = onArtworkSeek,
                                        ),
                                    overlay = {
                                        SeekFeedbackOverlay(
                                            feedback = seekFeedback,
                                            visible = seekFeedbackVisible,
                                        )
                                    },
                                    adjacentArtwork = { url ->
                                        AsyncImage(
                                            url = url,
                                            contentDescription = null,
                                            contentScale = ContentScale.Crop,
                                            modifier =
                                                if (usesFullscreenThumbnail || usesCanvasThumbnail) {
                                                    Modifier.fillMaxSize()
                                                } else {
                                                    Modifier
                                                        .fillMaxSize()
                                                        .clip(RoundedCornerShape(PlayerArtworkCornerRadius))
                                                },
                                        )
                                    },
                                ) {
                                    if (!showVideoSurface && !usesFullscreenThumbnail && !usesCanvasThumbnail) {
                                        CrossfadeArtwork(
                                            animate = LocalPlayerContentActive.current,
                                            currentUrl = requireNotNull(currentSong?.displayThumbnail),
                                            nextUrl = crossfadeNextArtworkUrl,
                                            progress = artworkCrossfadeProgress,
                                            contentDescription = stringResource(Res.string.album_art),
                                            modifier =
                                                Modifier
                                                    .requiredSize(artworkSize)
                                                    .clip(RoundedCornerShape(PlayerArtworkCornerRadius)),
                                            contentScale = ContentScale.Crop,
                                        )
                                        artworkOverlay(
                                            Modifier.requiredSize(artworkSize).clip(RoundedCornerShape(PlayerArtworkCornerRadius)),
                                        )
                                    }
                                    if (showVideoSurface || prepareVideoSurface) {
                                        val isFeatheredVideo = !isTv && usesFullscreenThumbnail && showVideoSurface
                                        // The video pane sits at the layout start, which is the physical right in RTL.
                                        val videoEndBias = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 1f else 0f
                                        val videoModifier =
                                            if (isFeatheredVideo) {
                                                Modifier
                                                    .fillMaxSize()
                                                    .landscapeArtworkMask({ videoEndBias })
                                            } else {
                                                Modifier.requiredSize(artworkSize)
                                            }
                                        platform.MusicVideoSurface(
                                            modifier = videoModifier,
                                            cornerRadius = if (isFeatheredVideo) 0.dp else PlayerArtworkCornerRadius,
                                            fillContainer = true,
                                            showControls = showVideoSurface,
                                            showPlaceholder = showVideoSurface,
                                            onFullscreenClick = onToggleFullscreen,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    AnimatedVisibility(visible = uiState.isLyricsVisible && showLyricsOffsetEditor) {
                        LyricsOffsetEditor(
                            offsetMs = uiState.lyricsOffsetMs,
                            onOffsetChange = onLyricsOffsetChange,
                            onDone = onDoneLyricsOffset,
                            contentColor = textBackgroundColor,
                        )
                    }
                }
            }
        }

        val controlsPane: @Composable () -> Unit = {
            if (!lyricsBesideCover && !lyricsExpanded && !canvasOverlay) {
                Column(
                    modifier =
                        Modifier
                            .width(controlWidth)
                            .fillMaxHeight()
                            .blockInput(clampedTransitionProgress > 0.1f)
                            .nativeBlurCompat(
                                radiusPx = rightControlsBlurRadiusPx,
                                enabled = rightControlsBlurRadiusPx > 0.5f && rightControlsAlpha > 0.01f,
                            ).graphicsLayer {
                                alpha = rightControlsAlpha
                            }.padding(
                                start = paneStartGap,
                                end = paneEndGap,
                                top = controlsTopPadding,
                            ).focusGroup(),
                ) {
                    BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        val contentHeight = maxHeight
                        Column(
                            modifier = Modifier.fillMaxWidth().verticalScrollWithDrag(rememberScrollState()).heightIn(min = contentHeight),
                            verticalArrangement =
                                if (isTv) {
                                    Arrangement.spacedBy(if (compactHeight) 4.dp else 16.dp, Alignment.CenterVertically)
                                } else if (centerControls) {
                                    Arrangement.Center
                                } else {
                                    Arrangement.Top
                                },
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    AnimatedVisibility(
                                        visible = uiState.isLyricsVisible && currentSong?.displayThumbnail != null,
                                        enter = expandHorizontally(clip = false) + fadeIn(),
                                        exit = shrinkHorizontally(clip = false) + fadeOut(),
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            CrossfadeArtwork(
                                                animate = LocalPlayerContentActive.current,
                                                currentUrl = currentSong?.displayThumbnail,
                                                nextUrl = crossfadeNextArtworkUrl,
                                                progress = artworkCrossfadeProgress,
                                                contentDescription = stringResource(Res.string.small_album_art),
                                                modifier =
                                                    Modifier
                                                        .size(48.dp)
                                                        .clip(if (isTv) RoundedCornerShape(8.dp) else ComponentShapes.SmallThumbnailShape),
                                                contentScale = ContentScale.Crop,
                                            )
                                            Spacer(modifier = Modifier.width(12.dp))
                                        }
                                    }
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy((-2).dp),
                                    ) {
                                        Text(
                                            text = currentSong?.title ?: stringResource(Res.string.unknown),
                                            style =
                                                if (compactHeight) {
                                                    MaterialTheme.typography.titleLarge
                                                } else {
                                                    MaterialTheme.typography.headlineSmall
                                                },
                                            color = controlsColor,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .clipToBounds()
                                                    .clickable(enabled = currentSong?.albumId != null) {
                                                        currentSong?.albumId?.let(onNavigateToAlbum)
                                                    }.then(
                                                        currentSong?.let { song ->
                                                            rememberTrackMarquee(
                                                                trackId = song.id,
                                                                enabled = LocalPlayerContentActive.current,
                                                                initialDelayMillis = 3000L,
                                                            )
                                                        } ?: Modifier,
                                                    ),
                                        )
                                        PlayerArtistLine(
                                            artists = currentSong?.artists,
                                            isExplicit = currentSong?.isExplicit == true,
                                            onNavigateToArtist = onNavigateToArtist,
                                            iterations = if (LocalPlayerContentActive.current) 1 else 0,
                                            style =
                                                if (compactHeight) {
                                                    MaterialTheme.typography.bodyMedium
                                                } else {
                                                    MaterialTheme.typography.bodyLarge.copy(
                                                        fontSize = 18.sp,
                                                    )
                                                },
                                            color = controlsColor.copy(alpha = 0.9f),
                                            modifier =
                                                Modifier
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .padding(bottom = 4.dp),
                                        )
                                    }

                                    Spacer(modifier = Modifier.width(12.dp))
                                    if (isClassic) {
                                        VintageClassicActionButtons(
                                            isLyricsVisible = uiState.isLyricsVisible,
                                            isLyricsExpanded = lyricsExpanded,
                                            shareDescription = stringResource(Res.string.share),
                                            expandDescription = stringResource(Res.string.expand),
                                            collapseDescription = stringResource(Res.string.collapse),
                                            moreDescription = stringResource(Res.string.more_options),
                                            moreLyricsDescription = stringResource(Res.string.more_lyrics_options),
                                            onToggleLyricsExpanded = {
                                                hapticManager.perform(HapticEvent.PRESS)
                                                viewModel.setLyricsExpanded(!lyricsExpanded)
                                            },
                                            onShowLyricsMenu = {
                                                hapticManager.perform(HapticEvent.PRESS)
                                                onShowLyricsMenu()
                                            },
                                            onShareClick = {
                                                hapticManager.perform(HapticEvent.PRESS)
                                                onShareSong()
                                            },
                                            onShowPlayerMenu = {
                                                hapticManager.perform(HapticEvent.PRESS)
                                                onShowPlayerMenu()
                                            },
                                            buttonColor = playerInactiveControlContainerColor(),
                                            onButtonColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier =
                                                if (onExpandLyricsButtonPositioned != null) {
                                                    Modifier.onGloballyPositioned(onExpandLyricsButtonPositioned)
                                                } else {
                                                    Modifier
                                                },
                                            showExpandButton = !isTv && canExpandLyrics,
                                        )
                                    } else if (uiState.isLyricsVisible) {
                                        if (!isTv && canExpandLyrics) {
                                            Box(
                                                modifier =
                                                    if (onExpandLyricsButtonPositioned != null) {
                                                        Modifier.onGloballyPositioned(onExpandLyricsButtonPositioned)
                                                    } else {
                                                        Modifier
                                                    },
                                            ) {
                                                PlayerActionRow(
                                                    isLyricsVisible = true,
                                                    isLyricsExpanded = lyricsExpanded,
                                                    onToggleLyricsExpanded = {
                                                        hapticManager.perform(HapticEvent.PRESS)
                                                        viewModel.setLyricsExpanded(!lyricsExpanded)
                                                    },
                                                    onShowLyricsMenu = {
                                                        hapticManager.perform(HapticEvent.PRESS)
                                                        onShowLyricsMenu()
                                                    },
                                                    isLiked = isLiked,
                                                    onLikeClick = {},
                                                    onShareClick = {},
                                                )
                                            }
                                        } else {
                                            // Like portrait, lyrics controls replace like/share so the title keeps its width.
                                            LyricsHeaderButton(
                                                icon = MetrolistIcons.Default.MoreHoriz,
                                                contentDescription = stringResource(Res.string.more_lyrics_options),
                                                onClick = onShowLyricsMenu,
                                            )
                                        }
                                    } else {
                                        PlayerLikeShareButtons(
                                            isLiked = isLiked,
                                            onLikeClick = {
                                                hapticManager.perform(HapticEvent.PRESS)
                                                onToggleLike()
                                            },
                                            onShareClick = {
                                                hapticManager.perform(HapticEvent.PRESS)
                                                onShareSong()
                                            },
                                            onAltShareClick =
                                                onAltShareSong?.let { copySongLink ->
                                                    { onCopied ->
                                                        hapticManager.perform(HapticEvent.PRESS)
                                                        copySongLink(onCopied)
                                                    }
                                                },
                                            groupHeight = if (compactHeight) 36.dp else 40.dp,
                                            buttonWidth = if (compactHeight) 44.dp else 48.dp,
                                            iconSize = 20.dp,
                                        )
                                    }
                                }
                            }

                            val progressAndControls: @Composable ColumnScope.() -> Unit = {
                                Spacer(modifier = Modifier.height(if (compactHeight) 8.dp else 16.dp))

                                PlayerProgressSlider(
                                    viewModel = viewModel,
                                    duration = duration,
                                    isPlaying = isPlaying,
                                    textBackgroundColor = controlsColor,
                                    canSeek = !isListenTogetherGuest,
                                    isCasting = castState.isConnected,
                                    songId = currentSong?.id,
                                    timerTextStyle = MaterialTheme.typography.labelLarge,
                                    isLive = uiState.isLive,
                                )

                                if (centerControls) {
                                    Spacer(Modifier.height(if (compactHeight) 12.dp else 24.dp))
                                } else if (!isTv) {
                                    Spacer(Modifier.weight(1f))
                                }
                                if (isTv) Spacer(modifier = Modifier.height(2.dp))

                                AnimatedVisibility(
                                    visible = controlsVisible,
                                    enter = expandVertically() + fadeIn(),
                                    exit = shrinkVertically() + fadeOut(),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    if (!isListenTogetherGuest) {
                                        when {
                                            isClassic -> {
                                                VintageClassicControls(
                                                    playPauseFocusRequester = playPauseFocusRequester,
                                                    text =
                                                        VintageClassicControlsText(
                                                            repeat = stringResource(Res.string.repeat),
                                                            previous = stringResource(Res.string.previous),
                                                            play = stringResource(Res.string.play),
                                                            pause = stringResource(Res.string.pause),
                                                            next = stringResource(Res.string.next),
                                                            like = stringResource(Res.string.action_like),
                                                            unlike = stringResource(Res.string.unlike),
                                                        ),
                                                    isPlaying = isPlaying,
                                                    isLoading = isPlaybackLoading && LocalPlayerContentActive.current,
                                                    showLoadingIndicator = !(showTopVideoSwitch && isVideoModeResolving),
                                                    repeatMode = repeatMode,
                                                    isLiked = isLiked,
                                                    onToggleRepeat = {
                                                        hapticManager.perform(HapticEvent.PRESS)
                                                        viewModel.toggleRepeat()
                                                    },
                                                    onSkipPrevious = {
                                                        Logger.d("Haptics", "Trigger PlayerScreen previous click")
                                                        hapticManager.perform(HapticEvent.PRESS)
                                                        viewModel.previous()
                                                    },
                                                    onTogglePlay = {
                                                        Logger.d("Haptics", "Trigger PlayerScreen play pause click isPlaying=$isPlaying")
                                                        viewModel.togglePlayPause()
                                                    },
                                                    onSkipNext = {
                                                        Logger.d("Haptics", "Trigger PlayerScreen next click")
                                                        hapticManager.perform(HapticEvent.PRESS)
                                                        viewModel.next()
                                                    },
                                                    onLongSkipPrevious = {
                                                        Logger.d("Haptics", "Trigger PlayerScreen previous long click")
                                                        hapticManager.perform(HapticEvent.PRESS)
                                                        viewModel.previousTrack()
                                                    },
                                                    onLongSkipNext = {
                                                        Logger.d("Haptics", "Trigger PlayerScreen next long click")
                                                        hapticManager.perform(HapticEvent.PRESS)
                                                        viewModel.nextTrack()
                                                    },
                                                    onToggleLike = {
                                                        Logger.d("Haptics", "Trigger PlayerScreen like click liked=$isLiked")
                                                        hapticManager.perform(HapticEvent.PRESS)
                                                        onToggleLike()
                                                    },
                                                    contentColor = playerAccentContentColor(),
                                                    buttonColor = playerAccentContainerColor(),
                                                    onButtonColor = playerOnAccentContentColor(),
                                                    modifier = Modifier.fillMaxWidth(),
                                                    buttonSize = primaryControlSize,
                                                )
                                            }

                                            isVintage -> {
                                                VintagePlayerControls(
                                                    playPauseFocusRequester = playPauseFocusRequester,
                                                    text = vintagePlayerControlsText(),
                                                    buttonSize = if (compactControls) 56.dp else 88.dp,
                                                    iconSize = if (compactControls) 42.dp else 68.dp,
                                                    playButtonSize = primaryControlSize,
                                                    playIconSize = if (compactControls) 48.dp else 84.dp,
                                                    spacing =
                                                        when {
                                                            compactControlPane -> {
                                                                ((rightPaneWidth - 16.dp - 56.dp * 2 - primaryControlSize) / 2)
                                                                    .coerceIn(0.dp, 28.dp)
                                                            }

                                                            compactHeight -> {
                                                                40.dp
                                                            }

                                                            else -> {
                                                                52.dp
                                                            }
                                                        },
                                                    isPlaying = isPlaying,
                                                    isLoading = isPlaybackLoading && LocalPlayerContentActive.current,
                                                    showLoadingIndicator = !(showTopVideoSwitch && isVideoModeResolving),
                                                    onSkipPrevious = {
                                                        Logger.d("Haptics", "Trigger PlayerScreen previous click")
                                                        hapticManager.perform(HapticEvent.PRESS)
                                                        viewModel.previous()
                                                    },
                                                    onTogglePlay = {
                                                        Logger.d("Haptics", "Trigger PlayerScreen play pause click isPlaying=$isPlaying")
                                                        viewModel.togglePlayPause()
                                                    },
                                                    onSkipNext = {
                                                        Logger.d("Haptics", "Trigger PlayerScreen next click")
                                                        hapticManager.perform(HapticEvent.PRESS)
                                                        viewModel.next()
                                                    },
                                                    onLongSkipPrevious = {
                                                        Logger.d("Haptics", "Trigger PlayerScreen previous long click")
                                                        hapticManager.perform(HapticEvent.PRESS)
                                                        viewModel.previousTrack()
                                                    },
                                                    onLongSkipNext = {
                                                        Logger.d("Haptics", "Trigger PlayerScreen next long click")
                                                        hapticManager.perform(HapticEvent.PRESS)
                                                        viewModel.nextTrack()
                                                    },
                                                    sideButtonColor = playerAccentContentColor(),
                                                    modifier = Modifier.fillMaxWidth(),
                                                )
                                            }

                                            else -> {
                                                PlayerPrimaryControls(
                                                    isPlaying = isPlaying,
                                                    isLoading = isPlaybackLoading && LocalPlayerContentActive.current,
                                                    showLoadingIndicator = !(showTopVideoSwitch && isVideoModeResolving),
                                                    playText = stringResource(Res.string.play),
                                                    pauseText = stringResource(Res.string.pause),
                                                    onSkipPrevious = {
                                                        Logger.d("Haptics", "Trigger PlayerScreen previous click")
                                                        hapticManager.perform(HapticEvent.PRESS)
                                                        viewModel.previous()
                                                    },
                                                    onTogglePlay = {
                                                        Logger.d("Haptics", "Trigger PlayerScreen play pause click isPlaying=$isPlaying")
                                                        viewModel.togglePlayPause()
                                                    },
                                                    onSkipNext = {
                                                        Logger.d("Haptics", "Trigger PlayerScreen next click")
                                                        hapticManager.perform(HapticEvent.PRESS)
                                                        viewModel.next()
                                                    },
                                                    onLongSkipPrevious = {
                                                        Logger.d("Haptics", "Trigger PlayerScreen previous long click")
                                                        hapticManager.perform(HapticEvent.PRESS)
                                                        viewModel.previousTrack()
                                                    },
                                                    onLongSkipNext = {
                                                        Logger.d("Haptics", "Trigger PlayerScreen next long click")
                                                        hapticManager.perform(HapticEvent.PRESS)
                                                        viewModel.nextTrack()
                                                    },
                                                    showLabels = true,
                                                    sideButtonContainerColor =
                                                        if (isTv) {
                                                            MaterialTheme.colorScheme.secondaryContainer
                                                        } else {
                                                            sideButtonContainerColor
                                                        },
                                                    sideButtonContentColor =
                                                        if (isTv) {
                                                            MaterialTheme.colorScheme.onSecondaryContainer
                                                        } else {
                                                            sideButtonContentColor
                                                        },
                                                    useRoundedRect = Settings.shared.useRoundedRectPlayButton,
                                                    modifier = Modifier.fillMaxWidth(),
                                                    buttonHeight = primaryControlSize,
                                                    playPauseFocusRequester = playPauseFocusRequester,
                                                )
                                            }
                                        }
                                    }
                                }
                                if (!isTv && !centerControls) Spacer(Modifier.weight(1f))
                            }
                            if (isTv) {
                                Column(Modifier.fillMaxWidth()) { progressAndControls() }
                            } else {
                                progressAndControls()
                                if (readingLyrics) {
                                    Spacer(Modifier.height(12.dp))
                                    bottomControls()
                                }
                            }
                        }
                    }

                    if (!readingLyrics) bottomControls()
                }
            }
        }

        val landscapeSlideSpec = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
        val landscapeFadeSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
        val landscapeExitFadeSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
        AnimatedContent(
            targetState = showLyricsRight,
            transitionSpec = {
                val direction = if (targetState) -1 else 1
                (slideInHorizontally(landscapeSlideSpec) { fullWidth -> -direction * (fullWidth / 8) } + fadeIn(landscapeFadeSpec))
                    .togetherWith(
                        slideOutHorizontally(landscapeSlideSpec) { fullWidth -> direction * (fullWidth / 8) } +
                            fadeOut(landscapeExitFadeSpec),
                    ).using(SizeTransform(clip = false))
            },
            label = "landscapePlayerLyricsSide",
            modifier = Modifier.fillMaxSize(),
        ) { lyricsOnRight ->
            Row(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(vertical = verticalPadding)
                        .focusGroup(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (lyricsOnRight) {
                    controlsPane()
                    primaryPane(Modifier.weight(1f).fillMaxHeight())
                } else {
                    primaryPane(Modifier.weight(1f).fillMaxHeight())
                    if (lyricsBesideCover) {
                        Box(
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .padding(start = 8.dp, end = horizontalPadding)
                                    .clip(RoundedCornerShape(PlayerArtworkCornerRadius)),
                        ) {
                            currentSong?.displayThumbnail?.let { url ->
                                CrossfadeArtwork(
                                    animate = LocalPlayerContentActive.current,
                                    currentUrl = url,
                                    nextUrl = crossfadeNextArtworkUrl,
                                    progress = artworkCrossfadeProgress,
                                    contentDescription = stringResource(Res.string.album_art),
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                )
                            }
                            Box(
                                Modifier
                                    .matchParentSize()
                                    .background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.65f))),
                            )
                            Row(
                                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(16.dp),
                                verticalAlignment = Alignment.Bottom,
                            ) {
                                overlayNowPlaying(Modifier.weight(1f))
                                AnimatedVisibility(visible = chromeVisible, enter = fadeIn(), exit = fadeOut()) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        LyricsHeaderButton(
                                            icon = MetrolistIcons.Default.FullscreenExit,
                                            contentDescription = stringResource(Res.string.collapse),
                                            onClick = { viewModel.setLyricsExpanded(false) },
                                        )
                                        overflowButton()
                                    }
                                }
                            }
                        }
                    } else {
                        controlsPane()
                    }
                }
            }
        }

        if (canvasOverlay) {
            // Declared outside the Row so it uses the unscoped AnimatedVisibility.
            val overlaySeekBar: @Composable () -> Unit = {
                AnimatedVisibility(visible = chromeVisible, enter = fadeIn(), exit = fadeOut()) {
                    // The slider and its timer row are separate children, so they need their own column.
                    Column {
                        PlayerProgressSlider(
                            viewModel = viewModel,
                            duration = duration,
                            isPlaying = isPlaying,
                            textBackgroundColor = Color.White,
                            canSeek = !isListenTogetherGuest,
                            isCasting = castState.isConnected,
                            songId = currentSong?.id,
                            timerTextStyle = MaterialTheme.typography.labelLarge,
                            isLive = uiState.isLive,
                        )
                    }
                }
            }
            Column(
                modifier =
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(horizontal = horizontalPadding, vertical = verticalPadding),
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    overlayNowPlaying(Modifier.weight(1f))
                    AnimatedVisibility(visible = chromeVisible, enter = fadeIn(), exit = fadeOut()) {
                        PlayerLikeShareButtons(
                            isLiked = isLiked,
                            onLikeClick = {
                                hapticManager.perform(HapticEvent.PRESS)
                                onToggleLike()
                            },
                            onShareClick = {
                                hapticManager.perform(HapticEvent.PRESS)
                                onShareSong()
                            },
                            onAltShareClick =
                                onAltShareSong?.let { copySongLink ->
                                    { onCopied ->
                                        hapticManager.perform(HapticEvent.PRESS)
                                        copySongLink(onCopied)
                                    }
                                },
                            groupHeight = 40.dp,
                            buttonWidth = 48.dp,
                            iconSize = 20.dp,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { overlaySeekBar() }
                    AnimatedVisibility(visible = chromeVisible, enter = fadeIn(), exit = fadeOut()) {
                        buttonGroup(Modifier.padding(start = 16.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    overflowButton()
                }
            }
        }
    }
}

@Composable
private fun LyricsHeaderButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val hapticManager = rememberMetrolistHaptics()
    FilledIconButton(
        onClick = {
            hapticManager.perform(HapticEvent.PRESS)
            onClick()
        },
        shapes = IconButtonDefaults.shapes(shape = CircleShape),
        colors =
            IconButtonDefaults.filledIconButtonColors(
                containerColor = playerInactiveControlContainerColor(),
                contentColor = playerControlContentColor(),
            ),
        modifier =
            Modifier
                .size(40.dp)
                .focusedPlayerBorder(CircleShape, color = MaterialTheme.colorScheme.onSecondaryContainer, borderWidth = 3.dp)
                .playerControlBlend(),
    ) {
        Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(24.dp))
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PlayerActionRow(
    isLyricsVisible: Boolean,
    isLyricsExpanded: Boolean,
    onToggleLyricsExpanded: () -> Unit,
    onShowLyricsMenu: () -> Unit,
    isLiked: Boolean,
    onLikeClick: () -> Unit,
    onShareClick: () -> Unit,
    modifier: Modifier = Modifier,
    onAltShareClick: ((onCopied: () -> Unit) -> Unit)? = null,
    buttonHeight: Dp = 40.dp,
    buttonWidth: Dp = 48.dp,
    iconSize: Dp = 20.dp,
) {
    if (isLyricsVisible) {
        val colors =
            if (LocalIsTv.current) {
                FilledTonalToggleButtonDefaults.colors()
            } else {
                // Match the share button these replace while lyrics are visible.
                FilledTonalToggleButtonDefaults.colors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        val expandDescription = stringResource(Res.string.expand)
        val collapseDescription = stringResource(Res.string.collapse)
        val moreLyricsOptionsDescription = stringResource(Res.string.more_lyrics_options)
        val expandInteractionSource = remember { MutableInteractionSource() }
        val menuInteractionSource = remember { MutableInteractionSource() }

        ButtonGroup(
            overflowIndicator = { menuState -> ButtonGroupDefaults.OverflowIndicator(menuState) },
            expandedRatio = 1f,
            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
            verticalAlignment = Alignment.CenterVertically,
            modifier = modifier.height(buttonHeight).playerControlBlend(),
        ) {
            customItem(
                buttonGroupContent = {
                    ToggleButton(
                        checked = isLyricsExpanded,
                        onCheckedChange = { onToggleLyricsExpanded() },
                        shapes = staticConnectedLeadingButtonShapes(),
                        contentPadding = PaddingValues(0.dp),
                        colors = colors,
                        interactionSource = expandInteractionSource,
                        modifier =
                            Modifier
                                .animateWidth(expandInteractionSource, 12.dp)
                                .size(width = buttonWidth, height = buttonHeight)
                                .semantics {
                                    contentDescription = if (isLyricsExpanded) collapseDescription else expandDescription
                                },
                    ) {
                        Icon(
                            if (isLyricsExpanded) MetrolistIcons.Default.FullscreenExit else MetrolistIcons.Default.Fullscreen,
                            contentDescription = null,
                            modifier = Modifier.size(iconSize),
                        )
                    }
                },
                menuContent = { menuState ->
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(
                                if (isLyricsExpanded) MetrolistIcons.Default.FullscreenExit else MetrolistIcons.Default.Fullscreen,
                                contentDescription = null,
                            )
                        },
                        text = { Text(stringResource(if (isLyricsExpanded) Res.string.collapse else Res.string.expand)) },
                        onClick = {
                            onToggleLyricsExpanded()
                            menuState.dismiss()
                        },
                    )
                },
            )
            customItem(
                buttonGroupContent = {
                    ToggleButton(
                        checked = false,
                        onCheckedChange = { onShowLyricsMenu() },
                        shapes = staticConnectedTrailingButtonShapes(),
                        contentPadding = PaddingValues(0.dp),
                        colors = colors,
                        interactionSource = menuInteractionSource,
                        modifier =
                            Modifier
                                .animateWidth(menuInteractionSource, 12.dp)
                                .size(width = buttonWidth, height = buttonHeight)
                                .semantics { contentDescription = moreLyricsOptionsDescription }
                                .navigationPopupSource(),
                    ) {
                        Icon(
                            MetrolistIcons.Default.MoreHoriz,
                            contentDescription = null,
                            modifier = Modifier.size(iconSize),
                        )
                    }
                },
                menuContent = { menuState ->
                    DropdownMenuItem(
                        modifier = Modifier.navigationPopupSource(),
                        leadingIcon = { Icon(MetrolistIcons.Default.MoreHoriz, contentDescription = null) },
                        text = { Text(moreLyricsOptionsDescription) },
                        onClick = {
                            onShowLyricsMenu()
                            menuState.dismiss()
                        },
                    )
                },
            )
        }
    } else {
        PlayerLikeShareButtons(
            isLiked = isLiked,
            onLikeClick = onLikeClick,
            onShareClick = onShareClick,
            onAltShareClick = onAltShareClick,
            groupHeight = buttonHeight,
            buttonWidth = buttonWidth,
            iconSize = iconSize,
            modifier = modifier,
        )
    }
}

@Composable
private fun LandscapeTitleArtistColumn(
    currentSong: PlayerViewModel.SongUiModel?,
    textColor: Color,
    onNavigateToAlbum: (String) -> Unit,
    onNavigateToArtist: (String) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    LandscapeTitleArtistHeader(
        title = currentSong?.title,
        trackId = currentSong?.id,
        artists = currentSong?.artists,
        isExplicit = currentSong?.isExplicit == true,
        textColor = textColor,
        onAlbumClick = currentSong?.albumId?.let { albumId -> { onNavigateToAlbum(albumId) } },
        onNavigateToArtist = onNavigateToArtist,
        modifier = modifier,
        compact = compact,
    )
}

@Composable
fun LandscapeTitleArtistHeader(
    title: String?,
    trackId: String?,
    artists: List<ArtistTiny>?,
    isExplicit: Boolean,
    textColor: Color,
    onAlbumClick: (() -> Unit)?,
    onNavigateToArtist: (String) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    large: Boolean = false,
) {
    val textShadow =
        Shadow(
            color = Color.Black.copy(alpha = 0.32f),
            offset = Offset(0f, 1f),
            blurRadius = 4f,
        )
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy((-2).dp),
    ) {
        Text(
            text = title ?: stringResource(Res.string.unknown),
            style =
                (
                    when {
                        large -> {
                            MaterialTheme.typography.headlineMedium.copy(
                                fontSize = 30.sp,
                                lineHeight = 36.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }

                        compact -> {
                            MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
                        }

                        else -> {
                            MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold)
                        }
                    }
                ).copy(shadow = textShadow),
            color = textColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .clickable(enabled = onAlbumClick != null) {
                        onAlbumClick?.invoke()
                    }.then(
                        trackId?.let { id ->
                            rememberTrackMarquee(
                                trackId = id,
                                enabled = LocalPlayerContentActive.current,
                                initialDelayMillis = 3000L,
                            )
                        } ?: Modifier,
                    ),
        )
        PlayerArtistLine(
            artists = artists,
            isExplicit = isExplicit,
            onNavigateToArtist = onNavigateToArtist,
            iterations = if (LocalPlayerContentActive.current) 1 else 0,
            style =
                (
                    when {
                        large -> {
                            MaterialTheme.typography.titleMedium.copy(
                                fontSize = 18.sp,
                                lineHeight = 24.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }

                        compact -> {
                            MaterialTheme.typography.bodySmall
                        }

                        else -> {
                            MaterialTheme.typography.bodyMedium
                        }
                    }
                ).copy(shadow = textShadow),
            color = textColor.copy(alpha = 0.92f),
        )
    }
}

@Composable
private fun LandscapePlayPausePillButton(
    isPlaying: Boolean,
    isLoading: Boolean,
    onTogglePlay: () -> Unit,
    playText: String,
    pauseText: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    width: Dp = 54.dp,
    height: Dp = 38.dp,
    iconSize: Dp = 20.dp,
) {
    val hapticManager = rememberMetrolistHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val corner by animateDpAsState(
        targetValue =
            when {
                isPressed -> 8.dp
                isPlaying -> 12.dp
                else -> height / 2
            },
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "landscapePlayPillCorner",
    )
    val animatedWidth by animateDpAsState(
        targetValue = if (isPressed) width + 4.dp else width,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "landscapePlayPillWidth",
    )
    FilledTonalButton(
        onClick = {
            hapticManager.toggle(!isPlaying)
            onTogglePlay()
        },
        enabled = enabled,
        interactionSource = interactionSource,
        shape = RoundedCornerShape(corner),
        colors =
            ButtonDefaults.filledTonalButtonColors(
                containerColor = playerAccentContainerColor(),
                contentColor = playerOnAccentContentColor(),
            ),
        contentPadding = PaddingValues(0.dp),
        modifier = modifier.size(width = animatedWidth, height = height),
    ) {
        if (isLoading) {
            LoadingIndicator(modifier = Modifier.size((iconSize - 2.dp).coerceAtLeast(16.dp)), color = playerOnAccentContentColor())
        } else {
            Icon(
                imageVector = if (isPlaying) MetrolistIcons.Rounded.Pause else MetrolistIcons.Rounded.PlayArrow,
                contentDescription = if (isPlaying) pauseText else playText,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

fun Modifier.coverOverlayBloom(centered: Boolean = false): Modifier =
    drawBehind {
        if (centered) {
            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val rx = maxOf(size.width * 0.68f, 48.dp.toPx())
            val ry = maxOf(size.height * 0.88f, 28.dp.toPx())
            val r = minOf(rx, ry)
            if (r > 0f) {
                withTransform({
                    translate(left = cx, top = cy)
                    scale(scaleX = rx / r, scaleY = ry / r, pivot = Offset.Zero)
                }) {
                    drawCircle(
                        brush =
                            Brush.radialGradient(
                                0.00f to Color.Black.copy(alpha = 0.22f),
                                0.50f to Color.Black.copy(alpha = 0.09f),
                                0.85f to Color.Black.copy(alpha = 0.015f),
                                1.00f to Color.Transparent,
                                center = Offset.Zero,
                                radius = r,
                            ),
                        radius = r,
                        center = Offset.Zero,
                    )
                }
            }
            return@drawBehind
        }
        val radius = maxOf(size.height * 1.15f, 76.dp.toPx())
        if (radius > 0f) {
            val cx = minOf(size.width * 0.42f, 82.dp.toPx())
            val cy = size.height * 0.54f
            withTransform({
                translate(left = cx, top = cy)
                scale(scaleX = 1.65f, scaleY = 1.0f, pivot = Offset.Zero)
            }) {
                drawCircle(
                    brush =
                        Brush.radialGradient(
                            0.00f to Color.Black.copy(alpha = 0.26f),
                            0.45f to Color.Black.copy(alpha = 0.12f),
                            0.78f to Color.Black.copy(alpha = 0.03f),
                            1.00f to Color.Transparent,
                            center = Offset.Zero,
                            radius = radius,
                        ),
                    radius = radius,
                    center = Offset.Zero,
                )
            }
        }
    }

fun Modifier.coverTimestampBloom(): Modifier =
    drawBehind {
        val rx = maxOf(size.width * 0.9f, 22.dp.toPx())
        val ry = maxOf(size.height * 1.15f, 16.dp.toPx())
        val r = minOf(rx, ry)
        if (r > 0f) {
            withTransform({
                translate(left = size.width * 0.5f, top = size.height * 0.5f)
                scale(scaleX = rx / r, scaleY = ry / r, pivot = Offset.Zero)
            }) {
                drawCircle(
                    brush =
                        Brush.radialGradient(
                            0.00f to Color.Black.copy(alpha = 0.22f),
                            0.50f to Color.Black.copy(alpha = 0.09f),
                            0.85f to Color.Black.copy(alpha = 0.015f),
                            1.00f to Color.Transparent,
                            center = Offset.Zero,
                            radius = r,
                        ),
                    radius = r,
                    center = Offset.Zero,
                )
            }
        }
    }

@Composable
fun LandscapeCompactTransportControls(
    isPlaying: Boolean,
    isLoading: Boolean,
    canControlPlayback: Boolean,
    textColor: Color,
    onTogglePlay: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    onLongSkipPrevious: (() -> Unit)? = null,
    onLongSkipNext: (() -> Unit)? = null,
    onInteraction: () -> Unit = {},
    modifier: Modifier = Modifier,
    pillWidth: Dp = 54.dp,
    pillHeight: Dp = 38.dp,
    skipWidth: Dp = 30.dp,
    skipHeight: Dp = 36.dp,
    iconSize: Dp = 20.dp,
    spacing: Dp = 2.dp,
) {
    val hapticManager = rememberMetrolistHaptics()
    val playText = stringResource(Res.string.play)
    val pauseText = stringResource(Res.string.pause)
    val prevText = stringResource(Res.string.previous)
    val nextText = stringResource(Res.string.next)
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(spacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LandscapePlayPausePillButton(
            isPlaying = isPlaying,
            isLoading = isLoading,
            onTogglePlay = {
                onInteraction()
                onTogglePlay()
            },
            playText = playText,
            pauseText = pauseText,
            enabled = canControlPlayback,
            width = pillWidth,
            height = pillHeight,
            iconSize = iconSize,
        )
        val prevInteractionSource = remember { MutableInteractionSource() }
        val prevPressed by prevInteractionSource.collectIsPressedAsState()
        val prevScale by animateFloatAsState(
            targetValue = if (prevPressed) 0.86f else 1f,
            animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
            label = "landscapePrevScale",
        )
        val nextInteractionSource = remember { MutableInteractionSource() }
        val nextPressed by nextInteractionSource.collectIsPressedAsState()
        val nextScale by animateFloatAsState(
            targetValue = if (nextPressed) 0.86f else 1f,
            animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
            label = "landscapeNextScale",
        )
        IconButton(
            onClick = {
                onInteraction()
                hapticManager.perform(HapticEvent.PRESS)
                onSkipPrevious()
            },
            enabled = canControlPlayback,
            interactionSource = prevInteractionSource,
            modifier =
                Modifier
                    .size(width = skipWidth, height = skipHeight)
                    .episodeLongPress(canControlPlayback, forward = false, action = onLongSkipPrevious)
                    .drawBehind {
                        val bloomRadius = size.minDimension * 0.55f
                        drawCircle(
                            brush =
                                Brush.radialGradient(
                                    0.0f to Color.Black.copy(alpha = 0.18f),
                                    0.65f to Color.Black.copy(alpha = 0.07f),
                                    1.0f to Color.Transparent,
                                    center = center,
                                    radius = bloomRadius,
                                ),
                            radius = bloomRadius,
                            center = center,
                        )
                    }.graphicsLayer {
                        scaleX = prevScale
                        scaleY = prevScale
                    },
        ) {
            Icon(
                imageVector = MetrolistIcons.Rounded.SkipPrevious,
                contentDescription = prevText,
                tint = textColor,
                modifier = Modifier.size(iconSize),
            )
        }
        IconButton(
            onClick = {
                onInteraction()
                hapticManager.perform(HapticEvent.PRESS)
                onSkipNext()
            },
            enabled = canControlPlayback,
            interactionSource = nextInteractionSource,
            modifier =
                Modifier
                    .size(width = skipWidth, height = skipHeight)
                    .episodeLongPress(canControlPlayback, forward = true, action = onLongSkipNext)
                    .drawBehind {
                        val bloomRadius = size.minDimension * 0.55f
                        drawCircle(
                            brush =
                                Brush.radialGradient(
                                    0.0f to Color.Black.copy(alpha = 0.18f),
                                    0.65f to Color.Black.copy(alpha = 0.07f),
                                    1.0f to Color.Transparent,
                                    center = center,
                                    radius = bloomRadius,
                                ),
                            radius = bloomRadius,
                            center = center,
                        )
                    }.graphicsLayer {
                        scaleX = nextScale
                        scaleY = nextScale
                    },
        ) {
            Icon(
                imageVector = MetrolistIcons.Rounded.SkipNext,
                contentDescription = nextText,
                tint = textColor,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

@Composable
internal fun LandscapeBigAnimatedCoverContent(
    viewModel: PlayerViewModel,
    currentSong: PlayerViewModel.SongUiModel?,
    isPlaying: Boolean,
    duration: Long,
    isLiked: Boolean,
    uiState: PlayerViewModel.PlayerUiState,
    onNavigateToArtist: (String) -> Unit,
    onNavigateToAlbum: (String) -> Unit,
    sleepTimerState: SleepTimerState,
    onShowSleepTimer: () -> Unit,
    onOpenQueue: () -> Unit,
    onShowPlayerMenu: () -> Unit,
    onIsLyricsVisibleChange: (Boolean) -> Unit,
    onShareSong: () -> Unit,
    onAltShareSong: ((onCopied: () -> Unit) -> Unit)?,
    onToggleLike: () -> Unit,
    isListenTogetherGuest: Boolean,
    castState: CastState,
    showExtendedControls: Boolean,
    onShowExtendedControlsChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hapticManager = rememberMetrolistHaptics()
    val playerConnection = LocalPlayerSession.current
    val isPlaybackLoading by viewModel.isPlaybackLoading.collectWhilePlayerActive()
    val volume by playerConnection?.volume?.collectWhilePlayerActive() ?: remember { mutableFloatStateOf(1f) }
    val bottomNavPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    val accessibilityManager = LocalAccessibilityManager.current
    val disableAutoHide = LocalPlayerPlatform.current.isTouchExplorationEnabled()
    val currentOnShowExtendedControlsChange by rememberUpdatedState(onShowExtendedControlsChange)
    var interactionNonce by remember { mutableIntStateOf(0) }
    var pointerDown by remember { mutableStateOf(false) }
    LaunchedEffect(showExtendedControls, interactionNonce, currentSong?.id, pointerDown, disableAutoHide) {
        // A held pointer may be dragging the seek bar, so the countdown starts after release.
        if (!showExtendedControls || disableAutoHide || pointerDown) return@LaunchedEffect
        delay(
            accessibilityManager?.calculateRecommendedTimeoutMillis(
                BIG_COVER_CONTROLS_TIMEOUT_MS,
                containsIcons = true,
                containsText = true,
                containsControls = true,
            ) ?: BIG_COVER_CONTROLS_TIMEOUT_MS,
        )
        currentOnShowExtendedControlsChange(false)
    }

    val playText = stringResource(Res.string.play)
    val pauseText = stringResource(Res.string.pause)
    val prevText = stringResource(Res.string.previous)
    val nextText = stringResource(Res.string.next)
    val moreText = stringResource(Res.string.more_options)

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .onPreviewKeyEvent {
                    // Keyboard and D-pad use counts as interaction, so focused controls stay visible.
                    if (!showExtendedControls) currentOnShowExtendedControlsChange(true)
                    interactionNonce++
                    false
                }
                // Taps reach the parent's artwork gestures, which toggle the controls and handle double-tap seeking.
                .pointerInput(Unit) {
                    try {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                pointerDown = event.changes.any { it.pressed }
                            }
                        }
                    } finally {
                        pointerDown = false
                    }
                },
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.55f)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.55f to Color.Black.copy(alpha = 0.28f),
                            1.0f to Color.Black.copy(alpha = 0.62f),
                        ),
                    ),
        )

        Column(
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                    .windowInsetsPadding(WindowInsets.mandatorySystemGestures.only(WindowInsetsSides.Bottom))
                    .padding(horizontal = 20.dp)
                    .padding(bottom = if (bottomNavPadding > 0.dp) 8.dp else 14.dp),
        ) {
            LandscapeTitleArtistColumn(
                currentSong = currentSong,
                textColor = Color.White,
                onNavigateToAlbum = onNavigateToAlbum,
                onNavigateToArtist = onNavigateToArtist,
                modifier = Modifier.fillMaxWidth(0.75f),
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LandscapeCompactTransportControls(
                    isPlaying = isPlaying,
                    isLoading = isPlaybackLoading && LocalPlayerContentActive.current,
                    canControlPlayback = !isListenTogetherGuest,
                    textColor = Color.White,
                    onTogglePlay = viewModel::togglePlayPause,
                    onSkipPrevious = viewModel::previous,
                    onSkipNext = viewModel::next,
                    onLongSkipPrevious = viewModel::previousTrack,
                    onLongSkipNext = viewModel::nextTrack,
                    onInteraction = { interactionNonce++ },
                )

                Box(modifier = Modifier.weight(1f)) {
                    val effectsEnter = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
                    val effectsExit = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
                    val spatialEnter = MaterialTheme.motionScheme.defaultSpatialSpec<IntSize>()
                    val spatialExit = MaterialTheme.motionScheme.fastSpatialSpec<IntSize>()
                    Column(modifier = Modifier.fillMaxWidth()) {
                        AnimatedVisibility(
                            visible = showExtendedControls,
                            enter = fadeIn(effectsEnter) + expandHorizontally(spatialEnter, expandFrom = Alignment.Start),
                            exit = fadeOut(effectsExit) + shrinkHorizontally(spatialExit, shrinkTowards = Alignment.Start),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    PlayerProgressSlider(
                                        viewModel = viewModel,
                                        duration = duration,
                                        isPlaying = isPlaying,
                                        textBackgroundColor = Color.White,
                                        canSeek = !isListenTogetherGuest,
                                        isCasting = castState.isConnected,
                                        songId = currentSong?.id,
                                        timerTextStyle = MaterialTheme.typography.labelSmall,
                                        isLive = uiState.isLive,
                                    )
                                }

                                PlayerLikeShareButtons(
                                    isLiked = isLiked,
                                    onLikeClick = {
                                        interactionNonce++
                                        hapticManager.perform(HapticEvent.PRESS)
                                        onToggleLike()
                                    },
                                    onShareClick = {
                                        interactionNonce++
                                        hapticManager.perform(HapticEvent.PRESS)
                                        onShareSong()
                                    },
                                    onAltShareClick =
                                        onAltShareSong?.let { copyLink ->
                                            { onCopied ->
                                                interactionNonce++
                                                hapticManager.perform(HapticEvent.PRESS)
                                                copyLink(onCopied)
                                            }
                                        },
                                    groupHeight = 36.dp,
                                    buttonWidth = 40.dp,
                                    iconSize = 18.dp,
                                )

                                PlayerConnectedButtonGroup(
                                    onQueueClick = {
                                        interactionNonce++
                                        onOpenQueue()
                                    },
                                    onLyricsClick = {
                                        interactionNonce++
                                        hapticManager.perform(HapticEvent.PRESS)
                                        onIsLyricsVisibleChange(!uiState.isLyricsVisible)
                                    },
                                    isLyricsActive = uiState.isLyricsVisible,
                                    isQueueActive = false,
                                    compact = true,
                                    volume = volume,
                                    onVolumeChange = { newVolume ->
                                        interactionNonce++
                                        playerConnection?.setVolume(newVolume)
                                    },
                                    onShuffleClick =
                                        if (!isListenTogetherGuest) {
                                            {
                                                interactionNonce++
                                                hapticManager.toggle(!uiState.isShuffleOn)
                                                viewModel.toggleShuffle()
                                            }
                                        } else {
                                            null
                                        },
                                    isShuffled = uiState.isShuffleOn,
                                    onRepeatClick =
                                        if (!isListenTogetherGuest) {
                                            {
                                                interactionNonce++
                                                hapticManager.perform(HapticEvent.PRESS)
                                                viewModel.toggleRepeat()
                                            }
                                        } else {
                                            null
                                        },
                                    repeatMode =
                                        when (uiState.repeatMode) {
                                            1 -> RepeatMode.ONE
                                            2 -> RepeatMode.ALL
                                            else -> RepeatMode.OFF
                                        },
                                    onSleepTimerClick =
                                        if (!isListenTogetherGuest) {
                                            {
                                                interactionNonce++
                                                hapticManager.perform(HapticEvent.PRESS)
                                                onShowSleepTimer()
                                            }
                                        } else {
                                            null
                                        },
                                    isSleepTimerActive = sleepTimerState.isActive,
                                    sleepTimerDisplay =
                                        sleepTimerState.remainingMs
                                            ?.takeIf { sleepTimerState.isActive }
                                            ?.let(::formatSleepTimerRemaining),
                                    sleepTimerContentDescription = sleepTimerContentDescription(sleepTimerState),
                                    touchTarget = 36.dp,
                                )
                            }
                        }
                    }
                }

                FilledIconButton(
                    onClick = {
                        interactionNonce++
                        hapticManager.perform(HapticEvent.PRESS)
                        onShowPlayerMenu()
                    },
                    shapes = IconButtonDefaults.shapes(shape = CircleShape),
                    colors =
                        IconButtonDefaults.filledIconButtonColors(
                            containerColor = playerInactiveControlContainerColor(),
                            contentColor = playerControlContentColor(),
                        ),
                    modifier = Modifier.size(36.dp).navigationPopupSource().playerControlBlend(),
                ) {
                    Icon(
                        imageVector = MetrolistIcons.Default.MoreVert,
                        contentDescription = moreText,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LandscapeLyricsFullscreenShell(
    songKey: Any?,
    title: String?,
    trackId: String?,
    artists: List<ArtistTiny>?,
    isExplicit: Boolean,
    isPlaying: Boolean,
    isLoading: Boolean,
    canControlPlayback: Boolean,
    showLyricsOffsetEditor: Boolean,
    lyricsOnLeft: Boolean,
    onLyricsOnLeftChange: (Boolean) -> Unit,
    onAlbumClick: (() -> Unit)?,
    onNavigateToArtist: (String) -> Unit,
    onTogglePlay: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    onCollapseLyrics: () -> Unit,
    onShowLyricsMenu: () -> Unit,
    lyricsPane: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    isLiked: Boolean = false,
    onLongSkipPrevious: (() -> Unit)? = null,
    onLongSkipNext: (() -> Unit)? = null,
    showTransportControls: Boolean = true,
    contentColor: Color = Color.White,
    lyricsMenuOverlay: @Composable () -> Unit = {},
    progressBar: (@Composable (Modifier) -> Unit)? = null,
    externalInteractionNonce: Int = 0,
    autoHideDelayMs: Long = 15_000L,
    keepControlsVisible: Boolean = false,
    disableAutoHide: Boolean = false,
    onSecondaryButtonsVisibleChanged: (Boolean) -> Unit = {},
    onCollapseButtonPositioned: ((LayoutCoordinates) -> Unit)? = null,
) {
    val hapticManager = rememberMetrolistHaptics()
    val accessibilityManager = LocalAccessibilityManager.current
    var showSecondaryButtons by rememberSaveable { mutableStateOf(true) }
    var interactionNonce by remember { mutableIntStateOf(0) }
    var pointerDown by remember { mutableStateOf(false) }
    var coverFocused by remember { mutableStateOf(false) }
    LaunchedEffect(externalInteractionNonce) {
        if (externalInteractionNonce > 0) {
            showSecondaryButtons = true
            interactionNonce++
        }
    }
    LaunchedEffect(showSecondaryButtons) {
        onSecondaryButtonsVisibleChanged(showSecondaryButtons)
    }
    LaunchedEffect(
        showSecondaryButtons,
        interactionNonce,
        pointerDown,
        showLyricsOffsetEditor,
        keepControlsVisible,
        autoHideDelayMs,
        disableAutoHide,
    ) {
        if (keepControlsVisible || disableAutoHide) {
            showSecondaryButtons = true
            return@LaunchedEffect
        }
        if (pointerDown) return@LaunchedEffect
        if (showSecondaryButtons && !showLyricsOffsetEditor) {
            val timeoutMs =
                accessibilityManager?.calculateRecommendedTimeoutMillis(
                    autoHideDelayMs,
                    containsIcons = true,
                    containsText = true,
                    containsControls = true,
                ) ?: autoHideDelayMs
            delay(timeoutMs)
            if (!pointerDown) {
                showSecondaryButtons = false
            }
        }
    }
    val swipeThresholdPx = with(LocalDensity.current) { 56.dp.toPx() }
    // Lyrics sides are logical, so RTL mirrors which physical drag moves them.
    val dragDirection = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    var dragAccumulatedPx by remember { mutableFloatStateOf(0f) }

    val coverPane: @Composable (Modifier) -> Unit = { paneModifier ->
        BoxWithConstraints(
            modifier =
                paneModifier
                    .onFocusChanged { coverFocused = it.isFocused }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        showSecondaryButtons = !showSecondaryButtons
                        interactionNonce++
                    },
        ) {
            // The large row needs about 700dp: a 208dp transport, a 256dp progress bar, the actions and padding.
            val isLargePane = maxWidth >= 760.dp && maxHeight >= 520.dp
            val rowHorizontalPadding = if (isLargePane) 32.dp else 20.dp
            val rowVerticalPadding = if (isLargePane) 28.dp else 16.dp
            val effectsEnter = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
            val effectsExit = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
            val titleHeader: @Composable () -> Unit = {
                LandscapeTitleArtistHeader(
                    title = title,
                    trackId = trackId,
                    artists = artists,
                    isExplicit = isExplicit,
                    textColor = contentColor,
                    onAlbumClick = onAlbumClick,
                    onNavigateToArtist = onNavigateToArtist,
                    compact = false,
                    large = isLargePane,
                )
            }
            val transportControls: @Composable () -> Unit = {
                if (showTransportControls) {
                    LandscapeCompactTransportControls(
                        isPlaying = isPlaying,
                        isLoading = isLoading,
                        canControlPlayback = canControlPlayback,
                        textColor = contentColor,
                        onTogglePlay = onTogglePlay,
                        onSkipPrevious = onSkipPrevious,
                        onSkipNext = onSkipNext,
                        onLongSkipPrevious = onLongSkipPrevious,
                        onLongSkipNext = onLongSkipNext,
                        onInteraction = { if (showSecondaryButtons) interactionNonce++ },
                        pillWidth = if (isLargePane) 88.dp else 62.dp,
                        pillHeight = if (isLargePane) 58.dp else 44.dp,
                        skipWidth = if (isLargePane) 52.dp else 38.dp,
                        skipHeight = if (isLargePane) 58.dp else 44.dp,
                        iconSize = if (isLargePane) 30.dp else 24.dp,
                        spacing = if (isLargePane) 8.dp else 4.dp,
                    )
                }
            }
            val actionButtons: @Composable () -> Unit = {
                Box(
                    modifier =
                        if (onCollapseButtonPositioned != null) {
                            Modifier.onGloballyPositioned(onCollapseButtonPositioned)
                        } else {
                            Modifier
                        },
                ) {
                    PlayerActionRow(
                        isLyricsVisible = true,
                        isLyricsExpanded = true,
                        onToggleLyricsExpanded = {
                            hapticManager.perform(HapticEvent.PRESS)
                            onCollapseLyrics()
                        },
                        onShowLyricsMenu = {
                            interactionNonce++
                            hapticManager.perform(HapticEvent.PRESS)
                            onShowLyricsMenu()
                        },
                        isLiked = isLiked,
                        onLikeClick = {},
                        onShareClick = {},
                        buttonHeight = if (isLargePane) 56.dp else 46.dp,
                        buttonWidth = if (isLargePane) 68.dp else 52.dp,
                        iconSize = if (isLargePane) 26.dp else 22.dp,
                    )
                    lyricsMenuOverlay()
                }
            }
            if (isLargePane) {
                Row(
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .landscapePlayerInsets()
                            .padding(horizontal = rowHorizontalPadding, vertical = rowVerticalPadding),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier =
                            Modifier
                                .weight(1f)
                                .padding(end = 16.dp),
                    ) {
                        Box(Modifier.coverOverlayBloom(centered = true)) {
                            titleHeader()
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        transportControls()
                    }
                    AnimatedVisibility(
                        visible = showSecondaryButtons,
                        enter = fadeIn(effectsEnter),
                        exit = fadeOut(effectsExit),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            if (progressBar != null) {
                                progressBar(
                                    Modifier.width(256.dp),
                                )
                            }
                            actionButtons()
                        }
                    }
                }
            } else {
                Column(
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .landscapePlayerInsets()
                            .padding(horizontal = rowHorizontalPadding, vertical = rowVerticalPadding),
                ) {
                    Box(Modifier.coverOverlayBloom(centered = true)) {
                        titleHeader()
                    }
                    if (progressBar != null) {
                        AnimatedVisibility(
                            visible = showSecondaryButtons,
                            enter = fadeIn(effectsEnter) + expandVertically(),
                            exit = fadeOut(effectsExit) + shrinkVertically(),
                        ) {
                            progressBar(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        transportControls()
                        AnimatedVisibility(
                            visible = showSecondaryButtons,
                            enter = fadeIn(effectsEnter),
                            exit = fadeOut(effectsExit),
                        ) {
                            actionButtons()
                        }
                    }
                }
            }
        }
    }

    val flipSlideSpec = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
    val flipFadeSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val flipExitFadeSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    AnimatedContent(
        targetState = lyricsOnLeft,
        transitionSpec = {
            val direction = if (targetState) 1 else -1
            (slideInHorizontally(flipSlideSpec) { fullWidth -> -direction * (fullWidth / 8) } + fadeIn(flipFadeSpec))
                .togetherWith(slideOutHorizontally(flipSlideSpec) { fullWidth -> direction * (fullWidth / 8) } + fadeOut(flipExitFadeSpec))
                .using(SizeTransform(clip = false))
        },
        label = "landscapeLyricsFlip",
        modifier =
            modifier
                .fillMaxSize()
                .onPreviewKeyEvent { event ->
                    // Keyboard and D-pad use counts as interaction, so focused controls stay visible.
                    val wasHidden = !showSecondaryButtons
                    showSecondaryButtons = true
                    interactionNonce++
                    // Activating the focused cover to reveal hidden controls stops here, so its click toggle can't hide them again.
                    wasHidden && coverFocused && event.type == KeyEventType.KeyDown && event.key in ControlActivationKeys
                }.pointerInput(Unit) {
                    try {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.type == PointerEventType.Press && showSecondaryButtons) interactionNonce++
                                pointerDown = event.changes.any { it.pressed }
                            }
                        }
                    } finally {
                        pointerDown = false
                    }
                },
    ) { showLyricsOnLeft ->
        val lyricsDragModifier =
            Modifier.pointerInput(showLyricsOnLeft, swipeThresholdPx, dragDirection) {
                var lyricsDragPx = 0f
                detectHorizontalDragGestures(
                    onDragStart = { lyricsDragPx = 0f },
                    onHorizontalDrag = { _, dragAmount -> lyricsDragPx += dragAmount * dragDirection },
                    onDragEnd = {
                        if (showLyricsOnLeft && lyricsDragPx > swipeThresholdPx) {
                            onLyricsOnLeftChange(false)
                        } else if (!showLyricsOnLeft && lyricsDragPx < -swipeThresholdPx) {
                            onLyricsOnLeftChange(true)
                        }
                        lyricsDragPx = 0f
                    },
                    onDragCancel = { lyricsDragPx = 0f },
                )
            }
        val coverDragModifier =
            Modifier.pointerInput(showLyricsOnLeft, swipeThresholdPx, dragDirection) {
                var coverDragPx = 0f
                detectHorizontalDragGestures(
                    onDragStart = { coverDragPx = 0f },
                    onHorizontalDrag = { _, dragAmount -> coverDragPx += dragAmount * dragDirection },
                    onDragEnd = {
                        if (showLyricsOnLeft && coverDragPx < -swipeThresholdPx) {
                            onLyricsOnLeftChange(false)
                        } else if (!showLyricsOnLeft && coverDragPx > swipeThresholdPx) {
                            onLyricsOnLeftChange(true)
                        }
                        coverDragPx = 0f
                    },
                    onDragCancel = { coverDragPx = 0f },
                )
            }
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showLyricsOnLeft) {
                lyricsPane(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .then(lyricsDragModifier)
                        .landscapePlayerInsets()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                )
                Spacer(modifier = Modifier.width(12.dp))
                coverPane(Modifier.weight(1f).fillMaxHeight().then(coverDragModifier))
            } else {
                coverPane(Modifier.weight(1f).fillMaxHeight().then(coverDragModifier))
                Spacer(modifier = Modifier.width(12.dp))
                lyricsPane(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .then(lyricsDragModifier)
                        .landscapePlayerInsets()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                )
            }
        }
    }
}

@Composable
internal fun LandscapeLyricsFullscreenContent(
    viewModel: PlayerViewModel,
    currentSong: PlayerViewModel.SongUiModel?,
    isPlaying: Boolean,
    isLiked: Boolean,
    uiState: PlayerViewModel.PlayerUiState,
    textBackgroundColor: Color,
    castState: CastState,
    isListenTogetherGuest: Boolean,
    showLyricsOffsetEditor: Boolean,
    onLyricsOffsetChange: (Int) -> Unit,
    onDoneLyricsOffset: () -> Unit,
    onNavigateToArtist: (String) -> Unit,
    onNavigateToAlbum: (String) -> Unit,
    onShowLyricsMenu: () -> Unit,
    lyricsOnLeft: Boolean,
    onLyricsOnLeftChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onCollapseButtonPositioned: ((LayoutCoordinates) -> Unit)? = null,
) {
    val isPlaybackLoading by viewModel.isPlaybackLoading.collectWhilePlayerActive()
    val duration = if (currentSong?.id == uiState.currentSong?.id) uiState.duration else currentSong?.duration ?: 0L
    LandscapeLyricsFullscreenShell(
        songKey = currentSong?.id,
        title = currentSong?.title,
        trackId = currentSong?.id,
        artists = currentSong?.artists,
        isExplicit = currentSong?.isExplicit == true,
        isPlaying = isPlaying,
        isLoading = isPlaybackLoading && LocalPlayerContentActive.current,
        canControlPlayback = !isListenTogetherGuest,
        showLyricsOffsetEditor = showLyricsOffsetEditor,
        lyricsOnLeft = lyricsOnLeft,
        onLyricsOnLeftChange = onLyricsOnLeftChange,
        onAlbumClick = currentSong?.albumId?.let { albumId -> { onNavigateToAlbum(albumId) } },
        onNavigateToArtist = onNavigateToArtist,
        onTogglePlay = viewModel::togglePlayPause,
        onSkipPrevious = viewModel::previous,
        onSkipNext = viewModel::next,
        onLongSkipPrevious = viewModel::previousTrack,
        onLongSkipNext = viewModel::nextTrack,
        showTransportControls = !Settings.shared.lyricsHideStatusBarInFullscreen,
        contentColor = textBackgroundColor,
        onCollapseLyrics = { viewModel.setLyricsExpanded(false) },
        onShowLyricsMenu = onShowLyricsMenu,
        disableAutoHide = LocalPlayerPlatform.current.isTouchExplorationEnabled(),
        isLiked = isLiked,
        progressBar = { barModifier ->
            Column(barModifier) {
                PlayerProgressSlider(
                    viewModel = viewModel,
                    duration = duration,
                    isPlaying = isPlaying,
                    textBackgroundColor = textBackgroundColor,
                    canSeek = !isListenTogetherGuest,
                    isCasting = castState.isConnected,
                    songId = currentSong?.id,
                    timerTextStyle = MaterialTheme.typography.labelSmall,
                    isLive = uiState.isLive,
                    timerBloom = true,
                )
            }
        },
        lyricsPane = { paneModifier ->
            Column(modifier = paneModifier) {
                LyricsViewWithPosition(
                    viewModel = viewModel,
                    lyrics = uiState.lyrics,
                    songwriters = uiState.lyricsSongwriters,
                    agents = uiState.lyricsAgents,
                    provider = uiState.lyricsProvider,
                    timingOffsetMs = uiState.lyricsOffsetMs,
                    onSeek = viewModel::seekToPosition,
                    isLoading = uiState.isLyricsLoading,
                    textColor = textBackgroundColor,
                    isCasting = castState.isConnected,
                    isBuffering = castState.isBuffering,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
                AnimatedVisibility(visible = showLyricsOffsetEditor) {
                    LyricsOffsetEditor(
                        offsetMs = uiState.lyricsOffsetMs,
                        onOffsetChange = onLyricsOffsetChange,
                        onDone = onDoneLyricsOffset,
                        contentColor = textBackgroundColor,
                    )
                }
            }
        },
        modifier = modifier,
        onCollapseButtonPositioned = onCollapseButtonPositioned,
    )
}

internal fun Modifier.circularWaterReveal(
    progress: () -> Float,
    origin: () -> Offset?,
    defaultOrigin: (width: Float, height: Float) -> Offset = { w, h -> Offset(w * 0.5f, h * 0.5f) },
): Modifier =
    graphicsLayer {
        compositingStrategy = CompositingStrategy.Offscreen
    }.drawWithContent {
        drawContent()
        val p = progress().coerceIn(0f, 1f)
        val center = origin() ?: defaultOrigin(size.width, size.height)
        val maxRadius =
            hypot(
                maxOf(center.x, size.width - center.x),
                maxOf(center.y, size.height - center.y),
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
                    center = center,
                    radius = outerRadius,
                ),
            blendMode = BlendMode.DstIn,
        )
    }

@Composable
internal fun LandscapeQueuePlayerContent(
    viewModel: PlayerViewModel,
    currentSong: PlayerViewModel.SongUiModel?,
    replacementArtworkReady: Boolean,
    isPlaying: Boolean,
    uiState: PlayerViewModel.PlayerUiState,
    textBackgroundColor: Color,
    castState: CastState,
    onNavigateToArtist: (String) -> Unit,
    onNavigateToAlbum: (String) -> Unit,
    isListenTogetherGuest: Boolean,
    artworkSwipeEnabled: Boolean,
    artworkSwipeSensitivity: Float,
    onArtworkSeek: (Long) -> Unit,
    seekFeedback: SeekFeedback?,
    seekFeedbackVisible: Boolean,
    fullscreenSwipeState: FullscreenArtworkSwipeState? = null,
    modifier: Modifier = Modifier,
) {
    val isPlaybackLoading by viewModel.isPlaybackLoading.collectWhilePlayerActive()
    val artworkSeekStepMs = Settings.shared.seekDurationSeconds * 1000L

    val queueFadeSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val queueExitFadeSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val queueScaleSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    AnimatedContent(
        targetState = uiState.isLyricsVisible,
        transitionSpec = {
            (fadeIn(queueFadeSpec) + scaleIn(initialScale = 0.96f, animationSpec = queueScaleSpec))
                .togetherWith(fadeOut(queueExitFadeSpec))
                .using(SizeTransform(clip = false))
        },
        label = "landscapeQueueLeftPane",
        modifier = modifier.fillMaxSize(),
    ) { lyricsVisible ->
        if (lyricsVisible) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .landscapePlayerInsets()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                LyricsViewWithPosition(
                    viewModel = viewModel,
                    lyrics = uiState.lyrics,
                    songwriters = uiState.lyricsSongwriters,
                    agents = uiState.lyricsAgents,
                    provider = uiState.lyricsProvider,
                    timingOffsetMs = uiState.lyricsOffsetMs,
                    onSeek = viewModel::seekToPosition,
                    isLoading = uiState.isLyricsLoading,
                    textColor = textBackgroundColor,
                    isCasting = castState.isConnected,
                    isBuffering = castState.isBuffering,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    LandscapeTitleArtistColumn(
                        currentSong = currentSong,
                        textColor = textBackgroundColor,
                        onNavigateToAlbum = onNavigateToAlbum,
                        onNavigateToArtist = onNavigateToArtist,
                        compact = true,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    LandscapeCompactTransportControls(
                        isPlaying = isPlaying,
                        isLoading = isPlaybackLoading && LocalPlayerContentActive.current,
                        canControlPlayback = !isListenTogetherGuest,
                        textColor = textBackgroundColor,
                        onTogglePlay = viewModel::togglePlayPause,
                        onSkipPrevious = viewModel::previous,
                        onSkipNext = viewModel::next,
                        onLongSkipPrevious = viewModel::previousTrack,
                        onLongSkipNext = viewModel::nextTrack,
                    )
                }
            }
        } else {
            Box(modifier = Modifier.fillMaxSize()) {
                if (currentSong?.displayThumbnail != null) {
                    ArtworkSwipeBox(
                        // The box draws no cover of its own; without the backdrop's swipe state a drag would slide covers over a still one.
                        enabled = artworkSwipeEnabled && fullscreenSwipeState != null,
                        sensitivity = artworkSwipeSensitivity,
                        canNavigatePrevious = uiState.hasPreviousTrack(),
                        canNavigateNext = uiState.canSkipNext,
                        previousArtworkUrl = uiState.previousArtworkUrl(),
                        nextArtworkUrl = uiState.nextArtworkUrl(),
                        trackKey =
                            uiState.queueItems.getOrNull(uiState.currentQueueIndex)?.id?.let { id ->
                                "$id#${uiState.queueEntryKeys.getOrNull(uiState.currentQueueIndex)}"
                            },
                        trackArtworkUrl = uiState.queueItems.getOrNull(uiState.currentQueueIndex)?.thumbnail,
                        replacementArtworkReady = replacementArtworkReady,
                        currentPositionFlow = viewModel.currentPosition,
                        playbackTrackKey = viewModel::currentTrackKey,
                        onPrevious = viewModel::previousTrack,
                        onNext = viewModel::nextTrack,
                        swipeEdgePadding = 0.dp,
                        fullscreenSwipeState = fullscreenSwipeState,
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .clipToBounds()
                                .artworkSeekGestures(
                                    seekEnabled = !isListenTogetherGuest,
                                    stepMs = artworkSeekStepMs,
                                    onTap = null,
                                    tapLabel = null,
                                    progressive = Settings.shared.seekExtraSeconds,
                                    onSeek = onArtworkSeek,
                                ),
                        overlay = {
                            SeekFeedbackOverlay(
                                feedback = seekFeedback,
                                visible = seekFeedbackVisible,
                            )
                        },
                        adjacentArtwork = { url ->
                            AsyncImage(
                                url = url,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        },
                    ) {}
                }

                Column(
                    modifier =
                        Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .landscapePlayerInsets()
                            .padding(horizontal = 20.dp, vertical = 16.dp)
                            .coverOverlayBloom(),
                ) {
                    LandscapeTitleArtistColumn(
                        currentSong = currentSong,
                        textColor = textBackgroundColor,
                        onNavigateToAlbum = onNavigateToAlbum,
                        onNavigateToArtist = onNavigateToArtist,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    LandscapeCompactTransportControls(
                        isPlaying = isPlaying,
                        isLoading = isPlaybackLoading && LocalPlayerContentActive.current,
                        canControlPlayback = !isListenTogetherGuest,
                        textColor = textBackgroundColor,
                        onTogglePlay = viewModel::togglePlayPause,
                        onSkipPrevious = viewModel::previous,
                        onSkipNext = viewModel::next,
                        onLongSkipPrevious = viewModel::previousTrack,
                        onLongSkipNext = viewModel::nextTrack,
                    )
                }
            }
        }
    }
}

@Composable
internal fun PortraitQueueHeaderRow(
    viewModel: PlayerViewModel,
    currentSong: PlayerViewModel.SongUiModel?,
    crossfadeNextArtworkUrl: String?,
    artworkCrossfadeProgress: () -> Float,
    isPlaying: Boolean,
    isListenTogetherGuest: Boolean,
    onCollapseQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hapticManager = rememberMetrolistHaptics()
    val isPlaybackLoading by viewModel.isPlaybackLoading.collectWhilePlayerActive()
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clickable(onClick = onCollapseQueue)
                .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (currentSong?.displayThumbnail != null) {
            CrossfadeArtwork(
                animate = LocalPlayerContentActive.current,
                currentUrl = currentSong.displayThumbnail,
                nextUrl = crossfadeNextArtworkUrl,
                progress = artworkCrossfadeProgress,
                contentDescription = stringResource(Res.string.small_album_art),
                modifier = Modifier.size(44.dp).clip(ComponentShapes.SmallThumbnailShape),
                contentScale = ContentScale.Crop,
            )
            Spacer(modifier = Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = currentSong?.title ?: stringResource(Res.string.unknown),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier
                        .clipToBounds()
                        .then(
                            currentSong?.let { song ->
                                rememberTrackMarquee(
                                    trackId = song.id,
                                    enabled = LocalPlayerContentActive.current,
                                    initialDelayMillis = 3000L,
                                )
                            } ?: Modifier,
                        ),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = currentSong?.artists?.joinToString(", ") { it.name }.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (currentSong?.isExplicit == true) {
                    Spacer(modifier = Modifier.width(6.dp))
                    ExplicitBadge(Modifier.size(14.dp))
                }
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalIconButton(
                onClick = {
                    hapticManager.perform(HapticEvent.PRESS)
                    viewModel.previous()
                },
                enabled = !isListenTogetherGuest,
                modifier =
                    Modifier
                        .size(36.dp)
                        .episodeLongPress(!isListenTogetherGuest, forward = false, action = viewModel::previousTrack),
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    imageVector = MetrolistIcons.Rounded.SkipPrevious,
                    contentDescription = stringResource(Res.string.previous),
                    modifier = Modifier.size(18.dp),
                )
            }
            LandscapePlayPausePillButton(
                isPlaying = isPlaying,
                isLoading = isPlaybackLoading && LocalPlayerContentActive.current,
                onTogglePlay = viewModel::togglePlayPause,
                playText = stringResource(Res.string.play),
                pauseText = stringResource(Res.string.pause),
                enabled = !isListenTogetherGuest,
                width = 46.dp,
                height = 36.dp,
            )
            FilledTonalIconButton(
                onClick = {
                    hapticManager.perform(HapticEvent.PRESS)
                    viewModel.next()
                },
                enabled = !isListenTogetherGuest,
                modifier =
                    Modifier
                        .size(36.dp)
                        .episodeLongPress(!isListenTogetherGuest, forward = true, action = viewModel::nextTrack),
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    imageVector = MetrolistIcons.Rounded.SkipNext,
                    contentDescription = stringResource(Res.string.next),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
internal fun LyricsViewWithPosition(
    viewModel: PlayerViewModel,
    lyrics: List<LyricsEntry>,
    songwriters: List<String> = emptyList(),
    agents: Map<String, AgentInfo> = emptyMap(),
    provider: String?,
    timingOffsetMs: Int,
    onSeek: (Long, PlaybackSeekSource) -> Unit,
    isLoading: Boolean,
    textColor: Color,
    isCasting: Boolean,
    isBuffering: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectWhilePlayerActive(LocalPlayerPositionActive.current)
    val shareLyrics = LocalPlayerPlatform.current.lyricsShareAction(viewModel)
    val displayedProvider = if (isLocalLyricsProvider(provider)) stringResource(Res.string.local) else provider
    val providedByText = displayedProvider?.let { stringResource(Res.string.lyrics_provided_by, it) }

    LyricsView(
        noLyricsText = stringResource(Res.string.lyrics_not_found),
        textSizeMultiplier = if (LocalCompactPlayerLyrics.current) 0.9f else 1f,
        translationProgress = uiState.lyricsTranslationProgress,
        autoScrollText = stringResource(Res.string.lyrics_auto_scroll_btn),
        onShareSelection = shareLyrics,
        lyricsProvidedBy = { providerName -> providedByText?.takeIf { providerName == displayedProvider } ?: providerName },
        lyrics = lyrics,
        songwriters = songwriters,
        agents = agents,
        provider = displayedProvider,
        providerUrl = lyricsProviderUrl(provider, uiState.lyricsMeta?.sourceId, uiState.lyricsMeta?.lyricSource),
        lyricsMeta = uiState.lyricsMeta,
        lyricsCuratorUrl = lyricsCuratorUrl(provider, uiState.lyricsMeta?.lyricsCuratorId, uiState.lyricsMeta?.lyricSource),
        currentPositionFlow = viewModel.currentPosition,
        positionReader = viewModel::currentPositionMs,
        playbackSpeed = viewModel.playbackSpeed.collectAsState().value,
        timingOffsetMs = timingOffsetMs,
        lyricsRetimed = uiState.mvLyricsRetimed,
        isPlaying = uiState.isPlaying,
        isVisible = LocalPlayerPositionActive.current,
        onSeek = onSeek,
        isLoading = isLoading,
        textColor = textColor,
        songId = uiState.currentSong?.id,
        isCasting = isCasting,
        isBuffering = isBuffering,
        modifier = modifier,
    )
}

@Composable
internal fun ActiveLyricsLine(
    viewModel: PlayerViewModel,
    lyrics: List<LyricsEntry>,
    songId: String?,
    timingOffsetMs: Int,
    isPlaying: Boolean,
    showLyrics: Boolean,
    textColor: Color,
    isCasting: Boolean,
    isBuffering: Boolean = false,
    hasBackground: Boolean = false,
    aboveArtwork: Boolean = false,
    // Fills the height it is given, adding context lines as they fit.
    fillHeight: Boolean = false,
    onVisibleChange: (Boolean) -> Unit = {},
    onActiveHeightChanged: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    if (!showLyrics || !LyricsUtils.hasPlaybackTiming(lyrics)) return
    val lyricsPositionState =
        rememberCaptionLyricsPositionState(
            lyrics = lyrics,
            currentPositionFlow = viewModel.currentPosition,
            positionReader = viewModel::currentPositionMs,
            playbackSpeed = viewModel.playbackSpeed.collectAsState().value,
            isPlaying = isPlaying,
            enabled = LocalPlayerPositionActive.current,
            songId = songId,
            timingOffsetMs = timingOffsetMs,
            isCasting = isCasting,
            isBuffering = isBuffering,
            finalLineDurationMs = LyricsUtils.FINAL_DYNAMIC_LINE_DURATION_MS,
        )

    val currentLineIndex by remember(lyrics, lyricsPositionState) {
        derivedStateOf(structuralEqualityPolicy()) { LyricsUtils.findCurrentLineIndex(lyrics, lyricsPositionState.value) }
    }
    val currentLine = lyrics.getOrNull(currentLineIndex)
    val nextLine = lyrics.getOrNull(currentLineIndex + 1)
    // The context lines skip background vocals and blank instrumental markers.
    val previousSungLine =
        remember(lyrics, currentLineIndex) {
            lyrics.take(currentLineIndex.coerceAtLeast(0)).lastOrNull { !it.isBackground && it.text.isNotBlank() }
        }
    val nextSungLine =
        remember(lyrics, currentLineIndex) {
            lyrics.asSequence().drop(currentLineIndex + 1).firstOrNull { !it.isBackground && it.text.isNotBlank() }
        }

    val lineEndTime =
        currentLine?.let {
            LyricsUtils
                .getLineEndTime(it, nextLine, LyricsUtils.FINAL_DYNAMIC_LINE_DURATION_MS)
        } ?: 0L

    val hasVisibleLine = currentLine != null && (!fillHeight || currentLine.text.isNotBlank())
    val isVisible by remember(lyrics, currentLineIndex, currentLine, nextLine, lineEndTime, lyricsPositionState, hasVisibleLine) {
        derivedStateOf(structuralEqualityPolicy()) {
            val lyricsPosition = lyricsPositionState.value
            val inSignificantGap =
                currentLine != null &&
                    nextLine != null &&
                    lyricsPosition > lineEndTime &&
                    (nextLine.time - lineEndTime) > 5000L
            val afterLastLine = currentLine != null && nextLine == null && lyricsPosition > lineEndTime + 2000L
            val isBeforeFirstLine =
                currentLineIndex == -1 &&
                    (lyrics.firstOrNull()?.time ?: 0L) > 5000L &&
                    lyricsPosition < (lyrics.firstOrNull()?.time ?: 0L)
            hasVisibleLine && !inSignificantGap && !afterLastLine && !isBeforeFirstLine
        }
    }
    val currentOnVisibleChange by rememberUpdatedState(onVisibleChange)
    LaunchedEffect(isVisible) { currentOnVisibleChange(isVisible) }

    AnimatedVisibility(
        visible = isVisible,
        // A filled block keeps its size; its text fades in once the caller has moved the artwork back.
        enter = if (fillHeight) fadeIn(tween(300, delayMillis = 300)) else expandVertically() + fadeIn(),
        exit = if (fillHeight) fadeOut(tween(200)) else shrinkVertically() + fadeOut(),
        modifier = modifier,
    ) {
        BoxWithConstraints(
            modifier =
                Modifier
                    .padding(top = if (aboveArtwork) 0.dp else 16.dp, bottom = if (aboveArtwork) 16.dp else 0.dp)
                    .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            val alignment = LyricsUtils.textAlignment(Settings.shared.activeLyricsTextPosition)
            val lyricColor = resolveLyricsTextColor(textColor)
            val style =
                MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold,
                    textAlign = alignment,
                    // Keeps the boxless line readable over bright artwork.
                    shadow = if (hasBackground) Shadow(Color.Black.copy(alpha = 0.85f), Offset(0f, 2f), blurRadius = 12f) else null,
                )
            val lineHeight = with(LocalDensity.current) { style.lineHeight.toDp() }
            val reservedLineHeight = lineHeight * 2
            val lyricsContent = @Composable {
                AnimatedContent(
                    targetState = currentLine to lineEndTime,
                    transitionSpec = {
                        (fadeIn(animationSpec = tween(400)) togetherWith fadeOut(animationSpec = tween(400)))
                            .using(null)
                    },
                    contentAlignment = Alignment.Center,
                    label = "activeLyricLineSwitch",
                    modifier =
                        Modifier
                            .sizeIn(minHeight = reservedLineHeight)
                            .then(if (fillHeight) Modifier.onSizeChanged { onActiveHeightChanged(it.height) } else Modifier)
                            .wrapContentHeight(Alignment.CenterVertically),
                ) { (line, displayedLineEndTime) ->
                    if (line != null) {
                        val isActive by remember(line, displayedLineEndTime, lyricsPositionState) {
                            derivedStateOf(structuralEqualityPolicy()) { lyricsPositionState.value in line.time..displayedLineEndTime }
                        }
                        ActiveLyricsLineContent(
                            entry = line,
                            isActive = isActive,
                            positionProvider = { lyricsPositionState.value },
                            lineEndTimeMs = displayedLineEndTime,
                            isPlaying = isPlaying,
                            textColor = lyricColor,
                            useFixedTone = false,
                            lyricStyle = style,
                            textMeasurer = rememberTextMeasurer(),
                            maxLines = 2,
                            alignment = alignment,
                            mainLineOnly = hasBackground,
                        )
                    }
                }
            }
            val contextLineContent = @Composable { contextLine: LyricsEntry?, alpha: Float ->
                AnimatedContent(
                    targetState = contextLine,
                    transitionSpec = {
                        (fadeIn(animationSpec = tween(400)) togetherWith fadeOut(animationSpec = tween(400)))
                            .using(null)
                    },
                    contentAlignment = Alignment.Center,
                    label = "contextLyricLineSwitch",
                    modifier = Modifier.fillMaxWidth().sizeIn(minHeight = lineHeight),
                ) { line ->
                    if (line != null) {
                        Text(
                            text = contextLyricsText(line),
                            style = style.copy(fontWeight = FontWeight.Medium),
                            color = lyricColor.copy(alpha = alpha),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            when {
                fillHeight -> {
                    Layout(
                        contents =
                            listOf(
                                lyricsContent,
                                { if (nextSungLine != null) contextLineContent(nextSungLine, 0.5f) },
                                { if (previousSungLine != null) contextLineContent(previousSungLine, 0.35f) },
                            ),
                    ) { (active, next, previous), constraints ->
                        // The artwork reservation needs the full verse, including secondary text.
                        val naturalConstraints = constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Constraints.Infinity)
                        val activeLine = active.single().measure(naturalConstraints)
                        val spacing = ActiveLyricsLineSpacing.roundToPx()
                        var remainingHeight = constraints.maxHeight - activeLine.height
                        val nextLine = next.singleOrNull()?.measure(naturalConstraints)?.takeIf { it.height + spacing <= remainingHeight }
                        remainingHeight -= nextLine?.let { it.height + spacing } ?: 0
                        val previousLine =
                            previous.singleOrNull()?.measure(naturalConstraints)?.takeIf {
                                (next.isEmpty() || nextLine != null) && it.height + spacing <= remainingHeight
                            }
                        val lines = listOfNotNull(previousLine, activeLine, nextLine)
                        val contentHeight = lines.sumOf { it.height } + spacing * (lines.size - 1)
                        val width = constraints.maxWidth
                        val height = contentHeight.coerceIn(constraints.minHeight, constraints.maxHeight)
                        layout(width, height) {
                            var y = 0
                            lines.forEach { line ->
                                line.placeRelative((width - line.width) / 2, y)
                                y += line.height + spacing
                            }
                        }
                    }
                }

                else -> {
                    lyricsContent()
                }
            }
        }
    }
}

private val ActiveLyricsLineSpacing = 4.dp

/** Height of [ActiveLyricsLine] with only its two-line active slot. */
@Composable
internal fun activeLyricsMinHeight(): Dp {
    val lineHeight = MaterialTheme.typography.titleMedium.lineHeight
    return 16.dp + with(LocalDensity.current) { lineHeight.toDp() } * 2
}

/** Measures the content with [space] less height than offered, leaving it for later siblings. */
internal fun Modifier.leaveVerticalSpace(space: Dp): Modifier =
    layout { measurable, constraints ->
        val maxHeight =
            if (constraints.hasBoundedHeight) {
                (constraints.maxHeight - space.roundToPx()).coerceAtLeast(constraints.minHeight)
            } else {
                constraints.maxHeight
            }
        val placeable = measurable.measure(constraints.copy(maxHeight = maxHeight))
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }

@Composable
internal fun vintagePlayerControlsText() =
    VintagePlayerControlsText(
        previous = stringResource(Res.string.previous),
        play = stringResource(Res.string.play),
        pause = stringResource(Res.string.pause),
        next = stringResource(Res.string.next),
    )
