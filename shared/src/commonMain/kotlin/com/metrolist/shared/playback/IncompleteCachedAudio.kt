package com.metrolist.shared.playback

import kotlinx.io.IOException

private const val CACHED_AUDIO_END_TOLERANCE_MS = 5_000L

/** Profile id of playback resources served from the song cache or downloads. */
const val CACHED_AUDIO_PROFILE_ID = "cached-audio"

/** A cached file ended before its container's duration, so the rest of the track was never stored. */
class IncompleteCachedAudioException(
    positionMs: Long,
    durationMs: Long,
) : IOException("Cached audio ended at ${positionMs}ms of ${durationMs}ms")

/**
 * A truncated file keeps the full duration in its container header, so playback ending well before it means
 * missing media. The song's metadata duration must agree, which keeps shorter audio counterparts of a video from
 * counting as truncated.
 */
fun cachedAudioEndedEarly(
    positionMs: Long,
    containerDurationMs: Long,
    songDurationMs: Long?,
): Boolean {
    fun before(durationMs: Long) = positionMs < durationMs - maxOf(CACHED_AUDIO_END_TOLERANCE_MS, durationMs / 50)
    return positionMs >= 0L && containerDurationMs > 0L && before(containerDurationMs) &&
        (songDurationMs == null || songDurationMs <= 0L || before(songDurationMs))
}
