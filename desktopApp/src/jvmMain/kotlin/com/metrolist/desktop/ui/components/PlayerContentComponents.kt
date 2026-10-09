@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.desktop.state.app.AppState
import com.metrolist.desktop.state.app.UiState
import com.metrolist.desktop.state.content.ArtistState
import com.metrolist.desktop.state.content.PlaylistAlbumState
import com.metrolist.desktop.state.playback.ListenTogetherState
import com.metrolist.desktop.state.playback.LyricsState
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cd_playback_position
import com.metrolist.shared.generated.resources.more_options
import com.metrolist.shared.generated.resources.next
import com.metrolist.shared.generated.resources.not_playing
import com.metrolist.shared.generated.resources.pause
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.previous
import com.metrolist.shared.generated.resources.view_album
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.previewAspectRatio
import com.metrolist.shared.playback.automix.visibleAutomixArtwork
import com.metrolist.shared.settings.PlayerBackgroundStyle
import com.metrolist.shared.settings.PlayerThumbnailStyle
import com.metrolist.shared.settings.PlayerType
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.ui.components.DesktopPlayerConnectedButtonGroup
import com.metrolist.shared.ui.components.LiveBadge
import com.metrolist.shared.ui.components.PlayerControlColors
import com.metrolist.shared.ui.components.PlayerGroupToggleButton
import com.metrolist.shared.ui.components.PlayerLikeShareButtons
import com.metrolist.shared.ui.components.PlayerPrimaryControls
import com.metrolist.shared.ui.components.PopupVisibility
import com.metrolist.shared.ui.components.VintagePlayerControls
import com.metrolist.shared.ui.components.VintagePlayerControlsText
import com.metrolist.shared.ui.components.isLikedAsState
import com.metrolist.shared.ui.components.playbackMarquee
import com.metrolist.shared.ui.components.sliders.MetroProgressTransitionState
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.menu.CursorContextMenuState
import com.metrolist.shared.ui.menu.cursorContextMenu
import com.metrolist.shared.ui.menu.rememberCursorContextMenuState
import com.metrolist.shared.ui.navigation.navigationPopupSource
import com.metrolist.shared.ui.player.PlayerArtistLine
import com.metrolist.shared.ui.player.AutomixArtwork
import com.metrolist.shared.ui.player.PlayerArtworkCornerRadius
import com.metrolist.shared.ui.player.PlayerArtworkShape
import com.metrolist.shared.utils.ShareUrls
import com.metrolist.shared.utils.formatDuration
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

/** Dialogs opened from the expanded player, shared by its stacked and two-pane layouts. */
@Stable
class PlayerDialogState {
    var showCast by mutableStateOf(false)
    var showDetails by mutableStateOf(false)
    var showSleep by mutableStateOf(false)
}

@Composable
fun PlayerDialogs(state: PlayerDialogState) {
    // Dialogs draw app surfaces, so take the accent from the app theme even over a dark fullscreen backdrop.
    PlayerControlColors {
        PopupVisibility(visible = state.showCast) {
            DesktopCastDialog(onDismiss = { state.showCast = false })
        }

        PopupVisibility(visible = state.showSleep) {
            SleepTimerDialog(onDismiss = { state.showSleep = false })
        }

        PopupVisibility(visible = state.showDetails) {
            MediaDetailsDialog(
                song = PlayerState.currentTrack,
                onDismiss = { state.showDetails = false },
            )
        }
    }
}

@Composable
internal fun playerContentColor(): Color {
    val color by animateColorAsState(
        targetValue =
            when {
                Settings.shared.playerBackgroundStyle == PlayerBackgroundStyle.SOLID && !usesFullscreenPlayerArtwork() -> {
                    MaterialTheme.colorScheme.onSurface
                }

                !LocalFullscreenArtworkIsStacked.current &&
                    Settings.shared.playerBackgroundStyle == PlayerBackgroundStyle.LIQUID &&
                    MaterialTheme.colorScheme.surface.luminance() >= 0.5f -> {
                    Color.Black
                }

                else -> {
                    Color.White
                }
            },
        label = "PlayerContentTextColor",
    )
    return color
}

