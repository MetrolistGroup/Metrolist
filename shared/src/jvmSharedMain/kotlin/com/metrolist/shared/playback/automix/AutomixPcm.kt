package com.metrolist.shared.playback.automix

import org.metrolist.beatweave.StereoPcm
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import kotlin.math.roundToInt
import kotlin.math.roundToLong

const val AUTOMIX_ANALYSIS_SAMPLE_RATE = 22050
private const val BYTES_PER_STEREO_FRAME = 8

/** Interleaved little-endian float32 stereo PCM on disk. Positional reads are thread-safe. */
class FileStereoPcm(
    val file: File,
    val sampleRate: Int,
) : StereoPcm,
    Closeable {
    private val channel = FileChannel.open(file.toPath(), StandardOpenOption.READ)
    val frameCount: Long = channel.size() / BYTES_PER_STEREO_FRAME
    override val durationSeconds: Double = frameCount.toDouble() / sampleRate

    override fun read(
        startSeconds: Double,
        frames: Int,
        outputSampleRate: Int,
    ): FloatArray = readFrames((startSeconds * outputSampleRate).roundToLong(), frames, outputSampleRate)

    override fun readFrames(
        startFrame: Long,
        frames: Int,
        outputSampleRate: Int,
    ): FloatArray {
        require(outputSampleRate == sampleRate) { "Automix PCM is decoded at the mix rate" }
        val output = FloatArray(frames * 2)
        val first = startFrame.coerceAtLeast(0L)
        val last = (startFrame + frames).coerceAtMost(frameCount)
        if (last <= first) return output
        val buffer = ByteBuffer.allocate(((last - first) * BYTES_PER_STEREO_FRAME).toInt()).order(ByteOrder.LITTLE_ENDIAN)
        var position = first * BYTES_PER_STEREO_FRAME
        while (buffer.hasRemaining()) {
            val read = channel.read(buffer, position)
            if (read < 0) break
            position += read
        }
        buffer.flip()
        val offset = ((first - startFrame) * 2).toInt()
        buffer.asFloatBuffer().get(output, offset, buffer.remaining() / 4)
        return output
    }

    override fun close() = channel.close()
}

/** Streams decoded PCM into a [FileStereoPcm] file. Without a [file] it only counts the frames. */
class AutomixPcmWriter(
    file: File?,
) : Closeable {
    private val output = file?.let { BufferedOutputStream(it.outputStream(), 1 shl 16) }
    private val scratch = ByteBuffer.allocate(1 shl 16).order(ByteOrder.LITTLE_ENDIAN)
    var frames = 0L
        private set

    fun writeStereo(
        interleaved: FloatArray,
        frameCount: Int = interleaved.size / 2,
    ) {
        frames += frameCount
        if (output == null) return
        var offset = 0
        while (offset < frameCount * 2) {
            if (scratch.remaining() < 4) flushScratch()
            val count = minOf(frameCount * 2 - offset, scratch.remaining() / 4)
            scratch.asFloatBuffer().put(interleaved, offset, count)
            scratch.position(scratch.position() + count * 4)
            offset += count
        }
    }

    private fun flushScratch() {
        output?.write(scratch.array(), 0, scratch.position())
        scratch.clear()
    }

    override fun close() {
        flushScratch()
        output?.close()
    }
}

/** Growable mono float buffer for analysis audio. */
class MonoPcmBuffer(
    initialCapacity: Int = AUTOMIX_ANALYSIS_SAMPLE_RATE * 60 * 5,
) {
    private var data = FloatArray(initialCapacity)
    var size = 0
        private set

    fun add(sample: Float) {
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = sample
    }

    fun add(samples: FloatArray) {
        if (size + samples.size > data.size) data = data.copyOf(maxOf(data.size * 2, size + samples.size))
        samples.copyInto(data, size)
        size += samples.size
    }

    /** BeatWeave rejects analysis whose clock differs from the stereo source by more than 2 ms. */
    fun toAnalysisArray(
        stereoFrames: Long,
        stereoRate: Int,
    ): FloatArray = data.copyOf((stereoFrames.toDouble() * AUTOMIX_ANALYSIS_SAMPLE_RATE / stereoRate).roundToInt())
}
