package com.metrolist.shared.db

import com.metrolist.innertubex.InnerTube
import com.metrolist.shared.api.PlaylistPage
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.auth.YouTubeSyncState
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.db.entities.PlaylistSongMap
import com.metrolist.shared.db.entities.toPlaylistItem
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.canEdit
import com.metrolist.shared.model.isEditablePlaylistId
import com.metrolist.shared.model.isSyncablePlaylistId
import com.metrolist.shared.model.parseDisplayCount
import com.metrolist.shared.playlist.LibraryDeletionTracker
import com.metrolist.shared.playlist.PlaylistChanges
import com.metrolist.shared.playlist.PlaylistEditLog
import com.metrolist.shared.youtube.logging.YtLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

suspend fun MusicDatabase.preserveKnownPlaylistEditability(
    items: List<YTItem>,
    unresolvedPlaylistEditabilityIds: Set<String>,
): List<YTItem> {
    if (unresolvedPlaylistEditabilityIds.isEmpty()) return items
    val dao = dao()
    return items.map { item ->
        if (
            item is PlaylistItem &&
            item.id in unresolvedPlaylistEditabilityIds &&
            item.id.isEditablePlaylistId() &&
            dao.findPlaylistEntity(item.id)?.isEditable == true
        ) {
            item.copy(isEditable = true)
        } else {
            item
        }
    }
}

suspend fun MusicDatabase.syncRemotePlaylists(
    remotePlaylists: Iterable<PlaylistItem>,
    preserveBookmarkKeys: Set<String> = emptySet(),
    readStarted: TimeSource.Monotonic.ValueTimeMark = TimeSource.Monotonic.markNow(),
) = withDatabaseTransaction {
    val dao = dao()
    val now = Clock.System.now().toLocalDateTime(TimeZone.UTC)
    remotePlaylists.forEach { item ->
        if (LibraryDeletionTracker.isDeleted(item)) return@forEach
        val existingPlaylists = dao.findRemotePlaylistEntities(item.id)
        // Read inside the transaction, so a rename that finishes meanwhile is stored after this one or is known here.
        val name = PlaylistEditLog.currentName(item.id, item.title, readStarted)
        for (existing in existingPlaylists.ifEmpty { listOf(null) }) {
            val bookmark =
                if ("playlist:${item.id.removePrefix("VL")}" in
                    preserveBookmarkKeys
                ) {
                    existing?.bookmarkedAt
                } else {
                    existing?.bookmarkedAt ?: now
                }
            dao.upsert(
                existing?.copy(
                    name = name,
                    browseId = item.id.removePrefix("VL"),
                    thumbnailUrl = item.thumbnail ?: existing.thumbnailUrl,
                    remoteSongCount = parseDisplayCount(item.songCount) ?: existing.remoteSongCount,
                    playEndpointParams = item.playEndpointParams ?: existing.playEndpointParams,
                    radioEndpointParams = item.radioEndpointParams ?: existing.radioEndpointParams,
                    isEditable = item.canEdit,
                    description = item.description ?: existing.description,
                    bookmarkedAt = bookmark,
                ) ?: PlaylistEntity(
                    name = name,
                    browseId = item.id.removePrefix("VL"),
                    thumbnailUrl = item.thumbnail,
                    remoteSongCount = parseDisplayCount(item.songCount),
                    playEndpointParams = item.playEndpointParams,
                    radioEndpointParams = item.radioEndpointParams,
                    isEditable = item.canEdit,
                    description = item.description,
                    bookmarkedAt = bookmark,
                ),
            )
        }
    }
}

