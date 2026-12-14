/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.components.lyrics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import com.metrolist.shared.api.lyrics.LyricsUtils
import com.metrolist.shared.api.lyrics.LyricsUtils.lyricsPositionForOffset
import com.metrolist.shared.model.LyricsEntry
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.lyrics.words.LyricsAnimationStyle
import kotlinx.coroutines.flow.StateFlow

internal class LyricsViewPosition(
    val position: State<Long>,
    val deadlinePosition: State<LyricsDeadlinePosition>?,
)

internal fun isWordByWordLyrics(
    lyrics: List<LyricsEntry>,
    isLrcSynced: Boolean,
    animationStyle: LyricsAnimationStyle,
    romanizationActive: Boolean,
): Boolean =
    isLrcSynced &&
        animationStyle != LyricsAnimationStyle.NONE &&
        lyrics.any { it.hasAnimatedWordTiming(romanizationActive) }

/** The lyrics view clock: frame-smooth for word timing, deadline-driven for line timing. */
@Composable
internal fun rememberLyricsViewPosition(
    lyrics: List<LyricsEntry>,
    timelineItems: List<LyricsTimelineItem>,
    isWordByWord: Boolean,
    positionFlow: StateFlow<Long>,
    positionReader: (() -> Long)?,
    playbackSpeed: Float,
    isPlaying: Boolean,
    songKey: String?,
    effectiveOffsetMs: Int,
    isCasting: Boolean,
    isBuffering: Boolean,
    enabled: Boolean,
): LyricsViewPosition {
    val deadlines =
        remember(timelineItems, lyrics, isWordByWord) {
            if (isWordByWord) emptyList() else buildLineLyricsDeadlines(timelineItems, lyrics)
        }
    val deadlinePosition =
        if (!isWordByWord) {
            rememberDeadlineLyricsPositionState(
                positionFlow = positionFlow,
                deadlines = deadlines,
                playbackSpeed = playbackSpeed,
                positionReader = positionReader,
                isPlaying = isPlaying,
                songId = songKey,
                timingOffsetMs = effectiveOffsetMs,
                isCasting = isCasting,
                enabled = enabled,
                isBuffering = isBuffering,
            )
        } else {
            null
        }
    val position =
        if (deadlinePosition != null) {
            remember(deadlinePosition, effectiveOffsetMs) {
                derivedStateOf { lyricsPositionForOffset(deadlinePosition.value.positionMs, effectiveOffsetMs) }
            }
        } else {
            val smoothPosition =
                rememberSmoothLyricsPositionState(
                    positionFlow = positionFlow,
                    playbackSpeed = playbackSpeed,
                    positionReader = positionReader,
                    isPlaying = isPlaying,
                    songId = songKey,
                    isCasting = isCasting,
                    isBuffering = isBuffering,
                    enabled = enabled,
                )
            remember(smoothPosition, effectiveOffsetMs) {
                derivedStateOf { lyricsPositionForOffset(smoothPosition.longValue, effectiveOffsetMs) }
            }
        }
    return remember(position, deadlinePosition) { LyricsViewPosition(position, deadlinePosition) }
}

/** Line and instrumental-gap state for the entries in [lines]. */
@Stable
class LyricsLineSyncState internal constructor(
    val lines: List<LyricsEntry>,
    val position: State<Long>,
    displayedLine: State<Int>,
    activeLines: State<List<Int>>,
    gap: State<LongRange?>,
) {
    /** The highlighted line, or the latest started one between lines; -1 before the first and after the last line. */
    val displayedLineIndex by displayedLine
    val activeLineIndices by activeLines

    /** The gap whose indicator the lyrics view currently shows. */
    val gapRange by gap
}

