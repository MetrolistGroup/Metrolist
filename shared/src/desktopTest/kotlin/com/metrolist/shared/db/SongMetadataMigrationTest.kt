package com.metrolist.shared.db

import androidx.sqlite.execSQL
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SongMetadataMigrationTest {
    @Test
    fun migrationFrom47AddsNullableCustomMetadataWithoutChangingSongs() =
        runBlocking<Unit> {
            val path = Files.createTempFile("metrolist-song-metadata-migration", ".db")
            try {
                val connection = JdbcSQLiteDriver().open(path.toString())
                connection
                    .prepare("CREATE TABLE song (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL)")
                    .use { assertFalse(it.step()) }
                connection
                    .prepare("INSERT INTO song(id, title) VALUES ('song', 'Remote title')")
                    .use { assertFalse(it.step()) }

                MIGRATION_47_48.migrate(connection)

                val columns = mutableListOf<String>()
                connection.prepare("PRAGMA table_info(song)").use { statement ->
                    while (statement.step()) columns += statement.getText(1)
                }
                assertTrue("customTitle" in columns)
                assertTrue("customArtist" in columns)
                connection.prepare("SELECT id, title, customTitle, customArtist FROM song").use { statement ->
                    assertTrue(statement.step())
                    assertEquals("song", statement.getText(0))
                    assertEquals("Remote title", statement.getText(1))
                    assertTrue(statement.isNull(2))
                    assertTrue(statement.isNull(3))
                    assertFalse(statement.step())
                }
                connection.close()
            } finally {
                Files.deleteIfExists(path)
            }
        }

    @Test
    fun legacyArtistEditRecoveryKeepsLocalCreditsAndDeliberateEdits() {
        JdbcSQLiteDriver().open(":memory:").use { connection ->
            connection.execSQL("CREATE TABLE song (id TEXT PRIMARY KEY, customArtist TEXT, isLocal INTEGER NOT NULL DEFAULT 0)")
            connection.execSQL("CREATE TABLE artist (id TEXT PRIMARY KEY, name TEXT NOT NULL, isLocal INTEGER NOT NULL DEFAULT 0)")
            connection.execSQL(
                "CREATE TABLE song_artist_map (" +
                    "songId TEXT NOT NULL, artistId TEXT NOT NULL, position INTEGER NOT NULL, PRIMARY KEY (songId, artistId))",
            )
            listOf(
                "INSERT INTO artist VALUES ('LAAbcdefgh', 'Boards of Canada', 1), ('LAGuestxyz', 'Guest', 1), " +
                    "('LAAbc12345', 'Modern Local', 1), ('UCAcrozzzz', 'CorsairAZ', 0), ('UCmodern12', 'Modern Channel', 0)",
                "INSERT INTO song VALUES ('mixed', NULL, 0), ('channel', NULL, 0), ('deliberate', 'My Artist', 0), " +
                    "('local', NULL, 1), ('localMixed', NULL, 1), ('ordinary', NULL, 0), ('modernLocal', NULL, 0)",
                "INSERT INTO song_artist_map VALUES ('mixed', 'LAGuestxyz', 1), ('mixed', 'LAAbcdefgh', 0), " +
                    "('mixed', 'UCAcrozzzz', 2), ('mixed', 'UCmodern12', 0), ('channel', 'UCAcrozzzz', 0), " +
                    "('deliberate', 'LAAbcdefgh', 0), ('deliberate', 'UCAcrozzzz', 0), ('local', 'LAAbcdefgh', 0), " +
                    "('localMixed', 'LAAbcdefgh', 0), ('localMixed', 'UCAcrozzzz', 0), " +
                    "('ordinary', 'LAAbcdefgh', 0), ('ordinary', 'UCAcrozzzz', 1), " +
                    "('modernLocal', 'LAAbc12345', 0), ('modernLocal', 'UCAcrozzzz', 0)",
            ).forEach(connection::execSQL)

            fun customArtist(id: String): String? =
                connection.prepare("SELECT customArtist FROM song WHERE id = ?").use { statement ->
                    statement.bindText(1, id)
                    assertTrue(statement.step())
                    if (statement.isNull(0)) null else statement.getText(0)
                }

            connection.recoverLegacyArtistEdits()
            assertEquals("Boards of Canada, Guest", customArtist("mixed"))
            assertNull(customArtist("channel"))
            assertEquals("My Artist", customArtist("deliberate"))
            assertNull(customArtist("local"))
            assertNull(customArtist("localMixed"))
            assertNull(customArtist("ordinary"))
            assertNull(customArtist("modernLocal"))

            connection.execSQL("UPDATE song SET customArtist = NULL WHERE id = 'mixed'")
            connection.recoverLegacyArtistEdits()
            assertNull(customArtist("mixed"))

            connection.invalidateLegacyArtistEditRepair()
            connection.recoverLegacyArtistEdits()
            assertEquals("Boards of Canada, Guest", customArtist("mixed"))
            assertEquals("My Artist", customArtist("deliberate"))
            assertNull(customArtist("localMixed"))
            assertNull(customArtist("ordinary"))
            assertNull(customArtist("modernLocal"))
        }
    }
}
