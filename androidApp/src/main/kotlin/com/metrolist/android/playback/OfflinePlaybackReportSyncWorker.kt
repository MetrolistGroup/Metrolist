/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.playback

import android.content.Context
import androidx.compose.runtime.snapshotFlow
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.metrolist.android.App
import com.metrolist.shared.playback.YouTubePlaybackReporter
import com.metrolist.shared.settings.OfflineMode
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * Replays queued offline YouTube Music playback reports in the background once network connectivity
 * returns, even when the playback service is no longer running.
 */
class OfflinePlaybackReportSyncWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        if (!awaitStartup()) return Result.retry()
        if (!Settings.shared.queueYouTubeHistoryWhenOffline || Settings.shared.offlineMode == OfflineMode.NO_INTERNET) {
            return Result.success()
        }
        if (!YouTubePlaybackReporter.hasPendingReports()) {
            return Result.success()
        }
        if (!PlaybackNetworkStateStore.current.connected) {
            return Result.retry()
        }
        return try {
            val nextRetryDelayMs =
                YouTubePlaybackReporter.drainPendingOnce(
                    scope = CoroutineScope(currentCoroutineContext()),
                    repository = GlobalYouTubeRepository.instance,
                )
            if (nextRetryDelayMs != null && YouTubePlaybackReporter.hasPendingReports()) {
                Result.retry()
            } else {
                Result.success()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Background offline playback report replay failed")
            Result.retry()
        }
    }

    // A scheduled run can start the process; settings, Koin, and the YouTube session are restored off the main thread.
    // Crash recovery skips startup, so it never completes, and a failed startup cancels it. Retry later in both cases.
    private suspend fun awaitStartup(): Boolean {
        val app = applicationContext as? App ?: return true
        if (app.recovery.isRecovering) return false
        return try {
            app.startup.await()
            true
        } catch (error: CancellationException) {
            currentCoroutineContext().ensureActive()
            false
        }
    }

    companion object {
        private const val TAG = "OfflineReportSyncWorker"
        private const val WORK_NAME = "offline-playback-report-sync"

        fun observeAndSchedule(
            context: Context,
            scope: CoroutineScope,
        ) {
            val appContext = context.applicationContext
            val settings = Settings.shared
            scope.launch {
                var lastScheduledNetworkType: NetworkType? = null
                var cancelled = false
                combine(
                    YouTubePlaybackReporter.pendingReportChanges.onStart { emit(Unit) },
                    snapshotFlow {
                        with(settings) {
                            listOf(
                                queueYouTubeHistoryWhenOffline,
                                offlineMode,
                                pauseListenHistory,
                                ytmSync,
                                innerTubeCookie,
                                dataSyncId,
                                innerTubeAuthUser,
                                delegatedSessionId,
                                delegatedSessionDataSyncId,
                            )
                        }
                    },
                ) { _, _ ->
                    val enabled =
                        settings.queueYouTubeHistoryWhenOffline &&
                            settings.offlineMode != OfflineMode.NO_INTERNET &&
                            !settings.pauseListenHistory &&
                            settings.ytmSync &&
                            settings.innerTubeCookie.isNotBlank()
                    if (enabled && YouTubePlaybackReporter.hasPendingReports()) {
                        if (settings.offlineMode == OfflineMode.WIFI_ONLY) {
                            NetworkType.UNMETERED
                        } else {
                            NetworkType.CONNECTED
                        }
                    } else {
                        null
                    }
                }.collect { requiredNetworkType ->
                    if (requiredNetworkType != null) {
                        val policy =
                            if (lastScheduledNetworkType != null && lastScheduledNetworkType != requiredNetworkType) {
                                ExistingWorkPolicy.UPDATE
                            } else {
                                ExistingWorkPolicy.KEEP
                            }
                        enqueue(appContext, requiredNetworkType, policy)
                        lastScheduledNetworkType = requiredNetworkType
                        cancelled = false
                    } else if (!cancelled) {
                        cancel(appContext)
                        lastScheduledNetworkType = null
                        cancelled = true
                    }
                }
            }
        }

        private fun enqueue(
            context: Context,
            networkType: NetworkType,
            policy: ExistingWorkPolicy,
        ) {
            val constraints =
                Constraints
                    .Builder()
                    .setRequiredNetworkType(networkType)
                    .build()
            val request =
                OneTimeWorkRequestBuilder<OfflinePlaybackReportSyncWorker>()
                    .setConstraints(constraints)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15L, TimeUnit.MINUTES)
                    .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME,
                policy,
                request,
            )
        }

        private fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }
}
