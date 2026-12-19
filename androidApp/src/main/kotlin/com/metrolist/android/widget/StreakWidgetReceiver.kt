package com.metrolist.android.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.metrolist.android.App
import com.metrolist.android.MainActivity
import com.metrolist.android.R
import com.metrolist.android.data.PlayHistoryRepository
import com.metrolist.android.ui.screens.computeStreaks
import com.metrolist.android.ui.screens.parseStreakRecoveries
import com.metrolist.android.utils.launchAsync
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.CancellationException
import org.koin.core.context.GlobalContext
import timber.log.Timber

private const val STREAK_HISTORY_LIMIT = 10000

class StreakWidgetReceiver : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        launchAsync {
            try {
                (context.applicationContext as App).startup.await()
                StreakWidgets.update(context)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.e(error, "Failed to refresh streak widgets")
            }
        }
    }
}

object StreakWidgets {
    suspend fun update(context: Context) {
        val appWidgetManager = AppWidgetManager.getInstance(context) ?: return
        val widgetIds = appWidgetManager.getAppWidgetIds(ComponentName(context, StreakWidgetReceiver::class.java))
        if (widgetIds.isEmpty()) return
        val history = GlobalContext.get().get<PlayHistoryRepository>().getRecentPlays(limit = STREAK_HISTORY_LIMIT)
        val restored = parseStreakRecoveries(Settings.shared.streakRecoveries).flatMapTo(mutableSetOf()) { it.restored }
        val streak = computeStreaks(history.map { it.playedAt }, restored)
        val openApp =
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        widgetIds.forEach { widgetId ->
            val views = RemoteViews(context.packageName, R.layout.widget_streak)
            views.setTextViewText(R.id.widget_streak_days, streak.current.toString())
            views.setOnClickPendingIntent(R.id.widget_streak_root, openApp)
            appWidgetManager.updateAppWidget(widgetId, views)
        }
    }
}
