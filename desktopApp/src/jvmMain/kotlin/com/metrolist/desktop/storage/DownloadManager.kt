/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.storage

import com.metrolist.desktop.utils.AppLogger
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.upsertHistorySong
import com.metrolist.shared.db.withDatabaseTransaction
import com.metrolist.shared.model.AlbumTiny
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.artworkExplicitness
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.network.ExpectedHttpFailureStatusCodes
import com.metrolist.shared.network.HttpFailureLog
import com.metrolist.shared.network.awaitOfflineModeAllowsInternet
import com.metrolist.shared.network.sharedHttpEngine
import com.metrolist.shared.network.sharedHttpTransportHandlesFailures
import com.metrolist.shared.playback.PlaybackFailureCategory
import com.metrolist.shared.playback.PlaybackFailureClassifier
import com.metrolist.shared.playback.PlaybackHttpStatusCarrier
import com.metrolist.shared.playback.downloadSabrAudio
import com.metrolist.shared.playback.importOpusDownload
import com.metrolist.shared.playback.opus.downloadOrigin
import com.metrolist.shared.playback.playbackAudioQuality
import com.metrolist.shared.repository.LyricsRepository
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.storage.DownloadedAlbums
import com.metrolist.shared.storage.DownloadedPlaylists
import com.metrolist.shared.storage.PlaylistDownloadBatch
import com.metrolist.shared.storage.PlaylistSubscription
import com.metrolist.shared.utils.PortableMode
import com.metrolist.shared.utils.WHITESPACE_REGEX
import com.metrolist.shared.utils.XdgUtils
import com.metrolist.shared.utils.moveReplacing
import com.metrolist.shared.youtube.extraction.models.toContentHints
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import com.metrolist.shared.youtube.playback.PlaybackResource
import com.metrolist.shared.youtube.playback.isYouTubeRefusingNetwork
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.headers
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import io.ktor.utils.io.exhausted
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.readFully
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.koin.mp.KoinPlatform
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private class StreamRejectedException(
    override val playbackHttpStatusCode: Int,
) : IOException("HTTP $playbackHttpStatusCode: Stream URL expired"),
    PlaybackHttpStatusCarrier

private class AudioRateLimitedException : IOException("HTTP 429: Audio server refuses requests from this network")

private val CONTENT_RANGE = Regex("^(?i:bytes) (\\d+)-(\\d+)/(\\d+)$")
private val UNSAFE_FILE_NAME_CHARACTER = Regex("""[\u0000-\u001F\u007F<>:"/\\|?*]""")

enum class DownloadState { NOT_DOWNLOADED, QUEUED, DOWNLOADING, DOWNLOADED, FAILED }

internal fun cancelDownloadJobs(
    songIds: Set<String>,
    jobs: MutableMap<String, Job>,
) {
    songIds.forEach { songId -> jobs.remove(songId)?.cancel() }
}

internal fun playlistDownloadState(
    songIds: Set<String>,
    states: Map<String, DownloadState>,
): DownloadState =
    when {
        songIds.isEmpty() -> DownloadState.NOT_DOWNLOADED
        songIds.all { states[it] == DownloadState.DOWNLOADED } -> DownloadState.DOWNLOADED
        songIds.any { states[it] == DownloadState.QUEUED || states[it] == DownloadState.DOWNLOADING } -> DownloadState.DOWNLOADING
        else -> DownloadState.NOT_DOWNLOADED
    }

internal fun playlistDownloadProgress(
    songIds: Set<String>,
    states: Map<String, DownloadState>,
    progress: Map<String, Float>,
): Int {
    if (songIds.isEmpty()) return 0
    return (
        songIds.sumOf { songId ->
            if (states[songId] == DownloadState.DOWNLOADED) {
                1.0
            } else {
                progress[songId]?.coerceIn(0f, 1f)?.toDouble()
                    ?: 0.0
            }
        } / songIds.size * 100
    ).toInt()
}

internal fun localPlaybackResource(
    songId: String,
    path: String,
    song: SongItem?,
    profileId: String,
    loudnessDb: Double?,
    perceptualLoudnessDb: Double?,
): PlaybackResource =
    PlaybackResource(
        videoId = songId,
        url = path,
        headers = emptyMap(),
        loudnessDb = loudnessDb,
        perceptualLoudnessDb = perceptualLoudnessDb,
        expiresAt = null,
        clientName = "local",
        allowPlaybackTrackingFallback =
            song != null && song.id == songId && !song.isLocal && !song.isUploaded && !song.isPodcast && !songId.startsWith("local_"),
        profileId = profileId,
    )

@Serializable
data class DownloadedFile(
    val songId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String?,
    val audioFilePath: String,
    val thumbnailFilePath: String?,
    val duration: Long?,
    val downloadDate: Long,
    val album: String? = null,
    val year: Int? = null,
    val sourceUrl: String? = null,
    val mimeType: String? = null,
    val explicitness: Boolean? = null,
    val loudnessDb: Double? = null,
    val perceptualLoudnessDb: Double? = null,
) {
    fun toPlaybackResource(song: SongItem?): PlaybackResource =
        localPlaybackResource(
            songId = songId,
            path = audioFilePath,
            song = song,
            profileId = "downloaded-audio",
            loudnessDb = loudnessDb,
            perceptualLoudnessDb = perceptualLoudnessDb,
        )

    fun toSongItem(): SongItem {
        val localThumb =
            thumbnailFilePath?.takeIf { DownloadManager.safePersistedFile(it)?.isFile == true }?.let {
                File(it)
                    .toURI()
                    .toString()
            }
        return SongItem(
            id = songId,
            title = title,
            artists = artist.takeIf(String::isNotBlank)?.let { listOf(ArtistTiny(id = null, name = it)) }.orEmpty(),
            thumbnail =
                localThumb ?: thumbnailUrl ?: "https://i.ytimg.com/vi/$songId/hqdefault.jpg".takeUnless { songId.startsWith("local_") },
            isLocal = songId.startsWith("local_"),
            duration = duration,
            album = album?.let { AlbumTiny(id = null, name = it) },
            year = year,
            isExplicit = explicitness == true,
            explicitness = explicitness,
        )
    }
}

internal data class HttpByteRange(
    val start: Long,
    val end: Long,
    val total: Long,
)

internal fun parseHttpByteRange(value: String?): HttpByteRange? {
    val match = CONTENT_RANGE.matchEntire(value ?: return null) ?: return null
    val start = match.groupValues[1].toLongOrNull() ?: return null
    val end = match.groupValues[2].toLongOrNull() ?: return null
    val total = match.groupValues[3].toLongOrNull() ?: return null
    return HttpByteRange(start, end, total).takeIf { start <= end && end < total }
}

object DownloadManager {
    private val database: MusicDatabase? by lazy { KoinPlatform.getKoinOrNull()?.getOrNull<MusicDatabase>() }
    private const val PROGRESS_STEP_BYTES = 256L * 1024
    private const val MAX_AUDIO_BYTES = 512L * 1024 * 1024
    private const val MAX_THUMBNAIL_BYTES = 16L * 1024 * 1024
    private const val MIN_AUDIO_BYTES = 1024L
    private const val MIN_THUMBNAIL_BYTES = 512L
    private val RETRYABLE_STREAM_FAILURE_STATUS_CODES =
        setOf(HttpStatusCode.Forbidden.value, HttpStatusCode.Gone.value)

