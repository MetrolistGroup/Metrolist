package com.metrolist.shared.ui.statistics

import com.metrolist.shared.db.HistoryAlbumStatistic
import com.metrolist.shared.db.HistoryArtistStatistic
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.state.GlobalYouTubeRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext

fun List<AlbumItem>.matchingStatisticsAlbum(
    name: String,
    artists: String,
): AlbumItem? =
    distinctBy(AlbumItem::id).singleOrNull { candidate ->
        candidate.title.trim().equals(name.trim(), ignoreCase = true) &&
            candidate.artists
                .joinToString(", ") { it.name }
                .trim()
                .equals(artists.trim(), ignoreCase = true)
    }

suspend fun HistoryAlbumStatistic.statisticsMediaItem(): AlbumItem? {
    val repository = GlobalYouTubeRepository.instance
    id?.let { return repository.getAlbum(it)?.album }
    return repository.search("$name $artists".trim()).filterIsInstance<AlbumItem>().matchingStatisticsAlbum(name, artists)
}

internal suspend fun statisticsAlbumSongs(albums: List<HistoryAlbumStatistic>): List<SongItem> =
    withContext(Dispatchers.Default) {
        // Limit concurrent album requests while keeping both album rank and track order.
        albums.chunked(4).flatMap { batch ->
            batch.map { async { it.playableSongs() } }.awaitAll().flatten()
        }
    }

private suspend fun HistoryAlbumStatistic.playableSongs(): List<SongItem> {
    return try {
        val albumId = id ?: statisticsMediaItem()?.id ?: return emptyList()
        val songs =
            GlobalYouTubeRepository.instance
                .getAlbum(albumId)
                ?.songs
                .orEmpty()
        songs.filterNot { it.isUnavailable }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        emptyList()
    }
}

suspend fun HistoryArtistStatistic.statisticsMediaItem(): ArtistItem? = id?.let { ArtistItem(it, name, thumbnailUrl) } ?: findArtist()

suspend fun HistoryArtistStatistic.findArtist(allowOfflineFallback: Boolean = true): ArtistItem? =
    GlobalYouTubeRepository.instance
        .searchFiltered(name, SearchFilter.ARTIST, allowOfflineFallback = allowOfflineFallback)
        .items
        .filterIsInstance<ArtistItem>()
        .firstOrNull { if (id != null) it.id == id else it.title.equals(name, ignoreCase = true) }
