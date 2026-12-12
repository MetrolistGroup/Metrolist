/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.db.entities

import androidx.room3.Embedded
import androidx.room3.Junction
import androidx.room3.Relation

data class Song(
    @Embedded val song: SongEntity,
    @Relation(
        entity = ArtistEntity::class,
        entityColumns = ["id"],
        parentColumns = ["id"],
        associateBy =
            Junction(
                value = SortedSongArtistMap::class,
                parentColumns = ["songId"],
                entityColumns = ["artistId"],
            ),
    )
    val artists: List<ArtistEntity>,
    @Relation(
        parentColumns = ["id"],
        entityColumns = ["songId"],
    )
    val artistMaps: List<SongArtistMap> = emptyList(),
    @Relation(
        entity = AlbumEntity::class,
        entityColumns = ["id"],
        parentColumns = ["id"],
        associateBy =
            Junction(
                value = SongAlbumMap::class,
                parentColumns = ["songId"],
                entityColumns = ["albumId"],
            ),
    )
    val albums: List<AlbumEntity> = emptyList(),
    @Relation(
        parentColumns = ["id"],
        entityColumns = ["id"],
    )
    val formats: List<FormatEntity> = emptyList(),
) : LocalItem() {
    // Single-value relations crash on iOS above 999 rows: Room's recursiveFetchMap calls putAll while iterating the map.
    // last matches the row Room's single-value relation kept, since it overwrote the map entry per row.
    val album: AlbumEntity?
        get() = albums.lastOrNull()
    val format: FormatEntity?
        get() = formats.lastOrNull()
    override val id: String
        get() = song.id
    override val title: String
        get() = song.title
    override val thumbnailUrl: String?
        get() = song.thumbnailUrl?.takeIf(String::isNotBlank) ?: album?.thumbnailUrl?.takeIf(String::isNotBlank)
    val romanizeLyrics: Boolean
        get() = song.romanizeLyrics

    val orderedArtists: List<ArtistEntity>
        get() {
            if (artistMaps.isEmpty() || artists.size <= 1) return artists

            val artistsById = artists.associateBy { it.id }
            // A YouTube artist's browse and channel IDs can both map to the same credit position.
            val seenCredits = mutableSetOf<Pair<Int, String>>()
            val sorted =
                artistMaps
                    .sortedBy { it.position }
                    .mapNotNull { map ->
                        val artist = artistsById[map.artistId] ?: return@mapNotNull null
                        if (!artist.isLocal && artist.id.startsWith("UC") && !seenCredits.add(map.position to artist.name)) {
                            return@mapNotNull null
                        }
                        artist
                    }

            return sorted.ifEmpty { artists }
        }
}