@Composable
fun rememberLyricsLineSyncState(
    lyrics: List<LyricsEntry>,
    currentPositionFlow: StateFlow<Long>,
    positionReader: (() -> Long)?,
    playbackSpeed: Float,
    isPlaying: Boolean,
    songId: String?,
    timingOffsetMs: Int,
    isCasting: Boolean,
    isBuffering: Boolean = false,
    enabled: Boolean = true,
    mergeBackgroundLines: Boolean = true,
): LyricsLineSyncState {
    val effectiveOffsetMs = LyricsUtils.combinedLyricsOffsetMs(timingOffsetMs, Settings.shared.globalLyricsOffsetMs)
    val activeByRealTiming = Settings.shared.lyricsActiveByRealTiming
    val isLrcSynced = remember(lyrics) { LyricsUtils.hasPlaybackTiming(lyrics) }
    val displayLyrics =
        remember(lyrics, mergeBackgroundLines) {
            if (mergeBackgroundLines) {
                mergeBackgroundLyricsEntries(lyrics)
            } else {
                lyrics.map { line ->
                    if (!line.isBackground || line.text.isNotBlank()) return@map line
                    val text = line.backgroundText?.takeIf(String::isNotBlank) ?: line.words?.backgroundText()
                    if (text == null) line else line.copy(text = text)
                }
            }
        }
    val processedItems =
        remember(displayLyrics, activeByRealTiming) {
            buildLyricsListItems(displayLyrics, activeByRealTiming = activeByRealTiming)
        }
    val firstLineListIndex =
        remember(processedItems, lyrics.size) { buildLyricsItemIndex(processedItems, lyrics.size).firstLineListIndex }
    val timelineItems = remember(processedItems, displayLyrics) { buildLyricsTimelineItems(processedItems, displayLyrics) }
    val gaps = remember(processedItems) { processedItems.filterIsInstance<LyricsListItem.Indicator>() }
    val animationStyle = LyricsAnimationStyle.fromString(Settings.shared.lyricsAnimationStyle)
    val romanizationActive = Settings.shared.isLyricsRomanizationActive
    val isWordByWord =
        remember(lyrics, isLrcSynced, animationStyle, romanizationActive) {
            isWordByWordLyrics(lyrics, isLrcSynced, animationStyle, romanizationActive)
        }
    val viewPosition =
        rememberLyricsViewPosition(
            lyrics = lyrics,
            timelineItems = timelineItems,
            isWordByWord = isWordByWord,
            positionFlow = currentPositionFlow,
            positionReader = positionReader,
            playbackSpeed = playbackSpeed,
            isPlaying = isPlaying,
            songKey = songId,
            effectiveOffsetMs = effectiveOffsetMs,
            isCasting = isCasting,
            isBuffering = isBuffering,
            enabled = enabled && lyrics.isNotEmpty() && isLrcSynced,
        )
    val position = viewPosition.position
    val syncEngine =
        remember(timelineItems, firstLineListIndex, songId, effectiveOffsetMs, activeByRealTiming) {
            LyricsSyncEngine(timelineItems, firstLineListIndex, activeByRealTiming = activeByRealTiming)
        }
    val activeLines =
        remember(syncEngine, viewPosition, isLrcSynced, isWordByWord) {
            derivedStateOf(structuralEqualityPolicy()) {
                if (!isLrcSynced || timelineItems.isEmpty()) {
                    emptyList()
                } else {
                    syncEngine
                        .update(
                            currentTimeMs = position.value,
                            shouldFollowPlayback = true,
                            isWordByWord = isWordByWord,
                            seekGeneration = viewPosition.deadlinePosition?.value?.seekGeneration,
                        ).activeLineIndices
                }
            }
        }
    // Gap items carry lineIndex -1 and keep the previous line hidden after the indicator fades.
    val itemsByStart = remember(timelineItems) { timelineItems.sortedBy { it.startTimeMs } }
    val displayedLine =
        remember(activeLines, itemsByStart, position) {
            derivedStateOf(structuralEqualityPolicy()) {
                activeLines.value.lastOrNull() ?: lastStartedLineIndex(itemsByStart, position.value)
            }
        }
    val gap =
        remember(gaps, position) {
            derivedStateOf(structuralEqualityPolicy()) {
                val ahead = position.value + HIGHLIGHT_LOOK_AHEAD_MS
                gaps.firstOrNull { ahead in it.gapStartMs..it.gapEndMs }?.let { it.gapStartMs..it.gapEndMs }
            }
        }
    return remember(displayLyrics, position, displayedLine, activeLines, gap) {
        LyricsLineSyncState(displayLyrics, position, displayedLine, activeLines, gap)
    }
}

/** Once the final line has started and is no longer active, nothing is left to show. */
private fun lastStartedLineIndex(
    itemsByStart: List<LyricsTimelineItem>,
    positionMs: Long,
): Int {
    var low = 0
    var high = itemsByStart.size
    while (low < high) {
        val mid = (low + high) ushr 1
        if (itemsByStart[mid].startTimeMs <= positionMs) low = mid + 1 else high = mid
    }
    return if (low == 0 || low == itemsByStart.size) -1 else itemsByStart[low - 1].lineIndex
}
