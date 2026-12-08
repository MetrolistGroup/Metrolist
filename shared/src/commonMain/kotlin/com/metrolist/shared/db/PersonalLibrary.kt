package com.metrolist.shared.db

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.BuiltinPlaylist
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlin.time.Clock

@Entity(tableName = "personal_album_playlist")
data class PersonalAlbumPlaylist(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
)

@Entity(
    tableName = "personal_album_playlist_entry",
    primaryKeys = ["playlistId", "mediaType", "mediaId"],
    foreignKeys = [
        ForeignKey(
            entity = PersonalAlbumPlaylist::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class PersonalAlbumPlaylistEntry(
    val playlistId: Long,
    val mediaType: String,
    val mediaId: String,
    val position: Long,
    val itemJson: String,
)

@Entity(
    tableName = "personal_media_rating",
    primaryKeys = ["mediaType", "mediaId"],
    indices = [Index(value = ["mediaType", "halfStars"])],
)
data class PersonalMediaRating(
    val mediaType: String,
    val mediaId: String,
    val halfStars: Int,
    val updatedAt: Long,
    val itemJson: String,
)

data class RatedMedia<out T : YTItem>(
    val item: T,
    val halfStars: Int,
)

data class RatedSongFilters(
    val artists: List<String>,
    val albums: List<String>,
)

val personalRatingSteps: IntRange = 2..10

// Keep a display snapshot for items that were rated or filed straight from search.
private val personalLibraryJson = Json { ignoreUnknownKeys = true }

fun MusicDatabase.observeAlbumPlaylists(): Flow<List<PersonalAlbumPlaylist>> = personalLibraryDao().observePlaylists()

data class PersonalAlbumPlaylistPreview(
    val playlist: PersonalAlbumPlaylist,
    val albumCount: Int,
    val artworkThumbnails: List<String>,
)

data class AlbumPlaylistPreviewRow(
    val id: Long,
    val name: String,
    val albumCount: Int,
    val mediaType: String?,
    val itemJson: String?,
)

fun MusicDatabase.observeAlbumPlaylistPreviews(): Flow<List<PersonalAlbumPlaylistPreview>> =
    personalLibraryDao().observePlaylistPreviewRows().map { rows ->
        rows.groupBy(AlbumPlaylistPreviewRow::id).values.map { entries ->
            val first = entries.first()
            val thumbnails =
                entries
                    .asSequence()
                    .mapNotNull { entry ->
                        entry.itemJson
                            ?.let {
                                decodeCollectionItem(
                                    requireNotNull(entry.mediaType),
                                    it,
                                ).thumbnail
                            }?.takeIf(String::isNotBlank)
                    }.distinct()
                    .take(4)
                    .toList()
            PersonalAlbumPlaylistPreview(PersonalAlbumPlaylist(first.id, first.name), first.albumCount, thumbnails)
        }
    }

fun MusicDatabase.observeAlbumPlaylistItems(playlistId: Long): Flow<List<YTItem>> =
    personalLibraryDao().observePlaylistEntries(playlistId).map { entries ->
        entries.map { decodeCollectionItem(it.mediaType, it.itemJson) }
    }

fun MusicDatabase.observeAlbumsInPlaylist(playlistId: Long): Flow<List<AlbumItem>> =
    observeAlbumPlaylistItems(playlistId).map { it.filterIsInstance<AlbumItem>() }

suspend fun MusicDatabase.createAlbumPlaylist(name: String): Long {
    val title = name.trim()
    require(title.isNotEmpty())
    return withPersonalLibraryMutation { personalLibraryDao().insertPlaylist(PersonalAlbumPlaylist(name = title)) }
}

suspend fun MusicDatabase.renameAlbumPlaylist(
    playlistId: Long,
    name: String,
) {
    val title = name.trim()
    require(title.isNotEmpty())
    withPersonalLibraryMutation { personalLibraryDao().renamePlaylist(playlistId, title) }
}

suspend fun MusicDatabase.deleteAlbumPlaylist(playlistId: Long) {
    withPersonalLibraryMutation { personalLibraryDao().deletePlaylist(playlistId) }
}

suspend fun MusicDatabase.addItemToAlbumPlaylist(
    playlistId: Long,
    item: YTItem,
): Boolean =
    withPersonalLibraryMutation {
        val dao = personalLibraryDao()
        val entry =
            PersonalAlbumPlaylistEntry(
                playlistId = playlistId,
                mediaType = item.collectionType,
                mediaId = item.collectionId,
                position = dao.nextPlaylistPosition(playlistId),
                itemJson =
                    when (item) {
                        is AlbumItem -> personalLibraryJson.encodeToString(item)
                        is PlaylistItem -> personalLibraryJson.encodeToString(item)
                        else -> error("Only albums and remote playlists can be saved in collections")
                    },
            )
        dao.insertPlaylistEntry(entry) != -1L
    }

suspend fun MusicDatabase.addAlbumToPlaylist(
    playlistId: Long,
    album: AlbumItem,
): Boolean = addItemToAlbumPlaylist(playlistId, album)

suspend fun MusicDatabase.removeItemFromAlbumPlaylist(
    playlistId: Long,
    item: YTItem,
) {
    withPersonalLibraryMutation { personalLibraryDao().deletePlaylistEntry(playlistId, item.collectionType, item.collectionId) }
}

suspend fun MusicDatabase.removeAlbumFromPlaylist(
    playlistId: Long,
    albumId: String,
) {
    withPersonalLibraryMutation { personalLibraryDao().deletePlaylistEntry(playlistId, ALBUM_RATING_TYPE, albumId) }
}

suspend fun MusicDatabase.moveItemInAlbumPlaylist(
    playlistId: Long,
    item: YTItem,
    offset: Int,
) = moveCollectionItem(playlistId, item.collectionType, item.collectionId, offset)

suspend fun MusicDatabase.moveAlbumInPlaylist(
    playlistId: Long,
    albumId: String,
    offset: Int,
) = moveCollectionItem(playlistId, ALBUM_RATING_TYPE, albumId, offset)

private suspend fun MusicDatabase.moveCollectionItem(
    playlistId: Long,
    mediaType: String,
    mediaId: String,
    offset: Int,
) {
    withPersonalLibraryMutation {
        val dao = personalLibraryDao()
        val entries = dao.playlistEntries(playlistId)
        val from = entries.indexOfFirst { it.mediaType == mediaType && it.mediaId == mediaId }
        if (from == -1) return@withPersonalLibraryMutation
        val to = (from.toLong() + offset).coerceIn(0, entries.lastIndex.toLong()).toInt()
        if (from == to) return@withPersonalLibraryMutation

        val reordered = entries.toMutableList()
        reordered.add(to, reordered.removeAt(from))
        reordered.forEachIndexed { index, entry ->
            val position = entries[index].position
            if (entry.position != position) dao.setPlaylistPosition(playlistId, entry.mediaType, entry.mediaId, position)
        }
    }
}

private fun decodeCollectionItem(
    type: String,
    snapshot: String,
): YTItem =
    when (type) {
        ALBUM_RATING_TYPE -> personalLibraryJson.decodeFromString<AlbumItem>(snapshot)
        PLAYLIST_COLLECTION_TYPE -> personalLibraryJson.decodeFromString<PlaylistItem>(snapshot)
        else -> error("Unsupported collection media type: $type")
    }

private val YTItem.collectionId: String
    get() = if (this is PlaylistItem) id.removePrefix("VL") else id

private val YTItem.collectionType: String
    get() =
        when (this) {
            is AlbumItem -> {
                ALBUM_RATING_TYPE
            }

            is PlaylistItem -> {
                require(!isLocal && !id.startsWith("auto:") && BuiltinPlaylist.fromId(id) == null)
                PLAYLIST_COLLECTION_TYPE
            }

            else -> {
                error("Only albums and remote playlists can be saved in collections")
            }
        }

private const val PLAYLIST_COLLECTION_TYPE = "playlist"

fun MusicDatabase.observeMediaRating(item: YTItem): Flow<Int?> = personalLibraryDao().observeRating(item.ratingType, item.ratingId)

suspend fun MusicDatabase.setMediaRating(
    item: YTItem,
    halfStars: Int?,
) {
    require(halfStars == null || halfStars in personalRatingSteps)
    withPersonalLibraryMutation {
        val type = item.ratingType
        val id = item.ratingId
        val dao = personalLibraryDao()
        if (halfStars == null) {
            dao.deleteRating(type, id)
            return@withPersonalLibraryMutation
        }
        val snapshot =
            when (item) {
                is SongItem -> {
                    personalLibraryJson.encodeToString(
                        item.copy(
                            playlistSetVideoId = null,
                            playlistAddedOrder = null,
                            queueSourceTitle = null,
                            originalQueueItemId = null,
                            playlistLocalMappingId = null,
                            playlistOccurrenceId = null,
                            playbackPositionMs = null,
                            playbackProgressPercent = null,
                        ),
                    )
                }

                is AlbumItem -> {
                    personalLibraryJson.encodeToString(item)
                }

                is PlaylistItem -> {
                    requireRemoteRatingPlaylist(item)
                    personalLibraryJson.encodeToString(item)
                }

                else -> {
                    error("Only songs, albums and remote playlists can be rated")
                }
            }
        dao.upsertRating(PersonalMediaRating(type, id, halfStars, Clock.System.now().toEpochMilliseconds(), snapshot))
    }
}

fun MusicDatabase.observeRatedAlbums(halfStars: Int? = null): Flow<List<RatedMedia<AlbumItem>>> =
    observeRatedItems(ALBUM_RATING_TYPE, halfStars)

fun MusicDatabase.observeRatedSongs(halfStars: Int? = null): Flow<List<RatedMedia<SongItem>>> =
    observeRatedItems(SONG_RATING_TYPE, halfStars)

fun MusicDatabase.observeRatedPlaylists(halfStars: Int? = null): Flow<List<RatedMedia<PlaylistItem>>> =
    observeRatedItems(PLAYLIST_RATING_TYPE, halfStars)

fun MusicDatabase.observeRatedSongFilters(): Flow<RatedSongFilters> =
    personalLibraryDao().observeRatingItems(SONG_RATING_TYPE, null).map { ratings ->
        val songs = ratings.map { personalLibraryJson.decodeFromString<SongItem>(it.itemJson) }
        RatedSongFilters(
            artists =
                songs
                    .flatMap { it.artists }
                    .map { it.name }
                    .filter(String::isNotBlank)
                    .distinct()
                    .sortedBy { it.lowercase() },
            albums = songs.mapNotNull { it.album?.name?.takeIf(String::isNotBlank) }.distinct().sortedBy { it.lowercase() },
        )
    }

fun MusicDatabase.observeRatedSongs(
    halfStars: Int?,
    artist: String?,
    album: String?,
): Flow<List<RatedMedia<SongItem>>> =
    observeRatedSongs(halfStars).map { ratings ->
        ratings.filter { rated ->
            (artist == null || rated.item.artists.any { it.name == artist }) &&
                (album == null || rated.item.album?.name == album)
        }
    }

fun averageAlbumSongRating(ratings: List<Int>): Int? {
    if (ratings.isEmpty()) return null
    return kotlin.math
        .floor(ratings.average() + 0.5)
        .toInt()
        .coerceIn(personalRatingSteps)
}

private inline fun <reified T : YTItem> MusicDatabase.observeRatedItems(
    type: String,
    halfStars: Int?,
): Flow<List<RatedMedia<T>>> =
    personalLibraryDao().observeRatingItems(type, halfStars).map { items ->
        items.map { RatedMedia(personalLibraryJson.decodeFromString<T>(it.itemJson), it.halfStars) }
    }

private val YTItem.ratingType: String
    get() =
        when (this) {
            is AlbumItem -> {
                ALBUM_RATING_TYPE
            }

            is SongItem -> {
                SONG_RATING_TYPE
            }

            is PlaylistItem -> {
                requireRemoteRatingPlaylist(this)
                PLAYLIST_RATING_TYPE
            }

            else -> {
                error("Only songs, albums and remote playlists can be rated")
            }
        }

private val YTItem.ratingId: String
    get() = if (this is PlaylistItem) id.removePrefix("VL") else id

private fun requireRemoteRatingPlaylist(item: PlaylistItem) {
    require(!item.isLocal && !item.id.startsWith("auto:") && BuiltinPlaylist.fromId(item.id.removePrefix("VL")) == null)
}

private const val ALBUM_RATING_TYPE = "album"
private const val SONG_RATING_TYPE = "song"
private const val PLAYLIST_RATING_TYPE = "playlist"
