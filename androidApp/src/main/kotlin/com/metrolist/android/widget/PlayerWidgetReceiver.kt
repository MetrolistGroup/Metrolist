/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.metrolist.android.App
import com.metrolist.android.playback.MusicService
import com.metrolist.android.utils.launchAsync
import com.metrolist.shared.widget.WidgetKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber

/** Redraws one kind of player widget when the launcher places, resizes or removes it. */
abstract class PlayerWidgetReceiver(
    private val kind: WidgetKind,
) : AppWidgetProvider(),
    KoinComponent {
    private val widgetManager: MetrolistWidgetManager by inject()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        InstalledWidgetCache.invalidate()
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        InstalledWidgetCache.invalidate()
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        InstalledWidgetCache.invalidate()
        requestWidgetRefresh(context, appWidgetIds)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        requestWidgetRefresh(context, intArrayOf(appWidgetId))
    }

    override fun onDeleted(
        context: Context,
        appWidgetIds: IntArray,
    ) {
        InstalledWidgetCache.invalidate()
        requestWidgetRefresh(context, intArrayOf())
    }

    private fun requestWidgetRefresh(
        context: Context,
        appWidgetIds: IntArray,
    ) = refreshPlayerWidgets(context, kind.name, { widgetManager.refreshProgressDemand() }) {
        widgetManager.updateIdleWidgets(kind, appWidgetIds)
    }
}

class MiniPlayerWidgetReceiver : PlayerWidgetReceiver(WidgetKind.MINI_PLAYER)

class ExpressiveWidgetReceiver : PlayerWidgetReceiver(WidgetKind.EXPRESSIVE)

/** Asks the running service for a fresh snapshot, or draws the idle state when playback is stopped. */
internal fun BroadcastReceiver.refreshPlayerWidgets(
    context: Context,
    name: String,
    beforeRefresh: () -> Unit = {},
    updateIdle: suspend () -> Unit,
) {
    launchAsync(Dispatchers.IO) {
        try {
            (context.applicationContext as App).startup.await()
            beforeRefresh()
            if (MusicService.isRunning) {
                requestWidgetSnapshot(context)
            } else {
                updateIdle()
                if (MusicService.isRunning) requestWidgetSnapshot(context)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Timber.e(error, "Failed to refresh $name widgets")
        }
    }
}

private fun requestWidgetSnapshot(context: Context) {
    context.startService(Intent(context, MusicService::class.java).setAction(MusicWidgetReceiver.ACTION_UPDATE_WIDGET))
}
