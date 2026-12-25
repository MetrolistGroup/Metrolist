@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.desktop.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutBoundsHolder
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.metrolist.desktop.state.app.AppState
import com.metrolist.desktop.state.app.UiState
import com.metrolist.desktop.state.content.ArtistState
import com.metrolist.desktop.state.content.PlaylistAlbumState
import com.metrolist.desktop.state.playback.ListenTogetherState
import com.metrolist.desktop.state.playback.LyricsState
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cast
import com.metrolist.shared.generated.resources.cd_playback_position
import com.metrolist.shared.generated.resources.exit_fullscreen
import com.metrolist.shared.generated.resources.fullscreen
import com.metrolist.shared.generated.resources.integration_off
import com.metrolist.shared.generated.resources.integration_on
import com.metrolist.shared.generated.resources.menu_repeat_all
import com.metrolist.shared.generated.resources.menu_repeat_off
import com.metrolist.shared.generated.resources.menu_repeat_one
import com.metrolist.shared.generated.resources.menu_shuffle_off
import com.metrolist.shared.generated.resources.menu_shuffle_on
import com.metrolist.shared.generated.resources.more_options
import com.metrolist.shared.generated.resources.next
import com.metrolist.shared.generated.resources.not_playing
import com.metrolist.shared.generated.resources.pause
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.previous
import com.metrolist.shared.generated.resources.repeat
import com.metrolist.shared.generated.resources.shuffle
import com.metrolist.shared.generated.resources.subtitles
import com.metrolist.shared.generated.resources.video_viewer
import com.metrolist.shared.generated.resources.view_album
import com.metrolist.shared.model.RepeatMode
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
import com.metrolist.shared.ui.components.LocalPlayerControlAlpha
import com.metrolist.shared.ui.components.PlayerControlColors
import com.metrolist.shared.ui.components.PlayerGroupToggleButton
import com.metrolist.shared.ui.components.PlayerLikeShareButtons
import com.metrolist.shared.ui.components.PlayerMenuAction
import com.metrolist.shared.ui.components.PlayerPrimaryControls
import com.metrolist.shared.ui.components.PopupVisibility
import com.metrolist.shared.ui.components.VintagePlayerControls
import com.metrolist.shared.ui.components.VintagePlayerControlsText
import com.metrolist.shared.ui.components.isLikedAsState
import com.metrolist.shared.ui.components.playbackMarquee
import com.metrolist.shared.ui.components.playerControlAlpha
import com.metrolist.shared.ui.components.playerControlBlend
import com.metrolist.shared.ui.components.sliders.MetroProgressTransitionState
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.menu.CursorContextMenuState
import com.metrolist.shared.ui.menu.cursorContextMenu
import com.metrolist.shared.ui.navigation.navigationPopupSource
import com.metrolist.shared.ui.player.AutomixArtwork
import com.metrolist.shared.ui.player.AutomixTime
import com.metrolist.shared.ui.player.PlayerArtistLine
import com.metrolist.shared.ui.player.PlayerArtworkCornerRadius
import com.metrolist.shared.ui.player.PlayerArtworkShape
import com.metrolist.shared.ui.player.automixTitle
import com.metrolist.shared.ui.player.rememberArtworkOverlay
import com.metrolist.shared.ui.player.rememberAutomixSong
import com.metrolist.shared.utils.ShareUrls
import com.metrolist.shared.utils.formatDuration
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

/** Dialogs opened from the player bar and expanded player. */
@Stable
class PlayerDialogState {
    var showCast by mutableStateOf(false)
    var showDetails by mutableStateOf(false)
    var showSleep by mutableStateOf(false)
    val menu = CursorContextMenuState()
    var menuSong by mutableStateOf<SongItem?>(null)
    var detailsSong by mutableStateOf<SongItem?>(null)
    private var closingSong: SongItem? = null
    val menuTrack get() = (if (menu.expanded) menuSong else closingSong) ?: PlayerState.currentTrack

    fun openTitleMenu(incoming: SongItem?) {
        menuSong = incoming
        menu.openAnchored()
    }

    fun dismissMenu() {
        // Keep the same header until the popup finishes its exit.
        if (menu.expanded) closingSong = menuSong
        menu.dismiss()
        menuSong = null
    }
}

// The player owns one context menu. Only a press on its metadata should override its playing track.
@OptIn(ExperimentalComposeUiApi::class)
internal fun Modifier.playerTitleMenu(
    incoming: SongItem?,
    dialogs: PlayerDialogState,
): Modifier {
    if (incoming == null) return this
    return onPointerEvent(PointerEventType.Press, PointerEventPass.Initial) {
        if (it.buttons.isSecondaryPressed) dialogs.menuSong = incoming
    }.onKeyEvent {
        if (it.type == KeyEventType.KeyDown && (it.key == Key.Menu || (it.key == Key.F10 && it.isShiftPressed))) {
            dialogs.openTitleMenu(incoming)
            true
        } else {
            false
        }
    }
}

