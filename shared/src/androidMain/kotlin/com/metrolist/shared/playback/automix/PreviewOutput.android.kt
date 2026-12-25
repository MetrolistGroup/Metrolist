package com.metrolist.shared.playback.automix

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.metrolist.shared.youtube.playback.AndroidContextProvider

private val mediaAttributes: AudioAttributes
    get() =
        AudioAttributes
            .Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

internal actual fun openPreviewOutput(sampleRate: Int): PreviewOutput {
    val minimum = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
    val track =
        AudioTrack
            .Builder()
            .setAudioAttributes(mediaAttributes)
            .setAudioFormat(
                AudioFormat
                    .Builder()
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build(),
            )
            // A tenth of a second: small enough that edits are heard at once.
            .setBufferSizeInBytes(maxOf(minimum, sampleRate * 4 / 10))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    track.play()
    return object : PreviewOutput {
        override val playedFrames get() = track.playbackHeadPosition.toLong() and 0xffffffffL

        override fun write(
            samples: ShortArray,
            frames: Int,
            isStopped: () -> Boolean,
        ) {
            var offset = 0
            while (offset < frames * 2 && !isStopped()) {
                val written = track.write(samples, offset, frames * 2 - offset)
                check(written > 0) { "Audio output failed" }
                offset += written
            }
        }

        override fun close() {
            track.pause()
            track.flush()
            track.release()
        }
    }
}

internal actual fun requestPreviewFocus(onLost: () -> Unit): (() -> Unit)? {
    // Automix, and so the preview, needs Android 8.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
    val context = AndroidContextProvider.applicationContext
    val audio = context.getSystemService(AudioManager::class.java)
    val request =
        AudioFocusRequest
            .Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(mediaAttributes)
            .setOnAudioFocusChangeListener(
                { change -> if (change != AudioManager.AUDIOFOCUS_GAIN) onLost() },
                Handler(Looper.getMainLooper()),
            ).build()
    if (audio.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return null
    // Unplugged headphones must not send the preview to the speaker.
    val noisy =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) = onLost()
        }
    ContextCompat.registerReceiver(
        context,
        noisy,
        IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
        ContextCompat.RECEIVER_NOT_EXPORTED,
    )
    return {
        context.unregisterReceiver(noisy)
        audio.abandonAudioFocusRequest(request)
    }
}
