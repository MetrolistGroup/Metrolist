@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.mobile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.shared.api.PlaylistNotFoundException
import com.metrolist.shared.api.playlistSongs
import com.metrolist.shared.api.podcastLoadErrorMessage
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.cacheRemotePlaylist
import com.metrolist.shared.db.cachedRemotePlaylistSections
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.error
import com.metrolist.shared.generated.resources.error_occurred
import com.metrolist.shared.generated.resources.more_options
import com.metrolist.shared.generated.resources.playlist_removed_from_youtube
import com.metrolist.shared.generated.resources.retry
import com.metrolist.shared.generated.resources.unable_to_load_podcast
import com.metrolist.shared.generated.resources.unable_to_update_podcast
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.AlbumPage
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.ArtistPageResult
import com.metrolist.shared.model.EpisodeItem
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.PodcastPage
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.canEdit
import com.metrolist.shared.model.filterForPlaylistSearch
import com.metrolist.shared.model.indexOfPlaylistOccurrence
import com.metrolist.shared.model.isReordering
import com.metrolist.shared.model.playlistOccurrenceKey
import com.metrolist.shared.model.playlistSearchIndices
import com.metrolist.shared.model.sortedForPlaylist
import com.metrolist.shared.model.toSongItem
import com.metrolist.shared.model.withDownloadsPlayable
import com.metrolist.shared.model.withPlayedUpdate
import com.metrolist.shared.model.withSavedUpdate
import com.metrolist.shared.playback.albumMixId
import com.metrolist.shared.playback.fromPlaylist
import com.metrolist.shared.playback.fullArtistShelfQueue
import com.metrolist.shared.playback.mixingQueueOrigin
import com.metrolist.shared.playback.playlistMixId
import com.metrolist.shared.playback.queuePlaylist
import com.metrolist.shared.playlist.PlaylistChanges
import com.metrolist.shared.playlist.addSongToStoredPlaylist
import com.metrolist.shared.playlist.moveSongInStoredPlaylist
import com.metrolist.shared.playlist.removeSongsFromStoredPlaylist
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.SavedPlaylistSongSorting
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.AlbumLikeState
import com.metrolist.shared.state.AlbumLikeToggleAlreadyInProgressException
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.PodcastLibrary
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.state.setArtistSubscribed
import com.metrolist.shared.ui.components.AddSongSheetContent
import com.metrolist.shared.ui.components.CollectionPreviews
import com.metrolist.shared.ui.components.ContainedLoadingIndicator
import com.metrolist.shared.ui.components.LoadingScreen
import com.metrolist.shared.ui.components.ModalBottomSheet
import com.metrolist.shared.ui.components.PlaylistOrderControls
import com.metrolist.shared.ui.components.PopupVisibility
import com.metrolist.shared.ui.components.SongSelectionControls
import com.metrolist.shared.ui.components.SongSwipeActions
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.navigation.navigationPopupSource
import com.metrolist.shared.ui.playback.PlaybackController
import com.metrolist.shared.ui.playback.listState
import com.metrolist.shared.ui.screens.AboutArtistContent
import com.metrolist.shared.ui.screens.AlbumContent
import com.metrolist.shared.ui.screens.ArtistScreen
import com.metrolist.shared.ui.screens.PlaylistContent
import com.metrolist.shared.ui.screens.PodcastContent
import com.metrolist.shared.ui.screens.albumContentText
import com.metrolist.shared.ui.screens.playlistContentText
import com.metrolist.shared.ui.screens.playlistOrderControlsText
import com.metrolist.shared.ui.selection.rememberSelectionState
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.utils.ShareUrls
import com.metrolist.shared.viewmodels.AboutArtistViewModel
import com.metrolist.shared.viewmodels.ArtistSubscriptionState
import com.metrolist.shared.viewmodels.PlaylistPageLoader
import com.metrolist.shared.viewmodels.artistCatalogTitles
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.TimeSource