@Composable
fun PlayerDialogs(state: PlayerDialogState) {
    PopupVisibility(visible = state.showCast) {
        DesktopCastDialog(onDismiss = { state.showCast = false })
    }

    PopupVisibility(visible = state.showSleep) {
        SleepTimerDialog(onDismiss = { state.showSleep = false })
    }

    PopupVisibility(visible = state.showDetails) {
        MediaDetailsDialog(
            song = state.detailsSong ?: PlayerState.currentTrack,
            onDismiss = { state.showDetails = false },
        )
    }
}

@Composable
internal fun playerContentColor(): Color {
    val color by animateColorAsState(
        targetValue =
            when {
                Settings.shared.playerBackgroundStyle == PlayerBackgroundStyle.SOLID && !LocalFullscreenArtworkIsStacked.current -> {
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

internal fun hasFullscreenPlayerArtwork(): Boolean =
    Settings.shared.playerThumbnailStyle == PlayerThumbnailStyle.FULLSCREEN && !PlayerState.currentArtworkUrl.isNullOrBlank()

internal fun playerArtworkRatio(currentTrack: SongItem?): Float =
    if (PlayerState.animatedCoverUrl != null) 1f else (currentTrack?.previewAspectRatio ?: 1f).coerceAtLeast(1f)

@Composable
internal fun playerIsCasting(): Boolean {
    val connection =
        remember {
            PlayerState.castManager.state
                .map { it.isConnected }
                .distinctUntilChanged()
        }
    return connection.collectAsState(PlayerState.castManager.state.value.isConnected).value
}

@Composable
internal fun rememberDesktopAutomixSong(): SongItem? {
    val incoming = rememberAutomixSong(PlayerState.automixArtwork, PlayerState.currentTrack?.id, enabled = true) ?: return null
    return if (playerIsCasting()) null else incoming
}

@Composable
internal fun Modifier.desktopAutomixTitle(active: Boolean): Modifier = automixTitle(active && LocalWindowInfo.current.isWindowFocused)

@Composable
fun FullscreenArtwork(
    currentSongId: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    shape: Shape = PlayerArtworkShape,
    visible: Boolean,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    if (!visible) {
        Box(modifier, content = overlay)
        return
    }
    Box(
        modifier = modifier.desktopPlayerArtwork(currentSongId),
        contentAlignment = Alignment.Center,
    ) {
        val visibleArtwork = remember { PlayerState.automixArtwork.map(::visibleAutomixArtwork).distinctUntilChanged() }
        val automixArtwork by visibleArtwork.collectAsState(initial = visibleAutomixArtwork(PlayerState.automixArtwork.value))
        val isCasting = automixArtwork != null && playerIsCasting()
        val motion = if (automixArtwork != null && Settings.shared.enableAnimatedCovers) rememberDesktopArtworkMotion() else null
        val incomingCanvas = rememberIncomingCanvas(motion)
        val animatedCoverUrl = PlayerState.animatedCoverUrl
        var hasAnimatedFrame by remember(animatedCoverUrl) { mutableStateOf(false) }
        val video =
            if (animatedCoverUrl != null || incomingCanvas != null) {
                rememberArtworkOverlay(motion, currentSongId) { preview, videoModifier ->
                    val url = (if (preview) incomingCanvas else animatedCoverUrl) ?: return@rememberArtworkOverlay
                    AnimatedCover(
                        playerCanvas = true,
                        url = url,
                        active = PlayerState.isPlaying && !UiState.videoFullscreenObscuresPlayer,
                        modifier = videoModifier,
                        contentScale = ContentScale.Crop,
                        onFrameAvailabilityChanged = { if (!preview) hasAnimatedFrame = it },
                    )
                }
            } else {
                null
            }
        AutomixArtwork(
            currentSongId = currentSongId,
            currentUrl = PlayerState.currentArtworkUrl,
            transition = automixArtwork.takeUnless { isCasting },
            video = video,
            contentDescription = contentDescription,
            cornerRadius = PlayerArtworkCornerRadius,
            modifier = Modifier.fillMaxSize(),
        ) { normal ->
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
            if (normal) video?.invoke(currentSongId, Modifier.fillMaxSize().clip(shape))
            Box(Modifier.fillMaxSize().clip(shape), content = overlay)
        }
    }
}

// The title keeps scrolling while any part of it shows (the check needs more than this fraction), so it only stops once
// scrolled fully out of view.
private const val TITLE_MIN_FRACTION_VISIBLE = 0f

@Composable
fun PlayerTrackHeader(
    currentTrack: SongItem?,
    textColor: Color,
    modifier: Modifier = Modifier,
    titleStyle: TextStyle = MaterialTheme.typography.headlineMedium.copy(fontSize = 24.sp, lineHeight = 32.sp),
    artistStyle: TextStyle = MaterialTheme.typography.titleMedium.copy(fontSize = 12.sp, lineHeight = 16.sp),
    actions: (@Composable () -> Unit)? = null,
    titleModifier: Modifier = Modifier,
    titleViewport: LayoutBoundsHolder? = null,
) {
    // The stacked layout scrolls the title out of view for the lyrics, where the repeating marquee would keep repainting it.
    var titleVisible by remember { mutableStateOf(false) }
    val fullscreenTextColor = LocalFullscreenArtworkTextColor.current
    val metadataColor by animateColorAsState(fullscreenTextColor ?: textColor, label = "PlayerMetadataColor")
    val onMetadataPlaced = LocalPlayerMetadataPlaced.current
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f).onGloballyPositioned { onMetadataPlaced?.invoke(it) }.playerControlAlpha(),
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
                    titleModifier
                        .fillMaxWidth()
                        .onVisibilityChanged(
                            minFractionVisible = TITLE_MIN_FRACTION_VISIBLE,
                            viewportBounds = titleViewport,
                        ) { titleVisible = it }
                        .openAlbumOnClick(currentTrack)
                        .playbackMarquee(
                            iterations = if (titleVisible && !UiState.videoFullscreenObscuresPlayer) Int.MAX_VALUE else 0,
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
            TrackLikeShareButtons(currentTrack)
        }
    }
}

/** Large title block for the wide player. */
@Composable
private fun PlayerDisplayHeader(
    currentTrack: SongItem?,
    textColor: Color,
    scale: Float,
    buttonHeight: Dp,
    actions: (@Composable () -> Unit)?,
    modifier: Modifier,
    titleModifier: Modifier,
    titleViewport: LayoutBoundsHolder?,
) {
    var titleVisible by remember { mutableStateOf(false) }
    val titleStyle = MaterialTheme.typography.displayLargeEmphasized
    val artistStyle = MaterialTheme.typography.headlineSmall
    val artistScale = scale.coerceIn(0.75f, 1.5f)
    val onMetadataPlaced = LocalPlayerMetadataPlaced.current
    Column(modifier.fillMaxWidth().onGloballyPositioned { onMetadataPlaced?.invoke(it) }) {
        Text(
            currentTrack?.title ?: stringResource(Res.string.not_playing),
            style =
                titleStyle.copy(
                    fontSize = maxOf(titleStyle.fontSize.value * scale, MaterialTheme.typography.titleLarge.fontSize.value).sp,
                    lineHeight = 1.2.em,
                ),
            fontWeight = FontWeight.Bold,
            color = textColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier =
                titleModifier
                    .playerControlAlpha()
                    .fillMaxWidth()
                    .onVisibilityChanged(
                        minFractionVisible = TITLE_MIN_FRACTION_VISIBLE,
                        viewportBounds = titleViewport,
                    ) { titleVisible = it }
                    .openAlbumOnClick(currentTrack)
                    .playbackMarquee(
                        iterations = if (titleVisible && !UiState.videoFullscreenObscuresPlayer) Int.MAX_VALUE else 0,
                        initialDelayMillis = 2000,
                        // Larger text needs more speed to scroll by in a similar time.
                        velocity = (60.dp * scale).coerceAtLeast(30.dp),
                    ),
        )
        Spacer(Modifier.height(12.dp * scale))
        Row(verticalAlignment = Alignment.CenterVertically) {
            PlayerArtistLine(
                artists = currentTrack?.artists,
                isExplicit = currentTrack?.isExplicit == true,
                onNavigateToArtist = { id -> ArtistState.fetchArtistData(id) },
                fallbackText = "",
                iterations = 1,
                initialDelayMillis = 2000,
                style = artistStyle.copy(fontSize = artistStyle.fontSize * artistScale, lineHeight = artistStyle.lineHeight * artistScale),
                color = textColor.copy(alpha = 0.8f),
                modifier = Modifier.weight(1f).playerControlAlpha(),
            )
            Spacer(Modifier.width(16.dp))
            if (actions != null) {
                actions()
            } else {
                TrackLikeShareButtons(currentTrack, height = buttonHeight)
            }
        }
    }
}

@Composable
private fun TrackLikeShareButtons(
    currentTrack: SongItem?,
    height: Dp = 40.dp,
) {
    PlayerLikeShareButtons(
        isLiked = currentTrack?.let { SongLikeState.isLikedAsState(it.id) } == true,
        onLikeClick = { currentTrack?.let { PlayerState.toggleLike(it) } },
        onShareClick = {
            currentTrack?.let { track ->
                AppState.copyToClipboard(ShareUrls.song(track.id))
            }
        },
        groupHeight = height,
        buttonWidth = height + 8.dp,
        iconSize = height * BUTTON_ICON_RATIO,
    )
}

@Composable
private fun Modifier.openAlbumOnClick(currentTrack: SongItem?): Modifier =
    clickable(
        enabled = currentTrack != null,
        onClickLabel = stringResource(Res.string.view_album),
    ) {
        currentTrack?.let { song ->
            PlayerState.exitExpanded()
            PlaylistAlbumState.openSongAlbum(song)
        }
    }

/** Icon size of the like, share and menu buttons as a share of their height, the same as in [DesktopPlayerConnectedButtonGroup]. */
private const val BUTTON_ICON_RATIO = 0.6f

/** Grows with the player, but only until the nine buttons of the bottom row still fit [controlsWidth]. */
private fun wideButtonHeight(
    scale: Float,
    controlsWidth: Dp,
): Dp = minOf(56.dp * scale, (controlsWidth - 24.dp) / 9 - 8.dp).coerceIn(40.dp, 72.dp)

@Composable
fun PlayerMoreMenu(
    dialogs: PlayerDialogState,
    height: Dp = 40.dp,
    overflowActions: List<PlayerMenuAction> = emptyList(),
    content: (@Composable () -> Unit)? = null,
) {
    val playerMenu = dialogs.menu
    val menuTrack = dialogs.menuTrack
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
                height = height,
                modifier =
                    Modifier
                        .width(height + 8.dp)
                        .semantics { contentDescription = moreDescription }
                        .navigationPopupSource()
                        .playerControlBlend(),
            ) {
                Icon(
                    MetrolistIcons.Default.MoreVert,
                    contentDescription = null,
                    modifier = Modifier.size(height * BUTTON_ICON_RATIO),
                )
            }
        }

        PlayerMenuPanel(
            expanded = playerMenu.expanded,
            offset = playerMenu.offset,
            currentTrack = menuTrack,
            onDismiss = dialogs::dismissMenu,
            onShowAddToPlaylistDialog = {
                menuTrack?.let { PlayerState.showAddToPlaylistSong = it }
            },
            onShowDetailsDialog = {
                dialogs.detailsSong = dialogs.menuSong
                dialogs.showDetails = true
            },
            onShowSleepTimerDialog = {
                dialogs.dismissMenu()
                dialogs.showSleep = true
            },
            overflowActions = overflowActions,
        )
    }
}

