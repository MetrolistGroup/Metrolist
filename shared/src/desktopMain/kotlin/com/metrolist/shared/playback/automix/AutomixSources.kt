package com.metrolist.shared.playback.automix

import com.metrolist.shared.network.sharedHttpEngine
import com.metrolist.shared.playback.downloadSabrAudio
import com.metrolist.shared.playback.ffmpeg.DirectPlaybackCache
import com.metrolist.shared.storage.MINIMUM_AUDIO_BYTES
import com.metrolist.shared.storage.downloadAudioWithRanges
import com.metrolist.shared.storage.isTrustedAudioDownloadUrl
import com.metrolist.shared.utils.XdgUtils
import com.metrolist.shared.youtube.playback.PlaybackResource
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.net.URI

/** Complete local copies of the current and next tracks, which Automix needs for analysis. */
object AutomixSources {
    private val client by lazy {
        HttpClient(sharedHttpEngine) {
            // The range download follows only trusted redirects, itself.
            followRedirects = false
            expectSuccess = false
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                requestTimeoutMillis = 60_000
            }
        }
    }
    private val root by lazy { File(XdgUtils.getXdgCacheHome(), "metrolist") }

    private fun File.readableAudio() = isFile && canRead() && length() >= MINIMUM_AUDIO_BYTES

    /** Null when the resource cannot be fetched as a whole file. */
    suspend fun file(resource: PlaybackResource): File? =
        withContext(Dispatchers.IO) {
            val directory = AutomixCache.directory(root)
            var allocated: File? = null
            try {
                if (resource.url.startsWith("file:")) return@withContext File(URI(resource.url)).takeIf { it.readableAudio() }
                if (!resource.url.contains("://")) {
                    File(resource.url).takeIf { it.readableAudio() }?.let { return@withContext it }
                }
                val target = File(directory, safeFileName(resource.videoId))
                if (target.readableAudio()) {
                    // Newest, so the trim below another download runs keeps it.
                    target.setLastModified(System.currentTimeMillis())
                    return@withContext target
                }
                if (!automixCanDownload() && !DirectPlaybackCache.hasComplete(resource)) return@withContext null
                directory.mkdirs()
                // A cancelled download of the same song may still be writing, so each gets its own file.
                val temp = File.createTempFile("${target.name}.".padEnd(3, '_'), ".tmp", directory)
                allocated = temp
                val capture = DirectPlaybackCache.openComplete(resource)
                if (capture != null) {
                    capture.use { input -> temp.outputStream().use { input.copyTo(it) } }
                    if (temp.length() != capture.mediaSize) return@withContext null
                } else if (!automixCanDownload()) {
                    return@withContext null
                } else if (resource.isSabr) {
                    downloadSabrAudio(resource, temp)
                } else if (resource.isDirectFile && isTrustedAudioDownloadUrl(resource.url)) {
                    RandomAccessFile(temp, "rw").use { file ->
                        // A crashed run's longer file would otherwise keep its tail.
                        file.setLength(0L)
                        // Ranges arrive out of order, each with its offset.
                        downloadAudioWithRanges(client, resource, maxBytes = directory.usableSpace) { offset, bytes, length ->
                            file.seek(offset)
                            file.write(bytes, 0, length)
                        }
                    }
                } else {
                    return@withContext null
                }
                coroutineContext.ensureActive()
                if (temp.length() < MINIMUM_AUDIO_BYTES || !temp.renameTo(target)) return@withContext null
                AutomixCache.trim(root)
                target
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                coroutineContext.ensureActive()
                null
            } finally {
                runCatching { allocated?.delete() }
            }
        }
}
