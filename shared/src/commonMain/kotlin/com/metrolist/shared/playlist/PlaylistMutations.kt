package com.metrolist.shared.playlist

import com.metrolist.shared.api.PlaylistEditNotSentException
import com.metrolist.shared.api.PlaylistEditUnconfirmedException
import com.metrolist.shared.api.PlaylistSongAlreadyPresentException
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.db.entities.PlaylistSongMap
import com.metrolist.shared.db.upsertHistorySongs
import com.metrolist.shared.db.withDatabaseTransaction
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.canEdit
import com.metrolist.shared.playback.mixingPlaylistKey
import com.metrolist.shared.playlist.LibraryDeletionTracker
import com.metrolist.shared.settings.MixedPlaylists
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

class PlaylistPartiallyUpdatedException(
    val updatedName: String,
    cause: Throwable,
) : Exception(cause)

private val playlistBookmarkMutex = Mutex()

suspend fun setStoredPlaylistBookmarked(
    database: MusicDatabase,
    repository: YouTubeRepository,
    id: String,
    playlist: PlaylistItem,
    bookmarked: Boolean,
    songCount: Int?,
    requiredAccountKey: String? = null,
): Result<Unit> =
    playlistMutation {
        fun checkAccount(current: String) = check(requiredAccountKey == null || current == requiredAccountKey) { "Account changed" }
        playlistBookmarkMutex.withLock {
            val accountKey = LibraryBookmarkMutations.capture().accountKey
            checkAccount(accountKey)
            val dao = database.dao()
            val existing = dao.findPlaylistEntity(id)
            val remoteId = if (playlist.isLocal) null else remotePlaylistId(existing, id)
            if (remoteId != null && repository.canManagePlaylists()) {
                checkAccount(LibraryBookmarkMutations.capture().accountKey)
                repository.setPlaylistSaved(remoteId, bookmarked).getOrThrow()
            }
            LibraryBookmarkMutations.withLock {
                database.withDatabaseTransaction {
                    val current = dao.findPlaylistEntity(id)
                    checkAccount(LibraryBookmarkMutations.capture().accountKey)
                    dao.upsert(
                        (current ?: PlaylistEntity(name = playlist.title, browseId = remoteId, isLocal = remoteId == null)).copy(
                            name = playlist.title,
                            thumbnailUrl = playlist.thumbnail.takeUnless { it == playlist.customThumbnail } ?: current?.thumbnailUrl,
                            remoteSongCount = songCount ?: current?.remoteSongCount,
                            isAutoSync = current?.isAutoSync ?: (remoteId != null),
                            playEndpointParams = playlist.playEndpointParams ?: current?.playEndpointParams,
                            radioEndpointParams = playlist.radioEndpointParams ?: current?.radioEndpointParams,
                            isEditable = playlist.canEdit,
                            description = playlist.description ?: current?.description,
                            bookmarkedAt = if (bookmarked) Clock.System.now().toLocalDateTime(TimeZone.UTC) else null,
                        ),
                    )
                }
                LibraryBookmarkMutations.record(accountKey, "playlist:${(remoteId ?: id).removePrefix("VL")}", bookmarked)
            }
        }
    }

