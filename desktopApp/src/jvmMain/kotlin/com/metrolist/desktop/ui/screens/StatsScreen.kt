/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.metrolist.desktop.history.HistoryRepository
import com.metrolist.desktop.state.app.AppState
import com.metrolist.desktop.state.content.ArtistState
import com.metrolist.desktop.state.content.PlaylistAlbumState
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.desktop.ui.components.AlbumContextMenu
import com.metrolist.desktop.ui.components.ArtistContextMenu
import com.metrolist.desktop.ui.components.SongContextMenu
import com.metrolist.desktop.ui.layouts.LayoutUtils
import com.metrolist.desktop.utils.saveImage
import com.metrolist.shared.api.lastfm.LastFmHistoryCache
import com.metrolist.shared.api.lastfm.LastFmListen
import com.metrolist.shared.db.HistoryAlbumStatistic
import com.metrolist.shared.db.HistoryArtistStatistic
import com.metrolist.shared.db.HistoryStatGroup
import com.metrolist.shared.db.HistoryStatisticsSnapshot
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.historyChanges
import com.metrolist.shared.db.isPlayable
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.statistics_load_failed
import com.metrolist.shared.generated.resources.statistics_save_image
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.ui.menu.cursorContextMenu
import com.metrolist.shared.ui.menu.rememberCursorContextMenuState
import com.metrolist.shared.ui.playback.LocalPlaybackController
import com.metrolist.shared.ui.screens.StatisticsItem
import com.metrolist.shared.ui.screens.StatisticsPeriod
import com.metrolist.shared.ui.screens.StatisticsScreen
import com.metrolist.shared.ui.screens.StatisticsUiState
import com.metrolist.shared.ui.screens.statisticsPlayCountDuration
import com.metrolist.shared.ui.statistics.StatisticsDateRange
import com.metrolist.shared.ui.statistics.StatisticsPeriodMode
import com.metrolist.shared.ui.statistics.epochRange
import com.metrolist.shared.ui.statistics.matchingStatisticsAlbum
import com.metrolist.shared.ui.statistics.statisticsMediaItem
import com.metrolist.shared.ui.wrapped.WrappedScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

