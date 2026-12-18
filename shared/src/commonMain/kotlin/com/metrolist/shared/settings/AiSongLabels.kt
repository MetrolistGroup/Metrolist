package com.metrolist.shared.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import com.metrolist.shared.api.fetchYouTubeAiLabel
import com.metrolist.shared.youtube.playback.ExtractionCooldown
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

internal object AiSongLabels {
    // Keep browsing history out of preferences and backups. Only positive results invalidate visible lists.
    private var tagged by mutableStateOf(emptySet<String>())

    private data class Check(
        val expiresAt: TimeMark,
        val failed: Boolean,
    )

    private val checkedLock = SynchronizedObject()
    private val checked = linkedMapOf<String, Check>()
    private val requests = Semaphore(3)
    private val cooldown = ExtractionCooldown()
    private val locks = Array(32) { Mutex() }

    val labeledIds: Set<String> get() = if (Settings.shared.blockAiSlopArtists) tagged else emptySet()

    fun isFreshlyChecked(id: String): Boolean =
        synchronized(checkedLock) {
            val cached = checked[id]
            cached != null && !cached.failed && cached.expiresAt.hasNotPassedNow()
        }

    suspend fun checkVisibleSong(id: String) {
        val retryAt = checkSong(id)
        if (retryAt != null) {
            // Retry once while this row remains visible, without holding a lock or request permit.
            delay(-retryAt.elapsedNow())
            checkSong(id)
        }
    }

    private suspend fun checkSong(id: String): TimeMark? {
        PlaybackNetworkStateStore.state.first { it.connected }
        return locks[id.hashCode().mod(locks.size)].withLock {
            val cached = synchronized(checkedLock) { checked[id] }
            when {
                id in tagged -> null
                cached != null && cached.expiresAt.hasNotPassedNow() -> cached.expiresAt.takeIf { cached.failed }
                else -> requests.withPermit { checkUncachedSong(id) }
            }
        }
    }

    private suspend fun checkUncachedSong(id: String): TimeMark? {
        if (!Settings.shared.blockAiSlopArtists) return null
        if (!PlaybackNetworkStateStore.current.connected) return TimeSource.Monotonic.markNow()
        val result =
            try {
                withContext(Dispatchers.Default) { cooldown.run { fetchYouTubeAiLabel(id) } }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
        if (result == true) {
            Snapshot.withMutableSnapshot { tagged = tagged + id }
            BlockedContent.notifyChanged()
            return null
        }
        val expiresAt = TimeSource.Monotonic.markNow() + if (result == null) 1.minutes else 1.hours
        synchronized(checkedLock) {
            checked.remove(id)
            checked[id] = Check(expiresAt, failed = result == null)
            if (checked.size > 4096) checked.remove(checked.keys.first())
        }
        return expiresAt.takeIf { result == null }
    }
}
