package com.metrolist.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.metrolist.desktop.state.playback.LyricsState
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.shared.api.lyrics.LyricsUtils
import com.metrolist.shared.ui.components.lyrics.SubtitleCard
import com.metrolist.shared.ui.components.lyrics.rememberSubtitleCue
import kotlin.math.roundToInt

@Composable
fun SubtitleOverlay(
    lyricsPositionState: State<Long>,
    offset: IntOffset,
    onOffsetChange: (IntOffset) -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 120.dp,
) {
    val latestOffset by rememberUpdatedState(offset)
    val latestOnOffsetChange by rememberUpdatedState(onOffsetChange)
    val lyrics = LyricsState.currentLyricsEntries
    val hasPlaybackTiming = remember(lyrics) { LyricsUtils.hasPlaybackTiming(lyrics) }
    if (!hasPlaybackTiming) return

    val cue = rememberSubtitleCue(lyrics, lyricsPositionState)

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .padding(bottom = bottomPadding.coerceAtLeast(0.dp), start = 32.dp, end = 32.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = cue.isVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier =
                Modifier
                    .offset { offset }
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            latestOnOffsetChange(
                                IntOffset(
                                    (latestOffset.x + dragAmount.x).roundToInt(),
                                    (latestOffset.y + dragAmount.y).roundToInt(),
                                ),
                            )
                        }
                    },
        ) {
            SubtitleCard(
                cue = cue,
                positionState = lyricsPositionState,
                isPlaying = PlayerState.isPlaying,
                modifier = Modifier.wrapContentSize(Alignment.Center).widthIn(min = 160.dp, max = 800.dp),
            )
        }
    }
}
