package com.metrolist.shared.playlistimport

import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.api.playlistSongOccurrences
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.PlaylistSongMap
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack
import com.metrolist.shared.playlistimport.PlaylistImportManager.Destination
import com.metrolist.shared.playlistimport.PlaylistImportManager.ImportRecovery
import com.metrolist.shared.playlistimport.PlaylistImportManager.Resolution
import com.metrolist.shared.playlistimport.PlaylistImportManager.TrackResolution
import com.metrolist.shared.state.SongLikeState
import kotlinx.coroutines.CancellationException
import java.io.File
import java.util.UUID

class ReviewWriter(
    private val database: MusicDatabase,
    private val repository: YouTubeRepository,
    file: File,
) {
    private val store = PendingImportReviewStore(file)
    private val manager = PlaylistImportManager(database, repository)

    suspend fun pending(): List<ReviewPlaylist> =
        store.locked {
            val reviews = read()
            var changed = false
            val pending = mutableListOf<ReviewPlaylist>()
            val account = reviewAccount()
            for (item in reviews.values.toList()) {
                if (item.account != account) continue
                val current = item.playlistId?.let { database.dao().findPlaylistEntity(it) }
                // A cancelled first transaction can leave a journaled ID without a local playlist.
                // Only retry creation for a new destination, never for a deleted existing playlist.
                if (item.creatingLocal && current == null) {
                    val retry = item.copy(playlistId = null, writing = false, creatingLocal = false)
                    reviews.replaceOrRemove(retry)
                    pending += retry.forReview(null)
                    changed = true
                    continue
                }
                val playlist = item.forReview(current)
                if (playlist.blocked || !item.writing) {
                    pending += playlist
                    continue
                }

                // The process may have died after a remote add but before its local row was committed.
                // Reconcile only, never send a network mutation while loading pending reviews.
                val remaining =
                    try {
                        val remote = if (item.remote) loadRemote(item) else null
                        item.reconcile(localRows(item), remote, false)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        pending += playlist.copy(blocked = true)
                        continue
                    }
                changed = true
                reviews.replaceOrRemove(remaining)
                if (remaining.songs.isNotEmpty()) pending += remaining.forReview(current)
            }
            check(account == reviewAccount())
            if (changed) write(reviews)
            pending
        }

    /** Persist every confirmed group before writing the first one. A stale review cannot overwrite a newer one. */
    suspend fun stageBatch(
        playlists: List<ReviewPlaylist>,
        choices: List<List<ReviewChoice>>,
    ): List<ReviewPlaylist> =
        store.locked {
            require(playlists.size == choices.size)
            val reviews = read()
            val staged =
                playlists.mapIndexed { i, playlist ->
                    val decisions = choices[i]
                    if (playlist.blocked || playlist.tracks.isEmpty()) return@mapIndexed playlist
                    require(playlist.tracks.size == decisions.size)
                    check(playlist.account == reviewAccount())
                    val old = playlist.pendingId?.let { reviews.getValue(it) }
                    check(old?.revision == playlist.revision)
                    check(old == null || (!old.writing && old.account == playlist.account))
                    val songs =
                        playlist.tracks.mapIndexedNotNull { index, track ->
                            val choice = decisions[index]
                            if (choice.skipped) return@mapIndexedNotNull null
                            val position = old?.songs?.get(index)?.index ?: index
                            // Link imports may include temporary or signed URLs. Persist metadata and local paths only.
                            val source =
                                if (track.isResolvedLocalReference) {
                                    track
                                } else {
                                    track.copy(
                                        directReference = null,
                                        searchAllowed = track.canSearchByMetadata,
                                        title = if (track.titleIsReference) track.videoId.orEmpty() else track.title,
                                        customTitle = track.reviewTitle(),
                                    )
                                }
                            PendingSong(position, source, choice.song?.id)
                        }
                    val existing = (playlist.destination as? Destination.EXISTING)?.playlist
                    val snapshot =
                        PendingImport(
                            id = old?.id ?: UUID.randomUUID().toString(),
                            revision = UUID.randomUUID().toString(),
                            name = playlist.name,
                            account = playlist.account,
                            provider = playlist.provider,
                            favorites = playlist.destination == Destination.Favorites,
                            remote = playlist.destination.isRemote,
                            playlistId = existing?.id,
                            browseId = existing?.browseId,
                            songs = songs,
                            saved = old?.saved.orEmpty(),
                        )
                    reviews.replaceOrRemove(snapshot)
                    playlist.copy(pendingId = snapshot.id, revision = snapshot.revision)
                }
            write(reviews)
            staged
        }

    suspend fun save(
        playlist: ReviewPlaylist,
        choices: List<ReviewChoice>,
        onProgress: (Int, Int, SongItem?) -> Unit = { _, _, _ -> },
    ): ReviewOutcome =
        try {
            store.locked {
                val session = repository.playbackTrackingSession()
                check(!playlist.blocked && playlist.account == reviewAccount())
                val selected =
                    choices.mapIndexedNotNull { index, choice ->
                        if (choice.skipped) return@mapIndexedNotNull null
                        choice.song?.let { TrackResolution.Matched(playlist.tracks[index], it.withSourceTitle(playlist.tracks[index])) }
                    }
                if (selected.isEmpty()) return@locked ReviewOutcome(0, choices.count { !it.skipped })
                val reviews = read()
                var snapshot = reviews.getValue(checkNotNull(playlist.pendingId))
                check(snapshot.revision == playlist.revision && !snapshot.writing)
                check(snapshot.songs.map { it.selectedId } == choices.filterNot { it.skipped }.map { it.song?.id })
                val current = snapshot.playlistId?.let { database.dao().findPlaylistEntity(it) }
                val destination = checkNotNull(snapshot.destination(current))
                if (playlist.name.isBlank()) throw ImportException(ImportErrorKey.EmptyInput)
                if (snapshot.remote && selected.any { it.song.isLocal }) {
                    throw ImportException(ImportErrorKey.LocalFilesRequireLocalPlaylist)
                }
                if (snapshot.remote) check(repository.canManagePlaylists())
                val restoring = snapshot.saved.isNotEmpty() && !snapshot.favorites
                val before = if (restoring) localRows(snapshot) else emptyList()
                val serverBefore = if (restoring && snapshot.remote) loadRemote(snapshot) else null
                check(playlist.account == reviewAccount())

                fun checkpoint(next: PendingImport) {
                    snapshot = next
                    reviews.replaceOrRemove(next)
                    write(reviews)
                }

                checkpoint(snapshot.copy(writing = true, creatingLocal = destination == Destination.NewLocal))
                val recovery =
                    ImportRecovery(snapshot.saved.groupingBy { it.songId }.eachCount()) { created ->
                        checkpoint(snapshot.copy(playlistId = created.id, browseId = created.browseId))
                    }
                val result =
                    manager.importResolvedTracks(
                        name = playlist.name,
                        resolution = Resolution(selected, session),
                        destination = destination,
                        provider = playlist.provider,
                        // A bulk copy could include tracks added to the source since review.
                        coverUrl = playlist.coverUrl,
                        recovery = recovery,
                        onProgress = onProgress,
                    )
                val imported =
                    result.getOrNull()?.importedSongCount
                        ?: (result.exceptionOrNull() as? PlaylistImportManager.IncompleteImportException)?.importedSongCount ?: 0
                if (snapshot.remote && snapshot.playlistId == null) {
                    // Unknown result of creating a remote playlist. Never guess by title or send another create.
                    return@locked ReviewOutcome(imported, snapshot.songs.size, result.exceptionOrNull())
                }
                if (result.isSuccess && !restoring && selected.size == snapshot.songs.size) {
                    checkpoint(snapshot.copy(songs = emptyList()))
                    return@locked ReviewOutcome(imported, 0)
                }
                val after = localRows(snapshot)
                val serverAfter =
                    if (snapshot.remote) {
                        try {
                            loadRemote(snapshot)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // A failed post-write read cannot invalidate acknowledged additions.
                            if (result.isFailure) return@locked ReviewOutcome(imported, snapshot.songs.size, e)
                            null
                        }
                    } else {
                        null
                    }
                repository.checkPlaylistSession(session)
                check(playlist.account == reviewAccount())
                val remaining = snapshot.reconcile(after, serverAfter, result.isSuccess)
                val placementFailed =
                    restoring &&
                        !restorePlacement(database, repository, snapshot, remaining.saved, before, after, serverBefore, serverAfter)
                checkpoint(remaining)
                ReviewOutcome(imported, remaining.songs.size, result.exceptionOrNull(), placementFailed)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ReviewOutcome(0, choices.count { !it.skipped }, e)
        }

    private suspend fun localRows(item: PendingImport): List<PlaylistSongMap> =
        item.playlistId?.let { database.dao().playlistSongMaps(it, Int.MIN_VALUE) }.orEmpty()

    private suspend fun loadRemote(item: PendingImport): List<SongItem> {
        check(item.account == reviewAccount() && repository.canManagePlaylists())
        val songs = mutableListOf<SongItem>()
        repository.getPlaylistPages(checkNotNull(item.browseId).removePrefix("VL"), applyContentFilters = false).collect { page ->
            check(!page.isOffline && item.account == reviewAccount())
            songs.addAll(page.sections.playlistSongOccurrences())
        }
        return songs
    }
}

private fun PendingImport.reconcile(
    local: List<PlaylistSongMap>,
    server: List<SongItem>?,
    success: Boolean,
): PendingImport {
    val localById = local.groupBy { it.songId }
    val remoteById = server?.groupBy { it.id }
    val counts = saved.groupingBy { it.songId }.eachCount().toMutableMap()
    val completed = saved.toMutableList()
    val remaining =
        songs.filter { row ->
            val id = row.selectedId ?: return@filter true
            val occurrence = counts[id] ?: 0
            counts[id] = occurrence + 1
            val localRow = localById[id]?.getOrNull(occurrence)
            val remoteRow = remoteById?.get(id)?.getOrNull(occurrence)
            val present =
                when {
                    success -> true
                    favorites -> SongLikeState.isLiked(id)
                    remote -> remoteRow != null
                    else -> localRow != null
                }
            if (present && !favorites) {
                completed += SavedOccurrence(row.index, id, localRow?.id, remoteRow?.playlistSetVideoId)
            }
            !present
        }
    // A partial Favorites import uses the active account's likes to identify completed rows.
    if (favorites && !success) check(account == reviewAccount())
    return copy(songs = remaining.map { it.copy(selectedId = null) }, saved = completed, writing = false, creatingLocal = false)
}

private fun MutableMap<String, PendingImport>.replaceOrRemove(item: PendingImport) {
    if (item.songs.isEmpty()) remove(item.id) else put(item.id, item)
}

private fun CsvTrack.reviewTitle(): String? = customTitle?.takeUnless { it.isBlank() || UniversalPlaylistParser.isReferenceTitle(it) }

private fun SongItem.withSourceTitle(source: CsvTrack): SongItem {
    val custom = source.reviewTitle() ?: return this
    return copy(title = custom, customTitle = custom, canonicalTitle = canonicalTitle ?: title)
}
