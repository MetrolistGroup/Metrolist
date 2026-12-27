package com.metrolist.shared.playback.automix

import com.metrolist.shared.playback.loudnessEnvelope
import java.io.File
import java.util.WeakHashMap
import kotlin.math.roundToInt
import kotlin.math.roundToLong

const val AUTOMIX_ANALYSIS_SAMPLE_RATE = 22050

private const val KEPT_SONGS = 4
private const val STALE_DOWNLOAD_MS = 60 * 60 * 1_000L

/** Timestamp of a cleared file that a player still reads. */
private const val CLEARED = 0L

/** Complete songs for analysis and blends, for when the song cache has none. */
object AutomixCache {
    // Media3 can reopen a source's file on seek, even after promotion. Keep it for the source's entire lifetime.
    private val readers = WeakHashMap<Any, File>()

    // A desktop download folder can overlap this one. Only touch names written by Mix.
    private val songName = Regex("""[A-Za-z0-9_-]{11}(?:\.\d+)?(?:\.tmp)?""")

    fun directory(root: File) = File(root, "automix-sources")

    private fun songs(root: File) = directory(root).listFiles().orEmpty().filter { songName.matches(it.name) && it.isFile }

    private fun delete(file: File) = file.delete() || !file.exists()

    @Synchronized
    fun retain(
        file: File,
        owner: Any,
    ): Boolean = file.isFile.also { if (it) readers[owner] = file }

    /** Keeps the newest songs, downloads that may still be running and files a player reads. */
    @Synchronized
    fun trim(root: File) {
        val stale = System.currentTimeMillis() - STALE_DOWNLOAD_MS
        songs(root)
            .filter { !it.name.endsWith(".tmp") || it.lastModified() < stale }
            .sortedByDescending(File::lastModified)
            .filterIndexed { index, file -> index >= KEPT_SONGS || file.lastModified() == CLEARED }
            .filter { it !in readers.values }
            .forEach(::delete)
    }

    fun size(root: File): Long = songs(root).sumOf(File::length)

    /** False when a file could not be deleted. One that a player still reads goes with a later [trim], unless a mix uses it again. */
    @Synchronized
    fun clear(root: File): Boolean =
        songs(root)
            .map { if (it in readers.values) it.setLastModified(CLEARED) else delete(it) }
            .all { it }
}

internal fun safeFileName(id: String) = id.replace(Regex("[^A-Za-z0-9._-]"), "_")

// Room for a decoder that returns slightly more than was asked for. Growing would hold two copies of the audio at once.
private const val SPARE_PCM_SECONDS = 0.5

/**
 * A decoded part of a song in memory, about [seconds] long: interleaved 16-bit stereo on the song's own frames, silent
 * outside the part.
 */
internal class SongPcm(
    val sampleRate: Int,
    startSeconds: Double,
    seconds: Double,
) {
    val startFrame = (startSeconds * sampleRate).roundToLong()
    private var samples = ShortArray(((seconds + SPARE_PCM_SECONDS) * sampleRate).roundToInt() * 2)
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

    fun loudness() = loudnessEnvelope(size / 2, sampleRate) { (samples[2 * it] + samples[2 * it + 1]) / 65536f }
}

private const val MONO_BLOCK_BITS = 18
private const val MONO_BLOCK = 1 shl MONO_BLOCK_BITS

/**
 * A whole song as 16-bit mono at [AUTOMIX_ANALYSIS_SAMPLE_RATE], 2.6 MB per minute. It sits on the heap next to the player
 * and the UI, and phones may cap that heap at 128 MB, so it grows by blocks and never copies what it already has.
 */
internal class MonoPcm {
    private val blocks = ArrayList<ShortArray>()
    private var last = ShortArray(0)
    var size = 0
        private set

    fun add(sample: Short) {
        val index = size and (MONO_BLOCK - 1)
        if (index == 0) last = ShortArray(MONO_BLOCK).also(blocks::add)
        last[index] = sample
        size++
    }

    /** Ends where the stereo source does. BeatWeave rejects analysis whose clock differs from it by more than 2 ms. */
    fun alignTo(
        stereoFrames: Long,
        stereoRate: Int,
    ) {
        val target = (stereoFrames.toDouble() * AUTOMIX_ANALYSIS_SAMPLE_RATE / stereoRate).roundToInt()
        while (size < target) add(0)
        size = target
    }

    operator fun get(index: Int): Float = blocks[index shr MONO_BLOCK_BITS][index and (MONO_BLOCK - 1)] / 32768f

    fun read(
        from: Int,
        to: Int,
    ) = FloatArray(to - from) { this[from + it] }

    /** All samples in one array, for the pass that needs that. Empties this buffer, so only one copy stays in memory. */
    fun drain(): FloatArray {
        val samples = read(0, size)
        blocks.clear()
        last = ShortArray(0)
        size = 0
        return samples
    }
}
