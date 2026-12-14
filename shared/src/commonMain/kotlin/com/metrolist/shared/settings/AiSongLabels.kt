package com.metrolist.shared.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.metrolist.shared.api.fetchYouTubeAiLabel
import com.metrolist.shared.youtube.playback.ExtractionCooldown
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
    private val checked = linkedMapOf<String, TimeMark>()
    private val requests = Semaphore(3)
    private val cooldown = ExtractionCooldown()
    private val locks = Array(32) { Mutex() }

    val hiddenIds: Set<String> get() = if (Settings.shared.blockAiSlopArtists) tagged else emptySet()

    suspend fun checkVisibleSong(id: String) {
        locks[id.hashCode().mod(locks.size)].withLock {
            if (id in tagged || checked[id]?.hasNotPassedNow() == true) return
            requests.withPermit {
                if (!Settings.shared.blockAiSlopArtists || !PlaybackNetworkStateStore.current.connected) return
                val result =
                    try {
                        withContext(Dispatchers.Default) { cooldown.run { fetchYouTubeAiLabel(id) } }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
                if (result == true) {
                    tagged = tagged + id
                    BlockedContent.notifyChanged()
                } else {
                    checked.remove(id)
                    checked[id] = TimeSource.Monotonic.markNow() + if (result == null) 1.minutes else 1.hours
                    if (checked.size > 4096) checked.remove(checked.keys.first())
                }
            }
        }
    }
}
