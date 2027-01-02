package com.metrolist.shared.playback.remote

import com.metrolist.shared.cast.CastState
import com.metrolist.shared.cast.forQueueEntry
import com.metrolist.shared.model.RepeatMode
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.MusicQueueState
import com.metrolist.shared.playback.SleepTimerState
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.playback.PlaybackController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

data class RemotePlayerState(
    val currentSong: SongItem?,
    val status: PlaybackStatus,
    val queue: MusicQueueState,
    val queueTitle: String?,
    val isShuffled: Boolean,
    val repeatMode: RepeatMode,
    val playbackSpeed: Float,
    val sleepTimerState: SleepTimerState,
)

/** User commands enter here. Applying a peer's state uses its own target to avoid sending it back. */
class RemotePlayer(
    private val player: PlaybackController,
) : QueuePlayback {
    private suspend fun <T> onPlayer(block: PlaybackController.() -> T): T = withContext(Dispatchers.Main.immediate) { player.block() }

    suspend fun snapshot(): RemotePlayerState =
        onPlayer {
            val state = currentPlaybackState()
            val queue = currentQueueState()
            val cast = state.castState.forQueueEntry(queue)
            RemotePlayerState(
                currentSong = queue.entries.getOrNull(queue.currentIndex)?.song ?: state.currentSong,
                status =
                    cast?.playbackStatus() ?: PlaybackStatus(
                        state.isPlaying,
                        state.positionMs,
                        state.durationMs,
                        playbackVolume?.value,
                        state.isLoading,
                    ),
                queue = queue,
                queueTitle = state.queueTitle,
                isShuffled = state.isShuffled,
                repeatMode = state.repeatMode,
                playbackSpeed = state.playbackSpeed,
                sleepTimerState = state.sleepTimerState,
            )
        }

    override suspend fun status(): PlaybackStatus = snapshot().status

    private suspend fun command(
        confirmed: (CastState, CastState) -> Boolean,
        applyCommand: PlaybackController.() -> Unit,
    ) {
        val updates = player.castUpdates
        val before =
            onPlayer {
                val cast = updates?.value
                applyCommand()
                cast
            }
        if (updates == null || before == null || !before.isConnected) return
        // Cast commands return before the receiver reports its state. Never invent an acknowledgement.
        withTimeoutOrNull(300L) {
            updates.first { current ->
                !current.isConnected || current.device != before.device ||
                    current.mediaGeneration != before.mediaGeneration || confirmed(before, current)
            }
        }
    }

    override suspend fun setPlaying(playing: Boolean) =
        command({ _, current -> current.isPlaying == playing }) {
            if (playing) resumePlayback() else pausePlayback()
        }

    suspend fun toggle() = command({ before, current -> before.isPlaying != current.isPlaying }) { togglePlayPause() }

    override suspend fun skipToNext() = command(::trackChanged) { skipToNext() }

    override suspend fun skipToPrevious() = command(::trackChanged) { skipToPrevious() }

    private fun trackChanged(
        before: CastState,
        current: CastState,
    ) = before.queueEntry?.key != current.queueEntry?.key || before.seekGeneration != current.seekGeneration

    override suspend fun seekTo(positionMs: Long) = configure(positionMs = positionMs)

    override suspend fun setVolume(volume: Float) = configure(volume = volume)

    override suspend fun setSpeed(speed: Float) = configure(speed = speed)

    suspend fun configure(
        volume: Float? = null,
        speed: Float? = null,
        shuffle: Boolean? = null,
        repeat: RepeatMode? = null,
        positionMs: Long? = null,
    ) {
        val level = volume?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
        command({ before, current ->
            (level == null || abs(current.volume - level) < 0.005f) &&
                (positionMs == null || current.seekGeneration != before.seekGeneration)
        }) {
            if (level != null) setPlaybackVolume(level)
            if (speed != null && speed.isFinite()) setPlaybackSpeed(speed.coerceIn(0.5f, 2f))
            if (shuffle != null && shuffle != currentPlaybackState().isShuffled) toggleShuffle()
            if (repeat != null) setRepeatMode(repeat)
            if (positionMs != null) seekTo(positionMs.coerceAtLeast(0L))
        }
    }

    suspend fun startRadio(song: SongItem) = onPlayer { startRadio(song) }

    suspend fun setSleepTimer(
        durationMs: Long? = null,
        afterQueue: Boolean = false,
    ) = onPlayer {
        val defaults = Settings.shared.sleepTimerDefaults
        when {
            durationMs == 0L -> cancelSleepTimer()
            durationMs != null -> startSleepTimer(durationMs, defaults.fadeOut, defaults.finishCurrentSong)
            afterQueue -> stopSleepTimerAtEndOfPlaylist(defaults.fadeOut)
            else -> stopSleepTimerAfterCurrentSong(defaults.fadeOut)
        }
    }

    private var nextPlayId = 0L
    private var appliedPlayId = 0L
    private var appliedGeneration: Long? = null

    /** A later selection wins even if its lookup finishes first. Null means a newer selection won. */
    suspend fun play(
        shuffle: Boolean,
        resolve: suspend () -> List<SongItem>,
    ): Int? {
        val (requestId, initialGeneration) = onPlayer { (++nextPlayId) to explicitPlaybackGeneration }
        val playable = BlockedContent.filterPlayableSongs(resolve())
        if (playable.isEmpty()) return 0
        return onPlayer {
            val current = explicitPlaybackGeneration
            if (requestId <= appliedPlayId || (current != initialGeneration && current != appliedGeneration)) {
                return@onPlayer null
            }
            val generation = reserveExplicitPlaybackGeneration()
            appliedPlayId = requestId
            appliedGeneration = generation
            playQueueAtGeneration(generation, playable, shuffle)
            playable.size
        }
    }

    suspend fun queue(): MusicQueueState = onPlayer { currentQueueState() }

    suspend fun add(
        songs: List<SongItem>,
        next: Boolean,
    ) = onPlayer { if (next) playNext(songs) else addToQueue(songs) }

    suspend fun remove(keys: Set<Long>): Boolean =
        onPlayer {
            val entries = currentQueueState().entries
            val indices = entries.indices.filterTo(mutableSetOf()) { entries[it].key in keys }
            indices.size == keys.size && indices.isNotEmpty() && removeQueueItems(indices) != null
        }

    suspend fun clearUpcomingAndHistory(): Boolean =
        onPlayer {
            val queue = currentQueueState()
            val others = queue.entries.indices.toSet() - queue.currentIndex
            others.isEmpty() || removeQueueItems(others) != null
        }

    suspend fun move(
        key: Long,
        index: Int,
    ): Boolean =
        onPlayer {
            val entries = currentQueueState().entries
            val from = entries.indexOfFirst { it.key == key }
            if (from < 0 || index !in entries.indices || remoteQueueLocked) return@onPlayer false
            if (from != index) moveQueueItem(from, index)
            true
        }

    suspend fun playEntry(key: Long): Boolean =
        onPlayer {
            !remoteQueueLocked && playRemoteQueueEntry(key)
        }
}
