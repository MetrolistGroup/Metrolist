package com.metrolist.shared.settings

import com.metrolist.shared.playback.mixingPlaylistKey
import kotlinx.serialization.json.Json
import kotlin.concurrent.Volatile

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
    @Volatile private var cache: Pair<String, Set<String>>? = null

    private fun ids(): Set<String> {
        val raw =
            try {
                read()
            } catch (_: Exception) {
                return emptySet()
            }
        if (raw.isBlank()) return emptySet()
        cache?.let { (cachedRaw, ids) -> if (cachedRaw == raw) return ids }
        val ids = decode(raw)
        cache = raw to ids
        return ids
    }

    private fun decode(raw: String): Set<String> =
        try {
            Json.decodeFromString<Set<String>>(raw).mapTo(mutableSetOf(), ::normalizedId)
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
