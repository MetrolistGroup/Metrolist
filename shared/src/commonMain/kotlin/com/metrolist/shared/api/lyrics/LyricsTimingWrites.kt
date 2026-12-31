package com.metrolist.shared.api.lyrics

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.milliseconds

data class LyricsTiming(
    val offsetMs: Int,
    val speed: Float,
)

/**
 * Saves lyrics offsets and speeds shortly after the last edit. Lyric loads are tied to the visible song;
 * user edits are tied to their captured video IDs. Call it from the UI dispatcher only.
 */
class LyricsTimingWrites(
    private val scope: CoroutineScope,
    persistOffset: suspend (String, Int) -> Unit,
    persistSpeed: suspend (String, Float) -> Unit,
) {
    private val offsets = PendingWrites(persistOffset)
    private val speeds = PendingWrites(persistSpeed)
    private val writeLock = Mutex()
    private var revision = 0L

    // An edit or its write may finish while storage is reading an older value.
    suspend fun resolve(
        videoId: String,
        readOffset: suspend (String) -> Int,
        readSpeed: suspend (String) -> Float,
    ): LyricsTiming {
        while (true) {
            val readRevision = revision
            val offsetMs = offsets[videoId] ?: readOffset(videoId)
            val speed = speeds[videoId] ?: readSpeed(videoId)
            if (readRevision == revision) return LyricsTiming(offsetMs, speed)
        }
    }

    fun saveOffset(
        videoId: String,
        offsetMs: Int,
    ) = offsets.save(videoId, offsetMs)

    fun saveSpeed(
        videoId: String,
        speed: Float,
    ) = speeds.save(videoId, speed)

    private class PendingWrite<T>(
        val value: T,
        val job: Job,
    )

    private inner class PendingWrites<T : Any>(
        private val persist: suspend (String, T) -> Unit,
    ) {
        private val pending = mutableMapOf<String, PendingWrite<T>>()

        operator fun get(videoId: String): T? = pending[videoId]?.value

        fun save(
            videoId: String,
            value: T,
        ) {
            revision++
            pending[videoId]?.job?.cancel()
            val write =
                scope.launch(start = CoroutineStart.LAZY) {
                    try {
                        delay(150.milliseconds)
                        writeLock.withLock { persist(videoId, value) }
                    } finally {
                        if (pending[videoId]?.job === currentCoroutineContext()[Job]) pending.remove(videoId)
                    }
                }
            pending[videoId] = PendingWrite(value, write)
            write.start()
        }
    }
}
