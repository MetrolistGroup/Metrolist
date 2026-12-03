/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.remoteapi

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

sealed interface RemoteApiTunnelState {
    data object Off : RemoteApiTunnelState

    data object Connecting : RemoteApiTunnelState

    /** [url] ends with the secret of the public link, so it is only shown redacted and copied as sensitive text. */
    data class Online(
        val url: String,
    ) : RemoteApiTunnelState {
        val displayUrl: String get() = url.substringBeforeLast('/') + "/…"
    }

    data class Failed(
        val message: String,
    ) : RemoteApiTunnelState
}

object RemoteApiTunnelStatus {
    private val _state = MutableStateFlow<RemoteApiTunnelState>(RemoteApiTunnelState.Off)
    val state: StateFlow<RemoteApiTunnelState> = _state.asStateFlow()

    internal fun update(state: RemoteApiTunnelState) {
        _state.value = state
    }
}

/**
 * One SSH session to the tunnel provider, which forwards the provider's public address to [run]'s `localPort`.
 * The provider's host key is pinned. It returns when the session ends and throws when it cannot be set up.
 */
expect class TunnelSession() {
    /** Calls [onAddress] with the public host name each time the provider assigns one. */
    suspend fun run(
        localPort: Int,
        onAddress: (String) -> Unit,
    )
}

/** Reads what the provider prints on the SSH session. */
internal object TunnelProviderOutput {
    private const val REGISTERED = "run.localhost.tunnel.registered"
    private val hostName = Regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$")

    /** Returns the public host name from a "tunnel registered" event, or null for any other line. */
    fun parseAddress(line: String): String? {
        val event = runCatching { Json.parseToJsonElement(line.trim()) }.getOrNull() as? JsonObject ?: return null
        if (event["type"]?.jsonPrimitive?.contentOrNull != REGISTERED) return null
        val address = (event["data"] as? JsonObject)?.get("address")?.jsonPrimitive?.contentOrNull ?: return null
        return address.takeIf { hostName.matches(it) }
    }
}

internal fun tunnelRetryDelayMs(failures: Int): Long = (2_000L shl failures.coerceIn(0, 5)).coerceAtMost(MAX_TUNNEL_RETRY_MS)

private const val MAX_TUNNEL_RETRY_MS = 60_000L

/**
 * Keeps the public link up: it mints the link's client, connects the tunnel, shows the address the provider assigns
 * and reconnects with a growing delay when the connection drops. The address can change on every reconnect.
 */
class RemoteApiTunnel(
    private val scope: CoroutineScope,
    private val clients: ApiClientStore,
    private val clientName: String,
    private val newSession: () -> TunnelSession = ::TunnelSession,
) {
    private var job: Job? = null

    /** Forwards the provider's public address to the listener on [localPort]. */
    fun start(localPort: Int) {
        stop()
        val link = clients.replaceTunnelClient(clientName)
        if (link == null) {
            RemoteApiTunnelStatus.update(RemoteApiTunnelState.Failed("Too many clients. Revoke one first."))
            return
        }
        RemoteApiTunnelStatus.update(RemoteApiTunnelState.Connecting)
        job =
            scope.launch {
                var failures = 0
                while (true) {
                    try {
                        newSession().run(localPort) { address ->
                            failures = 0
                            RemoteApiTunnelStatus.update(
                                RemoteApiTunnelState.Online("https://$address$REMOTE_API_MCP_PATH/${link.token}"),
                            )
                        }
                        RemoteApiTunnelStatus.update(RemoteApiTunnelState.Failed("The connection ended."))
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Throwable) {
                        RemoteApiTunnelStatus.update(RemoteApiTunnelState.Failed(error.message ?: error::class.simpleName.orEmpty()))
                    }
                    delay(tunnelRetryDelayMs(failures++))
                    RemoteApiTunnelStatus.update(RemoteApiTunnelState.Connecting)
                }
            }
    }

    /** Disconnects and revokes the link's client, so a copied link stops working at once. */
    fun stop() {
        job?.cancel()
        job = null
        clients.revokeTunnelClients()
        RemoteApiTunnelStatus.update(RemoteApiTunnelState.Off)
    }
}
