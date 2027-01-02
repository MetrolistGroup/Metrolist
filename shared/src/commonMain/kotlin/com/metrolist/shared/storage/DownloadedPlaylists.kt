package com.metrolist.shared.storage

import androidx.compose.runtime.snapshotFlow
import com.metrolist.shared.api.PlaylistNotFoundException
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.api.playlistSongs
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.db.loadAndCachePlaylistPage
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlist.PlaylistChanges
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

// Downloading a stopped playlist again creates a new subscription, even if its ID is unchanged.
class PlaylistSubscription internal constructor(
    val id: String,
) {
    val isActive: Boolean get() = DownloadedPlaylists.subscription(id) === this
}

typealias PlaylistDownloadBatch = suspend (PlaylistSubscription, List<SongItem>) -> Unit

fun trackedDownloadPlaylistId(id: String): String? =
    when (val normalized = id.removePrefix("VL").trim()) {
        "" -> null
        "auto:liked", PlaylistEntity.LIKED_PLAYLIST_ID, "LM" -> "LM"
        PlaylistEntity.DOWNLOADED_PLAYLIST_ID,
        PlaylistEntity.WEEKLY_MOST_PLAYLIST_ID,
        PlaylistEntity.MONTHLY_MOST_PLAYLIST_ID,
        -> null
        else -> normalized.takeUnless { it.startsWith("auto:") }
    }

object DownloadedAlbums {
    private val lock = SynchronizedObject()
    private var revision = 0L
    private val trackedRevision = mutableMapOf<String, Long>()

    private fun normalize(id: String): String? = id.trim().takeIf { it.isNotEmpty() }

    private fun idsLocked(): Set<String> =
        runCatching { Json.decodeFromString<Set<String>>(Settings.shared.keepDownloadedAlbumsJson) }
            .getOrDefault(emptySet())
            .mapNotNullTo(mutableSetOf(), ::normalize)

    fun ids(): Set<String> = synchronized(lock) { idsLocked() }

    fun revision(): Long = synchronized(lock) { revision }

    fun contains(id: String): Boolean = normalize(id) in ids()

    fun track(id: String) {
        val normalized = normalize(id) ?: return
        synchronized(lock) {
            revision++
            trackedRevision[normalized] = revision
            Settings.shared.keepDownloadedAlbumsJson = Json.encodeToString(idsLocked() + normalized)
        }
    }

    fun stop(id: String) {
        val normalized = normalize(id) ?: return
        synchronized(lock) {
            trackedRevision.remove(normalized)
            Settings.shared.keepDownloadedAlbumsJson = Json.encodeToString(idsLocked() - normalized)
        }
    }

    fun clear() {
        synchronized(lock) {
            revision++
            trackedRevision.clear()
            Settings.shared.keepDownloadedAlbumsJson = "[]"
        }
    }

    fun clearBefore(snapshotRevision: Long) {
        synchronized(lock) {
            val toRemove = idsLocked().filterTo(mutableSetOf()) { (trackedRevision[it] ?: 0L) <= snapshotRevision }
            if (toRemove.isEmpty()) return
            toRemove.forEach(trackedRevision::remove)
            Settings.shared.keepDownloadedAlbumsJson = Json.encodeToString(idsLocked() - toRemove)
        }
    }

    private fun removeIfUnchangedLocked(
        candidates: Set<String>,
        snapshotRevision: Long,
    ) {
        val toRemove = candidates.filterTo(mutableSetOf()) { (trackedRevision[it] ?: 0L) <= snapshotRevision }
        if (toRemove.isEmpty()) return
        toRemove.forEach(trackedRevision::remove)
        Settings.shared.keepDownloadedAlbumsJson = Json.encodeToString(idsLocked() - toRemove)
    }

