/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.android.ui.components

import android.os.SystemClock
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.util.UnstableApi
import coil3.imageLoader
import com.metrolist.android.LocalListenTogetherManager
import com.metrolist.android.LocalPlaylistAdder
import com.metrolist.android.playback.LocalPlayerConnection
import com.metrolist.android.ui.player.MusicVideoSurface
import com.metrolist.android.ui.theme.PlayerColorExtractor
import com.metrolist.shared.constants.ModernMiniPlayerHorizontalPadding
import com.metrolist.shared.constants.classicMiniPlayerHeight
import com.metrolist.shared.constants.modernMiniPlayerHeight
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.error_occurred
import com.metrolist.shared.generated.resources.mute
import com.metrolist.shared.generated.resources.next
import com.metrolist.shared.generated.resources.pause
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.previous
import com.metrolist.shared.generated.resources.subscribed_to_artist
import com.metrolist.shared.generated.resources.unknown_artist
import com.metrolist.shared.generated.resources.unmute
import com.metrolist.shared.listentogether.ListenTogetherRoomRole
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isLive
import com.metrolist.shared.model.previewThumbnailUrl
import com.metrolist.shared.playback.interpolatePlaybackPosition
import com.metrolist.shared.settings.MiniPlayerBackground
import com.metrolist.shared.settings.MiniPlayerButton
import com.metrolist.shared.settings.MiniPlayerLayout
import com.metrolist.shared.settings.MiniPlayerType
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.displayName
import com.metrolist.shared.settings.displayNames
import com.metrolist.shared.settings.layout
import com.metrolist.shared.settings.miniPlayerButtons
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.state.rememberArtistSubscription
import com.metrolist.shared.state.toggleArtistSubscription
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.components.BlurredArtworkBackground
import com.metrolist.shared.ui.components.blood.BloodPalette
import com.metrolist.shared.ui.components.blood.bloodAccentDrips
import com.metrolist.shared.ui.components.blood.rememberBloodVisualsEnabled
import com.metrolist.shared.ui.components.BottomSheetState
import com.metrolist.shared.ui.components.ContainedLoadingIndicator
import com.metrolist.shared.ui.components.CrossfadeArtwork
import com.metrolist.shared.ui.components.LiveBadge
import com.metrolist.shared.ui.components.MiniPlayerButtons
import com.metrolist.shared.ui.components.MiniPlayerControls
import com.metrolist.shared.ui.components.PlayerSheetSurface
import com.metrolist.shared.ui.components.focusOutline
import com.metrolist.shared.ui.components.forArtwork
import com.metrolist.shared.ui.components.isDark
import com.metrolist.shared.ui.components.isLikedAsState
import com.metrolist.shared.ui.components.miniPlayerBackgroundOverBackdrop
import com.metrolist.shared.ui.components.miniPlayerContainerColor
import com.metrolist.shared.ui.components.rememberTrackMarquee
import com.metrolist.shared.ui.components.sliders.collectPlaybackDisplayState
import com.metrolist.shared.ui.components.sliders.progressAtPixel
import com.metrolist.shared.ui.components.sliders.progressStepDelayMs
import com.metrolist.shared.ui.design.expressive.components.ExpressiveMiniPlayer
import com.metrolist.shared.ui.design.expressive.components.expressiveMiniPlayerHeight
import com.metrolist.shared.ui.haptics.HapticEvent
import com.metrolist.shared.ui.haptics.MetrolistHaptics
import com.metrolist.shared.ui.haptics.rememberMetrolistHaptics
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.player.shouldShowMusicVideoSurface
import com.metrolist.shared.ui.settings.ShrinkToFitWidth
import com.metrolist.shared.ui.settings.rememberMiniPlayerPreviewState
import com.metrolist.shared.ui.theme.dimmed
import com.metrolist.shared.ui.theme.getGradientColors
import com.metrolist.shared.ui.theme.spatialMotion
import com.metrolist.shared.ui.tv.tvFocusHighlight
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import timber.log.Timber
import kotlin.math.PI
import kotlin.math.absoluteValue
import kotlin.math.roundToInt

private val MiniPlayerProgressDiameter = 48.dp
private val WideMiniPlayerPreviewWidth = 840.dp

