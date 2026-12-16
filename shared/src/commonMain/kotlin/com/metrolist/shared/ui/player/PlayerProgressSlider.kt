/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.player

import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cd_playback_position
import com.metrolist.shared.generated.resources.live
import com.metrolist.shared.generated.resources.playback_position_time
import com.metrolist.shared.playback.PendingSeekPosition
import com.metrolist.shared.playback.interpolatePlaybackPosition
import com.metrolist.shared.ui.components.LiveBadge
import com.metrolist.shared.ui.components.sliders.MetroProgressTransitionState
import com.metrolist.shared.ui.components.sliders.PlaybackProgressSlider
import com.metrolist.shared.ui.components.sliders.collectPlaybackDisplayState
import com.metrolist.shared.ui.components.sliders.progressAtPixel
import com.metrolist.shared.ui.components.sliders.progressStepDelayMs
import com.metrolist.shared.ui.components.sliders.rememberPendingSeekPosition
import com.metrolist.shared.ui.haptics.HapticEvent
import com.metrolist.shared.ui.haptics.rememberMetrolistHaptics
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.utils.formatDuration
import com.metrolist.shared.viewmodels.PlayerViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.time.TimeSource

@Composable
internal fun PlayerProgressSlider(
    viewModel: PlayerViewModel,
    duration: Long,
    isPlaying: Boolean,
    textBackgroundColor: Color,
    canSeek: Boolean,
    isCasting: Boolean,
    songId: String? = null,
    showTimers: Boolean = true,
    progressColor: Color? = null,
    timerTextStyle: TextStyle = MaterialTheme.typography.labelMedium,
    isLive: Boolean = false,
) {
    val active = LocalPlayerContentActive.current
    val positionActive = LocalPlayerPositionActive.current
    var trackWidthPx by remember { mutableIntStateOf(0) }
    val progressWidthPx = trackWidthPx
    val sampledPositionState = key(songId) { viewModel.currentPosition.collectWhilePlayerActive(positionActive) }
    val playbackSpeed by viewModel.playbackSpeed.collectWhilePlayerActive(positionActive)
    val interpolationSpeed = if (isCasting) 1f else playbackSpeed
    val isPlaybackLoading by viewModel.isPlaybackLoading.collectWhilePlayerActive(positionActive)
    val isProgressAnimating = active && isPlaying && !isPlaybackLoading && !isLive
    val latestSpeed by rememberUpdatedState(interpolationSpeed)
    val latestDuration by rememberUpdatedState(duration)
    val stepDelayMs = progressStepDelayMs(duration, progressWidthPx, interpolationSpeed)
    val displayedPositionState =
        produceState(
            viewModel.currentPosition.value,
            songId,
            positionActive,
            duration,
            interpolationSpeed,
            isProgressAnimating,
            stepDelayMs,
        ) {
            value = viewModel.currentPosition.value
            if (!positionActive) return@produceState
            if (isProgressAnimating) {
                var sampledPosition = viewModel.currentPosition.value
                var sampleMark = TimeSource.Monotonic.markNow()
                while (true) {
                    val newSample = viewModel.currentPosition.value
                    if (newSample != sampledPosition) {
                        sampledPosition = newSample
                        sampleMark = TimeSource.Monotonic.markNow()
                    }
                    value =
                        interpolatePlaybackPosition(
                            sampledPositionMs = sampledPosition,
                            elapsedRealtimeMs = sampleMark.elapsedNow().inWholeMilliseconds,
                            playbackSpeed = latestSpeed,
                            durationMs = latestDuration,
                        )
                    if (stepDelayMs <= 50L) {
                        delay(stepDelayMs)
                    } else {
                        withTimeoutOrNull(stepDelayMs) {
                            viewModel.currentPosition.first { it != sampledPosition && abs(it - value) >= 1_000L }
                        }
                    }
                }
            } else {
                viewModel.currentPosition.collect { value = it }
            }
        }
    // Read the rendered clock when the slider requests it, including the frame that acknowledges a seek.
    val progress = {
        if (isLive) {
            1f
        } else if (duration > 0L) {
            progressAtPixel(displayedPositionState.value.toFloat() / duration, progressWidthPx)
        } else {
            0f
        }
    }
    val currentSecond by key(songId) {
        viewModel.currentPosition.collectPlaybackDisplayState(positionActive) { it.coerceAtLeast(0L) / 1_000L }
    }
    val bufferedProgress by viewModel.bufferedProgress.collectPlaybackDisplayState(positionActive) {
        progressAtPixel(it, progressWidthPx)
    }
    var sliderValue by remember(songId, duration, isLive) { mutableFloatStateOf(0f) }
    var isDraggingSlider by remember(songId, duration, isLive) { mutableStateOf(false) }
    var pendingSeek by rememberPendingSeekPosition(
        songId = songId,
        durationMs = duration,
        enabled = canSeek && !isLive && duration > 0L,
        position = { sampledPositionState.value },
        renderedPosition = { displayedPositionState.value },
    )
    val hapticManager = rememberMetrolistHaptics()
    val displayedSecond =
        when {
            isDraggingSlider -> (sliderValue.toDouble() * duration).toLong() / 1_000L
            pendingSeek != null -> pendingSeek!!.targetMs / 1_000L
            else -> currentSecond
        }
    val elapsedText = remember(displayedSecond) { formatDuration(displayedSecond * 1_000L) }
    val durationText = remember(duration) { formatDuration(duration) }
    val positionLabel = stringResource(Res.string.cd_playback_position)
    val liveLabel = stringResource(Res.string.live)
    val timeDescription =
        if (isLive) {
            stringResource(Res.string.playback_position_time, elapsedText, liveLabel)
        } else {
            stringResource(Res.string.playback_position_time, elapsedText, durationText)
        }

    val metroTransitionState = remember { MetroProgressTransitionState() }
    val occurrenceId by viewModel.currentTrackOccurrenceId.collectWhilePlayerActive(positionActive)
    key(songId, isLive) {
        if (com.metrolist.shared.settings.Settings.shared.cleanPlayer && !isLive) {
            ThinSeekBar(
                value = if (isDraggingSlider) sliderValue else pendingSeek?.let { it.targetMs.toFloat() / duration } ?: progress(),
                color = progressColor ?: textBackgroundColor,
                enabled = canSeek && duration > 0L,
                modifier = Modifier.onSizeChanged { trackWidthPx = it.width }.semantics {
                    contentDescription = positionLabel
                    stateDescription = timeDescription
                },
                onValueChange = {
                    pendingSeek = null
                    isDraggingSlider = true
                    sliderValue = it
                },
                onValueChangeFinished = {
                    if (isDraggingSlider) {
                        hapticManager.perform(HapticEvent.CONFIRM)
                        val seek =
                            PendingSeekPosition(
                                targetMs = (sliderValue.coerceIn(0f, 1f).toDouble() * duration).toLong(),
                                previousPositionMs = viewModel.currentPosition.value,
                            )
                        if (viewModel.seekTo(sliderValue, duration, songId)) pendingSeek = seek
                    }
                    isDraggingSlider = false
                },
            )
        } else PlaybackProgressSlider(
            songId = occurrenceId,
            metroTransitionState = metroTransitionState,
            modifier =
                Modifier
                    .onSizeChanged { trackWidthPx = it.width }
                    .semantics {
                        contentDescription = positionLabel
                        stateDescription = timeDescription
                    },
            // Only seed in composition; subsequent samples update SliderState through the provider.
            value = if (isLive) 1f else remember { progress() },
            valueProvider = {
                if (isLive) {
                    1f
                } else if (isDraggingSlider) {
                    sliderValue
                } else {
                    pendingSeek?.let { it.targetMs.toFloat() / duration } ?: progress()
                }
            },
            onValueChange = { newValue ->
                if (canSeek && !isLive && duration > 0L) {
                    pendingSeek = null
                    isDraggingSlider = true
                    sliderValue = newValue
                }
            },
            onValueChangeFinished = {
                if (isDraggingSlider && canSeek && !isLive && duration > 0L) {
                    Logger.d("Haptics", "Trigger PlayerScreen slider release value=$sliderValue")
                    hapticManager.perform(HapticEvent.CONFIRM)
                    val seek =
                        PendingSeekPosition(
                            targetMs = (sliderValue.coerceIn(0f, 1f).toDouble() * duration).toLong(),
                            previousPositionMs = viewModel.currentPosition.value,
                        )
                    if (viewModel.seekTo(sliderValue, duration, songId)) pendingSeek = seek
                }
                isDraggingSlider = false
            },
            enabled = canSeek && !isLive && duration > 0L,
            showThumb = true,
            isPlaying = isPlaying && !isPlaybackLoading,
            bufferedFraction = if (isLive) 1f else bufferedProgress,
            animate = active,
            colors =
                if (isLive) {
                    val activeColor = progressColor ?: MaterialTheme.colorScheme.primary
                    val inactiveColor = activeColor.copy(alpha = 0.24f)
                    SliderDefaults.colors(
                        thumbColor = activeColor,
                        activeTrackColor = activeColor,
                        inactiveTrackColor = inactiveColor,
                        disabledThumbColor = activeColor,
                        disabledActiveTrackColor = activeColor,
                        disabledInactiveTrackColor = inactiveColor,
                    )
                } else {
                    val activeColor = progressColor ?: MaterialTheme.colorScheme.primary
                    val inactive = activeColor.copy(alpha = activeColor.alpha * (77f / 255f))
                    SliderDefaults.colors(
                        thumbColor = activeColor,
                        activeTrackColor = activeColor,
                        inactiveTrackColor = inactive,
                        disabledThumbColor = activeColor,
                        disabledActiveTrackColor = activeColor,
                        disabledInactiveTrackColor = inactive,
                    )
                },
        )
    }

    if (showTimers) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isLive) {
                LiveBadge()
                Text(
                    text = elapsedText,
                    style = timerTextStyle,
                    color = textBackgroundColor.copy(alpha = 0.75f),
                )
            } else {
                Text(
                    text = elapsedText,
                    style = timerTextStyle,
                    color = textBackgroundColor.copy(alpha = 0.75f),
                )
                Text(
                    text = durationText,
                    style = timerTextStyle,
                    color = textBackgroundColor.copy(alpha = 0.75f),
                )
            }
        }
    }
}

