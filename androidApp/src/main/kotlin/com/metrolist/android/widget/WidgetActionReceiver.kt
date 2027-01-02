package com.metrolist.android.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.metrolist.android.App
import com.metrolist.android.listentogether.AndroidListenTogetherManager
import com.metrolist.android.playback.MusicService
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.android.utils.launchAsync
import com.metrolist.android.viewmodels.loadCachedPlaylist
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.model.BuiltinPlaylist
import com.metrolist.shared.playback.playlistMixId
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.widget.widgetBuiltinPlaylist
import com.metrolist.shared.widget.widgetTargetSongs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
                MusicWidgetReceiver.ACTION_REPEAT,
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
                        val manager = GlobalContext.get().get<MetrolistWidgetManager>()
                        // Also stops playlist and progress updates when Android has no widget service.
                        manager.refreshProgressDemand()
                        manager.updateIdlePlayerWidgets()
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
                        connection.awaitConnected()
                        // A locked Listen Together guest cannot change the queue order or repeat mode.
                        if (!AndroidListenTogetherManager.isGuestPlaybackLocked) connection.toggleShuffle()
                    }

                    MusicWidgetReceiver.ACTION_REPEAT -> {
                        connection.awaitConnected()
                        if (!AndroidListenTogetherManager.isGuestPlaybackLocked) connection.cycleRepeatMode()
                    }

                    PlaylistWidgetReceiver.ACTION_PLAY_TARGET -> {
                        val id = intent.getStringExtra(PlaylistWidgetReceiver.EXTRA_TARGET_ID) ?: return@launchAsync
                        val title = intent.getStringExtra(PlaylistWidgetReceiver.EXTRA_TARGET_TITLE)
                        val type =
                            intent.getStringExtra(PlaylistWidgetReceiver.EXTRA_TARGET_TYPE)
                        if (type == PlaylistWidgetReceiver.TARGET_TYPE_ONLINE && BuiltinPlaylist.fromId(id) == null) {
                            connection.playPlaylist(id, title.orEmpty())
                        } else {
                            var origin = playlistMixId(widgetBuiltinPlaylist(type, id)?.id ?: id)
                            val songs =
                                withContext(Dispatchers.IO) {
                                    val database = GlobalContext.get().get<MusicDatabase>()
                                    database.widgetTargetSongs(type, id, title) {
                                        val cached = loadCachedPlaylist(database)
                                        origin = cached.mixingOrigin
                                        cached.songs
                                    }
                                }
                            if (songs.isNotEmpty()) {
                                connection.playQueue(songs, queueTitle = title, finite = true, mixingOrigin = origin)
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
