package com.metrolist.shared.playback.ffmpeg

import com.metrolist.shared.playback.hasIntactAudioContainer
import com.metrolist.shared.playback.opus.OpusMp4Remuxer
import com.metrolist.shared.storage.FRAGMENTED_MP4_HEADER_BYTES
import com.metrolist.shared.storage.hasOpusMp4SampleEntry
import com.sun.net.httpserver.HttpServer
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AudioDecoderTest {
    @Test
    fun containerCheckAcceptsWholeFilesAndRejectsDamagedOnes() {
        val file = File.createTempFile("container", ".tmp")
        try {
            fun isIntact(bytes: ByteArray): Boolean {
                file.writeBytes(bytes)
                return hasIntactAudioContainer(file)
            }
            for (name in listOf("aac-140.m4a", "opus-251.webm")) {
                val whole = javaClass.getResourceAsStream("/ffmpeg/$name")!!.use { it.readBytes() }
                // The check reads boundaries, not audio, so the damage starts before the fixture's single mdat box.
                val damagedTail = whole.copyOf(1000) + ByteArray(whole.size - 1000) { (it * 37 + 5).toByte() }

                assertTrue(isIntact(whole), name)
                assertFalse(isIntact(whole.copyOf(whole.size - 5)), "$name truncated")
                assertFalse(isIntact(damagedTail), "$name mixed with other bytes")
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun detectsRemuxedOpusInCacheHeadersWithoutRejectingAac() {
        val opus = javaClass.getResourceAsStream("/ffmpeg/opus-251.webm")!!.use { OpusMp4Remuxer.remux(it.readBytes()) }
        // Sample tables can extend past the prefix read during cache lookup.
        assertTrue(hasOpusMp4SampleEntry(opus.copyOfRange(0, 1024)))
        assertTrue(hasOpusMp4SampleEntry(opus))
        val aac = javaClass.getResourceAsStream("/ffmpeg/aac-140.m4a")!!.use { it.readNBytes(FRAGMENTED_MP4_HEADER_BYTES) }
        assertFalse(hasOpusMp4SampleEntry(aac))
        assertFalse(hasOpusMp4SampleEntry(aac + "Opus".encodeToByteArray()))
        for (size in listOf(0, 1, 8, 32, 128)) {
            assertFalse(hasOpusMp4SampleEntry(opus.copyOfRange(0, size)))
        }
    }

    @Test(timeout = 30_000)
    fun releaseWaitsForTheGrabbedFrameConsumer() {
        val grabbed = CountDownLatch(1)
        val finishCopy = CountDownLatch(1)
        val releaseStarted = CountDownLatch(1)
        val released = CountDownLatch(1)
        val pcm = AtomicReference<ByteArray?>()
        val failure = AtomicReference<Throwable?>()
        lateinit var decoder: AudioDecoder
        decoder =
            AudioDecoder(javaClass.getResourceAsStream("/ffmpeg/opus-251.webm")!!, 0) { samples ->
                grabbed.countDown()
                check(finishCopy.await(5, TimeUnit.SECONDS))
                check(decoder.frameGrabber.started)
                copyPcmSamples(samples)
            }
        val reader =
            thread {
                runCatching { pcm.set(decoder.readPCMFrame()) }.onFailure(failure::set)
            }
        var closer: Thread? = null
        try {
            assertTrue(grabbed.await(5, TimeUnit.SECONDS))
            closer =
                thread {
                    releaseStarted.countDown()
                    decoder.close()
                    released.countDown()
                }
            assertTrue(releaseStarted.await(5, TimeUnit.SECONDS))
            assertFalse(released.await(100, TimeUnit.MILLISECONDS))
        } finally {
            finishCopy.countDown()
            reader.join(5_000)
            closer?.join(5_000) ?: decoder.close()
        }
        assertEquals(null, failure.get())
        assertTrue(pcm.get()!!.isNotEmpty())
        assertEquals(0L, released.count)
    }

    @Test(timeout = 30_000)
    fun decodesYoutubeAudioContainersThroughStreamInput() {
        for ((name, sampleRate) in listOf("opus-251.webm" to 48_000, "aac-140.m4a" to 44_100)) {
            javaClass.getResourceAsStream("/ffmpeg/$name")!!.use { input ->
                assertPcm(name, AudioDecoder(input, maximumSize = 0), sampleRate)
            }
        }
        // A gapless handover decodes the next song at the current output's rate.
        for ((name, sampleRate) in listOf("opus-251.webm" to 44_100, "aac-140.m4a" to 48_000)) {
            javaClass.getResourceAsStream("/ffmpeg/$name")!!.use { input ->
                assertPcm(name, AudioDecoder(input, maximumSize = 0, outputFormat = AudioOutputFormat(sampleRate, 2)), sampleRate)
            }
        }
    }

    @Test(timeout = 30_000)
    fun decodesHlsAacThroughHttpPlaylistAndSegments() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                val bytes = javaClass.getResourceAsStream("/ffmpeg${exchange.requestURI.path}")!!.use { it.readBytes() }
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.write(bytes)
            }
        }
        server.start()
        try {
            assertPcm("hls.m3u8", AudioDecoder("http://127.0.0.1:${server.address.port}/hls.m3u8"), 44_100)
        } finally {
            server.stop(0)
        }
    }

    private fun assertPcm(
        name: String,
        decoder: AudioDecoder,
        sampleRate: Int,
    ) {
        try {
            assertEquals(sampleRate, decoder.sampleRate)
            assertEquals(2, decoder.audioChannels)
            var count = 0L
            var energy = 0.0
            val digest = MessageDigest.getInstance("SHA-256")
            while (true) {
                val pcm = decoder.readPCMFrame() ?: break
                assertEquals(0, pcm.size % (Short.SIZE_BYTES * decoder.audioChannels))
                digest.update(pcm)
                val samples = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                while (samples.hasRemaining()) {
                    val sample = samples.get().toDouble()
                    energy += sample * sample
                    count++
                }
                assertTrue(count < sampleRate * 3L * decoder.audioChannels, "$name did not reach EOF")
            }
            val seconds = count.toDouble() / (sampleRate * decoder.audioChannels)
            assertTrue(abs(seconds - 2.0) < 0.06, "$name decoded $seconds seconds instead of 2")
            val rms = sqrt(energy / count) / Short.MAX_VALUE
            assertTrue(rms in 0.04..0.09, "$name decoded silent or corrupt PCM: RMS=$rms")
            val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
            println("$name: samples=$count seconds=$seconds rms=$rms sha256=$sha256")
        } finally {
            decoder.close()
        }
    }
}
