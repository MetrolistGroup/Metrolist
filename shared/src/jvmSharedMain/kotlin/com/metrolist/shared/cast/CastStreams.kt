package com.metrolist.shared.cast

import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.downloadSabrAudio
import com.metrolist.shared.playback.playbackAudioQuality
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.storage.downloadAudioWithRanges
import com.metrolist.shared.youtube.extraction.models.toContentHints
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import com.metrolist.shared.youtube.playback.PlaybackResource
import com.metrolist.shared.youtube.playback.StreamResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/** Marks a SABR or staged rendition buffered to disk for casting; the proxy deletes it when the media is released. */
const val CAST_TEMPORARY_FILE_PROFILE = "cast-temporary-file"

private val activeCastTemporaryFiles = ConcurrentHashMap.newKeySet<String>()

fun PlaybackResource.isCastTemporaryFile(): Boolean = profileId == CAST_TEMPORARY_FILE_PROFILE

fun deleteCastTemporaryFile(file: File?) {
    if (file == null) return
    activeCastTemporaryFiles.remove(file.absolutePath)
    file.delete()
}

fun PlaybackResource.discardCastTemporaryFile() {
    if (isCastTemporaryFile()) deleteCastTemporaryFile(castLocalFile())
}

fun createCastTemporaryFile(
    workDirectory: File,
    contentType: String,
): File {
    val staleBefore = System.currentTimeMillis() - STALE_CAST_FILE_MS
    workDirectory
        .listFiles { file ->
            file.name.startsWith(CAST_FILE_PREFIX) &&
                file.lastModified() < staleBefore &&
                file.absolutePath !in activeCastTemporaryFiles
        }?.forEach(File::delete)
    workDirectory.mkdirs()
    return File.createTempFile(CAST_FILE_PREFIX, castFileExtension(contentType), workDirectory).apply {
        activeCastTemporaryFiles.add(absolutePath)
        deleteOnExit()
    }
}

private const val CAST_FILE_PREFIX = "cast-"
private const val STALE_CAST_FILE_MS = 6L * 60 * 60 * 1000

private val localAudioTypes =
    mapOf(
        "m4a" to "audio/mp4",
        "mp4" to "audio/mp4",
        "m4b" to "audio/mp4",
        "mp3" to "audio/mpeg",
        "flac" to "audio/flac",
        "wav" to "audio/wav",
        "ogg" to "audio/ogg",
        "oga" to "audio/ogg",
        "opus" to "audio/ogg",
        "webm" to "audio/webm",
        "weba" to "audio/webm",
    )

/** A readable file on disk behind this resource; content and legacy-audio URIs need a platform resolver and return null. */
internal fun PlaybackResource.castLocalFile(): File? {
    val file =
        when {
            url.startsWith("file:", ignoreCase = true) -> {
                runCatching { URI(url).takeIf { it.authority.isNullOrEmpty() }?.let(::File) }.getOrNull()
            }

            url.contains(':') && !File(url).isAbsolute -> {
                null
            }

            else -> {
                File(url).takeIf { it.isAbsolute }
            }
        }
    return file?.takeIf { it.isFile && it.canRead() }
}

internal fun PlaybackResource.isCastStream(protocol: CastProtocol?): Boolean {
    if (!isDirectFile || isLive || mimeType.isNullOrBlank() || (contentLengthBytes ?: 0L) <= 0L || !isPlayableOn(protocol)) return false
    val file = castLocalFile()
    return if (file != null) file.length() == contentLengthBytes else runCatching { validatedGoogleVideoUrl(url) }.isSuccess
}

/** Fills in the type and size a receiver needs, or returns null when this resource cannot be cast to [protocol]. */
private fun PlaybackResource.preparedForCast(protocol: CastProtocol?): PlaybackResource? {
    val file = castLocalFile()
    val prepared =
        when {
            file != null -> {
                val type =
                    mimeType?.takeIf(String::isNotBlank)
                        ?: localAudioTypes[file.extension.lowercase()]
                        ?: return null
                copy(mimeType = type, contentLengthBytes = file.length())
            }

            contentLengthBytes == null && isDirectFile && !isLive && isPlayableOn(protocol) -> {
                copy(contentLengthBytes = runCatching { probeCastContentLength(this) }.getOrNull() ?: return null)
            }

            else -> {
                this
            }
        }
    return prepared.takeIf { it.isCastStream(protocol) }
}