    suspend fun reconcileRemoved(
        database: MusicDatabase,
        removedSongIds: Set<String>,
        remainingSongIds: Set<String>,
        snapshotRevision: Long = revision(),
    ) {
        if (removedSongIds.isEmpty()) return
        val tracked =
            synchronized(lock) {
                idsLocked().filterTo(mutableSetOf()) { (trackedRevision[it] ?: 0L) <= snapshotRevision }
            }
        if (tracked.isEmpty()) return
        if (remainingSongIds.isEmpty()) {
            synchronized(lock) { removeIfUnchangedLocked(tracked, snapshotRevision) }
            return
        }
        val dao = database.dao()
        val songsByAlbum = dao.albumSongIds(tracked.toList()).groupBy({ it.albumId }, { it.songId })
        val affectedAlbums =
            tracked.filter { albumId ->
                songsByAlbum[albumId].orEmpty().any { it in removedSongIds }
            }
        if (affectedAlbums.isEmpty()) return
        val toStop =
            affectedAlbums.filterTo(mutableSetOf()) { albumId ->
                songsByAlbum[albumId].orEmpty().none { it in remainingSongIds }
            }
        if (toStop.isEmpty()) return
        synchronized(lock) { removeIfUnchangedLocked(toStop, snapshotRevision) }
    }
}

object DownloadedPlaylists {
    private val lock = SynchronizedObject()
    private var revision = 0L
    private val trackedRevision = mutableMapOf<String, Long>()
    private val activeLoads = mutableMapOf<String, Int>()
    private val subscriptions = mutableMapOf<String, PlaylistSubscription>()

    private fun idsLocked(): Set<String> =
        runCatching { Json.decodeFromString<Set<String>>(Settings.shared.keepDownloadedPlaylistsJson) }
            .getOrDefault(emptySet())
            .mapNotNullTo(mutableSetOf(), ::trackedDownloadPlaylistId)

    fun ids(): Set<String> = synchronized(lock) { idsLocked() }

    fun revision(): Long = synchronized(lock) { revision }

    fun contains(id: String): Boolean = trackedDownloadPlaylistId(id) in ids()

    private fun autoDownloadIds(): Set<String> = if (Settings.shared.autoDownloadPlaylistAdditions) ids() else emptySet()

    fun subscription(id: String): PlaylistSubscription? {
        val normalized = trackedDownloadPlaylistId(id) ?: return null
        return synchronized(lock) {
            if (normalized in autoDownloadIds()) subscriptions.getOrPut(normalized) { PlaylistSubscription(normalized) } else null
        }
    }

    private fun activeSubscriptions(): Set<PlaylistSubscription> =
        synchronized(lock) {
            autoDownloadIds().mapTo(mutableSetOf()) { id -> subscriptions.getOrPut(id) { PlaylistSubscription(id) } }
        }

    fun track(id: String) {
        val normalized = trackedDownloadPlaylistId(id) ?: return
        synchronized(lock) {
            revision++
            trackedRevision[normalized] = revision
            Settings.shared.keepDownloadedPlaylistsJson = Json.encodeToString(idsLocked() + normalized)
        }
    }

    fun stop(id: String) {
        val normalized = trackedDownloadPlaylistId(id) ?: return
        synchronized(lock) {
            trackedRevision.remove(normalized)
            Settings.shared.keepDownloadedPlaylistsJson = Json.encodeToString(idsLocked() - normalized)
            subscriptions.remove(normalized)
        }
    }

    suspend fun <T> withActiveLoad(
        id: String,
        block: suspend () -> T,
    ): T {
        val normalized = trackedDownloadPlaylistId(id) ?: return block()
        synchronized(lock) {
            activeLoads[normalized] = (activeLoads[normalized] ?: 0) + 1
        }
        return try {
            block()
        } finally {
            synchronized(lock) {
                val remaining = (activeLoads[normalized] ?: 0) - 1
                if (remaining > 0) activeLoads[normalized] = remaining else activeLoads.remove(normalized)
            }
        }
    }

    private fun removeIfUnchangedLocked(
        candidates: Set<String>,
        snapshotRevision: Long,
    ) {
        val toRemove =
            candidates.filterTo(mutableSetOf()) {
                (trackedRevision[it] ?: 0L) <= snapshotRevision && (activeLoads[it] ?: 0) == 0
            }
        if (toRemove.isEmpty()) return
        toRemove.forEach {
            trackedRevision.remove(it)
            subscriptions.remove(it)
        }
        Settings.shared.keepDownloadedPlaylistsJson = Json.encodeToString(idsLocked() - toRemove)
    }

