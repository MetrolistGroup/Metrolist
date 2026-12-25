package com.metrolist.shared.youtube.playback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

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

object PlaybackNetworkStateStore {
    private val _state = MutableStateFlow(PlaybackNetworkState(scope = "", connected = true))
    val state: StateFlow<PlaybackNetworkState> = _state.asStateFlow()

    val current: PlaybackNetworkState
        get() = _state.value

    fun publish(state: PlaybackNetworkState) {
        // Each transition gets a distinct instance, even when a publisher restores an earlier snapshot.
        _state.update { current -> if (current == state) current else state.copy() }
    }
}
