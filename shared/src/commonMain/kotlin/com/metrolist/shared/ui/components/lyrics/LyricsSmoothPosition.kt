/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.components.lyrics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.LocalVisualWorkActive
import com.metrolist.shared.ui.components.playbackAnimationDelayMillis
import com.metrolist.shared.ui.components.playbackAnimationOrigin
import com.metrolist.shared.utils.pacesLyricsFrames
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private val DEFAULT_LYRICS_FRAME_INTERVAL = 16.milliseconds
private const val BACKWARD_SEEK_TOLERANCE_MS = 80L

@Composable
fun rememberSmoothLyricsPositionState(
    positionFlow: StateFlow<Long>,
    isPlaying: Boolean,
    songId: String? = null,
    frameInterval: Duration = DEFAULT_LYRICS_FRAME_INTERVAL,
    playbackSpeed: Float = Settings.shared.playbackSpeed,
    maxPosition: Long = Long.MAX_VALUE,
    isCasting: Boolean = false,
    isBuffering: Boolean = false,
    enabled: Boolean = true,
    positionReader: (() -> Long)? = null,
    compensateDisplayLatency: Boolean = true,
    logsClock: Boolean = true,
): LongState {
    val boundedMaxPosition = maxPosition.coerceAtLeast(0L)
    val visibility = LocalVisualWorkActive.current
    val useFrameClock = !pacesLyricsFrames && frameInterval <= DEFAULT_LYRICS_FRAME_INTERVAL
    val presentationLead =
        rememberLyricsPresentationLeadProvider(
            active = compensateDisplayLatency && enabled && isPlaying && !isBuffering && !isCasting,
            continuous = useFrameClock,
        )
    val effectiveSpeed = if (isCasting) 1f else playbackSpeed
    val smoothPosition =
        remember(songId, positionFlow, enabled) {
            val initialRaw =
                if (enabled && visibility.value && !isCasting) {
                    positionReader?.invoke() ?: positionFlow.value
                } else {
                    positionFlow.value
                }
            val initialLead =
                if (compensateDisplayLatency && enabled && visibility.value && isPlaying && !isBuffering && !isCasting) {
                    scaledDisplayLeadMs(presentationLead.leadMs(), effectiveSpeed)
                } else {
                    0L
                }
            mutableLongStateOf((initialRaw + initialLead).coerceIn(0L, boundedMaxPosition))
        }
    val readPosition by rememberUpdatedState(positionReader)
    val hasLiveReader = positionReader != null
    LaunchedEffect(
        positionFlow,
        enabled,
        isPlaying,
        isCasting,
        isBuffering,
        songId,
        frameInterval,
        boundedMaxPosition,
        playbackSpeed,
        visibility,
        hasLiveReader,
        useFrameClock,
        compensateDisplayLatency,
        presentationLead,
    ) {
        val effectiveReader = if (hasLiveReader && !isCasting) ({ readPosition?.invoke() ?: positionFlow.value }) else null
        if (!useFrameClock) {
            smoothLyricsPositions(
                positionFlow = positionFlow,
                isPlaying = isPlaying,
                playbackSpeed = playbackSpeed,
                maxPosition = boundedMaxPosition,
                isCasting = isCasting,
                isBuffering = isBuffering,
                enabled = enabled,
                visibility = visibility,
                frameInterval = frameInterval,
                positionReader = effectiveReader,
                songId = songId,
                logsClock = logsClock,
            ).collect { smoothPosition.longValue = it }
            return@LaunchedEffect
        }

        val discontinuityToleranceMs =
            if (isCasting) CAST_PLAYBACK_DISCONTINUITY_TOLERANCE_MS else DEFAULT_PLAYBACK_DISCONTINUITY_TOLERANCE_MS
        val shouldInterpolate = isPlaying && !isBuffering
        val timeSource = TimeSource.Monotonic
        visibility.collectLatest { shown ->
            if (!shown) return@collectLatest
            if (!enabled || !shouldInterpolate) {
                positionFlow.collect { sample ->
                    val position = if (enabled) effectiveReader?.invoke() ?: sample else sample
                    smoothPosition.longValue = position.coerceIn(0L, boundedMaxPosition)
                }
                return@collectLatest
            }
            val clock = LyricsPositionClock(effectiveSpeed, boundedMaxPosition, timeSource, discontinuityToleranceMs)
            val initialLeadMs =
                if (compensateDisplayLatency && !isCasting) {
                    scaledDisplayLeadMs(presentationLead.leadMs(), effectiveSpeed)
                } else {
                    0L
                }
            clock.sample(positionFlow.value, effectiveReader, initialLeadMs)
            smoothPosition.longValue = clock.positionMs(effectiveReader, initialLeadMs)
            var logMark: TimeMark? = null
            coroutineScope {
                if (effectiveReader == null) {
                    launch {
                        positionFlow.collect { sample ->
                            val leadMs =
                                if (compensateDisplayLatency && !isCasting) {
                                    scaledDisplayLeadMs(presentationLead.leadMs(), effectiveSpeed)
                                } else {
                                    0L
                                }
                            if (clock.sample(sample, displayLeadMs = leadMs)) {
                                smoothPosition.longValue = clock.positionMs(displayLeadMs = leadMs)
                            }
                        }
                    }
                }
                while (true) {
                    withFrameNanos { frameTimeNanos ->
                        val leadMs =
                            if (compensateDisplayLatency && !isCasting) {
                                scaledDisplayLeadMs(presentationLead.leadMs(frameTimeNanos), effectiveSpeed)
                            } else {
                                0L
                            }
                        val position = clock.positionMs(effectiveReader, leadMs)
                        smoothPosition.longValue = position
                        if (logsClock && effectiveReader != null &&
                            (logMark == null || logMark!!.elapsedNow().inWholeMilliseconds >= 5_000L)
                        ) {
                            logMark = timeSource.markNow()
                            PlaybackEventLog.debug(
                                PlaybackEventKind.PLAYER,
                                "Lyrics playback clock.",
                                videoId = songId,
                                details =
                                    mapOf(
                                        "flowPositionMs" to positionFlow.value.toString(),
                                        "anchorPositionMs" to clock.anchorPositionMs.toString(),
                                        "anchorAgeMs" to clock.anchorAgeMs.toString(),
                                        "renderPositionMs" to position.toString(),
                                        "displayLeadMs" to leadMs.toString(),
                                        "playbackSpeed" to effectiveSpeed.toString(),
                                        "livePositionReader" to "true",
                                    ),
                            )
                        }
                    }
                }
            }
        }
    }
    return smoothPosition
}

