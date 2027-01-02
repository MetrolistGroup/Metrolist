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
import com.metrolist.shared.network.isHttpTransportException
import com.metrolist.shared.playlist.LibraryDeletionTracker
import com.metrolist.shared.playlist.PlaylistChanges
import com.metrolist.shared.youtube.logging.YtLogger
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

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
) = withDatabaseTransaction {
    val dao = dao()
    val now = Clock.System.now().toLocalDateTime(TimeZone.UTC)
    remotePlaylists.forEach { item ->
        if (LibraryDeletionTracker.isDeleted(item)) return@forEach
        val existingPlaylists = dao.findRemotePlaylistEntities(item.id)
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
                    name = item.title,
                    browseId = item.id.removePrefix("VL"),
                    thumbnailUrl = item.thumbnail ?: existing.thumbnailUrl,
                    remoteSongCount = parseDisplayCount(item.songCount) ?: existing.remoteSongCount,
                    playEndpointParams = item.playEndpointParams ?: existing.playEndpointParams,
                    radioEndpointParams = item.radioEndpointParams ?: existing.radioEndpointParams,
                    isEditable = item.canEdit,
                    description = item.description ?: existing.description,
                    bookmarkedAt = bookmark,
                ) ?: PlaylistEntity(
                    name = item.title,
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
) = withDatabaseTransaction {
    val dao = dao()
    if (LibraryDeletionTracker.isDeleted(playlist) || LibraryDeletionTracker.isDeleted("playlist:${requestedId.removePrefix("VL")}")) {
        return@withDatabaseTransaction false
    }
    val existing = dao.findPlaylistEntity(requestedId)
    if (existing != null && existing.browseId == null) return@withDatabaseTransaction false
    val entity =
        (existing ?: PlaylistEntity(id = requestedId, name = playlist.title, bookmarkedAt = null)).copy(
            name = playlist.title,
            browseId = (existing?.browseId ?: requestedId).removePrefix("VL"),
            thumbnailUrl = playlist.thumbnail.takeUnless { it == playlist.customThumbnail } ?: existing?.thumbnailUrl,
            isEditable = playlist.canEdit,
            remoteSongCount = songs.size,
            description = playlist.description,
            playEndpointParams = playlist.playEndpointParams,
            radioEndpointParams = playlist.radioEndpointParams,
            remoteHeader = playlist,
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

internal enum class MembershipRepairResult { REPAIRED, SKIPPED, FAILED, DEFERRED, TRANSPORT_DEFERRED }

internal enum class MembershipRepairDeferral {
    NONE,
    BACKGROUNDED,
    OFFLINE,
    TRANSPORT,
}

internal class CachedPlaylistMembershipAttempts {
    val mutex = Mutex()
    private var session: InnerTube.SessionSnapshot? = null
    private val attempted = linkedSetOf<String>()
    private val failed = mutableSetOf<String>()
    private val transportDeferred = mutableSetOf<String>()

    val hasUnresolvedFailures: Boolean get() = failed.isNotEmpty()

    val hasTransportDeferred: Boolean get() = transportDeferred.isNotEmpty()

    fun ordered(
        currentSession: InnerTube.SessionSnapshot,
        candidates: List<PlaylistEntity>,
        prioritizeTransportDeferred: Boolean = false,
    ): List<PlaylistEntity> {
        if (session != currentSession) {
            session = currentSession
            attempted.clear()
            failed.clear()
            transportDeferred.clear()
        }
        attempted.retainAll(candidates.mapTo(mutableSetOf()) { it.id })
        val order = attempted.withIndex().associate { it.value to it.index }
        return candidates.sortedWith(
            compareBy<PlaylistEntity>(
                { if (prioritizeTransportDeferred && it.id in transportDeferred) 0 else 1 },
                { order[it.id] ?: -1 },
                { it.lastUpdateTime },
            ),
        )
    }

    fun record(
        id: String,
        result: MembershipRepairResult,
    ) {
        if (result == MembershipRepairResult.DEFERRED) return
        attempted.remove(id)
        attempted.add(id)
        when (result) {
            MembershipRepairResult.REPAIRED -> {
                failed.remove(id)
                transportDeferred.remove(id)
            }
            MembershipRepairResult.FAILED -> {
                failed.add(id)
                transportDeferred.remove(id)
            }
            MembershipRepairResult.TRANSPORT_DEFERRED -> {
                transportDeferred.add(id)
            }
            MembershipRepairResult.SKIPPED, MembershipRepairResult.DEFERRED -> Unit
        }
    }

    fun isUnresolved(id: String): Boolean = id in failed || id in transportDeferred

    fun unresolvedIds(): Set<String> = failed + transportDeferred

    fun forget(id: String) {
        attempted.remove(id)
        failed.remove(id)
        transportDeferred.remove(id)
    }
}

internal suspend fun MusicDatabase.repairRemotePlaylistMembership(
    repository: YouTubeRepository,
    playlists: List<PlaylistItem>,
    currentRemotePlaylistIds: Set<String> = emptySet(),
    remotePlaylistIdsComplete: Boolean = false,
    prioritizeTransportDeferred: Boolean = false,
    retryCurrentSession: (suspend () -> Unit)? = null,
    isCurrent: () -> Boolean,
): MembershipRepairDeferral {
    val dao = dao()
    val session = repository.sessionSnapshot()
    val cached = mutableListOf<PlaylistEntity>()
    val repairedUrgent = mutableSetOf<String>()
    val failedUrgent = mutableSetOf<String>()
    val transportDeferredUrgent = mutableSetOf<String>()
    var stopDeferral: MembershipRepairDeferral? = null
    var hasTransportDeferred = false

    suspend fun refreshMembership(entity: PlaylistEntity): MembershipRepairResult {
        val browseId = entity.browseId ?: return MembershipRepairResult.SKIPPED
        if (!YouTubeSyncState.isAppForeground.value) {
            stopDeferral = MembershipRepairDeferral.BACKGROUNDED
            return MembershipRepairResult.DEFERRED
        }
        if (!PlaybackNetworkStateStore.current.connected) {
            stopDeferral = MembershipRepairDeferral.OFFLINE
            return MembershipRepairResult.DEFERRED
        }
        return try {
            val firstPage =
                repository.getPlaylistPageData(
                    browseId,
                    applyContentFilters = false,
                    removeUnavailablePlaylistOnNotFound = false,
                    allowOfflineFallback = false,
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
                    val written = isCurrent() && current == entity && cacheRemotePlaylist(entity.id, header, page.songs)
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
            when {
                !YouTubeSyncState.isAppForeground.value -> {
                    stopDeferral = MembershipRepairDeferral.BACKGROUNDED
                    YtLogger.w("LibrarySync", "Playlist membership repair deferred type=${error::class.simpleName}")
                    MembershipRepairResult.DEFERRED
                }
                !PlaybackNetworkStateStore.current.connected -> {
                    stopDeferral = MembershipRepairDeferral.OFFLINE
                    YtLogger.w("LibrarySync", "Playlist membership repair deferred type=${error::class.simpleName}")
                    MembershipRepairResult.DEFERRED
                }
                error.isHttpTransportException() -> {
                    YtLogger.w("LibrarySync", "Playlist membership repair deferred type=${error::class.simpleName}")
                    MembershipRepairResult.TRANSPORT_DEFERRED
                }
                else -> {
                    YtLogger.e("LibrarySync", "Playlist membership repair failed type=${error::class.simpleName}")
                    MembershipRepairResult.FAILED
                }
            }
        }
    }

    for (playlist in playlists.distinctBy { it.id.removePrefix("VL") }) {
        if (!isCurrent() || stopDeferral != null) break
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
            MembershipRepairResult.TRANSPORT_DEFERRED -> transportDeferredUrgent += entity.id
            MembershipRepairResult.DEFERRED -> if (stopDeferral != null) break
            MembershipRepairResult.SKIPPED -> Unit
        }
    }

    // Try the least recently attempted cached playlists first, without changing stored freshness on failure.
    val attempts = cachedPlaylistMembershipAttempts
    attempts.mutex.withLock {
        if (!isCurrent() || repository.sessionSnapshot() != session) return MembershipRepairDeferral.NONE
        val cutoff = Clock.System.now() - playlistMembershipRefreshAge
        var attemptedCount = 0
        val ordered = attempts.ordered(session, cached, prioritizeTransportDeferred)
        repairedUrgent.forEach { attempts.forget(it) }
        failedUrgent.forEach { attempts.record(it, MembershipRepairResult.FAILED) }
        transportDeferredUrgent.forEach { attempts.record(it, MembershipRepairResult.TRANSPORT_DEFERRED) }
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
            if (!isCurrent() || stopDeferral != null) break
            if (attemptedCount >= MAX_CACHED_PLAYLIST_REFRESHES) break
            val needsRefresh =
                attempts.isUnresolved(entity.id) ||
                    entity.remoteHeader == null ||
                    entity.lastUpdateTime?.toInstant(TimeZone.UTC)?.let { it <= cutoff } != false ||
                    (entity.isEditable && dao.hasUnresolvedPlaylistOccurrences(entity.id))
            if (!needsRefresh) continue

            if (dao.hasPendingPlaylistAdds(entity.id) || dao.findPlaylistEntity(entity.id) != entity) continue
            if (!YouTubeSyncState.isAppForeground.value) {
                stopDeferral = MembershipRepairDeferral.BACKGROUNDED
                break
            }
            if (!PlaybackNetworkStateStore.current.connected) {
                stopDeferral = MembershipRepairDeferral.OFFLINE
                break
            }
            attemptedCount++
            val result = refreshMembership(entity)
            if (!isCurrent() || repository.sessionSnapshot() != session) return MembershipRepairDeferral.NONE
            if (stopDeferral != null) break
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
        hasTransportDeferred = attempts.hasTransportDeferred
    }
    return stopDeferral ?: if (hasTransportDeferred) MembershipRepairDeferral.TRANSPORT else MembershipRepairDeferral.NONE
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
    val firstPage =
        repository.getPlaylistPageData(
            remoteId,
            applyContentFilters = false,
            removeUnavailablePlaylistOnNotFound = removeUnavailablePlaylistOnNotFound,
        )
    onFirstPage(firstPage)
    val page = repository.completePlaylistPage(firstPage, applyContentFilters = false)
    val header = checkNotNull(page.sections["header"]?.firstOrNull() as? PlaylistItem)
    if (!page.isOffline && shouldCache()) cacheRemotePlaylist(id, header, page.songs)
    return page.copy(sections = page.sections + ("header" to listOf(header)))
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
