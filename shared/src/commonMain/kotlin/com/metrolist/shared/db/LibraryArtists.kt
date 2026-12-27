package com.metrolist.shared.db

import androidx.room3.Embedded
import com.metrolist.shared.db.entities.ArtistEntity
import com.metrolist.shared.model.ArtistItem
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

/** An artist credited on at least one song saved to the library. */
data class LibrarySongArtist(
    @Embedded val artist: ArtistEntity,
    val songCount: Int,
    val timeListened: Long?,
    val firstSongAddedAt: LocalDateTime,
    val songThumbnailUrl: String?,
)

/** Matches credits that carry only a name. */
internal fun artistNameKey(name: String): String = name.trim().lowercase()

/**
 * Credits without a channel are stored once per song, so they are combined by name. They join the linked artist with
 * the same name unless several linked artists share it.
 */
internal fun List<LibrarySongArtist>.toLibraryArtistItems(): List<ArtistItem> {
    val (unlinked, linked) = partition { ArtistEntity.isUnlinkedId(it.artist.id) }
    val unlinkedByName = unlinked.groupBy({ artistNameKey(it.artist.name) }, { it.toArtistItem() })
    val uniqueNames =
        linked
            .groupingBy { artistNameKey(it.artist.name) }
            .eachCount()
            .filterValues { it == 1 }
            .keys
    return linked.map { row ->
        val name = artistNameKey(row.artist.name)
        unlinkedByName[name]
            .orEmpty()
            .takeIf { name in uniqueNames }
            .orEmpty()
            .fold(row.toArtistItem(), ArtistItem::withCredit)
    } + unlinkedByName.filterKeys { it !in uniqueNames }.values.map { it.reduce(ArtistItem::withCredit) }
}

private fun ArtistItem.withCredit(other: ArtistItem): ArtistItem =
    copy(
        thumbnail = thumbnail ?: other.thumbnail,
        songCount = (songCount ?: 0) + (other.songCount ?: 0),
        playtime = (playtime ?: 0L) + (other.playtime ?: 0L),
        libraryAddedAt = if (isSubscribed) libraryAddedAt else listOfNotNull(libraryAddedAt, other.libraryAddedAt).minOrNull(),
    )

private fun LibrarySongArtist.toArtistItem() =
    ArtistItem(
        id = artist.id,
        title = artist.name.trim(),
        channelId = artist.channelId,
        // Song credits carry no artist picture, so use a cover as Statistics does.
        thumbnail = artist.thumbnailUrl ?: songThumbnailUrl,
        isSubscribed = artist.bookmarkedAt != null,
        songCount = songCount,
        playtime = timeListened,
        libraryAddedAt = (artist.bookmarkedAt ?: firstSongAddedAt).toInstant(TimeZone.UTC).toEpochMilliseconds(),
        libraryUpdatedAt = artist.lastUpdateTime.toInstant(TimeZone.UTC).toEpochMilliseconds(),
    )
