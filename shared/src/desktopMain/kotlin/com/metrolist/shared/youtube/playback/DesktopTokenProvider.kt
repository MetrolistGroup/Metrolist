package com.metrolist.shared.youtube.playback

import com.metrolist.innertubex.bodyAsTextLimited
import com.metrolist.innertubex.extraction.PoTokenResult
import com.metrolist.innertubex.extraction.TokenProvider
import com.metrolist.innertubex.extraction.TokenProviderCapabilities
import com.metrolist.innertubex.extraction.potoken.PageBoundPoTokenMinter
import com.metrolist.innertubex.extraction.potoken.PoTokenException
import com.metrolist.innertubex.extraction.strategy.PoTokenProviderKind
import com.metrolist.shared.network.HttpFailureLog
import com.metrolist.shared.network.sharedHttpEngine
import com.metrolist.shared.network.sharedHttpTransportHandlesFailures
import com.metrolist.shared.utils.OsUtil
import com.metrolist.shared.utils.XdgUtils
import com.metrolist.shared.utils.moveReplacing
import com.metrolist.shared.youtube.logging.YtLogger
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.cancel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.time.Clock

@Serializable
private data class PotRequestBody(
    val content_binding: String,
)

@Serializable
private data class PotResponse(
    val poToken: String,
    val contentBinding: String,
)

