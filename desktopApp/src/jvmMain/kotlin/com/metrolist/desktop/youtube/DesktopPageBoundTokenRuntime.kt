package com.metrolist.desktop.youtube

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metrolist.desktop.utils.isLinuxWebKitAvailable
import com.metrolist.desktop.utils.prepareDesktopWebViewDataDirectory
import com.metrolist.desktop.web.DesktopWebView
import com.metrolist.desktop.web.DesktopWebViewAvailability
import com.metrolist.shared.utils.OsUtil
import com.metrolist.shared.youtube.playback.DesktopPoTokenJavaScriptRuntime
import com.metrolist.shared.youtube.playback.PAGE_BOUND_PO_TOKEN_USER_AGENT
import com.metrolist.shared.youtube.playback.PAGE_BOUND_TOKEN_ORIGIN_URL
import com.metrolist.shared.youtube.playback.PAGE_BOUND_TOKEN_SCRIPT
import io.github.kdroidfilter.webview.web.IWebView
import io.github.kdroidfilter.webview.web.WebContent
import io.github.kdroidfilter.webview.web.WebViewState
import io.github.kdroidfilter.webview.web.rememberWebViewNavigator
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration.Companion.milliseconds

class DesktopPageBoundTokenRuntime(
    isPlatformAvailable: () -> Boolean = { !OsUtil.isLinux || isLinuxWebKitAvailable() },
) : DesktopPoTokenJavaScriptRuntime {
    private val mutex = Mutex()
    private val generation = AtomicLong()
    private val pending = ConcurrentHashMap<Long, CancellableContinuation<String>>()

    internal val hostRequested = MutableStateFlow(false)
    private val webView = MutableStateFlow<Result<IWebView>?>(null)
    private val platformAvailable by lazy(isPlatformAvailable)
    private val reaper = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var requested = false

    // Main thread only. Each reset starts a new session so the next request loads a fresh document.
    private var session = 0L
    private var loadedPage: LoadedPage? = null

    override val available: Boolean
        get() = webView.value?.isFailure != true && platformAvailable

    internal fun failInitialization(error: Throwable) {
        webView.value = Result.failure(error)
        failPending(error)
    }

    internal fun attach(view: IWebView) {
        if (available) webView.value = Result.success(view)
    }

    internal fun detach(view: IWebView) {
        if (webView.value?.getOrNull() !== view) return
        webView.value = null
        failPending(IllegalStateException("Desktop page-bound WebView detached"))
    }

    override suspend fun evaluate(script: String): String =
        mutex.withLock {
            check(available) { "Desktop page-bound WebView is unavailable" }
            requested = true
            hostRequested.value = true
            withTimeoutOrNull(EVALUATION_TIMEOUT_MS.milliseconds) {
                val view = webView.filterNotNull().first().getOrThrow()
                withContext(Dispatchers.Main) {
                    loadPage(view)
                    suspendCancellableCoroutine { continuation ->
                        val requestId = generation.incrementAndGet()
                        pending[requestId] = continuation
                        continuation.invokeOnCancellation { pending.remove(requestId) }
                        view.evaluateJavaScript(script) { result ->
                            pending.remove(requestId)?.resume(normalizeJavaScriptResult(result))
                        }
                    }
                }
            } ?: throw IllegalStateException("Desktop page-bound WebView did not become ready or respond")
        }

    /**
     * Drives the native view directly. A window hidden to the tray renders no frames, so Compose never recomposes
     * the host and a page change made through Compose state would not load until the window is shown again.
     */
    private suspend fun loadPage(view: IWebView) {
        val page = LoadedPage(view, session)
        if (loadedPage == page) return
        val url = "$PAGE_BOUND_TOKEN_ORIGIN_URL?metrolistSession=$session"
        val panel = view.nativeWebView
        while (!panel.isReady()) awaitPagePoll(view)
        view.loadUrl(url)
        // wry exposes page loads only through polling, as its Compose wrapper does.
        while (panel.isLoading() || panel.getCurrentUrl() != url) awaitPagePoll(view)
        loadedPage = page
    }

    /** Fails a page load as soon as the view fails or detaches, as pending script callbacks do. */
    private suspend fun awaitPagePoll(view: IWebView) {
        delay(PAGE_POLL_INTERVAL_MS)
        val current = webView.value
        current?.exceptionOrNull()?.let { throw it }
        check(current?.getOrNull() === view) { "Desktop page-bound WebView detached" }
    }

    override suspend fun reset() {
        withContext(NonCancellable + Dispatchers.Main) {
            mutex.withLock {
                requested = false
                session++
                loadedPage = null
                webView.value
                    ?.getOrNull()
                    ?.takeIf { it.nativeWebView.isReady() }
                    ?.loadUrl(BLANK_PAGE_URL)
                failPending(IllegalStateException("Desktop page-bound WebView reset"))
            }
        }
        if (OsUtil.isLinux) {
            reaper.launch {
                delay(NETWORK_PROCESS_REAP_DELAY_MS)
                if (!requested) reapIdleWebKitNetworkProcess()
            }
        }
    }

    private fun failPending(error: Throwable) {
        pending.values.forEach { continuation ->
            if (continuation.isActive) continuation.resumeWithException(error)
        }
        pending.clear()
    }

    private data class LoadedPage(
        val view: IWebView,
        val session: Long,
    )

    private companion object {
        // Leave room for sidecar fallback inside the extractor's 18-second token deadline.
        const val EVALUATION_TIMEOUT_MS = 10_000L
        const val NETWORK_PROCESS_REAP_DELAY_MS = 3_000L
        const val PAGE_POLL_INTERVAL_MS = 50L
        const val BLANK_PAGE_URL = "about:blank"
    }
}

