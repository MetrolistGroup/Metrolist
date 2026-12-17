package com.metrolist.shared.playback

import com.metrolist.shared.model.SongItem

data class QueuePlaybackRequest(
    val requestId: Long,
    val song: SongItem,
    val positionMs: Long = 0L,
    val resumePlayback: Boolean = true,
    // Set by Previous so a track that cannot play offline is skipped further back instead of forward again.
    val backward: Boolean = false,
    // Normal queue changes preserve the receiver's current playback state.
    val castAutoplay: Boolean? = null,
)
