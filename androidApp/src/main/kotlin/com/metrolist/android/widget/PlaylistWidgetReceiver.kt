/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import com.metrolist.android.App
import com.metrolist.android.utils.launchAsync
import com.metrolist.shared.widget.WidgetPlaylistTargetType
import kotlinx.coroutines.Dispatchers
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class PlaylistWidgetReceiver :
    AppWidgetProvider(),
    KoinComponent {
    private val playlistWidgetManager: PlaylistWidgetManager by inject()
    private val widgetManager: MetrolistWidgetManager by inject()

    override fun onEnabled(context: Context) {
        InstalledWidgetCache.invalidate()
        refreshObservation(context)
    }

    override fun onDisabled(context: Context) {
        InstalledWidgetCache.invalidate()
        refreshObservation(context)
    }

    private fun refreshObservation(context: Context) {
        launchAsync(Dispatchers.IO) {
            (context.applicationContext as App).startup.await()
            playlistWidgetManager.updateObservation()
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        InstalledWidgetCache.invalidate()
        requestWidgetRefresh(context)
    }

    override fun onDeleted(
        context: Context,
        appWidgetIds: IntArray,
    ) {
        InstalledWidgetCache.invalidate()
        requestWidgetRefresh(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        requestWidgetRefresh(context)
    }

    private fun requestWidgetRefresh(context: Context) =
        refreshPlayerWidgets(
            context,
            "playlist",
            beforeRefresh = {
                playlistWidgetManager.updateObservation()
                widgetManager.refreshProgressDemand()
            },
            updateIdle = { playlistWidgetManager.updateIdleWidgets() },
        )

    companion object {
        const val ACTION_PLAY_TARGET = "com.metrolist.music.widget.playlists.PLAY_TARGET"
        const val ACTION_UPDATE_WIDGET = "com.metrolist.music.widget.playlists.UPDATE_WIDGET"

        const val EXTRA_TARGET_TYPE = "playlist_widget_target_type"
        const val EXTRA_TARGET_ID = "playlist_widget_target_id"
        const val EXTRA_TARGET_TITLE = "playlist_widget_target_title"

        const val TARGET_TYPE_LOCAL = WidgetPlaylistTargetType.LOCAL
        const val TARGET_TYPE_ONLINE = WidgetPlaylistTargetType.ONLINE
        const val TARGET_TYPE_LIKED = WidgetPlaylistTargetType.LIKED
        const val TARGET_TYPE_DOWNLOADED = WidgetPlaylistTargetType.DOWNLOADED
        const val TARGET_TYPE_COLLECTION = WidgetPlaylistTargetType.COLLECTION
        const val TARGET_TYPE_TOP = WidgetPlaylistTargetType.TOP
    }
}
