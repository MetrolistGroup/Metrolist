package com.metrolist.desktop.storage

import com.metrolist.shared.model.SongItem
import com.metrolist.shared.remoteapi.ApiDownload
import com.metrolist.shared.remoteapi.ApiDownloadState
import com.metrolist.shared.remoteapi.ApiDownloads
import kotlinx.coroutines.CancellationException

/** Gives the remote API the downloads that the download screens show. */
object DesktopApiDownloads : ApiDownloads {
    override suspend fun list(): List<ApiDownload> {
        val files = DownloadManager.downloadedFiles.value.associateBy { it.songId }
        val titles = DownloadManager.downloadTitles.value
        val progress = DownloadManager.downloadProgress.value
        return DownloadManager.downloadStates.value.mapNotNull { (id, state) ->
            val file = files[id]
            ApiDownload(
                videoId = id,
                title = file?.title ?: titles[id].orEmpty(),
                artists = file?.artist,
                state =
                    when (state) {
                        DownloadState.NOT_DOWNLOADED -> return@mapNotNull null
                        DownloadState.QUEUED -> ApiDownloadState.QUEUED
                        DownloadState.DOWNLOADING -> ApiDownloadState.DOWNLOADING
                        DownloadState.DOWNLOADED -> ApiDownloadState.DOWNLOADED
                        DownloadState.FAILED -> ApiDownloadState.FAILED
                    },
                progress = progress[id].takeIf { state == DownloadState.DOWNLOADING },
            )
        }
    }

    override suspend fun start(songs: List<SongItem>): Boolean {
        DownloadManager.downloadAll(songs)
        return true
    }

    override suspend fun retryFailed(videoIds: Set<String>?) {
        if (videoIds == null) DownloadManager.retryAllFailedDownloads() else videoIds.forEach(DownloadManager::retryFailedDownload)
    }

    override suspend fun cancel(videoIds: Set<String>?) {
        if (videoIds == null) return DownloadManager.stopActiveDownloads()
        videoIds.forEach(DownloadManager::dismissFailedDownload)
        // A song that finished after the list was read stays.
        DownloadManager.deleteDownloadsAndAwait(videoIds.filter { DownloadManager.downloadStates.value[it].isUnfinished })
    }

    override suspend fun remove(videoIds: Set<String>): Set<String> {
        // Reports a file that could not be deleted through the state, which keeps that song.
        runCatching { DownloadManager.deleteDownloadsAndAwait(videoIds) }
            .onFailure { if (it is CancellationException) throw it }
        return videoIds.filterNotTo(mutableSetOf(), DownloadManager::isDownloaded)
    }

    private val DownloadState?.isUnfinished: Boolean
        get() = this == DownloadState.QUEUED || this == DownloadState.DOWNLOADING
}
