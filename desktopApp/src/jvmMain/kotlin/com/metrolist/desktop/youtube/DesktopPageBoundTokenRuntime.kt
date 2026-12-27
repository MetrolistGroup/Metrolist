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
import com.metrolist.desktop.utils.isLinuxWebKitInstalled
import com.metrolist.desktop.utils.prepareDesktopWebViewDataDirectory
import com.metrolist.desktop.web.DesktopWebView
import com.metrolist.desktop.web.DesktopWebViewAvailability
import com.metrolist.innertubex.extraction.potoken.PAGE_BOUND_PO_TOKEN_ORIGIN_URL
import com.metrolist.innertubex.extraction.potoken.PAGE_BOUND_PO_TOKEN_SCRIPT
import com.metrolist.shared.network.endWhenOfflineModeBlocks
import com.metrolist.shared.utils.OsUtil
import com.metrolist.shared.youtube.playback.DesktopPoTokenJavaScriptRuntime
import com.metrolist.shared.youtube.playback.PAGE_BOUND_PO_TOKEN_USER_AGENT
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import io.github.kdroidfilter.webview.web.WebContent
import io.github.kdroidfilter.webview.web.WebViewState
import io.github.kdroidfilter.webview.web.rememberWebViewNavigator
import io.github.kdroidfilter.webview.wry.WebViewException
import io.github.kdroidfilter.webview.wry.WryWebViewPanel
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

internal const val BLANK_PAGE_URL = "about:blank"

internal interface TokenWebView {
    fun isReady(): Boolean

    fun navigate(url: String)

    fun hasLoaded(url: String): Boolean

    fun evaluateJavaScript(
        script: String,
        callback: (String) -> Unit,
    )
}

private class PanelTokenWebView(
    private val panel: WryWebViewPanel,
) : TokenWebView {
    override fun isReady() = panel.isReady()

    override fun navigate(url: String) = panel.loadUrl(url)

    override fun hasLoaded(url: String) = !panel.isLoading() && panel.getCurrentUrl() == url

    override fun evaluateJavaScript(
        script: String,
        callback: (String) -> Unit,
    ) = panel.evaluateJavaScript(script, callback)
}