internal val LocalFullscreenArtworkTextColor = staticCompositionLocalOf<Color?> { null }
internal val LocalPlayerMetadataPlaced = staticCompositionLocalOf<((LayoutCoordinates) -> Unit)?> { null }
internal val LocalFullscreenArtworkIsStacked = staticCompositionLocalOf { false }

internal fun usesFullscreenPlayerArtwork(): Boolean =
    Settings.shared.playerThumbnailStyle == PlayerThumbnailStyle.FULLSCREEN &&
        !UiState.showLyricsDrawer && !PlayerState.currentArtworkUrl.isNullOrBlank()

internal fun playerArtworkRatio(currentTrack: SongItem?): Float =
    if (PlayerState.animatedCoverUrl != null) 1f else (currentTrack?.previewAspectRatio ?: 1f).coerceAtLeast(1f)

@Composable
fun FullscreenArtwork(
    currentTrack: SongItem?,
    modifier: Modifier = Modifier,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    if (usesFullscreenPlayerArtwork()) {
        Box(modifier, content = overlay)
        return
    }
    val shape = PlayerArtworkShape
    val castState by PlayerState.castManager.state.collectAsState()
    val visibleArtwork =
        remember { PlayerState.automixArtwork.map(::visibleAutomixArtwork).distinctUntilChanged() }
    val automixArtwork by visibleArtwork.collectAsState(initial = visibleAutomixArtwork(PlayerState.automixArtwork.value))
    Box(
        modifier = modifier.desktopPlayerArtwork(currentTrack?.id),
        contentAlignment = Alignment.Center,
    ) {
        var hasAnimatedFrame by remember(PlayerState.animatedCoverUrl) { mutableStateOf(false) }
        AutomixArtwork(
            currentSongId = currentTrack?.id,
            currentUrl = PlayerState.currentArtworkUrl,
            transition = automixArtwork.takeUnless { castState.isConnected },
            nextUrl = null,
            crossfadeProgress = 0f,
            contentDescription = currentTrack?.title,
            cornerRadius = PlayerArtworkCornerRadius,
            contentScale = if (Settings.shared.cropAlbumArt) ContentScale.Crop else ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
            isPlaying = PlayerState.isPlaying,
            normalArtwork = {
                AsyncImage(
                    url = PlayerState.currentArtworkUrl ?: "",
                    artworkPreview = PlayerState.artworkPreview,
                    shape = shape,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .alpha(if (hasAnimatedFrame) 0f else 1f)
                            .clip(shape),
                    contentScale = if (Settings.shared.cropAlbumArt) ContentScale.Crop else ContentScale.Fit,
                )
                AnimatedCover(
                    url = PlayerState.animatedCoverUrl,
                    active = PlayerState.isPlaying && !UiState.videoFullscreenObscuresPlayer,
                    modifier = Modifier.fillMaxSize().clip(shape),
                    contentScale = ContentScale.Crop,
                    onFrameAvailabilityChanged = { hasAnimatedFrame = it },
                )
            },
        )
        Box(Modifier.matchParentSize().clip(shape), content = overlay)
    }
}

