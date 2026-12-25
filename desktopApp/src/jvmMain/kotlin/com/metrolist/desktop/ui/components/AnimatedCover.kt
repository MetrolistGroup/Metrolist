package com.metrolist.desktop.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntSize
import com.metrolist.desktop.state.app.UiState
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.shared.playback.AnimatedCoverPlayer
import com.metrolist.shared.playback.VideoFrame
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.LocalVisualWorkActive
import com.metrolist.shared.ui.player.AutomixMotion
import com.metrolist.shared.ui.player.rememberAutomixMotion
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Semaphore

// FFmpeg disposes asynchronously. A quick skip must wait for a retiring decoder.
private val canvasDecoders = Semaphore(2)

@Composable
internal fun rememberDesktopArtworkMotion(): AutomixMotion? {
    if (!PlayerState.isExpanded || UiState.videoFullscreenObscuresPlayer || !PlayerState.isMixingPlaylist) return null
    val visible by LocalVisualWorkActive.current.collectAsState()
    if (!visible) return null
    val cast = PlayerState.castManager.state
    val casting by remember(cast) { cast.map { it.isConnected } }.collectAsState(cast.value.isConnected)
    return rememberAutomixMotion(PlayerState.automixArtwork, PlayerState.currentTrack?.id, !casting, prepareArtwork = true)
}

@Composable
internal fun rememberIncomingCanvas(motion: AutomixMotion?): String? {
    val mix = motion?.transition ?: return null
    if (!Settings.shared.enableAnimatedCovers || mix.outgoingSongId != PlayerState.currentTrack?.id ||
        mix.incomingSongId == mix.outgoingSongId
    ) {
        return null
    }
    val network by PlaybackNetworkStateStore.state.collectAsState()
    if (!Settings.shared.isAnimatedArtworkAllowedOnNetwork(network)) return null
    return key(
        mix.timeline,
        Settings.shared.canvasContentOrder,
        Settings.shared.canvasEnabledSources,
        Settings.shared.animatedCoverResolution,
    ) {
        val url by produceState<String?>(null) {
            value = PlayerState.preloadAnimatedCover(mix.incomingSong)
            awaitCancellation()
        }
        url
    }
}

@Composable
fun AnimatedCover(
    url: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    active: Boolean = true,
    playerCanvas: Boolean = false,
    onFrameAvailabilityChanged: (Boolean) -> Unit = {},
) {
    val visible = LocalVisualWorkActive.current
    val latestActive by rememberUpdatedState(active)
    val latestOnFrameAvailabilityChanged by rememberUpdatedState(onFrameAvailabilityChanged)
    var viewport by remember(url) { mutableStateOf(IntSize.Zero) }
    var frame by remember(url) { mutableStateOf<VideoFrame?>(null, neverEqualPolicy()) }
    val player = remember { AnimatedCoverPlayer() }
    var hasTargetSize by remember(player) { mutableStateOf(false) }

    LaunchedEffect(player, url, visible) {
        if (url == null) {
            latestOnFrameAvailabilityChanged(false)
            return@LaunchedEffect
        }
        snapshotFlow { hasTargetSize }.first { it }
        if (playerCanvas) canvasDecoders.acquire()
        try {
            player.play(
                url = url,
                active = combine(snapshotFlow { latestActive }, visible) { playing, shown -> playing && shown },
            ) {
                val hadFrame = frame != null
                frame = it
                if (hadFrame != (it != null)) latestOnFrameAvailabilityChanged(it != null)
            }
        } finally {
            if (playerCanvas) canvasDecoders.release()
        }
    }

    LaunchedEffect(player, viewport, contentScale) {
        if (viewport.width > 0 && viewport.height > 0) {
            if (hasTargetSize) delay(320)
            player.setTargetSize(viewport.width, viewport.height, fillViewport = contentScale == ContentScale.Crop)
            hasTargetSize = true
        }
    }

    VideoRenderer(
        modifier = modifier.graphicsLayer(),
        contentScale = contentScale,
        frameProvider = { frame },
        onViewportSizeChanged = { width, height ->
            viewport = IntSize(width, height)
        },
    )
}
