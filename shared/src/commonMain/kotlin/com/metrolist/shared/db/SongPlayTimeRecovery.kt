package com.metrolist.shared.db

import androidx.room3.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

internal const val DATA_REPAIRS_TABLE = "metrolist_data_repairs"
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
    execSQL("CREATE TABLE IF NOT EXISTS $DATA_REPAIRS_TABLE (name TEXT NOT NULL PRIMARY KEY, version INTEGER NOT NULL)")
    val version =
        prepare("SELECT version FROM $DATA_REPAIRS_TABLE WHERE name = 'song_play_time'").use {
            if (it.step()) it.getLong(0) else 0L
        }
    if (version >= PLAY_TIME_REPAIR_VERSION) return
    execSQL("SAVEPOINT song_play_time_repair")
    try {
        execSQL(REPAIR_SONG_PLAY_TIMES_SQL)
        execSQL("INSERT OR REPLACE INTO $DATA_REPAIRS_TABLE VALUES ('song_play_time', $PLAY_TIME_REPAIR_VERSION)")
        execSQL("RELEASE SAVEPOINT song_play_time_repair")
    } catch (error: Throwable) {
        runCatching { execSQL("ROLLBACK TO SAVEPOINT song_play_time_repair") }.onFailure(error::addSuppressed)
        runCatching { execSQL("RELEASE SAVEPOINT song_play_time_repair") }.onFailure(error::addSuppressed)
        throw error
    }
}

internal fun SQLiteConnection.invalidateSongPlayTimeRepair() {
    val exists = prepare("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = '$DATA_REPAIRS_TABLE'").use { it.step() }
    if (exists) execSQL("DELETE FROM $DATA_REPAIRS_TABLE WHERE name = 'song_play_time'")
}