@Composable
fun PlayerTransportControls(
    buttonHeight: Dp,
    likeTrack: SongItem?,
    modifier: Modifier = Modifier,
    isPlaying: Boolean = PlayerState.isPlaying,
    showLabels: Boolean = true,
    iconSize: Dp = 24.dp,
    labelStyle: TextStyle = MaterialTheme.typography.titleLarge,
) {
    if (Settings.shared.playerType == PlayerType.CLASSIC) {
        ClassicPlayerTransportControls(isPlaying, buttonHeight, modifier.playerControlAlpha(), track = likeTrack)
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
            modifier = modifier.playerControlAlpha(),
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
            iconSize = iconSize,
            labelStyle = labelStyle,
            modifier = modifier,
        )
    }
}

/** Buttons of the secondary row that move to the player menu when the row is too narrow, the last ones first. */
private enum class SecondaryAction { SHUFFLE, REPEAT, CAST, VIDEO, SUBTITLES, FULLSCREEN }

/** The [SecondaryAction]s that do not fit [width] next to the queue, lyrics and volume buttons and a gap between the two sections. */
@Composable
private fun secondaryOverflow(
    width: Dp,
    buttonHeight: Dp,
): List<SecondaryAction> {
    val isGuest = ListenTogetherState.isListenTogetherGuest()
    val isClassic = Settings.shared.playerType == PlayerType.CLASSIC
    val fixedButtons = if (isClassic) 1 else 3
    val actions =
        listOfNotNull(
            SecondaryAction.SHUFFLE.takeIf { !isGuest },
            SecondaryAction.REPEAT.takeIf { !isGuest && !isClassic },
            SecondaryAction.CAST.takeIf { !isGuest && Settings.shared.isPlayerCastButtonVisible },
            SecondaryAction.VIDEO.takeIf { shouldShowVideoButton() && Settings.shared.showPlayerVideoButton },
            SecondaryAction.SUBTITLES.takeIf { PlayerState.isVideoActive },
            SecondaryAction.FULLSCREEN,
        )
    val slot = buttonHeight + 8.dp + ButtonGroupDefaults.ConnectedSpaceBetween
    val sectionGap = 12.dp
    val visible = ((width - sectionGap) / slot).toInt() - fixedButtons
    return actions.drop(visible.coerceAtLeast(0))
}

