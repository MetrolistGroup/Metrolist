package com.metrolist.desktop.storage

import androidx.compose.runtime.snapshotFlow
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.OfflineSongAvailability
import com.metrolist.shared.db.upsertHistorySong
import com.metrolist.shared.db.withDatabaseTransaction
import com.metrolist.shared.playback.ffmpeg.DirectPlaybackCache
import com.metrolist.shared.playback.playbackAudioQuality
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.youtube.playback.playbackSessionIdentityFingerprint
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.merge

internal data class SongOfflineSnapshot(
    val downloadedIds: Set<String> = emptySet(),
    val cachedIds: Set<String> = emptySet(),
)

internal fun desktopSongOfflineSnapshot(
    downloads: List<DownloadedFile>,
    cachedIds: Set<String>,
    downloadPath: (String) -> String? = DownloadManager::getLocalAudioPath,
    cachePath: (String) -> String? = SongCacheManager::getCachedFilePath,
): SongOfflineSnapshot =
    SongOfflineSnapshot(
        downloadedIds = downloads.mapNotNullTo(mutableSetOf()) { it.songId.takeIf { id -> downloadPath(id) != null } },
        cachedIds = cachedIds.filterTo(mutableSetOf()) { cachePath(it) != null },
    )

internal fun desktopSongOfflineAvailability(
    database: MusicDatabase,
    downloads: () -> List<DownloadedFile> = { DownloadManager.downloadedFiles.value },
    cachedIds: () -> Set<String> = { SongCacheManager.cachedSongIds.value },
    sessionCachedIds: () -> Set<String> = {
        SongCacheManager.allSessionPreCachedSongIds(
            sessionFingerprint = GlobalYouTube.innerTube.sessionSnapshot().playbackSessionIdentityFingerprint(),
        )
    },
    downloadPath: (String) -> String? = DownloadManager::getLocalAudioPath,
    cachePath: (String) -> String? = SongCacheManager::getCachedFilePath,
): OfflineSongAvailability =
    object : OfflineSongAvailability {
        override val changes =
            combine(
                DownloadManager.downloadedFiles,
                SongCacheManager.cachedSongIds,
                DirectPlaybackCache.changes,
                merge(GlobalYouTube.innerTube.sessionFlow, GlobalYouTube.regionApplied),
                snapshotFlow { playbackAudioQuality() to Settings.shared.devtoolsPlaybackClient },
            ) { _, _, _, _, _ -> }

        override suspend fun songIds(): Set<String> {
            val indexedDownloads = downloads()
            val snapshot = desktopSongOfflineSnapshot(indexedDownloads, cachedIds(), downloadPath, cachePath)
            restoreDownloadedSongs(database, indexedDownloads.filter { it.songId in snapshot.downloadedIds })
            return snapshot.downloadedIds + snapshot.cachedIds + sessionCachedIds()
        }
    }

internal suspend fun restoreDownloadedSongs(
    database: MusicDatabase,
    downloads: List<DownloadedFile>,
) {
    database.withDatabaseTransaction {
        val dao = database.dao()
        downloads.forEach { download ->
            if (dao.getSongById(download.songId) == null) {
                dao.upsertHistorySong(download.toSongItem())
                dao.updateDownloadedInfo(download.songId, true, null)
            }
        }
    }
}