@UnstableApi
@Composable
fun MiniPlayer(
    useDesktopLayout: Boolean,
    isVisible: Boolean,
    modifier: Modifier = Modifier,
    onExpand: () -> Unit = {},
    onDpadExpand: () -> Unit = onExpand,
    bottomSheetState: BottomSheetState? = null,
    cardFocusRequester: FocusRequester? = null,
) {
    val playerConnection = LocalPlayerConnection.current ?: return

    val currentSong by playerConnection.currentSong.collectAsState(initial = null)
    val isPlaying by playerConnection.isPlaying.collectAsState(initial = false)
    val volume by playerConnection.volume.collectAsState(initial = 1f)
    val listenTogetherManager = LocalListenTogetherManager.current
    val listenTogetherRole by listenTogetherManager?.role?.collectAsState()
        ?: remember { mutableStateOf(ListenTogetherRoomRole.NONE) }
    val isInListenTogetherRoom by listenTogetherManager?.isInRoom?.collectAsState()
        ?: remember { mutableStateOf(false) }
    val isListenTogetherGuest = isInListenTogetherRoom && listenTogetherRole == ListenTogetherRoomRole.GUEST
    val isMuted = volume <= 0.01f
    val isPlaybackLoading by playerConnection.isPlaybackLoading.collectAsState(initial = false)
    val playbackResource by playerConnection.currentPlaybackResource.collectAsState(initial = null)
    val isLive = currentSong?.isLive == true || playbackResource?.isLive == true
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val isSheetExpanded by remember(bottomSheetState) {
        derivedStateOf { bottomSheetState?.isExpanded == true }
    }
    val miniPlayerActive = !isSheetExpanded && lifecycleState == Lifecycle.State.RESUMED
    val isExpressiveMiniPlayer = Settings.shared.miniPlayerType == MiniPlayerType.EXPRESSIVE && !useDesktopLayout
    val isModern = Settings.shared.miniPlayerType == MiniPlayerType.MODERN && !useDesktopLayout
    val expressiveProgressEnabled = isExpressiveMiniPlayer && Settings.shared.showExpressiveMiniPlayerProgress
    val progressActive = miniPlayerActive && (!isExpressiveMiniPlayer || expressiveProgressEnabled) && !useDesktopLayout && !isLive
    var progressWidthPx by remember { mutableIntStateOf(0) }
    val progressLengthPx =
        if (isModern || expressiveProgressEnabled) {
            (with(LocalDensity.current) { MiniPlayerProgressDiameter.toPx() } * PI).roundToInt()
        } else {
            progressWidthPx
        }
    val duration by playerConnection.duration.collectAsState(initial = 0L)
    val playbackSpeed by playerConnection.playbackSpeedFlow.collectPlaybackDisplayState(progressActive) { it }
    val isCasting by playerConnection.castState.collectPlaybackDisplayState(progressActive) { it.isConnected }
    val interpolationSpeed = if (isCasting) 1f else playbackSpeed
    val isProgressAnimating = progressActive && duration > 0L && isPlaying && !isPlaybackLoading
    val progress =
        key(
            playerConnection,
            currentSong?.id,
            progressActive,
            isLive,
            duration,
            interpolationSpeed,
            isProgressAnimating,
            progressLengthPx,
        ) {
            fun positionProgress(position: Long): Float =
                if (isLive) {
                    1f
                } else if (duration > 0L) {
                    progressAtPixel(position.toFloat() / duration, progressLengthPx)
                } else {
                    0f
                }

            produceState(remember { positionProgress(playerConnection.currentPosition.value) }) {
                if (!progressActive || duration <= 0L) return@produceState
                if (isProgressAnimating) {
                    var sampledPosition = playerConnection.currentPosition.value
                    var sampleAtMs = SystemClock.elapsedRealtime()
                    val stepDelayMs = progressStepDelayMs(duration, progressLengthPx, interpolationSpeed)
                    while (true) {
                        val nowMs = SystemClock.elapsedRealtime()
                        val newSample = playerConnection.currentPosition.value
                        if (newSample != sampledPosition) {
                            sampledPosition = newSample
                            sampleAtMs = nowMs
                        }
                        value =
                            positionProgress(
                                interpolatePlaybackPosition(
                                    sampledPositionMs = sampledPosition,
                                    elapsedRealtimeMs = (nowMs - sampleAtMs).coerceAtLeast(0L),
                                    playbackSpeed = interpolationSpeed,
                                    durationMs = duration,
                                ),
                            )
                        delay(stepDelayMs)
                    }
                } else {
                    playerConnection.currentPosition.collect { value = positionProgress(it) }
                }
            }
        }
    val bufferedProgress =
        playerConnection.bufferedProgress.collectPlaybackDisplayState(progressActive && !isModern && !isExpressiveMiniPlayer) {
            if (isLive) 1f else progressAtPixel(it, progressLengthPx)
        }
    val canSwipeNext by playerConnection.canSkipNext.collectAsState()
    val canSkipNext by playerConnection.canPressNext.collectAsState()
    val canSkipPrevious by playerConnection.canSkipPrevious.collectAsState(initial = false)
    val crossfadeState = if (miniPlayerActive) playerConnection.crossfadeState.collectAsState() else remember { mutableStateOf(null) }
    val isVideoModeActive by playerConnection.isVideoModeActive.collectAsState()
    val isVideoViewerVisible by playerConnection.isVideoViewerVisible.collectAsState()

    if (currentSong == null) return
    val metadataRevision by SongMetadataState.revision.collectAsState()
    val song = remember(currentSong, metadataRevision) { SongMetadataState.apply(currentSong!!) }
    val nextArtworkUrl by remember(crossfadeState, song.id) {
        derivedStateOf {
            val transition = crossfadeState.value ?: return@derivedStateOf null
            if (transition.progress >= 1f) {
                null
            } else if (transition.nextSong.id == song.id) {
                transition.outgoingSong?.previewThumbnailUrl
            } else {
                transition.nextSong.previewThumbnailUrl
            }
        }
    }
    val artworkCrossfadeProgress =
        remember(crossfadeState, song.id) {
            {
                val transition = crossfadeState.value
                if (transition?.nextSong?.id == song.id) 1f - transition.progress else transition?.progress ?: 0f
            }
        }

    val coroutineScope = rememberCoroutineScope()
    val hapticManager = rememberMetrolistHaptics()
    val context = LocalContext.current

    val layoutDirection = LocalLayoutDirection.current
    val dragOffset = remember { mutableStateOf(Offset.Zero) }
    var offsetResetJob by remember { mutableStateOf<Job?>(null) }
    val animationSpec = remember { spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow) }

    fun resetDragOffset() {
        offsetResetJob?.cancel()
        val startOffset = dragOffset.value
        offsetResetJob =
            coroutineScope.launch {
                Animatable(0f).animateTo(1f, spatialMotion(animationSpec)) {
                    dragOffset.value = startOffset * (1f - value)
                }
                dragOffset.value = Offset.Zero
            }
    }

    // At 73 percent sensitivity the multiplier is 1; it ranges from 1.73 at 0 to 0.73 at 100.
    val sensitivityFactor = (173f - Settings.shared.swipeSensitivity) / 100f
    val swipeThreshold = with(LocalDensity.current) { 100.dp.toPx() } * sensitivityFactor

    val marqueeModifier = rememberTrackMarquee(song.id, miniPlayerActive, 10_000L)
    val arcAlpha =
        animateFloatAsState(
            targetValue = if (isPlaying) 1f else 0.5f,
            label = "arcAlpha",
        )
    val miniPlayerHeight =
        when {
            useDesktopLayout -> DesktopMiniPlayerHeight
            isExpressiveMiniPlayer -> expressiveMiniPlayerHeight()
            isModern -> modernMiniPlayerHeight(LocalDensity.current)
            else -> classicMiniPlayerHeight()
        }

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(miniPlayerHeight)
                .then(
                    if (isModern || isExpressiveMiniPlayer) {
                        Modifier
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                            .padding(horizontal = ModernMiniPlayerHorizontalPadding)
                    } else {
                        Modifier
                    },
                ).miniPlayerGestures(
                    layoutDirection = layoutDirection,
                    hapticManager = hapticManager,
                    dragOffset = dragOffset,
                    onDragStart = {
                        offsetResetJob?.cancel()
                        dragOffset.value = Offset.Zero
                    },
                    onResetDragOffset = ::resetDragOffset,
                    swipeThreshold = swipeThreshold,
                    canSkipNext = canSwipeNext && !isListenTogetherGuest,
                    canSkipPrevious = canSkipPrevious && !isListenTogetherGuest,
                    onSkipNext = { playerConnection.skipToNextTrack() },
                    onSkipPrevious = { playerConnection.skipToPreviousTrack() },
                ),
    ) {
        val database: MusicDatabase = koinInject()
        val artist = song.artists.firstOrNull { !it.id.isNullOrBlank() }
        val artistId = artist?.id
        val buttonLayout = if (useDesktopLayout) MiniPlayerLayout.WIDE else Settings.shared.miniPlayerType.layout
        val isArtistSubscribed =
            if (miniPlayerActive && MiniPlayerButton.SUBSCRIBE in Settings.shared.miniPlayerButtons(buttonLayout)) {
                rememberArtistSubscription(database, artistId)
            } else {
                false
            }
        val subscribedMessage = stringResource(Res.string.subscribed_to_artist, artist?.displayName.orEmpty())
        val subscriptionError = stringResource(Res.string.error_occurred)
        val addToPlaylist = LocalPlaylistAdder.current
        val controls =
            MiniPlayerControls(
                isPlaying = isPlaying,
                isLoading = isPlaybackLoading && miniPlayerActive,
                canSkipNext = canSkipNext && !isListenTogetherGuest,
                canSkipPrevious = canSkipPrevious && !isListenTogetherGuest,
                isLiked = SongLikeState.isLikedAsState(song.id),
                isArtistSubscribed = isArtistSubscribed,
                onTogglePlay = {
                    if (isExpressiveMiniPlayer) {
                        hapticManager.perform(HapticEvent.PRESS)
                    } else {
                        hapticManager.toggle(if (isListenTogetherGuest) isMuted else !isPlaying)
                    }
                    if (isListenTogetherGuest) {
                        playerConnection.setVolume(if (volume > 0.01f) 0f else 1f)
                    } else {
                        playerConnection.togglePlayPause()
                    }
                },
                onSkipNext = {
                    hapticManager.perform(HapticEvent.PRESS)
                    playerConnection.skipToNext()
                },
                onSkipPrevious = { playerConnection.skipToPrevious() },
                onAddToPlaylist = { addToPlaylist(listOf(song)) },
                onSubscribeToggle =
                    if (artistId != null) {
                        {
                            toggleArtistSubscription(
                                coroutineScope,
                                database,
                                GlobalYouTubeRepository.instance,
                                artistId,
                                artist.displayName,
                                onSubscriptionChanged = { subscribed ->
                                    if (subscribed) Toast.makeText(context, subscribedMessage, Toast.LENGTH_SHORT).show()
                                },
                                onError = { Toast.makeText(context, subscriptionError, Toast.LENGTH_SHORT).show() },
                            )
                        }
                    } else {
                        null
                    },
                onLike = { SongLikeState.toggleLike(song) },
                playbackActionLabel =
                    if (isListenTogetherGuest) stringResource(if (isMuted) Res.string.unmute else Res.string.mute) else null,
                playbackActionIcon =
                    if (isListenTogetherGuest) {
                        if (isMuted) MetrolistIcons.AutoMirrored.Filled.VolumeOff else MetrolistIcons.AutoMirrored.Filled.VolumeUp
                    } else {
                        null
                    },
            )
        if (isExpressiveMiniPlayer) {
            ExpressiveMiniPlayer(
                song = song,
                controls = controls,
                active = miniPlayerActive,
                onExpand = {
                    hapticManager.perform(HapticEvent.PRESS)
                    onExpand()
                },
                swipeThresholdPx = swipeThreshold,
                isVisible = true,
                modifier =
                    Modifier
                        .then(if (cardFocusRequester != null) Modifier.focusRequester(cardFocusRequester) else Modifier)
                        .tvFocusHighlight(scale = 1f)
                        .graphicsLayer { translationX = dragOffset.value.x },
                onDpadExpand = {
                    hapticManager.perform(HapticEvent.PRESS)
                    onDpadExpand()
                },
                swipeEnabled = false,
                progress = { progress.value },
                progressAvailable = !isLive && duration > 0L,
            )
            return
        }
        MiniPlayerCard(
            useDesktopLayout = useDesktopLayout,
            currentSong = song,
            isLive = isLive,
            modifier = Modifier.onSizeChanged { progressWidthPx = it.width },
            marqueeModifier = marqueeModifier,
            nextArtworkUrl = nextArtworkUrl,
            active = miniPlayerActive,
            artworkCrossfadeProgress = artworkCrossfadeProgress,
            controls = controls,
            progress = { progress.value },
            bufferedProgress = { bufferedProgress.value },
            arcAlpha = arcAlpha,
            dragOffset = dragOffset,
            onExpand = {
                hapticManager.perform(HapticEvent.PRESS)
                onExpand()
            },
            onDpadExpand = {
                hapticManager.perform(HapticEvent.PRESS)
                onDpadExpand()
            },
            isListenTogetherGuest = isListenTogetherGuest,
            isMuted = isMuted,
            videoPlayer = playerConnection.videoPlayer,
            showVideo =
                shouldShowMusicVideoSurface(
                    isVideoModeActive = isVideoModeActive,
                    isVideoViewerVisible = isVideoViewerVisible,
                    hasVideo = playbackResource?.hasVideo == true,
                    presentationAllowed =
                        Settings.shared.playVideosInMiniPlayer &&
                            miniPlayerActive && isVisible,
                ),
            focusRequester = cardFocusRequester,
        )
    }
}

