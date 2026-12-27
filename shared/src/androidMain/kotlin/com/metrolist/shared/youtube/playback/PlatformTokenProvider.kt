package com.metrolist.shared.youtube.playback

import com.metrolist.innertubex.extraction.PoTokenResult
import com.metrolist.innertubex.extraction.TokenProvider
import com.metrolist.innertubex.extraction.potoken.WebViewTokenProvider
import com.metrolist.innertubex.extraction.strategy.PoTokenProviderKind
import com.metrolist.shared.network.OfflineModeException
import com.metrolist.shared.network.endWhenOfflineModeBlocks
import com.metrolist.shared.youtube.logging.MetrolistInnerTubeLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

@Suppress("FunctionName")
actual fun PlatformTokenProvider(): TokenProvider =
    OfflineModeTokenProvider(
        WebViewTokenProvider(AndroidContextProvider.applicationContext, MetrolistInnerTubeLogger, MetrolistPoTokenService::class.java),
    )

/** The token WebView runs in another process and loads pages itself, so offline mode has to stop it here. */
private class OfflineModeTokenProvider(
    private val delegate: TokenProvider,
) : TokenProvider by delegate {
    private val waitingRequests = AtomicInteger()

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            // Closes an idle page. A waiting request closes it itself once it has ended.
            PlaybackNetworkStateStore.blocked.collect { blocked ->
                if (blocked && waitingRequests.get() == 0) delegate.invalidateAttestation()
            }
        }
    }

    override suspend fun getPoToken(
        videoId: String,
        visitorData: String,
        cookie: String?,
    ): PoTokenResult? =
        delegate.peekCachedPoToken(videoId, visitorData, cookie)
            ?: untilOfflineModeBlocks { delegate.getPoToken(videoId, visitorData, cookie) }

    override suspend fun getPoToken(
        videoId: String,
        visitorData: String,
        cookie: String?,
        acceptedKinds: Set<PoTokenProviderKind>,
    ): PoTokenResult? =
        if (PlaybackNetworkStateStore.blocked.value) {
            delegate.peekCachedPoToken(videoId, visitorData, cookie)
        } else {
            untilOfflineModeBlocks { delegate.getPoToken(videoId, visitorData, cookie, acceptedKinds) }
        }

    /** Closing the page makes a waiting request start over, so the request has to end first. */
    private suspend fun untilOfflineModeBlocks(request: suspend () -> PoTokenResult?): PoTokenResult? =
        try {
            waitingRequests.incrementAndGet()
            endWhenOfflineModeBlocks { request() }
        } catch (_: OfflineModeException) {
            null
        } finally {
            waitingRequests.decrementAndGet()
            if (PlaybackNetworkStateStore.blocked.value) delegate.invalidateAttestation()
        }

    override suspend fun prewarm(cookie: String?) {
        if (!PlaybackNetworkStateStore.blocked.value) delegate.prewarm(cookie)
    }
}