class DesktopPageBoundTokenRuntime(
    isPlatformAvailable: (() -> Boolean)? = null,
    private val isHostAvailable: () -> Boolean = { true },
) : DesktopPoTokenJavaScriptRuntime {
    private val mutex = Mutex()
    private val generation = AtomicLong()
    private val pending = ConcurrentHashMap<Long, CancellableContinuation<String>>()

    internal val hostRequested = MutableStateFlow(false)
    internal val windowsEventPumpActive = MutableStateFlow(false)
    private var windowsPumpLeaseCount = 0
    private val webView = MutableStateFlow<Result<TokenWebView>?>(null)
    private val customPlatformCheck = isPlatformAvailable != null
    private val platformAvailableDelegate = lazy { isPlatformAvailable?.invoke() ?: (!OsUtil.isLinux || isLinuxWebKitAvailable()) }
    private val platformAvailable by platformAvailableDelegate
    private val platformInstalled by lazy { !OsUtil.isLinux || isLinuxWebKitInstalled() }
    private val reaper = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var requested = false

    // Written on the main thread. Each reset starts a new generation, so the next request loads a fresh document.
    @Volatile
    override var pageGeneration = 0L
        private set

    // Main thread only.
    private var loadedPage: LoadedPage? = null

    override val available: Boolean
        get() = webView.value?.isFailure != true && platformAvailable && isHostAvailable()

    override val potentiallyAvailable: Boolean
        get() =
            if (customPlatformCheck || platformAvailableDelegate.isInitialized()) {
                available
            } else {
                webView.value?.isFailure != true && platformInstalled && isHostAvailable()
            }

    internal fun failInitialization(error: Throwable) {
        webView.value = Result.failure(error)
        failPending(error)
    }

    internal fun attach(view: TokenWebView) {
        if (available) webView.value = Result.success(view)
    }

    internal fun detach(view: TokenWebView) {
        if (webView.value?.getOrNull() !== view) return
        webView.value = null
        failPending(IllegalStateException("Desktop page-bound WebView detached"))
    }

    override suspend fun evaluate(script: String): String =
        mutex.withLock {
            check(available) { "Desktop page-bound WebView is unavailable" }
            requested = true
            hostRequested.value = true
            acquireWindowsPump()
            try {
                withTimeoutOrNull(EVALUATION_TIMEOUT_MS.milliseconds) {
                    // The page uses its own network code, so a request that is open when the block starts ends here.
                    evaluateOnPage(script)
                } ?: throw IllegalStateException("Desktop page-bound WebView did not become ready or respond")
            } finally {
                releaseWindowsPump()
            }
        }

    private suspend fun evaluateOnPage(script: String): String =
        endWhenOfflineModeBlocks {
            withContext(Dispatchers.Main) {
                val view = webView.filterNotNull().first().getOrThrow()
                loadPage(view)
                suspendCancellableCoroutine { continuation ->
                    val requestId = generation.incrementAndGet()
                    pending[requestId] = continuation
                    continuation.invokeOnCancellation { pending.remove(requestId) }
                    try {
                        view.evaluateJavaScript(script) { result ->
                            pending.remove(requestId)?.resume(normalizeJavaScriptResult(result))
                        }
                    } catch (error: Exception) {
                        pending.remove(requestId)?.resumeWithException(error)
                    }
                }
            }
        }

    /**
     * Drives the native view directly. A window hidden to the tray renders no frames, so Compose never recomposes
     * the host and a page change made through Compose state would not load until the window is shown again.
     */
    private suspend fun loadPage(view: TokenWebView) {
        val page = LoadedPage(view, pageGeneration)
        if (loadedPage == page) return
        val url = "$PAGE_BOUND_PO_TOKEN_ORIGIN_URL?metrolistSession=$pageGeneration"
        while (!view.isReady()) awaitPagePoll(view)
        view.navigateTokenPage(url)
        // wry exposes page loads only through polling, as its Compose wrapper does.
        while (!view.hasLoaded(url)) awaitPagePoll(view)
        loadedPage = page
    }

    private fun TokenWebView.navigateTokenPage(url: String) {
        try {
            navigate(url)
        } catch (error: WebViewException.WryException) {
            if (!OsUtil.isWindows) throw error
            failInitialization(error)
            DesktopWebViewAvailability.shared.reportCreationFailure(error)
            // Reset has no caller waiting for a page. An active evaluation must stop before polling.
            if (url != BLANK_PAGE_URL) throw error
        }
    }

    /** Fails a page load as soon as the view fails or detaches, as pending script callbacks do. */
    private suspend fun awaitPagePoll(view: TokenWebView) {
        delay(PAGE_POLL_INTERVAL_MS)
        val current = webView.value
        current?.exceptionOrNull()?.let { throw it }
        check(current?.getOrNull() === view) { "Desktop page-bound WebView detached" }
    }

    override suspend fun reset() {
        var navigatedBlank = false
        withContext(NonCancellable + Dispatchers.Main) {
            mutex.withLock {
                requested = false
                pageGeneration++
                loadedPage = null
                val readyView = webView.value?.getOrNull()?.takeIf { it.isReady() }
                if (readyView != null) {
                    readyView.navigateTokenPage(BLANK_PAGE_URL)
                    navigatedBlank = true
                }
                failPending(IllegalStateException("Desktop page-bound WebView reset"))
            }
        }
        if (OsUtil.isWindows && navigatedBlank) {
            reaper.launch {
                acquireWindowsPump()
                try {
                    delay(WINDOWS_RESET_PUMP_MS)
                } finally {
                    releaseWindowsPump()
                }
            }
        }
        if (OsUtil.isLinux) {
            reaper.launch {
                delay(NETWORK_PROCESS_REAP_DELAY_MS)
                if (!requested) reapIdleWebKitNetworkProcess()
            }
        }
    }

    @Synchronized
    private fun acquireWindowsPump() {
        windowsPumpLeaseCount++
        windowsEventPumpActive.value = true
    }

    @Synchronized
    private fun releaseWindowsPump() {
        windowsPumpLeaseCount = (windowsPumpLeaseCount - 1).coerceAtLeast(0)
        if (windowsPumpLeaseCount == 0) {
            windowsEventPumpActive.value = false
        }
    }

    private fun failPending(error: Throwable) {
        pending.values.forEach { continuation ->
            if (continuation.isActive) continuation.resumeWithException(error)
        }
        pending.clear()
    }

    private data class LoadedPage(
        val view: TokenWebView,
        val generation: Long,
    )

    private companion object {
        // Inside the extractor's 18-second token deadline, so a stuck page fails here and gets reset.
        const val EVALUATION_TIMEOUT_MS = 10_000L
        const val NETWORK_PROCESS_REAP_DELAY_MS = 3_000L
        const val WINDOWS_RESET_PUMP_MS = 1_000L
        const val PAGE_POLL_INTERVAL_MS = 50L
    }
}

@Composable
fun DesktopPageBoundTokenHost(runtime: DesktopPageBoundTokenRuntime) {
    val creationFailure by DesktopWebViewAvailability.shared.creationFailure.collectAsState()
    LaunchedEffect(runtime, creationFailure) {
        creationFailure?.let(runtime::failInitialization)
    }
    val hostRequested by runtime.hostRequested.collectAsState()
    LaunchedEffect(runtime) {
        // The page keeps its own connections, which the app's network guards cannot end.
        PlaybackNetworkStateStore.blocked.collect { blocked -> if (blocked && runtime.hostRequested.value) runtime.reset() }
    }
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
    if (OsUtil.isWindows) {
        LaunchedEffect(runtime) {
            runtime.runWindowsTokenWebView(webViewDataDirectory.getOrThrow())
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
                webSettings.desktopWebSettings.initScript = PAGE_BOUND_PO_TOKEN_SCRIPT
            }
        }
    val panel = state.webView?.nativeWebView
    DisposableEffect(runtime, panel) {
        val view = panel?.let(::PanelTokenWebView)
        view?.let(runtime::attach)
        onDispose { view?.let(runtime::detach) }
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
