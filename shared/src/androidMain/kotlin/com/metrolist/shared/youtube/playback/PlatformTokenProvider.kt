package com.metrolist.shared.youtube.playback

import com.metrolist.innertubex.extraction.PoTokenResult
import com.metrolist.innertubex.extraction.TokenProvider
import com.metrolist.innertubex.extraction.potoken.WebViewTokenProvider
import com.metrolist.innertubex.extraction.strategy.PoTokenProviderKind
import com.metrolist.shared.youtube.logging.MetrolistInnerTubeLogger

@Suppress("FunctionName")
actual fun PlatformTokenProvider(): TokenProvider =
    OfflineModeTokenProvider(
        WebViewTokenProvider(AndroidContextProvider.applicationContext, MetrolistInnerTubeLogger, MetrolistPoTokenService::class.java),
    )

/** The token WebView runs in another process and loads pages itself, so offline mode has to stop it here. */
private class OfflineModeTokenProvider(
    private val delegate: TokenProvider,
) : TokenProvider by delegate {
    override suspend fun getPoToken(
        videoId: String,
        visitorData: String,
        cookie: String?,
    ): PoTokenResult? =
        if (PlaybackNetworkStateStore.blocked.value) {
            delegate.peekCachedPoToken(videoId, visitorData, cookie)
        } else {
            delegate.getPoToken(videoId, visitorData, cookie)
        }

    override suspend fun getPoToken(
        videoId: String,
        visitorData: String,
        cookie: String?,
        acceptedKinds: Set<PoTokenProviderKind>,
    ): PoTokenResult? =
        if (PlaybackNetworkStateStore.blocked.value) {
            delegate.peekCachedPoToken(videoId, visitorData, cookie)
        } else {
            delegate.getPoToken(videoId, visitorData, cookie, acceptedKinds)
        }

    override suspend fun prewarm(cookie: String?) {
        if (!PlaybackNetworkStateStore.blocked.value) delegate.prewarm(cookie)
    }
}
