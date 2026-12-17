package com.metrolist.shared.db.entities

data class EpisodeListeningProgress(
    val id: String,
    val duration: Int,
    val playbackPosition: Long?,
    val isPlayed: Boolean?,
    val hasHistory: Boolean,
) {
    val hasStarted: Boolean get() = isPlayed == true || hasHistory || (playbackPosition ?: 0) > 0

    fun isComplete(durationSeconds: Long? = null): Boolean =
        when (isPlayed) {
            true -> true
            false -> false
            null -> isEpisodeComplete(playbackPosition, (durationSeconds?.takeIf { it > 0 } ?: duration.toLong()) * 1000L)
        }

    fun fraction(durationSeconds: Long? = null): Float? {
        if (isPlayed == true) return 1f
        if (isPlayed == false) return null
        val seconds = durationSeconds?.takeIf { it > 0 } ?: duration.toLong()
        val position = playbackPosition?.takeIf { it > 0 } ?: return null
        if (seconds <= 0) return null
        return (position.toDouble() / (seconds.toDouble() * 1000)).toFloat().coerceIn(0f, 1f)
    }
}

fun EpisodeListeningProgress?.isEpisodePlayed(
    durationSeconds: Long? = null,
    serverProgressPercent: Int? = null,
): Boolean =
    when {
        this?.isPlayed == false -> false

        this?.isComplete(durationSeconds) == true -> true

        // Local progress is authoritative over the stale server completion after an unplayed
        // override is cleared; the user re-started the episode and has not finished it yet.
        (this?.playbackPosition ?: 0L) > 0L -> false

        else -> serverProgressPercent != null && serverProgressPercent >= 100
    }

fun isEpisodeComplete(
    positionMs: Long?,
    durationMs: Long,
): Boolean =
    positionMs != null && positionMs > 0L && durationMs > 0L &&
        durationMs - positionMs < 30_000L