@Composable
internal fun MobileAlbumScreen(
    albumId: String,
    loader: MobileDetailLoader<AlbumPage>,
    playbackController: PlaybackController,
    onBack: () -> Unit,
    onArtistClick: (String) -> Unit,
    onAlbumClick: (String) -> Unit,
    onMoreOptions: (AlbumItem) -> Unit,
    onSongMenu: (SongItem) -> Unit,
    onSwipeFeedback: (String) -> Unit,
    onSongSwipeFeedback: (String) -> Unit,
    onDownload: (List<SongItem>) -> Unit,
    onAddToPlaylist: (List<SongItem>) -> Unit,
    modifier: Modifier = Modifier,
    bottomContentPadding: Dp = 0.dp,
    downloadedSongIds: Set<String> = emptySet(),
) {
    val isFavorite by remember(albumId) { AlbumLikeState.albumLiked(albumId) }.collectAsState(false)
    val favoriteErrorText = stringResource(Res.string.error_occurred)
    val selection = rememberSelectionState(albumId)
    val albumPage = loader.page
    val isLoading = loader.isLoading
    val playbackState by remember(playbackController) {
        playbackController.listState
    }.collectAsState(playbackController.state.value.listState())
    val errorText = stringResource(Res.string.error)

    val blockedVersion by BlockedContent.version.collectAsState()

    val loadError = errorText.takeIf { loader.failed }

    LaunchedEffect(loader.failed) {
        if (loader.failed && albumPage != null) onSwipeFeedback(errorText)
    }

    when {
        isLoading && albumPage == null -> {
            LoadingScreen(modifier.fillMaxSize())
        }

        albumPage == null -> {
            Column(
                modifier = modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(loadError ?: errorText)
                Button(onClick = loader::load, modifier = Modifier.padding(top = 12.dp), shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(Res.string.retry))
                }
            }
        }

        else -> {
            val loaded = albumPage
            val resolvedPage =
                remember(loaded, blockedVersion, downloadedSongIds) {
                    BlockedContent.filterAlbumPage(loaded).let {
                        it.copy(songs = it.songs.withDownloadsPlayable(downloadedSongIds))
                    }
                }
            val (page, occurrenceKeys) =
                remember(resolvedPage) {
                    val keys =
                        buildMap<String, MutableList<Pair<SongItem, String>>>(resolvedPage.songs.size) {
                            resolvedPage.songs.forEach { song ->
                                val bucket = getOrPut(song.id) { mutableListOf() }
                                bucket.add(song to song.playlistOccurrenceKey(bucket.size))
                            }
                        }
                    resolvedPage to keys
                }

            fun occurrenceKey(song: SongItem): String = occurrenceKeys[song.id]?.firstOrNull { it.first === song }?.second ?: song.id

            var searchQuery by remember(page.album.id) { mutableStateOf("") }

            fun playAlbum(
                queue: List<SongItem>,
                index: Int = 0,
            ) {
                val origin = mixingQueueOrigin(albumMixId(page.album.id).takeIf { searchQuery.isBlank() }, queue, page.songs)
                playbackController.playQueue(queue.fromOrderedPlaylist(null, page.album.title, origin), index)
            }

            AlbumContent(
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                header =
                    if (loader.failed) {
                        {
                            Button(onClick = loader::load, modifier = Modifier.padding(16.dp), shapes = ButtonDefaults.shapes()) {
                                Text(stringResource(Res.string.retry))
                            }
                        }
                    } else {
                        null
                    },
                isTrackSelected = { selection.isSelected(occurrenceKey(it)) },
                trackContainer = { song, content -> SongSwipeActions(song, onSongSwipeFeedback, content = content) },
                album = page.album,
                songs = page.songs,
                text = albumContentText(),
                onPlayAll = { queue -> playAlbum(queue) },
                onShuffle = { queue ->
                    playbackController.shuffleQueue(queue)
                },
                onMoreOptions = { onMoreOptions(page.album) },
                isFavorite = isFavorite,
                onFavorite = {
                    AlbumLikeState.toggleAlbumLike(page.album, page.songs) { result ->
                        if (result.exceptionOrNull() !is AlbumLikeToggleAlreadyInProgressException && result.isFailure) {
                            onSwipeFeedback(favoriteErrorText)
                        }
                    }
                },
                onArtistClick = onArtistClick,
                onAlbumClick = onAlbumClick,
                onTrackClick = { song, queue, index ->
                    if (selection.active) {
                        selection.toggle(occurrenceKey(song))
                    } else {
                        playAlbum(queue, index)
                    }
                },
                onTrackLongClick = { song, displayedSongs ->
                    selection.selectRange(occurrenceKey(song), displayedSongs.map(::occurrenceKey))
                },
                selectionActive = selection.active,
                selectionControls = {
                    val selectedSongs = page.songs.filter { selection.isSelected(occurrenceKey(it)) }
                    val allIds = page.songs.mapTo(mutableSetOf(), ::occurrenceKey)
                    SongSelectionControls(
                        selectedCount = selectedSongs.size,
                        selectedSongs = selectedSongs,
                        onPlay = { playbackController.playQueue(selectedSongs) },
                        onShuffle = {
                            playbackController.shuffleQueue(selectedSongs)
                        },
                        allSelected = selection.allSelected(allIds),
                        onDone = selection::exit,
                        onSelectAll = { selection.toggleAll(allIds) },
                        onPlayNext = { playbackController.playNext(selectedSongs) },
                        onAddToQueue = { playbackController.addToQueue(selectedSongs) },
                        onDownload = { onDownload(selectedSongs) },
                        onAddToPlaylist = { onAddToPlaylist(selectedSongs) },
                    )
                },
                trackTrailingContent = { song, _ ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (selection.active) {
                            val key = occurrenceKey(song)
                            Checkbox(checked = selection.isSelected(key), onCheckedChange = { selection.toggle(key) })
                        } else {
                            IconButton(
                                modifier = Modifier.navigationPopupSource(),
                                onClick = { onSongMenu(song) },
                                shapes = IconButtonDefaults.shapes(),
                            ) {
                                Icon(MetrolistIcons.Default.MoreVert, stringResource(Res.string.more_options))
                            }
                        }
                    }
                },
                onTrackMenuClick = onSongMenu,
                onBackClick = onBack,
                currentSongId = playbackState.currentSongId,
                isPlaying = playbackState.isPlaying,
                description = page.description,
                otherVersions = page.otherVersions,
                contentPadding = PaddingValues(bottom = 88.dp + bottomContentPadding),
                modifier = modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
internal fun MobileArtistScreen(
    artistId: String,
    database: MusicDatabase,
    loader: MobileDetailLoader<ArtistPageResult>,
    subscription: ArtistSubscriptionState,
    fallbackTitle: String? = null,
    playbackController: PlaybackController,
    onBack: () -> Unit,
    onAbout: (ArtistItem, List<String>) -> Unit,
    onItemClick: (YTItem) -> Unit,
    onSongMenu: (YTItem) -> Unit,
    onError: (String) -> Unit,
    onBrowse: ((MobileBrowseDestination) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val playbackState by remember(playbackController) {
        playbackController.listState
    }.collectAsState(playbackController.state.value.listState())
    val artistPage = loader.page
    val isLoading = loader.isLoading
    var operationError by remember(loader) { mutableStateOf<String?>(null) }
    val errorText = stringResource(Res.string.error)

    val blockedVersion by BlockedContent.version.collectAsState()

    val loadError = operationError ?: errorText.takeIf { loader.failed }

    if (!isLoading && artistPage == null) {
        Column(
            modifier = modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(loadError ?: errorText)
            Button(onClick = loader::load, modifier = Modifier.padding(top = 12.dp), shapes = ButtonDefaults.shapes()) {
                Text(stringResource(Res.string.retry))
            }
        }
        return
    }

    val page = remember(artistPage, blockedVersion) { artistPage?.let(BlockedContent::filterArtistPage) }
    val sections = page?.sections.orEmpty()
    val artist =
        remember(page, fallbackTitle) {
            (sections["header"]?.firstOrNull() as? ArtistItem)
                ?: page?.let {
                    ArtistItem(
                        id = artistId,
                        title = fallbackTitle.orEmpty(),
                        thumbnail = null,
                    )
                }
        }
    val allSongs =
        remember(sections) {
            sections.values
                .flatten()
                .filterIsInstance<SongItem>()
                .distinctBy { it.id }
        }

    fun playArtistSongs(shuffle: Boolean) {
        scope.launch {
            val songs = GlobalYouTubeRepository.instance.getArtistSongs(artistId, page) { operationError = errorText }
            if (shuffle) {
                playbackController.shuffleQueue(songs, songsOnly = true)
            } else {
                songs.firstOrNull()?.let {
                    if (playbackController.state.value.isShuffled) playbackController.toggleShuffle()
                    playbackController.play(it, songs, songsOnly = true)
                }
            }
        }
    }

    val likedSongIds by SongLikeState.likedSongIdsForDisplay.collectAsState(
        remember {
            SongLikeState.likedSongsForDisplay.mapTo(hashSetOf()) { it.id }
        },
    )
    ArtistScreen(
        currentSongId = playbackState.currentSongId,
        isPlaying = playbackState.isPlaying,
        artist = artist,
        artistId = artistId,
        initialArtistName = fallbackTitle,
        sections = sections,
        sectionBrowseIds = page?.sectionBrowseIds.orEmpty(),
        isLoading = isLoading,
        errorMessage = loadError,
        onRefresh = {
            operationError = null
            loader.load()
        },
        onItemClick = { sectionTitle, item ->
            if (item is SongItem) {
                scope.launch {
                    val songs = fullArtistShelfQueue(item, sectionTitle, sections, page?.sectionBrowseIds.orEmpty())
                    playbackController.play(songs.first { it.id == item.id }, songs)
                }
            } else {
                onItemClick(item)
            }
        },
        onItemLongClick = onSongMenu,
        onSectionClick =
            onBrowse?.let { browse ->
                { browseId, params, title ->
                    browse(MobileBrowseDestination(browseId, params, title, artistId))
                }
            },
        isSubscribed = subscription.isSubscribed,
        subscribeSuccessCount = subscription.subscribeSuccessCount,
        showSubscribe = true,
        onUnblockClick = { BlockedContent.unblockArtist(artist?.id ?: artistId) },
        onSubscribeClick = {
            subscription.toggle(
                scope,
                request = {
                    database.setArtistSubscribed(
                        GlobalYouTubeRepository.instance,
                        artistId,
                        artist?.title ?: fallbackTitle.orEmpty(),
                        it,
                        artist?.thumbnail,
                    )
                },
                onError = { onError(errorText) },
            )
        },
        isSongLiked = { songId -> songId.isNotBlank() && songId in likedSongIds },
        onLikeSong = { SongLikeState.toggleLike(it) },
        onBackClick = onBack,
        onAboutClick = { artist?.let { onAbout(it, artistCatalogTitles(artistPage?.sections.orEmpty())) } },
        description = artist?.description,
        aboutImageUrl = artist?.banner ?: artist?.thumbnail,
        onMenuClick = {
            onSongMenu(artist ?: CollectionPreviews.artist(artistId) ?: ArtistItem(artistId, fallbackTitle.orEmpty(), null))
        },
        onPlayAllClick = { playArtistSongs(false) },
        onShuffleClick = { playArtistSongs(true) },
        onMixClick = {
            allSongs.firstOrNull { !it.isUnavailable }?.let { playbackController.startRadio(it) }
        },
        contentPadding = PaddingValues(bottom = 88.dp),
        modifier = modifier.fillMaxSize(),
    )
}

@Composable
internal fun MobilePlaylistScreen(
    playlistId: String,
    database: MusicDatabase,
    fallbackTitle: String? = null,
    playbackController: PlaybackController,
    onBack: () -> Unit,
    onArtistClick: (String) -> Unit,
    onMoreOptions: (PlaylistItem) -> Unit,
    onEdit: (PlaylistItem) -> Unit,
    onSongMenu: (song: SongItem, playlistTitle: String) -> Unit,
    onDownload: (List<SongItem>) -> Unit,
    onAddToPlaylist: (List<SongItem>) -> Unit,
    onSwipeFeedback: (String) -> Unit,
    onSongSwipeFeedback: (String) -> Unit,
    modifier: Modifier = Modifier,
    bottomContentPadding: Dp = 0.dp,
) {
    val scope = rememberCoroutineScope()
    val editMutex = remember(playlistId) { Mutex() }
    val missingPlaylistText = stringResource(Res.string.playlist_removed_from_youtube)
    var isLoading by remember(playlistId) { mutableStateOf(true) }
    var loadError by remember(playlistId) { mutableStateOf<String?>(null) }
    var reloadKey by remember(playlistId) { mutableIntStateOf(0) }
    val loader = remember(playlistId, reloadKey) { PlaylistPageLoader(GlobalYouTubeRepository.instance, playlistId) }
    val page by loader.page.collectAsState()
    var pageFailed by remember(loader) { mutableStateOf(false) }
    var editingPrepared by remember(loader) { mutableStateOf(false) }
    var cachedSections by remember(loader) { mutableStateOf<Map<String, List<YTItem>>?>(null) }
    var customThumbnail by remember(playlistId) { mutableStateOf<String?>(null) }
    var storedRemote by remember(loader) { mutableStateOf(false) }
    val playlistData = page?.sections ?: cachedSections
    val selection = rememberSelectionState(playlistId)
    var selectionQuery by remember(playlistId) { mutableStateOf("") }
    val playbackState by remember(playbackController) {
        playbackController.listState
    }.collectAsState(playbackController.state.value.listState())
    val errorText = stringResource(Res.string.error)
    val sorting =
        Settings.shared.playlistSongSorting(
            "playlist:$playlistId",
            Settings.shared.playlistSongSort,
            Settings.shared.playlistSongSortDirection,
        )
    var showAddSong by remember(playlistId) { mutableStateOf(false) }
    val reorder =
        remember(playlistId, reloadKey, database, scope) {
            MobilePlaylistReorder(
                scope,
                persist = {
                    mapping,
                    successor,
                    ->
                    editMutex.withLock {
                        moveSongInStoredPlaylist(
                            database,
                            GlobalYouTubeRepository.instance,
                            playlistId,
                            mapping,
                            successor,
                        )
                    }
                },
                reload = {
                    database
                        .dao()
                        .findPlaylistEntity(playlistId)
                        ?.let {
                            database.dao().playlistSongs(it.id).first().map { entry ->
                                entry.toSongItem() to
                                    entry.map
                            }
                        }.orEmpty()
                },
            )
        }

    val blockedVersion by BlockedContent.version.collectAsState()

    LaunchedEffect(playlistId) {
        PlaylistChanges.flow.collect { changedId ->
            if (playlistId.removePrefix("VL") == changedId) reloadKey++
        }
    }
    LaunchedEffect(playlistId, reloadKey) {
        isLoading = true
        loadError = null
        try {
            customThumbnail = withContext(Dispatchers.Default) { database.dao().findPlaylistEntity(playlistId)?.customThumbnailUrl }
            val started = TimeSource.Monotonic.markNow()
            cachedSections =
                withContext(Dispatchers.Default) {
                    if (PlaybackNetworkStateStore.current.connected) database.cachedRemotePlaylistSections(playlistId) else null
                }
            Logger.d("MobilePlaylist", "cached lookup ms=${started.elapsedNow().inWholeMilliseconds} hit=${cachedSections != null}")
            if (cachedSections != null) {
                isLoading = false
            } else {
                val fetchStarted = TimeSource.Monotonic.markNow()
                withContext(Dispatchers.Default) { loader.loadFirst() }
                Logger.d(
                    "MobilePlaylist",
                    "first page ms=${fetchStarted.elapsedNow().inWholeMilliseconds} songs=${loader.page.value?.songs?.size}",
                )
                isLoading = false
                storedRemote = withContext(Dispatchers.Default) { database.dao().findPlaylistEntity(playlistId)?.browseId != null }
                if (storedRemote && loader.page.value?.hasMore == true) {
                    try {
                        val syncStarted = TimeSource.Monotonic.markNow()
                        val complete = withContext(Dispatchers.Default) { loader.complete() }
                        Logger.d(
                            "MobilePlaylist",
                            "initial sync ms=${syncStarted.elapsedNow().inWholeMilliseconds} songs=${complete.songs.size}",
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        pageFailed = true
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (error: Exception) {
            if (error is PlaylistNotFoundException) {
                cachedSections = null
                loadError = missingPlaylistText
            } else if (cachedSections == null) {
                loadError = errorText
            }
        } finally {
            isLoading = false
        }
    }

    LaunchedEffect(page, storedRemote) {
        val complete = page?.takeIf { storedRemote && !it.hasMore && !it.isOffline } ?: return@LaunchedEffect
        val header = complete.sections["header"]?.firstOrNull() as? PlaylistItem ?: return@LaunchedEffect
        try {
            editMutex.withLock {
                if (!editingPrepared) withContext(Dispatchers.Default) { database.cacheRemotePlaylist(playlistId, header, complete.songs) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w("MobilePlaylist", "cache write failed", e)
        }
    }

    fun loadRemaining(action: suspend (List<SongItem>) -> Unit = {}) {
        scope.launch {
            try {
                val complete =
                    reorder.entries.takeIf { it.isNotEmpty() }?.map { it.first }
                        ?: cachedSections?.playlistSongs()
                        ?: withContext(Dispatchers.Default) { loader.complete().songs }
                pageFailed = false
                action(BlockedContent.filterSongs(complete))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                pageFailed = true
            }
        }
    }

    LaunchedEffect(selectionQuery, loader) {
        if (selectionQuery.isNotBlank()) loadRemaining()
    }

    when {
        isLoading -> {
            LoadingScreen(modifier.fillMaxSize())
        }

        loadError != null || playlistData == null -> {
            Column(
                modifier = modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(loadError ?: errorText)
                Button(onClick = { reloadKey++ }, modifier = Modifier.padding(top = 12.dp), shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(Res.string.retry))
                }
            }
        }

        else -> {
            val data = playlistData
            val loadedSongs = remember(data) { data.playlistSongs() }
            val metadataRevision by SongMetadataState.revision.collectAsState()
            val playbackValues = SongMetadataState.playbackValues(sorting.sort)
            val sourceSongs = if (reorder.entries.isNotEmpty()) reorder.entries.map { it.first } else loadedSongs
            val canEdit =
                (data["header"]?.firstOrNull() as? PlaylistItem)?.canEdit == true &&
                    GlobalYouTubeRepository.instance.canManagePlaylists()
            val reorderMode = sorting.sort.isReordering(Settings.shared.playlistEditLock, canEdit && editingPrepared)
            val songs =
                remember(sourceSongs, blockedVersion, sorting, reorderMode, metadataRevision, playbackValues) {
                    val visible = BlockedContent.filterSongs(sourceSongs)
                    if (playbackValues == null || reorderMode) {
                        visible
                    } else {
                        visible.sortedForPlaylist(
                            sorting.sort,
                            sorting.direction,
                            playbackValues = playbackValues,
                        )
                    }
                }

            fun withOrderedSongs(action: (List<SongItem>) -> Unit) {
                val loadedValues = playbackValues.takeUnless { page?.hasMore == true }
                loadRemaining { complete ->
                    val values = loadedValues ?: SongMetadataState.playbackValuesSnapshot(sorting.sort)
                    action(complete.sortedForPlaylist(sorting.sort, sorting.direction, playbackValues = values))
                }
            }

            fun withPlaybackSongs(action: (List<SongItem>) -> Unit) {
                val generation = playbackController.reserveExplicitPlaybackGeneration()
                withOrderedSongs { ordered ->
                    if (playbackController.explicitPlaybackGeneration == generation) action(ordered)
                }
            }

            val playlist =
                remember(data, fallbackTitle, songs, customThumbnail) {
                    val header =
                        (data["header"]?.firstOrNull() as? PlaylistItem)
                            ?: PlaylistItem(
                                id = playlistId,
                                title = fallbackTitle.orEmpty(),
                                thumbnail = songs.firstOrNull()?.thumbnail,
                                author = null,
                                songCount = "${songs.size}",
                            )
                    header.copy(customThumbnail = customThumbnail)
                }

            val bookmark = rememberPlaylistBookmark(playlist, database, scope) { onSwipeFeedback(errorText) }

            fun withEditablePlaylist(action: () -> Unit) {
                scope.launch {
                    try {
                        editMutex.withLock {
                            if (!editingPrepared) {
                                val complete = cachedSections?.playlistSongs() ?: loader.complete().songs
                                database.cacheRemotePlaylist(playlistId, playlist, complete)
                                val stored = checkNotNull(database.dao().findPlaylistEntity(playlistId))
                                reorder.update(
                                    database
                                        .dao()
                                        .playlistSongs(stored.id)
                                        .first()
                                        .map { it.toSongItem() to it.map },
                                )
                                editingPrepared = true
                            }
                            action()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        onSwipeFeedback(errorText)
                    }
                }
            }
            LaunchedEffect(playlistId, canEdit, Settings.shared.playlistEditLock, sorting.sort) {
                if (sorting.sort.isReordering(Settings.shared.playlistEditLock, canEdit)) withEditablePlaylist { }
            }
            PopupVisibility(visible = showAddSong) {
                ModalBottomSheet(onDismissRequest = { showAddSong = false }) {
                    AddSongSheetContent(
                        database = database,
                        isLocalPlaylist = playlist.isLocal,
                        existingSongIds = loadedSongs.mapTo(mutableSetOf()) { it.id },
                        onDismiss = { showAddSong = false },
                        onAddSong = { song, allowDuplicate ->
                            scope.launch {
                                editMutex.withLock {
                                    addSongToStoredPlaylist(database, GlobalYouTubeRepository.instance, playlistId, song, allowDuplicate)
                                        .onFailure { onSwipeFeedback(errorText) }
                                }
                            }
                        },
                    )
                }
            }
            val displayedSongs = remember(songs, selectionQuery, metadataRevision) { songs.filterForPlaylistSearch(selectionQuery) }

            fun key(song: SongItem) = song.playlistOccurrenceKey(songs.indexOfFirst { it === song }.coerceAtLeast(0))
            val displayedRows =
                remember(songs, displayedSongs) {
                    val visible = displayedSongs.toSet()
                    songs.mapIndexedNotNull { index, song ->
                        if (song in visible) song to song.playlistOccurrenceKey(index) else null
                    }
                }
            val selectedSongs =
                remember(displayedRows, selection.active, selection.selectedIds) {
                    if (selection.active) displayedRows.filter { selection.isSelected(it.second) }.map { it.first } else emptyList()
                }
            val displayedKeys = remember(displayedRows) { displayedRows.mapTo(mutableSetOf()) { it.second } }

            fun removeSong(song: SongItem) {
                scope.launch {
                    editMutex.withLock {
                        removeSongsFromStoredPlaylist(
                            database,
                            GlobalYouTubeRepository.instance,
                            playlistId,
                            listOf(song),
                        ).onFailure { onSwipeFeedback(if (it is PlaylistNotFoundException) missingPlaylistText else errorText) }
                    }
                }
            }
            val playbackQuery = selectionQuery
            val mixId = playlistMixId(playlistId)
            val mixOrigin =
                mixId?.let {
                    mixingQueueOrigin(it, sorting.sort, sorting.direction, playbackQuery.isNotBlank(), shuffled = false)
                }
            PlaylistContent(
                mixingPlaylistId = mixId.takeIf { playbackController is MobileMixHost },
                onEditTransition = playbackController.mobileMixEditor(mixOrigin.takeUnless { selection.active }),
                isTrackSelected = { selection.isSelected(key(it)) },
                trackContainer = {
                    song,
                    isSuggestion,
                    content,
                    ->
                    SongSwipeActions(
                        song.fromPlaylist(queuePlaylist(playlistId, playlist.title).takeUnless { isSuggestion }),
                        onSongSwipeFeedback,
                        enabled = !reorderMode && !selection.active,
                        onRemoveFromPlaylist =
                            if (!isSuggestion && canEdit && !song.playlistSetVideoId.isNullOrBlank()) {
                                { removeSong(song) }
                            } else {
                                null
                            },
                        content = content,
                    )
                },
                playlist = playlist,
                songs = displayedSongs,
                artworkSongs = loadedSongs,
                isFavorite = bookmark.isBookmarked,
                onFavorite = bookmark.toggle,
                onAddSong = if (canEdit) ({ withEditablePlaylist { showAddSong = true } }) else null,
                reorderMode = reorderMode,
                onReorder = { from, to ->
                    val moving = displayedSongs.getOrNull(from)?.playlistLocalMappingId
                    val target = displayedSongs.getOrNull(to)?.playlistLocalMappingId
                    if (moving != null &&
                        target != null
                    ) {
                        reorder.move(moving, target, selectedSongs.mapNotNullTo(mutableSetOf()) { it.playlistLocalMappingId })
                    }
                },
                onReorderFinished = { reorder.commit { onSwipeFeedback(errorText) } },
                orderControls = {
                    PlaylistOrderControls(
                        text = playlistOrderControlsText(),
                        sort = sorting.sort,
                        sortDirection = sorting.direction,
                        reorderMode = reorderMode,
                        canReorder = canEdit,
                        onSortChange = {
                            Settings.shared.setPlaylistSongSorting(
                                "playlist:$playlistId",
                                SavedPlaylistSongSorting(it, it.directionOnSelection(sorting.direction)),
                            )
                        },
                        onSortDirectionChange = {
                            Settings.shared.setPlaylistSongSorting(
                                "playlist:$playlistId",
                                SavedPlaylistSongSorting(sorting.sort, it),
                            )
                        },
                        onReorderModeChange = { enabled ->
                            selectionQuery = ""
                            if (!enabled) {
                                Settings.shared.playlistEditLock = true
                            } else {
                                withEditablePlaylist { Settings.shared.playlistEditLock = false }
                            }
                        },
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                },
                durationSongs = page?.takeUnless { it.isOffline }?.songs ?: cachedSections?.playlistSongs().orEmpty(),
                hasMoreSongs = page?.hasMore == true,
                hiddenSongCount = loadedSongs.size - songs.size,
                // Unlike the visible rows, the artwork list already includes hidden tracks.
                loadedSongCount = loadedSongs.size,
                paginationContent = {
                    if (page?.hasMore == true) {
                        if (pageFailed) {
                            Button(
                                onClick = {
                                    pageFailed = false
                                    scope.launch {
                                        try {
                                            withContext(Dispatchers.Default) { loader.loadMore() }
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (_: Exception) {
                                            pageFailed = true
                                        }
                                    }
                                },
                                shapes = ButtonDefaults.shapes(),
                            ) {
                                Text(stringResource(Res.string.retry))
                            }
                        } else {
                            ContainedLoadingIndicator()
                            LaunchedEffect(page) {
                                try {
                                    withContext(Dispatchers.Default) { loader.loadMore() }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    pageFailed = true
                                }
                            }
                        }
                    }
                },
                searchQuery = selectionQuery,
                onSearchQueryChange = { selectionQuery = it },
                text = playlistContentText(),
                onPlayAll = {
                    withPlaybackSongs { ordered ->
                        val queue =
                            ordered.filterForPlaylistSearch(playbackQuery).fromOrderedPlaylist(playlistId, playlist.title, mixOrigin)
                        queue.firstOrNull { !it.isUnavailable }?.let { playbackController.play(it, queue) }
                    }
                },
                onShuffle = {
                    withPlaybackSongs { ordered ->
                        playbackController
                            .shuffleQueue(ordered.filterForPlaylistSearch(playbackQuery).fromPlaylist(playlistId, playlist.title))
                    }
                },
                onMoreOptions = { onMoreOptions(playlist) },
                onEdit = if (canEdit) ({ onEdit(playlist) }) else null,
                onTrackClick = { song, index ->
                    if (selection.active) {
                        selection.toggle(displayedRows[index].second)
                    } else {
                        withPlaybackSongs { queue ->
                            val target = queue.indexOfPlaylistOccurrence(song)
                            if (target >= 0) {
                                playbackController.playQueue(queue.fromOrderedPlaylist(playlistId, playlist.title, mixOrigin), target)
                            }
                        }
                    }
                },
                onTrackLongClick = { song ->
                    if (!reorderMode) selection.selectRange(key(song), displayedRows.map { it.second })
                },
                selectionActive = selection.active,
                selectionControls = {
                    SongSelectionControls(
                        selectedCount = selectedSongs.size,
                        selectedSongs = selectedSongs,
                        onPlay = {
                            val queue = selectedSongs.fromPlaylist(playlistId, playlist.title)
                            queue.firstOrNull { !it.isUnavailable }?.let { playbackController.play(it, queue) }
                        },
                        onShuffle = {
                            playbackController.shuffleQueue(selectedSongs.fromPlaylist(playlistId, playlist.title))
                        },
                        allSelected = selection.allSelected(displayedKeys),
                        onDone = selection::exit,
                        onSelectAll = {
                            withOrderedSongs { ordered ->
                                selection.toggleAll(
                                    ordered.playlistSearchIndices(selectionQuery).mapTo(mutableSetOf()) { index ->
                                        ordered[index].playlistOccurrenceKey(index)
                                    },
                                )
                            }
                        },
                        onPlayNext = { playbackController.playNext(selectedSongs.fromPlaylist(playlistId, playlist.title)) },
                        onAddToQueue = { playbackController.addToQueue(selectedSongs.fromPlaylist(playlistId, playlist.title)) },
                        onDownload = { onDownload(selectedSongs) },
                        onAddToPlaylist = { onAddToPlaylist(selectedSongs) },
                        onRemove =
                            if (canEdit) {
                                {
                                    scope.launch {
                                        removeSongsFromStoredPlaylist(
                                            database,
                                            GlobalYouTubeRepository.instance,
                                            playlistId,
                                            selectedSongs,
                                        ).onSuccess {
                                            selection.exit()
                                            reloadKey++
                                        }.onFailure { loadError = if (it is PlaylistNotFoundException) missingPlaylistText else errorText }
                                    }
                                }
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
                                onClick = { onSongMenu(song, playlist.title) },
                                enabled = !reorderMode,
                                shapes = IconButtonDefaults.shapes(),
                            ) {
                                Icon(MetrolistIcons.Default.MoreVert, stringResource(Res.string.more_options))
                            }
                        }
                    }
                },
                onTrackMenuClick = { song, _ -> onSongMenu(song, playlist.title) },
                onBackClick = onBack,
                onArtistClick = onArtistClick,
                currentSongId = playbackState.currentSongId,
                currentQueueItemId = playbackState.originalQueueItemId,
                currentSongOccurrenceKey = playbackState.currentSongOccurrenceKey,
                isPlaying = playbackState.isPlaying,
                contentPadding = PaddingValues(bottom = 88.dp + bottomContentPadding),
                modifier = modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
internal fun MobilePodcastScreen(
    podcastId: String,
    database: MusicDatabase,
    playbackController: PlaybackController,
    onBack: () -> Unit,
    onShare: (String) -> Unit = {},
    onSongMenu: (YTItem) -> Unit,
    onSaveError: (String) -> Unit,
    modifier: Modifier = Modifier,
    onChannelClick: (String) -> Unit = {},
    bottomContentPadding: Dp = 0.dp,
) {
    val scope = rememberCoroutineScope()
    val podcastSaveError = stringResource(Res.string.unable_to_update_podcast)
    val episodeSaveError = stringResource(Res.string.error_occurred)
    val playbackState by remember(playbackController) {
        playbackController.listState
    }.collectAsState(playbackController.state.value.listState())
    var page by remember(podcastId) { mutableStateOf<PodcastPage?>(null) }
    var isLoading by remember(podcastId) { mutableStateOf(true) }
    var isSaving by remember(podcastId) { mutableStateOf(false) }
    var loadError by remember(podcastId) { mutableStateOf<StringResource?>(null) }
    var reloadKey by remember(podcastId) { mutableIntStateOf(0) }

    val blockedVersion by BlockedContent.version.collectAsState()
    val signedOutSaved by remember(database, podcastId) {
        PodcastLibrary.signedOutPodcastSaved(database, podcastId)
    }.collectAsState(null)
    val signedOutSavedEpisodeIds by remember(database) {
        PodcastLibrary.signedOutSavedEpisodeIds(database)
    }.collectAsState(null)

    LaunchedEffect(podcastId, reloadKey) {
        isLoading = true
        loadError = null
        try {
            val loaded = GlobalYouTubeRepository.instance.getPodcast(podcastId, page?.takeIf { it.continuation != null })
            page = loaded
            if (loaded == null || loaded.continuation != null) loadError = Res.string.unable_to_load_podcast
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Logger.w("MobilePodcastScreen", "Podcast load failed: ${t::class.simpleName}")
            loadError = t.podcastLoadErrorMessage
        } finally {
            isLoading = false
        }
    }

    val currentPage =
        remember(page, blockedVersion, signedOutSaved, signedOutSavedEpisodeIds) {
            val blocked = BlockedContent.snapshot()
            page?.let { loaded ->
                val savedIds = signedOutSavedEpisodeIds
                loaded.copy(
                    saved = signedOutSaved ?: loaded.saved,
                    episodes =
                        loaded.episodes
                            .filterNot { blocked.isBlocked(it.toSongItem(loaded.podcast.title)) }
                            .map { episode -> if (savedIds == null) episode else episode.copy(saved = episode.id in savedIds) },
                )
            }
        }
    PodcastContent(
        page = currentPage,
        isLoading = isLoading,
        isSaving = isSaving,
        error = loadError?.let { stringResource(it) },
        onBackClick = onBack,
        onChannelClick = onChannelClick,
        onRetry = { reloadKey++ },
        onPlay = {
            currentPage?.let { loaded ->
                val songs = loaded.episodes.map { it.toSongItem(loaded.podcast.title) }
                if (songs.isNotEmpty()) playbackController.play(songs.first(), songs)
            }
        },
        onToggleSaved = {
            currentPage?.let { loaded ->
                scope.launch {
                    val saved = !loaded.saved
                    isSaving = true
                    try {
                        val _ = PodcastLibrary.setPodcastSaved(database, loaded.podcast, saved).getOrThrow()
                        page = page?.copy(saved = saved)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        onSaveError(podcastSaveError)
                    } finally {
                        isSaving = false
                    }
                }
            }
        },
        onPodcastMenuClick = {
            currentPage?.podcast?.let(onSongMenu)
        },
        onEpisodeClick = { episode ->
            currentPage?.let { loaded ->
                val index = loaded.episodes.indexOf(episode)
                val songs = loaded.episodes.map { it.toSongItem(loaded.podcast.title) }
                if (index >= 0) playbackController.playQueue(songs, index, loaded.podcast.title)
            }
        },
        onToggleEpisodeSaved = { episode ->
            scope.launch {
                try {
                    val updated = PodcastLibrary.setEpisodeSaved(database, episode, !episode.saved).getOrThrow()
                    page =
                        page?.let { latest ->
                            latest.copy(
                                episodes =
                                    latest.episodes.map { current ->
                                        if (current.id == updated.id) current.withSavedUpdate(updated) else current
                                    },
                            )
                        }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    onSaveError(episodeSaveError)
                }
            }
        },
        onToggleEpisodePlayed = { episode, played ->
            scope.launch {
                try {
                    val updated = PodcastLibrary.setEpisodePlayed(database, episode, played).getOrThrow()
                    page =
                        page?.let { latest ->
                            latest.copy(
                                episodes =
                                    latest.episodes.map { current ->
                                        if (current.id == updated.id) current.withPlayedUpdate(updated) else current
                                    },
                            )
                        }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    onSaveError(episodeSaveError)
                }
            }
        },
        onPlayNext = { episode ->
            playbackController.playNext(listOf(episode.toSongItem(currentPage?.podcast?.title)))
        },
        onAddToQueue = { episode ->
            playbackController.addToQueue(listOf(episode.toSongItem(currentPage?.podcast?.title)))
        },
        onDownload = null,
        onShare = { episode ->
            onShare(ShareUrls.youtubeMusicSong(episode.id))
        },
        contentPadding = PaddingValues(bottom = 88.dp + bottomContentPadding),
        modifier = modifier.fillMaxSize(),
    )
}

@Composable
internal fun MobileAboutArtistScreen(
    route: MobileRoute.AboutArtist,
    onBack: () -> Unit,
    bottomContentPadding: Dp = 0.dp,
) {
    val scope = rememberCoroutineScope()
    val viewModel = remember(route.artist.id) { AboutArtistViewModel(route.artist.id, route.artist.title, scope) }
    val uiState by viewModel.uiState.collectAsState()
    LaunchedEffect(viewModel, Settings.shared.lastResolvedContentLanguage) {
        viewModel.load(route.catalogTitles)
    }
    AboutArtistContent(
        artistName = route.artist.title,
        info = route.artist,
        uiState = uiState,
        onBackClick = onBack,
        bottomContentPadding = bottomContentPadding,
    )
}