suspend fun MusicDatabase.cacheRemotePlaylist(
    requestedId: String,
    playlist: PlaylistItem,
    songs: List<SongItem>,
    readStarted: TimeSource.Monotonic.ValueTimeMark = TimeSource.Monotonic.markNow(),
) = withDatabaseTransaction {
    val name = PlaylistEditLog.currentName(playlist.id, playlist.title, readStarted)
    val dao = dao()
    if (LibraryDeletionTracker.isDeleted(playlist) || LibraryDeletionTracker.isDeleted("playlist:${requestedId.removePrefix("VL")}")) {
        return@withDatabaseTransaction false
    }
    val existing = dao.findPlaylistEntity(requestedId)
    if (existing != null && existing.browseId == null) return@withDatabaseTransaction false
    // The stored songs are newer than this page, which would bring a removed song back.
    if (PlaylistEditLog.hasRemovalSince(existing?.browseId ?: requestedId, readStarted)) {
        return@withDatabaseTransaction false
    }
    val entity =
        (existing ?: PlaylistEntity(id = requestedId, name = name, bookmarkedAt = null)).copy(
            name = name,
            browseId = (existing?.browseId ?: requestedId).removePrefix("VL"),
            thumbnailUrl = playlist.thumbnail.takeUnless { it == playlist.customThumbnail } ?: existing?.thumbnailUrl,
            isEditable = playlist.canEdit,
            remoteSongCount = songs.size,
            description = playlist.description,
            playEndpointParams = playlist.playEndpointParams,
            radioEndpointParams = playlist.radioEndpointParams,
            remoteHeader = playlist.copy(title = name),
            lastUpdateTime = Clock.System.now().toLocalDateTime(TimeZone.UTC),
            isAutoSync = true,
        )
    dao.upsert(entity)
    val existingMappings =
        dao
            .playlistSongs(entity.id)
            .first()
            .map { it.map }
            .toMutableList()
    dao.clearPlaylist(entity.id)
    val existingById = existingMappings.associateBy { it.id }
    val existingBySetVideoId = existingMappings.mapNotNull { m -> m.setVideoId?.let { it to m } }.toMap()
    val matches = mutableMapOf<Int, PlaylistSongMap>()
    val claimed = mutableSetOf<Int>()
    songs.forEachIndexed { index, song ->
        val mapping =
            song.playlistLocalMappingId?.let { id -> existingById[id] }
                ?: song.playlistSetVideoId?.let { token -> existingBySetVideoId[token] }
        if (mapping != null && claimed.add(mapping.id)) matches[index] = mapping
    }
    val unmatchedBySongId = existingMappings.filterNot { it.id in claimed }.groupBy { it.songId }
    songs.indices.filterNot(matches::containsKey).groupBy { songs[it].id }.forEach { (songId, indices) ->
        val old = unmatchedBySongId[songId].orEmpty()
        if (indices.size == old.size) {
            indices.zip(old).forEach { (index, mapping) ->
                val token = songs[index].playlistSetVideoId
                if (token == null || mapping.setVideoId == null || token == mapping.setVideoId) matches[index] = mapping
            }
        }
    }
    dao.upsertHistorySongs(songs)
    songs.forEachIndexed { index, song ->
        val existingMapping = matches[index]
        dao.insert(
            PlaylistSongMap(
                id = existingMapping?.id ?: 0,
                playlistId = entity.id,
                songId = song.id,
                position = index,
                setVideoId = song.playlistSetVideoId,
            ),
        )
    }
    // Adds still waiting to be resent stay listed after the snapshot unless it already contains them.
    val listed = songs.mapTo(HashSet()) { it.id }
    val pending = existingMappings.filter { it.pendingAccountKey != null && it.songId !in listed }
    pending.forEachIndexed { index, mapping -> dao.insert(mapping.copy(position = songs.size + index)) }
    if (pending.isNotEmpty()) dao.update(entity.copy(remoteSongCount = songs.size + pending.size))
    true
}

private val playlistMembershipRefreshAge = 5.minutes
private const val MAX_CACHED_PLAYLIST_REFRESHES = 3

internal enum class MembershipRepairResult { REPAIRED, SKIPPED, FAILED }

internal class CachedPlaylistMembershipAttempts {
    val mutex = Mutex()
    private var session: InnerTube.SessionSnapshot? = null
    private val attempted = linkedSetOf<String>()
    private val failed = mutableSetOf<String>()

    val hasUnresolvedFailures: Boolean get() = failed.isNotEmpty()

    fun ordered(
        currentSession: InnerTube.SessionSnapshot,
        candidates: List<PlaylistEntity>,
    ): List<PlaylistEntity> {
        if (session != currentSession) {
            session = currentSession
            attempted.clear()
            failed.clear()
        }
        attempted.retainAll(candidates.mapTo(mutableSetOf()) { it.id })
        val order = attempted.withIndex().associate { it.value to it.index }
        return candidates.sortedWith(compareBy<PlaylistEntity> { order[it.id] ?: -1 }.thenBy { it.lastUpdateTime })
    }

    fun record(
        id: String,
        result: MembershipRepairResult,
    ) {
        attempted.remove(id)
        attempted.add(id)
        when (result) {
            MembershipRepairResult.REPAIRED -> failed.remove(id)
            MembershipRepairResult.FAILED -> failed.add(id)
            MembershipRepairResult.SKIPPED -> Unit
        }
    }

    fun isUnresolved(id: String): Boolean = id in failed

    fun unresolvedIds(): Set<String> = failed.toSet()

    fun forget(id: String) {
        attempted.remove(id)
        failed.remove(id)
    }
}