internal fun smoothLyricsPositions(
    positionFlow: StateFlow<Long>,
    isPlaying: Boolean,
    playbackSpeed: Float,
    visibility: StateFlow<Boolean>,
    maxPosition: Long = Long.MAX_VALUE,
    isCasting: Boolean = false,
    isBuffering: Boolean = false,
    enabled: Boolean = true,
    frameInterval: Duration = DEFAULT_LYRICS_FRAME_INTERVAL,
    positionReader: (() -> Long)? = null,
    songId: String? = null,
    logsClock: Boolean = true,
    timeSource: TimeSource = TimeSource.Monotonic,
    tickOrigin: TimeMark = playbackAnimationOrigin,
): Flow<Long> =
    channelFlow {
        val effectiveReader = if (isCasting) null else positionReader
        val effectiveSpeed = if (isCasting) 1f else playbackSpeed
        val discontinuityToleranceMs =
            if (isCasting) CAST_PLAYBACK_DISCONTINUITY_TOLERANCE_MS else DEFAULT_PLAYBACK_DISCONTINUITY_TOLERANCE_MS
        val shouldInterpolate = isPlaying && !isBuffering
        visibility.collectLatest { shown ->
            if (!shown) return@collectLatest
            if (!enabled || !shouldInterpolate) {
                positionFlow.collect { sample ->
                    val position = if (enabled && shown) effectiveReader?.invoke() ?: sample else sample
                    send(position.coerceIn(0L, maxPosition))
                }
                return@collectLatest
            }
            val clock = LyricsPositionClock(effectiveSpeed, maxPosition, timeSource, discontinuityToleranceMs)
            clock.sample(positionFlow.value, effectiveReader)
            send(clock.positionMs(effectiveReader))
            var logMark: TimeMark? = null
            coroutineScope {
                launch {
                    positionFlow.collect { sample ->
                        if (clock.sample(sample, effectiveReader)) {
                            send(clock.positionMs(effectiveReader))
                        }
                    }
                }
                launch {
                    lyricsPositionTicks(frameInterval, tickOrigin).collect {
                        val position = clock.positionMs(effectiveReader)
                        send(position)
                        if (logsClock &&
                            effectiveReader != null &&
                            (logMark == null || logMark!!.elapsedNow().inWholeMilliseconds >= 5_000L)
                        ) {
                            logMark = timeSource.markNow()
                            PlaybackEventLog.debug(
                                PlaybackEventKind.PLAYER,
                                "Lyrics playback clock.",
                                videoId = songId,
                                details =
                                    mapOf(
                                        "flowPositionMs" to positionFlow.value.toString(),
                                        "anchorPositionMs" to clock.anchorPositionMs.toString(),
                                        "anchorAgeMs" to clock.anchorAgeMs.toString(),
                                        "renderPositionMs" to position.toString(),
                                        "playbackSpeed" to effectiveSpeed.toString(),
                                        "livePositionReader" to "true",
                                    ),
                            )
                        }
                    }
                }
            }
        }
    }

