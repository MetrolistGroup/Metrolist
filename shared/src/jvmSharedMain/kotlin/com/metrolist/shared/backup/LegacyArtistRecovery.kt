package com.metrolist.shared.backup

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import com.metrolist.shared.auth.hasSupportedYouTubeAuthCookie
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.Song
import com.metrolist.shared.db.withDatabaseTransaction
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.viewmodels.currentLibraryAccountKey
import com.metrolist.shared.viewmodels.libraryAccountKey
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

// The Android 13.7 editor created local artists. The shared schema also has a version 38 with a different identity.
private val v13Database = BackupDatabaseInfo(38, "bcf76ed36a3cb785f239e5cfbd28440e")

class ArtistRecoveryAccountMismatch : IllegalArgumentException()

data class LegacyArtistEdit(
    val songId: String,
    val title: String,
    val currentArtists: String,
    val savedArtists: String,
)

class LegacyArtistRecovery internal constructor(
    private val database: MusicDatabase,
    private val account: String,
    val edits: List<LegacyArtistEdit>,
) {
    fun isCurrentAccount(): Boolean =
        Settings.shared.run {
            !credentialsPending && dataSyncId.isNotBlank() && hasSupportedYouTubeAuthCookie(innerTubeCookie) &&
                currentLibraryAccountKey() == account
        }

    suspend fun applySelected(songIds: Set<String>): Int =
        database.withDatabaseTransaction {
            if (!isCurrentAccount()) throw ArtistRecoveryAccountMismatch()
            val selected = edits.filter { it.songId in songIds }.associateBy { it.songId }
            val updated =
                database.dao().getSongsByIds(selected.keys.toList()).sumOf { song ->
                    val edit = selected.getValue(song.id)
                    if (song.preview(edit.savedArtists) == edit) {
                        database.dao().recoverArtistEdit(song.id, edit.savedArtists)
                    } else {
                        0
                    }
                }
            if (!isCurrentAccount()) throw ArtistRecoveryAccountMismatch()
            updated
        }
}

private fun Song.preview(saved: String): LegacyArtistEdit? {
    if (song.isLocal || song.isUploaded || song.isEpisode || song.customTitle != null || song.customArtist != null) return null
    val current = orderedArtists.joinToString(", ") { it.name }
    return if (current == saved) null else LegacyArtistEdit(id, title, current, saved)
}

suspend fun MusicDatabase.previewLegacyArtistEdits(
    input: InputStream,
    stagingDirectory: File,
    driver: SQLiteDriver,
): LegacyArtistRecovery {
    val account = currentLibraryAccountKey()
    val saved =
        withImportStagingDirectory(stagingDirectory) { directory ->
            val file = File(directory, BACKUP_DATABASE_ENTRY)
            if (extractArtistBackup(input, file) != account) throw ArtistRecoveryAccountMismatch()
            driver.open(file.path).use { it.readArtistEdits() }
        }
    val edits =
        dao().getSongsByIds(saved.keys.toList()).mapNotNull { it.preview(saved.getValue(it.id)) }.sortedBy { it.title }
    return LegacyArtistRecovery(this, account, edits).also {
        if (!it.isCurrentAccount()) throw ArtistRecoveryAccountMismatch()
    }
}

private fun extractArtistBackup(
    input: InputStream,
    file: File,
): String {
    val seen = mutableSetOf<String>()
    var account: String? = null
    var total = 0L
    ZipInputStream(input.buffered()).use { zip ->
        while (true) {
            val name = zip.nextEntry?.name ?: break
            require(seen.add(name) && seen.size <= BackupArchiveLimits.ENTRY_COUNT)
            total +=
                when (name) {
                    LEGACY_SETTINGS_ENTRY -> {
                        val bytes = zip.readLimited(BackupArchiveLimits.SETTINGS_BYTES)
                        val preferences = decodeLegacyPreferences(bytes)
                        val id = preferences["dataSyncId"] as? String
                        val user = preferences["innerTubeAuthUser"] as? String
                        if (id.isNullOrBlank() || user.isNullOrBlank()) throw ArtistRecoveryAccountMismatch()
                        account = libraryAccountKey(id, "", user)
                        bytes.size.toLong()
                    }

                    BACKUP_DATABASE_ENTRY, "$BACKUP_DATABASE_ENTRY-wal" -> {
                        File(file.parentFile, name).outputStream().use { zip.copyLimited(it, BackupArchiveLimits.DATABASE_BYTES) }
                    }

                    "$BACKUP_DATABASE_ENTRY-shm" -> {
                        zip.discard(BackupArchiveLimits.DATABASE_BYTES)
                    }

                    BACKUP_MANIFEST_ENTRY, BACKUP_SETTINGS_ENTRY -> {
                        error("Expected a version 13 backup")
                    }

                    else -> {
                        zip.discard(BackupArchiveLimits.UNKNOWN_ENTRY_BYTES)
                    }
                }
            requireBackupSize(total, BackupArchiveLimits.TOTAL_UNCOMPRESSED_BYTES)
        }
    }
    require(file.isFile)
    return requireNotNull(account)
}

private fun SQLiteConnection.readArtistEdits(): Map<String, String> {
    require(readBackupDatabaseInfo(this) == v13Database)
    // Reject the whole credit list if even one artist is missing, linked, or out of sequence.
    val query =
        """
        SELECT songId, group_concat(name, ', ') FROM (
            SELECT m.songId, m.position, a.name,
                   a.isLocal = 1 AND a.channelId IS NULL AND a.isPodcastChannel = 0
                   AND a.id GLOB 'LA????????' AND substr(a.id, 3) NOT GLOB '*[^a-zA-Z]*'
                   AND trim(a.name) <> '' AS edited
            FROM song_artist_map m JOIN song s ON s.id = m.songId
            LEFT JOIN artist a ON a.id = m.artistId
            WHERE s.isLocal = 0 AND s.isUploaded = 0 AND s.isEpisode = 0
            ORDER BY m.songId, m.position
        ) GROUP BY songId
        HAVING count(*) = sum(CASE WHEN edited THEN 1 ELSE 0 END)
           AND min(position) = 0 AND max(position) = count(*) - 1 AND count(DISTINCT position) = count(*)
        """.trimIndent()
    return buildMap {
        prepare(query).use { rows ->
            while (rows.step()) {
                val id = rows.getText(0)
                if (isYouTubeVideoId(id)) put(id, rows.getText(1))
            }
        }
    }
}
