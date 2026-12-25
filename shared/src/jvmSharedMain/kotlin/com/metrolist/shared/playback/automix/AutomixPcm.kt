package com.metrolist.shared.playback.automix

import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.util.WeakHashMap
import kotlin.math.roundToInt
import kotlin.math.roundToLong

const val AUTOMIX_ANALYSIS_SAMPLE_RATE = 22050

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

    private val sources = listOf("automix-sources", "mixing-analysis")
    private val renders = listOf("automix")

    // Desktop download folders can overlap any of these. Only reclaim names written by Mix.
    private const val VIDEO_ID = "[A-Za-z0-9_-]{11}"
    private val audioNames =
        mapOf(
            "automix-sources" to Regex("""$VIDEO_ID(?:\.\d+(?:\.tmp)?)?"""),
            "mixing-analysis" to Regex("""$VIDEO_ID(?:\.\d+\.tmp)?"""),
            "automix" to Regex("""mix--?\d+\.pcm"""),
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

internal fun safeFileName(id: String) = id.replace(Regex("[^A-Za-z0-9._-]"), "_")

/** A decoded part of a song in memory: interleaved 16-bit stereo on the song's own frames, silent outside the part. */
internal class SongPcm(
    val sampleRate: Int,
    startSeconds: Double,
) {
    val startFrame = (startSeconds * sampleRate).roundToLong()
    private var samples = ShortArray(sampleRate * 2 * 60)
    private var size = 0
    val endFrame get() = startFrame + size / 2

    fun add(block: ShortArray) {
        if (size + block.size > samples.size) samples = samples.copyOf(maxOf(samples.size * 3 / 2, size + block.size))
        block.copyInto(samples, size)
        size += block.size
    }

    fun read(
        frame: Long,
        count: Int,
    ): FloatArray {
        val output = FloatArray(count * 2)
        val from = ((frame - startFrame) * 2).coerceIn(-output.size.toLong(), size.toLong()).toInt()
        for (i in maxOf(0, -from) until minOf(output.size, size - from)) output[i] = samples[from + i] / 32768f
        return output
    }

    fun mono() = FloatArray(size / 2) { (samples[2 * it] + samples[2 * it + 1]) / 65536f }
}

/** Growable mono float buffer for analysis audio. */
class MonoPcmBuffer {
    private var data = FloatArray(AUTOMIX_ANALYSIS_SAMPLE_RATE * 60 * 5)
    var size = 0
        private set

    fun add(sample: Float) {
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = sample
    }

    /** BeatWeave rejects analysis whose clock differs from the stereo source by more than 2 ms. */
    fun toAnalysisArray(
        stereoFrames: Long,
        stereoRate: Int,
    ): FloatArray = data.copyOf((stereoFrames.toDouble() * AUTOMIX_ANALYSIS_SAMPLE_RATE / stereoRate).roundToInt())
}
