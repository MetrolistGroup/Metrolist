package com.metrolist.shared.db

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MixingMigrationTest {
    @Test
    fun migrationCreatesTheAnalysisAndTransitionTables() =
        runBlocking<Unit> {
            val connection = JdbcSQLiteDriver().open(":memory:")
            try {
                MIGRATION_72_73.migrate(connection)
                connection
                    .prepare("INSERT INTO song_analysis VALUES ('s', 120.0, 1.0, NULL, 0.0, '[]', '[]', 'test', 1, NULL)")
                    .use { it.step() }
                connection
                    .prepare(
                        "INSERT INTO mixing_transition (playlistId, fromSongId, toSongId, outgoingStartMs, incomingStartMs, bars, " +
                            "presetId, updatedAt) VALUES ('p', 's', 'n', 1, 2, 8, 'smooth', 3)",
                    ).use { it.step() }
                MIGRATION_73_74.migrate(connection)
                connection.prepare("SELECT bpm, vocals FROM song_analysis WHERE songId = 's'").use {
                    assertTrue(it.step())
                    assertEquals(120.0, it.getDouble(0))
                    assertTrue(it.isNull(1))
                }
                connection.prepare("SELECT beatMatch, volumeStyle, customCurves FROM mixing_transition").use {
                    assertTrue(it.step())
                    assertEquals(1L, it.getLong(0))
                    assertTrue(it.isNull(1))
                    assertTrue(it.isNull(2))
                }
            } finally {
                connection.close()
            }
        }
}
