package com.metrolist.shared.network

import com.metrolist.shared.youtube.playback.ExtractionHttpCooldown
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.compression.ContentEncoding
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.serialization.json.Json
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlin.time.Duration.Companion.seconds

actual val sharedHttpTransportHandlesFailures = true

actual fun Throwable.isHttpTransportException(): Boolean = this is IOException

val sharedOkHttpClient: OkHttpClient by lazy {
    OkHttpClient
        .Builder()
        .connectionPool(ConnectionPool(10, 5, TimeUnit.MINUTES))
        .apply {
            platformTrustManager()?.let { trustManager ->
                val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustManager), null) }
                sslSocketFactory(context.socketFactory, trustManager)
            }
        }.proxyAuthenticator(systemProxyAuthenticator())
        .refuseInOfflineMode()
        .eventListenerFactory {
            object : OfflineModeCallTracker() {
                override fun callFailed(
                    call: Call,
                    ioe: IOException,
                ) {
                    super.callFailed(call, ioe)
                    if (!shouldLogHttpCallFailure(call.isCanceled(), ioe)) return
                    PlaybackEventLog.error(
                        PlaybackEventKind.NETWORK,
                        "HttpClient",
                        "HTTP call failed for ${call.request().url.host}",
                        ioe,
                    )
                }
            }
        }.build()
}

internal fun shouldLogHttpCallFailure(
    callWasCanceled: Boolean,
    error: IOException,
): Boolean =
    error !is OfflineModeException &&
        (
            !callWasCanceled ||
                error is SocketTimeoutException ||
                (error is InterruptedIOException && error.message == "timeout")
        )

/** Refuses new calls to the internet while offline mode blocks it. Pair it with [OfflineModeCallTracker] to end open ones. */
fun OkHttpClient.Builder.refuseInOfflineMode(): OkHttpClient.Builder {
    val guard =
        Interceptor { chain ->
            ensureAllowedByOfflineMode(chain.request().url.host)
            chain.proceed(chain.request())
        }
    // The second one also checks where a local service redirects to.
    return addInterceptor(guard).addNetworkInterceptor(guard)
}

/** Tracks calls until their body closes, which OkHttp's dispatcher does not, so [cancelCallsInOfflineMode] can end them. */
open class OfflineModeCallTracker : EventListener() {
    override fun callStart(call: Call) {
        openCalls += call
    }

    override fun callEnd(call: Call) {
        openCalls -= call
    }

    override fun callFailed(
        call: Call,
        ioe: IOException,
    ) {
        openCalls -= call
    }

    internal companion object {
        val openCalls: MutableSet<Call> = ConcurrentHashMap.newKeySet()
    }
}

/** Ends the calls that are open when offline mode starts blocking. Runs for the life of the app. */
suspend fun cancelCallsInOfflineMode() {
    PlaybackNetworkStateStore.blocked.collectLatest { blocked ->
        if (blocked) {
            OfflineModeCallTracker.openCalls
                .filterNot { isLocalNetworkHost(it.request().url.host) }
                .forEach(Call::cancel)
            // A cancelled call returns its connection to the pool a moment later, and idle ones answer server pings.
            delay(1.seconds)
            sharedOkHttpClient.connectionPool.evictAll()
        }
    }
}

internal expect fun apiOkHttpClient(): OkHttpClient

/** Trust for HTTPS clients when the platform's certificate store adds roots the JDK lacks; null keeps the JDK default. */
internal expect fun platformTrustManager(): X509TrustManager?

/** Answers 407 challenges from the system proxy with the signed-in OS user, where the platform supports it. */
internal expect fun systemProxyAuthenticator(): Authenticator

/** Share the Ktor engine; closing a client-owned engine would shut down the shared OkHttp dispatcher. */
val sharedHttpEngine: HttpClientEngine by lazy {
    OkHttp.create { preconfigured = apiOkHttpClient() }
}

actual fun createHttpClient(): HttpClient =
    HttpClient(sharedHttpEngine) {
        install(HttpFailureLog) { transportHandledByEngine = true }
        install(ExtractionHttpCooldown)
        install(ContentNegotiation) {
            json(
                Json {
                    ignoreUnknownKeys = true
                    explicitNulls = false
                },
            )
        }
        install(WebSockets)
        install(ContentEncoding) {
            gzip(0.9F)
            deflate(0.8F)
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 30_000
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 30_000
        }
        expectSuccess = false
    }
