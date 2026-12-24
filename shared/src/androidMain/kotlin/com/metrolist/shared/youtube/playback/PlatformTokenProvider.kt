package com.metrolist.shared.youtube.playback

import com.metrolist.innertubex.extraction.TokenProvider
import com.metrolist.innertubex.extraction.potoken.WebViewTokenProvider
import com.metrolist.shared.youtube.logging.MetrolistInnerTubeLogger

@Suppress("FunctionName")
actual fun PlatformTokenProvider(): TokenProvider =
    WebViewTokenProvider(AndroidContextProvider.applicationContext, MetrolistInnerTubeLogger, MetrolistPoTokenService::class.java)