    private val clientDelegate =
        lazy {
            HttpClient(sharedHttpEngine) {
                install(HttpFailureLog) { transportHandledByEngine = sharedHttpTransportHandlesFailures }
                install(HttpTimeout) {
                    connectTimeoutMillis = 15_000
                    requestTimeoutMillis = 10 * 60_000
                    socketTimeoutMillis = 30_000
                }
                expectSuccess = false
            }
        }
    private val client by clientDelegate

    // Downloads hold threads for files, FFmpeg and metadataLock. Dispatchers.IO has only a few threads on desktop, and the
    // database, playback and the HTTP engine need them, so downloads get their own.
    private val downloadDispatcher = Dispatchers.IO.limitedParallelism(6, "Downloads")
    private val scope = CoroutineScope(downloadDispatcher + SupervisorJob())

    // Finish accepted queue changes on exit without waiting for transfers or enrichment.
    private val queueChanges = SupervisorJob(scope.coroutineContext[Job])
    private val queueScope = CoroutineScope(Dispatchers.IO.limitedParallelism(1, "Download queue") + queueChanges)
    private val downloadSemaphore = Semaphore(6)
    private val transcodeSemaphore = Semaphore(2)
    private val enrichmentSemaphore = Semaphore(6)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val pendingSongs = mutableMapOf<String, SongItem>()
    private val deferredDownloadBatches = mutableListOf<Set<String>>()
    private var persistedDownloadIds: Set<String>? = null
    private var queueSaveJob: Job? = null
    private val enrichmentJobs = ConcurrentHashMap<String, Job>()
    private val lyricsEnricher by lazy {
        DownloadLyricsEnricher(
            scope,
            cachedIds = { ids ->
                database
                    ?.dao()
                    ?.cachedLyricsIds(ids)
                    ?.toSet()
                    .orEmpty()
            },
            fetch = ::cacheDownloadLyrics,
            isDownloaded = ::isDownloaded,
        )
    }
    private val metadataLock = Any()
    private val removedDownloadIds = mutableSetOf<String>()

    // Songs the user stopped or dismissed; tracked playlists must not queue them again after a restart.
    private val stoppedDownloadIds: MutableSet<String> by lazy {
        runCatching { Json.decodeFromString<Set<String>>(Settings.shared.desktopStoppedDownloadIdsJson) }
            .getOrDefault(emptySet())
            .toMutableSet()
    }

    private fun saveStoppedDownloadIds() {
        Settings.shared.desktopStoppedDownloadIdsJson = Json.encodeToString<Set<String>>(stoppedDownloadIds)
    }

    private val metadataStore by lazy { DownloadMetadataStore(downloadMetadataFile) }
    private var catalogLoaded = false
    private val queueStore by lazy { DownloadQueueStore(File(downloadMetadataFile.parentFile, "download-queue.json")) }
    private var released = false
    private var downloadRequestGeneration = 0L
    private var downloadRemovalRevision = 0L

    // Keep removal history after fresh requests so earlier deferred batches stay invalid.
    private val downloadRemovalRevisions = mutableMapOf<String, Long>()

    private val _downloadStates = MutableStateFlow<Map<String, DownloadState>>(emptyMap())
    val downloadStates: StateFlow<Map<String, DownloadState>> = _downloadStates.asStateFlow()
    private val _downloadProgress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val downloadProgress: StateFlow<Map<String, Float>> = _downloadProgress.asStateFlow()
    private val _downloadedFiles = MutableStateFlow<List<DownloadedFile>>(emptyList())
    val downloadedFiles: StateFlow<List<DownloadedFile>> = _downloadedFiles.asStateFlow()

    private val _sessionCompletedCount = MutableStateFlow(0)
    val sessionCompletedCount: StateFlow<Int> = _sessionCompletedCount.asStateFlow()
    private val _downloadTitles = MutableStateFlow<Map<String, String>>(emptyMap())
    val downloadTitles: StateFlow<Map<String, String>> = _downloadTitles.asStateFlow()

    fun getDefaultDownloadDir(): File = File(XdgUtils.getXdgDataHome(), "metrolist/downloads").also { it.mkdirs() }

    fun getDownloadDir(): File =
        Settings.shared.customDownloadPath
            .takeIf(String::isNotBlank)
            ?.let { File(PortableMode.rebase(it)) } ?: getDefaultDownloadDir()

    private val directories by lazy {
        DownloadDirectories(getDefaultDownloadDir(), File(downloadMetadataFile.parentFile, "download-directories.json"))
    }

    fun changeDownloadDirectory(directory: File?) {
        synchronized(metadataLock) {
            directories.rememberChange(getDownloadDir(), directory ?: getDefaultDownloadDir())
            Settings.shared.customDownloadPath = directory?.canonicalPath.orEmpty()
        }
    }

    private val downloadBaseDir: File
        get() = getDownloadDir()

    private val downloadMetadataFile: File by lazy {
        val dir = File(XdgUtils.getXdgStateHome(), "metrolist").also { check(it.mkdirs() || it.isDirectory) }
        File(dir, "downloads.json")
    }

    init {
        runCatching { synchronized(metadataLock) { loadMetadata() } }.onFailure {
            AppLogger.error("DownloadManager", "Download catalog is unavailable; metadata changes are blocked until it can be read", it)
        }
        val restoredQueue =
            runCatching { queueStore.load().also { requests -> persistedDownloadIds = requests.mapTo(mutableSetOf()) { it.song.id } } }
                .getOrElse {
                    AppLogger.error("DownloadManager", "Download queue is unavailable; queue changes are blocked", it)
                    emptyList()
                }.filter { isDownloadableSong(it.song) && !isDownloaded(it.song.id) && it.song.id !in stoppedDownloadIds }
        restoredQueue.associateTo(pendingSongs) { it.song.id to it.song }
        _downloadStates.update { states ->
            states + restoredQueue.associate { it.song.id to if (it.failed) DownloadState.FAILED else DownloadState.QUEUED }
        }
        _downloadTitles.value = pendingSongs.mapValues { it.value.title }
        scope.launch {
            SongLikeState.newLikes.collect { song ->
                if (Settings.shared.autoDownloadOnLike) download(song)
            }
        }
        scope.launch {
            synchronized(metadataLock) {
                startDownloads(
                    restoredQueue
                        .filterNot { it.failed }
                        .map { it.song }
                        .filter { _downloadStates.value[it.id] == DownloadState.QUEUED && pendingSongs[it.id] == it },
                )
            }
            database?.let {
                DownloadedPlaylists.observe(scope, it) { beginPlaylistDownloadBatch() }
                DownloadedPlaylists.sync(it, beginPlaylistDownloadBatch())
            }
        }
    }

