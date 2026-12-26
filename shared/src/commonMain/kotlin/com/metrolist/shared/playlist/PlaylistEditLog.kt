package com.metrolist.shared.playlist

import com.metrolist.shared.model.PlaylistItem
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlin.time.TimeSource

/**
 * What this session knows about playlists on YouTube Music, and since when. Requests can finish in another order than they were
 * sent, and a page from before an edit still carries the old name or a removed song, so the newest information wins.
 */
object PlaylistEditLog {
    private class Name(
        val value: String,
        val since: TimeSource.Monotonic.ValueTimeMark,
    )

    private val lock = SynchronizedObject()
    private val names = mutableMapOf<String, Name>()
    private val removals = mutableMapOf<String, TimeSource.Monotonic.ValueTimeMark>()

    /** Call this after YouTube Music has accepted the rename and before the new name is stored. */
    fun recordRename(
        id: String,
        name: String,
    ) = synchronized(lock) { names[id.removePrefix("VL")] = Name(name, TimeSource.Monotonic.markNow()) }

    /** Call this after YouTube Music has removed songs or the playlist and before the stored rows are deleted. */
    fun recordRemoval(id: String) = synchronized(lock) { removals[id.removePrefix("VL")] = TimeSource.Monotonic.markNow() }

    /** Whether something was removed after the request was sent, so that its song list can be outdated. */
    fun hasRemovalSince(
        id: String,
        readStarted: TimeSource.Monotonic.ValueTimeMark,
    ): Boolean = synchronized(lock) { removals[id.removePrefix("VL")]?.let { readStarted < it } == true }

    /** The name to use for a playlist that a request returned as [receivedName]. [readStarted] is when the request was sent. */
    fun currentName(
        id: String,
        receivedName: String,
        readStarted: TimeSource.Monotonic.ValueTimeMark,
    ): String =
        synchronized(lock) {
            names[id.removePrefix("VL")]?.takeIf { readStarted < it.since }?.value ?: receivedName
        }

    /** Like [currentName], but also keeps the name, so that a request that was sent earlier cannot replace it later. */
    fun nameToStore(
        id: String,
        receivedName: String,
        readStarted: TimeSource.Monotonic.ValueTimeMark,
    ): String =
        synchronized(lock) {
            val key = id.removePrefix("VL")
            val known = names[key]
            if (known != null && readStarted < known.since) return@synchronized known.value
            names[key] = Name(receivedName, readStarted)
            receivedName
        }

    fun withCurrentName(
        playlist: PlaylistItem,
        readStarted: TimeSource.Monotonic.ValueTimeMark,
    ): PlaylistItem = playlist.copy(title = currentName(playlist.id, playlist.title, readStarted))
}
