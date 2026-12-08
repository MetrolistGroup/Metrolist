package com.metrolist.shared.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.personal_album_playlists
import com.metrolist.shared.generated.resources.personal_album_playlists_description
import com.metrolist.shared.generated.resources.personal_ratings
import com.metrolist.shared.generated.resources.personal_ratings_description
import com.metrolist.shared.ui.icons.MetrolistIcons
import org.jetbrains.compose.resources.stringResource

data class LibraryCollectionShortcut(
    val id: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
)

@Composable
fun personalLibraryCollectionShortcuts(
    onAlbumPlaylists: () -> Unit,
    onRatings: () -> Unit,
): List<LibraryCollectionShortcut> =
    listOf(
        LibraryCollectionShortcut(
            id = "personal_album_playlists",
            title = stringResource(Res.string.personal_album_playlists),
            subtitle = stringResource(Res.string.personal_album_playlists_description),
            icon = MetrolistIcons.Outlined.Album,
            onClick = onAlbumPlaylists,
        ),
        LibraryCollectionShortcut(
            id = "personal_ratings",
            title = stringResource(Res.string.personal_ratings),
            subtitle = stringResource(Res.string.personal_ratings_description),
            icon = MetrolistIcons.Outlined.Star,
            onClick = onRatings,
        ),
    )
