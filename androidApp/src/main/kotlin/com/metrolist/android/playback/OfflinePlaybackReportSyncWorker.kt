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
import com.metrolist.shared.playback.YouTubePlaybackReporter
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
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
        if (!Settings.shared.queueYouTubeHistoryWhenOffline || Settings.shared.offlineMode) {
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

    companion object {
        private const val TAG = "OfflineReportSyncWorker"
        private const val WORK_NAME = "offline-playback-report-sync"

        fun observeAndSchedule(
            context: Context,
            scope: CoroutineScope,
        ) {
            val appContext = context.applicationContext
            scope.launch {
                combine(
                    YouTubePlaybackReporter.pendingReportChanges.onStart { emit(Unit) },
                    snapshotFlow {
                        Settings.shared.queueYouTubeHistoryWhenOffline && !Settings.shared.offlineMode
                    },
                ) { _, enabled ->
                    enabled && YouTubePlaybackReporter.hasPendingReports()
                }.distinctUntilChanged().collect { shouldSchedule ->
                    if (shouldSchedule) {
                        enqueue(appContext)
                    } else {
                        cancel(appContext)
                    }
                }
            }
        }

        private fun enqueue(context: Context) {
            val constraints =
                Constraints
                    .Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            val request =
                OneTimeWorkRequestBuilder<OfflinePlaybackReportSyncWorker>()
                    .setConstraints(constraints)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15L, TimeUnit.MINUTES)
                    .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request,
            )
        }

        private fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }
}
