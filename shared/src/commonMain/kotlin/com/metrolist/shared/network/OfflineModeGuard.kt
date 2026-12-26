package com.metrolist.shared.network

import com.metrolist.shared.deviceconnect.isDeviceConnectHost
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import io.ktor.client.plugins.api.Send
import io.ktor.client.plugins.api.createClientPlugin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.io.IOException

/** Offline mode refused a request, so the device's network was never used. */
class OfflineModeException : IOException("Offline mode blocks internet access")

/** Local devices and services on this machine stay reachable because they use no internet data. */
fun isBlockedByOfflineMode(host: String): Boolean = PlaybackNetworkStateStore.blocked.value && !isLocalNetworkHost(host)

fun ensureAllowedByOfflineMode(host: String) {
    if (isBlockedByOfflineMode(host)) throw OfflineModeException()
}

suspend fun awaitOfflineModeAllowsInternet() {
    PlaybackNetworkStateStore.blocked.first { !it }
}

/** Runs [block], and ends it with an [OfflineModeException] as soon as offline mode blocks the internet. */
suspend fun <T> endWhenOfflineModeBlocks(block: suspend () -> T): T =
    coroutineScope {
        if (PlaybackNetworkStateStore.blocked.value) throw OfflineModeException()
        // Undispatched, so the watcher is active before the block runs.
        val watcher =
            launch(start = CoroutineStart.UNDISPATCHED) {
                PlaybackNetworkStateStore.blocked.first { it }
                throw OfflineModeException()
            }
        try {
            block()
        } finally {
            watcher.cancel()
        }
    }

internal fun isLocalNetworkHost(host: String): Boolean {
    val name = host.removeSurrounding("[", "]").lowercase()
    return name == "localhost" || name.endsWith(".local") || isDeviceConnectHost(name, allowLoopback = true)
}

/** For clients that do not share the guarded OkHttp transport. Also ends requests and sockets that are open when the block starts. */
val OfflineModeGuard =
    createClientPlugin("OfflineModeGuard") {
        on(Send) { request ->
            val host = request.url.host
            if (isLocalNetworkHost(host)) return@on proceed(request)
            ensureAllowedByOfflineMode(host)
            val requestJob = request.executionContext
            val watcher =
                client.launch(Dispatchers.Default) {
                    PlaybackNetworkStateStore.blocked.first { it }
                    val cause = OfflineModeException()
                    requestJob.cancel(CancellationException(cause.message, cause))
                }
            requestJob.invokeOnCompletion { watcher.cancel() }
            proceed(request)
        }
    }
