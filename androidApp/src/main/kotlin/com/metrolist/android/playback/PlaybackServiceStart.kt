package com.metrolist.android.playback

import android.app.ForegroundServiceStartNotAllowedException
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import androidx.media3.common.Player
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import com.metrolist.android.MainActivity
import com.metrolist.android.R

internal const val PLAYBACK_NOTIFICATION_CHANNEL_ID = "playback"

internal fun isLockedMediaButtonIntent(intent: Intent?): Boolean {
    if (intent?.action != Intent.ACTION_MEDIA_BUTTON) return false
    val keyEvent = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) ?: return false
    return when (keyEvent.keyCode) {
        KeyEvent.KEYCODE_MEDIA_PLAY,
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
        KeyEvent.KEYCODE_HEADSETHOOK,
        KeyEvent.KEYCODE_MEDIA_NEXT,
        KeyEvent.KEYCODE_MEDIA_PREVIOUS,
        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
        KeyEvent.KEYCODE_MEDIA_REWIND,
        -> true

        else -> false
    }
}

internal fun isLockedPlayerCommand(
    playerCommand: Int,
    isPlaying: Boolean,
): Boolean =
    when (playerCommand) {
        Player.COMMAND_PLAY_PAUSE -> !isPlaying

        Player.COMMAND_SEEK_TO_NEXT,
        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS,
        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        Player.COMMAND_SEEK_FORWARD,
        Player.COMMAND_SEEK_BACK,
        -> true

        else -> false
    }

// Dismissing the paused notification sends a background stop; promoting it would post the notification again.
internal fun requiresPlaybackForegroundStart(intent: Intent?): Boolean =
    intent != null &&
        (intent.action == Intent.ACTION_MEDIA_BUTTON || intent.action == null) &&
        !intent.getBooleanExtra(MediaNotification.NOTIFICATION_DISMISSED_EVENT_KEY, false)

internal fun shouldReconcilePlaybackServiceStart(
    intent: Intent?,
    player: Player?,
): Boolean =
    player?.currentMediaItem == null || player.playbackState == Player.STATE_IDLE ||
        (intent?.action == Intent.ACTION_MEDIA_BUTTON && !player.playWhenReady)

internal fun isForegroundStartDenied(error: RuntimeException): Boolean =
    error is SecurityException ||
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && error is ForegroundServiceStartNotAllowedException)

internal fun Service.promotePlaybackServiceStart(notification: MediaNotification?) {
    val startupNotification =
        notification ?: MediaNotification(
            DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID,
            NotificationCompat
                .Builder(this, PLAYBACK_NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getString(R.string.app_name))
                .setContentIntent(
                    PendingIntent.getActivity(
                        this,
                        0,
                        Intent(this, MainActivity::class.java)
                            .setAction(MusicService.ACTION_OPEN_PLAYER)
                            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                ).setCategory(NotificationCompat.CATEGORY_TRANSPORT)
                .setOngoing(true)
                .setSilent(true)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .build(),
        )
    ServiceCompat.startForeground(
        this,
        startupNotification.notificationId,
        startupNotification.notification,
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0,
    )
}
