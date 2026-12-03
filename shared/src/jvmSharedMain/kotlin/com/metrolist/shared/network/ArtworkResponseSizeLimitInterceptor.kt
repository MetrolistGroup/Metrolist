package com.metrolist.shared.network

import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import java.io.IOException

private const val MAX_REMOTE_ARTWORK_BYTES = 12L * 1024 * 1024

object ArtworkResponseSizeLimitInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val url = request.url
        if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()) {
            throw IOException("Remote artwork URL is not trusted")
        }
        val response = chain.proceed(request)
        val body = response.body
        if (body.contentLength() > MAX_REMOTE_ARTWORK_BYTES) {
            response.close()
            throw IOException("Remote artwork exceeds the response size limit")
        }

        var bytesRead = 0L
        val limitedSource =
            object : ForwardingSource(body.source()) {
                override fun read(
                    sink: Buffer,
                    byteCount: Long,
                ): Long {
                    val read = super.read(sink, minOf(byteCount, MAX_REMOTE_ARTWORK_BYTES + 1 - bytesRead))
                    if (read > 0L) bytesRead += read
                    if (bytesRead > MAX_REMOTE_ARTWORK_BYTES) {
                        response.close()
                        throw IOException("Remote artwork exceeds the response size limit")
                    }
                    return read
                }
            }.buffer()
        return response
            .newBuilder()
            .body(limitedSource.asResponseBody(body.contentType(), body.contentLength()))
            .build()
    }
}
