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
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.remote_api_tunnel_client_name
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.ui.playback.PlaybackController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.jetbrains.compose.resources.stringResource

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
    val tunnelEnabled = settings.remoteApiTunnelEnabled && enabled && mcpEnabled
    val tunnelClientName = stringResource(Res.string.remote_api_tunnel_client_name)
    val operations =
        remember(database, playbackController) { RemoteApi(database, GlobalYouTubeRepository.instance, playbackController).operations }
    val clients = remember { ApiClientStore(settings) }
    // Both listeners share one service. It reads the flags per request, so toggling one never restarts the other.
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
    DisposableEffect(enabled, allowNetwork, port, service) {
        val server = RemoteApiServer()
        if (enabled) {
            try {
                server.start(port, allowNetwork, { error -> failed(error) }, service::handle)
                RemoteApiStatus.update(RemoteApiState.Running(port, allowNetwork))
            } catch (error: Exception) {
                failed(error)
            }
        } else {
            RemoteApiStatus.update(RemoteApiState.Stopped)
        }
        onDispose {
            server.stop()
            if (RemoteApiStatus.state.value is RemoteApiState.Running) RemoteApiStatus.update(RemoteApiState.Stopped)
        }
    }
    // The public link reaches a second, loopback-only listener that only serves the MCP path with the link's secret.
    DisposableEffect(tunnelEnabled, service, tunnelClientName) {
        if (!tunnelEnabled) {
            // A link left over from a process that was killed while it was on stops working here.
            clients.revokeTunnelClients()
            return@DisposableEffect onDispose {}
        }
        val listener = RemoteApiServer()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val tunnel = RemoteApiTunnel(scope, clients, tunnelClientName)
        try {
            val listenerPort =
                listener.start(0, false, ::tunnelFailed, service::handleTunnel)
            tunnel.start(listenerPort)
        } catch (error: Exception) {
            tunnelFailed(error)
        }
        onDispose {
            tunnel.stop()
            listener.stop()
            scope.cancel()
        }
    }
}

private fun tunnelFailed(error: Throwable) =
    RemoteApiTunnelStatus.update(RemoteApiTunnelState.Failed(error.message ?: error::class.simpleName.orEmpty()))

private fun failed(error: Throwable) = RemoteApiStatus.update(RemoteApiState.Failed(error.message ?: error::class.simpleName.orEmpty()))