/**
 * Picks a stream the cast proxy can serve with byte ranges: a stored file, then a direct googlevideo stream, then a SABR
 * rendition buffered to [workDirectory] when YouTube offers no direct stream. DLNA renderers get MP4 audio repackaged as
 * a progressive file, because many cannot play YouTube's fragmented layout.
 */
suspend fun resolveCastResource(
    song: SongItem,
    protocol: CastProtocol?,
    hints: ContentHints,
    audioQuality: AudioQuality,
    workDirectory: File,
    storedResources: suspend () -> List<PlaybackResource?> = { emptyList() },
    stageStoredResource: suspend (PlaybackResource, File) -> PlaybackResource? = { _, _ -> null },
    resolver: StreamResolver? = GlobalYouTubeRepository.streamResolver,
    onFailure: (Throwable) -> Unit = {},
    downloadRemote: suspend (PlaybackResource, File) -> Unit = ::downloadCastAudio,
): PlaybackResource? {
    val picked =
        pickCastResource(
            song,
            protocol,
            hints,
            audioQuality,
            workDirectory,
            storedResources,
            stageStoredResource,
            resolver,
            onFailure,
        ) ?: return null
    if (protocol != CastProtocol.DLNA) return picked
    return picked.asProgressiveMp4(workDirectory, downloadRemote, onFailure)
}

/**
 * Returns a progressive copy of a fragmented MP4 resource. Anything else, and a copy that cannot be made, is returned
 * unchanged so casting behaves as it would without the conversion.
 */
