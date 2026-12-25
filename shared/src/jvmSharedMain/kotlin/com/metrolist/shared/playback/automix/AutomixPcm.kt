package com.metrolist.shared.playback.automix

import org.metrolist.beatweave.StereoPcm
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.WeakHashMap
import kotlin.math.roundToInt
import kotlin.math.roundToLong

const val AUTOMIX_ANALYSIS_SAMPLE_RATE = 22050
private const val BYTES_PER_STEREO_FRAME = 8

/** Coordinate publication, player attachment and removal of evictable Mix audio. */
object AutomixCache {
    // A Media3 source can reopen its path on seek, even after promotion. Keep it for the source's entire lifetime.
    private val readers = WeakHashMap<Any, File>()
    private val pending = mutableSetOf<File>()

    @Volatile var generation = 0L
        private set

    @Synchronized
    fun retain(
        file: File,
        owner: Any,
    ): Boolean {
        if (!file.isFile || file in pending) return false
        readers[owner] = file
        return true
    }

    @Synchronized
    internal fun openPcm(file: File): FileChannel {
        if (!available(file)) throw IOException("Mix audio cleared")
        return file.inputStream().channel.also { readers[it] = file }
    }

    private fun inUse(file: File) = readers.any { (owner, path) -> path == file && (owner !is FileChannel || owner.isOpen) }

    @Synchronized
    fun deleteIfIdle(file: File): Boolean = !inUse(file) && file.delete()

    @Synchronized
    fun publish(
        temp: File,
        target: File,
        expectedGeneration: Long,
    ): Boolean {
        if (generation != expectedGeneration || inUse(target)) return false
        if (!temp.renameTo(target)) return false
        pending.remove(target)
        return true
    }

    // A clear hides attached files immediately. The next lookup or sweep reclaims them once detached.
    @Synchronized
    fun available(
        file: File,
        allowRetained: Boolean = false,
    ): Boolean {
        if (file !in pending) return true
        // The playing track can still supply the outgoing audio for its own next blend.
        if (allowRetained && inUse(file)) return true
        if (deleteIfIdle(file) || !file.exists()) pending.remove(file)
        return false
    }

    private val sources = listOf("automix-sources", "mixing-analysis", "automix/analysis", "automix/preview")
    private val renders = listOf("automix")

    // Desktop download folders can overlap any of these. Only reclaim names written by Mix.
    private const val VIDEO_ID = "[A-Za-z0-9_-]{11}"
    private const val SAFE_ID = "[A-Za-z0-9._-]+"
    private val audioNames =
        mapOf(
            "automix-sources" to Regex("""$VIDEO_ID(?:\.\d+(?:\.tmp)?)?"""),
            "mixing-analysis" to Regex("""$VIDEO_ID(?:\.\d+\.tmp)?"""),
            "analysis" to Regex("""$SAFE_ID\.mono(?:\.tmp)?"""),
            "preview" to Regex("""-?\d+\.f32"""),
            "automix" to Regex("""mix--?\d+\.pcm|$SAFE_ID\.decoding|$SAFE_ID\.(head|tail|blend|eof)@\d+@\d+\.(f32|mono)"""),
        )

    internal fun audioFiles(directory: File): List<File> {
        val pattern = audioNames[directory.name] ?: return emptyList()
        val parent = directory.canonicalFile
        return directory.listFiles().orEmpty().filter {
            pattern.matches(it.name) && it.isFile && it.canonicalFile == File(parent, it.name)
        }
    }

    // Stay within cache directories even when the desktop has a symlink or shares its data and cache roots.
    private fun files(
        root: File,
        directories: List<String>,
    ): List<File> =
        directories.flatMap { name ->
            val dir = File(root, name)
            if (!dir.isDirectory || dir.canonicalFile != File(root.canonicalFile, name)) return@flatMap emptyList()
            audioFiles(dir)
        }

    @Synchronized
    fun size(root: File): Long =
        try {
            pending.removeAll { !it.exists() || deleteIfIdle(it) }
            files(root, sources + renders).sumOf(File::length)
        } catch (_: IOException) {
            0L
        } catch (_: SecurityException) {
            0L
        }

    @Synchronized
    internal fun clear(root: File): Boolean {
        generation++
        return clearFiles(root, sources)
    }

    @Synchronized
    internal fun clearRenders(root: File): Boolean = clearFiles(root, renders)

    private fun clearFiles(
        root: File,
        directories: List<String>,
    ): Boolean =
        try {
            var cleared = true
            files(root, directories).forEach { file ->
                if (inUse(file)) {
                    pending += file
                } else if (file.delete() || !file.exists()) {
                    pending.remove(file)
                } else {
                    cleared = false
                }
            }
            cleared
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        }
}

/** Interleaved little-endian float32 stereo PCM on disk. Positional reads are thread-safe. */
class FileStereoPcm(
    val file: File,
    val sampleRate: Int,
) : StereoPcm,
    Closeable {
    private val channel = AutomixCache.openPcm(file)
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
        val bytes = scratch.position()
        scratch.clear()
        output?.write(scratch.array(), 0, bytes)
    }

    override fun close() {
        output.use { flushScratch() }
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
