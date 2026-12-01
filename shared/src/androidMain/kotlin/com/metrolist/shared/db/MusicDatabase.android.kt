/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.driver.AndroidSQLiteDriver
import kotlinx.coroutines.Dispatchers

actual fun getDatabaseBuilder(context: Any?): RoomDatabase.Builder<MusicDatabase> {
    val appContext = context as? Context ?: throw IllegalArgumentException("Context is required for Android")
    val dbFile = appContext.getDatabasePath("song.db")
    checkAndroidDatabaseVersion(appContext)
    return Room
        .databaseBuilder<MusicDatabase>(
            context = appContext,
            name = dbFile.absolutePath,
        ).setDriver(AndroidSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .addCallback(LegacyUserLyricsRecovery)
        .addCallback(SongPlayTimeRecovery)
        .addCallback(LegacyPlaylistCoverRecovery(appContext))
        .addMigrations(*DATABASE_MIGRATIONS)
}

fun checkAndroidDatabaseVersion(context: Context) {
    val dbFile = context.getDatabasePath("song.db")
    if (dbFile.isFile) {
        val version =
            runCatching {
                SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY) { }.use { it.version }
            }.getOrNull()
        version?.let(::checkDatabaseVersion)
    }
}
