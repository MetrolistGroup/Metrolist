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
    /** Starts listening and returns the bound port. */
    fun start(
        port: Int,
        allowNetwork: Boolean,
        handler: suspend (ApiRequest) -> ApiResponse,
    ): Int

    fun stop()
}

/** Non-loopback IPv4 addresses other devices can use to reach this one. */
expect fun remoteApiNetworkAddresses(): List<String>
