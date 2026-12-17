/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.components.lyrics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import com.metrolist.shared.api.lyrics.LyricsUtils
import com.metrolist.shared.model.LyricsEntry
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.LocalVisualWorkActive
import com.metrolist.shared.ui.components.lyrics.words.LyricsAnimationStyle
import com.metrolist.shared.utils.pacesLyricsFrames
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.ceil
import kotlin.time.TimeSource

private const val DEADLINE_FRAME_SYNC_WINDOW_MS = 48L
private const val DEADLINE_IDLE_POLL_MS = 100L

internal data class LyricsDeadlinePosition(
    val positionMs: Long,
    val seekGeneration: Int = 0,
)

internal class LyricsPlaybackAnchor(
    var positionMs: Long,
    var isPlaying: Boolean,
    var playbackSpeed: Float,
    timeSource: TimeSource,
) {
    var mark = timeSource.markNow()
    var needsReseed = false
}

internal fun nextLyricsDeadlineIndex(
    deadlines: List<Long>,
    positionMs: Long,
): Int {
    val index = deadlines.binarySearch(positionMs)
    return if (index >= 0) index + 1 else -index - 1
}

internal fun nextLyricsDeadlineDelay(
    deadlines: List<Long>,
    positionMs: Long,
    playbackSpeed: Float,
): Long? {
    if (!playbackSpeed.isFinite() || playbackSpeed <= 0f) return null
    val next = deadlines.getOrNull(nextLyricsDeadlineIndex(deadlines, positionMs)) ?: return null
    return ceil((next.toDouble() - positionMs.toDouble()) / playbackSpeed).toLong().coerceAtLeast(1L)
}

internal fun deadlineLyricsPositions(
    positionFlow: StateFlow<Long>,
    deadlines: List<Long>,
    initial: LyricsDeadlinePosition,
    isPlaying: Boolean,
    isCasting: Boolean,
    playbackSpeed: Float,
    timingOffsetMs: Int,
    visibility: StateFlow<Boolean>,
    isBuffering: Boolean = false,
    timeSource: TimeSource = TimeSource.Monotonic,
    anchor: LyricsPlaybackAnchor =
        LyricsPlaybackAnchor(initial.positionMs, isPlaying && !isBuffering, if (isCasting) 1f else playbackSpeed, timeSource),
    positionReader: (() -> Long)? = null,
    displayLeadMs: (Long) -> Long = { 0L },
): Flow<LyricsDeadlinePosition> =
    channelFlow {
        collectDeadlineLyricsPositions(
            positionFlow = positionFlow,
            deadlines = deadlines,
            initial = initial,
            isPlaying = isPlaying,
            isCasting = isCasting,
            playbackSpeed = playbackSpeed,
            timingOffsetMs = timingOffsetMs,
            visibility = visibility,
            isBuffering = isBuffering,
            timeSource = timeSource,
            anchor = anchor,
            positionReader = positionReader,
            displayLeadMs = displayLeadMs,
            awaitFrame = null,
            onPosition = { trySend(it) },
        )
    }

