package com.metrolist.android.recognition

import android.app.Activity
import android.app.ForegroundServiceStartNotAllowedException
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.IntentCompat
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.metrolist.android.App
import com.metrolist.android.MainActivity
import com.metrolist.android.R
import com.metrolist.android.widget.RecognizerWidgets
import com.metrolist.shared.recognition.RecognitionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import timber.log.Timber
import java.util.concurrent.atomic.AtomicLong

class RecognitionWidgetService : Service() {
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var pendingProjectionResultCode: Int? = null
    private var pendingProjectionData: Intent? = null
    private var pendingProjectionToken: Long = 0L
    private val nextProjectionToken = AtomicLong(0L)

    @Volatile
    private var activeProjectionToken: Long = 0L

    private val sessions =
        RecognitionSessionController(
            scope = scope,
            recognize = {
                (application as App).startup.await()
                val resultCode = pendingProjectionResultCode
                val data = pendingProjectionData
                val projectionToken = pendingProjectionToken
                pendingProjectionResultCode = null
                pendingProjectionData = null
                pendingProjectionToken = 0L
                MusicRecognitionService.recognize(
                    context = this,
                    projectionResultCode = resultCode,
                    projectionData = data,
                    onProjectionReleased = {
                        if (projectionToken != 0L && activeProjectionToken == projectionToken) {
                            activeProjectionToken = 0L
                        }
                    },
                )
            },
            finish = ::finish,
        )

    override fun onBind(intent: Intent?): IBinder? = null

    private var currentToken: Long = 0L

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val token = intent?.getLongExtra(EXTRA_START_TOKEN, 0L) ?: 0L
        if (token != 0L) currentToken = token
        if (!MusicRecognitionService.hasRecordPermission(this)) {
            if (token != 0L && activeStartToken == token) activeStartToken = 0L
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val projectionResultCode =
            if (intent?.hasExtra(EXTRA_PROJECTION_RESULT_CODE) == true) {
                intent.getIntExtra(EXTRA_PROJECTION_RESULT_CODE, Activity.RESULT_CANCELED)
            } else {
                null
            }
        val projectionData = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_PROJECTION_DATA, Intent::class.java) }
        val useMediaProjection =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                projectionResultCode == Activity.RESULT_OK &&
                projectionData != null
        if (useMediaProjection) {
            val projectionToken = nextProjectionToken.incrementAndGet()
            pendingProjectionResultCode = projectionResultCode
            pendingProjectionData = projectionData
            pendingProjectionToken = projectionToken
            activeProjectionToken = projectionToken
        }
        val keepProjectionType =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                (
                    useMediaProjection ||
                        activeProjectionToken != 0L ||
                        (pendingProjectionResultCode == Activity.RESULT_OK && pendingProjectionData != null)
                )
        try {
            startInForeground(keepProjectionType)
        } catch (error: RuntimeException) {
            if (!isRecognitionStartDenied(error)) throw error
            Timber.w(error, "Microphone foreground promotion denied")
            if (token != 0L && activeStartToken == token) activeStartToken = 0L
            stopSelf(startId)
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_START -> sessions.start()
            ACTION_STOP -> sessions.stop()
            else -> sessions.toggle()
        }
        return START_NOT_STICKY
    }

    private fun finish() {
        if (pendingProjectionData == null) {
            activeProjectionToken = 0L
        }
        if (activeStartToken == currentToken) {
            activeStartToken = 0L
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startInForeground(useMediaProjection: Boolean) {
        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat
                .Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(getString(R.string.widget_recognizer_channel_name))
                .setDescription(getString(R.string.widget_recognizer_channel_desc))
                .build(),
        )
        val notification =
            NotificationCompat
                .Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getString(R.string.widget_recognizer_name))
                .setContentText(getString(R.string.widget_recognizer_notification_text))
                .setContentIntent(
                    PendingIntent.getActivity(
                        this,
                        0,
                        Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_RECOGNITION),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                ).addAction(
                    0,
                    getString(R.string.menu_stop),
                    PendingIntent.getService(
                        this,
                        1,
                        Intent(this, RecognitionWidgetService::class.java).setAction(ACTION_STOP),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                ).setOngoing(true)
                .setSilent(true)
                .build()
        val foregroundServiceType =
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                    if (useMediaProjection) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                    } else {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    }
                }

                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                    if (useMediaProjection) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
                }

                else -> {
                    0
                }
            }
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            foregroundServiceType,
        )
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private val nextStartToken = AtomicLong(0L)

        @Volatile
        private var activeStartToken: Long = 0L

        val isActiveOrPending: Boolean
            get() = activeStartToken != 0L

        fun start(
            context: Context,
            action: String = ACTION_START,
            projectionResultCode: Int? = null,
            projectionData: Intent? = null,
        ): Boolean {
            val token = nextStartToken.incrementAndGet()
            activeStartToken = token
            return try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, RecognitionWidgetService::class.java)
                        .setAction(action)
                        .putExtra(EXTRA_START_TOKEN, token)
                        .apply {
                            if (projectionResultCode != null && projectionData != null) {
                                putExtra(EXTRA_PROJECTION_RESULT_CODE, projectionResultCode)
                                putExtra(EXTRA_PROJECTION_DATA, projectionData)
                            }
                        },
                )
                true
            } catch (error: RuntimeException) {
                if (activeStartToken == token) activeStartToken = 0L
                if (!isRecognitionStartDenied(error)) throw error
                Timber.w(error, "Microphone foreground service start denied")
                false
            }
        }

        fun stop(context: Context) {
            activeStartToken = 0L
            context.startService(Intent(context, RecognitionWidgetService::class.java).setAction(ACTION_STOP))
            MusicRecognitionService.reset()
        }

        fun stopIfActive(context: Context) {
            if (isActiveOrPending) stop(context)
        }

        private const val EXTRA_START_TOKEN = "com.metrolist.music.recognizer.EXTRA_START_TOKEN"
        private const val EXTRA_PROJECTION_RESULT_CODE = "com.metrolist.music.recognizer.EXTRA_PROJECTION_RESULT_CODE"
        private const val EXTRA_PROJECTION_DATA = "com.metrolist.music.recognizer.EXTRA_PROJECTION_DATA"

        const val ACTION_STOP = "com.metrolist.music.recognizer.STOP"
        const val ACTION_START = "com.metrolist.music.recognizer.START"
        const val ACTION_TOGGLE = "com.metrolist.music.widget.recognizer.TOGGLE"
        private const val CHANNEL_ID = "widget_recognition"
        private const val NOTIFICATION_ID = 1500
    }
}

private fun isRecognitionStartDenied(error: RuntimeException): Boolean =
    error is SecurityException ||
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && error is ForegroundServiceStartNotAllowedException)
