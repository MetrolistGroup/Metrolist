package com.metrolist.shared.youtube.playback

import com.metrolist.innertubex.extraction.PoTokenResult
import com.metrolist.innertubex.extraction.TokenProvider
import com.metrolist.innertubex.extraction.TokenProviderCapabilities
import com.metrolist.innertubex.extraction.potoken.PageBoundPoTokenMinter
import com.metrolist.innertubex.extraction.potoken.PoTokenException
import com.metrolist.innertubex.extraction.strategy.PoTokenProviderKind
import com.metrolist.shared.network.sharedHttpEngine
import com.metrolist.shared.youtube.logging.YtLogger
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Mints PO tokens in the hidden WebView of [runtime]. Without a runtime it has no tokens to offer. */
class DesktopTokenProvider(
    private val runtime: DesktopPoTokenJavaScriptRuntime? = null,
    private val upcomingVideoIds: () -> List<String> = { emptyList() },
) : TokenProvider {
    private companion object {
        const val TAG = "DesktopTokenProvider"
        const val IDLE_UNLOAD_DELAY_MS = 15_000L
        const val FAILURES_BEFORE_PAUSE = 3
        const val MAX_CACHED_TOKENS = 32
        const val MAX_FAILURE_MESSAGE_LENGTH = 200
    }

    private val client = HttpClient(sharedHttpEngine)
    private val attestationClient = pageAttestationHttpClient(client)
    private val mutex = Mutex()
    private val failureCooldown = TokenFailureCooldown()
    private val maintenanceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var idleJob: Job? = null

    @Volatile
    private var runtimeUsed = false

    @Volatile
    private var pausedNetwork: PlaybackNetworkState? = null
    private var failureNetwork: PlaybackNetworkState? = null
    private var consecutiveFailures = 0

    // Does not load the browser libraries. Playback that needs no token should not pay for them.
    private val activeRuntime: DesktopPoTokenJavaScriptRuntime?
        get() = runtime?.takeIf { pausedNetwork !== PlaybackNetworkStateStore.current && it.potentiallyAvailable }

    private val tokenCacheLock = Any()
    private val cachedTokens = linkedMapOf<String, CachedToken>()
    private var cacheVisitorData: String? = null
    private var cacheCookie: String? = null

    private var minter: PageBoundPoTokenMinter? = null
    private var minterVisitorData: String? = null
    private var minterCookie: String? = null
    private var playerRequestToken: String? = null

    override val capabilities: TokenProviderCapabilities
        get() {
            val available = activeRuntime != null
            return TokenProviderCapabilities(
                providers = if (available) setOf(PoTokenProviderKind.WEBPAGE_ATTESTATION) else emptySet(),
                usesWebView = available,
            )
        }

    override fun peekCachedPoToken(
        videoId: String,
        visitorData: String,
        cookie: String?,
    ): PoTokenResult? =
        synchronized(tokenCacheLock) {
            if (cacheVisitorData == visitorData && cacheCookie == cookie) cachedToken(videoId) else null
        }

    override suspend fun getPoToken(
        videoId: String,
        visitorData: String,
        cookie: String?,
    ): PoTokenResult? {
        peekCachedPoToken(videoId, visitorData, cookie)?.let { return it }
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                // Loading the browser libraries can block, so it stays off the caller's thread.
                activeRuntime
                    ?.takeIf {
                        it.available && !PlaybackNetworkStateStore.blocked.value
                    }?.let { mintForPlayback(it, videoId, visitorData, cookie) }
            }
        }
    }

    // Overridden because the default refuses a cached token while minting is paused.
    override suspend fun getPoToken(
        videoId: String,
        visitorData: String,
        cookie: String?,
        acceptedKinds: Set<PoTokenProviderKind>,
    ): PoTokenResult? = if (PoTokenProviderKind.WEBPAGE_ATTESTATION in acceptedKinds) getPoToken(videoId, visitorData, cookie) else null

    override suspend fun close() {
        maintenanceScope.cancel()
        withContext(Dispatchers.IO) {
            mutex.withLock {
                resetAttestation()
                failureCooldown.reset()
                attestationClient.close()
                client.close()
            }
        }
    }

    override suspend fun invalidateAttestation() {
        mutex.withLock { resetAttestation() }
    }

    /** Caller must hold mutex. */
    private suspend fun resetAttestation() {
        idleJob?.cancel()
        idleJob = null
        synchronized(tokenCacheLock) { cachedTokens.clear() }
        resetMinter()
        if (runtimeUsed) runtime?.reset()
    }

    /** Caller must hold mutex; minting failure resets the WebView and returns null. */
    private suspend fun mintForPlayback(
        runtime: DesktopPoTokenJavaScriptRuntime,
        videoId: String,
        visitorData: String,
        cookie: String?,
    ): PoTokenResult? {
        synchronized(tokenCacheLock) {
            if (cacheVisitorData != visitorData || cacheCookie != cookie) {
                cachedTokens.clear()
                cacheVisitorData = visitorData
                cacheCookie = cookie
            }
        }
        cachedToken(videoId)?.let { return it }
        val network = PlaybackNetworkStateStore.current
        // A reconnect can restore the same fingerprint, so compare snapshot identity.
        if (network !== failureNetwork) {
            failureNetwork = network
            consecutiveFailures = 0
            failureCooldown.reset()
        }
        if (!runtime.available || failureCooldown.isCoolingDown(visitorData, cookie)) return null
        runtimeUsed = true
        idleJob?.cancel()
        return try {
            try {
                val minter = getOrCreateMinter(runtime, visitorData, cookie, videoId)
                mintToken(minter, videoId, visitorData).also {
                    failureCooldown.reset()
                    consecutiveFailures = 0
                    YtLogger.d(TAG, "getPoToken provider=WEBPAGE_ATTESTATION target=visitor+video")
                }
            } finally {
                scheduleIdleRelease(runtime, visitorData)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            idleJob?.cancel()
            resetMinter()
            runtime.reset()
            // Minter and WebView runtime messages name the failed step; they carry no cookie or token.
            val reason =
                e.message
                    ?.takeIf { e is IllegalStateException || e is PoTokenException }
                    ?.let { ": ${it.take(MAX_FAILURE_MESSAGE_LENGTH)}" }
                    .orEmpty()
            YtLogger.w(TAG, "page-bound PO token minter failed type=${e::class.simpleName}$reason")
            if (network === PlaybackNetworkStateStore.current) {
                failureCooldown.recordFailure(visitorData, cookie)
                recordFailure(network)
            }
            null
        }
    }

    private fun recordFailure(network: PlaybackNetworkState) {
        if (++consecutiveFailures < FAILURES_BEFORE_PAUSE) return
        consecutiveFailures = 0
        pausedNetwork = network
        YtLogger.w(
            TAG,
            "page-bound PO token minter failed $FAILURES_BEFORE_PAUSE times in a row, " +
                "minting no PO tokens until the network changes",
        )
    }

    private data class CachedToken(
        val result: PoTokenResult,
        val expiresAtMs: Long,
    )

    private fun cachedToken(videoId: String): PoTokenResult? =
        synchronized(tokenCacheLock) {
            val now = System.currentTimeMillis()
            cachedTokens.values.removeAll { now >= it.expiresAtMs }
            cachedTokens[videoId]?.result
        }

    private suspend fun mintToken(
        minter: PageBoundPoTokenMinter,
        videoId: String,
        visitorData: String,
    ): PoTokenResult {
        val playerToken = playerRequestToken ?: minter.generate(visitorData).also { playerRequestToken = it }
        val result = PoTokenResult(playerToken, minter.generate(videoId), visitorData)
        synchronized(tokenCacheLock) {
            cachedTokens[videoId] = CachedToken(result, minter.expiresAtMs)
            while (cachedTokens.size > MAX_CACHED_TOKENS) cachedTokens.remove(cachedTokens.keys.first())
        }
        return result
    }

    private fun scheduleIdleRelease(
        runtime: DesktopPoTokenJavaScriptRuntime,
        visitorData: String,
    ) {
        idleJob =
            maintenanceScope.launch {
                delay(1_000)
                mutex.withLock {
                    val minter = minter?.takeIf { System.currentTimeMillis() < it.expiresAtMs }
                    if (minter != null) {
                        for (videoId in upcomingVideoIds().distinct().take(2)) {
                            if (cachedToken(videoId) != null) continue
                            try {
                                withTimeoutOrNull(1_000) { mintToken(minter, videoId, visitorData) }
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                                break
                            }
                        }
                    }
                }
                delay(IDLE_UNLOAD_DELAY_MS)
                mutex.withLock {
                    if (idleJob !== coroutineContext[Job]) return@withLock
                    resetMinter()
                    runtime.reset()
                    idleJob = null
                }
            }
    }

    private suspend fun getOrCreateMinter(
        runtime: DesktopPoTokenJavaScriptRuntime,
        visitorData: String,
        cookie: String?,
        videoId: String,
    ): PageBoundPoTokenMinter {
        minter
            ?.takeIf {
                !it.isExpired &&
                    System.currentTimeMillis() < it.expiresAtMs &&
                    minterVisitorData == visitorData &&
                    minterCookie == cookie
            }?.let { return it }
        resetMinter()
        return PageBoundPoTokenMinter
            .create(attestationClient, runtime, visitorData, cookie, videoId, PAGE_BOUND_PO_TOKEN_USER_AGENT)
            .also {
                minter = it
                minterVisitorData = visitorData
                minterCookie = cookie
            }
    }

    private fun resetMinter() {
        minter = null
        minterVisitorData = null
        minterCookie = null
        playerRequestToken = null
    }
}
