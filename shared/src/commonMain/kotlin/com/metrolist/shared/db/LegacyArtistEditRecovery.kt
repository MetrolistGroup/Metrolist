package com.metrolist.shared.db

import androidx.room3.RoomDatabase
import androidx.sqlite.SQLiteConnection

private const val LEGACY_ARTIST_EDIT_REPAIR_VERSION = 1L

internal const val LEGACY_ARTIST_EDIT_REPAIR = "legacy_artist_edits"

// v13's Edit song stored the replacement artist names as local artists with LA plus eight letters.
// Libraries converted to v14 before 83fa2ca24 kept those local artists without a customArtist, and
// the old library sync appended the YouTube channel at position 0 beside them. Match that mixed
// legacy arrangement so ordinary v14 local credits are left alone. Keep only the edited local
// names as the custom artist.
internal val REPAIR_LEGACY_ARTIST_EDITS_SQL =
    """
    UPDATE song SET customArtist = (
        SELECT group_concat(name, ', ') FROM (
            SELECT artist.name FROM song_artist_map JOIN artist ON artist.id = song_artist_map.artistId
            WHERE song_artist_map.songId = song.id
              AND artist.isLocal IN (1, 'true')
              AND artist.id GLOB 'LA[A-Za-z][A-Za-z][A-Za-z][A-Za-z][A-Za-z][A-Za-z][A-Za-z][A-Za-z]'
            ORDER BY song_artist_map.position
        )
    )
    WHERE customArtist IS NULL AND isLocal NOT IN (1, 'true')
      AND EXISTS (
          SELECT 1
          FROM song_artist_map local_map
          JOIN artist local_artist ON local_artist.id = local_map.artistId
          JOIN song_artist_map remote_map
            ON remote_map.songId = local_map.songId AND remote_map.position = local_map.position
          JOIN artist remote_artist ON remote_artist.id = remote_map.artistId
          WHERE local_map.songId = song.id
            AND local_map.position = 0
            AND local_artist.isLocal IN (1, 'true')
            AND local_artist.id GLOB 'LA[A-Za-z][A-Za-z][A-Za-z][A-Za-z][A-Za-z][A-Za-z][A-Za-z][A-Za-z]'
            AND remote_map.artistId != local_map.artistId
            AND remote_artist.isLocal NOT IN (1, 'true')
      )
    """.trimIndent()

internal object LegacyArtistEditRecovery : RoomDatabase.Callback() {
    override suspend fun onOpen(connection: SQLiteConnection) {
        connection.recoverLegacyArtistEdits()
    }
}

internal fun SQLiteConnection.recoverLegacyArtistEdits() {
    recoverDataRepair(LEGACY_ARTIST_EDIT_REPAIR, LEGACY_ARTIST_EDIT_REPAIR_VERSION, REPAIR_LEGACY_ARTIST_EDITS_SQL)
}

internal fun SQLiteConnection.invalidateLegacyArtistEditRepair() {
    invalidateDataRepair(LEGACY_ARTIST_EDIT_REPAIR)
}