/** The mini player as the settings show it, with the renderer and colors of the real one and no actions. */
@UnstableApi
@Composable
internal fun MiniPlayerPreview(wide: Boolean) {
    val playerConnection = LocalPlayerConnection.current
    val noSong = remember { MutableStateFlow<SongItem?>(null) }
    val stopped = remember { MutableStateFlow(false) }
    val noTime = remember { MutableStateFlow(0L) }
    val currentSong by (playerConnection?.currentSong ?: noSong).collectAsState(initial = null)
    val isPlaying by (playerConnection?.isPlaying ?: stopped).collectAsState(initial = false)
    val position = (playerConnection?.currentPosition ?: noTime).collectAsState(initial = 0L)
    val duration = (playerConnection?.duration ?: noTime).collectAsState(initial = 0L)
    val displayedSong = currentSong?.let { SongMetadataState.displayed(it) }
    val state = rememberMiniPlayerPreviewState(displayedSong, isPlaying, { position.value }, { duration.value })
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val active = lifecycleState == Lifecycle.State.RESUMED
    if (Settings.shared.miniPlayerType == MiniPlayerType.EXPRESSIVE) {
        ExpressiveMiniPlayer(
            song = state.song,
            controls = state.controls,
            active = active,
            onExpand = {},
            swipeThresholdPx = 0f,
            isVisible = true,
            swipeEnabled = false,
            progress = state.progress,
            progressAvailable = !state.song.isLive,
            modifier = Modifier.padding(horizontal = ModernMiniPlayerHorizontalPadding),
        )
        return
    }
    val isModern = Settings.shared.miniPlayerType == MiniPlayerType.MODERN
    ShrinkToFitWidth(minWidth = if (wide) WideMiniPlayerPreviewWidth else 0.dp) {
        MiniPlayerCard(
            useDesktopLayout = wide,
            currentSong = state.song,
            modifier = if (isModern) Modifier.padding(horizontal = ModernMiniPlayerHorizontalPadding) else Modifier,
            isLive = state.song.isLive,
            marqueeModifier = rememberTrackMarquee(state.song.id, active, 10_000L),
            active = active,
            controls = state.controls,
            progress = state.progress,
            arcAlpha = remember(isPlaying) { mutableFloatStateOf(if (isPlaying) 1f else 0.5f) },
            dragOffset = remember { mutableStateOf(Offset.Zero) },
            onExpand = {},
            onDpadExpand = {},
            isListenTogetherGuest = false,
            isMuted = false,
            videoPlayer = null,
            showVideo = false,
            focusRequester = null,
        )
    }
}

