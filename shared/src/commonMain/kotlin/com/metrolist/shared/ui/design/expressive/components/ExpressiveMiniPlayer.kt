/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 *
 * Expressive design: ported from Expressive's MiniPlayerContentInternal.
 */

package com.metrolist.shared.ui.design.expressive.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.shared.deviceconnect.miniPlayerSubtitle
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.loading
import com.metrolist.shared.generated.resources.pause
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.previewThumbnailUrl
import com.metrolist.shared.settings.MiniPlayerLayout
import com.metrolist.shared.settings.MiniPlayerType
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.displayNames
import com.metrolist.shared.settings.miniPlayerButtons
import com.metrolist.shared.ui.components.MiniPlayerBackgroundImage
import com.metrolist.shared.ui.components.MiniPlayerButtons
import com.metrolist.shared.ui.components.MiniPlayerControls
import com.metrolist.shared.ui.components.PlayerSheetSurface
import com.metrolist.shared.ui.components.WavyCircularProgressIndicator
import com.metrolist.shared.ui.components.currentSongArtworkShape
import com.metrolist.shared.ui.components.forArtwork
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.components.isDark
import com.metrolist.shared.ui.components.miniPlayerContainerColor
import com.metrolist.shared.ui.components.rememberArtworkShapeRotation
import com.metrolist.shared.ui.components.rememberTrackMarquee
import com.metrolist.shared.ui.theme.dimmed
import com.metrolist.shared.ui.theme.rememberMotionDurationScale
import com.metrolist.shared.ui.theme.rememberReducedMotion
import com.metrolist.shared.ui.theme.spatialMotion
import com.metrolist.shared.ui.tv.tvFocusHighlight
import com.metrolist.shared.ui.tv.tvRowActions
import com.metrolist.shared.ui.utils.turn
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

val ExpressiveMiniPlayerHeight = 64.dp
private val ExpressiveMiniPlayerRingedArtworkSize = 38.dp
private val ExpressiveMiniPlayerProgressRingSize = 54.dp

