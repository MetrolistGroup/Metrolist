package com.metrolist.desktop.utils

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path

internal class DesktopStartup {
    val firstFrame = CompletableDeferred<Unit>()
    val windowShown = CompletableDeferred<Unit>()
    val appFrame = CompletableDeferred<Unit>()

    @Volatile
    var initialized = false
        private set

    private val traceEnabled = System.getenv("METROLIST_STARTUP_TRACE") == "1"

    suspend fun initialize(initialize: suspend () -> Unit) {
        currentCoroutineContext().ensureActive()
        withContext(Dispatchers.IO + NonCancellable) {
            initialize()
            // Shutdown must clean up even if the window closes before IO returns to Main.
            initialized = true
        }
        currentCoroutineContext().ensureActive()
        trace("backend")
    }

    fun frameDrawn(backendReady: Boolean) {
        val firstFrameDrawn = firstFrame.complete(Unit)
        if (firstFrameDrawn) {
            System.getenv("METROLIST_WAYLAND_STARTUP_MARKER")?.let { marker ->
                runCatching { Files.deleteIfExists(Path.of(marker)) }
                    .onFailure { System.err.println("[Startup] Could not clear Wayland startup marker: ${it.message}") }
            }
        }
        if (backendReady && appFrame.complete(Unit)) trace("app-frame")
        if (!backendReady && firstFrameDrawn) trace("shell-frame")
    }

    fun trace(stage: String) {
        if (traceEnabled) {
            println(
                "[Startup] stage=$stage pid=${ProcessHandle.current().pid()} uptimeMs=${ManagementFactory.getRuntimeMXBean().uptime}",
            )
        }
    }
}
