package com.metrolist.shared.viewmodels

import androidx.compose.runtime.snapshotFlow
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.auth.YouTubeSyncState
import com.metrolist.shared.auth.hasSupportedYouTubeAuthCookie
import com.metrolist.shared.auth.requestDelegatedSessionResolution
import com.metrolist.shared.auth.storedDelegatedSessionId
import com.metrolist.shared.constants.AlbumFilter
import com.metrolist.shared.constants.ArtistFilter
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.daos.DatabaseDao
import com.metrolist.shared.db.daos.SongSearchRow
import com.metrolist.shared.db.daos.matchesNormalizedQuery
import com.metrolist.shared.db.entities.Album
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.db.entities.Song
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.db.preserveKnownPlaylistEditability
import com.metrolist.shared.db.refreshHistoryPlaylists
import com.metrolist.shared.db.repairRemotePlaylistMembership
import com.metrolist.shared.db.syncRemoteLibraryItems
import com.metrolist.shared.db.syncRemotePlaylists
import com.metrolist.shared.db.synchronizeUploadedSongs
import com.metrolist.shared.db.toLibraryArtistItems
import com.metrolist.shared.db.withDatabaseTransaction
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.BrowseItem
import com.metrolist.shared.model.EpisodeItem
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.PodcastItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.albumLibraryKey
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.model.librarySearchKey
import com.metrolist.shared.model.parseDisplayCount
import com.metrolist.shared.model.playlistLibraryKey
import com.metrolist.shared.model.withDownloadsPlayable
import com.metrolist.shared.network.isHttpTransportException
import com.metrolist.shared.playlist.LibraryBookmarkMutations
import com.metrolist.shared.playlist.LibraryBookmarkSnapshot
import com.metrolist.shared.playlist.LibraryDeletionTracker
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.PodcastLibrary
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.storage.DownloadedAlbums
import com.metrolist.shared.storage.DownloadedPlaylists
import com.metrolist.shared.storage.trackedDownloadPlaylistId
import com.metrolist.shared.utils.normalizeForSearch
import com.metrolist.shared.youtube.logging.YtLogger
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

const val LIBRARY_REFRESH_TTL_MILLIS = 5 * 60 * 1000L
const val LIBRARY_SEARCH_DEBOUNCE_MILLIS = 300L
internal const val LIBRARY_SEARCH_PAGE_SIZE = 200

internal enum class LocalLibraryCollection(
    val tables: Set<String>,
) {
    PLAYLISTS(setOf("playlist", "playlist_song_map", "song", "album", "song_album_map", "cached_audio")),
    SONGS(setOf("song", "artist", "song_artist_map", "album", "song_album_map", "format", "playlist", "playlist_song_map", "cached_audio")),
    EPISODES(setOf("song", "artist", "song_artist_map", "album", "song_album_map", "format")),
    ARTISTS(setOf("artist", "song_artist_map", "song")),
    ALBUMS(setOf("album", "album_artist_map", "artist", "song", "song_album_map", "playlist", "playlist_song_map", "cached_audio")),
    PODCASTS(setOf("podcast")),
}

// A refresh makes ~100 requests; retry the whole sync quietly before reporting a blip as a failure.
private val LIBRARY_SYNC_RETRY_DELAYS = listOf(5.seconds, 15.seconds, 45.seconds)
private val OFFLINE_SYNC_RETRY_INTERVAL = 5.minutes

fun shouldRefreshLibrary(
    nowEpochMillis: Long,
    lastRefreshEpochMillis: Long,
): Boolean = lastRefreshEpochMillis <= 0L || nowEpochMillis - lastRefreshEpochMillis >= LIBRARY_REFRESH_TTL_MILLIS

fun mergeLibraryItems(
    local: List<YTItem>,
    remote: List<YTItem>,
    downloadedKeys: Set<String> = emptySet(),
): List<YTItem> {
    val localByKey = local.associateBy(::libraryItemKey)
    return (remote + local)
        .distinctBy(::libraryItemKey)
        .map { item -> item.withLibraryMetadata(localByKey[libraryItemKey(item)]).withDownloadedState(downloadedKeys) }
}

private fun YTItem.withDownloadedState(downloadedKeys: Set<String>): YTItem =
    when {
        this is PlaylistItem && !isDownloaded && "playlist:${id.removePrefix("VL")}" in downloadedKeys -> copy(isDownloaded = true)
        this is AlbumItem && !isDownloaded && "album:$id" in downloadedKeys -> copy(isDownloaded = true)
        else -> this
    }

private fun YTItem.withLibraryMetadata(local: YTItem?): YTItem =
    when {
        this is SongItem && local is SongItem -> {
            copy(
                downloadedAt = local.downloadedAt,
                libraryAddedAt = local.libraryAddedAt ?: libraryAddedAt,
                libraryUpdatedAt = local.libraryUpdatedAt ?: libraryUpdatedAt,
            )
        }

        this is ArtistItem && local is ArtistItem -> {
            copy(
                songCount = local.songCount ?: songCount,
                playtime = local.playtime ?: playtime,
                libraryAddedAt = local.libraryAddedAt,
                libraryUpdatedAt = local.libraryUpdatedAt,
            )
        }

        this is AlbumItem && local is AlbumItem -> {
            copy(
                artists = artists.ifEmpty { local.artists },
                isDownloaded = local.isDownloaded,
                songCount = local.songCount ?: songCount,
                duration = local.duration ?: duration,
                playtime = local.playtime ?: playtime,
                libraryAddedAt = local.libraryAddedAt,
                libraryUpdatedAt = local.libraryUpdatedAt,
            )
        }

        this is PlaylistItem && local is PlaylistItem -> {
            copy(
                // Every refresh stores the remote name, so a different stored name is from a later rename.
                title = local.title,
                thumbnail = local.customThumbnail ?: thumbnail ?: local.thumbnail,
                isLocal = local.isLocal,
                artworkThumbnails = local.artworkThumbnails,
                customThumbnail = local.customThumbnail,
                isDownloaded = local.isDownloaded,
                author = author ?: local.author,
                songCount = local.songCount ?: songCount,
                playtime = local.playtime ?: playtime,
                libraryAddedAt = local.libraryAddedAt,
                libraryUpdatedAt = local.libraryUpdatedAt,
            )
        }

        this is PodcastItem && local is PodcastItem -> {
            copy(
                libraryAddedAt = local.libraryAddedAt,
                libraryUpdatedAt = local.libraryUpdatedAt,
            )
        }

        else -> {
            this
        }
    }

