package com.metrolist.shared.db

import com.metrolist.shared.db.entities.Album
import com.metrolist.shared.db.entities.Song
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.AlbumPage
import com.metrolist.shared.model.ArtistTiny
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

suspend fun MusicDatabase.loadOfflineAlbum(
    albumId: String,
    availableSongIds: Set<String>? = null,
    requireComplete: Boolean = false,
): AlbumPage? = loadStoredAlbum(albumId, availableSongIds, requireComplete, offlineOnly = true)

suspend fun MusicDatabase.loadCachedAlbum(albumId: String): AlbumPage? =
    loadStoredAlbum(albumId, availableSongIds = null, requireComplete = true, offlineOnly = false)

private suspend fun MusicDatabase.loadStoredAlbum(
    albumId: String,
    availableSongIds: Set<String>?,
    requireComplete: Boolean,
    offlineOnly: Boolean,
): AlbumPage? {
    val dao = dao()
    val stored = dao.album(albumId).first()
    val storedSongs = dao.storedAlbumSongs(albumId).first()
    val songs = if (offlineOnly) storedSongs.filter { it.isAvailableOffline(availableSongIds) } else storedSongs
    // Partial saves merge pages, so only a save that finished pagination proves the track list; null otherVersions predates header caching.
    if (requireComplete &&
        (
            stored?.album?.tracksComplete != true ||
                stored.album.otherVersions == null ||
                songs.size != storedSongs.size ||
                songs.size != stored.album.songCount
        )
    ) {
        return null
    }
    val album = offlineAlbumHeader(albumId, stored, songs) ?: return null
    val trackNumbers =
        buildMap<String, Int>(storedSongs.size) {
            dao.albumSongMaps(albumId).forEach { map ->
                if (map.index >= 0) put(map.songId, map.index + 1)
            }
            var nextTrackNumber = (values.maxOrNull() ?: 0) + 1
            storedSongs.forEach { song ->
                if (song.id !in this) put(song.id, nextTrackNumber++)
            }
        }
    return AlbumPage(
        album = album,
        songs = songs.map { it.toSongItem().copy(trackNumber = trackNumbers[it.id]) },
        otherVersions = stored?.album?.otherVersions.orEmpty(),
        description = stored?.album?.description,
    )
}

internal suspend fun MusicDatabase.loadOfflineAlbumHeader(
    albumId: String,
    availableSongIds: Set<String>?,
): AlbumItem? =
    withContext(Dispatchers.Default) {
        val dao = dao()
        val stored = dao.album(albumId).first()
        val songs = dao.storedAlbumSongs(albumId).first().filter { it.isAvailableOffline(availableSongIds) }
        offlineAlbumHeader(albumId, stored, songs)
    }

private fun offlineAlbumHeader(
    albumId: String,
    stored: Album?,
    songs: List<Song>,
): AlbumItem? {
    val firstSong = songs.firstOrNull() ?: return null
    val album = stored?.album
    val title =
        album?.title
            ?: songs.firstNotNullOfOrNull { it.song.albumName?.takeIf(String::isNotBlank) }
            ?: firstSong.song.albumName
            ?: return null
    return AlbumItem(
        id = albumId,
        title = title,
        thumbnail = album?.thumbnailUrl ?: firstSong.song.thumbnailUrl,
        artists =
            (stored?.artists?.takeIf { it.isNotEmpty() } ?: firstSong.orderedArtists).map {
                ArtistTiny(
                    it.id,
                    it.name,
                    it.thumbnailUrl,
                )
            },
        year = album?.year?.toString(),
        playlistId = album?.playlistId,
        isExplicit = album?.explicit ?: songs.any { it.song.explicit },
        songCount = album?.songCount?.takeIf { it > 0 },
        duration = album?.duration?.takeIf { it > 0 }?.toLong(),
    )
}
