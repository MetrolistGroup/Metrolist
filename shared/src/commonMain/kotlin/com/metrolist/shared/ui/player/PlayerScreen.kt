/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.mandatorySystemGestures
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidthIn
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.metrolist.shared.api.artwork.CanvasContentSource
import com.metrolist.shared.api.lyrics.LyricsUtils
import com.metrolist.shared.cast.CastState
import com.metrolist.shared.constants.QueuePeekHeight
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.action_like
import com.metrolist.shared.generated.resources.album_art
import com.metrolist.shared.generated.resources.cast
import com.metrolist.shared.generated.resources.collapse
import com.metrolist.shared.generated.resources.expand
import com.metrolist.shared.generated.resources.lyrics
import com.metrolist.shared.generated.resources.menu_seek_backward
import com.metrolist.shared.generated.resources.menu_seek_forward
import com.metrolist.shared.generated.resources.more_lyrics_options
import com.metrolist.shared.generated.resources.more_options
import com.metrolist.shared.generated.resources.next
import com.metrolist.shared.generated.resources.now_playing
import com.metrolist.shared.generated.resources.pause
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.playback_reconnecting
import com.metrolist.shared.generated.resources.previous
import com.metrolist.shared.generated.resources.queue
import com.metrolist.shared.generated.resources.repeat
import com.metrolist.shared.generated.resources.seek_feedback_description
import com.metrolist.shared.generated.resources.seek_feedback_seconds
import com.metrolist.shared.generated.resources.share
import com.metrolist.shared.generated.resources.sleep_timer
import com.metrolist.shared.generated.resources.small_album_art
import com.metrolist.shared.generated.resources.song
import com.metrolist.shared.generated.resources.switch_to_audio
import com.metrolist.shared.generated.resources.switch_to_video
import com.metrolist.shared.generated.resources.unknown
import com.metrolist.shared.generated.resources.unlike
import com.metrolist.shared.generated.resources.video
import com.metrolist.shared.playback.LocalPlayerSession
import com.metrolist.shared.playback.SleepTimerState
import com.metrolist.shared.settings.PlayerBackgroundStyle
import com.metrolist.shared.settings.PlayerThumbnailStyle
import com.metrolist.shared.settings.PlayerType
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.LocalPlayerImmersiveMode
import com.metrolist.shared.ui.components.BlurredArtworkBackground
import com.metrolist.shared.ui.components.BottomSheet
import com.metrolist.shared.ui.components.BottomSheetState
import com.metrolist.shared.ui.components.COLLAPSED_ANCHOR
import com.metrolist.shared.ui.components.CrossfadeArtwork
import com.metrolist.shared.ui.components.EXPANDED_ANCHOR
import com.metrolist.shared.ui.components.LiquidBackground
import com.metrolist.shared.ui.components.LoadingScreen
import com.metrolist.shared.ui.components.LocalPlayerAdaptiveBackdrop
import com.metrolist.shared.ui.components.LocalPlayerAppColorScheme
import com.metrolist.shared.ui.components.LocalPlayerArtworkPrefetchUrls
import com.metrolist.shared.ui.components.LocalPlayerBackdropIsDark
import com.metrolist.shared.ui.components.LocalPlayerControlBlendMode
import com.metrolist.shared.ui.components.PlayerControlColors
import com.metrolist.shared.ui.components.PlayerMenuAction
import com.metrolist.shared.ui.components.PlayerPrimaryControls
import com.metrolist.shared.ui.components.PopupVisibility
import com.metrolist.shared.ui.components.SheetCollapseBackHandler
import com.metrolist.shared.ui.components.SleepTimerDialog
import com.metrolist.shared.ui.components.TopRoundedSurfaceShape
import com.metrolist.shared.ui.components.VintageAudioVideoModeSwitcher
import com.metrolist.shared.ui.components.VintageClassicActionButtons
import com.metrolist.shared.ui.components.VintageClassicBottomBar
import com.metrolist.shared.ui.components.VintageClassicControls
import com.metrolist.shared.ui.components.VintageClassicControlsText
import com.metrolist.shared.ui.components.VintagePlayerControls
import com.metrolist.shared.ui.components.adaptivePlayerControlContainerColor
import com.metrolist.shared.ui.components.adaptivePlayerControlContentColor
import com.metrolist.shared.ui.components.adjacentArtworkUrls
import com.metrolist.shared.ui.components.classicPlayerControlContainerColor
import com.metrolist.shared.ui.components.classicPlayerControlContentColor
import com.metrolist.shared.ui.components.focusOutline
import com.metrolist.shared.ui.components.formatSleepTimerRemaining
import com.metrolist.shared.ui.components.hasPreviousTrack
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.components.isLightPlayerAppTheme
import com.metrolist.shared.ui.components.lyrics.LocalCompactPlayerLyrics
import com.metrolist.shared.ui.components.lyrics.LyricsContrastScrim
import com.metrolist.shared.ui.components.lyrics.LyricsOffsetEditor
import com.metrolist.shared.ui.components.nextArtworkUrl
import com.metrolist.shared.ui.components.playbackMarquee
import com.metrolist.shared.ui.components.playerAccentContainerColor
import com.metrolist.shared.ui.components.playerAccentContentColor
import com.metrolist.shared.ui.components.playerControlBlend
import com.metrolist.shared.ui.components.playerControlContentColor
import com.metrolist.shared.ui.components.playerInactiveControlContainerColor
import com.metrolist.shared.ui.components.playerOnAccentContentColor
import com.metrolist.shared.ui.components.previousArtworkUrl
import com.metrolist.shared.ui.components.rememberBottomSheetState
import com.metrolist.shared.ui.components.rememberTrackMarquee
import com.metrolist.shared.ui.components.sheetBackContent
import com.metrolist.shared.ui.components.usesAdaptiveMonochromePlayerControls
import com.metrolist.shared.ui.haptics.HapticEvent
import com.metrolist.shared.ui.haptics.rememberMetrolistHaptics
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.navigation.blockInput
import com.metrolist.shared.ui.navigation.rememberNavigationMotion
import com.metrolist.shared.ui.theme.ComponentShapes
import com.metrolist.shared.ui.theme.LocalPlayerDarkThemeColorScheme
import com.metrolist.shared.ui.utils.supportsNativeBlur
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.viewmodels.PlayerViewModel
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private const val ARTWORK_TRACK_CHANGE_TIMEOUT_MS = 5_000L
private const val ARTWORK_RESTART_POSITION_DELTA_MS = 1_000L
private const val ARTWORK_FLING_VELOCITY_THRESHOLD_PX_PER_SECOND = 500f

/** Gap between adjacent artwork panes during a swipe. */
private val ARTWORK_SWIPE_PANE_SPACING = 32.dp

@Stable
internal class FullscreenArtworkSwipeState {
    var offsetFraction by mutableFloatStateOf(0f)
    var holdSide by mutableIntStateOf(0)
    var leftUrl by mutableStateOf<String?>(null)
    var rightUrl by mutableStateOf<String?>(null)

    fun reset() {
        offsetFraction = 0f
        holdSide = 0
        leftUrl = null
        rightUrl = null
    }
}

@Composable
private fun FullscreenSwipePreviewArtwork(url: String) {
    Box(Modifier.fillMaxSize()) {
        AsyncImage(
            url = url,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.35f),
                        0.2f to Color.Black.copy(alpha = 0.08f),
                        0.55f to Color.Black.copy(alpha = 0.25f),
                        0.78f to Color.Black.copy(alpha = 0.65f),
                        1f to Color.Black.copy(alpha = 0.82f),
                    ),
                ),
        )
    }
}

/** Share of the width the soft edge between the two covers spreads over. */
private const val FULLSCREEN_SWIPE_FEATHER = 0.63f

/**
 * Reveals the neighboring cover through a soft horizontal gradient that follows the finger, so the two covers blend
 * instead of meeting at a hard edge. [fromLeft] is the side the neighbor comes from and [reveal] is 0..1.
 */
private fun Modifier.fullscreenSwipeReveal(
    fromLeft: Boolean,
    reveal: () -> Float,
): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val t = reveal().coerceIn(0f, 1f)
            val feather = (size.width * FULLSCREEN_SWIPE_FEATHER).coerceAtLeast(1f)
            // The edge starts and ends fully outside the screen so the cover is fully hidden at 0 and fully shown at 1.
            val travel = -feather / 2f + t * (size.width + feather)
            val edge = if (fromLeft) travel else size.width - travel
            val brush =
                if (fromLeft) {
                    Brush.horizontalGradient(
                        listOf(Color.Black, Color.Transparent),
                        startX = edge - feather / 2f,
                        endX = edge + feather / 2f,
                    )
                } else {
                    Brush.horizontalGradient(
                        listOf(Color.Transparent, Color.Black),
                        startX = edge - feather / 2f,
                        endX = edge + feather / 2f,
                    )
                }
            drawRect(brush = brush, blendMode = BlendMode.DstIn)
        }

@Composable
private fun FullscreenSwipeAdjacentOverlay(
    state: FullscreenArtworkSwipeState,
    previewContent: @Composable (url: String) -> Unit,
) {
    state.leftUrl?.let { url ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .zIndex(if (state.holdSide == -1) 1f else 0f)
                    .graphicsLayer {
                        val held = state.holdSide == -1
                        alpha = if (held || state.offsetFraction > 0f) 1f else 0f
                    }.fullscreenSwipeReveal(fromLeft = true) {
                        if (state.holdSide == -1) 1f else state.offsetFraction
                    },
        ) {
            previewContent(url)
        }
    }
    state.rightUrl?.let { url ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .zIndex(if (state.holdSide == 1) 1f else 0f)
                    .graphicsLayer {
                        val held = state.holdSide == 1
                        alpha = if (held || state.offsetFraction < 0f) 1f else 0f
                    }.fullscreenSwipeReveal(fromLeft = false) {
                        if (state.holdSide == 1) 1f else -state.offsetFraction
                    },
        ) {
            previewContent(url)
        }
    }
}

/** Shows neighboring artwork during swipes, respecting RTL and optional landscape padding. */
@Composable
internal fun ArtworkSwipeBox(
    enabled: Boolean,
    sensitivity: Float,
    canNavigatePrevious: Boolean,
    canNavigateNext: Boolean,
    previousArtworkUrl: String?,
    nextArtworkUrl: String?,
    trackKey: String?,
    trackArtworkUrl: String?,
    replacementArtworkReady: Boolean,
    currentPositionFlow: StateFlow<Long>,
    playbackTrackKey: () -> String?,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.Center,
    swipeEdgePadding: Dp = 0.dp,
    fullscreenSwipeState: FullscreenArtworkSwipeState? = null,
    adjacentArtwork: @Composable BoxScope.(url: String) -> Unit,
    overlay: @Composable BoxScope.() -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val leftPaneUrl = if (isRtl) nextArtworkUrl else previousArtworkUrl
    val rightPaneUrl = if (isRtl) previousArtworkUrl else nextArtworkUrl
    val onSettleFromLeft by rememberUpdatedState(if (isRtl) onNext else onPrevious)
    val onSettleFromRight by rememberUpdatedState(if (isRtl) onPrevious else onNext)
    val currentTrackKey by rememberUpdatedState(trackKey)
    val currentTrackArtworkUrl by rememberUpdatedState(trackArtworkUrl)
    val currentPlaybackTrackKey by rememberUpdatedState(playbackTrackKey)
    val currentReplacementArtworkReady by rememberUpdatedState(replacementArtworkReady)
    // Keep gesture callbacks current across track changes.
    val currentLeftPaneUrl by rememberUpdatedState(leftPaneUrl)
    val currentRightPaneUrl by rememberUpdatedState(rightPaneUrl)
    // Navigation follows queue position even when a neighbor has no distinct artwork.
    val currentCanSettleFromLeft by rememberUpdatedState(if (isRtl) canNavigateNext else canNavigatePrevious)
    val currentCanSettleFromRight by rememberUpdatedState(if (isRtl) canNavigatePrevious else canNavigateNext)

    var containerWidthPx by remember { mutableFloatStateOf(0f) }
    val paneSpacingPx =
        if (fullscreenSwipeState != null) {
            0f
        } else {
            with(LocalDensity.current) { ARTWORK_SWIPE_PANE_SPACING.toPx() }
        }
    val currentPaneSpacingPx by rememberUpdatedState(paneSpacingPx)
    val edgePaddingPx = with(LocalDensity.current) { swipeEdgePadding.toPx() }
    // Width of the artwork's travel lane.
    val paneWidthPx = (containerWidthPx - 2 * edgePaddingPx).coerceAtLeast(0f)
    val offset = remember { Animatable(0f) }
    var isDragging by remember { mutableStateOf(false) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    val displayedOffsetPx = if (isDragging) dragOffsetPx else offset.value
    val scope = rememberCoroutineScope()
    val settleSpec =
        remember { spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium) }

    // Freeze neighboring artwork URLs until the track-change animation completes.
    var frozenLeftUrl by remember { mutableStateOf<String?>(null) }
    var frozenRightUrl by remember { mutableStateOf<String?>(null) }
    var freezePanes by remember { mutableStateOf(false) }
    // Hold settled artwork until replacement loads (-1 = left, 1 = right, 0 = none).
    var holdSide by remember { mutableStateOf(0) }
    // Cancel obsolete settles so older swipes cannot reset newer state.
    var settleJob by remember { mutableStateOf<Job?>(null) }
    var settleGeneration by remember { mutableIntStateOf(0) }
    // Block another navigation until playback confirms the requested entry.
    val navigationRequested = remember { mutableStateOf(false) }
    val shownLeftUrl = if (freezePanes) frozenLeftUrl else leftPaneUrl
    val shownRightUrl = if (freezePanes) frozenRightUrl else rightPaneUrl
    val travelPx = paneWidthPx + paneSpacingPx
    val swipeOffsetFraction = if (travelPx > 0f) (displayedOffsetPx / travelPx).coerceIn(-1f, 1f) else 0f

    SideEffect {
        fullscreenSwipeState?.let { state ->
            state.offsetFraction = if (enabled) swipeOffsetFraction else 0f
            state.holdSide = if (enabled) holdSide else 0
            state.leftUrl = if (enabled) shownLeftUrl else null
            state.rightUrl = if (enabled) shownRightUrl else null
        }
    }
    DisposableEffect(fullscreenSwipeState) {
        onDispose { fullscreenSwipeState?.reset() }
    }

    Box(
        contentAlignment = contentAlignment,
        modifier =
            modifier
                .then(if (swipeEdgePadding > 0.dp) Modifier.clipToBounds() else Modifier)
                .onSizeChanged { containerWidthPx = it.width.toFloat() }
                .pointerInput(enabled, sensitivity, swipeEdgePadding, isRtl) {
                    if (!enabled) return@pointerInput
                    val velocityTracker = VelocityTracker()

                    fun clampDragOffset(value: Float): Float {
                        val travel = (size.width.toFloat() - 2 * edgePaddingPx).coerceAtLeast(0f) + currentPaneSpacingPx
                        val minOffset = if (currentCanSettleFromRight) -travel else 0f
                        val maxOffset = if (currentCanSettleFromLeft) travel else 0f
                        return value.coerceIn(minOffset, maxOffset)
                    }

                    fun launchSettle(
                        settleDirection: Int,
                        keyAtDragStart: String?,
                        leftAtRelease: String?,
                        rightAtRelease: String?,
                        paneWidth: Float,
                        velocityX: Float,
                        offsetAtRelease: Float,
                    ) {
                        navigationRequested.value = settleDirection != 0
                        val generation = ++settleGeneration
                        settleJob =
                            scope.launch {
                                suspend fun awaitTrackHandoff(
                                    positionBeforeNavigation: Long,
                                    previewUrl: String,
                                ): Boolean? {
                                    // UI queue updates can lag a backend position reset during a skip.
                                    val transition =
                                        withTimeoutOrNull(ARTWORK_TRACK_CHANGE_TIMEOUT_MS) {
                                            combine(
                                                snapshotFlow { currentTrackKey },
                                                currentPositionFlow,
                                            ) { trackKey, position ->
                                                trackKey to position
                                            }.first { (trackKey, position) ->
                                                trackKey != keyAtDragStart ||
                                                    (
                                                        position < positionBeforeNavigation - ARTWORK_RESTART_POSITION_DELTA_MS &&
                                                            currentPlaybackTrackKey() == keyAtDragStart
                                                    )
                                            }
                                        } ?: return false
                                    val handoffTrackKey = transition.first
                                    if (settleGeneration != generation) return null
                                    navigationRequested.value = false
                                    if (handoffTrackKey == keyAtDragStart || currentTrackArtworkUrl != previewUrl) return false
                                    val artworkHandoff =
                                        withTimeoutOrNull(ARTWORK_TRACK_CHANGE_TIMEOUT_MS) {
                                            snapshotFlow { currentTrackKey to currentReplacementArtworkReady }
                                                .first { (trackKey, ready) -> trackKey != handoffTrackKey || ready }
                                        }
                                    return artworkHandoff?.first == handoffTrackKey
                                }

                                try {
                                    offset.snapTo(offsetAtRelease)
                                    if (settleGeneration == generation) isDragging = false
                                    if (settleDirection == 0 || currentPlaybackTrackKey() != keyAtDragStart) {
                                        offset.animateTo(0f, settleSpec)
                                        return@launch
                                    }
                                    val isFromLeft = settleDirection > 0
                                    val previewUrl = if (isFromLeft) leftAtRelease else rightAtRelease
                                    val navigate = if (isFromLeft) onSettleFromLeft else onSettleFromRight
                                    if (previewUrl == null) {
                                        if (currentPlaybackTrackKey() == keyAtDragStart) navigate()
                                        offset.animateTo(0f, settleSpec)
                                        return@launch
                                    }
                                    frozenLeftUrl = leftAtRelease
                                    frozenRightUrl = rightAtRelease
                                    freezePanes = true
                                    offset.animateTo(
                                        settleDirection * (paneWidth + currentPaneSpacingPx),
                                        settleSpec,
                                        initialVelocity =
                                            if (isFromLeft) {
                                                velocityX.coerceIn(0f, paneWidth * 1.5f)
                                            } else {
                                                velocityX.coerceIn(-paneWidth * 1.5f, 0f)
                                            },
                                    )
                                    if (currentPlaybackTrackKey() == keyAtDragStart) {
                                        val positionBeforeNavigation = currentPositionFlow.value
                                        navigate()
                                        holdSide = -settleDirection
                                        offset.snapTo(0f)
                                        if (awaitTrackHandoff(positionBeforeNavigation, previewUrl) == false &&
                                            settleGeneration == generation
                                        ) {
                                            holdSide = 0
                                        }
                                    } else {
                                        // Playback advanced during the gesture; never skip a second track.
                                        offset.snapTo(0f)
                                    }
                                } finally {
                                    // Only the active settle may clear held artwork state.
                                    if (settleGeneration == generation) {
                                        isDragging = false
                                        dragOffsetPx = 0f
                                        navigationRequested.value = false
                                        holdSide = 0
                                        freezePanes = false
                                    }
                                }
                            }
                    }

                    try {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val keyAtDragStart = currentTrackKey
                            velocityTracker.resetTracking()
                            velocityTracker.addPointerInputChange(down)
                            var overSlop = 0f
                            val drag =
                                awaitHorizontalTouchSlopOrCancellation(down.id) { change, amount ->
                                    overSlop = amount
                                    velocityTracker.addPointerInputChange(change)
                                    change.consume()
                                }
                            if (drag == null) {
                                velocityTracker.resetTracking()
                                return@awaitEachGesture
                            }
                            if (navigationRequested.value) {
                                velocityTracker.resetTracking()
                                return@awaitEachGesture
                            }

                            // Apply every pointer delta before handling release, so fast flicks cannot use stale offsets.
                            settleGeneration += 1
                            settleJob?.cancel()
                            settleJob = null
                            navigationRequested.value = false
                            holdSide = 0
                            freezePanes = false
                            isDragging = true
                            dragOffsetPx = 0f
                            var gestureOffsetPx = clampDragOffset(overSlop)
                            dragOffsetPx = gestureOffsetPx
                            val completed =
                                horizontalDrag(drag.id) { change ->
                                    velocityTracker.addPointerInputChange(change)
                                    gestureOffsetPx = clampDragOffset(gestureOffsetPx + change.positionChange().x)
                                    dragOffsetPx = gestureOffsetPx
                                    change.consume()
                                }
                            if (!completed) {
                                velocityTracker.resetTracking()
                                val offsetAtCancel = gestureOffsetPx
                                val generation = settleGeneration
                                settleJob =
                                    scope.launch {
                                        try {
                                            offset.snapTo(offsetAtCancel)
                                            if (settleGeneration == generation) isDragging = false
                                            offset.animateTo(0f, settleSpec)
                                        } finally {
                                            if (settleGeneration == generation) {
                                                isDragging = false
                                                dragOffsetPx = 0f
                                            }
                                        }
                                    }
                                return@awaitEachGesture
                            }

                            // The up event lets the tracker discard movement before a stationary hold.
                            currentEvent.changes.firstOrNull { it.changedToUpIgnoreConsumed() }?.let { release ->
                                velocityTracker.addPointerInputChange(release)
                            }
                            val velocityX = velocityTracker.calculateVelocity().x
                            velocityTracker.resetTracking()
                            val paneWidth = (size.width.toFloat() - 2 * edgePaddingPx).coerceAtLeast(0f)
                            val threshold = artworkSwipeThresholdPx(paneWidth + currentPaneSpacingPx, sensitivity)
                            val isFling =
                                velocityX >= ARTWORK_FLING_VELOCITY_THRESHOLD_PX_PER_SECOND ||
                                    velocityX <= -ARTWORK_FLING_VELOCITY_THRESHOLD_PX_PER_SECOND
                            val canLeftAtRelease = currentCanSettleFromLeft
                            val canRightAtRelease = currentCanSettleFromRight
                            val settleFromLeft =
                                canLeftAtRelease &&
                                    if (isFling) velocityX > 0f else gestureOffsetPx >= threshold
                            val settleFromRight =
                                canRightAtRelease &&
                                    if (isFling) velocityX < 0f else gestureOffsetPx <= -threshold
                            val leftAtRelease = currentLeftPaneUrl
                            val rightAtRelease = currentRightPaneUrl
                            val offsetAtRelease = gestureOffsetPx
                            val settleDirection =
                                when {
                                    settleFromLeft -> 1
                                    settleFromRight -> -1
                                    else -> 0
                                }
                            launchSettle(
                                settleDirection = settleDirection,
                                keyAtDragStart = keyAtDragStart,
                                leftAtRelease = leftAtRelease,
                                rightAtRelease = rightAtRelease,
                                paneWidth = paneWidth,
                                velocityX = velocityX,
                                offsetAtRelease = offsetAtRelease,
                            )
                        }
                    } finally {
                        settleGeneration += 1
                        settleJob?.cancel()
                        settleJob = null
                        isDragging = false
                        dragOffsetPx = 0f
                        navigationRequested.value = false
                        holdSide = 0
                        freezePanes = false
                        frozenLeftUrl = null
                        frozenRightUrl = null
                        withContext(NonCancellable) {
                            offset.snapTo(0f)
                        }
                    }
                },
    ) {
        // Keep neighboring images loaded so they appear immediately during a swipe.
        if (enabled && fullscreenSwipeState == null) {
            shownLeftUrl?.let { url ->
                Box(
                    contentAlignment = contentAlignment,
                    modifier =
                        Modifier
                            .matchParentSize()
                            .padding(horizontal = swipeEdgePadding)
                            .zIndex(if (holdSide == -1) 1f else 0f)
                            .graphicsLayer {
                                alpha = if (holdSide == -1 || displayedOffsetPx != 0f) 1f else 0f
                                translationX =
                                    if (holdSide == -1) 0f else displayedOffsetPx - paneWidthPx - paneSpacingPx
                            },
                ) {
                    adjacentArtwork(url)
                }
            }
            shownRightUrl?.let { url ->
                Box(
                    contentAlignment = contentAlignment,
                    modifier =
                        Modifier
                            .matchParentSize()
                            .padding(horizontal = swipeEdgePadding)
                            .zIndex(if (holdSide == 1) 1f else 0f)
                            .graphicsLayer {
                                alpha = if (holdSide == 1 || displayedOffsetPx != 0f) 1f else 0f
                                translationX =
                                    if (holdSide == 1) 0f else displayedOffsetPx + paneWidthPx + paneSpacingPx
                            },
                ) {
                    adjacentArtwork(url)
                }
            }
        }
        Box(
            contentAlignment = contentAlignment,
            modifier = Modifier.graphicsLayer { translationX = displayedOffsetPx },
            content = content,
        )
        Box(
            contentAlignment = contentAlignment,
            modifier = Modifier.matchParentSize().zIndex(2f),
            content = overlay,
        )
    }
}