private suspend fun PlaybackResource.asProgressiveMp4(
    workDirectory: File,
    downloadRemote: suspend (PlaybackResource, File) -> Unit,
    onFailure: (Throwable) -> Unit,
): PlaybackResource {
    val type = mimeType?.substringBefore(';')?.trim()?.lowercase()
    if (type != "audio/mp4" && type != "audio/x-m4a") return this
    val download = AtomicReference<File?>(null)
    val converted = AtomicReference<File?>(null)
    var delivered = false
    return try {
        withContext(Dispatchers.IO) {
            try {
                val source =
                    castLocalFile()
                        ?: createCastTemporaryFile(workDirectory, type).also {
                            download.set(it)
                            downloadRemote(this@asProgressiveMp4, it)
                        }
                currentCoroutineContext().ensureActive()
                if (!isFragmentedMp4(source)) return@withContext this@asProgressiveMp4
                val target = createCastTemporaryFile(workDirectory, type)
                converted.set(target)
                val context = currentCoroutineContext()
                writeProgressiveMp4(source, target) { context.ensureActive() }
                context.ensureActive()
                PlaybackEventLog.info(
                    kind = PlaybackEventKind.NETWORK,
                    message = "[Cast] Repackaged fragmented MP4 for DLNA",
                    videoId = videoId,
                    details = mapOf("bytes" to target.length().toString()),
                )
                copy(
                    url = target.absolutePath,
                    headers = emptyMap(),
                    contentLengthBytes = target.length(),
                    clientName = "local",
                    profileId = CAST_TEMPORARY_FILE_PROFILE,
                    useRangeChunks = false,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                deleteCastTemporaryFile(converted.getAndSet(null))
                onFailure(error)
                this@asProgressiveMp4
            }
        }.also { delivered = true }
    } finally {
        deleteCastTemporaryFile(download.get())
        val replacement = converted.get()
        if (!delivered) {
            deleteCastTemporaryFile(replacement)
            discardCastTemporaryFile()
        } else if (replacement != null) {
            discardCastTemporaryFile()
        }
    }
}

private suspend fun downloadCastAudio(
    resource: PlaybackResource,
    target: File,
) {
    RandomAccessFile(target, "rw").use { output ->
        downloadAudioWithRanges(
            GlobalYouTube.client,
            resource,
            maxBytes = target.usableSpace / 2,
            allowShortRanges = true,
        ) { offset, bytes, length ->
            output.seek(offset)
            output.write(bytes, 0, length)
        }
    }
}

private suspend fun pickCastResource(
    song: SongItem,
    protocol: CastProtocol?,
    hints: ContentHints,
    audioQuality: AudioQuality,
    workDirectory: File,
    storedResources: suspend () -> List<PlaybackResource?> = { emptyList() },
    stageStoredResource: suspend (PlaybackResource, File) -> PlaybackResource? = { _, _ -> null },
    resolver: StreamResolver? = GlobalYouTubeRepository.streamResolver,
    onFailure: (Throwable) -> Unit = {},
): PlaybackResource? {
    val ownedTemporaryFile = AtomicReference<File?>(null)
    var delivered = false
    return try {
        withContext(Dispatchers.IO) {
            suspend fun <T> attempt(block: suspend () -> T): T? =
                try {
                    block()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    onFailure(error)
                    null
                }

            val storedCandidates = attempt { storedResources() }.orEmpty().filterNotNull().filter { it.videoId == song.id }
            storedCandidates
                .firstNotNullOfOrNull { stored -> stored.preparedForCast(protocol) }
                ?.let { return@withContext it }
            for (stored in storedCandidates) {
                if (stored.castLocalFile() != null) continue
                val staged = attempt { stageStoredResource(stored, workDirectory) } ?: continue
                if (staged.isCastTemporaryFile()) ownedTemporaryFile.set(staged.castLocalFile())
                val prepared =
                    try {
                        currentCoroutineContext().ensureActive()
                        staged.preparedForCast(protocol)
                    } catch (error: Throwable) {
                        staged.discardCastTemporaryFile()
                        ownedTemporaryFile.set(null)
                        throw error
                    }
                if (prepared != null) return@withContext prepared
                staged.discardCastTemporaryFile()
                ownedTemporaryFile.set(null)
            }
            if (resolver == null || song.isLocal || song.id.startsWith("local_")) return@withContext null
            val quality = castAudioQuality(protocol) ?: audioQuality

            attempt { resolver.resolveRemote(song.id, hints.forCastStream(protocol), quality, sourceSong = song) }
                ?.preparedForCast(protocol)
                ?.let { return@withContext it }
            val fallback =
                attempt { resolver.resolveRemote(song.id, hints.forCastSabr(), quality, sourceSong = song) }
                    ?: return@withContext null
            fallback.preparedForCast(protocol)?.let { return@withContext it }
            val sabr = fallback.takeIf { it.isSabr && it.isPlayableOn(protocol) } ?: return@withContext null
            val type =
                sabr.mimeType
                    ?.substringBefore(';')
                    ?.trim()
                    ?.takeIf(String::isNotEmpty) ?: return@withContext null
            val file = attempt { createCastTemporaryFile(workDirectory, type) } ?: return@withContext null
            ownedTemporaryFile.set(file)
            try {
                // downloadSabrAudio deletes the file when it fails or is cancelled.
                attempt { downloadSabrAudio(sabr, file, audioQuality = quality) } ?: run {
                    deleteCastTemporaryFile(file)
                    ownedTemporaryFile.set(null)
                    return@withContext null
                }
                currentCoroutineContext().ensureActive()
                sabr
                    .copy(
                        url = file.absolutePath,
                        headers = emptyMap(),
                        contentLengthBytes = file.length(),
                        mimeType = type,
                        sabrBootstrap = null,
                        sabrVideoBootstrap = null,
                        clientName = "local",
                        profileId = CAST_TEMPORARY_FILE_PROFILE,
                        useRangeChunks = false,
                    ).takeIf { it.isCastStream(protocol) }
                    ?: run {
                        deleteCastTemporaryFile(file)
                        ownedTemporaryFile.set(null)
                        null
                    }
            } catch (error: Throwable) {
                deleteCastTemporaryFile(file)
                ownedTemporaryFile.set(null)
                throw error
            }
        }.also { delivered = true }
    } finally {
        if (!delivered) deleteCastTemporaryFile(ownedTemporaryFile.get())
    }
}

/** Resolves a new URL for the googlevideo rendition currently cast, used when the proxy's upstream URL is rejected. */
internal suspend fun refreshCastResource(
    media: CastMedia,
    protocol: CastProtocol,
    resolver: StreamResolver?,
): PlaybackResource? {
    val song = media.queueEntry?.song ?: return null
    if (resolver == null || media.resource.castLocalFile() != null) return null
    val quality =
        castAudioQuality(protocol)
            ?: playbackAudioQuality()
    val resource =
        resolver.resolveRemote(song.id, song.toContentHints(wantVideo = false).forCastStream(protocol), quality, song, refresh = true)
    return withContext(Dispatchers.IO) { resource.preparedForCast(protocol) }
}
