@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.mobile

import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.isHistoryPlaylistId
import com.metrolist.shared.db.refreshHistoryPlaylist
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.dismiss
import com.metrolist.shared.generated.resources.edit_playlist_cover
import com.metrolist.shared.generated.resources.error_occurred
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.listentogether.ListenTogetherManager
import com.metrolist.shared.listentogether.ListenTogetherRoomRole
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.EpisodeItem
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.PodcastItem
import com.metrolist.shared.model.QueuePlaylist
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.canEdit
import com.metrolist.shared.model.toSongItem
import com.metrolist.shared.playback.PlayerSession
import com.metrolist.shared.playback.fromPlaylist
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.HiddenLibraryItems
import com.metrolist.shared.state.AlbumLikeState
import com.metrolist.shared.state.AlbumLikeToggleAlreadyInProgressException
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.storage.trackedDownloadPlaylistId
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.components.isDislikedAsState
import com.metrolist.shared.ui.components.isLikedAsState
import com.metrolist.shared.ui.components.localizedBuiltinPlaylist
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.menu.BuiltinPlaylistMenu
import com.metrolist.shared.ui.menu.MediaDownloadState
import com.metrolist.shared.ui.menu.MediaMenuPlaybackActions
import com.metrolist.shared.ui.menu.MediaMenuSheet
import com.metrolist.shared.ui.menu.SongMetadataEditorDialog
import com.metrolist.shared.ui.menu.action
import com.metrolist.shared.ui.menu.albumMediaMenuModel
import com.metrolist.shared.ui.menu.artistMediaMenuModel
import com.metrolist.shared.ui.menu.loadMediaItemSongs
import com.metrolist.shared.ui.menu.mixingMenuActions
import com.metrolist.shared.ui.menu.playlistMediaMenuModel
import com.metrolist.shared.ui.menu.podcastMediaMenuModel
import com.metrolist.shared.ui.menu.rememberDeleteUploadAction
import com.metrolist.shared.ui.menu.rememberSongWithAlbum
import com.metrolist.shared.ui.menu.rememberSpeedDialToggle
import com.metrolist.shared.ui.menu.songMediaMenuModel
import com.metrolist.shared.ui.menu.withMediaMenuSongs
import com.metrolist.shared.ui.playback.PlaybackController
import com.metrolist.shared.utils.ShareUrls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import com.metrolist.shared.db.entities.toSongItem as storedSongToSongItem

