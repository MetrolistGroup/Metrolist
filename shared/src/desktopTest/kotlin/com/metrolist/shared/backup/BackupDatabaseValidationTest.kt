package com.metrolist.shared.backup

import androidx.room3.Room
import androidx.sqlite.execSQL
import com.metrolist.shared.db.DATABASE_VERSION
import com.metrolist.shared.db.JdbcSQLiteDriver
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.createHistoricalLibrary
import com.metrolist.shared.db.getDatabaseBuilder
import com.metrolist.shared.db.installHistoryExclusionInvalidation
import com.metrolist.shared.db.recoverSongPlayTimes
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BackupDatabaseValidationTest {
    @Test
    fun acceptsCurrentRoomBackupAndMigratesAnOlderSchemaBeforeValidation() =
        runBlocking<Unit> {
            val directory = Files.createTempDirectory("backup-room-schema").toFile()
            val driver = JdbcSQLiteDriver()
            try {
                for (version in listOf(DATABASE_VERSION, DATABASE_VERSION - 1)) {
                    val backup = directory.resolve("backup-$version.db")
                    if (version == DATABASE_VERSION) {
                        val database = getDatabaseBuilder(backup).build()
                        try {
                            database.dao().eventCount().first()
                            database.installHistoryExclusionInvalidation()
                        } finally {
                            database.close()
                        }
                    } else {
                        createHistoricalLibrary(backup.path, version, driver)
                    }
                    val reference = directory.resolve("reference-$version.db")
                    validateAndMigrateBackupDatabase(backup.path, reference.path, driver) { path ->
                        Room.databaseBuilder<MusicDatabase>(name = path)
                    }
                    driver.open(backup.path).use { connection ->
                        connection.prepare("PRAGMA user_version").use {
                            assertTrue(it.step())
                            assertEquals(DATABASE_VERSION.toLong(), it.getLong(0))
                        }
                    }
                }
            } finally {
                directory.deleteRecursively()
            }
        }

    @Test
    fun backupsFromEveryExportedSchemaKeepTheirLibrary() =
        runBlocking<Unit> {
            val directory = Files.createTempDirectory("backup-every-schema").toFile()
            val driver = JdbcSQLiteDriver()
            try {
                val current = directory.resolve("current.db")
                getDatabaseBuilder(current).build().let { database ->
                    try {
                        database.dao().eventCount().first()
                    } finally {
                        database.close()
                    }
                }
                val currentIdentityHash = driver.open(current.path).use(::readRoomIdentityHash)
                for (version in DATABASE_VERSION downTo 36) {
                    val backup = directory.resolve("backup-$version.db")
                    createHistoricalLibrary(backup.path, version, driver)
                    prepareRestoredDatabase(
                        path = backup.path,
                        referencePath = directory.resolve("reference-$version.db").path,
                        driver = driver,
                        backup = driver.open(backup.path).use(::readBackupDatabaseInfo),
                        manifest = BackupManifest(platform = BackupPlatform.IOS, databaseVersion = version),
                        currentIdentityHash = currentIdentityHash,
                        convertLegacy = { legacyVersion ->
                            assertTrue(version < DATABASE_VERSION, "A backup of the current schema must not need conversion")
                            val converted = directory.resolve("converted-$version.db")
                            current.copyTo(converted)
                            driver.open(converted.path).use { copyLegacyBackupTables(it, backup.path, legacyVersion) }
                            converted.copyTo(backup, overwrite = true)
                        },
                    ) { Room.databaseBuilder<MusicDatabase>(name = it) }
                    val restored = getDatabaseBuilder(backup).build()
                    try {
                        assertEquals(
                            "Keep my music",
                            restored
                                .dao()
                                .getSongById("song")
                                ?.song
                                ?.title,
                            "version $version",
                        )
                        assertEquals(
                            listOf("song"),
                            restored
                                .dao()
                                .playlistSongs("playlist")
                                .first()
                                .map { it.song.id },
                        )
                        assertEquals(1, restored.dao().eventCount().first())
                        assertEquals(false, restored.dao().historyImportEnabled())
                    } finally {
                        restored.close()
                    }
                }
            } finally {
                directory.deleteRecursively()
            }
        }

    @Test
    fun rejectsAlteredColumnsViewsAndTriggersDespiteAMatchingRoomIdentityHash() =
        runBlocking<Unit> {
            val directory = Files.createTempDirectory("backup-invalid-schema").toFile()
            val driver = JdbcSQLiteDriver()
            try {
                val source = directory.resolve("source.db")
                val database = getDatabaseBuilder(source).build()
                try {
                    database.dao().eventCount().first()
                } finally {
                    database.close()
                }
                listOf(
                    "ALTER TABLE history_import_policy ADD COLUMN unexpected TEXT",
                    "ALTER TABLE history_import_policy DROP COLUMN enabled",
                    "CREATE VIEW android_metadata AS SELECT id FROM history_import_policy",
                    "CREATE TRIGGER unexpected AFTER INSERT ON history_import_policy BEGIN SELECT 1; END",
                    "CREATE TRIGGER history_exclusion_song_UPDATE AFTER UPDATE ON song BEGIN DELETE FROM song; END",
                ).forEachIndexed { index, sql ->
                    val backup = source.copyTo(directory.resolve("backup-$index.db"))
                    driver.open(backup.path).use { it.execSQL(sql) }
                    assertFailsWith<IllegalStateException> {
                        validateAndMigrateBackupDatabase(backup.path, directory.resolve("reference-$index.db").path, driver) { path ->
                            Room.databaseBuilder<MusicDatabase>(name = path)
                        }
                    }
                }
            } finally {
                directory.deleteRecursively()
            }
        }

    @Test
    fun checkpointKeepsWalRowsWhenOnlyTheDatabaseIsMoved() =
        runBlocking<Unit> {
            val directory = Files.createTempDirectory("backup-wal").toFile()
            val source = directory.resolve("source.db")
            val staged = directory.resolve("staged.db")
            val driver = JdbcSQLiteDriver()
            try {
                driver.open(source.path).use { connection ->
                    listOf(
                        "PRAGMA journal_mode=WAL",
                        "PRAGMA wal_autocheckpoint=0",
                        "CREATE TABLE song (id INTEGER PRIMARY KEY, title TEXT, totalPlayTime INTEGER DEFAULT 0)",
                        "CREATE TABLE event (songId INTEGER, playTime INTEGER, playTimeKnown INTEGER)",
                        "PRAGMA wal_checkpoint(TRUNCATE)",
                        "INSERT INTO song (id, title) VALUES (1, 'Committed to WAL')",
                        "INSERT INTO event VALUES (1, 20000, 1)",
                    ).forEach { sql -> connection.prepare(sql).use { it.step() } }
                    connection.recoverSongPlayTimes()
                    connection.prepare("UPDATE song SET totalPlayTime = 0").use { it.step() }
                    source.copyTo(staged)
                    directory.resolve("source.db-wal").copyTo(directory.resolve("staged.db-wal"))
                    driver.open(staged.path).use { stagedConnection ->
                        invalidateRestoredDataRepairs(stagedConnection)
                        checkpointBackupDatabase(stagedConnection)
                        val installed = directory.resolve("installed.db")
                        staged.copyTo(installed)
                        driver.open(installed.path).use { installedConnection ->
                            installedConnection.recoverSongPlayTimes()
                            installedConnection.prepare("SELECT title, totalPlayTime FROM song").use {
                                assertTrue(it.step())
                                assertEquals("Committed to WAL", it.getText(0))
                                assertEquals(20000L, it.getLong(1))
                            }
                        }
                    }
                }
            } finally {
                directory.deleteRecursively()
            }
        }

    @Test
    fun refusesToClearTheRepairMarkerThroughABackupTrigger() =
        runBlocking<Unit> {
            JdbcSQLiteDriver().open(":memory:").use { connection ->
                listOf(
                    "CREATE TABLE metrolist_data_repairs (name TEXT NOT NULL PRIMARY KEY, version INTEGER NOT NULL)",
                    "CREATE TABLE filler (value BLOB)",
                    "CREATE TRIGGER grow AFTER DELETE ON metrolist_data_repairs BEGIN INSERT INTO filler VALUES (zeroblob(1024)); END",
                    "INSERT INTO metrolist_data_repairs VALUES ('song_play_time', 1)",
                ).forEach { sql -> connection.prepare(sql).use { it.step() } }
                assertFailsWith<IllegalStateException> { invalidateRestoredDataRepairs(connection) }
                connection.prepare("SELECT COUNT(*) FROM filler").use {
                    assertTrue(it.step())
                    assertEquals(0L, it.getLong(0))
                }
            }
        }

    @Test
    fun acceptsBackupsFromBeforeTheRepairMarkerWithoutIgnoringUnexpectedObjects() =
        runBlocking<Unit> {
            val driver = JdbcSQLiteDriver()
            driver.open(":memory:").use { expected ->
                driver.open(":memory:").use { actual ->
                    listOf(expected, actual).forEach { connection ->
                        connection.prepare("CREATE TABLE song (id TEXT PRIMARY KEY, totalPlayTime INTEGER)").use { it.step() }
                        connection.prepare("CREATE TABLE event (songId TEXT, playTime INTEGER, playTimeKnown INTEGER)").use { it.step() }
                    }
                    expected.recoverSongPlayTimes()
                    validateBackupRoomSchema(expected, actual)
                    actual.prepare("CREATE TABLE unexpected (id INTEGER)").use { it.step() }
                    assertFailsWith<IllegalStateException> { validateBackupRoomSchema(expected, actual) }
                }
            }
        }

    @Test
    fun rejectsMissingRoomTableEvenWhenIdentityHashMatches() =
        runBlocking<Unit> {
            val driver = JdbcSQLiteDriver()
            val expected = driver.open(":memory:")
            val actual = driver.open(":memory:")
            try {
                val commonSchema =
                    listOf(
                        "CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)",
                        "INSERT INTO room_master_table VALUES (42, 'matching-hash')",
                        "CREATE TABLE event (id INTEGER PRIMARY KEY)",
                    )
                commonSchema.forEach { sql ->
                    expected.prepare(sql).use { it.step() }
                    actual.prepare(sql).use { it.step() }
                }
                expected.prepare("CREATE TABLE playlist (id TEXT PRIMARY KEY)").use { it.step() }

                assertFailsWith<IllegalStateException> { validateBackupRoomSchema(expected, actual) }
            } finally {
                expected.close()
                actual.close()
            }
        }

    @Test
    fun rejectsUnexpectedPersistentSchemaObjects() =
        runBlocking<Unit> {
            val driver = JdbcSQLiteDriver()
            val expected = driver.open(":memory:")
            val actual = driver.open(":memory:")
            try {
                listOf(
                    "CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)",
                    "INSERT INTO room_master_table VALUES (42, 'matching-hash')",
                    "CREATE TABLE event (id INTEGER PRIMARY KEY)",
                ).forEach { sql ->
                    expected.prepare(sql).use { it.step() }
                    actual.prepare(sql).use { it.step() }
                }
                actual.prepare("CREATE TRIGGER injected AFTER INSERT ON event BEGIN SELECT 1; END").use { it.step() }
                actual.prepare("CREATE INDEX injected_index ON event(id)").use { it.step() }

                assertFailsWith<IllegalStateException> { validateBackupRoomSchema(expected, actual) }
            } finally {
                expected.close()
                actual.close()
            }
        }

    @Test
    fun rejectsChangedTriggerDefinition() =
        runBlocking<Unit> {
            val driver = JdbcSQLiteDriver()
            val expected = driver.open(":memory:")
            val actual = driver.open(":memory:")
            try {
                listOf(
                    "CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)",
                    "INSERT INTO room_master_table VALUES (42, 'matching-hash')",
                    "CREATE TABLE event (id INTEGER PRIMARY KEY)",
                ).forEach { sql ->
                    expected.prepare(sql).use { it.step() }
                    actual.prepare(sql).use { it.step() }
                }
                expected.prepare("CREATE TRIGGER injected AFTER INSERT ON event BEGIN SELECT 1; END").use { it.step() }
                actual.prepare("CREATE TRIGGER injected AFTER INSERT ON event BEGIN SELECT 2; END").use { it.step() }

                assertFailsWith<IllegalStateException> { validateBackupRoomSchema(expected, actual) }
            } finally {
                expected.close()
                actual.close()
            }
        }

    @Test
    fun acceptsEquivalentIndexDefinitionsWithDifferentQuoting() =
        runBlocking<Unit> {
            val driver = JdbcSQLiteDriver()
            val expected = driver.open(":memory:")
            val actual = driver.open(":memory:")
            try {
                listOf(
                    "CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)",
                    "INSERT INTO room_master_table VALUES (42, 'matching-hash')",
                    "CREATE TABLE event (id INTEGER PRIMARY KEY, remoteFeedbackToken TEXT)",
                ).forEach { sql ->
                    expected.prepare(sql).use { it.step() }
                    actual.prepare(sql).use { it.step() }
                }
                expected
                    .prepare("CREATE UNIQUE INDEX `index_event_remoteFeedbackToken` ON `event` (`remoteFeedbackToken`)")
                    .use { it.step() }
                actual
                    .prepare("CREATE UNIQUE INDEX index_event_remoteFeedbackToken ON event(remoteFeedbackToken)")
                    .use { it.step() }

                validateBackupRoomSchema(expected, actual)
            } finally {
                expected.close()
                actual.close()
            }
        }

    @Test
    fun rejectsIndexColumnDifferences() =
        runBlocking<Unit> {
            val driver = JdbcSQLiteDriver()
            val expected = driver.open(":memory:")
            val actual = driver.open(":memory:")
            try {
                listOf(
                    "CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)",
                    "INSERT INTO room_master_table VALUES (42, 'matching-hash')",
                    "CREATE TABLE event (id INTEGER PRIMARY KEY, remoteFeedbackToken TEXT)",
                ).forEach { sql ->
                    expected.prepare(sql).use { it.step() }
                    actual.prepare(sql).use { it.step() }
                }
                expected.prepare("CREATE INDEX event_token ON event(remoteFeedbackToken)").use { it.step() }
                actual.prepare("CREATE INDEX event_token ON event(id)").use { it.step() }

                assertFailsWith<IllegalStateException> { validateBackupRoomSchema(expected, actual) }
            } finally {
                expected.close()
                actual.close()
            }
        }

    @Test
    fun rejectsForeignKeyViolationsThatPassIntegrityCheck() =
        runBlocking<Unit> {
            val connection = JdbcSQLiteDriver().open(":memory:")
            try {
                connection.prepare("PRAGMA foreign_keys = OFF").use { it.step() }
                connection.prepare("CREATE TABLE parent(id INTEGER PRIMARY KEY)").use { it.step() }
                connection.prepare("CREATE TABLE child(parentId INTEGER REFERENCES parent(id))").use { it.step() }
                connection.prepare("INSERT INTO child VALUES (42)").use { it.step() }
                connection.prepare("PRAGMA integrity_check").use {
                    assertEquals(true, it.step())
                    assertEquals("ok", it.getText(0))
                }

                assertFailsWith<IllegalStateException> { validateBackupDatabase(connection) }
            } finally {
                connection.close()
            }
        }
}
