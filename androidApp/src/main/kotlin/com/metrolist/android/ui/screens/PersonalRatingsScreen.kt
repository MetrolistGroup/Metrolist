package com.metrolist.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metrolist.android.LocalMiniPlayerBottomInset
import com.metrolist.android.playback.LocalPlayerConnection
import com.metrolist.android.ui.menu.RecommendationShareDialog
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.RatedMedia
import com.metrolist.shared.db.RatedSongFilters
import com.metrolist.shared.db.observeRatedAlbums
import com.metrolist.shared.db.observeRatedPlaylists
import com.metrolist.shared.db.observeRatedSongFilters
import com.metrolist.shared.db.observeRatedSongs
import com.metrolist.shared.db.personalRatingSteps
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.albums
import com.metrolist.shared.generated.resources.all
import com.metrolist.shared.generated.resources.artist_play_all
import com.metrolist.shared.generated.resources.back
import com.metrolist.shared.generated.resources.error_occurred
import com.metrolist.shared.generated.resources.loading
import com.metrolist.shared.generated.resources.personal_album_playlist_playback_error
import com.metrolist.shared.generated.resources.personal_edit_rating
import com.metrolist.shared.generated.resources.personal_empty_rating
import com.metrolist.shared.generated.resources.personal_rating_all_albums
import com.metrolist.shared.generated.resources.personal_rating_all_artists
import com.metrolist.shared.generated.resources.personal_rating_filter
import com.metrolist.shared.generated.resources.personal_rating_filter_album
import com.metrolist.shared.generated.resources.personal_rating_filter_artist
import com.metrolist.shared.generated.resources.personal_rating_list_title
import com.metrolist.shared.generated.resources.personal_ratings
import com.metrolist.shared.generated.resources.playlists
import com.metrolist.shared.generated.resources.share_recommendation
import com.metrolist.shared.generated.resources.songs
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.isAvailableOffline
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.components.ChipShelf
import com.metrolist.shared.ui.components.YTGridItem
import com.metrolist.shared.ui.components.YTListItem
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.menu.PersonalAlbumPlaylistPlaybackException
import com.metrolist.shared.ui.menu.loadPersonalAlbumPlaylistQueue
import com.metrolist.shared.ui.tv.tvFocusHighlight
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PersonalRatingsScreen(
    onBack: () -> Unit,
    onOpenAlbum: (String) -> Unit,
    initialAlbums: Boolean = true,
    initialHalfStars: Int? = null,
) {
    val database: MusicDatabase = koinInject()
    val title = stringResource(Res.string.personal_ratings)
    val miniPlayerInset = LocalMiniPlayerBottomInset.current
    var mediaTab by rememberSaveable { mutableStateOf(if (initialAlbums) 0 else 1) }
    var filter by rememberSaveable { mutableStateOf(initialHalfStars) }
    var showFilter by remember { mutableStateOf(false) }
    var artistFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var albumFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var showArtistFilter by remember { mutableStateOf(false) }
    var showAlbumFilter by remember { mutableStateOf(false) }
    var loadAttempt by remember(mediaTab, filter, artistFilter, albumFilter) { mutableIntStateOf(0) }
    var itemToRate by remember { mutableStateOf<YTItem?>(null) }
    var recommendationToShare by remember { mutableStateOf<YTItem?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack, shapes = IconButtonDefaults.shapes()) {
                        Icon(MetrolistIcons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.back))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            ChipShelf(
                options = listOf(0, 1, 2),
                selectedOption = mediaTab,
                onSelectionChange = { if (it != null) mediaTab = it },
                label = {
                    stringResource(
                        when (it) {
                            0 -> Res.string.albums
                            1 -> Res.string.songs
                            else -> Res.string.playlists
                        },
                    )
                },
                selectionRequired = true,
            )
            Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                val selected = filter?.let { personalStarsText(it) } ?: stringResource(Res.string.all)
                OutlinedButton(onClick = { showFilter = true }, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(Res.string.personal_rating_filter, selected))
                }
                DropdownMenu(expanded = showFilter, onDismissRequest = { showFilter = false }) {
                    val options: List<Int?> = listOf(null) + personalRatingSteps.reversed()
                    options.forEach { halfStars ->
                        DropdownMenuItem(
                            text = { Text(halfStars?.let { personalStarsText(it) } ?: stringResource(Res.string.all)) },
                            onClick = {
                                filter = halfStars
                                showFilter = false
                            },
                        )
                    }
                }
            }
            if (mediaTab == 1) {
                val filters by database.observeRatedSongFilters().collectAsStateWithLifecycle(
                    initialValue = RatedSongFilters(emptyList(), emptyList()),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box {
                        OutlinedButton(onClick = { showArtistFilter = true }, shapes = ButtonDefaults.shapes()) {
                            Text(
                                stringResource(
                                    Res.string.personal_rating_filter_artist,
                                    artistFilter ?: stringResource(Res.string.personal_rating_all_artists),
                                ),
                            )
                        }
                        DropdownMenu(expanded = showArtistFilter, onDismissRequest = { showArtistFilter = false }) {
                            (listOf(null) + filters.artists).forEach { artist ->
                                DropdownMenuItem(text = {
                                    Text(artist ?: stringResource(Res.string.personal_rating_all_artists))
                                }, onClick = {
                                    artistFilter = artist
                                    showArtistFilter =
                                        false
                                })
                            }
                        }
                    }
                    Box {
                        OutlinedButton(onClick = { showAlbumFilter = true }, shapes = ButtonDefaults.shapes()) {
                            Text(
                                stringResource(
                                    Res.string.personal_rating_filter_album,
                                    albumFilter ?: stringResource(Res.string.personal_rating_all_albums),
                                ),
                            )
                        }
                        DropdownMenu(expanded = showAlbumFilter, onDismissRequest = { showAlbumFilter = false }) {
                            (listOf(null) + filters.albums).forEach { album ->
                                DropdownMenuItem(text = {
                                    Text(album ?: stringResource(Res.string.personal_rating_all_albums))
                                }, onClick = {
                                    albumFilter = album
                                    showAlbumFilter =
                                        false
                                })
                            }
                        }
                    }
                }
            }
            key(database, mediaTab, filter, artistFilter, albumFilter, loadAttempt) {
                val ratings =
                    remember {
                        val items: Flow<List<RatedMedia<YTItem>>> =
                            when (mediaTab) {
                                0 -> {
                                    database.observeRatedAlbums(filter).map {
                                        it.map { rated ->
                                            RatedMedia<YTItem>(rated.item, rated.halfStars)
                                        }
                                    }
                                }

                                1 -> {
                                    database.observeRatedSongs(filter, artistFilter, albumFilter).map {
                                        it.map { rated ->
                                            RatedMedia<YTItem>(rated.item, rated.halfStars)
                                        }
                                    }
                                }

                                else -> {
                                    database.observeRatedPlaylists(filter).map {
                                        it.map { rated ->
                                            RatedMedia<YTItem>(rated.item, rated.halfStars)
                                        }
                                    }
                                }
                            }
                        items.asPersonalRatingResults()
                    }
                val result by ratings.collectAsStateWithLifecycle(initialValue = null)
                val ratedItems = result?.getOrNull()
                when {
                    result == null -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    }

                    ratedItems == null -> {
                        Box(Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                            PersonalRatingLoadError(onRetry = { loadAttempt++ })
                        }
                    }

                    ratedItems.isEmpty() -> {
                        Box(Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                            Text(
                                text = stringResource(Res.string.personal_empty_rating),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }

                    else -> {
                        PersonalRatedItems(
                            ratedItems,
                            title,
                            onOpenAlbum,
                            miniPlayerInset = miniPlayerInset,
                            albumGrid = mediaTab != 1,
                            onEditRating = { itemToRate = it },
                            onShareRecommendation = { recommendationToShare = it },
                        )
                    }
                }
            }
        }
    }
    itemToRate?.let { item ->
        PersonalMediaRatingDialog(item = item, onDismiss = { itemToRate = null })
    }
    recommendationToShare?.let { item ->
        RecommendationShareDialog(item = item, onDismiss = { recommendationToShare = null })
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PersonalRatedItems(
    ratedItems: List<RatedMedia<YTItem>>,
    queueTitle: String,
    onOpenAlbum: (String) -> Unit,
    miniPlayerInset: Dp,
    albumGrid: Boolean,
    onEditRating: (YTItem) -> Unit,
    onShareRecommendation: (YTItem) -> Unit,
) {
    val database: MusicDatabase = koinInject()
    val playerConnection = LocalPlayerConnection.current
    val isTv = LocalIsTv.current
    val scope = rememberCoroutineScope()
    val currentSong = playerConnection?.currentSong?.collectAsStateWithLifecycle()?.value
    val isPlaying = playerConnection?.isPlaying?.collectAsStateWithLifecycle()?.value == true
    val network by PlaybackNetworkStateStore.state.collectAsStateWithLifecycle()
    val blockedVersion by BlockedContent.version.collectAsStateWithLifecycle()
    val cachedIds by remember(database) {
        database
            .dao()
            .cachedAudioIds()
            .map { it.toSet() }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = emptySet())
    val media = remember(ratedItems) { ratedItems.map { it.item } }
    val queue =
        remember(ratedItems, network.connected, blockedVersion, cachedIds) {
            BlockedContent.filterPlayableSongs(media.filterIsInstance<SongItem>()).filter {
                network.connected || it.isAvailableOffline(cachedIds)
            }
        }
    val queueIndices = remember(queue) { queue.mapIndexed { index, song -> song.id to index }.toMap() }
    val albums = remember(ratedItems) { media.filterIsInstance<AlbumItem>() }
    var loadingAlbums by remember { mutableStateOf(false) }
    var failedAlbum by remember { mutableStateOf<YTItem?>(null) }
    var queueFailed by remember { mutableStateOf(false) }

    LazyVerticalGrid(
        columns = if (albumGrid) GridCells.Adaptive(146.dp) else GridCells.Fixed(1),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = miniPlayerInset + 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (playerConnection != null && (albums.isNotEmpty() || queue.isNotEmpty())) {
            item(key = "play_all", span = { GridItemSpan(maxLineSpan) }) {
                Button(
                    modifier = Modifier.padding(vertical = 4.dp),
                    onClick = {
                        if (!loadingAlbums) {
                            if (albums.isEmpty()) {
                                playerConnection.playQueue(queue, queueTitle = queueTitle, finite = true, shuffleModeEnabled = false)
                            } else {
                                loadingAlbums = true
                                failedAlbum = null
                                queueFailed = false
                                scope.launch {
                                    try {
                                        val tracks = loadPersonalAlbumPlaylistQueue(database, albums)
                                        playerConnection.playQueue(
                                            tracks,
                                            queueTitle = queueTitle,
                                            finite = true,
                                            shuffleModeEnabled = false,
                                        )
                                    } catch (error: CancellationException) {
                                        throw error
                                    } catch (error: PersonalAlbumPlaylistPlaybackException) {
                                        failedAlbum = error.item
                                    } catch (_: Exception) {
                                        queueFailed = true
                                    } finally {
                                        loadingAlbums = false
                                    }
                                }
                            }
                        }
                    },
                    enabled = !loadingAlbums,
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(if (loadingAlbums) Res.string.loading else Res.string.artist_play_all))
                }
            }
        }
        val unavailableAlbum = failedAlbum
        if (queueFailed || unavailableAlbum != null) {
            item(key = "playback_error", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    text =
                        if (unavailableAlbum != null) {
                            stringResource(Res.string.personal_album_playlist_playback_error, unavailableAlbum.title)
                        } else {
                            stringResource(Res.string.error_occurred)
                        },
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        items(ratedItems, key = { it.item.id }) { rated ->
            val item = rated.item
            val score = personalStarsText(rated.halfStars)
            if (item is AlbumItem) {
                var showMenu by remember(item.id) { mutableStateOf(false) }
                Box {
                    val artists = item.artists.joinToString { it.name }
                    YTGridItem(
                        item = item,
                        onClick = { onOpenAlbum(item.id) },
                        onShowMenu = { showMenu = true },
                        fillWidth = true,
                        squareArtwork = true,
                        largeText = true,
                        clickableMetadata = false,
                        subtitleOverride =
                            if (artists.isEmpty()) {
                                score
                            } else {
                                stringResource(
                                    Res.string.personal_rating_list_title,
                                    artists,
                                    score,
                                )
                            },
                    )
                    DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.personal_edit_rating)) },
                            onClick = {
                                showMenu = false
                                onEditRating(item)
                            },
                        )
                        if (!isTv) {
                            DropdownMenuItem(
                                text = { Text(stringResource(Res.string.share_recommendation)) },
                                onClick = {
                                    showMenu = false
                                    onShareRecommendation(item)
                                },
                            )
                        }
                    }
                }
                return@items
            }
            if (item is PlaylistItem) {
                var showMenu by remember(item.id) { mutableStateOf(false) }
                Box {
                    YTGridItem(
                        item = item,
                        onClick = { onEditRating(item) },
                        onShowMenu = { showMenu = true },
                        fillWidth = true,
                        squareArtwork = true,
                        largeText = true,
                        clickableMetadata = false,
                        subtitleOverride = score,
                    )
                    DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(Res.string.personal_edit_rating)) }, onClick = {
                            showMenu = false
                            onEditRating(item)
                        })
                    }
                }
                return@items
            }
            val songIndex = queueIndices[item.id]
            val editRating = { onEditRating(item) }
            YTListItem(
                item = item,
                onClick = {
                    if (songIndex != null) {
                        playerConnection?.playQueue(queue, startIndex = songIndex, queueTitle = queueTitle, finite = true)
                    }
                },
                onShowMenu = editRating,
                enabled = songIndex != null && playerConnection != null,
                isCurrent = item is SongItem && currentSong?.id == item.id,
                isPlaying = isPlaying,
                clickableMetadata = false,
                trailingContent = {
                    Row {
                        if (!isTv) {
                            IconButton(
                                onClick = { onShareRecommendation(item) },
                                modifier = Modifier.tvFocusHighlight(),
                                shapes = IconButtonDefaults.shapes(),
                            ) {
                                Icon(MetrolistIcons.Outlined.Share, contentDescription = stringResource(Res.string.share_recommendation))
                            }
                        }
                        TextButton(onClick = editRating, shapes = ButtonDefaults.shapes()) {
                            Icon(MetrolistIcons.Filled.Star, contentDescription = null)
                            Text(personalRatingNumber(rated.halfStars), Modifier.padding(start = 4.dp))
                        }
                    }
                },
            )
        }
    }
}
