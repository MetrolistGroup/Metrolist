package com.metrolist.shared.playlistimport

import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import com.metrolist.shared.youtube.playback.retryAfterDelayMs
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val IMPORT_REQUEST_ATTEMPTS = 3
private val retryBackoff = 1.seconds
internal val MAX_IMPORT_RETRY_AFTER = 15.minutes
internal val TRANSIENT_IMPORT_STATUSES = setOf(408, 429, 500, 502, 503, 504)

internal suspend fun <T> withImportRequestTimeout(block: suspend CoroutineScope.() -> T): T {
    // Keep successful nullable responses distinct from this request's deadline.
    val response =
        withTimeoutOrNull(15.seconds) { Result.success(block()) }
            ?: throw ImportException(ImportErrorKey.IncompleteSource)
    return response.getOrThrow()
}

/**
 * Sends a read-only request to a playlist source. One failed page discards the whole playlist, so timeouts, dropped
 * connections and overloaded servers get another attempt. Other statuses are left to the caller.
 */
internal suspend fun importRequest(
    spotifyPlaylist: Boolean = false,
    send: suspend () -> HttpResponse,
): HttpResponse {
    val maxRetryAfter = if (spotifyPlaylist) MAX_IMPORT_RETRY_AFTER else 30.seconds
    var attempt = 1
    while (true) {
        var retryAfter: Duration? = null
        val failure =
            try {
                val response = withImportRequestTimeout { send() }
                if (response.status.value !in TRANSIENT_IMPORT_STATUSES) return response
                retryAfter =
                    retryAfterDelayMs(response.headers[HttpHeaders.RetryAfter], Clock.System.now().toEpochMilliseconds())?.milliseconds
                        ?: if (spotifyPlaylist && response.status.value == 429) 15.seconds * attempt else null
                ImportException(ImportErrorKey.IncompleteSource, IllegalStateException("HTTP ${response.status.value}"))
            } catch (error: ImportException) {
                error
            } catch (error: HttpRequestTimeoutException) {
                ImportException(ImportErrorKey.IncompleteSource, error)
            } catch (error: IOException) {
                ImportException(ImportErrorKey.IncompleteSource, error)
            }
        val pause = maxOf(retryBackoff * attempt, retryAfter ?: Duration.ZERO)
        if (attempt >= IMPORT_REQUEST_ATTEMPTS || pause > maxRetryAfter) {
            PlaybackEventLog.error(PlaybackEventKind.IMPORT, "PlaylistImport", "Playlist source request failed", failure)
            throw failure
        }
        delay(pause)
        attempt++
    }
}
