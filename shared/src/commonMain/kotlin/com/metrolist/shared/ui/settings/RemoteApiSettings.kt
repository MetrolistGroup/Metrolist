/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:Suppress("ktlint:standard:no-wildcard-imports")

package com.metrolist.shared.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.metrolist.shared.generated.resources.*
import com.metrolist.shared.remoteapi.ApiClientStore
import com.metrolist.shared.remoteapi.NewApiClient
import com.metrolist.shared.remoteapi.REMOTE_API_BASE_PATH
import com.metrolist.shared.remoteapi.REMOTE_API_MCP_PATH
import com.metrolist.shared.remoteapi.RemoteApiState
import com.metrolist.shared.remoteapi.RemoteApiStatus
import com.metrolist.shared.remoteapi.RemoteApiTunnelState
import com.metrolist.shared.remoteapi.RemoteApiTunnelStatus
import com.metrolist.shared.remoteapi.remoteApiNetworkAddresses
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.icons.MetrolistIcons
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format.char
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

private const val MIN_REMOTE_API_PORT = 1024
private const val MAX_REMOTE_API_PORT = 65535

private val LAST_USED_FORMAT =
    LocalDateTime.Format {
        year()
        char('-')
        monthNumber()
        char('-')
        day()
        char(' ')
        hour()
        char(':')
        minute()
    }

