/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.playback

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteFullException
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.net.toUri
import androidx.media3.common.ParserException
import androidx.media3.exoplayer.offline.Download
import coil3.annotation.ExperimentalCoilApi
import coil3.decode.BlackholeDecoder
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.CachedAudioEntity
import com.metrolist.shared.db.entities.KIND_CACHE
import com.metrolist.shared.db.entities.KIND_DOWNLOAD
import com.metrolist.shared.db.upsertHistorySong
import com.metrolist.shared.db.withDatabaseTransaction
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.unknown_artist
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.network.sharedOkHttpClient
import com.metrolist.shared.playback.CACHED_AUDIO_PROFILE_ID
import com.metrolist.shared.playback.PlaybackHttpStatusCarrier
import com.metrolist.shared.playback.PlaybackPreCache
import com.metrolist.shared.playback.automix.AutomixCache
import com.metrolist.shared.playback.automix.automixCanDownload
import com.metrolist.shared.playback.automix.automixDownloadPermission
import com.metrolist.shared.playback.canReuseCachedAudio
import com.metrolist.shared.playback.downloadSabrAudio
import com.metrolist.shared.playback.ffmpeg.DirectPlaybackCache
import com.metrolist.shared.playback.ffmpeg.SabrInputStream
import com.metrolist.shared.playback.findPlaybackHttpStatusCode
import com.metrolist.shared.playback.hasIntactAudioContainer
import com.metrolist.shared.playback.playbackAudioQuality
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.storage.audioCacheBudget
import com.metrolist.shared.youtube.extraction.models.toContentHints
import com.metrolist.shared.youtube.playback.PlaybackResource
import com.metrolist.shared.youtube.playback.isPublisherPodcast
import com.metrolist.shared.youtube.playback.playbackSessionIdentityFingerprint
import com.metrolist.shared.youtube.playback.toCachedFormatEntity
import com.metrolist.shared.youtube.playback.withCachedFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jetbrains.compose.resources.getString
import timber.log.Timber
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.net.ProtocolException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val UNSAFE_FILE_NAME_CHARACTER = Regex("""[\\/:*?\"<>|\p{Cc}]""")
private val UNSAFE_FILE_ID_CHARACTER = Regex("[^A-Za-z0-9._-]")

internal fun shouldSkipManuallyRemovedCache(
    wasManuallyRemoved: Boolean,
    removedAtPlaybackInstanceId: Long?,
    playbackInstanceId: Long,
    isCurrentSong: Boolean,
): Boolean = wasManuallyRemoved && (!isCurrentSong || removedAtPlaybackInstanceId == playbackInstanceId)

internal fun audioBelongsToTree(
    path: String,
    tree: String,
): Boolean =
    runCatching {
        val source = path.toUri()
        val target = tree.toUri()
        source.scheme == "content" && source.authority == target.authority &&
            DocumentsContract.getTreeDocumentId(source) == DocumentsContract.getTreeDocumentId(target)
    }.getOrDefault(false)

internal fun moveAudioToDirectory(
    source: File,
    directory: File,
    fileName: String,
): String {
    check(directory.mkdirs() || directory.isDirectory)
    val preferred = File(directory, fileName)
    val target =
        if (preferred.createNewFile()) {
            preferred
        } else {
            val suffix = ".${preferred.extension}"
            // File.createTempFile can append up to 20 decimal digits for its random name.
            val collisionPrefixBytes = 255 - suffix.encodeToByteArray().size - 1 - 20
            val collisionBase = preferred.nameWithoutExtension.boundedDownloadBaseName(collisionPrefixBytes)
            File.createTempFile("$collisionBase-".padEnd(3, '_'), suffix, directory)
        }
    try {
        if (!source.renameTo(target)) {
            source.copyTo(target, overwrite = true)
            source.delete()
        }
        return target.absolutePath
    } catch (error: Exception) {
        target.delete()
        throw error
    }
}

internal fun downloadFileBaseName(song: SongItem): String =
    downloadFileBaseName(song.artists.joinToString(", ") { it.name }.trim(), song.title.trim(), song.id)

internal fun downloadFileBaseName(
    artist: String,
    title: String,
    fallbackId: String,
): String =
    listOf(artist, title)
        .filter(String::isNotBlank)
        .joinToString(" - ")
        .replace(UNSAFE_FILE_NAME_CHARACTER, "_")
        .trim(' ', '.')
        .boundedDownloadBaseName()
        .ifBlank { fallbackId }

// The normal basename leaves room for the longest audio extension.
private fun String.boundedDownloadBaseName(maxBytes: Int = 255 - ".audio".length): String {
    var end = 0
    var bytes = 0
    while (end < length) {
        val codePoint = codePointAt(end)
        val charCount = Character.charCount(codePoint)
        val byteCount =
            when {
                codePoint <= 0x7F -> 1
                codePoint <= 0x7FF -> 2
                codePoint <= 0xFFFF -> 3
                else -> 4
            }
        if (end + charCount > 120 || bytes + byteCount > maxBytes) break
        end += charCount
        bytes += byteCount
    }
    return substring(0, end)
}

internal fun cacheableAudioResource(
    resource: PlaybackResource?,
    now: Instant = Clock.System.now(),
): PlaybackResource? =
    resource?.takeIf {
        (it.isDirectFile || it.isSabr) && !it.isMuxedProgressive && it.profileId != CACHED_AUDIO_PROFILE_ID &&
            !it.isPublisherPodcast && !it.url.startsWith("file:") &&
            (DirectPlaybackCache.hasComplete(it) || it.expiresAt?.let { expiry -> expiry > now + 60.seconds } != false)
    }

internal fun playbackCaptureDirectory(context: Context): File = File(context.cacheDir, "playback-tee")

// The bytes playback captures may take for a song cache limit in megabytes, where a negative limit means unlimited.
internal fun playbackCaptureBudgetBytes(cacheSizeMb: Int): Long = if (cacheSizeMb < 0) 512L * 1024 * 1024 else cacheSizeMb * 1024L * 1024L

internal fun requireDownloadableAudioResource(resource: PlaybackResource) {
    if (resource.isSabr) return
    if (resource.isPublisherPodcast || !resource.isDirectFile || !resource.url.startsWith("https://", ignoreCase = true)) {
        throw DownloadTransferException(IllegalArgumentException("Resolved audio is not a downloadable file"))
    }
}

internal suspend fun <T> withAudioDownloadControl(
    control: AudioDownloadControl?,
    download: suspend () -> T,
): T =
    coroutineScope {
        val cancellation =
            control?.let {
                launch {
                    control.awaitCancellation()
                    throw IOException("Download cancelled")
                }
            }
        try {
            check(control?.isCancelled != true) { "Download cancelled" }
            download().also { check(control?.isCancelled != true) { "Download cancelled" } }
        } finally {
            cancellation?.cancel()
        }
    }

internal suspend fun <T : Any> downloadWithRangeFallback(
    control: AudioDownloadControl?,
    range: suspend () -> T?,
    single: suspend () -> T,
    onRangeFailure: (Exception) -> Unit = {},
): T {
    var rangeHttpStatus: Int? = null
    val ranged =
        try {
            range()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (control?.isCancelled == true) throw e
            rangeHttpStatus = e.findPlaybackHttpStatusCode()?.takeIf { it in 400..599 }
            onRangeFailure(e)
            null
        }
    if (ranged == null && control?.isCancelled == true) error("Download cancelled")
    return ranged ?: try {
        single()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        if (control?.isCancelled == true) throw e
        val status = rangeHttpStatus
        if (status != null && e.findPlaybackHttpStatusCode() == null) {
            throw DownloadHttpStatusException(status, e)
        }
        throw e
    }
}

internal suspend fun <T> withCancellableAudioCall(
    call: Call,
    control: AudioDownloadControl?,
    read: suspend (Response) -> T,
): T =
    coroutineScope {
        val cancellation =
            launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                try {
                    if (control == null) awaitCancellation() else control.awaitCancellation()
                } finally {
                    call.cancel()
                }
            }
        try {
            currentCoroutineContext().ensureActive()
            check(control?.isCancelled != true) { "Download cancelled" }
            call.execute().use { read(it) }
        } finally {
            cancellation.cancel()
        }
    }

internal fun verifyAudioLength(
    actual: Long,
    expected: Long?,
) {
    check(expected == null || actual == expected) { "Incomplete audio response" }
}

