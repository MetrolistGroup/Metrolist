/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.mcp

actual val mcpServerSupported: Boolean = false

actual class McpHttpServer {
    actual fun start(
        port: Int,
        allowNetwork: Boolean,
        token: String,
        onMessage: suspend (String) -> String?,
    ): Unit = throw UnsupportedOperationException("The MCP server is not available on iOS")

    actual fun stop() = Unit
}

actual fun mcpServerNetworkAddresses(): List<String> = emptyList()
