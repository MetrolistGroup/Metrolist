package com.metrolist.shared.network

import okhttp3.Authenticator
import okhttp3.Cache
import okhttp3.OkHttpClient
import java.io.File
import javax.net.ssl.X509TrustManager

internal actual fun apiOkHttpClient(): OkHttpClient =
    sharedOkHttpClient
        .newBuilder()
        .cache(Cache(File(System.getProperty("java.io.tmpdir"), "http_cache"), 50L * 1024L * 1024L))
        .build()

internal actual fun platformTrustManager(): X509TrustManager? = null

internal actual fun systemProxyAuthenticator(): Authenticator = Authenticator.NONE
