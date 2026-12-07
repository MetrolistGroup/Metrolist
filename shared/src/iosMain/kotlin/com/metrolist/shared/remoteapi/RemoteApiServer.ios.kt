/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.remoteapi

actual val remoteApiSupported: Boolean = false

actual class RemoteApiServer {
    actual fun start(
        port: Int,
        allowNetwork: Boolean,
        onFailure: (Throwable) -> Unit,
        handler: suspend (ApiRequest) -> ApiResponse,
    ): Int = throw UnsupportedOperationException("The remote API is not available on iOS")

    actual fun stop() = Unit
}

actual fun remoteApiNetworkAddresses(): List<String> = emptyList()

actual class TunnelSession {
    actual suspend fun run(
        localPort: Int,
        onAddress: (String) -> Unit,
    ): Unit = throw UnsupportedOperationException("The public link is not available on iOS")
}
