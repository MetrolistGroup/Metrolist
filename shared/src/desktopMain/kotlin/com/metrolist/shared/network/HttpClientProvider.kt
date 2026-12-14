package com.metrolist.shared.network

import okhttp3.OkHttpClient
import javax.net.ssl.X509TrustManager

internal actual fun apiOkHttpClient(): OkHttpClient = sharedOkHttpClient

internal actual fun platformTrustManager(): X509TrustManager? = WindowsTrustStore.trustManager