@Composable
internal fun Modifier.artworkSeekGestures(
    seekEnabled: Boolean,
    stepMs: Long,
    onTap: (() -> Unit)?,
    tapLabel: String?,
    progressive: Boolean = false,
    onSeek: (Long) -> Unit,
): Modifier {
    if (!seekEnabled && onTap != null) {
        return focusOutline(RoundedCornerShape(PlayerArtworkCornerRadius)).clickable(
            interactionSource = null,
            indication = null,
            onClickLabel = tapLabel,
            onClick = onTap,
        )
    }
    if (!seekEnabled) return this
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentProgressive by rememberUpdatedState(progressive)
    var skipMultiplier by remember { mutableStateOf(1) }
    var lastTapMark by remember { mutableStateOf<TimeMark?>(null) }
    return this
        .focusOutline(RoundedCornerShape(PlayerArtworkCornerRadius))
        .semantics {
            if (onTap != null) {
                role = Role.Button
                onClick(label = tapLabel) {
                    onTap()
                    true
                }
            }
        }.onKeyEvent { event ->
            if (onTap != null && (event.key == Key.Enter || event.key == Key.DirectionCenter || event.key == Key.Spacebar)) {
                if (event.type == KeyEventType.KeyUp) onTap()
                true
            } else {
                false
            }
        }.focusable(enabled = onTap != null)
        .pointerInput(stepMs) {
            detectTapGestures(
                onTap = { currentOnTap?.invoke() },
                onDoubleTap = { offset ->
                    val elapsedMs = lastTapMark?.elapsedNow()?.inWholeMilliseconds ?: Long.MAX_VALUE
                    skipMultiplier =
                        if (currentProgressive) nextSeekMultiplier(skipMultiplier, elapsedMs) else 1
                    lastTapMark = TimeSource.Monotonic.markNow()
                    val amount = stepMs * skipMultiplier
                    currentOnSeek(if (offset.x < size.width / 2f) -amount else amount)
                },
            )
        }
}

internal fun nextSeekMultiplier(
    previousMultiplier: Int,
    elapsedMs: Long,
    thresholdMs: Long = 1_000L,
): Int = if (elapsedMs in 0 until thresholdMs) previousMultiplier + 1 else 1

internal data class SeekFeedback(
    val deltaMs: Long,
    val nonce: Int,
)

