package com.metrolist.shared.db

import androidx.room3.RoomDatabase
import androidx.sqlite.SQLiteConnection

private const val PLAY_TIME_REPAIR_VERSION = 1L

internal const val REPAIR_SONG_PLAY_TIMES_SQL = """
    WITH measured AS (
        SELECT songId, SUM(playTime) AS total FROM event
        WHERE playTimeKnown = 1 AND playTime > 0 GROUP BY songId
    )
    UPDATE song SET totalPlayTime = (SELECT total FROM measured WHERE songId = song.id)
    WHERE totalPlayTime < (SELECT total FROM measured WHERE songId = song.id)
"""

internal object SongPlayTimeRecovery : RoomDatabase.Callback() {
    override suspend fun onOpen(connection: SQLiteConnection) {
        connection.recoverSongPlayTimes()
    }
}

internal fun SQLiteConnection.recoverSongPlayTimes() {
    recoverDataRepair("song_play_time", PLAY_TIME_REPAIR_VERSION, REPAIR_SONG_PLAY_TIMES_SQL)
}

internal fun SQLiteConnection.invalidateSongPlayTimeRepair() {
    invalidateDataRepair("song_play_time")
}
