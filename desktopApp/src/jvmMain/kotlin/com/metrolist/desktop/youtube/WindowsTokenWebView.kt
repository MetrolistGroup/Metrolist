package com.metrolist.desktop.youtube

import com.metrolist.desktop.utils.AppLogger
import com.metrolist.desktop.web.DesktopWebViewAvailability
import com.metrolist.innertubex.extraction.potoken.PAGE_BOUND_PO_TOKEN_SCRIPT
import com.metrolist.shared.youtube.playback.PAGE_BOUND_PO_TOKEN_USER_AGENT
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinUser
import io.github.kdroidfilter.webview.wry.JavaScriptCallback
import io.github.kdroidfilter.webview.wry.Rgba
import io.github.kdroidfilter.webview.wry.WebViewException
import io.github.kdroidfilter.webview.wry.createWebview
import io.github.kdroidfilter.webview.wry.destroyWebview
import io.github.kdroidfilter.webview.wry.evaluateJavascript
import io.github.kdroidfilter.webview.wry.getUrl
import io.github.kdroidfilter.webview.wry.isLoading
import io.github.kdroidfilter.webview.wry.loadUrl
import io.github.kdroidfilter.webview.wry.pumpWindowsEvents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal suspend fun DesktopPageBoundTokenRuntime.runWindowsTokenWebView(dataDirectory: String) =
    withContext(Dispatchers.Main) {
        DesktopWebViewAvailability.shared.loadWry().onFailure {
            failInitialization(it)
            return@withContext
        }
        // An AWT parent links the toolkit and WebView2 input queues and can deadlock IME candidate positioning.
        val user32 = User32.INSTANCE
        val parent = user32.CreateWindowEx(0, "STATIC", null, WinUser.WS_POPUP, 0, 0, 1, 1, null, null, null, null)
        if (parent == null) {
            val error = IllegalStateException("Could not create the hidden WebView2 window: ${Native.getLastError()}")
            AppLogger.warning("WebView", "Playback browser failed", error)
            failInitialization(error)
            return@withContext
        }
        var view: WindowsTokenWebView? = null
        try {
            view = WindowsTokenWebView(Pointer.nativeValue(parent.pointer).toULong(), dataDirectory)
            attach(view)
            // Pump WebView2 messages only while an evaluation or blank-page unload is active, not continuously when idle.
            windowsEventPumpActive.collectLatest { active ->
                if (!active) return@collectLatest
                while (isActive) {
                    pumpWindowsEvents()
                    delay(16)
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (view == null && error is WebViewException) {
                DesktopWebViewAvailability.shared.reportCreationFailure(error)
            } else {
                AppLogger.warning("WebView", "Playback browser failed", error)
            }
            failInitialization(error)
        } finally {
            try {
                view?.let {
                    detach(it)
                    it.close()
                }
            } catch (error: WebViewException) {
                AppLogger.warning("WebView", "Could not close the playback browser", error)
            } finally {
                user32.DestroyWindow(parent)
            }
        }
    }

private class WindowsTokenWebView(
    parent: ULong,
    dataDirectory: String,
) : TokenWebView {
    private val id =
        createWebview(
            parentHandle = parent,
            width = 1,
            height = 1,
            url = BLANK_PAGE_URL,
            userAgent = PAGE_BOUND_PO_TOKEN_USER_AGENT,
            dataDirectory = dataDirectory,
            zoom = false,
            transparent = false,
            backgroundColor = Rgba(0u, 0u, 0u, 255u),
            initScript = PAGE_BOUND_PO_TOKEN_SCRIPT,
            clipboard = false,
            devTools = false,
            navigationGestures = false,
            incognito = true,
            autoplay = false,
            focused = false,
            navHandler = null,
        )

    override fun isReady() = true

    override fun navigate(url: String) = loadUrl(id, url)

    override fun hasLoaded(url: String) = !isLoading(id) && getUrl(id) == url

    override fun evaluateJavaScript(
        script: String,
        callback: (String) -> Unit,
    ) {
        evaluateJavascript(
            id,
            script,
            object : JavaScriptCallback {
                override fun onResult(result: String) = callback(result)
            },
        )
    }

    fun close() = destroyWebview(id)
}
