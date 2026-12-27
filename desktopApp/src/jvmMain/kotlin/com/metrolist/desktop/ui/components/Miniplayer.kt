/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalComposeUiApi::class)

package com.metrolist.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import com.materialkolor.ktx.isLight
import com.metrolist.desktop.state.app.UiState
import com.metrolist.desktop.state.content.ArtistState
import com.metrolist.desktop.state.content.PlaylistAlbumState
import com.metrolist.desktop.state.playback.ListenTogetherState
import com.metrolist.desktop.state.playback.LyricsState
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.desktop.ui.DesktopDensityProvider
import com.metrolist.desktop.ui.theme.MetrolistTheme
import com.metrolist.desktop.utils.ComposeTrayManager
import com.metrolist.desktop.utils.WaylandScale
import com.metrolist.desktop.utils.WindowDragHandle
import com.metrolist.desktop.window.DesktopWindow
import com.metrolist.desktop.window.WindowFrameStyle
import com.metrolist.desktop.window.WindowVisibility
import com.metrolist.desktop.window.WindowsMiniPlayerWindowFrame
import com.metrolist.desktop.window.asComposeFrameWindowScope
import com.metrolist.desktop.window.hyprlandCommandSocket
import com.metrolist.desktop.window.pinHyprlandMiniplayer
import com.metrolist.shared.api.lyrics.LyricsUtils
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cd_playback_position
import com.metrolist.shared.generated.resources.close_miniplayer
import com.metrolist.shared.generated.resources.enter_focus_mode
import com.metrolist.shared.generated.resources.exit_focus_mode
import com.metrolist.shared.generated.resources.loading
import com.metrolist.shared.generated.resources.miniplayer
import com.metrolist.shared.generated.resources.mute
import com.metrolist.shared.generated.resources.next
import com.metrolist.shared.generated.resources.no_track_playing
import com.metrolist.shared.generated.resources.pause
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.previous
import com.metrolist.shared.generated.resources.unmute
import com.metrolist.shared.generated.resources.volume
import com.metrolist.shared.model.isLive
import com.metrolist.shared.model.previewThumbnailUrl
import com.metrolist.shared.settings.PlayerBackgroundStyle
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.ArtistSubtitle
import com.metrolist.shared.ui.components.MetadataLink
import com.metrolist.shared.ui.components.lyrics.contextLyricsText
import com.metrolist.shared.ui.components.lyrics.rememberLyricsLineSyncState
import com.metrolist.shared.ui.components.playbackMarquee
import com.metrolist.shared.ui.components.sliders.MetroProgressTransitionState
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.utils.ArtworkBlurStyle
import com.metrolist.shared.ui.utils.DragScrollableColumn
import com.metrolist.shared.utils.OsUtil
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import java.awt.Cursor
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

private val miniplayerDefaultSize = DpSize(420.dp, 160.dp)
private val miniplayerLyricsHeight = 240.dp

