package com.metrolist.shared.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlist.LibraryBookmarkMutations
import com.metrolist.shared.state.SongLibraryState
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.state.SongMetadataState

@Composable
fun SongLikeState.isLikedAsState(songId: String): Boolean {
    if (songId.isBlank()) return false
    return remember(songId) {
        derivedStateOf { songId in likedSongIdsState || remotePreviewState?.containsKey(songId) == true }
    }.value
}

@Composable
fun SongLikeState.isDislikedAsState(songId: String): Boolean {
    if (songId.isBlank()) return false
    return remember(songId) {
        derivedStateOf { songId in dislikedSongIdsState }
    }.value
}

@Composable
fun SongLibraryState.isInLibraryAsState(song: SongItem): Boolean {
    val storedInLibrary = SongMetadataState.isInLibraryAsState(song)
    return LibraryBookmarkMutations.choice("song:${song.id}") ?: storedInLibrary
}