@Composable
private fun SecondaryAction.menuAction(
    dialogs: PlayerDialogState,
    toggleWindowFullscreen: () -> Unit,
    onDismiss: () -> Unit,
): PlayerMenuAction {
    val icon: ImageVector
    val label: StringResource
    var state: StringResource? = null
    val action: () -> Unit
    when (this) {
        SecondaryAction.SHUFFLE -> {
            icon = MetrolistIcons.Rounded.Shuffle
            label = Res.string.shuffle
            state = if (PlayerState.shuffleEnabled) Res.string.menu_shuffle_on else Res.string.menu_shuffle_off
            action = PlayerState::toggleShuffle
        }

        SecondaryAction.REPEAT -> {
            val repeatMode = PlayerState.repeatMode
            icon = if (repeatMode == RepeatMode.ONE) MetrolistIcons.Rounded.RepeatOne else MetrolistIcons.Rounded.Repeat
            label = Res.string.repeat
            state =
                when (repeatMode) {
                    RepeatMode.OFF -> Res.string.menu_repeat_off
                    RepeatMode.ONE -> Res.string.menu_repeat_one
                    RepeatMode.ALL -> Res.string.menu_repeat_all
                }
            action = PlayerState::cycleRepeatMode
        }

        SecondaryAction.CAST -> {
            icon = MetrolistIcons.Outlined.Cast
            label = Res.string.cast
            action = { dialogs.showCast = true }
        }

        SecondaryAction.VIDEO -> {
            icon = MetrolistIcons.Filled.Movie
            label = Res.string.video_viewer
            action = PlayerState::toggleFullscreenVideo
        }

        SecondaryAction.SUBTITLES -> {
            icon = MetrolistIcons.Default.ClosedCaption
            label = Res.string.subtitles
            state = if (PlayerState.isSubtitleActive) Res.string.integration_on else Res.string.integration_off
            action = { PlayerState.isSubtitleActive = !PlayerState.isSubtitleActive }
        }

        SecondaryAction.FULLSCREEN -> {
            val isFullscreen = PlayerState.isFullscreen || UiState.isNativeFullscreen
            icon = if (isFullscreen) MetrolistIcons.Outlined.FullscreenExit else MetrolistIcons.Outlined.Fullscreen
            label = if (isFullscreen) Res.string.exit_fullscreen else Res.string.fullscreen
            action = toggleWindowFullscreen
        }
    }
    return PlayerMenuAction(icon, stringResource(label), description = state?.let { stringResource(it) }) {
        onDismiss()
        action()
    }
}