@Composable
fun PlayerTrackHeader(
    currentTrack: SongItem?,
    textColor: Color,
    modifier: Modifier = Modifier,
    titleStyle: TextStyle = MaterialTheme.typography.headlineMedium.copy(fontSize = 24.sp, lineHeight = 32.sp),
    artistStyle: TextStyle = MaterialTheme.typography.titleMedium.copy(fontSize = 12.sp, lineHeight = 16.sp),
    actions: (@Composable () -> Unit)? = null,
) {
    val fullscreenTextColor = LocalFullscreenArtworkTextColor.current
    val metadataColor by animateColorAsState(fullscreenTextColor ?: textColor, label = "PlayerMetadataColor")
    val onMetadataPlaced = LocalPlayerMetadataPlaced.current
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f).onGloballyPositioned { onMetadataPlaced?.invoke(it) },
        ) {
            Text(
                currentTrack?.title ?: stringResource(Res.string.not_playing),
                style = titleStyle,
                fontWeight = FontWeight.Bold,
                color = metadataColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clickable(
                            enabled = currentTrack != null,
                            onClickLabel = stringResource(Res.string.view_album),
                        ) {
                            currentTrack?.let { song ->
                                PlayerState.exitExpanded()
                                PlaylistAlbumState.openSongAlbum(song)
                            }
                        }.playbackMarquee(
                            iterations = if (UiState.videoFullscreenObscuresPlayer) 0 else 1,
                            initialDelayMillis = 2000,
                            velocity = 30.dp,
                        ),
            )
            Spacer(Modifier.height(2.dp))
            PlayerArtistLine(
                artists = currentTrack?.artists,
                isExplicit = currentTrack?.isExplicit == true,
                onNavigateToArtist = { id -> ArtistState.fetchArtistData(id) },
                fallbackText = "",
                iterations = 1,
                initialDelayMillis = 2000,
                style = artistStyle,
                color = metadataColor.copy(alpha = if (fullscreenTextColor != null) 1f else 0.8f),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(Modifier.width(16.dp))
        if (actions != null) {
            actions()
        } else {
            PlayerLikeShareButtons(
                isLiked = currentTrack?.let { SongLikeState.isLikedAsState(it.id) } == true,
                onLikeClick = { currentTrack?.let { PlayerState.toggleLike(it) } },
                onShareClick = {
                    currentTrack?.let { track ->
                        AppState.copyToClipboard(ShareUrls.song(track.id))
                    }
                },
                groupHeight = 40.dp,
                buttonWidth = 48.dp,
                iconSize = 20.dp,
            )
        }
    }
}

@Composable
fun PlayerMoreMenu(
    playerMenu: CursorContextMenuState,
    dialogs: PlayerDialogState,
    content: (@Composable () -> Unit)? = null,
) {
    Box {
        if (content != null) {
            content()
        } else {
            val moreDescription = stringResource(Res.string.more_options)
            PlayerGroupToggleButton(
                checked = playerMenu.expanded,
                onCheckedChange = { playerMenu.openAnchored() },
                leading = true,
                trailing = true,
                height = 40.dp,
                modifier =
                    Modifier
                        .width(48.dp)
                        .semantics { contentDescription = moreDescription }
                        .navigationPopupSource(),
            ) {
                Icon(
                    MetrolistIcons.Default.MoreVert,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
            }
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
                dialogs.showDetails = true
            },
            onShowSleepTimerDialog = {
                playerMenu.dismiss()
                dialogs.showSleep = true
            },
        )
    }
}

@Composable
fun PlayerTransportControls(
    buttonHeight: Dp,
    modifier: Modifier = Modifier,
    isPlaying: Boolean = PlayerState.isPlaying,
    showLabels: Boolean = true,
) {
    if (Settings.shared.playerType == PlayerType.CLASSIC) {
        ClassicPlayerTransportControls(isPlaying, buttonHeight, modifier)
    } else if (Settings.shared.playerType == PlayerType.VINTAGE) {
        VintagePlayerControls(
            text =
                VintagePlayerControlsText(
                    previous = stringResource(Res.string.previous),
                    play = stringResource(Res.string.play),
                    pause = stringResource(Res.string.pause),
                    next = stringResource(Res.string.next),
                ),
            isPlaying = isPlaying,
            isLoading = PlayerState.isPlaybackLoading,
            onSkipPrevious =
                if (PlayerState.canSkipPrevious) {
                    { PlayerState.skipPrevious() }
                } else {
                    null
                },
            onTogglePlay = { PlayerState.togglePlay() },
            onSkipNext = { PlayerState.skipNext() },
            sideButtonColor = MaterialTheme.colorScheme.primary,
            buttonSize = 80.dp,
            playButtonSize = 88.dp,
            iconSize = 64.dp,
            playIconSize = 72.dp,
            spacing = 28.dp,
            modifier = modifier,
        )
    } else {
        PlayerPrimaryControls(
            isPlaying = isPlaying,
            isLoading = PlayerState.isPlaybackLoading,
            playText = stringResource(Res.string.play),
            pauseText = stringResource(Res.string.pause),
            onSkipPrevious =
                if (PlayerState.canSkipPrevious) {
                    { PlayerState.skipPrevious() }
                } else {
                    null
                },
            onTogglePlay = { PlayerState.togglePlay() },
            onSkipNext = { PlayerState.skipNext() },
            buttonHeight = buttonHeight,
            showLabels = showLabels,
            sideButtonContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            sideButtonContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            centerButtonContainerColor = MaterialTheme.colorScheme.primary,
            centerButtonContentColor = MaterialTheme.colorScheme.onPrimary,
            useRoundedRect = Settings.shared.useRoundedRectPlayButton,
            modifier = modifier,
        )
    }
}