    suspend fun reconcileRemoved(
        database: MusicDatabase,
        removedSongIds: Set<String>,
        remainingSongIds: Set<String>,
        snapshotRevision: Long = revision(),
    ) {
        if (removedSongIds.isEmpty()) return
        val tracked =
            synchronized(lock) {
                idsLocked().filterTo(mutableSetOf()) {
                    it != "LM" && (trackedRevision[it] ?: 0L) <= snapshotRevision && (activeLoads[it] ?: 0) == 0
                }
            }
        if (tracked.isEmpty()) return
        if (remainingSongIds.isEmpty()) {
            synchronized(lock) { removeIfUnchangedLocked(tracked, snapshotRevision) }
            return
        }
        val dao = database.dao()
        val trackedByEntityId =
            dao
                .allPlaylists()
                .first()
                .mapNotNull { entity ->
                    val trackedId = trackedDownloadPlaylistId(entity.browseId ?: entity.id) ?: return@mapNotNull null
                    if (trackedId in tracked) entity.id to trackedId else null
                }.toMap()
        if (trackedByEntityId.isEmpty()) return
        val songsByPlaylist = mutableMapOf<String, MutableSet<String>>()
        for (member in dao.playlistMembersByIds(trackedByEntityId.keys.toList())) {
            val trackedId = trackedByEntityId[member.playlistId] ?: continue
            songsByPlaylist.getOrPut(trackedId) { mutableSetOf() } += member.songId
        }
        val affectedPlaylists =
            tracked.filter { playlistId ->
                songsByPlaylist[playlistId].orEmpty().any { it in removedSongIds }
            }
        if (affectedPlaylists.isEmpty()) return
        val toStop =
            affectedPlaylists.filterTo(mutableSetOf()) { playlistId ->
                songsByPlaylist[playlistId].orEmpty().none { it in remainingSongIds }
            }
        if (toStop.isEmpty()) return
        synchronized(lock) { removeIfUnchangedLocked(toStop, snapshotRevision) }
    }

    suspend fun songs(
        id: String,
        database: MusicDatabase,
        repository: YouTubeRepository = GlobalYouTubeRepository.instance,
        subscription: PlaylistSubscription? = null,
        manual: Boolean = false,
    ): List<SongItem> {
        val normalized = trackedDownloadPlaylistId(id) ?: return emptyList()
        if (normalized == "LM") return SongLikeState.likedSongs.value
        val stored = database.dao().findPlaylistEntity(normalized)
        if (stored == null && normalized.startsWith("LP")) return emptyList()
        if (stored != null && (stored.isLocal || stored.browseId == null)) {
            return database
                .dao()
                .playlistSongs(stored.id)
                .first()
                .map { it.toSongItem() }
        }
        val playlistId = stored?.id ?: normalized
        if (manual) return database.loadPlaylistForDownload(playlistId, repository)
        val page =
            database.loadAndCachePlaylistPage(
                repository,
                playlistId,
                shouldCache = { subscription?.isActive != false },
                removeUnavailablePlaylistOnNotFound = false,
            )
        check(!page.isOffline) { "Playlist is only available offline" }
        return BlockedContent.filterItemSections(page.sections).playlistSongs()
    }

    fun observe(
        scope: CoroutineScope,
        database: MusicDatabase,
        beginBatch: suspend () -> PlaylistDownloadBatch,
    ) {
        scope.launch {
            // Each platform schedules its own startup sync. Refresh on later enablement before reading cached membership.
            var refreshOnEnable = false
            snapshotFlow { Settings.shared.autoDownloadPlaylistAdditions }.collectLatest { enabled ->
                if (!enabled) {
                    refreshOnEnable = true
                    return@collectLatest
                }
                // The refresh and first stored membership belong to the same cancellable request.
                val initialBatch = beginBatch()
                val initial = activeSubscriptions()
                if (refreshOnEnable) {
                    PlaybackNetworkStateStore.state.first { it.connected }
                    sync(database, initialBatch, initial)
                }
                observeDownloadedPlaylists(database, beginBatch, initialBatch, initial)
            }
        }
        scope.launch {
            PlaylistChanges.flow.collect { id ->
                subscription(id)?.let { reconcile(it, database, beginBatch()) }
            }
        }
    }

