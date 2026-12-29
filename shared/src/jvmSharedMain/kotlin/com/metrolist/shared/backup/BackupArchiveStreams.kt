package com.metrolist.shared.backup

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room3.RoomDatabase
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.PortableSettings
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** Copies this backup entry to [output] and fails once it exceeds [limit], whatever size the archive declares. */
fun InputStream.copyLimited(
    output: OutputStream,
    limit: Long,
    onChunk: () -> Unit = {},
): Long {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0L
    while (true) {
        onChunk()
        val read = read(buffer)
        if (read < 0) break
        total += read
        check(total <= limit) { "Backup entry is too large" }
        output.write(buffer, 0, read)
    }
    return total
}

fun InputStream.readLimited(limit: Long): ByteArray =
    ByteArrayOutputStream().use { output ->
        copyLimited(output, limit)
        output.toByteArray()
    }

fun InputStream.discard(limit: Long): Long =
    copyLimited(
        // OutputStream.nullOutputStream needs Android API 33.
        object : OutputStream() {
            override fun write(value: Int) = Unit

            override fun write(
                bytes: ByteArray,
                offset: Int,
                length: Int,
            ) = Unit
        },
        limit,
    )

/** Reads the DataStore file that Metrolist 13 and older put in their backups. */
suspend fun readLegacySettings(file: File): PortableSettings {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    return try {
        val store = PreferenceDataStoreFactory.create(scope = scope) { file }
        val values =
            store.data
                .first()
                .asMap()
                .mapKeys { it.key.name }
        Settings.shared.portableSettingsFromLegacy(values).also(Settings.shared::validatePortableSettings)
    } finally {
        scope.cancel()
    }
}

/** Opens a restored database, which throws when its contents are unusable, and returns its liked songs. */
fun verifyRestoredDatabaseOpens(builder: RoomDatabase.Builder<MusicDatabase>): List<SongItem> {
    val restored = builder.build()
    return try {
        runBlocking {
            restored.dao().eventCount().first()
            restored
                .dao()
                .likedSongsByCreateDateAsc()
                .first()
                .map { it.toSongItem() }
        }
    } finally {
        restored.close()
    }
}