private fun Modifier.miniPlayerGestures(
    layoutDirection: LayoutDirection,
    hapticManager: MetrolistHaptics,
    dragOffset: MutableState<Offset>,
    onDragStart: () -> Unit,
    onResetDragOffset: () -> Unit,
    swipeThreshold: Float,
    canSkipNext: Boolean,
    canSkipPrevious: Boolean,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
) = pointerInput(layoutDirection, swipeThreshold, canSkipNext, canSkipPrevious) {
    var accumulatedX = 0f

    detectHorizontalDragGestures(
        onDragStart = {
            accumulatedX = 0f
            onDragStart()
        },
        onDragCancel = {
            onResetDragOffset()
        },
        onHorizontalDrag = { change, dragAmount ->
            val adjustedDragAmount =
                if (layoutDirection == LayoutDirection.Rtl) -dragAmount else dragAmount
            val tryingToSwipeRight = adjustedDragAmount > 0
            val tryingToSwipeLeft = adjustedDragAmount < 0
            val allowLeft = tryingToSwipeLeft && canSkipNext
            val allowRight = tryingToSwipeRight && canSkipPrevious

            val canReturnToCenter =
                (tryingToSwipeRight && !canSkipPrevious && dragOffset.value.x < 0) ||
                    (tryingToSwipeLeft && !canSkipNext && dragOffset.value.x > 0)

            if (allowLeft || allowRight || canReturnToCenter) {
                accumulatedX += adjustedDragAmount
                dragOffset.value = Offset(accumulatedX, 0f)
                change.consume()
            }
        },
        onDragEnd = {
            onHorizontalDragEnd(
                currentOffset = dragOffset.value.x,
                swipeThreshold = swipeThreshold,
                hapticManager = hapticManager,
                canSkipNext = canSkipNext,
                canSkipPrevious = canSkipPrevious,
                onSkipNext = onSkipNext,
                onSkipPrevious = onSkipPrevious,
            )
            onResetDragOffset()
        },
    )
}

