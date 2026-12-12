package com.metrolist.shared.youtube.playback

import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.PlaybackFailureCategory

interface StreamResolver {
    /**
     * [keepCanonicalMedia] keeps the requested [videoId] as the audio source, for synchronized sessions where
     * every participant must play the same media.
     */
    suspend fun resolve(
        videoId: String,
        hints: ContentHints = ContentHints(),
        audioQuality: AudioQuality = AudioQuality.AUTO,
        sourceSong: SongItem? = null,
        keepCanonicalMedia: Boolean = false,
    ): PlaybackResource

    suspend fun refresh(
        videoId: String,
        hints: ContentHints = ContentHints(),
        audioQuality: AudioQuality = AudioQuality.AUTO,
        sourceSong: SongItem? = null,
        keepCanonicalMedia: Boolean = false,
    ): PlaybackResource

    suspend fun resolveRemote(
        videoId: String,
        hints: ContentHints,
        audioQuality: AudioQuality,
        sourceSong: SongItem? = null,
        refresh: Boolean = false,
        excludedProfiles: Set<String> = emptySet(),
        keepCanonicalMedia: Boolean = false,
    ): PlaybackResource =
        if (refresh) {
            refresh(videoId, hints, audioQuality, sourceSong, keepCanonicalMedia)
        } else {
            resolve(videoId, hints, audioQuality, sourceSong, keepCanonicalMedia)
        }

    suspend fun prewarm() {}

    suspend fun clearPlaybackFailures(videoId: String) {}

    suspend fun invalidateNetworkScope(state: PlaybackNetworkState) {}

    /** Drops outage backoff tripped while the platform restricted background network access. */
    suspend fun resetExtractionBackoff() {}

    suspend fun invalidateAttestation() {}

    suspend fun refreshPlayerConfigAfterStreamRejection(): Boolean = false

    suspend fun close() {}

    suspend fun reportPlaybackFailure(
        videoId: String,
        clientName: String?,
        responseCode: Int?,
        profileId: String? = null,
        hints: ContentHints = ContentHints(),
        category: PlaybackFailureCategory = PlaybackFailureCategory.UNKNOWN,
    ) {}

    suspend fun reportPlaybackSuccess(
        profileId: String?,
        hints: ContentHints = ContentHints(),
    ) {}
}
