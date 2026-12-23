package com.metrolist.shared.settings

import com.metrolist.shared.playback.mixingPlaylistKey
import kotlinx.serialization.json.Json

/** Playlists the user listens to with mixing on. Device-local; reading it inside a composable is reactive. */
object MixedPlaylists {
    private val store =
        MixedPlaylistStore(
            read = { Settings.shared.mixedPlaylistsJson },
            write = { Settings.shared.mixedPlaylistsJson = it },
        )

    fun isMixed(playlistId: String): Boolean = store.isMixed(playlistId)

    fun hasAny(): Boolean = store.hasAny()

    fun setMixed(
        playlistId: String,
        mixed: Boolean,
    ) = store.setMixed(playlistId, mixed)
}

class MixedPlaylistStore(
    private val read: () -> String,
    private val write: (String) -> Unit,
) {
    private fun ids(): Set<String> =
        try {
            Json.decodeFromString<Set<String>>(read()).mapTo(mutableSetOf(), ::normalizedId)
        } catch (_: Exception) {
            emptySet()
        }

    fun isMixed(playlistId: String): Boolean = normalizedId(playlistId) in ids()

    fun hasAny(): Boolean = ids().isNotEmpty()

    fun setMixed(
        playlistId: String,
        mixed: Boolean,
    ) {
        val id = normalizedId(playlistId)
        write(Json.encodeToString(if (mixed) ids() + id else ids() - id))
    }

    private fun normalizedId(id: String): String = mixingPlaylistKey(id)
}
