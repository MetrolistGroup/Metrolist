@file:Suppress("FunctionName")

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.mobile

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.collectionPlayCounts
import com.metrolist.shared.db.entities.CachedAudioEntity
import com.metrolist.shared.db.entities.KIND_CACHE
import com.metrolist.shared.db.entities.KIND_DOWNLOAD
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.db.isHistoryPlaylistId
import com.metrolist.shared.db.mostPlayedHistorySongs
import com.metrolist.shared.db.refreshHistoryPlaylist
import com.metrolist.shared.db.refreshUploadedSongs
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.back
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.delete
import com.metrolist.shared.generated.resources.error
import com.metrolist.shared.generated.resources.hide_from_library_local
import com.metrolist.shared.generated.resources.library_empty
import com.metrolist.shared.generated.resources.more_options
import com.metrolist.shared.generated.resources.new_playlist
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.remove
import com.metrolist.shared.generated.resources.remove_selected_count
import com.metrolist.shared.generated.resources.retry
import com.metrolist.shared.generated.resources.stored_remove_selected_message
import com.metrolist.shared.generated.resources.stored_remove_selected_title
import com.metrolist.shared.model.BuiltinPlaylist
import com.metrolist.shared.model.CollectionMeta
import com.metrolist.shared.model.CollectionSort
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.SortDirection
import com.metrolist.shared.model.TopPlaylistPeriod
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.canEdit
import com.metrolist.shared.model.defaultDirection
import com.metrolist.shared.model.filterForPlaylistSearch
import com.metrolist.shared.model.isReordering
import com.metrolist.shared.model.playlistOccurrenceKey
import com.metrolist.shared.model.presentCollection
import com.metrolist.shared.model.sortedForLikedPlaylist
import com.metrolist.shared.model.sortedForPlaylist
import com.metrolist.shared.model.sortedForTopPlaylist
import com.metrolist.shared.playback.fromPlaylist
import com.metrolist.shared.playback.mixingQueueOrigin
import com.metrolist.shared.playback.queuePlaylist
import com.metrolist.shared.playlist.addSongToStoredPlaylist
import com.metrolist.shared.playlist.moveSongInLocalPlaylist
import com.metrolist.shared.playlist.removeSongFromLocalPlaylist
import com.metrolist.shared.settings.ArtistNameAliases
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.HiddenLibraryItems
import com.metrolist.shared.settings.LibraryFilterType
import com.metrolist.shared.settings.SavedPlaylistCollectionSorting
import com.metrolist.shared.settings.SavedPlaylistSongSorting
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.state.SongUploadQueue
import com.metrolist.shared.storage.isAvailableDownload
import com.metrolist.shared.ui.UploadQueuePanel
import com.metrolist.shared.ui.components.AddSongSheetContent
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.components.CollectionFilterBar
import com.metrolist.shared.ui.components.DownloadPlaylistFilterBar
import com.metrolist.shared.ui.components.DropdownMenuPopup
import com.metrolist.shared.ui.components.LibraryItemContainer
import com.metrolist.shared.ui.components.LoadingScreen
import com.metrolist.shared.ui.components.ModalBottomSheet
import com.metrolist.shared.ui.components.PlaylistOrderControls
import com.metrolist.shared.ui.components.PopupContent
import com.metrolist.shared.ui.components.PopupVisibility
import com.metrolist.shared.ui.components.RefreshIndicator
import com.metrolist.shared.ui.components.ScrollingAddButton
import com.metrolist.shared.ui.components.SongListItem
import com.metrolist.shared.ui.components.SongSelectionControls
import com.metrolist.shared.ui.components.SongSwipeActions
import com.metrolist.shared.ui.components.TopPlaylistOrderControls
import com.metrolist.shared.ui.components.libraryCover
import com.metrolist.shared.ui.components.rememberDownloadPlaylistFilter
import com.metrolist.shared.ui.components.rememberScrollingFabState
import com.metrolist.shared.ui.components.topPlaylistOrderControlsText
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.menu.SpeedDialPinMenuItem
import com.metrolist.shared.ui.menu.groupedMenuItemShapes
import com.metrolist.shared.ui.navigation.NavigationBackHandler
import com.metrolist.shared.ui.navigation.navigationPopupSource
import com.metrolist.shared.ui.playback.PlaybackController
import com.metrolist.shared.ui.playback.listState
import com.metrolist.shared.ui.rememberUploadAction
import com.metrolist.shared.ui.screens.LibraryContent
import com.metrolist.shared.ui.screens.LibraryFilter
import com.metrolist.shared.ui.screens.PlaylistContent
import com.metrolist.shared.ui.screens.collectionFilterBarText
import com.metrolist.shared.ui.screens.libraryAutoPlaylists
import com.metrolist.shared.ui.screens.libraryContentText
import com.metrolist.shared.ui.screens.playlistContentText
import com.metrolist.shared.ui.screens.playlistOrderControlsText
import com.metrolist.shared.ui.screens.rememberLibrarySearchScrollState
import com.metrolist.shared.ui.screens.rememberSongOrder
import com.metrolist.shared.ui.selection.rememberSelectionState
import com.metrolist.shared.ui.theme.MdSpacing
import com.metrolist.shared.viewmodels.LibraryViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock
import com.metrolist.shared.model.toSongItem as episodeToSongItem

