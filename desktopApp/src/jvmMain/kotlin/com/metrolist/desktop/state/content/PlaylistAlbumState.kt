/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.state.content

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.metrolist.desktop.state.app.AppState
import com.metrolist.desktop.state.app.DesktopNavigation
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.desktop.storage.DownloadManager
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.InnerTubeHttpException
import com.metrolist.shared.api.PlaylistNotFoundException
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.api.playlistSongs
import com.metrolist.shared.auth.isDelegationInstallationOf
import com.metrolist.shared.auth.isVisitorPublicationOf
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.OfflineSongAvailability
import com.metrolist.shared.db.emptyHistoryPlaylist
import com.metrolist.shared.db.entities.Song
import com.metrolist.shared.db.entities.toPlaylistItem
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.db.loadAndCachePlaylistPage
import com.metrolist.shared.db.refreshHistoryPlaylist
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.error_occurred
import com.metrolist.shared.generated.resources.playlist_removed_from_youtube
import com.metrolist.shared.model.AlbumPage
import com.metrolist.shared.model.EpisodeItem
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.moveSelection
import com.metrolist.shared.model.preservePlaylistOccurrenceMappings
import com.metrolist.shared.playback.albumMixId
import com.metrolist.shared.playlist.PlaylistChanges
import com.metrolist.shared.playlist.PlaylistPartiallyUpdatedException
import com.metrolist.shared.playlist.addSongToStoredPlaylist
import com.metrolist.shared.playlist.deleteStoredPlaylist
import com.metrolist.shared.playlist.moveSongInLocalPlaylist
import com.metrolist.shared.playlist.removeSongsFromStoredPlaylist
import com.metrolist.shared.playlist.removeStoredPlaylistCover
import com.metrolist.shared.playlist.setStoredPlaylistBookmarked
import com.metrolist.shared.playlist.setStoredPlaylistCover
import com.metrolist.shared.playlist.updateStoredPlaylist
import com.metrolist.shared.playlist.uploadStoredPlaylistCover
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.ui.navigation.Screen
import com.metrolist.shared.utils.runCatchingCancellable
import com.metrolist.shared.youtube.logging.YtLogger
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import org.koin.core.context.GlobalContext

object PlaylistAlbumState {
    private val database: MusicDatabase by lazy { GlobalContext.get().get() }
    private var playlistLoadJob: Job? = null
    private var albumLoadJob: Job? = null
    private var albumSession: InnerTube.SessionSnapshot? = null

    var selectedPlaylistId by mutableStateOf<String?>(null)
    var playlistData by mutableStateOf<Map<String, List<YTItem>>>(emptyMap())
    private var unfilteredPlaylistData: Map<String, List<YTItem>> = emptyMap()
    private var playlistDurationComplete by mutableStateOf(false)
    val playlistDurationSongs: List<SongItem> get() = if (playlistDurationComplete) unfilteredPlaylistData.playlistSongs() else emptyList()

    private data class PendingPlaylistReorder(
        val playlistId: String,
        val moves: List<PlaylistSongReorder>,
        val movingSongs: Set<SongItem>,
        val previousData: Map<String, List<YTItem>>,
    )

    private var pendingPlaylistReorder: PendingPlaylistReorder? = null
    var isPlaylistReordering by mutableStateOf(false)
        private set
    var playlistTrackCount by mutableStateOf(0)
        private set
    var isPlaylistBookmarked by mutableStateOf(false)
        private set
    var playlistHasMore by mutableStateOf(false)
        private set
    var isPlaylistOfflineDeferred by mutableStateOf(false)
        private set
    var isPlaylistLoading by mutableStateOf(false)
    var playlistLoadError by mutableStateOf<Exception?>(null)
        private set
    var pendingPlaylistThumbnail by mutableStateOf<String?>(null)
    var selectedPlaylistIdSetter: String? = null

    var selectedLocalPlaylist: String? by mutableStateOf(null)

    var selectedAlbumId by mutableStateOf<String?>(null)
    var albumPageData by mutableStateOf<AlbumPage?>(null)
    private var unfilteredAlbumPageData: AlbumPage? = null
    var albumLoadFailed by mutableStateOf(false)
        private set
    var isAlbumLoading by mutableStateOf(false)
    var selectedAlbumIdSetter: String? = null

