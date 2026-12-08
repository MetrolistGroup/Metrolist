package com.metrolist.shared.db

import androidx.sqlite.execSQL
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HistoryIndexMigrationTest {
    @Test
    fun migrationPreservesRowsAndIndexesBrowseAndProvenanceLookups() =
        runBlocking {
            val directory = Files.createTempDirectory("history-indexes")
            val path = directory.resolve("music.db")
            createHistoricalLibrary(path.toString(), 55, JdbcSQLiteDriver())
            JdbcSQLiteDriver().open(path.toString()).use { connection ->
                connection.execSQL(
                    "INSERT INTO history_provenance (source, legacyId, songId, playedAt, eventId) VALUES ('legacy', 7, 'song', 1000, 1)",
                )
                connection.execSQL("INSERT INTO playlist (id, name, browseId) VALUES ('local', 'Playlist', 'remote')")
                connection.execSQL("INSERT INTO playlist_song_map (playlistId, songId, position) VALUES ('local', 'song', 0)")
            }
            val migrated = getDesktopDatabaseBuilder(path.toFile()).build()
            try {
                assertEquals(1, migrated.dao().eventCount().first())
                assertEquals("local", migrated.dao().findPlaylistEntity("remote")?.id)
                assertEquals(
                    listOf("song"),
                    migrated
                        .dao()
                        .playlistSongs("local")
                        .first()
                        .map { it.song.id },
                )
            } finally {
                migrated.close()
            }
            try {
                JdbcSQLiteDriver().open(path.toString()).use { connection ->
                    fun plan(sql: String): String =
                        connection.prepare("EXPLAIN QUERY PLAN $sql").use {
                            buildList { while (it.step()) add(it.getText(3)) }.joinToString("\n")
                        }
                    assertTrue(
                        plan("SELECT * FROM playlist WHERE id = 'remote' OR browseId = 'remote'").contains("index_playlist_browseId"),
                    )
                    assertTrue(
                        plan("SELECT * FROM history_provenance WHERE source != 'old' AND legacyId = 7 AND songId = 'song'")
                            .contains("index_history_provenance_legacyId_songId"),
                    )
                    val pagePlan =
                        plan(
                            "SELECT * FROM event WHERE timestamp <= 1000 AND (timestamp < 1000 OR id < 10) ORDER BY timestamp DESC, id DESC LIMIT 100",
                        )
                    assertTrue(pagePlan.contains("SEARCH event USING INDEX index_event_timestamp"), pagePlan)
                    connection.prepare("PRAGMA user_version").use {
                        it.step()
                        assertEquals(DATABASE_VERSION.toLong(), it.getLong(0))
                    }
                }
            } finally {
                directory.toFile().deleteRecursively()
            }
        }
}
