package com.metrolist.android.ui.screens.settings

import android.widget.Toast
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.metrolist.android.LocalMiniPlayerBottomInset
import com.metrolist.android.playback.LocalPlayerConnection
import com.metrolist.android.ui.LocalImmersiveContent
import com.metrolist.android.ui.menu.AlbumMenu
import com.metrolist.android.ui.menu.ArtistMenu
import com.metrolist.android.ui.menu.SongMenu
import com.metrolist.android.utils.shareImage
import com.metrolist.android.viewmodels.StatsPeriod
import com.metrolist.android.viewmodels.StatsUiState
import com.metrolist.android.viewmodels.StatsViewModel
import com.metrolist.shared.db.HistoryAlbumStatistic
import com.metrolist.shared.db.HistoryArtistStatistic
import com.metrolist.shared.db.HistoryStatGroup
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.isPlayable
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.home_load_item_failed
import com.metrolist.shared.generated.resources.share
import com.metrolist.shared.generated.resources.statistics_load_failed
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.ui.components.PopupContent
import com.metrolist.shared.ui.components.isLikedAsState
import com.metrolist.shared.ui.menu.MediaMenuPlaybackActions
import com.metrolist.shared.ui.menu.loadMediaItemSongs
import com.metrolist.shared.ui.playback.LocalPlaybackController
import com.metrolist.shared.ui.screens.StatisticsDetail
import com.metrolist.shared.ui.screens.StatisticsDetailScreen
import com.metrolist.shared.ui.screens.StatisticsItem
import com.metrolist.shared.ui.screens.StatisticsScreen
import com.metrolist.shared.ui.screens.StatisticsUiState
import com.metrolist.shared.ui.screens.statisticsPlayCountDuration
import com.metrolist.shared.ui.statistics.StatisticsArtistPhotos
import com.metrolist.shared.ui.statistics.StatisticsDateRange
import com.metrolist.shared.ui.statistics.StatisticsPeriodMode
import com.metrolist.shared.ui.statistics.statisticsMediaItem
import com.metrolist.shared.ui.wrapped.WrappedScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

/** Metrolist Wrapped on Android, shown edge to edge with the mini player moved behind it. */
@Composable
fun AndroidWrappedScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val shareLabel = stringResource(Res.string.share)
    val immersiveContent = LocalImmersiveContent.current
    DisposableEffect(immersiveContent) {
        immersiveContent.value = true
        onDispose { immersiveContent.value = false }
    }
    WrappedScreen(
        database = koinInject<MusicDatabase>(),
        playbackController = LocalPlaybackController.current,
        onBack = onBack,
        onExport = { shareImage(context, it, shareLabel) },
        exportLabel = shareLabel,
        onHomeCardRetired = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() },
    )
}

