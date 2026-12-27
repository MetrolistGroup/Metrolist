package com.metrolist.shared.db

import androidx.room3.Room
import androidx.room3.RoomDatabase
import com.metrolist.shared.utils.XdgUtils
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
        ).configureMusicDatabase(JdbcSQLiteDriver())
}

internal actual fun Throwable.isDatabaseReadFailure(): Boolean = false
