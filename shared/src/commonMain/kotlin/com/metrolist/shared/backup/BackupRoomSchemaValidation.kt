package com.metrolist.shared.backup

import androidx.room3.RoomDatabase
import androidx.room3.useReaderConnection
import androidx.room3.util.TableInfo
import androidx.room3.util.ViewInfo
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.execSQL
import com.metrolist.shared.db.DATABASE_MIGRATIONS
import com.metrolist.shared.db.DATABASE_VERSION
import com.metrolist.shared.db.DATA_REPAIRS_TABLE
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.recoverSongPlayTimes

data class BackupDatabaseInfo(
    val version: Int,
    val identityHash: String?,
)

/** Rejects damaged files and foreign triggers before anything writes to the staged database. */
fun readBackupDatabaseInfo(connection: SQLiteConnection): BackupDatabaseInfo {
    validateBackupDatabaseTriggers(connection)
    validateBackupDatabaseIntegrity(connection)
    val version =
        connection.prepare("PRAGMA user_version").use {
            check(it.step()) { "Backup database version is unavailable" }
            it.getLong(0).toInt()
        }
    return BackupDatabaseInfo(version, readRoomIdentityHash(connection))
}

fun readRoomIdentityHash(connection: SQLiteConnection): String? =
    runCatching {
        connection.prepare("SELECT identity_hash FROM room_master_table WHERE id = 42").use {
            if (it.step()) it.getText(0) else null
        }
    }.getOrNull()

/** Brings a staged backup database to the current schema. [convertLegacy] must replace the file at [path] with a converted copy. */
suspend fun prepareRestoredDatabase(
    path: String,
    referencePath: String,
    driver: SQLiteDriver,
    backup: BackupDatabaseInfo,
    manifest: BackupManifest?,
    currentIdentityHash: String?,
    convertLegacy: suspend (Int) -> Unit,
    databaseBuilder: (String) -> RoomDatabase.Builder<MusicDatabase>,
) {
    requireSupportedBackupDatabaseVersion(backup.version, DATABASE_VERSION)
    manifest?.databaseVersion?.let { check(it == backup.version) { "Backup database version does not match its manifest" } }
    if (shouldConvertRestoredDatabase(backup.version, backup.identityHash, DATABASE_VERSION, currentIdentityHash)) {
        convertLegacy(backup.version)
    }
    validateAndMigrateBackupDatabase(path, referencePath, driver, databaseBuilder)
    driver.open(path).use { connection ->
        // Legacy history files on this device belong to the replaced library.
        connection.execSQL("INSERT OR REPLACE INTO history_import_policy (id, enabled) VALUES (1, 0)")
        invalidateRestoredDataRepairs(connection)
    }
}

internal suspend fun validateAndMigrateBackupDatabase(
    path: String,
    referencePath: String,
    driver: SQLiteDriver,
    databaseBuilder: (String) -> RoomDatabase.Builder<MusicDatabase>,
) {
    driver.open(path).use(::validateBackupDatabaseTriggers)
    // Builders must omit app callbacks, which repair data before the schema has been checked.
    val migrated = databaseBuilder(path).setDriver(driver).addMigrations(*DATABASE_MIGRATIONS).build()
    try {
        migrated.useReaderConnection { }
    } finally {
        migrated.close()
    }
    val reference = databaseBuilder(referencePath).setDriver(driver).build()
    try {
        reference.useReaderConnection { }
    } finally {
        reference.close()
    }
    driver.open(referencePath).use { expected ->
        expected.recoverSongPlayTimes()
        driver.open(path).use { actual ->
            actual.prepare("PRAGMA user_version").use {
                check(it.step() && it.getLong(0) == DATABASE_VERSION.toLong()) { "Backup database migration failed" }
            }
            validateBackupRoomSchema(expected, actual)
            validateBackupDatabase(actual)
        }
    }
}

internal suspend fun validateBackupRoomSchema(
    expected: SQLiteConnection,
    actual: SQLiteConnection,
) {
    val actualObjects = actual.roomSchemaObjects()
    val expectedObjects = expected.roomSchemaObjects().filterKeys { it.second != DATA_REPAIRS_TABLE || it in actualObjects }
    check(expectedObjects.keys == actualObjects.keys) { "Backup database schema does not match Room schema" }

    expectedObjects.forEach { (objectKey, sql) ->
        val (type, name) = objectKey
        when (type) {
            "table" -> {
                check(TableInfo.read(expected, name) == TableInfo.read(actual, name)) {
                    "Backup database schema does not match Room schema for $name"
                }
            }

            "view" -> {
                check(ViewInfo.read(expected, name) == ViewInfo.read(actual, name)) {
                    "Backup database schema does not match Room schema for $name"
                }
            }

            "trigger" -> {
                check(sql == actualObjects[objectKey]) {
                    "Backup database schema does not match Room schema for $name"
                }
            }
        }
    }
}

private fun SQLiteConnection.roomSchemaObjects(): Map<Pair<String, String>, String?> =
    prepare(
        "SELECT type, name, sql FROM sqlite_master " +
            "WHERE type IN ('table', 'view', 'index', 'trigger') AND name NOT GLOB 'sqlite_*' " +
            "AND NOT (type = 'table' AND name = 'android_metadata')",
    ).use { statement ->
        buildMap {
            while (statement.step()) {
                val key = statement.getText(0) to statement.getText(1)
                val sql = if (statement.isNull(2)) null else statement.getText(2)
                // The app installs these on demand, so a fresh reference database lacks them.
                if (key.first == "trigger" && isAppTrigger(key.second, sql)) continue
                put(key, sql)
            }
        }
    }