private fun onHorizontalDragEnd(
    currentOffset: Float,
    swipeThreshold: Float,
    hapticManager: MetrolistHaptics,
    canSkipNext: Boolean,
    canSkipPrevious: Boolean,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
) {
    if (currentOffset.absoluteValue > swipeThreshold) {
        if (currentOffset > 0 && canSkipPrevious) {
            Timber.tag("Haptics").d("Trigger MiniPlayer swipe previous")
            hapticManager.perform(HapticEvent.CONFIRM)
            onSkipPrevious()
        } else if (currentOffset < 0 && canSkipNext) {
            Timber.tag("Haptics").d("Trigger MiniPlayer swipe next")
            hapticManager.perform(HapticEvent.CONFIRM)
            onSkipNext()
        }
    }
}

@UnstableApi
@Composable
internal fun MiniPlayerCard(
    useDesktopLayout: Boolean,
    currentSong: SongItem,
    modifier: Modifier = Modifier,
    isLive: Boolean = false,
    marqueeModifier: Modifier,
    nextArtworkUrl: String? = null,
    artworkCrossfadeProgress: () -> Float = { 0f },
    active: Boolean = true,
    controls: MiniPlayerControls,
    progress: () -> Float,
    bufferedProgress: () -> Float = { 0f },
    arcAlpha: State<Float>,
    dragOffset: State<Offset>,
    onExpand: () -> Unit,
    onDpadExpand: () -> Unit,
    isListenTogetherGuest: Boolean,
    isMuted: Boolean,
    videoPlayer: androidx.media3.common.Player?,
    showVideo: Boolean,
    focusRequester: FocusRequester?,
) {
    val miniPlayerBlurRadiusPx = with(LocalDensity.current) { 60.dp.toPx() }
    val previousLabel = stringResource(Res.string.previous)
    val nextLabel = stringResource(Res.string.next)
    val isTv = LocalIsTv.current
    val artworkUrl = currentSong.previewThumbnailUrl
    val settings = Settings.shared
    val background = settings.displayedMiniPlayerBackground(settings.miniPlayerType).forArtwork(artworkUrl)
    val useGradientMiniPlayer = background == MiniPlayerBackground.GRADIENT
    val context = LocalContext.current
    var gradientColors by remember(artworkUrl) { mutableStateOf<List<Color>>(emptyList()) }
    LaunchedEffect(artworkUrl, useGradientMiniPlayer, active) {
        if (!useGradientMiniPlayer || artworkUrl == null) {
            gradientColors = emptyList()
        } else if (active) {
            gradientColors =
                try {
                    PlayerColorExtractor.extractColors(context, context.imageLoader, artworkUrl, Color.Black)?.gradient.orEmpty()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    emptyList()
                }
        }
    }
    val backgroundColor = miniPlayerContainerColor(background, MaterialTheme.colorScheme.surfaceContainer)
    val contentColor = if (background.isDark) Color.White else MaterialTheme.colorScheme.onSurface
    val secondaryContentColor = contentColor.dimmed(0.7f)
    val buttonBorderColor = contentColor.copy(alpha = 0.3f)
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val isPressed by interactionSource.collectIsPressedAsState()

    val miniPlayerType = settings.miniPlayerType
    val isModern = miniPlayerType == MiniPlayerType.MODERN && !useDesktopLayout

    val animatedScale =
        animateFloatAsState(
            targetValue = if (isPressed) 0.98f else 1f,
            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
            label = "miniPlayerScale",
        )

    val miniPlayerHeight =
        if (useDesktopLayout) {
            DesktopMiniPlayerHeight
        } else if (isModern) {
            modernMiniPlayerHeight(LocalDensity.current)
        } else {
            classicMiniPlayerHeight()
        }

    val cornerRadius =
        if (useDesktopLayout) {
            0.dp
        } else if (isModern) {
            miniPlayerHeight / 2
        } else {
            16.dp
        }

    PlayerSheetSurface(
        modifier =
            modifier
                .fillMaxWidth()
                .height(miniPlayerHeight)
                .graphicsLayer {
                    translationX = dragOffset.value.x
                    scaleX = animatedScale.value
                    scaleY = animatedScale.value
                }.bloodAccentDrips(
                    seed = 5.4f,
                    dripLength = 6.dp,
                    count = 4,
                    enabled = !useDesktopLayout,
                    color = BloodPalette.Primary,
                ).clip(RoundedCornerShape(cornerRadius))
                .then(if (!isTv && focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .focusProperties { canFocus = !isTv }
                .testTag("mini_player_card")
                .focusOutline(RoundedCornerShape(cornerRadius), borderWidth = 4.dp)
                .semantics { selected = isFocused }
                .onPreviewKeyEvent { event ->
                    if (isFocused && event.type == KeyEventType.KeyUp && (event.key == Key.Enter || event.key == Key.DirectionCenter)) {
                        onDpadExpand()
                        true
                    } else {
                        false
                    }
                }.clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onExpand,
                ).semantics {
                    customActions =
                        buildList {
                            if (controls.canSkipPrevious) {
                                add(
                                    CustomAccessibilityAction(previousLabel) {
                                        controls.onSkipPrevious()
                                        true
                                    },
                                )
                            }
                            if (controls.canSkipNext) {
                                add(
                                    CustomAccessibilityAction(nextLabel) {
                                        controls.onSkipNext()
                                        true
                                    },
                                )
                            }
                        }
                },
        cornerRadius = cornerRadius,
        elevation = 8.dp,
        color = backgroundColor,
        border =
            if (isModern) {
                BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
            } else {
                null
            },
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (background == MiniPlayerBackground.BLURRED_ARTWORK) {
                Box(Modifier.matchParentSize().miniPlayerBackgroundOverBackdrop()) {
                    BlurredArtworkBackground(
                        url = artworkUrl,
                        modifier = Modifier.matchParentSize(),
                        blurRadiusPx = miniPlayerBlurRadiusPx,
                        crossfade = true,
                    )
                    Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.45f)))
                }
            }

            if (useGradientMiniPlayer) {
                // The theme color stands in until the cover's colors are ready, and for a song without a cover.
                val themeColor = MaterialTheme.colorScheme.primary
                val colors = gradientColors.ifEmpty { remember(themeColor) { getGradientColors(themeColor) } }
                Box(
                    Modifier
                        .fillMaxSize()
                        .miniPlayerBackgroundOverBackdrop()
                        .background(Brush.horizontalGradient(colors))
                        .background(Color.Black.copy(alpha = 0.15f)),
                )
            }

            MiniPlayerContent(
                useDesktopLayout = useDesktopLayout,
                active = active,
                isLive = isLive,
                metadataModifier =
                    if (isTv) {
                        Modifier
                            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                            .tvFocusHighlight(scale = 1f, outlined = true)
                            .clickable(onClick = onDpadExpand)
                    } else {
                        Modifier
                    },
                currentSong = currentSong,
                marqueeModifier = marqueeModifier,
                artworkUrl = artworkUrl,
                nextArtworkUrl = nextArtworkUrl,
                artworkCrossfadeProgress = artworkCrossfadeProgress,
                controls = controls,
                progress = progress,
                arcAlpha = arcAlpha,
                contentColor = contentColor,
                secondaryContentColor = secondaryContentColor,
                buttonBorderColor = buttonBorderColor,
                miniPlayerType = miniPlayerType,
                isListenTogetherGuest = isListenTogetherGuest,
                isMuted = isMuted,
                videoPlayer = videoPlayer,
                showVideo = showVideo,
            )

            if (!isModern && !useDesktopLayout) {
                val bloodVisuals = rememberBloodVisualsEnabled()
                val progressColor = if (bloodVisuals) BloodPalette.Accent else MaterialTheme.colorScheme.primary
                val progressBrush =
                    remember(bloodVisuals, progressColor) {
                        if (bloodVisuals) {
                            Brush.horizontalGradient(listOf(BloodPalette.DeepBlood, BloodPalette.Primary, BloodPalette.Bright))
                        } else {
                            Brush.horizontalGradient(listOf(progressColor, progressColor))
                        }
                    }
                Box(
                    modifier =
                        Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(3.dp)
                            .graphicsLayer()
                            .background(contentColor.copy(alpha = 0.08f))
                            .drawBehind {
                                fun drawProgress(
                                    fraction: Float,
                                    color: Color,
                                ) {
                                    val width = size.width * fraction.coerceIn(0f, 1f)
                                    drawRect(
                                        color = color,
                                        size = Size(width, size.height),
                                    )
                                }
                                drawProgress(bufferedProgress(), progressColor.copy(alpha = 0.38f))
                                val filledWidth = size.width * progress().coerceIn(0f, 1f)
                                drawRect(
                                    brush = progressBrush,
                                    size = Size(filledWidth, size.height),
                                )
                            },
                )
            }
        }
    }
}

