package com.metrolist.shared.network

import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

/**
 * Keeps the JDK's Windows proxy selector from proxying the connection to the proxy itself.
 *
 * For a Windows proxy without a protocol prefix, the JDK answers `socket` lookups with SOCKS. Every plain [java.net.Socket]
 * makes that lookup, so OkHttp's connection to an HTTP proxy was tunnelled through the same proxy and failed at remote nodes.
 */
class SystemProxySelector private constructor(
    private val system: ProxySelector,
) : ProxySelector() {
    override fun select(uri: URI): List<Proxy> {
        if (uri.scheme.equals(SOCKET_SCHEME, ignoreCase = true)) return listOf(Proxy.NO_PROXY)
        val proxies = system.select(uri)
        if (proxies.any { it.type() != Proxy.Type.DIRECT }) return proxies
        // The JDK reports a SOCKS-only Windows proxy for `socket` lookups but not for web addresses.
        return system.select(URI.create("$SOCKET_SCHEME://${uri.rawAuthority}"))
    }

    override fun connectFailed(
        uri: URI,
        address: SocketAddress,
        error: IOException,
    ) = system.connectFailed(uri, address, error)

    companion object {
        private const val SOCKET_SCHEME = "socket"

        /** Call before creating HTTP clients, which keep the default selector they find. */
        fun install() {
            getDefault()?.let { setDefault(SystemProxySelector(it)) }
        }
    }
}