@Composable
fun PlayerSecondaryButtons(
    dialogs: PlayerDialogState,
    toggleWindowFullscreen: () -> Unit,
    modifier: Modifier = Modifier,
    sectioned: Boolean = true,
) {
    val castConnection =
        remember {
            PlayerState.castManager.state
                .map { it.isConnected }
                .distinctUntilChanged()
        }
    val isCasting by castConnection.collectAsState(PlayerState.castManager.state.value.isConnected)
    val isListenTogetherGuest = ListenTogetherState.isListenTogetherGuest()
    val isClassic = Settings.shared.playerType == PlayerType.CLASSIC
    DesktopPlayerConnectedButtonGroup(
        modifier = modifier,
        sectioned = sectioned && !isClassic,
        touchTarget = 40.dp,
        onShuffleClick = if (!isListenTogetherGuest) ({ PlayerState.toggleShuffle() }) else null,
        isShuffled = PlayerState.shuffleEnabled,
        onRepeatClick = if (!isListenTogetherGuest && !isClassic) ({ PlayerState.cycleRepeatMode() }) else null,
        repeatMode = PlayerState.repeatMode,
        volume = PlayerState.volume,
        onVolumeChange = { PlayerState.setVolumeLevel(it) },
        onQueueClick = if (!isClassic) UiState::togglePersistentPlayerDrawer else null,
        onLyricsClick =
            {
                LyricsState.toggleLyricsDrawer()
            }.takeUnless { isClassic },
        isLyricsActive = UiState.showLyricsDrawer,
        isQueueActive = UiState.showPersistentPlayerDrawer,
        onVideoClick =
            if (shouldShowVideoButton()) {
                PlayerState::toggleFullscreenVideo
            } else {
                null
            },
        isVideoActive = false,
        onSubtitleClick =
            if (PlayerState.isVideoActive) {
                {
                    PlayerState.isSubtitleActive = !PlayerState.isSubtitleActive
                }
            } else {
                null
            },
        isSubtitleActive = PlayerState.isSubtitleActive,
        onCastClick = if (!isListenTogetherGuest) ({ dialogs.showCast = true }) else null,
        isCasting = isCasting,
        onFullscreenClick = toggleWindowFullscreen,
        isFullscreen = PlayerState.isFullscreen || UiState.isNativeFullscreen,
    )
}

