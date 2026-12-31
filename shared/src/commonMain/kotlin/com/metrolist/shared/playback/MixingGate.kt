package com.metrolist.shared.playback

import com.metrolist.shared.model.PlaylistSongSort
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.SortDirection
import com.metrolist.shared.settings.MixedPlaylists

/** The playlist id to remember for a queue, or null when the list is not played in the playlist's own order (sorted, filtered, shuffled). */
fun mixingQueueOrigin(
    playlistId: String,
    sort: PlaylistSongSort,
    direction: SortDirection,
    searchActive: Boolean,
    shuffled: Boolean,
    matchesPlaylistOrder: Boolean = false,
): String? =
    playlistId.takeIf {
        !shuffled && !searchActive &&
            (
                sort == PlaylistSongSort.ORIGINAL ||
                    (sort == PlaylistSongSort.DATE_ADDED && direction == SortDirection.ASCENDING && matchesPlaylistOrder)
            )
    }

/** [playlistId] when [queue] has the same songs in the same order as [playlist], for screens that sort in the background. */
fun mixingQueueOrigin(
    playlistId: String?,
    queue: List<SongItem>,
    playlist: List<SongItem>,
): String? = playlistId?.takeIf { queue.size == playlist.size && queue.indices.all { queue[it].id == playlist[it].id } }

/**
 * Whether [outgoing] to [incoming] is a Mixing transition: the queue started from a playlist that is still mixed,
 * nothing reordered it, and neither song was added from outside the playlist. Read live, so flipping the switch applies to the next preload.
 */
fun isMixingTransition(
    origin: String?,
    shuffled: Boolean,
    outgoing: SongItem?,
    incoming: SongItem,
    isMixed: (String) -> Boolean = MixedPlaylists::isMixed,
): Boolean =
    origin != null && !shuffled && outgoing != null && isMixed(origin) &&
        outgoing.isFromQueueOrigin() && incoming.isFromQueueOrigin()

internal fun SongItem.isFromQueueOrigin(): Boolean =
    queueSourceTitle != QUEUE_SOURCE_ADDED_MANUALLY && !queueSourceTitle.isRecommendationGeneratedQueueSource()
