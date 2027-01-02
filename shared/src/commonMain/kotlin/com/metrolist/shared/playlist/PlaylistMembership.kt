package com.metrolist.shared.playlist

import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.model.SongItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

// YouTube Music playlists the single song was played from: they contain it before YouTube is read.
internal fun queueSourcePlaylistIds(
    songs: List<SongItem>,
    playlists: List<PlaylistEntity>,
): Set<String> {
    val sourceId = songs.singleOrNull()?.sourcePlaylistId?.removePrefix("VL") ?: return emptySet()
    return playlists.filter { remotePlaylistId(it, it.id) == sourceId }.mapTo(mutableSetOf()) { it.id }
}

// Starts from knownIds, which stay until their lookup says the songs are missing; a failed lookup keeps them.
internal fun storedPlaylistMembership(
    database: MusicDatabase,
    repository: YouTubeRepository,
    playlists: List<PlaylistEntity>,
    songIds: Set<String>,
    knownIds: Set<String> = emptySet(),
): Flow<Set<String>> =
    channelFlow {
        if (songIds.isEmpty()) return@channelFlow
        val localPlaylistIds = playlists.filter { remotePlaylistId(it, it.id) == null }.map { it.id }
        val localMembership =
            try {
                database
                    .dao()
                    .playlistSongMembership(localPlaylistIds, songIds.toList())
                    .groupBy({ it.playlistId }, { it.songId })
                    .filterValues { it.toSet().containsAll(songIds) }
                    .keys
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emptySet()
            }
        val permits = Semaphore(4)
        playlists.forEach { playlist ->
            launch {
                val containsSongs: Boolean? =
                    try {
                        val remoteId = remotePlaylistId(playlist, playlist.id)
                        when {
                            remoteId == null -> {
                                playlist.id in localMembership
                            }

                            // Only a fresh online answer may take back a source playlist; anything less keeps it.
                            playlist.id in knownIds -> {
                                permits.withPermit { repository.confirmedPlaylistMembership(remoteId, songIds) }
                            }

                            else -> {
                                permits.withPermit {
                                    if (songIds.size == 1) {
                                        repository.playlistContainsSong(remoteId, songIds.single())
                                    } else {
                                        repository.playlistSongIds(remoteId).containsAll(songIds)
                                    }
                                }
                            }
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
                if (containsSongs != null && (containsSongs || playlist.id in knownIds)) send(playlist.id to containsSongs)
            }
        }
    }.runningFold<Pair<String, Boolean>, Set<String>>(
        if (songIds.isEmpty()) emptySet() else knownIds,
    ) { membership, (playlistId, containsSongs) ->
        if (containsSongs) membership + playlistId else membership - playlistId
    }