internal class LyricsPositionClock(
    private val playbackSpeed: Float,
    private val maxPosition: Long = Long.MAX_VALUE,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val discontinuityToleranceMs: Long = DEFAULT_PLAYBACK_DISCONTINUITY_TOLERANCE_MS,
) {
    var anchorPositionMs = 0L
        private set
    private var anchorMark = timeSource.markNow()
    private var lastRawPositionMs = 0L
    private var lastPresentedPositionMs = 0L
    private var initialized = false
    val anchorAgeMs: Long get() = anchorMark.elapsedNow().inWholeMilliseconds

    fun sample(
        positionMs: Long,
        positionReader: (() -> Long)? = null,
        displayLeadMs: Long = 0L,
    ): Boolean {
        val bounded = (positionReader?.invoke() ?: positionMs).coerceIn(0L, maxPosition)
        val discontinuity =
            !initialized ||
                isPlaybackPositionDiscontinuity(
                    anchorPositionMs,
                    bounded,
                    anchorAgeMs,
                    playbackSpeed,
                    discontinuityToleranceMs,
                )
        if (discontinuity) {
            lastRawPositionMs = bounded
            lastPresentedPositionMs = (bounded + displayLeadMs).coerceIn(0L, maxPosition)
        }
        anchorPositionMs = bounded
        anchorMark = timeSource.markNow()
        initialized = true
        return discontinuity
    }

    fun positionMs(
        positionReader: (() -> Long)? = null,
        displayLeadMs: Long = 0L,
    ): Long {
        val raw =
            positionReader?.invoke()?.coerceIn(0L, maxPosition)
                ?: advanceSmoothPlaybackPosition(anchorPositionMs.toDouble(), anchorAgeMs, playbackSpeed, maxPosition).toLong()
        val projected = (raw + displayLeadMs).coerceIn(0L, maxPosition)
        if (positionReader != null) {
            val expectedDeltaMs = anchorAgeMs.coerceAtLeast(0L).toDouble() * playbackSpeed.coerceAtLeast(0.1f)
            val observedDeltaMs = (raw - anchorPositionMs).toDouble()
            val isDiscontinuity =
                !initialized ||
                    raw < lastRawPositionMs - BACKWARD_SEEK_TOLERANCE_MS ||
                    abs(observedDeltaMs - expectedDeltaMs) > discontinuityToleranceMs.toDouble()
            lastPresentedPositionMs =
                if (isDiscontinuity) {
                    projected
                } else {
                    maxOf(lastPresentedPositionMs, projected)
                }
            lastRawPositionMs = raw
            anchorPositionMs = raw
            anchorMark = timeSource.markNow()
            initialized = true
            return lastPresentedPositionMs
        }
        lastRawPositionMs = raw
        lastPresentedPositionMs = maxOf(lastPresentedPositionMs, projected)
        return lastPresentedPositionMs
    }
}

