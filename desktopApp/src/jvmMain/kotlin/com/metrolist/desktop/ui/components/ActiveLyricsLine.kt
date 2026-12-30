/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.metrolist.desktop.state.app.UiState
import com.metrolist.desktop.state.playback.LyricsState
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.shared.api.lyrics.LyricsUtils
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.WavyCircularProgressIndicator
import com.metrolist.shared.ui.components.lyrics.ActiveLyricsLineContent
import com.metrolist.shared.ui.components.lyrics.rememberCaptionLyricsPositionState
import com.metrolist.shared.ui.components.lyrics.rememberLyricsLineSyncState
import com.metrolist.shared.ui.components.lyrics.rememberSmoothLyricsPositionState
import com.metrolist.shared.ui.theme.spatialMotion
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
fun ActiveLyricsLine(
    modifier: Modifier = Modifier,
    inMiniplayer: Boolean = false,
    overArtwork: Boolean = false,
) {
    val showLyricsOnPlayer = Settings.shared.showLyricsOnPlayer || PlayerState.isSubtitleActive
    val lyricsDrawerOpen = !inMiniplayer && UiState.showLyricsDrawer
    val currentTrack = PlayerState.currentTrack
    LaunchedEffect(
        showLyricsOnPlayer,
        PlayerState.isSubtitleActive,
        currentTrack?.id,
        Settings.shared.lyricsFetchProviders,
    ) {
        if (showLyricsOnPlayer && currentTrack != null) {
            LyricsState.fetchLyrics(currentTrack)
        }
    }

    val lyrics = LyricsState.currentLyricsEntries
    if (!showLyricsOnPlayer || !LyricsUtils.hasPlaybackTiming(lyrics)) return

    val castFlags =
        remember {
            PlayerState.castManager.state
                .map { it.isConnected to it.isBuffering }
                .distinctUntilChanged()
        }
    val castState = PlayerState.castManager.state.value
    val castStatus by castFlags.collectAsState(castState.isConnected to castState.isBuffering)
    val isPlaying = PlayerState.isPlaying
    val timingOffsetMs = LyricsState.currentLyricsOffsetMs
    val playbackSpeed =
        PlayerState.player.playbackSpeed
            .collectAsState()
            .value

    val lineSync =
        if (inMiniplayer) {
            rememberLyricsLineSyncState(
                lyrics = lyrics,
                currentPositionFlow = PlayerState.playbackPosition,
                positionReader = PlayerState::currentMediaPositionMs,
                playbackSpeed = playbackSpeed,
                isPlaying = isPlaying,
                songId = PlayerState.currentTrack?.id,
                timingOffsetMs = timingOffsetMs,
                isCasting = castStatus.first,
                isBuffering = castStatus.second,
            )
        } else {
            null
        }
    val lyricsPositionState =
        if (lineSync != null) {
            lineSync.position
        } else {
            rememberCaptionLyricsPositionState(
                lyrics = lyrics,
                currentPositionFlow = PlayerState.playbackPosition,
                positionReader = PlayerState::currentMediaPositionMs,
                playbackSpeed = playbackSpeed,
                isPlaying = isPlaying,
                songId = PlayerState.currentTrack?.id,
                timingOffsetMs = timingOffsetMs,
                isCasting = castStatus.first,
                isBuffering = castStatus.second,
                enabled = !UiState.videoFullscreenObscuresPlayer && !lyricsDrawerOpen,
            )
        }
    val lines = lineSync?.lines ?: lyrics
    val currentLineIndex by remember(lines, lyricsPositionState, lineSync) {
        derivedStateOf(structuralEqualityPolicy()) {
            lineSync?.displayedLineIndex ?: LyricsUtils.findCurrentLineIndex(lines, lyricsPositionState.value)
        }
    }

    val currentLine = lines.getOrNull(currentLineIndex)
    val nextLine = lines.getOrNull(currentLineIndex + 1)

    val lineEndTime =
        currentLine?.let {
            LyricsUtils.getLineEndTime(it, nextLine)
        } ?: 0L

    val gapRange by remember(lines, currentLineIndex, currentLine, nextLine, lineEndTime, lyricsPositionState, lineSync) {
        derivedStateOf(structuralEqualityPolicy()) {
            if (lineSync != null) return@derivedStateOf lineSync.gapRange?.let { it.first to it.last }
            val lyricsPosition = lyricsPositionState.value
            val firstLineTime = lines.firstOrNull()?.time ?: 0L
            when {
                currentLine != null && nextLine != null &&
                    lyricsPosition > lineEndTime && (nextLine.time - lineEndTime) > 5000L -> lineEndTime to nextLine.time

                currentLineIndex == -1 && firstLineTime > 5000L && lyricsPosition < firstLineTime -> 0L to firstLineTime

                else -> null
            }
        }
    }

    val isLineVisible by remember(currentLine, nextLine, lineEndTime, lyricsPositionState, lyricsDrawerOpen, lineSync) {
        derivedStateOf(structuralEqualityPolicy()) {
            val afterLastLine =
                lineSync == null && currentLine != null && nextLine == null &&
                    lyricsPositionState.value > lineEndTime + 2000L

            !lyricsDrawerOpen && currentLine != null && gapRange == null && !afterLastLine
        }
    }
    val shownGapRange = gapRange.takeIf { inMiniplayer }
    val textColor = if (inMiniplayer) MaterialTheme.colorScheme.onSurface else Color.White

    AnimatedVisibility(
        visible = isLineVisible || shownGapRange != null,
        enter =
            expandVertically(
                animationSpec =
                    spatialMotion(
                        tween(
                            durationMillis = 400,
                            easing = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f),
                        ),
                    ),
            ) +
                fadeIn(
                    animationSpec =
                        tween(
                            durationMillis = 350,
                            easing = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f),
                        ),
                ),
        exit =
            shrinkVertically(
                animationSpec =
                    spatialMotion(
                        tween(
                            durationMillis = 300,
                            easing = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f),
                        ),
                    ),
            ) +
                fadeOut(
                    animationSpec =
                        tween(
                            durationMillis = 200,
                            easing = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f),
                        ),
                ),
        modifier = modifier,
    ) {
        Box(
            modifier =
                if (overArtwork) {
                    Modifier
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f))))
                        .padding(top = 48.dp, bottom = 16.dp)
                } else {
                    Modifier.fillMaxWidth()
                },
            contentAlignment = Alignment.Center,
        ) {
            val style =
                when {
                    inMiniplayer -> MaterialTheme.typography.titleLarge
                    overArtwork -> MaterialTheme.typography.headlineSmall
                    else -> MaterialTheme.typography.titleMedium
                }.copy(
                    fontWeight = FontWeight.Bold,
                    textAlign = LyricsUtils.textAlignment(Settings.shared.activeLyricsTextPosition),
                )
            val reservedLineHeight = with(LocalDensity.current) { style.lineHeight.toDp() * 2 }
            Surface(
                color = if (inMiniplayer || overArtwork) Color.Transparent else Color.Black.copy(alpha = 0.3f),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.padding(horizontal = 24.dp),
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val textMeasurer = rememberTextMeasurer()
                    AnimatedContent(
                        targetState = Triple(currentLine, lineEndTime, shownGapRange),
                        transitionSpec = {
                            (fadeIn(animationSpec = tween(400)) togetherWith fadeOut(animationSpec = tween(400)))
                                .using(null)
                        },
                        contentAlignment = Alignment.Center,
                        label = "activeLyricLineSwitch",
                        modifier = Modifier.sizeIn(minHeight = reservedLineHeight).wrapContentHeight(Alignment.CenterVertically),
                    ) { (line, displayedLineEndTime, gap) ->
                        if (gap != null) {
                            val (gapStart, gapEnd) = gap
                            val smoothPosition =
                                rememberSmoothLyricsPositionState(
                                    positionFlow = PlayerState.playbackPosition,
                                    positionReader = PlayerState::currentMediaPositionMs,
                                    playbackSpeed = playbackSpeed,
                                    isPlaying = isPlaying,
                                    songId = PlayerState.currentTrack?.id,
                                    isCasting = castStatus.first,
                                    isBuffering = castStatus.second,
                                )
                            val effectiveOffsetMs =
                                LyricsUtils.combinedLyricsOffsetMs(timingOffsetMs, Settings.shared.globalLyricsOffsetMs)
                            WavyCircularProgressIndicator(
                                progress = {
                                    val position = LyricsUtils.lyricsPositionForOffset(smoothPosition.longValue, effectiveOffsetMs)
                                    ((position - gapStart).toFloat() / (gapEnd - gapStart)).coerceIn(0f, 1f)
                                },
                                animate = isPlaying,
                                color = textColor,
                                trackColor = textColor.copy(alpha = 0.4f),
                                modifier = Modifier.size(32.dp),
                            )
                        } else if (line != null) {
                            val isActive by remember(line, displayedLineEndTime, lyricsPositionState, lineSync, lines) {
                                derivedStateOf(structuralEqualityPolicy()) {
                                    if (lineSync != null) {
                                        lineSync.activeLineIndices.any { lines.getOrNull(it) == line }
                                    } else {
                                        lyricsPositionState.value in line.time..displayedLineEndTime
                                    }
                                }
                            }
                            ActiveLyricsLineContent(
                                entry = line,
                                isActive = isActive,
                                positionProvider = { lyricsPositionState.value },
                                lineEndTimeMs = displayedLineEndTime,
                                isPlaying = isPlaying,
                                textColor = textColor,
                                lyricStyle = style,
                                textMeasurer = textMeasurer,
                                maxLines = 2,
                                alignment = LyricsUtils.textAlignment(Settings.shared.activeLyricsTextPosition),
                                fillWidth = false,
                                mainLineOnly = inMiniplayer,
                                animateWords = true,
                                mainLineMinFontSize =
                                    MaterialTheme.typography.titleSmall.fontSize
                                        .takeIf { inMiniplayer },
                            )
                        }
                    }
                }
            }
        }
    }
}
