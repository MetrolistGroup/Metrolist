package com.metrolist.desktop.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.shared.model.isLive
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.LocalVisualWorkActive
import com.metrolist.shared.ui.components.lyrics.rememberSmoothLyricsPositionState
import com.metrolist.shared.ui.components.sliders.MetroProgressTransitionState
import com.metrolist.shared.ui.player.AutomixMotion
import com.metrolist.shared.ui.player.AutomixTime
import com.metrolist.shared.ui.player.rememberAutomixMotion
import com.metrolist.shared.utils.formatDuration
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

internal fun progressFrameInterval(
    durationMs: Long,
    widthPx: Int,
    playbackSpeed: Float,
): Duration {
    if (durationMs <= 0L || widthPx <= 0) return 250.milliseconds
    val speed = playbackSpeed.takeIf { it.isFinite() }?.coerceAtLeast(0.02f) ?: 1f
    return ceil(durationMs.toDouble() / widthPx / speed).toLong().coerceIn(16L, 250L).milliseconds
}

/** A mouse drag can outlive the Mix and even the song it started on. */
internal class MixSeek(
    private val occurrence: String?,
    private val durationMs: Long,
) {
    var isDragging by mutableStateOf(false)
        private set
    private var fraction by mutableFloatStateOf(0f)
    private var targetMs by mutableStateOf<Long?>(null)
    private var startedAtMs = -1L

    /** Where the bar was dragged to, kept after letting go until playback gets there. */
    val chosenFraction get() = fraction.takeIf { isDragging || targetMs != null }
    val chosenMs get() = chosenFraction?.let { (it * durationMs).toLong() }

    fun start() {
        isDragging = true
    }

    fun drag(to: Float) {
        if (!isDragging) {
            start()
            startedAtMs = PlayerState.playbackPosition.value
        }
        targetMs = null
        fraction = to
    }

    fun finish(): Boolean {
        if (!isDragging) return false
        isDragging = false
        return occurrence != null && occurrence == PlayerState.currentTrackOccurrenceId &&
            durationMs > 0L && durationMs == PlayerState.playbackDuration.value
    }

    fun commit() {
        PlayerState.seekTo(fraction)
        targetMs = (fraction * durationMs).toLong()
    }

    @Composable
    fun Settle() {
        LaunchedEffect(this, targetMs) {
            val target = targetMs ?: return@LaunchedEffect
            withTimeoutOrNull(1200.milliseconds) {
                PlayerState.playbackPosition.first { !isDragging && it != startedAtMs && abs(it - target) < 2000L }
            }
            targetMs = null
        }
    }
}

internal class PlayerProgressPosition(
    private val position: LongState,
    val automix: AutomixMotion?,
    val seek: MixSeek,
) {
    val longValue get() = position.longValue
    val displayedMs get() = seek.chosenMs ?: longValue
}

/** The seek bar of the bottom player, the fullscreen player and the miniplayer. */
@Composable
internal fun PlayerSeekSlider(
    position: PlayerProgressPosition,
    durationMs: Long,
    enabled: Boolean,
    color: Color,
    metroTransitionState: MetroProgressTransitionState,
    modifier: Modifier = Modifier,
    maxProgress: Float = if (PlayerState.isCrossfading) 0.995f else 1f,
) {
    val seek = position.seek
    seek.Settle()

    fun fraction(positionMs: Long) = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, maxProgress) else 0f
    PlayerSlider(
        durationMs = durationMs,
        automix = position.automix,
        songId = PlayerState.currentTrackOccurrenceId,
        metroTransitionState = metroTransitionState,
        // Read the initial value without subscribing to position samples.
        value = fraction(PlayerState.playbackPosition.value),
        valueProvider = { seek.chosenFraction ?: fraction(position.longValue) },
        onValueChange = { if (enabled) seek.drag(it) },
        onValueChangeFinished = { if (seek.finish() && enabled) seek.commit() },
        style = Settings.shared.sliderStyle,
        isPlaying = PlayerState.isPlaying,
        color = color,
        bufferedValueProvider = { PlayerState.bufferedProgress },
        enabled = enabled,
        modifier = modifier,
    )
}

@Composable
internal fun rememberPlayerProgressPosition(
    durationMs: Long,
    widthPx: Int,
    isLive: Boolean,
): PlayerProgressPosition {
    val connection =
        remember {
            PlayerState.castManager.state
                .map { it.isConnected }
                .distinctUntilChanged()
        }
    val isCasting by connection.collectAsState(PlayerState.castManager.state.value.isConnected)
    val speed = Settings.shared.playbackSpeed
    val automix = rememberAutomixMotion(PlayerState.automixArtwork, PlayerState.currentTrack?.id, !isLive && !isCasting && durationMs > 0L)
    val position =
        rememberSmoothLyricsPositionState(
            positionFlow = PlayerState.playbackPosition,
            isPlaying = PlayerState.isPlaying,
            songId = PlayerState.currentTrack?.id,
            frameInterval = progressFrameInterval(durationMs, widthPx, speed),
            playbackSpeed = speed,
            isCasting = isCasting,
            enabled = !isLive,
            compensateDisplayLatency = false,
        )
    val occurrence = PlayerState.currentTrackOccurrenceId
    val seek = remember(occurrence, durationMs, isLive) { MixSeek(occurrence, durationMs) }
    return remember(position, automix, seek) { PlayerProgressPosition(position, automix, seek) }
}

/** Collects milliseconds rounded down to whole seconds, so readers recompose once a second instead of on every 50 ms sample. */
@Composable
internal fun StateFlow<Long>.collectAsSecondsState(): State<Long> {
    val seconds = remember(this) { map { it / 1000L * 1000L }.distinctUntilChanged() }
    val visibility = LocalVisualWorkActive.current
    val position = remember(this) { mutableLongStateOf(value / 1000L * 1000L) }
    LaunchedEffect(seconds, visibility) {
        visibility.collectLatest { shown ->
            if (shown) seconds.collect { position.longValue = it }
        }
    }
    return position
}

@Composable
internal fun rememberPlaybackSecondPosition(): State<Long> = PlayerState.playbackPosition.collectAsSecondsState()

@Composable
internal fun playerIsLiveStream(): Boolean {
    val resource by PlayerState.player.currentPlaybackResource.collectAsState()
    val song by PlayerState.player.currentSong.collectAsState()
    return PlayerState.currentTrack?.isLive == true || song?.isLive == true || resource?.isLive == true
}

@Composable
internal fun PlayerProgressTime(
    positionProvider: () -> Long,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
    automix: AutomixMotion? = null,
) {
    val latestPosition by rememberUpdatedState(positionProvider)
    val second by remember { derivedStateOf { latestPosition() / 1000L } }
    AutomixTime(
        motion = automix,
        text = formatDuration(second * 1000L),
        style = style,
        color = color,
        modifier = modifier,
        textAlign = textAlign,
    )
}
