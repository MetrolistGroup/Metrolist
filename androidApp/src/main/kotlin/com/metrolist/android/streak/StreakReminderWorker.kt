package com.metrolist.android.streak

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.metrolist.android.App
import com.metrolist.android.MainActivity
import com.metrolist.android.R
import com.metrolist.android.data.ALL_PLAYS
import com.metrolist.android.data.PlayHistoryRepository
import com.metrolist.android.ui.screens.computeStreaks
import com.metrolist.android.ui.screens.localDate
import com.metrolist.android.ui.screens.parseStreakRecoveries
import com.metrolist.android.widget.StreakWidgets
import com.metrolist.shared.settings.Settings
import org.koin.core.context.GlobalContext
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/** Once a day, nudges the person if they have a streak going but have not listened yet today. */
class StreakReminderWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val settings = Settings.shared
        if (!settings.streakReminderEnabled) return Result.success()
        (applicationContext as App).startup.await()

        val history =
            runCatching { GlobalContext.get().get<PlayHistoryRepository>().getRecentPlays(limit = ALL_PLAYS) }
                .getOrNull() ?: return Result.retry()
        val restored = parseStreakRecoveries(settings.streakRecoveries).flatMapTo(mutableSetOf()) { it.restored }
        val streak = computeStreaks(history.map { it.playedAt }, restored)
        val today = LocalDate.now()
        val playedToday = history.any { it.playedAt > 0L && it.localDate() == today }

        if (!playedToday && streak.current > 0) notifyStreak(streak.current)
        runCatching { StreakWidgets.update(applicationContext) }
        return Result.success()
    }

    @SuppressLint("MissingPermission")
    private fun notifyStreak(days: Int) {
        val manager = NotificationManagerCompat.from(applicationContext)
        if (!manager.areNotificationsEnabled()) return
        manager.createNotificationChannel(
            NotificationChannelCompat
                .Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName(applicationContext.getString(R.string.streak_reminder_channel))
                .build(),
        )
        val openApp =
            PendingIntent.getActivity(
                applicationContext,
                NOTIFICATION_ID,
                Intent(applicationContext, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val body = applicationContext.getString(R.string.streak_reminder_notif_body)
        manager.notify(
            NOTIFICATION_ID,
            NotificationCompat
                .Builder(applicationContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(applicationContext.getString(R.string.streak_reminder_notif_title, days))
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(openApp)
                .setAutoCancel(true)
                .build(),
        )
    }

    companion object {
        private const val CHANNEL_ID = "streak_reminder"
        private const val NOTIFICATION_ID = 4302
        private const val WORK_NAME = "streak-reminder"

        /** Milliseconds from [now] until the next time the clock reads [hour]:00. */
        internal fun delayUntilNext(
            hour: Int,
            now: LocalDateTime = LocalDateTime.now(),
        ): Long {
            var next = now.toLocalDate().atTime(hour.coerceIn(0, 23), 0)
            if (!next.isAfter(now)) next = next.plusDays(1)
            return Duration.between(now, next).toMillis()
        }

        fun schedule(
            context: Context,
            enabled: Boolean,
            hour: Int,
        ) {
            val workManager = WorkManager.getInstance(context)
            if (!enabled) {
                workManager.cancelUniqueWork(WORK_NAME)
                return
            }
            val request =
                PeriodicWorkRequestBuilder<StreakReminderWorker>(24, TimeUnit.HOURS)
                    .setInitialDelay(delayUntilNext(hour), TimeUnit.MILLISECONDS)
                    .build()
            workManager.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE, request)
        }
    }
}
