package com.metrolist.shared.youtube.playback

import com.metrolist.innertubex.InnerTubeHttpException
import com.metrolist.innertubex.extraction.StreamResolveException
import io.ktor.client.HttpClient
import io.ktor.client.call.HttpClientCall
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineCapability
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.client.request.HttpSendPipeline
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.encodedPath
import io.ktor.http.fromHttpToGmtDate
import io.ktor.http.isSuccess
import io.ktor.utils.io.InternalAPI
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.readString
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private val playbackTimeOrigin = TimeSource.Monotonic.markNow()

internal fun playbackElapsedMs(): Long = playbackTimeOrigin.elapsedNow().inWholeMilliseconds

internal class ExtractionCooldown(
    private val elapsedMs: () -> Long = ::playbackElapsedMs,
    private val wallTimeMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val mutex = Mutex()
    private var untilMs = 0L
    private var pausedBy: Exception? = null
    private var backoffMs = 5_000L
    private var revision = 0L
    private var resolveFailures = 0
    private var lastResolveFailureMs = 0L
    private val failedClients = mutableMapOf<String, Long>()

    suspend fun <T> run(
        resetOnSuccess: Boolean = true,
        block: suspend () -> T,
    ): T {
        var startedRevision = 0L
        try {
            startedRevision =
                mutex.withLock {
                    checkAllowed()
                    revision
                }
            return withContext(ExtractionAttempt(this)) { block() }.also {
                mutex.withLock {
                    if (resetOnSuccess && revision == startedRevision) {
                        untilMs = 0L
                        backoffMs = 5_000L
                        resolveFailures = 0
                        failedClients.clear()
                    }
                }
            }
        } catch (error: ExtractionDeferred) {
            throw error.failure
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (error.isTransientExtractionFailure()) {
                mutex.withLock {
                    if (revision == startedRevision) {
                        val now = elapsedMs()
                        if (now - lastResolveFailureMs >= 120_000L) resolveFailures = 0
                        lastResolveFailureMs = now
                        if (++resolveFailures >= 2) trip(error.innerTubeFailure())
                    }
                }
            }
            throw error
        }
    }

    suspend fun beforeRequest() = mutex.withLock { checkAllowed() }

    suspend fun response(
        status: HttpStatusCode,
        retryAfter: String?,
        client: String?,
        blocked: Boolean = false,
    ) = mutex.withLock {
        when {
            blocked -> {
                trip(YouTubeRefusedNetworkException(status), BLOCK_PAUSE_MS)
                throw deferred()
            }

            status == HttpStatusCode.TooManyRequests -> {
                trip(YouTubeRefusedNetworkException(status), retryAfterDelayMs(retryAfter, wallTimeMs()))
                throw deferred()
            }

            status.value in setOf(408, 500, 502, 503, 504) -> {
                transientFailure(client, status)
            }

            status.isSuccess() && client != null -> {
                failedClients.clear()
            }

            else -> {
                Unit
            }
        }
    }

    private fun transientFailure(
        client: String?,
        status: HttpStatusCode,
    ) {
        if (client == null) return
        val now = elapsedMs()
        failedClients.entries.removeAll { now - it.value >= 30_000L }
        failedClients[client] = now
        if (failedClients.size >= 2) {
            trip(InnerTubeHttpException("player", status))
            throw deferred()
        }
    }

    private fun trip(
        cause: Exception?,
        minimumMs: Long? = null,
    ) {
        val now = elapsedMs()
        val delay = maxOf(backoffMs, minimumMs ?: 0L)
        pausedBy = cause
        untilMs = maxOf(untilMs, now + delay.coerceAtMost(Long.MAX_VALUE - now))
        backoffMs = delay.coerceAtMost(30_000L) * 2
        resolveFailures = 0
        failedClients.clear()
        revision++
    }

    private fun checkAllowed() {
        if (elapsedMs() < untilMs) throw deferred()
    }

    private fun deferred() = ExtractionDeferred(pausedBy)

    private companion object {
        // A block lasts minutes. Without a success, the pause after the next refusal reaches the maximum backoff.
        const val BLOCK_PAUSE_MS = 30_000L
    }
}

/** YouTube refuses every request from this network address for a while, whichever song or client asks. */
internal class YouTubeRefusedNetworkException(
    status: HttpStatusCode,
) : IllegalStateException("YouTube refuses requests from this network", InnerTubeHttpException("player", status))

/** True when the failure is about this network and not the song, so other songs fail as well until YouTube lets up. */
fun Throwable.isYouTubeRefusingNetwork(): Boolean =
    generateSequence(this) { it.cause?.takeUnless { cause -> cause === it } }.any { it is YouTubeRefusedNetworkException }

// InnerTubeX catches ordinary failures to try another client; cancellation must escape that loop.
internal class ExtractionDeferred(
    cause: Exception?,
) : CancellationException() {
    val failure =
        StreamResolveException(StreamResolveException.Reason.NETWORK, "Stream requests are paused after YouTube refused them.", cause)
}

/** InnerTubeX drops response headers when it throws an HTTP error. Only a caller waiting to retry needs this. */
internal class RequestRetryAfter : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<RequestRetryAfter>

    var delayMs: Long? = null
}