@Composable
fun StatsScreen(
    onNavigateBack: () -> Unit,
    onOpenDetail: (detail: String, period: String, dateRange: StatisticsDateRange?, mode: StatisticsPeriodMode) -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    viewModel: StatsViewModel = koinViewModel(),
) {
    val context = LocalContext.current
    val shareLabel = stringResource(Res.string.share)
    var showWrapped by rememberSaveable { mutableStateOf(false) }
    if (showWrapped) {
        AndroidWrappedScreen(onBack = { showWrapped = false })
        return
    }
    val loadedState by viewModel.uiState.collectAsState()
    val artistPhotos = remember { StatisticsArtistPhotos() }
    var artistLookupGeneration by remember { mutableIntStateOf(0) }
    val uiState = loadedState.copy(topArtists = artistPhotos.applyTo(loadedState.topArtists))
    val playItem = rememberStatisticsPlaybackAction()
    val itemJob = remember { mutableStateOf<Job?>(null) }
    val openItemMenu = rememberStatisticsItemMenu(uiState, viewModel, itemJob)
    StatisticsScreen(
        exportLabel = shareLabel,
        onExport = { shareImage(context, it, shareLabel) },
        state =
            StatisticsUiState(
                period = uiState.period,
                mode = uiState.mode,
                dateRange = uiState.dateRange,
                totalPlays = uiState.totalScrobbles,
                totalTimeMs = uiState.totalTimeMs,
                artistCount = uiState.artistCount,
                albumCount = uiState.albumCount,
                dailyStats = uiState.dailyStats,
                hourlyStats = uiState.hourlyStats,
                tracks = uiState.topSongs.mapIndexed { index, item -> item.toStatisticsItem(index) },
                albums = uiState.topAlbums.mapIndexed { index, item -> item.toStatisticsItem(index) },
                artists = uiState.topArtists.mapIndexed { index, item -> item.toStatisticsItem(index) },
                isLoading = uiState.isLoading,
                hasLoaded = uiState.hasLoaded,
                errorMessage = if (uiState.loadFailed) stringResource(Res.string.statistics_load_failed) else null,
            ),
        onPeriodSelected = { viewModel.setPeriod(it) },
        onDateRangeSelected = { viewModel.setPeriod(uiState.period, it) },
        onRefresh = {
            artistLookupGeneration++
            viewModel.refreshStats()
        },
        onModeSelected = viewModel::setMode,
        onPlayTracks = rememberStatisticsQueuePlayback(viewModel),
        onOpenDetail = { detail ->
            onOpenDetail(detail.name, uiState.period.name, uiState.dateRange, uiState.mode)
        },
        onItemClick = rememberStatisticsItemClick(uiState, playItem, onOpenAlbum, onOpenArtist, itemJob),
        onPlayItem = playItem,
        onItemMenu = openItemMenu,
        onNavigateBack = onNavigateBack,
        bottomContentPadding = LocalMiniPlayerBottomInset.current,
        onOpenWrapped = { showWrapped = true },
        artistLookupGeneration = artistLookupGeneration,
        onArtistVisible = { item -> item.statisticsIndex()?.let(uiState.topArtists::getOrNull)?.let { artistPhotos.load(it) } },
    )
}

@Composable
fun StatsDetailScreen(
    detail: String,
    period: String,
    dateRange: StatisticsDateRange?,
    mode: StatisticsPeriodMode,
    onNavigateBack: () -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    viewModel: StatsViewModel = koinViewModel(),
) {
    val loadedState by viewModel.uiState.collectAsState()
    val artistPhotos = remember { StatisticsArtistPhotos() }
    val uiState = loadedState.copy(topArtists = artistPhotos.applyTo(loadedState.topArtists))
    val selectedPeriod = remember(period) { StatsPeriod.entries.firstOrNull { it.name == period } ?: StatsPeriod.WEEK }
    val selectedDetail = remember(detail) { StatisticsDetail.entries.firstOrNull { it.name == detail } ?: StatisticsDetail.TRACKS }
    val playItem = rememberStatisticsPlaybackAction()
    val itemJob = remember { mutableStateOf<Job?>(null) }
    val openItemMenu = rememberStatisticsItemMenu(uiState, viewModel, itemJob)

    LaunchedEffect(selectedPeriod, dateRange, mode) {
        if (uiState.period != selectedPeriod || uiState.dateRange != dateRange ||
            uiState.mode != mode
        ) {
            viewModel.setPeriod(selectedPeriod, dateRange, mode)
        }
    }

    val items =
        when (selectedDetail) {
            StatisticsDetail.TRACKS -> uiState.topSongs.mapIndexed { index, item -> item.toStatisticsItem(index) }
            StatisticsDetail.ALBUMS -> uiState.topAlbums.mapIndexed { index, item -> item.toStatisticsItem(index) }
            StatisticsDetail.ARTISTS -> uiState.topArtists.mapIndexed { index, item -> item.toStatisticsItem(index) }
        }
    StatisticsDetailScreen(
        detail = selectedDetail,
        items = items,
        onNavigateBack = onNavigateBack,
        contentPadding = PaddingValues(bottom = LocalMiniPlayerBottomInset.current),
        onPlayItem = playItem,
        onItemMenu = openItemMenu,
        onPlayTracks = rememberStatisticsQueuePlayback(viewModel),
        onItemClick = rememberStatisticsItemClick(uiState, playItem, onOpenAlbum, onOpenArtist, itemJob),
        isLoading = uiState.isLoading,
        errorMessage = if (uiState.loadFailed) stringResource(Res.string.statistics_load_failed) else null,
        onArtistVisible = { item -> item.statisticsIndex()?.let(uiState.topArtists::getOrNull)?.let { artistPhotos.load(it) } },
    )
}