@Composable
private fun MiniPlayerContent(
    useDesktopLayout: Boolean,
    active: Boolean,
    modifier: Modifier = Modifier,
    isLive: Boolean = false,
    metadataModifier: Modifier,
    currentSong: SongItem,
    marqueeModifier: Modifier,
    artworkUrl: String?,
    nextArtworkUrl: String?,
    artworkCrossfadeProgress: () -> Float,
    controls: MiniPlayerControls,
    progress: () -> Float,
    arcAlpha: State<Float>,
    contentColor: Color,
    secondaryContentColor: Color,
    buttonBorderColor: Color,
    miniPlayerType: MiniPlayerType,
    isListenTogetherGuest: Boolean,
    isMuted: Boolean,
    videoPlayer: androidx.media3.common.Player?,
    showVideo: Boolean,
) {
    if (useDesktopLayout) {
        DesktopMiniPlayerContent(
            song = currentSong,
            isPlaying = controls.isPlaying,
            isLoading = controls.isLoading,
            isGuest = isListenTogetherGuest,
            isMuted = isMuted,
            active = active,
            onTogglePlayPause = controls.onTogglePlay,
            marqueeModifier = marqueeModifier,
            contentColor = contentColor,
            secondaryContentColor = secondaryContentColor,
            modifier = modifier,
            artwork = {
                if (showVideo) {
                    MusicVideoSurface(
                        player = videoPlayer,
                        artworkUrl = artworkUrl,
                        fillContainer = true,
                        showControls = false,
                        modifier = Modifier.size(48.dp),
                    )
                } else {
                    CrossfadeArtwork(
                        currentUrl = artworkUrl,
                        nextUrl = nextArtworkUrl,
                        progress = artworkCrossfadeProgress,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)),
                        animate = active,
                    )
                }
            },
            actions = {
                MiniPlayerButtons(
                    layout = MiniPlayerLayout.WIDE,
                    buttons = Settings.shared.miniPlayerButtons(MiniPlayerLayout.WIDE),
                    controls = controls,
                    contentColor = secondaryContentColor,
                    borderColor = buttonBorderColor,
                )
            },
        )
    } else if (miniPlayerType == MiniPlayerType.MODERN) {
        ModernMiniPlayerContent(
            modifier = modifier,
            metadataModifier = metadataModifier,
            currentSong = currentSong,
            isLive = isLive,
            marqueeModifier = marqueeModifier,
            artworkUrl = artworkUrl,
            nextArtworkUrl = nextArtworkUrl,
            artworkCrossfadeProgress = artworkCrossfadeProgress,
            controls = controls,
            progress = progress,
            arcAlpha = arcAlpha,
            contentColor = contentColor,
            secondaryContentColor = secondaryContentColor,
            buttonBorderColor = buttonBorderColor,
            isListenTogetherGuest = isListenTogetherGuest,
            isMuted = isMuted,
            videoPlayer = videoPlayer,
            showVideo = showVideo,
        )
    } else {
        VintageMiniPlayerContent(
            modifier = modifier,
            metadataModifier = metadataModifier,
            currentSong = currentSong,
            isLive = isLive,
            marqueeModifier = marqueeModifier,
            artworkUrl = artworkUrl,
            nextArtworkUrl = nextArtworkUrl,
            artworkCrossfadeProgress = artworkCrossfadeProgress,
            controls = controls,
            contentColor = contentColor,
            secondaryContentColor = secondaryContentColor,
            videoPlayer = videoPlayer,
            showVideo = showVideo,
        )
    }
}

