/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.sound

import java.io.ByteArrayInputStream
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.LineEvent
import kotlin.concurrent.thread

internal actual fun playMetroHonk() {
    thread(isDaemon = true, name = "MetroHonkDesktop") {
        val _ =
            runCatching {
                val pcm = MetroSoundSynthesizer.pcmData
                val format = AudioFormat(MetroSoundSynthesizer.SAMPLE_RATE.toFloat(), 16, 1, true, false)
                val audioStream = AudioInputStream(ByteArrayInputStream(pcm), format, (pcm.size / 2).toLong())
                val clip = AudioSystem.getClip()
                try {
                    clip.addLineListener { event ->
                        if (event.type == LineEvent.Type.STOP) clip.close()
                    }
                    audioStream.use { clip.open(it) }
                    clip.start()
                } catch (failure: Throwable) {
                    clip.close()
                    throw failure
                }
            }
    }
}
