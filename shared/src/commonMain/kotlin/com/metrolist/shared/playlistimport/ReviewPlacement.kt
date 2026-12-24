package com.metrolist.shared.playlistimport

import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.PlaylistSongMap
import com.metrolist.shared.db.withDatabaseTransaction
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlist.PlaylistChanges
import kotlinx.coroutines.CancellationException

// A song ID alone cannot distinguish repeated recordings. Trust only stable, adjacent occurrences.
private class PlacementIndex<K : Any>(
    before: List<Pair<K?, String>>,
    after: List<Pair<K?, String>>,
    private val key: (SavedOccurrence) -> K?,
) {
    private val old = before.mapIndexed { index, pair -> pair to index }.toMap()
    private val current = after.mapIndexed { index, pair -> pair to index }.toMap()

    fun alreadyPlaced(
        added: SavedOccurrence,
        previous: SavedOccurrence?,
        next: SavedOccurrence,
    ): Boolean {
        val source = current[(key(added) ?: return false) to added.songId] ?: return false
        val successor = current[(key(next) ?: return false) to next.songId] ?: return false
        if (source >= successor) return false
        if (previous == null) return true
        val predecessor = current[(key(previous) ?: return false) to previous.songId] ?: return false
        return predecessor < source
    }

    fun canMove(
        added: SavedOccurrence,
        previous: SavedOccurrence?,
        next: SavedOccurrence,
    ): Boolean {
        val source = (key(added) ?: return false) to added.songId
        val successor = (key(next) ?: return false) to next.songId
        if (source in old || successor !in old) return false
        val position = current[source] ?: return false
        val target = current[successor] ?: return false
        if (position < target) return false
        if (previous == null) return target == 0
        val predecessor = (key(previous) ?: return false) to previous.songId
        return old[predecessor] == old.getValue(successor) - 1 && current[predecessor] == target - 1
    }
}

// Only mirror a known server order when all local and remote occurrences correspond one-to-one.
private fun alignedRows(
    local: List<PlaylistSongMap>,
    remote: List<SongItem>,
    saved: List<SavedOccurrence>,
): List<PlaylistSongMap>? {
    if (local.size != remote.size || local.any { it.pendingAccountKey != null }) return null
    val known = saved.associateBy { it.mappingId }
    val mappings =
        local.associateBy { row ->
            val setId = row.setVideoId ?: known[row.id]?.takeIf { it.songId == row.songId }?.setVideoId ?: return null
            setId to row.songId
        }
    if (mappings.size != local.size) return null
    val ordered = remote.map { song -> mappings[(song.playlistSetVideoId ?: return null) to song.id] ?: return null }
    return ordered.takeIf { it.distinctBy(PlaylistSongMap::id).size == local.size }
}

internal suspend fun restorePlacement(
    database: MusicDatabase,
    repository: YouTubeRepository,
    review: PendingImport,
    saved: List<SavedOccurrence>,
    before: List<PlaylistSongMap>,
    after: List<PlaylistSongMap>,
    serverBefore: List<SongItem>?,
    serverAfter: List<SongItem>?,
): Boolean {
    val playlistId = checkNotNull(review.playlistId)
    if (review.remote && serverAfter == null) return false
    val aligned = serverAfter?.let { alignedRows(after, it, saved) } ?: after
    val originalIds = before.mapTo(mutableSetOf()) { it.id }
    val original = if (aligned == after) before else aligned.filter { it.id in originalIds }
    val local = PlacementIndex(original.map { it.id to it.songId }, aligned.map { it.id to it.songId }) { it.mappingId }
    val remote =
        if (serverBefore != null && serverAfter != null) {
            PlacementIndex(
                serverBefore.map { it.playlistSetVideoId to it.id },
                serverAfter.map { it.playlistSetVideoId to it.id },
            ) { it.setVideoId }
        } else {
            null
        }
    val anchors = review.saved.sortedBy { it.index }
    val moves = mutableListOf<Pair<Int, Int>>()
    var complete = true
    var remoteMoved = false
    for (added in saved.drop(review.saved.size)) {
        val gap = anchors.binarySearchBy(added.index) { it.index }.inv()
        val next = anchors.getOrNull(gap) ?: continue
        val previous = anchors.getOrNull(gap - 1)
        val localDone = local.alreadyPlaced(added, previous, next)
        if (!localDone && !local.canMove(added, previous, next)) {
            complete = false
            continue
        }
        if (remote != null && !remote.alreadyPlaced(added, previous, next)) {
            if (!remote.canMove(added, previous, next) || review.account != reviewAccount()) {
                complete = false
                continue
            }
            val moved =
                repository.movePlaylistSong(
                    checkNotNull(review.browseId).removePrefix("VL"),
                    checkNotNull(added.setVideoId),
                    checkNotNull(next.setVideoId),
                )
            if (moved.isFailure) {
                complete = false
                continue
            }
            remoteMoved = true
        }
        if (!localDone) moves += checkNotNull(added.mappingId) to checkNotNull(next.mappingId)
    }
    val updateLocal = moves.isNotEmpty() || aligned != after
    if (updateLocal) {
        try {
            database.withDatabaseTransaction {
                val dao = database.dao()
                val current = dao.findPlaylistEntity(playlistId)
                check(review.destination(current) != null && review.account == reviewAccount())
                check(dao.playlistSongMaps(playlistId, Int.MIN_VALUE) == after)
                if (aligned != after) {
                    aligned.forEachIndexed { position, row ->
                        if (row.position != position) dao.updateMappingPosition(playlistId, row.id, position)
                    }
                }
                for ((from, to) in moves) dao.moveMappingBefore(playlistId, from, to)
                dao.updatePlaylistLastUpdated(playlistId)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            complete = false
        }
    }
    if (updateLocal || remoteMoved) {
        PlaylistChanges.notifyChanged(if (review.remote) checkNotNull(review.browseId) else playlistId)
    }
    return complete
}
