package com.metrolist.shared.playback.automix

import java.io.File
import java.util.WeakHashMap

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