    internal fun isValidSongId(songId: String): Boolean =
        songId.isNotBlank() && songId.length <= 128 && songId.all { it.isLetterOrDigit() || it == '-' || it == '_' }

    private fun fileInDownloadDir(
        name: String,
        isImage: Boolean = false,
    ): File {
        val base = (if (isImage) getDefaultDownloadDir() else downloadBaseDir).canonicalFile
        val file = File(base, name).canonicalFile
        require(file.parentFile == base) { "Invalid download path" }
        return file
    }

    internal fun buildAudioBaseName(
        title: String,
        artist: String,
        songId: String,
    ): String {
        val rawTitle = title.takeIf(String::isNotBlank) ?: songId
        val rawName = artist.takeIf(String::isNotBlank)?.let { "$rawTitle by $it" } ?: rawTitle
        val sanitized =
            rawName
                .replace(UNSAFE_FILE_NAME_CHARACTER, "_")
                .replace(WHITESPACE_REGEX, " ")
                .trim()
                .trimEnd('.', ' ')
                .ifBlank { songId }
                .let { if (WINDOWS_RESERVED_FILE_NAME.matches(it)) "_$it" else it }
        return truncateUtf8(sanitized, MAX_AUDIO_BASE_NAME_BYTES)
    }

    private fun reserveAudioDestination(
        song: SongItem,
        extension: String,
    ): File {
        val artist = song.artists.joinToString(", ") { it.name }
        val baseName = buildAudioBaseName(song.title, artist, song.id)
        val idSuffix = song.id.take(8)
        repeat(MAX_FILE_NAME_ATTEMPTS) { attempt ->
            val suffix =
                when (attempt) {
                    0 -> ""
                    1 -> " [$idSuffix]"
                    else -> " [$idSuffix-$attempt]"
                }
            val candidate = fileInDownloadDir("$baseName$suffix.$extension")
            try {
                Files.createFile(candidate.toPath())
                return candidate
            } catch (_: FileAlreadyExistsException) {
            }
        }
        throw IOException("Unable to reserve a unique download filename")
    }

    private fun truncateUtf8(
        value: String,
        maxBytes: Int,
    ): String {
        val result = StringBuilder()
        var byteCount = 0
        val codePoints = value.codePoints().iterator()
        while (codePoints.hasNext()) {
            val part = String(Character.toChars(codePoints.nextInt()))
            val partBytes = part.toByteArray(Charsets.UTF_8).size
            if (byteCount + partBytes > maxBytes) break
            result.append(part)
            byteCount += partBytes
        }
        return result.toString().trimEnd('.', ' ')
    }

    fun safePersistedFile(path: String): File? = directories.safeFile(path, getDownloadDir())

