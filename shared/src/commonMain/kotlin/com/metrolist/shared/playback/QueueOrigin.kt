package com.metrolist.shared.playback

import com.metrolist.shared.model.isPodcastBrowseId

/** The playlist, album or podcast page playback started from. */
sealed interface QueueOrigin {
    val id: String
    val title: String

    data class Playlist(
        override val id: String,
        override val title: String,
    ) : QueueOrigin

    data class Album(
        override val id: String,
        override val title: String,
    ) : QueueOrigin

    data class Podcast(
        override val id: String,
        override val title: String,
    ) : QueueOrigin
}

/**
 * The page the queue came from, or null when it has none, such as a radio. Songs the user queued by hand keep the origin
 * of the queue around them. A [queueTitle] that names something else, such as a mix, hides the origin.
 */
fun MusicQueueState.origin(queueTitle: String?): QueueOrigin? {
    val current = currentIndex.coerceAtMost(entries.lastIndex)
    // A song queued by hand can be moved ahead of every song from the page, so look after it too.
    val index =
        (current downTo 0).firstOrNull { entries[it].song.queueSourceTitle != QUEUE_SOURCE_ADDED_MANUALLY }
            ?: (current + 1..entries.lastIndex).firstOrNull { entries[it].song.queueSourceTitle == null }
            ?: return null
    val song = entries[index].song
    val name = queueTitle?.takeIf(String::isNotBlank)
    val playlist = song.queuePlaylist
    if (playlist != null) {
        val id = playlist.id ?: return null
        val title = playlist.title ?: return null
        val origin = if (id.isPodcastBrowseId()) QueueOrigin.Podcast(id, title) else QueueOrigin.Playlist(id, title)
        return origin.takeIf { name == null || name == title }
    }
    val album = song.album ?: return null
    val albumId = album.id?.takeIf(String::isNotBlank) ?: return null
    // Episodes carry their podcast as the album.
    val origin = if (albumId.isPodcastBrowseId()) QueueOrigin.Podcast(albumId, album.name) else QueueOrigin.Album(albumId, album.name)
    return origin.takeIf { name == album.name }
}
