package com.metrolist.shared.model

import com.metrolist.shared.api.musicvideo.MusicVideoResolver
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.daos.SongCustomMetadata
import com.metrolist.shared.db.storeSongArtists
import com.metrolist.shared.db.withDatabaseTransaction
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.SongMetadataState

suspend fun resetSongMetadata(
    database: MusicDatabase,
    songId: String,
) {
    database.withDatabaseTransaction {
        val dao = database.dao()
        val song = dao.getSongById(songId)?.song ?: return@withDatabaseTransaction
        dao.upsertSongEntity(song.copy(customTitle = null, customArtist = null))
    }
}

suspend fun editSongMetadata(
    database: MusicDatabase,
    song: SongItem,
    title: String?,
    artistName: String?,
) {
    if (title == null && artistName == null) return
    database.withDatabaseTransaction {
        val dao = database.dao()
        val existing = dao.getSongById(song.id)
        val stored = existing?.song ?: song.toEntity()
        dao.upsert(
            stored.copy(
                customTitle = title ?: stored.customTitle,
                customArtist = artistName ?: stored.customArtist,
            ),
        )
        if (existing == null) dao.storeSongArtists(song.id, song.canonicalArtists ?: song.artists)
    }
}

suspend fun refetchSongMetadata(
    database: MusicDatabase,
    musicVideoResolver: MusicVideoResolver,
    song: SongItem,
    metadataLoader: suspend (String) -> SongItem? = GlobalYouTubeRepository.instance::getSongMetadata,
): SongItem? {
    val initialCustomMetadata =
        database.dao().songCustomMetadata(song.id)
            ?: SongCustomMetadata(song.customTitle, song.customArtist)
    val refreshed = metadataLoader(song.id) ?: return null
    musicVideoResolver.evictMapping(song)
    val stored =
        database.withDatabaseTransaction {
            val dao = database.dao()
            val current = dao.getSongById(song.id)?.song ?: song.toEntity()
            val customMetadata = SongCustomMetadata(current.customTitle, current.customArtist)
            val updated =
                current.copy(
                    title = refreshed.title.ifBlank { current.title },
                    customTitle = current.customTitle.takeUnless { customMetadata == initialCustomMetadata },
                    customArtist = current.customArtist.takeUnless { customMetadata == initialCustomMetadata },
                    duration = refreshed.duration?.toInt() ?: current.duration,
                    thumbnailUrl = refreshed.thumbnail ?: current.thumbnailUrl,
                    albumId = refreshed.album?.id ?: current.albumId,
                    albumName = refreshed.album?.name ?: current.albumName,
                    explicit = refreshed.isExplicit,
                    explicitness = refreshed.artworkExplicitness,
                    libraryAddToken = refreshed.libraryAddToken ?: current.libraryAddToken,
                    libraryRemoveToken = refreshed.libraryRemoveToken ?: current.libraryRemoveToken,
                    isVideo = isVideoType(refreshed.musicVideoType),
                )
            dao.upsertSongEntity(updated)

            if (refreshed.artists.isNotEmpty()) {
                dao.songArtistMap(song.id).forEach { dao.delete(it) }
                dao.storeSongArtists(song.id, refreshed.artists)
            }
            updated
        }
    val canonicalTitle = refreshed.title.ifBlank { stored.title }
    val canonicalArtists = refreshed.artists.ifEmpty { song.canonicalArtists ?: song.artists }
    val customArtist = stored.customArtist?.takeIf(String::isNotBlank)
    val result =
        refreshed.copy(
            id = song.id,
            title = stored.customTitle?.takeIf(String::isNotBlank) ?: canonicalTitle,
            customTitle = stored.customTitle,
            customArtist = stored.customArtist,
            canonicalTitle = canonicalTitle,
            canonicalArtists = canonicalArtists,
            thumbnail = refreshed.thumbnail ?: song.thumbnail,
            artists =
                customArtist?.let { name ->
                    listOf(canonicalArtists.firstOrNull()?.copy(name = name) ?: ArtistTiny(null, name))
                } ?: canonicalArtists,
            album = refreshed.album ?: song.album,
            duration = refreshed.duration?.takeIf { it > 0 } ?: song.duration,
            endpointParams = refreshed.endpointParams ?: song.endpointParams,
            libraryAddToken = refreshed.libraryAddToken ?: song.libraryAddToken,
            libraryRemoveToken = refreshed.libraryRemoveToken ?: song.libraryRemoveToken,
            musicVideoType = refreshed.musicVideoType ?: song.musicVideoType,
            year = refreshed.year ?: song.year,
        )
    SongMetadataState.publish(database, result, replacedSong = song)
    return result
}
