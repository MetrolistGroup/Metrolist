/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.remoteapi

/** Whether this platform can host the remote API. */
expect val remoteApiSupported: Boolean

/**
 * The HTTP transport. It turns each request into an [ApiRequest], hands it to the handler and writes the
 * [ApiResponse] back; routing and authorization belong to [RemoteApiService].
 */
expect class RemoteApiServer() {
    /**
     * Starts listening and returns the bound port; port 0 picks a free one. A failure that happens after start-up
     * is reported to [onFailure] instead of reaching the uncaught-exception handler.
     */
    fun start(
        port: Int,
        allowNetwork: Boolean,
        onFailure: (Throwable) -> Unit,
        handler: suspend (ApiRequest) -> ApiResponse,
    ): Int

    fun stop()
}

/** Non-loopback IPv4 addresses other devices can use to reach this one. */
expect fun remoteApiNetworkAddresses(): List<String>
