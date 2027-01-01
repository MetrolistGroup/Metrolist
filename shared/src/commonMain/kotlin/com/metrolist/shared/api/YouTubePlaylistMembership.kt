package com.metrolist.shared.api

import com.metrolist.innertubex.InnerTube
import com.metrolist.shared.model.SongItem
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class PlaylistMembership(
    val counts: Map<String, Int>,
    val complete: Boolean,
    val online: Boolean,
    // Each seen song's playlist item IDs, null when unknown: an add returns no IDs for the songs it commits.
    val itemIds: Map<String, List<String>?> = emptyMap(),
) {
    val ids get() = counts.keys
}

/** Whether a playlist holds every given song, and whether that answer came from an offline copy instead of YouTube Music. */
data class PlaylistMembershipCheck(
    val contains: Boolean,
    val offline: Boolean,
)

internal fun List<SongItem>.toPlaylistMembership(
    complete: Boolean,
    online: Boolean,
): PlaylistMembership =
    PlaylistMembership(
        groupingBy { it.id }.eachCount(),
        complete,
        online,
        groupBy({ it.id }, { it.playlistSetVideoId }).mapValues { (_, ids) -> ids.takeIf { null !in it }?.filterNotNull() },
    )

internal class YouTubePlaylistMembership(
    private val nowMs: () -> Long,
) {
    internal class Entry {
        val mutex = Mutex()
        var readers = 0
        var revision = 0L
        var publications = 0L
        var observedAt = 0L
        var membership: PlaylistMembership? = null
    }

    internal data class Snapshot(
        val entry: Entry,
        val revision: Long,
        val observedAt: Long,
        val publications: Long = entry.publications,
    )

    private val lock = SynchronizedObject()
    private val entries = linkedMapOf<Pair<InnerTube.SessionSnapshot, String>, Entry>()

    private fun entry(
        session: InnerTube.SessionSnapshot,
        playlistId: String,
        acquire: Boolean = false,
    ): Entry =
        synchronized(lock) {
            entries.keys.removeAll { it.first != session }
            entries.getOrPut(session to playlistId.removePrefix("VL")) { Entry() }.also {
                if (acquire) it.readers++
                while (entries.size > 64) {
                    val removable = entries.entries.firstOrNull { it.value.readers == 0 } ?: break
                    entries.remove(removable.key)
                }
            }
        }

    fun snapshot(
        session: InnerTube.SessionSnapshot,
        playlistId: String,
    ): Snapshot = synchronized(lock) { entry(session, playlistId).let { Snapshot(it, it.revision, nowMs()) } }

    fun remember(
        snapshot: Snapshot,
        membership: PlaylistMembership,
    ) = synchronized(lock) {
        if (snapshot.entry.revision == snapshot.revision && membership.online && snapshot.observedAt >= snapshot.entry.observedAt) {
            snapshot.entry.publications++
            snapshot.entry.membership = membership
            snapshot.entry.observedAt = snapshot.observedAt
        }
    }

    private fun fresh(entry: Entry): PlaylistMembership? = entry.membership.takeIf { nowMs() - entry.observedAt in 0 until 5 * 60_000L }

    suspend fun get(
        session: InnerTube.SessionSnapshot,
        playlistId: String,
        songId: String?,
        load: suspend () -> PlaylistMembership,
    ): PlaylistMembership {
        val entry = entry(session, playlistId, acquire = true)
        return try {
            entry.mutex.withLock {
                var result: PlaylistMembership? = null
                while (result == null) {
                    val snapshot =
                        synchronized(lock) {
                            fresh(entry)?.let { if (it.complete || (songId != null && songId in it.ids)) return@withLock it }
                            Snapshot(entry, entry.revision, nowMs())
                        }
                    val loaded = load()
                    synchronized(lock) {
                        if (entry.revision == snapshot.revision) {
                            remember(snapshot, loaded)
                            result = loaded
                        }
                    }
                }
                result
            }
        } finally {
            synchronized(lock) { entry.readers-- }
        }
    }

    fun cached(
        session: InnerTube.SessionSnapshot,
        playlistId: String,
    ): PlaylistMembership? = synchronized(lock) { fresh(entry(session, playlistId)) }

    fun added(
        session: InnerTube.SessionSnapshot,
        playlistId: String,
        songIds: List<String>,
        before: Snapshot,
    ) = synchronized(lock) {
        val entry = entry(session, playlistId)
        // A concurrent read may already include the committed songs.
        if (entry !== before.entry || entry.revision != before.revision || entry.publications != before.publications) {
            entry.invalidate()
            return@synchronized
        }
        val previous = fresh(entry)
        entry.revision++
        val counts = previous?.counts.orEmpty().toMutableMap()
        songIds.groupingBy { it }.eachCountTo(counts)
        val itemIds = previous?.itemIds.orEmpty() + songIds.associateWith { null }
        entry.membership = PlaylistMembership(counts, previous?.complete == true, online = true, itemIds)
        if (previous == null) entry.observedAt = nowMs()
    }

    fun invalidate(
        session: InnerTube.SessionSnapshot,
        playlistId: String,
    ) = synchronized(lock) { entry(session, playlistId).invalidate() }

    private fun Entry.invalidate() {
        revision++
        membership = null
    }
}