/** Height that grows with the expressive mini player title and artist line heights. */
@Composable
fun expressiveMiniPlayerHeight(): Dp =
    with(LocalDensity.current) {
        val titleLineHeight = MaterialTheme.typography.titleSmall.lineHeight
        val subtitleLineHeight = MaterialTheme.typography.bodySmall.lineHeight
        maxOf(
            ExpressiveMiniPlayerHeight,
            titleLineHeight.toDp() + subtitleLineHeight.toDp() + 4.dp + 16.dp,
        )
    }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ExpressiveMiniPlayer(
    song: SongItem,
    controls: MiniPlayerControls,
    active: Boolean,
    onExpand: () -> Unit,
    swipeThresholdPx: Float,
    isVisible: Boolean,
    modifier: Modifier = Modifier,
    swipeEnabled: Boolean = true,
    progress: () -> Float,
    progressAvailable: Boolean,
    onDpadExpand: () -> Unit = onExpand,
) {
    val settings = Settings.shared
    val isPlaying = controls.isPlaying
    val isLoading = controls.isLoading
    val canSkipNext = controls.canSkipNext
    val canSkipPrevious = controls.canSkipPrevious
    val scheme = MaterialTheme.colorScheme
    val background = settings.displayedMiniPlayerBackground(MiniPlayerType.EXPRESSIVE).forArtwork(song.previewThumbnailUrl)
    val containerColor = miniPlayerContainerColor(background, scheme.primaryContainer)
    val onContainer = if (background.isDark) Color.White else scheme.onPrimaryContainer
    val artworkShape = if (settings.expressiveMiniPlayerCookieArtwork) currentSongArtworkShape() else CircleShape
    val marquee = rememberTrackMarquee(song.id, active, 3_000L)
    val layoutDirection = LocalLayoutDirection.current
    val scope = rememberCoroutineScope()
    val artworkMotionScale = rememberMotionDurationScale()
    val artworkMotionEnabled =
        settings.expressiveMiniPlayerCookieArtwork && settings.expressiveMiniPlayerShapeMotion &&
            artworkMotionScale > 0f && !rememberReducedMotion()
    val artworkShapeRotation =
        rememberArtworkShapeRotation(
            spinning = active && isPlaying,
            motionEnabled = artworkMotionEnabled,
        )
    var dragOffsetX by remember { mutableFloatStateOf(0f) }
    val playLabel = controls.playbackActionLabel ?: stringResource(if (isPlaying) Res.string.pause else Res.string.play)
    var isFocused by remember { mutableStateOf(false) }
    val playerHeight = expressiveMiniPlayerHeight()

    PlayerSheetSurface(
        modifier =
            modifier
                .fillMaxWidth()
                .onFocusChanged { isFocused = it.isFocused }
                .tvRowActions()
                .onPreviewKeyEvent { event ->
                    if (isFocused && event.type == KeyEventType.KeyUp && (event.key == Key.Enter || event.key == Key.DirectionCenter)) {
                        onDpadExpand()
                        true
                    } else {
                        false
                    }
                }.height(playerHeight)
                .graphicsLayer {
                    translationX = dragOffsetX
                    alpha = if (isVisible) 1f else 0f
                }.then(
                    if (swipeEnabled) {
                        Modifier.pointerInput(canSkipNext, canSkipPrevious, layoutDirection, swipeThresholdPx) {
                            detectHorizontalDragGestures(
                                onDragStart = { dragOffsetX = 0f },
                                onDragEnd = {
                                    val logical = if (layoutDirection == LayoutDirection.Rtl) -dragOffsetX else dragOffsetX
                                    if (logical < -swipeThresholdPx && canSkipNext) {
                                        controls.onSkipNext()
                                    } else if (logical > swipeThresholdPx && canSkipPrevious) {
                                        controls.onSkipPrevious()
                                    }
                                    val from = dragOffsetX
                                    scope.launch {
                                        Animatable(from).animateTo(
                                            targetValue = 0f,
                                            animationSpec =
                                                spatialMotion(
                                                    spring(
                                                        dampingRatio = Spring.DampingRatioMediumBouncy,
                                                        stiffness = Spring.StiffnessLow,
                                                    ),
                                                ),
                                        ) { dragOffsetX = value }
                                    }
                                },
                                onDragCancel = { dragOffsetX = 0f },
                                onHorizontalDrag = { change, amount ->
                                    dragOffsetX += amount
                                    change.consume()
                                },
                            )
                        }
                    } else {
                        Modifier
                    },
                ),
        onClick = onExpand,
        cornerRadius = playerHeight / 2,
        expressive = true,
        color = containerColor,
        elevation = 3.dp,
    ) {
        Box(Modifier.fillMaxWidth().height(playerHeight)) {
            MiniPlayerBackgroundImage(
                background = background,
                artworkUrl = song.previewThumbnailUrl,
                active = active,
                containerColor = containerColor,
                modifier = Modifier.fillMaxSize(),
            )
            Row(
                modifier = Modifier.fillMaxSize().padding(start = 10.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val showProgress = settings.showExpressiveMiniPlayerProgress && progressAvailable
                val artworkSize = if (showProgress) ExpressiveMiniPlayerRingedArtworkSize else 44.dp
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(44.dp),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier =
                            Modifier
                                .size(artworkSize)
                                .turn { artworkShapeRotation.value }
                                .clip(artworkShape)
                                .then(
                                    if (settings.expressiveMiniPlayerArtworkPlayback) {
                                        Modifier
                                            .tvFocusHighlight(artworkShape, scale = 1f, outlined = true)
                                            .clickable(
                                                enabled = controls.playbackEnabled,
                                                role = Role.Button,
                                                onClickLabel = playLabel,
                                                onClick = controls.onTogglePlay,
                                            ).semantics { contentDescription = playLabel }
                                    } else {
                                        Modifier
                                    },
                                ),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .graphicsLayer { rotationZ = -artworkShapeRotation.value },
                        ) {
                            AsyncImage(
                                url = song.previewThumbnailUrl,
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                            // Darkens the artwork only behind the white loading indicator.
                            if (showProgress && isLoading && active) {
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        .background(Color.Black.copy(alpha = 0.45f)),
                                )
                            }
                            if (isLoading && active) {
                                val loadingText = stringResource(Res.string.loading)
                                LoadingIndicator(
                                    modifier = Modifier.size(24.dp).semantics { contentDescription = loadingText },
                                    color = if (showProgress) Color.White else onContainer,
                                )
                            }
                        }
                    }
                    if (showProgress) {
                        WavyCircularProgressIndicator(
                            progress = progress,
                            modifier = Modifier.requiredSize(ExpressiveMiniPlayerProgressRingSize),
                            color = onContainer,
                            trackColor = onContainer.copy(alpha = 0.25f),
                            animate = active && isPlaying && !isLoading,
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                    Text(
                        text = song.title,
                        style =
                            MaterialTheme.typography.titleSmall.copy(
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = (-0.2).sp,
                            ),
                        color = onContainer,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = marquee,
                    )
                    Text(
                        text = miniPlayerSubtitle(song.artists.displayNames()),
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, letterSpacing = 0.sp),
                        color = onContainer.dimmed(0.7f),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = marquee,
                    )
                }
                Spacer(Modifier.width(8.dp))
                MiniPlayerButtons(
                    layout = MiniPlayerLayout.EXPRESSIVE,
                    buttons = settings.miniPlayerButtons(MiniPlayerLayout.EXPRESSIVE),
                    controls = controls,
                    contentColor = onContainer,
                )
            }
        }
    }
}
