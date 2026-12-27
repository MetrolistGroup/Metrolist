package com.metrolist.android.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.DeadSystemException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.security.MessageDigest

class GlobalPlaybackNetworkMonitor(
    context: Context,
) {
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    // Keep callbacks queued until registration and the initial snapshot have finished.
    private val dispatcher = Dispatchers.IO.limitedParallelism(1)
    private val executor = dispatcher.asExecutor()
    private val state = DefaultPlaybackNetworkState<Network>()
    private var started = false
    private var httpProxy: String? = null
    private var routes = emptyList<String>()
    private val callback =
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) =
                enqueue {
                    if (state.network != network) updateLinkProperties(null)
                    state.available(network)
                }

            override fun onCapabilitiesChanged(
                network: Network,
                capabilities: NetworkCapabilities,
            ) = enqueue {
                if (state.capabilities(
                        network,
                        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
                        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
                    )
                ) {
                    publish()
                }
            }

            override fun onLinkPropertiesChanged(
                network: Network,
                linkProperties: LinkProperties,
            ) = enqueue {
                if (state.network == network) {
                    updateLinkProperties(linkProperties)
                    publish()
                }
            }

            override fun onBlockedStatusChanged(
                network: Network,
                blocked: Boolean,
            ) = enqueue {
                if (state.blocked(network, blocked)) publish()
            }

            override fun onLost(network: Network) =
                enqueue {
                    if (state.lost(network)) {
                        updateLinkProperties(null)
                        publish()
                    }
                }
        }

    private fun enqueue(action: () -> Unit) {
        executor.execute { if (started) action() }
    }

    suspend fun start() =
        withContext(dispatcher) {
            if (started) return@withContext
            withLiveSystem {
                connectivityManager.registerDefaultNetworkCallback(callback)
                started = true
                refreshNow()
            }
        }

    suspend fun stop() =
        withContext(dispatcher) {
            if (!started) return@withContext
            started = false
            withLiveSystem { connectivityManager.unregisterNetworkCallback(callback) }
        }

    fun refresh() = enqueue { refreshNow() }

    private fun refreshNow() =
        withLiveSystem {
            // activeNetwork may be null while background access is blocked. Only onLost retires a known network.
            connectivityManager.activeNetwork?.let { network ->
                state.available(network)
                state.blocked(network, false)
                updateLinkProperties(connectivityManager.getLinkProperties(network))
                connectivityManager.getNetworkCapabilities(network)?.let { capabilities ->
                    state.capabilities(
                        network,
                        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
                        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
                    )
                }
            }
            publish()
        }

    private fun updateLinkProperties(properties: LinkProperties?) {
        httpProxy = properties?.httpProxy?.toString()
        routes = properties?.routes?.map { it.toString() }?.sorted().orEmpty()
    }

    private fun publish() =
        withLiveSystem {
            val network = state.network
            val scope =
                if (network == null) {
                    "offline"
                } else {
                    val fingerprint = "${network.networkHandle}|$httpProxy|${routes.joinToString(",")}"
                    val digest =
                        MessageDigest
                            .getInstance("SHA-256")
                            .digest(fingerprint.encodeToByteArray())
                            .take(8)
                            .joinToString("") { byte -> "%02x".format(byte) }
                    "network-$digest"
                }
            PlaybackNetworkStateAdapter.publish(scope, state.connected, state.isCellular)
        }
}

internal class DefaultPlaybackNetworkState<T> {
    var network: T? = null
        private set
    private var internet = false
    private var blocked = false
    var isCellular = false
        private set
    val connected: Boolean get() = network != null && internet && !blocked

    fun available(value: T) {
        if (network == value) return
        network = value
        internet = false
        blocked = false
        isCellular = false
    }

    fun capabilities(
        value: T,
        hasInternet: Boolean,
        isCellular: Boolean = false,
    ): Boolean {
        if (network != value) return false
        // Android validation probes can fail even when YouTube is reachable.
        internet = hasInternet
        this.isCellular = isCellular
        return true
    }

    fun blocked(
        value: T,
        isBlocked: Boolean,
    ): Boolean {
        if (network != value) return false
        blocked = isBlocked
        return true
    }

    fun lost(value: T): Boolean {
        if (network != value) return false
        network = null
        internet = false
        blocked = false
        isCellular = false
        return true
    }
}

internal inline fun withLiveSystem(action: () -> Unit) {
    try {
        action()
    } catch (error: Exception) {
        if (!generateSequence<Throwable>(error) { it.cause }.any { it is DeadSystemException }) throw error
        Timber.w(error, "Network monitor unavailable after system server death")
    }
}
