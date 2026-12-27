package com.metrolist.shared.youtube.playback

import com.metrolist.shared.settings.OfflineMode
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PlaybackNetworkState(
    val scope: String,
    val connected: Boolean = true,
    val isCellular: Boolean = false,
) {
    init {
        require(scope.length <= 128) { "Network scope is too long" }
        require(scope.none { it.isWhitespace() }) { "Network scope must be normalized" }
    }

    /** Separates stored state per network and by whether that network was validated. */
    internal val connectivityScope: String get() = "$scope:${if (connected) "validated" else "offline"}"
}

/**
 * The network the app may use. While [OfflineMode] forbids the device's network, [state] reports it as disconnected, so
 * features that already handle a lost connection need no extra check. [blocked] tells the two cases apart.
 */
object PlaybackNetworkStateStore {
    private val lock = SynchronizedObject()
    private var device = PlaybackNetworkState(scope = "", connected = true)
    private var offlineMode = OfflineMode.OFF
    private val _state = MutableStateFlow(device)
    private val _blocked = MutableStateFlow(false)
    val state: StateFlow<PlaybackNetworkState> = _state.asStateFlow()

    val current: PlaybackNetworkState
        get() = _state.value

    /** Whether the offline mode setting, not a lost connection, keeps the app off the internet. */
    val blocked: StateFlow<Boolean> = _blocked.asStateFlow()

    fun publish(state: PlaybackNetworkState) =
        synchronized(lock) {
            device = state
            update()
        }

    fun setOfflineMode(mode: OfflineMode) =
        synchronized(lock) {
            offlineMode = mode
            update()
        }

    private fun update() {
        val isBlocked = offlineMode.blocks(device)
        // Block requests before reporting the disconnection, and allow them before reporting the connection.
        _blocked.value = isBlocked
        val next = device.copy(connected = device.connected && !isBlocked)
        // Each transition gets a distinct instance, even when a publisher restores an earlier snapshot.
        if (_state.value != next) _state.value = next
    }
}

private fun OfflineMode.blocks(network: PlaybackNetworkState): Boolean =
    when (this) {
        OfflineMode.OFF -> false

        // An empty scope means the platform has not reported the network yet, so it could be mobile data.
        OfflineMode.WIFI_ONLY -> network.isCellular || network.scope.isEmpty()

        OfflineMode.NO_INTERNET -> true
    }