suspend fun removeSongsFromStoredPlaylist(
    database: MusicDatabase,
    repository: YouTubeRepository,
    playlistId: String,
    songs: List<SongItem>,
    allOccurrences: Boolean = false,
): Result<Unit> =
    playlistMutation {
        if (songs.isEmpty()) return@playlistMutation
        // Shares the lock with adds and PendingPlaylistAdds, so a resend cannot run between reading and deleting a row.
        val changedId =
            playlistAddMutex.withLock {
                val entity =
                    database.dao().findPlaylistEntity(playlistId)
                        ?: database.dao().findPlaylistEntity(playlistId.removePrefix("VL"))
                val remoteId = remotePlaylistId(entity, playlistId)
                if (remoteId == null && entity == null) throw NoSuchElementException()
                if (entity != null) check(entity.isEditable)
                val localId = entity?.id ?: playlistId

                val removeAllLocal = allOccurrences && remoteId == null
                val playlistSongs =
                    if (removeAllLocal) {
                        emptyList()
                    } else if (entity != null || playlistId.startsWith("LP")) {
                        database.dao().playlistSongs(localId).first()
                    } else {
                        database.dao().findPlaylistEntity(playlistId.removePrefix("VL"))?.let {
                            database.dao().playlistSongs(it.id).first()
                        } ?: emptyList()
                    }
                val available = playlistSongs.toMutableList()
                val targets =
                    if (removeAllLocal) {
                        emptyList()
                    } else if (allOccurrences) {
                        songs.flatMap { song -> List(available.count { it.map.songId == song.id }) { song } }
                    } else {
                        songs
                    }

                val matchedPairs =
                    targets.map { song ->
                        val occurrence =
                            if (remoteId == null && song.playlistLocalMappingId != null) {
                                available.firstOrNull { it.map.id == song.playlistLocalMappingId && it.map.songId == song.id }
                            } else if (remoteId != null && song.playlistSetVideoId != null) {
                                available.firstOrNull { it.map.setVideoId == song.playlistSetVideoId }
                            } else {
                                available.firstOrNull { it.map.songId == song.id }
                            }
                        occurrence?.also { available.remove(it) }
                        song to occurrence
                    }

                // A song still waiting to be resent exists only locally.
                val remotePairs = matchedPairs.filter { it.second?.map?.pendingAccountKey == null }
                var removedItemIds = emptySet<String>()
                if (remoteId != null && remotePairs.isNotEmpty()) {
                    check(repository.canManagePlaylists()) { "YouTube Music sign-in is required" }
                    val remoteRemovals =
                        remotePairs.map { (song, matchedOccurrence) ->
                            val setVideoId =
                                song.playlistSetVideoId
                                    ?: matchedOccurrence?.map?.setVideoId
                            checkNotNull(setVideoId) { "Missing playlist item identifier" } to song.id
                        }
                    repository.removePlaylistSongs(remoteId, remoteRemovals).getOrThrow()
                    PlaylistEditLog.recordRemoval(remoteId)
                    removedItemIds = remoteRemovals.mapTo(mutableSetOf()) { it.first }
                }

                storeEdit(appliedOnYouTube = removedItemIds.isNotEmpty()) {
                    val matchedEntities = matchedPairs.mapNotNull { it.second }
                    // A page can have stored the playlist while the request was on its way.
                    val storedId = entity?.id ?: remoteId?.let { database.dao().findPlaylistEntity(it)?.id } ?: localId
                    if (entity != null || matchedEntities.isNotEmpty() || removedItemIds.isNotEmpty()) {
                        val songIds = songs.mapTo(mutableSetOf()) { it.id }
                        val matchedIds = matchedEntities.mapTo(mutableSetOf()) { it.map.id }
                        deletePlaylistOccurrences(
                            database,
                            storedId,
                            select = { allMappings ->
                                if (removeAllLocal) {
                                    // Imports can commit new occurrences without taking playlistAddMutex.
                                    allMappings.mapNotNullTo(mutableSetOf()) { if (it.songId in songIds) it.id else null }
                                } else {
                                    matchedIds + allMappings.withItemIds(removedItemIds)
                                }
                            },
                            remoteSongCount = { current, removed ->
                                if (remoteId != null && removed != targets.size) {
                                    null
                                } else {
                                    current?.let { (it - removed).coerceAtLeast(0) }
                                }
                            },
                        )
                    }
                }
                remoteId ?: localId
            }
        PlaylistChanges.notifyChanged(changedId)
    }

// Removes every occurrence, so a playlist the chooser leaves unchecked no longer contains the song.
suspend fun removeSongFromStoredPlaylist(
    database: MusicDatabase,
    repository: YouTubeRepository,
    playlistId: String,
    song: SongItem,
    // The default read stops at the first page with the song, unless the stored copy shows that more exist.
    readEveryPage: Boolean = false,
    // Whether a playlist that no longer exists on YouTube Music is deleted here too.
    removeUnavailablePlaylist: Boolean = true,
    session: YouTubeRepository.PlaybackTrackingSession = repository.playbackTrackingSession(),
): Result<Unit> =
    playlistMutation {
        val entity = database.dao().findPlaylistEntity(playlistId)
        val remoteId = remotePlaylistId(entity, playlistId)
        if (remoteId == null) {
            // The song may come from another playlist's screen, whose item identifiers would match nothing here.
            val plain = song.copy(playlistLocalMappingId = null, playlistSetVideoId = null)
            removeSongsFromStoredPlaylist(database, repository, checkNotNull(entity).id, listOf(plain), allOccurrences = true).getOrThrow()
            return@playlistMutation
        }
        if (entity != null) check(entity.isEditable)
        check(repository.canManagePlaylists()) { "YouTube Music sign-in is required" }
        val attempt = RemovalAttempt()
        try {
            val firstError =
                removeRemoteOccurrences(database, repository, remoteId, entity, song.id, removeUnavailablePlaylist, session, attempt) {
                    if (readEveryPage) {
                        remotePlaylistItemIds(repository, remoteId, song.id, removeUnavailablePlaylist)
                    } else {
                        cachedRemoteOccurrences(database, repository, remoteId, entity, song.id)
                            ?: loadRemoteOccurrences(repository, remoteId, song.id)
                    }
                }.exceptionOrNull()
            // Any IDs can be stale by the time YouTube applies them, so a failed removal is retried once with IDs read now.
            if (firstError != null) {
                try {
                    removeRemoteOccurrences(database, repository, remoteId, entity, song.id, removeUnavailablePlaylist, session, attempt) {
                        // After an unknown outcome, only a complete read shows which of the sent IDs are left.
                        if (readEveryPage || attempt.unconfirmed != null) {
                            remotePlaylistItemIds(repository, remoteId, song.id, removeUnavailablePlaylist)
                        } else {
                            loadRemoteOccurrences(repository, remoteId, song.id)
                        }
                    }.getOrThrow()
                } catch (_: NoSuchElementException) {
                    // The first attempt found the song, so it is gone now although that attempt reported a failure.
                    PlaylistEditLog.recordRemoval(remoteId)
                } catch (e: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    throw attempt.unconfirmed ?: e
                } catch (e: Exception) {
                    // A failed check must not hide that the first attempt may have worked.
                    throw attempt.unconfirmed ?: e
                }
            }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            // The account changed. Nothing was sent if no attempt got as far as its request.
            throw if (attempt.sentIds.isEmpty()) PlaylistEditNotSentException() else e
        } finally {
            repository.invalidatePlaylistMembership(remoteId)
        }
        PlaylistChanges.notifyChanged(remoteId)
    }

