package com.metrolist.shared.db

import com.metrolist.shared.db.daos.DatabaseDao
import com.metrolist.shared.db.entities.ArtistEntity
import com.metrolist.shared.db.entities.SongArtistMap
import com.metrolist.shared.model.ArtistTiny

/** Refreshes the stored name and artwork of an artist, keeping its bookmark and other local state. */
internal suspend fun DatabaseDao.storeArtist(
    artistId: String,
    artist: ArtistTiny,
) {
    val stored = getArtistById(artistId)
    upsert(
        stored?.copy(name = artist.name, thumbnailUrl = artist.thumbnail ?: stored.thumbnailUrl)
            ?: ArtistEntity(
                id = artistId,
                name = artist.name,
                thumbnailUrl = artist.thumbnail,
                isLocal = artist.id.isNullOrBlank(),
            ),
    )
}

internal suspend fun DatabaseDao.storeSongArtists(
    songId: String,
    artists: List<ArtistTiny>,
) {
    artists.forEachIndexed { index, artist ->
        val artistId = artist.id ?: ArtistEntity.generateArtistId()
        storeArtist(artistId, artist)
        upsert(SongArtistMap(songId, artistId, index))
    }
}