@Composable
private fun rememberStatisticsPlaybackAction(): (StatisticsItem) -> Unit {
    val playerConnection = LocalPlayerConnection.current
    val scope = rememberCoroutineScope()
    var playbackJob by remember { mutableStateOf<Job?>(null) }
    return { item ->
        if (item.id.startsWith("track:")) {
            playbackJob?.cancel()
            playbackJob =
                scope.launch {
                    GlobalYouTubeRepository.instance
                        .getSongMetadata(item.id.removePrefix("track:"))
                        ?.let { playerConnection?.playQueue(listOf(it), 0) }
                }
        }
    }
}

@Composable
private fun HistoryStatGroup.toStatisticsItem(index: Int) =
    StatisticsItem(
        id = "track:$songId",
        title = title,
        rankedTitle = "${index + 1}. $title",
        subtitle = statisticsPlayCountDuration(playCount, playTimeMs),
        thumbnailUrl = thumbnailUrl,
        isClickable = isPlayable,
    )

@Composable
private fun HistoryAlbumStatistic.toStatisticsItem(index: Int) =
    StatisticsItem(
        id = "album:$index:$name",
        album = this,
        title = name,
        rankedTitle = "${index + 1}. $name",
        subtitle = statisticsPlayCountDuration(playCount, playTimeMs),
        thumbnailUrl = thumbnailUrl,
    )

@Composable
private fun HistoryArtistStatistic.toStatisticsItem(index: Int) =
    StatisticsItem(
        id = "artist:$index:$rankingKey",
        title = name,
        rankedTitle = "${index + 1}. $name",
        subtitle = statisticsPlayCountDuration(playCount, playTimeMs),
        thumbnailUrl = thumbnailUrl,
        circularArtwork = true,
    )