private suspend fun collectDeadlineLyricsPositions(
    positionFlow: StateFlow<Long>,
    deadlines: List<Long>,
    initial: LyricsDeadlinePosition,
    isPlaying: Boolean,
    isCasting: Boolean,
    playbackSpeed: Float,
    timingOffsetMs: Int,
    visibility: StateFlow<Boolean>,
    isBuffering: Boolean,
    timeSource: TimeSource,
    anchor: LyricsPlaybackAnchor,
    positionReader: (() -> Long)?,
    displayLeadMs: (Long) -> Long,
    awaitFrame: (suspend ((Long) -> Long?) -> Long?)?,
    onPosition: (LyricsDeadlinePosition) -> Unit,
) {
    val effectiveReader = if (isCasting) null else positionReader
    val effectiveSpeed = if (isCasting) 1f else playbackSpeed
    val discontinuityToleranceMs =
        if (isCasting) CAST_PLAYBACK_DISCONTINUITY_TOLERANCE_MS else DEFAULT_PLAYBACK_DISCONTINUITY_TOLERANCE_MS
    val shouldInterpolate = isPlaying && !isBuffering
    val leadMsFor: (Long) -> Long = { frameTimeNanos ->
        if (shouldInterpolate && !isCasting) {
            scaledDisplayLeadMs(displayLeadMs(frameTimeNanos), effectiveSpeed)
        } else {
            0L
        }
    }
    var published = initial
    visibility.collectLatest { shown ->
        if (!shown) {
            anchor.needsReseed = true
            positionFlow.collect { rawSample ->
                val sample = rawSample.coerceAtLeast(0L)
                anchor.positionMs = sample
                anchor.mark = timeSource.markNow()
                published = LyricsDeadlinePosition(sample, published.seekGeneration)
                onPosition(published)
            }
            return@collectLatest
        }
        var firstSample = true
        positionFlow.collectLatest sample@{ rawSample ->
            val sample = (effectiveReader?.invoke() ?: rawSample).coerceAtLeast(0L)
            val mark = timeSource.markNow()
            val isSeek =
                anchor.needsReseed || sample < anchor.positionMs - 80L ||
                    isPlaybackPositionDiscontinuity(
                        anchor.positionMs,
                        sample,
                        if (anchor.isPlaying) anchor.mark.elapsedNow().inWholeMilliseconds else 0L,
                        anchor.playbackSpeed,
                        discontinuityToleranceMs,
                    )
            anchor.needsReseed = false
            anchor.positionMs = sample
            anchor.mark = mark
            anchor.isPlaying = shouldInterpolate
            anchor.playbackSpeed = effectiveSpeed
            val projectedSample = (sample + leadMsFor(0L)).coerceAtLeast(0L)
            val effectiveSample =
                if (!isSeek && !firstSample && shouldInterpolate && published.positionMs - projectedSample in 1L..250L) {
                    published.positionMs
                } else {
                    projectedSample
                }
            val generation = published.seekGeneration + if (isSeek) 1 else 0
            if (firstSample || isSeek || !shouldInterpolate ||
                nextLyricsDeadlineIndex(deadlines, effectiveSample + timingOffsetMs) !=
                nextLyricsDeadlineIndex(deadlines, published.positionMs + timingOffsetMs)
            ) {
                published = LyricsDeadlinePosition(effectiveSample, generation)
                onPosition(published)
            }
            firstSample = false
            if (!shouldInterpolate || !effectiveSpeed.isFinite() || effectiveSpeed <= 0f) return@sample

            fun evaluate(frameTimeNanos: Long): Long? {
                val rawPosition =
                    effectiveReader?.invoke()
                        ?: (sample + (mark.elapsedNow().inWholeMilliseconds * effectiveSpeed.toDouble()).toLong())
                val position =
                    maxOf(
                        effectiveSample,
                        published.positionMs,
                        (rawPosition + leadMsFor(frameTimeNanos)).coerceAtLeast(0L),
                    )
                if (nextLyricsDeadlineIndex(deadlines, position + timingOffsetMs) !=
                    nextLyricsDeadlineIndex(deadlines, published.positionMs + timingOffsetMs)
                ) {
                    published = LyricsDeadlinePosition(position, generation)
                    onPosition(published)
                }
                return nextLyricsDeadlineDelay(deadlines, position + timingOffsetMs, effectiveSpeed)
            }

            var waitMs = evaluate(0L)
            while (waitMs != null) {
                if (awaitFrame != null && waitMs <= DEADLINE_FRAME_SYNC_WINDOW_MS) {
                    waitMs = awaitFrame { frameTimeNanos -> evaluate(frameTimeNanos) }
                } else {
                    val sleepMs =
                        if (awaitFrame != null) {
                            val untilWindowMs = (waitMs - DEADLINE_FRAME_SYNC_WINDOW_MS).coerceAtLeast(1L)
                            if (effectiveReader != null) minOf(untilWindowMs, DEADLINE_IDLE_POLL_MS) else untilWindowMs
                        } else if (effectiveReader != null) {
                            minOf(waitMs, 16L)
                        } else {
                            waitMs
                        }
                    delay(sleepMs)
                    waitMs = evaluate(0L)
                }
            }
        }
    }
}

@Composable
internal fun rememberDeadlineLyricsPositionState(
    positionFlow: StateFlow<Long>,
    deadlines: List<Long>,
    isPlaying: Boolean,
    songId: String?,
    timingOffsetMs: Int,
    isCasting: Boolean,
    enabled: Boolean,
    isBuffering: Boolean = false,
    playbackSpeed: Float = Settings.shared.playbackSpeed,
    positionReader: (() -> Long)? = null,
): State<LyricsDeadlinePosition> {
    val visibility = LocalVisualWorkActive.current
    val presentationLead =
        rememberLyricsPresentationLeadProvider(
            active = enabled && isPlaying && !isBuffering && !isCasting,
            continuous = false,
        )
    val effectiveSpeed = if (isCasting) 1f else playbackSpeed
    val position =
        remember(songId, positionFlow, enabled) {
            val initialRaw =
                if (enabled && visibility.value && !isCasting) {
                    positionReader?.invoke() ?: positionFlow.value
                } else {
                    positionFlow.value
                }
            val initialLead =
                if (enabled && visibility.value && isPlaying && !isBuffering && !isCasting) {
                    scaledDisplayLeadMs(presentationLead.leadMs(), effectiveSpeed)
                } else {
                    0L
                }
            mutableStateOf(LyricsDeadlinePosition((initialRaw + initialLead).coerceAtLeast(0L)))
        }
    val anchor =
        remember(songId) {
            LyricsPlaybackAnchor(
                positionFlow.value.coerceAtLeast(0L),
                isPlaying && !isBuffering,
                effectiveSpeed,
                TimeSource.Monotonic,
            )
        }
    val readPosition by rememberUpdatedState(positionReader)
    val hasLiveReader = positionReader != null
    LaunchedEffect(
        positionFlow,
        deadlines,
        enabled,
        isPlaying,
        isBuffering,
        songId,
        timingOffsetMs,
        isCasting,
        playbackSpeed,
        visibility,
        hasLiveReader,
        presentationLead,
    ) {
        if (!enabled) {
            anchor.needsReseed = true
            positionFlow.collect { rawSample ->
                val sample = rawSample.coerceAtLeast(0L)
                anchor.positionMs = sample
                position.value = LyricsDeadlinePosition(sample, position.value.seekGeneration)
            }
            return@LaunchedEffect
        }
        collectDeadlineLyricsPositions(
            positionFlow = positionFlow,
            deadlines = deadlines,
            initial = position.value,
            isPlaying = isPlaying,
            isCasting = isCasting,
            playbackSpeed = playbackSpeed,
            timingOffsetMs = timingOffsetMs,
            visibility = visibility,
            isBuffering = isBuffering,
            timeSource = TimeSource.Monotonic,
            anchor = anchor,
            positionReader = if (hasLiveReader && !isCasting) ({ readPosition?.invoke() ?: positionFlow.value }) else null,
            displayLeadMs = presentationLead::leadMs,
            awaitFrame = if (!pacesLyricsFrames) ({ block -> withFrameNanos(block) }) else null,
            onPosition = { position.value = it },
        )
    }
    return position
}

