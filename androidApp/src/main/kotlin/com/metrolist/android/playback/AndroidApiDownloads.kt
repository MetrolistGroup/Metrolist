package com.metrolist.android.playback

import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.remoteapi.ApiDownload
import com.metrolist.shared.remoteapi.ApiDownloadState
import com.metrolist.shared.remoteapi.ApiDownloads

/** Gives the remote API the downloads that the download screens show. */
class AndroidApiDownloads(
    private val database: MusicDatabase,
    private val manager: SongDownloadManager,
) : ApiDownloads {
    override suspend fun list(): List<ApiDownload> {
        val requests =
            manager.requests.value.mapNotNull { request ->
                request.apiState?.let { state ->
                    request.song.toDownload(
                        state,
                        progress =
                            request.totalBytes
                                ?.takeIf { it > 0 && state == ApiDownloadState.DOWNLOADING }
                                ?.let { request.downloadedBytes.toFloat() / it },
                    )
                }
            }
        val unfinished = requests.mapTo(mutableSetOf()) { it.videoId }
        val finished = database.dao().storedDownloadSongs().filterNot { it.id in unfinished }
        return requests + finished.map { it.toSongItem().toDownload(ApiDownloadState.DOWNLOADED) }
    }

    override suspend fun start(songs: List<SongItem>): Boolean = manager.downloadAll(songs) > 0

    override suspend fun retryFailed(videoIds: Set<String>?) {
        if (videoIds == null) manager.retryFailed().join() else videoIds.forEach { manager.retryFailed(it).join() }
    }

    override suspend fun cancel(videoIds: Set<String>?) {
        if (videoIds == null) {
            manager.cancelAll().join()
            manager.dismissFailed().join()
            return
        }
        manager.requests.value
            .filter { it.song.id in videoIds && it.apiState != null }
            .forEach { manager.cancel(it.song).join() }
    }

    override suspend fun remove(videoIds: Set<String>): Set<String> =
        database
            .dao()
            .getSongsByIds(videoIds.toList())
            .map { it.toSongItem() }
            .filter { manager.removeDownload(it) }
            .mapTo(mutableSetOf()) { it.id }

    private val DownloadRequest.apiState: ApiDownloadState?
        get() =
            when (state) {
                DownloadQueueState.QUEUED -> ApiDownloadState.QUEUED
                DownloadQueueState.RUNNING -> ApiDownloadState.DOWNLOADING
                DownloadQueueState.PAUSED -> ApiDownloadState.PAUSED
                DownloadQueueState.FAILED -> ApiDownloadState.FAILED
                DownloadQueueState.PREVIOUSLY_FAILED, DownloadQueueState.COMPLETED, DownloadQueueState.CANCELLED -> null
            }

    private fun SongItem.toDownload(
        state: ApiDownloadState,
        progress: Float? = null,
    ) = ApiDownload(id, title, state, artists.joinToString(", ") { it.name }, progress)
}
