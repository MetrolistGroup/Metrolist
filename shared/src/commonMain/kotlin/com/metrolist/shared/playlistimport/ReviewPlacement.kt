package com.metrolist.shared.playlistimport

import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.PlaylistSongMap
import com.metrolist.shared.db.withDatabaseTransaction
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlist.PlaylistChanges
import kotlinx.coroutines.CancellationException

internal enum class ReviewPlacement { COMPLETE, KEEP_POSITION, RETRY }

// Each gap can contain earlier successful moves from this batch, but never an unrelated edit.
private class PlacementIndex<K : Any>(
    before: List<Pair<K?, String>>,
    after: List<Pair<K?, String>>,
    private val key: (SavedOccurrence) -> K?,
) {
    private val old = before.withIndex().associate { it.value to it.index }
    private val current = after.withIndex().associate { it.value to it.index }

    // A null successor means already placed. Missing entries have no safe move.
    fun plan(
        previous: SavedOccurrence?,
        next: SavedOccurrence,
        additions: List<SavedOccurrence>,
    ): Map<Int, SavedOccurrence?> {
        fun identity(row: SavedOccurrence) = key(row) to row.songId
        if (key(next) == null || (previous != null && key(previous) == null)) return emptyMap()
        val right = current[identity(next)] ?: return emptyMap()
        val left = if (previous == null) -1 else current[identity(previous)] ?: return emptyMap()
        val oldLeft = if (previous == null) -1 else old[identity(previous)] ?: return emptyMap()
        if (old[identity(next)] != oldLeft + 1 || right <= left) return emptyMap()

        val plan = mutableMapOf<Int, SavedOccurrence?>()
        var successor = next
        var boundary = right
        for (row in additions.asReversed()) {
            if (key(row) == null) continue
            val id = identity(row)
            val position = current[id] ?: continue
            if (id in old) continue
            if (position > right) {
                plan[row.index] = successor
            } else if (position > left && position == boundary - 1) {
                plan[row.index] = null
                boundary = position
                successor = row
            }
        }
        return if (boundary == left + 1) plan else emptyMap()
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
    session: YouTubeRepository.PlaybackTrackingSession? = null,
): ReviewPlacement {
    val playlistId = checkNotNull(review.playlistId)
    if (review.remote && (serverBefore == null || serverAfter == null)) return ReviewPlacement.RETRY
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
    var result = ReviewPlacement.COMPLETE
    var remoteMoved = false
    val gaps =
        saved.drop(review.saved.size).sortedBy { it.index }.groupBy { row ->
            anchors.binarySearchBy(row.index) { it.index }.inv()
        }
    for ((gap, additions) in gaps) {
        val next = anchors.getOrNull(gap) ?: continue
        val previous = anchors.getOrNull(gap - 1)
        val localPlan = local.plan(previous, next, additions)
        val remotePlan = remote?.plan(previous, next, additions)
        for (added in additions) {
            val index = added.index
            if (index !in localPlan || (remotePlan != null && index !in remotePlan)) {
                // The recording was saved, but a removed anchor or another editor makes moving it unsafe.
                if (result == ReviewPlacement.COMPLETE) result = ReviewPlacement.KEEP_POSITION
                continue
            }
            val successor = remotePlan?.get(index)
            if (successor != null) {
                check(review.account == reviewAccount())
                val moved =
                    repository.movePlaylistSong(
                        checkNotNull(review.browseId).removePrefix("VL"),
                        checkNotNull(added.setVideoId),
                        checkNotNull(successor.setVideoId),
                        checkNotNull(session),
                    )
                if (moved.isFailure) {
                    result = ReviewPlacement.RETRY
                    break
                }
                remoteMoved = true
            }
            localPlan[index]?.let { moves += checkNotNull(added.mappingId) to checkNotNull(it.mappingId) }
        }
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
            result = ReviewPlacement.RETRY
        }
    }
    if (updateLocal || remoteMoved) {
        PlaylistChanges.notifyChanged(if (review.remote) checkNotNull(review.browseId) else playlistId)
    }
    return result
}