@Composable
fun rememberSmoothLyricsPositionState(
    currentPosition: Long,
    isPlaying: Boolean,
    songId: String? = null,
    frameInterval: Duration = DEFAULT_LYRICS_FRAME_INTERVAL,
    playbackSpeed: Float = Settings.shared.playbackSpeed,
    maxPosition: Long = Long.MAX_VALUE,
    isCasting: Boolean = false,
    isBuffering: Boolean = false,
    enabled: Boolean = true,
    compensateDisplayLatency: Boolean = true,
): LongState {
    val positionFlow = remember(songId) { MutableStateFlow(currentPosition) }
    positionFlow.value = currentPosition
    LaunchedEffect(currentPosition) {
        positionFlow.value = currentPosition
    }
    return rememberSmoothLyricsPositionState(
        positionFlow = positionFlow,
        isPlaying = isPlaying,
        songId = songId,
        frameInterval = frameInterval,
        playbackSpeed = playbackSpeed,
        maxPosition = maxPosition,
        isCasting = isCasting,
        isBuffering = isBuffering,
        enabled = enabled,
        compensateDisplayLatency = compensateDisplayLatency,
    )
}

internal fun lyricsPositionTicks(
    interval: Duration,
    origin: TimeMark = playbackAnimationOrigin,
): Flow<Long> =
    flow {
        val intervalMillis = interval.inWholeMilliseconds.coerceAtLeast(1L)
        while (true) {
            delay(playbackAnimationDelayMillis(origin.elapsedNow().inWholeMilliseconds, intervalMillis))
            emit(origin.elapsedNow().inWholeMilliseconds)
        }
    }

internal fun advanceSmoothPlaybackPosition(
    position: Double,
    elapsedMillis: Long,
    playbackSpeed: Float,
    maxPosition: Long,
): Double =
    (position + elapsedMillis.coerceAtLeast(0L) * playbackSpeed.coerceAtLeast(0.02f))
        .coerceIn(0.0, maxPosition.coerceAtLeast(0L).toDouble())

internal const val DEFAULT_PLAYBACK_DISCONTINUITY_TOLERANCE_MS = 300L
internal const val CAST_PLAYBACK_DISCONTINUITY_TOLERANCE_MS = 1_500L

internal fun isPlaybackPositionDiscontinuity(
    previousPositionMs: Long,
    samplePositionMs: Long,
    elapsedSincePreviousSampleMs: Long,
    playbackSpeed: Float,
    toleranceMs: Long = DEFAULT_PLAYBACK_DISCONTINUITY_TOLERANCE_MS,
): Boolean {
    val expectedDeltaMs = elapsedSincePreviousSampleMs.coerceAtLeast(0L).toDouble() * playbackSpeed.coerceAtLeast(0.1f)
    val observedDeltaMs = (samplePositionMs - previousPositionMs).toDouble()
    return samplePositionMs < previousPositionMs || abs(observedDeltaMs - expectedDeltaMs) > toleranceMs.toDouble()
}
