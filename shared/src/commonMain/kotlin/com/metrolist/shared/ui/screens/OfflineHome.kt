package com.metrolist.shared.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.OfflineSongAvailability
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.home_offline_empty
import com.metrolist.shared.generated.resources.home_offline_mode_empty
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.BrowseItem
import com.metrolist.shared.model.BuiltinPlaylist
import com.metrolist.shared.model.EpisodeItem
import com.metrolist.shared.model.HomeSection
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.PodcastItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.playback.spreadShuffled
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.HiddenHomeItems
import com.metrolist.shared.settings.HomeContentFilter
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.storage.isAvailableCachedAudio
import com.metrolist.shared.utils.isDesktop
import com.metrolist.shared.viewmodels.HomeViewModel.HomeUiState
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.koin.mp.KoinPlatform

private const val OFFLINE_QUICK_PICKS = 40

/** Everything that opens and plays from storage. */
private data class OfflineItems(
    val songIds: Set<String>,
    val shuffledSongs: List<SongItem>,
    val albumIds: Set<String>,
    val artistIds: Set<String>,
    val playlistIds: Set<String>,
) {
    operator fun contains(item: YTItem): Boolean =
        when (item) {
            is SongItem -> item.isLocal || item.id in songIds

            is EpisodeItem -> item.id in songIds

            is AlbumItem -> item.id in albumIds

            is ArtistItem -> item.id in artistIds

            // Podcast episodes store their show as the album.
            is PodcastItem -> item.id in albumIds

            is PlaylistItem -> BuiltinPlaylist.fromId(item.id)?.opensOffline ?: (item.id.removePrefix("VL") in playlistIds)

            is BrowseItem -> false
        }
}

private val BuiltinPlaylist.opensOffline: Boolean
    get() =
        when (this) {
            BuiltinPlaylist.UPLOADED, BuiltinPlaylist.NEW_EPISODES, BuiltinPlaylist.SAVED_EPISODES -> false
            else -> true
        }

/** Limits Home to what plays from storage while offline mode blocks the internet. */
@Composable
fun HomeUiState.forOfflineMode(): HomeUiState {
    val blocked by PlaybackNetworkStateStore.blocked.collectAsState()
    if (!blocked) return this
    var items by remember { mutableStateOf<OfflineItems?>(null) }
    LaunchedEffect(Unit) {
        val koin = KoinPlatform.getKoin()
        val database = koin.get<MusicDatabase>()
        val availability = koin.getOrNull<OfflineSongAvailability>()
        val cachedIds =
            database
                .dao()
                .cachedAudio()
                .map { rows -> rows.filter(::isAvailableCachedAudio).mapTo(linkedSetOf()) { it.songId } }
        combine(cachedIds, availability?.changes ?: flowOf(Unit)) { ids, _ -> availability?.songIds() ?: ids }
            .distinctUntilChanged()
            // Checking the saved files reads the disk.
            .flowOn(Dispatchers.Default)
            .collectLatest { ids ->
                val saved = database.loadOfflineItems(ids)
                database.invalidationTracker.createFlow("playlist", "playlist_song_map").collectLatest {
                    items = saved.copy(playlistIds = database.offlinePlaylistIds(saved.songIds))
                }
            }
    }
    val offline = items ?: return HomeUiState(isRestoringCache = true)
    val blockedContentVersion by BlockedContent.version.collectAsState()
    val hiddenItems = Settings.shared.hiddenHomeItemsJson
    return remember(this, offline, blockedContentVersion, hiddenItems) { limitedTo(offline) }
}

/** Why Home is empty without an internet connection. */
@Composable
fun offlineHomeEmptyText(): String {
    val blocked by PlaybackNetworkStateStore.blocked.collectAsState()
    return stringResource(if (blocked) Res.string.home_offline_mode_empty else Res.string.home_offline_empty)
}

private suspend fun MusicDatabase.loadOfflineItems(ids: Set<String>): OfflineItems =
    withContext(Dispatchers.Default) {
        val songs = ids.chunked(500).flatMap { dao().getSongsByIds(it) }
        OfflineItems(
            songIds = songs.mapTo(hashSetOf()) { it.song.id },
            shuffledSongs =
                songs
                    .map { it.toSongItem() }
                    .filterNot { it.isPodcast }
                    .spreadShuffled(),
            albumIds = songs.mapNotNullTo(hashSetOf()) { it.song.albumId },
            artistIds = songs.flatMapTo(hashSetOf()) { song -> song.orderedArtists.map { it.id } },
            playlistIds = emptySet(),
        )
    }

private suspend fun MusicDatabase.offlinePlaylistIds(songIds: Set<String>): Set<String> =
    withContext(Dispatchers.Default) {
        val playlists = dao().allPlaylists().first()
        val offlineIds =
            dao()
                .playlistMembersByIds(playlists.map { it.id })
                .filter { it.songId in songIds }
                .mapTo(hashSetOf()) { it.playlistId }
        playlists
            .filter { it.id in offlineIds }
            .flatMapTo(hashSetOf()) { listOfNotNull(it.id, it.browseId).map { id -> id.removePrefix("VL") } }
    }

private fun HomeUiState.limitedTo(offline: OfflineItems): HomeUiState {
    fun List<HomeSection>.offline(): List<HomeSection> =
        map { section -> section.copy(items = section.items.filter { it in offline }, continuation = null) }
            .filter { it.items.isNotEmpty() }

    val savedQuickPicks = quickPicks.filter { it in offline }
    return copy(
        data = data?.offline(),
        discoverySections = discoverySections.offline(),
        sections = sections.offline(),
        chipFeeds = emptyList(),
        chips = listOfNotNull(selectedChip),
        continuation = null,
        trending = trending.filter { it in offline },
        albumCharts = albumCharts.filter { it in offline },
        quickPicks =
            if (isDesktop || selectedChip != null) {
                savedQuickPicks
            } else {
                val feedBlocks = BlockedContent.feedSnapshot()
                val hidden = HomeContentFilter(HiddenHomeItems.all())
                (
                    savedQuickPicks.asSequence() +
                        offline.shuffledSongs.asSequence().filterNot { feedBlocks.isBlocked(it) || hidden.hides(it) }
                ).distinctBy(SongItem::id)
                    .take(OFFLINE_QUICK_PICKS)
                    .toList()
            },
        speedDialItems = speedDialItems.filter { it in offline },
        newReleases = newReleases.filter { it in offline },
        keepListening = keepListening.filter { it in offline },
        forgottenFavorites = forgottenFavorites.filter { it in offline },
        communityPlaylist = communityPlaylist.filter { it in offline },
        moodsAndGenres = emptyList(),
        recentlyPlayed = recentlyPlayed.filter { it in offline },
        recapPlaylists = recapPlaylists.filter { it in offline },
        podcasts = podcasts.filter { it in offline },
        similarRecommendations =
            similarRecommendations
                .map { recommendation -> recommendation.copy(items = recommendation.items.filter { it in offline }) }
                .filter { it.items.isNotEmpty() },
    )
}
