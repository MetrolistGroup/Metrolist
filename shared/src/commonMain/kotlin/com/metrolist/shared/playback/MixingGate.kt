package com.metrolist.shared.playback

import com.metrolist.shared.model.BuiltinPlaylist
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
    dateAddedOrder: SortDirection = SortDirection.ASCENDING,
): String? =
    playlistId.takeIf {
        !shuffled && !searchActive &&
            (
                sort == PlaylistSongSort.ORIGINAL ||
                    (sort == PlaylistSongSort.DATE_ADDED && direction == dateAddedOrder && matchesPlaylistOrder)
            )
    }

/**
 * [mixingQueueOrigin] for [queue] played from Liked songs, whose own order lists the newest of [likes] first.
 * The screens sort in the background, so [queue] can still be in the previous order after [sort] changes.
 */
fun likedMixingQueueOrigin(
    queue: List<SongItem>,
    likes: List<SongItem>,
    sort: PlaylistSongSort,
    direction: SortDirection,
    searchActive: Boolean,
): String? =
    mixingQueueOrigin(
        BuiltinPlaylist.LIKED.id,
        sort,
        direction,
        searchActive,
        shuffled = false,
        matchesPlaylistOrder = true,
        dateAddedOrder = SortDirection.DESCENDING,
    )?.takeIf { queue.map(SongItem::id) == likes.map(SongItem::id) }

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

private fun SongItem.isFromQueueOrigin(): Boolean =
    queueSourceTitle != QUEUE_SOURCE_ADDED_MANUALLY && !queueSourceTitle.isRecommendationGeneratedQueueSource()