    private suspend fun cacheDownloadLyrics(song: SongItem) {
        try {
            val lyricsRepo = KoinPlatform.getKoinOrNull()?.getOrNull<LyricsRepository>() ?: return
            lyricsRepo.getLyrics(
                videoId = song.id,
                title = song.title,
                artist = song.artists.joinToString(", ") { it.name },
                duration = song.duration?.times(1000L),
                album = song.album?.name,
                preferredProviders = Settings.shared.lyricsFetchProviders,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLogger.error("DownloadManager", "Lyrics remain pending for ${song.id}", e)
        }
    }

    private fun mimeToExtension(
        mime: String?,
        isImage: Boolean,
    ): String =
        when (mime?.substringBefore(';')?.trim()?.lowercase()) {
            "audio/webm" -> ".webm"
            "audio/mpeg", "audio/mp3" -> ".mp3"
            "audio/mp4", "audio/x-m4a", "audio/aac", "audio/mp4a-latm" -> ".m4a"
            "audio/ogg", "audio/opus" -> ".ogg"
            "audio/flac" -> ".flac"
            "video/mp4" -> ".mp4"
            "image/jpeg" -> ".jpg"
            "image/png" -> ".png"
            "image/webp" -> ".webp"
            "image/avif" -> ".avif"
            else -> if (isImage) ".jpg" else ".audio"
        }

    internal fun promoteTempFile(
        temp: File,
        destination: File,
        minimumBytes: Long,
    ): Boolean {
        if (!temp.isFile || temp.length() < minimumBytes) return false
        return try {
            moveReplacing(temp.toPath(), destination.toPath())
            destination.isFile && destination.length() >= minimumBytes && !temp.exists()
        } catch (_: IOException) {
            false
        }
    }

    private const val RANGE_CHUNK_BYTES = 1024L * 1024L

    private suspend fun downloadUrl(
        url: String,
        baseName: String,
        isImage: Boolean,
        headers: Map<String, String> = emptyMap(),
        onProgress: ((written: Long, total: Long?) -> Unit)? = null,
        expectedFailureStatusCodes: Set<Int> = emptySet(),
    ): String? =
        withContext(downloadDispatcher) {
            if (url.isBlank()) return@withContext null
            if (!isImage) {
                val parallelResult =
                    runCatching {
                        downloadUrlParallel(
                            url,
                            baseName,
                            headers,
                            onProgress,
                            expectedFailureStatusCodes + RETRYABLE_STREAM_FAILURE_STATUS_CODES,
                        )
                    }.getOrNull()
                if (parallelResult != null) return@withContext parallelResult
            }
            downloadUrlSingle(url, baseName, isImage, headers, onProgress, expectedFailureStatusCodes)
        }

    private suspend fun downloadUrlParallel(
        url: String,
        baseName: String,
        headers: Map<String, String>,
        onProgress: ((written: Long, total: Long?) -> Unit)?,
        expectedFailureStatusCodes: Set<Int>,
    ): String? =
        coroutineScope {
            val (headStatus, headHeaders) =
                client
                    .prepareGet(url) {
                        attributes.put(ExpectedHttpFailureStatusCodes, expectedFailureStatusCodes + (400..599))
                        headers.forEach { (key, value) -> this.headers.append(key, value) }
                        this.headers.append("Range", "bytes=0-0")
                    }.execute { it.status to it.headers }
            if (headStatus.value != 206) {
                if (headStatus.value == 403 || headStatus.value == 410) {
                    throw StreamRejectedException(headStatus.value)
                }
                return@coroutineScope null
            }
            val initialRange = parseHttpByteRange(headHeaders["Content-Range"]) ?: return@coroutineScope null
            if (initialRange.start != 0L || initialRange.end != 0L) return@coroutineScope null
            val totalBytes = initialRange.total
            if (totalBytes <= 0L || totalBytes > MAX_AUDIO_BYTES) return@coroutineScope null
            if (downloadBaseDir.usableSpace <= totalBytes + 1024 * 1024L) return@coroutineScope null

            val temp =
                Files
                    .createTempFile(
                        downloadBaseDir.toPath(),
                        "$baseName.",
                        mimeToExtension(headHeaders["Content-Type"], false),
                    ).toFile()
            var completed = false

            try {
                RandomAccessFile(temp, "rw").use { it.setLength(totalBytes) }
                val numChunks = ((totalBytes + RANGE_CHUNK_BYTES - 1) / RANGE_CHUNK_BYTES).toInt()
                val writtenBytes = AtomicLong(0L)
                var lastReported = 0L

                val chunkSem = Semaphore(4)
                val jobs =
                    (0 until numChunks).map { index ->
                        val start = index * RANGE_CHUNK_BYTES
                        val end = (start + RANGE_CHUNK_BYTES - 1).coerceAtMost(totalBytes - 1)
                        async {
                            chunkSem.withPermit {
                                client
                                    .prepareGet(url) {
                                        if (expectedFailureStatusCodes.isNotEmpty()) {
                                            attributes.put(ExpectedHttpFailureStatusCodes, expectedFailureStatusCodes)
                                        }
                                        headers.forEach { (key, value) -> this.headers.append(key, value) }
                                        this.headers.append("Range", "bytes=$start-$end")
                                    }.execute { response ->
                                        if (response.status.value != 206) throw IOException("Chunk HTTP ${response.status.value}")
                                        val range = parseHttpByteRange(response.headers["Content-Range"])
                                        if (range == null || range.start != start || range.end != end || range.total != totalBytes) {
                                            throw IOException("Invalid chunk Content-Range")
                                        }
                                        val bytes = ByteArray((end - start + 1).toInt())
                                        val body = response.bodyAsChannel()
                                        body.readFully(bytes)
                                        if (!body.exhausted()) throw IOException("Invalid chunk size")
                                        RandomAccessFile(temp, "rw").use { raf ->
                                            raf.seek(start)
                                            raf.write(bytes)
                                        }
                                        val newWritten = writtenBytes.addAndGet(bytes.size.toLong())
                                        if (newWritten - lastReported >= PROGRESS_STEP_BYTES) {
                                            lastReported = newWritten
                                            onProgress?.invoke(newWritten, totalBytes)
                                        }
                                    }
                            }
                        }
                    }
                jobs.awaitAll()
                onProgress?.invoke(totalBytes, totalBytes)

                if (!temp.isFile || temp.length() < MIN_AUDIO_BYTES) return@coroutineScope null
                completed = true
                temp.absolutePath
            } finally {
                if (!completed) temp.delete()
            }
        }

    internal suspend fun downloadUrlSingle(
        url: String,
        baseName: String,
        isImage: Boolean,
        headers: Map<String, String>,
        onProgress: ((written: Long, total: Long?) -> Unit)?,
        expectedFailureStatusCodes: Set<Int> = emptySet(),
    ): String? =
        withContext(downloadDispatcher) {
            var temp: File? = null
            try {
                client
                    .prepareGet(url) {
                        if (expectedFailureStatusCodes.isNotEmpty()) {
                            attributes.put(ExpectedHttpFailureStatusCodes, expectedFailureStatusCodes)
                        }
                        headers.forEach { (key, value) -> this.headers.append(key, value) }
                    }.execute { response ->
                        if (!response.status.isSuccess()) {
                            if (response.status.value == 403 || response.status.value == 410) {
                                throw StreamRejectedException(response.status.value)
                            }
                            if (!isImage && response.status == HttpStatusCode.TooManyRequests) throw AudioRateLimitedException()
                            if (!isImage &&
                                response.status == HttpStatusCode.ServiceUnavailable &&
                                response.headers[HttpHeaders.RetryAfter] == null
                            ) {
                                throw IOException("HTTP 503: Audio temporarily unavailable")
                            }
                            return@execute null
                        }
                        val range =
                            if (response.status.value == 206) {
                                parseHttpByteRange(response.headers["Content-Range"])
                                    ?.takeIf { it.start == 0L && it.end == it.total - 1 } ?: return@execute null
                            } else {
                                null
                            }
                        val limit = if (isImage) MAX_THUMBNAIL_BYTES else MAX_AUDIO_BYTES
                        val totalBytes = range?.total ?: response.headers["Content-Length"]?.toLongOrNull()?.takeIf { it > 0 }
                        totalBytes?.let { if (it > limit) return@execute null }
                        val targetBaseDir = if (isImage) getDefaultDownloadDir() else downloadBaseDir
                        val pendingFile = Files.createTempFile(targetBaseDir.toPath(), "$baseName.", ".tmp").toFile()
                        temp = pendingFile
                        if (targetBaseDir.usableSpace <= (totalBytes ?: MIN_AUDIO_BYTES) + 1024 * 1024) {
                            return@execute null
                        }
                        var written = 0L
                        val bufferSize = if (isImage) DEFAULT_BUFFER_SIZE else 64 * 1024
                        pendingFile.outputStream().use { output ->
                            val body = response.bodyAsChannel()
                            val buffer = ByteArray(bufferSize)
                            while (true) {
                                val count = body.readAvailable(buffer)
                                if (count < 0) break
                                written += count
                                if (written > limit || targetBaseDir.usableSpace < count + 1024 * 1024L) {
                                    throw IOException("Download limit or disk space exceeded")
                                }
                                output.write(buffer, 0, count)
                                onProgress?.invoke(written, totalBytes)
                            }
                            output.flush()
                        }
                        val minimum = if (isImage) MIN_THUMBNAIL_BYTES else MIN_AUDIO_BYTES
                        if (written < minimum || (totalBytes != null && written != totalBytes)) return@execute null
                        if (isImage) {
                            val destination =
                                fileInDownloadDir(baseName + mimeToExtension(response.headers["Content-Type"], true), isImage = true)
                            if (!promoteTempFile(pendingFile, destination, minimum)) return@execute null
                            destination.absolutePath
                        } else {
                            temp = null
                            pendingFile.absolutePath
                        }
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                println("[DownloadManager] Download attempt failed (${e::class.simpleName})")
                throw e
            } finally {
                temp?.delete()
            }
        }

    private fun updateState(
        songId: String,
        state: DownloadState,
    ) = _downloadStates.update { it + (songId to state) }

    private fun updateProgress(
        songId: String,
        progress: Float?,
    ) = _downloadProgress.update {
        val shown = it[songId]
        when {
            progress == null -> it - songId

            // FFmpeg reports every audio packet, and the UI shows whole percents.
            shown != null && (progress * 100).toInt() == (shown * 100).toInt() -> it

            else -> it + (songId to progress.coerceIn(0f, 1f))
        }
    }

    private fun loadMetadata() {
        if (catalogLoaded) return
        val files = metadataStore.load().filter { isValidSongId(it.songId) }
        val available = files.filter { availableDownloadAudio(it) != null }
        val completed = available.associate { it.songId to DownloadState.DOWNLOADED }
        _downloadedFiles.value = files
        _downloadStates.update { it + completed }
        catalogLoaded = true

        // After a startup read failure, the queue can include songs that already have audio.
        if (pendingSongs.keys.removeAll(completed.keys)) {
            _downloadTitles.update { it - completed.keys }
            runCatching { savePendingSongs() }.onFailure {
                AppLogger.error("DownloadManager", "Could not remove recovered downloads from queue", it)
            }
        }
        if (completed.isNotEmpty()) {
            scope.launch {
                val downloaded = synchronized(metadataLock) { available.filter { isDownloaded(it.songId) } }
                database?.let { restoreDownloadedSongs(it, downloaded) }
                lyricsEnricher.restore(downloaded.map { it.toSongItem() })
            }
        }
    }

    private fun mutateMetadata(block: (MutableList<DownloadedFile>) -> Unit) =
        synchronized(metadataLock) {
            _downloadedFiles.value = metadataStore.mutate(block).filter { isValidSongId(it.songId) }
        }

    private fun putMetadata(entry: DownloadedFile) =
        synchronized(metadataLock) {
            _downloadedFiles.value = metadataStore.put(entry).filter { isValidSongId(it.songId) }
        }

    private fun savePendingSongs(
        songs: Map<String, SongItem> = pendingSongs,
        retryingIds: Set<String> = emptySet(),
    ) {
        queueStore.save(
            songs.values.map { PendingDownload(it, it.id !in retryingIds && _downloadStates.value[it.id] == DownloadState.FAILED) },
        )
        persistedDownloadIds = songs.keys.toSet()
        if (songs !== pendingSongs) {
            pendingSongs.clear()
            pendingSongs.putAll(songs)
        }
    }

    /**
     * Saves the queue once for all songs that end within the delay. A crash before that only repeats work: finished songs are
     * already in the catalog, and a failed song gets another attempt.
     */
    private fun savePendingSongsLater() {
        if (queueSaveJob?.isActive == true) return
        queueSaveJob =
            scope.launch {
                delay(QUEUE_SAVE_DELAY)
                synchronized(metadataLock) {
                    queueSaveJob = null
                    saveEndedSongs()
                }
            }
    }

    private fun saveEndedSongs() {
        runCatching { savePendingSongs() }.onFailure {
            AppLogger.error("DownloadManager", "Could not save the download queue", it)
        }
    }

    suspend fun importDownload(file: File): Boolean {
        val directory = getDownloadDir()
        return importOpusDownload(file.inputStream(), directory) { song, temp ->
            val entry =
                synchronized(metadataLock) {
                    loadMetadata()
                    if (getDownloadMetadata(song.id) != null || activeJobs.containsKey(song.id) || song.id in pendingSongs ||
                        directory != getDownloadDir() || released
                    ) {
                        return@importOpusDownload false
                    }
                    val destination = reserveAudioDestination(song, "opus")
                    try {
                        check(promoteTempFile(temp, destination, MIN_AUDIO_BYTES))
                        DownloadedFile(
                            songId = song.id,
                            title = song.title,
                            artist = song.artists.joinToString(", ") { it.name },
                            thumbnailUrl = null,
                            audioFilePath = destination.absolutePath,
                            thumbnailFilePath = null,
                            duration = song.duration,
                            downloadDate = System.currentTimeMillis(),
                            album = song.album?.name,
                            year = song.year,
                            sourceUrl = downloadOrigin(song.id),
                            mimeType = "audio/ogg",
                        ).also { putMetadata(it) }
                    } catch (error: Throwable) {
                        // A failed sync can leave a complete entry in the journal. Keep the audio if rollback fails.
                        metadataStore.compact()
                        destination.delete()
                        throw error
                    }.also { updateState(song.id, DownloadState.DOWNLOADED) }
                }
            database?.let { db ->
                try {
                    restoreDownloadedSongs(db, listOf(entry))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    AppLogger.error("DownloadManager", "Could not restore the imported song to the library", error)
                }
            }
            true
        }
    }

    fun isDownloaded(songId: String): Boolean = _downloadStates.value[songId] == DownloadState.DOWNLOADED

    private fun getDownloadMetadata(songId: String): DownloadedFile? = _downloadedFiles.value.find { it.songId == songId }

    internal fun availableDownloadAudio(metadata: DownloadedFile): File? =
        safePersistedFile(metadata.audioFilePath)?.takeIf { it.isFile && it.length() >= MIN_AUDIO_BYTES }

    fun getLocalAudioPath(songId: String): String? = getDownloadMetadata(songId)?.let(::availableDownloadAudio)?.absolutePath

    suspend fun getLocalPlaybackResource(
        songId: String,
        song: SongItem?,
    ): PlaybackResource? {
        val path = getLocalAudioPath(songId) ?: return null
        return getDownloadMetadata(songId)?.toPlaybackResource(storedAudioReportingSong(song, database))?.copy(url = path)
    }

    private suspend fun resolvePlaybackResource(
        song: SongItem,
        refresh: Boolean,
    ): PlaybackResource? =
        GlobalYouTubeRepository.streamResolver
            ?.resolveRemote(song.id, song.downloadHints(), playbackAudioQuality(), sourceSong = song, refresh = refresh)

    private fun SongItem.downloadHints(): ContentHints =
        toContentHints()
            .copy(wantVideo = false, playbackClientOverrideId = null, sabrFirst = false)
            .withStreamCapabilities(allowHls = false, allowSabr = true, allowBoundedRange = true)

    /** Whether YouTube refused the stream of [resource]. The resolver then offers another client for this song. */
    private suspend fun reportRejectedStream(
        song: SongItem,
        resource: PlaybackResource,
        error: Exception,
    ): Boolean {
        when (PlaybackFailureClassifier.fromThrowable(error)) {
            // downloadSabrAudio already reported it.
            PlaybackFailureCategory.SABR_ATTESTATION -> {}

            PlaybackFailureCategory.CDN_FORBIDDEN -> {
                GlobalYouTubeRepository.streamResolver?.reportPlaybackFailure(
                    resource.videoId,
                    resource.clientName,
                    HttpStatusCode.Forbidden.value,
                    resource.profileId,
                    song.downloadHints(),
                    PlaybackFailureCategory.CDN_FORBIDDEN,
                )
            }

            else -> {
                return false
            }
        }
        return true
    }

    private var playlistDownloadOwnershipRevision = 0L

    fun downloadPlaylist(
        playlistId: String,
        songs: List<SongItem>,
    ) {
        synchronized(metadataLock) {
            DownloadedPlaylists.track(playlistId)
            playlistDownloadOwnershipRevision++
            downloadAll(songs)
        }
    }

    fun removePlaylistDownloads(
        playlistId: String,
        songs: List<SongItem>,
    ) {
        synchronized(metadataLock) {
            DownloadedPlaylists.stop(playlistId)
            playlistDownloadOwnershipRevision++
        }
        scope.launch {
            try {
                repeat(3) {
                    val (owners, revision) =
                        synchronized(metadataLock) { DownloadedPlaylists.ids() to playlistDownloadOwnershipRevision }
                    val retainedIds = retainedPlaylistDownloadIds(owners) ?: return@launch
                    val ids =
                        songs
                            .map(SongItem::id)
                            .filterNot { it in retainedIds }
                            .filter(::isValidSongId)
                            .toSet()
                    val removed =
                        withContext(downloadDispatcher) {
                            synchronized(metadataLock) {
                                coroutineContext.ensureActive()
                                if (playlistDownloadOwnershipRevision != revision || DownloadedPlaylists.ids() != owners) {
                                    false
                                } else {
                                    if (ids.isNotEmpty()) deleteStoredDownloads(ids)
                                    true
                                }
                            }
                        }
                    if (removed) return@launch
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                AppLogger.error("DownloadManager", "Failed to delete playlist downloads", error)
            }
        }
    }

    private suspend fun retainedPlaylistDownloadIds(owners: Set<String>): Set<String>? {
        val activeDatabase = database ?: return null
        return try {
            owners
                .flatMap { DownloadedPlaylists.songs(it, activeDatabase) }
                .mapTo(mutableSetOf(), SongItem::id)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            AppLogger.warning("DownloadManager", "Could not resolve remaining downloaded playlists", error)
            null
        }
    }

    private fun beginPlaylistDownloadBatch(): PlaylistDownloadBatch {
        val generation = synchronized(metadataLock) { downloadRequestGeneration }
        return { subscription, songs -> enqueueDownloads(songs, subscription, generation) }
    }

    fun downloadAll(
        songs: List<SongItem>,
        albumId: String? = null,
    ) = enqueueDownloads(songs, albumId = albumId)

    private fun enqueueDownloads(
        songs: List<SongItem>,
        subscription: PlaylistSubscription? = null,
        batchGeneration: Long? = null,
        albumId: String? = null,
    ) {
        val normalizedAlbumId = albumId?.trim()?.takeIf { it.isNotEmpty() }
        val requestIds = mutableSetOf<String>()
        val (generation, removalRevision) =
            synchronized(metadataLock) {
                if (released || (batchGeneration != null && batchGeneration != downloadRequestGeneration)) return
                songs.filter { isDownloadableSong(it) && !isDownloaded(it.id) }.mapTo(requestIds, SongItem::id)
                deferredDownloadBatches.add(requestIds)
                downloadRequestGeneration to downloadRemovalRevision
            }
        queueScope
            .launch {
                synchronized(metadataLock) {
                    if (released || generation != downloadRequestGeneration ||
                        subscription?.isActive == false
                    ) {
                        return@launch
                    }
                    val requests =
                        songs
                            .filter { song ->
                                isDownloadableSong(song) && !isDownloaded(song.id) && !activeJobs.containsKey(song.id) &&
                                    (downloadRemovalRevisions[song.id] ?: 0L) <= removalRevision &&
                                    (
                                        subscription == null ||
                                            (
                                                song.id !in removedDownloadIds && song.id !in stoppedDownloadIds &&
                                                    _downloadStates.value[song.id] != DownloadState.FAILED
                                            )
                                    )
                            }
                    startDownloads(requests)
                    if (normalizedAlbumId != null) {
                        val candidateIds = songs.filter(::isDownloadableSong).mapTo(mutableSetOf(), SongItem::id)
                        val hasRetained =
                            candidateIds.any { id ->
                                isDownloaded(id) || id in pendingSongs || activeJobs.containsKey(id)
                            }
                        if (hasRetained) {
                            DownloadedAlbums.track(normalizedAlbumId)
                        }
                    }
                }
            }.invokeOnCompletion {
                synchronized(metadataLock) { deferredDownloadBatches.remove(requestIds) }
            }
    }

    internal fun isDownloadableSong(song: SongItem): Boolean = !song.isUnavailable && !song.isLocal && isValidSongId(song.id)

    fun download(song: SongItem) = startDownloads(listOf(song))

    /** Saves the queue once for all [songs]; the shared semaphore then runs them a few at a time. */
    private fun startDownloads(songs: Collection<SongItem>) {
        synchronized(metadataLock) {
            if (released) return
            val requests =
                songs
                    .filter { isDownloadableSong(it) && !isDownloaded(it.id) && !activeJobs.containsKey(it.id) }
                    .associateBy(SongItem::id)
            if (requests.isEmpty()) return
            val states = _downloadStates.value
            val startsSession = activeJobs.isEmpty() && states.values.none { it == DownloadState.FAILED }
            val saved =
                runCatching {
                    if (requests.any { (id, song) -> pendingSongs[id] != song || states[id] != DownloadState.QUEUED }) {
                        savePendingSongs(pendingSongs + requests, retryingIds = requests.keys)
                    }
                }.onFailure { AppLogger.error("DownloadManager", "Could not save download requests", it) }.isSuccess
            if (stoppedDownloadIds.removeAll(requests.keys)) saveStoppedDownloadIds()
            _downloadTitles.update { it + requests.mapValues { (_, song) -> song.title } }
            val state = if (saved) DownloadState.QUEUED else DownloadState.FAILED
            _downloadStates.update { it + requests.mapValues { state } }
            if (!saved) {
                pendingSongs.putAll(requests)
                return
            }
            removedDownloadIds.removeAll(requests.keys)
            if (startsSession) _sessionCompletedCount.value = 0
            val jobs = requests.mapValues { (_, song) -> downloadJob(song) }
            activeJobs.putAll(jobs)
            jobs.values.forEach { it.start() }
        }
    }

    private fun downloadJob(song: SongItem): Job =
        scope.launch(start = CoroutineStart.LAZY) {
            var audioPath: String? = null
            var thumbnailPath: String? = null
            var failed = false
            var published = false
            try {
                downloadSemaphore.withPermit {
                    synchronized(metadataLock) {
                        loadMetadata()
                        if (isDownloaded(song.id)) return@launch
                    }
                    updateState(song.id, DownloadState.DOWNLOADING)
                    updateProgress(song.id, 0f)

                    var downloadedAudioPath: String? = null
                    var downloadedResource: PlaybackResource? = null
                    val maxRetries = 3
                    var attempt = 0
                    val rejectedProfiles = mutableSetOf<String>()

                    while (attempt < maxRetries && downloadedAudioPath == null) {
                        awaitOfflineModeAllowsInternet()
                        attempt++
                        downloadedResource = null
                        try {
                            val resource =
                                resolvePlaybackResource(song, refresh = attempt > 1 || rejectedProfiles.isNotEmpty())
                                    ?: throw IOException("Failed to resolve stream URL")
                            downloadedResource = resource
                            var lastProgressBytes = 0L
                            val onProgress: (Long, Long?) -> Unit = { written, total ->
                                if (written - lastProgressBytes >= PROGRESS_STEP_BYTES || written == total) {
                                    lastProgressBytes = written
                                    if (total != null && total > 0) {
                                        updateProgress(song.id, (written.toFloat() / total).coerceIn(0f, 1f) * 0.7f)
                                    }
                                }
                            }
                            val cachedSource = fileInDownloadDir("${song.id}.source.${System.nanoTime()}.tmp")
                            downloadedAudioPath =
                                if (SongCacheManager.copyCachedAudio(resource, cachedSource)) {
                                    cachedSource.absolutePath
                                } else if (resource.isSabr) {
                                    val source = fileInDownloadDir("${song.id}.source.${System.nanoTime()}.tmp")
                                    downloadSabrAudio(resource, source, onProgress = onProgress)
                                    source.absolutePath
                                } else {
                                    if (!resource.isDirectFile) throw IOException("Unsupported download transport")
                                    downloadUrl(
                                        resource.url,
                                        "${song.id}.source",
                                        false,
                                        resource.headers,
                                        onProgress,
                                        expectedFailureStatusCodes =
                                            RETRYABLE_STREAM_FAILURE_STATUS_CODES.takeIf { attempt < maxRetries }.orEmpty(),
                                    )
                                }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // Offline mode ended the transfer, so it starts over once the internet is allowed again.
                            if (PlaybackNetworkStateStore.blocked.value) {
                                attempt = 0
                                continue
                            }
                            // Every other song would fail as well, so hold the queue instead of marking them all as failed.
                            if (e is AudioRateLimitedException || e.isYouTubeRefusingNetwork()) {
                                attempt = 0
                                delay(REFUSED_NETWORK_RETRY_DELAY)
                                continue
                            }
                            val resource = downloadedResource
                            if (resource != null && reportRejectedStream(song, resource, e) && rejectedProfiles.add(resource.profileId)) {
                                // Each client gets its own try, so the attempts only run out once no other client is left.
                                attempt--
                            }
                            if (attempt >= maxRetries) {
                                throw e
                            }
                            delay((1000L * attempt.coerceAtLeast(1)).milliseconds)
                        }
                    }

                    audioPath = downloadedAudioPath
                        ?: throw IOException("Failed to download audio after $maxRetries attempts")
                    val sourceFile =
                        safePersistedFile(audioPath) ?: throw IOException("Downloaded source file is unavailable")
                    val onConvertProgress: (Float) -> Unit = { progress ->
                        coroutineContext.ensureActive()
                        updateProgress(song.id, 0.7f + progress * 0.29f)
                    }
                    val copied =
                        try {
                            AudioDownloadTranscoder.streamCopy(
                                sourceFile,
                                song,
                                { reserveAudioDestination(song, it) },
                                onConvertProgress,
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            AppLogger.error("DownloadManager", "Stream copy failed for ${song.id}, transcoding instead", e)
                            null
                        }
                    val storedMimeType =
                        if (copied != null) {
                            audioPath = copied.file.absolutePath
                            copied.mimeType
                        } else {
                            val destination = reserveAudioDestination(song, "m4a")
                            try {
                                transcodeSemaphore.withPermit {
                                    AudioDownloadTranscoder.transcodeToM4a(sourceFile, destination, song, onConvertProgress)
                                }
                                audioPath = destination.absolutePath
                            } catch (e: Throwable) {
                                destination.delete()
                                throw e
                            }
                            "audio/mp4"
                        }
                    val _ = runCatching { Files.deleteIfExists(sourceFile.toPath()) }

                    database?.let { db -> db.withDatabaseTransaction { db.dao().upsertHistorySong(song) } }
                    val entry =
                        DownloadedFile(
                            songId = song.id,
                            title = song.title,
                            artist = song.artists.joinToString(", ") { it.name },
                            thumbnailUrl = song.thumbnail,
                            audioFilePath = audioPath,
                            thumbnailFilePath = null,
                            duration = song.duration,
                            downloadDate = System.currentTimeMillis(),
                            album = song.album?.name,
                            year = song.year,
                            sourceUrl = "https://music.youtube.com/watch?v=${song.id}",
                            mimeType = storedMimeType,
                            explicitness = song.artworkExplicitness,
                            loudnessDb = downloadedResource?.loudnessDb,
                            perceptualLoudnessDb = downloadedResource?.perceptualLoudnessDb,
                        )
                    synchronized(metadataLock) {
                        if (activeJobs[song.id] !== coroutineContext[Job]) throw CancellationException("Download removed")
                        putMetadata(entry)
                        published = true
                        updateProgress(song.id, 1f)
                        updateState(song.id, DownloadState.DOWNLOADED)
                        _sessionCompletedCount.update { it + 1 }
                        pendingSongs.remove(song.id)
                        savePendingSongsLater()
                    }

                    val targetSongId = song.id
                    val targetSongThumbnail = song.thumbnail

                    val enrichmentJob =
                        scope.launch(start = CoroutineStart.LAZY) {
                            var downloadedThumbPath: String? = null
                            try {
                                enrichmentSemaphore.withPermit {
                                    downloadedThumbPath =
                                        targetSongThumbnail?.takeIf { it.isNotBlank() }?.let { url ->
                                            try {
                                                downloadUrl(url, "$targetSongId-thumb", true)
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (_: Exception) {
                                                null
                                            }
                                        }
                                }
                                coroutineContext.ensureActive()
                                if (downloadedThumbPath != null) {
                                    var saved = false
                                    synchronized(metadataLock) {
                                        if (enrichmentJobs[targetSongId] === coroutineContext[Job]) {
                                            getDownloadMetadata(targetSongId)?.let {
                                                putMetadata(it.copy(thumbnailFilePath = downloadedThumbPath))
                                                saved = true
                                            }
                                        }
                                        if (saved) {
                                            downloadedThumbPath = null
                                        }
                                    }
                                }
                                if (enrichmentJobs[targetSongId] !== coroutineContext[Job]) return@launch
                            } catch (e: IOException) {
                                AppLogger.warning("DownloadManager", "Could not save optional download artwork metadata", e)
                            } finally {
                                downloadedThumbPath?.let { safePersistedFile(it)?.delete() }
                                enrichmentJobs.remove(targetSongId, coroutineContext[Job])
                            }
                        }
                    synchronized(metadataLock) {
                        if (activeJobs[song.id] === coroutineContext[Job]) {
                            enrichmentJobs.put(targetSongId, enrichmentJob)?.cancel()
                            enrichmentJob.start()
                        } else {
                            enrichmentJob.cancel()
                        }
                    }
                }
                lyricsEnricher.enqueue(song)
            } catch (e: CancellationException) {
                if (!published) audioPath?.let { safePersistedFile(it)?.delete() }
                thumbnailPath?.let { safePersistedFile(it)?.delete() }
                throw e
            } catch (e: Exception) {
                if (!published) audioPath?.let { safePersistedFile(it)?.delete() }
                thumbnailPath?.let { safePersistedFile(it)?.delete() }
                failed = !published
                println("[DownloadManager] Download failed for ${song.id}: ${e.message}")
            } finally {
                synchronized(metadataLock) {
                    if (activeJobs.remove(song.id, coroutineContext[Job])) {
                        updateProgress(song.id, null)
                        if (failed && !isDownloaded(song.id)) {
                            updateState(song.id, DownloadState.FAILED)
                            savePendingSongsLater()
                        }
                    }
                }
            }
        }

    fun retryFailedDownload(songId: String) {
        synchronized(metadataLock) {
            if (_downloadStates.value[songId] == DownloadState.FAILED) {
                pendingSongs[songId]?.let(::download)
            }
        }
    }

    fun retryAllFailedDownloads() {
        // Off the UI thread, because this saves the queue. It keeps the completed count.
        queueScope.launch {
            synchronized(metadataLock) {
                startDownloads(pendingSongs.filterKeys { _downloadStates.value[it] == DownloadState.FAILED }.values)
            }
        }
    }

    fun dismissFailedDownload(songId: String) {
        synchronized(metadataLock) {
            if (_downloadStates.value[songId] != DownloadState.FAILED) return
            pendingSongs.remove(songId)
            savePendingSongsLater()
            downloadRemovalRevisions[songId] = ++downloadRemovalRevision
            if (stoppedDownloadIds.add(songId)) saveStoppedDownloadIds()
            _downloadStates.update { it - songId }
            _downloadTitles.update { it - songId }
        }
    }

    /** Drops the queued and running downloads among [songIds]. One that finishes before this gets the lock stays. */
    internal suspend fun cancelDownloadsAndAwait(songIds: Collection<String>) =
        withContext(downloadDispatcher) {
            synchronized(metadataLock) {
                val unfinished =
                    songIds.filterTo(mutableSetOf()) {
                        _downloadStates.value[it] == DownloadState.QUEUED || _downloadStates.value[it] == DownloadState.DOWNLOADING
                    }
                val deferred = songIds.filter { id -> !isDownloaded(id) && deferredDownloadBatches.any { id in it } }
                if (deferred.isNotEmpty()) {
                    val revision = ++downloadRemovalRevision
                    deferred.forEach { downloadRemovalRevisions[it] = revision }
                }
                if (unfinished.isNotEmpty()) deleteStoredDownloads(unfinished)
                if (stoppedDownloadIds.addAll(unfinished + deferred)) saveStoppedDownloadIds()
            }
        }

    fun deleteDownload(songId: String) = deleteDownloads(listOf(songId))

    fun deleteDownloads(songIds: Collection<String>) {
        queueScope.launch {
            try {
                deleteDownloadsAndAwait(songIds)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.error("DownloadManager", "Failed to delete downloads", e)
            }
        }
    }

    internal suspend fun deleteDownloadsAndAwait(songIds: Collection<String>) {
        val ids = songIds.filter(::isValidSongId).toSet()
        if (ids.isEmpty()) return
        withContext(downloadDispatcher) {
            val failed = deleteStoredDownloadsReturningFailed(ids)
            val removed = ids - failed
            if (removed.isNotEmpty() && (DownloadedAlbums.ids().isNotEmpty() || DownloadedPlaylists.ids().isNotEmpty())) {
                val albumSnapshotRevision = DownloadedAlbums.revision()
                val playlistSnapshotRevision = DownloadedPlaylists.revision()
                val remaining =
                    synchronized(metadataLock) {
                        _downloadedFiles.value.mapTo(mutableSetOf()) { it.songId } +
                            pendingSongs.keys +
                            activeJobs.keys +
                            deferredDownloadBatches.flatten()
                    }
                database?.let {
                    DownloadedAlbums.reconcileRemoved(it, removed, remaining, albumSnapshotRevision)
                    DownloadedPlaylists.reconcileRemoved(it, removed, remaining, playlistSnapshotRevision)
                }
            }
            check(failed.isEmpty()) { "Some downloads could not be deleted" }
        }
    }

    private fun deleteStoredDownloads(ids: Set<String>) {
        val failed = deleteStoredDownloadsReturningFailed(ids)
        check(failed.isEmpty()) { "Some downloads could not be deleted" }
    }

    private fun deleteStoredDownloadsReturningFailed(ids: Set<String>): Set<String> =
        synchronized(metadataLock) {
            loadMetadata()
            val savedIds = persistedDownloadIds
            if (savedIds == null || ids.any { it in savedIds }) savePendingSongs(pendingSongs - ids)
            val removalRevision = ++downloadRemovalRevision
            ids.forEach { downloadRemovalRevisions[it] = removalRevision }
            removedDownloadIds.addAll(ids)
            cancelDownloadJobs(ids, activeJobs)
            cancelDownloadJobs(ids, enrichmentJobs)
            lyricsEnricher.cancel(ids)
            val failed = _downloadedFiles.value.filter { it.songId in ids && !deleteStoredFiles(it) }.mapTo(mutableSetOf()) { it.songId }
            val removed = ids - failed
            removed.forEach(pendingSongs::remove)
            mutateMetadata { files -> files.removeAll { it.songId in removed } }
            _downloadStates.update { it - removed }
            _downloadProgress.update { it - ids }
            _downloadTitles.update { it - removed }
            failed
        }

    private fun deleteStoredFiles(entry: DownloadedFile): Boolean =
        try {
            val files =
                listOfNotNull(entry.thumbnailFilePath, entry.audioFilePath).map { path ->
                    safePersistedFile(path) ?: File(path).also { check(!it.exists()) { "Download path is unavailable" } }
                }
            deleteDownloadFiles(files)
            true
        } catch (e: Exception) {
            AppLogger.error("DownloadManager", "Failed to delete download ${entry.songId}", e)
            false
        }

    fun stopActiveDownloads() {
        synchronized(metadataLock) {
            downloadRequestGeneration++
            val stopped = activeJobs.keys + pendingSongs.keys + deferredDownloadBatches.flatten()
            runCatching { savePendingSongs(emptyMap()) }.onFailure {
                AppLogger.error("DownloadManager", "Could not clear saved download requests", it)
            }
            if (stoppedDownloadIds.addAll(stopped)) saveStoppedDownloadIds()
            activeJobs.values.forEach { it.cancel() }
            activeJobs.clear()
            pendingSongs.clear()
            _downloadStates.update { map ->
                map.filterValues { it == DownloadState.DOWNLOADED }
            }
            _downloadProgress.value = emptyMap()
            _downloadTitles.value = emptyMap()
            _sessionCompletedCount.value = 0
        }
    }

    fun clearAllDownloads() {
        synchronized(metadataLock) {
            downloadRequestGeneration++
            val ids = _downloadStates.value.keys + _downloadedFiles.value.map { it.songId } + activeJobs.keys + enrichmentJobs.keys
            deleteStoredDownloads(ids)
            check(_downloadedFiles.value.isEmpty()) { "Some downloads could not be deleted" }
            DownloadedPlaylists.ids().forEach(DownloadedPlaylists::stop)
            DownloadedAlbums.clear()
        }
    }

    suspend fun release() {
        queueChanges.complete()
        queueChanges.join()
        synchronized(metadataLock) {
            released = true
            activeJobs.values.forEach { it.cancel() }
            activeJobs.clear()
            if (queueSaveJob?.isActive == true) saveEndedSongs()
            runCatching { metadataStore.compact() }.onFailure {
                AppLogger.error("DownloadManager", "Could not compact the download catalog", it)
            }
        }
        enrichmentJobs.values.forEach { it.cancel() }
        enrichmentJobs.clear()
        scope.cancel()
        if (clientDelegate.isInitialized()) client.close()
    }

    private const val MAX_AUDIO_BASE_NAME_BYTES = 180
    private const val MAX_FILE_NAME_ATTEMPTS = 10_000
    private val QUEUE_SAVE_DELAY = 10.seconds
    private val REFUSED_NETWORK_RETRY_DELAY = 15.seconds
    private val WINDOWS_RESERVED_FILE_NAME = Regex("(?i)^(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\\..*)?$")
}

internal fun deleteDownloadFiles(files: List<File>) {
    files.forEach { Files.deleteIfExists(it.toPath()) }
}