internal suspend fun loadPlaylistMenuSongs(
    item: PlaylistItem,
    database: MusicDatabase,
): List<SongItem> {
    val songs =
        if (item.id == "auto:liked") {
            SongLikeState.awaitCompleteLikes().orEmpty()
        } else if (item.isLocal) {
            database.refreshHistoryPlaylist(item.id)
            database
                .dao()
                .playlistSongs(item.id)
                .first()
                .map { it.song.storedSongToSongItem() }
        } else {
            loadMediaItemSongs(item)
        }
    return songs
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MobileItemMenu(
    item: YTItem,
    queuePlaylist: QueuePlaylist?,
    removeFromPlaylist: (() -> Unit)?,
    removeLabel: String?,
    onEditPlaylist: (PlaylistItem) -> Unit,
    onDeletePlaylist: (PlaylistItem) -> Unit,
    onExportPlaylist: (PlaylistItem) -> Unit,
    database: MusicDatabase,
    playbackController: PlaybackController,
    playerSession: PlayerSession,
    listenTogetherManager: ListenTogetherManager,
    downloadedSongIds: Set<String>,
    onDownloadSong: (SongItem) -> Unit,
    onRemoveDownloads: (List<String>) -> Unit,
    onDownloadSongs: (List<SongItem>) -> Unit,
    onDownloadPlaylist: (String) -> Unit,
    onRemovePlaylistDownloads: (String, List<String>) -> Unit,
    onDismiss: () -> Unit,
    onAddToPlaylist: (SongItem) -> Unit,
    onOpenItem: (YTItem) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenAlbum: (String, String) -> Unit,
    onCopyText: (String) -> Unit,
    onError: (String) -> Unit,
    onShowSongDetails: (SongItem) -> Unit,
    scope: CoroutineScope,
    onShareText: ((String) -> Unit)? = null,
) {
    if (item is PlaylistItem && item.id.startsWith("auto:") && item.id != "auto:liked") {
        BuiltinPlaylistMenu(item, database, onDismiss)
        return
    }
    val inRoom by listenTogetherManager.isInRoom.collectAsState()
    val role by listenTogetherManager.role.collectAsState()
    val isGuest = inRoom && role == ListenTogetherRoomRole.GUEST
    when (item) {
        is SongItem, is EpisodeItem -> {
            val song = rememberSongWithAlbum(item as? SongItem ?: (item as EpisodeItem).toSongItem())
            val pin = rememberSpeedDialToggle(song, database)
            val deleteUploadAction = rememberDeleteUploadAction(song, database, onDismiss)
            var editing by remember(song.id) { mutableStateOf(false) }
            if (editing) {
                SongMetadataEditorDialog(
                    song = song,
                    database = database,
                    onSaved = onDismiss,
                    onDismiss = { editing = false },
                )
                return
            }
            MediaMenuSheet(
                onDismiss = { onDismiss() },
                model =
                    songMediaMenuModel(
                        song = song,
                        deleteUploadAction = deleteUploadAction,
                        onDismiss = { onDismiss() },
                        isLiked = SongLikeState.isLikedAsState(song.id),
                        isDisliked = SongLikeState.isDislikedAsState(song.id),
                        isPinned = pin.isPinned,
                        isGuest = isGuest,
                        onShowDetails = {
                            onDismiss()
                            onShowSongDetails(song)
                        },
                        onBlockArtist =
                            song.artists.firstOrNull { it.id != null }?.let { artist ->
                                { BlockedContent.blockArtist(artist) }
                            },
                        onSuggestToHost = { listenTogetherManager.suggestTrack(song) },
                        downloadState =
                            if (song.id in
                                downloadedSongIds
                            ) {
                                MediaDownloadState.DOWNLOADED
                            } else {
                                MediaDownloadState.NOT_DOWNLOADED
                            },
                        onDownload =
                            if (song.isLocal) {
                                null
                            } else {
                                {
                                    if (song.id in
                                        downloadedSongIds
                                    ) {
                                        onRemoveDownloads(listOf(song.id))
                                    } else {
                                        onDownloadSong(song)
                                    }
                                }
                            },
                        onPlay =
                            if (isGuest) {
                                null
                            } else {
                                { playbackController.play(song.fromPlaylist(queuePlaylist?.copy(title = null))) }
                            },
                        onLike = { SongLikeState.toggleLike(song) },
                        onDislike = { playerSession.toggleDislike(song) },
                        onStartRadio = { playbackController.startRadio(song) },
                        onShare = {
                            (onShareText ?: onCopyText).invoke(ShareUrls.song(song.id))
                        },
                        onAltShare = {
                            onCopyText(ShareUrls.song(song.id))
                        },
                        onPlayNext = { playbackController.playNext(listOf(song.fromPlaylist(queuePlaylist))) },
                        onAddToQueue = { playbackController.addToQueue(listOf(song.fromPlaylist(queuePlaylist))) },
                        onTogglePin = pin.toggle,
                        pinMoves = pin.moves,
                        onAddToPlaylist = {
                            onAddToPlaylist(song)
                            onDismiss()
                        },
                        onGoToArtist = { artistId ->
                            onDismiss()
                            onOpenArtist(artistId)
                        },
                        onGoToAlbum =
                            (song.podcastId ?: song.album?.id)?.let { albumId ->
                                {
                                    onDismiss()
                                    onOpenAlbum(albumId, song.album?.name.orEmpty())
                                }
                            },
                        onRemove =
                            removeFromPlaylist?.let { remove ->
                                {
                                    onDismiss()
                                    remove()
                                }
                            },
                        removeLabel = removeLabel,
                        onEdit = { editing = true },
                    ),
            )
        }

        is PlaylistItem -> {
            val item = localizedBuiltinPlaylist(item)
            val mixActions =
                if (playbackController is MobileMixHost && !isHistoryPlaylistId(item.id)) {
                    mixingMenuActions(item.id)
                } else {
                    emptyList()
                }
            val canEditPlaylist = item.canEdit && (item.isLocal || GlobalYouTubeRepository.instance.canManagePlaylists())
            val errorText = stringResource(Res.string.error_occurred)
            val bookmark = rememberPlaylistBookmark(item, database, scope) { onError(errorText) }
            val pin = rememberSpeedDialToggle(item, database)
            var playlistSongs by remember(item, database) { mutableStateOf<List<SongItem>?>(null) }

            suspend fun resolveSongs(): List<SongItem> = playlistSongs ?: loadPlaylistMenuSongs(item, database).also { playlistSongs = it }
            val playlistIsDownloaded =
                playlistSongs?.let { songs ->
                    songs.any { !it.isUnavailable } &&
                        songs.all { it.isUnavailable || it.id in downloadedSongIds }
                }
                    ?: item.isDownloaded
            val playlistDownloadState = if (playlistIsDownloaded) MediaDownloadState.DOWNLOADED else MediaDownloadState.NOT_DOWNLOADED
            val downloadPlaylistAction: () -> Unit = {
                onDismiss()
                scope.launch {
                    if (!playlistIsDownloaded && trackedDownloadPlaylistId(item.id) != null) {
                        onDownloadPlaylist(item.id)
                    } else {
                        val songs = resolveSongs().filterNot(SongItem::isLocal)
                        if (playlistIsDownloaded) onRemovePlaylistDownloads(item.id, songs.map(SongItem::id)) else onDownloadSongs(songs)
                    }
                }
            }
            val playbackActions =
                MediaMenuPlaybackActions(
                    item,
                    playbackController,
                    withSongs = { action ->
                        onDismiss()
                        scope.launch { withMediaMenuSongs(::resolveSongs, action = action) }
                    },
                    resetArtistShuffle = true,
                )
            MediaMenuSheet(
                onDismiss = { onDismiss() },
                model =
                    playlistMediaMenuModel(
                        playlist = item,
                        isFavorite = bookmark.isBookmarked,
                        onFavorite = bookmark.toggle.takeUnless { item.id.startsWith("auto:") },
                        onEdit =
                            if (canEditPlaylist) {
                                ({ onEditPlaylist(item) })
                            } else {
                                null
                            },
                        onDelete =
                            if (canEditPlaylist) {
                                ({ onDeletePlaylist(item) })
                            } else {
                                null
                            },
                        onDismiss = { onDismiss() },
                        isPinned = pin.isPinned,
                        downloadState = playlistDownloadState,
                        onDownload = downloadPlaylistAction,
                        onExport = { onExportPlaylist(item) },
                        onPlay = playbackActions::play,
                        onShuffle = playbackActions::shuffle,
                        onPlayNext = playbackActions::playNext,
                        onAddToQueue = playbackActions::addToQueue,
                        onTogglePin = pin.toggle,
                        pinMoves = pin.moves,
                        onHideFromLibrary =
                            {
                                HiddenLibraryItems.hide(
                                    item,
                                )
                            }.takeUnless { item.id.startsWith("auto:") || isHistoryPlaylistId(item.id) },
                        onShare =
                            if (item.id.startsWith("auto:")) {
                                null
                            } else {
                                {
                                    onDismiss()
                                    onCopyText(ShareUrls.playlist(item.id))
                                }
                            },
                        additionalActions =
                            mixActions +
                                if (!canEditPlaylist && !item.id.startsWith("auto:")) {
                                    listOf(
                                        action(
                                            MetrolistIcons.Outlined.Edit,
                                            stringResource(Res.string.edit_playlist_cover),
                                            onDismiss,
                                            { onEditPlaylist(item) },
                                        ),
                                    )
                                } else {
                                    emptyList()
                                },
                    ),
            )
        }

        is AlbumItem -> {
            val isFavorite by remember(item.id) { AlbumLikeState.albumLiked(item.id) }.collectAsState(false)
            val errorText = stringResource(Res.string.error_occurred)
            val pin = rememberSpeedDialToggle(item, database)
            var albumSongs by remember(item) { mutableStateOf<List<SongItem>?>(null) }

            suspend fun resolveSongs(): List<SongItem> = albumSongs ?: loadMediaItemSongs(item).also { albumSongs = it }
            val albumIsDownloaded =
                albumSongs?.let { songs -> songs.any { !it.isUnavailable } && songs.all { it.isUnavailable || it.id in downloadedSongIds } }
                    ?: item.isDownloaded
            val downloadAlbumAction: () -> Unit = {
                onDismiss()
                scope.launch {
                    val songs = resolveSongs().filterNot(SongItem::isLocal)
                    if (albumIsDownloaded) onRemoveDownloads(songs.map(SongItem::id)) else onDownloadSongs(songs)
                }
            }
            val playbackActions =
                MediaMenuPlaybackActions(
                    item,
                    playbackController,
                    withSongs = { action ->
                        onDismiss()
                        scope.launch { withMediaMenuSongs(::resolveSongs, action = action) }
                    },
                    resetArtistShuffle = true,
                )
            MediaMenuSheet(
                onDismiss = { onDismiss() },
                model =
                    albumMediaMenuModel(
                        album = item,
                        isFavorite = isFavorite,
                        onFavorite = {
                            scope.launch {
                                try {
                                    AlbumLikeState.toggleAlbumLike(item, resolveSongs()) { result ->
                                        if (result.exceptionOrNull() !is AlbumLikeToggleAlreadyInProgressException &&
                                            result.isFailure
                                        ) {
                                            onError(errorText)
                                        }
                                    }
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                    onError(errorText)
                                }
                            }
                        },
                        onDismiss = { onDismiss() },
                        isPinned = pin.isPinned,
                        downloadState =
                            if (albumIsDownloaded) MediaDownloadState.DOWNLOADED else MediaDownloadState.NOT_DOWNLOADED,
                        onDownload = downloadAlbumAction,
                        onPlay = playbackActions::play,
                        onShuffle = playbackActions::shuffle,
                        onPlayNext = playbackActions::playNext,
                        onAddToQueue = playbackActions::addToQueue,
                        onTogglePin = pin.toggle,
                        pinMoves = pin.moves,
                        onShare = {
                            onDismiss()
                            onCopyText(ShareUrls.album(item.id))
                        },
                        onGoToArtist = { artistId ->
                            onDismiss()
                            onOpenArtist(artistId)
                        },
                    ),
            )
        }

        is ArtistItem -> {
            val pin = rememberSpeedDialToggle(item, database)
            val playbackActions =
                MediaMenuPlaybackActions(
                    item,
                    playbackController,
                    withSongs = { action ->
                        onDismiss()
                        scope.launch { withMediaMenuSongs({ loadMediaItemSongs(item) }, action = action) }
                    },
                    resetArtistShuffle = true,
                )
            MediaMenuSheet(
                onDismiss = { onDismiss() },
                model =
                    artistMediaMenuModel(
                        artist = item,
                        onDismiss = { onDismiss() },
                        isPinned = pin.isPinned,
                        onPlay = playbackActions::play,
                        onShuffle = playbackActions::shuffle,
                        onPlayNext = playbackActions::playNext,
                        onAddToQueue = playbackActions::addToQueue,
                        onTogglePin = pin.toggle,
                        pinMoves = pin.moves,
                        onShare = {
                            onDismiss()
                            onCopyText(ShareUrls.artist(item.id))
                        },
                    ),
            )
        }

        is PodcastItem -> {
            val pin = rememberSpeedDialToggle(item, database)
            val playbackActions =
                MediaMenuPlaybackActions(
                    item,
                    playbackController,
                    withSongs = { action ->
                        onDismiss()
                        scope.launch { withMediaMenuSongs({ loadMediaItemSongs(item) }, action = action) }
                    },
                    resetArtistShuffle = true,
                )
            MediaMenuSheet(
                onDismiss = { onDismiss() },
                model =
                    podcastMediaMenuModel(
                        podcast = item,
                        onDismiss = { onDismiss() },
                        isPinned = pin.isPinned,
                        onPlay = playbackActions::play,
                        onShuffle = playbackActions::shuffle,
                        onPlayOldestFirst = playbackActions::playOldestFirst,
                        onPlayNext = playbackActions::playNext,
                        onAddToQueue = playbackActions::addToQueue,
                        onTogglePin = pin.toggle,
                        pinMoves = pin.moves,
                        onShare = {
                            onDismiss()
                            onCopyText(ShareUrls.podcast(item.id))
                        },
                    ),
            )
        }

        else -> {
            AlertDialog(
                onDismissRequest = { onDismiss() },
                title = { Text(item.title) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            onDismiss()
                            onOpenItem(item)
                        },
                        shapes = ButtonDefaults.shapes(),
                    ) { Text(stringResource(Res.string.play)) }
                },
                dismissButton = {
                    TextButton(onClick = { onDismiss() }, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.dismiss)) }
                },
            )
        }
    }
}
