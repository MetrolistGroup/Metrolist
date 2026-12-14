package com.metrolist.shared.network

import com.metrolist.shared.utils.OsUtil
import okhttp3.Authenticator
import okhttp3.OkHttpClient
import javax.net.ssl.X509TrustManager

internal actual fun apiOkHttpClient(): OkHttpClient = sharedOkHttpClient

internal actual fun platformTrustManager(): X509TrustManager? = WindowsTrustStore.trustManager

internal actual fun systemProxyAuthenticator(): Authenticator = if (OsUtil.isWindows) WindowsProxyAuthenticator else Authenticator.NONE