class AudioCacheManager(
    private val context: Context,
    private val database: MusicDatabase,
    private val client: OkHttpClient = sharedOkHttpClient,
) {
    private val downloadedArtwork = DownloadedArtwork(context)
    private val transferExports = DownloadExportStore(File(context.filesDir, "download-exports.json"))
    private val activeDownloads = mutableSetOf<String>()
    private val temporaryAudioIds = AtomicLong(0L)
    private val activeAudioFiles = mutableSetOf<File>()
    private val manuallyRemovedCacheSongs = ConcurrentHashMap<String, Long>()
    private val storageLock = AudioStorageLock()
    private val automixLock = AudioStorageLock()
    private val cacheGeneration = AtomicLong()
    internal val sabrPlaybackCache = SabrPlaybackCache()

    suspend fun isDownloaded(
        songId: String,
        readSpanProbe: Boolean = false,
    ): Boolean =
        withContext(Dispatchers.IO) {
            val entry = database.dao().cachedAudio(songId) ?: return@withContext false
            entry.kind == KIND_DOWNLOAD && downloadAvailable(entry.filePath, readSpanProbe = readSpanProbe)
        }

    suspend fun hasCachedAudio(songId: String): Boolean =
        withContext(Dispatchers.IO) {
            val entry = database.dao().cachedAudio(songId) ?: return@withContext false
            downloadAvailable(entry.filePath)
        }

    suspend fun downloadedIds(songIds: Collection<String>): Set<String> =
        withContext(Dispatchers.IO) {
            val candidates = songIds.toSet()
            if (candidates.isEmpty()) return@withContext emptySet()
            candidates
                .chunked(900)
                .flatMap { database.dao().cachedAudioCandidates(it, KIND_DOWNLOAD) }
                .filter { downloadAvailable(it.filePath, readSpanProbe = true) }
                .mapTo(mutableSetOf()) { it.songId }
        }

    suspend fun cachedSongIds(
        candidates: Set<String>? = null,
        readSpanProbe: Boolean = false,
    ): Set<String> =
        withContext(Dispatchers.IO) {
            database
                .dao()
                .cachedAudio()
                .first()
                .filter { (candidates == null || it.songId in candidates) && audioAvailable(it.filePath, readSpanProbe = readSpanProbe) }
                .mapTo(mutableSetOf()) { it.songId }
        }

    suspend fun isCached(
        songId: String,
        readSpanProbe: Boolean = false,
    ): Boolean =
        withContext(Dispatchers.IO) {
            val entry = database.dao().cachedAudio(songId) ?: return@withContext false
            audioAvailable(entry.filePath, readSpanProbe = readSpanProbe)
        }

    /**
     * A complete copy of [song] for analysis, blends and preview, even when the song cache is off. Only an [urgent] song is
     * worth a download. [forPlayer] never returns the cached song itself, which the user can remove while it plays.
     */
    internal suspend fun automixSourceFile(
        song: SongItem,
        resource: PlaybackResource? = null,
        urgent: Boolean = resource != null,
        localOnly: Boolean = false,
        forPlayer: Boolean = false,
    ): File? =
        withContext(Dispatchers.IO) {
            val id = resource?.videoId ?: song.id
            automixLock.song(id) {
                try {
                    prepareMixSource(if (song.id == id) song else song.copy(id = id), resource, urgent, localOnly, forPlayer)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    Timber.tag(TAG).w(e, "automix source failed songId=%s", id)
                    null
                }
            }
        }

    private suspend fun prepareMixSource(
        song: SongItem,
        playback: PlaybackResource?,
        urgent: Boolean,
        localOnly: Boolean,
        forPlayer: Boolean,
    ): File? {
        val entry = database.dao().cachedAudio(song.id)
        val path = entry?.filePath
        val indirect = path != null && (isContentUri(path) || LegacyAudioFile.fromPath(context, path) != null)
        val cached =
            path
                ?.takeUnless { indirect || it.endsWith(".tmp") || it.endsWith(".part") }
                ?.let(::File)
                ?.takeIf { it.isMixAudio(entry.fileSize) }
        if (cached != null && !forPlayer) return cached
        val directory = AutomixCache.directory(context.cacheDir).apply { mkdirs() }
        val safeId = song.id.replace(UNSAFE_FILE_ID_CHARACTER, "_")
        directory
            .listFiles()
            .orEmpty()
            // The name holds the verified size, which shows a file cut off even between MP4 boxes.
            .firstOrNull { it.name == "$safeId.${it.length()}" && it.isMixAudio(cached?.length()) }
            ?.let {
                it.setLastModified(System.currentTimeMillis())
                return it
            }
        if (localOnly) return null
        val temp = File.createTempFile("$safeId.".padEnd(3, '_'), ".tmp", directory)
        try {
            if (!copyMixAudio(song, playback, entry.takeIf { indirect || cached != null }, temp)) {
                if (!urgent || !automixCanDownload() || song.isLocal || song.isPodcast) return null
                if (!downloadMixAudio(song, playback, temp)) return null
            }
            currentCoroutineContext().ensureActive()
            val target = File(directory, "$safeId.${temp.length()}")
            if (!temp.renameTo(target)) return null
            AutomixCache.trim(context.cacheDir)
            return target
        } finally {
            temp.delete()
        }
    }

    private suspend fun downloadMixAudio(
        song: SongItem,
        playback: PlaybackResource?,
        tempFile: File,
    ): Boolean =
        coroutineScope {
            // Interrupt resolution and active calls. Also check synchronously before each new request.
            val control = AudioDownloadControl(::automixCanDownload)
            val permission =
                launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                    automixDownloadPermission().first { !it }
                    throw IOException("Mix download no longer allowed")
                }
            try {
                currentCoroutineContext().ensureActive()
                if (control.isCancelled) return@coroutineScope false
                val resource =
                    cacheableAudioResource(playback)
                        ?: GlobalYouTubeRepository.streamResolver?.resolveRemote(
                            song.id,
                            song.toContentHints().forAudioDownload(),
                            playbackAudioQuality(),
                            sourceSong = song,
                            refresh = true,
                        ) ?: return@coroutineScope false
                requireDownloadableAudioResource(resource)
                if (control.isCancelled) return@coroutineScope false
                if (resource.isSabr) {
                    downloadSabrAudio(resource, tempFile, awaitReady = { check(!control.isCancelled) })
                } else {
                    downloadWithRangeFallback(
                        control = control,
                        // Plain streams are throttled to about playback speed; chunked ranges are not.
                        range = { downloadWithRanges(resource, tempFile, control) { _, _ -> } },
                        single = { downloadSingleStream(resource, tempFile, control, { _, _ -> }) },
                    )
                }
                tempFile.isMixAudio(resource.contentLengthBytes)
            } finally {
                permission.cancel()
            }
        }

    // Only lease complete session captures. A partial capture can have the full length while still missing ranges.
    private fun copyMixAudio(
        song: SongItem,
        playback: PlaybackResource?,
        entry: CachedAudioEntity?,
        target: File,
    ): Boolean =
        try {
            if (entry != null) {
                copyAudioTo(entry.filePath, target)
                target.isMixAudio(entry.fileSize)
            } else {
                val session =
                    playback ?: getSessionPreCachedResource(
                        song,
                        sessionFingerprint = GlobalYouTube.innerTube.sessionSnapshot().playbackSessionIdentityFingerprint(),
                    )
                session?.let(DirectPlaybackCache::openComplete)?.use { input ->
                    target.outputStream().use { input.copyTo(it, DOWNLOAD_BUFFER_BYTES) }
                    target.isMixAudio(input.mediaSize)
                } == true
            }
        } catch (_: Exception) {
            false
        }

    private fun File.isMixAudio(expected: Long? = null): Boolean =
        isFile && length() >= MIN_AUDIO_BYTES && (expected == null || length() == expected) && hasIntactAudioContainer(this)

    suspend fun getCachedPlaybackResource(
        song: SongItem,
        touch: Boolean = true,
        readSpanProbe: Boolean = false,
    ): PlaybackResource? =
        withContext(Dispatchers.IO) {
            val songId = song.id
            val entry = database.dao().cachedAudio(songId) ?: return@withContext null
            val fileSize = audioSize(entry.filePath, readSpanProbe = readSpanProbe)
            if (!audioAvailable(entry.filePath, readSpanProbe = readSpanProbe)) {
                if (!audioMissing(entry.filePath)) return@withContext null
                storageLock.song(songId) {
                    val current = database.dao().cachedAudio(songId)
                    if (current == entry && audioMissing(entry.filePath)) deleteEntry(entry)
                }
                return@withContext null
            }

            if (touch) {
                try {
                    database.dao().touchCachedAudio(songId, System.currentTimeMillis(), System.currentTimeMillis() - 60_000L)
                } catch (e: SQLiteFullException) {
                    Timber.tag(TAG).w(e, "Could not update cached audio access time")
                }
            }
            cachedPlaybackResource(song, entry, fileSize)
        }

    private suspend fun cachedPlaybackResource(
        song: SongItem,
        entry: CachedAudioEntity,
        fileSize: Long,
    ): PlaybackResource =
        PlaybackResource(
            videoId = song.id,
            url =
                when {
                    isContentUri(entry.filePath) -> {
                        entry.filePath
                    }

                    LegacyAudioFile.fromPath(context, entry.filePath) != null -> {
                        File(entry.filePath)
                            .toUri()
                            .buildUpon()
                            .scheme(LegacyAudioFile.SCHEME)
                            .build()
                            .toString()
                    }

                    else -> {
                        File(entry.filePath).toUri().toString()
                    }
                },
            headers = emptyMap(),
            loudnessDb = null,
            expiresAt = null,
            contentLengthBytes = fileSize.takeIf { it >= 0L },
            clientName = "local",
            profileId = CACHED_AUDIO_PROFILE_ID,
            requireBoundedRange = false,
            allowPlaybackTrackingFallback = !song.isLocal && !song.isUploaded && !song.isPodcast && !song.id.startsWith("local_"),
        ).withCachedFormat(database.dao().format(song.id).first())

    fun getSessionPreCachedResource(
        song: SongItem,
        audioQuality: AudioQuality? = playbackAudioQuality(),
        sessionFingerprint: String? = null,
    ): PlaybackResource? {
        if (Settings.shared.maxSongCacheSize == 0) return null
        return DirectPlaybackCache.completeResource(song.id, audioQuality, sessionFingerprint)
    }

    private fun currentPlaybackCaptureBudget(): Long {
        if (Settings.shared.maxSongCacheSize == 0) return 0L
        val configured = Settings.shared.maxSongCacheSize.toLong() * 1024L * 1024L
        return if (configured < 0L) MAX_AUDIO_BYTES else minOf(MAX_AUDIO_BYTES, configured)
    }

    suspend fun prefetchPlayback(
        resource: PlaybackResource,
        audioQuality: AudioQuality? = playbackAudioQuality(),
    ): Boolean {
        return try {
            val budget = currentPlaybackCaptureBudget()
            if (budget < 1024L) return false
            val cacheResource =
                cacheableAudioResource(resource)?.takeIf { it.isDirectFile }
                    ?: return false
            val targetSongId = cacheResource.musicVideoId ?: cacheResource.videoId
            if (isDownloaded(targetSongId, readSpanProbe = true) || isCached(targetSongId, readSpanProbe = true)) return true
            if (DirectPlaybackCache.hasComplete(cacheResource)) return true
            val incoming = cacheResource.contentLengthBytes
            if (incoming != null) {
                if (incoming > budget) return false
                evictIfNeeded(incoming, incoming)
            }
            PlaybackPreCache.prefetch(
                resource = cacheResource,
                directory = playbackCaptureDirectory(context),
                budgetBytes = budget,
                // Upcoming tracks get only their head; the 1/3 completion fills songs that actually play.
                complete = false,
                audioQuality = audioQuality,
                currentBudgetBytes = ::currentPlaybackCaptureBudget,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Playback pre-cache failed")
            false
        }
    }

    suspend fun cacheSong(
        song: SongItem,
        resource: PlaybackResource? = null,
        playbackInstanceId: Long = 0L,
        isCurrentSong: Boolean = false,
    ) = withContext(Dispatchers.IO) {
        if (Settings.shared.maxSongCacheSize == 0) return@withContext
        val generation = cacheGeneration.get()
        val sabrGeneration = sabrPlaybackCache.generation
        val sabrCandidate = sabrPlaybackCache.candidate(song.id)
        val sabrCapture = sabrCandidate?.takeIf { resource != null && it.matches(resource) }?.capture
        val cacheResource = if (sabrCapture != null) resource else cacheableAudioResource(resource)
        if (cacheResource == null) return@withContext
        val allowSabrDownload = sabrCandidate?.canDownload(Settings.shared.historyDuration) == true
        val hasDirectCapture = DirectPlaybackCache.hasComplete(cacheResource)
        if (cacheResource.isSabr && sabrCapture == null && !hasDirectCapture && !allowSabrDownload) return@withContext
        val mvId = cacheResource.musicVideoId
        val targetSong =
            if (mvId != null && mvId != song.id) {
                song.copy(id = mvId)
            } else {
                song
            }
        val removedAtInstance = manuallyRemovedCacheSongs[targetSong.id]
        if (shouldSkipManuallyRemovedCache(
                manuallyRemovedCacheSongs.containsKey(targetSong.id),
                removedAtInstance,
                playbackInstanceId,
                isCurrentSong,
            )
        ) {
            return@withContext
        }
        if (removedAtInstance != null) manuallyRemovedCacheSongs.remove(targetSong.id, removedAtInstance)
        val existing = database.dao().cachedAudio(targetSong.id)
        if (existing != null && audioAvailable(existing.filePath, readSpanProbe = true)) return@withContext

        synchronized(activeDownloads) {
            if (!activeDownloads.add(targetSong.id)) return@withContext
        }

        try {
            val configured = Settings.shared.maxSongCacheSize.toLong() * 1024L * 1024L
            val budget = if (configured < 0L) MAX_AUDIO_BYTES else minOf(MAX_AUDIO_BYTES, configured)
            val incoming = sabrCapture?.size ?: cacheResource.contentLengthBytes
            if (incoming != null) {
                if (incoming > budget) return@withContext
                evictIfNeeded(incoming, if (cacheResource.isDirectFile || sabrCapture != null) incoming else 0L)
            }
            val captureComplete = DirectPlaybackCache.awaitCompletion(cacheResource)
            if (cacheResource.isDirectFile && cacheResource.contentLengthBytes != null && !captureComplete) return@withContext
            currentCoroutineContext().ensureActive()
            if (Settings.shared.maxSongCacheSize == 0) return@withContext
            storeAudioFile(
                targetSong,
                cacheResource,
                KIND_CACHE,
                maxBytes = budget,
                sabrCapture = sabrCapture,
                allowSabrDownload = allowSabrDownload,
                cacheMayPublish = {
                    cacheGeneration.get() == generation &&
                        (sabrCandidate == null || sabrPlaybackCache.generation == sabrGeneration) &&
                        !shouldSkipManuallyRemovedCache(
                            manuallyRemovedCacheSongs.containsKey(targetSong.id),
                            manuallyRemovedCacheSongs[targetSong.id],
                            playbackInstanceId,
                            isCurrentSong,
                        )
                },
            )
            if (isCached(targetSong.id)) sabrPlaybackCache.discard(song.id)
            evictIfNeeded()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Timber.tag(TAG).w(e, "audio cache failed songId=%s", targetSong.id)
        } finally {
            synchronized(activeDownloads) {
                activeDownloads.remove(targetSong.id)
            }
        }
    }

    suspend fun getCacheSizeBytes(): Long =
        withContext(Dispatchers.IO) {
            database.dao().cachedAudioSize(KIND_CACHE) +
                AutomixCache.size(context.cacheDir)
        }

    suspend fun getDownloadSizeBytes(): Long =
        withContext(Dispatchers.IO) {
            val downloadIds = database.dao().cachedAudioByLastAccessed(KIND_DOWNLOAD).mapTo(mutableSetOf()) { it.songId }
            database.dao().cachedAudioSize(KIND_DOWNLOAD) + transferExports.totalBytesFor(downloadIds)
        }

    suspend fun clearCache(): Boolean =
        withContext(Dispatchers.IO) {
            cacheGeneration.incrementAndGet()
            sabrPlaybackCache.clear()
            DirectPlaybackCache.clear(playbackCaptureDirectory(context))
            val mixCleared = AutomixCache.clear(context.cacheDir)
            clearAudio(KIND_CACHE) && mixCleared
        }

    suspend fun clearDownloads() = clearAudio(KIND_DOWNLOAD)

    private suspend fun clearAudio(kind: String) =
        withContext(Dispatchers.IO) {
            storageLock.all {
                val failed = database.dao().cachedAudioByLastAccessed(kind).filterNot { deleteEntry(it) }
                val swept = sweepInternalAudio(kind)
                if (kind == KIND_DOWNLOAD) pruneDownloadedArtwork()
                failed.isEmpty() && swept
            }
        }

    suspend fun removeDownload(songId: String): Boolean = removeAudio(songId, KIND_DOWNLOAD)

    // A corrupt cached file fails on every play; dropping it lets the next play stream and cache again.
    suspend fun removeCorruptCache(songId: String): Boolean = removeAudio(songId, KIND_CACHE)

    suspend fun removeCache(
        songId: String,
        playbackInstanceId: Long = 0L,
    ): Boolean {
        manuallyRemovedCacheSongs[songId] = playbackInstanceId
        val removed = removeAudio(songId, KIND_CACHE)
        if (!removed) manuallyRemovedCacheSongs.remove(songId, playbackInstanceId)
        return removed
    }

    private suspend fun removeAudio(
        songId: String,
        kind: String,
    ): Boolean =
        withContext(Dispatchers.IO) {
            val removed =
                storageLock.song(songId) {
                    val entry = database.dao().cachedAudio(songId)?.takeIf { it.kind == kind } ?: return@song false
                    deleteEntry(entry)
                }
            if (kind == KIND_DOWNLOAD) storageLock.all { pruneDownloadedArtwork() }
            removed
        }

    private suspend fun deleteEntry(entry: CachedAudioEntity): Boolean {
        if (!deleteAudio(entry.filePath)) {
            Timber.tag(TAG).w("Could not delete audio songId=%s", entry.songId)
            return false
        }
        if (entry.kind == KIND_DOWNLOAD) {
            val exportPath = transferExports.get(entry.songId)?.path
            if (exportPath != null && exportPath != entry.filePath && !deleteAudio(exportPath)) {
                Timber.tag(TAG).w("Could not delete exported audio songId=%s", entry.songId)
                return false
            }
            transferExports.remove(entry.songId)
        }
        removeEntry(entry)
        return true
    }

    private suspend fun removeEntry(entry: CachedAudioEntity) {
        database.withDatabaseTransaction {
            database.dao().deleteCachedAudio(entry.songId)
            if (entry.kind == KIND_DOWNLOAD) {
                database.dao().updateDownloadedInfo(entry.songId, false, null)
            } else {
                database.dao().updateCachedInfo(entry.songId, false)
            }
        }
    }

    suspend fun reconcileStorage() =
        withContext(Dispatchers.IO) {
            val legacyImportFailure =
                try {
                    importLegacyDownloads()
                    null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    error
                }
            DirectPlaybackCache.reconcileDirectory(playbackCaptureDirectory(context))
            listOf(KIND_CACHE, KIND_DOWNLOAD).forEach { kind ->
                database.dao().cachedAudioByLastAccessed(kind).forEach { candidate ->
                    val candidateExportPath = if (kind == KIND_DOWNLOAD) transferExports.get(candidate.songId)?.path else null
                    if (audioMissing(candidate.filePath)) {
                        storageLock.song(candidate.songId) {
                            val entry = database.dao().cachedAudio(candidate.songId) ?: return@song
                            if (entry == candidate && audioMissing(entry.filePath)) deleteEntry(entry)
                        }
                    } else if (candidateExportPath != null && audioMissing(candidateExportPath)) {
                        storageLock.song(candidate.songId) {
                            val entry = database.dao().cachedAudio(candidate.songId) ?: return@song
                            val entryExportPath = transferExports.get(entry.songId)?.path
                            if (entry == candidate && entryExportPath != null && audioMissing(entryExportPath)) {
                                transferExports.remove(entry.songId)
                            }
                        }
                    }
                }
            }
            migrateSharedCacheWebm()
            migrateDownloadsToConfiguredLocation()
            storageLock.all {
                listOf(KIND_CACHE, KIND_DOWNLOAD).forEach { sweepInternalAudio(it) }
                val downloadIds = database.dao().cachedAudioByLastAccessed(KIND_DOWNLOAD).mapTo(mutableSetOf()) { it.songId }
                transferExports.pruneMissing(downloadIds)
                pruneDownloadedArtwork()
            }
            // Fail the audit so the next startup retries the remaining legacy downloads.
            legacyImportFailure?.let { throw it }
        }

    private suspend fun sweepInternalAudio(kind: String): Boolean {
        val indexed =
            (
                database
                    .dao()
                    .cachedAudio()
                    .first()
                    .map { it.filePath } + transferExports.allPaths()
            ).mapNotNullTo(mutableSetOf()) {
                if (isContentUri(it)) null else runCatching { File(it).canonicalFile }.getOrNull()
            }
        val exportName = if (kind == KIND_DOWNLOAD) "download-export" else "cache-export"
        val directories = listOf(internalDirectory(kind), File(context.cacheDir, exportName))
        return synchronized(activeAudioFiles) {
            directories
                .flatMap { it.listFiles().orEmpty().toList() }
                .map { file ->
                    if (!file.isFile || file.name == ".nomedia" || file.canonicalFile in indexed ||
                        file.canonicalFile in activeAudioFiles
                    ) {
                        true
                    } else {
                        val deleted = file.delete()
                        if (!deleted) Timber.tag(TAG).w("Could not remove abandoned audio file %s", file.name)
                        deleted
                    }
                }.all { it }
        }
    }

    private suspend fun pruneDownloadedArtwork() {
        downloadedArtwork.prune(database.dao().cachedAudioByLastAccessed(KIND_DOWNLOAD).mapNotNull { it.thumbnailUrl })
    }

    suspend fun repairDownloadedArtwork() =
        withContext(Dispatchers.IO) {
            try {
                database.dao().cachedAudioByLastAccessed(KIND_DOWNLOAD).forEach { candidate ->
                    storageLock.song(candidate.songId) {
                        val entry = database.dao().cachedAudio(candidate.songId)
                        if (entry?.kind == KIND_DOWNLOAD) downloadedArtwork.retain(entry.thumbnailUrl)
                    }
                }
            } catch (e: SQLiteFullException) {
                Timber.tag(TAG).w(e, "Downloaded artwork repair deferred because storage is full")
            }
        }

    internal suspend fun migrateSharedCacheWebm(export: (File, File, AudioExportMetadata) -> Boolean = ::exportWebmOpus) =
        withContext(Dispatchers.IO) {
            database.dao().cachedAudioByLastAccessed(KIND_CACHE).forEach { candidate ->
                if (candidate.cacheLocation != LOCATION_SHARED_MEDIA || isContentUri(candidate.filePath)) return@forEach
                val original = File(candidate.filePath)
                if (!candidate.mimeType
                        ?.substringBefore(';')
                        ?.trim()
                        .equals("audio/webm", ignoreCase = true) &&
                    !original.extension.equals("webm", ignoreCase = true)
                ) {
                    return@forEach
                }
                storageLock.song(candidate.songId) {
                    if (database.dao().cachedAudio(candidate.songId) != candidate || !audioAvailable(candidate.filePath)) return@song
                    val tempDir = File(context.cacheDir, "cache-export").also(File::mkdirs)
                    val copiedFile = File.createTempFile("remux-", ".tmp", tempDir)
                    try {
                        copyAudioTo(candidate.filePath, copiedFile)
                        val (source, mimeType) =
                            prepareStoredAudio(
                                copiedFile,
                                "audio/webm",
                                publicStorage = true,
                                metadata =
                                    AudioExportMetadata(
                                        candidate.title,
                                        candidate.artist,
                                        candidate.album,
                                        downloadedArtwork.exportArtwork(candidate.thumbnailUrl),
                                    ),
                                export = export,
                            )
                        val size = source.length()
                        check(size >= MIN_AUDIO_BYTES) { "Remuxed cache audio is too small" }
                        val format = database.dao().format(candidate.songId).first()
                        currentCoroutineContext().ensureActive()
                        withContext(NonCancellable) {
                            val path =
                                publishStoredAudio(candidate, {
                                    moveAudioToDirectory(
                                        source,
                                        checkNotNull(original.parentFile),
                                        "${original.nameWithoutExtension}.opus",
                                    )
                                }) { storedPath ->
                                    database.withDatabaseTransaction {
                                        database.dao().upsert(candidate.copy(filePath = storedPath, mimeType = mimeType, fileSize = size))
                                        format?.let {
                                            database.dao().upsert(
                                                it.copy(mimeType = checkNotNull(mimeType), contentLength = size),
                                            )
                                        }
                                    }
                                }
                            MediaScannerConnection.scanFile(
                                context,
                                arrayOf(candidate.filePath, path),
                                arrayOf(candidate.mimeType, mimeType),
                                null,
                            )
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Timber.tag(TAG).w(error, "Failed to remux shared cache songId=%s", candidate.songId)
                    } finally {
                        copiedFile.delete()
                        File(tempDir, "${copiedFile.nameWithoutExtension}.opus.tmp").delete()
                    }
                }
            }
        }

    internal fun needsLegacyAudioImport(): Boolean =
        !File(context.filesDir, LEGACY_IMPORT_COMPLETE).exists() &&
            listOf(LEGACY_DOWNLOAD_DIRECTORY, LEGACY_PLAYER_DIRECTORY).any { File(context.filesDir, it).isDirectory }

    // Index spans in place so recovery needs no second copy and never opens a destructive SimpleCache.
    internal suspend fun importLegacyDownloads(
        directory: File = File(context.filesDir, LEGACY_DOWNLOAD_DIRECTORY),
        playerDirectory: File = File(context.filesDir, LEGACY_PLAYER_DIRECTORY),
    ) = withContext(Dispatchers.IO) {
        storageLock.all {
            database.dao().restoreDownloadDates()
            val snapshot = readLegacyCache(context, directory, playerDirectory)
            var failure: Exception? = snapshot.failures.firstOrNull()
            for (entry in snapshot.entries) {
                try {
                    val download = snapshot.downloads.find { it.key == entry.key || it.songId == entry.key }
                    val songId = download?.songId ?: entry.key
                    importLegacyAudio(entry, download, songId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Timber.tag(TAG).w(error, "Failed to import legacy audio key=%s; retaining spans", entry.key)
                    if (failure == null) failure = error
                }
            }
            failure?.let { throw it }
            File(context.filesDir, LEGACY_IMPORT_COMPLETE).writeText("")
        }
    }

    private suspend fun importLegacyAudio(
        entry: LegacyCacheEntry,
        download: LegacyDownload?,
        songId: String,
    ) {
        val manifest = LegacyAudioFile.manifest(context, songId)
        if (manifest.exists() && LegacyAudioFile.read(manifest).spans.isEmpty()) return
        if (download?.state == Download.STATE_REMOVING || download?.state == Download.STATE_RESTARTING) return
        val song = database.dao().song(songId).first()
        if (song == null) {
            Timber.tag(TAG).w("Legacy audio has no migrated song key=%s; retaining spans", entry.key)
            return
        }
        val length =
            entry.length
                ?: download?.length?.takeIf { it > 0 }
                ?: song.format?.contentLength?.takeIf { it > 0 }
                ?: download?.bytesDownloaded?.takeIf { download.state == Download.STATE_COMPLETED && it > 0 }
                ?: return
        val audio = entry.completeAudio(length) ?: return
        audio.verify(readSpanProbe = true)
        val kind =
            if (entry.downloadCache || download?.state == Download.STATE_COMPLETED || song.song.isDownloaded) KIND_DOWNLOAD else KIND_CACHE
        val existing = database.dao().cachedAudio(songId)?.takeIf { audioAvailable(it.filePath, readSpanProbe = true) }
        if (existing != null && (existing.kind == KIND_DOWNLOAD || kind == KIND_CACHE)) {
            // A receipt prevents a removed or replaced v14 entry from resurrecting these legacy bytes.
            if (existing.filePath != manifest.path) LegacyAudioFile(emptyList()).write(manifest)
            return
        }
        val cachedAt =
            song.song.dateDownload
                ?.toInstant(TimeZone.UTC)
                ?.toEpochMilliseconds()
                ?: download?.startedAt?.takeIf { it > 0 }
                ?: entry.spans.minOf { it.touchedAt }
        val artist = song.orderedArtists.joinToString(", ") { it.name }.ifBlank { getString(Res.string.unknown_artist) }
        audio.write(manifest)
        // Keep the manifest and all source spans after a failed transaction so the next audit can resume.
        database.withDatabaseTransaction {
            database.dao().upsert(
                CachedAudioEntity(
                    songId = songId,
                    title = song.title,
                    artist = artist,
                    album = song.album?.title ?: song.song.albumName,
                    thumbnailUrl = song.thumbnailUrl,
                    filePath = manifest.path,
                    mimeType = song.format?.mimeType,
                    fileSize = length,
                    cachedAt = cachedAt,
                    lastAccessedAt = entry.spans.maxOf { it.touchedAt },
                    cacheLocation = if (kind == KIND_DOWNLOAD) "DOWNLOAD_$LOCATION_INTERNAL" else LOCATION_INTERNAL,
                    kind = kind,
                ),
            )
            if (kind == KIND_DOWNLOAD) {
                database.dao().updateDownloadedInfo(songId, true, Instant.fromEpochMilliseconds(cachedAt).toLocalDateTime(TimeZone.UTC))
            }
            database.dao().updateCachedInfo(songId, kind == KIND_CACHE)
        }
    }

    suspend fun migrateDownloadsToConfiguredLocation() =
        withContext(Dispatchers.IO) {
            storageLock.all {
                val exportFormat = normalizeDownloadFormat(Settings.shared.downloadExportFormat)
                val keepOriginal = exportFormat != DOWNLOAD_FORMAT_AUTO && Settings.shared.downloadFormatCopyOnly
                var failure: Exception? = null
                database.dao().cachedAudioByLastAccessed(KIND_DOWNLOAD).forEach { entry ->
                    try {
                        when {
                            keepOriginal && transferExports.get(entry.songId) != null -> migrateTransferCopy(entry)
                            keepOriginal -> Unit
                            else -> migratePlaybackDownload(entry, exportFormat)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Timber.tag(TAG).w(error, "Failed to migrate download songId=%s", entry.songId)
                        if (failure == null) failure = error
                    }
                }
                failure?.let { throw it }
            }
        }

    private suspend fun migrateTransferCopy(entry: CachedAudioEntity) {
        val exportRecord = transferExports.get(entry.songId) ?: return
        val exportPath = exportRecord.path
        if (audioMissing(exportPath)) {
            transferExports.remove(entry.songId)
            return
        }
        val targetLocation = downloadExportLocation()
        val targetCustom = isCustom(KIND_DOWNLOAD)
        val destinationMatches =
            exportRecord.location == targetLocation &&
                (!targetCustom || audioBelongsToTree(exportPath, Settings.shared.customDownloadPath))
        if (destinationMatches) return

        val mimeType = exportRecord.mimeType ?: "application/octet-stream"
        val safeId = entry.songId.replace(UNSAFE_FILE_ID_CHARACTER, "_")
        val tempDir = File(context.cacheDir, "download-export").also(File::mkdirs)
        val copiedFile = File(tempDir, "$safeId.migrate-export.tmp")
        try {
            copyAudioTo(exportPath, copiedFile)
            check(copiedFile.length() >= MIN_AUDIO_BYTES) { "Exported audio is too small" }
            val extension = extensionForMimeType(mimeType)
            val baseName = downloadFileBaseName(entry.artist, entry.title, safeId)
            withContext(NonCancellable) {
                val publication =
                    publishTransferAudio(
                        copiedFile,
                        "$baseName$extension",
                        mimeType,
                        entry.title,
                        entry.artist,
                        entry.album,
                    )
                val previousExportPath = transferExports.get(entry.songId)?.path
                val persisted = transferExports.put(entry.songId, publication)
                if (!persisted) {
                    if (publication.path != previousExportPath) deleteAudio(publication.path)
                    error("Could not persist download export index")
                }
                if (previousExportPath != null && previousExportPath != publication.path && !deleteAudio(previousExportPath)) {
                    Timber.tag(TAG).w("Could not remove previous exported audio songId=%s", entry.songId)
                }
            }
        } finally {
            copiedFile.delete()
        }
    }

    private suspend fun migratePlaybackDownload(
        entry: CachedAudioEntity,
        exportFormat: String,
    ) {
        val targetCustom = isCustom(KIND_DOWNLOAD)
        val targetShared = isShared(KIND_DOWNLOAD)
        val shouldExport = exportFormat != DOWNLOAD_FORMAT_AUTO || targetShared || targetCustom
        val alreadyMigrated =
            when {
                targetCustom -> {
                    audioBelongsToTree(entry.filePath, Settings.shared.customDownloadPath)
                }

                targetShared -> {
                    (isContentUri(entry.filePath) && entry.cacheLocation == audioLocation(KIND_DOWNLOAD)) ||
                        (
                            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                                File(entry.filePath).parentFile == sharedMediaDirectory(KIND_DOWNLOAD)
                        )
                }

                else -> {
                    LegacyAudioFile.fromPath(context, entry.filePath) != null ||
                        (!isContentUri(entry.filePath) && File(entry.filePath).parentFile == internalDirectory(KIND_DOWNLOAD))
                }
            }
        if (alreadyMigrated) {
            // When switching back to AUTO mode, preserve existing export copies
            // that were created under a different format setting.
            val exportPath = transferExports.get(entry.songId)?.path
            if (exportPath != null && exportPath != entry.filePath && !audioMissing(exportPath)) {
                // Export copy exists and is still valid - keep it for now.
                // It will be cleaned up when the download is explicitly deleted.
            } else {
                // No valid export copy - clean up stale records
                withContext(NonCancellable) {
                    transferExports.remove(entry.songId)
                    if (exportPath != null && exportPath != entry.filePath && !deleteAudio(exportPath)) {
                        Timber.tag(TAG).w("Could not remove stale exported audio songId=%s", entry.songId)
                    }
                }
            }
            return
        }

        val safeId = entry.songId.replace(UNSAFE_FILE_ID_CHARACTER, "_")
        val tempDir = File(context.cacheDir, "download-export").also(File::mkdirs)
        val copiedFile = File(tempDir, "$safeId.migrate.tmp")
        try {
            copyAudioTo(entry.filePath, copiedFile)
            check(copiedFile.length() >= MIN_AUDIO_BYTES) { "Downloaded audio is too small" }
            val (sourceFile, mimeType) =
                prepareStoredAudio(
                    copiedFile,
                    entry.mimeType,
                    publicStorage = targetShared || targetCustom,
                    metadata =
                        AudioExportMetadata(
                            entry.title,
                            entry.artist,
                            entry.album,
                            artwork = if (shouldExport) downloadedArtwork.exportArtwork(entry.thumbnailUrl) else null,
                        ),
                    exportFormat = exportFormat,
                )

            val extension = extensionForMimeType(mimeType)
            val baseName = downloadFileBaseName(entry.artist, entry.title, safeId)
            val previousExportPath = transferExports.get(entry.songId)?.path
            val storedPath =
                publishStoredAudio(entry, {
                    when {
                        targetCustom -> {
                            publishCustomAudio(sourceFile, "$baseName$extension", mimeType)
                        }

                        targetShared -> {
                            publishSharedAudio(
                                sourceFile,
                                "$baseName$extension",
                                mimeType,
                                entry.title,
                                entry.artist,
                                entry.album,
                            )
                        }

                        else -> {
                            moveAudioToDirectory(sourceFile, internalDirectory(KIND_DOWNLOAD), "$safeId$extension")
                        }
                    }
                }) { storedPath ->
                    database.dao().upsert(
                        entry.copy(
                            filePath = storedPath,
                            mimeType = mimeType,
                            fileSize = audioSize(storedPath).takeIf { it >= 0 } ?: entry.fileSize,
                            cacheLocation = audioLocation(KIND_DOWNLOAD),
                        ),
                    )
                }
            if (previousExportPath != null) {
                withContext(NonCancellable) {
                    transferExports.remove(entry.songId)
                    if (previousExportPath != storedPath && !deleteAudio(previousExportPath)) {
                        Timber.tag(TAG).w("Could not remove previous exported audio songId=%s", entry.songId)
                    }
                }
            }
        } finally {
            copiedFile.delete()
            File(tempDir, "$safeId.migrate.opus.tmp").delete()
            File(tempDir, "$safeId.migrate.m4a.tmp").delete()
            File(tempDir, "$safeId.migrate.mp3.tmp").delete()
            File(tempDir, "$safeId.migrate.aac.tmp").delete()
        }
    }

    fun cacheDirectory(): File = audioDirectory(KIND_CACHE)

    fun downloadDirectory(): File = audioDirectory(KIND_DOWNLOAD)

    fun cacheDirectoryLabel(): String = cacheDirectory().absolutePath

    fun downloadDirectoryLabel(internalStorageLabel: String): String =
        if (isCustom(KIND_DOWNLOAD)) {
            formatDocumentTreeUriLabel(Settings.shared.customDownloadPath, internalStorageLabel)
        } else if (isShared(KIND_DOWNLOAD)) {
            sharedMediaDirectory(KIND_DOWNLOAD).absolutePath
        } else {
            downloadDirectory().absolutePath
        }

    suspend fun downloadSong(
        song: SongItem,
        resource: PlaybackResource,
        control: AudioDownloadControl? = null,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit = { _, _ -> },
    ) = withContext(Dispatchers.IO) {
        requireDownloadableAudioResource(resource)
        storageLock.song(song.id) { storeAudioFile(song, resource, KIND_DOWNLOAD, control, onProgress) }
    }

    // Saves a complete song-cache entry as the download without resolving a stream, so it also works offline.
    suspend fun downloadCachedSong(
        song: SongItem,
        control: AudioDownloadControl? = null,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit = { _, _ -> },
    ): Boolean =
        withContext(Dispatchers.IO) {
            storageLock.song(song.id) {
                val entry = database.dao().cachedAudio(song.id)
                if (entry?.kind != KIND_CACHE || audioSize(entry.filePath) != entry.fileSize) return@song false
                val resource = cachedPlaybackResource(song, entry, entry.fileSize)
                storeAudioFile(song, resource, KIND_DOWNLOAD, control, onProgress, promoteCache = true)
                true
            }
        }

    @OptIn(ExperimentalCoilApi::class)
    private suspend fun storeAudioFile(
        song: SongItem,
        resource: PlaybackResource,
        kind: String,
        control: AudioDownloadControl? = null,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit = { _, _ -> },
        maxBytes: Long = MAX_AUDIO_BYTES,
        sabrCapture: SabrInputStream.CompleteCapture? = null,
        allowSabrDownload: Boolean = true,
        cacheMayPublish: () -> Boolean = { true },
        promoteCache: Boolean = false,
    ) {
        val exportFormat =
            if (kind == KIND_DOWNLOAD) {
                normalizeDownloadFormat(Settings.shared.downloadExportFormat)
            } else {
                DOWNLOAD_FORMAT_AUTO
            }
        val transferCopy =
            kind == KIND_DOWNLOAD &&
                exportFormat != DOWNLOAD_FORMAT_AUTO &&
                Settings.shared.downloadFormatCopyOnly
        val existing = database.dao().cachedAudio(song.id)
        if (existing?.kind == kind) {
            val available =
                if (kind == KIND_DOWNLOAD) {
                    downloadAvailable(existing.filePath, readSpanProbe = true)
                } else {
                    audioAvailable(existing.filePath, readSpanProbe = true)
                }
            if (available) {
                if (kind == KIND_DOWNLOAD) {
                    val url = existing.thumbnailUrl ?: song.thumbnail
                    if (url != existing.thumbnailUrl) database.dao().upsert(existing.copy(thumbnailUrl = url))
                    downloadedArtwork.retain(url)
                }
                return
            }
        }
        if (kind == KIND_CACHE && existing?.kind == KIND_DOWNLOAD && audioAvailable(existing.filePath, readSpanProbe = true)) return

        val cacheDir = if (transferCopy) internalDirectory(KIND_DOWNLOAD) else audioDirectory(kind)
        val safeId = song.id.replace(UNSAFE_FILE_ID_CHARACTER, "_")
        val tempDir =
            if (transferCopy || isShared(kind) || isCustom(kind)) {
                File(context.cacheDir, if (kind == KIND_DOWNLOAD) "download-export" else "cache-export")
            } else {
                cacheDir
            }
        tempDir.mkdirs()
        // Caching and downloading the same song can overlap in one directory, so each store writes its own files.
        val tempName = "$safeId-${temporaryAudioIds.incrementAndGet()}"
        val tempFile = File(tempDir, "$tempName.tmp")
        val temporaryFiles =
            listOf(
                tempFile,
                File(tempDir, "$tempName.opus.tmp"),
                File(tempDir, "$tempName.m4a.tmp"),
                File(tempDir, "$tempName.mp3.tmp"),
                File(tempDir, "$tempName.aac.tmp"),
                File(tempDir, "$tempName.export.tmp"),
                File(tempDir, "$tempName.export.opus.tmp"),
                File(tempDir, "$tempName.export.m4a.tmp"),
                File(tempDir, "$tempName.export.mp3.tmp"),
                File(tempDir, "$tempName.export.aac.tmp"),
            ).map { it.canonicalFile }
        synchronized(activeAudioFiles) { activeAudioFiles.addAll(temporaryFiles) }

        try {
            val mimeType =
                try {
                    val format = if (existing?.kind == KIND_CACHE && kind == KIND_DOWNLOAD) database.dao().format(song.id).first() else null
                    val reuseCache =
                        existing?.kind == KIND_CACHE && kind == KIND_DOWNLOAD &&
                            (
                                promoteCache ||
                                    canReuseCachedAudio(resource, format?.itag, format?.mimeType, format?.codecs, existing.fileSize)
                            ) &&
                            audioSize(existing.filePath, readSpanProbe = true) == existing.fileSize
                    check(reuseCache || !promoteCache) { "Cached audio is no longer complete" }
                    val downloadedMimeType =
                        if (reuseCache) {
                            copyAudioTo(checkNotNull(existing).filePath, tempFile)
                            onProgress(existing.fileSize, existing.fileSize)
                            existing.mimeType
                        } else if (sabrCapture?.copyTo(tempFile) == true) {
                            checkNotNull(resource.sabrBootstrap).mimeType.substringBefore(';')
                        } else if (copyPlaybackCapture(kind, resource, tempFile, control, onProgress)) {
                            resource.mimeType?.substringBefore(';')
                                ?: resource.sabrBootstrap?.mimeType?.substringBefore(';')
                                ?: "application/octet-stream"
                        } else if (resource.isDirectFile && resource.contentLengthBytes != null && kind == KIND_CACHE) {
                            error("Playback capture is incomplete")
                        } else if (resource.isSabr) {
                            check(allowSabrDownload) { "SABR playback did not reach the cache download threshold" }
                            withAudioDownloadControl(control) {
                                downloadSabrAudio(
                                    resource,
                                    tempFile,
                                    maxBytes = maxBytes,
                                    awaitReady = { control?.awaitIfPaused() },
                                    onProgress = onProgress,
                                )
                            }
                            checkNotNull(resource.sabrBootstrap).mimeType.substringBefore(';')
                        } else {
                            downloadWithRangeFallback(
                                control = control,
                                range = {
                                    if (kind == KIND_DOWNLOAD || (resource.useRangeChunks && resource.contentLengthBytes != null)) {
                                        downloadWithRanges(resource, tempFile, control, onProgress)
                                    } else {
                                        null
                                    }
                                },
                                single = { downloadSingleStream(resource, tempFile, control, onProgress, maxBytes) },
                                onRangeFailure = { Timber.tag(TAG).w(it, "range download failed, falling back to single stream") },
                            )
                        }

                    if (tempFile.length() < MIN_AUDIO_BYTES) {
                        tempFile.delete()
                        error("Downloaded audio is too small")
                    }
                    if (!hasIntactAudioContainer(tempFile)) {
                        // Drop the bytes that were rejected, or the next download attempt would copy them again.
                        if (reuseCache) deleteEntry(existing) else DirectPlaybackCache.discard(resource.videoId)
                        tempFile.delete()
                        error("Stored audio is corrupt")
                    }
                    downloadedMimeType
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    throw DownloadTransferException(e)
                }

            val playbackFormat = if (transferCopy) DOWNLOAD_FORMAT_AUTO else exportFormat
            val needsArtwork =
                transferCopy || playbackFormat != DOWNLOAD_FORMAT_AUTO || isShared(kind) || isCustom(kind)
            val artistName = song.artists.joinToString(", ") { it.name }
            val displayArtist = artistName.ifBlank { getString(Res.string.unknown_artist) }
            val metadata =
                AudioExportMetadata(
                    song.title,
                    artistName,
                    song.album?.name,
                    artwork = if (needsArtwork) downloadedArtwork.exportArtwork(song.thumbnail) else null,
                )
            val (sourceFile, storedMimeType) =
                prepareStoredAudio(
                    tempFile,
                    mimeType,
                    publicStorage = !transferCopy && (isShared(kind) || isCustom(kind)),
                    metadata = metadata,
                    exportFormat = playbackFormat,
                    isCancelled = { control?.isCancelled == true },
                )

            currentCoroutineContext().ensureActive()
            control?.awaitIfPaused()
            check(control?.isCancelled != true) { "Download cancelled" }
            val sourceBytes = sourceFile.length()
            val transferSource: Pair<File, String?>? =
                if (transferCopy) {
                    val exportInput = File(tempDir, "$tempName.export.tmp")
                    sourceFile.copyTo(exportInput, overwrite = true)
                    val (exportFile, exportMimeType) =
                        prepareStoredAudio(
                            exportInput,
                            storedMimeType,
                            publicStorage = isShared(KIND_DOWNLOAD) || isCustom(KIND_DOWNLOAD),
                            metadata = metadata,
                            exportFormat = exportFormat,
                            isCancelled = { control?.isCancelled == true },
                        )
                    currentCoroutineContext().ensureActive()
                    control?.awaitIfPaused()
                    check(control?.isCancelled != true) { "Download cancelled" }
                    exportFile to exportMimeType
                } else {
                    null
                }
            val publish: suspend () -> String = {
                val extension = extensionForMimeType(storedMimeType)
                val baseName =
                    if (kind == KIND_DOWNLOAD && !transferCopy && (isShared(kind) || isCustom(kind))) {
                        downloadFileBaseName(song)
                    } else {
                        safeId
                    }
                val previousExportPath = if (kind == KIND_DOWNLOAD) transferExports.get(song.id)?.path else null
                var transferPublication: DownloadExportRecord? = null
                val storedPath =
                    try {
                        transferSource?.let { (exportFile, exportMimeType) ->
                            transferPublication =
                                publishTransferAudio(
                                    exportFile,
                                    "${downloadFileBaseName(song)}${extensionForMimeType(exportMimeType)}",
                                    exportMimeType,
                                    song.title,
                                    artistName,
                                    song.album?.name,
                                )
                        }
                        publishStoredAudio(existing, {
                            when {
                                kind == KIND_DOWNLOAD && transferCopy -> {
                                    moveAudioToDirectory(sourceFile, cacheDir, "$baseName$extension")
                                }

                                kind == KIND_DOWNLOAD && isShared(kind) -> {
                                    publishSharedAudio(
                                        sourceFile,
                                        "$baseName$extension",
                                        storedMimeType,
                                        song.title,
                                        artistName,
                                        song.album?.name,
                                    )
                                }

                                kind == KIND_DOWNLOAD && isCustom(kind) -> {
                                    publishCustomAudio(sourceFile, "$baseName$extension", storedMimeType)
                                }

                                else -> {
                                    moveAudioToDirectory(sourceFile, cacheDir, "$baseName$extension")
                                }
                            }
                        }) { path ->
                            val now = System.currentTimeMillis()
                            val storedBytes = audioSize(path).takeIf { it >= 0 } ?: sourceBytes
                            database.withDatabaseTransaction {
                                database.dao().upsertHistorySong(song)
                                database.dao().upsert(
                                    CachedAudioEntity(
                                        songId = song.id,
                                        title = song.title,
                                        artist = displayArtist,
                                        album = song.album?.name,
                                        thumbnailUrl = song.thumbnail,
                                        filePath = path,
                                        mimeType = storedMimeType,
                                        fileSize = storedBytes,
                                        cachedAt = now,
                                        lastAccessedAt = now,
                                        cacheLocation = if (transferCopy) "DOWNLOAD_$LOCATION_INTERNAL" else audioLocation(kind),
                                        kind = kind,
                                    ),
                                )
                                resource.toCachedFormatEntity(song.id, storedMimeType, storedBytes)?.let { database.dao().upsert(it) }
                                if (kind == KIND_DOWNLOAD) {
                                    database.dao().updateDownloadedInfo(song.id, true, Clock.System.now().toLocalDateTime(TimeZone.UTC))
                                    database.dao().updateCachedInfo(song.id, false)
                                } else {
                                    database.dao().updateCachedInfo(song.id, true)
                                }
                            }
                        }
                    } catch (error: Exception) {
                        val publication = transferPublication
                        if (publication != null && publication.path != previousExportPath) {
                            deleteAudio(publication.path)
                        }
                        throw error
                    }
                if (kind == KIND_DOWNLOAD) {
                    withContext(NonCancellable) {
                        val publication = transferPublication
                        val indexUpdated =
                            if (publication != null) {
                                transferExports.put(song.id, publication)
                            } else {
                                transferExports.remove(song.id)
                                true
                            }
                        if (!indexUpdated && publication != null && publication.path != previousExportPath) {
                            deleteAudio(publication.path)
                        } else if (indexUpdated &&
                            previousExportPath != null &&
                            previousExportPath != publication?.path &&
                            !deleteAudio(previousExportPath)
                        ) {
                            Timber.tag(TAG).w("Could not remove previous exported audio songId=%s", song.id)
                        }
                        // If export tracking failed, we need to roll back the DB update since the download
                        // would be marked as complete but the export copy wouldn't be tracked.
                        if (!indexUpdated && publication != null) {
                            database.dao().deleteCachedAudio(song.id)
                            database.dao().updateDownloadedInfo(song.id, false, null)
                            Timber.tag(TAG).w("Could not persist download export index, rolled back DB entry songId=%s", song.id)
                            error("Could not persist download export index")
                        }
                    }
                }
                storedPath
            }
            val storedPath =
                if (kind == KIND_CACHE) {
                    storageLock.all {
                        if (!cacheMayPublish() || database.dao().cachedAudio(song.id) != existing) return@all null
                        check(sourceBytes <= maxBytes) { "Audio exceeds cache budget" }
                        evictIfNeeded(sourceBytes, completedTemporaryBytes = sourceBytes, storageLocked = true)
                        publish()
                    }
                } else {
                    publish()
                } ?: return
            if (!transferCopy) scanIfShared(storedPath, storedMimeType, kind, song)
            if (kind == KIND_DOWNLOAD) {
                downloadedArtwork.retain(song.thumbnail)
            } else if (Settings.shared.maxImageCacheSize > 0) {
                song.thumbnail?.let { url ->
                    context.imageLoader.execute(
                        ImageRequest
                            .Builder(context)
                            .data(url)
                            .size(544)
                            .memoryCachePolicy(CachePolicy.DISABLED)
                            .decoderFactory(BlackholeDecoder.Factory())
                            .build(),
                    )
                }
            }
        } finally {
            synchronized(activeAudioFiles) {
                temporaryFiles.forEach { it.delete() }
                activeAudioFiles.removeAll(temporaryFiles.toSet())
            }
        }
    }

    // A download finishes a partly played capture instead of fetching the whole file again.
    private suspend fun copyPlaybackCapture(
        kind: String,
        resource: PlaybackResource,
        destination: File,
        control: AudioDownloadControl?,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
    ): Boolean {
        if (kind == KIND_DOWNLOAD && !completePlaybackCapture(resource, control, onProgress)) return false
        return DirectPlaybackCache.copyComplete(resource, destination)
    }

    private suspend fun completePlaybackCapture(
        resource: PlaybackResource,
        control: AudioDownloadControl?,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
    ): Boolean {
        val coverage = DirectPlaybackCache.coverage(resource) ?: return false
        val total = resource.contentLengthBytes ?: return false
        return withAudioDownloadControl(control) {
            coroutineScope {
                val progress = launch { coverage.collect { onProgress((it * total).toLong(), total) } }
                try {
                    DirectPlaybackCache.complete(resource, awaitReady = { control?.awaitIfPaused() })
                } finally {
                    progress.cancel()
                }
            }
        }
    }

    private suspend fun publishStoredAudio(
        previous: CachedAudioEntity?,
        publish: () -> String,
        commit: suspend (String) -> Unit,
    ): String =
        withContext(NonCancellable) {
            val path = publish()
            try {
                commit(path)
            } catch (e: Exception) {
                if (path != previous?.filePath) deleteAudio(path)
                throw e
            }
            if (previous != null && previous.filePath != path && !deleteAudio(previous.filePath)) {
                Timber.tag(TAG).w("Could not remove previous audio songId=%s", previous.songId)
            }
            path
        }

    private fun buildRequest(
        resource: PlaybackResource,
        range: String? = null,
    ): Request {
        val builder = Request.Builder().url(resource.url)
        resource.headers.forEach { (name, value) -> builder.header(name, value) }
        if (range != null) builder.header("Range", range)
        return builder.build()
    }

    @SuppressLint("UsableSpace")
    private suspend fun downloadSingleStream(
        resource: PlaybackResource,
        tempFile: File,
        control: AudioDownloadControl?,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
        maxBytes: Long = MAX_AUDIO_BYTES,
    ): String {
        val contentLength =
            resource.contentLengthBytes
                ?: if (resource.requireBoundedRange) probeRange(resource, control)?.totalBytes else null
        val boundedRange =
            if (resource.requireBoundedRange && contentLength != null && contentLength > 0L) {
                "bytes=0-${contentLength - 1}"
            } else {
                null
            }
        contentLength?.let {
            check(it <= maxBytes) { "Audio exceeds cache budget" }
            validateDownloadSize(tempFile, it)
        }
        val spaceBudget = DownloadSpaceBudget(MIN_FREE_SPACE_BYTES) { tempFile.parentFile?.usableSpace ?: 0L }
        return withCancellableAudioCall(client.newCall(buildRequest(resource, boundedRange)), control) { response ->
            if (!response.isSuccessful) throw DownloadHttpStatusException(response.code)
            val body = response.body
            val totalBytes = contentLength ?: body.contentLength().takeIf { it > 0L }
            if (response.code == 206) {
                val range =
                    CONTENT_RANGE.matchEntire(response.header("Content-Range").orEmpty())
                        ?: error("Invalid Content-Range")
                check(
                    range.groupValues[1].toLong() == 0L &&
                        range.groupValues[2].toLong() + 1 == totalBytes &&
                        range.groupValues[3].toLong() == totalBytes,
                ) { "Incomplete audio response" }
            }
            totalBytes?.let {
                check(it <= maxBytes) { "Audio exceeds cache budget" }
                validateDownloadSize(tempFile, it)
            }
            tempFile.outputStream().use { output ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
                    var downloadedBytes = 0L
                    var lastProgressBytes = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        control?.awaitIfPaused()
                        if (control?.isCancelled == true) error("Download cancelled")
                        val read = input.read(buffer)
                        if (read == -1) break
                        val maxAllowedBytes =
                            minOf(maxBytes, (contentLength ?: totalBytes)?.let { it + 512 * 1024L } ?: MAX_AUDIO_BYTES)
                        check(downloadedBytes + read <= maxAllowedBytes) {
                            "Audio download exceeded the expected size"
                        }
                        spaceBudget.beforeWrite(read)
                        output.write(buffer, 0, read)
                        downloadedBytes += read
                        if (downloadedBytes - lastProgressBytes >= PROGRESS_STEP_BYTES) {
                            lastProgressBytes = downloadedBytes
                            onProgress(downloadedBytes, totalBytes)
                        }
                    }
                    verifyAudioLength(downloadedBytes, totalBytes)
                    onProgress(downloadedBytes, totalBytes)
                }
            }
            body.contentType()?.toString()?.substringBefore(';') ?: "application/octet-stream"
        }
    }

    @SuppressLint("UsableSpace")
    private suspend fun downloadWithRanges(
        resource: PlaybackResource,
        tempFile: File,
        control: AudioDownloadControl?,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
    ): String? {
        val probe = if (resource.contentLengthBytes == null) probeRange(resource, control) else null
        val totalBytes = resource.contentLengthBytes ?: probe?.totalBytes ?: return null
        if (totalBytes <= 0L) return null
        validateDownloadSize(tempFile, totalBytes)

        val chunkSize =
            if (resource.useRangeChunks) {
                resource.rangeChunkSizeBytes.coerceAtLeast(1L)
            } else {
                resource.rangeChunkSizeBytes.coerceAtLeast(MIN_RANGE_CHUNK_BYTES)
            }
        val chunkCount = (totalBytes + chunkSize - 1) / chunkSize
        if (chunkCount <= 1) return null

        Timber.tag(TAG).d("range download start videoId=%s bytes=%d chunks=%d", resource.videoId, totalBytes, chunkCount)
        withContext(Dispatchers.IO) {
            RandomAccessFile(tempFile, "rw").use { it.setLength(totalBytes) }
        }
        val downloadedBytes = AtomicLong(0L)
        val spaceBudget = DownloadSpaceBudget(MIN_FREE_SPACE_BYTES) { tempFile.parentFile?.usableSpace ?: 0L }
        val mimeType = arrayOf(probe?.mimeType)

        coroutineScope {
            val nextStart = AtomicLong(0L)
            List(PARALLEL_RANGE_DOWNLOADS) {
                async(Dispatchers.IO) {
                    while (true) {
                        val start = nextStart.getAndAdd(chunkSize)
                        if (start >= totalBytes) break
                        val type =
                            downloadRangeChunk(
                                resource,
                                tempFile,
                                start,
                                minOf(start + chunkSize - 1, totalBytes - 1),
                                totalBytes,
                                downloadedBytes,
                                spaceBudget,
                                control,
                                onProgress,
                            )
                        synchronized(mimeType) { if (mimeType[0] == null) mimeType[0] = type }
                    }
                }
            }.awaitAll()
        }
        onProgress(totalBytes, totalBytes)
        return mimeType[0] ?: resource.mimeType?.substringBefore(';') ?: "application/octet-stream"
    }

    private suspend fun probeRange(
        resource: PlaybackResource,
        control: AudioDownloadControl?,
    ): RangeProbe? =
        try {
            withCancellableAudioCall(client.newCall(buildRequest(resource, "bytes=0-0")), control) { response ->
                if (response.code != 206) return@withCancellableAudioCall null
                val contentRange = response.header("Content-Range") ?: return@withCancellableAudioCall null
                val totalBytes = contentRange.substringAfter('/').toLongOrNull() ?: return@withCancellableAudioCall null
                RangeProbe(
                    totalBytes = totalBytes,
                    mimeType =
                        response.body
                            .contentType()
                            ?.toString()
                            ?.substringBefore(';'),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            Timber.tag(TAG).d(e, "range probe failed videoId=%s", resource.videoId)
            null
        }

    private suspend fun downloadRangeChunk(
        resource: PlaybackResource,
        tempFile: File,
        start: Long,
        end: Long,
        totalBytes: Long,
        downloadedBytes: AtomicLong,
        spaceBudget: DownloadSpaceBudget,
        control: AudioDownloadControl?,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
    ): String? {
        var attempts = 0
        var chunkProgress = 0L
        while (true) {
            attempts++
            var transportFailure = true
            try {
                return withCancellableAudioCall(client.newCall(buildRequest(resource, "bytes=$start-$end")), control) { response ->
                    transportFailure = false
                    if (response.code != 206) throw DownloadHttpStatusException(response.code)
                    val body = response.body
                    val expectedBytes = end - start + 1
                    val contentRange = response.header("Content-Range") ?: error("Missing Content-Range")
                    val rangeMatch = CONTENT_RANGE.matchEntire(contentRange) ?: error("Invalid Content-Range")
                    check(rangeMatch.groupValues[1].toLong() == start)
                    check(rangeMatch.groupValues[2].toLong() == end)
                    check(rangeMatch.groupValues[3].toLong() == totalBytes)
                    check(body.contentLength().let { it < 0L || it <= expectedBytes }) { "Range response exceeded requested size" }
                    RandomAccessFile(tempFile, "rw").use { output ->
                        output.seek(start)
                        body.byteStream().use { input ->
                            val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
                            var lastProgressBytes = downloadedBytes.get()
                            var chunkBytes = 0L
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                control?.awaitIfPaused()
                                if (control?.isCancelled == true) error("Download cancelled")
                                val read =
                                    try {
                                        input.read(buffer)
                                    } catch (error: IOException) {
                                        transportFailure = true
                                        throw error
                                    }
                                if (read == -1) break
                                check(chunkBytes + read <= expectedBytes) { "Range response exceeded requested size" }
                                spaceBudget.beforeWrite(read)
                                output.write(buffer, 0, read)
                                chunkBytes += read
                                // Retried prefixes overwrite bytes already counted by this chunk.
                                val newBytes = (chunkBytes - chunkProgress).coerceAtLeast(0L)
                                chunkProgress = maxOf(chunkProgress, chunkBytes)
                                val currentBytes = downloadedBytes.addAndGet(newBytes)
                                if (currentBytes - lastProgressBytes >= PROGRESS_STEP_BYTES) {
                                    lastProgressBytes = currentBytes
                                    onProgress(currentBytes.coerceAtMost(totalBytes), totalBytes)
                                }
                            }
                            check(chunkBytes == expectedBytes) { "Incomplete range response" }
                        }
                    }
                    body.contentType()?.toString()?.substringBefore(';')
                }
            } catch (error: IOException) {
                currentCoroutineContext().ensureActive()
                if (!transportFailure || control?.isCancelled == true || attempts >= MAX_RANGE_ATTEMPTS ||
                    error is ProtocolException || error is SSLHandshakeException || error is SSLPeerUnverifiedException ||
                    (error is InterruptedIOException && error !is SocketTimeoutException)
                ) {
                    throw error
                }
            }
        }
    }

    private data class RangeProbe(
        val totalBytes: Long,
        val mimeType: String?,
    )

    @SuppressLint("UsableSpace")
    private fun validateDownloadSize(
        file: File,
        bytes: Long,
    ) {
        check(bytes in 1..MAX_AUDIO_BYTES) { "Invalid audio download size" }
        if ((file.parentFile?.usableSpace ?: 0L) <= bytes + MIN_FREE_SPACE_BYTES) throw InsufficientAudioStorageException()
    }

    // A nonzero limit keeps the captures that fit it and lets the caching under way publish, so the song that plays still
    // reaches the cache. Disabling the cache stops both, like clearing it does.
    suspend fun enforceCacheLimit() =
        withContext(Dispatchers.IO) {
            val limit = Settings.shared.maxSongCacheSize
            sabrPlaybackCache.clear()
            if (limit == 0) {
                cacheGeneration.incrementAndGet()
                DirectPlaybackCache.clear(playbackCaptureDirectory(context))
            } else {
                DirectPlaybackCache.retainWithin(playbackCaptureBudgetBytes(limit))
            }
            evictIfNeeded()
        }

    @SuppressLint("UsableSpace")
    private suspend fun evictIfNeeded(
        reservedBytes: Long = 0L,
        additionalTemporaryBytes: Long = 0L,
        completedTemporaryBytes: Long = 0L,
        storageLocked: Boolean = false,
    ) {
        var currentSize = database.dao().cachedAudioSize(KIND_CACHE)
        val configuredBytes = Settings.shared.maxSongCacheSize * 1024L * 1024L
        check(configuredBytes < 0L || reservedBytes <= configuredBytes) { "Audio exceeds cache budget" }
        val maxBytes =
            audioCacheBudget(
                configuredBytes,
                currentSize,
                cacheDirectory().usableSpace,
                MIN_FREE_SPACE_BYTES,
                additionalTemporaryBytes,
                completedTemporaryBytes,
            )
        if (currentSize + reservedBytes <= maxBytes) return

        database.dao().cachedAudioByLastAccessed(KIND_CACHE).forEach { candidate ->
            if (currentSize + reservedBytes <= maxBytes) return
            val remove: suspend () -> Unit = {
                val entry = database.dao().cachedAudio(candidate.songId)?.takeIf { it.kind == KIND_CACHE }
                if (entry != null && deleteEntry(entry)) currentSize -= entry.fileSize
            }
            if (storageLocked) remove() else storageLock.song(candidate.songId) { remove() }
        }
        if (reservedBytes > 0L && currentSize + reservedBytes > maxBytes) throw InsufficientAudioStorageException()
    }

    private fun internalDirectory(kind: String): File = File(context.filesDir, if (kind == KIND_DOWNLOAD) "downloads" else "audio_cache")

    @Suppress("DEPRECATION")
    private fun sharedMediaDirectory(kind: String): File {
        if (kind == KIND_DOWNLOAD) {
            return File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), SHARED_DOWNLOAD_RELATIVE_DIR)
        }
        val base = context.externalMediaDirs.firstOrNull { it != null } ?: context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
        return File(base ?: internalDirectory(kind), "Metrolist/Cache")
    }

    private fun audioLocation(kind: String): String =
        when (kind) {
            KIND_DOWNLOAD -> "DOWNLOAD_${Settings.shared.downloadLocation}"
            else -> Settings.shared.audioCacheLocation
        }

    private fun audioDirectory(kind: String): File =
        when (kind) {
            KIND_DOWNLOAD -> {
                when (Settings.shared.downloadLocation) {
                    LOCATION_SHARED_MEDIA -> sharedMediaDirectory(kind)
                    else -> internalDirectory(kind)
                }
            }

            else -> {
                when (Settings.shared.audioCacheLocation) {
                    LOCATION_SHARED_MEDIA -> sharedMediaDirectory(kind)
                    else -> internalDirectory(kind)
                }
            }
        }.also { it.mkdirs() }

    private fun isShared(kind: String): Boolean =
        when (kind) {
            KIND_DOWNLOAD -> Settings.shared.downloadLocation == LOCATION_SHARED_MEDIA
            else -> Settings.shared.audioCacheLocation == LOCATION_SHARED_MEDIA
        }

    private fun isCustom(kind: String): Boolean =
        kind == KIND_DOWNLOAD &&
            Settings.shared.downloadLocation == LOCATION_CUSTOM &&
            Settings.shared.customDownloadPath.isNotBlank()

    private fun downloadExportLocation(): String =
        when {
            isCustom(KIND_DOWNLOAD) -> "DOWNLOAD_$LOCATION_CUSTOM"
            isShared(KIND_DOWNLOAD) -> "DOWNLOAD_$LOCATION_SHARED_MEDIA"
            else -> "DOWNLOAD_$LOCATION_INTERNAL"
        }

    private fun publishTransferAudio(
        source: File,
        fileName: String,
        mimeType: String?,
        title: String,
        artist: String,
        album: String?,
    ): DownloadExportRecord {
        val sourceBytes = source.length()
        val location = downloadExportLocation()
        val path =
            when {
                isCustom(KIND_DOWNLOAD) -> publishCustomAudio(source, fileName, mimeType)
                isShared(KIND_DOWNLOAD) -> publishSharedAudio(source, fileName, mimeType, title, artist, album)
                else -> moveAudioToDirectory(source, internalDirectory(KIND_DOWNLOAD), fileName)
            }
        return DownloadExportRecord(
            path = path,
            mimeType = mimeType,
            fileSize = audioSize(path).takeIf { it >= 0L } ?: sourceBytes,
            location = location,
        )
    }

    private fun publishCustomAudio(
        source: File,
        fileName: String,
        mimeType: String?,
    ): String {
        val customUriString = Settings.shared.customDownloadPath
        if (customUriString.isBlank()) {
            val fallbackDir = internalDirectory(KIND_DOWNLOAD)
            return moveAudioToDirectory(source, fallbackDir, fileName)
        }
        val treeUri = customUriString.toUri()
        val parentDocUri =
            DocumentsContract.buildDocumentUriUsingTree(
                treeUri,
                DocumentsContract.getTreeDocumentId(treeUri),
            )
        val targetUri =
            DocumentsContract.createDocument(
                context.contentResolver,
                parentDocUri,
                mimeType ?: "application/octet-stream",
                fileName,
            ) ?: error("Could not create audio file in custom folder")

        try {
            context.contentResolver.openOutputStream(targetUri, "w")?.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            } ?: error("Could not write audio to custom folder")
            source.delete()
            return targetUri.toString()
        } catch (e: Exception) {
            val _ = runCatching { DocumentsContract.deleteDocument(context.contentResolver, targetUri) }
            throw e
        }
    }

    private fun publishSharedAudio(
        source: File,
        fileName: String,
        mimeType: String?,
        title: String,
        artist: String,
        album: String?,
    ): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return moveAudioToDirectory(source, sharedMediaDirectory(KIND_DOWNLOAD), fileName)
        }
        val values =
            ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Audio.Media.MIME_TYPE, mimeType ?: "application/octet-stream")
                put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/$SHARED_DOWNLOAD_RELATIVE_DIR")
                put(MediaStore.Audio.Media.TITLE, title)
                artist.takeIf(String::isNotBlank)?.let { put(MediaStore.Audio.Media.ARTIST, it) }
                album?.takeIf(String::isNotBlank)?.let { put(MediaStore.Audio.Media.ALBUM, it) }
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
        val uri =
            context.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: error("Could not create audio file")
        try {
            context.contentResolver.openOutputStream(uri, "w")?.use { output -> source.inputStream().use { it.copyTo(output) } }
                ?: error("Could not open audio file")
            context.contentResolver.update(
                uri,
                ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) },
                null,
                null,
            )
            source.delete()
            return uri.toString()
        } catch (e: Exception) {
            context.contentResolver.delete(uri, null, null)
            throw e
        }
    }

    private fun copyAudioTo(
        sourcePath: String,
        target: File,
    ) {
        target.parentFile?.mkdirs()
        LegacyAudioFile.fromPath(context, sourcePath)?.let {
            LegacyAudioFile.read(it).copyTo(target)
            return
        }
        val input =
            if (isContentUri(sourcePath)) {
                context.contentResolver.openInputStream(sourcePath.toUri()) ?: error("Could not open downloaded audio")
            } else {
                File(sourcePath).inputStream()
            }
        input.use { source -> target.outputStream().use(source::copyTo) }
    }

    private fun audioSize(
        path: String,
        throwOnError: Boolean = false,
        readSpanProbe: Boolean = false,
    ): Long =
        runCatching {
            val legacy = LegacyAudioFile.fromPath(context, path)
            if (legacy != null) {
                LegacyAudioFile.read(legacy).also { it.verify(readSpanProbe = readSpanProbe) }.size
            } else if (isContentUri(path)) {
                context.contentResolver.openAssetFileDescriptor(path.toUri(), "r")?.use { descriptor ->
                    descriptor.length.takeIf { it >= 0L } ?: descriptor.parcelFileDescriptor.statSize
                } ?: -1L
            } else {
                File(path).takeIf(File::exists)?.length() ?: -1L
            }
        }.getOrElse { if (throwOnError) throw it else -1L }

    private fun audioAvailable(
        path: String,
        readSpanProbe: Boolean = false,
    ): Boolean =
        runCatching {
            val size = audioSize(path, throwOnError = true, readSpanProbe = readSpanProbe)
            if (size >= 0L) return@runCatching size >= MIN_AUDIO_BYTES
            if (!isContentUri(path)) return@runCatching false
            context.contentResolver.openInputStream(path.toUri())?.use { input ->
                val buffer = ByteArray(MIN_AUDIO_BYTES.toInt())
                var read = 0
                while (read < buffer.size) {
                    val count = input.read(buffer, read, buffer.size - read)
                    if (count <= 0) break
                    read += count
                }
                read == buffer.size
            } == true
        }.getOrDefault(false)

    private fun downloadAvailable(
        path: String,
        readSpanProbe: Boolean = false,
    ): Boolean = audioAvailable(path, readSpanProbe = readSpanProbe) && (isContentUri(path) || File(path).canRead())

    // Keep unreadable files indexed so restored permissions or remounted storage can recover them.
    private fun audioMissing(path: String): Boolean {
        val size =
            try {
                audioSize(path, throwOnError = true)
            } catch (_: FileNotFoundException) {
                return audioAbsent(path)
            } catch (_: Exception) {
                return false
            }
        return if (size < 0L) audioAbsent(path) else size < MIN_AUDIO_BYTES
    }

    private fun deleteAudio(path: String): Boolean =
        runCatching {
            val legacy = LegacyAudioFile.fromPath(context, path)
            if (legacy != null) {
                val audio = LegacyAudioFile.read(legacy)
                val deleted =
                    audio.spans
                        .map { File(it.path) }
                        .distinct()
                        .map { !it.exists() || it.delete() }
                        .all { it }
                if (deleted) LegacyAudioFile(emptyList()).write(legacy)
                deleted
            } else if (isContentUri(path)) {
                val uri = path.toUri()
                if (DocumentsContract.isDocumentUri(context, uri)) {
                    DocumentsContract.deleteDocument(context.contentResolver, uri)
                } else {
                    context.contentResolver.delete(uri, null, null) > 0
                }
            } else {
                val file = File(path)
                !file.exists() || file.delete()
            }
        }.getOrDefault(false) || audioAbsent(path)

    private fun audioAbsent(path: String): Boolean =
        runCatching {
            val legacy = LegacyAudioFile.fromPath(context, path)
            if (legacy != null) {
                !legacy.exists() ||
                    LegacyAudioFile.read(legacy).let { audio -> audio.spans.isEmpty() || audio.spans.any { !File(it.path).exists() } }
            } else if (!isContentUri(path)) {
                !File(path).exists()
            } else {
                context.contentResolver
                    .query(path.toUri(), arrayOf(OpenableColumns.SIZE), null, null, null)
                    ?.use { !it.moveToFirst() } == true
            }
        }.getOrDefault(false)

    private fun isContentUri(path: String): Boolean = path.startsWith("content://")

    private fun scanIfShared(
        filePath: String,
        mimeType: String?,
        kind: String,
        song: SongItem,
    ) {
        if (!isShared(kind) || isContentUri(filePath)) return
        MediaScannerConnection.scanFile(context, arrayOf(filePath), arrayOf(mimeType)) { _, uri ->
            uri ?: return@scanFile
            runCatching {
                val values =
                    ContentValues().apply {
                        put(MediaStore.Audio.Media.TITLE, song.title)
                        song.artists.joinToString(", ") { it.name }.takeIf(String::isNotBlank)?.let {
                            put(MediaStore.Audio.Media.ARTIST, it)
                        }
                        song.album
                            ?.name
                            ?.takeIf(String::isNotBlank)
                            ?.let { put(MediaStore.Audio.Media.ALBUM, it) }
                    }
                context.contentResolver.update(uri, values, null, null)
            }.onFailure { Timber.tag(TAG).w(it, "failed to publish downloaded audio metadata songId=%s", song.id) }
        }
    }

    private fun extensionForMimeType(mimeType: String?): String =
        when (mimeType?.substringBefore(';')?.trim()?.lowercase()) {
            "audio/webm" -> ".webm"
            "audio/mpeg", "audio/mp3" -> ".mp3"
            "audio/aac", "audio/x-aac" -> ".aac"
            "audio/mp4", "audio/x-m4a", "audio/m4a", "audio/mp4a-latm" -> ".m4a"
            "audio/ogg", "audio/opus" -> ".opus"
            "audio/flac" -> ".flac"
            else -> ".audio"
        }

    companion object {
        const val LOCATION_INTERNAL = "INTERNAL"
        const val LOCATION_SHARED_MEDIA = "SHARED_MEDIA"
        const val LOCATION_CUSTOM = "CUSTOM"

        const val DOWNLOAD_FORMAT_AUTO = "AUTO"
        const val DOWNLOAD_FORMAT_MP3 = "MP3"
        const val DOWNLOAD_FORMAT_AAC_ADTS = "AAC_ADTS"
        const val DOWNLOAD_FORMAT_AAC_M4A = "AAC_M4A"
        const val DOWNLOAD_FORMAT_OPUS = "OPUS"

        fun normalizeDownloadFormat(value: String?): String =
            when (value?.trim()?.uppercase()) {
                DOWNLOAD_FORMAT_MP3 -> DOWNLOAD_FORMAT_MP3
                DOWNLOAD_FORMAT_AAC_ADTS -> DOWNLOAD_FORMAT_AAC_ADTS
                DOWNLOAD_FORMAT_AAC_M4A -> DOWNLOAD_FORMAT_AAC_M4A
                DOWNLOAD_FORMAT_OPUS -> DOWNLOAD_FORMAT_OPUS
                else -> DOWNLOAD_FORMAT_AUTO
            }

        fun formatDocumentTreeUriLabel(
            uriString: String,
            primaryStorageLabel: String,
        ): String =
            runCatching {
                val uri = uriString.toUri()
                val docId = DocumentsContract.getTreeDocumentId(uri)
                if (docId.startsWith("primary:")) {
                    val relativePath = docId.removePrefix("primary:")
                    if (relativePath.isBlank()) primaryStorageLabel else relativePath
                } else if (docId.contains(":")) {
                    val parts = docId.split(":", limit = 2)
                    val volume = parts.getOrNull(0) ?: ""
                    val path = parts.getOrNull(1) ?: ""
                    if (path.isNotBlank()) "$volume/$path" else volume
                } else {
                    docId
                }
            }.getOrDefault(uriString)

        private const val SHARED_DOWNLOAD_RELATIVE_DIR = "Metrolist/Downloads"
        private const val DOWNLOAD_BUFFER_BYTES = 64 * 1024
        private const val MIN_RANGE_CHUNK_BYTES = 1024 * 1024L
        private const val PARALLEL_RANGE_DOWNLOADS = 4
        private const val MAX_RANGE_ATTEMPTS = 3
        private const val PROGRESS_STEP_BYTES = 256 * 1024L
        private const val MIN_AUDIO_BYTES = 1024L
        private const val MAX_AUDIO_BYTES = 512L * 1024 * 1024
        private const val MIN_FREE_SPACE_BYTES = 16L * 1024 * 1024
        private const val LEGACY_DOWNLOAD_DIRECTORY = "download"
        private const val LEGACY_PLAYER_DIRECTORY = "exoplayer"
        private const val LEGACY_IMPORT_COMPLETE = "legacy-audio-import-v2.complete"
        private val CONTENT_RANGE = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)")
        private const val TAG = "AudioCacheManager"
    }
}

