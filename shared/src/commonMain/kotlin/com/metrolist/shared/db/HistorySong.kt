package com.metrolist.shared.db

import com.metrolist.shared.db.daos.DatabaseDao
import com.metrolist.shared.db.entities.ArtistEntity
import com.metrolist.shared.db.entities.EventWithSong
import com.metrolist.shared.db.entities.SongArtistMap
import com.metrolist.shared.db.entities.SongEntity
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.artworkExplicitness
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.model.isVideoSong
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private const val LEGACY_UNKNOWN_ARTIST_ID = "unknown"

internal fun EventWithSong.withHistoricalMetadata(): EventWithSong {
    val snapshot = snapshot ?: return this
    val names =
        snapshot.artistNamesJson?.let { Json.decodeFromString<List<String>>(it) }
            ?: listOf(snapshot.artists).filter(String::isNotBlank)
    val artists =
        names.map { name ->
            song.artists.firstOrNull { it.name == name }
                ?: ArtistEntity(id = "history-artist:$name", name = name, isLocal = true)
        }
    return copy(
        songs =
            listOf(
                song.copy(
                    song =
                        song.song.copy(
                            title = snapshot.title,
                            customTitle = null,
                            customArtist = null,
                            albumId = snapshot.albumId,
                            albumName = snapshot.album,
                            duration = snapshot.duration?.toInt() ?: -1,
                            thumbnailUrl = snapshot.thumbnailUrl,
                        ),
                    artists = artists,
                    artistMaps = artists.mapIndexed { index, artist -> SongArtistMap(event.songId, artist.id, index) },
                    albums = listOfNotNull(song.album?.takeIf { it.id == snapshot.albumId }),
                ),
            ),
    )
}

internal fun mergeHistorySong(
    existing: SongEntity?,
    played: SongItem,
): SongEntity {
    val canonicalTitle = played.canonicalTitle ?: played.title
    val base =
        existing ?: SongEntity(
            id = played.id,
            title = canonicalTitle,
            customTitle = played.customTitle,
            customArtist = played.customArtist,
        )
    return base.copy(
        title = base.title.ifBlank { canonicalTitle },
        duration = base.duration.takeIf { it > 0 } ?: played.duration?.toInt()?.takeIf { it > 0 } ?: -1,
        thumbnailUrl = base.thumbnailUrl?.takeIf { it.isNotBlank() } ?: played.thumbnail,
        albumId = played.podcastId ?: base.albumId ?: played.album?.id,
        albumName = base.albumName?.takeIf { it.isNotBlank() } ?: played.album?.name,
        explicit = base.explicit || played.isExplicit,
        explicitness = if (base.explicit || played.isExplicit) true else base.explicitness ?: played.artworkExplicitness,
        year = base.year ?: played.year,
        libraryAddToken = base.libraryAddToken ?: played.libraryAddToken,
        libraryRemoveToken = base.libraryRemoveToken ?: played.libraryRemoveToken,
        isLocal = base.isLocal || played.isLocal,
        isUploaded = base.isUploaded || played.isUploaded,
        isVideo = base.isVideo || played.isVideoSong,
        isEpisode = base.isEpisode || played.isPodcast,
        isUnavailable = played.isUnavailable,
        uploadEntityId = base.uploadEntityId ?: played.uploadEntityId,
    )
}

internal fun historyArtistId(
    songId: String,
    position: Int,
    artistId: String?,
): String = artistId?.takeIf { it.isNotBlank() } ?: "LH:$songId:$position"

internal fun resolveHistoryArtistId(
    songId: String,
    position: Int,
    incomingId: String?,
    incomingName: String,
    existingMaps: List<SongArtistMap>,
    existingArtists: Map<String, ArtistEntity>,
): String {
    incomingId?.takeIf { it.isNotBlank() }?.let { return it }
    val syntheticPrefix = "LH:$songId:"
    return existingMaps
        .filter { it.position == position && it.artistId != LEGACY_UNKNOWN_ARTIST_ID }
        .mapNotNull { existingArtists[it.artistId] }
        .filter { incomingName.isNotBlank() && it.name.trim().equals(incomingName.trim(), ignoreCase = true) }
        .minByOrNull { if (it.id.startsWith(syntheticPrefix)) 1 else 0 }
        ?.id ?: historyArtistId(songId, position, null)
}

