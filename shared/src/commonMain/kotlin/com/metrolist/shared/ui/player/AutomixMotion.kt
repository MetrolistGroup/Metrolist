package com.metrolist.shared.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.automix.AUTOMIX_ARTWORK_PREPARE_DURATION_MS
import com.metrolist.shared.playback.automix.AUTOMIX_ARTWORK_SETTLE_DURATION_MS
import com.metrolist.shared.playback.automix.AutomixArtworkState
import com.metrolist.shared.playback.automix.displayProgress
import com.metrolist.shared.settings.MixedPlaylists
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.ui.components.LocalVisualWorkActive
import com.metrolist.shared.ui.theme.rememberReducedMotion
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.withLock
import kotlin.math.roundToLong

/** Read the animated values in draw, layout or a derived line index, never in the player composition. */
class AutomixMotion internal constructor(
    val transition: AutomixArtworkState,
    val isComplete: Boolean,
) {
    val positionMs: Long
        get() {
            if (isComplete || transition.isComplete) return transition.handoffMs
            if (transition.positionMs < transition.startMs) return transition.positionMs
            val clockMs = transition.clock.displayedPositionMs.roundToLong()
            // A late or paused first subscriber can arrive before the first artwork frame.
            val position = if (clockMs < transition.startMs) transition.positionMs else clockMs
            return position.coerceIn(0L, transition.handoffMs.coerceAtLeast(0L))
        }
    val incomingPositionMs by derivedStateOf { transition.incomingPositionAt(positionMs) }
    val outgoingVolume get() = transition.outgoingVolumeAt(positionMs)
    val incomingVolume get() = transition.incomingVolumeAt(positionMs)

    internal var pressedFraction by mutableStateOf<Float?>(null)
    internal var dragFraction by mutableStateOf<Float?>(null)

    // The service can acknowledge a swap one UI update before the new song reaches this control.
    private val outgoing = if (transition.isComplete && !isComplete) transition.copy(isComplete = false) else transition
    internal val progress by derivedStateOf {
        // Like the title, which returns to the outgoing song once Mix is turned off during a blend.
        if (isComplete || outgoing.interaction.progressDismissed || !MixedPlaylists.isMixed(outgoing.mixingOrigin)) {
            null
        } else {
            outgoing.displayProgress(positionMs)
        }
    }
    val fraction get() = pressedFraction ?: progress?.fraction
}

private fun AutomixArtworkState?.startedBlend(
    songId: String?,
    leadMs: Long = 0L,
): AutomixArtworkState? {
    val state = this?.settlingArtwork ?: this ?: return null
    if (songId != state.outgoingSongId && songId != state.incomingSongId) return null
    if (state.positionMs < state.startMs - leadMs || state.handoffMs <= state.startMs) return null
    return state
}

/** Keep the incoming title through handoff, even if the player is still loading its normal cover. */
fun AutomixArtworkState?.automixSong(songId: String?): SongItem? {
    val state = startedBlend(songId) ?: return null
    if (songId != state.outgoingSongId || (state.isComplete && songId == state.incomingSongId)) return null
    // Touching the seek bar moves it back to the playing song, which is the one that seeks.
    if (state.interaction.progressDismissed) return null
    // Disabling Mix can leave an already audible splice running until the handoff.
    return state.incomingSong.takeIf { MixedPlaylists.isMixed(state.mixingOrigin) }
}

/** Players without a cover collector need only the title change, never the individual clock ticks. */
@Composable
fun rememberAutomixSong(
    source: StateFlow<AutomixArtworkState?>,
    songId: String?,
    enabled: Boolean,
): SongItem? {
    if (!enabled || songId == null || !MixedPlaylists.hasAny()) return null
    val blend = rememberActiveBlend(source, songId)
    return blend.automixSong(songId)?.let { SongMetadataState.displayed(it) }
}

fun Modifier.automixTitle(incoming: Boolean): Modifier = if (incoming) semantics { liveRegion = LiveRegionMode.Polite } else this

private fun AutomixArtworkState?.activeBlend(
    songId: String,
    prepareArtwork: Boolean,
): AutomixArtworkState? {
    val state = startedBlend(songId, if (prepareArtwork) AUTOMIX_ARTWORK_PREPARE_DURATION_MS else 0L) ?: return null
    if (state.isComplete && state.positionMs - maxOf(state.handoffMs, state.endMs) >= AUTOMIX_ARTWORK_SETTLE_DURATION_MS) return null
    return state
}

@Composable
private fun rememberActiveBlend(
    source: StateFlow<AutomixArtworkState?>,
    songId: String,
    prepareArtwork: Boolean = false,
): AutomixArtworkState? {
    // Only the blend boundaries and transport changes invalidate composition.
    val active by key(source, songId, prepareArtwork) {
        produceState(source.value.activeBlend(songId, prepareArtwork)) {
            source
                .map { it.activeBlend(songId, prepareArtwork) }
                .distinctUntilChanged { a, b ->
                    a?.clock === b?.clock && a?.isComplete == b?.isComplete && a?.isPlaying == b?.isPlaying &&
                        (a == null || b == null || (a.positionMs < a.startMs) == (b.positionMs < b.startMs)) &&
                        (a?.isPlaying != false || a.positionMs == b?.positionMs)
                }.collect { value = it }
        }
    }
    return active
}

@Composable
fun rememberAutomixMotion(
    source: StateFlow<AutomixArtworkState?>,
    songId: String?,
    enabled: Boolean,
    prepareArtwork: Boolean = false,
): AutomixMotion? {
    if (!enabled || songId == null) return null
    // The title changes even without animations, so times and lyrics must follow it. Only the cover's fade is optional.
    if (prepareArtwork) {
        val scale = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        if (scale <= 0f || rememberReducedMotion()) return null
    }
    val state = rememberActiveBlend(source, songId, prepareArtwork) ?: return null
    val complete = songId == state.incomingSongId && (state.isComplete || songId != state.outgoingSongId)
    val visibility = LocalVisualWorkActive.current
    val clock = state.clock
    val preparing = state.positionMs < state.startMs
    val pausedPosition = state.positionMs.takeUnless { state.isPlaying }
    if (!complete && !state.isComplete && !preparing) {
        // A seek while paused needs one fresh sample even when no artwork is on screen.
        LaunchedEffect(source, clock, visibility, pausedPosition) {
            visibility.collectLatest { visible ->
                if (!visible) return@collectLatest
                // Several controls or windows may be visible. Only one needs to advance the artwork clock.
                clock.frameDriver.withLock {
                    while (true) {
                        val now = withFrameNanos { it }
                        val sample = source.value ?: break
                        if (sample.clock !== clock || sample.isComplete || sample.positionMs < sample.startMs) break
                        clock.positionAt(sample.positionMs, sample.isPlaying, sample.playbackSpeed, now)
                        if (!sample.isPlaying) break
                    }
                }
            }
        }
    }
    return remember(clock, state.isComplete, complete, preparing) { AutomixMotion(state, complete) }
}