@Composable
private fun ModernMiniPlayerContent(
    modifier: Modifier = Modifier,
    metadataModifier: Modifier,
    currentSong: SongItem,
    isLive: Boolean = false,
    marqueeModifier: Modifier,
    artworkUrl: String?,
    nextArtworkUrl: String?,
    artworkCrossfadeProgress: () -> Float,
    controls: MiniPlayerControls,
    progress: () -> Float,
    arcAlpha: State<Float>,
    contentColor: Color,
    secondaryContentColor: Color,
    buttonBorderColor: Color,
    isListenTogetherGuest: Boolean,
    isMuted: Boolean,
    videoPlayer: androidx.media3.common.Player?,
    showVideo: Boolean,
) {
    val primaryColor = MaterialTheme.colorScheme.primary

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        PlayButtonWithProgress(
            isPlaying = controls.isPlaying,
            isLoading = controls.isLoading,
            progress = progress,
            thumbnailUrl = artworkUrl,
            nextThumbnailUrl = nextArtworkUrl,
            artworkCrossfadeProgress = artworkCrossfadeProgress,
            videoPlayer = videoPlayer,
            showVideo = showVideo,
            isListenTogetherGuest = isListenTogetherGuest,
            isMuted = isMuted,
            primaryColor = primaryColor,
            outlineColor = buttonBorderColor,
            onClick = controls.onTogglePlay,
            arcAlpha = arcAlpha,
        )

        Spacer(modifier = Modifier.width(14.dp))

        Column(
            modifier = Modifier.weight(1f).then(metadataModifier),
            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (isLive || currentSong.isLive) {
                    LiveBadge(compact = true)
                }
                Text(
                    text = currentSong.title,
                    color = contentColor,
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = marqueeModifier,
                )
            }

            Text(
                text = currentSong.artists.displayNames().ifBlank { stringResource(Res.string.unknown_artist) },
                color = secondaryContentColor,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = marqueeModifier,
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        MiniPlayerButtons(
            layout = MiniPlayerLayout.MODERN,
            buttons = Settings.shared.miniPlayerButtons(MiniPlayerLayout.MODERN),
            controls = controls,
            contentColor = secondaryContentColor,
            borderColor = buttonBorderColor,
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun VintageMiniPlayerContent(
    modifier: Modifier = Modifier,
    metadataModifier: Modifier,
    currentSong: SongItem,
    isLive: Boolean = false,
    marqueeModifier: Modifier,
    artworkUrl: String?,
    nextArtworkUrl: String?,
    artworkCrossfadeProgress: () -> Float,
    controls: MiniPlayerControls,
    contentColor: Color,
    secondaryContentColor: Color,
    videoPlayer: androidx.media3.common.Player?,
    showVideo: Boolean,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(8.dp)),
        ) {
            if (showVideo) {
                MusicVideoSurface(
                    player = videoPlayer,
                    artworkUrl = artworkUrl,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = 8.dp,
                    fillContainer = true,
                )
            } else {
                CrossfadeArtwork(
                    currentUrl = artworkUrl,
                    nextUrl = nextArtworkUrl,
                    progress = artworkCrossfadeProgress,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f).then(metadataModifier),
            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (isLive || currentSong.isLive) {
                    LiveBadge(compact = true)
                }
                Text(
                    text = currentSong.title,
                    color = contentColor,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = marqueeModifier,
                )
            }

            Text(
                text = currentSong.artists.displayNames().ifBlank { stringResource(Res.string.unknown_artist) },
                color = secondaryContentColor,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = marqueeModifier,
            )
        }

        MiniPlayerButtons(
            layout = MiniPlayerLayout.VINTAGE,
            buttons = Settings.shared.miniPlayerButtons(MiniPlayerLayout.VINTAGE),
            controls = controls,
            contentColor = contentColor,
            vintageIconSize = 28.dp,
            vintageSpacing = 8.dp,
        )
    }
}