/** Runs the local part of an edit. If it fails after YouTube Music applied its part, repeating the whole edit can be wrong. */
private suspend fun storeEdit(
    appliedOnYouTube: Boolean,
    block: suspend () -> Unit,
) {
    try {
        // YouTube Music has answered, so the stored copy has to follow even if the caller is cancelled now.
        if (appliedOnYouTube) withContext(NonCancellable) { block() } else block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw if (appliedOnYouTube) PlaylistEditUnconfirmedException(e) else e
    }
}

// Keeps a retry on the rows of the first attempt and, if its outcome is unknown, on the item IDs that it sent. Copies that were
// added since belong to a later add and stay. After a refusal the IDs were stale, so the retry reads new ones.
private class RemovalAttempt {
    var storedRows: List<PlaylistSongMap>? = null
    var sentIds = emptySet<String>()
    var unconfirmed: PlaylistEditUnconfirmedException? = null
}

private class RemoteOccurrences(
    val itemIds: List<String>,
    // Whether the IDs cover every occurrence on YouTube, so stored rows without a match are stale.
    val complete: Boolean,
)

private suspend fun storedOccurrences(
    database: MusicDatabase,
    entity: PlaylistEntity?,
    songId: String,
): List<PlaylistSongMap> {
    if (entity == null) return emptyList()
    return database.dao().playlistSongMaps(entity.id, Int.MIN_VALUE).filter { it.songId == songId }
}

// No request: the sheet's membership check already read these pages.
private suspend fun cachedRemoteOccurrences(
    database: MusicDatabase,
    repository: YouTubeRepository,
    remoteId: String,
    entity: PlaylistEntity?,
    songId: String,
): RemoteOccurrences? {
    // A pending add may have reached YouTube after the cached read, so only a fresh read can tell.
    if (storedOccurrences(database, entity, songId).any { it.pendingAccountKey != null }) return null
    // A read without the playlist header proves nothing, so the fresh read decides.
    val membership = repository.cachedPlaylistMembership(remoteId)?.takeIf { it.online } ?: return null
    membership.itemIds[songId]?.let { return RemoteOccurrences(it, membership.complete) }
    // The stored copy can lag YouTube or another device, so it is used only when it matches a complete read.
    if (!membership.complete || entity == null) return null
    val stored = database.dao().playlistSongMaps(entity.id, Int.MIN_VALUE).filter { it.songId == songId && it.pendingAccountKey == null }
    val itemIds = stored.mapNotNull { it.setVideoId }
    return RemoteOccurrences(itemIds, complete = true).takeIf {
        itemIds.size == stored.size && itemIds.size == (membership.counts[songId] ?: 0)
    }
}

private suspend fun loadRemoteOccurrences(
    repository: YouTubeRepository,
    remoteId: String,
    songId: String,
): RemoteOccurrences {
    // A fresh entry may lack the IDs, and the lookup would return it unchanged.
    repository.invalidatePlaylistMembership(remoteId)
    val membership = repository.onlinePlaylistMembership(remoteId, songId)
    // Without the playlist header the read may be an alert page, which lists no songs whether or not the song is there.
    check(membership.online) { "Playlist is unavailable" }
    if (songId !in membership.ids) return RemoteOccurrences(emptyList(), membership.complete)
    membership.itemIds[songId]?.let { return RemoteOccurrences(it, membership.complete) }
    return remotePlaylistItemIds(repository, remoteId, songId)
}