@Composable
fun StatsScreen() {
    val exportLabel = stringResource(Res.string.statistics_save_image)
    val loadFailedMessage = stringResource(Res.string.statistics_load_failed)
    val songMenu = rememberCursorContextMenuState()
    var menuItem by remember { mutableStateOf<YTItem?>(null) }
    val scope = rememberCoroutineScope()
    var menuJob by remember { mutableStateOf<Job?>(null) }
    var playbackJob by remember { mutableStateOf<Job?>(null) }
    var mode by remember { mutableStateOf(StatisticsPeriodMode.CONTINUOUS) }
    var period by remember { mutableStateOf(StatisticsPeriod.WEEK) }
    var dateRange by remember { mutableStateOf<StatisticsDateRange?>(null) }
    var refreshKey by remember { mutableStateOf(0) }
    var artistLookupGeneration by remember { mutableIntStateOf(0) }
    var songItems by remember { mutableStateOf<Map<String, SongItem>>(emptyMap()) }
    var topSongs by remember { mutableStateOf<List<HistoryStatGroup>>(emptyList()) }
    var topArtists by remember { mutableStateOf<List<HistoryArtistStatistic>>(emptyList()) }
    var topAlbums by remember { mutableStateOf<List<HistoryAlbumStatistic>>(emptyList()) }
    var totalScrobbles by remember { mutableStateOf(0) }
    var artistCount by remember { mutableStateOf(0) }
    var albumCount by remember { mutableStateOf(0) }
    var totalTimeMs by remember { mutableStateOf(0L) }
    var dailyStats by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var hourlyStats by remember { mutableStateOf<Map<Int, Int>>(emptyMap()) }
    var isLoading by remember { mutableStateOf(true) }
    var hasLoaded by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    val artistThumbnails = remember { mutableStateMapOf<String, String?>() }
    val artistIds = remember { mutableStateMapOf<String, String>() }
    var artistFallbacks by remember { mutableStateOf<Map<String, String?>>(emptyMap()) }
    var showWrapped by rememberSaveable { mutableStateOf(false) }
    val database = koinInject<MusicDatabase>()
    if (showWrapped) {
        WrappedScreen(
            database = database,
            playbackController = LocalPlaybackController.current,
            onBack = { showWrapped = false },
            onExport = { saveImage(it, exportLabel, "metrolist-wrapped.png") },
            exportLabel = exportLabel,
            desktopLayout = true,
            refreshKey = LayoutUtils.contentRefreshKey,
        )
        return
    }

    val initialRefresh = remember { refreshKey to LayoutUtils.contentRefreshKey }
    LaunchedEffect(refreshKey, LayoutUtils.contentRefreshKey) {
        val force = (refreshKey to LayoutUtils.contentRefreshKey) != initialRefresh
        try {
            withContext(Dispatchers.IO) { HistoryRepository.syncFromYouTubeHistory(force) }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Keep the local statistics available when YouTube is unreachable.
        }
    }

    LaunchedEffect(period, mode, dateRange, refreshKey, LayoutUtils.contentRefreshKey) {
        isLoading = true
        loadFailed = false
        artistLookupGeneration++
        artistThumbnails.clear()
        artistIds.clear()
        var refreshArtistLookups = false
        try {
            fun show(snapshot: HistoryStatisticsSnapshot) {
                val songs = snapshot.songs
                val artists = snapshot.artists
                val albums = snapshot.albums
                val totals = snapshot.totals
                topSongs = songs
                songItems = snapshot.songItems.associateBy { it.id }
                topArtists = artists
                artistFallbacks =
                    topArtists.associate { artist ->
                        artist.name to snapshot.songs.firstOrNull { it.artists.contains(artist.name) }?.thumbnailUrl
                    }
                topAlbums = albums
                artistCount = artists.size
                albumCount = albums.size
                totalScrobbles = totals.playCount
                totalTimeMs = totals.playTimeMs
                dailyStats = snapshot.daily.associate { it.bucket to it.playCount }
                hourlyStats = snapshot.hourly.associate { it.bucket.toInt() to it.playCount }
                hasLoaded = true
                isLoading = false
                artistLookupGeneration++
            }

            // Keep filtering local history while Last.fm loads the selected period.
            val lastFm =
                flow {
                    emit(emptyList<LastFmListen>())
                    val (sinceMs, untilMs) = period.epochRange(dateRange, mode = mode)
                    val listens = LastFmHistoryCache.listens(sinceMs, untilMs)
                    if (listens.isNotEmpty()) emit(listens)
                }
            combine(lastFm, database.historyChanges(includeSongMetadata = false)) { listens, _ -> listens }.collectLatest { listens ->
                val (sinceMs, untilMs) = period.epochRange(dateRange, mode = mode)
                val snapshot =
                    withContext(Dispatchers.IO) {
                        HistoryRepository.getStatisticsSnapshot(sinceMs, untilMs, listens.filter { it.timestampMs in sinceMs..untilMs })
                    }
                show(snapshot)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            loadFailed = true
            refreshArtistLookups = true
        } finally {
            isLoading = false
            if (refreshArtistLookups) artistLookupGeneration++
        }
    }

    when (val item = menuItem) {
        is SongItem -> {
            SongContextMenu(song = item, expanded = songMenu.expanded, offset = songMenu.offset, onDismiss = songMenu::dismiss)
        }

        is AlbumItem -> {
            AlbumContextMenu(
                album = item,
                expanded = songMenu.expanded,
                offset = songMenu.offset,
                onDismiss = songMenu::dismiss,
            )
        }

        is ArtistItem -> {
            ArtistContextMenu(
                artist = item,
                expanded = songMenu.expanded,
                offset = songMenu.offset,
                onDismiss = songMenu::dismiss,
            )
        }

        else -> {
        }
    }
    StatisticsScreen(
        onOpenWrapped = { showWrapped = true },
        exportLabel = exportLabel,
        onExport = { saveImage(it, exportLabel, "metrolist-statistics.png") },
        modifier = Modifier.cursorContextMenu(songMenu, openOnSecondaryClick = false),
        artistLookupGeneration = artistLookupGeneration,
        state =
            StatisticsUiState(
                period = period,
                mode = mode,
                dateRange = dateRange,
                totalPlays = totalScrobbles,
                totalTimeMs = totalTimeMs,
                artistCount = artistCount,
                albumCount = albumCount,
                dailyStats = dailyStats,
                hourlyStats = hourlyStats,
                tracks =
                    topSongs.mapIndexed { index, item ->
                        StatisticsItem(
                            id = "track:${item.songId}",
                            title = item.title,
                            rankedTitle = "${index + 1}. ${item.title}",
                            subtitle = statisticsPlayCountDuration(item.playCount, item.playTimeMs),
                            thumbnailUrl = item.thumbnailUrl,
                            isClickable = item.isPlayable,
                        )
                    },
                albums =
                    topAlbums.mapIndexed { index, item ->
                        StatisticsItem(
                            id = "album:$index:${item.name}",
                            album = item,
                            title = item.name,
                            rankedTitle = "${index + 1}. ${item.name}",
                            subtitle = statisticsPlayCountDuration(item.playCount, item.playTimeMs),
                            thumbnailUrl = item.thumbnailUrl,
                        )
                    },
                artists =
                    topArtists.mapIndexed { index, item ->
                        val itemId = statisticsArtistItemId(index, item.name, item.id)
                        StatisticsItem(
                            id = itemId,
                            title = item.name,
                            rankedTitle = "${index + 1}. ${item.name}",
                            subtitle = statisticsPlayCountDuration(item.playCount, item.playTimeMs),
                            thumbnailUrl =
                                artistThumbnails[itemId] ?: item.thumbnailUrl ?: artistFallbacks[item.name],
                            circularArtwork = true,
                        )
                    },
                isLoading = isLoading,
                hasLoaded = hasLoaded,
                errorMessage = if (loadFailed) stringResource(Res.string.statistics_load_failed) else null,
            ),
        onArtistVisible = { item ->
            if (isLoading) return@StatisticsScreen
            val lookupGeneration = artistLookupGeneration
            val artistName = item.title
            val statistic = statisticsArtistStatistic(item.id, topArtists)
            val statisticId = statistic?.id
            if (!artistThumbnails.containsKey(item.id)) {
                val match =
                    withContext(Dispatchers.IO) {
                        try {
                            GlobalYouTubeRepository.instance
                                .searchFiltered(artistName, SearchFilter.ARTIST)
                                .items
                                .filterIsInstance<ArtistItem>()
                                .firstOrNull { artist ->
                                    if (statisticId != null) {
                                        artist.id == statisticId
                                    } else {
                                        artist.title.equals(artistName, ignoreCase = true)
                                    }
                                }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            null
                        }
                    }
                if (lookupGeneration == artistLookupGeneration && statisticsArtistStatistic(item.id, topArtists) == statistic) {
                    artistThumbnails[item.id] = match?.thumbnail
                    statisticId?.let { artistIds[item.id] = it } ?: match?.let { artistIds[item.id] = it.id }
                }
            }
        },
        onItemMenu = menu@{ item ->
            if (item.id.startsWith("track:") && !item.isClickable) return@menu
            menuJob?.cancel()
            menuJob =
                scope.launch {
                    try {
                        menuItem =
                            when {
                                item.id.startsWith("track:") -> {
                                    songItems[item.id.removePrefix("track:")]
                                        ?: HistoryRepository
                                            .getStatisticsSongs(
                                                topSongs.filter {
                                                    it.songId ==
                                                        item.id.removePrefix("track:")
                                                },
                                            ).firstOrNull()
                                }

                                item.id.startsWith(
                                    "album:",
                                ) -> {
                                    topAlbums
                                        .getOrNull(
                                            item.id
                                                .removePrefix("album:")
                                                .substringBefore(':')
                                                .toInt(),
                                        )?.statisticsMediaItem()
                                }

                                else -> {
                                    statisticsArtistStatistic(item.id, topArtists)?.statisticsMediaItem()
                                }
                            }
                        if (menuItem != null) songMenu.open() else AppState.snackbarHostState.showSnackbar(loadFailedMessage)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        menuItem = null
                        AppState.snackbarHostState.showSnackbar(loadFailedMessage)
                    }
                }
        },
        onModeSelected = {
            if (mode != it || dateRange != null) {
                isLoading = true
                mode = it
                dateRange = null
            }
        },
        onPlayTracks = { shuffle ->
            playbackJob?.cancel()
            val ranking = topSongs
            playbackJob =
                scope.launch {
                    try {
                        val songs = HistoryRepository.getStatisticsSongs(ranking)
                        if (shuffle) PlayerState.shuffleQueue(songs) else songs.firstOrNull()?.let { PlayerState.playTrack(it, songs) }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        AppState.snackbarHostState.showSnackbar(loadFailedMessage)
                    }
                }
        },
        onPeriodSelected = {
            if (period != it || dateRange != null) {
                isLoading = true
                period = it
                dateRange = null
            }
        },
        onDateRangeSelected = {
            if (dateRange != it) {
                isLoading = true
                dateRange = it
            }
        },
        onRefresh = { refreshKey++ },
        onItemClick = { item ->
            when {
                item.id.startsWith("track:") -> {
                    item.id.removePrefix("track:").let(PlayerState::playFromId)
                }

                item.id.startsWith("album:") -> {
                    val index =
                        item.id
                            .removePrefix("album:")
                            .substringBefore(':')
                            .toIntOrNull()
                    val album = index?.let(topAlbums::getOrNull) ?: return@StatisticsScreen
                    album.id?.let {
                        PlaylistAlbumState.fetchAlbumData(it)
                        return@StatisticsScreen
                    }
                    val query = "${album.name} ${album.artists}".trim()
                    AppState.scope.launch {
                        val foundId =
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    GlobalYouTubeRepository.instance
                                        .search(query)
                                        .filterIsInstance<AlbumItem>()
                                        .matchingStatisticsAlbum(album.name, album.artists)
                                        ?.id
                                }.getOrNull()
                            }
                        if (foundId != null) {
                            PlaylistAlbumState.fetchAlbumData(foundId)
                        }
                    }
                }

                item.id.startsWith("artist:") -> {
                    val artistName = item.title
                    val artistStatistic = statisticsArtistStatistic(item.id, topArtists)
                    val cachedId = statisticsArtistProfileId(artistStatistic, artistIds[item.id])
                    if (cachedId != null) {
                        ArtistState.fetchArtistData(cachedId)
                    } else {
                        AppState.scope.launch {
                            val foundId =
                                withContext(Dispatchers.IO) {
                                    runCatching {
                                        val filtered =
                                            GlobalYouTubeRepository.instance
                                                .searchFiltered(artistName, SearchFilter.ARTIST)
                                                .items
                                                .filterIsInstance<ArtistItem>()
                                        (
                                            filtered.firstOrNull { it.title.equals(artistName, ignoreCase = true) }
                                                ?: filtered.firstOrNull()
                                        )?.id
                                            ?: GlobalYouTubeRepository.instance
                                                .search(artistName)
                                                .filterIsInstance<ArtistItem>()
                                                .firstOrNull()
                                                ?.id
                                    }.getOrNull()
                                }
                            if (foundId != null) {
                                artistIds[item.id] = foundId
                                ArtistState.fetchArtistData(foundId)
                            }
                        }
                    }
                }
            }
        },
        onPlayItem = { item ->
            if (item.id.startsWith("track:")) {
                item.id.removePrefix("track:").let(PlayerState::playFromId)
            }
        },
    )
}
