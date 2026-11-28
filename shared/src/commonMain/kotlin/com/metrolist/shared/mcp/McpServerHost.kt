/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.mcp

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import com.metrolist.shared.BuildConfig
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.deviceconnect.DeviceCrypto
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.ui.playback.PlaybackController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

const val DEFAULT_MCP_SERVER_PORT = 8765
const val MCP_SERVER_PATH = "/mcp"

sealed interface McpServerState {
    data object Stopped : McpServerState

    data class Running(
        val port: Int,
        val allowNetwork: Boolean,
    ) : McpServerState

    data class Failed(
        val message: String,
    ) : McpServerState
}

object McpServerStatus {
    private val _state = MutableStateFlow<McpServerState>(McpServerState.Stopped)
    val state: StateFlow<McpServerState> = _state.asStateFlow()

    internal fun update(state: McpServerState) {
        _state.value = state
    }

    /** Returns the stored token, creating one the first time the server is enabled. */
    fun ensureToken(settings: Settings = Settings.shared): String =
        settings.mcpServerToken.ifBlank { newToken().also { settings.mcpServerToken = it } }

    fun regenerateToken(settings: Settings = Settings.shared) {
        settings.mcpServerToken = newToken()
    }

    private fun newToken(): String =
        DeviceCrypto.secureRandomBytes(TOKEN_BYTES).joinToString("") { byte ->
            byte.toUByte().toString(16).padStart(2, '0')
        }

    private const val TOKEN_BYTES = 32
}

/** Runs the MCP server while the app UI is alive and the setting is on. */
@Composable
fun McpServerHost(
    database: MusicDatabase,
    playbackController: PlaybackController,
) {
    if (!mcpServerSupported) return
    val settings = Settings.shared
    val enabled = settings.mcpServerEnabled
    val allowNetwork = settings.mcpServerAllowNetwork
    val port = settings.mcpServerPort
    val token = settings.mcpServerToken
    val protocol =
        remember(database, playbackController) {
            McpProtocol(McpTools(database, GlobalYouTubeRepository.instance, playbackController).tools, BuildConfig.APP_VERSION)
        }
    DisposableEffect(enabled, allowNetwork, port, token, protocol) {
        val server = McpHttpServer()
        if (enabled) {
            val activeToken = McpServerStatus.ensureToken(settings)
            if (activeToken == token) {
                try {
                    server.start(port, allowNetwork, activeToken, protocol::handle)
                    McpServerStatus.update(McpServerState.Running(port, allowNetwork))
                } catch (error: Exception) {
                    McpServerStatus.update(McpServerState.Failed(error.message ?: error::class.simpleName.orEmpty()))
                }
            }
        } else {
            McpServerStatus.update(McpServerState.Stopped)
        }
        onDispose {
            server.stop()
            if (McpServerStatus.state.value is McpServerState.Running) McpServerStatus.update(McpServerState.Stopped)
        }
    }
}
