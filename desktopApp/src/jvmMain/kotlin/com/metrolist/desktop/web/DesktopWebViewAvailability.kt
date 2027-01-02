package com.metrolist.desktop.web

import com.metrolist.desktop.utils.AppLogger
import io.github.kdroidfilter.webview.wry.WebViewException
import io.github.kdroidfilter.webview.wry.WryWebViewPanel
import io.github.kdroidfilter.webview.wry.uniffiEnsureInitialized
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class DesktopWebViewAvailability {
    private val failure = MutableStateFlow<Exception?>(null)
    val creationFailure = failure.asStateFlow()

    fun loadWry(): Result<Unit> {
        failure.value?.let { return Result.failure(it) }
        return try {
            // Load the bindings before WryWebViewPanel's static initializer runs inside Compose.
            uniffiEnsureInitialized()
            Result.success(Unit)
        } catch (error: LinkageError) {
            if (error !is UnsatisfiedLinkError && error !is ExceptionInInitializerError && error !is NoClassDefFoundError) throw error
            // Token minting recovers from exceptions, so never pass a linkage error to a waiting request.
            val exception = IllegalStateException("Could not load the Wry browser library", error)
            reportCreationFailure(exception)
            Result.failure(exception)
        }
    }

    fun dispatchEvent(dispatch: () -> Unit) {
        try {
            dispatch()
        } catch (error: Exception) {
            // Wry creates the native browser on a Swing timer, outside the Compose call.
            if (error !is WebViewException ||
                error.stackTrace.none { it.className == WryWebViewPanel::class.java.name && it.methodName == "createIfNeeded" }
            ) {
                throw error
            }
            reportCreationFailure(error)
        }
    }

    fun reportCreationFailure(error: Exception) {
        if (failure.compareAndSet(null, error)) {
            AppLogger.warning("WebView", "Native browser unavailable", error)
        }
    }

    companion object {
        val shared = DesktopWebViewAvailability()
    }
}
