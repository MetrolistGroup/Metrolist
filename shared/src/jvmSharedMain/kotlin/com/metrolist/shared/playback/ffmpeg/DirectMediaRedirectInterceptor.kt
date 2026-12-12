package com.metrolist.shared.playback.ffmpeg

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

internal object DirectMediaRedirectInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response = interceptDirectMedia(chain, ::isTrustedDirectMediaEndpoint)
}

/**
 * For resources the resolver produced from an externally hosted podcast format. The publisher CDN
 * cannot be allowlisted by host, so trust degrades to the transport invariants only: HTTPS on 443
 * with no embedded credentials, bounded redirects, and no request headers forwarded cross-host.
 * Only use with `PlaybackResource.allowExternalHost` resources.
 */
internal object ExternalDirectMediaRedirectInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response =
        interceptDirectMedia(chain, ::isExternalDirectMediaEndpoint, stripHeadersCrossHost = true)
}

private fun interceptDirectMedia(
    chain: Interceptor.Chain,
    isTrusted: (HttpUrl) -> Boolean,
    stripHeadersCrossHost: Boolean = false,
): Response {
    var request = chain.request()
    repeat(6) {
        val url = request.url
        if (!isTrusted(url)) {
            throw IOException("Direct media redirect is not a trusted HTTPS endpoint")
        }
        val response = chain.proceed(request)
        if (!response.isRedirect) return response
        val target = response.header("Location")?.let(url::resolve) ?: return response
        response.close()
        val builder = request.newBuilder().url(target)
        if (stripHeadersCrossHost && target.host != url.host) {
            val names = request.headers.names()
            names.forEach { name ->
                if (!name.equals("Range", ignoreCase = true) &&
                    !name.equals("Accept", ignoreCase = true) &&
                    !name.equals("Accept-Encoding", ignoreCase = true)
                ) {
                    builder.removeHeader(name)
                }
            }
        }
        request = builder.build()
    }
    throw IOException("Direct media exceeded the redirect limit")
}

internal fun isTrustedDirectMediaEndpoint(url: HttpUrl): Boolean =
    url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
        (
            url.host == "googlevideo.com" || url.host.endsWith(".googlevideo.com") ||
                url.host == "youtube.com" || url.host.endsWith(".youtube.com")
        ) &&
        url.encodedPath == "/videoplayback"

internal fun isExternalDirectMediaEndpoint(url: HttpUrl): Boolean =
    url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
        url.host.any { it.isLetter() }
