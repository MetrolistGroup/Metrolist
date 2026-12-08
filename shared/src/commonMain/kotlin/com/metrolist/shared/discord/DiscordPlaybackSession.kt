package com.metrolist.shared.discord

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

private val mutableDiscordSettingsVisible = MutableStateFlow(false)
internal val discordSettingsVisible: StateFlow<Boolean> = mutableDiscordSettingsVisible.asStateFlow()

internal fun setDiscordSettingsVisible(visible: Boolean) {
    mutableDiscordSettingsVisible.value = visible
}

internal data class DiscordPlaybackUpdate(
    val keepConnected: Boolean,
    val songId: String?,
    val activity: DiscordActivity?,
    val isPlaying: Boolean = false,
    val isLoading: Boolean = false,
)

internal suspend fun maintainDiscordPlaybackSession(
    updates: Flow<DiscordPlaybackUpdate>,
    connect: () -> Unit,
    disconnect: suspend () -> Unit,
    publish: (DiscordPlaybackUpdate) -> Unit,
) {
    var connected = false
    try {
        updates.collect { update ->
            if (update.keepConnected) {
                if (!connected) {
                    connect()
                    connected = true
                }
                publish(update)
            } else if (connected) {
                disconnect()
                connected = false
            }
        }
    } finally {
        if (connected) withContext(NonCancellable) { disconnect() }
    }
}