/** Stacked artwork-over-controls layout for narrow windows. */
@Composable
fun PlayerCoreContent(
    currentTrack: SongItem?,
    availableHeight: Dp,
    scale: Float,
    toggleWindowFullscreen: () -> Unit,
) {
    val playerMenu = rememberCursorContextMenuState()
    val dialogs = remember { PlayerDialogState() }
    val isListenTogetherGuest = ListenTogetherState.isListenTogetherGuest()
    val isClassic = Settings.shared.playerType == PlayerType.CLASSIC
    val artworkRatio = playerArtworkRatio(currentTrack)

    var targetArtworkHeight by remember { mutableStateOf<Dp?>(null) }
    val animatedArtworkHeight =
        targetArtworkHeight?.let { height ->
            animateDpAsState(
                targetValue = height,
                animationSpec = tween(400, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)),
                label = "animatedArtworkSize",
            )
        }

    val content = @Composable {
        FullscreenArtwork(currentTrack)

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier =
                Modifier
                    .widthIn(max = (650.dp * scale).coerceAtLeast(if (isClassic) 320.dp else 0.dp))
                    .fillMaxWidth(),
        ) {
            ActiveLyricsLine(modifier = Modifier.fillMaxWidth().padding(top = 8.dp))

            Spacer(Modifier.height((if (isClassic) 24.dp else 54.dp) * scale))

            val textColor = playerContentColor()
            PlayerTrackHeader(
                currentTrack,
                textColor,
                actions =
                    if (isClassic && !isListenTogetherGuest) {
                        { ClassicPlayerHeaderActions(playerMenu, dialogs) }
                    } else {
                        null
                    },
            )

            Spacer(Modifier.height(8.dp * scale))

            PlayerProgressSection()

            if (!isListenTogetherGuest) {
                Spacer(Modifier.height(14.dp * scale))

                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    PlayerTransportControls(
                        buttonHeight = (65.dp * scale).coerceAtLeast(52.dp),
                        modifier =
                            if (isClassic) {
                                Modifier.fillMaxWidth()
                            } else {
                                Modifier.width(298.dp * scale.coerceAtLeast(0.8f))
                            },
                    )
                }
            }

            Spacer(Modifier.height((if (isClassic) 20.dp else 42.dp) * scale))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayerSecondaryButtons(dialogs, toggleWindowFullscreen, Modifier.weight(1f))
                if (!isClassic || isListenTogetherGuest) PlayerMoreMenu(playerMenu, dialogs)
            }
            if (isClassic) ClassicPlayerBottomBar(dialogs)
        }
    }
    Layout(
        content = content,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .cursorContextMenu(playerMenu),
    ) { measurables, constraints ->
        val controls = measurables[1].measure(constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Constraints.Infinity))
        val targetArtworkSize =
            fullscreenArtworkSize(
                constraints.maxWidth,
                availableHeight.roundToPx(),
                controls.height,
                artworkRatio,
                (556.dp * scale).roundToPx(),
            )
        targetArtworkHeight = targetArtworkSize.height.takeIf { it > 0 }?.toDp()
        val artworkSize =
            fullscreenArtworkSize(
                constraints.maxWidth,
                availableHeight.roundToPx(),
                controls.height,
                artworkRatio,
                animatedArtworkHeight?.value?.roundToPx() ?: targetArtworkSize.height,
            )
        val artwork = measurables[0].measure(Constraints.fixed(artworkSize.width, artworkSize.height))
        layout(constraints.maxWidth, artwork.height + controls.height) {
            artwork.placeRelative((constraints.maxWidth - artwork.width) / 2, 0)
            controls.placeRelative((constraints.maxWidth - controls.width) / 2, artwork.height)
        }
    }
    PlayerDialogs(dialogs)
}