private suspend fun removeRemoteOccurrences(
    database: MusicDatabase,
    repository: YouTubeRepository,
    remoteId: String,
    entity: PlaylistEntity?,
    songId: String,
    removeUnavailablePlaylist: Boolean,
    session: YouTubeRepository.PlaybackTrackingSession,
    attempt: RemovalAttempt,
    read: suspend () -> RemoteOccurrences,
): Result<Unit> {
    repository.checkPlaylistSession(session)
    // Taken before YouTube is read: a row a save commits later may be missing from the read, yet it exists on YouTube.
    // An add that another account has queued is not this account's to remove.
    val accountKey = repository.playbackReportingAccountKey(session)

    suspend fun ownOccurrences(): List<PlaylistSongMap> =
        storedOccurrences(database, entity, songId).filter { it.pendingAccountKey == null || it.pendingAccountKey == accountKey }
    val known = attempt.storedRows ?: ownOccurrences().also { attempt.storedRows = it }
    val knownIds = known.mapTo(mutableSetOf()) { it.id }
    val pendingIds = known.filter { it.pendingAccountKey != null }.mapTo(mutableSetOf()) { it.id }
    val occurrences =
        read().let { partial ->
            // Duplicates are rare and adds already prompt for them, so every page is read only when the stored copy has more
            // sent rows than the read found.
            val missing = known.count { it.pendingAccountKey == null } > partial.itemIds.size
            if (missing && !partial.complete) {
                remotePlaylistItemIds(repository, remoteId, songId, removeUnavailablePlaylist)
            } else {
                partial
            }
        }
    return playlistAddMutex.withLock {
        // Re-read, since an add or resend may have committed rows while YouTube was read.
        val stored = ownOccurrences()
        val earlier = stored.filter { it.id in knownIds }
        // A resend may have sent one of these after YouTube was read, possibly without an item ID, so the read can't vouch for it.
        val resent = earlier.filter { it.id in pendingIds && it.pendingAccountKey == null }.mapTo(mutableSetOf()) { it.id }
        val itemIds = occurrences.itemIds.toSet()
        // An add or resend can store no item ID, so such rows stand in for removed IDs that match no stored row: resent rows
        // first, since they may be what YouTube just listed, then the other earlier rows.
        val unmatched = itemIds.count { id -> stored.none { it.setVideoId == id } }
        val withoutId =
            (earlier.filter { it.id in resent } + earlier.filter { it.id !in resent && it.pendingAccountKey == null })
                .filter { it.setVideoId == null }
                .take(unmatched)
        // Adds still waiting to be resent are removed here as well as on YouTube, since a resend that timed out may have arrived.
        // Pending rows saved after the snapshot belong to a later add and stay. Resent rows go only by their item ID or as stand-ins.
        val gone =
            stored
                .filter {
                    (it.pendingAccountKey != null && it.id in knownIds) ||
                        it.setVideoId in itemIds ||
                        (occurrences.complete && it.id in knownIds && it.id !in resent)
                }.plus(withoutId)
                .mapTo(mutableSetOf()) { it.id }
        // Earlier rows left over, resent ones included, may or may not still exist on YouTube, so the count is unknown.
        // The same holds after an attempt without an answer, since a refresh can have stored its result already.
        val countKnown = earlier.all { it.id in gone } && attempt.unconfirmed == null
        // The read used the current session, and pending rows go without a request that would check it.
        repository.checkPlaylistSession(session)
        // Without an answer to the first attempt, a complete read that finds none of its IDs shows that it worked.
        val appliedBefore = itemIds.isEmpty() && attempt.unconfirmed != null
        if (itemIds.isEmpty() && gone.isEmpty()) {
            check(resent.isEmpty()) { "The song was added to YouTube Music during the removal" }
            if (!appliedBefore) throw NoSuchElementException("Song is not in the playlist")
        }
        if (itemIds.isNotEmpty()) {
            attempt.unconfirmed?.let { if (!attempt.sentIds.containsAll(itemIds)) throw it }
            attempt.sentIds += itemIds
            val error =
                repository
                    .removePlaylistSongs(remoteId, itemIds.map { it to songId }, removeUnavailablePlaylist, session)
                    .exceptionOrNull()
            if (error is PlaylistEditUnconfirmedException) attempt.unconfirmed = error
            if (error != null && error !is PlaylistEditUnconfirmedException) attempt.sentIds = emptySet()
            if (error != null) return@withLock Result.failure(error)
        }
        PlaylistEditLog.recordRemoval(remoteId)
        storeEdit(appliedOnYouTube = itemIds.isNotEmpty() || appliedBefore) {
            // A page can have stored the playlist while the request was on its way.
            val playlist = entity ?: database.dao().findPlaylistEntity(remoteId)
            if (playlist != null) {
                deletePlaylistOccurrences(
                    database,
                    playlist.id,
                    select = { gone + it.withItemIds(itemIds + attempt.sentIds) },
                    // Adding a pending row raised the count, so removing one lowers it.
                    // YouTube can also hold copies that were never stored.
                    remoteSongCount = { current, removed ->
                        if (countKnown) current?.let { (it - maxOf(itemIds.size, removed)).coerceAtLeast(0) } else null
                    },
                )
            }
        }
        Result.success(Unit)
    }
}

// Reads every page, so a song past the first page or added more than once is still found.
private suspend fun remotePlaylistItemIds(
    repository: YouTubeRepository,
    remoteId: String,
    songId: String,
    removeUnavailablePlaylist: Boolean = true,
): RemoteOccurrences {
    val initial =
        repository.getPlaylistPageData(
            remoteId,
            applyContentFilters = false,
            removeUnavailablePlaylistOnNotFound = removeUnavailablePlaylist,
        )
    check(!initial.isOffline) { "Playlist is only available offline" }
    check(initial.hasPlaylistHeader) { "Playlist is unavailable" }
    val ids = mutableListOf<String?>()
    repository.playlistPages(initial, applyContentFilters = false).collect { page ->
        page.songs.filter { it.id == songId }.mapTo(ids) { it.playlistSetVideoId }
    }
    check(null !in ids) { "Playlist occurrence has no item identifier" }
    return RemoteOccurrences(ids.filterNotNull().distinct(), complete = true)
}

// A page can be stored while the removal request is on its way. Its rows are new, but the item IDs are the removed ones.
private fun List<PlaylistSongMap>.withItemIds(itemIds: Set<String>): Set<Int> =
    filter { it.setVideoId in itemIds }.mapTo(mutableSetOf()) { it.id }

