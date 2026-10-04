package com.metrolist.shared.playback.automix

import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class FileStereoPcmTest {
    private fun withPcm(block: (FileStereoPcm) -> Unit) {
        val file = File.createTempFile("automix-pcm", ".f32")
        try {
            AutomixPcmWriter(file).use { writer ->
                writer.writeStereo(floatArrayOf(1f, -1f, 2f, -2f, 3f, -3f, 4f, -4f))
            }
            FileStereoPcm(file, 4).use(block)
        } finally {
            file.delete()
        }
    }

    @Test
    fun readsFramesAndReportsDuration() =
        withPcm { pcm ->
            assertEquals(4, pcm.frameCount)
            assertEquals(1.0, pcm.durationSeconds)
            assertContentEquals(floatArrayOf(2f, -2f, 3f, -3f), pcm.readFrames(1, 2, 4))
        }

    @Test
    fun zeroPadsOutsideTheAudio() =
        withPcm { pcm ->
            assertContentEquals(floatArrayOf(0f, 0f, 1f, -1f), pcm.readFrames(-1, 2, 4))
            assertContentEquals(floatArrayOf(4f, -4f, 0f, 0f), pcm.readFrames(3, 2, 4))
            assertContentEquals(FloatArray(4), pcm.readFrames(10, 2, 4))
        }
}
