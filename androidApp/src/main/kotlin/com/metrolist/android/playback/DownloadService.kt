package com.metrolist.android.playback

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.metrolist.android.App
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext
import timber.log.Timber

class DownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val manager: SongDownloadManager by lazy { GlobalContext.get().get() }
    private val starts = Channel<Int>(Channel.CONFLATED)
    private var foregroundStarted = false

    override fun onCreate() {
        super.onCreate()
        val app = application as App
        if (!app.ensureBoundServiceInfrastructure()) {
            stopSelf()
            return
        }
        serviceScope.launch {
            app.startup.await()
            manager.resetInterruptedDownloads()
            for (startId in starts) {
                while (isActive && manager.processNext()) {
                }
                manager.flushQueue()
                withContext(Dispatchers.Main.immediate) {
                    // A more recent start keeps the service alive for the next pass.
                    if (stopSelfResult(startId)) {
                        ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    }
                }
            }
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (!(application as App).infrastructureReady) return START_NOT_STICKY
        // Every startForegroundService() call needs its own startForeground(), even while already in the foreground.
        if (!enterForeground()) return START_NOT_STICKY
        starts.trySend(startId)
        return START_STICKY
    }

    private fun enterForeground(): Boolean {
        try {
            ServiceCompat.startForeground(
                this,
                SongDownloadManager.NOTIFICATION_ID,
                manager.aggregateNotification(),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
            )
            foregroundStarted = true
        } catch (e: RuntimeException) {
            Timber.tag(TAG).w(e, "foreground download quota is unavailable")
            if (!foregroundStarted) stopSelf()
        }
        return foregroundStarted
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTimeout(
        startId: Int,
        fgsType: Int,
    ) {
        serviceScope.cancel()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "DownloadService"

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
            } catch (e: RuntimeException) {
                Timber.tag(TAG).w(e, "foreground download service start deferred")
            }
        }
    }
}
