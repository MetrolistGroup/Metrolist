package com.metrolist.shared.storage

import androidx.compose.runtime.snapshotFlow
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.CachedAudioEntity
import com.metrolist.shared.db.entities.KIND_CACHE
import com.metrolist.shared.db.entities.KIND_DOWNLOAD
import com.metrolist.shared.db.entities.SongEntity
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.db.storeSongArtists
import com.metrolist.shared.db.withDatabaseTransaction
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.artworkExplicitness
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.model.isVideoSong
import com.metrolist.shared.network.HttpFailureLog
import com.metrolist.shared.network.OfflineModeGuard
import com.metrolist.shared.network.awaitOfflineModeAllowsInternet
import com.metrolist.shared.playback.canReuseCachedAudio
import com.metrolist.shared.playback.hasSameStoredAudio
import com.metrolist.shared.playback.opus.OpusMp4Remuxer
import com.metrolist.shared.playback.opus.readOpusDownload
import com.metrolist.shared.playback.playbackAudioQuality
import com.metrolist.shared.playback.resolveIosAudioResource
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.extraction.models.toContentHints
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import com.metrolist.shared.youtube.playback.PlaybackResource
import com.metrolist.shared.youtube.playback.toCachedFormatEntity
import com.metrolist.shared.youtube.playback.withCachedFormat
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.HttpTimeout
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import okio.Buffer
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSData
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileHandle
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSFileType
import platform.Foundation.NSFileTypeRegular
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUUID
import platform.Foundation.NSUserDomainMask
import platform.Foundation.closeFile
import platform.Foundation.create
import platform.Foundation.fileHandleForUpdatingAtPath
import platform.Foundation.fileHandleForWritingAtPath
import platform.Foundation.seekToFileOffset
import platform.Foundation.writeToFile
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationState
import platform.UIKit.UIBackgroundTaskInvalid
import kotlin.time.Clock

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class IosAudioDownloadManager(
    private val database: MusicDatabase,
    private val scope: CoroutineScope,
) {
    private val fileManager = NSFileManager.defaultManager
    private val managerJob = SupervisorJob(scope.coroutineContext[Job])
    private val managerScope = CoroutineScope(scope.coroutineContext + managerJob)
    private val queueMutex = Mutex()

    internal val storageMutex = Mutex()
    private val songStorageLocks = List(32) { Mutex() }
    private val activeTemporaryPaths = mutableSetOf<String>()
    private val verifiedMp4PathsLock = SynchronizedObject()
    private val verifiedMp4Paths = mutableSetOf<String>()
    private val storageUsageRefreshes = Channel<Unit>(Channel.CONFLATED)
    private val mutableStorageUsage = MutableStateFlow<IosStorageUsage?>(null)
    val storageUsageUpdates = mutableStorageUsage.asStateFlow()
    private var cacheGeneration = 0L
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    private val httpClient =
        HttpClient(Darwin) {
            install(OfflineModeGuard)
            install(HttpFailureLog)
            expectSuccess = false
            followRedirects = false
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                socketTimeoutMillis = 60_000
            }
        }
    internal val playbackCache = IosPlaybackCache(httpClient, managerScope, onFilesChanged = ::invalidateStorageUsage)
    private val activeTransfers = mutableMapOf<String, Deferred<Unit>>()
    private val ready = CompletableDeferred<Unit>()
    private val queueStarts = Channel<Unit>(Channel.CONFLATED)
    private var started = false
    private lateinit var downloadQueue: IosDownloadQueue
    private var queuePersistenceJob: Job? = null
    private var enqueueGeneration = 0L

    // Documents is shown in the Files app because Info.plist enables file sharing.
    private val downloadsDirectory: String by lazy {
        val documents =
            NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true)
                .firstOrNull() as? String ?: error("Documents directory unavailable")
        "$documents/Downloads"
    }
    private val legacyDownloadsDirectory: String by lazy {
        val support =
            NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true)
                .firstOrNull() as? String ?: error("Application Support directory unavailable")
        "$support/metrolist/downloads"
    }
    private val cacheDirectory: String by lazy {
        val caches =
            NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true)
                .firstOrNull() as? String ?: error("Caches directory unavailable")
        "$caches/metrolist/audio"
    }

    init {
        start()
    }

    fun start() {
        if (!managerJob.isActive || started) return
        started = true
        managerScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    ensureDirectories()
                    storageMutex.withLock {
                        runCatching { migrateLegacyDownloads() }.onFailure { error ->
                            if (error is CancellationException) throw error
                            Logger.w("IosAudioDownloadManager", "Could not migrate downloads", error)
                        }
                    }
                }
                playbackCache.initialize()
                queueMutex.withLock {
                    downloadQueue = IosDownloadQueue(Settings.shared.downloadQueueJson)
                    persistQueueLocked()
                    ready.complete(Unit)
                    queueStarts.trySend(Unit)
                }
                managerScope.launch(Dispatchers.Main) { runDownloadQueue() }
                managerScope.launch {
                    for (request in storageUsageRefreshes) {
                        try {
                            storageUsage()
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            PlaybackEventLog.error(
                                PlaybackEventKind.OTHER,
                                "IosAudioDownloadManager",
                                "Could not refresh audio storage usage",
                                error,
                            )
                            Logger.w("IosAudioDownloadManager", "Could not refresh audio storage usage", error)
                        }
                    }
                }
                managerScope.launch {
                    SongLikeState.newLikes.collect { song ->
                        if (Settings.shared.autoDownloadOnLike) download(song)
                    }
                }
                managerScope.launch {
                    snapshotFlow { Settings.shared.songCacheEnabled to Settings.shared.maxSongCacheSize }.collect { (enabled, limit) ->
                        if (!enabled || limit == 0) playbackCache.invalidate()
                    }
                }
                DownloadedPlaylists.observe(managerScope, database, ::beginPlaylistDownloadBatch)
                managerScope.launch(Dispatchers.IO) {
                    delay(STARTUP_MAINTENANCE_DELAY_MS)
                    runCatching { reconcileStorage() }.onFailure { error ->
                        if (error is CancellationException) throw error
                        Logger.w("IosAudioDownloadManager", "Deferred storage reconciliation failed", error)
                    }
                    runCatching { syncTrackedPlaylists() }.onFailure { error ->
                        if (error is CancellationException) throw error
                        Logger.w("IosAudioDownloadManager", "Deferred tracked playlist sync failed", error)
                    }
                }
            } catch (error: CancellationException) {
                ready.completeExceptionally(error)
                throw error
            } catch (error: Exception) {
                PlaybackEventLog.error(
                    PlaybackEventKind.OTHER,
                    "IosAudioDownloadManager",
                    "Audio download manager initialization failed",
                    error,
                )
                ready.completeExceptionally(error)
                throw error
            }
        }
    }

    fun close() {
        ready.cancel()
        playbackCache.close()
        managerJob.cancel()
        httpClient.close()
    }

    internal suspend fun importDownload(bytes: ByteArray): Boolean {
        ready.await()
        lateinit var mp4: ByteArray
        val song = readOpusDownload(Buffer().write(bytes)) { mp4 = OpusMp4Remuxer.remux(it) }
        currentCoroutineContext().ensureActive()
        return storageMutex.withLock {
            ensureDirectories()
            val previous = database.dao().cachedAudio(song.id)?.let { rebaseEntryIfNeeded(it) }
            if (previous != null && canUseDownloadedAudio(previous, isValidAudio(previous.filePath, KIND_DOWNLOAD))) return@withLock false
            val artist = song.artists.joinToString(", ") { it.name }
            val path = uniqueDownloadPath(readableAudioFileName(artist, song.title, song.id), ".m4a", referencedDownloadNames())
            val temporary = "$downloadsDirectory/.${song.id}-${NSUUID().UUIDString}.part"
            try {
                check(mp4.size >= MINIMUM_AUDIO_BYTES && availableSpace(downloadsDirectory) - STORAGE_RESERVE_BYTES >= mp4.size)
                mp4.usePinned {
                    check(NSData.create(it.addressOf(0), mp4.size.toULong()).writeToFile(temporary, atomically = true))
                }
                check(fileManager.moveItemAtPath(temporary, toPath = path, error = null))
                replaceAudioAfterCommit(previous?.filePath, {
                    try {
                        database.indexImportedDownload(song, path, "audio/mp4", mp4.size.toLong(), IOS_DOWNLOAD_LOCATION, previous)
                    } catch (error: Throwable) {
                        deleteManagedFile(path)
                        throw error
                    }
                    path to Unit
                }, { deleteManagedFile(it) })
            } finally {
                deleteManagedFile(temporary)
            }
            true
        }
    }

    suspend fun download(song: SongItem): Boolean = enqueueAll(listOf(song)) > 0

    suspend fun downloadAll(
        songs: List<SongItem>,
        albumId: String? = null,
    ): Int = enqueueAll(songs, albumId = albumId)

    suspend fun downloadPlaylist(playlistId: String): Int =
        DownloadedPlaylists.withActiveLoad(playlistId) {
            queueMutex.withLock { DownloadedPlaylists.track(playlistId) }
            enqueueAll(DownloadedPlaylists.songs(playlistId, database, manual = true))
        }

    suspend fun stopTrackingPlaylist(playlistId: String) = queueMutex.withLock { DownloadedPlaylists.stop(playlistId) }

    private suspend fun beginPlaylistDownloadBatch(): PlaylistDownloadBatch {
        val generation = queueMutex.withLock { enqueueGeneration }
        return { subscription, songs ->
            enqueueAll(songs, preserveBlockedRequests = true, subscription = subscription, batchGeneration = generation)
        }
    }

    suspend fun syncTrackedPlaylists() {
        DownloadedPlaylists.sync(database, beginPlaylistDownloadBatch())
    }

    suspend fun pauseAll() {
        ready.await()
        val active =
            queueMutex.withLock {
                enqueueGeneration++
                val queue =
                    readQueue().map { request ->
                        if (request.state == IosDownloadQueueState.QUEUED || request.state == IosDownloadQueueState.RUNNING) {
                            request.copy(state = IosDownloadQueueState.PAUSED, updatedAt = now(), downloadedBytes = 0L, totalBytes = null)
                        } else {
                            request
                        }
                    }
                writeQueue(queue)
                activeTransfers.values.toList().also { jobs -> jobs.forEach { it.cancel() } }
            }
        active.forEach { it.join() }
    }

    suspend fun resumeAll() {
        ready.await()
        queueMutex.withLock {
            val queue =
                readQueue().map { request ->
                    if (request.state == IosDownloadQueueState.PAUSED) {
                        request.copy(state = IosDownloadQueueState.QUEUED, updatedAt = now(), lastError = null)
                    } else {
                        request
                    }
                }
            writeQueue(queue)
            queueStarts.trySend(Unit)
        }
    }

    suspend fun cancel(songId: String) {
        ready.await()
        queueMutex.withLock {
            updateRequestLocked(songId) {
                val state = cancelAudioDownload(it.state)
                it.copy(state = state, updatedAt = if (state == it.state) it.updatedAt else now())
            }
            activeTransfers[songId]?.cancel()
        }
    }

    suspend fun invalidateCachedAudio(
        songId: String,
        failedResourceUrl: String,
    ) {
        ready.await()
        withContext(Dispatchers.IO) {
            storageMutex.withLock {
                val entry = database.dao().cachedAudio(songId) ?: return@withLock
                val failedPath = NSURL.URLWithString(failedResourceUrl)?.path ?: return@withLock
                if (!matchesAudioFile(entry, failedPath)) return@withLock
                when (entry.kind) {
                    KIND_DOWNLOAD -> {
                        database.withDatabaseTransaction {
                            database.dao().upsert(quarantineAudioDownload(entry))
                            database.dao().updateDownloadedInfo(songId, false, null)
                        }
                    }

                    KIND_CACHE -> {
                        removeStoredAudio(entry)
                    }

                    else -> {
                        Unit
                    }
                }
            }
        }
    }

    suspend fun removeDownload(songId: String): Boolean = removeDownload(songId, reconcileCollections = true)

    suspend fun removeDownloads(songIds: List<String>): Int {
        if (songIds.isEmpty()) return 0
        var removedCount = 0
        for (songId in songIds) {
            if (removeDownload(songId, reconcileCollections = false)) {
                removedCount++
            }
        }
        reconcileTrackedCollections(songIds.toSet())
        return removedCount
    }

    private suspend fun removeDownload(
        songId: String,
        reconcileCollections: Boolean,
    ): Boolean {
        ready.await()
        val song = database.dao().getSongById(songId)?.toSongItem()
        val active =
            queueMutex.withLock {
                if (song != null) {
                    downloadQueue.cancelRemovedDownload(song, now())
                    persistQueueLocked()
                } else {
                    updateRequestLocked(songId) { it.copy(state = IosDownloadQueueState.CANCELLED, updatedAt = now()) }
                }
                activeTransfers[songId]?.also { it.cancel() }
            }
        active?.join()
        val removed =
            withContext(Dispatchers.IO) {
                storageMutex.withLock {
                    val entry = database.dao().cachedAudio(songId)?.takeIf { it.kind == KIND_DOWNLOAD } ?: return@withLock false
                    removeStoredAudio(entry)
                }
            }
        if (reconcileCollections) reconcileTrackedCollections(setOf(songId))
        return removed
    }

    private suspend fun reconcileTrackedCollections(removedSongIds: Set<String>) {
        if (removedSongIds.isEmpty() || (DownloadedAlbums.ids().isEmpty() && DownloadedPlaylists.ids().isEmpty())) return
        val albumSnapshotRevision = DownloadedAlbums.revision()
        val playlistSnapshotRevision = DownloadedPlaylists.revision()
        val pending =
            queueMutex.withLock {
                readQueue()
                    .filter {
                        it.state == IosDownloadQueueState.QUEUED ||
                            it.state == IosDownloadQueueState.RUNNING ||
                            it.state == IosDownloadQueueState.PAUSED
                    }.mapTo(mutableSetOf()) { it.song.id }
            }
        withContext(Dispatchers.IO) {
            val remaining = pending + database.dao().cachedAudioIdsByKind(KIND_DOWNLOAD).first()
            DownloadedAlbums.reconcileRemoved(database, removedSongIds, remaining, albumSnapshotRevision)
            DownloadedPlaylists.reconcileRemoved(database, removedSongIds, remaining, playlistSnapshotRevision)
        }
    }

    suspend fun clearDownloads() {
        ready.await()
        val (clearAlbumRevision, active) =
            queueMutex.withLock {
                enqueueGeneration++
                val albumRevision = DownloadedAlbums.revision()
                val queue =
                    readQueue().map { request ->
                        val cancelledState = cancelAudioDownload(request.state)
                        if (cancelledState == request.state) request else request.copy(state = cancelledState, updatedAt = now())
                    }
                writeQueue(queue)
                albumRevision to activeTransfers.values.toList().also { jobs -> jobs.forEach { it.cancel() } }
            }
        active.forEach { it.join() }
        withContext(Dispatchers.IO) {
            storageMutex.withLock {
                val entries = database.dao().cachedAudioByLastAccessed(KIND_DOWNLOAD)
                var removed = true
                entries.forEach { entry -> if (!removeStoredAudio(entry)) removed = false }
                check(removed) { "Could not remove all audio files" }
            }
        }
        queueMutex.withLock {
            DownloadedPlaylists.ids().forEach(DownloadedPlaylists::stop)
            DownloadedAlbums.clearBefore(clearAlbumRevision)
        }
    }

    suspend fun clearCache() {
        ready.await()
        playbackCache.invalidate()
        withContext(Dispatchers.IO) {
            storageMutex.withLock {
                cacheGeneration++
                val entries = database.dao().cachedAudioByLastAccessed(KIND_CACHE)
                var removed = true
                entries.forEach { entry -> if (!removeStoredAudio(entry)) removed = false }
                val retainedPaths = database.dao().cachedAudioByLastAccessed(KIND_CACHE).mapTo(mutableSetOf()) { it.filePath }
                if (!removeDirectoryFiles(cacheDirectory, retainedPaths)) removed = false
                check(removed) { "Could not remove all audio files" }
            }
        }
    }

    suspend fun isDownloaded(songId: String): Boolean {
        ready.await()
        return withContext(Dispatchers.IO) {
            val entry = database.dao().cachedAudio(songId) ?: return@withContext false
            canUseDownloadedAudio(entry, isValidAudio(entry.filePath, KIND_DOWNLOAD))
        }
    }

    suspend fun getCachedPlaybackResource(
        song: SongItem,
        allowOpusRemux: Boolean = true,
    ): PlaybackResource? {
        ready.await()
        return withContext(Dispatchers.IO) {
            storageMutex.withLock {
                val rawEntry = database.dao().cachedAudio(song.id) ?: return@withLock null
                if (isQuarantinedDownload(rawEntry)) return@withLock null
                val entry = rebaseEntryIfNeeded(rawEntry)
                val size = if (isManagedAudioPath(entry.filePath, entry.kind)) audioSize(entry.filePath) else 0L
                if (size < MINIMUM_AUDIO_BYTES) {
                    removeStoredAudio(entry)
                    return@withLock null
                }
                if (!allowOpusRemux && isOpusMp4(entry.filePath)) {
                    if (entry.kind == KIND_CACHE) removeStoredAudio(entry)
                    return@withLock null
                }
                if (synchronized(verifiedMp4PathsLock) { entry.filePath !in verifiedMp4Paths }) {
                    if (entry.mimeType == null || entry.mimeType.startsWith("audio/mp4", ignoreCase = true) ||
                        entry.filePath.endsWith(".m4a", ignoreCase = true)
                    ) {
                        clearFragmentedMp4Durations(entry.filePath)
                    }
                    synchronized(verifiedMp4PathsLock) { verifiedMp4Paths += entry.filePath }
                }
                val dao = database.dao()
                val format = dao.format(song.id).first()
                dao.updateCachedAudioLastAccessed(song.id, now())
                PlaybackResource(
                    videoId = song.id,
                    url = requireNotNull(NSURL.fileURLWithPath(entry.filePath).absoluteString),
                    headers = emptyMap(),
                    loudnessDb = null,
                    expiresAt = null,
                    contentLengthBytes = size,
                    mimeType = entry.mimeType,
                    clientName = "local",
                    profileId = "cached-audio",
                    requireBoundedRange = false,
                    durationSeconds =
                        song.duration?.takeIf { it > 0L }
                            ?: dao
                                .getSongById(song.id)
                                ?.song
                                ?.duration
                                ?.takeIf { it > 0 }
                                ?.toLong(),
                    allowPlaybackTrackingFallback = !song.isLocal && !song.isUploaded && !song.isPodcast && !song.id.startsWith("local_"),
                ).withCachedFormat(format)
            }
        }
    }

    suspend fun enforceCacheLimit() {
        ready.await()
        evictCache()
    }

    suspend fun cacheSong(
        song: SongItem,
        resource: PlaybackResource? = null,
    ) {
        ready.await()
        if (!Settings.shared.songCacheEnabled || Settings.shared.maxSongCacheSize == 0 || song.id.isBlank()) return
        val alreadyStored =
            withContext(Dispatchers.IO) {
                database.dao().cachedAudio(song.id)?.let { entry ->
                    (entry.kind == KIND_DOWNLOAD && (isQuarantinedDownload(entry) || isValidAudio(entry.filePath, KIND_DOWNLOAD))) ||
                        (entry.kind == KIND_CACHE && isValidAudio(entry.filePath, KIND_CACHE))
                } == true
            }
        if (alreadyStored) return
        val directResource = resource ?: return
        val capture = playbackCache.acquireForPublication(directResource) ?: return
        try {
            saveAudio(
                song,
                // A remuxed Opus file is MP4 and its length differs from the WebM stream.
                if (capture.isRemuxed) directResource.copy(mimeType = "audio/mp4", contentLengthBytes = null) else directResource,
                KIND_CACHE,
                cacheMayPublish = { capture.mayPublish && Settings.shared.songCacheEnabled },
            ) { _, path ->
                capture.copyCompleted(path, maximumBytes = playbackCache.publicationLimit())
            }
            capture.mayPublish = false
            evictCache()
        } finally {
            withContext(NonCancellable + Dispatchers.Main) { playbackCache.release(capture) }
        }
    }

    suspend fun storageUsage(): IosStorageUsage {
        ready.await()
        return withContext(Dispatchers.IO) {
            storageMutex.withLock { refreshStorageUsageLocked() }
        }
    }

    private suspend fun refreshStorageUsageLocked(): IosStorageUsage =
        IosStorageUsage(
            cacheBytes = totalAudioSize(listOf(directorySize(cacheDirectory), directorySize(playbackCache.directory))),
            // Count only recorded downloads; the Files app folder can also hold the user's own files.
            downloadBytes =
                totalAudioSize(
                    database
                        .dao()
                        .cachedAudioByLastAccessed(KIND_DOWNLOAD)
                        .filter { isManagedAudioPath(it.filePath, KIND_DOWNLOAD) }
                        .map { audioSize(it.filePath) },
                ),
            freeBytes = availableSpace(downloadsDirectory),
        ).also { mutableStorageUsage.value = it }

    private fun invalidateStorageUsage() {
        if (mutableStorageUsage.value != null) storageUsageRefreshes.trySend(Unit)
    }

    suspend fun reconcileStorage(): Unit =
        withContext(Dispatchers.IO) {
            storageMutex.withLock {
                ensureDirectories()
                listOf(downloadsDirectory, cacheDirectory).forEach(::removePartialFiles)
                var downloadBytes = 0L
                val retainedCacheEntries = mutableListOf<Pair<CachedAudioEntity, Long>>()
                listOf(KIND_DOWNLOAD, KIND_CACHE).forEach { kind ->
                    val directory = if (kind == KIND_DOWNLOAD) downloadsDirectory else cacheDirectory
                    val knownPaths = mutableSetOf<String>()
                    database.dao().cachedAudioByLastAccessed(kind).forEach { original ->
                        val rebasedPath =
                            if (!fileManager.fileExistsAtPath(original.filePath)) {
                                rebasedAudioPath(original.filePath, directory)?.takeIf { fileManager.fileExistsAtPath(it) }
                            } else {
                                null
                            }
                        val entry =
                            if (rebasedPath != null) {
                                original.copy(filePath = rebasedPath).also { database.dao().upsert(it) }
                            } else {
                                original
                            }
                        val size = if (isManagedAudioPath(entry.filePath, kind)) audioSize(entry.filePath) else 0L
                        val valid = size >= MINIMUM_AUDIO_BYTES
                        if (!shouldRetainAudioFile(entry, valid)) {
                            removeStoredAudio(entry)
                        } else {
                            knownPaths += entry.filePath
                            if (kind == KIND_DOWNLOAD) {
                                downloadBytes += size
                            } else {
                                retainedCacheEntries += entry to size
                            }
                        }
                    }
                    // The Files app exposes the downloads folder, so unknown files there may belong to the user.
                    if (kind == KIND_DOWNLOAD) return@forEach
                    fileManager
                        .contentsOfDirectoryAtPath(directory, error = null)
                        ?.filterIsInstance<String>()
                        ?.map { "$directory/$it" }
                        ?.filterNot { it in knownPaths || it in activeTemporaryPaths }
                        ?.forEach(::deleteManagedFile)
                }
                val cacheBytes = evictCacheLocked(cachedEntries = retainedCacheEntries)
                mutableStorageUsage.value =
                    IosStorageUsage(
                        cacheBytes = totalAudioSize(listOf(cacheBytes, directorySize(playbackCache.directory))),
                        downloadBytes = downloadBytes,
                        freeBytes = availableSpace(downloadsDirectory),
                    )
            }
        }

    private suspend fun enqueueAll(
        songs: List<SongItem>,
        preserveBlockedRequests: Boolean = false,
        subscription: PlaylistSubscription? = null,
        batchGeneration: Long? = null,
        albumId: String? = null,
    ): Int {
        ready.await()
        val normalizedAlbumId = albumId?.trim()?.takeIf { it.isNotEmpty() }
        val candidates = songs.filter { !it.isLocal && it.id.isNotBlank() }.distinctBy(SongItem::id)
        val (generation, observed) = queueMutex.withLock { (batchGeneration ?: enqueueGeneration) to downloadQueue.snapshot() }
        val candidateIds = candidates.mapTo(mutableSetOf(), SongItem::id)
        val downloaded =
            withContext(Dispatchers.IO) {
                storageMutex.withLock {
                    database
                        .dao()
                        .cachedAudioByLastAccessed(KIND_DOWNLOAD)
                        .filter { it.songId in candidateIds }
                        .map { rebaseEntryIfNeeded(it) }
                        .filter { canUseDownloadedAudio(it, isValidAudio(it.filePath, KIND_DOWNLOAD)) }
                        .mapTo(mutableSetOf()) { it.songId }
                }
            }
        return queueMutex.withLock {
            if (generation != enqueueGeneration ||
                subscription?.isActive == false
            ) {
                return@withLock 0
            }
            val enqueued = downloadQueue.enqueue(candidates, downloaded, observed, preserveBlockedRequests, now())
            if (enqueued > 0) {
                persistQueueLocked()
                queueStarts.trySend(Unit)
            }
            if (normalizedAlbumId != null) {
                val hasPending =
                    downloadQueue.snapshot().any {
                        it.song.id in candidateIds &&
                            (
                                it.state == IosDownloadQueueState.QUEUED ||
                                    it.state == IosDownloadQueueState.RUNNING ||
                                    it.state == IosDownloadQueueState.PAUSED
                            )
                    }
                if (downloaded.isNotEmpty() || hasPending) {
                    DownloadedAlbums.track(normalizedAlbumId)
                }
            }
            enqueued
        }
    }

    private suspend fun runDownloadQueue() {
        val application = UIApplication.sharedApplication
        val center = NSNotificationCenter.defaultCenter
        var expired = false
        val observer =
            center.addObserverForName(UIApplicationDidBecomeActiveNotification, null, NSOperationQueue.mainQueue) {
                queueStarts.trySend(Unit)
            }
        var task = UIBackgroundTaskInvalid

        fun endTask() {
            if (task == UIBackgroundTaskInvalid) return
            application.endBackgroundTask(task)
            task = UIBackgroundTaskInvalid
        }
        try {
            for (start in queueStarts) {
                if (expired && application.applicationState == UIApplicationState.UIApplicationStateBackground) continue
                if (queueMutex.withLock { downloadQueue.nextQueued() == null }) continue
                expired = false
                var active: Deferred<Unit>? = null
                task =
                    application.beginBackgroundTaskWithName("MetrolistDownloads") {
                        expired = true
                        active?.cancel()
                        endTask()
                    }
                try {
                    while (true) {
                        val (request, transfer) =
                            queueMutex.withLock {
                                if (expired) break
                                if (task == UIBackgroundTaskInvalid &&
                                    application.applicationState == UIApplicationState.UIApplicationStateBackground
                                ) {
                                    break
                                }
                                val request = downloadQueue.nextQueued() ?: break
                                updateRequestLocked(request.song.id, persistImmediately = false) {
                                    it.copy(state = IosDownloadQueueState.RUNNING, updatedAt = now(), lastError = null)
                                }
                                val transfer = managerScope.async(start = CoroutineStart.LAZY) { downloadWithRefresh(request.song) }
                                activeTransfers[request.song.id] = transfer
                                active = transfer
                                request to transfer
                            }
                        processDownload(request, transfer)
                        active = null
                    }
                    queueMutex.withLock {
                        if (queuePersistenceJob != null) persistQueueLocked()
                    }
                } finally {
                    endTask()
                }
            }
        } finally {
            center.removeObserver(observer)
        }
    }

    private suspend fun processDownload(
        request: IosDownloadQueueRequest,
        transfer: Deferred<Unit>,
    ) {
        val failure =
            try {
                transfer.await()
                null
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                if (error !is CancellationException) {
                    PlaybackEventLog.error(
                        PlaybackEventKind.OTHER,
                        "IosAudioDownloadManager",
                        "Download queue item failed for ${request.song.id}",
                        error,
                    )
                }
                error
            }
        queueMutex.withLock {
            activeTransfers.remove(request.song.id)
            updateRequestLocked(request.song.id, persistImmediately = false) {
                when {
                    it.state != IosDownloadQueueState.RUNNING -> {
                        it
                    }

                    failure == null -> {
                        it.copy(state = IosDownloadQueueState.COMPLETED, updatedAt = now())
                    }

                    failure is CancellationException -> {
                        it.copy(state = IosDownloadQueueState.QUEUED, updatedAt = now())
                    }

                    else -> {
                        it.copy(
                            state = IosDownloadQueueState.FAILED,
                            updatedAt = now(),
                            attemptCount = it.attemptCount + 1,
                            lastError = failure.message,
                        )
                    }
                }
            }
        }
    }

    private suspend fun downloadWithRefresh(song: SongItem) {
        if (isDownloaded(song.id)) return
        var lastFailure: Exception? = null
        var attempt = 0
        while (attempt < 2) {
            awaitOfflineModeAllowsInternet()
            val refresh = attempt++ > 0
            val resource =
                try {
                    resolvePlaybackResource(song, refresh)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    lastFailure = error
                    if (PlaybackNetworkStateStore.blocked.value) attempt = 0
                    continue
                }
            try {
                saveAudio(song, resource, KIND_DOWNLOAD)
                return
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                lastFailure = error
                // Offline mode ended the transfer, so it starts over once the internet is allowed again.
                if (PlaybackNetworkStateStore.blocked.value) attempt = 0
            }
        }
        throw lastFailure ?: IllegalStateException("No direct audio resource available")
    }

    private suspend fun resolvePlaybackResource(
        song: SongItem,
        refresh: Boolean,
    ): PlaybackResource {
        val resolver = GlobalYouTubeRepository.streamResolver ?: error("Audio stream resolver unavailable")
        val hints =
            song
                .toContentHints()
                .copy(wantVideo = false, playbackClientOverrideId = null, sabrFirst = false)
                .withStreamCapabilities(allowHls = false, allowSabr = false, allowBoundedRange = true)
        val quality = playbackAudioQuality()
        return resolveIosAudioResource(quality, refresh, forDownload = true) { requestedQuality, isRefresh, _ ->
            if (isRefresh) {
                resolver.refresh(song.id, hints, requestedQuality, sourceSong = song)
            } else {
                resolver.resolve(song.id, hints, requestedQuality, sourceSong = song)
            }
        }
    }

    internal suspend fun saveAudio(
        song: SongItem,
        resource: PlaybackResource,
        kind: String,
        cacheMayPublish: () -> Boolean = { true },
        metadataTransaction: suspend (suspend () -> Unit) -> Unit = { database.withDatabaseTransaction(it) },
        transfer: suspend (PlaybackResource, String) -> Pair<String?, Long> = ::streamToFile,
    ) = withContext(Dispatchers.IO) {
        songStorageLocks[(song.id.hashCode() and Int.MAX_VALUE) % songStorageLocks.size].withLock songLock@{
            val id = safeAudioFileId(song.id)
            val unique = NSUUID.UUID().UUIDString
            val directory = if (kind == KIND_DOWNLOAD) downloadsDirectory else cacheDirectory
            val temporaryPath = "$directory/.$id-$unique.part"
            val storedArtist =
                (song.canonicalArtists ?: song.artists)
                    .joinToString(", ") { it.name }
                    .ifBlank { song.customArtist.orEmpty() }
            val generation: Long
            val previous: CachedAudioEntity?
            var copiedCache: Pair<String?, Long>? = null
            storageMutex.withLock {
                require(resource.isDirectFile && !resource.isSabr) { "Resolved audio is not a downloadable file" }
                require(resource.url.startsWith("https://", ignoreCase = true)) { "Audio resource must use HTTPS" }
                ensureDirectories()
                previous = database.dao().cachedAudio(song.id)?.let { rebaseEntryIfNeeded(it) }
                generation = cacheGeneration
                if (kind == KIND_CACHE && !cacheMayPublish()) return@songLock
                if (previous?.kind == kind && isValidAudio(previous.filePath, kind) &&
                    (kind != KIND_DOWNLOAD || canUseDownloadedAudio(previous, fileIsValid = true))
                ) {
                    return@songLock
                }
                if (kind == KIND_CACHE && previous != null &&
                    shouldKeepDownloadInsteadOfCache(previous, isValidAudio(previous.filePath, KIND_DOWNLOAD))
                ) {
                    return@songLock
                }

                if (kind == KIND_CACHE && resource.contentLengthBytes != null) {
                    val reservation = resource.contentLengthBytes
                    checkCacheBudget(reservation)
                    evictCacheLocked(reservation)
                }
                if (kind == KIND_DOWNLOAD && previous?.kind == KIND_CACHE) {
                    val format = database.dao().format(song.id).first()
                    if (canReuseCachedAudio(resource, format?.itag, format?.mimeType, format?.codecs, previous.fileSize) &&
                        format?.contentLength == previous.fileSize && isValidAudio(previous.filePath, KIND_CACHE) &&
                        audioSize(previous.filePath) == previous.fileSize
                    ) {
                        check(
                            availableSpace(directory) - STORAGE_RESERVE_BYTES >= previous.fileSize,
                        ) { "Insufficient space for audio download" }
                        if (!fileManager.copyItemAtPath(previous.filePath, toPath = temporaryPath, error = null)) {
                            deleteManagedFile(temporaryPath)
                            error("Could not copy cached audio")
                        }
                        copiedCache = previous.mimeType to previous.fileSize
                    }
                }
                activeTemporaryPaths.add(temporaryPath)
            }
            var finalPath: String? = null
            try {
                val (mimeType, size) = copiedCache ?: transfer(resource, temporaryPath)
                clearFragmentedMp4Durations(temporaryPath)
                currentCoroutineContext().ensureActive()
                storageMutex.withLock {
                    if (!hasSameStoredAudio(previous, database.dao().cachedAudio(song.id)) ||
                        (kind == KIND_CACHE && (cacheGeneration != generation || !cacheMayPublish()))
                    ) {
                        check(kind != KIND_DOWNLOAD) { "Audio storage changed during download" }
                        return@withLock
                    }
                    check(
                        isCompleteAudioDownload(size, resource.contentLengthBytes?.takeIf { it > 0L }) && audioSize(temporaryPath) == size,
                    ) {
                        "Stored audio is incomplete or has the wrong length"
                    }
                    val storedMimeType =
                        mimeType ?: resource.mimeType
                            ?.substringBefore(';')
                            ?.trim()
                            ?.lowercase()
                    require(isIosPlayableAudioMimeType(storedMimeType)) { "Resolved audio format is not supported by iOS playback" }
                    if (kind == KIND_CACHE) {
                        checkCacheBudget(size)
                        evictCacheLocked(size, completedTemporaryBytes = size)
                    }
                    val extension = iosAudioFileExtension(storedMimeType)
                    val publishedPath =
                        if (kind == KIND_DOWNLOAD) {
                            uniqueDownloadPath(readableAudioFileName(storedArtist, song.title, id), extension, referencedDownloadNames())
                        } else {
                            "$directory/$id-$unique$extension"
                        }
                    check(
                        fileManager.moveItemAtPath(temporaryPath, toPath = publishedPath, error = null),
                    ) { "Could not publish audio file" }
                    // Set only after the move, so a failed move never deletes a file someone else put at that name.
                    finalPath = publishedPath
                    synchronized(verifiedMp4PathsLock) { verifiedMp4Paths += publishedPath }
                    if (kind == KIND_DOWNLOAD) excludeFromBackup(publishedPath)
                    val currentTime = now()
                    replaceAudioAfterCommit(previous?.filePath, {
                        metadataTransaction {
                            val dao = database.dao()
                            val storedSong = dao.getSongById(song.id)?.song
                            val durationSeconds =
                                song.duration?.takeIf { it > 0L }
                                    ?: resource.durationSeconds?.takeIf { it > 0L }
                            if (storedSong == null) {
                                dao.upsert(
                                    SongEntity(
                                        id = song.id,
                                        title = song.canonicalTitle ?: song.title,
                                        customTitle = song.customTitle,
                                        customArtist = song.customArtist,
                                        duration = durationSeconds?.toInt() ?: -1,
                                        thumbnailUrl = song.thumbnail,
                                        albumId = song.album?.id,
                                        albumName = song.album?.name,
                                        explicit = song.isExplicit,
                                        explicitness = song.artworkExplicitness,
                                        year = song.year,
                                        libraryAddToken = song.libraryAddToken,
                                        libraryRemoveToken = song.libraryRemoveToken,
                                        isLocal = song.isLocal,
                                        isUploaded = song.isUploaded,
                                        isVideo = song.isVideoSong,
                                        isEpisode = song.isPodcast,
                                        uploadEntityId = song.uploadEntityId,
                                    ),
                                )
                                dao.storeSongArtists(song.id, song.canonicalArtists ?: song.artists)
                            } else if (storedSong.duration <= 0 && durationSeconds != null) {
                                dao.update(storedSong.copy(duration = durationSeconds.toInt()))
                            }
                            val format =
                                resource.toCachedFormatEntity(
                                    id = song.id,
                                    mimeType = storedMimeType,
                                    contentLengthBytes = resource.contentLengthBytes?.takeIf { it > 0L } ?: size,
                                )
                            if (format != null) {
                                dao.upsert(format)
                            } else {
                                dao.deleteFormat(song.id)
                            }
                            dao.upsert(
                                CachedAudioEntity(
                                    songId = song.id,
                                    title = song.title,
                                    artist = storedArtist,
                                    album = song.album?.name,
                                    thumbnailUrl = song.thumbnail,
                                    filePath = publishedPath,
                                    mimeType = storedMimeType,
                                    fileSize = size,
                                    cachedAt = currentTime,
                                    lastAccessedAt = currentTime,
                                    cacheLocation = if (kind == KIND_DOWNLOAD) IOS_DOWNLOAD_LOCATION else IOS_CACHE_LOCATION,
                                    kind = kind,
                                ),
                            )
                            if (kind == KIND_DOWNLOAD) {
                                dao.updateDownloadedInfo(song.id, true, Clock.System.now().toLocalDateTime(TimeZone.UTC))
                                dao.updateCachedInfo(song.id, false)
                            } else {
                                dao.updateCachedInfo(song.id, true)
                            }
                        }
                        finalPath = null
                        publishedPath to Unit
                    }, { deleteManagedFile(it) })
                }
            } catch (error: Exception) {
                deleteManagedFile(temporaryPath)
                finalPath?.let(::deleteManagedFile)
                throw error
            } finally {
                withContext(NonCancellable) {
                    storageMutex.withLock {
                        activeTemporaryPaths.remove(temporaryPath)
                        deleteManagedFile(temporaryPath)
                    }
                }
            }
        }
    }

    private suspend fun streamToFile(
        resource: PlaybackResource,
        path: String,
    ): Pair<String?, Long> {
        val availableBytes = availableSpace(path.substringBeforeLast('/'))
        check(fileManager.createFileAtPath(path, contents = null, attributes = null)) { "Could not create audio file" }
        val file = NSFileHandle.fileHandleForWritingAtPath(path) ?: error("Could not open audio file")
        try {
            return downloadAudioWithRanges(
                client = httpClient,
                resource = resource,
                maxBytes =
                    minOf(
                        (availableBytes - STORAGE_RESERVE_BYTES).coerceAtLeast(0L),
                        if (path.substringBeforeLast('/') == cacheDirectory) {
                            val configured = Settings.shared.maxSongCacheSize.toLong() * BYTES_PER_MEGABYTE
                            if (configured < 0L) MAXIMUM_CACHE_FILE_BYTES else minOf(configured, MAXIMUM_CACHE_FILE_BYTES)
                        } else {
                            Long.MAX_VALUE
                        },
                    ),
            ) { offset, bytes, length ->
                file.seekToFileOffset(offset.toULong())
                writeChunk(file, bytes, length)
            }
        } finally {
            file.closeFile()
        }
    }

    private fun isOpusMp4(path: String): Boolean {
        val file = NSFileHandle.fileHandleForUpdatingAtPath(path) ?: return false
        try {
            val data = file.readDataUpToLength(FRAGMENTED_MP4_HEADER_BYTES.toULong(), error = null) ?: return false
            val header = data.bytes?.readBytes(data.length.toInt()) ?: return false
            // The remuxer writes stsd before its potentially large sample tables.
            return hasOpusMp4SampleEntry(header)
        } finally {
            file.closeFile()
        }
    }

    private fun clearFragmentedMp4Durations(path: String) {
        val file = NSFileHandle.fileHandleForUpdatingAtPath(path) ?: return
        try {
            val data = file.readDataUpToLength(FRAGMENTED_MP4_HEADER_BYTES.toULong(), error = null) ?: return
            val header = data.bytes?.readBytes(data.length.toInt()) ?: return
            if (!clearFragmentedMp4MovieDurations(header)) return
            file.seekToFileOffset(0u)
            writeChunk(file, header, header.size)
        } finally {
            file.closeFile()
        }
    }

    private suspend fun evictCache() = withContext(Dispatchers.IO) { storageMutex.withLock { evictCacheLocked() } }

    private fun checkCacheBudget(bytes: Long) {
        val configuredBytes = Settings.shared.maxSongCacheSize.toLong() * BYTES_PER_MEGABYTE
        check(configuredBytes < 0L || bytes <= configuredBytes) { "Audio exceeds cache budget" }
    }

    private suspend fun evictCacheLocked(
        reservedBytes: Long = 0L,
        completedTemporaryBytes: Long = 0L,
        cachedEntries: List<Pair<CachedAudioEntity, Long>>? = null,
    ): Long {
        val entries = cachedEntries ?: database.dao().cachedAudioByLastAccessed(KIND_CACHE).map { it to audioSize(it.filePath) }
        var used = totalAudioSize(entries.map { it.second })
        val maxBytes =
            audioCacheBudget(
                Settings.shared.maxSongCacheSize.toLong() * BYTES_PER_MEGABYTE,
                used,
                availableSpace(cacheDirectory),
                STORAGE_RESERVE_BYTES,
                completedTemporaryBytes = completedTemporaryBytes,
            )
        for ((entry, size) in entries) {
            if (used + reservedBytes <= maxBytes) break
            if (removeStoredAudio(entry)) used = (used - size).coerceAtLeast(0L)
        }
        check(reservedBytes == 0L || used + reservedBytes <= maxBytes) { "Insufficient space for audio cache" }
        return used
    }

    private fun updateRequestLocked(
        songId: String,
        persistImmediately: Boolean = true,
        transform: (IosDownloadQueueRequest) -> IosDownloadQueueRequest,
    ) {
        if (!downloadQueue.update(songId, transform)) return
        if (persistImmediately) {
            persistQueueLocked()
        } else if (queuePersistenceJob?.isActive != true) {
            queuePersistenceJob =
                managerScope.launch {
                    delay(500)
                    queueMutex.withLock {
                        Settings.shared.downloadQueueJson = downloadQueue.encode()
                        queuePersistenceJob = null
                    }
                }
        }
    }

    private fun readQueue(): List<IosDownloadQueueRequest> = downloadQueue.values()

    private fun writeQueue(queue: List<IosDownloadQueueRequest>) {
        downloadQueue.replace(queue)
        persistQueueLocked()
    }

    private fun persistQueueLocked() {
        queuePersistenceJob?.cancel()
        queuePersistenceJob = null
        Settings.shared.downloadQueueJson = downloadQueue.encode()
    }

    private fun ensureDirectories() {
        check(fileManager.createDirectoryAtPath(downloadsDirectory, withIntermediateDirectories = true, attributes = null, error = null)) {
            "Could not create downloads directory"
        }
        check(fileManager.createDirectoryAtPath(cacheDirectory, withIntermediateDirectories = true, attributes = null, error = null)) {
            "Could not create audio cache directory"
        }
        check(excludeFromBackup(downloadsDirectory)) { "Could not exclude downloads from iCloud backup" }
    }

    // A record can outlive its file when the user deletes it in Files, so its name stays reserved until reconciliation.
    // Compare names, not paths: a stored path can carry an old container prefix that still rebases into this folder.
    private suspend fun referencedDownloadNames(): Set<String> =
        database.dao().cachedAudioByLastAccessed(KIND_DOWNLOAD).mapTo(mutableSetOf()) { it.filePath.substringAfterLast('/') }

    private fun uniqueDownloadPath(
        baseName: String,
        extension: String,
        reservedNames: Set<String>,
    ): String =
        generateSequence(1) { it + 1 }
            .map { index ->
                if (index == 1) "$downloadsDirectory/$baseName$extension" else "$downloadsDirectory/$baseName ($index)$extension"
            }.first { !fileManager.fileExistsAtPath(it) && it !in activeTemporaryPaths && it.substringAfterLast('/') !in reservedNames }

    private suspend fun migrateLegacyDownloads() {
        if (!fileManager.fileExistsAtPath(legacyDownloadsDirectory)) return
        var migrated = true
        val entries = database.dao().cachedAudioByLastAccessed(KIND_DOWNLOAD)
        val reservedNames = entries.mapTo(mutableSetOf()) { it.filePath.substringAfterLast('/') }
        entries.forEach { entry ->
            if (isManagedPath(entry.filePath, downloadsDirectory)) return@forEach
            val name = entry.filePath.substringAfterLast('/')
            val legacyPath = "$legacyDownloadsDirectory/$name"
            if (!isManagedPath(legacyPath, legacyDownloadsDirectory) || name.endsWith(".part") ||
                fileManager.attributesOfItemAtPath(legacyPath, error = null)?.get(NSFileType) != NSFileTypeRegular
            ) {
                return@forEach
            }
            // Point a stale container path at the file's real location first, so a failure below never leaves
            // a row that reconciliation would drop while the file sits in the legacy folder.
            if (entry.filePath != legacyPath) database.dao().upsert(entry.copy(filePath = legacyPath))
            val extension = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
            val target =
                uniqueDownloadPath(readableAudioFileName(entry.artist, entry.title, name.removeSuffix(extension)), extension, reservedNames)
            reservedNames += target.substringAfterLast('/')
            // Keep the original until the new path is committed, so an interrupted migration retries from it.
            val placed =
                fileManager.linkItemAtPath(legacyPath, toPath = target, error = null) ||
                    fileManager.copyItemAtPath(legacyPath, toPath = target, error = null)
            if (!placed) {
                migrated = false
                return@forEach
            }
            excludeFromBackup(target)
            try {
                database.dao().upsert(entry.copy(filePath = target))
            } catch (error: Throwable) {
                fileManager.removeItemAtPath(target, error = null)
                throw error
            }
            if (!fileManager.removeItemAtPath(legacyPath, error = null)) migrated = false
        }
        if (!migrated) {
            Logger.w("IosAudioDownloadManager", "Could not move every download out of Application Support")
        } else if (!fileManager.removeItemAtPath(legacyDownloadsDirectory, error = null)) {
            Logger.w("IosAudioDownloadManager", "Could not remove the old downloads directory")
        }
    }

    private fun excludeFromBackup(path: String): Boolean =
        NSURL.fileURLWithPath(path).setResourceValue(true, NSURLIsExcludedFromBackupKey, error = null)

    private fun availableSpace(path: String): Long {
        val value = fileManager.attributesOfFileSystemForPath(path, error = null)?.get(NSFileSystemFreeSize) as? NSNumber
        return requireNotNull(value?.longLongValue?.takeIf { it >= 0L }) { "Could not determine available storage" }
    }

    private fun isValidAudio(
        path: String,
        kind: String,
    ): Boolean = isManagedAudioPath(path, kind) && audioSize(path) >= MINIMUM_AUDIO_BYTES

    private fun audioSize(path: String): Long =
        (fileManager.attributesOfItemAtPath(path, error = null)?.get(NSFileSize) as? NSNumber)?.longLongValue?.coerceAtLeast(0L)
            ?: 0L

    private fun directorySize(path: String): Long {
        val entries = fileManager.contentsOfDirectoryAtPath(path, error = null)?.filterIsInstance<String>().orEmpty()
        return totalAudioSize(entries.map { audioSize("$path/$it") })
    }

    // Downloads that could not be migrated yet stay playable and removable in the legacy folder.
    private fun isManagedAudioPath(
        path: String,
        kind: String,
    ): Boolean =
        if (kind == KIND_DOWNLOAD) {
            isManagedPath(path, downloadsDirectory) || isManagedPath(path, legacyDownloadsDirectory)
        } else {
            isManagedPath(path, cacheDirectory)
        }

    private fun isManagedPath(
        path: String,
        directory: String,
    ): Boolean {
        if (!path.startsWith("$directory/")) return false
        val name = path.removePrefix("$directory/")
        return name.isNotBlank() && '/' !in name && name != "." && name != ".."
    }

    private suspend fun removeStoredAudio(entry: CachedAudioEntity): Boolean =
        removeAudioAfterFileDeletion(entry, ::deleteManagedFile) { removed ->
            database.withDatabaseTransaction {
                database.dao().deleteCachedAudio(removed.songId)
                if (removed.kind == KIND_DOWNLOAD) {
                    database.dao().updateDownloadedInfo(removed.songId, false, null)
                } else {
                    database.dao().updateCachedInfo(removed.songId, false)
                }
            }
        }

    private suspend fun rebaseEntryIfNeeded(entry: CachedAudioEntity): CachedAudioEntity {
        val expectedDirectory = if (entry.kind == KIND_DOWNLOAD) downloadsDirectory else cacheDirectory
        if (fileManager.fileExistsAtPath(entry.filePath)) return entry
        val rebased = rebasedAudioPath(entry.filePath, expectedDirectory)
        if (rebased != null && fileManager.fileExistsAtPath(rebased)) {
            val updated = entry.copy(filePath = rebased)
            database.dao().upsert(updated)
            return updated
        }
        return entry
    }

    private fun deleteManagedFile(path: String): Boolean {
        try {
            synchronized(verifiedMp4PathsLock) { verifiedMp4Paths.remove(path) }
            if (!fileManager.fileExistsAtPath(path)) return true
            val removed =
                (isManagedAudioPath(path, KIND_DOWNLOAD) || isManagedAudioPath(path, KIND_CACHE)) &&
                    fileManager.removeItemAtPath(path, error = null)
            if (!removed) Logger.w("IosAudioDownloadManager", "Could not remove managed audio file")
            return removed
        } finally {
            invalidateStorageUsage()
        }
    }

    private fun removePartialFiles(directory: String) {
        fileManager
            .contentsOfDirectoryAtPath(directory, error = null)
            ?.filterIsInstance<String>()
            ?.filter { TEMPORARY_AUDIO_NAME.matches(it) && "$directory/$it" !in activeTemporaryPaths }
            ?.forEach { deleteManagedFile("$directory/$it") }
    }

    private fun removeDirectoryFiles(
        directory: String,
        retainedPaths: Set<String>,
    ): Boolean {
        val names = fileManager.contentsOfDirectoryAtPath(directory, error = null)?.filterIsInstance<String>() ?: return false
        var removed = true
        names.forEach { name ->
            val path = "$directory/$name"
            if (path !in retainedPaths && path !in activeTemporaryPaths && !deleteManagedFile(path)) removed = false
        }
        return removed
    }

    private fun now(): Long = Clock.System.now().toEpochMilliseconds()

    private fun writeChunk(
        file: NSFileHandle,
        bytes: ByteArray,
        length: Int,
    ) {
        val data = bytes.usePinned { NSData.create(it.addressOf(0), length.toULong()) }
        check(file.writeData(data, error = null)) { "Could not write audio file" }
    }

    companion object {
        private const val STARTUP_MAINTENANCE_DELAY_MS = 1_500L

        // Matches the ".<id>-<UUID>.part" names saveAudio writes, never a user's own file.
        private val TEMPORARY_AUDIO_NAME = Regex("""\.[A-Za-z0-9._-]+-[0-9A-F]{8}(-[0-9A-F]{4}){3}-[0-9A-F]{12}\.part""")
        private const val MAXIMUM_CACHE_FILE_BYTES = 512L * 1024 * 1024
        private const val STORAGE_RESERVE_BYTES = 16L * 1024L * 1024L
        private const val BYTES_PER_MEGABYTE = 1_048_576L
        private const val IOS_DOWNLOAD_LOCATION = "IOS_APPLICATION_SUPPORT"
        private const val IOS_CACHE_LOCATION = "IOS_CACHES"
    }
}

data class IosStorageUsage(
    val cacheBytes: Long,
    val downloadBytes: Long,
    val freeBytes: Long,
) {
    val totalBytes: Long get() = totalAudioSize(listOf(cacheBytes, downloadBytes))
}

private typealias IosDownloadQueueState = AudioDownloadState

internal fun iosAudioFileExtension(mimeType: String?): String =
    when (mimeType?.substringBefore(';')?.lowercase()) {
        "audio/mp4", "audio/aac", "audio/x-m4a" -> ".m4a"
        "audio/mpeg", "audio/mp3" -> ".mp3"
        "audio/wav", "audio/x-wav" -> ".wav"
        else -> ".audio"
    }
