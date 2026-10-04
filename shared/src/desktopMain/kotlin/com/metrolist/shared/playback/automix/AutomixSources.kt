package com.metrolist.shared.playback.automix

import com.metrolist.shared.playback.downloadSabrAudio
import com.metrolist.shared.utils.XdgUtils
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

private const val MIN_SOURCE_BYTES = 1024L
private const val KEPT_SOURCES = 3

/** Complete local copies of the current and next tracks, which Automix needs for analysis. */
object AutomixSources {
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build()
    private val directory by lazy { File(XdgUtils.getXdgCacheHome(), "metrolist/automix-sources").apply { mkdirs() } }

    /** Null when the resource cannot be fetched as a whole file. */
    suspend fun file(resource: PlaybackResource): File? =
        withContext(Dispatchers.IO) {
            if (resource.url.startsWith("file:")) return@withContext File(URI(resource.url)).takeIf { it.length() >= MIN_SOURCE_BYTES }
            File(resource.url).takeIf { !resource.url.contains("://") && it.length() >= MIN_SOURCE_BYTES }?.let { return@withContext it }
            val target = File(directory, resource.videoId.replace(Regex("[^A-Za-z0-9._-]"), "_"))
            if (target.length() >= MIN_SOURCE_BYTES) return@withContext target
            val temp = File(directory, "${target.name}.tmp")
            try {
                if (resource.isSabr) {
                    downloadSabrAudio(resource, temp)
                } else if (resource.isDirectFile && resource.url.startsWith("https://", ignoreCase = true)) {
                    download(resource, temp)
                } else {
                    return@withContext null
                }
                if (temp.length() < MIN_SOURCE_BYTES || !temp.renameTo(target)) return@withContext null
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                return@withContext null
            } finally {
                temp.delete()
            }
            directory
                .listFiles()
                .orEmpty()
                .sortedByDescending(File::lastModified)
                .drop(KEPT_SOURCES)
                .forEach(File::delete)
            target
        }

    private fun download(
        resource: PlaybackResource,
        destination: File,
    ) {
        val total = resource.contentLengthBytes?.takeIf { it > 0 }
        val chunk = resource.rangeChunkSizeBytes.takeIf { it > 0 } ?: Long.MAX_VALUE
        destination.outputStream().buffered().use { output ->
            var offset = 0L
            do {
                val end = if (total != null && chunk != Long.MAX_VALUE) minOf(offset + chunk, total) - 1 else null
                val request =
                    HttpRequest
                        .newBuilder(URI(resource.url))
                        .timeout(Duration.ofSeconds(60))
                        .apply {
                            resource.headers.filterKeys { !it.equals("Range", ignoreCase = true) }.forEach { (key, value) ->
                                header(key, value)
                            }
                            if (end != null) header("Range", "bytes=$offset-$end")
                        }.build()
                val response = client.send(request, HttpResponse.BodyHandlers.ofInputStream())
                if (response.statusCode() !in 200..299) throw IOException("HTTP ${response.statusCode()}")
                val written = response.body().use { it.copyTo(output) }
                if (end == null) return
                offset += written
            } while (total != null && offset < total)
        }
    }
}
