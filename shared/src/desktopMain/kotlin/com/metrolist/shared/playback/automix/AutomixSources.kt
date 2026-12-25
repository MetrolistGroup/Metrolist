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

private const val KEPT_SOURCES = 3
private const val STALE_DOWNLOAD_MS = 60 * 60 * 1_000L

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
    private val playbackDirectory by lazy { directory("automix-sources") }

    /** Where Mixing's background analysis downloads songs, apart from the playing ones. */
    val analysisDirectory by lazy { directory("mixing-analysis") }

    private fun directory(name: String) = File(XdgUtils.getXdgCacheHome(), "metrolist/$name")

    private fun File.readableAudio() = isFile && canRead() && length() >= MINIMUM_AUDIO_BYTES

    /** Null when the resource cannot be fetched as a whole file. */
    suspend fun file(
        resource: PlaybackResource,
        directory: File = playbackDirectory,
    ): File? =
        withContext(Dispatchers.IO) {
            val generation = AutomixCache.generation
            var allocated: File? = null
            try {
                if (resource.url.startsWith("file:")) return@withContext File(URI(resource.url)).takeIf { it.readableAudio() }
                if (!resource.url.contains("://")) {
                    File(resource.url).takeIf { it.readableAudio() }?.let { return@withContext it }
                }
                val target = File(directory, resource.videoId.replace(Regex("[^A-Za-z0-9._-]"), "_"))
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
                if (temp.length() < MINIMUM_AUDIO_BYTES || !AutomixCache.publish(temp, target, generation)) return@withContext null
                directory
                    .listFiles()
                    .orEmpty()
                    // Temporary files belong to running downloads; ones a killed process left behind expire.
                    .filter { !it.name.endsWith(".tmp") || System.currentTimeMillis() - it.lastModified() > STALE_DOWNLOAD_MS }
                    .sortedByDescending(File::lastModified)
                    .drop(KEPT_SOURCES)
                    .filter { it != target }
                    .forEach(File::delete)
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