internal fun buildCaptionLyricsDeadlines(
    lyrics: List<LyricsEntry>,
    finalLineDurationMs: Long?,
): List<Long> =
    buildSet {
        for ((index, line) in lyrics.withIndex()) {
            add(line.time - LyricsUtils.LINE_SELECTION_LOOK_AHEAD_MS + 1L)
            add(line.time)
            val end = LyricsUtils.getLineEndTime(line, lyrics.getOrNull(index + 1), finalLineDurationMs)
            add(end + 1L)
            if (index == lyrics.lastIndex && end < Long.MAX_VALUE - 2_000L) add(end + 2_001L)
        }
    }.sorted()

@Composable
fun rememberCaptionLyricsPositionState(
    lyrics: List<LyricsEntry>,
    isPlaying: Boolean,
    songId: String?,
    timingOffsetMs: Int,
    isCasting: Boolean,
    currentPositionFlow: StateFlow<Long>? = null,
    positionReader: (() -> Long)? = null,
    currentPosition: Long = 0L,
    enabled: Boolean = true,
    isBuffering: Boolean = false,
    finalLineDurationMs: Long? = null,
    playbackSpeed: Float = Settings.shared.playbackSpeed,
): State<Long> {
    val effectiveOffsetMs = LyricsUtils.combinedLyricsOffsetMs(timingOffsetMs, Settings.shared.globalLyricsOffsetMs)
    val positionFlow =
        currentPositionFlow ?: remember(songId) { MutableStateFlow(currentPosition) }.also {
            it.value = currentPosition
            LaunchedEffect(currentPosition) { it.value = currentPosition }
        }
    val clockEnabled = enabled && remember(lyrics) { LyricsUtils.hasPlaybackTiming(lyrics) }
    val hasAnimatedWords =
        LyricsAnimationStyle.fromString(Settings.shared.lyricsAnimationStyle) != LyricsAnimationStyle.NONE &&
            remember(lyrics, Settings.shared.isLyricsRomanizationActive) {
                lyrics.any { it.hasAnimatedWordTiming(Settings.shared.isLyricsRomanizationActive) }
            }
    if (hasAnimatedWords) {
        val position =
            rememberSmoothLyricsPositionState(
                positionFlow = positionFlow,
                playbackSpeed = playbackSpeed,
                positionReader = positionReader,
                isPlaying = isPlaying,
                songId = songId,
                isCasting = isCasting,
                isBuffering = isBuffering,
                enabled = clockEnabled,
            )
        return remember(position, effectiveOffsetMs) {
            derivedStateOf { LyricsUtils.lyricsPositionForOffset(position.longValue, effectiveOffsetMs) }
        }
    }
    val deadlines = remember(lyrics, finalLineDurationMs) { buildCaptionLyricsDeadlines(lyrics, finalLineDurationMs) }
    val position =
        rememberDeadlineLyricsPositionState(
            positionFlow = positionFlow,
            deadlines = deadlines,
            isPlaying = isPlaying,
            songId = songId,
            timingOffsetMs = effectiveOffsetMs,
            isCasting = isCasting,
            enabled = clockEnabled,
            isBuffering = isBuffering,
            playbackSpeed = playbackSpeed,
            positionReader = positionReader,
        )
    return remember(position, effectiveOffsetMs) {
        derivedStateOf { LyricsUtils.lyricsPositionForOffset(position.value.positionMs, effectiveOffsetMs) }
    }
}