private suspend fun deletePlaylistOccurrences(
    database: MusicDatabase,
    playlistId: String,
    select: (List<PlaylistSongMap>) -> Set<Int>,
    remoteSongCount: (current: Int?, removed: Int) -> Int?,
) {
    database.withDatabaseTransaction {
        val dao = database.dao()
        val currentEntity = dao.findPlaylistEntity(playlistId) ?: return@withDatabaseTransaction
        val allMappings = dao.playlistSongMaps(playlistId, Int.MIN_VALUE)
        val occurrenceIds = select(allMappings)
        val currentMappings = allMappings.filter { it.id in occurrenceIds }
        dao.deletePlaylistMappings(playlistId, currentMappings.map { it.id })
        var removedBefore = 0
        var minimumPosition = Int.MIN_VALUE
        allMappings.groupBy { it.position }.values.forEach { atPosition ->
            atPosition.filterNot { it.id in occurrenceIds }.forEach { mapping ->
                val position = maxOf(mapping.position - removedBefore, minimumPosition)
                if (position != mapping.position) dao.updatePlaylistMappingPosition(mapping.id, position)
            }
            val removedAtPosition = atPosition.count { it.id in occurrenceIds }
            if (removedAtPosition > 0) {
                minimumPosition = maxOf(minimumPosition, atPosition.first().position - removedBefore)
                removedBefore += removedAtPosition
            }
        }
        dao.update(
            currentEntity.copy(
                remoteSongCount = remoteSongCount(currentEntity.remoteSongCount, currentMappings.size),
                lastUpdateTime = Clock.System.now().toLocalDateTime(TimeZone.UTC),
            ),
        )
    }
}

suspend fun moveSongInLocalPlaylist(
    database: MusicDatabase,
    playlistId: String,
    mappingId: Int,
    successorMappingId: Int?,
): Result<Unit> =
    playlistMutation {
        playlistAddMutex.withLock {
            database.withDatabaseTransaction {
                val dao = database.dao()
                val entity = checkNotNull(dao.findPlaylistEntity(playlistId))
                check(remotePlaylistId(entity, playlistId) == null && entity.isEditable)
                dao.moveMappingBefore(entity.id, mappingId, successorMappingId)
                dao.update(entity.copy(lastUpdateTime = Clock.System.now().toLocalDateTime(TimeZone.UTC)))
            }
        }
    }

suspend fun moveSongInStoredPlaylist(
    database: MusicDatabase,
    repository: YouTubeRepository,
    playlistId: String,
    mappingId: Int,
    successorMappingId: Int?,
): Result<Unit> =
    playlistMutation {
        playlistAddMutex.withLock {
            val dao = database.dao()
            val entity = checkNotNull(dao.findPlaylistEntity(playlistId))
            check(entity.isEditable)
            val mappings = dao.playlistSongMaps(entity.id, Int.MIN_VALUE)
            val moving = checkNotNull(mappings.firstOrNull { it.id == mappingId })
            val successor = successorMappingId?.let { id -> checkNotNull(mappings.firstOrNull { it.id == id }) }
            require(successor?.id != moving.id)
            val remoteId = remotePlaylistId(entity, playlistId)
            if (remoteId != null) {
                check(repository.canManagePlaylists())
                repository
                    .movePlaylistSong(
                        remoteId,
                        checkNotNull(moving.setVideoId),
                        successor?.let { checkNotNull(it.setVideoId) },
                    ).getOrThrow()
            }
            database.withDatabaseTransaction {
                val currentEntity = checkNotNull(dao.findPlaylistEntity(entity.id))
                dao.moveMappingBefore(entity.id, moving.id, successor?.id)
                dao.update(currentEntity.copy(lastUpdateTime = Clock.System.now().toLocalDateTime(TimeZone.UTC)))
            }
        }
    }

suspend fun removeSongFromLocalPlaylist(
    database: MusicDatabase,
    mapping: PlaylistSongMap,
): Result<Unit> =
    playlistMutation {
        database.withDatabaseTransaction {
            val dao = database.dao()
            val entity = checkNotNull(dao.findPlaylistEntity(mapping.playlistId))
            check(entity.browseId == null && entity.isEditable)
            val current =
                dao.playlistSongMaps(mapping.songId).firstOrNull {
                    it.id == mapping.id && it.playlistId == entity.id
                } ?: return@withDatabaseTransaction
            dao.delete(current)
            dao.decrementPositionsAfter(entity.id, current.position)
            dao.update(
                entity.copy(
                    remoteSongCount = dao.playlistSongMaps(entity.id, 0).size,
                    lastUpdateTime = Clock.System.now().toLocalDateTime(TimeZone.UTC),
                ),
            )
        }
    }

suspend fun moveSongInLocalPlaylist(
    database: MusicDatabase,
    playlistId: String,
    fromMappingId: Int,
    toMappingId: Int,
): Result<Unit> =
    playlistMutation {
        database.withDatabaseTransaction {
            val dao = database.dao()
            val playlist = checkNotNull(dao.findPlaylistEntity(playlistId))
            check(playlist.browseId == null && playlist.isEditable)
            dao.moveMapping(playlist.id, fromMappingId, toMappingId)
        }
    }

// Overlapping edits must reach YouTube Music and the database in the same order.
private val playlistDetailsMutex = Mutex()

