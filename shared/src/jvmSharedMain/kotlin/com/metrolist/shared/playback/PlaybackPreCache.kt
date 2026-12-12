package com.metrolist.shared.playback

import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.shared.playback.ffmpeg.DirectPlaybackCache
import com.metrolist.shared.playback.ffmpeg.HttpRangeInputStream
import com.metrolist.shared.playback.ffmpeg.directMediaExternalHttpClient
import com.metrolist.shared.playback.ffmpeg.directMediaHttpClient
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

const val PLAYBACK_PRE_CACHE_DELAY_MS = 1_500L
const val PLAYBACK_PRE_CACHE_BYTES = 1_048_576L
const val PLAYBACK_FORWARD_PRE_CACHE_COUNT = 2

object PlaybackPreCache {
    suspend fun prefetch(
        resource: PlaybackResource,
        directory: File,
        budgetBytes: Long,
        complete: Boolean = true,
        audioQuality: AudioQuality? = null,
        allowSabr: Boolean = false,
        currentBudgetBytes: () -> Long = { budgetBytes },
    ): Boolean {
        if (resource.isMuxedProgressive) return false
        if (DirectPlaybackCache.hasComplete(resource)) return true
        if (resource.isSabr) {
            return if (allowSabr) prefetchSabr(resource, directory, budgetBytes, audioQuality, currentBudgetBytes) else false
        }
        if (!resource.isDirectFile || !resource.url.startsWith("https://")) return false
        val mediaSize = resource.contentLengthBytes?.takeIf { it > 0L } ?: return false
        val capture =
            DirectPlaybackCache.begin(
                resource = resource,
                directory = directory,
                budgetBytes = budgetBytes,
                prefetch = true,
                audioQuality = audioQuality,
                currentBudgetBytes = currentBudgetBytes,
            ) ?: return false
        val stream =
            try {
                HttpRangeInputStream(
                    httpClient = if (resource.allowExternalHost) directMediaExternalHttpClient else directMediaHttpClient,
                    url = resource.url,
                    requestHeaders = resource.headers,
                    mediaSize = mediaSize,
                    chunkSize = PLAYBACK_PRE_CACHE_BYTES.toInt(),
                    initialChunkSize = PLAYBACK_PRE_CACHE_BYTES.toInt(),
                    cacheCapture = capture,
                    cacheCapturePrefetch = true,
                )
            } catch (error: Exception) {
                capture.close(prefetch = true)
                throw error
            }
        try {
            val buffer = ByteArray(64 * 1024)
            var remaining = minOf(PLAYBACK_PRE_CACHE_BYTES, mediaSize)
            while (remaining > 0L) {
                currentCoroutineContext().ensureActive()
                val read = stream.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (read < 0) break
                remaining -= read
            }
            if (complete && !capture.isComplete) {
                currentCoroutineContext().ensureActive()
                DirectPlaybackCache.complete(resource)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        } finally {
            stream.close()
        }
        return capture.isComplete
    }

    private suspend fun prefetchSabr(
        resource: PlaybackResource,
        directory: File,
        budgetBytes: Long,
        audioQuality: AudioQuality?,
        currentBudgetBytes: () -> Long,
    ): Boolean {
        val generation = DirectPlaybackCache.currentGeneration()
        val effectiveBudget = minOf(budgetBytes, currentBudgetBytes())
        if (effectiveBudget < 1024L) return false
        val expectedSize = resource.contentLengthBytes
        if (expectedSize != null && expectedSize > effectiveBudget) return false
        val maxStagingBytes = DirectPlaybackCache.prepareStagingBudget(expectedSize, effectiveBudget)
        if (maxStagingBytes < 1024L || (expectedSize != null && expectedSize > maxStagingBytes)) return false
        DirectPlaybackCache.reconcileDirectory(directory)
        directory.mkdirs()
        val tempFile =
            try {
                File.createTempFile("sabr-precache-", ".tmp", directory)
            } catch (_: Exception) {
                return false
            }
        return try {
            downloadSabrAudio(resource, tempFile, maxBytes = minOf(maxStagingBytes, 512L * 1024 * 1024))
            currentCoroutineContext().ensureActive()
            DirectPlaybackCache.adoptComplete(
                resource = resource,
                sourceFile = tempFile,
                directory = directory,
                budgetBytes = effectiveBudget,
                audioQuality = audioQuality,
                expectedGeneration = generation,
                currentBudgetBytes = currentBudgetBytes,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        } finally {
            if (tempFile.exists()) tempFile.delete()
        }
    }
}