internal fun obsoleteHistoryArtistMaps(
    songId: String,
    replacementIds: Set<String>,
    existingMaps: List<SongArtistMap>,
): List<SongArtistMap> {
    if (replacementIds.isEmpty()) return emptyList()
    val syntheticPrefix = "LH:$songId:"
    return existingMaps.filter { map ->
        map.artistId == LEGACY_UNKNOWN_ARTIST_ID ||
            (map.artistId.startsWith(syntheticPrefix) && map.artistId !in replacementIds)
    }
}

suspend fun MusicDatabase.updateHistoryEntry(
    id: Long,
    title: String,
    artists: String,
    album: String?,
) {
    if (dao().updateHistorySnapshot(id, title, artists, album, Json.encodeToString(listOf(artists.trim()).filter(String::isNotBlank))) ==
        0
    ) {
        dao().historySongId(id)?.let { updateHistorySong(it, title, artists, album) }
    }
}

suspend fun MusicDatabase.updateHistorySong(
    songId: String,
    title: String,
    artistName: String,
    albumName: String?,
) {
    withDatabaseTransaction {
        val dao = dao()
        val song = dao.getSongById(songId) ?: return@withDatabaseTransaction
        dao.update(song.song.copy(title = title, albumName = albumName))
        if (artistName.trim() == song.orderedArtists.joinToString(", ") { it.name }.trim()) return@withDatabaseTransaction
        song.artistMaps.forEach { dao.delete(it) }
        artistName.trim().takeIf(String::isNotEmpty)?.let { name ->
            val artistId = "LH:$songId"
            dao.upsert(ArtistEntity(id = artistId, name = name, isLocal = true))
            dao.upsert(SongArtistMap(songId = songId, artistId = artistId, position = 0))
        }
    }
}

suspend fun DatabaseDao.upsertHistorySong(song: SongItem) = upsertHistorySongs(listOf(song))

internal suspend fun DatabaseDao.upsertHistorySongs(songs: List<SongItem>) {
    val existing = getSongsByIds(songs.map { it.id })
    val songEntities = existing.associate { it.id to it.song }.toMutableMap()
    val songArtists = existing.associate { it.id to it.artistMaps.associateBy { map -> map.artistId }.toMutableMap() }.toMutableMap()
    val artistIds =
        buildSet {
            existing.forEach { song -> song.artists.forEach { add(it.id) } }
            songs.forEach { song ->
                (song.canonicalArtists ?: song.artists).forEachIndexed { index, artist ->
                    add(historyArtistId(song.id, index, artist.id))
                }
            }
        }
    val artists =
        artistIds
            .chunked(999)
            .flatMap { artistEntitiesByIds(it) }
            .associateBy { it.id }
            .toMutableMap()
    val updatedArtistIds = mutableSetOf<String>()
    for (song in songs) {
        songEntities[song.id] = mergeHistorySong(songEntities[song.id], song)
        val maps = songArtists.getOrPut(song.id) { mutableMapOf() }
        val existingMaps = maps.values.toList()
        val canonicalArtists = song.canonicalArtists ?: song.artists
        val resolvedArtistIds =
            canonicalArtists.mapIndexed { index, artist ->
                resolveHistoryArtistId(
                    songId = song.id,
                    position = index,
                    incomingId = artist.id,
                    incomingName = artist.name,
                    existingMaps = existingMaps,
                    existingArtists = artists,
                )
            }
        obsoleteHistoryArtistMaps(
            songId = song.id,
            replacementIds = resolvedArtistIds.toSet(),
            existingMaps = existingMaps,
        ).forEach { maps.remove(it.artistId) }
        canonicalArtists.forEachIndexed { artistIndex, artist ->
            val artistId = resolvedArtistIds[artistIndex]
            val stored = artists[artistId]
            artists[artistId] =
                stored?.copy(
                    name = artist.name.ifBlank { stored.name },
                    thumbnailUrl = artist.thumbnail ?: stored.thumbnailUrl,
                ) ?: ArtistEntity(
                    id = artistId,
                    name = artist.name,
                    thumbnailUrl = artist.thumbnail,
                    isLocal = artist.id.isNullOrBlank(),
                )
            updatedArtistIds += artistId
            maps[artistId] = SongArtistMap(songId = song.id, artistId = artistId, position = artistIndex)
        }
    }
    upsertSongEntities(songEntities.values.toList())
    upsertArtistEntities(updatedArtistIds.map(artists::getValue))
    existing.forEach { song ->
        song.artistMaps.filter { it.artistId !in songArtists.getValue(song.id) }.forEach { delete(it) }
    }
    upsertSongArtists(songArtists.values.flatMap { it.values })
}
