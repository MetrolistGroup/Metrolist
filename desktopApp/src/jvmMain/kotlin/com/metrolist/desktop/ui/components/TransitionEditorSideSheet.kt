package com.metrolist.desktop.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.metrolist.desktop.deviceconnect.DesktopDeviceConnect
import com.metrolist.desktop.state.app.UiState
import com.metrolist.desktop.state.playback.MixingAnalysis
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.mixing.TransitionEditor
import com.metrolist.shared.ui.mixing.TransitionEditorTarget
import com.metrolist.shared.ui.mixing.TransitionPreviewHost
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Wide enough for the waveforms, and for the editor's side-by-side layout on large windows, while leaving [primaryPaneWidth]
 * to the content; Device Connect's narrowest panel when the window has no room to spare.
 */
internal fun transitionEditorSideSheetWidth(
    windowWidth: Dp,
    primaryPaneWidth: Dp,
): Dp = (windowWidth * 0.4f).coerceIn(360.dp, 720.dp).coerceAtMost(windowWidth - primaryPaneWidth).coerceAtLeast(300.dp)

/** The transition editor as a right-hand panel. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TransitionEditorSideSheet(
    panelWidth: Dp,
    modifier: Modifier = Modifier,
) {
    val spatialSpec = MaterialTheme.motionScheme.defaultSpatialSpec<IntSize>()
    val effectsSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val target = UiState.transitionEditor
    // Keeps the last pair on screen while the panel animates out.
    var shown by remember { mutableStateOf<TransitionEditorTarget?>(null) }
    if (target != null) shown = target

    AnimatedVisibility(
        visible = target != null,
        modifier = modifier.fillMaxHeight(),
        enter = expandHorizontally(expandFrom = Alignment.End, animationSpec = spatialSpec) + fadeIn(effectsSpec),
        exit = shrinkHorizontally(shrinkTowards = Alignment.End, animationSpec = spatialSpec) + fadeOut(effectsSpec),
    ) {
        Surface(
            modifier = Modifier.width(panelWidth).fillMaxHeight().padding(start = 8.dp),
            shape = RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            contentColor = MaterialTheme.colorScheme.onSurface,
            tonalElevation = 2.dp,
        ) {
            shown?.let { editing ->
                key(editing) {
                    TransitionEditor(
                        playlistId = editing.playlistId,
                        from = editing.from,
                        to = editing.to,
                        guard = UiState.transitionGuard,
                        onClose = { UiState.transitionEditor = null },
                        showClose = true,
                        previewHost =
                            remember {
                                TransitionPreviewHost(
                                    source = MixingAnalysis::previewSource,
                                    volume =
                                        PlayerState.player.volume.map {
                                            if (DesktopDeviceConnect.manager.remote.isFollowing) Settings.shared.volume else it
                                        },
                                    pausePlayback = { pauseForMixPreview(editing) },
                                    playbackStarts =
                                        PlayerState.player.isPlaying.drop(1).filter {
                                            it && PlayerState.player.isPlaying.value && !DesktopDeviceConnect.manager.remote.isFollowing
                                        },
                                    analyzeFirst = MixingAnalysis::focus,
                                    stopAnalyzingFirst = MixingAnalysis::unfocus,
                                )
                            },
                    )
                }
            }
        }
    }
}

private suspend fun pauseForMixPreview(editing: TransitionEditorTarget): Boolean {
    if (UiState.transitionEditor != editing || PlayerState.isListenTogetherGuest()) return false
    val remote = DesktopDeviceConnect.manager.remote
    if (remote.isFollowing || PlayerState.castManager.state.value.isConnected) return true
    val player = PlayerState.player

    fun paused() = !player.wantsPlayback && !player.isPlaying.value

    val sessionId = remote.state.value.sessionId
    if (sessionId == null) {
        if (!remote.hasActiveOrPendingSession) PlayerState.pause()
        return paused()
    }
    if (!PlayerState.wantsPlayback && paused()) return true
    // Device Connect updates the requested state immediately, then applies the pause on the local player.
    PlayerState.pause()
    withTimeoutOrNull(3_000L) {
        PlayerState.desiredPlayback.first { !it }
        player.isPlaying.first { !it }
    } ?: return false
    return UiState.transitionEditor == editing && remote.state.value.sessionId == sessionId && !remote.isFollowing &&
        !PlayerState.isListenTogetherGuest() && !PlayerState.wantsPlayback && paused()
}
