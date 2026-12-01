package com.metrolist.shared.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import com.metrolist.shared.state.SongLikeState
import kotlinx.coroutines.flow.map

@Composable
fun SongLikeState.isLikedAsState(songId: String): Boolean =
    remember(songId) {
        likedSongIdsForDisplay.map { songId.isNotBlank() && songId in it }
    }.collectAsState(isLiked(songId)).value

@Composable
fun SongLikeState.isDislikedAsState(songId: String): Boolean = songId.isNotBlank() && songId in dislikedSongIds.collectAsState().value