@Composable
fun MiniplayerWindow() {
    if (!PlayerState.showMiniplayer) return

    val miniplayerTitle = stringResource(Res.string.miniplayer)
    val pinOnOpen = remember { Settings.shared.pinMiniplayerOnHyprland }
    val hyprlandSocket = remember { hyprlandCommandSocket() }
    if (pinOnOpen && hyprlandSocket != null) {
        LaunchedEffect(hyprlandSocket, miniplayerTitle) {
            pinHyprlandMiniplayer(hyprlandSocket, miniplayerTitle)
        }
    }

    val isFocusMode = PlayerState.miniplayerFocusMode
    val showLyricsOnPlayer = Settings.shared.showLyricsOnPlayer
    val windowSize =
        when {
            isFocusMode -> DpSize(300.dp, 300.dp)
            showLyricsOnPlayer -> DpSize(miniplayerDefaultSize.width, miniplayerLyricsHeight)
            else -> miniplayerDefaultSize
        }
    // Keep the native window fixed so tiling window managers still open it as a floating window.
    val canResize = OsUtil.isLinux && !isFocusMode
    var preferredSize by remember { mutableStateOf<DpSize?>(null) }
    var manuallyResizedWithLyrics by remember(showLyricsOnPlayer) { mutableStateOf(false) }
    var lyricBounds by remember { mutableStateOf<Rect?>(null) }
    if (canResize && showLyricsOnPlayer) {
        val track = PlayerState.currentTrack
        val network by PlaybackNetworkStateStore.state.collectAsState()
        LaunchedEffect(
            track?.id,
            LyricsState.providerSearch,
            PlayerState.isSubtitleActive,
            Settings.shared.lyricsFetchProviders,
            Settings.shared.preferWordSyncedLyrics,
            network.connected,
        ) {
            track?.let { LyricsState.fetchMiniplayerLyrics(it, cacheOnly = !network.connected) }
        }
    }
    val windowState =
        remember {
            WindowState(
                position = WindowPosition.Aligned(Alignment.BottomEnd),
                size = windowSize,
            )
        }

    val isNightMode = Settings.shared.isPureBlackTheme()
    // Linux backends can consume the render loop without drawing transparent undecorated windows.
    val transparentWindow = !(OsUtil.isLinux || OsUtil.isWindows)

    DesktopWindow(
        onCloseRequest = { PlayerState.showMiniplayer = false },
        title = miniplayerTitle,
        resizable = false,
        visible = true,
        frameStyle = if (OsUtil.isWindows) WindowFrameStyle.System else WindowFrameStyle.Borderless,
        transparent = transparentWindow,
        state = windowState,
        alwaysOnTop = true,
    ) {
        val windowDensity = LocalDensity.current.density
        val frame = awtFrame
        val correctHyprlandFrame =
            frame != null && OsUtil.isLinux && WaylandScale.isWayland() &&
                !Settings.shared.disableWaylandScaleFix && WaylandScale.isHyprland()
        MetrolistTheme {
            DesktopDensityProvider(useWindowOriginForScale = correctHyprlandFrame) {
                val scale = LocalDensity.current.density
                val awtTransform = if (correctHyprlandFrame) frame?.graphicsConfiguration?.defaultTransform else null
                val scaleX = scale / (awtTransform?.scaleX?.toFloat() ?: windowDensity)
                val scaleY = scale / (awtTransform?.scaleY?.toFloat() ?: windowDensity)
                val size =
                    preferredSize?.takeIf { canResize }?.let {
                        if (showLyricsOnPlayer && !manuallyResizedWithLyrics) {
                            DpSize(it.width, it.height.coerceAtLeast(miniplayerLyricsHeight))
                        } else {
                            it
                        }
                    } ?: windowSize
                LaunchedEffect(size, scaleX, scaleY) {
                    windowState.size = DpSize(size.width * scaleX, size.height * scaleY)
                }
                WindowVisibility(this@DesktopWindow, windowState) {
                    val composeFrameScope = asComposeFrameWindowScope()
                    if (OsUtil.isWindows && composeFrameScope != null) {
                        composeFrameScope.WindowsMiniPlayerWindowFrame(
                            content = {
                                val colorScheme = MaterialTheme.colorScheme
                                composeFrameScope.WindowDraggableArea {
                                    if (isFocusMode) {
                                        FocusModeMiniplayer(colorScheme, isNightMode, transparentWindow)
                                    } else {
                                        StandardMiniplayer(colorScheme, isNightMode, transparentWindow)
                                    }
                                }
                            },
                            state = windowState,
                        )
                    } else {
                        val colorScheme = MaterialTheme.colorScheme

                        Box(Modifier.fillMaxSize()) {
                            WindowDragHandle(
                                isMaximized = false,
                                onRestoreFromMaximized = {},
                                canStartDrag = { position -> lyricBounds?.contains(position) != true },
                            ) {
                                if (isFocusMode) {
                                    FocusModeMiniplayer(colorScheme, isNightMode, transparentWindow)
                                } else {
                                    StandardMiniplayer(
                                        colorScheme,
                                        isNightMode,
                                        transparentWindow,
                                        adaptive =
                                            canResize &&
                                                (size.width < miniplayerDefaultSize.width || size.height < miniplayerDefaultSize.height),
                                        onLyricBoundsChanged = { lyricBounds = it },
                                    )
                                }
                            }
                            if (canResize) {
                                MiniplayerResizeGrip(
                                    size = size,
                                    onResize = { newSize, changesHeight ->
                                        val height =
                                            if (changesHeight) newSize.height else preferredSize?.height ?: miniplayerDefaultSize.height
                                        preferredSize = DpSize(newSize.width, height)
                                        if (showLyricsOnPlayer && changesHeight) manuallyResizedWithLyrics = true
                                    },
                                    modifier = Modifier.align(AbsoluteAlignment.BottomRight),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniplayerResizeGrip(
    size: DpSize,
    onResize: (size: DpSize, changesHeight: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentSize by rememberUpdatedState(size)
    val currentOnResize by rememberUpdatedState(onResize)
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val cursor = remember { PointerIcon(Cursor.getPredefinedCursor(Cursor.SE_RESIZE_CURSOR)) }
    Canvas(
        modifier
            .size(20.dp)
            .pointerHoverIcon(cursor)
            .pointerInput(Unit) {
                var start = DpSize.Zero
                var delta = Offset.Zero
                var changesHeight = false
                detectDragGestures(
                    onDragStart = {
                        start = currentSize
                        delta = Offset.Zero
                        changesHeight = false
                    },
                ) { change, amount ->
                    change.consume()
                    delta += amount
                    val height = (start.height + delta.y.toDp()).coerceAtLeast(110.dp)
                    changesHeight = changesHeight || height != start.height
                    currentOnResize(
                        DpSize((start.width + delta.x.toDp()).coerceAtLeast(230.dp), height),
                        changesHeight,
                    )
                }
            },
    ) {
        for (inset in listOf(8.dp.toPx(), 13.dp.toPx())) {
            val edge = this.size.width - 4.dp.toPx()
            val corner = this.size.width - inset
            drawLine(color, Offset(corner, edge), Offset(edge, corner), strokeWidth = 1.dp.toPx())
        }
    }
}

@Composable
private fun StandardMiniplayer(
    colorScheme: ColorScheme,
    isNightMode: Boolean,
    transparentWindow: Boolean,
    adaptive: Boolean = false,
    onLyricBoundsChanged: (Rect?) -> Unit = {},
) {
    val isListenTogetherGuest = ListenTogetherState.isListenTogetherGuest()
    Surface(
        modifier =
            Modifier
                .fillMaxSize(),
        shape = RoundedCornerShape(if (transparentWindow) 16.dp else 0.dp),
        color = if (isNightMode) Color.Black else colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.3f)),
        tonalElevation = 0.dp,
    ) {
        BoxWithConstraints(
            modifier =
                Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(16.dp))
                    .padding(8.dp),
            contentAlignment = Alignment.Center,
        ) {
            val showArtwork = !adaptive || (maxWidth >= 350.dp && maxHeight >= 90.dp)
            val showProgress = !adaptive || maxHeight >= 138.dp
            val showMetadata = !adaptive || (maxWidth >= 350.dp && maxHeight >= 148.dp)
            val showLyrics = Settings.shared.showLyricsOnPlayer && (!OsUtil.isLinux || maxHeight >= 210.dp)

            if (!OsUtil.isLinux) {
                if (Settings.shared.playerBackgroundStyle == PlayerBackgroundStyle.BLURRED_ARTWORK) {
                    AsyncImage(
                        url = PlayerState.currentArtworkUrl ?: "",
                        artworkPreview = PlayerState.artworkPreview,
                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(if (OsUtil.isWindows) 6.dp else 16.dp)),
                        contentScale = ContentScale.Crop,
                        maxDecodeWidth = 256,
                        blur =
                            ArtworkBlurStyle(
                                radius = 60.dp,
                                backgroundColor = if (isNightMode) Color.Black else colorScheme.surfaceContainerHigh,
                            ),
                    )
                }
                if (!PlayerState.miniplayerFocusMode) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(if (OsUtil.isWindows) 6.dp else 16.dp))
                                .background(
                                    if (isNightMode || !MaterialTheme.colorScheme.background.isLight()) {
                                        colorScheme.primaryContainer.copy(alpha = 0.5f)
                                    } else {
                                        colorScheme.primary.copy(alpha = 0.25f)
                                    },
                                ),
                    )
                }
            }

            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (showArtwork) {
                        AsyncImage(
                            url = PlayerState.currentArtworkUrl ?: "",
                            artworkPreview = PlayerState.artworkPreview,
                            modifier = Modifier.songThumbSize(PlayerState.currentTrack, 80.dp).clip(RoundedCornerShape(4.dp)),
                            shape = RoundedCornerShape(4.dp),
                            contentScale = if (Settings.shared.cropAlbumArt) ContentScale.Crop else ContentScale.Fit,
                        )

                        Spacer(Modifier.width(16.dp))
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = PlayerState.currentTrack?.title ?: stringResource(Res.string.no_track_playing),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .padding(end = 84.dp)
                                    .playbackMarquee(
                                        iterations = 1,
                                        initialDelayMillis = 10000,
                                        velocity = 30.dp,
                                    ),
                        )

                        if (showMetadata) {
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(end = 84.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val artists = PlayerState.currentTrack?.artists ?: emptyList()
                                ArtistSubtitle(
                                    artists = artists,
                                    onArtistClick = { artistId ->
                                        ArtistState.fetchArtistData(artistId)
                                        ComposeTrayManager.showWindow()
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colorScheme.onSurfaceVariant,
                                    modifier =
                                        Modifier
                                            .weight(1f, fill = false)
                                            .playbackMarquee(
                                                iterations = 1,
                                                initialDelayMillis = 10000,
                                                velocity = 30.dp,
                                            ),
                                )
                                val album = PlayerState.currentTrack?.album
                                if (album != null && album.name.isNotBlank()) {
                                    Text(
                                        " • ",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colorScheme.onSurfaceVariant,
                                    )
                                    MetadataLink(
                                        text = album.name,
                                        id = album.id,
                                        onClick = { albumId ->
                                            PlaylistAlbumState.fetchAlbumData(albumId)
                                            ComposeTrayManager.showWindow()
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colorScheme.onSurfaceVariant,
                                        modifier =
                                            Modifier
                                                .weight(1f, fill = false)
                                                .playbackMarquee(
                                                    iterations = 1,
                                                    initialDelayMillis = 10000,
                                                    velocity = 30.dp,
                                                ),
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(if (adaptive && !showMetadata) 16.dp else 8.dp))

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (!isListenTogetherGuest) {
                                PlaybackControls(colorScheme)
                                Spacer(Modifier.width(8.dp))
                            }
                            MiniplayerVolume(
                                iconTint = colorScheme.onSurfaceVariant,
                                sliderColors = SliderDefaults.colors(),
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                if (showLyrics && !OsUtil.isLinux) {
                    Box(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        ActiveLyricsLine(inMiniplayer = true)
                    }
                }

                if (showProgress) {
                    MiniplayerProgress(
                        colorScheme = colorScheme,
                        enabled = !isListenTogetherGuest,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                    )
                }

                if (showLyrics && OsUtil.isLinux) {
                    MiniplayerLyrics(
                        onBoundsChanged = onLyricBoundsChanged,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                }
            }

            Row(
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(
                    onClick = { Settings.shared.miniplayerFocusMode = !Settings.shared.miniplayerFocusMode },
                    modifier = Modifier.size(40.dp),
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        MetrolistIcons.Outlined.Fullscreen,
                        stringResource(Res.string.enter_focus_mode),
                        modifier = Modifier.size(16.dp),
                        tint = colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = { PlayerState.showMiniplayer = false },
                    modifier = Modifier.size(40.dp),
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        MetrolistIcons.Outlined.Close,
                        stringResource(Res.string.close_miniplayer),
                        modifier = Modifier.size(16.dp),
                        tint = colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniplayerLyrics(
    onBoundsChanged: (Rect?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val trackId = PlayerState.currentTrack?.id
    val lyrics = LyricsState.currentLyricsEntries.takeIf { trackId != null && trackId == LyricsState.currentLyricsSongId }.orEmpty()
    if (lyrics.isEmpty()) return
    val hasTiming = remember(lyrics) { LyricsUtils.hasPlaybackTiming(lyrics) }
    val currentOnBoundsChanged by rememberUpdatedState(onBoundsChanged)
    DisposableEffect(Unit) {
        onDispose { currentOnBoundsChanged(null) }
    }
    BoxWithConstraints(
        modifier = modifier.onGloballyPositioned { currentOnBoundsChanged(it.boundsInWindow()) },
        contentAlignment = Alignment.Center,
    ) {
        val castFlags =
            remember {
                PlayerState.castManager.state
                    .map { it.isConnected to it.isBuffering }
                    .distinctUntilChanged()
            }
        val castState = PlayerState.castManager.state.value
        val castStatus by castFlags.collectAsState(castState.isConnected to castState.isBuffering)
        val playbackSpeed by PlayerState.player.playbackSpeed.collectAsState()
        val lineSync =
            rememberLyricsLineSyncState(
                lyrics = lyrics,
                currentPositionFlow = PlayerState.playbackPosition,
                positionReader = PlayerState::currentMediaPositionMs,
                playbackSpeed = playbackSpeed,
                isPlaying = PlayerState.isPlaying,
                songId = trackId,
                timingOffsetMs = LyricsState.currentLyricsOffsetMs,
                isCasting = castStatus.first,
                isBuffering = castStatus.second,
            )
        val lines = lineSync.lines
        val activeIndex by remember(lineSync) {
            derivedStateOf(structuralEqualityPolicy()) { lineSync.activeLineIndices.lastOrNull() ?: -1 }
        }
        if (hasTiming && maxHeight < 72.dp) {
            val compactIndex by remember(lineSync) {
                derivedStateOf(structuralEqualityPolicy()) {
                    if (lineSync.gapRange != null) -1 else lineSync.displayedLineIndex
                }
            }
            lines.getOrNull(compactIndex)?.let { line ->
                Text(
                    text = contextLyricsText(line),
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = LyricsUtils.textAlignment(Settings.shared.activeLyricsTextPosition),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        } else {
            key(trackId) {
                val listState = rememberLazyListState()
                val autoScroll = Settings.shared.lyricsAutoScroll
                LaunchedEffect(lines, activeIndex, autoScroll) {
                    if (autoScroll && activeIndex >= 0 && !listState.isScrollInProgress) {
                        listState.scrollToItem(activeIndex, -listState.layoutInfo.viewportSize.height / 3)
                    }
                }
                DragScrollableColumn(
                    modifier = Modifier.fillMaxSize(),
                    state = listState,
                    contentPadding = PaddingValues(vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    items(lines.size) { index ->
                        val active = index == activeIndex
                        Text(
                            text = contextLyricsText(lines[index]),
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = LyricsUtils.textAlignment(Settings.shared.lyricsTextPosition),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FocusModeMiniplayer(
    colorScheme: ColorScheme,
    isNightMode: Boolean,
    transparentWindow: Boolean,
) {
    val isListenTogetherGuest = ListenTogetherState.isListenTogetherGuest()
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    var hasFocus by remember { mutableStateOf(false) }
    val showControls = isHovered || hasFocus
    Surface(
        modifier =
            Modifier
                .fillMaxSize()
                .hoverable(interactionSource)
                .onFocusChanged { hasFocus = it.hasFocus }
                .focusable(interactionSource = interactionSource),
        shape = RoundedCornerShape(if (transparentWindow) 12.dp else 0.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, colorScheme.outlineVariant.copy(alpha = 0.2f)),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AsyncImage(
                url = PlayerState.currentArtworkUrl ?: "",
                artworkPreview = PlayerState.artworkPreview,
                modifier = Modifier.fillMaxSize(),
                shape = RoundedCornerShape(0.dp),
                contentScale = ContentScale.Crop,
                blur =
                    if (!OsUtil.isLinux && showControls) {
                        ArtworkBlurStyle(radius = 16.dp, backgroundColor = Color.Black)
                    } else {
                        null
                    },
            )

            if (showControls) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .background(
                                if (isNightMode || !MaterialTheme.colorScheme.background.isLight()) {
                                    colorScheme.primaryContainer.copy(alpha = 0.5f)
                                } else {
                                    colorScheme.primary.copy(alpha = 0.25f)
                                },
                            ),
                )
            }

            AnimatedVisibility(
                visible = showControls,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        IconButton(
                            onClick = { Settings.shared.miniplayerFocusMode = !Settings.shared.miniplayerFocusMode },
                            modifier = Modifier.size(40.dp),
                            shapes = IconButtonDefaults.shapes(),
                        ) {
                            Icon(
                                MetrolistIcons.Outlined.FullscreenExit,
                                stringResource(Res.string.exit_focus_mode),
                                modifier = Modifier.size(18.dp),
                                tint = Color.White,
                            )
                        }
                        IconButton(
                            onClick = { PlayerState.showMiniplayer = false },
                            modifier = Modifier.size(40.dp),
                            shapes = IconButtonDefaults.shapes(),
                        ) {
                            Icon(
                                MetrolistIcons.Outlined.Close,
                                stringResource(Res.string.close_miniplayer),
                                modifier = Modifier.size(18.dp),
                                tint = Color.White,
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.fillMaxSize().padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = PlayerState.currentTrack?.title ?: stringResource(Res.string.no_track_playing),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .playbackMarquee(
                                        iterations = 1,
                                        initialDelayMillis = 10000,
                                        velocity = 30.dp,
                                    ),
                        )
                        ArtistSubtitle(
                            artists = PlayerState.currentTrack?.artists.orEmpty(),
                            onArtistClick = { artistId ->
                                ArtistState.fetchArtistData(artistId)
                                ComposeTrayManager.showWindow()
                            },
                            style = MaterialTheme.typography.bodySmall.copy(textAlign = TextAlign.Center),
                            color = Color.White.copy(alpha = 0.7f),
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .playbackMarquee(
                                        iterations = 1,
                                        initialDelayMillis = 10000,
                                        velocity = 30.dp,
                                    ),
                        )

                        if (!isListenTogetherGuest) {
                            Spacer(Modifier.height(24.dp))

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Absolute.spacedBy(20.dp),
                            ) {
                                val previousButton: @Composable () -> Unit = {
                                    IconButton(
                                        onClick = { PlayerState.skipPrevious() },
                                        enabled = PlayerState.canSkipPrevious,
                                        modifier = Modifier.size(40.dp),
                                        colors =
                                            IconButtonDefaults.iconButtonColors(
                                                containerColor = colorScheme.secondaryContainer,
                                                contentColor = colorScheme.onSecondaryContainer,
                                            ),
                                        shapes = IconButtonDefaults.shapes(),
                                    ) {
                                        Icon(
                                            MetrolistIcons.Rounded.SkipPrevious,
                                            stringResource(Res.string.previous),
                                            modifier = Modifier.size(28.dp),
                                            tint = colorScheme.onSecondaryContainer,
                                        )
                                    }
                                }

                                val nextButton: @Composable () -> Unit = {
                                    IconButton(
                                        onClick = { PlayerState.skipNext() },
                                        modifier = Modifier.size(40.dp),
                                        colors =
                                            IconButtonDefaults.iconButtonColors(
                                                containerColor = colorScheme.secondaryContainer,
                                                contentColor = colorScheme.onSecondaryContainer,
                                            ),
                                        shapes = IconButtonDefaults.shapes(),
                                    ) {
                                        Icon(
                                            MetrolistIcons.Rounded.SkipNext,
                                            stringResource(Res.string.next),
                                            modifier = Modifier.size(28.dp),
                                            tint = colorScheme.onSecondaryContainer,
                                        )
                                    }
                                }

                                val swapSkipButtons = Settings.shared.swapPreviousNextButtons
                                if (swapSkipButtons) nextButton() else previousButton()

                                Surface(
                                    onClick = { PlayerState.togglePlay() },
                                    shape = CircleShape,
                                    color = Color.White.copy(alpha = 0.2f),
                                    modifier = Modifier.size(56.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        if (PlayerState.isPlaybackLoading) {
                                            val loadingText = stringResource(Res.string.loading)
                                            LoadingIndicator(
                                                modifier = Modifier.size(28.dp).semantics { contentDescription = loadingText },
                                                color = Color.White,
                                            )
                                        } else {
                                            val playPauseIcon =
                                                if (PlayerState.isPlaying) {
                                                    MetrolistIcons.Rounded.Pause
                                                } else {
                                                    MetrolistIcons.Rounded.PlayArrow
                                                }
                                            val playPauseDesc =
                                                if (PlayerState.isPlaying) {
                                                    stringResource(Res.string.pause)
                                                } else {
                                                    stringResource(Res.string.play)
                                                }
                                            Icon(
                                                imageVector = playPauseIcon,
                                                contentDescription = playPauseDesc,
                                                modifier = Modifier.size(32.dp),
                                                tint = Color.White,
                                            )
                                        }
                                    }
                                }

                                if (swapSkipButtons) previousButton() else nextButton()
                            }
                        }

                        Spacer(Modifier.height(8.dp))

                        MiniplayerVolume(
                            iconTint = Color.White,
                            sliderColors =
                                SliderDefaults.colors(
                                    thumbColor = Color.White,
                                    activeTrackColor = Color.White,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                                ),
                            modifier = Modifier.width(200.dp),
                        )
                    }

                    MiniplayerProgress(
                        colorScheme = colorScheme,
                        enabled = !isListenTogetherGuest,
                        modifier =
                            Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                                .height(48.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaybackControls(colorScheme: ColorScheme) {
    val backInteractionSource = remember { MutableInteractionSource() }
    val nextInteractionSource = remember { MutableInteractionSource() }
    val playPauseInteractionSource = remember { MutableInteractionSource() }

    val isBackPressed by backInteractionSource.collectIsPressedAsState()
    val isNextPressed by nextInteractionSource.collectIsPressedAsState()
    val isPlayPausePressed by playPauseInteractionSource.collectIsPressedAsState()

    val playPauseWeight by animateFloatAsState(
        targetValue =
            if (isPlayPausePressed) {
                1.8f
            } else if (isBackPressed || isNextPressed) {
                1.1f
            } else {
                1.3f
            },
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 500f),
    )
    val backButtonWeight by animateFloatAsState(
        targetValue =
            if (isBackPressed) {
                0.65f
            } else if (isPlayPausePressed) {
                0.35f
            } else {
                0.45f
            },
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 500f),
    )
    val nextButtonWeight by animateFloatAsState(
        targetValue =
            if (isNextPressed) {
                0.65f
            } else if (isPlayPausePressed) {
                0.35f
            } else {
                0.45f
            },
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 500f),
    )

    Row(
        modifier = Modifier.width(180.dp).height(40.dp),
        horizontalArrangement = Arrangement.Absolute.Left,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val previousButton: @Composable () -> Unit = {
            FilledIconButton(
                onClick = { PlayerState.skipPrevious() },
                enabled = PlayerState.canSkipPrevious,
                shapes = IconButtonDefaults.shapes(shape = RoundedCornerShape(50)),
                interactionSource = backInteractionSource,
                colors =
                    IconButtonDefaults.filledIconButtonColors(
                        containerColor =
                            colorScheme.surfaceContainerHighest.copy(
                                alpha = 1.0f,
                            ),
                        contentColor = colorScheme.onSurface,
                    ),
                modifier = Modifier.fillMaxHeight().weight(backButtonWeight),
            ) { Icon(MetrolistIcons.Rounded.SkipPrevious, stringResource(Res.string.previous), modifier = Modifier.size(20.dp)) }
        }

        val nextButton: @Composable () -> Unit = {
            FilledIconButton(
                onClick = { PlayerState.skipNext() },
                shapes = IconButtonDefaults.shapes(shape = RoundedCornerShape(50)),
                interactionSource = nextInteractionSource,
                colors =
                    IconButtonDefaults.filledIconButtonColors(
                        containerColor =
                            colorScheme.surfaceContainerHighest.copy(
                                alpha = 1.0f,
                            ),
                        contentColor = colorScheme.onSurface,
                    ),
                modifier = Modifier.fillMaxHeight().weight(nextButtonWeight),
            ) { Icon(MetrolistIcons.Rounded.SkipNext, stringResource(Res.string.next), modifier = Modifier.size(20.dp)) }
        }

        val swapSkipButtons = Settings.shared.swapPreviousNextButtons
        if (swapSkipButtons) nextButton() else previousButton()

        Spacer(Modifier.width(8.dp))

        val playDesc = stringResource(Res.string.play)
        val pauseDesc = stringResource(Res.string.pause)
        val loadingDesc = stringResource(Res.string.loading)

        MetrolistPlayPauseButton(
            isPlaying = PlayerState.isPlaying,
            isLoading = PlayerState.isPlaybackLoading,
            onClick = { PlayerState.togglePlay() },
            colorScheme = colorScheme,
            isWide = false,
            interactionSource = playPauseInteractionSource,
            modifier =
                Modifier
                    .fillMaxHeight()
                    .weight(playPauseWeight)
                    .semantics {
                        contentDescription =
                            if (PlayerState.isPlaybackLoading) {
                                loadingDesc
                            } else if (PlayerState.isPlaying) {
                                pauseDesc
                            } else {
                                playDesc
                            }
                    },
        )

        Spacer(Modifier.width(8.dp))

        if (swapSkipButtons) previousButton() else nextButton()
    }
}

@Composable
private fun MiniplayerVolume(
    iconTint: Color,
    sliderColors: SliderColors,
    modifier: Modifier = Modifier,
) {
    val volume = PlayerState.volume
    val volumeLabel = stringResource(Res.string.volume)
    val sliderInteraction = remember { MutableInteractionSource() }
    val sliderState = rememberSliderState(value = volume)
    sliderState.value = volume
    BoxWithConstraints(
        modifier.onPointerEvent(PointerEventType.Scroll) { event ->
            val delta =
                event.changes
                    .firstOrNull()
                    ?.scrollDelta
                    ?.y ?: 0f
            PlayerState.setVolumeLevel(PlayerState.volume - delta * 0.05f)
            event.changes.forEach { it.consume() }
        },
    ) {
        // Narrow Linux windows can leave no room beside the playback controls.
        if (maxWidth < 32.dp) return@BoxWithConstraints
        val showSlider = maxWidth >= 80.dp
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = {
                    if (volume > 0f) {
                        PlayerState.previousVolume = volume
                        PlayerState.setVolumeLevel(0f)
                    } else {
                        PlayerState.setVolumeLevel(PlayerState.previousVolume)
                    }
                },
                modifier = Modifier.size(32.dp),
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    when {
                        volume > 0.66f -> MetrolistIcons.AutoMirrored.Filled.VolumeUp
                        volume > 0f -> MetrolistIcons.AutoMirrored.Filled.VolumeDown
                        else -> MetrolistIcons.AutoMirrored.Filled.VolumeOff
                    },
                    stringResource(if (volume > 0f) Res.string.mute else Res.string.unmute),
                    modifier = Modifier.size(18.dp),
                    tint = iconTint,
                )
            }
            if (showSlider) {
                Slider(
                    state = sliderState,
                    onValueChange = PlayerState::setVolumeLevel,
                    colors = sliderColors,
                    interactionSource = sliderInteraction,
                    thumb = {
                        SliderDefaults.Thumb(
                            interactionSource = sliderInteraction,
                            colors = sliderColors,
                            thumbSize = DpSize(4.dp, 20.dp),
                        )
                    },
                    track = {
                        SliderDefaults.Track(
                            sliderState = it,
                            modifier = Modifier.height(6.dp),
                            colors = sliderColors,
                            drawStopIndicator = null,
                        )
                    },
                    modifier =
                        Modifier
                            .weight(1f)
                            .height(32.dp)
                            .semantics { contentDescription = volumeLabel },
                )
            }
        }
    }
}

@Composable
private fun MiniplayerProgress(
    colorScheme: ColorScheme,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val isLive = playerIsLiveStream()
    val canSeek = enabled && !isLive
    val playerDuration by PlayerState.playbackDuration.collectAsState()
    var sliderWidthPx by remember { mutableIntStateOf(0) }
    val smoothPosition = rememberPlayerProgressPosition(playerDuration, sliderWidthPx, isLive)
    // Read the initial slider value without subscribing this row to position samples.
    val sampledProgress = if (playerDuration > 0L) PlayerState.playbackPosition.value.toFloat() / playerDuration else 0f
    val isDragging = remember { mutableStateOf(false) }
    var pendingSeekTargetMs by remember { mutableStateOf<Long?>(null) }
    var dragStartPosMs by remember { mutableLongStateOf(-1L) }
    val sliderValue = remember { mutableFloatStateOf(0f) }
    val playbackPositionDescription = stringResource(Res.string.cd_playback_position)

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
    val metroTransitionState = remember { MetroProgressTransitionState() }
    val currentOccurrenceId = PlayerState.currentTrackOccurrenceId
    if (isLive) {
        LiveProgressBar(
            modifier = modifier,
            color = colorScheme.primary,
            songId = currentOccurrenceId,
            metroTransitionState = metroTransitionState,
        )
    } else {
        PlayerSlider(
            songId = currentOccurrenceId,
            metroTransitionState = metroTransitionState,
            value = sampledProgress.coerceIn(0f, 1f),
            valueProvider = {
                when {
                    isDragging.value || pendingSeekTargetMs != null -> sliderValue.floatValue
                    playerDuration > 0L -> (smoothPosition.longValue.toFloat() / playerDuration).coerceIn(0f, 1f)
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
                    val targetMs = (sliderValue.floatValue * playerDuration).toLong()
                    PlayerState.seekTo(sliderValue.floatValue)
                    isDragging.value = false
                    pendingSeekTargetMs = targetMs
                }
            },
            style = Settings.shared.sliderStyle,
            isPlaying = PlayerState.isPlaying,
            color = colorScheme.primary,
            bufferedValueProvider = { PlayerState.bufferedProgress },
            enabled = canSeek,
            modifier =
                modifier
                    .onSizeChanged { sliderWidthPx = it.width }
                    .semantics { contentDescription = playbackPositionDescription },
        )
    }
}
