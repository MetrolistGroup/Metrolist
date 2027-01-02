package com.metrolist.shared.cast

import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.MusicQueueEntry
import com.metrolist.shared.playback.remote.PlaybackReceiver
import com.metrolist.shared.playback.remote.PlaybackStatus
import com.metrolist.shared.playback.remote.ReceiverMedia
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.coroutines.flow.StateFlow

data class CastMedia(
    val title: String,
    val artworkUrl: String?,
    val resource: PlaybackResource,
    val durationMs: Long,
    val artist: String? = null,
    val album: String? = null,
    val queueEntry: MusicQueueEntry? = null,
) {
    constructor(
        song: SongItem,
        artworkUrl: String?,
        resource: PlaybackResource,
        durationMs: Long,
        queueEntry: MusicQueueEntry? = null,
    ) : this(
        song.title,
        artworkUrl,
        resource,
        // A song started while casting has no prepared local player, so the caller's duration can be 0.
        durationMs.takeIf { it > 0L }
            ?: resource.durationSeconds?.takeIf { it > 0L }?.times(1_000L)
            ?: song.duration?.takeIf { it > 0L }?.times(1_000L)
            ?: 0L,
        song.artists.joinToString(", ") { it.name }.takeIf(String::isNotBlank),
        song.album?.name,
        queueEntry,
    )

    internal fun forReceiver(
        url: String,
        contentLengthBytes: Long? = resource.contentLengthBytes,
    ): ReceiverMedia =
        ReceiverMedia(
            url,
            requireNotNull(resource.mimeType).substringBefore(';').trim(),
            contentLengthBytes,
            durationMs,
            title,
            artworkUrl,
            artist,
            album,
        )
}

internal data class CastSessionState(
    val connected: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float = 1f,
    val hasEnded: Boolean = false,
    val mediaGeneration: Long = 0L,
    /** Set when playback moved to a receiver other than the one the session was opened with. */
    val movedTo: CastDevice? = null,
    /** Why the session closed, when it is known. */
    val failure: CastError? = null,
)

internal interface CastSession : PlaybackReceiver {
    override suspend fun status(): PlaybackStatus =
        state.value.run { PlaybackStatus(isPlaying, positionMs, durationMs, volume, isBuffering) }

    override suspend fun setPlaying(playing: Boolean) = if (playing) play() else pause()

    val state: StateFlow<CastSessionState>

    suspend fun play()

    suspend fun pause()
}
