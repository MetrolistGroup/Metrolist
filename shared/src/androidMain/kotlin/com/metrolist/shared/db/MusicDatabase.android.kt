/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteFullException
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.AndroidSQLiteDriver
import kotlinx.coroutines.Dispatchers

actual fun getDatabaseBuilder(context: Any?): RoomDatabase.Builder<MusicDatabase> {
    val appContext = context as? Context ?: throw IllegalArgumentException("Context is required for Android")
    checkAndroidDatabaseVersion(appContext)
    return databaseBuilder(appContext, AndroidSQLiteDriver())
}

fun getAndroidDatabaseBuilder(
    appContext: Context,
    beforeOpen: () -> Unit,
): RoomDatabase.Builder<MusicDatabase> {
    val driver = AndroidSQLiteDriver()
    val guardedDriver =
        object : SQLiteDriver by driver {
            override fun open(fileName: String): SQLiteConnection {
                beforeOpen()
                return driver.open(fileName)
            }
        }
    return databaseBuilder(appContext, guardedDriver)
}

private fun databaseBuilder(
    appContext: Context,
    driver: SQLiteDriver,
): RoomDatabase.Builder<MusicDatabase> {
    val dbFile = appContext.getDatabasePath("song.db")
    return Room
        .databaseBuilder<MusicDatabase>(
            context = appContext,
            name = dbFile.absolutePath,
        ).setDriver(driver)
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

internal actual fun Throwable.isDatabaseReadFailure(): Boolean =
    this is SQLiteDatabaseCorruptException ||
        this is SQLiteFullException ||
        (this is IllegalStateException && message?.startsWith("attempt to re-open an already-closed object: SQLiteDatabase:") == true)
