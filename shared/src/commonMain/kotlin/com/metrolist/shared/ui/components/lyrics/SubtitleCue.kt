package com.metrolist.shared.ui.components.lyrics

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.shared.api.lyrics.LyricsUtils
import com.metrolist.shared.model.LyricsEntry
import com.metrolist.shared.settings.Settings

private const val SUBTITLE_GAP_MS = 5000L
private const val LAST_SUBTITLE_LINGER_MS = 2000L

/** The lyric line a subtitle overlay shows, and whether playback is close enough to it to show it. */
class SubtitleCue internal constructor(
    internal val line: LyricsEntry?,
    internal val lineEndTime: Long,
    visible: State<Boolean>,
) {
    val isVisible by visible
}

@Composable
fun rememberSubtitleCue(
    lyrics: List<LyricsEntry>,
    positionState: State<Long>,
): SubtitleCue {
    val currentLineIndex by remember(lyrics, positionState) {
        derivedStateOf(structuralEqualityPolicy()) { LyricsUtils.findCurrentLineIndex(lyrics, positionState.value) }
    }
    return remember(lyrics, currentLineIndex, positionState) {
        val line = lyrics.getOrNull(currentLineIndex)
        val nextLine = lyrics.getOrNull(currentLineIndex + 1)
        val lineEndTime =
            line?.let { LyricsUtils.getLineEndTime(it, nextLine, LyricsUtils.FINAL_DYNAMIC_LINE_DURATION_MS) } ?: 0L
        SubtitleCue(
            line = line,
            lineEndTime = lineEndTime,
            visible =
                derivedStateOf(structuralEqualityPolicy()) {
                    val position = positionState.value
                    when {
                        line == null -> false
                        nextLine == null -> position <= lineEndTime + LAST_SUBTITLE_LINGER_MS
                        else -> position <= lineEndTime || nextLine.time - lineEndTime <= SUBTITLE_GAP_MS
                    }
                },
        )
    }
}

@Composable
fun SubtitleCard(
    cue: SubtitleCue,
    positionState: State<Long>,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = lerp(MaterialTheme.colorScheme.secondaryContainer, Color.Black, 0.25f).copy(alpha = 0.88f),
        shape = MaterialTheme.shapes.large,
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = cue.line to cue.lineEndTime,
                transitionSpec = {
                    (fadeIn(animationSpec = tween(200)) + slideInVertically(initialOffsetY = { it / 4 }))
                        .togetherWith(fadeOut(animationSpec = tween(200)))
                },
                label = "subtitleContentSwitch",
            ) { (line, lineEndTime) ->
                if (line != null) {
                    val isActive by remember(line, lineEndTime, positionState) {
                        derivedStateOf(structuralEqualityPolicy()) { positionState.value in line.time..lineEndTime }
                    }
                    val alignment = LyricsUtils.textAlignment(Settings.shared.activeLyricsTextPosition)
                    ActiveLyricsLineContent(
                        entry = line,
                        isActive = isActive,
                        positionProvider = { positionState.value },
                        lineEndTimeMs = lineEndTime,
                        isPlaying = isPlaying,
                        textColor = Color.White,
                        lyricStyle =
                            MaterialTheme.typography.titleMedium.copy(
                                fontSize = Settings.shared.subtitleTextSize.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = alignment,
                            ),
                        textMeasurer = rememberTextMeasurer(),
                        alignment = alignment,
                        fillWidth = false,
                    )
                }
            }
        }
    }
}
