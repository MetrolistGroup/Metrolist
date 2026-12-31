/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.desktop.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.metrolist.desktop.state.app.AppState
import com.metrolist.desktop.state.app.UiState
import com.metrolist.desktop.state.content.ArtistState
import com.metrolist.desktop.state.content.HomeState
import com.metrolist.desktop.state.content.LibraryState
import com.metrolist.desktop.state.content.PlaylistAlbumState
import com.metrolist.desktop.state.playback.MixingAnalysis
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.desktop.storage.DownloadManager
import com.metrolist.desktop.storage.DownloadState
import com.metrolist.desktop.ui.components.AddSongDialog
import com.metrolist.desktop.ui.components.PlaylistContextMenu
import com.metrolist.desktop.ui.components.SongContextMenu
import com.metrolist.desktop.ui.components.SongSwipeActions
import com.metrolist.desktop.utils.pickDesktopFile
import com.metrolist.desktop.utils.playlistCoverExtensions
import com.metrolist.desktop.utils.readPlaylistCover
import com.metrolist.innertubex.InnerTubeHttpException
import com.metrolist.shared.api.PlaylistNotFoundException
import com.metrolist.shared.api.PlaylistSongAlreadyPresentException
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.api.playlistSongs
import com.metrolist.shared.api.playlistSuggestions
import com.metrolist.shared.db.isHistoryPlaylistId
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.action_cannot_be_undone
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.choose_from_library
import com.metrolist.shared.generated.resources.delete
import com.metrolist.shared.generated.resources.delete_playlist_confirm
import com.metrolist.shared.generated.resources.description
import com.metrolist.shared.generated.resources.done
import com.metrolist.shared.generated.resources.edit_playlist
import com.metrolist.shared.generated.resources.edit_playlist_cover
import com.metrolist.shared.generated.resources.error_occurred
import com.metrolist.shared.generated.resources.http_status_code
import com.metrolist.shared.generated.resources.logo
import com.metrolist.shared.generated.resources.more_options
import com.metrolist.shared.generated.resources.ok
import com.metrolist.shared.generated.resources.playlist_cover_update_failed
import com.metrolist.shared.generated.resources.playlist_cover_updated
import com.metrolist.shared.generated.resources.playlist_name
import com.metrolist.shared.generated.resources.playlist_removed_from_youtube
import com.metrolist.shared.generated.resources.playlist_unavailable
import com.metrolist.shared.generated.resources.playlist_update_failed
import com.metrolist.shared.generated.resources.playlist_update_partially_failed
import com.metrolist.shared.generated.resources.remove_custom_image
import com.metrolist.shared.generated.resources.remove_from_library
import com.metrolist.shared.generated.resources.remove_from_playlist
import com.metrolist.shared.generated.resources.retry
import com.metrolist.shared.generated.resources.save
import com.metrolist.shared.generated.resources.song_already_in_playlist
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.QueuePlaylist
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.canEdit
import com.metrolist.shared.model.filterForPlaylistSearch
import com.metrolist.shared.model.indexOfPlaylistOccurrence
import com.metrolist.shared.model.isReordering
import com.metrolist.shared.model.playlistOccurrenceIdentity
import com.metrolist.shared.model.playlistOccurrenceKey
import com.metrolist.shared.model.sortedForPlaylist
import com.metrolist.shared.playback.automix.Automix
import com.metrolist.shared.playback.fromPlaylist
import com.metrolist.shared.playback.mixingQueueOrigin
import com.metrolist.shared.playback.queuePlaylist
import com.metrolist.shared.playlist.PlaylistPartiallyUpdatedException
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.HiddenLibraryItems
import com.metrolist.shared.settings.MixedPlaylists
import com.metrolist.shared.settings.SavedPlaylistSongSorting
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.components.CollectionHeaderNavigation
import com.metrolist.shared.ui.components.LoadingScreen
import com.metrolist.shared.ui.components.PlayerMenuAction
import com.metrolist.shared.ui.components.PlaylistCoverMethodDialog
import com.metrolist.shared.ui.components.PlaylistOrderControls
import com.metrolist.shared.ui.components.PopupContent
import com.metrolist.shared.ui.components.PopupVisibility
import com.metrolist.shared.ui.components.SongSelectionControls
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.components.withoutAiLabeled
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.menu.contextMenuAnchor
import com.metrolist.shared.ui.menu.cursorContextMenu
import com.metrolist.shared.ui.menu.mixingMenuActions
import com.metrolist.shared.ui.menu.rememberCursorContextMenuState
import com.metrolist.shared.ui.mixing.TransitionEditorTarget
import com.metrolist.shared.ui.navigation.LocalNavigator
import com.metrolist.shared.ui.navigation.Screen
import com.metrolist.shared.ui.navigation.navigationPopupSource
import com.metrolist.shared.ui.screens.PlaylistContent
import com.metrolist.shared.ui.screens.playlistContentText
import com.metrolist.shared.ui.screens.playlistOrderControlsText
import com.metrolist.shared.ui.selection.rememberSelectionState
import com.metrolist.shared.utils.XdgUtils
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import java.io.File
import java.util.IdentityHashMap

