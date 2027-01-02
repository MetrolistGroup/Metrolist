package com.metrolist.shared.playback

import com.metrolist.shared.model.QueuePlaylist
import com.metrolist.shared.model.SongItem

const val QUEUE_SOURCE_ADDED_MANUALLY = "metrolist:queue-source:added-manually"
const val QUEUE_SOURCE_AUTO_MIX = "metrolist:queue-source:auto-mix"
const val QUEUE_SOURCE_RECOMMENDED = "metrolist:queue-source:recommended"

fun String?.isRecommendedQueueSource(): Boolean = this == QUEUE_SOURCE_RECOMMENDED || this == "Recommended"

fun String?.isAutoMixQueueSource(): Boolean = this == QUEUE_SOURCE_AUTO_MIX

fun String?.isRecommendationGeneratedQueueSource(): Boolean = isRecommendedQueueSource() || isAutoMixQueueSource()

fun SongItem.asManuallyAddedQueueItem(): SongItem = copy(queueSourceTitle = QUEUE_SOURCE_ADDED_MANUALLY, sourcePlaylistId = null)

/** The index after the songs the user queued right behind the current one. */
internal fun List<SongItem>.queuedSongsEnd(currentIndex: Int): Int {
    var end = (currentIndex + 1).coerceIn(0, size)
    while (end < size && this[end].queueSourceTitle == QUEUE_SOURCE_ADDED_MANUALLY) end++
    return end
}

/** The songs the user queued next to the one at [index] in the unshuffled order. Shuffle alone never puts a song in it. */
internal fun List<SongItem>.queuedBlock(index: Int): IntRange {
    if (index !in indices) return IntRange.EMPTY
    var start = index
    while (start > 0 && this[start - 1].queueSourceTitle == QUEUE_SOURCE_ADDED_MANUALLY) start--
    return start until queuedSongsEnd(index)
}

fun queuePlaylist(
    id: String?,
    title: String?,
): QueuePlaylist? {
    val playlistId = id?.removePrefix("VL")?.takeIf(String::isNotBlank)
    val name = title?.takeIf(String::isNotBlank)
    return if (playlistId == null && name == null) null else QueuePlaylist(playlistId, name)
}

fun SongItem.fromPlaylist(playlist: QueuePlaylist?): SongItem =
    if (playlist == null) this else copy(queuePlaylist = playlist, sourcePlaylistId = playlist.id)

fun List<SongItem>.fromPlaylist(playlist: QueuePlaylist?): List<SongItem> =
    if (playlist == null) this else map { it.copy(queuePlaylist = playlist, sourcePlaylistId = playlist.id) }

fun List<SongItem>.fromPlaylist(
    id: String?,
    title: String?,
): List<SongItem> = fromPlaylist(queuePlaylist(id, title))