@Composable
fun PlayerProgressSection() {
    val bufferedPosition = PlayerState.playbackBufferedPosition.collectAsSecondsState()
    val duration by PlayerState.playbackDuration.collectAsState()
    val isPlaying = PlayerState.isPlaying
    val isListenTogetherGuest = ListenTogetherState.isListenTogetherGuest()
    val playbackPositionDescription = stringResource(Res.string.cd_playback_position)

    val isLive = playerIsLiveStream()
    var sliderWidthPx by remember { mutableIntStateOf(0) }
    val smoothPosition = rememberPlayerProgressPosition(duration, sliderWidthPx, isLive)
    // Read the initial slider value without subscribing this row to position samples.
    val sampledProgress = if (duration > 0L) PlayerState.playbackPosition.value.toFloat() / duration else 0f
    val maxProgress = if (PlayerState.isCrossfading) 0.995f else 1f

    val isDragging = remember { mutableStateOf(false) }
    var pendingSeekTargetMs by remember { mutableStateOf<Long?>(null) }
    var dragStartPosMs by remember { mutableLongStateOf(-1L) }
    val sliderValue = remember { mutableFloatStateOf(0f) }

    LaunchedEffect(pendingSeekTargetMs) {
        val targetMs = pendingSeekTargetMs ?: return@LaunchedEffect
        val timeout =
            launch {
                delay(1200.milliseconds)
                pendingSeekTargetMs = null
            }
        try {
            PlayerState.playbackPosition.collect { sample ->
                if (!isDragging.value && sample != dragStartPosMs && abs(sample - targetMs) < 2000L) {
                    pendingSeekTargetMs = null
                }
            }
        } finally {
            timeout.cancel()
        }
    }

    val isSolid = Settings.shared.playerBackgroundStyle == PlayerBackgroundStyle.SOLID && !usesFullscreenPlayerArtwork()
    val fullscreenTextColor = LocalFullscreenArtworkTextColor.current
    val textSecondaryColor by animateColorAsState(
        targetValue =
            when {
                fullscreenTextColor != null -> fullscreenTextColor

                isSolid -> MaterialTheme.colorScheme.onSurfaceVariant

                !LocalFullscreenArtworkIsStacked.current &&
                    Settings.shared.playerBackgroundStyle == PlayerBackgroundStyle.LIQUID &&
                    MaterialTheme.colorScheme.surface.luminance() >= 0.5f -> Color.Black.copy(alpha = 0.7f)

                else -> Color.White.copy(alpha = 0.7f)
            },
        label = "PlayerProgressDurationColor",
    )

    val canSeek = !isListenTogetherGuest && !isLive
    val metroTransitionState = remember { MetroProgressTransitionState() }
    val currentOccurrenceId = PlayerState.currentTrackOccurrenceId

    Column(
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (isLive) {
            val position = rememberPlaybackSecondPosition()
            LiveProgressBar(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary,
                songId = currentOccurrenceId,
                metroTransitionState = metroTransitionState,
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LiveBadge()
                PlayerProgressTime(
                    positionProvider = { position.value },
                    style = MaterialTheme.typography.bodySmall,
                    color = textSecondaryColor,
                )
            }
        } else {
            val displayPosition = {
                when {
                    isDragging.value || pendingSeekTargetMs != null -> (sliderValue.floatValue * duration).toLong()
                    else -> smoothPosition.longValue
                }
            }
            PlayerSlider(
                songId = currentOccurrenceId,
                metroTransitionState = metroTransitionState,
                value = sampledProgress.coerceIn(0f, maxProgress),
                valueProvider = {
                    when {
                        isDragging.value || pendingSeekTargetMs != null -> sliderValue.floatValue
                        duration > 0L -> (smoothPosition.longValue.toFloat() / duration.toFloat()).coerceIn(0f, maxProgress)
                        else -> 0f
                    }
                },
                onValueChange = {
                    if (canSeek) {
                        if (!isDragging.value) {
                            isDragging.value = true
                            dragStartPosMs = PlayerState.playbackPosition.value
                        }
                        pendingSeekTargetMs = null
                        sliderValue.floatValue = it
                    }
                },
                onValueChangeFinished = {
                    if (canSeek) {
                        val targetMs = (sliderValue.floatValue * duration).toLong()
                        PlayerState.seekTo(sliderValue.floatValue)
                        isDragging.value = false
                        pendingSeekTargetMs = targetMs
                    }
                },
                style = Settings.shared.sliderStyle,
                isPlaying = isPlaying,
                color = MaterialTheme.colorScheme.primary,
                bufferedValueProvider = {
                    if (duration > 0L) {
                        (bufferedPosition.value.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                },
                enabled = canSeek,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .onSizeChanged { sliderWidthPx = it.width }
                        .semantics {
                            contentDescription = playbackPositionDescription
                        },
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayerProgressTime(
                    positionProvider = displayPosition,
                    style = MaterialTheme.typography.bodySmall,
                    color = textSecondaryColor,
                )
                Text(formatDuration(duration), style = MaterialTheme.typography.bodySmall, color = textSecondaryColor)
            }
        }
    }
}
