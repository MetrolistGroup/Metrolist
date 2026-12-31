/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.playback

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.system.ErrnoException
import android.system.OsConstants
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.metrolist.android.MainActivity
import com.metrolist.android.R
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.StreamResolveException
import com.metrolist.innertubex.sabr.SabrProtocolException
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.KIND_DOWNLOAD
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.network.OfflineModeException
import com.metrolist.shared.playback.IncompleteAudioDownloadException
import com.metrolist.shared.playback.findPlaybackHttpStatusCode
import com.metrolist.shared.playback.playbackAudioQuality
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.storage.DownloadedAlbums
import com.metrolist.shared.storage.DownloadedPlaylists
import com.metrolist.shared.storage.PlaylistDownloadBatch
import com.metrolist.shared.storage.PlaylistSubscription
import com.metrolist.shared.storage.trackedDownloadPlaylistId
import com.metrolist.shared.youtube.extraction.models.toContentHints
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import com.metrolist.shared.youtube.playback.PlaybackResource
import com.metrolist.shared.youtube.playback.WebPoTokenHealth
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap

class SongDownloadManager(
    private val context: Context,
    private val audioCacheManager: AudioCacheManager,
    private val database: MusicDatabase,
) {
    private val activeDownloads = ConcurrentHashMap<String, DownloadTask>()
    private val queueLock = Any()
    private var cancellationRevision = 0L
    private val json = Json { ignoreUnknownKeys = true }

    private val requestState = MutableStateFlow<List<DownloadRequest>>(emptyList())
    internal val requests = requestState.asStateFlow()
    private val workerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val persistence =
        DownloadQueuePersistence(workerScope) { requests ->
            Settings.shared.downloadQueueJson = if (requests.isEmpty()) "" else json.encodeToString(requests)
        }

    private val queueRestored = workerScope.async { requestState.value = restoreQueue() }

    internal suspend fun flushQueue() {
        queueRestored.await()
        persistence.flush()
    }

    private fun readQueue(): List<DownloadRequest> = requestState.value

    // Queued songs that need the internet while offline mode blocks it. Songs in the cache still download from there.
    private val waitingForInternet = mutableSetOf<String>()

    init {
        workerScope.launch {
            PlaybackNetworkStateStore.blocked.collect { blocked ->
                if (blocked) return@collect
                val waited =
                    synchronized(queueLock) { waitingForInternet.isNotEmpty().also { waitingForInternet.clear() } }
                if (waited && hasRunnableDownloads()) DownloadService.start(context)
            }
        }
    }

    fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun pauseAll() = pause(null)

    fun pause(songId: String?) =
        workerScope.launch {
            queueRestored.await()
            synchronized(queueLock) {
                if (songId == null) cancellationRevision++
                writeQueue(changeDownloadQueueState(readQueue(), songId, DownloadQueueState.PAUSED))
                activeDownloads.values.filter { songId == null || it.songId == songId }.forEach { it.control.cancel() }
            }
            persistence.flush()
            showAggregateNotification(force = true)
        }

    fun resumeAll() = resume(null)

    fun resume(songId: String?) =
        workerScope.launch {
            queueRestored.await()
            synchronized(queueLock) {
                writeQueue(changeDownloadQueueState(readQueue(), songId, DownloadQueueState.QUEUED))
            }
            showAggregateNotification(force = true)
            persistence.flush()
            DownloadService.start(context)
        }

    fun cancel(song: SongItem) =
        workerScope.launch {
            queueRestored.await()
            synchronized(queueLock) {
                // Automatic batches skip this song's CANCELLED entry without dropping the other songs.
                writeQueue(cancelDownloadQueue(readQueue(), song))
                activeDownloads[song.id]?.control?.cancel()
            }
            persistence.flush()
            showAggregateNotification(force = true)
        }

    suspend fun removeDownload(song: SongItem): Boolean = removeDownload(song, reconcileCollections = true)

    private suspend fun removeDownload(
        song: SongItem,
        reconcileCollections: Boolean,
    ): Boolean {
        cancel(song).join()
        persistence.flush()
        val removed = audioCacheManager.removeDownload(song.id)
        if (reconcileCollections) reconcileTrackedCollections(setOf(song.id))
        return removed
    }

    suspend fun removeDownloads(songs: List<SongItem>): Set<String> {
        if (songs.isEmpty()) return emptySet()
        val removedIds = mutableSetOf<String>()
        for (song in songs) {
            if (removeDownload(song, reconcileCollections = false)) {
                removedIds += song.id
            }
        }
        reconcileTrackedCollections(songs.mapTo(mutableSetOf()) { it.id })
        return removedIds
    }

    suspend fun reconcileTrackedCollections(removedSongIds: Set<String>) {
        if (removedSongIds.isEmpty() || (DownloadedAlbums.ids().isEmpty() && DownloadedPlaylists.ids().isEmpty())) return
        queueRestored.await()
        val albumSnapshotRevision = DownloadedAlbums.revision()
        val playlistSnapshotRevision = DownloadedPlaylists.revision()
        val pending = synchronized(queueLock) { readQueue().filter { it.isPending }.mapTo(mutableSetOf()) { it.song.id } }
        val remaining =
            withContext(Dispatchers.IO) { database.dao().cachedAudioIdsByKind(KIND_DOWNLOAD).first().toSet() } + pending
        withContext(Dispatchers.IO) {
            DownloadedAlbums.reconcileRemoved(database, removedSongIds, remaining, albumSnapshotRevision)
            DownloadedPlaylists.reconcileRemoved(database, removedSongIds, remaining, playlistSnapshotRevision)
        }
    }

    suspend fun clearDownloads(): Boolean {
        cancelAll(clearHistory = true).join()
        persistence.flush()
        return audioCacheManager.clearDownloads().also { if (it) DownloadedAlbums.clear() }
    }

    suspend fun download(song: SongItem): Boolean = downloadAll(listOf(song)) > 0

    suspend fun downloadAll(
        songs: List<SongItem>,
        playlistId: String? = null,
        albumId: String? = null,
    ): Int {
        // Leaving the requesting screen must not cancel the queue write or service start.
        val revision = synchronized(queueLock) { cancellationRevision }
        return workerScope
            .async {
                queueRestored.await()
                val observed = readQueue()
                val downloadedIds = audioCacheManager.downloadedIds(songs.map { it.id })
                enqueue(
                    pendingPlaylistDownloads(songs, downloadedIds),
                    revision,
                    manualPlaylistId = playlistId?.let(::trackedDownloadPlaylistId),
                    albumId = albumId,
                    hasExistingDownload = downloadedIds.isNotEmpty(),
                    observed = observed,
                )
            }.await()
    }

    suspend fun downloadMissing(
        songs: List<SongItem>,
        playlistId: String,
    ): Int {
        val subscription = DownloadedPlaylists.subscription(playlistId) ?: return 0
        return enqueueMissingTracked(songs, subscription, synchronized(queueLock) { cancellationRevision })
    }

    fun observeTrackedPlaylists(scope: CoroutineScope) {
        DownloadedPlaylists.observe(scope, database) { beginPlaylistDownloadBatch() }
    }

    fun trackPlaylist(playlistId: String) = synchronized(queueLock) { DownloadedPlaylists.track(playlistId) }

    fun stopTrackingPlaylist(playlistId: String) =
        workerScope.launch {
            val id = trackedDownloadPlaylistId(playlistId) ?: return@launch
            queueRestored.await()
            synchronized(queueLock) {
                DownloadedPlaylists.stop(id)
                val stopped = setOf(id)
                val remaining =
                    readQueue().mapNotNull { request ->
                        request.withoutPlaylists(stopped) ?: run {
                            activeDownloads[request.song.id]?.control?.cancel()
                            null
                        }
                    }
                writeQueue(remaining)
            }
            persistence.flush()
            showAggregateNotification(force = true)
        }

    private fun beginPlaylistDownloadBatch(): PlaylistDownloadBatch {
        val revision = synchronized(queueLock) { cancellationRevision }
        return { subscription, songs -> enqueueMissingTracked(songs, subscription, revision) }
    }

    suspend fun syncTrackedPlaylists(): Boolean =
        withContext(Dispatchers.IO) { DownloadedPlaylists.sync(database, beginPlaylistDownloadBatch()) }

    private suspend fun enqueueMissingTracked(
        songs: List<SongItem>,
        subscription: PlaylistSubscription,
        revision: Long,
    ): Int =
        withContext(Dispatchers.IO) {
            val downloadedIds = audioCacheManager.downloadedIds(songs.map { it.id })
            val missing = pendingPlaylistDownloads(songs, downloadedIds)
            enqueue(missing, revision, subscription = subscription)
        }

    fun isTrackingPlaylist(playlistId: String): Boolean = DownloadedPlaylists.contains(playlistId)

    private fun readTrackedPlaylistIds(): Set<String> = DownloadedPlaylists.ids()

    internal suspend fun resetInterruptedDownloads() {
        queueRestored.await()
        synchronized(queueLock) {
            if (readQueue().none { it.state == DownloadQueueState.RUNNING }) return
            writeQueue(
                readQueue().map {
                    if (it.state == DownloadQueueState.RUNNING) {
                        it.copy(state = DownloadQueueState.QUEUED, updatedAt = System.currentTimeMillis())
                    } else {
                        it
                    }
                },
            )
        }
    }

    internal suspend fun hasRunnableDownloads(): Boolean {
        queueRestored.await()
        return synchronized(queueLock) { readQueue().any { it.state.isRunnable && it.song.id !in waitingForInternet } }
    }

    internal fun queuedRequests(): List<DownloadRequest> = synchronized(queueLock) { readQueue() }

    internal suspend fun processNext(resolve: suspend (SongItem, Boolean) -> PlaybackResource? = ::resolvePlaybackResource): Boolean =
        withContext(Dispatchers.IO) {
            queueRestored.await()
            val (request, task, previousTask) =
                synchronized(queueLock) {
                    val next =
                        readQueue()
                            .asSequence()
                            .filter { it.state == DownloadQueueState.QUEUED && it.song.id !in waitingForInternet }
                            .minByOrNull { it.enqueuedAt }
                            ?: return@withContext false
                    val task = DownloadTask(next.song.id, AudioDownloadControl())
                    val previousTask = activeDownloads.putIfAbsent(next.song.id, task)
                    if (previousTask != null) return@synchronized Triple(next, task, previousTask)
                    try {
                        updateRequestLocked(next.song.id) {
                            it.copy(state = DownloadQueueState.RUNNING, updatedAt = System.currentTimeMillis(), lastError = null)
                        }
                    } catch (e: Throwable) {
                        activeDownloads.remove(next.song.id, task)
                        task.completion.complete(Unit)
                        throw e
                    }
                    Triple(next, task, null)
                }
            if (previousTask != null) {
                previousTask.completion.await()
                return@withContext true
            }
            val song = request.song
            var transferStarted = false
            try {
                val currentState = queuedRequests().firstOrNull { it.song.id == song.id }?.state
                if (currentState == null || currentState == DownloadQueueState.CANCELLED || currentState == DownloadQueueState.PAUSED) {
                    return@withContext true
                }
                if (audioCacheManager.isDownloaded(song.id, readSpanProbe = true)) {
                    updateRequest(song.id) { it.copy(state = DownloadQueueState.COMPLETED, updatedAt = System.currentTimeMillis()) }
                    return@withContext true
                }
                showAggregateNotification(force = true)
                PlaybackEventLog.info(PlaybackEventKind.OTHER, "Starting queued audio download.", videoId = song.id)
                transferStarted = true
                val onProgress: (Long, Long?) -> Unit = { downloadedBytes, totalBytes ->
                    task.downloadedBytes = downloadedBytes
                    task.totalBytes = totalBytes
                    publishProgress(task)
                    showAggregateNotification()
                }
                if (!downloadFromCache(song, task.control, onProgress)) {
                    if (PlaybackNetworkStateStore.blocked.value) throw OfflineModeException()
                    downloadWithResourceRefresh(
                        resolve = { refresh -> withAudioDownloadControl(task.control) { resolve(song, refresh) } },
                        isCancelled = { task.control.isCancelled },
                    ) { resource ->
                        try {
                            audioCacheManager.downloadSong(
                                song = song,
                                resource = resource,
                                control = task.control,
                                onProgress = onProgress,
                            )
                        } catch (error: DownloadTransferException) {
                            if (!task.control.isCancelled) {
                                error.findPlaybackHttpStatusCode()?.takeIf { it in 400..599 }?.let { status ->
                                    GlobalYouTubeRepository.streamResolver?.reportPlaybackFailure(
                                        resource.videoId,
                                        resource.clientName,
                                        status,
                                        resource.profileId,
                                        song.toContentHints().forAudioDownload(),
                                    )
                                }
                            }
                            throw error
                        }
                    }
                }
                synchronized(queueLock) {
                    if (!task.control.isCancelled) {
                        updateRequestLocked(song.id) {
                            it.copy(
                                state = DownloadQueueState.COMPLETED,
                                downloadedBytes = task.downloadedBytes,
                                totalBytes = task.totalBytes,
                                updatedAt = System.currentTimeMillis(),
                            )
                        }
                    }
                    showAggregateNotification(force = true)
                }
            } catch (e: Exception) {
                // A cancelled resolver flight must not cancel the queue worker while its own job is still active.
                currentCoroutineContext().ensureActive()
                synchronized(queueLock) {
                    if (!task.control.isCancelled && PlaybackNetworkStateStore.blocked.value) {
                        waitingForInternet += song.id
                        updateRequestLocked(song.id) {
                            it.copy(state = DownloadQueueState.QUEUED, updatedAt = System.currentTimeMillis())
                        }
                        return@withContext true
                    }
                    if (!task.control.isCancelled) {
                        updateRequestLocked(song.id) {
                            it.copy(
                                state = DownloadQueueState.FAILED,
                                updatedAt = System.currentTimeMillis(),
                                attemptCount = it.attemptCount + 1,
                                lastError = downloadFailureCode(e).name,
                            )
                        }
                    }
                    showAggregateNotification(force = true)
                    Timber.tag(TAG).w(e, "download failed songId=%s", song.id)
                    if (!task.control.isCancelled) {
                        PlaybackEventLog.error(PlaybackEventKind.OTHER, "Queued audio download failed.", videoId = song.id, error = e)
                    }
                }
            } finally {
                val removeCancelledDownload =
                    synchronized(queueLock) {
                        if (transferStarted && task.control.isCancelled) {
                            true
                        } else {
                            activeDownloads.remove(song.id, task)
                            task.completion.complete(Unit)
                            false
                        }
                    }
                if (removeCancelledDownload) {
                    try {
                        withContext(NonCancellable) { audioCacheManager.removeDownload(song.id) }
                    } finally {
                        synchronized(queueLock) {
                            activeDownloads.remove(song.id, task)
                            task.completion.complete(Unit)
                        }
                    }
                }
            }
            true
        }

    fun retryFailed() = retryFailed(null)

    fun retryFailed(songId: String?) =
        workerScope.launch {
            queueRestored.await()
            synchronized(queueLock) {
                writeQueue(retryDownloadQueue(readQueue(), songId))
            }
            persistence.flush()
            DownloadService.start(context)
        }

    fun dismissFailed() =
        workerScope.launch {
            queueRestored.await()
            synchronized(queueLock) { writeQueue(readQueue().filterNot { it.state == DownloadQueueState.FAILED }) }
        }

    fun cancelAll() = cancelAll(clearHistory = false)

    private fun cancelAll(clearHistory: Boolean) =
        workerScope.launch {
            queueRestored.await()
            synchronized(queueLock) {
                cancellationRevision++
                val queue = readQueue()
                val pending = queue.filter { it.isPending }
                val stopped = if (clearHistory) readTrackedPlaylistIds() else pending.flatMapTo(mutableSetOf()) { it.playlistIds }
                stopped.forEach(DownloadedPlaylists::stop)
                val cancelled = cancelDownloadQueue(queue)
                val remaining =
                    if (clearHistory) {
                        cancelled.filterNot { it.state == DownloadQueueState.PREVIOUSLY_FAILED }
                    } else {
                        cancelled.mapNotNull { it.withoutPlaylists(stopped) }
                    }
                writeQueue(remaining)
                pending.forEach { activeDownloads[it.song.id]?.control?.cancel() }
            }
            persistence.flush()
        }

    private suspend fun enqueue(
        songs: List<SongItem>,
        revision: Long,
        manualPlaylistId: String? = null,
        subscription: PlaylistSubscription? = null,
        albumId: String? = null,
        hasExistingDownload: Boolean = false,
        observed: List<DownloadRequest>? = null,
    ): Int {
        queueRestored.await()
        val normalizedAlbumId = albumId?.trim()?.takeIf { it.isNotEmpty() }
        if (songs.isEmpty() && (normalizedAlbumId == null || !hasExistingDownload)) return 0
        val added =
            synchronized(queueLock) {
                if (manualPlaylistId != null && manualPlaylistId !in readTrackedPlaylistIds()) return 0
                if (revision != cancellationRevision || subscription?.isActive == false) return 0
                val trackedPlaylistId = subscription?.id ?: manualPlaylistId
                val queue = readQueue()
                val eligible =
                    if (observed != null && observed !== queue) {
                        // A pause or cancellation during the storage check wins over this request.
                        val before = observed.associateBy { it.song.id }
                        val stopped =
                            queue
                                .filter { it.state == DownloadQueueState.PAUSED || it.state == DownloadQueueState.CANCELLED }
                                .filter { it !== before[it.song.id] }
                                .mapTo(mutableSetOf()) { it.song.id }
                        songs.filterNot { it.id in stopped }
                    } else {
                        songs
                    }
                val retained = prepareDownloadBatch(queue)
                val merged =
                    if (eligible.isEmpty()) {
                        retained
                    } else {
                        mergeDownloadQueue(retained, eligible, System.currentTimeMillis(), trackedPlaylistId, syncing = subscription != null)
                    }
                if (merged != retained) {
                    writeQueue(merged)
                }
                if (normalizedAlbumId != null) {
                    val candidateIds = songs.mapTo(mutableSetOf(), SongItem::id)
                    val hasPending = merged.any { it.isPending && it.song.id in candidateIds }
                    if (hasExistingDownload || hasPending) {
                        DownloadedAlbums.track(normalizedAlbumId)
                    }
                }
                if (merged == retained) return 0
                val previous = retained.associateBy { it.song.id }
                merged.count { it.state != previous[it.song.id]?.state }
            }
        persistence.flush()
        if (added > 0 && hasRunnableDownloads()) DownloadService.start(context)
        return added
    }

    private fun publishProgress(task: DownloadTask) {
        val now = System.currentTimeMillis()
        if (now - task.lastProgressAt < PROGRESS_UPDATE_THROTTLE_MS) return
        task.lastProgressAt = now
        synchronized(queueLock) {
            if (!task.control.isCancelled) {
                requestState.value =
                    updateDownloadQueue(readQueue(), task.songId) {
                        it.copy(downloadedBytes = task.downloadedBytes, totalBytes = task.totalBytes, updatedAt = now)
                    }
            }
        }
    }

    private fun updateRequest(
        songId: String,
        transform: (DownloadRequest) -> DownloadRequest,
    ) {
        synchronized(queueLock) { updateRequestLocked(songId, transform) }
    }

    private fun updateRequestLocked(
        songId: String,
        transform: (DownloadRequest) -> DownloadRequest,
    ) {
        val queue = readQueue()
        val updated = updateDownloadQueue(queue, songId, transform)
        if (updated !== queue) writeQueue(updated, notifyCompletion = true)
    }

    private fun restoreQueue(): List<DownloadRequest> =
        try {
            Settings.shared.downloadQueueJson
                .takeIf { it.isNotBlank() }
                ?.let { json.decodeFromString<List<DownloadRequest>>(it) }
                .orEmpty()
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "failed to read durable download queue")
            emptyList()
        }

    private fun writeQueue(
        requests: List<DownloadRequest>,
        notifyCompletion: Boolean = false,
    ) {
        requestState.value = requests
        persistence.submit(requests)
        val summary = downloadCompletionSummary(requests)
        if (summary == null || notifyCompletion) updateCompletionNotification(summary)
        if (isDownloadQueuePaused(requests)) {
            notify(PAUSED_NOTIFICATION_ID, aggregateNotification())
        } else {
            NotificationManagerCompat.from(context).cancel(PAUSED_NOTIFICATION_ID)
        }
    }

    // A complete cache entry needs no stream, so it downloads offline too; a failed copy falls back to downloading.
    private suspend fun downloadFromCache(
        song: SongItem,
        control: AudioDownloadControl,
        onProgress: (Long, Long?) -> Unit,
    ): Boolean =
        try {
            audioCacheManager.downloadCachedSong(song, control, onProgress)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (control.isCancelled) throw e
            Timber.tag(TAG).w(e, "cached audio could not be saved as a download songId=%s", song.id)
            false
        }

    private suspend fun resolvePlaybackResource(
        song: SongItem,
        refresh: Boolean,
    ): PlaybackResource? {
        val resolver = GlobalYouTubeRepository.streamResolver ?: return null
        val hints = song.toContentHints().forAudioDownload(preferSabr = refresh && !WebPoTokenHealth.tokensRejected())
        val quality = playbackAudioQuality()
        return resolver.resolveRemote(song.id, hints, quality, sourceSong = song, refresh = refresh)
    }

    internal fun aggregateNotification(): Notification {
        val requests = queuedRequests().filter { it.inCurrentBatch }
        val completedCount = requests.count { it.state == DownloadQueueState.COMPLETED }
        val failedCount = requests.count { it.state == DownloadQueueState.FAILED }
        val running = requests.firstOrNull { it.state == DownloadQueueState.RUNNING }
        val activeTask = running?.let { activeDownloads[it.song.id] }
        val paused = isDownloadQueuePaused(requests)
        val currentPercent =
            activeTask?.totalBytes?.takeIf { it > 0L }?.let {
                ((activeTask.downloadedBytes * 100) / it).coerceIn(0L, 100L).toInt()
            } ?: 0
        val processedProgress = (completedCount + failedCount) * 100 + currentPercent
        val maxProgress = (requests.size * 100).coerceAtLeast(100)
        val indeterminate = running != null && activeTask?.totalBytes == null
        val downloadingTitle = running?.song?.title?.takeIf { it.isNotBlank() }
        val action = if (paused) ACTION_RESUME_ALL else ACTION_PAUSE_ALL
        val actionText = if (paused) R.string.download_resume_all else R.string.download_pause_all
        val actionIcon = if (paused) R.drawable.ic_notification_play else R.drawable.ic_notification_pause

        return NotificationCompat
            .Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(
                downloadingTitle
                    ?: context.getString(
                        if (paused) R.string.download_notification_paused else R.string.download_notification_title,
                    ),
            ).setContentText(
                context.resources.getQuantityString(
                    R.plurals.download_notification_progress,
                    requests.size,
                    completedCount,
                    requests.size,
                    failedCount,
                ),
            ).setSubText(downloadingTitle?.let { context.getString(R.string.download_notification_title) })
            .setContentIntent(openAppPendingIntent())
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setProgress(
                maxProgress,
                processedProgress,
                indeterminate,
            ).addAction(actionIcon, context.getString(actionText), actionPendingIntent(action))
            .addAction(
                R.drawable.ic_notification_close,
                context.getString(R.string.download_cancel_all),
                cancelAllPendingIntent(),
            ).build()
    }

    private fun showAggregateNotification(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastNotificationAt < NOTIFICATION_THROTTLE_MS) return
        lastNotificationAt = now
        val active = synchronized(queueLock) { readQueue().any { it.state.isRunnable && it.song.id !in waitingForInternet } }
        if (active) notify(NOTIFICATION_ID, aggregateNotification())
    }

    private fun updateCompletionNotification(summary: Pair<Int, Int>?) {
        if (summary == null) {
            NotificationManagerCompat.from(context).cancel(COMPLETION_NOTIFICATION_ID)
            return
        }
        val (completedCount, failedCount) = summary
        notify(
            COMPLETION_NOTIFICATION_ID,
            NotificationCompat
                .Builder(context, COMPLETION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(
                    context.getString(
                        if (failedCount == 0) R.string.downloads_completed else R.string.downloads_finished,
                    ),
                ).setContentText(context.getString(R.string.download_completion_summary, completedCount, failedCount))
                .setContentIntent(openAppPendingIntent(completed = failedCount == 0))
                .setAutoCancel(true)
                .build(),
        )
    }

    private fun notify(
        notificationId: Int,
        notification: Notification,
    ) {
        if (!hasNotificationPermission()) return
        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (e: SecurityException) {
            Timber.tag(TAG).w(e, "download notification permission denied")
        }
    }

    private fun openAppPendingIntent(completed: Boolean = false): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply {
                if (completed) {
                    action = MainActivity.ACTION_OPEN_WIDGET_TARGET
                    putExtra(MainActivity.EXTRA_WIDGET_TARGET_TYPE, "AUTO_PLAYLIST")
                    putExtra(MainActivity.EXTRA_WIDGET_TARGET_ID, "downloaded")
                } else {
                    action = MainActivity.ACTION_DOWNLOADS
                }
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    // Opens the downloads queue with the same confirmation dialog as its Cancel all button.
    private fun cancelAllPendingIntent(): PendingIntent =
        PendingIntent.getActivity(
            context,
            1,
            Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_DOWNLOADS_CANCEL_ALL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun actionPendingIntent(action: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            action.hashCode(),
            Intent(context, DownloadNotificationReceiver::class.java)
                .setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private data class DownloadTask(
        val songId: String,
        val control: AudioDownloadControl,
        var downloadedBytes: Long = 0L,
        var totalBytes: Long? = null,
        var lastProgressAt: Long = 0L,
    ) {
        val completion = CompletableDeferred<Unit>()
    }

    companion object {
        const val CHANNEL_ID = "downloads"
        const val COMPLETION_CHANNEL_ID = "downloads_completed"
        const val ACTION_PAUSE_ALL = "com.metrolist.android.action.DOWNLOAD_PAUSE_ALL"
        const val ACTION_RESUME_ALL = "com.metrolist.android.action.DOWNLOAD_RESUME_ALL"
        const val NOTIFICATION_ID = 19_999
        private const val COMPLETION_NOTIFICATION_ID = 20_000
        internal const val PAUSED_NOTIFICATION_ID = 20_001
        private const val TAG = "SongDownloadManager"
        private const val NOTIFICATION_THROTTLE_MS = 750L
        private const val PROGRESS_UPDATE_THROTTLE_MS = 1_000L
        private var lastNotificationAt = 0L
    }
}

internal fun ContentHints.forAudioDownload(preferSabr: Boolean = false): ContentHints =
    copy(wantVideo = false, playbackClientOverrideId = null, sabrFirst = preferSabr)
        .withStreamCapabilities(allowHls = false, allowSabr = true, allowBoundedRange = true)

internal suspend fun <T : Any> downloadWithResourceRefresh(
    resolve: suspend (refresh: Boolean) -> T?,
    isCancelled: () -> Boolean = { false },
    download: suspend (T) -> Unit,
) {
    var lastFailure: Exception? = null
    repeat(DOWNLOAD_RESOURCE_ATTEMPTS) { attempt ->
        val resource =
            try {
                requireNotNull(resolve(attempt > 0)) { "No playback resource available" }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (isCancelled()) throw e
                lastFailure = e
                return@repeat
            }
        try {
            download(resource)
            return
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (isCancelled() || (e !is DownloadTransferException && e !is CancellationException)) throw e
            lastFailure = e
        }
    }
    throw checkNotNull(lastFailure)
}

private const val DOWNLOAD_RESOURCE_ATTEMPTS = 3

internal fun pendingPlaylistDownloads(
    songs: List<SongItem>,
    downloadedIds: Set<String>,
): List<SongItem> =
    songs
        .filter {
            !it.isUnavailable && !it.isLocal && it.id.isNotBlank() && it.id !in downloadedIds
        }.distinctBy(SongItem::id)

internal fun cancelDownloadQueue(
    queue: List<DownloadRequest>,
    song: SongItem? = null,
): List<DownloadRequest> {
    val updated =
        queue.map {
            if ((song == null && it.isPending) || it.song.id == song?.id) {
                it.copy(state = DownloadQueueState.CANCELLED)
            } else {
                it
            }
        }
    return if (song != null && queue.none { it.song.id == song.id }) {
        updated + DownloadRequest(song, state = DownloadQueueState.CANCELLED, enqueuedAt = System.currentTimeMillis())
    } else {
        updated
    }
}

internal fun updateDownloadQueue(
    queue: List<DownloadRequest>,
    songId: String,
    transform: (DownloadRequest) -> DownloadRequest,
): List<DownloadRequest> {
    val index = queue.indexOfFirst { it.song.id == songId }
    if (index < 0 || queue[index].state == DownloadQueueState.CANCELLED || queue[index].state == DownloadQueueState.PAUSED) return queue
    return queue.toMutableList().also { it[index] = transform(it[index]) }
}

internal fun changeDownloadQueueState(
    queue: List<DownloadRequest>,
    songId: String?,
    target: DownloadQueueState,
): List<DownloadRequest> =
    queue.map { request ->
        val eligible = if (target == DownloadQueueState.PAUSED) request.state.isRunnable else request.state == DownloadQueueState.PAUSED
        if ((songId == null || request.song.id == songId) && eligible) {
            request.copy(
                state = target,
                updatedAt = System.currentTimeMillis(),
                downloadedBytes = if (target == DownloadQueueState.QUEUED) 0L else request.downloadedBytes,
                totalBytes = if (target == DownloadQueueState.QUEUED) null else request.totalBytes,
            )
        } else {
            request
        }
    }

internal fun retryDownloadQueue(
    queue: List<DownloadRequest>,
    songId: String?,
): List<DownloadRequest> =
    queue.map { request ->
        if (request.state == DownloadQueueState.FAILED && (songId == null || request.song.id == songId)) {
            request.copy(
                state = DownloadQueueState.QUEUED,
                updatedAt = System.currentTimeMillis(),
                downloadedBytes = 0L,
                totalBytes = null,
                lastError = null,
            )
        } else {
            request
        }
    }

internal fun prepareDownloadBatch(queue: List<DownloadRequest>): List<DownloadRequest> {
    if (!queue.filter { it.inCurrentBatch }.map { it.state }.isTerminalBatch()) return queue
    // Keep failed owners for later retries without counting old failures in a new batch.
    return queue.mapNotNull {
        when (it.state) {
            DownloadQueueState.COMPLETED -> null
            DownloadQueueState.FAILED -> it.copy(state = DownloadQueueState.PREVIOUSLY_FAILED)
            else -> it
        }
    }
}

internal fun mergeDownloadQueue(
    queue: List<DownloadRequest>,
    songs: List<SongItem>,
    enqueuedAt: Long,
    playlistId: String?,
    syncing: Boolean,
): List<DownloadRequest> {
    val requests = queue.toMutableList()
    val indexes = mutableMapOf<String, Int>()
    requests.forEachIndexed { index, request -> indexes.putIfAbsent(request.song.id, index) }
    val paused = syncing && queue.any { it.state == DownloadQueueState.PAUSED }
    songs.filterNot { it.isUnavailable || it.isLocal }.forEach { song ->
        val index = indexes[song.id]
        val previous = index?.let { requests[it] }
        if (syncing && previous?.state == DownloadQueueState.CANCELLED) return@forEach
        val pending = previous?.takeIf { it.retainsOwnership }
        val request =
            pending?.takeIf { it.state.isRunnable || (syncing && it.state == DownloadQueueState.PAUSED) }
                ?: DownloadRequest(
                    song = song,
                    enqueuedAt = enqueuedAt,
                    state = if (paused) DownloadQueueState.PAUSED else DownloadQueueState.QUEUED,
                )
        val owners = pending?.playlistIds.orEmpty()
        val updated =
            request.copy(
                playlistIds = if (playlistId == null) owners else owners + playlistId,
                requestedSeparately = playlistId == null || pending?.requestedSeparately == true,
            )
        if (index == null) {
            indexes[song.id] = requests.size
            requests += updated
        } else {
            requests[index] = updated
        }
    }
    return requests
}

@Serializable
internal data class DownloadRequest(
    val song: SongItem,
    val state: DownloadQueueState = DownloadQueueState.QUEUED,
    val enqueuedAt: Long,
    val updatedAt: Long = enqueuedAt,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long? = null,
    val attemptCount: Int = 0,
    val lastError: String? = null,
    val playlistIds: Set<String> = emptySet(),
    // Older queues did not record ownership. Keep those requests when stopping one playlist.
    val requestedSeparately: Boolean = true,
) {
    val inCurrentBatch: Boolean
        get() = state != DownloadQueueState.CANCELLED && state != DownloadQueueState.PREVIOUSLY_FAILED

    val isPending: Boolean
        get() = inCurrentBatch && state != DownloadQueueState.COMPLETED

    val retainsOwnership: Boolean
        get() = isPending || state == DownloadQueueState.PREVIOUSLY_FAILED

    fun withoutPlaylists(stopped: Set<String>): DownloadRequest? {
        if (!retainsOwnership || playlistIds.none { it in stopped }) return this
        val owners = playlistIds - stopped
        if (owners.isEmpty() && !requestedSeparately) return null
        return copy(playlistIds = owners)
    }
}

@Serializable
internal enum class DownloadQueueState {
    QUEUED,
    RUNNING,
    PAUSED,
    FAILED,
    PREVIOUSLY_FAILED,
    COMPLETED,
    CANCELLED,
}

internal val DownloadQueueState.isRunnable: Boolean
    get() = this == DownloadQueueState.QUEUED || this == DownloadQueueState.RUNNING

internal fun isDownloadQueuePaused(requests: List<DownloadRequest>): Boolean =
    requests.any { it.state == DownloadQueueState.PAUSED } && requests.none { it.state.isRunnable }

internal val DownloadQueueState.isTerminal: Boolean
    get() = this == DownloadQueueState.FAILED || this == DownloadQueueState.COMPLETED

internal fun Iterable<DownloadQueueState>.isTerminalBatch(): Boolean = any() && all { it.isTerminal }

internal fun downloadCompletionSummary(queue: List<DownloadRequest>): Pair<Int, Int>? {
    val requests = queue.filter { it.inCurrentBatch }
    if (!requests.map { it.state }.isTerminalBatch()) return null
    val completed = requests.count { it.state == DownloadQueueState.COMPLETED }
    return completed to (requests.size - completed)
}

internal enum class DownloadFailureCode { STORAGE_FULL, STORAGE_ACCESS, NETWORK, INCOMPLETE, OTHER }

internal fun downloadFailureCode(error: Throwable): DownloadFailureCode {
    val causes = generateSequence(error) { it.cause }.take(16).toList()
    return when {
        causes.any {
            it is InsufficientAudioStorageException || (it is ErrnoException && it.errno == OsConstants.ENOSPC)
        } -> DownloadFailureCode.STORAGE_FULL

        causes.any { it is SecurityException } -> DownloadFailureCode.STORAGE_ACCESS

        causes.any {
            it is SocketException || it is SocketTimeoutException || it is UnknownHostException ||
                it is HttpRequestTimeoutException || it is TimeoutCancellationException ||
                (it is StreamResolveException && it.reason == StreamResolveException.Reason.NETWORK)
        } -> DownloadFailureCode.NETWORK

        causes.any {
            it is IncompleteAudioDownloadException || it is SabrProtocolException ||
                (it is StreamResolveException && it.reason == StreamResolveException.Reason.NO_PLAYABLE_STREAM)
        } -> DownloadFailureCode.INCOMPLETE

        else -> DownloadFailureCode.OTHER
    }
}
