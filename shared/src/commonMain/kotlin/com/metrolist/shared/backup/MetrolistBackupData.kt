/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.backup

import com.metrolist.shared.constants.DatabaseLikesRecoveryVersionKey
import com.metrolist.shared.constants.LikedSongsOrderAccountKey
import com.metrolist.shared.db.DATABASE_VERSION
import com.metrolist.shared.model.MusicVideoType
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isVideoType
import com.metrolist.shared.model.parseMusicVideoType
import com.metrolist.shared.settings.PortableSetting
import com.metrolist.shared.settings.PortableSettings
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

private val metrolistJson = Json { ignoreUnknownKeys = true }

/** Files next to the database in a Metrolist backup that a merge reads. */
internal val METROLIST_MERGE_ENTRIES = setOf(BACKUP_MANIFEST_ENTRY, BACKUP_SETTINGS_ENTRY)

/** Returns false when Metrolist did not write the manifest, and throws when this version cannot read the backup. */
internal fun isReadableMetrolistBackup(manifest: String?): Boolean {
    val parsed =
        try {
            manifest?.let { metrolistJson.decodeFromString<BackupManifest>(it) } ?: return false
        } catch (_: SerializationException) {
            // Other apps may use the same file name.
            return false
        }
    parsed.requireSupportedFormat()
    parsed.databaseVersion?.let { requireSupportedBackupDatabaseVersion(it, DATABASE_VERSION) }
    return true
}

/** Applies the likes from a version 14 backup, which keeps them in its settings instead of the database. */
internal fun ForeignLibrary.withMetrolistLikes(settings: String?): ForeignLibrary {
    if (family != ForeignLibraryFamily.INNERTUNE || settings == null) return this
    val values: Map<String, String>
    val likes: List<SongItem>
    try {
        values = metrolistJson.decodeFromString<PortableSettings>(settings).entries.associate(PortableSetting::toPair)
        likes = metrolistJson.decodeFromString(values[LIKED_SONGS_SETTING_KEY] ?: return this)
    } catch (error: SerializationException) {
        throw BackupValidationException(BackupValidationFailure.INVALID_DATA, error)
    }
    val stored = songs.associateBy(ForeignSong::id)
    val liked =
        likes.filterNot(SongItem::isLocal).distinctBy(SongItem::id).map { item ->
            val song = stored[item.id]
            // The list order is the like order, so no per-song like date may override it.
            (song ?: item.toForeignSong()).copy(liked = true, likedAt = null, inLibraryAt = song?.inLibraryAt ?: song?.likedAt)
        }
    val likedIds = liked.mapTo(hashSetOf(), ForeignSong::id)
    val databaseLikesPending = values.hasUnrecoveredDatabaseLikes()
    val others =
        songs.filterNot { it.id in likedIds }.map {
            if (databaseLikesPending) it else it.copy(liked = false, likedAt = null)
        }
    return copy(songs = liked + others)
}

private fun PortableSetting.toPair() = key to value

// Early version 14 builds left signed-out likes in the database until a later update copied them into the settings.
private fun Map<String, String>.hasUnrecoveredDatabaseLikes(): Boolean {
    val orderAccount = this[LikedSongsOrderAccountKey].orEmpty()
    val signedIn =
        !this["innerTubeCookie"].isNullOrBlank() || !this["dataSyncId"].isNullOrBlank() ||
            (orderAccount.isNotBlank() && !orderAccount.startsWith("signed-out|"))
    return !signedIn && (this[DatabaseLikesRecoveryVersionKey]?.toIntOrNull() ?: 0) == 0
}

private fun SongItem.toForeignSong() =
    ForeignSong(
        id = id,
        title = canonicalTitle ?: title,
        artists = (canonicalArtists ?: artists).map { ForeignArtist(it.id, it.name) },
        albumId = album?.id,
        albumName = album?.name,
        durationSeconds = duration?.toInt()?.takeIf { it > 0 },
        thumbnailUrl = thumbnail,
        explicit = isExplicit,
        isVideo = isVideoType(musicVideoType),
        isUploaded = isUploaded,
        isEpisode = parseMusicVideoType(musicVideoType) == MusicVideoType.PODCAST_EPISODE,
    )
