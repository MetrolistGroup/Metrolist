package com.metrolist.shared.playlist

import com.metrolist.shared.model.PlaylistItem
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlin.time.TimeSource

/**
 * The playlist edits of this session. A library or playlist page that was requested before an edit can still carry the old name
 * or a removed song, so everything that stores or shows playlists from YouTube Music asks here first.
 */
object PlaylistEditLog {
    private class Rename(
        val name: String,
        val accepted: TimeSource.Monotonic.ValueTimeMark,
    )

    private val lock = SynchronizedObject()
    private val renames = mutableMapOf<String, Rename>()
    private val removals = mutableMapOf<String, TimeSource.Monotonic.ValueTimeMark>()

    /** Call this after YouTube Music has accepted the rename and before the new name is stored. */
    fun recordRename(
        id: String,
        name: String,
    ) = synchronized(lock) { renames[id.removePrefix("VL")] = Rename(name, TimeSource.Monotonic.markNow()) }

    /** Call this after YouTube Music has removed songs and before the stored rows are deleted. */
    fun recordRemoval(id: String) = synchronized(lock) { removals[id.removePrefix("VL")] = TimeSource.Monotonic.markNow() }

    /** Whether songs were removed after the request was sent, so that its song list can be outdated. */
    fun hasRemovalSince(
        id: String,
        readStarted: TimeSource.Monotonic.ValueTimeMark,
    ): Boolean = synchronized(lock) { removals[id.removePrefix("VL")]?.let { readStarted < it } == true }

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