@Composable
private fun PlayButtonWithProgress(
    isPlaying: Boolean,
    isListenTogetherGuest: Boolean,
    isMuted: Boolean,
    isLoading: Boolean,
    progress: () -> Float,
    thumbnailUrl: String?,
    nextThumbnailUrl: String?,
    artworkCrossfadeProgress: () -> Float,
    primaryColor: Color,
    outlineColor: Color,
    onClick: () -> Unit,
    arcAlpha: State<Float>,
    videoPlayer: androidx.media3.common.Player?,
    showVideo: Boolean,
) {
    val actionLabel =
        stringResource(
            when {
                isListenTogetherGuest && isMuted -> Res.string.unmute
                isListenTogetherGuest -> Res.string.mute
                isPlaying -> Res.string.pause
                else -> Res.string.play
            },
        )
    val trackColor = outlineColor.copy(alpha = 0.2f)
    val strokeWidth = 3.dp

    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier
                .size(MiniPlayerProgressDiameter)
                .graphicsLayer()
                .drawWithContent {
                    drawContent()
                    val stroke = Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round)
                    val diameter = size.minDimension
                    val topLeft = Offset((size.width - diameter) / 2, (size.height - diameter) / 2)

                    drawArc(
                        color = trackColor.copy(alpha = trackColor.alpha * arcAlpha.value),
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = Size(diameter, diameter),
                        style = stroke,
                    )
                    drawArc(
                        color = primaryColor.copy(alpha = primaryColor.alpha * arcAlpha.value),
                        startAngle = -90f,
                        sweepAngle = 360f * progress().coerceIn(0f, 1f),
                        useCenter = false,
                        topLeft = topLeft,
                        size = Size(diameter, diameter),
                        style = stroke,
                    )
                },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier =
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .testTag("mini_player_play")
                    .tvFocusHighlight(CircleShape, scale = 1.08f, borderWidth = 4.dp, outlined = true)
                    .semantics { contentDescription = actionLabel }
                    .clickable(role = Role.Button, onClick = onClick),
        ) {
            if (showVideo) {
                MusicVideoSurface(
                    player = videoPlayer,
                    artworkUrl = thumbnailUrl,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = 18.dp,
                    fillContainer = true,
                )
            } else {
                CrossfadeArtwork(
                    currentUrl = thumbnailUrl,
                    nextUrl = nextThumbnailUrl,
                    progress = artworkCrossfadeProgress,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (isLoading) {
                Box(
                    modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f), CircleShape),
                )
                ContainedLoadingIndicator(Modifier.size(32.dp))
            } else if (isListenTogetherGuest || !isPlaying) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.4f), CircleShape),
                )
                Icon(
                    imageVector =
                        if (isListenTogetherGuest) {
                            if (isMuted) {
                                MetrolistIcons.AutoMirrored.Filled.VolumeOff
                            } else {
                                MetrolistIcons.AutoMirrored.Filled.VolumeUp
                            }
                        } else {
                            MetrolistIcons.Outlined.PlayArrow
                        },
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
