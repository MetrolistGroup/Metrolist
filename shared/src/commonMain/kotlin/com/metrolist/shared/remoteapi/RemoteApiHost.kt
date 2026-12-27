/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.remoteapi

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.metrolist.shared.BuildConfig
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.repository.LyricsRepository
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.ui.playback.PlaybackController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface RemoteApiState {
    data object Stopped : RemoteApiState

    data class Running(
        val port: Int,
        val allowNetwork: Boolean,
    ) : RemoteApiState

    data object Failed : RemoteApiState
}

object RemoteApiStatus {
    private val _state = MutableStateFlow<RemoteApiState>(RemoteApiState.Stopped)
    val state: StateFlow<RemoteApiState> = _state.asStateFlow()

    internal fun update(state: RemoteApiState) {
        _state.value = state
    }
}

/** Runs the remote API server while the app UI is alive and the setting is on. */
@Composable
fun RemoteApiHost(
    database: MusicDatabase,
    playbackController: PlaybackController,
    downloads: ApiDownloads,
    lyrics: LyricsRepository,
) {
    if (!remoteApiSupported) return
    val settings = Settings.shared
    val enabled = settings.remoteApiEnabled
    if (!enabled) {
        LaunchedEffect(Unit) {
            if (RemoteApiStatus.state.value !is RemoteApiState.Stopped) {
                RemoteApiStatus.update(RemoteApiState.Stopped)
            }
        }
        return
    }
    val allowNetwork = settings.remoteApiAllowNetwork
    val port = settings.remoteApiPort
    val operations =
        remember(database, playbackController, downloads, lyrics) {
            RemoteApi(database, GlobalYouTubeRepository.instance, playbackController, downloads, lyrics).operations
        }
    val clients = remember { ApiClientStore(settings) }
    val service =
        remember(operations, clients) {
            RemoteApiService(
                api = operations,
                clients = clients,
                mcp = McpAdapter(operations, BuildConfig.APP_VERSION),
                allowNetwork = { settings.remoteApiAllowNetwork },
                mcpEnabled = { settings.remoteApiMcpEnabled },
            )
        }
    DisposableEffect(allowNetwork, port, service) {
        val server = RemoteApiServer()
        try {
            server.start(port, allowNetwork, { RemoteApiStatus.update(RemoteApiState.Failed) }, service::handle)
            RemoteApiStatus.update(RemoteApiState.Running(port, allowNetwork))
        } catch (_: Exception) {
            RemoteApiStatus.update(RemoteApiState.Failed)
        }
        onDispose {
            server.stop()
            if (RemoteApiStatus.state.value is RemoteApiState.Running) RemoteApiStatus.update(RemoteApiState.Stopped)
        }
    }
}
