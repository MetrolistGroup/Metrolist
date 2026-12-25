package com.metrolist.shared.playlist

import com.metrolist.shared.model.PlaylistItem
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlin.time.TimeSource

/**
 * The renames of this session. A library or playlist page that was requested before a rename can still carry the old name, so
 * everything that stores or shows names from YouTube Music asks here first.
 */
object PlaylistRenames {
    private class Rename(
        val name: String,
        val accepted: TimeSource.Monotonic.ValueTimeMark,
    )

    private val lock = SynchronizedObject()
    private val renames = mutableMapOf<String, Rename>()

    /** Call this after YouTube Music has accepted the rename and before the new name is stored. */
    fun record(
        id: String,
        name: String,
    ) = synchronized(lock) { renames[id.removePrefix("VL")] = Rename(name, TimeSource.Monotonic.markNow()) }

    /** [readStarted] is when the request that returned [receivedName] was sent. */
    fun currentName(
        id: String,
        receivedName: String,
        readStarted: TimeSource.Monotonic.ValueTimeMark,
    ): String =
        synchronized(lock) {
            renames[id.removePrefix("VL")]?.takeIf { readStarted < it.accepted }?.name ?: receivedName
        }

    fun withCurrentName(
        playlist: PlaylistItem,
        readStarted: TimeSource.Monotonic.ValueTimeMark,
    ): PlaylistItem = playlist.copy(title = currentName(playlist.id, playlist.title, readStarted))
}