@Composable
private fun PlayerSecondaryButtons(
    dialogs: PlayerDialogState,
    toggleWindowFullscreen: () -> Unit,
    buttonHeight: Dp,
    overflow: List<SecondaryAction>,
    modifier: Modifier = Modifier,
) {
    val isCasting = playerIsCasting()
    val isListenTogetherGuest = ListenTogetherState.isListenTogetherGuest()
    val isClassic = Settings.shared.playerType == PlayerType.CLASSIC
    DesktopPlayerConnectedButtonGroup(
        modifier = modifier,
        sectioned = !isClassic,
        touchTarget = buttonHeight,
        onShuffleClick =
            if (!isListenTogetherGuest && SecondaryAction.SHUFFLE !in overflow) ({ PlayerState.toggleShuffle() }) else null,
        isShuffled = PlayerState.shuffleEnabled,
        onRepeatClick =
            if (!isListenTogetherGuest && !isClassic && SecondaryAction.REPEAT !in overflow) {
                { PlayerState.cycleRepeatMode() }
            } else {
                null
            },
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
            if (shouldShowVideoButton() && SecondaryAction.VIDEO !in overflow) {
                PlayerState::toggleFullscreenVideo
            } else {
                null
            },
        isVideoActive = false,
        onSubtitleClick =
            if (PlayerState.isVideoActive && SecondaryAction.SUBTITLES !in overflow) {
                {
                    PlayerState.isSubtitleActive = !PlayerState.isSubtitleActive
                }
            } else {
                null
            },
        isSubtitleActive = PlayerState.isSubtitleActive,
        onCastClick = if (!isListenTogetherGuest && SecondaryAction.CAST !in overflow) ({ dialogs.showCast = true }) else null,
        isCasting = isCasting,
        onFullscreenClick = toggleWindowFullscreen.takeIf { SecondaryAction.FULLSCREEN !in overflow },
        isFullscreen = PlayerState.isFullscreen || UiState.isNativeFullscreen,
    )
}