@Composable
@NonRestartableComposable
internal fun SettingsUiRegistryBuilder.remoteApiPage(
    onCopyText: (String, String) -> Unit,
    onCopySensitiveText: (String, String) -> Unit,
    onRequestLocalNetworkAccess: (((Boolean) -> Unit) -> Unit)?,
    onMessage: (String) -> Unit,
) {
    // State changes must rebuild the registry that owns these rows.
    val state by RemoteApiStatus.state.collectAsState()
    val tunnelState by RemoteApiTunnelStatus.state.collectAsState()
    val settings = Settings.shared
    val store = remember { ApiClientStore(settings) }
    var created by remember { mutableStateOf<NewApiClient?>(null) }
    val enabled = settings.remoteApiEnabled
    val mcpEnabled = settings.remoteApiMcpEnabled
    val allowNetwork = settings.remoteApiAllowNetwork
    val port = settings.remoteApiPort
    // Reading the stored list in composition makes the rows follow every add, revoke and last-use update.
    val clients = settings.remoteApiClients.let { store.clients() }
    val hosts = remember(allowNetwork, state) { if (allowNetwork) remoteApiNetworkAddresses() else listOf("127.0.0.1") }
    val tokenTitle = stringResource(Res.string.remote_api_token)
    val apiAddressTitle = stringResource(Res.string.remote_api_address)
    val mcpAddressTitle = stringResource(Res.string.remote_api_mcp_address)
    val neverUsed = stringResource(Res.string.remote_api_client_never_used)
    val localNetworkDenied = stringResource(Res.string.remote_api_local_network_denied)
    val tunnelLinkTitle = stringResource(Res.string.remote_api_tunnel_link)
    val tunnelEnabled = settings.remoteApiTunnelEnabled

    page(
        id = SettingsPageId.REMOTE_API,
        title = stringResource(Res.string.remote_api_title),
        subtitle = settingsPageSubtitle(stringResource(Res.string.settings_remote_api_overview), integrationStatus(enabled)),
        icon = MetrolistIcons.Outlined.Api,
        tone = SettingsTone.PURPLE,
    ) {
        group("remoteApiMaster", "") {
            mainSwitch(
                id = "remoteApiEnabled",
                title = stringResource(Res.string.remote_api_enable),
                checked = enabled,
                description = stringResource(Res.string.remote_api_summary),
            ) { settings.remoteApiEnabled = it }
        }
        group(
            "remoteApiSettings",
            stringResource(Res.string.settings),
            enabled = enabled,
            footer = stringResource(Res.string.remote_api_footer),
        ) {
            if (state is RemoteApiState.Failed) {
                action(
                    id = "remoteApiFailed",
                    title = stringResource(Res.string.remote_api_failed),
                    description = (state as RemoteApiState.Failed).message,
                    enabled = false,
                ) {}
            }
            switch(
                id = "remoteApiMcpEnabled",
                title = stringResource(Res.string.remote_api_mcp),
                description = stringResource(Res.string.remote_api_mcp_summary),
                checked = mcpEnabled,
            ) { settings.remoteApiMcpEnabled = it }
            switch(
                id = "remoteApiAllowNetwork",
                title = stringResource(Res.string.remote_api_allow_network),
                description = stringResource(Res.string.remote_api_allow_network_summary),
                checked = allowNetwork,
            ) { wanted ->
                if (!wanted || onRequestLocalNetworkAccess == null) {
                    settings.remoteApiAllowNetwork = wanted
                } else {
                    // The OS blocks other devices until the local network permission is granted, so stay off without it.
                    onRequestLocalNetworkAccess { granted ->
                        if (granted) settings.remoteApiAllowNetwork = true else onMessage(localNetworkDenied)
                    }
                }
            }
            text(
                id = "remoteApiPort",
                title = stringResource(Res.string.remote_api_port),
                description = port.toString(),
                value = port.toString(),
                placeholder = stringResource(Res.string.remote_api_port_hint, MIN_REMOTE_API_PORT, MAX_REMOTE_API_PORT),
            ) { value ->
                value
                    .trim()
                    .toIntOrNull()
                    ?.takeIf { it in MIN_REMOTE_API_PORT..MAX_REMOTE_API_PORT }
                    ?.let { settings.remoteApiPort = it }
            }
            hosts.forEach { host ->
                val apiUrl = "http://$host:$port$REMOTE_API_BASE_PATH"
                action(
                    id = "remoteApiAddress:$host",
                    title = apiAddressTitle,
                    description = apiUrl,
                    valueLabel = stringResource(Res.string.copy),
                ) { onCopyText(apiAddressTitle, apiUrl) }
                if (mcpEnabled) {
                    val mcpUrl = "http://$host:$port$REMOTE_API_MCP_PATH"
                    action(
                        id = "remoteApiMcpAddress:$host",
                        title = mcpAddressTitle,
                        description = mcpUrl,
                        valueLabel = stringResource(Res.string.copy),
                    ) { onCopyText(mcpAddressTitle, mcpUrl) }
                }
            }
        }
        group("remoteApiTunnel", stringResource(Res.string.remote_api_tunnel), enabled = enabled && mcpEnabled) {
            switch(
                id = "remoteApiTunnelEnabled",
                title = stringResource(Res.string.remote_api_tunnel),
                description = stringResource(Res.string.remote_api_tunnel_summary),
                checked = tunnelEnabled,
            ) { settings.remoteApiTunnelEnabled = it }
            if (tunnelEnabled && enabled && mcpEnabled) {
                when (val tunnel = tunnelState) {
                    RemoteApiTunnelState.Off -> {}

                    RemoteApiTunnelState.Connecting -> {
                        action(
                            id = "remoteApiTunnelStatus",
                            title = stringResource(Res.string.remote_api_tunnel_connecting),
                            enabled = false,
                        ) {}
                    }

                    is RemoteApiTunnelState.Online -> {
                        action(
                            id = "remoteApiTunnelLink",
                            title = tunnelLinkTitle,
                            description = tunnel.displayUrl,
                            valueLabel = stringResource(Res.string.copy),
                        ) { onCopySensitiveText(tunnelLinkTitle, tunnel.url) }
                    }

                    is RemoteApiTunnelState.Failed -> {
                        action(
                            id = "remoteApiTunnelStatus",
                            title = stringResource(Res.string.remote_api_tunnel_failed),
                            description = tunnel.message,
                            enabled = false,
                        ) {}
                    }
                }
            }
        }
        group("remoteApiClients", stringResource(Res.string.remote_api_clients), enabled = enabled) {
            created?.let { new ->
                action(
                    id = "remoteApiNewToken",
                    title = stringResource(Res.string.remote_api_new_token, new.client.name),
                    description = stringResource(Res.string.remote_api_new_token_summary, new.token),
                    valueLabel = stringResource(Res.string.copy),
                ) { onCopySensitiveText(tokenTitle, new.token) }
                action(
                    id = "remoteApiNewTokenDone",
                    title = stringResource(Res.string.remote_api_new_token_done),
                ) { created = null }
            }
            clients.forEach { client ->
                action(
                    id = "remoteApiClient:${client.id}",
                    title = client.name,
                    description =
                        client.lastUsedAt?.let { used ->
                            stringResource(
                                Res.string.remote_api_client_last_used,
                                LAST_USED_FORMAT.format(
                                    Instant.fromEpochMilliseconds(used).toLocalDateTime(TimeZone.currentSystemDefault()),
                                ),
                            )
                        } ?: neverUsed,
                    valueLabel = stringResource(Res.string.remote_api_revoke),
                    confirmationMessage = stringResource(Res.string.remote_api_revoke_message, client.name),
                ) {
                    store.revoke(client.id)
                    if (created?.client?.id == client.id) created = null
                }
            }
            text(
                id = "remoteApiAddClient",
                title = stringResource(Res.string.remote_api_add_client),
                description = stringResource(Res.string.remote_api_add_client_summary),
                value = "",
                placeholder = stringResource(Res.string.remote_api_client_name_hint),
            ) { name -> store.add(name)?.let { created = it } }
        }
    }
}
