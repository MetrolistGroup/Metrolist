@file:Suppress("FunctionName")

package com.metrolist.shared.ui.mobile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.shared.api.lastfm.LastFmHistoryCache
import com.metrolist.shared.db.HistoryStatisticsSnapshot
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.historyChanges
import com.metrolist.shared.db.historySong
import com.metrolist.shared.db.historyStatisticsSnapshot
import com.metrolist.shared.db.isPlayable
import com.metrolist.shared.db.mobileHistoryStatisticsSnapshot
import com.metrolist.shared.db.rankedByListeningTime
import com.metrolist.shared.db.statisticsSongs
import com.metrolist.shared.db.syncYouTubeHistory
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.share
import com.metrolist.shared.generated.resources.statistics_load_failed
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.ui.playback.PlaybackController
import com.metrolist.shared.ui.screens.StatisticsItem
import com.metrolist.shared.ui.screens.StatisticsPeriod
import com.metrolist.shared.ui.screens.StatisticsScreen
import com.metrolist.shared.ui.screens.StatisticsUiState
import com.metrolist.shared.ui.screens.statisticsPlayCountDuration
import com.metrolist.shared.ui.statistics.StatisticsArtistPhotos
import com.metrolist.shared.ui.statistics.StatisticsDateRange
import com.metrolist.shared.ui.statistics.StatisticsPeriodMode
import com.metrolist.shared.ui.statistics.epochRange
import com.metrolist.shared.ui.statistics.statisticsMediaItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun MobileStatisticsScreen(
    database: MusicDatabase,
    playbackController: PlaybackController,
    onBack: () -> Unit,
    onExport: suspend (ImageBitmap) -> Boolean,
    onItemMenu: (YTItem) -> Unit,
    onError: (String) -> Unit,
    onBrowse: (MobileBrowseDestination) -> Unit,
    onAlbumClick: (String, String) -> Unit = { id, title -> onBrowse(MobileBrowseDestination(id, null, title)) },
    onArtistClick: (String, String) -> Unit = { id, name -> onBrowse(MobileBrowseDestination(id, null, name)) },
    modifier: Modifier = Modifier,
    bottomContentPadding: Dp = 0.dp,
    onOpenWrapped: () -> Unit,
) {
    val loadFailedMessage = stringResource(Res.string.statistics_load_failed)
    val scope = rememberCoroutineScope()
    var menuJob by remember { mutableStateOf<Job?>(null) }
    var playbackJob by remember { mutableStateOf<Job?>(null) }
    var mode by remember { mutableStateOf(StatisticsPeriodMode.CONTINUOUS) }
    var period by remember { mutableStateOf(StatisticsPeriod.WEEK) }
    var dateRange by remember { mutableStateOf<StatisticsDateRange?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var snapshot by remember(database) { mutableStateOf<HistoryStatisticsSnapshot?>(null) }
    var isLoading by remember(database) { mutableStateOf(true) }
    var loadFailed by remember(database) { mutableStateOf(false) }
    LaunchedEffect(database, refreshKey) {
        try {
            database.syncYouTubeHistory(force = refreshKey != 0)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Keep the local statistics available when YouTube is unreachable.
        }
    }
    LaunchedEffect(database, period, mode, dateRange, refreshKey, LastFmHistoryCache.connectedUser) {
        database.historyChanges().collectLatest {
            isLoading = true
            loadFailed = false
            try {
                val range = period.epochRange(dateRange, mode = mode)
                snapshot = database.mobileHistoryStatisticsSnapshot(range.first, range.second)
                isLoading = false
                // Last.fm can take a while for long periods, so local numbers show first.
                val lastFm = LastFmHistoryCache.listens(range.first, range.second)
                if (lastFm.isNotEmpty()) {
                    val merged = database.historyStatisticsSnapshot(range.first, range.second, catalogArtistIds = true, lastFm = lastFm)
                    // Keep the mobile ranking basis (listening time).
                    snapshot =
                        merged.copy(
                            songs = merged.songs.rankedByListeningTime(),
                            artists = merged.artists.rankedByListeningTime(),
                            albums = merged.albums.rankedByListeningTime(),
                        )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                loadFailed = true
            } finally {
                isLoading = false
            }
        }
    }
    val topSongs = snapshot?.songs.orEmpty()
    val artistPhotos = remember { StatisticsArtistPhotos() }
    val topArtists = artistPhotos.applyTo(snapshot?.artists.orEmpty())
    val topAlbums = snapshot?.albums.orEmpty()

    StatisticsScreen(
        onOpenWrapped = onOpenWrapped,
        exportLabel = stringResource(Res.string.share),
        onExport = onExport,
        state =
            StatisticsUiState(
                period = period,
                mode = mode,
                dateRange = dateRange,
                isLoading = isLoading,
                hasLoaded = snapshot != null,
                errorMessage = if (loadFailed) stringResource(Res.string.statistics_load_failed) else null,
                totalPlays = snapshot?.totals?.playCount ?: 0,
                totalTimeMs = snapshot?.totals?.playTimeMs ?: 0L,
                artistCount = snapshot?.artists?.size ?: 0,
                albumCount = topAlbums.size,
                dailyStats = snapshot?.daily.orEmpty().associate { it.bucket to it.playCount },
                hourlyStats = snapshot?.hourly.orEmpty().associate { it.bucket.toInt() to it.playCount },
                tracks =
                    topSongs.mapIndexed { index, song ->
                        val count = song.playCount
                        StatisticsItem(
                            id = "track:${song.songId}",
                            title = song.title,
                            rankedTitle = "${index + 1}. ${song.title}",
                            subtitle = statisticsPlayCountDuration(count, song.playTimeMs),
                            thumbnailUrl = song.thumbnailUrl,
                            isClickable = song.isPlayable,
                        )
                    },
                albums =
                    topAlbums.mapIndexed { index, album ->
                        val count = album.playCount
                        StatisticsItem(
                            id = "album:$index",
                            album = album,
                            isClickable = album.id != null,
                            title = album.name,
                            rankedTitle = "${index + 1}. ${album.name}",
                            subtitle = statisticsPlayCountDuration(count, album.playTimeMs),
                            thumbnailUrl = album.thumbnailUrl,
                        )
                    },
                artists =
                    topArtists.mapIndexed { index, artist ->
                        val count = artist.playCount
                        StatisticsItem(
                            id = "artist:$index:${artist.rankingKey}",
                            isClickable = artist.id != null,
                            title = artist.name,
                            rankedTitle = "${index + 1}. ${artist.name}",
                            subtitle = statisticsPlayCountDuration(count, artist.playTimeMs),
                            thumbnailUrl = artist.thumbnailUrl,
                            circularArtwork = true,
                        )
                    },
            ),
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
                        val songs = database.statisticsSongs(ranking)
                        if (shuffle) playbackController.shuffleQueue(songs) else playbackController.playQueue(songs)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        onError(loadFailedMessage)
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
                    val id = item.id.removePrefix("track:")
                    playbackJob?.cancel()
                    playbackJob =
                        scope.launch {
                            try {
                                val song =
                                    snapshot?.songItems?.firstOrNull { it.id == id }
                                        ?: topSongs.firstOrNull { it.songId == id }?.let { database.historySong(it.lastEventId) }
                                song?.let(playbackController::play)
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                                onError(loadFailedMessage)
                            }
                        }
                }

                item.id.startsWith("album:") -> {
                    topAlbums.getOrNull(item.id.removePrefix("album:").toInt())?.let { album ->
                        album.id?.let { onAlbumClick(it, album.name) }
                    }
                }

                item.id.startsWith("artist:") -> {
                    topArtists.getOrNull(item.artistIndex())?.let { artist ->
                        artist.id?.let { onArtistClick(it, artist.name) }
                    }
                }
            }
        },
        onItemMenu = menu@{ item ->
            if (item.id.startsWith("track:") && !item.isClickable) return@menu
            menuJob?.cancel()
            menuJob =
                scope.launch {
                    try {
                        val mediaItem =
                            when {
                                item.id.startsWith("track:") -> {
                                    val id = item.id.removePrefix("track:")
                                    snapshot?.songItems?.firstOrNull { it.id == id }
                                        ?: topSongs.firstOrNull { it.songId == id }?.let { database.historySong(it.lastEventId) }
                                }

                                item.id.startsWith(
                                    "album:",
                                ) -> {
                                    topAlbums.getOrNull(item.id.removePrefix("album:").toInt())?.statisticsMediaItem()
                                }

                                else -> {
                                    topArtists.getOrNull(item.artistIndex())?.statisticsMediaItem()
                                }
                            }
                        if (mediaItem != null) onItemMenu(mediaItem) else onError(loadFailedMessage)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        onError(loadFailedMessage)
                    }
                }
        },
        onPlayItem = { item ->
            val id = item.id.removePrefix("track:")
            snapshot
                ?.songItems
                ?.firstOrNull { it.id == id }
                ?.let(playbackController::play)
        },
        onNavigateBack = onBack,
        onArtistVisible = { item -> topArtists.getOrNull(item.artistIndex())?.let { artistPhotos.load(it) } },
        artistLookupGeneration = refreshKey,
        bottomContentPadding = bottomContentPadding,
        modifier = modifier,
    )
}

private fun StatisticsItem.artistIndex(): Int = id.removePrefix("artist:").substringBefore(':').toInt()
