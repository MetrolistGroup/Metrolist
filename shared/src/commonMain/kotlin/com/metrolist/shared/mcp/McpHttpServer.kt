/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.mcp

/** Whether this platform can host the MCP server. */
expect val mcpServerSupported: Boolean

/**
 * Streamable HTTP transport for MCP. POST /mcp carries one JSON-RPC message and is answered with a JSON body,
 * or 202 Accepted for notifications. Every request needs the bearer token.
 */
expect class McpHttpServer() {
    fun start(
        port: Int,
        allowNetwork: Boolean,
        token: String,
        onMessage: suspend (String) -> String?,
    )

    fun stop()
}

/** Non-loopback IPv4 addresses other devices can use to reach this one. */
expect fun mcpServerNetworkAddresses(): List<String>
