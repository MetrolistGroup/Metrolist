/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.sound

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.concurrent.thread

internal actual fun playMetroHonk() {
    thread(isDaemon = true, name = "MetroHonkAndroid") {
        val _ =
            runCatching {
                val pcm = MetroSoundSynthesizer.pcmData
                val attributes =
                    AudioAttributes
                        .Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                val format =
                    AudioFormat
                        .Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(MetroSoundSynthesizer.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                val track =
                    AudioTrack
                        .Builder()
                        .setAudioAttributes(attributes)
                        .setAudioFormat(format)
                        .setBufferSizeInBytes(pcm.size)
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .build()
                try {
                    if (track.write(pcm, 0, pcm.size) > 0) {
                        track.play()
                        Thread.sleep(450L)
                        track.stop()
                    }
                } finally {
                    track.release()
                }
            }
    }
}