suspend fun updateStoredPlaylist(
    database: MusicDatabase,
    repository: YouTubeRepository,
    id: String,
    currentName: String,
    currentDescription: String?,
    name: String,
    description: String,
    // For a caller whose current name can be older than the one on YouTube Music.
    alwaysSendName: Boolean = false,
    // Whether a playlist that no longer exists on YouTube Music is deleted here too.
    removeUnavailablePlaylist: Boolean = true,
    session: YouTubeRepository.PlaybackTrackingSession = repository.playbackTrackingSession(),
): Result<Unit> =
    playlistMutation {
        playlistDetailsMutex.withLock {
            val entity = database.dao().findPlaylistEntity(id)
            val remoteId = remotePlaylistId(entity, id)
            val normalizedName = name.trim()
            val normalizedDescription = description.trim()
            val nameChanged = alwaysSendName || normalizedName != currentName.trim()
            val descriptionChanged = normalizedDescription != currentDescription.orEmpty().trim()
            if (remoteId == null && entity == null) throw NoSuchElementException()
            // A sync can store the playlist while a request is on its way, so the row is looked up again for every write.
            val storedId = entity?.id ?: remoteId ?: id
            if (remoteId != null) {
                if (nameChanged) {
                    repository.renamePlaylist(remoteId, normalizedName, removeUnavailablePlaylist, session).getOrThrow()
                    PlaylistEditLog.recordRename(remoteId, normalizedName)
                    storeEdit(appliedOnYouTube = true) { updateLocalPlaylist(database, storedId) { it.copy(name = normalizedName) } }
                }
                if (descriptionChanged) {
                    val result = repository.setPlaylistDescription(remoteId, normalizedDescription, session)
                    val error = result.exceptionOrNull()
                    if (error != null && nameChanged) {
                        PlaylistChanges.notifyChanged(remoteId)
                        throw PlaylistPartiallyUpdatedException(normalizedName, error)
                    }
                    result.getOrThrow()
                }
            }
            // Callers may not know the stored values, and a refresh can store newer ones during the requests, so only what was
            // edited is written. The name of a synced playlist was already stored after its rename.
            storeEdit(appliedOnYouTube = remoteId != null) {
                updateLocalPlaylist(database, storedId) { current ->
                    current.copy(
                        name = if (nameChanged && remoteId == null) normalizedName else current.name,
                        description = if (descriptionChanged) normalizedDescription.ifEmpty { null } else current.description,
                    )
                }
            }
            PlaylistChanges.notifyChanged(remoteId ?: entity?.id ?: id)
        }
    }

/** Library lists carry no description for a playlist that was never opened, so this asks YouTube Music for it. */
suspend fun loadPlaylistDescription(
    database: MusicDatabase,
    repository: YouTubeRepository,
    playlist: PlaylistItem,
): String? {
    val entity = database.dao().findPlaylistEntity(playlist.id)
    entity?.description?.let { return it }
    val remoteId = remotePlaylistId(entity, playlist.id) ?: return null
    val page = repository.getPlaylistPageData(remoteId, applyContentFilters = false, removeUnavailablePlaylistOnNotFound = false)
    // Without a header the description is unknown, not empty.
    check(!page.isOffline && page.hasPlaylistHeader) { "Playlist description is unavailable" }
    return (page.sections["header"]?.firstOrNull() as? PlaylistItem)?.description
}

suspend fun setStoredPlaylistCover(
    database: MusicDatabase,
    id: String,
    coverUrl: String,
    playlist: PlaylistItem? = null,
): Result<Unit> =
    playlistMutation {
        val normalized = coverUrl.trim()
        require(normalized.isNotEmpty()) { "Playlist cover must not be empty" }
        val entity =
            database.withDatabaseTransaction {
                val current =
                    database.dao().findPlaylistEntity(id)
                        ?: unsavedRemotePlaylistEntity(id, playlist)
                current
                    .copy(
                        customThumbnailUrl = normalized,
                        lastUpdateTime = Clock.System.now().toLocalDateTime(TimeZone.UTC),
                    ).also { database.dao().upsert(it) }
            }
        PlaylistChanges.notifyChanged(remotePlaylistId(entity, id) ?: entity.id)
    }

suspend fun uploadStoredPlaylistCover(
    database: MusicDatabase,
    repository: YouTubeRepository,
    id: String,
    image: ByteArray,
    playlist: PlaylistItem? = null,
): Result<String?> =
    playlistMutation {
        require(image.isNotEmpty()) { "Playlist cover image must not be empty" }
        val entity = database.dao().findPlaylistEntity(id) ?: unsavedRemotePlaylistEntity(id, playlist)
        val isEditable = playlist?.canEdit ?: entity.isEditable
        check(isEditable) { "Playlist cover cannot be uploaded to a read-only playlist" }
        val remoteId = remotePlaylistId(entity, id) ?: throw IllegalStateException("Playlist is not synced")
        val remoteThumbnail = repository.setPlaylistThumbnail(remoteId, image).getOrThrow()
        val effective = remoteThumbnail?.takeIf { it.isNotBlank() }
        database.withDatabaseTransaction {
            val current = database.dao().findPlaylistEntity(entity.id) ?: entity
            database.dao().upsert(
                current.copy(
                    customThumbnailUrl = effective,
                    thumbnailUrl = effective ?: current.thumbnailUrl,
                    isEditable = isEditable,
                    lastUpdateTime = Clock.System.now().toLocalDateTime(TimeZone.UTC),
                ),
            )
        }
        PlaylistChanges.notifyChanged(remoteId)
        effective
    }

