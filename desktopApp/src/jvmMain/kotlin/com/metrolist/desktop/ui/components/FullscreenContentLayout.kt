@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.metrolist.desktop.state.app.AppState
import com.metrolist.desktop.state.app.UiState
import com.metrolist.desktop.state.playback.ListenTogetherState
import com.metrolist.desktop.state.playback.LyricsState
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.desktop.utils.SkiaCacheCleaner
import com.metrolist.desktop.utils.saveImage
import com.metrolist.shared.api.lyrics.LyricsUtils
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.close_fullscreen_player
import com.metrolist.shared.generated.resources.copy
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
import com.metrolist.shared.ui.utils.verticalScrollWithDrag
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
) {
    if (isWide) {
        WidePlayerLayout(currentTrack, toggleWindowFullscreen)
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
) {
    val lyricsOpen = UiState.showLyricsDrawer
    val progress by animateFloatAsState(
        targetValue = if (lyricsOpen) 1f else 0f,
        animationSpec = if (rememberNavigationMotion().enabled) tween(420, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)) else snap(),
        label = "wideLyricsProgress",
    )
    val playerMenu = rememberCursorContextMenuState()
    val dialogs = remember { PlayerDialogState() }
    val textColor = playerContentColor()
    val ratio = playerArtworkRatio(currentTrack)

    BoxWithConstraints(Modifier.fillMaxSize().cursorContextMenu(playerMenu)) {
        val horizontalPadding = (maxWidth * 0.08f).coerceIn(32.dp, 160.dp)
        val paneGap = (maxWidth * 0.05f).coerceIn(32.dp, 96.dp)
        val transportHeight = if (maxHeight < COMPACT_PLAYER_HEIGHT || lyricsOpen) COMPACT_TRANSPORT_HEIGHT else TRANSPORT_HEIGHT

        Layout(
            modifier = Modifier.fillMaxSize().padding(horizontal = horizontalPadding, vertical = 72.dp),
            content = {
                FullscreenArtwork(currentTrack = currentTrack, modifier = Modifier.fillMaxSize()) {
                    if (progress < 1f) {
                        ActiveLyricsLine(
                            overArtwork = true,
                            modifier =
                                Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .graphicsLayer { alpha = (1f - progress * 2.5f).coerceIn(0f, 1f) },
                        )
                    }
                }
                Box(Modifier.widthIn(max = 640.dp).verticalScrollWithDrag(rememberScrollState())) {
                    WidePlayerControls(
                        currentTrack = currentTrack,
                        textColor = textColor,
                        playerMenu = playerMenu,
                        dialogs = dialogs,
                        toggleWindowFullscreen = toggleWindowFullscreen,
                        transportHeight = transportHeight,
                    )
                }
                if (lyricsOpen || progress > 0.001f) {
                    Box(Modifier.fillMaxSize().blockInput(!lyricsOpen || progress < 1f)) { LyricsSection(textSizeMultiplier = 1.3f) }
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
            val openW = minOf(paneW, ((h - controls.height - controlsGap).coerceAtLeast(0) * ratio).toInt(), maxArtW).coerceAtLeast(0)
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

                lyrics?.placeRelativeWithLayer(0, 0) {
                    alpha = progress
                    translationX = dirSign * paneW * 0.14f * (1f - progress)
                }
                artwork.placeRelative(
                    x = (lerp(leftCenter, rightCenter, horizontalT) - artW / 2f).toInt(),
                    y = lerp((h - artH) / 2f, openTop, liftT).toInt(),
                )
                controls.placeRelative(
                    x = (rightCenter - controls.width / 2f).toInt(),
                    y = lerp(closedControlsY, openTop + openH + controlsGap, liftT).toInt(),
                )
            }
        }
    }
    PlayerDialogs(dialogs)
}

/** Title, seek bar, transport and one inline row of the remaining actions. */
@Composable
private fun WidePlayerControls(
    currentTrack: SongItem?,
    textColor: Color,
    playerMenu: CursorContextMenuState,
    dialogs: PlayerDialogState,
    toggleWindowFullscreen: () -> Unit,
    transportHeight: Dp,
) {
    val isClassic = Settings.shared.playerType == PlayerType.CLASSIC
    val isListenTogetherGuest = ListenTogetherState.isListenTogetherGuest()
    Column(Modifier.fillMaxWidth()) {
        PlayerTrackHeader(
            currentTrack = currentTrack,
            textColor = textColor,
            titleStyle = MaterialTheme.typography.headlineMedium,
            artistStyle = MaterialTheme.typography.titleMedium,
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
            Spacer(Modifier.height(16.dp))
            PlayerTransportControls(
                buttonHeight = if (isClassic) COMPACT_TRANSPORT_HEIGHT else transportHeight,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(20.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            PlayerSecondaryButtons(
                dialogs = dialogs,
                toggleWindowFullscreen = toggleWindowFullscreen,
                modifier = Modifier.weight(1f),
                sectioned = false,
            )
            if (!isClassic || isListenTogetherGuest) PlayerMoreMenu(playerMenu, dialogs)
        }
        if (isClassic) ClassicPlayerBottomBar(dialogs)
    }
}

@Composable
private fun LyricsSection(textSizeMultiplier: Float = 1.2f) {
    val colorScheme = MaterialTheme.colorScheme
    val isSolid = Settings.shared.playerBackgroundStyle == PlayerBackgroundStyle.SOLID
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
