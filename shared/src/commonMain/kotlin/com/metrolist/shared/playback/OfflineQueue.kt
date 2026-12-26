package com.metrolist.shared.playback

import com.metrolist.shared.model.SongItem

/** The index of the nearest queued song that plays offline. [currentIndex] is -1 while no song is selected. */
inline fun nextOfflineQueueIndex(
    songs: List<SongItem>,
    currentIndex: Int,
    repeatAll: Boolean,
    backward: Boolean = false,
    isPlayable: (SongItem) -> Boolean,
): Int? {
    if (currentIndex !in -1..songs.lastIndex) return null
    val indices =
        if (backward) {
            (currentIndex - 1 downTo 0) + if (repeatAll) (songs.lastIndex downTo currentIndex + 1) else emptyList()
        } else {
            (currentIndex + 1 until songs.size) + if (repeatAll) (0 until currentIndex) else emptyList()
        }
    return indices.firstOrNull { isPlayable(songs[it]) }
}