private fun unsavedRemotePlaylistEntity(
    id: String,
    playlist: PlaylistItem?,
): PlaylistEntity =
    playlist?.takeUnless { it.isLocal }?.let {
        PlaylistEntity(
            id = id,
            name = it.title,
            browseId = id.removePrefix("VL"),
            thumbnailUrl = it.thumbnail,
            isEditable = it.isEditable,
            description = it.description,
            bookmarkedAt = null,
        )
    } ?: throw NoSuchElementException()

suspend fun removeStoredPlaylistCover(
    database: MusicDatabase,
    repository: YouTubeRepository,
    id: String,
    playlist: PlaylistItem? = null,
    removeFromYouTube: Boolean = true,
): Result<String?> =
    playlistMutation {
        val stored = database.dao().findPlaylistEntity(id)
        val entity = stored ?: unsavedRemotePlaylistEntity(id, playlist)
        val isEditable = playlist?.canEdit ?: entity.isEditable
        val remoteId = remotePlaylistId(entity, id)
        val removeRemoteCover = removeFromYouTube && remoteId != null
        val remoteFallback =
            if (removeRemoteCover) {
                check(isEditable) { "A read-only playlist cover cannot be removed from YouTube Music" }
                repository.removePlaylistThumbnail(remoteId).getOrThrow()?.takeIf { it.isNotBlank() }
            } else {
                null
            }
        // Upload can store the same custom image in both thumbnail fields.
        val removedCover = entity.customThumbnailUrl.takeIf { removeRemoteCover }
        val fallback =
            database.withDatabaseTransaction {
                val current =
                    database.dao().findPlaylistEntity(entity.id) ?: entity.takeIf { stored == null } ?: throw NoSuchElementException()
                val thumbnail = remoteFallback ?: current.thumbnailUrl.takeUnless { it == removedCover }
                database.dao().upsert(
                    current.copy(
                        customThumbnailUrl = null,
                        thumbnailUrl = thumbnail,
                        isEditable = isEditable,
                        lastUpdateTime = Clock.System.now().toLocalDateTime(TimeZone.UTC),
                    ),
                )
                thumbnail
            }
        PlaylistChanges.notifyChanged(remoteId ?: entity.id)
        fallback
    }

suspend fun deleteStoredPlaylist(
    database: MusicDatabase,
    repository: YouTubeRepository,
    id: String,
    // Otherwise a playlist that cannot be deleted is removed from the library instead.
    ownedOnly: Boolean = false,
    session: YouTubeRepository.PlaybackTrackingSession = repository.playbackTrackingSession(),
): Result<Unit> =
    playlistMutation {
        val entity = database.dao().findPlaylistEntity(id)
        val remoteId = remotePlaylistId(entity, id)
        if (remoteId == null && entity == null) throw NoSuchElementException()
        val canManageRemote = remoteId != null && repository.canManagePlaylists()
        check(remoteId == null || canManageRemote || entity?.isEditable != true) {
            "Authentication is required to delete an owned YouTube playlist"
        }
        if (remoteId != null && canManageRemote) {
            repository.deletePlaylist(remoteId, ownedOnly, session).getOrThrow()
            PlaylistEditLog.recordRemoval(remoteId)
        }
        val mixId = entity?.browseId ?: entity?.id ?: id
        storeEdit(appliedOnYouTube = remoteId != null && canManageRemote) {
            database.withDatabaseTransaction {
                if (remoteId != null && canManageRemote) {
                    LibraryDeletionTracker.trackDeletedPlaylist(id)
                    LibraryDeletionTracker.trackDeletedPlaylist(remoteId)
                }
                if (entity != null) {
                    database.dao().clearPlaylist(entity.id)
                    database.dao().delete(entity)
                }
                val normalizedId = id.removePrefix("VL")
                database.dao().clearPlaylist(id)
                database.dao().clearPlaylist(normalizedId)
                database.dao().deletePlaylistById(normalizedId)
                database.dao().deletePlaylistById(id)
                database.dao().deletePlaylistById("VL$normalizedId")
                // A successful remote removal can also mean an unlike or a missing playlist.
                if (remoteId == null) database.dao().deleteMixingTransitions(mixingPlaylistKey(mixId))
            }
            if (MixedPlaylists.isMixed(mixId)) {
                // Serialize the read-modify-write with playlist menu toggles after deletion commits.
                withContext(NonCancellable + Dispatchers.Main.immediate) { MixedPlaylists.setMixed(mixId, false) }
            }
        }
    }

internal fun remotePlaylistId(
    entity: PlaylistEntity?,
    requestedId: String,
): String? =
    when {
        entity != null && (entity.isLocal || entity.browseId == null) -> null
        entity == null && requestedId.startsWith("LP") -> null
        else -> (entity?.browseId ?: requestedId).removePrefix("VL")
    }

