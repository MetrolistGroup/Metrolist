package com.metrolist.desktop.state.playback

import com.metrolist.desktop.history.HistoryRepository
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.ListeningHistoryClock
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class DesktopPlaybackHistory(
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val record: suspend (SongItem, Long) -> Unit = { song, playTimeMs ->
        HistoryRepository.recordPlay(song, playTimeMs = playTimeMs)
    },
) {
    var currentSongId: String? = null
        private set
    var currentSong: SongItem? = null
        private set
    private var pendingReplayGeneration: Long? = null
    private var clock = ListeningHistoryClock(nowMs)

    // The outgoing song keeps its own session while it fades out under the promoted track.
    private var tailSong: SongItem? = null
    private var tailClock: ListeningHistoryClock? = null
    private var playing = false
    private var closed = false
    private val finalization = Mutex()

    // Device Connect resets the session off the main thread, so no reset can land on a clock mid-handoff.
    @Synchronized
    fun elapsedMs(): Long? = currentSongId?.let { clock.elapsedMs() }

    @Synchronized
    fun onPlayingChanged(isPlaying: Boolean) {
        if (closed) return
        playing = isPlaying
        clock.update(playing, Settings.shared.pauseListenHistory)
    }

    @Synchronized
    fun onHistoryPausedChanged(paused: Boolean) {
        if (closed) return
        clock.update(playing, paused)
        tailClock?.setHistoryPaused(paused)
    }

    @Synchronized
    fun reset(
        songId: String?,
        song: SongItem?,
    ) {
        if (closed) return
        pendingReplayGeneration = null
        currentSongId = songId
        currentSong = song
        clock.reset()
        playing = false
    }

    // A retry can inherit only the immediately preceding selection, before its history session starts.
    @Synchronized
    fun selectPlayback(
        songId: String,
        generation: Long,
        resumeCurrent: Boolean,
    ): Boolean {
        val replay = songId == currentSongId && (!resumeCurrent || pendingReplayGeneration == generation - 1)
        pendingReplayGeneration = generation.takeIf { replay }
        return replay
    }

    @Synchronized
    fun cancelReplay(generation: Long) {
        if (pendingReplayGeneration == generation) pendingReplayGeneration = null
    }

    @Synchronized
    fun updateMetadata(song: SongItem) {
        if (song.id != currentSongId) return
        currentSong = song.copy(queuePlaylist = currentSong?.queuePlaylist, sourcePlaylistId = currentSong?.sourcePlaylistId)
    }

    @Synchronized
    fun restart(
        song: SongItem,
        isPlaying: Boolean,
    ): Pair<SongItem, Long>? {
        val previous = currentSong?.let { it to (elapsedMs() ?: 0L) }
        reset(song.id, song)
        onPlayingChanged(isPlaying)
        return previous
    }

    suspend fun finalizeSession(
        nextSong: SongItem? = null,
        isPlaying: () -> Boolean,
        reportingEnabled: Boolean,
        minDurationMs: Long,
        pauseHistory: Boolean,
        close: Boolean = false,
        replayGeneration: Long? = null,
        // The fading-out player's played-audio reading when the outgoing song keeps fading out as a tail.
        tailPlayedMs: (() -> Long)? = null,
    ) = finalization.withLock {
        val (song, elapsed, tail) =
            synchronized(this) {
                if (closed || (replayGeneration != null && pendingReplayGeneration != replayGeneration)) return@withLock
                val song = currentSong
                val elapsed = elapsedMs() ?: 0L
                val tail = if (close) takeTail() else null
                val playing = nextSong != null && isPlaying()
                if (tailPlayedMs != null && !close && song != null && tailSong == null) {
                    tailSong = song
                    // The wall clock stops where the player reading starts, so no interval is counted twice.
                    tailClock = clock.also { it.followPlayed(tailPlayedMs) }
                    clock = ListeningHistoryClock(nowMs)
                    reset(nextSong?.id, nextSong)
                    onPlayingChanged(playing)
                    return@withLock
                }
                reset(nextSong?.id, nextSong)
                onPlayingChanged(playing)
                closed = close
                Triple(song, elapsed, tail)
            }
        withContext(NonCancellable) {
            // A failed tail write must not cost the current song its own entry.
            try {
                tail?.let { (tailSong, tailElapsed) ->
                    recordPreviousSong(tailSong, tailElapsed, reportingEnabled, minDurationMs, pauseHistory)
                }
            } finally {
                recordPreviousSong(song, elapsed, reportingEnabled, minDurationMs, pauseHistory)
            }
        }
    }

    /** Detaches the finished tail session without suspending, so a following fade cannot replace it first. */
    @Synchronized
    fun takeTail(): Pair<SongItem, Long>? {
        val song = tailSong ?: return null
        val elapsed = tailClock?.elapsedMs() ?: 0L
        tailSong = null
        tailClock = null
        return song to elapsed
    }

    suspend fun recordPreviousSong(
        song: SongItem?,
        elapsedMs: Long,
        reportingEnabled: Boolean,
        minDurationMs: Long,
        pauseHistory: Boolean,
    ) {
        val playedSong = song ?: return
        if (!reportingEnabled || elapsedMs < minDurationMs || pauseHistory) return
        Logger.i("DeviceConnectReporting", "local-history attempt")
        try {
            withContext(Dispatchers.IO) { record(playedSong, elapsedMs) }
            Logger.i("DeviceConnectReporting", "local-history outcome=success")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Logger.w("DeviceConnectReporting", "local-history outcome=failure type=${error::class.simpleName}")
        }
    }
}
