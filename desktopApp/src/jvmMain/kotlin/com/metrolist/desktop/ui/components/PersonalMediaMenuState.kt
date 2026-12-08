package com.metrolist.desktop.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.metrolist.desktop.ui.screens.AddToPersonalAlbumPlaylistDialog
import com.metrolist.desktop.ui.screens.PersonalMediaRatingDialog
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.add_to_personal_album_playlist
import com.metrolist.shared.generated.resources.personal_edit_rating
import com.metrolist.shared.generated.resources.share_recommendation
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.BuiltinPlaylist
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.ui.components.PlayerMenuAction
import com.metrolist.shared.ui.icons.MetrolistIcons
import org.jetbrains.compose.resources.stringResource

internal class PersonalMediaMenuState {
    var item by mutableStateOf<YTItem?>(null)
    var ratingOpen by mutableStateOf(false)
    var recommendationOpen by mutableStateOf(false)
    var albumPlaylistOpen by mutableStateOf(false)
    val dialogOpen: Boolean get() = ratingOpen || recommendationOpen || albumPlaylistOpen
    var actions: List<PlayerMenuAction> = emptyList()
}

@Composable
internal fun rememberPersonalMediaMenu(
    item: YTItem?,
    onDismiss: () -> Unit,
): PersonalMediaMenuState {
    val state = remember { PersonalMediaMenuState() }
    val supportsAlbumPlaylist =
        item is AlbumItem ||
            (item is PlaylistItem && !item.isLocal && !item.id.startsWith("auto:") && BuiltinPlaylist.fromId(item.id) == null)
    val supportsRating =
        item is AlbumItem || item is SongItem ||
            (
                item is PlaylistItem && !item.isLocal &&
                    !item.id.startsWith(
                        "auto:",
                    ) && BuiltinPlaylist.fromId(item.id.removePrefix("VL")) == null
            )
    state.actions =
        buildList {
            if (supportsAlbumPlaylist) {
                add(
                    PlayerMenuAction(
                        MetrolistIcons.AutoMirrored.Outlined.PlaylistAdd,
                        stringResource(Res.string.add_to_personal_album_playlist),
                    ) {
                        state.item = item
                        state.albumPlaylistOpen = true
                    },
                )
            }
            if (supportsRating) {
                add(
                    PlayerMenuAction(MetrolistIcons.Outlined.Star, stringResource(Res.string.personal_edit_rating)) {
                        state.item = item
                        state.ratingOpen = true
                    },
                )
                if (item is AlbumItem || item is SongItem) {
                    add(
                        PlayerMenuAction(MetrolistIcons.Outlined.Share, stringResource(Res.string.share_recommendation)) {
                            state.item = item
                            state.recommendationOpen = true
                        },
                    )
                }
            }
        }
    val selectedItem = state.item
    if (selectedItem != null && state.ratingOpen) {
        PersonalMediaRatingDialog(selectedItem) {
            state.ratingOpen = false
            onDismiss()
        }
    }
    if (selectedItem != null && state.recommendationOpen) {
        RecommendationShareDialog(selectedItem) {
            state.recommendationOpen = false
            onDismiss()
        }
    }
    if (selectedItem != null && state.albumPlaylistOpen) {
        AddToPersonalAlbumPlaylistDialog(item = selectedItem) {
            state.albumPlaylistOpen = false
            onDismiss()
        }
    }
    return state
}