internal suspend fun MusicDatabase.repairRemotePlaylistMembership(
    repository: YouTubeRepository,
    playlists: List<PlaylistItem>,
    currentRemotePlaylistIds: Set<String> = emptySet(),
    remotePlaylistIdsComplete: Boolean = false,
    retryCurrentSession: (suspend () -> Unit)? = null,
    isCurrent: () -> Boolean,
) {
    val dao = dao()
    val session = repository.sessionSnapshot()
    val cached = mutableListOf<PlaylistEntity>()
    val repairedUrgent = mutableSetOf<String>()
    val failedUrgent = mutableSetOf<String>()

    suspend fun refreshMembership(entity: PlaylistEntity): MembershipRepairResult {
        val browseId = entity.browseId ?: return MembershipRepairResult.SKIPPED
        val readStarted = TimeSource.Monotonic.markNow()
        return try {
            val firstPage =
                repository.getPlaylistPageData(
                    browseId,
                    applyContentFilters = false,
                    removeUnavailablePlaylistOnNotFound = false,
                )
            val page = repository.completePlaylistPage(firstPage, applyContentFilters = false)
            if (!isCurrent()) return MembershipRepairResult.SKIPPED
            // An unavailable page can still parse into a header, and caching it would wipe the saved songs.
            if (page.isOffline || !page.hasPlaylistHeader) return MembershipRepairResult.FAILED
            val header = page.sections["header"]?.firstOrNull() as? PlaylistItem ?: return MembershipRepairResult.FAILED
            var membershipChanged = false
            val replaced =
                withDatabaseTransaction {
                    suspend fun occurrences() = dao.playlistSongMaps(entity.id, Int.MIN_VALUE).map { it.songId to it.setVideoId }
                    val current = dao.findPlaylistEntity(entity.id)
                    val before = occurrences()
                    val written = isCurrent() && current == entity && cacheRemotePlaylist(entity.id, header, page.songs, readStarted)
                    membershipChanged = written && occurrences() != before
                    written
                }
            if (replaced) {
                // Observers reload the open playlist, which would drop an unfinished reorder for nothing.
                if (membershipChanged) PlaylistChanges.notifyChanged(browseId)
                MembershipRepairResult.REPAIRED
            } else {
                MembershipRepairResult.SKIPPED
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            YtLogger.e("LibrarySync", "Playlist membership repair failed type=${error::class.simpleName}")
            MembershipRepairResult.FAILED
        }
    }

    for (playlist in playlists.distinctBy { it.id.removePrefix("VL") }) {
        if (!isCurrent()) return
        if (playlist.isLocal || LibraryDeletionTracker.isDeleted(playlist)) continue
        val entity = dao.findPlaylistEntity(playlist.id) ?: continue
        if (entity.isLocal || entity.browseId == null) continue
        val count = dao.localPlaylistSongCount(entity.id)
        val expectedCount = entity.remoteSongCount
        if (
            (expectedCount != null && expectedCount > 0 && count >= expectedCount) ||
            (expectedCount == 0 && count == 0 && entity.isAutoSync)
        ) {
            if (entity.browseId.isSyncablePlaylistId() && entity.browseId.removePrefix("VL") in currentRemotePlaylistIds) {
                cached += entity
            }
            continue
        }
        when (refreshMembership(entity)) {
            MembershipRepairResult.FAILED -> failedUrgent += entity.id
            MembershipRepairResult.REPAIRED -> repairedUrgent += entity.id
            MembershipRepairResult.SKIPPED -> Unit
        }
    }

    // Try the least recently attempted cached playlists first, without changing stored freshness on failure.
    val attempts = cachedPlaylistMembershipAttempts
    attempts.mutex.withLock {
        if (!isCurrent() || repository.sessionSnapshot() != session) return
        val cutoff = Clock.System.now() - playlistMembershipRefreshAge
        var attemptedCount = 0
        val ordered = attempts.ordered(session, cached)
        repairedUrgent.forEach { attempts.forget(it) }
        failedUrgent.forEach { attempts.record(it, MembershipRepairResult.FAILED) }
        for (id in attempts.unresolvedIds()) {
            val entity = dao.findPlaylistEntity(id)
            val remoteId = entity?.browseId?.removePrefix("VL")
            if (entity == null || remoteId == null || LibraryDeletionTracker.isDeleted("playlist:$remoteId") ||
                (remotePlaylistIdsComplete && remoteId !in currentRemotePlaylistIds)
            ) {
                attempts.forget(id)
            }
        }
        for (entity in ordered) {
            if (!isCurrent()) return
            if (attemptedCount >= MAX_CACHED_PLAYLIST_REFRESHES) break
            val needsRefresh =
                attempts.isUnresolved(entity.id) ||
                    entity.remoteHeader == null ||
                    entity.lastUpdateTime?.toInstant(TimeZone.UTC)?.let { it <= cutoff } != false ||
                    (entity.isEditable && dao.hasUnresolvedPlaylistOccurrences(entity.id))
            if (!needsRefresh) continue

            if (dao.hasPendingPlaylistAdds(entity.id) || dao.findPlaylistEntity(entity.id) != entity) continue
            attemptedCount++
            val result = refreshMembership(entity)
            if (!isCurrent() || repository.sessionSnapshot() != session) return
            attempts.record(entity.id, result)
        }
        if (isCurrent()) {
            if (!attempts.hasUnresolvedFailures) {
                YouTubeSyncState.succeeded("playlist-membership")
            } else {
                YouTubeSyncState.failed("playlist-membership", replaceExisting = true) {
                    if (repository.sessionSnapshot() == session) {
                        if (retryCurrentSession != null) {
                            retryCurrentSession()
                        } else if (isCurrent()) {
                            repairRemotePlaylistMembership(
                                repository,
                                playlists,
                                currentRemotePlaylistIds,
                                remotePlaylistIdsComplete,
                                isCurrent = isCurrent,
                            )
                        }
                    }
                }
            }
        }
    }
}

fun PlaylistEntity.hasCompleteStoredSongs(songs: List<SongItem>): Boolean =
    isLocal || browseId == null ||
        (
            remoteHeader != null && browseId.isSyncablePlaylistId() &&
                remoteSongCount?.let { songs.size >= it && (it > 0 || isAutoSync) } == true &&
                (!isEditable || songs.all { !it.playlistSetVideoId.isNullOrBlank() })
        )

suspend fun MusicDatabase.cachedRemotePlaylistSections(id: String): Map<String, List<YTItem>>? {
    val entity = dao().findPlaylistEntity(id) ?: return null
    if (entity.browseId == null) return null
    val rows = dao().playlistSongs(entity.id).first()
    val songs = rows.map { it.song.toSongItem().copy(playlistSetVideoId = it.map.setVideoId) }
    if (!entity.hasCompleteStoredSongs(songs)) return null
    val header = entity.toPlaylistItem(entity.remoteSongCount ?: songs.size)
    return mapOf("header" to listOf(header), "Tracks" to songs)
}

suspend fun MusicDatabase.refreshStoredPlaylist(
    repository: YouTubeRepository,
    id: String,
) {
    val remoteId = dao().findPlaylistEntity(id)?.browseId ?: id
    val page = loadAndCachePlaylistPage(repository, id)
    check(!page.isOffline) { "Playlist sync requires a connection" }
    PlaylistChanges.notifyChanged(remoteId)
}

suspend fun MusicDatabase.loadAndCachePlaylist(
    repository: YouTubeRepository,
    id: String,
    onFirstPage: suspend (PlaylistPage) -> Unit = {},
): Map<String, List<YTItem>> = loadAndCachePlaylistPage(repository, id, onFirstPage = onFirstPage).sections

suspend fun MusicDatabase.loadAndCachePlaylistPage(
    repository: YouTubeRepository,
    id: String,
    shouldCache: () -> Boolean = { true },
    removeUnavailablePlaylistOnNotFound: Boolean = true,
    onFirstPage: suspend (PlaylistPage) -> Unit = {},
): PlaylistPage {
    val remoteId = dao().findPlaylistEntity(id)?.browseId ?: id
    while (true) {
        val readStarted = TimeSource.Monotonic.markNow()
        val firstPage =
            repository.getPlaylistPageData(
                remoteId,
                applyContentFilters = false,
                removeUnavailablePlaylistOnNotFound = removeUnavailablePlaylistOnNotFound,
            )
        val firstHeader = firstPage.sections["header"]?.firstOrNull() as? PlaylistItem
        onFirstPage(
            if (firstHeader == null) {
                firstPage
            } else {
                val header = PlaylistEditLog.withCurrentName(firstHeader, readStarted)
                firstPage.copy(sections = firstPage.sections + ("header" to listOf(header)))
            },
        )
        val page = repository.completePlaylistPage(firstPage, applyContentFilters = false)
        val header = PlaylistEditLog.withCurrentName(checkNotNull(page.sections["header"]?.firstOrNull() as? PlaylistItem), readStarted)
        if (!page.isOffline && shouldCache()) cacheRemotePlaylist(id, header, page.songs, readStarted)
        // A removal during the read has made this page outdated, so it is read again.
        if (!page.isOffline && PlaylistEditLog.hasRemovalSince(remoteId, readStarted)) continue
        return page.copy(sections = page.sections + ("header" to listOf(header)))
    }
}

suspend fun MusicDatabase.removeUnavailableRemotePlaylist(remoteId: String) {
    val normalizedId = remoteId.removePrefix("VL")
    val removed =
        withDatabaseTransaction {
            val dao = dao()
            val matches =
                dao.allPlaylists().first().filter {
                    !it.isLocal && it.browseId?.removePrefix("VL") == normalizedId
                }
            LibraryDeletionTracker.trackDeletedPlaylist(normalizedId)
            matches.forEach {
                dao.clearPlaylist(it.id)
                dao.delete(it)
            }
            matches.isNotEmpty()
        }
    if (removed) PlaylistChanges.notifyChanged(normalizedId)
}