class DesktopTokenProvider internal constructor(
    private val client: HttpClient,
    providerUrl: String? = configuredProviderUrl(),
    private val externalProviderKinds: Set<PoTokenProviderKind> = configuredExternalProviderKinds(),
    private val pageBoundRuntime: DesktopPoTokenJavaScriptRuntime? = null,
    private val startManagedServer: (suspend () -> Boolean)? = null,
    private val upcomingVideoIds: () -> List<String> = { emptyList() },
    maintenanceScope: CoroutineScope? = null,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val preferSidecar: Boolean = true,
    elapsedMs: () -> Long = ::playbackElapsedMs,
) : TokenProvider {
    constructor() : this(createTokenHttpClient())

    constructor(
        pageBoundRuntime: DesktopPoTokenJavaScriptRuntime,
        upcomingVideoIds: () -> List<String> = { emptyList() },
    ) : this(
        createTokenHttpClient(),
        pageBoundRuntime = pageBoundRuntime,
        upcomingVideoIds = upcomingVideoIds,
    )

    companion object {
        private const val TAG = "DesktopTokenProvider"
        private const val POT_PROVIDER_REPOSITORY = "jim60105/bgutil-ytdlp-pot-provider-rs"
        private const val POT_PROVIDER_VERSION = "v0.8.1"
        private const val DOWNLOAD_BUFFER_SIZE = 64 * 1024
        private const val MAX_SIDECAR_DOWNLOAD_BYTES = 64L * 1024L * 1024L
        private const val MAX_SIDECAR_RESPONSE_BYTES = 1 * 1024 * 1024
        private const val MAX_SIDECAR_LOG_LINE = 500
        private const val PROCESS_STOP_TIMEOUT_SECONDS = 1L
        private const val TOKEN_CACHE_TTL_MS = 10L * 60L * 1000L
        private const val SIDECAR_IDLE_STOP_DELAY_MS = 3_000L
        private const val PAGE_BOUND_IDLE_UNLOAD_DELAY_MS = 15_000L
        private const val PAGE_BOUND_FAILURES_BEFORE_SIDECAR = 3
        private const val MAX_FAILURE_MESSAGE_LENGTH = 200
        private val POT_RESPONSE_JSON = Json { ignoreUnknownKeys = true }
    }

    private val mutex = Mutex()
    private val pageBoundFailureCooldown = TokenFailureCooldown(elapsedMs)
    private val sidecarFailureCooldown = TokenFailureCooldown(elapsedMs)
    private val bootstrapScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var bootstrap: Deferred<Boolean>? = null
    private val maintenanceScope = maintenanceScope ?: bootstrapScope
    private var pageBoundIdleJob: Job? = null
    private var sidecarIdleJob: Job? = null

    @Volatile
    private var pageBoundFallbackActivated = false

    @Volatile
    private var pageBoundRuntimeUsed = false

    @Volatile
    private var pageBoundDisabledNetwork: PlaybackNetworkState? = null
    private val pageBoundDisabled: Boolean
        get() = pageBoundDisabledNetwork === PlaybackNetworkStateStore.current
    private var pageBoundFailureNetwork: PlaybackNetworkState? = null
    private var pageBoundConsecutiveFailures = 0
    private val fallbackPageBoundRuntime: DesktopPoTokenJavaScriptRuntime?
        get() = pageBoundRuntime?.takeIf { endpoint.managed && !pageBoundDisabled && it.available }
    private val advertisedPageBoundAvailable: Boolean
        get() = pageBoundRuntime?.let { endpoint.managed && !pageBoundDisabled && it.potentiallyAvailable } == true
    private val selectedPageBoundRuntime: DesktopPoTokenJavaScriptRuntime?
        get() =
            pageBoundRuntime?.takeIf {
                endpoint.managed && !pageBoundDisabled && (pageBoundFallbackActivated || (!preferSidecar && it.available))
            }
    private val activePageBoundRuntime: DesktopPoTokenJavaScriptRuntime?
        get() = selectedPageBoundRuntime?.takeIf { it.available }
    private val tokenCacheLock = Any()
    private val pageBoundTokens = linkedMapOf<String, CachedPageBoundToken>()
    private val sidecarTokens = linkedMapOf<String, CachedPageBoundToken>()
    private var cacheVisitorData: String? = null
    private var cacheCookie: String? = null
    private var sidecarCacheVisitorData: String? = null
    private var sidecarCacheCookie: String? = null
    private val endpoint = DesktopPoTokenEndpoint.parse(providerUrl)
    private val attestationClient = pageAttestationHttpClient(client)
    private val sidecarClient =
        HttpClient(client.engine) {
            install(HttpFailureLog) { transportHandledByEngine = sharedHttpTransportHandlesFailures }
            expectSuccess = false
            followRedirects = false
            install(HttpTimeout) {
                requestTimeoutMillis = 5 * 60 * 1_000L
                connectTimeoutMillis = 30_000L
                socketTimeoutMillis = 60_000L
            }
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true })
            }
        }
    override val capabilities: TokenProviderCapabilities
        get() =
            TokenProviderCapabilities(
                providers =
                    endpoint.providerKinds(externalProviderKinds) +
                        if (activePageBoundRuntime != null) {
                            setOf(PoTokenProviderKind.WEBPAGE_ATTESTATION)
                        } else {
                            emptySet()
                        },
                usesWebView = activePageBoundRuntime != null,
            )

    override fun supportsPoTokenKinds(kinds: Set<PoTokenProviderKind>): Boolean =
        kinds.any {
            it in capabilities.providers ||
                (it == PoTokenProviderKind.WEBPAGE_ATTESTATION && advertisedPageBoundAvailable)
        }

    @Volatile
    private var process: Process? = null

    @Volatile
    private var managedBaseUrl: String? = null
    private val usesManagedProcess: Boolean
        get() = endpoint.managed && startManagedServer == null

    private fun activeBaseUrl(): String? = if (usesManagedProcess) managedBaseUrl else endpoint.baseUrl

    private var pageBoundMinter: PageBoundPoTokenMinter? = null
    private var minterVisitorData: String? = null
    private var minterCookie: String? = null
    private var playerRequestToken: String? = null
    private var sidecarPlayerRequestToken: String? = null
    private var sidecarPlayerVisitorData: String? = null
    private var sidecarPlayerCookie: String? = null
    private var sidecarPlayerExpiresAtMs = 0L

    override fun peekCachedPoToken(
        videoId: String,
        visitorData: String,
        cookie: String?,
    ): PoTokenResult? = peekCachedPoToken(videoId, visitorData, cookie, acceptsPageBound = true, acceptsSidecar = true)

    private fun peekCachedPoToken(
        videoId: String,
        visitorData: String,
        cookie: String?,
        acceptsPageBound: Boolean,
        acceptsSidecar: Boolean,
    ): PoTokenResult? =
        synchronized(tokenCacheLock) {
            val now = nowMs()
            if (acceptsPageBound && (activePageBoundRuntime != null || (!acceptsSidecar && pageBoundRuntimeUsed))) {
                if (cacheVisitorData != visitorData || cacheCookie != cookie) return@synchronized null
                pageBoundTokens.entries.removeAll { now >= it.value.expiresAtMs }
                pageBoundTokens[videoId]?.result
            } else {
                if (!acceptsSidecar || sidecarCacheVisitorData != visitorData || sidecarCacheCookie != cookie) return@synchronized null
                sidecarTokens.entries.removeAll { now >= it.value.expiresAtMs }
                sidecarTokens[videoId]?.result
            }
        }

    override suspend fun getPoToken(
        videoId: String,
        visitorData: String,
        cookie: String?,
    ): PoTokenResult? = mintPoToken(videoId, visitorData, cookie, null)

    override suspend fun getPoToken(
        videoId: String,
        visitorData: String,
        cookie: String?,
        acceptedKinds: Set<PoTokenProviderKind>,
    ): PoTokenResult? = mintPoToken(videoId, visitorData, cookie, acceptedKinds)

    private suspend fun mintPoToken(
        videoId: String,
        visitorData: String,
        cookie: String?,
        acceptedKinds: Set<PoTokenProviderKind>?,
    ): PoTokenResult? {
        val acceptsPageBound = acceptedKinds == null || PoTokenProviderKind.WEBPAGE_ATTESTATION in acceptedKinds
        val acceptsSidecar = acceptedKinds == null || endpoint.providerKinds(externalProviderKinds).any { it in acceptedKinds }
        if (acceptedKinds != null) {
            peekCachedPoToken(videoId, visitorData, cookie, acceptsPageBound, acceptsSidecar)?.let { return it }
        }
        // A caller that saw webpage attestation may have picked a client that rejects sidecar tokens.
        val requestedPageBound = acceptedKinds == null && activePageBoundRuntime != null
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                if (requestedPageBound && pageBoundDisabled) return@withLock null
                val startTime =
                    Clock.System
                        .now()
                        .toEpochMilliseconds()
                try {
                    activePageBoundRuntime?.takeIf { acceptsPageBound }?.let { runtime ->
                        return@withLock pageBoundToken(runtime, videoId, visitorData, cookie)
                    }
                    if (!acceptsSidecar) {
                        val onDemandPageBound = fallbackPageBoundRuntime?.takeIf { acceptsPageBound }
                        return@withLock onDemandPageBound?.let { pageBoundToken(it, videoId, visitorData, cookie) }
                    }
                    cachedSidecarToken(videoId, visitorData, cookie)?.let {
                        if (endpoint.managed && process?.isAlive == true && sidecarIdleJob == null) {
                            scheduleSidecarRelease(visitorData, cookie)
                        }
                        return@withLock it
                    }
                    if (sidecarFailureCooldown.isCoolingDown(visitorData, cookie)) {
                        return@withLock activatePageBoundFallback(
                            acceptsPageBound = acceptsPageBound,
                            videoId = videoId,
                            visitorData = visitorData,
                            cookie = cookie,
                            reason = null,
                        )
                    }
                    sidecarIdleJob?.cancel()
                    sidecarIdleJob = null
                    var releaseSidecarOnExit = true
                    try {
                        if (!ensureServerRunning()) {
                            sidecarFailureCooldown.recordFailure(visitorData, cookie)
                            if (pageBoundDisabled) {
                                pageBoundDisabledNetwork = null
                                YtLogger.w(TAG, "PO token sidecar unavailable, using the page-bound WebView again")
                                return@withLock null
                            }
                            releaseSidecarOnExit = false
                            return@withLock activatePageBoundFallback(
                                acceptsPageBound = acceptsPageBound,
                                videoId = videoId,
                                visitorData = visitorData,
                                cookie = cookie,
                                reason = "PO token sidecar unavailable",
                            )
                        }
                        val cachedPlayerToken =
                            sidecarPlayerRequestToken
                                ?.takeIf {
                                    sidecarPlayerVisitorData == visitorData &&
                                        sidecarPlayerCookie == cookie &&
                                        nowMs() < sidecarPlayerExpiresAtMs
                                }?.let { PotResponse(it, visitorData) }
                        val (playerToken, streamingToken) =
                            coroutineScope {
                                val playerRequest = if (cachedPlayerToken == null) async { requestToken(visitorData) } else null
                                val streamingRequest = async { requestToken(videoId) }
                                (cachedPlayerToken ?: checkNotNull(playerRequest).await()) to streamingRequest.await()
                            }
                        if (playerToken.contentBinding != visitorData || streamingToken.contentBinding != videoId) {
                            sidecarFailureCooldown.recordFailure(visitorData, cookie)
                            activatePageBoundFallback(
                                acceptsPageBound = acceptsPageBound,
                                videoId = videoId,
                                visitorData = visitorData,
                                cookie = cookie,
                                reason = "PO token sidecar returned mismatched binding",
                            )?.let {
                                releaseSidecarOnExit = false
                                return@withLock it
                            }
                            return@withLock null
                        }
                        sidecarFailureCooldown.reset()
                        val tokenExpiresAtMs = nowMs() + TOKEN_CACHE_TTL_MS
                        val entryExpiresAtMs =
                            if (cachedPlayerToken == null) {
                                sidecarPlayerRequestToken = playerToken.poToken
                                sidecarPlayerVisitorData = visitorData
                                sidecarPlayerCookie = cookie
                                sidecarPlayerExpiresAtMs = tokenExpiresAtMs
                                tokenExpiresAtMs
                            } else {
                                minOf(tokenExpiresAtMs, sidecarPlayerExpiresAtMs)
                            }
                        YtLogger.d(
                            TAG,
                            "getPoToken provider=sidecar target=visitor+video elapsed=${Clock.System
                                .now()
                                .toEpochMilliseconds() - startTime}ms",
                        )
                        PoTokenResult(
                            playerRequestToken = playerToken.poToken,
                            streamingDataToken = streamingToken.poToken,
                            visitorData = visitorData,
                        ).also { result ->
                            synchronized(tokenCacheLock) {
                                if (sidecarCacheVisitorData != visitorData || sidecarCacheCookie != cookie) {
                                    sidecarTokens.clear()
                                    sidecarCacheVisitorData = visitorData
                                    sidecarCacheCookie = cookie
                                }
                                sidecarTokens[videoId] = CachedPageBoundToken(result, entryExpiresAtMs)
                                while (sidecarTokens.size > 32) sidecarTokens.remove(sidecarTokens.keys.first())
                            }
                        }
                    } finally {
                        if (releaseSidecarOnExit && endpoint.managed && process?.isAlive == true) {
                            scheduleSidecarRelease(visitorData, cookie)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    sidecarFailureCooldown.recordFailure(visitorData, cookie)
                    YtLogger.w(TAG, "getPoToken failed target=visitor+video type=${e::class.simpleName}: ${e.message}")
                    activatePageBoundFallback(
                        acceptsPageBound = acceptsPageBound,
                        videoId = videoId,
                        visitorData = visitorData,
                        cookie = cookie,
                        reason = "PO token sidecar request failed",
                    )
                }
            }
        }
    }

    private suspend fun requestToken(contentBinding: String): PotResponse {
        if (usesManagedProcess && process?.isAlive != true) {
            error("Managed PO token sidecar is not running")
        }
        val baseUrl = activeBaseUrl() ?: error("PO token sidecar endpoint unavailable")
        val response =
            sidecarClient.post("$baseUrl/get_pot") {
                contentType(ContentType.Application.Json)
                setBody(PotRequestBody(contentBinding))
            }
        if (!response.status.isSuccess()) {
            response.bodyAsChannel().cancel(null)
            error("PO token sidecar request failed with HTTP ${response.status.value}")
        }
        return POT_RESPONSE_JSON.decodeFromString(response.bodyAsTextLimited(MAX_SIDECAR_RESPONSE_BYTES))
    }

    override suspend fun prewarm(cookie: String?) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val startTime = System.currentTimeMillis()
                // Start the managed sidecar on demand so idle or tokenless playback never holds a 60+ MB helper process.
                if (activePageBoundRuntime != null || endpoint.managed) return@withLock
                if (sidecarFailureCooldown.isCoolingDown(null, cookie)) return@withLock
                if (!ensureServerRunning()) {
                    sidecarFailureCooldown.recordFailure(null, cookie)
                    return@withLock
                }
                try {
                    requestToken("prewarm")
                    sidecarFailureCooldown.reset()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    sidecarFailureCooldown.recordFailure(null, cookie)
                }
                YtLogger.d(
                    TAG,
                    "PO token sidecar prewarmed elapsed=${System.currentTimeMillis() - startTime}ms",
                )
            }
        }
    }

    override suspend fun close() {
        bootstrapScope.cancel()
        withContext(Dispatchers.IO) {
            mutex.withLock {
                bootstrap?.cancelAndJoin()
                bootstrap = null
                resetPageBoundMinter()
                resetSidecarTokenCache()
                pageBoundFailureCooldown.reset()
                sidecarFailureCooldown.reset()
                pageBoundIdleJob?.cancel()
                pageBoundIdleJob = null
                sidecarIdleJob?.cancel()
                sidecarIdleJob = null
                synchronized(tokenCacheLock) { pageBoundTokens.clear() }
                if (pageBoundRuntimeUsed || pageBoundFallbackActivated || !preferSidecar) {
                    pageBoundRuntime?.reset()
                }
                shutdown()
            }
        }
    }

    override suspend fun invalidateAttestation() {
        mutex.withLock {
            val hadPageBound = pageBoundRuntimeUsed || pageBoundFallbackActivated || !preferSidecar
            pageBoundIdleJob?.cancel()
            pageBoundIdleJob = null
            sidecarIdleJob?.cancel()
            sidecarIdleJob = null
            synchronized(tokenCacheLock) { pageBoundTokens.clear() }
            resetPageBoundMinter()
            resetSidecarTokenCache()
            if (hadPageBound) pageBoundRuntime?.reset()
            stopManagedSidecar()
        }
    }

    private suspend fun activatePageBoundFallback(
        acceptsPageBound: Boolean,
        videoId: String,
        visitorData: String,
        cookie: String?,
        reason: String?,
    ): PoTokenResult? {
        if (!acceptsPageBound || !preferSidecar || pageBoundFallbackActivated) return null
        val fallback = fallbackPageBoundRuntime ?: return null
        sidecarIdleJob?.cancel()
        sidecarIdleJob = null
        stopManagedSidecar()
        pageBoundFallbackActivated = true
        if (reason != null) YtLogger.w(TAG, "$reason, falling back to the page-bound WebView")
        return pageBoundToken(fallback, videoId, visitorData, cookie)
    }

    /** Caller must hold mutex; minting failure resets the WebView and returns null. */
    private suspend fun pageBoundToken(
        runtime: DesktopPoTokenJavaScriptRuntime,
        videoId: String,
        visitorData: String,
        cookie: String?,
    ): PoTokenResult? {
        synchronized(tokenCacheLock) {
            if (cacheVisitorData != visitorData || cacheCookie != cookie) {
                pageBoundTokens.clear()
                cacheVisitorData = visitorData
                cacheCookie = cookie
            }
        }
        cachedPageBoundToken(videoId)?.let { return it }
        val network = PlaybackNetworkStateStore.current
        // A reconnect can restore the same fingerprint, so compare snapshot identity.
        if (network !== pageBoundFailureNetwork) {
            pageBoundFailureNetwork = network
            pageBoundConsecutiveFailures = 0
            pageBoundFailureCooldown.reset()
        }
        if (!runtime.available || pageBoundFailureCooldown.isCoolingDown(visitorData, cookie)) return null
        pageBoundRuntimeUsed = true
        pageBoundIdleJob?.cancel()
        return try {
            try {
                val minter = getOrCreatePageBoundMinter(runtime, visitorData, cookie, videoId)
                mintPageBoundToken(minter, videoId, visitorData).also {
                    pageBoundFailureCooldown.reset()
                    pageBoundConsecutiveFailures = 0
                    YtLogger.d(TAG, "getPoToken provider=WEBPAGE_ATTESTATION target=visitor+video")
                }
            } finally {
                schedulePageBoundRelease(runtime, visitorData)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            pageBoundIdleJob?.cancel()
            resetPageBoundMinter()
            runtime.reset()
            // Minter and WebView runtime messages name the failed step; they carry no cookie or token.
            val reason =
                e.message
                    ?.takeIf { e is IllegalStateException || e is PoTokenException }
                    ?.let { ": ${it.take(MAX_FAILURE_MESSAGE_LENGTH)}" }
                    .orEmpty()
            YtLogger.w(TAG, "page-bound PO token minter failed type=${e::class.simpleName}$reason")
            if (network === PlaybackNetworkStateStore.current) {
                pageBoundFailureCooldown.recordFailure(visitorData, cookie)
                recordPageBoundFailure(network)
            }
            null
        }
    }

    private fun recordPageBoundFailure(network: PlaybackNetworkState) {
        if (++pageBoundConsecutiveFailures < PAGE_BOUND_FAILURES_BEFORE_SIDECAR) return
        pageBoundConsecutiveFailures = 0
        pageBoundDisabledNetwork = network
        YtLogger.w(
            TAG,
            "page-bound PO token minter failed $PAGE_BOUND_FAILURES_BEFORE_SIDECAR times in a row, " +
                "using the PO token sidecar until the network changes",
        )
    }

    private data class CachedPageBoundToken(
        val result: PoTokenResult,
        val expiresAtMs: Long,
    )

    private fun cachedPageBoundToken(videoId: String): PoTokenResult? =
        synchronized(tokenCacheLock) {
            pageBoundTokens.entries.removeAll { nowMs() >= it.value.expiresAtMs }
            pageBoundTokens[videoId]?.result
        }

    private fun cachedSidecarToken(
        videoId: String,
        visitorData: String,
        cookie: String?,
    ): PoTokenResult? =
        synchronized(tokenCacheLock) {
            if (sidecarCacheVisitorData != visitorData || sidecarCacheCookie != cookie) return@synchronized null
            sidecarTokens.entries.removeAll { nowMs() >= it.value.expiresAtMs }
            sidecarTokens[videoId]?.result
        }

    private suspend fun mintPageBoundToken(
        minter: PageBoundPoTokenMinter,
        videoId: String,
        visitorData: String,
    ): PoTokenResult {
        val playerToken = playerRequestToken ?: minter.generate(visitorData).also { playerRequestToken = it }
        val result = PoTokenResult(playerToken, minter.generate(videoId), visitorData)
        synchronized(tokenCacheLock) {
            pageBoundTokens[videoId] = CachedPageBoundToken(result, minter.expiresAtMs)
            while (pageBoundTokens.size > 32) pageBoundTokens.remove(pageBoundTokens.keys.first())
        }
        return result
    }

    private fun schedulePageBoundRelease(
        runtime: DesktopPoTokenJavaScriptRuntime,
        visitorData: String,
    ) {
        pageBoundIdleJob =
            maintenanceScope.launch {
                delay(1_000)
                mutex.withLock {
                    val minter = pageBoundMinter?.takeIf { nowMs() < it.expiresAtMs }
                    if (minter != null) {
                        for (videoId in upcomingVideoIds().distinct().take(2)) {
                            if (cachedPageBoundToken(videoId) != null) continue
                            try {
                                withTimeoutOrNull(1_000) { mintPageBoundToken(minter, videoId, visitorData) }
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                                break
                            }
                        }
                    }
                }
                delay(PAGE_BOUND_IDLE_UNLOAD_DELAY_MS)
                mutex.withLock {
                    if (pageBoundIdleJob !== coroutineContext[Job]) return@withLock
                    resetPageBoundMinter()
                    runtime.reset()
                    pageBoundIdleJob = null
                }
            }
    }

    private fun scheduleSidecarRelease(
        visitorData: String?,
        cookie: String?,
    ) {
        if (!endpoint.managed) return
        sidecarIdleJob?.cancel()
        sidecarIdleJob =
            maintenanceScope.launch {
                if (visitorData != null) {
                    delay(1_000)
                    val shouldKeepWaiting =
                        mutex.withLock {
                            if (sidecarIdleJob !== coroutineContext[Job] || process?.isAlive != true) return@withLock false
                            val playerToken =
                                sidecarPlayerRequestToken
                                    ?.takeIf {
                                        sidecarPlayerVisitorData == visitorData &&
                                            sidecarPlayerCookie == cookie &&
                                            nowMs() < sidecarPlayerExpiresAtMs
                                    }
                                    ?: return@withLock true
                            val playerExpiresAtMs = sidecarPlayerExpiresAtMs
                            for (videoId in upcomingVideoIds().distinct().take(2)) {
                                if (cachedSidecarToken(videoId, visitorData, cookie) != null) continue
                                try {
                                    val streamingToken = withTimeoutOrNull(1_000) { requestToken(videoId) } ?: break
                                    if (streamingToken.contentBinding != videoId) break
                                    val entryExpiresAtMs = minOf(nowMs() + TOKEN_CACHE_TTL_MS, playerExpiresAtMs)
                                    val result =
                                        PoTokenResult(
                                            playerRequestToken = playerToken,
                                            streamingDataToken = streamingToken.poToken,
                                            visitorData = visitorData,
                                        )
                                    synchronized(tokenCacheLock) {
                                        if (sidecarCacheVisitorData != visitorData || sidecarCacheCookie != cookie) break
                                        sidecarTokens[videoId] = CachedPageBoundToken(result, entryExpiresAtMs)
                                        while (sidecarTokens.size > 32) sidecarTokens.remove(sidecarTokens.keys.first())
                                    }
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                    break
                                }
                            }
                            true
                        }
                    if (!shouldKeepWaiting) return@launch
                }
                delay(SIDECAR_IDLE_STOP_DELAY_MS)
                mutex.withLock {
                    if (sidecarIdleJob !== coroutineContext[Job]) return@withLock
                    stopManagedSidecar()
                    sidecarIdleJob = null
                }
            }
    }

    private fun stopManagedSidecar() {
        process?.let(::stopProcess)
        process = null
        managedBaseUrl = null
        if (bootstrap?.isCompleted == true) bootstrap = null
    }

    private suspend fun getOrCreatePageBoundMinter(
        runtime: DesktopPoTokenJavaScriptRuntime,
        visitorData: String,
        cookie: String?,
        videoId: String,
    ): PageBoundPoTokenMinter {
        pageBoundMinter
            ?.takeIf { !it.isExpired && nowMs() < it.expiresAtMs && minterVisitorData == visitorData && minterCookie == cookie }
            ?.let { return it }
        resetPageBoundMinter()
        return PageBoundPoTokenMinter
            .create(attestationClient, runtime, visitorData, cookie, videoId, PAGE_BOUND_PO_TOKEN_USER_AGENT)
            .also {
                pageBoundMinter = it
                minterVisitorData = visitorData
                minterCookie = cookie
            }
    }

    private fun resetPageBoundMinter() {
        pageBoundMinter = null
        minterVisitorData = null
        minterCookie = null
        playerRequestToken = null
    }

    private fun resetSidecarTokenCache() {
        sidecarPlayerRequestToken = null
        sidecarPlayerVisitorData = null
        sidecarPlayerCookie = null
        sidecarPlayerExpiresAtMs = 0L
        synchronized(tokenCacheLock) {
            sidecarTokens.clear()
            sidecarCacheVisitorData = null
            sidecarCacheCookie = null
        }
    }

    private suspend fun ensureServerRunning(): Boolean {
        if (isServerRunning()) return true
        if (!endpoint.managed) {
            YtLogger.w(TAG, "Configured external PO token provider is unavailable")
            return false
        }
        // A token timeout must not restart the roughly 51 MB initial sidecar download.
        // Only reuse an in-flight bootstrap; a completed result is stale once isServerRunning() returned false.
        val task =
            bootstrap?.takeIf { it.isActive } ?: bootstrapScope
                .async {
                    YtLogger.d(TAG, "PO token sidecar not running, attempting start")
                    val started = (startManagedServer ?: ::startServer)()
                    if (started && endpoint.managed) {
                        // Ensure an orphaned sidecar still stops if the requesting coroutine cancels before awaiting.
                        maintenanceScope.launch {
                            mutex.withLock {
                                if (bootstrap?.isCompleted == true) bootstrap = null
                                if (sidecarIdleJob == null && process?.isAlive == true) {
                                    scheduleSidecarRelease(visitorData = null, cookie = null)
                                }
                            }
                        }
                    }
                    started
                }.also { bootstrap = it }
        return try {
            task.await()
        } finally {
            if (task.isCompleted && bootstrap === task) bootstrap = null
        }
    }

    private suspend fun isServerRunning(): Boolean {
        if (usesManagedProcess && process?.isAlive != true) return false
        val baseUrl = activeBaseUrl() ?: return false
        return try {
            sidecarClient.prepareGet("$baseUrl/ping").execute { response ->
                response.bodyAsChannel().cancel(null)
                response.status.isSuccess() && (!usesManagedProcess || process?.isAlive == true)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun startServer(): Boolean {
        val architecture = System.getProperty("os.arch").lowercase()
        val isArm64 = architecture.contains("aarch64") || architecture.contains("arm64")
        val isX64 = architecture.contains("amd64") || architecture.contains("x86_64") || architecture == "x64"
        val binarySpec =
            when {
                OsUtil.isWindows && isX64 -> {
                    BinarySpec(
                        resourceRelativePath = "windows/bgutil-ytdlp-pot-provider-rs.exe",
                        assetName = "bgutil-pot-windows-x86_64.exe",
                        assetSha256 = "25d6b05c79176aa792454c3d1727922ca47e56cf11cb1e866615d751819b14a0",
                        binaryFileName = "bgutil-ytdlp-pot-provider-rs.exe",
                    )
                }

                OsUtil.isMac && isArm64 -> {
                    BinarySpec(
                        resourceRelativePath = "macos/bgutil-ytdlp-pot-provider-rs",
                        assetName = "bgutil-pot-macos-aarch64",
                        assetSha256 = "34b83baf0a557fecaa6d67a8177e53e169c2ccf987182883a4bae289a7176883",
                        binaryFileName = "bgutil-ytdlp-pot-provider-rs",
                    )
                }

                OsUtil.isMac && isX64 -> {
                    BinarySpec(
                        resourceRelativePath = "macos/bgutil-ytdlp-pot-provider-rs",
                        assetName = "bgutil-pot-macos-x86_64",
                        assetSha256 = "0391175fa938c7fabbb8b40a40bd43182ef75af97e1dd3fab56eb23b4ac3e113",
                        binaryFileName = "bgutil-ytdlp-pot-provider-rs",
                    )
                }

                OsUtil.isLinux && isArm64 -> {
                    BinarySpec(
                        resourceRelativePath = "linux/bgutil-ytdlp-pot-provider-rs",
                        assetName = "bgutil-pot-linux-aarch64",
                        assetSha256 = "4f4a1f681dba45e695e1c14d314517da180a1fd374afd09d634fd80ef6d0284b",
                        binaryFileName = "bgutil-ytdlp-pot-provider-rs",
                    )
                }

                OsUtil.isLinux && isX64 -> {
                    BinarySpec(
                        resourceRelativePath = "linux/bgutil-ytdlp-pot-provider-rs",
                        assetName = "bgutil-pot-linux-x86_64",
                        assetSha256 = "e7c264a574fa2705b6e5dc62283a8a4e80130f27b9d7e9df44e6b09aa6151a87",
                        binaryFileName = "bgutil-ytdlp-pot-provider-rs",
                    )
                }

                else -> {
                    null
                }
            }
        if (binarySpec == null) {
            YtLogger.w(TAG, "PO token sidecar is unavailable for os=${OsUtil.name} architecture=$architecture")
            return false
        }

        val path =
            bundledSidecarPath(binarySpec)
                ?: cachedSidecarPath(binarySpec)
        if (path == null) {
            YtLogger.w(TAG, "Bundled PO token sidecar is unavailable or not executable")
            return false
        }

        var launchedProcess: Process? = null
        try {
            val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
            val pb =
                ProcessBuilder(
                    path,
                    "server",
                    "--host",
                    "127.0.0.1",
                    "--port",
                    port.toString(),
                ).redirectErrorStream(true)
            val p = pb.start()
            launchedProcess = p
            process = p
            managedBaseUrl = "http://127.0.0.1:$port"
            forwardSidecarOutput(p)
            val deadlineMs = 5_000L
            val pollIntervalMs = 100L
            val startMs = System.currentTimeMillis()
            var started = false
            while (System.currentTimeMillis() - startMs < deadlineMs) {
                Thread.sleep(pollIntervalMs)
                if (!p.isAlive) break
                if (isServerRunning() && p.isAlive) {
                    started = true
                    break
                }
            }
            if (started) {
                YtLogger.d(TAG, "PO token sidecar started")
                return true
            } else {
                stopProcess(p)
                process = null
                managedBaseUrl = null
            }
        } catch (e: CancellationException) {
            launchedProcess?.let(::stopProcess)
            process = null
            managedBaseUrl = null
            throw e
        } catch (e: Exception) {
            launchedProcess?.let(::stopProcess)
            process = null
            managedBaseUrl = null
            if (e is InterruptedException) Thread.currentThread().interrupt()
            YtLogger.w(TAG, "Failed to start bundled PO token sidecar type=${e::class.simpleName}")
            return false
        }
        YtLogger.w(TAG, "Bundled PO token sidecar exited before it could accept connections")
        return false
    }

    /** Drains the sidecar's combined output into the redacted playback log; an unread pipe would also block it. */
    private fun forwardSidecarOutput(process: Process) {
        Thread {
            runCatching {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.filter(String::isNotBlank).forEach { YtLogger.d(TAG, "sidecar: ${it.take(MAX_SIDECAR_LOG_LINE)}") }
                }
            }
        }.apply {
            name = "po-token-sidecar-output"
            isDaemon = true
            start()
        }
    }

    /** Rejects bundled placeholders without ELF, Mach-O or PE magic so sidecar download can proceed. */
    private fun bundledSidecarPath(spec: BinarySpec): String? {
        val resourcesDir = System.getProperty("compose.application.resources.dir")
        val candidates =
            if (resourcesDir != null) {
                val dir = File(resourcesDir)
                listOf(
                    File(dir, spec.resourceRelativePath),
                    File(dir, spec.binaryFileName),
                )
            } else {
                listOf(
                    File("desktopApp/src/desktopMain/resources", spec.resourceRelativePath),
                    File("shared/src/desktopMain/resources", spec.resourceRelativePath),
                )
            }
        val candidate = candidates.firstOrNull { isLikelyNativeBinary(it) } ?: return null
        if (!candidate.canExecute()) {
            candidate.setExecutable(true)
            if (!candidate.canExecute()) return null
        }
        return candidate.absolutePath
    }

    private fun isLikelyNativeBinary(file: File): Boolean {
        if (!file.isFile || file.length() < 4) return false
        return runCatching {
            file.inputStream().use { input ->
                val header = ByteArray(4)
                if (input.read(header) != 4) return false
                if (
                    header[0] == 0x7F.toByte() &&
                    header[1] == 'E'.code.toByte() &&
                    header[2] == 'L'.code.toByte() &&
                    header[3] == 'F'.code.toByte()
                ) {
                    return true
                }
                if (
                    header[0] == 0xCF.toByte() &&
                    header[1] == 0xFA.toByte() &&
                    header[2] == 0xED.toByte() &&
                    header[3] == 0xFE.toByte()
                ) {
                    return true
                }
                if (
                    header[0] == 0xFE.toByte() &&
                    header[1] == 0xED.toByte() &&
                    header[2] == 0xFA.toByte() &&
                    header[3] == 0xCE.toByte()
                ) {
                    return true
                }
                if (header[0] == 'M'.code.toByte() && header[1] == 'Z'.code.toByte()) return true
                false
            }
        }.getOrDefault(false)
    }

    /** Downloads the upstream sidecar into $XDG_CACHE_HOME/metrolist/bgutil-pot-provider when absent. */
    private suspend fun cachedSidecarPath(spec: BinarySpec): String? {
        val cacheRoot = File(XdgUtils.getXdgCacheHome(), "metrolist/bgutil-pot-provider")
        val target = File(cacheRoot, spec.binaryFileName)
        if (isLikelyNativeBinary(target)) {
            if (sha256(target) == spec.assetSha256) {
                if (target.canExecute()) return target.absolutePath
                if (target.setExecutable(true) && target.canExecute()) return target.absolutePath
            } else {
                YtLogger.w(TAG, "Cached PO token sidecar failed its pinned SHA-256 check")
            }
        }

        val download = File(cacheRoot, "${spec.assetName}.download")
        return try {
            cacheRoot.mkdirs()
            download.delete()
            downloadAsset(spec.assetName, download)
            check(sha256(download) == spec.assetSha256) { "Downloaded PO token sidecar failed its SHA-256 check" }
            check(isLikelyNativeBinary(download)) { "Downloaded PO token sidecar is not a native executable" }
            moveReplacing(download.toPath(), target.toPath())
            if (!target.setExecutable(true) || !target.canExecute()) {
                YtLogger.w(TAG, "Downloaded PO token sidecar is not executable")
                null
            } else {
                target.absolutePath
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Download checks name the failed step (HTTP status, size, SHA-256); they carry no path or URL.
            val reason =
                e.message
                    ?.takeIf { e is IllegalStateException }
                    ?.let { ": ${it.take(MAX_FAILURE_MESSAGE_LENGTH)}" }
                    .orEmpty()
            YtLogger.w(TAG, "Bootstrap of PO token sidecar failed type=${e::class.simpleName}$reason")
            null
        } finally {
            download.delete()
        }
    }

    private suspend fun downloadAsset(
        assetName: String,
        destination: File,
    ) {
        val url =
            "https://github.com/$POT_PROVIDER_REPOSITORY/releases/download/$POT_PROVIDER_VERSION/$assetName"
        YtLogger.d(TAG, "Downloading pinned PO token sidecar asset=$assetName version=$POT_PROVIDER_VERSION")
        client.prepareGet(url).execute { response ->
            check(response.status.isSuccess()) { "PO token sidecar download returned HTTP ${response.status.value}" }
            val expectedLength = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
            check(expectedLength == null || expectedLength in 1..MAX_SIDECAR_DOWNLOAD_BYTES) {
                "PO token sidecar download exceeded its size limit"
            }
            var downloadedLength = 0L
            val channel = response.bodyAsChannel()
            val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
            FileOutputStream(destination).use { output ->
                while (true) {
                    val count = channel.readAvailable(buffer, 0, buffer.size)
                    if (count == -1) break
                    if (count == 0) continue
                    check(downloadedLength <= MAX_SIDECAR_DOWNLOAD_BYTES - count) {
                        "PO token sidecar download exceeded its size limit"
                    }
                    output.write(buffer, 0, count)
                    downloadedLength += count
                }
            }
            check(downloadedLength > 0L) { "PO token sidecar download was empty" }
            check(expectedLength == null || downloadedLength == expectedLength) {
                "PO token sidecar download was incomplete"
            }
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count == -1) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }

    private data class BinarySpec(
        val resourceRelativePath: String,
        val assetName: String,
        val assetSha256: String,
        val binaryFileName: String,
    )

    fun shutdown() {
        bootstrapScope.cancel()
        stopManagedSidecar()
        val _ = runCatching { attestationClient.close() }
        val _ = runCatching { sidecarClient.close() }
        val _ = runCatching { client.close() }
    }

    private fun stopProcess(activeProcess: Process) {
        activeProcess.destroyForcibly()
        val stopped =
            runCatching {
                activeProcess.waitFor(PROCESS_STOP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            }.getOrDefault(false)
        if (!stopped && activeProcess.isAlive) YtLogger.w(TAG, "PO token sidecar did not stop within the cleanup timeout")
    }
}

internal data class DesktopPoTokenEndpoint(
    val baseUrl: String,
    val host: String,
    val port: Int,
    val managed: Boolean,
) {
    companion object {
        private const val DEFAULT_URL = "http://127.0.0.1:4416"

        fun parse(configuredUrl: String?): DesktopPoTokenEndpoint {
            val managed = configuredUrl.isNullOrBlank()
            val url = Url(if (managed) DEFAULT_URL else configuredUrl.trim())
            require(url.protocol == URLProtocol.HTTP) { "PO token provider must use loopback HTTP" }
            require(url.host == "127.0.0.1" || url.host == "::1") { "PO token provider must use a loopback address" }
            require(
                (url.encodedPath.isEmpty() || url.encodedPath == "/") &&
                    url.parameters.isEmpty() &&
                    url.fragment.isEmpty() &&
                    url.user == null &&
                    url.password == null,
            ) {
                "PO token provider URL must not contain user info, a path, query, or fragment"
            }
            return DesktopPoTokenEndpoint(
                baseUrl = url.toString().trimEnd('/'),
                host = url.host,
                port = url.port,
                managed = managed,
            )
        }
    }
}

private fun configuredProviderUrl(): String? =
    System
        .getProperty("innerTubePoTokenProviderUrl")
        ?.takeIf(String::isNotBlank)
        ?: System.getenv("INNERTUBE_PO_TOKEN_PROVIDER_URL")?.takeIf(String::isNotBlank)

private fun configuredExternalProviderKinds(): Set<PoTokenProviderKind> {
    val configured =
        System
            .getProperty("innerTubePoTokenProviderCapabilities")
            ?.takeIf(String::isNotBlank)
            ?: System.getenv("INNERTUBE_PO_TOKEN_PROVIDER_CAPABILITIES")?.takeIf(String::isNotBlank)
            ?: return setOf(PoTokenProviderKind.WEB_BOTGUARD)
    val supported = setOf(PoTokenProviderKind.WEB_BOTGUARD, PoTokenProviderKind.WEBPAGE_ATTESTATION)
    return configured
        .split(',')
        .map { value ->
            val kind = PoTokenProviderKind.valueOf(value.trim().uppercase())
            require(kind in supported) { "Unsupported desktop PO token provider capability: $kind" }
            kind
        }.toSet()
        .also { require(it.isNotEmpty()) { "At least one desktop PO token provider capability is required" } }
}

internal fun DesktopPoTokenEndpoint.providerKinds(externalProviderKinds: Set<PoTokenProviderKind>): Set<PoTokenProviderKind> {
    if (managed) return setOf(PoTokenProviderKind.WEB_BOTGUARD)
    require(externalProviderKinds.isNotEmpty()) { "At least one external PO token provider capability is required" }
    require(
        externalProviderKinds.all {
            it == PoTokenProviderKind.WEB_BOTGUARD || it == PoTokenProviderKind.WEBPAGE_ATTESTATION
        },
    ) { "Desktop external PO token providers may declare only Web capabilities" }
    return externalProviderKinds
}

private fun createTokenHttpClient(): HttpClient =
    HttpClient(sharedHttpEngine) {
        install(HttpFailureLog) { transportHandledByEngine = sharedHttpTransportHandlesFailures }
        install(HttpTimeout) {
            requestTimeoutMillis = 5 * 60 * 1_000L
            connectTimeoutMillis = 30_000L
            socketTimeoutMillis = 60_000L
        }
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true })
        }
    }