private suspend fun updateLocalPlaylist(
    database: MusicDatabase,
    id: String,
    edit: (PlaylistEntity) -> PlaylistEntity,
) {
    database.withDatabaseTransaction {
        val current = database.dao().findPlaylistEntity(id) ?: return@withDatabaseTransaction
        val edited = edit(current)
        database.dao().update(edited.copy(lastUpdateTime = Clock.System.now().toLocalDateTime(TimeZone.UTC)))
        // A pin has the YouTube ID, while a synced playlist can have an ID of its own.
        setOfNotNull(current.id, current.browseId).forEach { database.speedDialDao().updatePlaylistTitle(it, edited.name) }
    }
}

// shortcut: Serialize membership checks and additions; use per-playlist locks if imports need parallelism.
internal val playlistAddMutex = Mutex()

internal suspend fun appendPlaylistSongs(
    database: MusicDatabase,
    playlistId: String,
    songs: List<SongItem>,
    pendingAccountKey: String?,
    setVideoIds: List<String?> = emptyList(),
) {
    database.withDatabaseTransaction {
        val dao = database.dao()
        val entity = checkNotNull(dao.findPlaylistEntity(playlistId))
        check(entity.isEditable)
        var position = dao.nextPlaylistPosition(entity.id)
        val count = entity.remoteSongCount ?: dao.localPlaylistSongCount(entity.id)
        dao.upsertHistorySongs(songs)
        songs.forEachIndexed { index, song ->
            dao.insert(
                PlaylistSongMap(
                    playlistId = entity.id,
                    songId = song.id,
                    position = position++,
                    setVideoId = setVideoIds.getOrNull(index),
                    pendingAccountKey = pendingAccountKey,
                ),
            )
        }
        dao.update(
            entity.copy(
                remoteSongCount = count + songs.size,
                lastUpdateTime = Clock.System.now().toLocalDateTime(TimeZone.UTC),
            ),
        )
    }
}

suspend fun addSongToStoredPlaylist(
    database: MusicDatabase,
    repository: YouTubeRepository,
    playlistId: String,
    song: SongItem,
    allowDuplicate: Boolean = false,
): Result<Unit> =
    playlistMutation {
        val session = repository.playbackTrackingSession()
        playlistAddMutex.withLock {
            val entity =
                database.dao().findPlaylistEntity(playlistId)
                    ?: database.dao().findPlaylistEntity(playlistId.removePrefix("VL"))
            val remoteId = remotePlaylistId(entity, playlistId)
            checkNotNull(entity)
            check(entity.isEditable)
            val targetLocalId = entity.id
            check(remoteId == null || repository.canManagePlaylists())
            if (!allowDuplicate && database.dao().checkInPlaylist(targetLocalId, song.id) > 0) {
                throw PlaylistSongAlreadyPresentException()
            }
            if (remoteId != null) repository.checkPlaylistSession(session)
            // Offline, a non-duplicate add is only stored, and PendingPlaylistAdds sends it once the network returns. It has not
            // reached YouTube before then, so removing it stays local. The key comes from the InnerTube session the resend checks.
            val pendingAccountKey =
                repository.playbackReportingAccountKey(session)?.takeIf {
                    remoteId != null && !allowDuplicate && !PlaybackNetworkStateStore.current.connected
                }
            val setVideoId =
                if (remoteId != null && pendingAccountKey == null) {
                    repository.addToPlaylistLocked(remoteId, song.id, allowDuplicate, notifyChange = false, session = session).getOrThrow()
                } else {
                    null
                }

            // Storing YouTube's item ID keeps the row complete, so no refetch replaces it with a browse page that lags the edit.
            appendPlaylistSongs(database, targetLocalId, listOf(song), pendingAccountKey, listOf(setVideoId))
            PlaylistChanges.notifyChanged(remoteId ?: targetLocalId)
        }
    }

suspend fun createStoredPlaylist(
    database: MusicDatabase,
    repository: YouTubeRepository,
    name: String,
): Result<String> =
    playlistMutation {
        val normalizedName = name.trim()
        require(normalizedName.isNotEmpty())
        if (!repository.canManagePlaylists()) {
            return@playlistMutation createStoredLocalPlaylist(database, normalizedName).getOrThrow().id
        }
        val playlistId = repository.createPlaylist(normalizedName).getOrThrow()
        val now = Clock.System.now().toLocalDateTime(TimeZone.UTC)
        database.dao().insert(
            PlaylistEntity(
                name = normalizedName,
                browseId = playlistId.removePrefix("VL"),
                createdAt = now,
                lastUpdateTime = now,
                bookmarkedAt = now,
                isEditable = true,
                isAutoSync = true,
            ),
        )
        playlistId
    }

suspend fun createStoredLocalPlaylist(
    database: MusicDatabase,
    name: String,
): Result<PlaylistEntity> =
    playlistMutation {
        val normalizedName = name.trim()
        require(normalizedName.isNotEmpty())
        val entity = PlaylistEntity(name = normalizedName, isLocal = true)
        database.dao().insert(entity)
        entity
    }

internal suspend fun <T> playlistMutation(block: suspend () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Result.failure(error)
    }
