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
import androidx.compose.runtime.remember
import com.metrolist.shared.generated.resources.*
import com.metrolist.shared.mcp.MCP_SERVER_PATH
import com.metrolist.shared.mcp.McpServerState
import com.metrolist.shared.mcp.McpServerStatus
import com.metrolist.shared.mcp.mcpServerNetworkAddresses
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.icons.MetrolistIcons
import org.jetbrains.compose.resources.stringResource

private const val MIN_MCP_SERVER_PORT = 1024
private const val MAX_MCP_SERVER_PORT = 65535

@Composable
@NonRestartableComposable
internal fun SettingsUiRegistryBuilder.mcpServerPage(onCopyText: (String, String) -> Unit) {
    // State changes must rebuild the registry that owns these rows.
    val state by McpServerStatus.state.collectAsState()
    val settings = Settings.shared
    val enabled = settings.mcpServerEnabled
    val allowNetwork = settings.mcpServerAllowNetwork
    val port = settings.mcpServerPort
    val token = settings.mcpServerToken
    val hosts = remember(allowNetwork, state) { if (allowNetwork) mcpServerNetworkAddresses() else listOf("127.0.0.1") }
    val tokenTitle = stringResource(Res.string.mcp_server_token)
    val addressTitle = stringResource(Res.string.mcp_server_address)

    page(
        id = SettingsPageId.MCP_SERVER,
        title = stringResource(Res.string.mcp_server_title),
        subtitle = settingsPageSubtitle(stringResource(Res.string.settings_mcp_server_overview), integrationStatus(enabled)),
        icon = MetrolistIcons.Outlined.Api,
        tone = SettingsTone.PURPLE,
    ) {
        group("mcpServerMaster", "") {
            mainSwitch(
                id = "mcpServerEnabled",
                title = stringResource(Res.string.mcp_server_enable),
                checked = enabled,
                description = stringResource(Res.string.mcp_server_summary),
            ) { checked ->
                if (checked) McpServerStatus.ensureToken(settings)
                settings.mcpServerEnabled = checked
            }
        }
        group(
            "mcpServerSettings",
            stringResource(Res.string.settings),
            enabled = enabled,
            footer = stringResource(Res.string.mcp_server_footer),
        ) {
            if (state is McpServerState.Failed) {
                action(
                    id = "mcpServerFailed",
                    title = stringResource(Res.string.mcp_server_failed),
                    description = (state as McpServerState.Failed).message,
                    enabled = false,
                ) {}
            }
            switch(
                id = "mcpServerAllowNetwork",
                title = stringResource(Res.string.mcp_server_allow_network),
                description = stringResource(Res.string.mcp_server_allow_network_summary),
                checked = allowNetwork,
            ) { settings.mcpServerAllowNetwork = it }
            text(
                id = "mcpServerPort",
                title = stringResource(Res.string.mcp_server_port),
                description = port.toString(),
                value = port.toString(),
                placeholder = stringResource(Res.string.mcp_server_port_hint, MIN_MCP_SERVER_PORT, MAX_MCP_SERVER_PORT),
            ) { value ->
                value
                    .trim()
                    .toIntOrNull()
                    ?.takeIf { it in MIN_MCP_SERVER_PORT..MAX_MCP_SERVER_PORT }
                    ?.let { settings.mcpServerPort = it }
            }
            hosts.forEach { host ->
                val url = "http://$host:$port$MCP_SERVER_PATH"
                action(
                    id = "mcpServerAddress:$host",
                    title = addressTitle,
                    description = url,
                    valueLabel = stringResource(Res.string.copy),
                ) { onCopyText(addressTitle, url) }
            }
            if (token.isNotBlank()) {
                action(
                    id = "mcpServerToken",
                    title = tokenTitle,
                    description = stringResource(Res.string.mcp_server_token_summary),
                    valueLabel = stringResource(Res.string.copy),
                ) { onCopyText(tokenTitle, token) }
            }
            action(
                id = "mcpServerNewToken",
                title = stringResource(Res.string.mcp_server_new_token),
                confirmationMessage = stringResource(Res.string.mcp_server_new_token_message),
            ) { McpServerStatus.regenerateToken(settings) }
        }
    }
}
