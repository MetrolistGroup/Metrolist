package com.metrolist.desktop.state.playback

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.metrolist.desktop.history.HistoryEntry
import com.metrolist.desktop.history.HistoryRepository
import com.metrolist.desktop.history.HistoryStat
import com.metrolist.desktop.state.content.PlaylistAlbumState
import com.metrolist.shared.api.PlaylistMembershipCheck
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.distinctPlaylistItems
import com.metrolist.shared.db.preserveKnownPlaylistEditability
import com.metrolist.shared.db.readOnlyPlaylistItems
import com.metrolist.shared.db.selectablePlaylistItems
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlist.LibraryDeletionTracker
import com.metrolist.shared.playlist.removeSongFromStoredPlaylist
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.ui.components.PlaylistSyncState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

internal class DesktopPlaybackLibrary(
    private val scope: CoroutineScope,
    database: () -> MusicDatabase,
    repository: () -> YouTubeRepository = { GlobalYouTubeRepository.instance },
    private val loadPlaylists: suspend (Boolean, (List<PlaylistItem>) -> Unit) -> List<PlaylistItem> = { signedIn, publishLocal ->
        val local =
            withContext(Dispatchers.IO) {
                val dao = database().dao()
                val playlists = dao.editablePlaylistsByCreateDateAsc().first()
                val playtimes = dao.playlistLibraryStats(playlists.map { it.id }).associate { it.playlistId to it.playtime }
                playlists
                    .selectablePlaylistItems(signedIn, playtimes = playtimes)
                    .filterNot { LibraryDeletionTracker.isDeleted(it) }
            }
        publishLocal(local)
        if (!signedIn) {
            // Saved online playlists follow as read-only entries that only show membership.
            local +
                withContext(Dispatchers.IO) {
                    val dao = database().dao()
                    val saved = dao.playlistsByCreateDateAsc().first()
                    val playtimes = dao.playlistLibraryStats(saved.map { it.id }).associate { it.playlistId to it.playtime }
                    saved
                        .readOnlyPlaylistItems(signedIn, playtimes = playtimes)
                        .filterNot { LibraryDeletionTracker.isDeleted(it) }
                }
        } else {
            val result = repository().getUserPlaylistsResult()
            local +
                database()
                    .preserveKnownPlaylistEditability(result.items, result.unresolvedPlaylistEditabilityIds)
                    .filterIsInstance<PlaylistItem>()
                    .filter(PlaylistItem::isEditable)
        }
    },
    private val readRecentHistory: suspend () -> List<HistoryEntry> = { HistoryRepository.getRecentHistory(50) },
    private val readTopSongs: suspend () -> List<HistoryStat> = { HistoryRepository.getMostPlayed(100) },
    private val syncHistory: suspend () -> Boolean = { HistoryRepository.syncFromYouTubeHistory() },
    private val checkPlaylistMembership: suspend (String, Set<String>) -> PlaylistMembershipCheck = { playlistId, songIds ->
        if (playlistId.startsWith("LP")) {
            val dao = database().dao()
            val single = songIds.singleOrNull()
            val contains =
                if (single != null) {
                    dao.checkInPlaylist(playlistId, single) > 0
                } else {
                    dao
                        .playlistSongs(playlistId)
                        .first()
                        .mapTo(mutableSetOf()) { it.song.id }
                        .containsAll(songIds)
                }
            PlaylistMembershipCheck(contains, offline = false)
        } else {
            repository().checkPlaylistMembership(playlistId, songIds)
        }
    },
    private val removeSong: suspend (String, SongItem) -> Result<Unit> = { playlistId, song ->
        removeSongFromStoredPlaylist(database(), repository(), playlistId, song)
    },
) {
    var userPlaylists by mutableStateOf<List<PlaylistItem>>(emptyList())
        private set
    var userPlaylistMembership by mutableStateOf<Set<String>>(emptySet())
        private set

    // How far each YouTube Music playlist's membership lookup has got. Local playlists have no entry.
    var userPlaylistSyncStates by mutableStateOf<Map<String, PlaylistSyncState>>(emptyMap())
        private set
    var isUserPlaylistsLoading by mutableStateOf(false)
        private set
    var showAddToPlaylistSongs by mutableStateOf<List<SongItem>>(emptyList())
    var showAddToPlaylistSong: SongItem?
        get() = showAddToPlaylistSongs.firstOrNull()
        set(value) {
            showAddToPlaylistSongs = listOfNotNull(value)
        }
    var historyEntries by mutableStateOf<List<HistoryEntry>>(emptyList())
        private set
    var topSongs by mutableStateOf<List<HistoryStat>>(emptyList())
        private set

    fun refreshHistory(): Job =
        scope.launch {
            suspend fun publishLocal() {
                val (recent, top) = withContext(Dispatchers.IO) { readRecentHistory() to readTopSongs() }
                historyEntries = recent
                topSongs = top
            }
            publishLocal()
            try {
                if (withContext(Dispatchers.IO) { syncHistory() }) publishLocal()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
            }
        }

    private var fetchUserPlaylistsJob: Job? = null
    private var playlistRequestGeneration = 0L

    fun dismissAddToPlaylist() {
        playlistRequestGeneration++
        fetchUserPlaylistsJob?.cancel()
        showAddToPlaylistSong = null
        isUserPlaylistsLoading = false
        userPlaylistSyncStates = emptyMap()
    }

    fun fetchUserPlaylists(
        song: SongItem,
        signedIn: Boolean,
    ) = fetchUserPlaylists(listOf(song), signedIn)

    fun fetchUserPlaylists(
        songs: List<SongItem>,
        signedIn: Boolean,
    ) {
        val generation = ++playlistRequestGeneration
        fetchUserPlaylistsJob?.cancel()
        isUserPlaylistsLoading = true
        userPlaylists = emptyList()
        userPlaylistMembership = emptySet()
        userPlaylistSyncStates = emptyMap()

        fun isCurrent() = generation == playlistRequestGeneration && showAddToPlaylistSongs == songs
        fetchUserPlaylistsJob =
            scope.launch {
                try {
                    val playlists =
                        withTimeoutOrNull(PLAYLIST_LOAD_TIMEOUT) {
                            loadPlaylists(signedIn) { local ->
                                if (isCurrent()) {
                                    userPlaylists = local
                                    isUserPlaylistsLoading = false
                                }
                            }
                        } ?: userPlaylists
                    if (!isCurrent()) return@launch
                    userPlaylists = playlists.distinctPlaylistItems()
                    isUserPlaylistsLoading = false
                    // A legacy local copy keeps its YouTube Music ID, so isLocal decides.
                    userPlaylistSyncStates =
                        userPlaylists.filterNot { it.isLocal || it.id.startsWith("LP") }.associate { it.id to PlaylistSyncState.SYNCING }
                    val permits = Semaphore(4)
                    val selectedIds = songs.mapTo(mutableSetOf(), SongItem::id)
                    val membership =
                        userPlaylists
                            .map { playlist ->
                                async {
                                    val check =
                                        try {
                                            permits.withPermit { checkPlaylistMembership(playlist.id, selectedIds) }
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (_: Exception) {
                                            null
                                        }
                                    val contains = check?.contains == true
                                    if (isCurrent() && playlist.id in userPlaylistSyncStates) {
                                        // An offline copy still checks the row, but YouTube Music never confirmed it.
                                        val state =
                                            if (check == null ||
                                                check.offline
                                            ) {
                                                PlaylistSyncState.FAILED
                                            } else {
                                                PlaylistSyncState.SYNCED
                                            }
                                        userPlaylistSyncStates = userPlaylistSyncStates + (playlist.id to state)
                                    }
                                    val id = playlist.id.removePrefix("VL")
                                    // Publish each match as it arrives so slow lookups never hold back the others.
                                    if (contains && isCurrent()) userPlaylistMembership = userPlaylistMembership + id
                                    if (contains) id else null
                                }
                            }.awaitAll()
                            .filterNotNull()
                            .toSet()
                    if (isCurrent()) userPlaylistMembership = membership
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (isCurrent()) {
                        userPlaylistMembership = emptySet()
                    }
                } finally {
                    if (isCurrent()) {
                        isUserPlaylistsLoading = false
                        // A lookup cut short by an error never answered.
                        userPlaylistSyncStates =
                            userPlaylistSyncStates.mapValues { (_, state) ->
                                if (state == PlaylistSyncState.SYNCING) PlaylistSyncState.FAILED else state
                            }
                    }
                }
            }
    }

    fun removeFromPlaylists(
        playlistIds: List<String>,
        song: SongItem,
        onPlaylistRemoved: (String) -> Unit,
        onResult: (String?, Result<Unit>) -> Unit,
    ) {
        cancelAddition = false
        scope.launch {
            for (id in playlistIds.distinct()) {
                if (cancelAddition) return@launch onResult(null, Result.failure(CancellationException()))
                val result = withContext(Dispatchers.IO) { removeSong(id, song) }
                if (result.isFailure) return@launch onResult(id, result)
                onPlaylistRemoved(id)
                if (PlaylistAlbumState.selectedPlaylistId == id) {
                    PlaylistAlbumState.fetchPlaylistData(id, addToHistory = false, forceRefresh = true)
                }
            }
            // Cancel also stops the additions that would follow the removals.
            if (cancelAddition) return@launch onResult(null, Result.failure(CancellationException()))
            onResult(null, Result.success(Unit))
        }
    }

    private var cancelAddition = false

    fun cancelPlaylistAddition() {
        cancelAddition = true
    }
}

private val PLAYLIST_LOAD_TIMEOUT = 20.seconds