/** A slim, faded seek bar without a thumb; tap or drag to seek. */
@Composable
private fun ThinSeekBar(
    value: Float,
    color: Color,
    enabled: Boolean,
    modifier: Modifier,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    val change by rememberUpdatedState(onValueChange)
    val finish by rememberUpdatedState(onValueChangeFinished)
    val shape = androidx.compose.foundation.shape.CircleShape
    androidx.compose.foundation.layout.Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(28.dp)
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { offset ->
                        change((offset.x / size.width).coerceIn(0f, 1f))
                        finish()
                    }
                }.pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { change((it.x / size.width).coerceIn(0f, 1f)) },
                        onDragEnd = { finish() },
                        onDragCancel = { finish() },
                    ) { input, _ ->
                        input.consume()
                        change((input.position.x / size.width).coerceIn(0f, 1f))
                    }
                },
        contentAlignment = androidx.compose.ui.Alignment.CenterStart,
    ) {
        androidx.compose.foundation.layout.Box(
            Modifier.fillMaxWidth().height(5.dp).clip(shape).background(color.copy(alpha = 0.22f)),
        ) {
            androidx.compose.foundation.layout.Box(
                Modifier.fillMaxWidth(value.coerceIn(0f, 1f)).height(5.dp).background(color.copy(alpha = 0.7f)),
            )
        }
    }
}
