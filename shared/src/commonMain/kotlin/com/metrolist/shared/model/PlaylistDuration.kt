package com.metrolist.shared.model

/** The summed length of the songs whose length is known. [isPartial] is true when that leaves out at least one song. */
data class PlaylistDuration(
    val seconds: Long,
    val isPartial: Boolean,
)

fun playlistTotalDuration(
    songs: List<SongItem>,
    hasMoreSongs: Boolean,
    loadedSongCount: Int = songs.size,
): PlaylistDuration? {
    if (hasMoreSongs || songs.size != loadedSongCount) return null
    val knownDurations = songs.mapNotNull { song -> song.duration?.takeIf { it > 0 } }
    if (knownDurations.isEmpty()) return null
    return PlaylistDuration(knownDurations.sum(), isPartial = knownDurations.size < songs.size)
}
