package com.metrolist.shared.playback.remote

/** Controls one playback target. Positions are milliseconds and volume is in 0..1. */
interface RemotePlayback {
    suspend fun status(): PlaybackStatus

    suspend fun setPlaying(playing: Boolean)

    suspend fun seekTo(positionMs: Long)

    suspend fun setVolume(volume: Float)
}

data class PlaybackStatus(
    val playing: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val volume: Float?,
    val buffering: Boolean,
)

interface VariableSpeedPlayback : RemotePlayback {
    suspend fun setSpeed(speed: Float)
}

interface QueuePlayback : VariableSpeedPlayback {
    suspend fun skipToNext()

    suspend fun skipToPrevious()
}

/** Receiver metadata contains only the session URL. Source credentials and files stay with the sender. */
data class ReceiverMedia internal constructor(
    val url: String,
    val mimeType: String,
    val contentLengthBytes: Long?,
    val durationMs: Long,
    val title: String,
    val artworkUrl: String?,
    val artist: String?,
    val album: String?,
) {
    override fun toString(): String = "ReceiverMedia(mimeType=$mimeType, durationMs=$durationMs)"
}

interface PlaybackReceiver : RemotePlayback {
    suspend fun load(
        media: ReceiverMedia,
        positionMs: Long,
        autoplay: Boolean,
        volume: Float,
        mediaGeneration: Long,
    )

    suspend fun stop()

    fun close()
}
