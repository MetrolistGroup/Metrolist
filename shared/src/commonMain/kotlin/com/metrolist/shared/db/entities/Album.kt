/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.db.entities

import androidx.room3.Embedded
import androidx.room3.Junction
import androidx.room3.Relation
import kotlinx.datetime.LocalDateTime

data class Album(
    @Embedded
    val album: AlbumEntity,
    @Relation(
        entity = ArtistEntity::class,
        entityColumns = ["id"],
        parentColumns = ["id"],
        associateBy =
            Junction(
                value = AlbumArtistMap::class,
                parentColumns = ["albumId"],
                entityColumns = ["artistId"],
            ),
    )
    val artistEntities: List<ArtistEntity> = emptyList(),
    @Relation(
        parentColumns = ["id"],
        entityColumns = ["albumId"],
    )
    val artistMaps: List<AlbumArtistMap> = emptyList(),
    val firstSongAddedAt: LocalDateTime? = null,
    val songCountListened: Int? = 0,
    val timeListened: Long? = 0,
) : LocalItem() {
    // The junction relation returns artists in table order, so restore the credit order album_artist_map stores.
    val artists: List<ArtistEntity>
        get() {
            if (artistEntities.size <= 1 || artistMaps.isEmpty()) return artistEntities
            val order = artistMaps.associate { it.artistId to it.order }
            return artistEntities.sortedBy { order[it.id] ?: Int.MAX_VALUE }
        }

    val libraryAddedAt: LocalDateTime?
        get() = album.bookmarkedAt ?: album.inLibrary ?: firstSongAddedAt

    override val id: String
        get() = album.id
    override val title: String
        get() = album.title
    override val thumbnailUrl: String?
        get() = album.thumbnailUrl
}
