/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.remoteapi

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import com.metrolist.shared.BuildConfig
import com.metrolist.shared.db.MusicDatabase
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

    data class Failed(
        val message: String,
    ) : RemoteApiState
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
) {
    if (!remoteApiSupported) return
    val settings = Settings.shared
    val enabled = settings.remoteApiEnabled
    val mcpEnabled = settings.remoteApiMcpEnabled
    val allowNetwork = settings.remoteApiAllowNetwork
    val port = settings.remoteApiPort
    val operations =
        remember(database, playbackController) { RemoteApi(database, GlobalYouTubeRepository.instance, playbackController).operations }
    val clients = remember { ApiClientStore(settings) }
    DisposableEffect(enabled, mcpEnabled, allowNetwork, port, operations) {
        val server = RemoteApiServer()
        if (enabled) {
            val service =
                RemoteApiService(
                    api = operations,
                    clients = clients,
                    mcp = McpAdapter(operations, BuildConfig.APP_VERSION),
                    allowNetwork = { allowNetwork },
                    mcpEnabled = { mcpEnabled },
                )
            try {
                server.start(port, allowNetwork, service::handle)
                RemoteApiStatus.update(RemoteApiState.Running(port, allowNetwork))
            } catch (error: Exception) {
                RemoteApiStatus.update(RemoteApiState.Failed(error.message ?: error::class.simpleName.orEmpty()))
            }
        } else {
            RemoteApiStatus.update(RemoteApiState.Stopped)
        }
        onDispose {
            server.stop()
            if (RemoteApiStatus.state.value is RemoteApiState.Running) RemoteApiStatus.update(RemoteApiState.Stopped)
        }
    }
}