/**
 * The artwork and its controls. [sideBySideFraction] moves them from artwork over controls at 0 to artwork beside
 * controls at 1, where the layout fills [availableHeight]. The artwork glides between the two, and the controls fade out
 * and back in at their new place.
 *
 * With [bleedsArtwork] the caller draws a full-height cover instead. The controls then move from beside it at 1 to over its
 * faded end at 0. [lyrics] take the place of the artwork while it is stacked over the controls.
 */
@Composable
fun PlayerCoreContent(
    currentTrack: SongItem?,
    availableHeight: Dp,
    scale: Float,
    sideBySideFraction: Float = 0f,
    bleedsArtwork: Boolean = false,
    toggleWindowFullscreen: () -> Unit,
    lyrics: (@Composable () -> Unit)? = null,
    // The scrolling area that can hide the title; null means the window.
    titleViewport: LayoutBoundsHolder? = null,
) {
    val dialogs = remember { PlayerDialogState() }
    val incoming = rememberDesktopAutomixSong()
    val shownTrack = incoming ?: currentTrack
    val isListenTogetherGuest = ListenTogetherState.isListenTogetherGuest()
    val isClassic = Settings.shared.playerType == PlayerType.CLASSIC
    val artworkRatio = playerArtworkRatio(currentTrack)

    var targetArtworkHeight by remember { mutableStateOf<Dp?>(null) }
    val animatedArtworkHeight =
        targetArtworkHeight?.let { height ->
            animateDpAsState(
                targetValue = height,
                // The layout transition already moves the artwork, so a second animation would lag behind it.
                animationSpec = if (sideBySideFraction > 0f) snap() else tween(400, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)),
                label = "animatedArtworkSize",
            )
        }

    BoxWithConstraints(Modifier.fillMaxWidth().cursorContextMenu(dialogs.menu)) {
        val availableWidth = maxWidth
        val sideScale = sideBySidePlayerScale(availableWidth, availableHeight)
        val bleedingWidth = bleedingArtworkWidth(availableWidth, availableHeight).takeIf { bleedsArtwork }
        val overlay = bleedingWidth?.let { artworkOverlayBounds(it, sideScale) }
        val bounds =
            with(LocalDensity.current) {
                sideBySidePlayerBounds(
                    availableWidth = availableWidth,
                    availableHeight = availableHeight,
                    aspectRatio = artworkRatio,
                    scale = sideScale,
                    bleedingWidth = bleedingWidth,
                )
            }

        val sideBySide = sideBySideFraction >= 0.5f
        // The wide controls also overlay the full-height cover, where they are smaller to leave more of it visible.
        val wideControls = sideBySide || overlay != null
        val wideScale = if (sideBySide) sideScale else sideScale * 0.62f
        val stackedMaxWidth = (availableWidth - 48.dp).coerceAtLeast(0.dp)
        val controlsWidth =
            when {
                sideBySide -> with(LocalDensity.current) { bounds.controlsWidth.toDp() }
                overlay != null -> overlay.controlsWidth
                else -> minOf(stackedMaxWidth, (650.dp * scale).coerceAtLeast(if (isClassic) 320.dp else 0.dp))
            }
        val buttonHeight = if (wideControls) wideButtonHeight(wideScale, controlsWidth) else 40.dp
        val showsMoreButton = !isClassic || isListenTogetherGuest
        val overflow =
            secondaryOverflow(
                width = if (showsMoreButton) controlsWidth - buttonHeight - 16.dp else controlsWidth,
                buttonHeight = buttonHeight,
            )
        val overflowActions = overflow.map { it.menuAction(dialogs, toggleWindowFullscreen, dialogs::dismissMenu) }
        // A short window has no room for artwork, but the lyrics in its place still need some.
        val minLyricsHeight by animateDpAsState(if (lyrics != null) 200.dp else 0.dp)
        val controlsAlpha = rememberUpdatedState(abs(2f * sideBySideFraction - 1f).coerceIn(0f, 1f))
        val controlsAlphaProvider = remember { { controlsAlpha.value } }
        val content = @Composable {
            FullscreenArtwork(
                currentSongId = currentTrack?.id,
                contentDescription = if (incoming == null) currentTrack?.title else null,
                shape = RoundedCornerShape(lerp(PlayerArtworkCornerRadius, 28.dp, sideBySideFraction)),
                visible = !LocalFullscreenArtworkIsStacked.current && !bleedsArtwork,
            )

            CompositionLocalProvider(LocalPlayerControlAlpha provides controlsAlphaProvider) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    ActiveLyricsLine(modifier = Modifier.fillMaxWidth().padding(top = 8.dp).playerControlAlpha())

                    Spacer(
                        Modifier.height(
                            when {
                                wideControls -> 16.dp * wideScale
                                isClassic -> 24.dp * scale
                                else -> 54.dp * scale
                            },
                        ),
                    )

                    val textColor = playerContentColor()
                    val headerActions: (@Composable () -> Unit)? =
                        if (isClassic && !isListenTogetherGuest) {
                            { Box(Modifier.playerControlAlpha()) { ClassicPlayerHeaderActions(dialogs, overflowActions, incoming) } }
                        } else {
                            null
                        }
                    val headerModifier = Modifier.playerTitleMenu(incoming, dialogs)
                    val titleModifier = Modifier.desktopAutomixTitle(incoming != null && PlayerState.isExpanded)
                    if (wideControls) {
                        PlayerDisplayHeader(
                            shownTrack,
                            textColor,
                            wideScale,
                            buttonHeight,
                            headerActions,
                            headerModifier,
                            titleModifier,
                            titleViewport,
                        )
                    } else {
                        PlayerTrackHeader(
                            shownTrack,
                            textColor,
                            headerModifier,
                            actions = headerActions,
                            titleModifier = titleModifier,
                            titleViewport = titleViewport,
                        )
                    }

                    Spacer(Modifier.height(if (wideControls) 28.dp * wideScale else 8.dp * scale))

                    val timeStyle = MaterialTheme.typography.bodyMedium
                    PlayerProgressSection(
                        if (wideControls) {
                            val fontSize = (18f * wideScale).coerceIn(timeStyle.fontSize.value, 24f)
                            timeStyle.copy(fontSize = fontSize.sp, lineHeight = 1.4.em)
                        } else {
                            timeStyle
                        },
                    )

                    if (!isListenTogetherGuest) {
                        Spacer(Modifier.height(if (wideControls) 24.dp * wideScale else 14.dp * scale))

                        val fillWidth = isClassic || wideControls
                        val transportHeight =
                            if (wideControls) (112.dp * wideScale).coerceIn(56.dp, 136.dp) else (65.dp * scale).coerceAtLeast(52.dp)
                        val labelStyle = MaterialTheme.typography.titleLarge
                        PlayerTransportControls(
                            likeTrack = shownTrack,
                            buttonHeight = transportHeight,
                            iconSize = transportHeight * 0.5f,
                            labelStyle =
                                labelStyle.copy(
                                    fontSize = maxOf(transportHeight.value * 0.34f, labelStyle.fontSize.value).sp,
                                    lineHeight = 1.2.em,
                                ),
                            modifier = if (fillWidth) Modifier.fillMaxWidth() else Modifier.width(298.dp * scale.coerceAtLeast(0.8f)),
                        )
                    }

                    Spacer(
                        Modifier.height(
                            when {
                                wideControls -> 28.dp * wideScale
                                isClassic -> 20.dp * scale
                                else -> 42.dp * scale
                            },
                        ),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PlayerSecondaryButtons(dialogs, toggleWindowFullscreen, buttonHeight, overflow, Modifier.weight(1f))
                        if (showsMoreButton) PlayerMoreMenu(dialogs, buttonHeight, overflowActions)
                    }
                    if (isClassic) Box(Modifier.playerControlAlpha()) { ClassicPlayerBottomBar(dialogs) }
                }
            }

            if (lyrics != null) lyrics()
        }
        Layout(content = content) { measurables, constraints ->
            val width = constraints.maxWidth
            val height = availableHeight.roundToPx()
            val controls = measurables[1].measure(Constraints.fixedWidth(controlsWidth.roundToPx()))

            fun stackedArtworkSize(preferredHeight: Int) =
                fullscreenArtworkSize(stackedMaxWidth.roundToPx(), height, controls.height, artworkRatio, preferredHeight)
            val targetArtworkSize = stackedArtworkSize((556.dp * scale).roundToPx())
            targetArtworkHeight = targetArtworkSize.height.takeIf { it > 0 }?.toDp()
            val stackedArtwork = stackedArtworkSize(animatedArtworkHeight?.value?.roundToPx() ?: targetArtworkSize.height)
            val artworkSize =
                IntSize(
                    lerp(stackedArtwork.width, bounds.artwork.width, sideBySideFraction),
                    lerp(stackedArtwork.height, bounds.artwork.height, sideBySideFraction),
                )
            val artwork = measurables[0].measure(Constraints.fixed(artworkSize.width, artworkSize.height))
            val lyricsHeight = maxOf(targetArtworkSize.height, minLyricsHeight.roundToPx())
            val lyricsPane = measurables.getOrNull(2)?.measure(Constraints.fixed(controls.width, lyricsHeight))

            val controlsOffset = maxOf(stackedArtwork.height, minLyricsHeight.roundToPx())
            val stackedHeight = controlsOffset + controls.height
            val layoutHeight = if (sideBySideFraction > 0f || overlay != null) height else stackedHeight
            val stackedTop = (layoutHeight - stackedHeight) / 2
            layout(width, layoutHeight) {
                lyricsPane?.placeRelative((width - lyricsPane.width) / 2, stackedTop)
                artwork.placeRelative(
                    lerp((width - stackedArtwork.width) / 2, bounds.artworkX, sideBySideFraction),
                    lerp(stackedTop, (layoutHeight - artwork.height) / 2, sideBySideFraction),
                )
                when {
                    sideBySide -> {
                        controls.placeRelative(bounds.controlsX, (layoutHeight - controls.height) / 2)
                    }

                    overlay != null -> {
                        controls.placeRelative(
                            overlay.margin.roundToPx(),
                            (layoutHeight - controls.height - (overlay.margin * 0.75f).roundToPx()).coerceAtLeast(0),
                        )
                    }

                    else -> {
                        controls.placeRelative((width - controls.width) / 2, stackedTop + controlsOffset)
                    }
                }
            }
        }
    }
    // Dialogs draw app surfaces, so take the accent from the app theme even over a dark fullscreen backdrop.
    PlayerControlColors { PlayerDialogs(dialogs) }
}

