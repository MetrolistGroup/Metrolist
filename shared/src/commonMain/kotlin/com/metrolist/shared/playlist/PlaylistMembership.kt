package com.metrolist.shared.playlist

import com.metrolist.shared.api.PlaylistMembershipCheck
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.PlaylistEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

// Whether each playlist contains the songs, null while its YouTube Music lookup has not finished. A failed lookup is a failure.
// An answer from an offline copy says so, since it may not match YouTube Music.
internal fun storedPlaylistMembership(
    database: MusicDatabase,
    repository: YouTubeRepository,
    playlists: List<PlaylistEntity>,
    songIds: Set<String>,
): Flow<Map<String, Result<PlaylistMembershipCheck>?>> =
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
                val containsSongs =
                    try {
                        val remoteId = remotePlaylistId(playlist, playlist.id)
                        val check =
                            when {
                                remoteId == null -> {
                                    PlaylistMembershipCheck(playlist.id in localMembership, offline = false)
                                }

                                else -> {
                                    permits.withPermit { repository.checkPlaylistMembership(remoteId, songIds) }
                                }
                            }
                        Result.success(check)
                    } catch (error: CancellationException) {
                        // A lookup cut off by a session change answers as failed, so its row never stays syncing.
                        currentCoroutineContext().ensureActive()
                        Result.failure(error)
                    } catch (error: Exception) {
                        Result.failure(error)
                    }
                send(playlist.id to containsSongs)
            }
        }
    }.runningFold<Pair<String, Result<PlaylistMembershipCheck>>, Map<String, Result<PlaylistMembershipCheck>?>>(
        if (songIds.isEmpty()) {
            emptyMap()
        } else {
            playlists.filter { remotePlaylistId(it, it.id) != null }.associate { it.id to null }
        },
    ) { membership, (playlistId, containsSongs) -> membership + (playlistId to containsSongs) }