    suspend fun sync(
        database: MusicDatabase,
        enqueue: PlaylistDownloadBatch,
        tracked: Set<PlaylistSubscription> = activeSubscriptions(),
    ): Boolean {
        var success = true
        for (subscription in tracked) {
            if (!Settings.shared.autoDownloadPlaylistAdditions) return false
            if (subscription.isActive && !reconcile(subscription, database, enqueue)) success = false
        }
        return success
    }

    private suspend fun reconcile(
        subscription: PlaylistSubscription,
        database: MusicDatabase,
        enqueue: PlaylistDownloadBatch,
    ): Boolean =
        try {
            val refreshed = subscription.id != "LM" || SongLikeState.refreshLikesFromRemote(force = true)
            val songs = songs(subscription.id, database, subscription = subscription)
            if (subscription.isActive) enqueue(subscription, songs)
            refreshed
        } catch (_: CancellationException) {
            // A session change can cancel a single request while the playlist observer is still active.
            currentCoroutineContext().ensureActive()
            false
        } catch (error: Exception) {
            Logger.w("DownloadedPlaylists", "Could not reconcile downloaded playlist", error)
            false
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun membership(
        database: MusicDatabase,
        id: String,
    ): Flow<List<SongItem>> {
        if (id == "LM") return SongLikeState.likedSongsFlow
        val dao = database.dao()
        return combine(dao.playlist(id), dao.playlistByBrowseId(id)) { local, remote -> (local ?: remote)?.id }
            .distinctUntilChanged()
            .flatMapLatest { storedId ->
                if (storedId == null) {
                    flowOf(emptyList())
                } else {
                    dao
                        .playlistDownloadMembers(storedId)
                        .map { rows -> rows.filterNot { it.isLocal }.map { it.songId }.distinct() }
                        .distinctUntilChanged()
                        .map { ids ->
                            val songs = dao.getSongsByIds(ids).associateBy { it.id }
                            ids.mapNotNull { songs[it]?.toSongItem() }
                        }
                }
            }
    }

    private suspend fun observeDownloadedPlaylists(
        database: MusicDatabase,
        beginBatch: suspend () -> PlaylistDownloadBatch,
        initialBatch: PlaylistDownloadBatch,
        initial: Set<PlaylistSubscription>,
    ) {
        coroutineScope {
            // Stopping one playlist must not replay the initial download for every other playlist.
            val observers = mutableMapOf<PlaylistSubscription, Job>()
            snapshotFlow { activeSubscriptions() }.collect { tracked ->
                (observers.keys - tracked).forEach { observers.remove(it)?.cancelAndJoin() }
                (tracked - observers.keys).forEach { subscription ->
                    var nextBatch = initialBatch.takeIf { subscription in initial }
                    observers[subscription] =
                        launch {
                            membership(database, subscription.id)
                                .map { songs -> songs.filterNot(SongItem::isLocal).distinctBy(SongItem::id) }
                                .distinctUntilChanged { old, new -> old.map(SongItem::id) == new.map(SongItem::id) }
                                .collect { songs ->
                                    try {
                                        val batch = nextBatch ?: beginBatch()
                                        nextBatch = null
                                        batch(subscription, songs)
                                    } catch (error: CancellationException) {
                                        throw error
                                    } catch (error: Exception) {
                                        Logger.w("DownloadedPlaylists", "Could not enqueue playlist additions", error)
                                    }
                                }
                        }
                }
            }
        }
    }
}

suspend fun MusicDatabase.loadPlaylistForDownload(
    id: String,
    repository: YouTubeRepository = GlobalYouTubeRepository.instance,
): List<SongItem> {
    suspend fun storedSongs(): List<SongItem>? {
        val playlist = dao().findPlaylistEntity(id) ?: return null
        val songs = dao().playlistSongs(playlist.id).first().map { it.toSongItem() }
        return BlockedContent.filterPlayableSongs(songs).takeIf { it.isNotEmpty() }
    }

    val page =
        try {
            loadAndCachePlaylistPage(repository, id)
        } catch (error: CancellationException) {
            throw error
        } catch (error: PlaylistNotFoundException) {
            throw error
        } catch (error: Exception) {
            return storedSongs() ?: throw error
        }
    // Offline pages only contain playable songs, so use stored membership for an explicit download.
    if (page.isOffline) storedSongs()?.let { return it }
    return BlockedContent.filterItemSections(page.sections).playlistSongs()
}
