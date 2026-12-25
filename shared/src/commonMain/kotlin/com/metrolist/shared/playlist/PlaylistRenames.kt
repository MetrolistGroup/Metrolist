package com.metrolist.shared.playlist

import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.YTItem
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/**
 * Recent renames. A library or playlist page that was requested before a rename still carries the old name, so every writer
 * of names from YouTube Music asks here first.
 */
object PlaylistRenames {
    // YouTube Music can return the old name shortly after a rename. Later, or once a read has returned the new name, the old one
    // counts as a new rename on another device.
    private val SERVER_DELAY = 2.minutes

    private class Rename(
        val outdated: Set<String>,
        val name: String,
        val recorded: TimeSource.Monotonic.ValueTimeMark,
        var confirmed: Boolean = false,
    )

    private val lock = SynchronizedObject()
    private val renames = mutableMapOf<String, Rename>()

    /** Call this after YouTube Music has accepted the rename and before the new name is stored. */
    fun record(
        id: String,
        oldNames: Set<String>,
        newName: String,
    ) = synchronized(lock) {
        val key = id.removePrefix("VL")
        val outdated = oldNames + renames[key]?.let { it.outdated + it.name }.orEmpty() - newName
        renames[key] = Rename(outdated, newName, TimeSource.Monotonic.markNow())
    }

    /** [readStarted] is when the request for [receivedName] was sent. A slow read can finish long after the rename. */
    fun currentName(
        id: String,
        receivedName: String,
        readStarted: TimeSource.Monotonic.ValueTimeMark,
    ): String =
        synchronized(lock) {
            val rename = renames[id.removePrefix("VL")] ?: return@synchronized receivedName
            if (readStarted < rename.recorded) return@synchronized rename.name
            if (receivedName == rename.name) rename.confirmed = true
            val delayed = !rename.confirmed && receivedName in rename.outdated && readStarted < rename.recorded + SERVER_DELAY
            if (delayed) rename.name else receivedName
        }

    fun withCurrentName(
        item: YTItem,
        readStarted: TimeSource.Monotonic.ValueTimeMark,
    ): YTItem = if (item is PlaylistItem) item.copy(title = currentName(item.id, item.title, readStarted)) else item
}