@Composable
fun DesktopPageBoundTokenHost(runtime: DesktopPageBoundTokenRuntime) {
    val creationFailure by DesktopWebViewAvailability.shared.creationFailure.collectAsState()
    LaunchedEffect(runtime, creationFailure) {
        creationFailure?.let(runtime::failInitialization)
    }
    val hostRequested by runtime.hostRequested.collectAsState()
    if (!hostRequested || creationFailure != null || !runtime.available) return
    // Wry's native WebViews can survive disposal. Reuse one view and unload the attestation page on idle.
    DesktopPageBoundTokenView(runtime)
}

@Composable
private fun DesktopPageBoundTokenView(runtime: DesktopPageBoundTokenRuntime) {
    val webViewDataDirectory = remember { runCatching { prepareDesktopWebViewDataDirectory().absolutePath } }
    if (webViewDataDirectory.isFailure) {
        LaunchedEffect(runtime, webViewDataDirectory) {
            runtime.failInitialization(checkNotNull(webViewDataDirectory.exceptionOrNull()))
        }
        return
    }
    // The runtime loads every page itself, so the state never navigates on its own.
    val state =
        remember {
            WebViewState(WebContent.NavigatorOnly).apply {
                webSettings.customUserAgentString = PAGE_BOUND_PO_TOKEN_USER_AGENT
                webSettings.desktopWebSettings.dataDirectory = webViewDataDirectory.getOrNull()
                webSettings.desktopWebSettings.incognito = true
                webSettings.desktopWebSettings.focused = false
                webSettings.desktopWebSettings.initScript = PAGE_BOUND_TOKEN_SCRIPT
            }
        }
    val webView = state.webView
    DisposableEffect(runtime, webView) {
        webView?.let(runtime::attach)
        onDispose { webView?.let(runtime::detach) }
    }
    Box(Modifier.size(1.dp)) {
        DesktopWebView(
            state = state,
            navigator = rememberWebViewNavigator(),
            modifier = Modifier.fillMaxSize(),
            reportFailure = false,
        )
    }
}

private fun normalizeJavaScriptResult(value: String): String {
    val raw = value.trim()
    if (raw == "null" || raw == "undefined") return ""
    return runCatching { Json.decodeFromString<String>(raw) }.getOrDefault(raw.trim('"'))
}

// WebKitGTK retains its network process after WebViews close; stop it only when no web process remains.
internal fun reapIdleWebKitNetworkProcess(children: List<ProcessHandle> = ProcessHandle.current().children().toList()) {
    fun ProcessHandle.isNamed(name: String) = info().command().orElse("").endsWith("/$name")
    if (children.any { it.isNamed("WebKitWebProcess") }) return
    children.filter { it.isNamed("WebKitNetworkProcess") }.forEach { it.destroy() }
}
