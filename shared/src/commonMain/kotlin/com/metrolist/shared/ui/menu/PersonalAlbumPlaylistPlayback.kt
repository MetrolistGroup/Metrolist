package com.metrolist.shared.ui.menu

import com.metrolist.shared.api.playlistSongs
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.KIND_DOWNLOAD
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.withDownloadsPlayable
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.state.GlobalYouTubeRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

class PersonalAlbumPlaylistPlaybackException(
    val item: YTItem,
    cause: Throwable? = null,
) : Exception(cause)

suspend fun loadPersonalAlbumPlaylistQueue(
    database: MusicDatabase,
    items: List<YTItem>,
): List<SongItem> {
    val downloadedIds =
        database
            .dao()
            .cachedAudioIdsByKind(KIND_DOWNLOAD)
            .first()
            .toSet()
    val repository = GlobalYouTubeRepository.instance
    return buildList {
        for (item in items) {
            val songs =
                try {
                    val loaded =
                        when (item) {
                            is AlbumItem -> {
                                repository.getAlbum(item.id, loadAllPages = true, allowOfflineFallback = false)?.songs.orEmpty()
                            }

                            is PlaylistItem -> {
                                repository
                                    .getPlaylistResult(
                                        item.id,
                                        allowOfflineFallback = false,
                                    ).getOrThrow()
                                    .playlistSongs()
                            }

                            else -> {
                                error("Only albums and remote playlists can be played from collections")
                            }
                        }
                    BlockedContent.filterPlayableSongs(loaded.withDownloadsPlayable(downloadedIds))
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    throw PersonalAlbumPlaylistPlaybackException(item, error)
                }
            if (songs.isEmpty()) throw PersonalAlbumPlaylistPlaybackException(item)
            addAll(songs)
        }
    }
}
