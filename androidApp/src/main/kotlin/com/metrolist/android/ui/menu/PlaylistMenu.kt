package com.metrolist.android.ui.menu

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import com.metrolist.android.ui.screens.AddToPersonalAlbumPlaylistDialog
import com.metrolist.android.ui.screens.PersonalMediaRatingDialog
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.add_to_personal_album_playlist
import com.metrolist.shared.generated.resources.personal_edit_rating
import com.metrolist.shared.model.BuiltinPlaylist
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.ui.components.PlayerMenuAction
import com.metrolist.shared.ui.components.localizedBuiltinPlaylist
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.menu.MediaDownloadState
import com.metrolist.shared.ui.menu.MediaMenuSheetContent
import com.metrolist.shared.ui.menu.loadMediaItemSongs
import com.metrolist.shared.ui.menu.playlistMediaMenuModel
import org.jetbrains.compose.resources.stringResource

@Composable
fun PlaylistMenu(
    playlist: PlaylistItem,
    onDismiss: () -> Unit,
    isFavorite: Boolean = false,
    onFavorite: (() -> Unit)? = null,
    onPlay: (() -> Unit)? = null,
    onShuffle: (() -> Unit)? = null,
    onShare: (() -> Unit)? = null,
    onDownload: (() -> Unit)? = null,
    onPlayNext: (() -> Unit)? = null,
    onAddToQueue: (() -> Unit)? = null,
    onRename: (() -> Unit)? = null,
    additionalActions: List<PlayerMenuAction> = emptyList(),
    onDelete: (() -> Unit)? = null,
    onHideFromLibrary: (() -> Unit)? = null,
    onExport: (() -> Unit)? = null,
    fallbackIcon: ImageVector? = null,
    loadSongs: suspend () -> List<SongItem> = { loadMediaItemSongs(playlist) },
    showSpeedDialAction: Boolean = true,
    hideFromLibraryLabel: String? = null,
) {
    val playlist = localizedBuiltinPlaylist(playlist)
    var addingToPersonalPlaylist by remember(playlist.id) { mutableStateOf(false) }
    var ratingOpen by remember(playlist.id) { mutableStateOf(false) }
    val canAddToPersonalPlaylist = !playlist.isLocal && !playlist.id.startsWith("auto:") && BuiltinPlaylist.fromId(playlist.id) == null
    val download = rememberMediaDownloadAction(playlist, onDismiss, onDownload, loadSongs)
    val pin = rememberSpeedDialToggle(playlist)
    val model =
        playlistMediaMenuModel(
            playlist = playlist,
            isFavorite = isFavorite,
            onFavorite = onFavorite,
            onDismiss = { if (!download.isConfirming()) onDismiss() },
            fallbackIcon = fallbackIcon,
            isPinned = pin.isPinned,
            showPinAction = showSpeedDialAction,
            downloadState = if (download.isDownloaded) MediaDownloadState.DOWNLOADED else MediaDownloadState.NOT_DOWNLOADED,
            onPlay = onPlay,
            onShuffle = onShuffle,
            onShare = onShare.takeUnless { playlist.isLocal || playlist.id.startsWith("auto:") },
            onPlayNext = onPlayNext,
            onAddToQueue = onAddToQueue,
            onTogglePin = pin.toggle,
            onDownload = download.invoke,
            onHideFromLibrary = onHideFromLibrary,
            hideFromLibraryLabel = hideFromLibraryLabel,
            onExport = onExport,
            onRename = onRename,
            additionalActions =
                buildList {
                    addAll(additionalActions)
                    if (canAddToPersonalPlaylist) {
                        add(
                            PlayerMenuAction(
                                MetrolistIcons.AutoMirrored.Outlined.PlaylistAdd,
                                stringResource(Res.string.add_to_personal_album_playlist),
                            ) { addingToPersonalPlaylist = true },
                        )
                        add(
                            PlayerMenuAction(
                                MetrolistIcons.Outlined.Star,
                                stringResource(Res.string.personal_edit_rating),
                            ) { ratingOpen = true },
                        )
                    }
                },
            onDelete = onDelete,
        )
    if (ratingOpen) {
        PersonalMediaRatingDialog(item = playlist, onDismiss = onDismiss)
    } else if (addingToPersonalPlaylist) {
        AddToPersonalAlbumPlaylistDialog(item = playlist, onDismiss = onDismiss)
    } else {
        MediaMenuBottomSheet(model = model, onDismissRequest = onDismiss, canDismiss = { !download.isConfirming() }) {
            MediaMenuSheetContent(model)
        }
    }
    download.confirmationDialog(onDismiss)
}
