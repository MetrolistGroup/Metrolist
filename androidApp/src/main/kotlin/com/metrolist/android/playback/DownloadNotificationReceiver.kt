/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.metrolist.android.App
import com.metrolist.android.utils.launchAsync
import kotlinx.coroutines.Dispatchers
import org.koin.core.context.GlobalContext
import kotlin.time.Duration

class DownloadNotificationReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        // The queue write must complete even when it outlasts the broadcast.
        launchAsync(Dispatchers.IO, workLimit = Duration.INFINITE) {
            (context.applicationContext as App).startup.await()
            val manager = GlobalContext.get().get<SongDownloadManager>()
            val action =
                when (intent.action) {
                    SongDownloadManager.ACTION_PAUSE_ALL -> manager.pauseAll()
                    SongDownloadManager.ACTION_RESUME_ALL -> manager.resumeAll()
                    else -> return@launchAsync
                }
            action.join()
            manager.flushQueue()
        }
    }
}