private class ExtractionAttempt(
    val cooldown: ExtractionCooldown,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ExtractionAttempt>
}

/**
 * Applies the cooldown to every client on this engine. InnerTubeX sends anonymous requests through clients that share only
 * the engine of ours, so a client plugin would miss them.
 */
internal fun <T : HttpClientEngineConfig> HttpClientEngineFactory<T>.withExtractionCooldown(): HttpClientEngineFactory<T> {
    val factory = this
    return object : HttpClientEngineFactory<T> {
        override fun create(block: T.() -> Unit): HttpClientEngine = ExtractionCooldownEngine(factory.create(block))
    }
}

@OptIn(InternalAPI::class)
internal class ExtractionCooldownEngine(
    private val delegate: HttpClientEngine,
) : HttpClientEngineBase("extraction-cooldown") {
    // Ktor counts the clients that share an engine only on HttpClientEngineBase. On any other engine, closing one of them,
    // such as an isolated InnerTube session, closes the engine for all.
    override val config: HttpClientEngineConfig get() = delegate.config
    override val dispatcher: CoroutineDispatcher get() = delegate.dispatcher
    override val coroutineContext: CoroutineContext get() = delegate.coroutineContext
    override val supportedCapabilities: Set<HttpClientEngineCapability<*>> get() = delegate.supportedCapabilities

    override suspend fun execute(data: HttpRequestData): HttpResponseData = delegate.execute(data)

    override fun close() = delegate.close()

    override fun install(client: HttpClient) {
        // The engine itself runs outside the caller's coroutine context, which carries the attempt.
        client.sendPipeline.intercept(HttpSendPipeline.Before) {
            val caller = currentCoroutineContext()
            val cooldown = caller[ExtractionAttempt]?.cooldown
            val retryAfter = caller[RequestRetryAfter]
            val host = context.url.host
            if ((cooldown == null && retryAfter == null) ||
                !(host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtubei.googleapis.com")
            ) {
                return@intercept
            }
            cooldown?.beforeRequest()
            val playerClient =
                context.headers["X-YouTube-Client-Name"].takeIf { context.url.encodedPath.endsWith("/player") }
            val response = (proceed() as? HttpClientCall)?.response ?: return@intercept
            if (retryAfter != null && !response.status.isSuccess()) {
                retryAfter.delayMs = retryAfterDelayMs(response.headers[HttpHeaders.RetryAfter], Clock.System.now().toEpochMilliseconds())
            }
            if (cooldown == null) return@intercept
            try {
                cooldown.response(
                    status = response.status,
                    retryAfter = response.headers[HttpHeaders.RetryAfter],
                    client = playerClient,
                    // YouTube can block searches alone, so only a refused player request pauses playback.
                    blocked = playerClient != null && response.isAutomatedQueriesPage(),
                )
            } catch (error: ExtractionDeferred) {
                response.bodyAsChannel().cancel(null)
                throw error
            }
        }
        delegate.install(client)
    }
}

internal fun retryAfterDelayMs(
    value: String?,
    nowMs: Long,
): Long? {
    val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (text.all(Char::isDigit)) {
        return text.toLongOrNull()?.coerceAtMost(Long.MAX_VALUE / 1_000L)?.times(1_000L)
    }
    return runCatching { (text.fromHttpToGmtDate().timestamp - nowMs).coerceAtLeast(0L) }.getOrNull()
}

/**
 * Google's front end answers a blocked network address with this page before the request reaches YouTube. YouTube's own
 * refusals, such as those about a song, session or PO token, are JSON and must not pause the other songs.
 */
@OptIn(InternalAPI::class)
private suspend fun HttpResponse.isAutomatedQueriesPage(): Boolean {
    if (status != HttpStatusCode.Forbidden || contentType()?.match(ContentType.Text.Html) != true) return false
    val page =
        try {
            // Unlike bodyAsChannel(), this lets InnerTubeX receive the same response afterwards.
            withTimeoutOrNull(BLOCK_PAGE_TIMEOUT) { rawContent.readBuffer(MAX_BLOCK_PAGE_BYTES).readString() }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        } ?: return false
    // The help link stays the same when Google translates the page.
    return "automated queries" in page || "answer/86640" in page
}

private val BLOCK_PAGE_TIMEOUT = 3.seconds
private const val MAX_BLOCK_PAGE_BYTES = 65_536L

internal fun Throwable.innerTubeFailure(): InnerTubeHttpException? =
    generateSequence(this) { it.cause?.takeUnless { cause -> cause === it } }.filterIsInstance<InnerTubeHttpException>().firstOrNull()

// Only an answer from YouTube says that it is overloaded. A request that never got one points at the connection, and
// backing off then refuses the retries that would work once the connection returns.
private fun Throwable.isTransientExtractionFailure(): Boolean {
    if (this is InnerTubeHttpException) return status.value in setOf(408, 429, 500, 502, 503, 504)
    return this is StreamResolveException && reason == StreamResolveException.Reason.NETWORK &&
        cause?.isTransientExtractionFailure() == true
}
