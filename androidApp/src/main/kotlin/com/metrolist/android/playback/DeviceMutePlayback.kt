package com.metrolist.android.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes

// Media3 also stops the foreground service of a paused player after ten minutes, and the open output costs battery.
private val VOLUME_KEY_WINDOW = 10.minutes

internal fun playbackActiveForDeviceMute(
    isPlaying: Boolean,
    wantsPlayback: Boolean,
    playbackState: Int,
    hasSong: Boolean,
    isLocalPlayback: () -> Boolean,
): Boolean = isPlaying || (wantsPlayback && playbackState == Player.STATE_BUFFERING && hasSong && isLocalPlayback())

/**
 * Loops silence so the volume keys keep working with the screen off after playback paused on mute. Android drops
 * those keys unless a media session reports playback or the music stream is active, and the session has to stay paused.
 */
internal suspend fun keepVolumeKeysActive() =
    withContext(Dispatchers.IO) {
        val track = createSilentTrack()
        try {
            track.play()
            withTimeoutOrNull(VOLUME_KEY_WINDOW) { awaitCancellation() }
        } finally {
            track.release()
        }
    }

private fun createSilentTrack(): AudioTrack {
    val sampleRate = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC)
    val silence = ByteArray(sampleRate * Short.SIZE_BYTES)
    val track =
        AudioTrack
            .Builder()
            .setAudioAttributes(
                AudioAttributes
                    .Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            ).setAudioFormat(
                AudioFormat
                    .Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            ).setBufferSizeInBytes(silence.size)
            // A static loop plays without waking the app.
            .setTransferMode(AudioTrack.MODE_STATIC)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) setPerformanceMode(AudioTrack.PERFORMANCE_MODE_POWER_SAVING)
            }.build()
    track.write(silence, 0, silence.size)
    track.setLoopPoints(0, sampleRate, -1)
    return track
}

/** Emits when audio is about to move to the speaker, such as when headphones are unplugged. */
internal fun audioBecomingNoisy(context: Context): Flow<Unit> =
    callbackFlow {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context,
                    intent: Intent,
                ) {
                    trySend(Unit)
                }
            }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        awaitClose { context.unregisterReceiver(receiver) }
    }