@OptIn(
    ExperimentalComposeUiApi::class,
    ExperimentalFoundationApi::class,
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
)
@Composable
internal fun MobileLibrary(
    viewModel: LibraryViewModel,
    database: MusicDatabase,
    playbackController: PlaybackController,
    guestPlaybackLocked: Boolean,
    onItemClick: (YTItem) -> Unit,
    onAutoPlaylistClick: (String, String) -> Unit,
    onSongSwipeFeedback: (String) -> Unit,
    modifier: Modifier = Modifier,
    onItemLongClick: ((YTItem) -> Unit)? = null,
    onCreatePlaylist: (() -> Unit)? = null,
    bottomContentPadding: Dp = 0.dp,
) {
    val playbackState by remember(playbackController) {
        playbackController.listState
    }.collectAsState(playbackController.state.value.listState())
    val uiState by viewModel.uiState.collectAsState()
    val contentMatchedSongs by viewModel.contentMatchedSongs.collectAsState()
    val contentSearchHasMore by viewModel.contentSearchHasMore.collectAsState()
    var searchQuery by remember { mutableStateOf("") }
    var isSearchOpen by remember { mutableStateOf(false) }
    LaunchedEffect(searchQuery) { viewModel.setSearchQuery(searchQuery) }
    NavigationBackHandler(enabled = isSearchOpen) {
        isSearchOpen = false
        searchQuery = ""
    }
    val hiddenVersion by HiddenLibraryItems.version.collectAsState()
    var selectedFilter by remember {
        mutableStateOf(
            when (Settings.shared.libraryFilter) {
                LibraryFilterType.DEFAULT -> {
                    when (Settings.shared.defaultOpenTab) {
                        "ARTISTS" -> LibraryFilter.ARTISTS
                        "ALBUMS" -> LibraryFilter.ALBUMS
                        "PLAYLISTS" -> LibraryFilter.PLAYLISTS
                        "PODCASTS" -> if (Settings.shared.hidePodcasts) null else LibraryFilter.PODCASTS
                        else -> null
                    }
                }

                LibraryFilterType.ALL -> {
                    null
                }

                LibraryFilterType.TRACKS -> {
                    LibraryFilter.TRACKS
                }

                LibraryFilterType.PLAYLISTS -> {
                    LibraryFilter.PLAYLISTS
                }

                LibraryFilterType.ARTISTS -> {
                    LibraryFilter.ARTISTS
                }

                LibraryFilterType.ALBUMS -> {
                    LibraryFilter.ALBUMS
                }

                LibraryFilterType.PODCASTS -> {
                    LibraryFilter.PODCASTS
                }

                LibraryFilterType.DOWNLOADED -> {
                    LibraryFilter.DOWNLOADED
                }

                LibraryFilterType.LIKED -> {
                    LibraryFilter.LIKED
                }
            },
        )
    }

    NavigationBackHandler(enabled = selectedFilter != null && !isSearchOpen) {
        selectedFilter = null
        Settings.shared.libraryFilter = LibraryFilterType.ALL
    }

    val gridFilter = selectedFilter?.let { LibraryFilterType.valueOf(it.name) } ?: LibraryFilterType.ALL
    val isGridView = Settings.shared.libraryGridView(gridFilter)
    var manualOrder by remember { mutableStateOf(Settings.shared.libraryManualOrder) }
    val autoPlaylists = libraryAutoPlaylists()

    val hiddenItemKeys = remember(hiddenVersion, Settings.shared.hiddenLibraryPlaylistsJson) { HiddenLibraryItems.keys() }
    var userRefreshing by remember { mutableStateOf(false) }
    val isLoadingNow by rememberUpdatedState(uiState.isLoading)
    LaunchedEffect(userRefreshing) {
        if (!userRefreshing) return@LaunchedEffect
        withTimeoutOrNull(1_500L) { snapshotFlow { isLoadingNow }.first { it } }
        snapshotFlow { isLoadingNow }.first { !it }
        userRefreshing = false
    }
    val pullToRefreshState = rememberPullToRefreshState()
    val libraryGridState = rememberLibrarySearchScrollState(searchQuery, rememberLazyGridState())
    Box(modifier = modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = userRefreshing,
            onRefresh = {
                userRefreshing = true
                if (!isLoadingNow) viewModel.refresh()
            },
            state = pullToRefreshState,
            indicator = {
                RefreshIndicator(
                    state = pullToRefreshState,
                    isRefreshing = userRefreshing,
                    modifier = Modifier.align(Alignment.TopCenter),
                )
            },
            modifier = Modifier.fillMaxSize(),
        ) {
            LibraryContent(
                presentation = viewModel.presentation,
                text = libraryContentText(),
                items = uiState.items,
                albumItems = uiState.albums,
                artistItems = uiState.artists,
                downloadedItems = uiState.downloadedSongs,
                downloadedAlbums = uiState.downloadedAlbums,
                downloadedCollectionSongIds = uiState.downloadedCollectionSongIds,
                searchQuery = searchQuery,
                isSearchOpen = isSearchOpen,
                onSearchQueryChange = { searchQuery = it },
                onSearchToggle = {
                    isSearchOpen = !isSearchOpen
                    if (!isSearchOpen) searchQuery = ""
                },
                contentMatchedSongs = contentMatchedSongs,
                contentSearchHasMore = contentSearchHasMore,
                onLoadMoreContentMatches = viewModel::loadMoreContentMatches,
                onSearchDescendingChange = viewModel::setSearchDescending,
                autoPlaylists = autoPlaylists,
                hiddenItemKeys = hiddenItemKeys,
                isLoading = uiState.isLoading,
                isGridView = isGridView,
                selectedFilter = selectedFilter,
                manualOrder = manualOrder,
                topPadding = MdSpacing.xs + MdSpacing.xxs,
                bottomPadding = bottomContentPadding,
                onFilterChange = { filter ->
                    selectedFilter = filter
                    Settings.shared.libraryFilter =
                        when (filter) {
                            null -> LibraryFilterType.ALL
                            LibraryFilter.TRACKS -> LibraryFilterType.TRACKS
                            LibraryFilter.PLAYLISTS -> LibraryFilterType.PLAYLISTS
                            LibraryFilter.ARTISTS -> LibraryFilterType.ARTISTS
                            LibraryFilter.ALBUMS -> LibraryFilterType.ALBUMS
                            LibraryFilter.PODCASTS -> LibraryFilterType.PODCASTS
                            LibraryFilter.DOWNLOADED -> LibraryFilterType.DOWNLOADED
                            LibraryFilter.LIKED -> LibraryFilterType.LIKED
                        }
                },
                onGridViewChange = {
                    Settings.shared.setLibraryGridView(gridFilter, it)
                },
                onManualOrderChange = {
                    manualOrder = it
                    Settings.shared.libraryManualOrder = it
                },
                onItemClick = onItemClick,
                onPlaySongs = { songs, index -> playbackController.playQueue(songs, index) },
                currentSongId = playbackState.currentSongId,
                isPlaying = playbackState.isPlaying,
                onAutoPlaylistClick = { type ->
                    autoPlaylists.firstOrNull { it.type == type }?.let { onAutoPlaylistClick(type, it.title) }
                },
                itemContainer = { hiddenItem, ytItem, isGridView, onClick, content ->
                    var autoMenuExpanded by remember { mutableStateOf(false) }
                    val onMenuClick: (() -> Unit)? =
                        if (ytItem == null) {
                            { autoMenuExpanded = true }
                        } else {
                            onItemLongClick?.let { callback -> { callback(ytItem) } }
                        }
                    val libraryItemContent: @Composable () -> Unit = {
                        Box {
                            LibraryItemContainer(
                                isGridView = isGridView,
                                onMenuClick = onMenuClick,
                                modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onMenuClick),
                                content = content,
                            )
                            DropdownMenuPopup(expanded = autoMenuExpanded, onDismissRequest = { autoMenuExpanded = false }) {
                                val builtin = BuiltinPlaylist.fromId("auto:${hiddenItem.id}")
                                val menuItemCount = if (builtin == null) 1 else 2
                                DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                                    builtin?.let { builtin ->
                                        val playlist = builtin.playlist(stringResource(builtin.title))
                                        SpeedDialPinMenuItem(playlist, database, count = menuItemCount) { autoMenuExpanded = false }
                                    }
                                    DropdownMenuItem(
                                        text = { Text(stringResource(Res.string.hide_from_library_local)) },
                                        shape = groupedMenuItemShapes(menuItemCount - 1, menuItemCount).shape,
                                        onClick = {
                                            HiddenLibraryItems.hide(hiddenItem)
                                            autoMenuExpanded = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                    if (ytItem is SongItem && !isGridView) {
                        SongSwipeActions(
                            ytItem,
                            onSongSwipeFeedback,
                            enabled = !guestPlaybackLocked && !ytItem.isUnavailable,
                            content = libraryItemContent,
                        )
                    } else {
                        libraryItemContent()
                    }
                },
                scrollState = libraryGridState,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (onCreatePlaylist != null) {
            ScrollingAddButton(
                label = stringResource(Res.string.new_playlist),
                onClick = onCreatePlaylist,
                state = rememberScrollingFabState(libraryGridState),
                modifier = Modifier.align(Alignment.BottomEnd).padding(bottom = bottomContentPadding).padding(16.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MobileSongCollectionScreen(
    type: String,
    title: String,
    localPlaylistId: String?,
    database: MusicDatabase,
    playbackController: PlaybackController,
    onBack: () -> Unit,
    onMoreOptions: (PlaylistItem) -> Unit,
    onSongMenu: (SongItem, (() -> Unit)?, String?) -> Unit,
    onUploadSongs: (String) -> Unit,
    onDownload: (List<SongItem>) -> Unit,
    onRemoveDownloads: (List<String>) -> Unit,
    onAddToPlaylist: (List<SongItem>) -> Unit,
    onSwipeFeedback: (String) -> Unit,
    onSongSwipeFeedback: (String) -> Unit,
    modifier: Modifier = Modifier,
    bottomContentPadding: Dp = 0.dp,
) {
    val scope = rememberCoroutineScope()
    var showAddSong by remember(localPlaylistId) { mutableStateOf(false) }
    val downloadFilter = if (localPlaylistId == null && type == "downloaded") rememberDownloadPlaylistFilter(database) else null
    val downloadFilterState = downloadFilter?.state?.collectAsState()?.value
    val storedPlaylist by remember(database, localPlaylistId) {
        localPlaylistId?.let { database.dao().playlist(it) } ?: flowOf(null)
    }.collectAsState(null)
    val isStoredCollection = localPlaylistId == null && type in setOf("downloaded", "cached")
    val uploaded = localPlaylistId == null && type == "uploaded"
    val uploadAction = if (uploaded) rememberUploadAction({ onSwipeFeedback(it) }) { onUploadSongs(it) } else null
    val showUploads = uploaded && SongUploadQueue.visible.collectAsState(false).value
    val isCachedCollection = localPlaylistId == null && type == "cached"
    val isLikedCollection = localPlaylistId == null && type == "liked"
    val isTopCollection = localPlaylistId == null && type == "top100"
    var topPeriod by remember(type) { mutableStateOf(TopPlaylistPeriod.ALL_TIME) }
    var topDirection by remember(type) { mutableStateOf(SortDirection.DESCENDING) }
    val playlistSortingKey = localPlaylistId?.let { "local:$it" } ?: "special:$type"
    var collectionEntries by remember(type) { mutableStateOf<List<CachedAudioEntity>>(emptyList()) }
    var collectionQuery by remember(type) { mutableStateOf("") }
    val defaultCollectionSort =
        when {
            type == "downloaded" -> Settings.shared.downloadedCollectionSort
            type == "cached" -> Settings.shared.cachedCollectionSort
            else -> CollectionSort.NEWEST
        }
    val defaultCollectionDirection =
        when {
            type == "downloaded" -> Settings.shared.downloadedCollectionSortDirection
            type == "cached" -> Settings.shared.cachedCollectionSortDirection
            else -> SortDirection.DESCENDING
        }
    val collectionSorting =
        Settings.shared.playlistCollectionSorting(
            playlistSortingKey,
            defaultCollectionSort,
            defaultCollectionDirection,
        )
    val collectionSort =
        collectionSorting.sort.let { saved ->
            if (isCachedCollection || saved != CollectionSort.MANUAL) saved else CollectionSort.NEWEST
        }
    val collectionDirection = collectionSorting.direction
    val cachedCustomOrder =
        remember(isCachedCollection, Settings.shared.cachedSongsCustomOrder) {
            if (isCachedCollection) Settings.shared.cachedSongsOrder() else emptyList()
        }
    val countIds =
        remember(isStoredCollection, collectionSort, collectionEntries) {
            if (isStoredCollection && collectionSort == CollectionSort.MOST_PLAYED) collectionEntries.map { it.songId } else emptyList()
        }
    val playCounts by remember(database, countIds) {
        if (countIds.isEmpty()) flowOf(emptyMap()) else database.collectionPlayCounts(countIds)
    }.collectAsState(emptyMap())
    val metadata =
        remember(collectionEntries, playCounts) {
            collectionEntries.associate {
                it.songId to
                    CollectionMeta(it.cachedAt, it.fileSize, it.lastAccessedAt, playCounts[it.songId] ?: 0)
            }
        }
    val playlistReorder =
        remember(localPlaylistId, database, scope) {
            MobilePlaylistReorder(
                scope = scope,
                persist = { mappingId, successorMappingId ->
                    moveSongInLocalPlaylist(database, checkNotNull(localPlaylistId), mappingId, successorMappingId)
                },
                reload = {
                    database
                        .dao()
                        .playlistSongs(checkNotNull(localPlaylistId))
                        .first()
                        .map { it.toSongItem() to it.map }
                },
            )
        }
    var loadedSongs by remember(type, localPlaylistId) { mutableStateOf<List<SongItem>>(emptyList()) }
    var isLoading by remember(type, localPlaylistId) { mutableStateOf(true) }
    var loadError by remember(type, localPlaylistId) { mutableStateOf(false) }
    var retryGeneration by remember(type, localPlaylistId) { mutableIntStateOf(0) }
    val defaultPlaylistSort = if (localPlaylistId != null) Settings.shared.playlistSongSort else Settings.shared.likedSongSort
    val defaultPlaylistDirection =
        if (localPlaylistId != null) Settings.shared.playlistSongSortDirection else Settings.shared.likedSongSortDirection
    val playlistSorting =
        Settings.shared.playlistSongSorting(
            playlistSortingKey,
            defaultPlaylistSort,
            defaultPlaylistDirection,
        )
    val playlistSort = playlistSorting.sort
    val playlistSortDirection = playlistSorting.direction
    val playlistReorderMode = playlistSort.isReordering(Settings.shared.playlistEditLock, localPlaylistId != null || type == "liked")
    val selection = rememberSelectionState(localPlaylistId ?: type)
    LaunchedEffect(downloadFilterState) { selection.exit() }
    var selectionQuery by remember(localPlaylistId ?: type) { mutableStateOf("") }
    var confirmRemoveSelected by remember(type) { mutableStateOf(false) }
    val playbackState by remember(playbackController) {
        playbackController.listState
    }.collectAsState(playbackController.state.value.listState())
    val blockedVersion by BlockedContent.version.collectAsState()
    val blocked = remember(blockedVersion) { BlockedContent.snapshot() }

    LaunchedEffect(type, localPlaylistId, database, retryGeneration, topPeriod.takeIf { isTopCollection }) {
        isLoading = true
        loadError = false
        if (type == "uploaded" && localPlaylistId == null) {
            launch {
                try {
                    withContext(Dispatchers.IO) {
                        database.refreshUploadedSongs(GlobalYouTubeRepository.instance, force = retryGeneration > 0)
                    }
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: Exception) {
                    loadError = true
                } finally {
                    isLoading = false
                }
            }
            database.dao().uploadedSongsByNameAsc().collect { stored ->
                loadedSongs = stored.map { it.toSongItem() }
                if (stored.isNotEmpty()) isLoading = false
            }
            return@LaunchedEffect
        }
        loadedSongs =
            try {
                val loaded =
                    if (localPlaylistId != null) {
                        database.refreshHistoryPlaylist(localPlaylistId)
                        database
                            .dao()
                            .playlistSongs(localPlaylistId)
                            .collect { entries ->
                                playlistReorder.update(entries.map { it.toSongItem() to it.map })
                                isLoading = false
                            }
                        return@LaunchedEffect
                    } else {
                        when (type) {
                            "liked" -> {
                                SongLikeState.likedSongsFlow.collect {
                                    loadedSongs = it
                                    isLoading = false
                                }
                                return@LaunchedEffect
                            }

                            "downloaded" -> {
                                database.dao().cachedAudioByKind(KIND_DOWNLOAD).collect { entries ->
                                    val storedSongs = database.dao().getSongsByIds(entries.map { it.songId }).associateBy { it.id }
                                    collectionEntries = entries
                                    loadedSongs =
                                        entries.filter(::isAvailableDownload).map { entry ->
                                            entry.toSongItem(storedSongs[entry.songId])
                                        }
                                    isLoading = false
                                }
                                return@LaunchedEffect
                            }

                            "top100" -> {
                                database
                                    .mostPlayedHistorySongs(
                                        sinceMs = topPeriod.fromTimestamp(Clock.System.now().toEpochMilliseconds()),
                                    ).collect { songs ->
                                        loadedSongs = songs
                                        isLoading = false
                                    }
                                return@LaunchedEffect
                            }

                            "cached" -> {
                                database.dao().cachedAudioByKind(KIND_CACHE).collect { entries ->
                                    val storedSongs = database.dao().getSongsByIds(entries.map { it.songId }).associateBy { it.id }
                                    collectionEntries = entries
                                    loadedSongs =
                                        entries.map { entry ->
                                            entry.toSongItem(storedSongs[entry.songId])
                                        }
                                    isLoading = false
                                }
                                return@LaunchedEffect
                            }

                            "podcasts" -> {
                                val remoteEpisodes =
                                    runCatching {
                                        GlobalYouTubeRepository.instance.getNewPodcastEpisodes()
                                    }.getOrDefault(emptyList())
                                if (remoteEpisodes.isNotEmpty()) {
                                    remoteEpisodes
                                } else {
                                    database
                                        .dao()
                                        .savedPodcastEpisodesByCreateDateAsc()
                                        .first()
                                        .map { it.toSongItem() }
                                }
                            }

                            "SE" -> {
                                val remoteEpisodes =
                                    runCatching {
                                        GlobalYouTubeRepository.instance.getSavedEpisodes(limit = null)
                                    }.getOrDefault(emptyList())
                                if (remoteEpisodes.isNotEmpty()) {
                                    remoteEpisodes.map { it.episodeToSongItem() }
                                } else {
                                    database
                                        .dao()
                                        .savedPodcastEpisodesByCreateDateAsc()
                                        .first()
                                        .map { it.toSongItem() }
                                }
                            }

                            else -> {
                                emptyList()
                            }
                        }
                    }
                loaded
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                loadError = true
                emptyList()
            }
        isLoading = false
    }

    val songMetadataRevision by SongMetadataState.revision.collectAsState()
    val likedSongRecency by SongLikeState.likedSongRecency.collectAsState()
    val playbackValues = SongMetadataState.playbackValues(playlistSort.takeIf { isLikedCollection || localPlaylistId != null })
    val playlistEntries = remember(playlistReorder.entries, blocked) { playlistReorder.entries.filterNot { blocked.isBlocked(it.first) } }
    val baseSongs =
        remember(localPlaylistId, playlistEntries, loadedSongs, blocked) {
            if (localPlaylistId != null) playlistEntries.map { it.first } else loadedSongs.filterNot(blocked::isBlocked)
        }
    val artistAliases = if (isStoredCollection && collectionSort == CollectionSort.ARTIST) ArtistNameAliases.aliases else emptyMap()
    val sortedSongs =
        remember(
            baseSongs,
            likedSongRecency,
            songMetadataRevision,
            playbackValues,
            isLikedCollection,
            isTopCollection,
            topDirection,
            playlistSort,
            playlistSortDirection,
            playlistReorderMode,
            isStoredCollection,
            isCachedCollection,
            metadata,
            downloadFilterState,
            collectionQuery,
            collectionSort,
            collectionDirection,
            cachedCustomOrder,
            artistAliases,
        ) {
            if (playbackValues == null) {
                null
            } else if (isStoredCollection) {
                (
                    downloadFilterState?.apply(
                        baseSongs,
                    ) ?: baseSongs
                ).presentCollection(
                    collectionQuery,
                    collectionSort,
                    collectionDirection,
                    customOrder = if (isCachedCollection) cachedCustomOrder else emptyList(),
                    artistAliases = artistAliases,
                ) {
                    metadata[it.id]
                }
            } else if (isTopCollection) {
                baseSongs.sortedForTopPlaylist(topDirection)
            } else if (localPlaylistId != null && !playlistReorderMode) {
                baseSongs.sortedForPlaylist(playlistSort, playlistSortDirection, playbackValues = playbackValues)
            } else if (isLikedCollection && !playlistReorderMode) {
                baseSongs.sortedForLikedPlaylist(playlistSort, playlistSortDirection, likedSongRecency, playbackValues)
            } else {
                baseSongs
            }
        }
    val order =
        rememberSongOrder(playlistSortingKey, baseSongs, sortedSongs, playlistSort, playlistSortDirection, selectionQuery, selection.active)
    val songs = order.songs
    val errorText = stringResource(Res.string.error)
    val retryText = stringResource(Res.string.retry)
    val builtin = BuiltinPlaylist.fromId(localPlaylistId ?: "auto:$type")
    val resolvedTitle = builtin?.let { stringResource(it.title) } ?: title

    when {
        (isLoading && !showUploads) || songs == null -> {
            LoadingScreen(modifier.fillMaxSize())
        }

        loadError && loadedSongs.isEmpty() && !showUploads -> {
            Column(
                modifier = modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(errorText)
                if (uploaded) UploadQueuePanel(uploadAction)
                Button(onClick = { retryGeneration++ }, modifier = Modifier.padding(top = 12.dp), shapes = ButtonDefaults.shapes()) {
                    Text(retryText)
                }
            }
        }

        else -> {
            val customCover =
                if (localPlaylistId ==
                    null
                ) {
                    Settings.shared.collectionCovers[type]
                } else {
                    storedPlaylist?.playlist?.customThumbnailUrl
                }
            PopupVisibility(visible = showAddSong && localPlaylistId != null) {
                ModalBottomSheet(onDismissRequest = { showAddSong = false }) {
                    AddSongSheetContent(
                        database = database,
                        isLocalPlaylist = true,
                        existingSongIds = baseSongs.mapTo(mutableSetOf()) { it.id },
                        onDismiss = { showAddSong = false },
                        onAddSong = { song, allowDuplicate ->
                            scope.launch {
                                addSongToStoredPlaylist(
                                    database,
                                    GlobalYouTubeRepository.instance,
                                    checkNotNull(localPlaylistId),
                                    song,
                                    allowDuplicate,
                                ).onFailure { onSwipeFeedback(errorText) }
                            }
                        },
                    )
                }
            }
            val playlist =
                remember(type, localPlaylistId, resolvedTitle, baseSongs, storedPlaylist, customCover) {
                    PlaylistItem(
                        id = localPlaylistId ?: type,
                        title = if (builtin != null) resolvedTitle else storedPlaylist?.title ?: resolvedTitle,
                        thumbnail = customCover ?: storedPlaylist?.thumbnailUrl ?: baseSongs.firstOrNull()?.thumbnail,
                        customThumbnail = customCover,
                        author = null,
                        songCount = "${baseSongs.size}",
                        isEditable = storedPlaylist?.playlist?.isEditable == true,
                        isLocal = localPlaylistId != null,
                    )
                }
            val fallbackIcon =
                when (type) {
                    "liked" -> MetrolistIcons.Filled.Favorite
                    "downloaded" -> MetrolistIcons.Outlined.Download
                    "top100" -> MetrolistIcons.AutoMirrored.Outlined.TrendingUp
                    "cached" -> MetrolistIcons.Outlined.Cached
                    "uploaded" -> MetrolistIcons.Outlined.Backup
                    "podcasts" -> MetrolistIcons.Filled.Podcasts
                    "SE" -> MetrolistIcons.AutoMirrored.Outlined.QueueMusic
                    else -> MetrolistIcons.AutoMirrored.Rounded.QueueMusic
                }

            val metadataRevision by SongMetadataState.revision.collectAsState()
            val displayedSongs = remember(songs, selectionQuery, metadataRevision) { songs.filterForPlaylistSearch(selectionQuery) }

            fun key(song: SongItem) =
                if (isLikedCollection) {
                    song.id
                } else {
                    song.playlistOccurrenceKey(
                        songs
                            .indexOfFirst {
                                it === song
                            }.coerceAtLeast(0),
                    )
                }
            val displayedRows =
                remember(songs, displayedSongs, isLikedCollection) {
                    val visible = displayedSongs.toSet()
                    songs.mapIndexedNotNull { index, song ->
                        if (song in visible) song to (if (isLikedCollection) song.id else song.playlistOccurrenceKey(index)) else null
                    }
                }
            val selectedSongs =
                remember(displayedRows, selection.active, selection.selectedIds) {
                    if (selection.active) displayedRows.filter { selection.isSelected(it.second) }.map { it.first } else emptyList()
                }
            val displayedKeys = remember(displayedRows) { displayedRows.mapTo(mutableSetOf()) { it.second } }

            val mixId = localPlaylistId?.takeUnless(::isHistoryPlaylistId) ?: BuiltinPlaylist.LIKED.id.takeIf { isLikedCollection }

            fun mixOriginFor(queue: List<SongItem>) = mixingQueueOrigin(mixId?.takeIf { selectionQuery.isBlank() }, queue, baseSongs)
            val mixOrigin = remember(mixId, displayedSongs, baseSongs, selectionQuery) { mixOriginFor(displayedSongs) }

            fun playSongs(
                shuffle: Boolean,
                selected: List<SongItem>? = null,
            ) {
                order.whenReady { queue ->
                    val tracks =
                        when {
                            selected == null -> queue
                            queue === songs -> selected
                            else -> queue.filter(selected.toSet()::contains)
                        }.fromOrderedPlaylist(
                            localPlaylistId,
                            playlist.title,
                            if (selected == null && !shuffle) mixOriginFor(queue) else null,
                        )
                    if (tracks.isNotEmpty()) {
                        if (shuffle) playbackController.shuffleQueue(tracks) else playbackController.play(tracks.first(), tracks)
                    }
                }
            }

            fun openSongMenu(song: SongItem) {
                val mapping = playlistEntries.firstOrNull { it.first === song }?.second
                onSongMenu(
                    song,
                    mapping?.let { selected ->
                        {
                            scope.launch { removeSongFromLocalPlaylist(database, selected).onFailure { loadError = true } }
                        }
                    },
                    null,
                )
            }
            PlaylistContent(
                mixingPlaylistId = mixId.takeIf { playbackController is MobileMixHost },
                onEditTransition = playbackController.mobileMixEditor(mixOrigin.takeUnless { selection.active }),
                isTrackSelected = { selection.isSelected(key(it)) },
                trackContainer = { song, isSuggestion, content ->
                    val mapping = playlistEntries.firstOrNull { it.second.id == song.playlistLocalMappingId }?.second
                    SongSwipeActions(
                        song.fromPlaylist(queuePlaylist(localPlaylistId, playlist.title).takeUnless { isSuggestion }),
                        onSongSwipeFeedback,
                        enabled = !playlistReorderMode && !selection.active,
                        onRemoveFromPlaylist =
                            if (!isSuggestion && playlist.canEdit && mapping != null) {
                                {
                                    scope.launch {
                                        removeSongFromLocalPlaylist(database, mapping).onFailure { onSwipeFeedback(errorText) }
                                    }
                                }
                            } else {
                                null
                            },
                        content = content,
                    )
                },
                playlist = playlist,
                songs = displayedSongs,
                artworkSongs = baseSongs,
                onAddSong = if (localPlaylistId != null) ({ showAddSong = true }) else null,
                searchQuery = selectionQuery,
                onSearchQueryChange = { selectionQuery = it },
                text = playlistContentText(useTrackCount = localPlaylistId == null && type in setOf("podcasts", "SE")),
                onPlayAll = { playSongs(shuffle = false) },
                onShuffle = { playSongs(shuffle = true) },
                onMoreOptions =
                    when {
                        localPlaylistId != null -> {
                            { onMoreOptions(playlist.copy(isLocal = true)) }
                        }

                        else -> {
                            { onMoreOptions(playlist.copy(id = "auto:$type")) }
                        }
                    },
                onTrackClick = { _, index ->
                    if (selection.active) {
                        selection.toggle(displayedRows[index].second)
                    } else {
                        order.clickTrack(displayedSongs, index, selecting = false) { _, queue, target ->
                            playbackController
                                .playQueue(queue.fromOrderedPlaylist(localPlaylistId, playlist.title, mixOriginFor(queue)), target)
                        }
                    }
                },
                onTrackLongClick = { song ->
                    selection.selectRange(key(song), displayedRows.map { it.second })
                },
                selectionActive = selection.active,
                selectionControls = {
                    SongSelectionControls(
                        selectedCount = selectedSongs.size,
                        selectedSongs = selectedSongs,
                        onPlay = { playSongs(shuffle = false, selected = selectedSongs) },
                        onShuffle = { playSongs(shuffle = true, selected = selectedSongs) },
                        allSelected = selection.allSelected(displayedKeys),
                        onDone = selection::exit,
                        onSelectAll = { selection.toggleAll(displayedKeys) },
                        onPlayNext = { playbackController.playNext(selectedSongs.fromPlaylist(localPlaylistId, playlist.title)) },
                        onAddToQueue = { playbackController.addToQueue(selectedSongs.fromPlaylist(localPlaylistId, playlist.title)) },
                        onDownload = { onDownload(selectedSongs) },
                        onAddToPlaylist = { onAddToPlaylist(selectedSongs) },
                        onRemove =
                            when {
                                isLikedCollection -> {
                                    { SongLikeState.removeLikes(selectedSongs.map { it.id }) }
                                }

                                localPlaylistId != null -> {
                                    {
                                        val keys = selectedSongs.mapTo(mutableSetOf(), ::key)
                                        val mappings = playlistEntries.filter { key(it.first) in keys }.map { it.second }
                                        selection.exit()
                                        scope.launch {
                                            for (mapping in mappings) {
                                                if (removeSongFromLocalPlaylist(database, mapping).isFailure) {
                                                    loadError = true
                                                    break
                                                }
                                            }
                                        }
                                    }
                                }

                                type == "downloaded" -> {
                                    { confirmRemoveSelected = true }
                                }

                                else -> {
                                    null
                                }
                            },
                        removeLabel =
                            if (type == "downloaded") {
                                stringResource(Res.string.remove_selected_count, selectedSongs.size)
                            } else {
                                null
                            },
                    )
                },
                trackTrailingContent = { song, index ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (selection.active) {
                            val occurrenceKey = displayedRows[index].second
                            Checkbox(checked = selection.isSelected(occurrenceKey), onCheckedChange = { selection.toggle(occurrenceKey) })
                        } else {
                            IconButton(
                                modifier = Modifier.navigationPopupSource(),
                                onClick = { openSongMenu(song) },
                                shapes = IconButtonDefaults.shapes(),
                            ) {
                                Icon(MetrolistIcons.Default.MoreVert, stringResource(Res.string.more_options))
                            }
                        }
                    }
                },
                onTrackMenuClick = { song, _ -> openSongMenu(song) },
                reorderMode = playlistReorderMode,
                onReorder = { fromIndex, toIndex ->
                    val from = displayedSongs.getOrNull(fromIndex)
                    val to = displayedSongs.getOrNull(toIndex)
                    if (from != null && to != null) {
                        if (localPlaylistId != null) {
                            val fromMappingId = playlistEntries.firstOrNull { it.first === from }?.second?.id
                            val toMappingId = playlistEntries.firstOrNull { it.first === to }?.second?.id
                            if (fromMappingId != null && toMappingId != null) {
                                playlistReorder.move(
                                    fromMappingId,
                                    toMappingId,
                                    selectedSongs.mapNotNullTo(mutableSetOf()) { it.playlistLocalMappingId },
                                )
                            }
                        } else if (isLikedCollection) {
                            SongLikeState.moveLike(from.id, to.id, selectedSongs.mapTo(mutableSetOf()) { it.id })
                        }
                    }
                },
                onReorderFinished = { playlistReorder.commit { onSwipeFeedback(errorText) } },
                aboveOrderControls =
                    if (uploaded) {
                        { UploadQueuePanel(uploadAction) }
                    } else if (isStoredCollection && downloadFilter != null) {
                        { DownloadPlaylistFilterBar(downloadFilter, database) }
                    } else {
                        null
                    },
                orderControls =
                    if (isStoredCollection) {
                        {
                            Column {
                                CollectionFilterBar(
                                    showSearch = false,
                                    text =
                                        collectionFilterBarText(
                                            includeManual =
                                                isCachedCollection &&
                                                    (collectionSort == CollectionSort.MANUAL || cachedCustomOrder.isNotEmpty()),
                                        ),
                                    query = collectionQuery,
                                    onQueryChange = { collectionQuery = it },
                                    sort = collectionSort,
                                    onSortChange = {
                                        Settings.shared.setPlaylistCollectionSorting(
                                            playlistSortingKey,
                                            SavedPlaylistCollectionSorting(it, it.defaultDirection),
                                        )
                                    },
                                    sortDirection = collectionDirection,
                                    onSortDirectionChange = {
                                        Settings.shared.setPlaylistCollectionSorting(
                                            playlistSortingKey,
                                            SavedPlaylistCollectionSorting(collectionSort, it),
                                        )
                                    },
                                    modifier = Modifier.padding(vertical = 8.dp),
                                )
                            }
                        }
                    } else if (isTopCollection) {
                        {
                            TopPlaylistOrderControls(
                                text = topPlaylistOrderControlsText(),
                                period = topPeriod,
                                sortDirection = topDirection,
                                onPeriodChange = { topPeriod = it },
                                onSortDirectionChange = { topDirection = it },
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        }
                    } else if (isLikedCollection || localPlaylistId != null) {
                        {
                            PlaylistOrderControls(
                                text = playlistOrderControlsText(),
                                sort = playlistSort,
                                sortDirection = playlistSortDirection,
                                reorderMode = playlistReorderMode,
                                canReorder = true,
                                onSortChange = {
                                    Settings.shared.setPlaylistSongSorting(
                                        playlistSortingKey,
                                        SavedPlaylistSongSorting(it, it.directionOnSelection(playlistSortDirection)),
                                    )
                                },
                                onSortDirectionChange = {
                                    Settings.shared.setPlaylistSongSorting(
                                        playlistSortingKey,
                                        SavedPlaylistSongSorting(playlistSort, it),
                                    )
                                },
                                onReorderModeChange = {
                                    Settings.shared.playlistEditLock = !it
                                },
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        }
                    } else {
                        null
                    },
                onBackClick = onBack,
                fallbackIcon = fallbackIcon,
                cover = if (localPlaylistId == null && customCover == null) libraryCover(type) else null,
                currentSongId = playbackState.currentSongId,
                currentQueueItemId = playbackState.originalQueueItemId,
                currentSongOccurrenceKey = if (isLikedCollection) null else playbackState.currentSongOccurrenceKey,
                isPlaying = playbackState.isPlaying,
                contentPadding = PaddingValues(bottom = bottomContentPadding),
                modifier = modifier.fillMaxSize(),
            )
            PopupVisibility(visible = confirmRemoveSelected) {
                AlertDialog(
                    onDismissRequest = { confirmRemoveSelected = false },
                    title = {
                        Text(
                            pluralStringResource(Res.plurals.stored_remove_selected_title, selectedSongs.size, selectedSongs.size),
                        )
                    },
                    text = { Text(stringResource(Res.string.stored_remove_selected_message)) },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                confirmRemoveSelected = false
                                onRemoveDownloads(selectedSongs.map(SongItem::id))
                                selection.exit()
                            },
                            shapes = ButtonDefaults.shapes(),
                        ) { Text(stringResource(Res.string.remove), color = MaterialTheme.colorScheme.error) }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = { confirmRemoveSelected = false },
                            shapes = ButtonDefaults.shapes(),
                        ) { Text(stringResource(Res.string.cancel)) }
                    },
                )
            }
        }
    }
}
