package com.metrolist.shared.db.daos

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Upsert
import com.metrolist.shared.db.AlbumPlaylistPreviewRow
import com.metrolist.shared.db.PersonalAlbumPlaylist
import com.metrolist.shared.db.PersonalAlbumPlaylistEntry
import com.metrolist.shared.db.PersonalLibrarySyncRecord
import com.metrolist.shared.db.PersonalMediaRating
import com.metrolist.shared.db.PersonalSyncIdentity
import kotlinx.coroutines.flow.Flow

@Dao
interface PersonalLibraryDao {
    @Query("SELECT * FROM personal_sync_record ORDER BY kind, collectionId, mediaType, mediaId")
    fun observeSyncRecords(): Flow<List<PersonalLibrarySyncRecord>>

    @Query("SELECT * FROM personal_album_playlist ORDER BY id")
    suspend fun playlistsOnce(): List<PersonalAlbumPlaylist>

    @Query("SELECT * FROM personal_media_rating")
    suspend fun ratingsOnce(): List<PersonalMediaRating>

    @Query("SELECT * FROM personal_sync_identity")
    suspend fun syncIdentities(): List<PersonalSyncIdentity>

    @Insert
    suspend fun insertSyncIdentity(identity: PersonalSyncIdentity)

    @Query("SELECT * FROM personal_sync_record ORDER BY kind, collectionId, mediaType, mediaId")
    suspend fun syncRecords(): List<PersonalLibrarySyncRecord>

    @Upsert
    suspend fun upsertSyncRecord(record: PersonalLibrarySyncRecord)

    @Query("DELETE FROM personal_album_playlist_entry WHERE playlistId = :playlistId")
    suspend fun deletePlaylistEntries(playlistId: Long)

    @Query("SELECT * FROM personal_album_playlist ORDER BY name COLLATE NOCASE, id")
    fun observePlaylists(): Flow<List<PersonalAlbumPlaylist>>

    @Query(
        """
        SELECT p.id, p.name, e.mediaType, e.itemJson, COALESCE(counts.albumCount, 0) AS albumCount
        FROM personal_album_playlist AS p
        LEFT JOIN (SELECT playlistId, COUNT(*) AS albumCount FROM personal_album_playlist_entry GROUP BY playlistId) AS counts
            ON counts.playlistId = p.id
        LEFT JOIN personal_album_playlist_entry AS e ON e.playlistId = p.id
        ORDER BY p.name COLLATE NOCASE, p.id, e.position, e.mediaType, e.mediaId
    """,
    )
    fun observePlaylistPreviewRows(): Flow<List<AlbumPlaylistPreviewRow>>

    @Insert
    suspend fun insertPlaylist(playlist: PersonalAlbumPlaylist): Long

    @Query("UPDATE personal_album_playlist SET name = :name WHERE id = :playlistId")
    suspend fun renamePlaylist(
        playlistId: Long,
        name: String,
    )

    @Query("DELETE FROM personal_album_playlist WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: Long)

    @Query("SELECT * FROM personal_album_playlist_entry WHERE playlistId = :playlistId ORDER BY position, mediaType, mediaId")
    fun observePlaylistEntries(playlistId: Long): Flow<List<PersonalAlbumPlaylistEntry>>

    @Query("SELECT * FROM personal_album_playlist_entry WHERE playlistId = :playlistId ORDER BY position, mediaType, mediaId")
    suspend fun playlistEntries(playlistId: Long): List<PersonalAlbumPlaylistEntry>

    @Query("SELECT COALESCE(MAX(position) + 1, 0) FROM personal_album_playlist_entry WHERE playlistId = :playlistId")
    suspend fun nextPlaylistPosition(playlistId: Long): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPlaylistEntry(entry: PersonalAlbumPlaylistEntry): Long

    @Query("DELETE FROM personal_album_playlist_entry WHERE playlistId = :playlistId AND mediaType = :mediaType AND mediaId = :mediaId")
    suspend fun deletePlaylistEntry(
        playlistId: Long,
        mediaType: String,
        mediaId: String,
    )

    @Query(
        "UPDATE personal_album_playlist_entry SET position = :position WHERE playlistId = :playlistId AND mediaType = :mediaType AND mediaId = :mediaId",
    )
    suspend fun setPlaylistPosition(
        playlistId: Long,
        mediaType: String,
        mediaId: String,
        position: Long,
    )

    @Query("SELECT halfStars FROM personal_media_rating WHERE mediaType = :type AND mediaId = :id")
    fun observeRating(
        type: String,
        id: String,
    ): Flow<Int?>

    @Query(
        """
        SELECT * FROM personal_media_rating
        WHERE mediaType = :type AND (:halfStars IS NULL OR halfStars = :halfStars)
        ORDER BY halfStars DESC, updatedAt DESC, mediaId
    """,
    )
    fun observeRatingItems(
        type: String,
        halfStars: Int?,
    ): Flow<List<PersonalMediaRating>>

    @Upsert
    suspend fun upsertRating(rating: PersonalMediaRating)

    @Query("DELETE FROM personal_media_rating WHERE mediaType = :type AND mediaId = :id")
    suspend fun deleteRating(
        type: String,
        id: String,
    )
}