internal class DownloadTransferException(
    cause: Exception,
) : Exception(cause.message, cause)

private class DownloadHttpStatusException(
    override val playbackHttpStatusCode: Int,
    cause: Exception? = null,
) : IOException("Audio download returned HTTP $playbackHttpStatusCode", cause),
    PlaybackHttpStatusCarrier

class AudioDownloadControl(
    private val canDownload: (() -> Boolean)? = null,
) {
    private enum class State { ACTIVE, PAUSED, CANCELLED }

    private val state = MutableStateFlow(State.ACTIVE)
    val isPaused: Boolean get() = state.value == State.PAUSED
    val isCancelled: Boolean get() = state.value == State.CANCELLED || canDownload?.invoke() == false

    fun pause() {
        state.compareAndSet(State.ACTIVE, State.PAUSED)
    }

    fun resume() {
        state.compareAndSet(State.PAUSED, State.ACTIVE)
    }

    fun cancel() {
        state.value = State.CANCELLED
    }

    suspend fun awaitIfPaused() {
        if (isPaused) state.first { it != State.PAUSED }
    }

    internal suspend fun awaitCancellation() {
        state.first { it == State.CANCELLED }
    }
}

internal class DownloadSpaceBudget(
    private val reserveBytes: Long,
    private val usableSpace: () -> Long,
) {
    private var remainingBytes = 0L

    @Synchronized
    fun beforeWrite(bytes: Int) {
        if (remainingBytes < bytes) {
            remainingBytes = minOf(8L * 1024 * 1024, usableSpace() - reserveBytes - 1)
        }
        if (remainingBytes < bytes) throw InsufficientAudioStorageException()
        remainingBytes -= bytes
    }
}

internal class InsufficientAudioStorageException : IOException("Insufficient space for audio download")

internal fun isCorruptCachedAudioFailure(
    resource: PlaybackResource?,
    error: Throwable?,
): Boolean = resource?.profileId == CACHED_AUDIO_PROFILE_ID && isMalformedAudioFailure(error)

internal fun isMalformedAudioFailure(error: Throwable?): Boolean =
    generateSequence(error) { it.cause?.takeUnless { cause -> cause === it } }.any { it is ParserException }
