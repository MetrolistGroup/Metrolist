package com.metrolist.android.onboarding

import android.database.sqlite.SQLiteDatabase
import androidx.room3.useReaderConnection
import com.metrolist.shared.db.DATABASE_VERSION
import com.metrolist.shared.db.checkAndroidDatabaseVersion
import com.metrolist.shared.db.getDatabaseBuilder
import com.metrolist.shared.settings.Settings
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class LegacyMigrationRecoveryTest {
    @Test
    fun unsupportedLegacyLibraryReopensRecoveryAfterCompletedSetup() =
        runBlocking {
            val context = RuntimeEnvironment.getApplication()
            Settings.replaceSharedForTest(Settings(MapSettings()))
            val original = context.getDatabasePath("song.db")
            val recoveryRoot = File(context.filesDir, "legacy-library-recovery")
            try {
                OnboardingManager(context, hasLegacyInstallation = false).complete()
                original.parentFile?.mkdirs()
                SQLiteDatabase.openOrCreateDatabase(original, null).use { db ->
                    requireNotNull(LegacyMigrationRecoveryTest::class.java.getResourceAsStream("/db/legacy-v26.sql"))
                        .bufferedReader()
                        .useLines { lines ->
                            lines.filter { it.isNotBlank() && !it.startsWith("--") }.forEach(db::execSQL)
                        }
                    db.execSQL(
                        "INSERT INTO song (id, title, duration, liked, totalPlayTime, isLocal) " +
                            "VALUES ('song', 'Keep my music', 240, 1, 30000, 0)",
                    )
                    db.execSQL("INSERT INTO playlist (id, name, isEditable) VALUES ('playlist', 'Keep my playlist', 1)")
                    db.execSQL("INSERT INTO playlist_song_map (playlistId, songId, position) VALUES ('playlist', 'song', 0)")
                }
                val bytes = original.readBytes()
                val migration = LegacyInstallMigration(context)
                assertTrue(migration.hasLegacyInstallation())
                val onboarding = OnboardingManager(context, migration.hasLegacyInstallation())
                assertFalse(onboarding.isComplete)
                assertFalse(OnboardingManager(context, hasLegacyInstallation = false).isComplete)
                assertArrayEquals(bytes, original.readBytes())

                assertTrue(migration.migrate().isFailure)
                assertArrayEquals(bytes, original.readBytes())
                assertFalse(onboarding.isComplete)
                migration.startFresh().getOrThrow()
                assertFalse(migration.hasLegacyInstallation())
                val recovery = requireNotNull(LegacyInstallMigration.latestRecoveryCopy(context))
                assertArrayEquals(bytes, recovery.readBytes())
                SQLiteDatabase.openDatabase(recovery.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    db.rawQuery("SELECT songId FROM playlist_song_map WHERE playlistId = 'playlist'", null).use { cursor ->
                        assertTrue(cursor.moveToFirst())
                        assertEquals("song", cursor.getString(0))
                    }
                }
                onboarding.complete()
                assertTrue(OnboardingManager(context, hasLegacyInstallation = false).isComplete)
            } finally {
                context.deleteDatabase("song.db")
                context.deleteSharedPreferences("metrolist_onboarding")
                recoveryRoot.deleteRecursively()
                Settings.replaceSharedForTest(null)
            }
        }

    @Test
    fun currentKmpDatabaseIsNotOfferedForLegacyMigration() =
        runBlocking {
            val context = RuntimeEnvironment.getApplication()
            val database = getDatabaseBuilder(context).build()
            try {
                database.useReaderConnection { }
                assertFalse(LegacyInstallMigration(context).hasLegacyInstallation())
            } finally {
                database.close()
                context.deleteDatabase("song.db")
            }
        }

    @Test
    fun unreadableLibraryCanBePreservedWhileSetupContinuesWithAnEmptyDatabase() =
        runBlocking {
            val context = RuntimeEnvironment.getApplication()
            Settings.replaceSharedForTest(Settings(MapSettings()))
            val original = context.getDatabasePath("song.db")
            val recoveryRoot = File(context.filesDir, "legacy-library-recovery")
            try {
                original.parentFile?.mkdirs()
                val bytes = "unreadable legacy database".toByteArray()
                original.writeBytes(bytes)
                checkAndroidDatabaseVersion(context)
                assertArrayEquals(bytes, original.readBytes())
                assertFalse(OnboardingManager(context, hasLegacyInstallation = false).isComplete)
                val migration = LegacyInstallMigration(context)
                assertTrue(migration.hasLegacyInstallation())
                assertTrue(migration.migrate().isFailure)
                migration.startFresh().getOrThrow()
                assertFalse(migration.hasLegacyInstallation())
                val recovery = recoveryRoot.listFiles()!!.single()
                assertArrayEquals(bytes, File(recovery, "song.db").readBytes())
                SQLiteDatabase.openDatabase(original.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    assertEquals(DATABASE_VERSION, db.version)
                    db.rawQuery("SELECT COUNT(*) FROM song", null).use { cursor ->
                        assertTrue(cursor.moveToFirst())
                        assertEquals(0, cursor.getInt(0))
                    }
                }
            } finally {
                context.deleteDatabase("song.db")
                recoveryRoot.deleteRecursively()
                Settings.replaceSharedForTest(null)
            }
        }
}
