package com.metrolist.shared.playback

class ListeningHistoryClock(
    private val nowMs: () -> Long,
) {
    private var startedAtMs: Long? = null
    private var accumulatedMs = 0L
    private var playing = false
    private var historyPaused = false
    private var playedMs: (() -> Long)? = null
    private var lastPlayedMs = 0L

    fun update(
        playing: Boolean,
        historyPaused: Boolean,
    ) {
        // Time played up to this boundary counts under the pause setting it was played with.
        drainPlayed()
        this.playing = playing
        this.historyPaused = historyPaused
        val now = nowMs()
        startedAtMs?.let { accumulatedMs += (now - it).coerceAtLeast(0L) }
        startedAtMs = now.takeIf { playing && !historyPaused && playedMs == null }
    }

    fun setHistoryPaused(paused: Boolean) = update(playing, paused)

    /**
     * Stops the wall clock and from here counts only what [playedMs], a player's running total of audio actually
     * played, adds. The total is read now and at every later boundary, so no interval is counted twice or under
     * the wrong pause setting.
     */
    fun followPlayed(playedMs: () -> Long) {
        update(false, historyPaused)
        this.playedMs = playedMs
        lastPlayedMs = playedMs()
    }

    private fun drainPlayed() {
        val totalMs = playedMs?.invoke() ?: return
        if (!historyPaused) accumulatedMs += (totalMs - lastPlayedMs).coerceAtLeast(0L)
        lastPlayedMs = maxOf(lastPlayedMs, totalMs)
    }

    fun elapsedMs(): Long {
        drainPlayed()
        return accumulatedMs + (startedAtMs?.let { (nowMs() - it).coerceAtLeast(0L) } ?: 0L)
    }

    fun reset() {
        startedAtMs = null
        accumulatedMs = 0L
        playing = false
        playedMs = null
        lastPlayedMs = 0L
    }
}
