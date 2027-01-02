package com.metrolist.shared.db

import com.metrolist.shared.db.daos.DatabaseDao
import com.metrolist.shared.db.daos.matchesNormalizedQuery
import com.metrolist.shared.db.entities.ArtistEntity
import com.metrolist.shared.db.entities.KIND_DOWNLOAD
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.db.entities.Song
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.albums
import com.metrolist.shared.generated.resources.songs
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.ArtistPageResult
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.storage.isAvailableDownload
import com.metrolist.shared.utils.containsNormalized
import com.metrolist.shared.utils.normalizeForSearch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString

/** Keep the same newest-first order as the Downloads screen. */
suspend fun MusicDatabase.downloadedCollectionSongs(): List<SongItem> {
    val entries = dao().cachedAudioByKind(KIND_DOWNLOAD).first().filter(::isAvailableDownload)
    val stored = dao().getSongsByIds(entries.map { it.songId }).associateBy { it.id }
    return entries.map { it.toSongItem(stored[it.songId]) }
}

internal fun Song.isAvailableOffline(availableSongIds: Set<String>?): Boolean =
    song.isLocal || if (availableSongIds != null) id in availableSongIds else song.isDownloaded || song.isCached

private suspend fun DatabaseDao.unlinkedArtistSongs(nameKey: String): List<Song> =
    unlinkedArtists()
        .filter { artistNameKey(it.name) == nameKey }
        .map { it.id }
        .chunked(999)
        .flatMap { songsByArtistIds(it) }

/** The stored songs of an artist. Artists without a channel have no other page, so theirs lists songs that need a connection too. */
suspend fun MusicDatabase.loadOfflineArtist(
    artistId: String,
    availableSongIds: Set<String>? = null,
): ArtistPageResult? {
    val dao = dao()
    val artist = dao.getArtistById(artistId) ?: return null
    val name = artistNameKey(artist.name)
    val isUnlinked = ArtistEntity.isUnlinkedId(artistId)
    // The library adds credits without a channel to the only linked artist with their name, so its page needs them too.
    val includesUnlinked =
        isUnlinked ||
            dao.librarySongArtists().none {
                it.artist.id != artistId && !ArtistEntity.isUnlinkedId(it.artist.id) && artistNameKey(it.artist.name) == name
            }
    val linkedSongs = if (isUnlinked) emptyList() else dao.storedArtistSongs(artistId).first()
    val unlinkedSongs = if (includesUnlinked) dao.unlinkedArtistSongs(name) else emptyList()
    val songs = (linkedSongs + unlinkedSongs).distinctBy { it.id }.filter { isUnlinked || it.isAvailableOffline(availableSongIds) }
    if (songs.isEmpty()) return null
    val albums =
        songs
            .mapNotNull { it.song.albumId }
            .distinct()
            .mapNotNull { loadOfflineAlbumHeader(it, availableSongIds) }
    return ArtistPageResult(
        buildMap {
            put(
                "header",
                listOf(
                    ArtistItem(
                        artistId,
                        artist.name,
                        artist.thumbnailUrl,
                        channelId = artist.channelId,
                        isSubscribed =
                            artist.bookmarkedAt != null,
                    ),
                ),
            )
            put(getString(Res.string.songs), songs.map { it.toSongItem() })
            if (albums.isNotEmpty()) put(getString(Res.string.albums), albums)
        },
    )
}

/** The stored songs that play offline. [fallBackToAllSongs] returns every stored song when none of them does. */
suspend fun MusicDatabase.loadOfflinePlaylist(
    playlistId: String,
    availableSongIds: Set<String>? = null,
    fallBackToAllSongs: Boolean = false,
): Map<String, List<YTItem>>? {
    refreshHistoryPlaylist(playlistId)
    val dao = dao()
    val playlist = dao.findPlaylistEntity(playlistId) ?: dao.findPlaylistEntity(playlistId.removePrefix("VL")) ?: return null
    val storedSongs = dao.playlistSongs(playlist.id).first().map { it.song }
    val songs =
        storedSongs
            .filter { it.isAvailableOffline(availableSongIds) }
            .ifEmpty { if (fallBackToAllSongs) storedSongs else emptyList() }
    if (songs.isEmpty()) return null
    return mapOf(
        "header" to listOf(playlist.toOfflinePlaylistHeader(playlistId)),
        getString(Res.string.songs) to songs.map { it.toSongItem() },
    )
}

private fun PlaylistEntity.toOfflinePlaylistHeader(playlistId: String): PlaylistItem =
    PlaylistItem(
        playlistId,
        name,
        thumbnailUrl,
        isEditable = isEditable,
        isLocal = isLocal,
    )

suspend fun MusicDatabase.searchOfflineMedia(
    query: String,
    availableSongIds: Set<String>? = null,
): List<YTItem> {
    val normalized = query.trim().normalizeForSearch()
    if (normalized.isEmpty()) return emptyList()
    return withContext(Dispatchers.Default) {
        val dao = dao()
        val candidateRows =
            if (availableSongIds != null) {
                (dao.localSongSearchRows() + dao.songSearchRowsByIds(availableSongIds.toList())).distinctBy { it.id }
            } else {
                dao.offlineSongSearchRows()
            }
        val matchedIds = candidateRows.filter { it.matchesNormalizedQuery(normalized) }.map { it.id }
        val songs =
            if (matchedIds.isEmpty()) {
                emptyList()
            } else {
                val byId = dao.getSongsByIds(matchedIds).associateBy { it.id }
                matchedIds.mapNotNull { byId[it] }
            }
        val albums =
            songs
                .mapNotNull { it.song.albumId }
                .distinct()
                .mapNotNull { loadOfflineAlbumHeader(it, availableSongIds) }
                .filter {
                    it.title.containsNormalized(normalized) ||
                        it.artists.any { artist -> artist.name.containsNormalized(normalized) }
                }
        val artists =
            songs
                .flatMap { it.orderedArtists }
                .distinctBy { it.id }
                .filter { it.name.containsNormalized(normalized) }
                .map { ArtistItem(it.id, it.name, it.thumbnailUrl, channelId = it.channelId, isSubscribed = it.bookmarkedAt != null) }
        val playlists =
            dao
                .allPlaylists()
                .first()
                .filter { it.name.containsNormalized(normalized) }
                .filter { playlist ->
                    dao.playlistSongs(playlist.id).first().any { it.song.isAvailableOffline(availableSongIds) }
                }.map { it.toOfflinePlaylistHeader(it.browseId ?: it.id) }
        songs.map { it.toSongItem() } + albums + artists + playlists
    }
}