@Composable
fun PlaylistScreen(
    colorScheme: ColorScheme,
    route: Screen.Playlist,
) {
    if (PlaylistAlbumState.isPlaylistLoading && PlaylistAlbumState.playlistData.isEmpty()) {
        val loadingNavigator = LocalNavigator.current
        CollectionHeaderNavigation({ loadingNavigator.goBack() }) { LoadingScreen() }
        return
    }

    val playlistInfo =
        (PlaylistAlbumState.playlistData["header"]?.firstOrNull() as? PlaylistItem)?.let {
            if (it.thumbnail.isNullOrBlank()) it.copy(thumbnail = PlaylistAlbumState.pendingPlaylistThumbnail) else it
        }
    val currentSongs = PlaylistAlbumState.playlistData.playlistSongs()
    val songs = remember(currentSongs) { currentSongs }
    val inlineSuggestions = PlaylistAlbumState.playlistData.playlistSuggestions()
    val sorting =
        Settings.shared.playlistSongSorting(
            "playlist:${playlistInfo?.id.orEmpty()}",
            Settings.shared.playlistSongSort,
            Settings.shared.playlistSongSortDirection,
        )
    val sortMode = sorting.sort
    val sortDirection = sorting.direction
    val isEditable = playlistInfo.isUserCreatedPlaylist() && !PlaylistAlbumState.playlistHasMore
    var remoteSuggestions by remember(playlistInfo?.id) { mutableStateOf<YouTubeRepository.PlaylistSuggestions?>(null) }
    val loadRemoteSuggestions = !Settings.shared.hidePlaylistRecommendations && isEditable
    val blockedVersion by BlockedContent.version.collectAsState()
    // The repository drops blocked songs while fetching, so unblocking needs a new fetch to bring them back.
    LaunchedEffect(playlistInfo?.id, loadRemoteSuggestions, blockedVersion) {
        if (loadRemoteSuggestions) {
            PlaylistAlbumState.getPlaylistSuggestions()?.let { remoteSuggestions = it }
        }
    }
    val suggestions =
        remember(remoteSuggestions, inlineSuggestions, songs, blockedVersion) {
            val songIds = songs.mapTo(hashSetOf()) { it.id }
            BlockedContent.filterSongs(
                (remoteSuggestions?.songs.orEmpty() + inlineSuggestions).filterNot { it.id in songIds }.distinctBy { it.id },
                BlockedContent.feedSnapshot(),
            )
        }.withoutAiLabeled()
    val reorderMode = sortMode.isReordering(Settings.shared.playlistEditLock, isEditable)
    var searchQuery by remember(playlistInfo?.id) { mutableStateOf("") }
    val selection = rememberSelectionState(playlistInfo?.id)
    val metadataRevision by SongMetadataState.revision.collectAsState()
    val networkState by PlaybackNetworkStateStore.state.collectAsState()
    var wasConnected by remember(route.id) { mutableStateOf(networkState.connected) }
    val offlineDeferred = PlaylistAlbumState.isPlaylistOfflineDeferred
    LaunchedEffect(route.id, networkState.connected, offlineDeferred) {
        val reconnected = networkState.connected && !wasConnected
        wasConnected = networkState.connected
        if (
            networkState.connected &&
            PlaylistAlbumState.selectedPlaylistId == route.id &&
            PlaylistAlbumState.playlistHasMore &&
            !PlaylistAlbumState.isPlaylistLoading &&
            (
                reconnected ||
                    (offlineDeferred && PlaylistAlbumState.playlistLoadError == null)
            )
        ) {
            PlaylistAlbumState.fetchPlaylistData(
                id = route.id,
                thumbnailHint = PlaylistAlbumState.pendingPlaylistThumbnail,
                addToHistory = false,
                forceRefresh = true,
                exitExpandedPlayer = false,
            )
        }
    }
    val hasMore = PlaylistAlbumState.playlistHasMore
    val deferSorting = hasMore && PlaylistAlbumState.isPlaylistLoading
    val playbackValues = if (deferSorting) null else SongMetadataState.playbackValues(sortMode)
    val displayedSongs =
        remember(
            songs,
            sortMode,
            sortDirection,
            reorderMode,
            searchQuery,
            metadataRevision,
            playbackValues,
        ) {
            val ordered =
                if (playbackValues == null || reorderMode) {
                    songs
                } else {
                    songs.sortedForPlaylist(sortMode, sortDirection, playbackValues = playbackValues)
                }
            ordered.filterForPlaylistSearch(searchQuery)
        }

    val queuePlaylist = queuePlaylist(route.id, playlistInfo?.title)
    val mixingOrigin =
        playlistInfo?.id?.let {
            mixingQueueOrigin(
                it,
                sortMode,
                sortDirection,
                searchQuery.isNotBlank(),
                shuffled = false,
                matchesPlaylistOrder = remember(displayedSongs, songs) { displayedSongs == songs },
            )
        }
    val mixedPlaylistId = playlistInfo?.id?.takeIf { Automix.isSupported && MixedPlaylists.isMixed(it) }
    if (mixedPlaylistId != null) {
        LaunchedEffect(mixedPlaylistId, songs) { MixingAnalysis.enqueue(mixedPlaylistId, songs) }
    }
    // Switching chips while the editor has unsaved edits replaces it without asking.
    DisposableEffect(mixedPlaylistId) {
        onDispose { UiState.transitionGuard.request { UiState.transitionEditor = null } }
    }

    val occurrenceKeys =
        remember(songs) {
            IdentityHashMap<SongItem, String>().apply {
                songs.forEachIndexed { index, song ->
                    if (!containsKey(song)) put(song, song.playlistOccurrenceKey(index))
                }
            }
        }

    fun occurrenceKey(song: SongItem): String = occurrenceKeys.getValue(song)
    val selectedSongs = if (selection.count == 0) emptyList() else displayedSongs.filter { selection.isSelected(occurrenceKey(it)) }

    val listState = HomeState.rememberListState("playlist_${playlistInfo?.id ?: "unknown"}")

    val playlistMenu = rememberCursorContextMenuState()
    var menuSong by remember { mutableStateOf<Pair<SongItem, QueuePlaylist?>?>(null) }

    val playlistActionsMenu = rememberCursorContextMenuState()
    val coverScope = rememberCoroutineScope()
    var coverReadJob by remember { mutableStateOf<Job?>(null) }
    var coverReadGeneration by remember { mutableStateOf(0) }
    var coverLoading by remember { mutableStateOf(false) }
    var showRenameDialog by remember(playlistInfo?.id) { mutableStateOf(false) }
    DisposableEffect(playlistInfo?.id) {
        onDispose {
            coverReadGeneration++
            coverReadJob?.cancel()
            coverLoading = false
        }
    }
    var editSaving by remember(playlistInfo?.id) { mutableStateOf(false) }
    var editFailed by remember(playlistInfo?.id) { mutableStateOf(false) }
    var removingSongs by remember(playlistInfo?.id) { mutableStateOf(false) }
    var editName by remember { mutableStateOf("") }
    var editDescription by remember { mutableStateOf("") }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var deleteFailed by remember { mutableStateOf(false) }
    var showAddSongDialog by remember { mutableStateOf(false) }

    val isLocal = playlistInfo?.isLocal == true || playlistInfo?.id?.startsWith("LP") == true
    val canRemoveFromLibrary = !isLocal && (PlaylistAlbumState.isPlaylistBookmarked || isEditable)
    val canEditSingle = playlistInfo?.canEdit == true
    val canEditMetadata = isEditable && (isLocal || GlobalYouTubeRepository.instance.canManagePlaylists())
    var showCoverMethodDialog by remember(playlistInfo?.id) { mutableStateOf(false) }
    var editError by remember { mutableStateOf<Throwable?>(null) }
    var coverError by remember { mutableStateOf(false) }
    val editCoverLabel = stringResource(Res.string.edit_playlist_cover)
    val coverUpdatedText = stringResource(Res.string.playlist_cover_updated)

    fun showCoverUpdated() {
        coverScope.launch { AppState.snackbarHostState.showSnackbar(coverUpdatedText) }
    }

    fun coverFiles(id: String): List<File> {
        val dir = File(XdgUtils.getXdgDataHome(), "metrolist/playlist_covers")
        return dir
            .listFiles { _, name ->
                name == "$id.jpg" || (name.startsWith("${id}_") && name.endsWith(".jpg"))
            }?.toList()
            .orEmpty()
    }

    fun persistDesktopCoverBytes(
        bytes: ByteArray,
        id: String,
    ): String? =
        runCatching {
            val coversDir = File(XdgUtils.getXdgDataHome(), "metrolist/playlist_covers").apply { mkdirs() }
            val dest = File(coversDir, "${id}_${System.currentTimeMillis()}.jpg")
            dest.outputStream().use { output -> output.write(bytes) }
            dest.absolutePath
        }.getOrNull()

    fun handleRemoveDesktopCover(uploadToYouTube: Boolean) {
        val id = playlistInfo?.id ?: return
        val previousCovers = coverFiles(id)
        PlaylistAlbumState.removeSelectedPlaylistCover(uploadToYouTube) { result ->
            result.onSuccess {
                showCoverUpdated()
                coverScope.launch(Dispatchers.IO) { previousCovers.forEach { val _ = runCatching { it.delete() } } }
            }
            result.onFailure { coverError = true }
        }
    }

    var stagedDesktopCoverPath by remember { mutableStateOf<String?>(null) }
    var stagedDesktopCoverBytes by remember { mutableStateOf<ByteArray?>(null) }
    var stagedDesktopCoverRemove by remember { mutableStateOf(false) }

    fun clearStagedDesktopCover() {
        coverReadGeneration++
        coverReadJob?.cancel()
        coverLoading = false
        stagedDesktopCoverPath = null
        stagedDesktopCoverBytes = null
        stagedDesktopCoverRemove = false
    }

    fun applyStagedDesktopCover(uploadToYouTube: Boolean) {
        val info = playlistInfo ?: return
        if (stagedDesktopCoverRemove) {
            handleRemoveDesktopCover(uploadToYouTube)
            return
        }
        val bytes = stagedDesktopCoverBytes ?: return
        val previousCovers = coverFiles(info.id)
        if (!uploadToYouTube) {
            coverScope.launch {
                val path = withContext(Dispatchers.IO) { persistDesktopCoverBytes(bytes, info.id) }
                if (PlaylistAlbumState.selectedPlaylistId != info.id) {
                    if (path != null) withContext(Dispatchers.IO) { File(path).delete() }
                    return@launch
                }
                if (path == null) {
                    coverError = true
                    return@launch
                }
                PlaylistAlbumState.setSelectedPlaylistCover(path) { result ->
                    result.onFailure {
                        coverError = true
                        coverScope.launch(Dispatchers.IO) { File(path).delete() }
                    }
                    result.onSuccess {
                        showCoverUpdated()
                        coverScope.launch(Dispatchers.IO) {
                            previousCovers.forEach { it.delete() }
                        }
                    }
                }
            }
        } else {
            PlaylistAlbumState.uploadSelectedPlaylistCover(bytes) { result ->
                result.onFailure { coverError = true }
                result.onSuccess {
                    showCoverUpdated()
                    coverScope.launch(Dispatchers.IO) { previousCovers.forEach { val _ = runCatching { it.delete() } } }
                }
            }
        }
    }

    fun openDesktopEdit() {
        editFailed = false
        editName = playlistInfo?.title.orEmpty()
        editDescription = playlistInfo?.description.orEmpty()
        clearStagedDesktopCover()
        showRenameDialog = true
    }

    fun saveDesktopEdit(uploadToYouTube: Boolean? = null) {
        if (editSaving) return
        val info = playlistInfo ?: return
        if (uploadToYouTube == null && (stagedDesktopCoverBytes != null || stagedDesktopCoverRemove) &&
            !info.isLocal && canEditSingle && GlobalYouTubeRepository.instance.canManagePlaylists()
        ) {
            showCoverMethodDialog = true
            return
        }
        if (canEditMetadata && (editName != info.title || editDescription != info.description.orEmpty())) {
            if (editName.isBlank()) return
            editSaving = true
            editFailed = false
            PlaylistAlbumState.updateSelectedPlaylist(editName, editDescription) { result ->
                editSaving = false
                val error = result.exceptionOrNull()
                if (error == null || error is PlaylistPartiallyUpdatedException) {
                    applyStagedDesktopCover(uploadToYouTube == true)
                    clearStagedDesktopCover()
                    showRenameDialog = false
                    editError = error
                } else {
                    editFailed = true
                }
            }
        } else {
            applyStagedDesktopCover(uploadToYouTube == true)
            clearStagedDesktopCover()
            showRenameDialog = false
        }
    }

    fun cancelDesktopEdit() {
        if (editSaving) return
        showCoverMethodDialog = false
        clearStagedDesktopCover()
        showRenameDialog = false
    }

    suspend fun pickDesktopCover() {
        // Cancelling or reopening the editor bumps the generation, so a picker left open must not stage its file.
        val session = coverReadGeneration
        val picked =
            try {
                pickDesktopFile(editCoverLabel, playlistCoverExtensions.toList())
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (session == coverReadGeneration) coverError = true
                return
            }
        if (session != coverReadGeneration) return
        val chosen = picked?.takeIf { it.exists() } ?: return
        coverReadJob?.cancel()
        val generation = ++coverReadGeneration
        val playlistId = playlistInfo?.id
        coverLoading = true
        coverReadJob =
            coverScope.launch {
                try {
                    val result = withContext(Dispatchers.IO) { runCatching { readPlaylistCover(chosen) } }
                    if (generation != coverReadGeneration || !showRenameDialog ||
                        PlaylistAlbumState.selectedPlaylistId != playlistId
                    ) {
                        return@launch
                    }
                    result
                        .onSuccess { bytes ->
                            stagedDesktopCoverPath = chosen.absolutePath
                            stagedDesktopCoverBytes = bytes
                            stagedDesktopCoverRemove = false
                        }.onFailure { coverError = true }
                } finally {
                    if (generation == coverReadGeneration) coverLoading = false
                }
            }
    }
    val navigator = LocalNavigator.current
    val playbackScope = rememberCoroutineScope()
    val latestPlaylistPlayback = remember(route) { mutableStateOf<Any?>(null) }

    fun withCompletePlaylistPlayback(action: (List<SongItem>) -> Unit) {
        if (!playbackScope.isActive || navigator.state.currentRoute != route) return
        val request = Any()
        latestPlaylistPlayback.value = request
        val generation = PlayerState.reserveExplicitPlaybackGeneration()
        val navigationChange = navigator.state.containers.change
        PlaylistAlbumState.withCompletePlaylist(allowPartialWhenOffline = true) { all ->
            playbackScope.launch {
                val values = playbackValues ?: SongMetadataState.playbackValuesSnapshot(sortMode)
                if (
                    isActive &&
                    navigator.state.currentRoute == route &&
                    navigator.state.containers.change === navigationChange &&
                    latestPlaylistPlayback.value === request &&
                    PlayerState.explicitPlaybackGeneration == generation
                ) {
                    action(all.sortedForPlaylist(sortMode, sortDirection, playbackValues = values))
                }
            }
        }
    }

    // The list on screen can still miss pages, so the order counts only once the whole playlist is there.
    fun completeOrigin(
        tracks: List<SongItem>,
        searchActive: Boolean,
    ) = playlistInfo?.id?.let {
        mixingQueueOrigin(
            it,
            sortMode,
            sortDirection,
            searchActive,
            shuffled = false,
            matchesPlaylistOrder = tracks == PlaylistAlbumState.playlistData.playlistSongs(),
        )
    }

    fun playAll(tracks: List<SongItem>) {
        val origin = completeOrigin(tracks, searchActive = searchQuery.isNotBlank())
        val queue = tracks.fromPlaylist(queuePlaylist)
        queue.firstOrNull { !it.isUnavailable }?.let { PlayerState.playTrack(it, queue, mixingOrigin = origin) }
    }

    Box(
        Modifier
            .fillMaxSize()
            .cursorContextMenu(playlistMenu, openOnSecondaryClick = false)
            .contextMenuAnchor(playlistActionsMenu),
    ) {
        PlaylistContent(
            onBackClick = { navigator.goBack() },
            trackContainer = { song, isSuggestion, content ->
                SongSwipeActions(
                    song.fromPlaylist(queuePlaylist.takeUnless { isSuggestion }),
                    enabled = !reorderMode && !selection.active,
                    content = content,
                )
            },
            isLoading = PlaylistAlbumState.isPlaylistLoading && PlaylistAlbumState.playlistHasMore,
            downloadedSongIds = LibraryState.downloadStates.filterValues { it == DownloadState.DOWNLOADED }.keys,
            playlist = playlistInfo,
            songs = displayedSongs,
            artworkSongs = songs,
            durationSongs = PlaylistAlbumState.playlistDurationSongs,
            hasMoreSongs = PlaylistAlbumState.playlistHasMore,
            hiddenSongCount = (PlaylistAlbumState.playlistTrackCount - songs.size).coerceAtLeast(0),
            reorderMode = reorderMode && !PlaylistAlbumState.isPlaylistReordering,
            onReorder = { from, to -> PlaylistAlbumState.moveDisplayedSong(from, to, selectedSongs) },
            onReorderFinished = PlaylistAlbumState::commitPendingReorder,
            header = {
                PlaylistAlbumState.playlistLoadError?.let { error ->
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(
                            stringResource(
                                when (error) {
                                    is PlaylistNotFoundException -> Res.string.playlist_removed_from_youtube
                                    else -> Res.string.playlist_unavailable
                                },
                            ),
                            color = colorScheme.error,
                        )
                        (error as? InnerTubeHttpException)?.status?.value?.let { status ->
                            Text(stringResource(Res.string.http_status_code, status))
                        }
                        TextButton(
                            enabled = !PlaylistAlbumState.isPlaylistLoading,
                            onClick = {
                                PlaylistAlbumState.selectedPlaylistId?.let { id ->
                                    PlaylistAlbumState.fetchPlaylistData(
                                        id,
                                        PlaylistAlbumState.pendingPlaylistThumbnail,
                                        addToHistory = false,
                                        forceRefresh = true,
                                    )
                                }
                            },
                            shapes = ButtonDefaults.shapes(),
                        ) { Text(stringResource(Res.string.retry)) }
                    }
                }
            },
            onEdit = null,
            text = playlistContentText(),
            onPlayAll = { withCompletePlaylistPlayback { all -> playAll(all.filterForPlaylistSearch(searchQuery)) } },
            onShuffle = {
                withCompletePlaylistPlayback { all ->
                    PlayerState.shuffleQueue(all.filterForPlaylistSearch(searchQuery).fromPlaylist(queuePlaylist))
                }
            },
            isFavorite = PlaylistAlbumState.isPlaylistBookmarked,
            onFavorite =
                PlaylistAlbumState::toggleSelectedPlaylistBookmark.takeUnless {
                    isLocal || isEditable || playlistInfo?.id == "LM"
                },
            onAddSong = if (isEditable) ({ showAddSongDialog = true }) else null,
            onTrackClick = { song, index ->
                if (index >= displayedSongs.size) {
                    PlayerState.playTrack(song, suggestions)
                } else if (selection.active) {
                    selection.toggle(occurrenceKey(song))
                } else {
                    withCompletePlaylistPlayback { all ->
                        val target = all.indexOfPlaylistOccurrence(song)
                        if (target >= 0) {
                            val queue = all.fromPlaylist(queuePlaylist)
                            // A click in a filtered list plays the unfiltered one, so the search box doesn't count here.
                            val origin = completeOrigin(all, searchActive = false)
                            PlayerState.playTrack(queue[target], queue, startIndex = target, mixingOrigin = origin)
                        }
                    }
                }
            },
            onEditTransition =
                mixingOrigin?.takeIf { !selection.active }?.let { origin ->
                    { from, to ->
                        val target = TransitionEditorTarget(origin, from, to)
                        if (target != UiState.transitionEditor) {
                            UiState.transitionGuard.request {
                                UiState.transitionEditor = target
                            }
                        }
                    }
                },
            mixingPlaylistId = playlistInfo?.id,
            onTrackLongClick = { song ->
                if (!reorderMode) selection.selectRange(occurrenceKey(song), displayedSongs.map(::occurrenceKey))
            },
            trackTrailingContent = { song, _ ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (selection.active) {
                        val key = occurrenceKey(song)
                        Checkbox(checked = selection.isSelected(key), onCheckedChange = { selection.toggle(key) })
                    } else {
                        IconButton(
                            modifier = Modifier.navigationPopupSource(),
                            onClick = {
                                menuSong = song to queuePlaylist
                                playlistMenu.open()
                            },
                            shapes = IconButtonDefaults.shapes(),
                        ) {
                            Icon(MetrolistIcons.Default.MoreVert, stringResource(Res.string.more_options))
                        }
                    }
                }
            },
            onTrackMenuClick = { song, index ->
                menuSong = song to queuePlaylist.takeIf { index < displayedSongs.size }
                playlistMenu.open()
            },
            listState = listState,
            contentPadding = PaddingValues(top = 16.dp, bottom = 16.dp),
            currentSongId = PlayerState.currentTrack?.id,
            currentQueueItemId = PlayerState.currentTrack?.originalQueueItemId,
            currentSongOccurrenceKey = PlayerState.currentTrack?.playlistOccurrenceIdentity(),
            isPlaying = PlayerState.isPlaying,
            suggestions =
                suggestions
                    .takeIf {
                        !Settings.shared.hidePlaylistRecommendations && searchQuery.isBlank() && !(songs.isEmpty() && isEditable)
                    }.orEmpty(),
            onArtistClick = ArtistState::fetchArtistData,
            searchQuery = searchQuery,
            onSearchQueryChange = { searchQuery = it },
            onMoreOptions = { playlistActionsMenu.open() },
            orderControls = {
                PlaylistOrderControls(
                    text = playlistOrderControlsText(),
                    sort = sortMode,
                    sortDirection = sortDirection,
                    reorderMode = reorderMode,
                    canReorder = isEditable && !PlaylistAlbumState.playlistHasMore && !PlaylistAlbumState.isPlaylistReordering,
                    onSortChange = {
                        val selected = it
                        PlaylistAlbumState.withCompletePlaylist(allowPartialWhenOffline = true) {
                            Settings.shared.setPlaylistSongSorting(
                                "playlist:${playlistInfo?.id.orEmpty()}",
                                SavedPlaylistSongSorting(selected, selected.directionOnSelection(sortDirection)),
                            )
                        }
                    },
                    onSortDirectionChange = {
                        Settings.shared.setPlaylistSongSorting(
                            "playlist:${playlistInfo?.id.orEmpty()}",
                            SavedPlaylistSongSorting(sortMode, it),
                        )
                    },
                    onReorderModeChange = {
                        searchQuery = ""
                        Settings.shared.playlistEditLock = !it
                    },
                )
            },
            selectionActive = selection.active,
            selectionControls = {
                val displayedKeys = displayedSongs.map(::occurrenceKey)
                SongSelectionControls(
                    selectedCount = selectedSongs.size,
                    selectedSongs = selectedSongs,
                    onPlay = {
                        val queue = selectedSongs.fromPlaylist(queuePlaylist)
                        queue.firstOrNull { !it.isUnavailable }?.let { PlayerState.playTrack(it, queue) }
                    },
                    onShuffle = {
                        PlayerState.shuffleQueue(selectedSongs.fromPlaylist(queuePlaylist))
                    },
                    allSelected = selection.allSelected(displayedKeys),
                    onDone = selection::exit,
                    onSelectAll = { selection.toggleAll(displayedKeys) },
                    onPlayNext = { PlayerState.playNext(selectedSongs.fromPlaylist(queuePlaylist)) },
                    onAddToQueue = { PlayerState.addToQueue(selectedSongs.fromPlaylist(queuePlaylist)) },
                    onDownload = { DownloadManager.downloadAll(selectedSongs) },
                    onAddToPlaylist = { PlayerState.showAddToPlaylistSongs = selectedSongs },
                    onRemove =
                        if (isEditable) {
                            {
                                if (!removingSongs) {
                                    removingSongs = true
                                    PlaylistAlbumState.removeSongs(selectedSongs) { result ->
                                        removingSongs = false
                                        if (result.isSuccess) selection.exit()
                                    }
                                }
                            }
                        } else {
                            null
                        },
                )
            },
        )

        menuSong?.let { (song, queuePlaylist) ->
            SongContextMenu(
                queuePlaylist = queuePlaylist,
                song = song,
                expanded = playlistMenu.expanded,
                offset = playlistMenu.offset,
                onRemoveFromPlaylist =
                    if (isEditable) {
                        { PlaylistAlbumState.removeSong(song) }
                    } else {
                        null
                    },
                removeLabel = stringResource(Res.string.remove_from_playlist),
                onMoveUp =
                    if (isEditable && !reorderMode && !PlaylistAlbumState.isPlaylistReordering) {
                        {
                            listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
                            PlaylistAlbumState.moveSong(song, -1)
                        }
                    } else {
                        null
                    },
                onMoveDown =
                    if (isEditable && !reorderMode && !PlaylistAlbumState.isPlaylistReordering) {
                        {
                            listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
                            PlaylistAlbumState.moveSong(song, 1)
                        }
                    } else {
                        null
                    },
                onDismiss = playlistMenu::dismiss,
            )
        }

        playlistInfo?.let { playlist ->
            PlaylistContextMenu(
                playlist = playlist,
                isFavorite = PlaylistAlbumState.isPlaylistBookmarked,
                onFavorite = PlaylistAlbumState::toggleSelectedPlaylistBookmark.takeUnless { isLocal || isEditable || playlist.id == "LM" },
                songs = songs.takeUnless { PlaylistAlbumState.playlistHasMore }.orEmpty(),
                onPlay =
                    if (mixingOrigin != null && !selection.active) {
                        { withCompletePlaylistPlayback(::playAll) }
                    } else {
                        null
                    },
                expanded = playlistActionsMenu.expanded,
                offset = playlistActionsMenu.offset,
                onEdit = if (canEditMetadata) ::openDesktopEdit else null,
                additionalActions =
                    mixingMenuActions(playlist.id) +
                        if (!canEditMetadata) {
                            listOf(
                                PlayerMenuAction(
                                    icon = MetrolistIcons.Outlined.Edit,
                                    title = editCoverLabel,
                                    onClick = { openDesktopEdit() },
                                ),
                            )
                        } else {
                            emptyList()
                        },
                onDelete =
                    if ((isEditable && isLocal) || canRemoveFromLibrary) {
                        {
                            deleteFailed = false
                            showDeleteDialog = true
                        }
                    } else {
                        null
                    },
                onHideFromLibrary = { HiddenLibraryItems.hide(playlist) }.takeUnless { isHistoryPlaylistId(playlist.id) },
                onDismiss = playlistActionsMenu::dismiss,
            )
        }
    }

    if (showRenameDialog) {
        val dialogPreview =
            when {
                stagedDesktopCoverRemove -> null
                stagedDesktopCoverPath != null -> stagedDesktopCoverPath
                else -> playlistInfo?.customThumbnail ?: playlistInfo?.thumbnail
            }
        val hasDesktopCustom = !playlistInfo?.customThumbnail.isNullOrBlank() && !stagedDesktopCoverRemove
        AlertDialog(
            onDismissRequest = { cancelDesktopEdit() },
            title = { Text(stringResource(if (canEditMetadata) Res.string.edit_playlist else Res.string.edit_playlist_cover)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (dialogPreview != null) {
                            AsyncImage(
                                url = dialogPreview,
                                modifier =
                                    Modifier.size(72.dp).clip(
                                        RoundedCornerShape(12.dp),
                                    ),
                                contentScale = ContentScale.Crop,
                            )
                        } else {
                            Image(
                                painterResource(Res.drawable.logo),
                                contentDescription = null,
                                modifier =
                                    Modifier.size(72.dp).clip(
                                        RoundedCornerShape(12.dp),
                                    ),
                                contentScale = ContentScale.Crop,
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { coverScope.launch { pickDesktopCover() } }, shapes = ButtonDefaults.shapes()) {
                                Text(stringResource(Res.string.choose_from_library))
                            }
                            if (stagedDesktopCoverPath != null || hasDesktopCustom) {
                                TextButton(
                                    onClick = {
                                        clearStagedDesktopCover()
                                        stagedDesktopCoverRemove = true
                                    },
                                    shapes = ButtonDefaults.shapes(),
                                ) { Text(stringResource(Res.string.remove_custom_image)) }
                            }
                        }
                    }
                    if (editFailed) {
                        Text(stringResource(Res.string.playlist_update_failed), color = colorScheme.error)
                    }
                    if (canEditMetadata) {
                        OutlinedTextField(
                            enabled = !editSaving,
                            value = editName,
                            onValueChange = { editName = it },
                            label = { Text(stringResource(Res.string.playlist_name)) },
                            singleLine = true,
                        )
                        OutlinedTextField(
                            enabled = !editSaving,
                            value = editDescription,
                            onValueChange = { editDescription = it },
                            label = { Text(stringResource(Res.string.description)) },
                            singleLine = false,
                        )
                    }
                }
            },
            confirmButton = {
                if (canEditMetadata) {
                    TextButton(
                        enabled = editName.isNotBlank() && !coverLoading && !editSaving,
                        onClick = { saveDesktopEdit() },
                        shapes = ButtonDefaults.shapes(),
                    ) { Text(stringResource(Res.string.save)) }
                } else {
                    TextButton(enabled = !coverLoading, onClick = {
                        saveDesktopEdit()
                    }, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.done)) }
                }
            },
            dismissButton = {
                TextButton(onClick = { cancelDesktopEdit() }, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.cancel)) }
            },
        )
    }

    if (showDeleteDialog) {
        val cancelFocusRequester = remember { FocusRequester() }
        LaunchedEffect(Unit) { cancelFocusRequester.requestFocus() }
        AlertDialog(
            onDismissRequest = {
                showDeleteDialog = false
                deleteFailed = false
            },
            title = {
                Text(
                    stringResource(
                        if (isLocal || isEditable) Res.string.delete_playlist_confirm else Res.string.remove_from_library,
                    ),
                )
            },
            text =
                if (isLocal || isEditable || deleteFailed) {
                    {
                        Column {
                            if (isLocal || isEditable) Text(stringResource(Res.string.action_cannot_be_undone))
                            if (deleteFailed) {
                                Text(stringResource(Res.string.error_occurred), color = colorScheme.error)
                            }
                        }
                    }
                } else {
                    null
                },
            confirmButton = {
                Button(
                    onClick = {
                        if (navigator.state.currentRoute != route) return@Button
                        PlaylistAlbumState.deleteSelectedPlaylist(route.id) { result ->
                            if (navigator.state.currentRoute != route) return@deleteSelectedPlaylist
                            result.onSuccess {
                                showDeleteDialog = false
                                deleteFailed = false
                                navigator.goBack()
                            }
                            result.onFailure { deleteFailed = true }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colorScheme.error),
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(if (isLocal || isEditable) Res.string.delete else Res.string.remove_from_library))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        deleteFailed = false
                    },
                    modifier = Modifier.focusRequester(cancelFocusRequester),
                    shapes = ButtonDefaults.shapes(),
                ) { Text(stringResource(Res.string.cancel)) }
            },
        )
    }

    PopupVisibility(visible = showAddSongDialog) {
        AddSongDialog(
            isLocalPlaylist = isLocal,
            existingSongIds = songs.mapTo(mutableSetOf()) { it.id },
            onDismiss = { showAddSongDialog = false },
            onAddSong = { song, allowDuplicate ->
                PlaylistAlbumState.addSong(song, allowDuplicate) { result ->
                    result.onFailure { error ->
                        coverScope.launch {
                            val message =
                                if (error is PlaylistSongAlreadyPresentException) {
                                    getString(Res.string.song_already_in_playlist, song.title)
                                } else {
                                    getString(Res.string.error_occurred)
                                }
                            AppState.snackbarHostState.showSnackbar(message)
                        }
                    }
                }
            },
        )
    }

    PopupVisibility(visible = showCoverMethodDialog) {
        PlaylistCoverMethodDialog(
            onDismiss = { showCoverMethodDialog = false },
            onSelect = { uploadToYouTube ->
                showCoverMethodDialog = false
                saveDesktopEdit(uploadToYouTube)
            },
        )
    }

    PopupContent(editError) { error ->
        AlertDialog(
            onDismissRequest = { editError = null },
            confirmButton = {
                TextButton(onClick = { editError = null }, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.ok)) }
            },
            text = {
                Text(
                    stringResource(
                        if (error is PlaylistPartiallyUpdatedException) {
                            Res.string.playlist_update_partially_failed
                        } else {
                            Res.string.playlist_update_failed
                        },
                    ),
                )
            },
        )
    }
    PopupVisibility(visible = coverError) {
        AlertDialog(
            onDismissRequest = { coverError = false },
            title = { Text(stringResource(Res.string.edit_playlist_cover)) },
            text = { Text(stringResource(Res.string.playlist_cover_update_failed)) },
            confirmButton = {
                TextButton(
                    onClick = { coverError = false },
                    shapes = ButtonDefaults.shapes(),
                ) { Text(stringResource(Res.string.ok)) }
            },
        )
    }
}

private fun PlaylistItem?.isUserCreatedPlaylist(): Boolean =
    this?.canEdit == true &&
        id !in setOf("liked", "downloaded", "LP_LIKED", "LP_DOWNLOADED")
