package com.metrolist.android.ui.utils

import android.content.Context
import android.widget.Toast
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.android.playback.SongDownloadManager
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.queued_songs
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.state.GlobalYouTubeRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getPluralString

fun playSong(
    song: SongItem,
    playerConnection: PlayerConnection?,
    scope: CoroutineScope,
    songs: List<SongItem> = emptyList(),
    startVideo: Boolean = false,
) {
    playerConnection?.let { pc ->
        scope.launch {
            val index = songs.indexOfFirst { it === song }.takeIf { it >= 0 } ?: songs.indexOfFirst { it.id == song.id }
            if (index >= 0) {
                pc.playQueue(songs, startIndex = index, finite = true, startVideo = startVideo)
            } else {
                pc.playSong(song, "", startVideo = startVideo)
            }
        }
    }
}

fun playQueue(
    songs: List<SongItem>,
    index: Int,
    playerConnection: PlayerConnection?,
    queueTitle: String? = null,
    shuffleModeEnabled: Boolean? = null,
) {
    playerConnection?.playQueue(songs, index, queueTitle, shuffleModeEnabled = shuffleModeEnabled)
}

/** Loads the songs of [album] and runs [action] unless the album is unavailable or empty. */
fun CoroutineScope.withAlbumSongs(
    album: AlbumItem,
    action: (List<SongItem>) -> Unit,
) {
    launch {
        GlobalYouTubeRepository.instance
            .getAlbum(album.id)
            ?.songs
            ?.takeIf { it.isNotEmpty() }
            ?.let(action)
    }
}

/** Queues [songs] for download and tells the user how many were accepted. */
suspend fun SongDownloadManager.downloadAllWithToast(
    context: Context,
    songs: List<SongItem>,
    playlistId: String? = null,
) {
    val completed = downloadAll(songs, playlistId)
    val total = songs.distinctBy { it.id }.size
    Toast
        .makeText(
            context,
            getPluralString(Res.plurals.queued_songs, total, completed, total),
            Toast.LENGTH_SHORT,
        ).show()
}