@Composable
private fun rememberStatisticsQueuePlayback(viewModel: StatsViewModel): (Boolean) -> Unit {
    val context = LocalContext.current
    val loadFailedMessage = stringResource(Res.string.statistics_load_failed)
    val player = LocalPlayerConnection.current
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    return { shuffle ->
        job?.cancel()
        job =
            scope.launch {
                try {
                    val songs = viewModel.rankedSongs()
                    if (shuffle) {
                        player?.shuffleQueue(songs)
                    } else if (songs.isNotEmpty()) {
                        player?.playQueue(songs, 0)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    Toast.makeText(context, loadFailedMessage, Toast.LENGTH_SHORT).show()
                }
            }
    }
}

@Composable
private fun rememberStatisticsItemClick(
    state: StatsUiState,
    playItem: (StatisticsItem) -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    itemJob: MutableState<Job?>,
): (StatisticsItem) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return click@{ item ->
        itemJob.value?.cancel()
        if (item.id.startsWith("track:")) {
            playItem(item)
            return@click
        }

        itemJob.value =
            scope.launch {
                val index = item.statisticsIndex()
                val opened =
                    try {
                        when (item.id.substringBefore(':')) {
                            "album" -> {
                                val album = index?.let(state.topAlbums::getOrNull)
                                (album?.id ?: album?.statisticsMediaItem()?.id)?.let(onOpenAlbum)
                            }

                            "artist" -> {
                                val artist = index?.let(state.topArtists::getOrNull)
                                artist?.statisticsArtistItem()?.id?.let(onOpenArtist)
                            }

                            else -> {
                                null
                            }
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
                if (opened == null) {
                    Toast.makeText(context, getString(Res.string.home_load_item_failed, item.title), Toast.LENGTH_SHORT).show()
                }
            }
    }
}

private fun StatisticsItem.statisticsIndex(): Int? = id.substringAfter(':').substringBefore(':').toIntOrNull()

private suspend fun HistoryArtistStatistic.statisticsArtistItem(): ArtistItem? {
    id?.let { return ArtistItem(it, name, thumbnailUrl) }
    return GlobalYouTubeRepository.instance
        .searchFiltered(name, SearchFilter.ARTIST)
        .items
        .filterIsInstance<ArtistItem>()
        .filter { it.title.trim().equals(name.trim(), ignoreCase = true) }
        .distinctBy(ArtistItem::id)
        .singleOrNull()
}

private suspend fun HistoryAlbumStatistic.statisticsAlbumMenuItem(): AlbumItem? {
    val albumId = id ?: return statisticsMediaItem()
    return GlobalYouTubeRepository.instance.getAlbum(albumId, loadAllPages = false)?.album
        ?: AlbumItem(
            id = albumId,
            title = name,
            thumbnail = thumbnailUrl,
            artists = artistNames.ifEmpty { listOfNotNull(artists.takeIf(String::isNotBlank)) }.map { ArtistTiny(id = null, name = it) },
        )
}

@Composable
private fun rememberStatisticsItemMenu(
    state: StatsUiState,
    viewModel: StatsViewModel,
    itemJob: MutableState<Job?>,
): (StatisticsItem) -> Unit {
    val context = LocalContext.current
    val loadFailedMessage = stringResource(Res.string.statistics_load_failed)
    var menuItem by remember { mutableStateOf<YTItem?>(null) }
    val player = LocalPlayerConnection.current
    val playback = LocalPlaybackController.current
    val scope = rememberCoroutineScope()
    PopupContent(menuItem) { item ->
        val actions =
            MediaMenuPlaybackActions(item, playback, withSongs = { action ->
                scope.launch {
                    try {
                        action(loadMediaItemSongs(item))
                        menuItem = null
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        menuItem = null
                        Toast.makeText(context, loadFailedMessage, Toast.LENGTH_SHORT).show()
                    }
                }
            })
        when (item) {
            is SongItem -> {
                SongMenu(
                    song = item,
                    isLiked = SongLikeState.isLikedAsState(item.id),
                    onDismiss = { menuItem = null },
                    onStartRadio = player?.let { connection -> { connection.startRadio(item) } },
                    onPlayNext = { player?.addToQueue(item, playNext = true) },
                    onAddToQueue = { player?.addToQueue(item) },
                    onLike = { SongLikeState.toggleLike(item) },
                )
            }

            is AlbumItem -> {
                AlbumMenu(
                    album = item,
                    onDismiss = { menuItem = null },
                    onPlay = { player?.playAlbum(item.id, item.title) },
                    onShuffle = actions::shuffle,
                    onPlayNext = actions::playNext,
                    onAddToQueue = actions::addToQueue,
                )
            }

            is ArtistItem -> {
                ArtistMenu(artist = item, onDismiss = {
                    menuItem = null
                }, onPlay = actions::play, onShuffle = actions::shuffle, onPlayNext = actions::playNext, onAddToQueue = actions::addToQueue)
            }

            else -> {}
        }
    }
    return menu@{ item ->
        if (item.id.startsWith("track:") && !item.isClickable) return@menu
        itemJob.value?.cancel()
        itemJob.value =
            scope.launch {
                try {
                    menuItem =
                        when {
                            item.id.startsWith("track:") -> {
                                viewModel.songItem(item.id.removePrefix("track:"))
                            }

                            item.id.startsWith(
                                "album:",
                            ) -> {
                                item.statisticsIndex()?.let(state.topAlbums::getOrNull)?.statisticsAlbumMenuItem()
                            }

                            item.id.startsWith("artist:") -> {
                                item.statisticsIndex()?.let(state.topArtists::getOrNull)?.statisticsArtistItem()
                            }

                            else -> {
                                null
                            }
                        }
                    if (menuItem == null) Toast.makeText(context, loadFailedMessage, Toast.LENGTH_SHORT).show()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    menuItem = null
                    Toast.makeText(context, loadFailedMessage, Toast.LENGTH_SHORT).show()
                }
            }
    }
}
