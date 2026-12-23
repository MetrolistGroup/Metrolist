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
    val local = PlacementIndex(before.map { it.id to it.songId }, after.map { it.id to it.songId }) { it.mappingId }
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
        if (remote != null) {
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
        if (local.canMove(added, previous, next)) {
            moves += checkNotNull(added.mappingId) to checkNotNull(next.mappingId)
        } else if (remote == null) {
            complete = false
        }
    }
    if (moves.isNotEmpty()) {
        try {
            database.withDatabaseTransaction {
                val dao = database.dao()
                val current = dao.findPlaylistEntity(playlistId)
                check(review.destination(current) != null && review.account == reviewAccount())
                check(dao.playlistSongMaps(playlistId, Int.MIN_VALUE) == after)
                for ((from, to) in moves) dao.moveMappingBefore(playlistId, from, to)
                dao.updatePlaylistLastUpdated(playlistId)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            complete = false
        }
    }
    if (moves.isNotEmpty() || remoteMoved) {
        PlaylistChanges.notifyChanged(if (review.remote) checkNotNull(review.browseId) else playlistId)
    }
    return complete
}