@OptIn(FlowPreview::class)
class LibraryViewModel(
    private val scope: CoroutineScope,
    private val database: MusicDatabase? = null,
    private val downloadedSongIds: Flow<Set<String>>? = null,
    private val repository: YouTubeRepository = GlobalYouTubeRepository.instance,
    private val downloadedSongDates: Flow<Map<String, Long>>? = null,
    private val syncRetryDelays: List<Duration> = LIBRARY_SYNC_RETRY_DELAYS,
) {
    private val _uiState = MutableStateFlow(LibraryUiState(isLoading = database != null))
    private var downloadedKeys: Set<String> = emptySet()
    val uiState: StateFlow<LibraryUiState> = _uiState.asStateFlow()
    val presentation = LibraryPresentation()
    private val localActive = MutableStateFlow(false)
    private val localReloads = Channel<Unit>(Channel.CONFLATED)
    private val pendingLocalCollections = MutableStateFlow(LocalLibraryCollection.entries.toSet())

    @Volatile private var localReloadNeeded = true
    private var hasLoadedLocal = false
    private var localItems = emptyMap<LocalLibraryCollection, List<YTItem>>()
    private var localCollectionSongs = emptyList<SongItem>()
    private var localDownloadedSongs = emptyList<SongItem>()
    private var localDownloadedAlbums = emptyList<AlbumItem>()
    private var localDownloadedAlbumSongIds = emptyMap<String, List<String>>()
    private var localDownloadedPlaylistSongIds = emptyMap<String, List<String>>()
    private var localItemsAccountKey: String? = null
    private var loggedPlaylistCounts: String? = null
    private var localItemsPageId: String? = null
    private var localItemsDeletionVersion = -1L
    private var localItemsRemoteRevision = -1L
    private var localItemsBookmarkSnapshot: LibraryBookmarkSnapshot? = null
    private var lastLoadedAlbumFilter: AlbumFilter? = null
    private var cachedAlbumPageItems = emptyList<AlbumItem>()
    private var lastLoadedArtistFilter: ArtistFilter? = null
    private var cachedSongArtists = emptyList<ArtistItem>()

    private fun markLocalDirty(collections: Set<LocalLibraryCollection> = LocalLibraryCollection.entries.toSet()) {
        if (LocalLibraryCollection.SONGS in collections) {
            songsInvalidationGeneration++
            preparedSearchIds = null
        }
        if (collections.isNotEmpty()) {
            pendingLocalCollections.update { it + collections }
        }
        localReloadNeeded = true
        if (localActive.value) localReloads.trySend(Unit)
    }

    private fun requestLocalReload(collections: Set<LocalLibraryCollection> = LocalLibraryCollection.entries.toSet()) {
        markLocalDirty(collections)
    }

    private fun needsLocalReload(): Boolean =
        !hasLoadedLocal ||
            localReloadNeeded ||
            pendingLocalCollections.value.isNotEmpty() ||
            localItemsAccountKey != currentLibraryAccountKey() ||
            localItemsPageId != localLibraryPageId() ||
            localItemsDeletionVersion != playlistDeletionVersion ||
            localItemsRemoteRevision != cachedRemoteRevision ||
            localItemsBookmarkSnapshot != LibraryBookmarkMutations.capture() ||
            lastLoadedAlbumFilter != Settings.shared.albumFilter ||
            lastLoadedArtistFilter != Settings.shared.artistFilter

    private var reconciliationFilter: LibraryReconciliationFilter? = null

    private data class SearchRequest(
        val query: String = "",
        val descending: Boolean = false,
        val revision: Long = 0L,
    )

    private val searchRequest = MutableStateFlow(SearchRequest())
    private var loadedSearchRequest: SearchRequest? = null
    private var preparedSearchIds: List<String>? = null
    private var preparedSearchSongsGeneration = -1L
    private var songsInvalidationGeneration = 0L
    private var searchPageJob: Job? = null
    private val _contentSearchHasMore = MutableStateFlow(false)
    val contentSearchHasMore = _contentSearchHasMore.asStateFlow()
    private val _contentMatchedSongs = MutableStateFlow<List<SongItem>>(emptyList())
    val contentMatchedSongs: StateFlow<List<SongItem>> = _contentMatchedSongs.asStateFlow()
    private var hasRefreshedAfterHomeLoaded = false
    private var refreshInProgress = false
    private var countResolutionJob: Job? = null
    private var syncRetryJob: Job? = null
    private var pendingRefresh = false
    private var refreshGeneration = 0L
    private var playlistDeletionVersion = 0L
    private var cachedRemoteRevision = 0L
    private var cachedRemoteItems: List<YTItem> = emptyList()
    private var cachedRemoteAccountKey: String? = null
    private var observedAccountKey = Settings.shared.lastLibraryRefreshAccount.ifBlank { currentLibraryAccountKey() }
    private var observedPageId = localLibraryPageId()
    private var cachedBookmarkSnapshot = LibraryBookmarkMutations.capture()

    fun setActive(active: Boolean) {
        val wasActive = localActive.value
        localActive.value = active
        if (active && !wasActive && PlaybackNetworkStateStore.current.connected && repository.canManagePlaylists()) {
            refresh(force = false)
        }
        if (!active) {
            searchPageJob?.cancel()
            loadedSearchRequest = null
            preparedSearchIds = null
        }
    }

    fun setSearchQuery(query: String) {
        updateSearchRequest(searchRequest.value.copy(query = query))
    }

    fun setSearchDescending(descending: Boolean) {
        updateSearchRequest(searchRequest.value.copy(descending = descending))
    }

    private fun updateSearchRequest(request: SearchRequest) {
        if (searchRequest.value == request) return
        searchPageJob?.cancel()
        loadedSearchRequest = null
        preparedSearchIds = null
        _contentMatchedSongs.value = emptyList()
        _contentSearchHasMore.value = false
        searchRequest.value = request.copy(revision = request.revision + 1L)
    }

    // Desktop keeps download dates outside Room, so search pages need the same hydration as library rows.
    private suspend fun List<SongItem>.withDownloadDates(): List<SongItem> {
        val dates = downloadedSongDates?.first() ?: return this
        return map { it.copy(downloadedAt = dates[it.id]) }
    }

    fun loadMoreContentMatches() {
        val request = loadedSearchRequest ?: return
        if (!localActive.value || !_contentSearchHasMore.value || searchPageJob?.isActive == true) return
        searchPageJob =
            scope.launch {
                val offset = _contentMatchedSongs.value.size
                val currentSongsGeneration = songsInvalidationGeneration
                val allIds =
                    preparedSearchIds
                        ?.takeIf { preparedSearchSongsGeneration == currentSongsGeneration }
                        ?: database
                            ?.let { contentMatchedSongIds(it, request.query, descending = request.descending) }
                            .orEmpty()
                            .also { ids ->
                                if (loadedSearchRequest == request &&
                                    searchRequest.value == request &&
                                    songsInvalidationGeneration == currentSongsGeneration
                                ) {
                                    preparedSearchIds = ids
                                    preparedSearchSongsGeneration = currentSongsGeneration
                                }
                            }
                val pageIds = allIds.drop(offset).take(LIBRARY_SEARCH_PAGE_SIZE)
                val page =
                    database
                        ?.let { hydrateContentMatchedSongs(it, pageIds) }
                        .orEmpty()
                        .withDownloadDates()
                if (loadedSearchRequest == request && searchRequest.value == request) {
                    _contentMatchedSongs.value += page
                    _contentSearchHasMore.value = offset + pageIds.size < allIds.size
                }
            }
    }

    fun onItemDeleted(item: YTItem) {
        if (item is PlaylistItem) {
            onPlaylistDeleted(item.id)
            return
        }
        if (item is SongItem) {
            preparedSearchIds = preparedSearchIds?.filterNot { it == item.id }
        }
        val key = libraryItemKey(item)
        cachedRemoteItems = cachedRemoteItems.filterNot { libraryItemKey(it) == key }
        cachedRemoteRevision++
        _uiState.update { current ->
            current.copy(
                items = current.items.filterNot { libraryItemKey(it) == key },
                albums = current.albums.filterNot { libraryItemKey(it) == key },
                artists = current.artists.filterNot { libraryItemKey(it) == key },
            )
        }
    }

    fun onPlaylistDeleted(id: String) {
        playlistDeletionVersion++
        cachedRemoteRevision++
        val normalizedId = id.removePrefix("VL")
        cachedRemoteItems =
            cachedRemoteItems.filterNot {
                it is PlaylistItem && it.id.removePrefix("VL") == normalizedId
            }
        _uiState.update { current ->
            current.copy(
                items =
                    current.items.filterNot {
                        it is PlaylistItem && it.id.removePrefix("VL") == normalizedId
                    },
            )
        }
    }

    init {
        startInvalidationObservers()
        scope.launch {
            localActive.collectLatest { active ->
                if (active) observeLocal()
            }
        }
        scope.launch {
            var initialSession = true
            repository.sessionFlow
                .map { it.delegatedSessionId to GlobalYouTube.innerTube.hasSapCookieAuth(it) }
                .distinctUntilChanged()
                .collect { (pageId, _) ->
                    refresh(force = !initialSession || pageId != null)
                    initialSession = false
                }
        }
    }

    // Track changes while inactive without running database queries until the Library screen opens.
    private fun startInvalidationObservers() {
        scope.launch {
            PodcastLibrary.libraryChanges.collect {
                markLocalDirty(setOf(LocalLibraryCollection.PODCASTS, LocalLibraryCollection.EPISODES))
            }
        }
        database?.let { db ->
            scope.launch {
                db.invalidationTracker
                    .createFlow(
                        *LocalLibraryCollection.entries
                            .flatMap { it.tables }
                            .distinct()
                            .toTypedArray(),
                        emitInitialState = false,
                    ).collect { tables ->
                        markLocalDirty(
                            LocalLibraryCollection.entries.filterTo(mutableSetOf()) { collection ->
                                collection.tables.any { it in tables }
                            },
                        )
                    }
            }
        }
        downloadedSongIds?.let { flow ->
            scope.launch {
                flow.distinctUntilChanged().drop(1).collect {
                    markLocalDirty(setOf(LocalLibraryCollection.PLAYLISTS, LocalLibraryCollection.ALBUMS, LocalLibraryCollection.SONGS))
                }
            }
        }
        downloadedSongDates?.let { flow ->
            scope.launch {
                flow.distinctUntilChanged().drop(1).collect {
                    markLocalDirty(setOf(LocalLibraryCollection.SONGS))
                }
            }
        }
        scope.launch {
            SongLikeState.likedSongsFlow.drop(1).collect {
                markLocalDirty(setOf(LocalLibraryCollection.SONGS))
            }
        }
        scope.launch {
            snapshotFlow { Settings.shared.historyPlaylistsEnabled }
                .drop(1)
                .collect { markLocalDirty(setOf(LocalLibraryCollection.PLAYLISTS)) }
        }
        scope.launch {
            snapshotFlow { Settings.shared.albumFilter to Settings.shared.artistFilter }
                .drop(1)
                .collect { markLocalDirty(emptySet()) }
        }
        scope.launch {
            snapshotFlow {
                Triple(
                    Settings.shared.showDownloadedCollectionsInLibrary,
                    Settings.shared.keepDownloadedPlaylistsJson,
                    Settings.shared.keepDownloadedAlbumsJson,
                )
            }.drop(1)
                .collect { markLocalDirty(setOf(LocalLibraryCollection.PLAYLISTS, LocalLibraryCollection.ALBUMS)) }
        }
    }

    private suspend fun observeLocal() =
        coroutineScope {
            launch {
                localReloads.receiveAsFlow().debounce(100.milliseconds).collect {
                    localReloadNeeded = false
                    loadLocal(pendingLocalCollections.getAndUpdate { emptySet() })
                }
            }
            launch {
                searchRequest
                    .debounce(LIBRARY_SEARCH_DEBOUNCE_MILLIS.milliseconds)
                    .distinctUntilChanged()
                    .collectLatest { request ->
                        val currentSongsGeneration = songsInvalidationGeneration
                        if (request.query.trim().length < 2) {
                            if (searchRequest.value == request) {
                                loadedSearchRequest = request
                                preparedSearchIds = emptyList()
                                preparedSearchSongsGeneration = currentSongsGeneration
                                _contentMatchedSongs.value = emptyList()
                                _contentSearchHasMore.value = false
                            }
                            return@collectLatest
                        }
                        val allIds =
                            database
                                ?.let { contentMatchedSongIds(it, request.query, descending = request.descending) }
                                .orEmpty()
                        val pageIds = allIds.take(LIBRARY_SEARCH_PAGE_SIZE)
                        val page =
                            database
                                ?.let { hydrateContentMatchedSongs(it, pageIds) }
                                .orEmpty()
                                .withDownloadDates()
                        if (searchRequest.value == request) {
                            loadedSearchRequest = request
                            if (songsInvalidationGeneration == currentSongsGeneration) {
                                preparedSearchIds = allIds
                                preparedSearchSongsGeneration = currentSongsGeneration
                            } else {
                                preparedSearchIds = null
                            }
                            _contentMatchedSongs.value = page
                            _contentSearchHasMore.value = allIds.size > pageIds.size
                        }
                    }
            }
            if (needsLocalReload()) localReloads.trySend(Unit)
        }

    fun refresh(force: Boolean = true) = refresh(force, retryAttempt = 0)

    private fun refresh(
        force: Boolean,
        retryAttempt: Int,
    ) {
        val requestSession = repository.sessionSnapshot()
        // Expiry clears the live session but keeps the saved login. Resume when sessionFlow reports sign-in.
        if (!GlobalYouTube.innerTube.hasSapCookieAuth(requestSession) && hasSupportedYouTubeAuthCookie(Settings.shared.innerTubeCookie)) {
            _uiState.update { it.copy(isLoading = false, isRefreshing = false) }
            return
        }
        val accountKey = currentLibraryAccountKey()
        val pageId = currentLibraryPageId()
        // A retry before the first complete sync is still on the same account.
        val accountChanged = observedAccountKey != accountKey || observedPageId != pageId
        if (accountChanged) {
            if (observedAccountKey != accountKey) LibraryDeletionTracker.clear()
            observedAccountKey = accountKey
            observedPageId = pageId
            cachedRemoteItems = emptyList()
            cachedRemoteAccountKey = null
            reconciliationFilter = null
            cachedRemoteRevision++
            Settings.shared.lastLibraryRefreshAccount = ""
            Settings.shared.lastLibraryRefreshEpoch = 0L
            _uiState.update { state ->
                state.copy(
                    items = state.items.filter { it is PlaylistItem && it.isLocal },
                    albums = emptyList(),
                    artists = emptyList(),
                    isLoading = true,
                    isRefreshing = false,
                )
            }
        }
        if (refreshInProgress) {
            if (force || accountChanged) {
                syncRetryJob?.cancel()
                syncRetryJob = null
                pendingRefresh = true
            }
            return
        }
        if (!force && !accountChanged && Settings.shared.lastLibraryRefreshAccount == accountKey &&
            !shouldRefreshLibrary(Clock.System.now().toEpochMilliseconds(), Settings.shared.lastLibraryRefreshEpoch)
        ) {
            return
        }
        syncRetryJob?.cancel()
        syncRetryJob = null
        refreshInProgress = true
        val generation = ++refreshGeneration

        fun isCurrentRefresh() =
            generation == refreshGeneration && currentLibraryAccountKey() == accountKey && currentLibraryPageId() == pageId
        countResolutionJob?.cancel()
        val deletionVersion = playlistDeletionVersion
        val scanStartedAt = Clock.System.now().toEpochMilliseconds()
        val bookmarkSnapshot = LibraryBookmarkMutations.capture()
        scope.launch {
            _uiState.update { it.copy(isLoading = it.items.isEmpty(), isRefreshing = it.items.isNotEmpty(), error = false) }
            try {
                val canReconcile = repository.canManagePlaylists()
                if (canReconcile && pageId == null) requestDelegatedSessionResolution()
                val musicResult = repository.getCompleteLibraryItemsResult(force = force)
                val (podcastsResult, episodesResult) =
                    if (canReconcile) {
                        loadPodcastLibrary(repository, canReconcile = true)
                    } else {
                        Result.success(emptyList<PodcastItem>()) to Result.success(emptyList<EpisodeItem>())
                    }
                if (musicResult.items.isEmpty() && musicResult.uploadedSongs == null && podcastsResult.isFailure &&
                    episodesResult.isFailure
                ) {
                    throw podcastsResult.exceptionOrNull() ?: episodesResult.exceptionOrNull()
                        ?: IllegalStateException("Library refresh failed")
                }
                val podcasts = podcastsResult.getOrDefault(emptyList())
                val episodes = episodesResult.getOrDefault(emptyList())
                if (!isCurrentRefresh() || repository.sessionSnapshot() != requestSession) {
                    pendingRefresh = true
                    return@launch
                }
                val musicItems =
                    database?.preserveKnownPlaylistEditability(
                        musicResult.items,
                        musicResult.unresolvedPlaylistEditabilityIds,
                    ) ?: musicResult.items
                val remote =
                    (musicItems + podcasts + episodes)
                        .let(LibraryDeletionTracker::filterDeleted)
                        .distinctBy(::libraryItemKey)
                if (!isCurrentRefresh()) {
                    pendingRefresh = true
                    return@launch
                }
                val completeRefresh = musicResult.complete && podcastsResult.isSuccess && episodesResult.isSuccess
                if (canReconcile && completeRefresh) {
                    val allRemoteKeys = (musicItems + podcasts + episodes).mapTo(mutableSetOf(), ::libraryItemKey)
                    LibraryDeletionTracker.reconcile(allRemoteKeys)
                }
                database?.let {
                    synchronizeRemote(
                        it,
                        remote,
                        podcasts,
                        episodes,
                        reconcile = canReconcile && completeRefresh,
                        uploadedSongs = musicResult.uploadedSongs.takeIf { canReconcile },
                        bookmarkSnapshot = bookmarkSnapshot,
                    )
                }
                if (!isCurrentRefresh()) {
                    pendingRefresh = true
                    return@launch
                }
                val hydratedRemote = database?.let { hydrateSongLibraryTimestamps(it, remote) } ?: remote
                if (deletionVersion != playlistDeletionVersion || !isCurrentRefresh()) {
                    pendingRefresh = true
                    return@launch
                }
                cachedRemoteItems =
                    if (completeRefresh) {
                        hydratedRemote
                    } else {
                        val retained = LibraryBookmarkMutations.filterRemoved(cachedRemoteItems, cachedBookmarkSnapshot)
                        mergeLibraryItems(retained, hydratedRemote)
                    }.let(LibraryDeletionTracker::filterDeleted)
                cachedRemoteAccountKey = accountKey
                cachedBookmarkSnapshot = bookmarkSnapshot
                cachedRemoteRevision++
                if (canReconcile && completeRefresh) {
                    val trackedKeys = lastRemoteLibraryItemKeys()
                    reconciliationFilter =
                        LibraryReconciliationFilter(
                            accountKey,
                            trackedKeys,
                            remote.mapTo(mutableSetOf(), ::libraryItemKey),
                            scanStartedAt,
                            bookmarkSnapshot,
                        )
                }
                val remotePlaylists = musicItems.filterIsInstance<PlaylistItem>()
                YtLogger.w(
                    "LibrarySync",
                    "Refresh complete=$completeRefresh music=${musicResult.items.size} playlists=${remotePlaylists.size} " +
                        "editablePlaylists=${remotePlaylists.count { it.isEditable }} " +
                        "unresolvedPlaylists=${musicResult.unresolvedPlaylistEditabilityIds.size} " +
                        "musicComplete=${musicResult.complete} podcastsOk=${podcastsResult.isSuccess} " +
                        "episodesOk=${episodesResult.isSuccess}" +
                        listOfNotNull(podcastsResult.exceptionOrNull(), episodesResult.exceptionOrNull())
                            .joinToString("") { " error=${it::class.simpleName}: ${it.message}" },
                )
                if (completeRefresh) {
                    _uiState.update { it.copy(isLoading = false, isRefreshing = false, error = false) }
                    Settings.shared.lastLibraryRefreshEpoch = Clock.System.now().toEpochMilliseconds()
                    Settings.shared.lastLibraryRefreshAccount = accountKey
                    YouTubeSyncState.succeeded("library")
                } else {
                    val networkFailure =
                        listOfNotNull(
                            podcastsResult.exceptionOrNull(),
                            episodesResult.exceptionOrNull(),
                        ).any { it.isHttpTransportException() }
                    onRefreshFailed(accountKey, retryAttempt, networkFailure)
                }
                requestLocalReload()
                countResolutionJob =
                    scope.launch {
                        try {
                            repository.resolveMissingPlaylistCounts(musicItems) { resolved ->
                                if (!isCurrentRefresh()) {
                                    return@resolveMissingPlaylistCounts
                                }

                                database?.let { db ->
                                    val count = parseDisplayCount(resolved.songCount) ?: return@let
                                    db.withDatabaseTransaction {
                                        val existing = db.dao().findPlaylistEntity(resolved.id) ?: return@withDatabaseTransaction
                                        if (isCurrentRefresh() && !LibraryDeletionTracker.isDeleted(resolved)) {
                                            db.dao().update(existing.copy(remoteSongCount = count))
                                        }
                                    }
                                }
                                if (!isCurrentRefresh()) {
                                    return@resolveMissingPlaylistCounts
                                }

                                fun YTItem.withResolvedCount(): YTItem =
                                    if (this is PlaylistItem && libraryItemKey(this) == libraryItemKey(resolved)) {
                                        copy(
                                            songCount = resolved.songCount?.takeIf { parseDisplayCount(it) != null } ?: songCount,
                                            author = author ?: resolved.author,
                                        )
                                    } else {
                                        this
                                    }
                                cachedRemoteItems = cachedRemoteItems.map { it.withResolvedCount() }
                                _uiState.update { current -> current.copy(items = current.items.map { it.withResolvedCount() }) }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                        }
                        database?.let { db ->
                            val savedPlaylists =
                                loadLocalItems(db, setOf(LocalLibraryCollection.PLAYLISTS), groupDownloads = false)
                                    .filterIsInstance<PlaylistItem>()
                            val currentRemotePlaylistIds =
                                if (canReconcile) {
                                    musicItems.filterIsInstance<PlaylistItem>().mapTo(mutableSetOf()) { it.id.removePrefix("VL") }
                                } else {
                                    emptySet()
                                }
                            db.repairRemotePlaylistMembership(
                                repository,
                                savedPlaylists,
                                currentRemotePlaylistIds,
                                remotePlaylistIdsComplete = canReconcile && musicResult.complete,
                                retryCurrentSession = {
                                    if (currentLibraryAccountKey() == accountKey && currentLibraryPageId() == pageId) {
                                        refresh(force = true)
                                    }
                                },
                            ) { isCurrentRefresh() }
                        }
                    }
            } catch (e: CancellationException) {
                if (generation == refreshGeneration) _uiState.update { it.copy(isLoading = false, isRefreshing = false) }
                currentCoroutineContext().ensureActive()
                if (repository.sessionSnapshot() != requestSession) pendingRefresh = true
                throw e
            } catch (e: Exception) {
                if (isCurrentRefresh()) {
                    YtLogger.e("LibrarySync", "Refresh failed type=${e::class.simpleName}")
                    onRefreshFailed(accountKey, retryAttempt, e.isHttpTransportException())
                }
            } finally {
                refreshInProgress = false
                if (pendingRefresh || currentLibraryAccountKey() != accountKey || currentLibraryPageId() != pageId) {
                    pendingRefresh = false
                    refresh(force = true)
                }
            }
        }
    }

    private fun onRefreshFailed(
        accountKey: String,
        retryAttempt: Int,
        networkFailure: Boolean,
    ) {
        val retryDelay = syncRetryDelays.getOrNull(retryAttempt)
        // Without a connection the library is not out of sync, so wait for the network instead of reporting a failure.
        val offline = networkFailure || !PlaybackNetworkStateStore.current.connected
        _uiState.update {
            it.copy(
                isLoading = retryDelay != null && it.items.isEmpty(),
                isRefreshing = false,
                error = retryDelay == null && (!offline || it.items.isEmpty()),
            )
        }
        if (retryDelay == null && offline) {
            val failedNetwork = PlaybackNetworkStateStore.current
            syncRetryJob =
                scope.launch {
                    withTimeoutOrNull(OFFLINE_SYNC_RETRY_INTERVAL) {
                        PlaybackNetworkStateStore.state.first { it.connected && it != failedNetwork }
                    }
                    syncRetryJob = null
                    if (currentLibraryAccountKey() == accountKey) refresh(force = true)
                }
            return
        }
        if (retryDelay == null) {
            YouTubeSyncState.failed("library") { if (currentLibraryAccountKey() == accountKey) refresh(force = true) }
            return
        }
        syncRetryJob =
            scope.launch {
                delay(retryDelay)
                syncRetryJob = null
                if (currentLibraryAccountKey() == accountKey) refresh(force = true, retryAttempt = retryAttempt + 1)
            }
    }

    fun refreshAfterHomeLoaded() {
        if (!hasRefreshedAfterHomeLoaded) {
            hasRefreshedAfterHomeLoaded = true
            refresh(force = false)
        }
    }

    private class LocalLoadResult(
        val localItems: Map<LocalLibraryCollection, List<YTItem>>,
        val items: List<YTItem>,
        val albums: List<AlbumItem>,
        val rawAlbums: List<AlbumItem>,
        val artists: List<ArtistItem>,
        val songArtists: List<ArtistItem>,
        val downloadedSongs: List<SongItem>,
        val downloadedAlbums: List<AlbumItem>,
        val downloadedCollectionSongIds: Map<String, List<String>>,
        val playlistCounts: String,
    )

    private suspend fun loadLocal(requested: Set<LocalLibraryCollection>) {
        val deletionVersion = playlistDeletionVersion
        val remoteRevision = cachedRemoteRevision
        val accountKey = currentLibraryAccountKey()
        val pageId = localLibraryPageId()
        val albumFilter = Settings.shared.albumFilter
        val artistFilter = Settings.shared.artistFilter
        val useStoredPlaylists =
            (Settings.shared.lastLibraryRefreshAccount == accountKey && observedPageId == pageId) ||
                (!repository.canManagePlaylists() && Settings.shared.innerTubeCookie.isBlank())

        fun isCurrentRead() =
            deletionVersion == playlistDeletionVersion && currentLibraryAccountKey() == accountKey && localLibraryPageId() == pageId

        // Some collections depend on the account, so a partial reload must not keep another account's cache.
        val collections =
            if (hasLoadedLocal && accountKey == localItemsAccountKey && pageId == localItemsPageId) {
                requested
            } else {
                LocalLibraryCollection.entries.toSet()
            }
        val localReadSnapshot = LibraryBookmarkMutations.capture()
        val previousLocalItems = localItems
        val remoteItemsSnapshot = cachedRemoteItems
        val remoteAccountSnapshot = cachedRemoteAccountKey
        val remoteBookmarkSnapshot = cachedBookmarkSnapshot
        val activeReconciliationFilter = reconciliationFilter
        val needAlbumReload =
            database != null &&
                (
                    !hasLoadedLocal ||
                        LocalLibraryCollection.ALBUMS in collections ||
                        LocalLibraryCollection.SONGS in collections ||
                        albumFilter != lastLoadedAlbumFilter ||
                        remoteRevision != localItemsRemoteRevision ||
                        accountKey != localItemsAccountKey ||
                        pageId != localItemsPageId ||
                        localReadSnapshot != localItemsBookmarkSnapshot
                )
        val previousAlbumPageItems = cachedAlbumPageItems
        val previousSongArtists = cachedSongArtists
        val needSongArtists = LocalLibraryCollection.ARTISTS in collections || artistFilter != lastLoadedArtistFilter
        val result =
            try {
                withContext(Dispatchers.Default) {
                    val updatedLocalItems =
                        if (database != null && collections.isNotEmpty()) {
                            if (LocalLibraryCollection.PLAYLISTS in collections) database.refreshHistoryPlaylists()
                            val loaded = loadLocalItems(database, collections)
                            val grouped =
                                loaded.groupBy { item ->
                                    when (item) {
                                        is PlaylistItem -> LocalLibraryCollection.PLAYLISTS
                                        is SongItem -> LocalLibraryCollection.SONGS
                                        is EpisodeItem -> LocalLibraryCollection.EPISODES
                                        is ArtistItem -> LocalLibraryCollection.ARTISTS
                                        is AlbumItem -> LocalLibraryCollection.ALBUMS
                                        is PodcastItem -> LocalLibraryCollection.PODCASTS
                                        else -> error("Unexpected local library item")
                                    }
                                }
                            previousLocalItems + collections.associateWith { grouped[it].orEmpty() }
                        } else {
                            previousLocalItems
                        }
                    val loadedLocal =
                        LocalLibraryCollection.entries
                            .flatMap { updatedLocalItems[it].orEmpty() }
                            .let(LibraryDeletionTracker::filterDeleted)
                    val accountRemoteItems =
                        LibraryBookmarkMutations.filterRemoved(
                            remoteItemsSnapshot
                                .takeIf {
                                    remoteAccountSnapshot == accountKey && remoteBookmarkSnapshot.session.delegatedSessionId == pageId
                                }.orEmpty(),
                            remoteBookmarkSnapshot,
                        )
                    val currentLocal = LibraryBookmarkMutations.filterRemoved(loadedLocal, localReadSnapshot)
                    val showDownloaded = Settings.shared.showDownloadedCollectionsInLibrary
                    val trackedPlaylistIds = if (showDownloaded) DownloadedPlaylists.ids() else emptySet()
                    val trackedAlbumIds = if (showDownloaded) DownloadedAlbums.ids() else emptySet()
                    fun isDownloadedCollection(item: YTItem): Boolean =
                        showDownloaded &&
                            when (item) {
                                is PlaylistItem -> item.isDownloaded || trackedDownloadPlaylistId(item.id) in trackedPlaylistIds
                                is AlbumItem -> item.isDownloaded || item.id in trackedAlbumIds
                                else -> false
                            }
                    val reconciled =
                        activeReconciliationFilter?.filter(currentLocal, accountKey, keep = ::isDownloadedCollection)
                            ?: currentLocal
                    val local =
                        if (useStoredPlaylists) {
                            reconciled
                        } else {
                            // Stored remote bookmarks have no owner. Only reuse rows confirmed for this account.
                            val remoteKeys = accountRemoteItems.filterIsInstance<PlaylistItem>().mapTo(mutableSetOf(), ::libraryItemKey)
                            reconciled.filter { item ->
                                item !is PlaylistItem || item.isLocal || isDownloadedCollection(item) ||
                                    libraryItemKey(item) in remoteKeys ||
                                    LibraryBookmarkMutations.choice(libraryItemKey(item)) == true
                            }
                        }
                    val localKeys = local.mapTo(mutableSetOf(), ::libraryItemKey)
                    val remote =
                        accountRemoteItems.filterNot {
                            database != null && it is SongItem && it.isUploaded && libraryItemKey(it) !in localKeys
                        }
                    val mergedItems =
                        if (accountRemoteItems.isNotEmpty()) {
                            mergeLibraryItems(local, remote.let(LibraryDeletionTracker::filterDeleted), downloadedKeys)
                        } else {
                            local
                        }
                    val rawAlbums =
                        if (needAlbumReload) {
                            database?.let { loadAlbumPageItems(it, mergedItems, albumFilter) }.orEmpty()
                        } else {
                            previousAlbumPageItems
                        }
                    val visibleItems = LibraryDeletionTracker.filterDeleted(mergedItems)
                    val songArtists =
                        when {
                            artistFilter == ArtistFilter.LIKED -> {
                                emptyList()
                            }

                            needSongArtists -> {
                                database
                                    ?.dao()
                                    ?.librarySongArtists()
                                    ?.toLibraryArtistItems()
                                    .orEmpty()
                            }

                            else -> {
                                previousSongArtists
                            }
                        }

                    fun List<YTItem>.playlistCount() = count { it is PlaylistItem }
                    val playlistCounts =
                        "Stored playlists=${updatedLocalItems[LocalLibraryCollection.PLAYLISTS].orEmpty().size} " +
                            "notDeleted=${loadedLocal.playlistCount()} notRemoved=${reconciled.playlistCount()} " +
                            "confirmed=${local.playlistCount()} account=${accountRemoteItems.playlistCount()} " +
                            "shown=${visibleItems.playlistCount()} synced=$useStoredPlaylists"
                    LocalLoadResult(
                        localItems = updatedLocalItems,
                        // Likes and playlist membership survive removal of an individual song save.
                        items = (visibleItems + localCollectionSongs).distinctBy(::libraryItemKey),
                        albums = LibraryDeletionTracker.filterDeleted(rawAlbums).filterIsInstance<AlbumItem>(),
                        rawAlbums = rawAlbums,
                        // Unsubscribing removes an artist from the bookmarks, but its saved songs still count.
                        artists =
                            when (artistFilter) {
                                ArtistFilter.LIKED -> visibleItems.filterIsInstance<ArtistItem>()
                                ArtistFilter.LIBRARY -> songArtists
                            },
                        songArtists = songArtists,
                        downloadedSongs = localDownloadedSongs,
                        downloadedAlbums = LibraryDeletionTracker.filterDeleted(localDownloadedAlbums).filterIsInstance<AlbumItem>(),
                        downloadedCollectionSongIds = localDownloadedAlbumSongIds + localDownloadedPlaylistSongIds,
                        playlistCounts = playlistCounts,
                    )
                }
            } catch (e: CancellationException) {
                if (requested.isNotEmpty()) pendingLocalCollections.update { it + requested }
                localReloadNeeded = true
                throw e
            }
        if (!isCurrentRead()) {
            // The discarded read consumed these requests; queue them again so the cached collections do not stay stale.
            markLocalDirty(collections)
            return
        }
        localItems = result.localItems
        localItemsAccountKey = accountKey
        localItemsPageId = pageId
        localItemsDeletionVersion = deletionVersion
        localItemsRemoteRevision = remoteRevision
        localItemsBookmarkSnapshot = localReadSnapshot
        lastLoadedAlbumFilter = albumFilter
        cachedAlbumPageItems = result.rawAlbums
        lastLoadedArtistFilter = artistFilter
        cachedSongArtists = result.songArtists
        if (result.playlistCounts != loggedPlaylistCounts) {
            loggedPlaylistCounts = result.playlistCounts
            YtLogger.w("LibrarySync", result.playlistCounts)
        }
        hasLoadedLocal = true
        _uiState.update {
            it.copy(
                items = result.items,
                albums = result.albums,
                artists = result.artists,
                downloadedSongs = result.downloadedSongs,
                downloadedAlbums = result.downloadedAlbums,
                downloadedCollectionSongIds = result.downloadedCollectionSongIds,
                isLoading = false,
            )
        }
    }

    // The unfiltered Library keeps signed-out saved albums, so the Albums page selects its own list.
    private suspend fun loadAlbumPageItems(
        database: MusicDatabase,
        items: List<YTItem>,
        albumFilter: AlbumFilter,
    ): List<AlbumItem> {
        val dao = database.dao()
        val showDownloaded = Settings.shared.showDownloadedCollectionsInLibrary
        val downloadedAlbumIds =
            if (showDownloaded) {
                downloadedKeys
                    .asSequence()
                    .filter { it.startsWith("album:") }
                    .map { it.removePrefix("album:") }
                    .toSet() + DownloadedAlbums.ids()
            } else {
                emptySet()
            }
        return when (albumFilter) {
            AlbumFilter.LIKED -> {
                val albums = items.filterIsInstance<AlbumItem>()
                if (repository.canManagePlaylists()) {
                    albums
                } else {
                    val likedIds = dao.bookmarkedAlbumIds().first().toSet()
                    albums.filter { it.id in likedIds || it.id in downloadedAlbumIds }
                }
            }

            AlbumFilter.LIBRARY -> {
                // Built from the reconciled songs because saved songs often have no stored album row.
                val songsByAlbum =
                    items
                        .filterIsInstance<SongItem>()
                        .filterNot { it.isPodcast }
                        .mapNotNull { song ->
                            song.album
                                ?.id
                                ?.takeIf(String::isNotBlank)
                                ?.let { it to song }
                        }.groupBy({ it.first }, { it.second })
                val stored = dao.albumsByCreateDateAsc().first().associateBy { it.album.id }
                val savedAlbums =
                    songsByAlbum.mapNotNull { (id, songs) -> stored[id]?.toLibraryAlbumItem() ?: songs.toSongAlbumItem(id) }
                val legacyAlbums =
                    stored.values
                        .filter { it.album.inLibrary != null && it.album.id !in songsByAlbum }
                        .map { it.toLibraryAlbumItem() }
                val extraDownloadedAlbums =
                    if (downloadedAlbumIds.isNotEmpty()) {
                        val existingIds = (savedAlbums + legacyAlbums).mapTo(mutableSetOf()) { it.id }
                        val missingIds = downloadedAlbumIds.filter { it !in existingIds }
                        if (missingIds.isNotEmpty()) {
                            dao.getAlbumsByIds(missingIds).map { it.toLibraryAlbumItem() }
                        } else {
                            emptyList()
                        }
                    } else {
                        emptyList()
                    }
                savedAlbums + legacyAlbums + extraDownloadedAlbums
            }
        }
    }

    internal suspend fun loadLocalItems(
        database: MusicDatabase,
        collections: Set<LocalLibraryCollection> = LocalLibraryCollection.entries.toSet(),
        groupDownloads: Boolean = true,
    ): List<YTItem> {
        val dao = database.dao()
        if (LocalLibraryCollection.PLAYLISTS in collections || LocalLibraryCollection.ALBUMS in collections) {
            downloadedKeys =
                (
                    downloadedSongIds?.first()?.let { dao.downloadedCollectionKeys(it.toList()) }
                        ?: dao.downloadedCollectionKeys()
                ).first().toSet()
        }
        val playlists =
            if (LocalLibraryCollection.PLAYLISTS in collections) {
                val autoPlaylistIds =
                    buildSet {
                        add(PlaylistEntity.LIKED_PLAYLIST_ID)
                        add(PlaylistEntity.DOWNLOADED_PLAYLIST_ID)
                        if (!Settings.shared.historyPlaylistsEnabled) {
                            add(PlaylistEntity.WEEKLY_MOST_PLAYLIST_ID)
                            add(PlaylistEntity.MONTHLY_MOST_PLAYLIST_ID)
                        }
                    }
                val storedPlaylists = dao.allPlaylists().first().filterNot { it.id in autoPlaylistIds }
                if (groupDownloads) localDownloadedPlaylistSongIds = downloadedPlaylistSongs(dao, storedPlaylists)
                val showDownloaded = Settings.shared.showDownloadedCollectionsInLibrary
                val trackedPlaylistIds = if (showDownloaded) DownloadedPlaylists.ids() else emptySet()
                val playlistEntities =
                    storedPlaylists.filter { entity ->
                        val playlistKeyId = entity.browseId ?: entity.id
                        entity.bookmarkedAt != null ||
                            entity.isLocal ||
                            (
                                showDownloaded &&
                                    (
                                        "playlist:$playlistKeyId" in downloadedKeys ||
                                            trackedDownloadPlaylistId(playlistKeyId) in trackedPlaylistIds
                                    )
                            )
                    }
                val playlistStats =
                    playlistEntities
                        .takeIf { it.isNotEmpty() }
                        ?.let { dao.playlistLibraryStats(it.map(PlaylistEntity::id)) }
                        .orEmpty()
                        .associateBy { it.playlistId }
                val previews =
                    playlistEntities
                        .filter { it.isLocal || it.browseId == null }
                        .map { it.id }
                        .let { dao.playlistPreviewThumbnails(it) }
                        .groupBy({ it.playlistId }, { it.thumbnailUrl })
                playlistEntities.map { entity ->
                    val stats = playlistStats[entity.id]
                    PlaylistItem(
                        id = entity.browseId ?: entity.id,
                        isDownloaded = "playlist:${entity.browseId ?: entity.id}" in downloadedKeys,
                        title = entity.name,
                        thumbnail = entity.customThumbnailUrl ?: entity.thumbnailUrl,
                        songCount =
                            if (entity.isLocal || entity.browseId == null) {
                                stats?.songCount?.toString()
                            } else {
                                (
                                    entity.remoteSongCount?.takeIf { it > 0 }
                                        ?: stats?.songCount?.takeIf { it > 0 }
                                        ?: entity.remoteSongCount
                                )?.toString()
                            },
                        playtime = stats?.playtime,
                        libraryAddedAt = (entity.bookmarkedAt ?: entity.createdAt).toEpochMilliseconds(),
                        libraryUpdatedAt = entity.lastUpdateTime.toEpochMilliseconds(),
                        playEndpointParams = entity.playEndpointParams,
                        radioEndpointParams = entity.radioEndpointParams,
                        isEditable = entity.isEditable,
                        description = entity.description,
                        isLocal = entity.isLocal || entity.browseId == null,
                        artworkThumbnails =
                            previews[entity.id].orEmpty(),
                        customThumbnail = entity.customThumbnailUrl,
                    )
                }
            } else {
                emptyList()
            }
        val songs =
            if (LocalLibraryCollection.SONGS in collections) {
                val downloadDates = downloadedSongDates?.first()

                fun Song.toLibrarySongItem(): SongItem {
                    val item = toSongItem()
                    return item.copy(
                        downloadedAt = if (downloadDates != null) downloadDates[id] else item.downloadedAt,
                        libraryAddedAt = song.inLibrary.toEpochMilliseconds(),
                        libraryUpdatedAt = song.inLibrary.toEpochMilliseconds(),
                    )
                }
                val downloads =
                    (downloadedSongIds?.first()?.let { dao.getSongsByIds(it.toList()) } ?: dao.storedDownloadSongs())
                        .filterNot { it.song.isEpisode }
                localDownloadedSongs =
                    downloads.map { it.toLibrarySongItem() }.withDownloadsPlayable(downloads.mapTo(mutableSetOf(), Song::id))
                val playlistSongs =
                    dao
                        .songsFromSavedPlaylists(
                            listOf(
                                PlaylistEntity.LIKED_PLAYLIST_ID,
                                PlaylistEntity.DOWNLOADED_PLAYLIST_ID,
                                PlaylistEntity.WEEKLY_MOST_PLAYLIST_ID,
                                PlaylistEntity.MONTHLY_MOST_PLAYLIST_ID,
                            ),
                        ).first()
                        .map { it.toLibrarySongItem() }
                val likes = SongLikeState.likedSongsFlow.value
                val storedLikes = dao.getSongsByIds(likes.map(SongItem::id)).associateBy { it.id }
                localCollectionSongs =
                    (playlistSongs + likes.map { storedLikes[it.id]?.toLibrarySongItem() ?: it })
                        .filterNot { it.isPodcast }
                        .distinctBy(SongItem::id)
                        .withDownloadDates()
                dao
                    .songsByCreateDateAsc()
                    .first()
                    .filterNot { it.song.isEpisode }
                    .map { it.toLibrarySongItem() }
            } else {
                emptyList()
            }
        val episodes =
            if (LocalLibraryCollection.EPISODES in collections) {
                dao.savedPodcastEpisodesByCreateDateAsc().first().asReversed().map { song ->
                    EpisodeItem(
                        id = song.song.id,
                        title = song.song.title,
                        thumbnail = song.song.thumbnailUrl,
                        author = song.orderedArtists.firstOrNull()?.let { ArtistTiny(it.id, it.name, it.thumbnailUrl) },
                        duration =
                            song.song.duration
                                .takeIf { it > 0 }
                                ?.toLong(),
                        podcastId = song.song.albumId,
                        saved = true,
                        libraryAddedAt = song.song.inLibrary.toEpochMilliseconds(),
                        libraryUpdatedAt = song.song.inLibrary.toEpochMilliseconds(),
                    )
                }
            } else {
                emptyList()
            }
        val artists =
            if (LocalLibraryCollection.ARTISTS in collections) {
                dao.artistsBookmarkedByCreateDateAsc().first().map {
                    ArtistItem(
                        id = it.artist.id,
                        title = it.artist.name,
                        channelId = it.artist.channelId,
                        thumbnail = it.artist.thumbnailUrl,
                        isSubscribed = true,
                        songCount = it.songCount,
                        playtime = it.timeListened,
                        libraryAddedAt = it.artist.bookmarkedAt.toEpochMilliseconds(),
                        libraryUpdatedAt = it.artist.lastUpdateTime.toEpochMilliseconds(),
                    )
                }
            } else {
                emptyList()
            }
        val albums =
            if (LocalLibraryCollection.ALBUMS in collections) {
                val likedAlbums =
                    dao.albumsLikedByCreateDateAsc(includeSaved = !repository.canManagePlaylists()).first().map { it.toLibraryAlbumItem() }
                val extraDownloadedAlbums =
                    if (Settings.shared.showDownloadedCollectionsInLibrary) {
                        val existingIds = likedAlbums.mapTo(mutableSetOf()) { it.id }
                        val extraIds =
                            (
                                downloadedKeys
                                    .asSequence()
                                    .filter { it.startsWith("album:") }
                                    .map { it.removePrefix("album:") } +
                                    DownloadedAlbums.ids().asSequence()
                            ).filter { it !in existingIds }
                                .distinct()
                                .toList()
                        if (extraIds.isNotEmpty()) {
                            dao.getAlbumsByIds(extraIds).map { it.toLibraryAlbumItem() }
                        } else {
                            emptyList()
                        }
                    } else {
                        emptyList()
                    }
                likedAlbums + extraDownloadedAlbums
            } else {
                emptyList()
            }
        if (LocalLibraryCollection.ALBUMS in collections || LocalLibraryCollection.SONGS in collections) loadDownloadedAlbums(dao)
        val podcasts =
            if (LocalLibraryCollection.PODCASTS in collections) {
                dao.subscribedPodcasts().first().map {
                    PodcastItem(
                        it.id,
                        it.title,
                        it.thumbnailUrl,
                        author = it.author,
                        channelId = it.channelId,
                        libraryAddedAt = it.bookmarkedAt.toEpochMilliseconds(),
                        libraryUpdatedAt = it.lastUpdateTime.toEpochMilliseconds(),
                    )
                }
            } else {
                emptyList()
            }
        return (playlists + songs + episodes + artists + albums + podcasts).distinctBy(::libraryItemKey)
    }

    private suspend fun downloadedPlaylistSongs(
        dao: DatabaseDao,
        playlists: List<PlaylistEntity>,
    ): Map<String, List<String>> =
        try {
            val keysByStoredId = mutableMapOf<String, String>()
            playlists.groupBy { (it.browseId ?: it.id).removePrefix("VL") }.forEach { (id, rows) ->
                if (rows.none { "playlist:${it.browseId ?: it.id}" in downloadedKeys }) return@forEach
                // Older local copies can share a browse ID. Resolve those as the playlist screen does.
                val stored = rows.singleOrNull() ?: dao.findPlaylistEntity(id) ?: return@forEach
                keysByStoredId[stored.id] = playlistLibraryKey(id)
            }
            dao
                .playlistMembersByIds(keysByStoredId.keys.toList())
                .groupBy({ keysByStoredId.getValue(it.playlistId) }, { it.songId })
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            YtLogger.w("Library", "Could not group downloaded playlist songs: ${error::class.simpleName}")
            emptyMap()
        }

    private suspend fun loadDownloadedAlbums(dao: DatabaseDao) {
        val completeIds = downloadedKeys.filter { it.startsWith("album:") }.mapTo(linkedSetOf()) { it.removePrefix("album:") }
        val completeSongIds = dao.getAlbumSongMapsByIds(completeIds.toList()).groupBy({ it.albumId }, { it.songId })
        val coveredSongIds = completeSongIds.values.flatten().toSet()
        // Two or more downloaded tracks of one album collapse into its card even when the album is incomplete.
        val partialSongs =
            localDownloadedSongs
                .filter { it.id !in coveredSongIds }
                .mapNotNull { song ->
                    song.album
                        ?.id
                        ?.takeIf { it.isNotBlank() && it !in completeIds }
                        ?.let { it to song }
                }.groupBy({ it.first }, { it.second })
                .filterValues { it.size > 1 }
        val stored = dao.getAlbumsByIds((completeIds + partialSongs.keys).toList()).associateBy { it.album.id }
        localDownloadedAlbums =
            completeIds.mapNotNull { stored[it]?.toLibraryAlbumItem() } +
            partialSongs.mapNotNull { (id, songs) -> stored[id]?.toLibraryAlbumItem() ?: songs.toSongAlbumItem(id) }
        localDownloadedAlbumSongIds =
            (completeSongIds + partialSongs.mapValues { (_, songs) -> songs.map(SongItem::id) }).mapKeys { albumLibraryKey(it.key) }
    }

    private fun List<SongItem>.toSongAlbumItem(id: String): AlbumItem? {
        val first = minBy { it.libraryAddedAt ?: Long.MAX_VALUE }
        val title =
            first.album?.name?.takeIf(String::isNotBlank)
                ?: firstNotNullOfOrNull { it.album?.name?.takeIf(String::isNotBlank) }
                ?: return null
        return AlbumItem(
            id = id,
            isDownloaded = "album:$id" in downloadedKeys,
            title = title,
            thumbnail = first.thumbnail,
            artists = first.artists,
            year = first.year?.toString(),
            isExplicit = any { it.isExplicit },
            libraryAddedAt = mapNotNull { it.libraryAddedAt }.minOrNull(),
            libraryUpdatedAt = mapNotNull { it.libraryUpdatedAt }.maxOrNull(),
        )
    }

    private fun Album.toLibraryAlbumItem() =
        AlbumItem(
            id = album.id,
            isDownloaded = "album:${album.id}" in downloadedKeys,
            title = album.title,
            thumbnail = album.thumbnailUrl,
            artists =
                artists.map { artist ->
                    ArtistTiny(artist.id.takeUnless { artist.isLocal }, artist.name, artist.thumbnailUrl)
                },
            year = album.year?.toString(),
            playlistId = album.playlistId,
            isExplicit = album.explicit,
            songCount = album.songCount.takeIf { count -> count > 0 },
            duration =
                album.duration
                    .takeIf { duration -> duration > 0 }
                    ?.toLong(),
            playtime = timeListened,
            libraryAddedAt = libraryAddedAt.toEpochMilliseconds(),
            libraryUpdatedAt = album.lastUpdateTime.toEpochMilliseconds(),
        )

    internal suspend fun synchronizeRemote(
        database: MusicDatabase,
        items: List<YTItem>,
        podcasts: List<PodcastItem>,
        episodes: List<EpisodeItem>,
        reconcile: Boolean,
        uploadedSongs: List<SongItem>? = null,
        bookmarkSnapshot: LibraryBookmarkSnapshot = LibraryBookmarkMutations.capture(),
    ): Unit =
        LibraryBookmarkMutations.withLock {
            val current = LibraryBookmarkMutations.capture()
            if (current.accountKey != bookmarkSnapshot.accountKey || current.session != bookmarkSnapshot.session) {
                throw CancellationException("YouTube session changed")
            }
            val newerChoices = LibraryBookmarkMutations.newerChoices(bookmarkSnapshot)
            val dao = database.dao()
            val now = Clock.System.now().toLocalDateTime(TimeZone.UTC)
            PodcastLibrary.synchronize(database, podcasts, episodes)
            database.syncRemotePlaylists(items.filterIsInstance<PlaylistItem>(), newerChoices.keys)
            database.syncRemoteLibraryItems(items, now, newerChoices.keys)
            uploadedSongs?.let { database.synchronizeUploadedSongs(it) }
            if (reconcile) {
                val librarySongs = dao.songsByCreateDateAsc().first()
                val uploadedKeys = librarySongs.filter { it.song.isUploaded && !it.song.isLocal }.map { "song:${it.song.id}" }
                val previousRemoteKeys = lastRemoteLibraryItemKeys() + uploadedKeys
                val previousPendingRemovals =
                    runCatching {
                        Json.decodeFromString<Set<String>>(Settings.shared.pendingRemoteLibraryRemovalKeysJson)
                    }.getOrDefault(emptySet())
                val currentRemoteKeys =
                    items.mapTo(mutableSetOf(), ::libraryItemKey).apply {
                        removeAll(newerChoices.filterValues { !it }.keys)
                        addAll(newerChoices.filterValues { it }.keys)
                    }
                val absentRemoteKeys = previousRemoteKeys - currentRemoteKeys
                val confirmedRemovals = absentRemoteKeys intersect previousPendingRemovals
                var unsavedPlaylists = 0
                dao.allPlaylists().first().forEach { playlist ->
                    val key = playlist.browseId?.let(::playlistLibraryKey)
                    // A playlist the account never listed was saved while signed out or restored from a backup, so its absence is no removal.
                    if (!playlist.isLocal && playlist.bookmarkedAt != null && key in absentRemoteKeys && key !in newerChoices) {
                        dao.update(playlist.copy(bookmarkedAt = null))
                        unsavedPlaylists++
                    }
                }
                if (unsavedPlaylists > 0) {
                    YtLogger.w("LibrarySync", "Unsaved playlists removed from the account=$unsavedPlaylists")
                }

                val remoteSongIds = items.filterIsInstance<SongItem>().mapTo(mutableSetOf()) { it.id }
                remoteSongIds += episodes.map { it.id }
                librarySongs.forEach { song ->
                    val key = if (song.song.isEpisode) "episode:${song.song.id}" else "song:${song.song.id}"
                    if (!song.song.isLocal && key in confirmedRemovals && song.song.id !in remoteSongIds) {
                        dao.inLibrary(song.song.id, null)
                    }
                }

                val remoteArtistIds = items.filterIsInstance<ArtistItem>().mapTo(mutableSetOf()) { it.id }
                dao.artistsBookmarkedByCreateDateAsc().first().forEach { artist ->
                    if (!artist.artist.isLocal && "artist:${artist.artist.id}" in confirmedRemovals &&
                        artist.artist.id !in remoteArtistIds
                    ) {
                        dao.upsert(artist.artist.copy(bookmarkedAt = null))
                    }
                }

                val remoteAlbumIds = items.filterIsInstance<AlbumItem>().mapTo(mutableSetOf()) { it.id }
                dao.albumsLikedByCreateDateAsc().first().forEach { album ->
                    if (!album.album.isLocal && "album:${album.album.id}" in confirmedRemovals &&
                        album.album.id !in remoteAlbumIds &&
                        "album:${album.album.id}" !in newerChoices
                    ) {
                        dao.upsert(album.album.copy(bookmarkedAt = null))
                    }
                }

                val remotePodcastIds = podcasts.mapTo(mutableSetOf()) { it.id }
                dao.subscribedPodcasts().first().forEach { podcast ->
                    if ("podcast:${podcast.id}" in confirmedRemovals && podcast.id !in remotePodcastIds) {
                        dao.upsert(podcast.copy(bookmarkedAt = null))
                    }
                }
                Settings.shared.lastRemoteLibraryItemKeysJson =
                    Json.encodeToString((previousRemoteKeys - confirmedRemovals) + currentRemoteKeys)
                Settings.shared.pendingRemoteLibraryRemovalKeysJson = Json.encodeToString(absentRemoteKeys - confirmedRemovals)
            }
        }

    data class LibraryUiState(
        val items: List<YTItem> = emptyList(),
        val albums: List<AlbumItem> = emptyList(),
        val artists: List<ArtistItem> = emptyList(),
        val downloadedSongs: List<SongItem> = emptyList(),
        val downloadedAlbums: List<AlbumItem> = emptyList(),
        val downloadedCollectionSongIds: Map<String, List<String>> = emptyMap(),
        val isLoading: Boolean = false,
        val isRefreshing: Boolean = false,
        val error: Boolean = false,
    )
}

internal suspend fun loadPodcastLibrary(
    repository: YouTubeRepository,
    canReconcile: Boolean,
): Pair<Result<List<PodcastItem>>, Result<List<EpisodeItem>>> =
    coroutineScope {
        val podcasts =
            async {
                try {
                    Result.success(if (canReconcile) repository.getLibraryPodcastsForSync() else repository.getLibraryPodcasts())
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Result.failure(error)
                }
            }
        val episodes =
            async {
                try {
                    Result.success(if (canReconcile) repository.getSavedEpisodesForSync() else repository.getSavedEpisodes())
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Result.failure(error)
                }
            }
        podcasts.await() to episodes.await()
    }

internal fun libraryAccountKey(
    dataSyncId: String,
    accountEmail: String,
    authUser: String,
): String = "${dataSyncId.ifBlank { accountEmail.ifBlank { "signed-out" } }}|$authUser"

internal fun currentLibraryAccountKey(): String =
    libraryAccountKey(
        Settings.shared.dataSyncId,
        Settings.shared.accountEmail,
        Settings.shared.innerTubeAuthUser,
    )

private fun lastRemoteLibraryItemKeys(): Set<String> =
    runCatching { Json.decodeFromString<Set<String>>(Settings.shared.lastRemoteLibraryItemKeysJson) }.getOrDefault(emptySet())

/** Keeps the playlist keys, so the next account's first sync can still tell the previous account's playlists from ones saved here. */
internal fun forgetRemoteLibraryAccount() {
    Settings.shared.lastRemoteLibraryItemKeysJson =
        Json.encodeToString(lastRemoteLibraryItemKeys().filterTo(mutableSetOf()) { it.startsWith("playlist:") })
    Settings.shared.pendingRemoteLibraryRemovalKeysJson = "[]"
}

private fun currentLibraryPageId(): String? = GlobalYouTube.innerTube.sessionSnapshot().delegatedSessionId

// Expiry removes the live page, but the saved login still owns its cached playlists.
private fun localLibraryPageId(): String? {
    val session = GlobalYouTube.innerTube.sessionSnapshot()
    if (GlobalYouTube.innerTube.hasSapCookieAuth(session)) return session.delegatedSessionId
    if (!hasSupportedYouTubeAuthCookie(Settings.shared.innerTubeCookie)) return null
    return storedDelegatedSessionId(Settings.shared.dataSyncId)
}

internal class LibraryReconciliationFilter(
    private val accountKey: String,
    private val trackedRemoteKeys: Set<String>,
    private val currentRemoteKeys: Set<String>,
    private val scanStartedAt: Long,
    private val bookmarkSnapshot: LibraryBookmarkSnapshot = LibraryBookmarkMutations.capture(),
) {
    fun filter(
        local: List<YTItem>,
        currentAccountKey: String,
        keep: (YTItem) -> Boolean = { false },
    ): List<YTItem> {
        if (accountKey != currentAccountKey) return local
        val newerChoices = LibraryBookmarkMutations.newerChoices(bookmarkSnapshot)
        return local.filter { item ->
            if (keep(item)) return@filter true
            val key = libraryItemKey(item)
            newerChoices[key]
                ?: (key !in trackedRemoteKeys || key in currentRemoteKeys || (item.libraryAddedAt ?: Long.MIN_VALUE) > scanStartedAt)
        }
    }
}

private fun libraryItemKey(item: YTItem): String = item.librarySearchKey()

private fun LocalDateTime?.toEpochMilliseconds(): Long? = this?.toInstant(TimeZone.UTC)?.toEpochMilliseconds()

internal suspend fun hydrateSongLibraryTimestamps(
    database: MusicDatabase,
    items: List<YTItem>,
): List<YTItem> {
    val ids = items.filter { it is SongItem || it is EpisodeItem }.map(YTItem::id)
    if (ids.isEmpty()) return items
    val timestamps =
        database
            .dao()
            .getSongsByIds(ids)
            .mapNotNull { song ->
                song.song.inLibrary
                    .toEpochMilliseconds()
                    ?.let { song.id to it }
            }.toMap()
    return items.map { item ->
        val timestamp = timestamps[item.id] ?: return@map item
        when (item) {
            is SongItem -> {
                item.copy(
                    libraryAddedAt = item.libraryAddedAt ?: timestamp,
                    libraryUpdatedAt = item.libraryUpdatedAt ?: timestamp,
                )
            }

            is EpisodeItem -> {
                item.copy(
                    libraryAddedAt = item.libraryAddedAt ?: timestamp,
                    libraryUpdatedAt = item.libraryUpdatedAt ?: timestamp,
                )
            }

            else -> {
                item
            }
        }
    }
}

internal suspend fun contentMatchedSongIds(
    database: MusicDatabase,
    query: String,
    descending: Boolean = false,
): List<String> =
    withContext(Dispatchers.Default) {
        val term = query.trim()
        if (term.length < 2) return@withContext emptyList()
        val normalized = term.normalizeForSearch()
        if (normalized.isEmpty()) return@withContext emptyList()
        val comparator =
            compareBy<SongSearchRow> { (it.customTitle ?: it.title).lowercase() }
                .let { if (descending) it.reversed() else it }
                .thenBy { it.id }
        database
            .dao()
            .librarySongSearchRows()
            .filter { it.matchesNormalizedQuery(normalized) }
            .sortedWith(comparator)
            .map { it.id }
    }

internal suspend fun hydrateContentMatchedSongs(
    database: MusicDatabase,
    songIds: List<String>,
): List<SongItem> =
    if (songIds.isEmpty()) {
        emptyList()
    } else {
        withContext(Dispatchers.Default) {
            val byId = database.dao().getSongsByIds(songIds).associateBy { it.id }
            songIds.mapNotNull { byId[it]?.toSongItem() }
        }
    }

internal suspend fun contentMatchedSongs(
    database: MusicDatabase,
    query: String,
    offset: Int = 0,
    descending: Boolean = false,
): List<SongItem> =
    hydrateContentMatchedSongs(
        database,
        contentMatchedSongIds(database, query, descending).drop(offset).take(LIBRARY_SEARCH_PAGE_SIZE),
    )
