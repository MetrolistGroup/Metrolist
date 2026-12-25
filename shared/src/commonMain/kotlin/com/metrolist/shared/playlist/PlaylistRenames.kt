package com.metrolist.shared.playlist

import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.YTItem
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Recent renames. A library or playlist page that was requested before a rename still carries the old name, so every writer
 * of names from YouTube Music asks here first.
 */
object PlaylistRenames {
    // Longer than a library refresh takes. After it, a returning old name counts as a new rename on another device.
    private val MEMORY = 2.minutes

    private class Rename(
        val outdated: Set<String>,
        val name: String,
        val expires: TimeMark,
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
        renames.values.removeAll { it.expires.hasPassedNow() }
        val outdated = oldNames + renames[key]?.let { it.outdated + it.name }.orEmpty() - newName
        renames[key] = Rename(outdated, newName, TimeSource.Monotonic.markNow() + MEMORY)
    }

    fun currentName(
        id: String,
        receivedName: String,
    ): String =
        synchronized(lock) {
            val rename = renames[id.removePrefix("VL")]?.takeUnless { it.expires.hasPassedNow() }
            if (rename != null && receivedName in rename.outdated) rename.name else receivedName
        }

    fun withCurrentName(item: YTItem): YTItem = if (item is PlaylistItem) item.copy(title = currentName(item.id, item.title)) else item
}