@Composable
fun PlayerProgressSection(timeStyle: TextStyle = MaterialTheme.typography.bodyMedium) {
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

    val seek = smoothPosition.seek
    var pendingSeekTargetMs by remember(seek) { mutableStateOf<Long?>(null) }
    var dragStartPosMs by remember(seek) { mutableLongStateOf(-1L) }
    val sliderValue = remember(seek) { mutableFloatStateOf(0f) }

    LaunchedEffect(seek, pendingSeekTargetMs) {
        val targetMs = pendingSeekTargetMs ?: return@LaunchedEffect
        val timeout =
            launch {
                delay(1200.milliseconds)
                pendingSeekTargetMs = null
            }
        try {
            PlayerState.playbackPosition.collect { sample ->
                if (!seek.isDragging && sample != dragStartPosMs && abs(sample - targetMs) < 2000L) {
                    pendingSeekTargetMs = null
                }
            }
        } finally {
            timeout.cancel()
        }
    }

    val isSolid = Settings.shared.playerBackgroundStyle == PlayerBackgroundStyle.SOLID && !LocalFullscreenArtworkIsStacked.current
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
        modifier = Modifier.fillMaxWidth().playerControlAlpha(),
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
                horizontalArrangement = Arrangement.Absolute.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LiveBadge()
                PlayerProgressTime(
                    positionProvider = { position.value },
                    style = timeStyle,
                    color = textSecondaryColor,
                )
            }
        } else {
            val displayPosition = {
                when {
                    seek.isDragging || pendingSeekTargetMs != null -> (sliderValue.floatValue * duration).toLong()
                    else -> smoothPosition.longValue
                }
            }
            PlayerSlider(
                durationMs = duration,
                automix = smoothPosition.automix,
                songId = currentOccurrenceId,
                metroTransitionState = metroTransitionState,
                value = sampledProgress.coerceIn(0f, maxProgress),
                valueProvider = {
                    when {
                        seek.isDragging || pendingSeekTargetMs != null -> sliderValue.floatValue
                        duration > 0L -> (smoothPosition.longValue.toFloat() / duration.toFloat()).coerceIn(0f, maxProgress)
                        else -> 0f
                    }
                },
                onValueChange = {
                    if (canSeek) {
                        if (!seek.isDragging) {
                            seek.start()
                            dragStartPosMs = PlayerState.playbackPosition.value
                        }
                        pendingSeekTargetMs = null
                        sliderValue.floatValue = it
                    }
                },
                onValueChangeFinished = {
                    if (seek.finish() && canSeek) {
                        val targetMs = (sliderValue.floatValue * duration).toLong()
                        PlayerState.seekTo(sliderValue.floatValue)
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
                horizontalArrangement = Arrangement.Absolute.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayerProgressTime(
                    positionProvider = displayPosition,
                    automix = smoothPosition.automix,
                    style = timeStyle,
                    color = textSecondaryColor,
                )
                AutomixTime(
                    formatDuration(duration),
                    smoothPosition.automix,
                    style = timeStyle,
                    color = textSecondaryColor,
                    duration = true,
                )
            }
        }
    }
}
