package com.metrolist.android.playback

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.metrolist.android.MainActivity
import com.metrolist.android.R
import com.metrolist.android.utils.displayName
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.uploaded_song_to_youtube_music
import com.metrolist.shared.state.SongUploadFile
import com.metrolist.shared.state.SongUploadQueue
import com.metrolist.shared.ui.localizedErrorMessage
import io.ktor.utils.io.jvm.javaio.toByteReadChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import timber.log.Timber

/** Keeps the app running and shows progress while [SongUploadQueue] uploads. */
class SongUploadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var progressJob: Job? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (intent?.action == ACTION_CANCEL) SongUploadQueue.cancel()
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                progressNotification(SongUploadQueue.state.value),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
            )
        } catch (e: RuntimeException) {
            Timber.tag(TAG).w(e, "foreground upload quota is unavailable")
            stopUploads(this)
            stopSelf()
            return START_NOT_STICKY
        }
        progressJob?.cancel()
        progressJob =
            serviceScope.launch {
                SongUploadQueue.state.collect { state ->
                    if (state.isUploading) {
                        notify(this@SongUploadService, NOTIFICATION_ID, progressNotification(state))
                    } else if (stopSelfResult(startId)) {
                        ServiceCompat.stopForeground(this@SongUploadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    }
                }
            }
        return START_NOT_STICKY
    }

    override fun onTimeout(
        startId: Int,
        fgsType: Int,
    ) {
        stopUploads(this)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun progressNotification(state: SongUploadQueue.State): Notification {
        val cancelIntent =
            PendingIntent.getService(
                this,
                0,
                Intent(this, SongUploadService::class.java).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_IMMUTABLE,
            )
        return notificationBuilder(this)
            .setContentTitle(getString(R.string.uploading))
            .setContentText(state.currentName)
            .setProgress(state.total, state.finished, state.total <= 1)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setOngoing(true)
            .addAction(0, getString(R.string.cancel), cancelIntent)
            .build()
    }

    companion object {
        private const val TAG = "SongUploadService"
        private const val ACTION_CANCEL = "com.metrolist.android.action.UPLOAD_CANCEL"
        private const val CHANNEL_ID = "song_uploads"
        private const val NOTIFICATION_ID = 4401
        private const val FAILURE_NOTIFICATION_ID = 4402
        private val failures = mutableListOf<String>()

        fun upload(
            context: Context,
            uris: List<Uri>,
        ) {
            if (uris.isEmpty()) return
            val app = context.applicationContext
            if (!SongUploadQueue.state.value.isUploading) {
                failures.clear()
                NotificationManagerCompat.from(app).cancel(FAILURE_NOTIFICATION_ID)
            }
            SongUploadQueue.enqueue(uris.map { app.uploadFile(it) }) { name, result ->
                if (result.success) {
                    Toast.makeText(app, getString(Res.string.uploaded_song_to_youtube_music), Toast.LENGTH_SHORT).show()
                } else {
                    val message = result.localizedErrorMessage()
                    Toast.makeText(app, message, Toast.LENGTH_LONG).show()
                    failures += listOf(name, message).filter(String::isNotBlank).joinToString(": ")
                    notify(app, FAILURE_NOTIFICATION_ID, failureNotification(app))
                }
            }
            // The picker grants the files to the activity. Passing them on lets the service read them after it closes.
            val intent =
                Intent(app, SongUploadService::class.java)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .apply {
                        clipData =
                            ClipData.newRawUri(null, uris.first()).also { clip ->
                                uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
                            }
                    }
            try {
                ContextCompat.startForegroundService(app, intent)
            } catch (e: RuntimeException) {
                Timber.tag(TAG).w(e, "foreground upload service could not start")
                stopUploads(app)
            }
        }

        // Without the service, nothing offers Cancel and Android may stop the app at any time.
        private fun stopUploads(context: Context) {
            val state = SongUploadQueue.state.value
            if (!state.isUploading) return
            SongUploadQueue.cancel()
            val name = state.currentName?.takeIf(String::isNotBlank)
            failures += listOfNotNull(name, "${state.finished}/${state.total}").joinToString(" · ")
            notify(context, FAILURE_NOTIFICATION_ID, failureNotification(context))
        }

        private fun Context.uploadFile(uri: Uri) =
            SongUploadFile(
                name = { runCatching { displayName(uri) }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/').orEmpty() },
                length = { contentLength(uri) ?: 0L },
                open = { requireNotNull(contentResolver.openInputStream(uri)).toByteReadChannel(Dispatchers.IO) },
            )

        private fun Context.contentLength(uri: Uri): Long? =
            contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0).takeIf { it >= 0L } else null
            }

        private fun failureNotification(context: Context): Notification {
            val text = failures.joinToString("\n")
            return notificationBuilder(context)
                .setContentTitle(context.getString(R.string.upload_failed))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .build()
        }

        private fun notificationBuilder(context: Context): NotificationCompat.Builder {
            NotificationManagerCompat.from(context).createNotificationChannel(
                NotificationChannelCompat
                    .Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                    .setName(context.getString(R.string.uploaded_songs_title))
                    .build(),
            )
            val openUploads =
                Intent(context, MainActivity::class.java)
                    .setAction(MainActivity.ACTION_OPEN_WIDGET_TARGET)
                    .putExtra(MainActivity.EXTRA_WIDGET_TARGET_TYPE, "AUTO_PLAYLIST")
                    .putExtra(MainActivity.EXTRA_WIDGET_TARGET_ID, "uploaded")
            return NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentIntent(
                    PendingIntent.getActivity(
                        context,
                        NOTIFICATION_ID,
                        openUploads,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                ).setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
        }

        private fun notify(
            context: Context,
            id: Int,
            notification: Notification,
        ) {
            try {
                NotificationManagerCompat.from(context).notify(id, notification)
            } catch (e: SecurityException) {
                Timber.tag(TAG).w(e, "upload notification permission denied")
            }
        }
    }
}