@Composable
internal fun SeekFeedbackOverlay(
    feedback: SeekFeedback?,
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    val spatialSpec =
        MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val effectsSpec =
        MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val deltaMs = feedback?.deltaMs ?: 0L
    val forward = deltaMs >= 0L
    val label = stringResource(Res.string.seek_feedback_seconds, (abs(deltaMs) / 1000L).toInt())
    val directionLabel = stringResource(if (forward) Res.string.menu_seek_forward else Res.string.menu_seek_backward)
    val seekDescription = stringResource(Res.string.seek_feedback_description, directionLabel, label)
    val density = LocalDensity.current
    val nudgeDistance = with(density) { 12.dp.toPx() }
    val supportsBlur = supportsNativeBlur()
    val labelShadow =
        remember(density) {
            Shadow(
                color = Color.Black.copy(alpha = 0.55f),
                offset = Offset(0f, with(density) { 1.dp.toPx() }),
                blurRadius = with(density) { 6.dp.toPx() },
            )
        }

    val arrowNudge = remember { Animatable(0f) }
    LaunchedEffect(feedback?.nonce) {
        if (feedback == null) return@LaunchedEffect
        arrowNudge.snapTo(if (forward) nudgeDistance else -nudgeDistance)
        arrowNudge.animateTo(0f, animationSpec = spatialSpec)
    }

    AnimatedVisibility(
        visible = visible,
        enter = scaleIn(initialScale = 0.7f, animationSpec = spatialSpec) + fadeIn(animationSpec = effectsSpec),
        exit = scaleOut(targetScale = 0.9f, animationSpec = spatialSpec) + fadeOut(animationSpec = effectsSpec),
        modifier = modifier,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier =
                Modifier
                    .size(96.dp)
                    .semantics(mergeDescendants = true) {
                        contentDescription = seekDescription
                        liveRegion = LiveRegionMode.Polite
                    },
        ) {
            Box(modifier = Modifier.size(32.dp)) {
                if (supportsBlur) {
                    Icon(
                        imageVector = MetrolistIcons.Outlined.FastForward,
                        contentDescription = null,
                        tint = Color.Black.copy(alpha = 0.45f),
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .offset(y = 1.dp)
                                .blur(6.dp, BlurredEdgeTreatment.Unbounded)
                                .graphicsLayer {
                                    if (!forward) scaleX = -1f
                                    translationX = arrowNudge.value
                                },
                    )
                }
                Icon(
                    imageVector = MetrolistIcons.Outlined.FastForward,
                    contentDescription = null,
                    tint = Color.White,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                if (!forward) scaleX = -1f
                                translationX = arrowNudge.value
                            },
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = label,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, shadow = labelShadow),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalSharedTransitionApi::class)
@Composable
fun PlayerScreen(
    viewModel: PlayerViewModel,
    bottomSheetState: BottomSheetState,
    onClose: () -> Unit = {},
    onNavigateToAlbum: (String) -> Unit = {},
    onNavigateToArtist: (String) -> Unit = {},
    onNavigateToListenTogether: () -> Unit = {},
    onNavigateToIntegrations: () -> Unit = {},
    onOpenLyricsSettings: () -> Unit = {},
    modifier: Modifier = Modifier,
    requestPlayPauseFocus: Boolean = false,
    onPlayPauseFocusRequested: () -> Unit = {},
    onLyricsVisibleChange: (Boolean) -> Unit = {},
    isScreenVisible: Boolean = true,
    supportsLandscapeLyricsExpansion: Boolean = false,
    supportsLandscapeOverlayControls: Boolean = false,
    useTwoPanesOnLargePortrait: Boolean = false,
) {
    val isPlayerContentVisible by remember(bottomSheetState) {
        derivedStateOf { bottomSheetState.value > bottomSheetState.collapsedBound && !bottomSheetState.isCollapsed }
    }
    val playerContentState =
        resolvePlayerContentState(
            isContentVisible = isPlayerContentVisible,
            isSettledExpanded = bottomSheetState.isSettledExpanded,
            isScreenVisible = isScreenVisible,
        )
    val uiState by viewModel.uiState.collectWhilePlayerActive(isPlayerContentVisible && isScreenVisible)
    val windowSize = LocalWindowInfo.current.containerSize
    val isLandscape = windowSize.width > windowSize.height
    val isImmersive = Settings.shared.immersivePlayer
    val allowArtworkExpansion = !isImmersive || !isLandscape || uiState.isVideoModeActive
    val isFullscreen = uiState.isFullscreen && allowArtworkExpansion
    val playerThumbnailStyle = Settings.shared.playerThumbnailStyle
    val artworkRequestSize = playerArtworkRequestSize(windowSize, playerThumbnailStyle, isFullscreen)
    val onToggleFullscreen = viewModel::toggleFullscreen.takeIf { allowArtworkExpansion }
    LaunchedEffect(allowArtworkExpansion, uiState.isFullscreen) {
        if (!allowArtworkExpansion && uiState.isFullscreen) viewModel.setFullscreen(false)
    }
    val currentSongs = remember(viewModel) { viewModel.uiState.map { it.currentSong }.distinctUntilChanged() }
    val artworkPrefetchUrls by remember(viewModel) {
        viewModel.uiState.map { it.adjacentArtworkUrls() }.distinctUntilChanged()
    }.collectAsState(viewModel.uiState.value.adjacentArtworkUrls())
    val trackPresentation = rememberPlayerTrackPresentation(currentSongs, artworkRequestSize, artworkPrefetchUrls, isScreenVisible)
    val currentSong = trackPresentation.song
    val currentArtworkUrl = uiState.currentSong?.displayThumbnail
    val replacementArtworkReady =
        uiState.currentSong?.id == uiState.queueItems.getOrNull(uiState.currentQueueIndex)?.id &&
            (
                currentArtworkUrl.isNullOrBlank() ||
                    (!trackPresentation.isArtworkLoading && trackPresentation.artwork.url == currentArtworkUrl)
            )
    val repeatMode = uiState.repeatMode
    val isShuffleOn = uiState.isShuffleOn
    val duration = if (currentSong?.id == uiState.currentSong?.id) uiState.duration else currentSong?.duration ?: 0L
    val queueItems = uiState.queueItems
    val currentQueueIndex = uiState.currentQueueIndex
    val isLiked = currentSong?.isLiked == true
    // While the previous track stays on screen during an artwork load, song actions would target the next track.
    val displaysPlayingSong = currentSong?.id == uiState.currentSong?.id
    val toggleDisplayedLike = { if (displaysPlayingSong) viewModel.toggleLike() }
    val shareDisplayedSong = { if (displaysPlayingSong) viewModel.shareSong() }
    val copyDisplayedSongLink: (() -> Unit) -> Unit = { onCopied ->
        if (displaysPlayingSong && viewModel.copySongLink() != null) onCopied()
    }
    SideEffect { onLyricsVisibleChange(uiState.isLyricsVisible) }

    val platform = LocalPlayerPlatform.current
    val playerConnection = LocalPlayerSession.current
    val isReconnecting by playerConnection?.isReconnecting?.collectWhilePlayerActive(isPlayerContentVisible && isScreenVisible)
        ?: remember { mutableStateOf(false) }
    val isPlaybackLoading by playerConnection?.isPlaybackLoading?.collectWhilePlayerActive(isPlayerContentVisible && isScreenVisible)
        ?: remember { mutableStateOf(false) }
    val wantsPlayback by viewModel.wantsPlaybackState.collectWhilePlayerActive(isPlayerContentVisible && isScreenVisible)
    val volume by playerConnection?.volume?.collectWhilePlayerActive(isPlayerContentVisible && isScreenVisible)
        ?: remember { mutableFloatStateOf(1f) }
    val sleepTimerState by playerConnection?.sleepTimerState?.collectWhilePlayerActive(isPlayerContentVisible && isScreenVisible)
        ?: remember { mutableStateOf(SleepTimerState()) }
    val isPlayerConnected by playerConnection?.isConnected?.collectWhilePlayerActive(isPlayerContentVisible && isScreenVisible)
        ?: remember { mutableStateOf(false) }
    val playbackResource by playerConnection?.currentPlaybackResource?.collectWhilePlayerActive(isPlayerContentVisible && isScreenVisible)
        ?: remember { mutableStateOf(null) }
    val videoPlaybackResource by playerConnection?.videoPlaybackResource?.collectWhilePlayerActive(
        isPlayerContentVisible && isScreenVisible,
    )
        ?: remember { mutableStateOf(null) }

    LaunchedEffect(isPlayerContentVisible, isScreenVisible, playbackResource?.videoId, currentSong?.id) {
        val mediaId = playerConnection?.currentPlaybackResource?.value?.videoId
        val metadataId = currentSong?.id
        if (isPlayerContentVisible && isScreenVisible && mediaId != null && metadataId != null && mediaId != metadataId) {
            PlaybackEventLog.info(
                PlaybackEventKind.PLAYER,
                "Full player media and displayed metadata IDs differ.",
                videoId = mediaId,
                details =
                    mapOf(
                        "mediaId" to mediaId,
                        "metadataId" to metadataId,
                        "viewModelMetadataId" to
                            viewModel.uiState.value.currentSong
                                ?.id
                                .orEmpty(),
                        "isPlaybackLoading" to isPlaybackLoading.toString(),
                    ),
            )
        }
    }

    val isVideoViewerVisible by playerConnection?.isVideoViewerVisible?.collectWhilePlayerActive(isPlayerContentVisible && isScreenVisible)
        ?: remember { mutableStateOf(true) }
    val isListenTogetherGuest = platform.isListenTogetherGuest()
    val castState by playerConnection?.castState?.collectWhilePlayerActive(isPlayerContentVisible && isScreenVisible) ?: remember {
        mutableStateOf(
            CastState(),
        )
    }
    val isPlaying =
        uiState.isPlaying ||
            (wantsPlayback && !castState.isConnected && (isPlaybackLoading || playbackResource == null))
    var showDeviceConnectSheet by remember { mutableStateOf(false) }
    val openCastDialog = platform.rememberCastDialogLauncher { showDeviceConnectSheet = true }
    val isVideoModeActive by playerConnection?.isVideoModeActive?.collectWhilePlayerActive(isPlayerContentVisible && isScreenVisible)
        ?: remember { mutableStateOf(false) }
    val isVideoModeResolving by playerConnection?.isVideoModeResolving?.collectWhilePlayerActive(isPlayerContentVisible && isScreenVisible)
        ?: remember { mutableStateOf(false) }
    val showVideoButton =
        Settings.shared.showPlayerVideoButton && platform.supportsVideoPlayback &&
            shouldShowVideoButton(
                isListenTogetherGuest = isListenTogetherGuest,
                hideVideoSongs = Settings.shared.hideVideoSongs,
                videoPlaybackEnabled = Settings.shared.musicVideoPlaybackEnabled,
                songId = currentSong?.id,
                musicVideoType = currentSong?.musicVideoType,
                isLocalSong = currentSong?.isLocal == true,
                isUploadedSong = currentSong?.isUploaded == true,
            )

    var showPlayerMenu by remember { mutableStateOf(false) }
    var showSongDetails by remember { mutableStateOf(false) }
    var showSleepTimerDialog by remember { mutableStateOf(false) }
    var showLyricsMenu by remember { mutableStateOf(false) }
    var showLyricsOffsetEditor by rememberSaveable(currentSong?.id) { mutableStateOf(false) }
    val hapticManager = rememberMetrolistHaptics()
    var seekFeedback by remember { mutableStateOf<SeekFeedback?>(null) }
    var seekFeedbackVisible by remember { mutableStateOf(false) }
    val artworkSeekStepMs = Settings.shared.seekDurationSeconds * 1000L
    val onArtworkSeek: (Long) -> Unit = { deltaMs ->
        viewModel.seekBy(deltaMs)
        hapticManager.perform(HapticEvent.PRESS)
        seekFeedback = SeekFeedback(deltaMs = deltaMs, nonce = (seekFeedback?.nonce ?: 0) + 1)
    }
    LaunchedEffect(seekFeedback) {
        if (seekFeedback != null) {
            seekFeedbackVisible = true
            delay(650)
            seekFeedbackVisible = false
        }
    }
    val isPlayerBackHandlerEnabled by remember(bottomSheetState) {
        derivedStateOf { bottomSheetState.progress > 0.2f && !bottomSheetState.isDismissed }
    }

    val backClosesPlayer =
        !showLyricsOffsetEditor && !uiState.isLyricsExpanded && !uiState.isQueueVisible && !(isFullscreen && !uiState.isLyricsVisible)
    SheetCollapseBackHandler(
        state = bottomSheetState,
        enabled = isPlayerBackHandlerEnabled,
        collapses = backClosesPlayer,
    ) {
        when {
            showLyricsOffsetEditor -> showLyricsOffsetEditor = false
            uiState.isLyricsExpanded -> viewModel.setLyricsExpanded(false)
            uiState.isQueueVisible -> viewModel.setQueueVisible(false)
            isFullscreen && !uiState.isLyricsVisible -> viewModel.toggleFullscreen()
            else -> onClose()
        }
    }

    val isTv = LocalIsTv.current

    LaunchedEffect(bottomSheetState.isCollapsed, bottomSheetState.isDismissed) {
        if ((bottomSheetState.isCollapsed || bottomSheetState.isDismissed) && uiState.isFullscreen) {
            viewModel.setFullscreen(false)
        }
    }

    val windowWidth = with(LocalDensity.current) { windowSize.width.toDp() }
    val playerBackgroundBlurRadiusPx = with(LocalDensity.current) { 150.dp.toPx() }

    val artworkSwipeEnabled =
        shouldEnableArtworkSwipe(
            enabled = Settings.shared.swipeThumbnail,
            isTv = isTv,
            touchExplorationEnabled = platform.isTouchExplorationEnabled(),
        ) && !isListenTogetherGuest
    val shouldHideSystemBars =
        (isFullscreen && isPlayerContentVisible) ||
            (bottomSheetState.isExpanded && (isImmersive || uiState.isLyricsExpanded))

    val playerType = Settings.shared.playerType
    // Opt-in layout that moves the top bar actions into the bottom controls.
    val playerActionsAtBottom = Settings.shared.playerActionsAtBottom && playerType != PlayerType.CLASSIC
    val usesFullscreenThumbnail = playerThumbnailStyle == PlayerThumbnailStyle.FULLSCREEN
    val prefersTallCover = usesFullscreenThumbnail && !isLandscape
    val playbackNetwork by PlaybackNetworkStateStore.state.collectAsState()
    val artworkAllowedOnNetwork = Settings.shared.isAnimatedArtworkAllowedOnNetwork(playbackNetwork)
    val canvasLayers = remember(artworkAllowedOnNetwork) { CanvasLayers() }
    LaunchedEffect(
        playerThumbnailStyle,
        Settings.shared.enableAnimatedCovers,
        Settings.shared.isCanvasEnabled,
        Settings.shared.canvasEnabledSources,
        Settings.shared.canvasContentOrder,
        Settings.shared.youtubeCanvasQuality,
        Settings.shared.animatedCoverResolution,
    ) { canvasLayers.failed = emptySet() }
    LaunchedEffect(currentSong?.musicVideoCanvas) { canvasLayers.failed = emptySet() }
    val currentCanvasLayer =
        remember(
            currentSong,
            platform,
            canvasLayers.failed,
            artworkAllowedOnNetwork,
            Settings.shared.isCanvasEnabled,
            Settings.shared.enableAnimatedCovers,
            Settings.shared.canvasContentOrder,
            Settings.shared.canvasEnabledSources,
            Settings.shared.musicVideoPlaybackEnabled,
            Settings.shared.animatedCoverResolution,
            prefersTallCover,
        ) { if (artworkAllowedOnNetwork) canvasLayers.select(currentSong, platform, preferTall = prefersTallCover) else null }
    val canRenderCanvasThumbnail =
        Settings.shared.isCanvasEnabled && currentCanvasLayer != null && currentCanvasLayer.source != CanvasContentSource.APPLE_MUSIC
    val isArtworkCover = currentCanvasLayer?.source == CanvasContentSource.APPLE_MUSIC
    val renderAnimatedCover = artworkAllowedOnNetwork && canvasLayers.shouldRender(currentCanvasLayer, playerContentState)
    val artworkOverlayContent by rememberUpdatedState<@Composable (Modifier) -> Unit> { artworkModifier ->
        if (renderAnimatedCover && isArtworkCover && (!isTv || !uiState.isLyricsVisible)) {
            canvasLayers.Render(
                current = currentCanvasLayer,
                playing = isPlaying && !uiState.isLyricsVisible,
                onError = { layer -> viewModel.retryMusicVideoCanvas(layer.songId, layer.url) },
                modifier = artworkModifier,
            )
        }
    }
    // Move the same video renderer with the shared artwork so lyrics toggles keep its frame.
    val artworkOverlay =
        remember {
            movableContentOf<Modifier> { artworkModifier -> artworkOverlayContent(artworkModifier) }
        }
    val animatedCoverReady = renderAnimatedCover && (currentCanvasLayer?.key in canvasLayers.ready || canvasLayers.isVisible)
    val usesCanvasThumbnail = canRenderCanvasThumbnail && (animatedCoverReady || canvasLayers.hasPresented(currentCanvasLayer))
    var canvasFrameLandscape by remember(currentCanvasLayer?.key) { mutableStateOf<Boolean?>(null) }
    val resourceLandscape =
        currentCanvasLayer?.video?.resource?.let { resource ->
            val width = resource.videoWidth
            val height = resource.videoHeight
            if (width != null && height != null && height > 0) width > height else null
        }
    // Cached canvases can lack video dimensions, so the first rendered frame settles the orientation.
    val recordCanvasOrientation: ((ImageBitmap?) -> Unit)? =
        if (resourceLandscape == null && canvasFrameLandscape == null) {
            { frame -> if (frame != null && frame.height > 0) canvasFrameLandscape = frame.width > frame.height * 1.15f }
        } else {
            null
        }
    val isCanvasLandscape =
        when (currentCanvasLayer?.source) {
            CanvasContentSource.YOUTUBE_MUSIC_VIDEO -> resourceLandscape ?: canvasFrameLandscape ?: true
            CanvasContentSource.SPOTIFY_CANVAS -> canvasFrameLandscape ?: false
            CanvasContentSource.APPLE_MUSIC, null -> false
        }
    LaunchedEffect(currentSong?.id, uiState.nextCanvasSongId, uiState.previousCanvasSongId) {
        canvasLayers.failed =
            canvasLayers.failed
                .filter {
                    it.first == currentSong?.id || it.first == uiState.nextCanvasSongId ||
                        it.first == uiState.previousCanvasSongId || it.first == CanvasContentSource.APPLE_MUSIC.name
                }.toSet()
    }
    LaunchedEffect(currentSong?.id) {
        canvasLayers.failed = canvasLayers.failed.filterNot { it.first == currentSong?.id }.toSet()
    }
    LaunchedEffect(currentSong?.appleMusicAnimatedCoverUrl) {
        canvasLayers.failed = canvasLayers.failed.filterNot { it.first == CanvasContentSource.APPLE_MUSIC.name }.toSet()
    }
    // Show video throughout visible sheet motion so reopening does not briefly expose static artwork.
    val shouldPresentMusicVideo =
        shouldShowMusicVideoSurface(
            isVideoModeActive = isVideoModeActive,
            isVideoViewerVisible = isVideoViewerVisible,
            hasVideo = videoPlaybackResource?.hasVideo == true,
            presentationAllowed = playerContentState.isVisible,
        )
    val showVideoSurface =
        shouldPresentMusicVideo && !uiState.isLyricsVisible &&
            currentSong?.id == uiState.currentSong?.id
    val isCanvasBackdropVisible =
        usesCanvasThumbnail &&
            !bottomSheetState.isCollapsed &&
            !showVideoSurface &&
            !uiState.isLyricsVisible
    val playerBackground = Settings.shared.playerBackgroundStyle
    val playerAppColorScheme = MaterialTheme.colorScheme
    val usesArtworkBackdrop =
        playerBackground != PlayerBackgroundStyle.SOLID ||
            isCanvasBackdropVisible ||
            (usesFullscreenThumbnail && currentSong?.displayThumbnail != null && !uiState.isLyricsVisible)
    val usesAdaptiveControls = Settings.shared.monochromePlayerControls && usesArtworkBackdrop
    val backdropIsDark = remember { mutableStateOf(true) }
    val usesDarkBackdropPalette = !Settings.shared.getCurrentThemeIsDark() && usesArtworkBackdrop
    val playerColorScheme =
        if (usesDarkBackdropPalette) {
            LocalPlayerDarkThemeColorScheme.current ?: playerAppColorScheme
        } else {
            playerAppColorScheme
        }
    val useRoundedRectPlayButton = Settings.shared.useRoundedRectPlayButton
    val playPauseFocusRequester = remember { FocusRequester() }
    val showControlsInFullscreen = !Settings.shared.lyricsHideStatusBarInFullscreen
    val controlsVisible = !uiState.isLyricsExpanded || showControlsInFullscreen
    var wasLyricsOffsetEditorOpen by remember { mutableStateOf(false) }
    LaunchedEffect(showLyricsOffsetEditor) {
        if (wasLyricsOffsetEditorOpen && !showLyricsOffsetEditor && isTv && bottomSheetState.isExpanded && controlsVisible) {
            withFrameNanos { }
            playPauseFocusRequester.requestFocus()
        }
        wasLyricsOffsetEditorOpen = showLyricsOffsetEditor
    }

    LaunchedEffect(bottomSheetState.isExpanded, requestPlayPauseFocus, currentSong?.id, controlsVisible) {
        if (bottomSheetState.isExpanded && requestPlayPauseFocus && controlsVisible) {
            val _ = runCatching { playPauseFocusRequester.requestFocus() }
            onPlayPauseFocusRequested()
        }
    }

    val gradientColors = if (currentSong?.displayThumbnail != null) uiState.gradientColors else emptyList()

    val prepareVideoSurface =
        !showVideoSurface &&
            playerContentState.isVisible &&
            !uiState.isLyricsVisible &&
            ((isVideoModeResolving && !isVideoModeActive) || shouldPresentMusicVideo)

    var canvasMinimalUi by rememberSaveable { mutableStateOf(false) }
    if (!isCanvasBackdropVisible || !allowArtworkExpansion) canvasMinimalUi = false
    val shouldFetchLyrics = playerContentState.isActive && (uiState.isLyricsVisible || uiState.isSubtitleActive)
    val showActiveLyrics = Settings.shared.showLyricsOnPlayer || canvasMinimalUi
    val shouldLoadLyrics = shouldFetchLyrics || (playerContentState.isActive && showActiveLyrics)

    LaunchedEffect(
        currentSong?.id,
        shouldLoadLyrics,
        shouldFetchLyrics,
        Settings.shared.lyricsProviderOrder,
        Settings.shared.lyricsEnabledProviders,
        Settings.shared.lyricsYoutubeCaptionsEnabled,
        Settings.shared.preferWordSyncedLyrics,
    ) {
        if (shouldLoadLyrics && currentSong != null) {
            viewModel.loadLyrics(currentSong)
        }
    }

    val nextSong = queueItems.getOrNull(currentQueueIndex + 1)
    LaunchedEffect(currentSong?.id, nextSong?.id, shouldFetchLyrics) {
        if (shouldFetchLyrics && nextSong != null) {
            viewModel.currentPosition
                .map { it >= 30_000L }
                .distinctUntilChanged()
                .collectLatest { shouldPrefetch ->
                    if (shouldPrefetch) {
                        delay(1_000L.milliseconds)
                        viewModel.prefetchLyrics(nextSong)
                    }
                }
        }
    }

    val backgroundColor =
        when (playerBackground) {
            PlayerBackgroundStyle.BLURRED_ARTWORK,
            PlayerBackgroundStyle.GRADIENT,
            PlayerBackgroundStyle.ANIMATED_GRADIENT,
            PlayerBackgroundStyle.SOLID,
            PlayerBackgroundStyle.LIQUID,
            -> MaterialTheme.colorScheme.surfaceContainer
        }

    val palette = MaterialTheme.colorScheme

    val gradientColorStops =
        remember(gradientColors, palette, playerBackground) {
            val stops = playerGradientStops(gradientColors)
            if (stops.isNotEmpty()) {
                stops
            } else if (playerBackground == PlayerBackgroundStyle.GRADIENT || playerBackground == PlayerBackgroundStyle.ANIMATED_GRADIENT) {
                arrayOf(
                    0.0f to palette.primaryContainer,
                    0.5f to palette.tertiaryContainer,
                    1.0f to palette.surfaceContainer,
                )
            } else {
                emptyArray()
            }
        }

    val albumArtShape = PlayerArtworkShape
    val smallAlbumArtShape = if (isTv) albumArtShape else ComponentShapes.SmallThumbnailShape
    val albumArtBoundsTransform =
        remember(allowArtworkExpansion) {
            BoundsTransform { _, _ ->
                if (!allowArtworkExpansion) {
                    snap()
                } else {
                    spring(
                        stiffness = Spring.StiffnessMediumLow,
                        dampingRatio = Spring.DampingRatioNoBouncy,
                    )
                }
            }
        }

    // Phone windows are too small for the two-pane layout, so their lyrics keep the regular controls and spacing.
    val compactLyrics =
        useTwoPanesOnLargePortrait && uiState.isLyricsVisible &&
            with(LocalDensity.current) {
                playerLayoutMode(windowSize.width.toDp(), windowSize.height.toDp(), useTwoPanesOnLargePortrait = true)
            } == PlayerLayoutMode.LANDSCAPE
    PlayerControlColors(
        LocalPlayerAppColorScheme provides playerAppColorScheme,
        LocalPlayerAdaptiveBackdrop provides usesAdaptiveControls,
        LocalPlayerBackdropIsDark provides backdropIsDark,
        LocalPlayerImmersiveMode provides shouldHideSystemBars,
        LocalCompactPlayerLyrics provides compactLyrics,
        darkBackdrop = playerColorScheme.surface.luminance() < 0.5f,
        colorScheme = playerColorScheme,
    ) {
        val (sideButtonContainerColor, sideButtonContentColor) =
            if (usesAdaptiveMonochromePlayerControls()) {
                Pair(adaptivePlayerControlContainerColor(), adaptivePlayerControlContentColor())
            } else if (isCanvasBackdropVisible) {
                Pair(Color.Black.copy(alpha = 0.2f), Color.White)
            } else if (Settings.shared.monochromePlayerControls && playerBackground == PlayerBackgroundStyle.SOLID) {
                Pair(
                    playerInactiveControlContainerColor(),
                    if (usesDarkBackdropPalette || !isLightPlayerAppTheme()) Color.White else Color.Black,
                )
            } else {
                Pair(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
            }
        BoxWithConstraints(
            modifier =
                modifier
                    .fillMaxSize()
                    .focusGroup(),
        ) {
            val screenWidth = this.maxWidth
            val maxHeight = this.maxHeight
            val useLandscapeLayout =
                if (isTv) {
                    (isLandscape || screenWidth > maxHeight) && screenWidth >= 600.dp && maxHeight >= 320.dp
                } else {
                    playerLayoutMode(
                        screenWidth,
                        maxHeight,
                        useTwoPanesOnLargePortrait =
                            useTwoPanesOnLargePortrait && !usesCanvasThumbnail &&
                                !uiState.isLyricsVisible && !showActiveLyrics,
                    ) == PlayerLayoutMode.LANDSCAPE
                }
            val useTabletLayout = isTv && useLandscapeLayout && minOf(screenWidth, maxHeight) >= 600.dp
            val compactPortraitHeight = !useLandscapeLayout && maxHeight < 560.dp
            // Short split-screen windows shrink the centred artwork to a sliver; show it beside the title as lyrics do.
            val artworkBesideTitle = !useLandscapeLayout && !isTv && !usesFullscreenThumbnail && maxHeight < ArtworkBesideTitleMaxHeight
            val primaryControlSize =
                if (compactLyrics) {
                    48.dp
                } else if (compactPortraitHeight) {
                    64.dp
                } else {
                    72.dp
                }
            val navigationBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val statusBarTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
            val displayCutoutTopPadding = WindowInsets.displayCutout.asPaddingValues().calculateTopPadding()
            val queueSheetTopPadding =
                maxOf(
                    statusBarTopPadding,
                    if (displayCutoutTopPadding > 0.dp) displayCutoutTopPadding + 4.dp else 0.dp,
                    if (isImmersive) 16.dp else 0.dp,
                )
            // Without the TV drag handle, the bottom controls with the moved actions fit the plain peek height.
            val usesCompactQueuePeek = playerActionsAtBottom && !isTv
            val queueCollapsedBound =
                when {
                    useLandscapeLayout -> 0.dp
                    usesCompactQueuePeek -> QueuePeekHeight + navigationBarBottomPadding
                    else -> QueuePeekHeight + 16.dp + navigationBarBottomPadding
                } + 1.dp
            val queueSheetState =
                rememberBottomSheetState(
                    dismissedBound = 0.dp,
                    collapsedBound = queueCollapsedBound,
                    expandedBound = if (useLandscapeLayout || !isTv) maxHeight else maxHeight - queueSheetTopPadding,
                    initialAnchor = COLLAPSED_ANCHOR,
                )
            val landscapeQueueVisible = useLandscapeLayout && !queueSheetState.isCollapsed && !queueSheetState.isDismissed
            val controlsBesideArtwork = useLandscapeLayout && !useTabletLayout && !landscapeQueueVisible
            val canExpandLandscapeLyrics = supportsLandscapeLyricsExpansion && !landscapeQueueVisible
            val landscapeLyricsExpanded =
                controlsBesideArtwork && canExpandLandscapeLyrics && uiState.isLyricsVisible && uiState.isLyricsExpanded
            val showFullBleedLandscapeCanvas = usesCanvasThumbnail && isCanvasLandscape
            // The normal player keeps the chosen thumbnail style; the queue overlay and expanded lyrics always sit over the feathered artwork.
            val useLandscapeFeatheredArtwork =
                !isTv && useLandscapeLayout && playerType == PlayerType.MODERN &&
                    (usesFullscreenThumbnail || landscapeQueueVisible || landscapeLyricsExpanded) &&
                    (!showFullBleedLandscapeCanvas || landscapeQueueVisible || landscapeLyricsExpanded)
            val landscapeLyricsOnLeft = Settings.shared.landscapeLyricsOnLeft
            val showLandscapeBigAnimatedCover =
                !isTv && useLandscapeLayout && playerType == PlayerType.MODERN && showFullBleedLandscapeCanvas &&
                    !uiState.isLyricsVisible && !landscapeQueueVisible && !showVideoSurface
            val showFullscreenThumbnailBackground =
                usesFullscreenThumbnail || (useLandscapeFeatheredArtwork && (!uiState.isLyricsVisible || landscapeLyricsExpanded))
            val textBackgroundColor by animateColorAsState(
                targetValue =
                    if (
                        isCanvasBackdropVisible ||
                        (
                            (usesFullscreenThumbnail || useLandscapeFeatheredArtwork || landscapeLyricsExpanded) &&
                                currentSong?.displayThumbnail != null &&
                                (!uiState.isLyricsVisible || landscapeLyricsExpanded) &&
                                (!showVideoSurface || landscapeLyricsExpanded) &&
                                !(
                                    useLandscapeLayout && !showVideoSurface && playerBackground == PlayerBackgroundStyle.LIQUID &&
                                        playerColorScheme.surface.luminance() >= 0.5f
                                )
                        )
                    ) {
                        Color.White
                    } else {
                        when (playerBackground) {
                            PlayerBackgroundStyle.BLURRED_ARTWORK,
                            -> if (currentSong?.displayThumbnail != null) Color.White else playerColorScheme.onSurface

                            PlayerBackgroundStyle.LIQUID -> if (playerColorScheme.surface.luminance() >= 0.5f) Color.Black else Color.White

                            PlayerBackgroundStyle.GRADIENT,
                            PlayerBackgroundStyle.ANIMATED_GRADIENT,
                            -> Color.White

                            PlayerBackgroundStyle.SOLID -> playerColorScheme.onSurface
                        }
                    },
                animationSpec = if (!playerContentState.isActive) snap() else spring(),
                label = "TextBackgroundColor",
            )
            platform.PlayerWindowEffects(
                hideSystemBars = shouldHideSystemBars,
                lockLandscape =
                    !isTv && isFullscreen && !bottomSheetState.isCollapsed && !bottomSheetState.isDismissed,
                lightStatusBars = (textBackgroundColor.luminance() < 0.5f).takeIf { playerContentState.isVisible },
            )

            fun openQueueSheet() {
                if (!useLandscapeLayout && uiState.isLyricsExpanded) {
                    viewModel.setLyricsVisible(false)
                }
                queueSheetState.expandSoft()
            }

            LaunchedEffect(useLandscapeLayout, queueSheetState.isSettledExpanded) {
                if (!useLandscapeLayout && queueSheetState.isSettledExpanded && uiState.isLyricsExpanded) {
                    viewModel.setLyricsVisible(false)
                }
            }

            val fullscreenSwipeState = remember { FullscreenArtworkSwipeState() }
            val swipesFullscreenBackground =
                (showFullscreenThumbnailBackground || usesCanvasThumbnail) &&
                    !showVideoSurface &&
                    !uiState.isLyricsVisible &&
                    !(useLandscapeLayout && useTabletLayout)
            val activeFullscreenSwipeState = fullscreenSwipeState.takeIf { swipesFullscreenBackground }
            // Only the visible artwork swipe box drives the backdrop: the queue's while it is open, else the player's.
            val playerSwipeState = activeFullscreenSwipeState.takeUnless { landscapeQueueVisible }
            val queueSwipeState = activeFullscreenSwipeState.takeIf { landscapeQueueVisible }
            // Keeps lyrics readable over bright artwork or gradients; a no-op for the solid background.
            val playerLyricsContrastScrim: @Composable (Boolean) -> Unit = { visible ->
                if (playerBackground != PlayerBackgroundStyle.SOLID) {
                    val hasArtwork =
                        playerBackground == PlayerBackgroundStyle.BLURRED_ARTWORK ||
                            playerBackground == PlayerBackgroundStyle.LIQUID
                    if (!hasArtwork || currentSong?.displayThumbnail != null) {
                        LyricsContrastScrim(
                            backgroundColors =
                                if (!hasArtwork) {
                                    gradientColorStops
                                        .map { (_, color) ->
                                            Color.Black.copy(alpha = 0.2f).compositeOver(color.compositeOver(backgroundColor))
                                        }.ifEmpty { listOf(backgroundColor) }
                                } else {
                                    listOf(backgroundColor)
                                },
                            artworkUrl = currentSong?.displayThumbnail.takeIf { hasArtwork },
                            artworkScrimAlpha = 0.3f,
                            artworkWhiteAlpha = 0.12f,
                            isLiquid = playerBackground == PlayerBackgroundStyle.LIQUID,
                            visible = visible,
                            foregroundColor = textBackgroundColor,
                        )
                    }
                }
            }
            val landscapeOverlayControls = supportsLandscapeOverlayControls && !isTv && playerType == PlayerType.MODERN
            val hasSleepTimerButton =
                when {
                    isFullscreen -> true
                    useLandscapeLayout -> !landscapeLyricsExpanded
                    else -> !playerActionsAtBottom && !canvasMinimalUi && !(uiState.isLyricsVisible && uiState.isLyricsExpanded)
                }
            LaunchedEffect(useLandscapeLayout, canExpandLandscapeLyrics, uiState.isLyricsExpanded) {
                if (useLandscapeLayout && !canExpandLandscapeLyrics && uiState.isLyricsExpanded) {
                    viewModel.setLyricsExpanded(false)
                }
            }

            val queueSession = rememberQueueSession(viewModel)
            val queueFocusRequester = remember { FocusRequester() }
            val queueFocusModifier = if (isTv) Modifier.focusRequester(queueFocusRequester).focusGroup() else Modifier
            var restorePlayerFocusAfterQueue by remember { mutableStateOf(false) }
            LaunchedEffect(isTv, queueSheetState.isSettledExpanded, queueSheetState.isCollapsed) {
                if (!isTv) return@LaunchedEffect
                if (queueSheetState.isSettledExpanded) {
                    withFrameNanos { }
                    queueFocusRequester.requestFocus()
                    restorePlayerFocusAfterQueue = true
                } else if (queueSheetState.isCollapsed && restorePlayerFocusAfterQueue) {
                    withFrameNanos { }
                    if (bottomSheetState.isExpanded && controlsVisible) playPauseFocusRequester.requestFocus()
                    restorePlayerFocusAfterQueue = false
                }
            }
            val queueOpen by remember(queueSheetState, useLandscapeLayout) {
                derivedStateOf { !useLandscapeLayout && queueSheetState.progress > 0f }
            }
            val queueHandlesBack by remember(queueSheetState, useLandscapeLayout) {
                derivedStateOf { !useLandscapeLayout && queueSheetState.progress > 0.2f }
            }
            // Phone landscape has no room above the controls, so cast and the audio/video switch move into the player menu.
            val landscapeMenuActions =
                if (useLandscapeLayout && !isTv && !landscapeQueueVisible) {
                    buildList {
                        if (showVideoButton) {
                            add(
                                PlayerMenuAction(
                                    icon =
                                        if (isVideoModeActive) {
                                            MetrolistIcons.Outlined.Headphones
                                        } else {
                                            MetrolistIcons.Outlined.SmartDisplay
                                        },
                                    title =
                                        stringResource(
                                            if (isVideoModeActive) Res.string.switch_to_audio else Res.string.switch_to_video,
                                        ),
                                    isLoading = isVideoModeResolving,
                                    onClick = {
                                        showPlayerMenu = false
                                        playerConnection?.setVideoMode(!isVideoModeActive)
                                    },
                                ),
                            )
                        }
                        if (!isListenTogetherGuest && platform.supportsCasting && Settings.shared.isPlayerCastButtonVisible) {
                            add(
                                PlayerMenuAction(
                                    icon = if (castState.isConnected) MetrolistIcons.Filled.Cast else MetrolistIcons.Outlined.Cast,
                                    title = stringResource(Res.string.cast),
                                    onClick = {
                                        showPlayerMenu = false
                                        openCastDialog()
                                    },
                                ),
                            )
                        }
                    }
                } else {
                    emptyList()
                }
            val queuePanelWidth = minOf(480.dp, screenWidth / 2)
            val queuePanelSlidePx = with(LocalDensity.current) { queuePanelWidth.toPx() } / 2f
            val queueSlideDirection = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
            val queueCoversPlayer = !useLandscapeLayout && queueSheetState.isSettledExpanded
            val contentActive = playerContentState.isActive && !queueCoversPlayer
            val isPlayerLoading =
                isPlaybackLoading || (!useLandscapeLayout && playerActionsAtBottom && isVideoModeResolving)
            val hasVisibleVideoTransitionIndicator =
                isVideoModeResolving &&
                    showVideoButton &&
                    !isFullscreen &&
                    ((useLandscapeLayout && !landscapeLyricsExpanded) || (!uiState.isLyricsVisible && !playerActionsAtBottom)) &&
                    !canvasMinimalUi
            val artworkCrossfade = if (contentActive) platform.artworkCrossfade(currentSong?.id) else PlayerArtworkCrossfade()
            val crossfadeNextArtworkUrl = artworkCrossfade.nextArtworkUrl
            val artworkCrossfadeProgress = artworkCrossfade.progressProvider

            val canvasVisible =
                artworkAllowedOnNetwork && contentActive && !showVideoSurface &&
                    (!uiState.isLyricsVisible || (landscapeLyricsExpanded && !isTv))
            DisposableEffect(viewModel, canvasVisible) {
                viewModel.setCanvasVisible(canvasVisible)
                onDispose { viewModel.setCanvasVisible(false) }
            }

            val canvasSpatialSpec = MaterialTheme.motionScheme.defaultSpatialSpec<IntSize>()
            val canvasSlideSpec = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
            val canvasEffectsSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
            val canvasControlsEnter =
                expandVertically(animationSpec = canvasSpatialSpec) +
                    fadeIn(animationSpec = canvasEffectsSpec)
            val canvasControlsExit =
                shrinkVertically(animationSpec = canvasSpatialSpec) +
                    fadeOut(animationSpec = canvasEffectsSpec)
            val playerControlsTransition =
                updateTransition(uiState.isLyricsExpanded to canvasMinimalUi, label = "playerControls")
            // Entering or leaving fullscreen lyrics uses the slower motion specs so the controls and the queue sheet
            // ease away together instead of snapping.
            val lyricsToggleRunning =
                playerControlsTransition.currentState.first != playerControlsTransition.targetState.first
            val lyricsSpatialSpec = MaterialTheme.motionScheme.slowSpatialSpec<IntSize>()
            val lyricsSlideSpec = MaterialTheme.motionScheme.slowSpatialSpec<IntOffset>()
            val lyricsEffectsSpec = MaterialTheme.motionScheme.slowEffectsSpec<Float>()
            val lyricsControlsEnter =
                if (lyricsToggleRunning) {
                    expandVertically(animationSpec = lyricsSpatialSpec) + fadeIn(animationSpec = lyricsEffectsSpec)
                } else {
                    canvasControlsEnter
                }
            val lyricsControlsExit =
                if (lyricsToggleRunning) {
                    shrinkVertically(animationSpec = lyricsSpatialSpec) + fadeOut(animationSpec = lyricsEffectsSpec)
                } else {
                    canvasControlsExit
                }
            val lyricsSheetEnter =
                if (lyricsToggleRunning) {
                    fadeIn(lyricsEffectsSpec) + slideInVertically(lyricsSlideSpec) { it }
                } else {
                    fadeIn(canvasEffectsSpec) + slideInVertically(canvasSlideSpec) { it }
                }
            val lyricsSheetExit =
                if (lyricsToggleRunning) {
                    fadeOut(lyricsEffectsSpec) + slideOutVertically(lyricsSlideSpec) { it }
                } else {
                    fadeOut(canvasEffectsSpec) + slideOutVertically(canvasSlideSpec) { it }
                }

            var playerRootCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
            var lyricsExpandOrigin by remember { mutableStateOf<Offset?>(null) }
            val showLandscapeWaterBackdrop =
                useLandscapeLayout && !isTv && landscapeLyricsExpanded
            val landscapeWaterRevealProgress by animateFloatAsState(
                targetValue = if (showLandscapeWaterBackdrop) 1f else 0f,
                animationSpec =
                    if (!rememberNavigationMotion().enabled) {
                        snap()
                    } else if (showLandscapeWaterBackdrop) {
                        tween(durationMillis = 560, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
                    } else {
                        tween(durationMillis = 420, easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f))
                    },
                label = "mobileLandscapeWaterReveal",
            )
            var playerRootHeightPx by remember { mutableFloatStateOf(0f) }
            var fullscreenTextBounds by remember { mutableStateOf<Rect?>(null) }
            var fullscreenFavoriteBounds by remember { mutableStateOf<Rect?>(null) }
            val staticFullscreenArtwork =
                usesFullscreenThumbnail && currentSong?.displayThumbnail != null && !uiState.isLyricsVisible &&
                    !showVideoSurface && !(renderAnimatedCover && isArtworkCover) && !usesCanvasThumbnail
            // Static fullscreen artwork keeps its text and controls white; the artwork background darkens behind them.
            val whiteOverArtwork = staticFullscreenArtwork && !useLandscapeLayout
            // This scope never reads the animated colour while composing, so a SideEffect would keep the previous contrast.
            LaunchedEffect(backdropIsDark) {
                snapshotFlow { textBackgroundColor.luminance() >= 0.5f }.collect { backdropIsDark.value = it }
            }
            var songTitleTopPx by remember { mutableFloatStateOf(Float.NaN) }
            var artistBottomPx by remember { mutableFloatStateOf(Float.NaN) }
            val fullscreenTransitionBounds =
                remember {
                    derivedStateOf {
                        if (
                            playerRootHeightPx > 0f &&
                            !songTitleTopPx.isNaN() &&
                            !artistBottomPx.isNaN()
                        ) {
                            val start =
                                (
                                    (songTitleTopPx - playerRootHeightPx * FULLSCREEN_TITLE_TRANSITION_OFFSET_FRACTION) /
                                        playerRootHeightPx
                                ).coerceIn(0f, 0.85f)
                            val end =
                                (artistBottomPx / playerRootHeightPx)
                                    .coerceAtLeast(start + FULLSCREEN_MIN_FADE_SPAN_FRACTION)
                                    .coerceIn(start, 1f)
                            FullscreenTransitionBounds(
                                bottomTransitionStartFraction = start,
                                bottomTransitionEndFraction = end,
                            )
                        } else {
                            null
                        }
                    }
                }

            CompositionLocalProvider(
                LocalPlayerTrackArtwork provides trackPresentation.artwork,
                LocalPlayerControlBlendMode provides BlendMode.SrcOver.takeIf { staticFullscreenArtwork },
                LocalPlayerArtworkPrefetchUrls provides if (isScreenVisible) artworkPrefetchUrls else emptyList(),
                LocalPlayerContentActive provides contentActive,
                LocalPlayerPositionActive provides (playerContentState.isPositionActive && !queueCoversPlayer),
                LocalPlayerBackgroundAnimating provides (contentActive && isPlaying),
            ) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .onPlaced { playerRootCoordinates = it }
                            .onSizeChanged { playerRootHeightPx = it.height.toFloat() },
                ) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .background(backgroundColor),
                    )

                    if (isPlayerContentVisible && !isFullscreen) {
                        Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (queueCoversPlayer && isTv) 0f else 1f }) {
                            if (
                                landscapeLyricsExpanded && !isTv && landscapeWaterRevealProgress >= 0.999f &&
                                currentSong?.displayThumbnail != null
                            ) {
                                // The fully revealed lyrics overlay draws its own artwork backdrop, so the covered one stops animating.
                            } else if (
                                playerBackground == PlayerBackgroundStyle.BLURRED_ARTWORK && currentSong?.displayThumbnail != null
                            ) {
                                PlayerBackgroundArtwork(currentSong.displayThumbnail!!, artworkCrossfade) { backgroundUrl ->
                                    PlayerBlurredArtworkBackground(
                                        thumbnailUrl = backgroundUrl,
                                        alpha = 1f,
                                        isLyricsVisible = uiState.isLyricsVisible,
                                    )
                                }
                            } else if (playerBackground == PlayerBackgroundStyle.LIQUID && currentSong?.displayThumbnail != null &&
                                !(
                                    showFullscreenThumbnailBackground &&
                                        (!uiState.isLyricsVisible || (landscapeLyricsExpanded && !isTv)) &&
                                        !showVideoSurface
                                )
                            ) {
                                LiquidBackground(
                                    artworkUrl = currentSong.displayThumbnail,
                                    modifier = Modifier.fillMaxSize(),
                                    animate = LocalPlayerBackgroundAnimating.current,
                                )
                            } else if (
                                uiState.isLyricsVisible &&
                                !(
                                    landscapeLyricsExpanded && !isTv && showFullscreenThumbnailBackground &&
                                        currentSong?.displayThumbnail != null
                                )
                            ) {
                                LyricsPlayerBackground(
                                    playerBackground = playerBackground,
                                    thumbnailUrl = currentSong?.displayThumbnail,
                                    backgroundColor = backgroundColor,
                                    gradientColorStops = gradientColorStops,
                                    alpha = 1f,
                                    artworkCrossfade = artworkCrossfade,
                                )
                            }
                            // The fullscreen lyrics overlay draws its own scrim over its own backdrop.
                            playerLyricsContrastScrim(uiState.isLyricsVisible && !(landscapeLyricsExpanded && !isTv))
                            val handleBackdropInFullscreenOverlay = useLandscapeLayout && !isTv && uiState.isLyricsVisible
                            if (!uiState.isLyricsVisible && !handleBackdropInFullscreenOverlay) {
                                val renderFeatheredCanvas =
                                    isArtworkCover ||
                                        (
                                            !isTv &&
                                                useLandscapeLayout &&
                                                canRenderCanvasThumbnail &&
                                                (!isCanvasLandscape || landscapeQueueVisible)
                                        )
                                // Exactly one renderer draws the canvas: the feathered backdrop when it is shown, else the full-screen one.
                                val featheredCanvasActive =
                                    renderFeatheredCanvas && showFullscreenThumbnailBackground &&
                                        currentSong?.displayThumbnail != null && !showVideoSurface
                                Box(Modifier.fillMaxSize().clipToBounds()) {
                                    Box(Modifier.fillMaxSize()) {
                                        if (
                                            showFullscreenThumbnailBackground &&
                                            currentSong?.displayThumbnail != null &&
                                            !showVideoSurface
                                        ) {
                                            FullscreenBackgroundBounds(fullscreenTransitionBounds) { transitionBounds ->
                                                FullscreenThumbnailBackground(
                                                    thumbnailUrl = currentSong.displayThumbnail!!,
                                                    playerBackground = playerBackground,
                                                    backgroundColor = backgroundColor,
                                                    gradientColorStops = gradientColorStops,
                                                    alpha = 1f,
                                                    transitionBounds = transitionBounds,
                                                    isLandscape = useLandscapeLayout,
                                                    controlsBesideArtwork = controlsBesideArtwork,
                                                    canvasReady = animatedCoverReady && renderFeatheredCanvas,
                                                    canvasKey = currentCanvasLayer?.key,
                                                    canvasTall = currentCanvasLayer?.tall == true,
                                                    artworkCrossfade = artworkCrossfade,
                                                    snapTransition = fullscreenSwipeState.holdSide != 0,
                                                    textBounds = fullscreenTextBounds,
                                                    favoriteBounds = fullscreenFavoriteBounds.takeIf { playerType == PlayerType.CLASSIC },
                                                    canvasContent =
                                                        if (renderAnimatedCover && renderFeatheredCanvas) {
                                                            { modifier, onFrame ->
                                                                canvasLayers.Render(
                                                                    current = currentCanvasLayer,
                                                                    playing = true,
                                                                    onError = { layer ->
                                                                        viewModel.retryMusicVideoCanvas(layer.songId, layer.url)
                                                                    },
                                                                    modifier = modifier,
                                                                    onFrame = onFrame,
                                                                )
                                                            }
                                                        } else {
                                                            null
                                                        },
                                                )
                                            }
                                        } else if (
                                            playerBackground != PlayerBackgroundStyle.BLURRED_ARTWORK &&
                                            usesFullscreenThumbnail && showVideoSurface && currentSong?.displayThumbnail != null
                                        ) {
                                            PlayerBackgroundArtwork(currentSong.displayThumbnail!!, artworkCrossfade) { backgroundUrl ->
                                                BlurredArtworkBackground(
                                                    url = backgroundUrl,
                                                    modifier = Modifier.fillMaxSize(),
                                                    blurRadiusPx = playerBackgroundBlurRadiusPx,
                                                    pendingScrimAlpha = 0.5f,
                                                )
                                            }
                                            Box(
                                                modifier =
                                                    Modifier
                                                        .fillMaxSize()
                                                        .background(Color.Black.copy(alpha = 0.3f)),
                                            )
                                        }

                                        if (
                                            !showFullscreenThumbnailBackground &&
                                            gradientColorStops.isNotEmpty() &&
                                            (
                                                playerBackground == PlayerBackgroundStyle.GRADIENT ||
                                                    playerBackground == PlayerBackgroundStyle.ANIMATED_GRADIENT
                                            )
                                        ) {
                                            val stops =
                                                rememberAnimatedGradientStops(
                                                    gradientColorStops = gradientColorStops,
                                                    animate = playerBackground == PlayerBackgroundStyle.ANIMATED_GRADIENT,
                                                )
                                            Box(
                                                Modifier
                                                    .fillMaxSize()
                                                    .drawBehind { drawRect(Brush.verticalGradient(colorStops = stops())) }
                                                    .background(Color.Black.copy(alpha = 0.2f)),
                                            )
                                        }

                                        if (canRenderCanvasThumbnail && renderAnimatedCover && !showVideoSurface &&
                                            !featheredCanvasActive
                                        ) {
                                            Box(Modifier.fillMaxSize()) {
                                                canvasLayers.Render(
                                                    current = currentCanvasLayer,
                                                    playing = true,
                                                    onError = { layer -> viewModel.retryMusicVideoCanvas(layer.songId, layer.url) },
                                                    modifier = Modifier.fillMaxSize(),
                                                    onFrame = recordCanvasOrientation,
                                                )
                                                // Overlay controls sit along the bottom edge, so they use the vertical scrim instead.
                                                val canvasControlsBeside =
                                                    controlsBesideArtwork &&
                                                        (uiState.isLyricsVisible || !landscapeOverlayControls)
                                                if (usesCanvasThumbnail && canvasControlsBeside) {
                                                    Box(Modifier.fillMaxSize().landscapeControlsScrim(Color.Black, { 0.2f }, 0.65f))
                                                } else if (usesCanvasThumbnail) {
                                                    Box(
                                                        Modifier
                                                            .fillMaxSize()
                                                            .background(
                                                                Brush.verticalGradient(
                                                                    0f to Color.Black.copy(alpha = 0.65f),
                                                                    0.12f to Color.Black.copy(alpha = 0.45f),
                                                                    0.3f to Color.Black.copy(alpha = 0.2f),
                                                                    0.48f to Color.Black.copy(alpha = 0.2f),
                                                                    0.64f to Color.Black.copy(alpha = 0.65f),
                                                                    1f to Color.Black.copy(alpha = 0.8f),
                                                                ),
                                                            ),
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (swipesFullscreenBackground && artworkSwipeEnabled) {
                                        FullscreenSwipeAdjacentOverlay(fullscreenSwipeState) { url ->
                                            if (showFullscreenThumbnailBackground) {
                                                Box(Modifier.fillMaxSize().background(backgroundColor)) {
                                                    if (!useLandscapeLayout) {
                                                        FullscreenSwipePreviewArtwork(url = url)
                                                    }
                                                    FullscreenBackgroundBounds(fullscreenTransitionBounds) { transitionBounds ->
                                                        FullscreenThumbnailBackground(
                                                            thumbnailUrl = url,
                                                            playerBackground = playerBackground,
                                                            backgroundColor = backgroundColor,
                                                            gradientColorStops = gradientColorStops,
                                                            alpha = 1f,
                                                            transitionBounds = transitionBounds,
                                                            isLandscape = useLandscapeLayout,
                                                            controlsBesideArtwork = controlsBesideArtwork,
                                                            snapTransition = true,
                                                            textBounds = fullscreenTextBounds,
                                                            favoriteBounds =
                                                                fullscreenFavoriteBounds.takeIf {
                                                                    playerType == PlayerType.CLASSIC
                                                                },
                                                        )
                                                    }
                                                }
                                            } else {
                                                FullscreenSwipePreviewArtwork(url = url)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    val dockLandscapeQueueAside = landscapeQueueVisible && (useTabletLayout || isTv)
                    SharedTransitionLayout(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .padding(end = if (dockLandscapeQueueAside) queuePanelWidth else 0.dp)
                                .then(
                                    if (dockLandscapeQueueAside) {
                                        Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.End))
                                    } else {
                                        Modifier
                                    },
                                ).graphicsLayer {
                                    alpha = if (queueCoversPlayer) 0f else 1f
                                    // The player is measured for its final narrow slot, so slide it in from the
                                    // screen centre as the queue panel rises instead of snapping it aside.
                                    if (dockLandscapeQueueAside) {
                                        translationX =
                                            (1f - queueSheetState.progress.coerceIn(0f, 1f)) *
                                            queuePanelSlidePx *
                                            queueSlideDirection
                                    }
                                },
                    ) {
                        val sharedTransitionScope = this
                        if (isFullscreen) {
                            FullscreenPlayerContent(
                                canControlPlayback = !isListenTogetherGuest,
                                backHandlerEnabled = isPlayerBackHandlerEnabled,
                                viewModel = viewModel,
                                currentSong = currentSong,
                                isPlaying = isPlaying,
                                duration = duration,
                                isLiked = isLiked,
                                uiState = uiState,
                                textBackgroundColor = textBackgroundColor,
                                showVideoSurface = shouldPresentMusicVideo,
                                animatedArtworkContent =
                                    if (renderAnimatedCover && (isArtworkCover || canRenderCanvasThumbnail)) {
                                        { artworkModifier ->
                                            canvasLayers.Render(
                                                current = currentCanvasLayer,
                                                playing = true,
                                                onError = { layer -> viewModel.retryMusicVideoCanvas(layer.songId, layer.url) },
                                                modifier = artworkModifier,
                                                onFrame = recordCanvasOrientation,
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                onNavigateToArtist = onNavigateToArtist,
                                onToggleLike = toggleDisplayedLike,
                                onShareSong = shareDisplayedSong,
                                onAltShareSong = copyDisplayedSongLink,
                                onToggleFullscreen = viewModel::toggleFullscreen,
                                onShowPlayerMenu = { showPlayerMenu = true },
                                onShowSleepTimer = { showSleepTimerDialog = true },
                                onOpenCast = openCastDialog,
                                isCasting = castState.isConnected,
                                isBuffering = castState.isBuffering,
                            )
                        } else if (useLandscapeLayout) {
                            val usePhoneLandscapeQueueOverlay = !isTv && !useTabletLayout
                            val landscapeQueueProgress =
                                if (usePhoneLandscapeQueueOverlay) {
                                    queueSheetState.progress.coerceIn(0f, 1f)
                                } else {
                                    0f
                                }
                            val showPhoneLandscapeQueueOverlay =
                                usePhoneLandscapeQueueOverlay && (landscapeQueueVisible || landscapeQueueProgress > 0.01f)
                            val landscapeModeKey =
                                when {
                                    showLandscapeBigAnimatedCover -> 0
                                    useTabletLayout || (!usePhoneLandscapeQueueOverlay && landscapeQueueVisible) -> 3
                                    else -> 4
                                }
                            val modeFadeInSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
                            val modeFadeOutSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
                            val modeScaleSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
                            Box(Modifier.fillMaxSize()) {
                                // Fully covered by the fullscreen lyrics overlay: pause this pane's lyric clock and animations.
                                val coveredByLyricsOverlay by remember { derivedStateOf { landscapeWaterRevealProgress >= 0.999f } }
                                CompositionLocalProvider(
                                    LocalPlayerPositionActive provides (LocalPlayerPositionActive.current && !coveredByLyricsOverlay),
                                ) {
                                    AnimatedContent(
                                        targetState = landscapeModeKey,
                                        modifier =
                                            Modifier
                                                .fillMaxSize()
                                                .blockInput(landscapeWaterRevealProgress >= 0.999f)
                                                .graphicsLayer {
                                                    alpha = if (landscapeWaterRevealProgress >= 0.999f) 0f else 1f
                                                },
                                        transitionSpec = {
                                            (fadeIn(modeFadeInSpec) + scaleIn(initialScale = 0.96f, animationSpec = modeScaleSpec))
                                                .togetherWith(fadeOut(modeFadeOutSpec))
                                                .using(SizeTransform(clip = false))
                                        },
                                        label = "landscapePlayerMode",
                                    ) { mode ->
                                        when (mode) {
                                            0 -> {
                                                var bigCoverControlsVisible by rememberSaveable(currentSong?.id) { mutableStateOf(true) }
                                                ArtworkSwipeBox(
                                                    enabled = artworkSwipeEnabled,
                                                    sensitivity = Settings.shared.swipeSensitivity,
                                                    fullscreenSwipeState = playerSwipeState,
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
                                                            .fillMaxSize()
                                                            .artworkSeekGestures(
                                                                seekEnabled = !isListenTogetherGuest,
                                                                stepMs = Settings.shared.seekDurationSeconds * 1000L,
                                                                onTap = { bigCoverControlsVisible = !bigCoverControlsVisible },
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
                                                ) {
                                                    LandscapeBigAnimatedCoverContent(
                                                        viewModel = viewModel,
                                                        currentSong = currentSong,
                                                        isPlaying = isPlaying,
                                                        duration = duration,
                                                        isLiked = isLiked,
                                                        uiState = uiState,
                                                        onNavigateToArtist = onNavigateToArtist,
                                                        onNavigateToAlbum = onNavigateToAlbum,
                                                        sleepTimerState = sleepTimerState,
                                                        onShowSleepTimer = { showSleepTimerDialog = true },
                                                        onOpenQueue = ::openQueueSheet,
                                                        onShowPlayerMenu = { showPlayerMenu = true },
                                                        onIsLyricsVisibleChange = { visible -> viewModel.setLyricsVisible(visible) },
                                                        onShareSong = { shareDisplayedSong() },
                                                        onAltShareSong = copyDisplayedSongLink,
                                                        onToggleLike = toggleDisplayedLike,
                                                        isListenTogetherGuest = isListenTogetherGuest,
                                                        castState = castState,
                                                        showExtendedControls = bigCoverControlsVisible,
                                                        onShowExtendedControlsChange = { bigCoverControlsVisible = it },
                                                    )
                                                }
                                            }

                                            3 -> {
                                                TabletPlayerContent(
                                                    viewModel = viewModel,
                                                    artworkOverlay = artworkOverlay,
                                                    onToggleFullscreen = onToggleFullscreen,
                                                    showLyricsOffsetEditor = showLyricsOffsetEditor,
                                                    onLyricsOffsetChange = { offset ->
                                                        currentSong?.let { viewModel.setLyricsOffset(it.id, offset) }
                                                    },
                                                    onDoneLyricsOffset = { showLyricsOffsetEditor = false },
                                                    currentSong = currentSong,
                                                    replacementArtworkReady = replacementArtworkReady,
                                                    crossfadeNextArtworkUrl = crossfadeNextArtworkUrl,
                                                    artworkCrossfadeProgress = artworkCrossfadeProgress,
                                                    isPlaying = isPlaying,
                                                    duration = duration,
                                                    isLiked = isLiked,
                                                    uiState = uiState,
                                                    textBackgroundColor = textBackgroundColor,
                                                    sideButtonContainerColor = sideButtonContainerColor,
                                                    sideButtonContentColor = sideButtonContentColor,
                                                    onNavigateToArtist = onNavigateToArtist,
                                                    onNavigateToAlbum = onNavigateToAlbum,
                                                    sleepTimerState = sleepTimerState,
                                                    onShowSleepTimer = { showSleepTimerDialog = true },
                                                    onShowLyricsMenu = { showLyricsMenu = true },
                                                    onOpenQueue = ::openQueueSheet,
                                                    onShowPlayerMenu = { showPlayerMenu = true },
                                                    onIsLyricsVisibleChange = { visible -> viewModel.setLyricsVisible(visible) },
                                                    onShareSong = { shareDisplayedSong() },
                                                    onAltShareSong = copyDisplayedSongLink,
                                                    onToggleLike = toggleDisplayedLike,
                                                    isListenTogetherGuest = isListenTogetherGuest,
                                                    artworkSwipeEnabled = artworkSwipeEnabled,
                                                    artworkSwipeSensitivity = Settings.shared.swipeSensitivity,
                                                    onArtworkSeek = onArtworkSeek,
                                                    seekFeedback = seekFeedback,
                                                    seekFeedbackVisible = seekFeedbackVisible,
                                                    playerType = playerType,
                                                    playPauseFocusRequester = playPauseFocusRequester,
                                                    showVideoSurface = showVideoSurface,
                                                    prepareVideoSurface = prepareVideoSurface,
                                                    onOpenCast = openCastDialog,
                                                    onClose = onClose,
                                                    castState = castState,
                                                    showVideoButton = showVideoButton,
                                                    isVideoModeActive = isVideoModeActive,
                                                    isVideoModeResolving = isVideoModeResolving,
                                                    usesFullscreenThumbnail =
                                                        showFullscreenThumbnailBackground || useLandscapeFeatheredArtwork,
                                                    usesCanvasThumbnail = usesCanvasThumbnail,
                                                    lyricsOnLeft = landscapeLyricsOnLeft,
                                                    onLyricsOnLeftChange = { Settings.shared.landscapeLyricsOnLeft = it },
                                                )
                                            }

                                            else -> {
                                                Box(Modifier.fillMaxSize()) {
                                                    Box(
                                                        modifier =
                                                            Modifier
                                                                .fillMaxSize()
                                                                .blockInput(
                                                                    showPhoneLandscapeQueueOverlay && landscapeQueueProgress > 0.1f,
                                                                ),
                                                    ) {
                                                        // The settled queue overlay hides this pane, so its lyric clock pauses.
                                                        val queueCoversPane =
                                                            showPhoneLandscapeQueueOverlay && landscapeQueueProgress >= 0.999f
                                                        CompositionLocalProvider(
                                                            LocalPlayerPositionActive provides
                                                                (LocalPlayerPositionActive.current && !queueCoversPane),
                                                        ) {
                                                            LandscapePlayerContent(
                                                                viewModel = viewModel,
                                                                artworkOverlay = artworkOverlay,
                                                                onToggleFullscreen = onToggleFullscreen,
                                                                adaptControlsToWidth = useTwoPanesOnLargePortrait,
                                                                canExpandLyrics = canExpandLandscapeLyrics,
                                                                showLyricsOffsetEditor = showLyricsOffsetEditor,
                                                                onLyricsOffsetChange = { offset ->
                                                                    currentSong?.let { viewModel.setLyricsOffset(it.id, offset) }
                                                                },
                                                                onDoneLyricsOffset = { showLyricsOffsetEditor = false },
                                                                currentSong = currentSong,
                                                                replacementArtworkReady = replacementArtworkReady,
                                                                crossfadeNextArtworkUrl = crossfadeNextArtworkUrl,
                                                                artworkCrossfadeProgress = artworkCrossfadeProgress,
                                                                isPlaying = isPlaying,
                                                                duration = duration,
                                                                isLiked = isLiked,
                                                                uiState = uiState,
                                                                textBackgroundColor = textBackgroundColor,
                                                                sideButtonContainerColor = sideButtonContainerColor,
                                                                sideButtonContentColor = sideButtonContentColor,
                                                                onNavigateToArtist = onNavigateToArtist,
                                                                onNavigateToAlbum = onNavigateToAlbum,
                                                                sleepTimerState = sleepTimerState,
                                                                onShowSleepTimer = { showSleepTimerDialog = true },
                                                                onShowLyricsMenu = { showLyricsMenu = true },
                                                                onOpenQueue = ::openQueueSheet,
                                                                onShowPlayerMenu = { showPlayerMenu = true },
                                                                onIsLyricsVisibleChange = { visible ->
                                                                    viewModel.setLyricsVisible(visible)
                                                                },
                                                                onShareSong = { shareDisplayedSong() },
                                                                onAltShareSong = copyDisplayedSongLink,
                                                                onToggleLike = toggleDisplayedLike,
                                                                isListenTogetherGuest = isListenTogetherGuest,
                                                                artworkSwipeEnabled = artworkSwipeEnabled,
                                                                artworkSwipeSensitivity = Settings.shared.swipeSensitivity,
                                                                onArtworkSeek = onArtworkSeek,
                                                                seekFeedback = seekFeedback,
                                                                seekFeedbackVisible = seekFeedbackVisible,
                                                                playerType = playerType,
                                                                playPauseFocusRequester = playPauseFocusRequester,
                                                                showVideoSurface = showVideoSurface,
                                                                prepareVideoSurface = prepareVideoSurface,
                                                                castState = castState,
                                                                showVideoButton = showVideoButton,
                                                                isVideoModeActive = isVideoModeActive,
                                                                isVideoModeResolving = isVideoModeResolving,
                                                                lyricsOnLeft = landscapeLyricsOnLeft,
                                                                onLyricsOnLeftChange = { Settings.shared.landscapeLyricsOnLeft = it },
                                                                fullscreenSwipeState = playerSwipeState,
                                                                usesFullscreenThumbnail =
                                                                    showFullscreenThumbnailBackground ||
                                                                        useLandscapeFeatheredArtwork,
                                                                usesCanvasThumbnail = usesCanvasThumbnail,
                                                                onClose =
                                                                    onClose.takeIf {
                                                                        useTwoPanesOnLargePortrait && screenWidth <= maxHeight
                                                                    },
                                                                controlsTransitionProgress =
                                                                    if (usePhoneLandscapeQueueOverlay) landscapeQueueProgress else 0f,
                                                                onExpandLyricsButtonPositioned = { coords ->
                                                                    playerRootCoordinates?.let { root ->
                                                                        if (root.isAttached && coords.isAttached) {
                                                                            lyricsExpandOrigin =
                                                                                root.localBoundingBoxOf(coords, clipBounds = false).center
                                                                        }
                                                                    }
                                                                },
                                                            )
                                                        }
                                                    }
                                                    if (showPhoneLandscapeQueueOverlay) {
                                                        val queueOverlayAlpha =
                                                            ((landscapeQueueProgress - 0.15f) / 0.85f).coerceIn(0f, 1f)
                                                        Box(
                                                            modifier =
                                                                Modifier
                                                                    .fillMaxSize()
                                                                    .padding(end = queuePanelWidth)
                                                                    .consumeWindowInsets(
                                                                        WindowInsets.safeDrawing.only(WindowInsetsSides.End),
                                                                    ).blockInput(landscapeQueueProgress <= 0.1f)
                                                                    .graphicsLayer { alpha = queueOverlayAlpha },
                                                        ) {
                                                            LandscapeQueuePlayerContent(
                                                                viewModel = viewModel,
                                                                currentSong = currentSong,
                                                                replacementArtworkReady = replacementArtworkReady,
                                                                isPlaying = isPlaying,
                                                                uiState = uiState,
                                                                textBackgroundColor = textBackgroundColor,
                                                                castState = castState,
                                                                onNavigateToArtist = onNavigateToArtist,
                                                                onNavigateToAlbum = onNavigateToAlbum,
                                                                isListenTogetherGuest = isListenTogetherGuest,
                                                                artworkSwipeEnabled = artworkSwipeEnabled,
                                                                artworkSwipeSensitivity = Settings.shared.swipeSensitivity,
                                                                onArtworkSeek = onArtworkSeek,
                                                                seekFeedback = seekFeedback,
                                                                seekFeedbackVisible = seekFeedbackVisible,
                                                                fullscreenSwipeState = queueSwipeState,
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                if (!isTv && (landscapeLyricsExpanded || landscapeWaterRevealProgress > 0.001f)) {
                                    val applyWaterMask = landscapeWaterRevealProgress < 0.999f
                                    Box(
                                        modifier =
                                            Modifier
                                                .fillMaxSize()
                                                .then(
                                                    if (applyWaterMask) {
                                                        Modifier.circularWaterReveal(
                                                            progress = { landscapeWaterRevealProgress },
                                                            origin = {
                                                                if (showLandscapeWaterBackdrop) lyricsExpandOrigin else null
                                                            },
                                                            defaultOrigin = { w, h ->
                                                                if (showLandscapeWaterBackdrop) {
                                                                    Offset(w * 0.42f, h * 0.82f)
                                                                } else {
                                                                    Offset(w * 0.5f, h * 1.05f)
                                                                }
                                                            },
                                                        )
                                                    } else {
                                                        Modifier
                                                    },
                                                ),
                                    ) {
                                        val renderFeatheredCanvas = isArtworkCover || canRenderCanvasThumbnail
                                        if (currentSong?.displayThumbnail != null) {
                                            FullscreenBackgroundBounds(fullscreenTransitionBounds) { transitionBounds ->
                                                FullscreenThumbnailBackground(
                                                    thumbnailUrl = currentSong.displayThumbnail!!,
                                                    playerBackground = playerBackground,
                                                    backgroundColor = backgroundColor,
                                                    gradientColorStops = gradientColorStops,
                                                    alpha = 1f,
                                                    transitionBounds = transitionBounds,
                                                    isLandscape = true,
                                                    controlsBesideArtwork = controlsBesideArtwork || landscapeQueueVisible,
                                                    artworkOnEnd = landscapeLyricsOnLeft,
                                                    lyricsVisible = true,
                                                    canvasReady = animatedCoverReady && renderFeatheredCanvas,
                                                    canvasKey = currentCanvasLayer?.key,
                                                    canvasTall = currentCanvasLayer?.tall == true,
                                                    artworkCrossfade = artworkCrossfade,
                                                    textBounds = fullscreenTextBounds,
                                                    favoriteBounds = fullscreenFavoriteBounds.takeIf { playerType == PlayerType.CLASSIC },
                                                    canvasContent =
                                                        if (renderAnimatedCover && renderFeatheredCanvas) {
                                                            { modifier, onFrame ->
                                                                canvasLayers.Render(
                                                                    current = currentCanvasLayer,
                                                                    playing = true,
                                                                    onError = { layer ->
                                                                        viewModel.retryMusicVideoCanvas(layer.songId, layer.url)
                                                                    },
                                                                    modifier = modifier,
                                                                    onFrame = { frame ->
                                                                        if (frame != null && frame.height > 0) {
                                                                            canvasFrameLandscape = frame.width > frame.height * 1.15f
                                                                        }
                                                                        onFrame?.invoke(frame)
                                                                    },
                                                                )
                                                            }
                                                        } else {
                                                            null
                                                        },
                                                )
                                            }
                                        }
                                        playerLyricsContrastScrim(true)
                                        LandscapeLyricsFullscreenContent(
                                            viewModel = viewModel,
                                            currentSong = currentSong,
                                            isPlaying = isPlaying,
                                            isLiked = isLiked,
                                            uiState = uiState,
                                            textBackgroundColor = textBackgroundColor,
                                            castState = castState,
                                            isListenTogetherGuest = isListenTogetherGuest,
                                            showLyricsOffsetEditor = showLyricsOffsetEditor,
                                            onLyricsOffsetChange = { offset ->
                                                currentSong?.let { viewModel.setLyricsOffset(it.id, offset) }
                                            },
                                            onDoneLyricsOffset = { showLyricsOffsetEditor = false },
                                            onNavigateToArtist = onNavigateToArtist,
                                            onNavigateToAlbum = onNavigateToAlbum,
                                            onShowLyricsMenu = { showLyricsMenu = true },
                                            lyricsOnLeft = landscapeLyricsOnLeft,
                                            onLyricsOnLeftChange = { Settings.shared.landscapeLyricsOnLeft = it },
                                        )
                                    }
                                }
                            }
                        } else {
                            // Split-screen windows can be shorter than the controls; scroll instead of overlapping them.
                            val portraitScroll = rememberScrollState()
                            val scrollsPortrait = maxHeight < MinPortraitPlayerHeight
                            // Open on the playback controls; the bottom bar would otherwise cover them.
                            LaunchedEffect(scrollsPortrait) {
                                if (scrollsPortrait) {
                                    portraitScroll.scrollTo(snapshotFlow { portraitScroll.maxValue }.first { it > 0 })
                                }
                            }
                            Column(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (scrollsPortrait) {
                                                // Pulling down past the top still collapses the player.
                                                Modifier
                                                    .nestedScroll(bottomSheetState.preUpPostDownNestedScrollConnection)
                                                    .verticalScroll(portraitScroll)
                                                    .height(MinPortraitPlayerHeight)
                                            } else {
                                                Modifier.fillMaxHeight()
                                            },
                                        ).windowInsetsPadding(WindowInsets.safeDrawing)
                                        .windowInsetsPadding(
                                            WindowInsets.mandatorySystemGestures.only(WindowInsetsSides.Bottom),
                                        ).padding(horizontal = if (compactLyrics) 10.dp else 24.dp)
                                        .padding(top = 4.dp),
                            ) {
                                AnimatedContent(
                                    targetState = uiState.isLyricsVisible,
                                    transitionSpec = {
                                        fadeIn(animationSpec = tween(400, delayMillis = 90))
                                            .togetherWith(fadeOut(animationSpec = tween(400)))
                                    },
                                    label = "lyricsToggle",
                                    modifier = Modifier.weight(1f),
                                ) { showLyrics ->
                                    if (showLyrics) {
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
                                        )
                                    } else {
                                        Column(
                                            modifier = Modifier.fillMaxSize(),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            AnimatedVisibility(
                                                visible = !canvasMinimalUi && !playerActionsAtBottom,
                                                enter = canvasControlsEnter,
                                                exit = canvasControlsExit,
                                            ) {
                                                Box(
                                                    modifier =
                                                        Modifier
                                                            .fillMaxWidth()
                                                            .padding(
                                                                bottom = if (compactPortraitHeight) 0.dp else 12.dp,
                                                            ).height(48.dp),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    val songText =
                                                        stringResource(Res.string.song)
                                                    val videoText =
                                                        stringResource(Res.string.video)
                                                    val isVideoActive = isVideoModeActive
                                                    val isVideoResolving = isVideoModeResolving
                                                    val isResolvingToVideo = isVideoResolving && !isVideoActive
                                                    val isResolvingToSong = isVideoResolving && isVideoActive

                                                    val useLightClassicActionColors =
                                                        playerType == PlayerType.CLASSIC &&
                                                            Settings.shared.monochromePlayerControls &&
                                                            isLightPlayerAppTheme() &&
                                                            !usesDarkBackdropPalette
                                                    // Metadata contrast does not describe the artwork behind the top buttons.
                                                    val protectTopActionContrast =
                                                        staticFullscreenArtwork && usesAdaptiveMonochromePlayerControls()
                                                    val topActionContainerColor =
                                                        if (protectTopActionContrast) {
                                                            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.8f)
                                                        } else if (usesAdaptiveMonochromePlayerControls()) {
                                                            adaptivePlayerControlContainerColor()
                                                        } else if (Settings.shared.monochromePlayerControls &&
                                                            playerBackground == PlayerBackgroundStyle.SOLID
                                                        ) {
                                                            playerInactiveControlContainerColor()
                                                        } else if (playerType == PlayerType.CLASSIC) {
                                                            classicPlayerControlContainerColor().copy(alpha = 0.8f)
                                                        } else {
                                                            playerInactiveControlContainerColor().copy(alpha = 0.8f)
                                                        }
                                                    val topActionContentColor =
                                                        if (protectTopActionContrast) {
                                                            MaterialTheme.colorScheme.onSecondaryContainer
                                                        } else if (usesAdaptiveMonochromePlayerControls()) {
                                                            adaptivePlayerControlContentColor()
                                                        } else if (playerType == PlayerType.CLASSIC) {
                                                            classicPlayerControlContentColor()
                                                        } else {
                                                            playerControlContentColor()
                                                        }

                                                    if (showVideoButton && playerType == PlayerType.CLASSIC) {
                                                        VintageAudioVideoModeSwitcher(
                                                            songDescription = songText,
                                                            videoDescription = videoText,
                                                            isVideoActive = isVideoActive,
                                                            isResolving = isVideoResolving,
                                                            darkBackdrop = usesDarkBackdropPalette,
                                                            containerColor = topActionContainerColor,
                                                            contentColor = topActionContentColor,
                                                            onSongClick = {
                                                                hapticManager.perform(HapticEvent.PRESS)
                                                                playerConnection?.setVideoMode(false)
                                                            },
                                                            onVideoClick = {
                                                                hapticManager.perform(HapticEvent.PRESS)
                                                                playerConnection?.setVideoMode(true)
                                                            },
                                                        )
                                                    }

                                                    if (showVideoButton && playerType != PlayerType.CLASSIC) {
                                                        ButtonGroup(
                                                            overflowIndicator = { menuState ->
                                                                ButtonGroupDefaults.OverflowIndicator(menuState)
                                                            },
                                                            horizontalArrangement =
                                                                Arrangement.spacedBy(
                                                                    ButtonGroupDefaults.ConnectedSpaceBetween,
                                                                ),
                                                            modifier = Modifier.height(40.dp),
                                                        ) {
                                                            val songSelected = !isVideoActive
                                                            customItem(
                                                                buttonGroupContent = {
                                                                    val interactionSource = remember { MutableInteractionSource() }
                                                                    ToggleButton(
                                                                        interactionSource = interactionSource,
                                                                        checked = songSelected,
                                                                        enabled = !isVideoResolving,
                                                                        onCheckedChange = {
                                                                            hapticManager.perform(HapticEvent.PRESS)
                                                                            playerConnection?.setVideoMode(false)
                                                                        },
                                                                        shapes = staticConnectedLeadingButtonShapes(),
                                                                        contentPadding = PaddingValues(0.dp),
                                                                        colors =
                                                                            ToggleButtonDefaults.colors(
                                                                                containerColor = topActionContainerColor,
                                                                                contentColor =
                                                                                topActionContentColor,
                                                                                checkedContainerColor = MaterialTheme.colorScheme.primary,
                                                                                checkedContentColor = MaterialTheme.colorScheme.onPrimary,
                                                                                disabledContainerColor =
                                                                                topActionContainerColor,
                                                                                disabledContentColor =
                                                                                    MaterialTheme.colorScheme.onSecondaryContainer,
                                                                            ),
                                                                        modifier =
                                                                            Modifier
                                                                                .size(
                                                                                    width = 46.dp,
                                                                                    height = 40.dp,
                                                                                ).animateWidth(interactionSource, 12.dp)
                                                                                .playerControlBlend(),
                                                                    ) {
                                                                        if (isResolvingToSong && LocalPlayerContentActive.current) {
                                                                            LoadingIndicator(
                                                                                modifier = Modifier.size(18.dp),
                                                                                color = MaterialTheme.colorScheme.primary,
                                                                            )
                                                                        } else {
                                                                            Icon(
                                                                                imageVector =
                                                                                    if (songSelected) {
                                                                                        MetrolistIcons.Filled.Headphones
                                                                                    } else {
                                                                                        MetrolistIcons.Outlined.Headphones
                                                                                    },
                                                                                contentDescription = songText,
                                                                                modifier = Modifier.size(20.dp),
                                                                            )
                                                                        }
                                                                    }
                                                                },
                                                                menuContent = {
                                                                    PlayerControlColors {
                                                                        DropdownMenuItem(
                                                                            leadingIcon = {
                                                                                if (isResolvingToSong && LocalPlayerContentActive.current) {
                                                                                    LoadingIndicator(
                                                                                        modifier = Modifier.size(20.dp),
                                                                                        color = MaterialTheme.colorScheme.primary,
                                                                                    )
                                                                                } else {
                                                                                    Icon(
                                                                                        imageVector =
                                                                                            if (songSelected) {
                                                                                                MetrolistIcons.Filled.Headphones
                                                                                            } else {
                                                                                                MetrolistIcons.Outlined.Headphones
                                                                                            },
                                                                                        contentDescription = null,
                                                                                    )
                                                                                }
                                                                            },
                                                                            text = { Text(songText) },
                                                                            enabled = !isVideoResolving,
                                                                            onClick = {
                                                                                hapticManager.perform(HapticEvent.PRESS)
                                                                                playerConnection?.setVideoMode(false)
                                                                            },
                                                                        )
                                                                    }
                                                                },
                                                            )

                                                            customItem(
                                                                buttonGroupContent = {
                                                                    val interactionSource = remember { MutableInteractionSource() }
                                                                    ToggleButton(
                                                                        interactionSource = interactionSource,
                                                                        checked = isVideoActive,
                                                                        enabled = showVideoButton && !isVideoResolving,
                                                                        onCheckedChange = {
                                                                            hapticManager.perform(HapticEvent.PRESS)
                                                                            playerConnection?.setVideoMode(true)
                                                                        },
                                                                        shapes = staticConnectedTrailingButtonShapes(),
                                                                        contentPadding = PaddingValues(0.dp),
                                                                        colors =
                                                                            ToggleButtonDefaults.colors(
                                                                                containerColor = topActionContainerColor,
                                                                                contentColor =
                                                                                topActionContentColor,
                                                                                checkedContainerColor = MaterialTheme.colorScheme.primary,
                                                                                checkedContentColor = MaterialTheme.colorScheme.onPrimary,
                                                                                disabledContainerColor =
                                                                                topActionContainerColor,
                                                                                disabledContentColor =
                                                                                    MaterialTheme.colorScheme.onSecondaryContainer,
                                                                            ),
                                                                        modifier =
                                                                            Modifier
                                                                                .size(
                                                                                    width = 46.dp,
                                                                                    height = 40.dp,
                                                                                ).animateWidth(interactionSource, 12.dp)
                                                                                .playerControlBlend(),
                                                                    ) {
                                                                        if (isResolvingToVideo && LocalPlayerContentActive.current) {
                                                                            LoadingIndicator(
                                                                                modifier = Modifier.size(18.dp),
                                                                                color = MaterialTheme.colorScheme.primary,
                                                                            )
                                                                        } else {
                                                                            Icon(
                                                                                imageVector =
                                                                                    if (isVideoActive) {
                                                                                        MetrolistIcons.Filled.SmartDisplay
                                                                                    } else {
                                                                                        MetrolistIcons.Outlined.SmartDisplay
                                                                                    },
                                                                                contentDescription = videoText,
                                                                                modifier = Modifier.size(20.dp),
                                                                            )
                                                                        }
                                                                    }
                                                                },
                                                                menuContent = {
                                                                    PlayerControlColors {
                                                                        DropdownMenuItem(
                                                                            leadingIcon = {
                                                                                if (isResolvingToVideo &&
                                                                                    LocalPlayerContentActive.current
                                                                                ) {
                                                                                    LoadingIndicator(
                                                                                        modifier = Modifier.size(20.dp),
                                                                                        color = MaterialTheme.colorScheme.primary,
                                                                                    )
                                                                                } else {
                                                                                    Icon(
                                                                                        imageVector =
                                                                                            if (isVideoActive) {
                                                                                                MetrolistIcons.Filled.SmartDisplay
                                                                                            } else {
                                                                                                MetrolistIcons.Outlined.SmartDisplay
                                                                                            },
                                                                                        contentDescription = null,
                                                                                    )
                                                                                }
                                                                            },
                                                                            text = { Text(videoText) },
                                                                            enabled = showVideoButton && !isVideoResolving,
                                                                            onClick = {
                                                                                hapticManager.perform(HapticEvent.PRESS)
                                                                                playerConnection?.setVideoMode(true)
                                                                            },
                                                                        )
                                                                    }
                                                                },
                                                            )
                                                        }
                                                    }

                                                    if (!showVideoButton && playerType == PlayerType.CLASSIC) {
                                                        Column(
                                                            horizontalAlignment = Alignment.CenterHorizontally,
                                                            modifier = Modifier.align(Alignment.Center).padding(horizontal = 52.dp),
                                                        ) {
                                                            Text(
                                                                text = stringResource(Res.string.now_playing),
                                                                style = MaterialTheme.typography.titleMedium,
                                                                color = textBackgroundColor,
                                                                maxLines = 1,
                                                            )
                                                            uiState.queueTitle?.takeIf { it.isNotBlank() }?.let { playingFrom ->
                                                                Text(
                                                                    text = playingFrom,
                                                                    style = MaterialTheme.typography.titleMedium,
                                                                    color = textBackgroundColor.copy(alpha = 0.8f),
                                                                    maxLines = 1,
                                                                    modifier =
                                                                        Modifier.playbackMarquee(
                                                                            iterations = if (LocalPlayerContentActive.current) 1 else 0,
                                                                            initialDelayMillis = 3000,
                                                                            velocity = 30.dp,
                                                                        ),
                                                                )
                                                            }
                                                        }
                                                    }

                                                    FilledIconButton(
                                                        onClick = {
                                                            hapticManager.perform(HapticEvent.PRESS)
                                                            onClose()
                                                        },
                                                        shapes = IconButtonDefaults.shapes(shape = CircleShape),
                                                        colors =
                                                            IconButtonDefaults.filledIconButtonColors(
                                                                containerColor = topActionContainerColor,
                                                                contentColor = topActionContentColor,
                                                            ),
                                                        modifier =
                                                            Modifier
                                                                .align(Alignment.CenterStart)
                                                                .size(36.dp)
                                                                .then(
                                                                    if (useLightClassicActionColors) {
                                                                        Modifier
                                                                    } else {
                                                                        Modifier.playerControlBlend()
                                                                    },
                                                                ),
                                                    ) {
                                                        Icon(
                                                            imageVector = MetrolistIcons.Outlined.KeyboardArrowDown,
                                                            contentDescription = stringResource(Res.string.collapse),
                                                            modifier = Modifier.size(24.dp),
                                                        )
                                                    }

                                                    Row(
                                                        modifier = Modifier.align(Alignment.CenterEnd),
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                    ) {
                                                        if (!isTv && !isListenTogetherGuest && platform.supportsCasting &&
                                                            Settings.shared.isPlayerCastButtonVisible
                                                        ) {
                                                            FilledIconButton(
                                                                onClick = {
                                                                    hapticManager.perform(HapticEvent.PRESS)
                                                                    openCastDialog()
                                                                },
                                                                shapes = IconButtonDefaults.shapes(shape = CircleShape),
                                                                colors =
                                                                    IconButtonDefaults.filledIconButtonColors(
                                                                        containerColor =
                                                                            if (playerType != PlayerType.CLASSIC && castState.isConnected) {
                                                                                playerAccentContainerColor().copy(
                                                                                    alpha = topActionContainerColor.alpha,
                                                                                )
                                                                            } else {
                                                                                topActionContainerColor
                                                                            },
                                                                        contentColor =
                                                                            if (playerType != PlayerType.CLASSIC && castState.isConnected) {
                                                                                playerOnAccentContentColor()
                                                                            } else {
                                                                                topActionContentColor
                                                                            },
                                                                    ),
                                                                modifier =
                                                                    Modifier
                                                                        .size(36.dp)
                                                                        .then(
                                                                            if (useLightClassicActionColors) {
                                                                                Modifier
                                                                            } else {
                                                                                Modifier.playerControlBlend()
                                                                            },
                                                                        ),
                                                            ) {
                                                                Icon(
                                                                    imageVector =
                                                                        if (castState.isConnected) {
                                                                            MetrolistIcons.Filled.Cast
                                                                        } else {
                                                                            MetrolistIcons.Outlined.Cast
                                                                        },
                                                                    contentDescription = stringResource(Res.string.cast),
                                                                    modifier = Modifier.size(20.dp),
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            Column(
                                                modifier = Modifier.weight(1f),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement =
                                                    if (usesFullscreenThumbnail) {
                                                        Arrangement.Bottom
                                                    } else {
                                                        Arrangement.Center
                                                    },
                                            ) {
                                                // Only the artwork card has an above; canvas and fullscreen artwork fill this area.
                                                val activeLyricsAboveArtwork =
                                                    Settings.shared.activeLyricsAboveArtwork &&
                                                        !usesCanvasThumbnail &&
                                                        !usesFullscreenThumbnail
                                                val hasTimedLyrics =
                                                    remember(uiState.lyrics) { LyricsUtils.hasPlaybackTiming(uiState.lyrics) }
                                                // Beside the artwork card, synced lyrics take all the height the artwork leaves.
                                                val activeLyricsFillHeight =
                                                    showActiveLyrics &&
                                                        hasTimedLyrics &&
                                                        !usesCanvasThumbnail &&
                                                        !usesFullscreenThumbnail &&
                                                        !artworkBesideTitle &&
                                                        !showVideoSurface
                                                val minActiveLyricsHeight = activeLyricsMinHeight()
                                                var activeLyricsHeight by remember { mutableIntStateOf(0) }
                                                var activeLyricsVisible by remember { mutableStateOf(false) }
                                                var activeLyricsBlockHeight by remember { mutableIntStateOf(0) }
                                                // While no lyric line shows, the artwork slides to the middle of the lyrics block's space.
                                                // It leaves only after the lines have faded out, and returns before they fade back in.
                                                val activeLyricsSpace by animateFloatAsState(
                                                    targetValue = if (activeLyricsFillHeight && activeLyricsVisible) 1f else 0f,
                                                    animationSpec =
                                                        tween(
                                                            durationMillis = 450,
                                                            delayMillis = if (activeLyricsVisible) 0 else 200,
                                                            easing = FastOutSlowInEasing,
                                                        ),
                                                    label = "activeLyricsSpace",
                                                )
                                                val activeLyricsLine = @Composable { lineModifier: Modifier ->
                                                    ActiveLyricsLine(
                                                        viewModel = viewModel,
                                                        lyrics = uiState.lyrics,
                                                        songId = currentSong?.id,
                                                        timingOffsetMs = uiState.lyricsOffsetMs,
                                                        isPlaying = isPlaying,
                                                        showLyrics = showActiveLyrics,
                                                        textColor = textBackgroundColor,
                                                        isCasting = castState.isConnected,
                                                        isBuffering = castState.isBuffering,
                                                        hasBackground = usesFullscreenThumbnail || canvasMinimalUi,
                                                        aboveArtwork = activeLyricsAboveArtwork,
                                                        fillHeight = activeLyricsFillHeight,
                                                        onVisibleChange = { activeLyricsVisible = it },
                                                        onActiveHeightChanged = { activeLyricsHeight = it },
                                                        modifier = lineModifier,
                                                    )
                                                }
                                                val placeActiveLyrics = @Composable {
                                                    if (activeLyricsFillHeight) {
                                                        Box(
                                                            modifier =
                                                                Modifier
                                                                    .fillMaxWidth()
                                                                    .weight(1f)
                                                                    .onSizeChanged { activeLyricsBlockHeight = it.height },
                                                        ) {
                                                            activeLyricsLine(Modifier.fillMaxSize())
                                                        }
                                                    } else {
                                                        activeLyricsLine(Modifier.fillMaxWidth())
                                                    }
                                                }

                                                if (activeLyricsAboveArtwork) placeActiveLyrics()

                                                ArtworkSwipeBox(
                                                    enabled = artworkSwipeEnabled,
                                                    sensitivity = Settings.shared.swipeSensitivity,
                                                    canNavigatePrevious = uiState.hasPreviousTrack(),
                                                    canNavigateNext = uiState.canSkipNext,
                                                    previousArtworkUrl = uiState.previousArtworkUrl(),
                                                    nextArtworkUrl = uiState.nextArtworkUrl(),
                                                    // Queue entry identity, so duplicate songs in the queue still count as a track change.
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
                                                    fullscreenSwipeState = activeFullscreenSwipeState,
                                                    modifier =
                                                        Modifier
                                                            .fillMaxWidth()
                                                            .then(
                                                                if (activeLyricsFillHeight) {
                                                                    val measuredHeight =
                                                                        with(LocalDensity.current) {
                                                                            activeLyricsHeight.toDp()
                                                                        }
                                                                    Modifier.leaveVerticalSpace(
                                                                        maxOf(minActiveLyricsHeight, measuredHeight + 16.dp),
                                                                    )
                                                                } else {
                                                                    Modifier.weight(
                                                                        1f,
                                                                        fill = usesCanvasThumbnail || usesFullscreenThumbnail,
                                                                    )
                                                                },
                                                            ).graphicsLayer {
                                                                if (activeLyricsFillHeight) {
                                                                    val direction = if (activeLyricsAboveArtwork) -1f else 1f
                                                                    val centeringOffset = activeLyricsBlockHeight / 2f
                                                                    translationY = direction * (1f - activeLyricsSpace) * centeringOffset
                                                                }
                                                            }.artworkSeekGestures(
                                                                seekEnabled = !isListenTogetherGuest,
                                                                stepMs = artworkSeekStepMs,
                                                                onTap =
                                                                    if (isCanvasBackdropVisible && allowArtworkExpansion) {
                                                                        { canvasMinimalUi = !canvasMinimalUi }
                                                                    } else {
                                                                        null
                                                                    },
                                                                tapLabel =
                                                                    if (isCanvasBackdropVisible && allowArtworkExpansion) {
                                                                        stringResource(
                                                                            if (canvasMinimalUi) Res.string.expand else Res.string.collapse,
                                                                        )
                                                                    } else {
                                                                        null
                                                                    },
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
                                                                        .aspectRatio(1f)
                                                                        .clip(albumArtShape)
                                                                },
                                                        )
                                                    },
                                                ) {
                                                    if (
                                                        !showVideoSurface &&
                                                        !usesFullscreenThumbnail &&
                                                        !usesCanvasThumbnail &&
                                                        !artworkBesideTitle &&
                                                        currentSong?.displayThumbnail != null &&
                                                        !(
                                                            isVideoModeActive &&
                                                                videoPlaybackResource?.hasVideo == true &&
                                                                bottomSheetState.isCollapsed
                                                        )
                                                    ) {
                                                        with(sharedTransitionScope) {
                                                            Box(
                                                                modifier =
                                                                    Modifier
                                                                        .sharedElement(
                                                                            sharedContentState =
                                                                                rememberSharedContentState(
                                                                                    ALBUM_ART_SHARED_KEY,
                                                                                ),
                                                                            animatedVisibilityScope = this@AnimatedContent,
                                                                            boundsTransform = albumArtBoundsTransform,
                                                                            clipInOverlayDuringTransition = OverlayClip(albumArtShape),
                                                                        ).aspectRatio(1f)
                                                                        .clip(albumArtShape),
                                                            ) {
                                                                CrossfadeArtwork(
                                                                    animate = LocalPlayerContentActive.current,
                                                                    currentUrl = currentSong.displayThumbnail,
                                                                    nextUrl = crossfadeNextArtworkUrl,
                                                                    progress = artworkCrossfadeProgress,
                                                                    contentDescription = stringResource(Res.string.album_art),
                                                                    modifier = Modifier.fillMaxSize(),
                                                                    contentScale = ContentScale.Crop,
                                                                )
                                                                if (!uiState.isLyricsVisible) artworkOverlay(Modifier.fillMaxSize())
                                                            }
                                                        }
                                                    }
                                                    if (showVideoSurface || prepareVideoSurface) {
                                                        platform.MusicVideoSurface(
                                                            cornerRadius = 0.dp,
                                                            fillContainer = true,
                                                            showControls = showVideoSurface,
                                                            showPlaceholder = showVideoSurface,
                                                            onFullscreenClick = onToggleFullscreen,
                                                            modifier =
                                                                Modifier.requiredWidthIn(max = windowWidth),
                                                        )
                                                    }
                                                }

                                                if (!activeLyricsAboveArtwork) placeActiveLyrics()
                                            }
                                        }
                                    }
                                }

                                AnimatedVisibility(
                                    visible = uiState.isLyricsVisible && showLyricsOffsetEditor,
                                    enter = expandVertically() + fadeIn(),
                                    exit = shrinkVertically() + fadeOut(),
                                ) {
                                    LyricsOffsetEditor(
                                        offsetMs = uiState.lyricsOffsetMs,
                                        onOffsetChange = { offset -> currentSong?.let { viewModel.setLyricsOffset(it.id, offset) } },
                                        onDone = { showLyricsOffsetEditor = false },
                                        contentColor = textBackgroundColor,
                                    )
                                }

                                Spacer(
                                    modifier =
                                        Modifier.height(
                                            if (compactLyrics) {
                                                4.dp
                                            } else if (showLyricsOffsetEditor ||
                                                compactPortraitHeight
                                            ) {
                                                8.dp
                                            } else {
                                                24.dp
                                            },
                                        ),
                                )

                                Row(
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        AnimatedVisibility(
                                            visible =
                                                (!compactLyrics || screenWidth >= 480.dp) &&
                                                    (usesCanvasThumbnail || uiState.isLyricsVisible || artworkBesideTitle) &&
                                                    currentSong?.displayThumbnail != null,
                                            enter = expandHorizontally(clip = false) + fadeIn(),
                                            exit = shrinkHorizontally(clip = false) + fadeOut(),
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                if (usesFullscreenThumbnail) {
                                                    CrossfadeArtwork(
                                                        animate = LocalPlayerContentActive.current,
                                                        currentUrl = currentSong?.displayThumbnail,
                                                        nextUrl = crossfadeNextArtworkUrl,
                                                        progress = artworkCrossfadeProgress,
                                                        contentDescription = stringResource(Res.string.small_album_art),
                                                        modifier =
                                                            Modifier
                                                                .size(48.dp)
                                                                .clip(smallAlbumArtShape),
                                                        contentScale = ContentScale.Crop,
                                                    )
                                                } else {
                                                    with(sharedTransitionScope) {
                                                        Box(
                                                            modifier =
                                                                Modifier
                                                                    .sharedElement(
                                                                        sharedContentState =
                                                                            rememberSharedContentState(
                                                                                ALBUM_ART_SHARED_KEY,
                                                                            ),
                                                                        animatedVisibilityScope = this@AnimatedVisibility,
                                                                        boundsTransform = albumArtBoundsTransform,
                                                                        clipInOverlayDuringTransition =
                                                                            OverlayClip(
                                                                                smallAlbumArtShape,
                                                                            ),
                                                                    ).size(48.dp)
                                                                    .clip(smallAlbumArtShape),
                                                        ) {
                                                            CrossfadeArtwork(
                                                                animate = LocalPlayerContentActive.current,
                                                                currentUrl = currentSong?.displayThumbnail,
                                                                nextUrl = crossfadeNextArtworkUrl,
                                                                progress = artworkCrossfadeProgress,
                                                                contentDescription = stringResource(Res.string.small_album_art),
                                                                modifier = Modifier.fillMaxSize(),
                                                                contentScale = ContentScale.Crop,
                                                            )
                                                            if (uiState.isLyricsVisible) artworkOverlay(Modifier.fillMaxSize())
                                                        }
                                                    }
                                                }
                                                Spacer(modifier = Modifier.width(12.dp))
                                            }
                                        }

                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy((-2).dp),
                                        ) {
                                            val titleEffectsSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
                                            AnimatedContent(
                                                targetState = currentSong,
                                                contentKey = { it?.id },
                                                transitionSpec = {
                                                    (fadeIn(titleEffectsSpec) togetherWith fadeOut(titleEffectsSpec))
                                                        .using(SizeTransform(clip = false))
                                                },
                                                contentAlignment = Alignment.CenterStart,
                                                label = "titleAnimation",
                                                modifier =
                                                    if (usesFullscreenThumbnail) {
                                                        Modifier.onGloballyPositioned { coordinates ->
                                                            playerRootCoordinates?.let { root ->
                                                                // Exclude the sheet translation from the artwork crop bounds.
                                                                songTitleTopPx = root.localPositionOf(coordinates, Offset.Zero).y
                                                                fullscreenTextBounds =
                                                                    root.localBoundingBoxOf(coordinates, clipBounds = false)
                                                            }
                                                        }
                                                    } else {
                                                        Modifier
                                                    },
                                            ) { displayedSong ->
                                                Column(
                                                    verticalArrangement = Arrangement.spacedBy((-2).dp),
                                                ) {
                                                    Text(
                                                        text = displayedSong?.title ?: stringResource(Res.string.unknown),
                                                        style =
                                                            if (usesCanvasThumbnail || compactLyrics) {
                                                                MaterialTheme.typography.titleMedium
                                                            } else {
                                                                MaterialTheme.typography.titleLarge
                                                            },
                                                        fontWeight = FontWeight.Bold,
                                                        color = textBackgroundColor,
                                                        maxLines = if (compactLyrics) 2 else 1,
                                                        softWrap = compactLyrics,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier =
                                                            Modifier
                                                                .clickable(enabled = displayedSong?.albumId != null) {
                                                                    displayedSong?.albumId?.let(onNavigateToAlbum)
                                                                }.then(
                                                                    displayedSong?.let { song ->
                                                                        rememberTrackMarquee(
                                                                            trackId = song.id,
                                                                            enabled =
                                                                                LocalPlayerContentActive.current && !compactLyrics,
                                                                            initialDelayMillis = 3000L,
                                                                        )
                                                                    } ?: Modifier,
                                                                ),
                                                    )
                                                    PlayerArtistLine(
                                                        artists = displayedSong?.artists,
                                                        isExplicit = displayedSong?.isExplicit == true,
                                                        onNavigateToArtist = onNavigateToArtist,
                                                        iterations = if (LocalPlayerContentActive.current) 1 else 0,
                                                        style =
                                                            if (usesCanvasThumbnail || compactLyrics) {
                                                                MaterialTheme.typography.bodyMedium
                                                            } else {
                                                                MaterialTheme.typography.titleMedium
                                                            },
                                                        color =
                                                            textBackgroundColor.copy(
                                                                alpha =
                                                                    if (whiteOverArtwork ||
                                                                        (
                                                                            playerBackground == PlayerBackgroundStyle.LIQUID &&
                                                                                MaterialTheme.colorScheme.surface.luminance() >= 0.5f
                                                                        )
                                                                    ) {
                                                                        1f
                                                                    } else {
                                                                        0.7f
                                                                    },
                                                            ),
                                                        modifier =
                                                            Modifier
                                                                .then(
                                                                    if (usesFullscreenThumbnail) {
                                                                        Modifier.onGloballyPositioned { coordinates ->
                                                                            playerRootCoordinates?.let { root ->
                                                                                artistBottomPx =
                                                                                    root.localPositionOf(coordinates, Offset.Zero).y +
                                                                                    coordinates.size.height
                                                                            }
                                                                        }
                                                                    } else {
                                                                        Modifier
                                                                    },
                                                                ),
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.width(12.dp))

                                    AnimatedVisibility(
                                        visible = !canvasMinimalUi,
                                        modifier =
                                            Modifier.onGloballyPositioned { coordinates ->
                                                playerRootCoordinates?.let { root ->
                                                    if (root.isAttached && coordinates.isAttached) {
                                                        lyricsExpandOrigin =
                                                            root.localBoundingBoxOf(coordinates, clipBounds = false).center
                                                    }
                                                }
                                            },
                                        enter =
                                            expandHorizontally(animationSpec = canvasSpatialSpec) +
                                                fadeIn(animationSpec = canvasEffectsSpec),
                                        exit =
                                            shrinkHorizontally(animationSpec = canvasSpatialSpec) +
                                                fadeOut(animationSpec = canvasEffectsSpec),
                                    ) {
                                        if (playerType == PlayerType.CLASSIC) {
                                            VintageClassicActionButtons(
                                                isLyricsVisible = uiState.isLyricsVisible,
                                                isLyricsExpanded = uiState.isLyricsExpanded,
                                                shareDescription = stringResource(Res.string.share),
                                                expandDescription = stringResource(Res.string.expand),
                                                collapseDescription = stringResource(Res.string.collapse),
                                                moreDescription = stringResource(Res.string.more_options),
                                                moreLyricsDescription = stringResource(Res.string.more_lyrics_options),
                                                onToggleLyricsExpanded = {
                                                    Logger.d(
                                                        "Haptics",
                                                        "Trigger PlayerScreen lyrics expand click expanded=${!uiState.isLyricsExpanded}",
                                                    )
                                                    hapticManager.perform(HapticEvent.PRESS)
                                                    viewModel.setLyricsExpanded(!uiState.isLyricsExpanded)
                                                },
                                                onShowLyricsMenu = {
                                                    hapticManager.perform(HapticEvent.PRESS)
                                                    showLyricsMenu = true
                                                },
                                                onShareClick = {
                                                    Logger.d("Haptics", "Trigger PlayerScreen share click")
                                                    hapticManager.perform(HapticEvent.PRESS)
                                                    shareDisplayedSong()
                                                },
                                                onShowPlayerMenu = {
                                                    hapticManager.perform(HapticEvent.PRESS)
                                                    showPlayerMenu = true
                                                },
                                                buttonColor = playerInactiveControlContainerColor(),
                                                onButtonColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                            )
                                        } else {
                                            PlayerActionRow(
                                                isLyricsVisible = uiState.isLyricsVisible,
                                                isLyricsExpanded = uiState.isLyricsExpanded,
                                                onToggleLyricsExpanded = {
                                                    Logger.d(
                                                        "Haptics",
                                                        "Trigger PlayerScreen lyrics expand click expanded=${!uiState.isLyricsExpanded}",
                                                    )
                                                    hapticManager.perform(HapticEvent.PRESS)
                                                    viewModel.setLyricsExpanded(!uiState.isLyricsExpanded)
                                                },
                                                onShowLyricsMenu = { showLyricsMenu = true },
                                                isLiked = isLiked,
                                                onLikeClick = {
                                                    Logger.d("Haptics", "Trigger PlayerScreen like click liked=$isLiked")
                                                    hapticManager.toggle(!isLiked)
                                                    toggleDisplayedLike()
                                                },
                                                onShareClick = {
                                                    Logger.d("Haptics", "Trigger PlayerScreen share click")
                                                    hapticManager.perform(HapticEvent.PRESS)
                                                    shareDisplayedSong()
                                                },
                                                onAltShareClick = { onCopied ->
                                                    Logger.d("Haptics", "Trigger PlayerScreen alt share click")
                                                    hapticManager.perform(HapticEvent.PRESS)
                                                    copyDisplayedSongLink(onCopied)
                                                },
                                            )
                                        }
                                    }
                                }

                                playerControlsTransition.AnimatedVisibility(
                                    visible = { (expanded, _) -> !expanded || showControlsInFullscreen },
                                    enter = lyricsControlsEnter,
                                    exit = lyricsControlsExit,
                                ) {
                                    Column {
                                        Spacer(modifier = Modifier.height(12.dp))
                                        PlayerProgressSlider(
                                            viewModel = viewModel,
                                            duration = duration,
                                            isPlaying = isPlaying,
                                            textBackgroundColor = textBackgroundColor,
                                            canSeek = !isListenTogetherGuest,
                                            isCasting = castState.isConnected,
                                            songId = currentSong?.id,
                                            isLive = uiState.isLive || playbackResource?.isLive == true,
                                        )
                                    }
                                }

                                playerControlsTransition.AnimatedVisibility(
                                    visible = { (expanded, minimalUi) ->
                                        (!expanded || showControlsInFullscreen) && !minimalUi
                                    },
                                    enter = lyricsControlsEnter,
                                    exit = lyricsControlsExit,
                                ) {
                                    Column {
                                        if (!isListenTogetherGuest) {
                                            Spacer(modifier = Modifier.height(8.dp))

                                            when (playerType) {
                                                PlayerType.CLASSIC -> {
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
                                                        isLoading = isPlayerLoading && contentActive,
                                                        showLoadingIndicator = !hasVisibleVideoTransitionIndicator,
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
                                                            Logger.d(
                                                                "Haptics",
                                                                "Trigger PlayerScreen play pause click isPlaying=$isPlaying",
                                                            )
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
                                                            hapticManager.toggle(!isLiked)
                                                            toggleDisplayedLike()
                                                        },
                                                        favoriteContentColor =
                                                            textBackgroundColor.takeIf {
                                                                usesAdaptiveMonochromePlayerControls() && whiteOverArtwork
                                                            },
                                                        favoriteModifier =
                                                            Modifier
                                                                .onGloballyPositioned { coordinates ->
                                                                    playerRootCoordinates?.let { root ->
                                                                        fullscreenFavoriteBounds =
                                                                            root.localBoundingBoxOf(coordinates, clipBounds = false)
                                                                    }
                                                                },
                                                        contentColor = playerAccentContentColor(),
                                                        buttonColor = playerAccentContainerColor(),
                                                        onButtonColor = playerOnAccentContentColor(),
                                                        modifier = Modifier.fillMaxWidth(),
                                                        buttonSize = primaryControlSize,
                                                    )
                                                }

                                                PlayerType.VINTAGE -> {
                                                    VintagePlayerControls(
                                                        playPauseFocusRequester = playPauseFocusRequester,
                                                        text = vintagePlayerControlsText(),
                                                        buttonSize = primaryControlSize,
                                                        iconSize = 54.dp,
                                                        isPlaying = isPlaying,
                                                        isLoading = isPlayerLoading && contentActive,
                                                        showLoadingIndicator = !hasVisibleVideoTransitionIndicator,
                                                        onSkipPrevious = {
                                                            Logger.d("Haptics", "Trigger PlayerScreen previous click")
                                                            hapticManager.perform(HapticEvent.PRESS)
                                                            viewModel.previous()
                                                        },
                                                        onTogglePlay = {
                                                            Logger.d(
                                                                "Haptics",
                                                                "Trigger PlayerScreen play pause click isPlaying=$isPlaying",
                                                            )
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

                                                PlayerType.MODERN -> {
                                                    PlayerPrimaryControls(
                                                        isPlaying = isPlaying,
                                                        isLoading = isPlayerLoading && contentActive,
                                                        showLoadingIndicator = !hasVisibleVideoTransitionIndicator,
                                                        playText = stringResource(Res.string.play),
                                                        pauseText = stringResource(Res.string.pause),
                                                        onSkipPrevious = {
                                                            Logger.d("Haptics", "Trigger PlayerScreen previous click")
                                                            hapticManager.perform(HapticEvent.PRESS)
                                                            viewModel.previous()
                                                        },
                                                        onTogglePlay = {
                                                            Logger.d(
                                                                "Haptics",
                                                                "Trigger PlayerScreen play pause click isPlaying=$isPlaying",
                                                            )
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

                                playerControlsTransition.AnimatedVisibility(
                                    visible = { (expanded, minimalUi) -> !minimalUi && !(uiState.isLyricsVisible && expanded) },
                                    enter = lyricsControlsEnter,
                                    exit = lyricsControlsExit,
                                ) {
                                    Spacer(
                                        modifier =
                                            Modifier.height(
                                                when {
                                                    compactLyrics -> queueCollapsedBound - navigationBarBottomPadding
                                                    usesCompactQueuePeek -> QueuePeekHeight
                                                    else -> QueuePeekHeight + 32.dp
                                                },
                                            ),
                                    )
                                }
                                playerControlsTransition.AnimatedVisibility(
                                    visible = { (expanded, minimalUi) ->
                                        expanded && playerType == PlayerType.CLASSIC && controlsVisible &&
                                            !minimalUi
                                    },
                                    enter = lyricsControlsEnter,
                                    exit = lyricsControlsExit,
                                ) {
                                    Spacer(modifier = Modifier.height(24.dp))
                                }
                            }
                        }
                    }

                    if (!useLandscapeLayout) {
                        playerControlsTransition.AnimatedVisibility(
                            visible = { (expanded, minimalUi) -> !minimalUi && !(uiState.isLyricsVisible && expanded) },
                            enter = lyricsSheetEnter,
                            exit = lyricsSheetExit,
                        ) {
                            if (queueOpen) {
                                Box(
                                    modifier =
                                        Modifier
                                            .fillMaxSize()
                                            .drawBehind {
                                                drawRect(
                                                    Color.Black.copy(alpha = 0.5f * queueSheetState.progress.coerceIn(0f, 1f)),
                                                )
                                            }.focusProperties { canFocus = false }
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                                onClick = { queueSheetState.collapseSoft() },
                                            ),
                                )
                            }
                            BottomSheet(
                                state = queueSheetState,
                                backHandlerEnabled = isPlayerBackHandlerEnabled,
                                predictiveBack = true,
                                modifier =
                                    Modifier
                                        .fillMaxSize()
                                        .then(if (isTv) Modifier.padding(top = queueSheetTopPadding) else Modifier),
                                isDraggableWhenCollapsed = true,
                                collapsedContentAlpha = { progress -> (1f - progress * 5f).coerceIn(0f, 1f) },
                                contentAlpha = { progress -> ((progress - 0.2f) * 4f).coerceIn(0f, 1f) },
                                preserveContentWhenCollapsed = false,
                                background = {
                                    if (queueOpen) {
                                        Box(
                                            modifier =
                                                Modifier
                                                    .fillMaxSize()
                                                    .drawBehind {
                                                        drawRect(
                                                            Color.Black.copy(
                                                                alpha =
                                                                    (if (isTv) 0.5f else 0.25f) * queueSheetState.progress.coerceIn(0f, 1f),
                                                            ),
                                                        )
                                                    }.focusProperties { canFocus = false }
                                                    .clickable(
                                                        interactionSource = remember { MutableInteractionSource() },
                                                        indication = null,
                                                        onClick = { queueSheetState.collapseSoft() },
                                                    ),
                                        )
                                    }
                                },
                                collapsedContent = {
                                    // The collapsed bar sits on the player backdrop, not the sheet surface.
                                    PlayerControlColors(darkBackdrop = playerColorScheme.surface.luminance() < 0.5f) {
                                        if (playerType == PlayerType.CLASSIC) {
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
                                                            showSleepTimerDialog = true
                                                        }
                                                    } else {
                                                        null
                                                    },
                                                lyricsText = stringResource(Res.string.lyrics),
                                                onQueueClick = {
                                                    hapticManager.perform(HapticEvent.PRESS)
                                                    openQueueSheet()
                                                },
                                                onLyricsClick = {
                                                    hapticManager.toggle(!uiState.isLyricsVisible)
                                                    viewModel.setLyricsVisible(!uiState.isLyricsVisible)
                                                },
                                                iconColor = playerAccentContentColor(),
                                                labelColor = playerControlContentColor(),
                                                modifier = Modifier.padding(bottom = navigationBarBottomPadding),
                                            )
                                        } else {
                                            PlayerBottomControls(
                                                sleepTimerState = sleepTimerState,
                                                onShowSleepTimer = { showSleepTimerDialog = true },
                                                isShuffleOn = isShuffleOn,
                                                onToggleShuffle = viewModel::toggleShuffle,
                                                repeatMode = repeatMode,
                                                onToggleRepeat = viewModel::toggleRepeat,
                                                navigationBarBottomPadding = navigationBarBottomPadding,
                                                onOpenQueue = ::openQueueSheet,
                                                onShowPlayerMenu = { showPlayerMenu = true },
                                                isLyricsVisible = uiState.isLyricsVisible,
                                                onIsLyricsVisibleChange = { visible -> viewModel.setLyricsVisible(visible) },
                                                isVideoAvailable = uiState.isVideoAvailable,
                                                isListenTogetherGuest = isListenTogetherGuest,
                                                onCastClick =
                                                    if (playerActionsAtBottom &&
                                                        !isTv &&
                                                        !isListenTogetherGuest &&
                                                        platform.supportsCasting &&
                                                        Settings.shared.isPlayerCastButtonVisible
                                                    ) {
                                                        {
                                                            hapticManager.perform(HapticEvent.PRESS)
                                                            openCastDialog()
                                                        }
                                                    } else {
                                                        null
                                                    },
                                                isCasting = castState.isConnected,
                                                onVideoClick =
                                                    if (playerActionsAtBottom && showVideoButton) {
                                                        {
                                                            // A repeated request while the switch resolves would cancel and restart it.
                                                            if (!isVideoModeResolving) {
                                                                hapticManager.perform(HapticEvent.PRESS)
                                                                playerConnection?.setVideoMode(!isVideoModeActive)
                                                            }
                                                        }
                                                    } else {
                                                        null
                                                    },
                                                isVideoActive = isVideoModeActive,
                                                isVideoEnabled = !isVideoModeResolving,
                                                onCollapse = onClose.takeIf { playerActionsAtBottom },
                                                showSleepTimerButton = !playerActionsAtBottom,
                                                compactHandleSpace = usesCompactQueuePeek,
                                            )
                                        }
                                    }
                                },
                            ) {
                                MaterialTheme(colorScheme = playerAppColorScheme) {
                                    CompositionLocalProvider(LocalPlayerAppColorScheme provides playerAppColorScheme) {
                                        val isDarkSurface = MaterialTheme.colorScheme.surface.luminance() < 0.5f
                                        val portraitSheetSurfaceColor =
                                            if (isTv) {
                                                MaterialTheme.colorScheme.surfaceContainerLow
                                            } else if (isDarkSurface) {
                                                MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.72f)
                                            } else {
                                                MaterialTheme.colorScheme.surface.copy(alpha = 0.80f)
                                            }
                                        val portraitInnerQueueColor =
                                            if (isDarkSurface) {
                                                MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.72f)
                                            } else {
                                                MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.78f)
                                            }
                                        Surface(
                                            modifier =
                                                Modifier.fillMaxSize().blockInput(!queueSheetState.acceptsInput),
                                            shape = if (isTv) TopRoundedSurfaceShape(28.dp) else RoundedCornerShape(0.dp),
                                            color = portraitSheetSurfaceColor,
                                        ) {
                                            Column(
                                                modifier =
                                                    Modifier
                                                        .fillMaxSize()
                                                        .then(if (isTv) Modifier else Modifier.padding(top = queueSheetTopPadding))
                                                        .sheetBackContent(),
                                            ) {
                                                QueueSheetDragHandle(
                                                    modifier =
                                                        Modifier
                                                            .align(Alignment.CenterHorizontally)
                                                            .graphicsLayer {
                                                                alpha = ((queueSheetState.progress - 0.4f) * 2.5f).coerceIn(0f, 1f)
                                                            },
                                                )
                                                if (!isTv && playerContentState.isVisible) {
                                                    PortraitQueueHeaderRow(
                                                        viewModel = viewModel,
                                                        currentSong = currentSong,
                                                        crossfadeNextArtworkUrl = crossfadeNextArtworkUrl,
                                                        artworkCrossfadeProgress = artworkCrossfadeProgress,
                                                        isPlaying = isPlaying,
                                                        isListenTogetherGuest = isListenTogetherGuest,
                                                        onCollapseQueue = { queueSheetState.collapseSoft() },
                                                    )
                                                }
                                                if (playerContentState.isVisible) {
                                                    val queueListContent: @Composable () -> Unit = {
                                                        CompositionLocalProvider(
                                                            LocalPlayerContentActive provides playerContentState.isActive,
                                                            LocalPlayerPositionActive provides playerContentState.isPositionActive,
                                                        ) {
                                                            QueueScreen(
                                                                session = queueSession,
                                                                viewModel = viewModel,
                                                                onClose = { queueSheetState.collapseSoft() },
                                                                onShowSleepTimer = { showSleepTimerDialog = true },
                                                                onNavigateToAlbum = { albumId ->
                                                                    queueSheetState.collapseSoft()
                                                                    onNavigateToAlbum(albumId)
                                                                },
                                                                onNavigateToArtist = { artistId ->
                                                                    queueSheetState.collapseSoft()
                                                                    onNavigateToArtist(artistId)
                                                                },
                                                                onNavigateToListenTogether = {
                                                                    queueSheetState.collapseSoft()
                                                                    onNavigateToListenTogether()
                                                                },
                                                                modifier =
                                                                    Modifier
                                                                        .then(if (isTv) Modifier.weight(1f) else Modifier.fillMaxSize())
                                                                        .fillMaxWidth()
                                                                        .then(queueFocusModifier),
                                                                nestedScrollConnection =
                                                                    queueSheetState.preUpPostDownNestedScrollConnection,
                                                                backHandlerEnabled = isPlayerBackHandlerEnabled && queueHandlesBack,
                                                                handleDismissalBack = false,
                                                            )
                                                        }
                                                    }
                                                    if (isTv) {
                                                        queueListContent()
                                                    } else {
                                                        Surface(
                                                            modifier = Modifier.fillMaxWidth().weight(1f),
                                                            shape = TopRoundedSurfaceShape(28.dp),
                                                            color = portraitInnerQueueColor,
                                                        ) {
                                                            queueListContent()
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (isReconnecting) {
                        Text(
                            text = stringResource(Res.string.playback_reconnecting),
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(8.dp),
                        )
                    }

                    val hasVisibleControlsLoadingIndicator =
                        // Landscape ignores the portrait minimal canvas mode, and overlay controls keep their transport in fullscreen lyrics.
                        controlsVisible && !isListenTogetherGuest && (!canvasMinimalUi || useLandscapeLayout) &&
                            (!landscapeLyricsExpanded || landscapeOverlayControls)
                    if (
                        contentActive &&
                        shouldShowPlayerLoadingScreen(
                            isPlayerLoading && !isReconnecting,
                            hasVisibleVideoTransitionIndicator || hasVisibleControlsLoadingIndicator,
                        )
                    ) {
                        LoadingScreen()
                    }

                    if (showDeviceConnectSheet) {
                        PlayerControlColors {
                            platform.DeviceConnectSheet(
                                onDismiss = { showDeviceConnectSheet = false },
                                onNavigateToIntegrations = {
                                    showDeviceConnectSheet = false
                                    onNavigateToIntegrations()
                                },
                            )
                        }
                    }

                    if (useLandscapeLayout) {
                        Box(
                            Modifier
                                .align(Alignment.CenterEnd)
                                .width(queuePanelWidth)
                                .fillMaxHeight()
                                .windowInsetsPadding(
                                    WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End),
                                ),
                        ) {
                            MaterialTheme(colorScheme = playerAppColorScheme) {
                                CompositionLocalProvider(LocalPlayerAppColorScheme provides playerAppColorScheme) {
                                    BottomSheet(
                                        state = queueSheetState,
                                        backHandlerEnabled = isPlayerBackHandlerEnabled,
                                        predictiveBack = true,
                                        isDraggableWhenCollapsed = false,
                                        contentAlpha = { 1f },
                                        collapsedContent = {},
                                    ) {
                                        val landscapeQueueCardColor =
                                            when {
                                                isTv -> {
                                                    MaterialTheme.colorScheme.surface
                                                }

                                                MaterialTheme.colorScheme.surface.luminance() < 0.5f -> {
                                                    MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.72f)
                                                }

                                                else -> {
                                                    MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.78f)
                                                }
                                            }
                                        Surface(
                                            modifier =
                                                Modifier
                                                    .fillMaxSize()
                                                    .then(
                                                        if (isTv) {
                                                            Modifier
                                                        } else {
                                                            Modifier.padding(top = 8.dp, bottom = 8.dp, end = 12.dp)
                                                        },
                                                    ).blockInput(!queueSheetState.acceptsInput),
                                            shape = if (isTv) MaterialTheme.shapes.extraLarge else RoundedCornerShape(28.dp),
                                            color = landscapeQueueCardColor,
                                        ) {
                                            Column(Modifier.fillMaxSize().sheetBackContent()) {
                                                if (isTv) {
                                                    QueueSheetDragHandle(Modifier.align(Alignment.CenterHorizontally))
                                                } else {
                                                    Spacer(Modifier.height(8.dp))
                                                }
                                                QueueScreen(
                                                    session = queueSession,
                                                    viewModel = viewModel,
                                                    onClose = { queueSheetState.collapseSoft() },
                                                    onShowSleepTimer = { showSleepTimerDialog = true },
                                                    onNavigateToAlbum = { albumId ->
                                                        queueSheetState.collapseSoft()
                                                        onNavigateToAlbum(albumId)
                                                    },
                                                    onNavigateToArtist = { artistId ->
                                                        queueSheetState.collapseSoft()
                                                        onNavigateToArtist(artistId)
                                                    },
                                                    onNavigateToListenTogether = {
                                                        queueSheetState.collapseSoft()
                                                        onNavigateToListenTogether()
                                                    },
                                                    modifier = Modifier.fillMaxWidth().weight(1f).then(queueFocusModifier),
                                                    nestedScrollConnection = queueSheetState.preUpPostDownNestedScrollConnection,
                                                    backHandlerEnabled = isPlayerBackHandlerEnabled,
                                                    handleDismissalBack = false,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    MaterialTheme(colorScheme = playerAppColorScheme) {
                        CompositionLocalProvider(LocalPlayerAppColorScheme provides playerAppColorScheme) {
                            PopupVisibility(visible = showPlayerMenu) {
                                platform.PlayerMenu(
                                    viewModel = viewModel,
                                    hasSleepTimerButton = hasSleepTimerButton,
                                    onDismiss = { showPlayerMenu = false },
                                    onNavigateToAlbum = onNavigateToAlbum,
                                    onNavigateToArtist = onNavigateToArtist,
                                    onNavigateToListenTogether = onNavigateToListenTogether,
                                    onShowSongDetails = {
                                        showPlayerMenu = false
                                        showSongDetails = true
                                    },
                                    extraActions = landscapeMenuActions,
                                )
                            }

                            PopupVisibility(visible = showSongDetails) {
                                platform.SongDetailsSheet(viewModel = viewModel, onDismiss = { showSongDetails = false })
                            }

                            PopupVisibility(visible = showSleepTimerDialog) {
                                SleepTimerDialog(
                                    state = sleepTimerState,
                                    onDismiss = { showSleepTimerDialog = false },
                                    onStart = { durationMs, fadeOut, finishCurrentSong ->
                                        playerConnection?.startSleepTimer(durationMs, fadeOut, finishCurrentSong)
                                    },
                                    onStopAfterCurrentSong = { fadeOut -> playerConnection?.stopAfterCurrentSong(fadeOut) },
                                    onStopAtEndOfPlaylist = { fadeOut -> playerConnection?.stopAtEndOfPlaylist(fadeOut) },
                                    onCancelTimer = { playerConnection?.cancelSleepTimer() },
                                )
                            }

                            PopupVisibility(visible = showLyricsMenu) {
                                platform.LyricsMenu(
                                    viewModel = viewModel,
                                    onDismiss = { showLyricsMenu = false },
                                    onShowLyricsOffset = {
                                        showLyricsMenu = false
                                        showLyricsOffsetEditor = true
                                    },
                                    onOpenLyricsSettings = onOpenLyricsSettings,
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
private fun FullscreenBackgroundBounds(
    bounds: State<FullscreenTransitionBounds?>,
    content: @Composable (FullscreenTransitionBounds?) -> Unit,
) {
    content(bounds.value)
}

private val MinPortraitPlayerHeight = 420.dp
private val ArtworkBesideTitleMaxHeight = 600.dp
