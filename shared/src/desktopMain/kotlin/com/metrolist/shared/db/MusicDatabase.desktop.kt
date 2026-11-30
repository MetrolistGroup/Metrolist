package com.metrolist.shared.db

import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import com.metrolist.shared.utils.XdgUtils
import kotlinx.coroutines.Dispatchers
import java.io.File

actual fun getDatabaseBuilder(context: Any?): RoomDatabase.Builder<MusicDatabase> {
    val dbFile = context as? File ?: File(XdgUtils.getXdgDataHome(), "metrolist/metrolist.db")
    dbFile.parentFile.mkdirs()
    return getDesktopDatabaseBuilder(dbFile)
}

internal fun getDesktopDatabaseBuilder(dbFile: File): RoomDatabase.Builder<MusicDatabase> {
    checkDesktopDatabaseVersion(dbFile)
    return Room
        .databaseBuilder<MusicDatabase>(
            name = dbFile.absolutePath,
        ).setDriver(JdbcSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .addCallback(LegacyUserLyricsRecovery)
        .addCallback(
            object : RoomDatabase.Callback() {
                override suspend fun onOpen(connection: SQLiteConnection) {
                    connection.execSQL(
                        """
                        UPDATE song SET totalPlayTime = measured.total
                        FROM (
                            SELECT songId, SUM(playTime) AS total
                            FROM event
                            WHERE playTimeKnown = 1 AND playTime > 0
                            GROUP BY songId
                        ) AS measured
                        WHERE song.id = measured.songId AND song.totalPlayTime < measured.total
                        """.trimIndent(),
                    )
                }
            },
        ).addMigrations(*DATABASE_MIGRATIONS)
}