    init {
        AppState.scope.launch {
            PlaylistChanges.flow.collect { changedId ->
                val id = selectedPlaylistId ?: return@collect
                val remoteId = database.dao().findPlaylistEntity(id)?.browseId ?: id
                if (selectedPlaylistId == id && remoteId.removePrefix("VL") == changedId) {
                    fetchPlaylistData(id, pendingPlaylistThumbnail, addToHistory = false)
                }
            }
        }
        AppState.scope.launch {
            BlockedContent.version.drop(1).collect {
                applyBlockedContentFilter()
            }
        }
    }

    fun fetchPlaylistData(
        id: String,
        thumbnailHint: String? = null,
        addToHistory: Boolean = true,
        forceRefresh: Boolean = false,
        exitExpandedPlayer: Boolean = true,
    ) {
        pendingPlaylistReorder = null
        PodcastState.clear()
        if (addToHistory) DesktopNavigation.navigate(Screen.Playlist(id, thumbnailHint = thumbnailHint))
        if (exitExpandedPlayer) PlayerState.exitExpanded()
        if (selectedPlaylistId != id) {
            playlistData = emptyMap()
            unfilteredPlaylistData = emptyMap()
        }
        selectedPlaylistId = id
        playlistLoadError = null
        playlistHasMore = unfilteredPlaylistData.isEmpty() || playlistHasMore
        isPlaylistOfflineDeferred = false
        selectedLocalPlaylist = null
        ArtistState.selectedArtistId = null
        selectedAlbumId = null
        pendingPlaylistThumbnail = thumbnailHint
        isPlaylistBookmarked = false
        isPlaylistLoading = true
        playlistLoadJob?.cancel()
        playlistLoadJob =
            AppState.scope.launch {
                loadPlaylistData(id, thumbnailHint, forceRefresh, database) { GlobalYouTubeRepository.instance }
            }
    }

