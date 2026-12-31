package com.metrolist.shared.ui.menu

import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.playback.fromPlaylist
import com.metrolist.shared.playback.queuePlaylist
import com.metrolist.shared.ui.playback.PlaybackController
import kotlinx.coroutines.CancellationException

class MediaMenuPlaybackActions(
    private val item: YTItem,
    private val playback: PlaybackController,
    private val withSongs: ((List<SongItem>) -> Unit) -> Unit,
    private val resetArtistShuffle: Boolean = false,
) {
    private fun playableSongs(songs: List<SongItem>) =
        songs.filterNot { it.isUnavailable }.fromPlaylist((item as? PlaylistItem)?.let { queuePlaylist(it.id, it.title) })

    fun play() = withSongs { songs -> play(playableSongs(songs), shuffle = false) }

    fun shuffle() = withSongs { songs -> play(playableSongs(songs), shuffle = true) }

    // Podcast episodes load newest first.
    fun playOldestFirst() = withSongs { songs -> play(playableSongs(songs).asReversed(), shuffle = false) }

    fun playNext() = withSongs { songs -> playableSongs(songs).takeIf { it.isNotEmpty() }?.let(playback::playNext) }

    fun addToQueue() = withSongs { songs -> playableSongs(songs).takeIf { it.isNotEmpty() }?.let(playback::addToQueue) }

    private fun play(
        songs: List<SongItem>,
        shuffle: Boolean,
    ) {
        if (songs.isEmpty()) return
        val songsOnly = item is ArtistItem
        val album = item as? AlbumItem
        if (!shuffle && songsOnly && resetArtistShuffle && playback.state.value.isShuffled) playback.toggleShuffle()
        if (shuffle) {
            playback.shuffleQueue(songs, queueTitle = album?.title, songsOnly = songsOnly)
        } else if (album != null) {
            playback.playQueue(songs, queueTitle = album.title)
        } else {
            playback.play(songs.first(), songs, songsOnly = songsOnly)
        }
    }
}

internal suspend fun withMediaMenuSongs(
    resolveSongs: suspend () -> List<SongItem>,
    action: (List<SongItem>) -> Unit,
) {
    val songs =
        try {
            resolveSongs()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return
        }
    if (songs.isNotEmpty()) action(songs)
}
