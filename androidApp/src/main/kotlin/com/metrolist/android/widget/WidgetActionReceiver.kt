package com.metrolist.android.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.metrolist.android.App
import com.metrolist.android.listentogether.AndroidListenTogetherManager
import com.metrolist.android.playback.MusicService
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.android.utils.launchAsync
import com.metrolist.android.viewmodels.loadOrderedCachedSongs
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.model.BuiltinPlaylist
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.widget.widgetTargetSongs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext
import timber.log.Timber
import java.util.UUID

internal const val EXTRA_WIDGET_COMMAND_TOKEN = "com.metrolist.android.widget.COMMAND_TOKEN"
internal val WIDGET_COMMAND_TOKEN: String = UUID.randomUUID().toString()

class WidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val serviceAction =
            when (intent.action) {
                MusicWidgetReceiver.ACTION_PLAY_PAUSE,
                MusicWidgetReceiver.ACTION_LIKE,
                MusicWidgetReceiver.ACTION_NEXT,
                MusicWidgetReceiver.ACTION_PREVIOUS,
                MusicWidgetReceiver.ACTION_SHUFFLE,
                MusicWidgetReceiver.ACTION_UPDATE_WIDGET,
                PlaylistWidgetReceiver.ACTION_PLAY_TARGET,
                -> intent.action

                TurntableWidgetReceiver.ACTION_TURNTABLE_PLAY_PAUSE -> MusicWidgetReceiver.ACTION_PLAY_PAUSE

                TurntableWidgetReceiver.ACTION_TURNTABLE_NEXT -> MusicWidgetReceiver.ACTION_NEXT

                TurntableWidgetReceiver.ACTION_TURNTABLE_PREVIOUS -> MusicWidgetReceiver.ACTION_PREVIOUS

                TurntableWidgetReceiver.ACTION_UPDATE_TURNTABLE_WIDGET -> MusicWidgetReceiver.ACTION_UPDATE_WIDGET

                else -> null
            } ?: return

        val dispatcher = if (serviceAction == MusicWidgetReceiver.ACTION_UPDATE_WIDGET) Dispatchers.IO else Dispatchers.Main
        launchAsync(dispatcher) {
            try {
                val app = context.applicationContext as App
                app.startup.await()
                if (!app.onboardingManager.isComplete) return@launchAsync
                if (serviceAction == MusicWidgetReceiver.ACTION_UPDATE_WIDGET) {
                    if (MusicService.isRunning) {
                        context.startService(Intent(context, MusicService::class.java).setAction(serviceAction))
                    } else {
                        val widgets = AppWidgetManager.getInstance(context)
                        if (widgets == null) {
                            GlobalContext.get().get<MetrolistWidgetManager>().refreshProgressDemand()
                            GlobalContext.get().get<PlaylistWidgetManager>().stopObservation()
                            return@launchAsync
                        }
                        val manager = GlobalContext.get().get<MetrolistWidgetManager>()
                        manager.updateIdleMusicWidgets(widgets.getAppWidgetIds(ComponentName(context, MusicWidgetReceiver::class.java)))
                        manager.updateIdleExpressiveWidgets(
                            widgets.getAppWidgetIds(ComponentName(context, ExpressiveWidgetReceiver::class.java)),
                        )
                        manager.updateIdleTurntableWidgets(
                            widgets.getAppWidgetIds(ComponentName(context, TurntableWidgetReceiver::class.java)),
                        )
                        if (MusicService.isRunning) {
                            context.startService(Intent(context, MusicService::class.java).setAction(serviceAction))
                        }
                    }
                    return@launchAsync
                }
                val connection = GlobalContext.get().get<PlayerConnection>()
                when (serviceAction) {
                    MusicWidgetReceiver.ACTION_PLAY_PAUSE -> {
                        connection.togglePlayPauseFromWidget()
                    }

                    MusicWidgetReceiver.ACTION_NEXT -> {
                        connection.skipToNext()
                    }

                    MusicWidgetReceiver.ACTION_PREVIOUS -> {
                        connection.skipToPrevious()
                    }

                    MusicWidgetReceiver.ACTION_LIKE -> {
                        connection.awaitConnected()
                        connection.currentSong.value?.let(SongLikeState::toggleLike)
                    }

                    MusicWidgetReceiver.ACTION_SHUFFLE -> {
                        // A locked Listen Together guest cannot change the queue order.
                        if (!AndroidListenTogetherManager.isGuestPlaybackLocked) connection.toggleShuffle()
                    }

                    PlaylistWidgetReceiver.ACTION_PLAY_TARGET -> {
                        val id = intent.getStringExtra(PlaylistWidgetReceiver.EXTRA_TARGET_ID) ?: return@launchAsync
                        val title = intent.getStringExtra(PlaylistWidgetReceiver.EXTRA_TARGET_TITLE)
                        val type =
                            intent.getStringExtra(PlaylistWidgetReceiver.EXTRA_TARGET_TYPE)
                        // The widget's shuffle button decides how its playlists start.
                        try {
                            connection.awaitConnected()
                        } catch (_: TimeoutCancellationException) {
                            // A slow restore must not lose the tap: playback starts once the service connects.
                        }
                        if (type == PlaylistWidgetReceiver.TARGET_TYPE_ONLINE && BuiltinPlaylist.fromId(id) == null) {
                            connection.playPlaylist(id, title.orEmpty(), shuffle = connection.shuffleModeEnabled.value)
                        } else {
                            val songs =
                                withContext(Dispatchers.IO) {
                                    val database = GlobalContext.get().get<MusicDatabase>()
                                    database.widgetTargetSongs(type, id, title) { loadOrderedCachedSongs(database) }
                                }
                            if (songs.isNotEmpty()) {
                                // Read after loading, so a tap made meanwhile still counts.
                                if (connection.shuffleModeEnabled.value) {
                                    connection.shuffleQueue(songs, title, finite = true)
                                } else {
                                    connection.playQueue(songs, queueTitle = title, finite = true)
                                }
                            }
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.w(error, "Widget action could not start playback")
            }
        }
    }
}
