@file:OptIn(ExperimentalForeignApi::class)

package com.metrolist.shared.cast

import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.fetchSabrAudio
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.storage.IosAudioDownloadManager
import com.metrolist.shared.youtube.extraction.models.toContentHints
import com.metrolist.shared.youtube.playback.PlaybackResource
import com.metrolist.shared.youtube.playback.StreamResolver
import io.ktor.client.request.headers
import io.ktor.client.request.prepareGet
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import platform.Foundation.NSFileHandle
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSNumber
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.Foundation.closeFile
import platform.Foundation.fileHandleForUpdatingAtPath
import platform.Foundation.seekToFileOffset

internal fun PlaybackResource.discardIosCastFile() {
    if (profileId == "ios-cast-temporary") NSURL.URLWithString(url)?.path?.let { NSFileManager.defaultManager.removeItemAtPath(it, null) }
}

internal suspend fun resolveIosCastResource(
    song: SongItem,
    protocol: CastProtocol,
    resolver: StreamResolver,
    storage: IosAudioDownloadManager?,
    storedResource: PlaybackResource? = null,
): PlaybackResource? {
    suspend fun prepare(resource: PlaybackResource?): PlaybackResource? {
        if (resource == null || !resource.isDirectFile || resource.isLive || resource.mimeType.isNullOrBlank() ||
            !resource.isPlayableOn(protocol)
        ) {
            return null
        }
        if (protocol != CastProtocol.FCAST && resource.mimeType.substringBefore(';').trim() == "audio/mp4" &&
            resource.codecs?.contains("opus", ignoreCase = true) == true
        ) {
            return null
        }
        if (NSURL.URLWithString(resource.url)?.isFileURL() == true) return resource.takeIf { (it.contentLengthBytes ?: 0) > 0 }
        if (runCatching { validatedIosGoogleVideoUrl(resource.url) }.isFailure) return null
        if ((resource.contentLengthBytes ?: 0) > 0) return resource
        return iosCastHttp
            .prepareGet(resource.url) {
                headers {
                    resource.headers.forEach { (key, value) ->
                        append(key, value)
                    }
                    append("Range", "bytes=0-0")
                }
            }.execute { response ->
                val size = response.headers["Content-Range"]?.substringAfterLast('/')?.toLongOrNull()
                resource.copy(contentLengthBytes = size).takeIf { response.status.value == 206 && size != null && size > 0 }
            }
    }
    try {
        prepare(storedResource?.takeIf { it.videoId == song.id })?.let { return it }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
    }
    try {
        prepare(storage?.getCachedPlaybackResource(song))?.let { return it }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
    }
    if (song.isLocal || song.id.startsWith("local_")) return null
    val quality =
        castAudioQuality(protocol) ?: runCatching { AudioQuality.valueOf(Settings.shared.audioQuality) }.getOrDefault(AudioQuality.AUTO)
    val hints = song.toContentHints(wantVideo = false)
    try {
        prepare(resolver.resolveRemote(song.id, hints.forCastStream(protocol), quality, sourceSong = song))?.let { return it }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
    }
    val sabr = resolver.resolveRemote(song.id, hints.forCastSabr(), quality, sourceSong = song)
    prepare(sabr)?.let { return it }
    if (!sabr.isSabr || !sabr.isPlayableOn(protocol) || sabr.isLive) return null
    return stageIosCastSabr(sabr)
}

private suspend fun stageIosCastSabr(sabr: PlaybackResource): PlaybackResource {
    val files = NSFileManager.defaultManager
    val path = "${NSTemporaryDirectory()}metrolist-cast-${NSUUID.UUID().UUIDString}"
    var delivered = false
    try {
        return withContext(Dispatchers.IO) {
            check(files.createFileAtPath(path, null, null))
            val output = checkNotNull(NSFileHandle.fileHandleForUpdatingAtPath(path))
            try {
                val available =
                    (
                        files
                            .attributesOfFileSystemForPath(
                                NSTemporaryDirectory(),
                                null,
                            )?.get(NSFileSystemFreeSize) as? NSNumber
                    )?.longLongValue
                        ?: 0L
                val budget = minOf(512L * 1024 * 1024, available - 64L * 1024 * 1024)
                check(budget > 0L)
                val size =
                    fetchSabrAudio(GlobalYouTube.client, sabr, budget) { offset, bytes, length ->
                        currentCoroutineContext().ensureActive()
                        output.seekToFileOffset(offset.toULong())
                        check(output.writeData(bytes.copyOf(length).castData(), error = null))
                    }
                currentCoroutineContext().ensureActive()
                sabr.copy(
                    url = checkNotNull(NSURL.fileURLWithPath(path).absoluteString),
                    headers = emptyMap(),
                    contentLengthBytes = size,
                    sabrBootstrap = null,
                    sabrVideoBootstrap = null,
                    clientName = "local",
                    profileId = "ios-cast-temporary",
                    useRangeChunks = false,
                )
            } finally {
                output.closeFile()
            }
        }.also { delivered = true }
    } finally {
        if (!delivered) files.removeItemAtPath(path, null)
    }
}
