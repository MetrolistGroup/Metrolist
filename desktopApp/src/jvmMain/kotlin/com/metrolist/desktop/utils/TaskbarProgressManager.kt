/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.utils

import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.awt.ComposeWindow
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.desktop.window.windowsTaskbarExecutor
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.OsUtil
import dev.nucleusframework.core.runtime.NucleusApp
import dev.nucleusframework.core.runtime.tools.LinuxDesktopFileDetector
import dev.nucleusframework.taskbarprogress.TaskbarProgress
import dev.nucleusframework.taskbarprogress.TaskbarProgress.State
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.awt.Window
import kotlin.coroutines.resume

@OptIn(ExperimentalCoroutinesApi::class)
internal object TaskbarProgressManager {
    private data class ProgressUpdate(
        val state: State,
        val percent: Int = 0,
    )

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val refreshTrigger = MutableStateFlow(0L)
    private var observerJob: Job? = null
    private var lastApplied: ProgressUpdate? = null
    private var lastRefreshSeq = 0L
    private var windowsHwnd = 0L
    private var initialized = false
    private val supportsPausedState = OsUtil.isWindows || OsUtil.isMac

    fun initialize(window: Window?) {
        if (observerJob != null) return
        if (OsUtil.isLinux) {
            TaskbarProgress.linuxDesktopFilename =
                System
                    .getenv("FLATPAK_ID")
                    ?.trim()
                    ?.takeIf(String::isNotEmpty)
                    ?.let { "$it.desktop" }
                    ?: LinuxDesktopFileDetector.desktopFilename
                    ?: "${NucleusApp.linuxDesktopEntryId}.desktop"
        } else if (OsUtil.isWindows) {
            windowsHwnd = (window as? ComposeWindow)?.takeIf { it.isDisplayable }?.windowHandle ?: 0L
            if (windowsHwnd == 0L) return
        }
        if (!runCatching { TaskbarProgress.isAvailable() }.getOrDefault(false)) return

        initialized = true
        lastApplied = null
        lastRefreshSeq = refreshTrigger.value
        observerJob =
            scope.launch(Dispatchers.Main) {
                snapshotFlow { Settings.shared.showTaskbarProgress }
                    .distinctUntilChanged()
                    .flatMapLatest { enabled ->
                        if (!enabled) {
                            flowOf(ProgressUpdate(State.NO_PROGRESS) to refreshTrigger.value)
                        } else {
                            combine(
                                snapshotFlow {
                                    Triple(PlayerState.currentTrack, PlayerState.isPlaying, PlayerState.isPlaybackLoading)
                                },
                                PlayerState.playbackPosition.map { it / 1000L * 1000L }.distinctUntilChanged(),
                                PlayerState.playbackDuration,
                                refreshTrigger,
                            ) { (track, isPlaying, isLoading), posMs, durMs, refreshSeq ->
                                computeUpdate(
                                    hasTrack = track != null,
                                    isPlaying = isPlaying,
                                    isLoading = isLoading,
                                    positionMs = posMs,
                                    durationMs = durMs.takeIf { it > 0L } ?: ((track?.duration ?: 0L) * 1000L),
                                ) to refreshSeq
                            }
                        }
                    }.collect { (update, refreshSeq) ->
                        val forced = refreshSeq != lastRefreshSeq
                        if (!forced && update == lastApplied) {
                            return@collect
                        }
                        val stateChanged = forced || lastApplied?.state != update.state
                        if (applyUpdate(windowsHwnd, update, stateChanged)) {
                            lastApplied = update
                            lastRefreshSeq = refreshSeq
                        }
                    }
            }
    }

    fun refresh() {
        refreshTrigger.value += 1L
    }

    suspend fun shutdown() {
        observerJob?.cancelAndJoin()
        observerJob = null
        val hwnd = windowsHwnd
        windowsHwnd = 0L
        val wasInitialized = initialized
        initialized = false
        lastApplied = null
        if (!wasInitialized) return

        applyUpdate(hwnd, ProgressUpdate(State.NO_PROGRESS), stateChanged = true)
    }

    private suspend fun applyUpdate(
        hwnd: Long,
        update: ProgressUpdate,
        stateChanged: Boolean,
    ): Boolean =
        if (OsUtil.isWindows) {
            applyOnWindowsExecutor(hwnd, update, stateChanged)
        } else {
            withContext(Dispatchers.IO) {
                applyNative(0L, update, stateChanged).also {
                    if (OsUtil.isMac && update.state == State.NO_PROGRESS) MacDockIcon.restore()
                }
            }
        }

    private suspend fun applyOnWindowsExecutor(
        hwnd: Long,
        update: ProgressUpdate,
        stateChanged: Boolean,
    ): Boolean =
        if (hwnd == 0L) {
            false
        } else {
            suspendCancellableCoroutine { continuation ->
                try {
                    windowsTaskbarExecutor.execute {
                        val applied =
                            if (continuation.isActive) {
                                applyNative(hwnd, update, stateChanged)
                            } else {
                                false
                            }
                        if (continuation.isActive) {
                            continuation.resume(applied)
                        }
                    }
                } catch (e: Exception) {
                    AppLogger.warning("TaskbarProgress", "Failed to schedule taskbar update", e)
                    if (continuation.isActive) {
                        continuation.resume(false)
                    }
                }
            }
        }

    private fun applyNative(
        hwnd: Long,
        update: ProgressUpdate,
        stateChanged: Boolean,
    ): Boolean =
        runCatching {
            when (update.state) {
                State.NORMAL -> {
                    (!stateChanged || !supportsPausedState || TaskbarProgress.setStateForHwnd(hwnd, update.state)) &&
                        TaskbarProgress.setProgressForHwnd(hwnd, update.percent / 100.0)
                }

                State.PAUSED -> {
                    TaskbarProgress.setProgressForHwnd(hwnd, update.percent / 100.0) &&
                        TaskbarProgress.setStateForHwnd(hwnd, update.state)
                }

                else -> {
                    TaskbarProgress.setStateForHwnd(hwnd, update.state)
                }
            }
        }.onFailure {
            AppLogger.warning("TaskbarProgress", "Failed to update taskbar progress", it)
        }.getOrDefault(false)

    private fun computeUpdate(
        hasTrack: Boolean,
        isPlaying: Boolean,
        isLoading: Boolean,
        positionMs: Long,
        durationMs: Long,
    ): ProgressUpdate {
        if (!hasTrack) return ProgressUpdate(State.NO_PROGRESS)
        if (durationMs <= 0L) {
            return ProgressUpdate(if (isLoading && OsUtil.isWindows) State.INDETERMINATE else State.NO_PROGRESS)
        }
        val percent = ((positionMs.coerceIn(0L, durationMs) * 100L) / durationMs).toInt().coerceIn(0, 100)
        return when {
            isPlaying -> ProgressUpdate(State.NORMAL, percent)
            OsUtil.isWindows || OsUtil.isMac -> ProgressUpdate(State.PAUSED, percent)
            else -> ProgressUpdate(State.NO_PROGRESS)
        }
    }
}