    internal suspend fun loadPlaylistData(
        id: String,
        thumbnailHint: String? = null,
        forceRefresh: Boolean = false,
        database: MusicDatabase,
        offlineSongAvailability: () -> OfflineSongAvailability? = { GlobalContext.getOrNull()?.getOrNull() },
        repository: () -> YouTubeRepository,
    ) {
        val previousPlaylistSongs = unfilteredPlaylistData.playlistSongs().takeIf { selectedPlaylistId == id }.orEmpty()
        var invocationPlaylistSongs = previousPlaylistSongs
        var deferredOffline = false
        try {
            val localPlaylist =
                withContext(Dispatchers.IO) {
                    database.refreshHistoryPlaylist(id)
                    database.dao().playlist(id).first()
                        ?: database.dao().playlistByBrowseId(id.removePrefix("VL")).first()
                        ?: database.dao().playlistByBrowseId(id).first()
                }
            if (localPlaylist != null) {
                val localSongs =
                    withContext(Dispatchers.IO) {
                        database.dao().playlistSongs(localPlaylist.id).first()
                    }
                val isOfflineRemote =
                    !localPlaylist.playlist.isLocal &&
                        localPlaylist.playlist.browseId != null &&
                        !forceRefresh &&
                        !PlaybackNetworkStateStore.current.connected &&
                        localSongs.isNotEmpty()
                val displayedLocalSongs =
                    if (isOfflineRemote) {
                        val availableSongIds =
                            withContext(Dispatchers.IO) {
                                offlineSongAvailability()?.songIds()
                            }
                        localSongs
                            .filter { it.song.isAvailableOffline(availableSongIds) }
                            .ifEmpty { localSongs }
                    } else {
                        localSongs
                    }
                val headerItem =
                    localPlaylist.playlist.toPlaylistItem(displayedLocalSongs.size).copy(
                        thumbnail = localPlaylist.playlist.customThumbnailUrl ?: thumbnailHint ?: localPlaylist.thumbnailUrl,
                    )
                val songItems =
                    displayedLocalSongs.map {
                        it.toSongItem().copy(
                            playlistLocalMappingId = if (headerItem.isLocal) it.map.id else null,
                            playlistOccurrenceId = "local:${it.map.id}",
                        )
                    }
                invocationPlaylistSongs = songItems
                if (selectedPlaylistId == id) {
                    playlistHasMore =
                        displayedLocalSongs.size < localSongs.size ||
                            !hasCompleteStoredPlaylist(localPlaylist.playlist, songItems)
                    playlistDurationComplete = !playlistHasMore && !isOfflineRemote
                    playlistTrackCount = songItems.size
                    isPlaylistBookmarked = localPlaylist.playlist.bookmarkedAt != null
                    unfilteredPlaylistData = mapOf("header" to listOf(headerItem), "songs" to songItems)
                    playlistData = unfilteredPlaylistData.withoutBlockedContent()
                }
                if (localPlaylist.playlist.isLocal || localPlaylist.playlist.browseId == null ||
                    (
                        !forceRefresh && PlaybackNetworkStateStore.current.connected &&
                            hasCompleteStoredPlaylist(localPlaylist.playlist, songItems)
                    )
                ) {
                    return
                }
                if (isOfflineRemote) {
                    deferredOffline = selectedPlaylistId == id && playlistHasMore
                    return
                }
            }

            if (localPlaylist == null) {
                emptyHistoryPlaylist(id)?.let { header ->
                    if (selectedPlaylistId == id) {
                        playlistHasMore = false
                        playlistTrackCount = 0
                        isPlaylistBookmarked = false
                        playlistDurationComplete = true
                        unfilteredPlaylistData = mapOf("header" to listOf(header), "songs" to emptyList())
                        playlistData = unfilteredPlaylistData
                    }
                    return
                }
            }
            val targetFetchId = localPlaylist?.playlist?.browseId ?: id
            val loadedPage =
                withContext(Dispatchers.IO) {
                    database.loadAndCachePlaylistPage(repository(), targetFetchId) { firstPage ->
                        val customCover = database.dao().findPlaylistEntity(id)?.customThumbnailUrl
                        val header = firstPage.sections["header"]?.firstOrNull() as? PlaylistItem
                        val sections =
                            if (customCover != null && header != null) {
                                firstPage.sections +
                                    ("header" to listOf(header.copy(thumbnail = customCover, customThumbnail = customCover)))
                            } else {
                                firstPage.sections
                            }
                        withContext(Dispatchers.Main) {
                            if (selectedPlaylistId == id) {
                                if (playlistHasMore || unfilteredPlaylistData.playlistSongs().isEmpty()) {
                                    playlistHasMore = firstPage.hasMore
                                    playlistDurationComplete = !firstPage.hasMore && !firstPage.isOffline
                                    playlistTrackCount = firstPage.songs.size
                                    unfilteredPlaylistData =
                                        sections.withPlaylistSongs(
                                            sections.playlistSongs().preservePlaylistOccurrenceMappings(invocationPlaylistSongs),
                                        )
                                    playlistData = unfilteredPlaylistData.withoutBlockedContent()
                                }
                            }
                        }
                    }
                }
            val unfilteredResult =
                loadedPage.sections.let { sections ->
                    sections.withPlaylistSongs(
                        sections.playlistSongs().preservePlaylistOccurrenceMappings(invocationPlaylistSongs),
                    )
                }
            val playlist = unfilteredResult["header"]?.firstOrNull() as? PlaylistItem
            val storedCustom =
                withContext(Dispatchers.IO) {
                    val entity =
                        database.dao().findPlaylistEntity(id)
                            ?: database.dao().findPlaylistEntity(id.removePrefix("VL"))
                    entity?.customThumbnailUrl
                }
            val effectivePlaylist =
                if (storedCustom.isNullOrBlank()) {
                    playlist
                } else {
                    playlist?.copy(thumbnail = storedCustom, customThumbnail = storedCustom)
                }
            val isBookmarked =
                if (effectivePlaylist == null) {
                    false
                } else {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            val entity =
                                database.dao().findPlaylistEntity(id)
                                    ?: database.dao().findPlaylistEntity(id.removePrefix("VL"))
                            entity?.let {
                                if (!loadedPage.isOffline) {
                                    database.dao().update(
                                        it.copy(
                                            name = effectivePlaylist.title,
                                            description = effectivePlaylist.description,
                                            thumbnailUrl = playlist?.thumbnail ?: it.thumbnailUrl,
                                            isEditable = effectivePlaylist.isEditable,
                                        ),
                                    )
                                }
                            }
                            entity?.bookmarkedAt != null
                        }
                    }.getOrDefault(false)
                }
            if (selectedPlaylistId == id) {
                playlistHasMore = false
                playlistDurationComplete = !loadedPage.hasMore && !loadedPage.isOffline
                playlistTrackCount = unfilteredResult.playlistSongs().size
                isPlaylistBookmarked = isBookmarked
                unfilteredPlaylistData =
                    if (effectivePlaylist == null) {
                        unfilteredResult
                    } else {
                        unfilteredResult + ("header" to listOf(effectivePlaylist))
                    }
                playlistData = unfilteredPlaylistData.withoutBlockedContent()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (selectedPlaylistId == id) {
                if (e is PlaylistNotFoundException) {
                    playlistData = emptyMap()
                    unfilteredPlaylistData = emptyMap()
                    isPlaylistBookmarked = false
                }
                playlistLoadError = e
            }
        } finally {
            if (selectedPlaylistId == id && currentCoroutineContext().isActive) {
                isPlaylistLoading = false
                isPlaylistOfflineDeferred = deferredOffline
            }
        }
    }

    fun withCompletePlaylist(
        allowPartialWhenOffline: Boolean = false,
        action: (List<SongItem>) -> Unit,
    ) {
        val id = selectedPlaylistId ?: return
        AppState.scope.launch {
            val complete =
                if (allowPartialWhenOffline && !PlaybackNetworkStateStore.current.connected) {
                    if (playlistData.playlistSongs().isEmpty()) {
                        playlistLoadJob?.join()
                    }
                    playlistData.playlistSongs().isNotEmpty() || !playlistHasMore
                } else {
                    if (playlistHasMore && playlistLoadJob?.isActive != true && PlaybackNetworkStateStore.current.connected) {
                        fetchPlaylistData(
                            id = id,
                            thumbnailHint = pendingPlaylistThumbnail,
                            addToHistory = false,
                            forceRefresh = true,
                        )
                    }
                    awaitCompletePlaylist(playlistLoadJob) { playlistHasMore }
                }
            if (selectedPlaylistId == id && complete) {
                action(playlistData.playlistSongs())
            }
        }
    }

    private var bookmarkJob: Job? = null

    fun toggleSelectedPlaylistBookmark() {
        if (bookmarkJob?.isActive == true) return
        val id = selectedPlaylistId ?: return
        val playlist = playlistData["header"]?.firstOrNull() as? PlaylistItem ?: return
        val bookmarked = !isPlaylistBookmarked
        val songCount = playlistTrackCount.takeUnless { playlistHasMore }
        bookmarkJob =
            AppState.scope.launch {
                val result =
                    withContext(Dispatchers.IO) {
                        setStoredPlaylistBookmarked(database, GlobalYouTubeRepository.instance, id, playlist, bookmarked, songCount)
                    }
                if (result.isSuccess) {
                    if (selectedPlaylistId == id) {
                        isPlaylistBookmarked = bookmarked
                        LibraryContentState.fetchLibraryData()
                    }
                    if (bookmarked && Settings.shared.autoDownloadSavedCollections) {
                        downloadBookmarkedPlaylist(id)
                    }
                } else if (selectedPlaylistId == id) {
                    AppState.snackbarHostState.showSnackbar(getString(Res.string.error_occurred))
                }
            }
    }

    private fun downloadBookmarkedPlaylist(id: String) {
        val activeLoad = playlistLoadJob.takeIf { selectedPlaylistId == id }
        AppState.scope.launch {
            try {
                activeLoad?.join()
                val playlist =
                    withContext(Dispatchers.IO) {
                        database.dao().playlist(id).first()
                            ?: database.dao().playlistByBrowseId(id.removePrefix("VL")).first()
                            ?: database.dao().playlistByBrowseId(id).first()
                    }
                val storedSongs =
                    playlist
                        ?.let {
                            withContext(Dispatchers.IO) {
                                database
                                    .dao()
                                    .playlistSongs(it.id)
                                    .first()
                                    .map { song -> song.toSongItem() }
                            }
                        }.orEmpty()
                val songs =
                    if (playlist?.playlist?.isLocal == true) {
                        storedSongs
                    } else if (playlist != null && hasCompleteStoredPlaylist(playlist.playlist, storedSongs)) {
                        storedSongs
                    } else {
                        withContext(Dispatchers.IO) {
                            val repository = GlobalYouTubeRepository.instance
                            val firstPage = database.loadAndCachePlaylistPage(repository, id)
                            if (firstPage.hasMore) {
                                repository.completePlaylistPage(firstPage, applyContentFilters = false).songs
                            } else {
                                firstPage.songs
                            }
                        }
                    }
                DownloadManager.downloadAll(BlockedContent.filterSongs(songs))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppState.snackbarHostState.showSnackbar(getString(Res.string.error_occurred))
            }
        }
    }

    fun restoreAlbum(id: String): Boolean {
        if (albumLoadFailed || !canRestoreAlbum(albumPageData, id, albumSession, GlobalYouTube.innerTube.sessionSnapshot())) return false
        selectedAlbumId = id
        return true
    }

    fun openSongAlbum(song: SongItem) {
        val session = GlobalYouTube.innerTube.sessionSnapshot()
        AppState.scope.launch {
            val album = withContext(Dispatchers.IO) { GlobalYouTubeRepository.instance.resolveSongAlbum(song) }
            currentCoroutineContext().ensureActive()
            val current = GlobalYouTube.innerTube.sessionSnapshot()
            if ((current != session && !current.isDelegationInstallationOf(session) && !current.isVisitorPublicationOf(session)) ||
                PlayerState.currentTrack?.id != song.id
            ) {
                return@launch
            }
            val id = album?.id
            if (id == null) {
                AppState.snackbarHostState.showSnackbar(getString(Res.string.error_occurred))
            } else {
                fetchAlbumData(id)
            }
        }
    }

    fun fetchAlbumData(
        id: String,
        addToHistory: Boolean = true,
        artworkSource: String? = null,
    ) {
        PodcastState.clear()
        if (addToHistory) DesktopNavigation.navigate(Screen.Album(id, artworkSource = artworkSource))
        PlayerState.exitExpanded()
        selectedAlbumId = id
        var session = GlobalYouTube.innerTube.sessionSnapshot()

        fun retainSession(): Boolean {
            val current = GlobalYouTube.innerTube.sessionSnapshot()
            if (selectedAlbumId != id ||
                (current != session && !current.isDelegationInstallationOf(session) && !current.isVisitorPublicationOf(session))
            ) {
                return false
            }
            session = current
            return true
        }
        albumSession = null
        albumPageData = null
        unfilteredAlbumPageData = null
        selectedLocalPlaylist = null
        ArtistState.selectedArtistId = null
        selectedPlaylistId = null
        albumLoadFailed = false
        isAlbumLoading = true
        albumLoadJob?.cancel()
        albumLoadJob =
            AppState.scope.launch {
                var firstPage: AlbumPage? = null
                try {
                    GlobalYouTubeRepository.instance
                        .getAlbumPages(id, loadAllPages = false, applyContentFilters = false)
                        .collect { result ->
                            if (!retainSession()) return@collect
                            firstPage = result
                            val cursor = result.playlistPage
                            val page =
                                if (cursor?.hasMore == true) {
                                    val complete =
                                        withContext(Dispatchers.IO) {
                                            GlobalYouTubeRepository.instance.completePlaylistPage(cursor, applyContentFilters = false)
                                        }
                                    result.copy(songs = complete.songs, playlistPage = complete)
                                } else {
                                    result
                                }
                            if (retainSession()) {
                                unfilteredAlbumPageData = page
                                albumSession = session
                                albumPageData = BlockedContent.filterAlbumPage(page)
                                isAlbumLoading = false
                            }
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (error: Exception) {
                    YtLogger.e(
                        "AlbumBrowse",
                        "Album browse id=$id continuation=${firstPage != null} " +
                            "status=${(error as? InnerTubeHttpException)?.status?.value} type=${error::class.simpleName}",
                    )
                    if (retainSession()) {
                        albumLoadFailed = true
                        unfilteredAlbumPageData = firstPage
                        albumSession = session
                        albumPageData = firstPage?.let(BlockedContent::filterAlbumPage)
                        if (firstPage != null) {
                            AppState.snackbarHostState.showSnackbar(getString(Res.string.error_occurred))
                        }
                    }
                } finally {
                    if (selectedAlbumId == id && currentCoroutineContext().isActive) isAlbumLoading = false
                }
            }
    }

    fun updateSelectedPlaylist(
        name: String,
        description: String,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val id =
            selectedPlaylistId
                ?: return onResult(Result.failure(IllegalStateException("Playlist is unavailable")))
        val playlist =
            playlistData["header"]?.firstOrNull() as? PlaylistItem
                ?: return onResult(Result.failure(IllegalStateException("Playlist metadata is unavailable")))
        AppState.scope.launch {
            val normalizedName = name.trim()
            val normalizedDescription = description.trim()
            if (normalizedName.isEmpty()) {
                onResult(Result.failure(IllegalArgumentException()))
                return@launch
            }
            val result =
                withContext(Dispatchers.IO) {
                    updateStoredPlaylist(
                        database = database,
                        repository = GlobalYouTubeRepository.instance,
                        id = id,
                        currentName = playlist.title,
                        currentDescription = playlist.description,
                        name = normalizedName,
                        description = normalizedDescription,
                    )
                }
            if (result.isSuccess || result.exceptionOrNull() is PlaylistPartiallyUpdatedException) {
                val thumbnail = pendingPlaylistThumbnail
                fetchPlaylistData(id, thumbnail, addToHistory = false)
                LibraryContentState.fetchLibraryData()
            }
            onResult(result)
        }
    }

    fun deleteSelectedPlaylist(
        id: String,
        onResult: (Result<Unit>) -> Unit,
    ) {
        if (selectedPlaylistId != id) return onResult(Result.failure(IllegalStateException("Playlist is unavailable")))
        playlistLoadJob?.cancel()
        isPlaylistLoading = false
        AppState.scope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    deleteStoredPlaylist(database, GlobalYouTubeRepository.instance, id)
                }
            if (result.isSuccess) {
                if (selectedPlaylistId == id) {
                    selectedPlaylistId = null
                    unfilteredPlaylistData = emptyMap()
                    playlistData = emptyMap()
                }
                LibraryContentState.fetchLibraryData()
            }
            onResult(result)
        }
    }

    fun setSelectedPlaylistCover(
        coverUrl: String,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val id =
            selectedPlaylistId
                ?: return onResult(Result.failure(IllegalStateException("Playlist is unavailable")))
        AppState.scope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    setStoredPlaylistCover(
                        database,
                        id,
                        coverUrl,
                        playlistData["header"]?.firstOrNull() as? PlaylistItem,
                    )
                }
            if (result.isSuccess) {
                fetchPlaylistData(id, pendingPlaylistThumbnail, addToHistory = false)
                LibraryContentState.fetchLibraryData()
            }
            onResult(result)
        }
    }

    fun uploadSelectedPlaylistCover(
        image: ByteArray,
        onResult: (Result<String?>) -> Unit,
    ) {
        val id =
            selectedPlaylistId
                ?: return onResult(Result.failure(IllegalStateException("Playlist is unavailable")))
        AppState.scope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    uploadStoredPlaylistCover(
                        database,
                        GlobalYouTubeRepository.instance,
                        id,
                        image,
                        playlistData["header"]?.firstOrNull() as? PlaylistItem,
                    )
                }
            if (result.isSuccess) {
                fetchPlaylistData(id, pendingPlaylistThumbnail, addToHistory = false)
                LibraryContentState.fetchLibraryData()
            }
            onResult(result)
        }
    }

    fun removeSelectedPlaylistCover(
        removeFromYouTube: Boolean,
        onResult: (Result<String?>) -> Unit,
    ) {
        val id =
            selectedPlaylistId
                ?: return onResult(Result.failure(IllegalStateException("Playlist is unavailable")))
        AppState.scope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    removeStoredPlaylistCover(database, GlobalYouTubeRepository.instance, id, removeFromYouTube = removeFromYouTube)
                }
            if (result.isSuccess) {
                fetchPlaylistData(id, addToHistory = false)
                LibraryContentState.fetchLibraryData()
            }
            onResult(result)
        }
    }

    fun removeSong(song: SongItem) = removeSongs(listOf(song))

    fun removeSongs(
        songs: List<SongItem>,
        onResult: (Result<Unit>) -> Unit = {},
    ) {
        val playlistId = selectedPlaylistId ?: return onResult(Result.failure(IllegalStateException("Playlist is unavailable")))
        if (songs.isEmpty()) return onResult(Result.success(Unit))
        AppState.scope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    removeSongsFromStoredPlaylist(
                        database = database,
                        repository = GlobalYouTubeRepository.instance,
                        playlistId = playlistId,
                        songs = songs,
                    )
                }
            if (result.isSuccess && selectedPlaylistId == playlistId) {
                val previousCount = unfilteredPlaylistData.playlistSongs().size
                unfilteredPlaylistData = unfilteredPlaylistData.removePlaylistSongs(songs)
                val removedCount = previousCount - unfilteredPlaylistData.playlistSongs().size
                playlistTrackCount = (playlistTrackCount - removedCount).coerceAtLeast(0)
                playlistData = unfilteredPlaylistData.withoutBlockedContent()
            }
            onResult(result)
            if (result.exceptionOrNull() is PlaylistNotFoundException && selectedPlaylistId == playlistId) {
                playlistData = emptyMap()
                unfilteredPlaylistData = emptyMap()
                isPlaylistBookmarked = false
                playlistLoadError = result.exceptionOrNull() as? PlaylistNotFoundException
            }
            if (result.isFailure) {
                AppState.snackbarHostState.showSnackbar(
                    getString(
                        when (result.exceptionOrNull()) {
                            is PlaylistNotFoundException -> Res.string.playlist_removed_from_youtube
                            else -> Res.string.error_occurred
                        },
                    ),
                )
            }
        }
    }

    fun moveSong(
        song: SongItem,
        offset: Int,
    ) {
        val songs = playlistData.playlistSongs()
        val from =
            songs.indexOfFirst {
                when {
                    song.playlistLocalMappingId != null -> it.playlistLocalMappingId == song.playlistLocalMappingId
                    song.playlistSetVideoId != null -> it.playlistSetVideoId == song.playlistSetVideoId
                    else -> it.id == song.id
                }
            }
        if (from < 0) return
        val to = (from + offset).coerceIn(0, songs.lastIndex)
        moveDisplayedSong(from, to)
        commitPendingReorder()
    }

    fun moveDisplayedSong(
        from: Int,
        to: Int,
        selectedSongs: List<SongItem> = emptyList(),
    ) {
        val playlistId = selectedPlaylistId ?: return
        if (playlistHasMore || isPlaylistReordering) return
        val songs = playlistData.playlistSongs()
        if (from == to) return
        val song = songs.getOrNull(from) ?: return
        val target = songs.getOrNull(to) ?: return
        val source = unfilteredPlaylistData.playlistSongs()
        val selected = source.indices.filterTo(mutableSetOf()) { source[it] in selectedSongs }
        val reordered = source.moveSelection(source.indexOf(song), source.indexOf(target), selected)
        if (reordered == source) return
        val previous = pendingPlaylistReorder?.takeIf { it.playlistId == playlistId }
        val previousData = previous?.previousData ?: unfilteredPlaylistData
        val moving = previous?.movingSongs.orEmpty() + if (song in selectedSongs) selectedSongs else listOf(song)
        val moves = previousData.reorderPlaylistSongs(reordered, moving) ?: return
        val preview = moves.lastOrNull()?.sections ?: previousData
        pendingPlaylistReorder = PendingPlaylistReorder(playlistId, moves, moving, previousData)
        unfilteredPlaylistData = preview
        playlistData = unfilteredPlaylistData.withoutBlockedContent()
    }

    fun commitPendingReorder() {
        if (isPlaylistReordering) return
        val pending = pendingPlaylistReorder ?: return
        pendingPlaylistReorder = null
        isPlaylistReordering = true
        val olderLoad = playlistLoadJob?.takeIf { it.isActive && selectedPlaylistId == pending.playlistId }
        AppState.scope.launch {
            try {
                // A load that started before this move would store the old order over it.
                if (olderLoad != null) {
                    olderLoad.cancelAndJoin()
                    if (playlistLoadJob === olderLoad) isPlaylistLoading = false
                }
                val result =
                    withContext(Dispatchers.IO) {
                        try {
                            for (move in pending.moves) {
                                if (move.localMappingId != null) {
                                    moveSongInLocalPlaylist(
                                        database,
                                        pending.playlistId,
                                        move.localMappingId,
                                        move.successorLocalMappingId,
                                    )
                                } else {
                                    commitRemotePlaylistReorder(database, pending.playlistId, move) {
                                        GlobalYouTubeRepository.instance.movePlaylistSong(
                                            pending.playlistId,
                                            checkNotNull(move.setVideoId),
                                            move.successorSetVideoId,
                                        )
                                    }
                                }.getOrThrow()
                            }
                            Result.success(Unit)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            Result.failure(error)
                        }
                    }
                if (selectedPlaylistId != pending.playlistId) return@launch
                if (result.isFailure) {
                    if (unfilteredPlaylistData === pending.moves.lastOrNull()?.sections) {
                        unfilteredPlaylistData = pending.previousData
                        playlistData = unfilteredPlaylistData.withoutBlockedContent()
                    }
                    if (pending.moves.size > 1) fetchPlaylistData(pending.playlistId, addToHistory = false, forceRefresh = true)
                    playlistLoadError = result.exceptionOrNull() as? Exception
                }
            } finally {
                isPlaylistReordering = false
            }
        }
    }

    suspend fun getPlaylistSuggestions(): YouTubeRepository.PlaylistSuggestions? {
        val id = selectedPlaylistId ?: return null
        return withContext(Dispatchers.IO) {
            val remoteId =
                database.dao().findPlaylistEntity(id)?.browseId
                    ?: id.takeUnless { it.startsWith("LP") }
                    ?: return@withContext null
            try {
                GlobalYouTubeRepository.instance.getPlaylistSuggestions(remoteId)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                YtLogger.e("PlaylistSuggestions", "Playlist suggestions failed type=${error::class.simpleName}")
                null
            }
        }
    }

    fun addSong(
        song: SongItem,
        allowDuplicate: Boolean,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val playlistId =
            selectedPlaylistId
                ?: return onResult(Result.failure(IllegalStateException("Playlist is unavailable")))
        AppState.scope.launch {
            var stored = false
            val result =
                try {
                    withContext(Dispatchers.IO) {
                        stored = database.dao().findPlaylistEntity(playlistId) != null || playlistId.startsWith("LP")
                        if (stored) {
                            addSongToStoredPlaylist(database, GlobalYouTubeRepository.instance, playlistId, song, allowDuplicate)
                        } else {
                            GlobalYouTubeRepository.instance.addToPlaylist(playlistId, song.id, allowDuplicate = allowDuplicate)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            if (result.isSuccess && selectedPlaylistId == playlistId) {
                fetchPlaylistData(playlistId, pendingPlaylistThumbnail, addToHistory = false, forceRefresh = !stored)
            }
            onResult(result)
        }
    }

    fun playAlbum(albumId: String) {
        val generation = PlayerState.reserveExplicitPlaybackGeneration()
        val replacementGeneration = PlayerState.playbackReplacementGeneration
        AppState.scope.launch(Dispatchers.IO) {
            val songs =
                runCatchingCancellable { GlobalYouTubeRepository.instance.getAlbum(albumId)?.songs }
                    .getOrNull()
                    .orEmpty()
            withContext(Dispatchers.Main) {
                if (generation != PlayerState.explicitPlaybackGeneration) return@withContext
                val first = songs.firstOrNull { !it.isUnavailable }
                if (first == null) {
                    AppState.snackbarHostState.showSnackbar(getString(Res.string.error_occurred))
                } else {
                    PlayerState.playTrack(
                        first,
                        songs,
                        mixingOrigin = albumMixId(albumId),
                        advanceGeneration = false,
                        expectedReplacementGeneration = replacementGeneration,
                    )
                }
            }
        }
    }

    private fun Song.isAvailableOffline(availableSongIds: Set<String>?): Boolean =
        song.isLocal || if (availableSongIds != null) id in availableSongIds else song.isDownloaded || song.isCached

    private fun applyBlockedContentFilter() {
        playlistData = unfilteredPlaylistData.withoutBlockedContent()
        albumPageData = unfilteredAlbumPageData?.let(BlockedContent::filterAlbumPage)
    }

    private fun Map<String, List<YTItem>>.withoutBlockedContent(): Map<String, List<YTItem>> =
        mapValues { (title, items) -> if (title == "header") items else BlockedContent.filterItems(items) }

    private fun Map<String, List<YTItem>>.withPlaylistSongs(songs: List<SongItem>): Map<String, List<YTItem>> {
        if (containsKey("Tracks")) return this + ("Tracks" to songs) + ("Continuation" to emptyList())
        if (containsKey("Continuation")) return this + ("Continuation" to songs)
        return mapValues { (title, items) ->
            if (title.equals("header", ignoreCase = true) || title.contains("suggest", ignoreCase = true)) {
                items
            } else {
                items.filterNot { it is SongItem || it is EpisodeItem }
            }
        }.filterValues { it.isNotEmpty() } + ("songs" to songs)
    }
}

internal fun canRestoreAlbum(
    page: AlbumPage?,
    id: String,
    loadedSession: InnerTube.SessionSnapshot?,
    currentSession: InnerTube.SessionSnapshot,
): Boolean = page?.album?.id == id && page.playlistPage?.hasMore != true && loadedSession == currentSession
