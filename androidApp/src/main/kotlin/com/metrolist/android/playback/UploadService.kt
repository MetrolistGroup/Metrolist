package com.metrolist.android.playback

import android.Manifest
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.provider.OpenableColumns
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.metrolist.android.MainActivity
import com.metrolist.android.R
import com.metrolist.android.utils.displayName
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.state.SongUpload
import com.metrolist.shared.state.SongUploadQueue
import com.metrolist.shared.state.UploadProgress
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import okio.source

class UploadService : Service() {
    private val scope = MainScope()
    private var observer: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val manager = NotificationManagerCompat.from(this)
        try {
            manager.createNotificationChannel(
                NotificationChannelCompat
                    .Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW)
                    .setName(getString(R.string.uploading_action))
                    .build(),
            )
            ServiceCompat.startForeground(
                this,
                ID,
                notification(SongUploadQueue.state.value),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
            )
        } catch (_: RuntimeException) {
            SongUploadQueue.interrupt()
            stopSelf()
            return START_NOT_STICKY
        }
        observer?.cancel()
        observer =
            scope.launch {
                SongUploadQueue.state.distinctUntilChangedBy { it.copy(percent = it.percent / 10) }.collect { state ->
                    if (!state.active) {
                        stopSelfResult(startId)
                    } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                        ContextCompat.checkSelfPermission(this@UploadService, Manifest.permission.POST_NOTIFICATIONS) ==
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        runCatching { manager.notify(ID, notification(state)) }
                    }
                }
            }
        return START_NOT_STICKY
    }

    private fun notification(state: UploadProgress) =
        NotificationCompat
            .Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.uploading))
            .setContentText(getString(R.string.upload_progress, state.completed, state.total))
            .setContentIntent(PendingIntent.getActivity(this, ID, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .setProgress(state.total * 100, state.progress, false)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build()

    override fun onTimeout(
        startId: Int,
        fgsType: Int,
    ) {
        SongUploadQueue.interrupt()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "uploads"
        private const val ID = 20_002

        fun enqueue(
            context: Context,
            database: MusicDatabase,
            account: String,
            uris: List<Uri>,
        ) {
            val app = context.applicationContext
            if (!SongUploadQueue.enqueue(account, database, uris.map { app.upload(it) })) return
            // Give the service a read grant for each batch until it stops, even if the activity finishes.
            val start =
                Intent(app, UploadService::class.java).apply {
                    clipData =
                        ClipData.newRawUri(null, uris.first()).apply {
                            for (i in 1 until uris.size) addItem(ClipData.Item(uris[i]))
                        }
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            try {
                ContextCompat.startForegroundService(app, start)
            } catch (_: RuntimeException) {
                SongUploadQueue.interrupt()
            }
        }

        private fun Context.upload(uri: Uri): SongUpload {
            val resolver = contentResolver
            return SongUpload(
                name = { requireNotNull(displayName(uri) ?: uri.lastPathSegment?.substringAfterLast('/')) },
                size = {
                    resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
                        if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null
                    } ?: resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
                },
                open = { requireNotNull(resolver.openInputStream(uri)).source() },
            )
        }
    }
}
