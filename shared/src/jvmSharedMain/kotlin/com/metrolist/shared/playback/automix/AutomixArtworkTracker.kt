package com.metrolist.shared.playback.automix

import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.previewThumbnailUrl
import com.metrolist.shared.playback.MusicQueueEntry
import com.metrolist.shared.playback.MusicQueueState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the player and its queue are doing right now. */
class AutomixPlayback(
    val instanceId: Long,
    val song: SongItem?,
    val queue: MusicQueueState,
    val positionMs: Long,
    val durationMs: Long,
    val nextDurationMs: Long,
    val isPlaying: Boolean,
    val speed: Float,
) {
    internal val current get() = queue.entries.getOrNull(queue.currentIndex)
    internal val next get() = queue.entries.getOrNull(queue.currentIndex + 1)
}

/**
 * Keeps a rendered splice's artwork tied to the exact playback and queue occurrences it belongs to, including when a song
 * appears twice. The queue may hold a different song id than playback when playback swapped in an audio counterpart.
 */
class AutomixArtworkTracker(
    private val playback: () -> AutomixPlayback,
) {
    private class Armed(
        val instanceId: Long,
        val outgoing: MusicQueueEntry,
        val incoming: MusicQueueEntry,
        var artwork: AutomixArtworkState,
    )

    /** An acknowledged natural handoff, retained so a UI collector cannot miss the final clock tick. */
    private class Completed(
        val instanceId: Long,
        val incomingKey: Long,
        val incomingPositionMs: Long,
        artwork: AutomixArtworkState,
    ) {
        val artwork = artwork.copy(positionMs = artwork.endMs, isComplete = true)
        val elapsedBeforeHandoffMs = (maxOf(artwork.handoffMs, artwork.positionMs) - artwork.endMs).coerceAtLeast(0L)
        var elapsedMs = elapsedBeforeHandoffMs
    }

    private var armed: Armed? = null
    private var completed: Completed? = null
    private val _state = MutableStateFlow<AutomixArtworkState?>(null)
    val state = _state.asStateFlow()

    private fun MusicQueueEntry?.isSameAs(other: MusicQueueEntry) = this != null && key == other.key && song.id == other.song.id

    @Synchronized
    fun arm(
        transition: AutomixTransition,
        nextSong: SongItem,
        mixingOrigin: String,
        instanceId: Long,
    ) {
        val now = playback()
        val song = now.song ?: return
        val outgoing = now.current ?: return
        val incoming = now.next ?: return
        val artwork =
            AutomixArtworkState(
                mixingOrigin = mixingOrigin,
                transitionId = "$instanceId:${incoming.key}:${nextSong.id}",
                outgoingSongId = song.id,
                incomingSong = nextSong,
                outgoingArtworkUrl = song.previewThumbnailUrl,
                outgoingDurationMs = now.durationMs,
                incomingDurationMs = now.nextDurationMs.takeIf { it > 0L } ?: nextSong.duration?.times(1_000L) ?: 0L,
                timeline = transition.timeline,
                positionMs = now.positionMs,
                startMs = transition.fadeStartMs,
                endMs = transition.fadeEndMs,
                isPlaying = now.isPlaying,
                playbackSpeed = now.speed,
            )
        armed = Armed(instanceId, outgoing, incoming, artwork)
        update(now, instanceId)
    }

    /** A real EOF handoff can occur between position samples, so publish completion explicitly, without a null in between. */
    @Synchronized
    fun complete() {
        val now = playback()
        val previous = armed
        val entry = now.current
        armed = null
        // The swap may promote the incoming entry to its audio counterpart, which keeps the entry's key.
        completed =
            if (previous != null && entry != null && entry.key == previous.incoming.key &&
                (entry.song.id == previous.incoming.song.id || entry.song.id == previous.artwork.incomingSongId)
            ) {
                Completed(now.instanceId, entry.key, now.positionMs, previous.artwork)
            } else {
                null
            }
        _state.value = completedArtwork(now, songId = previous?.artwork?.incomingSongId)
    }

    /** Samples the player. A handoff in progress still belongs to the outgoing song's [instanceId]. */
    @Synchronized
    fun update(instanceId: Long? = null) {
        val now = playback()
        update(now, instanceId ?: now.instanceId)
    }

    private fun update(
        now: AutomixPlayback,
        instanceId: Long,
    ) {
        val mix = armedArtwork(now, instanceId)
        val finished = completedArtwork(now, now.song?.id, instanceId)
        val settling =
            finished != null && mix != null && mix.positionMs < mix.startMs &&
                finished.positionMs - maxOf(finished.handoffMs, finished.endMs) < AUTOMIX_ARTWORK_SETTLE_DURATION_MS
        // Publish the new pair immediately for preloading while the previous cover finishes settling.
        _state.value = if (settling) mix.copy(settlingArtwork = finished) else mix ?: finished
        if (mix != null && !settling) completed = null
    }

    private fun armedArtwork(
        now: AutomixPlayback,
        instanceId: Long,
    ): AutomixArtworkState? {
        val mix = armed ?: return null
        val artwork = mix.artwork
        if (mix.instanceId != instanceId || artwork.outgoingSongId != now.song?.id || artwork.endMs <= artwork.startMs ||
            !now.current.isSameAs(mix.outgoing) || !now.next.isSameAs(mix.incoming)
        ) {
            armed = null
            return null
        }
        if (now.positionMs < artwork.startMs && artwork.positionMs >= artwork.startMs) artwork.interaction.reset()
        mix.artwork = artwork.copy(positionMs = now.positionMs, isPlaying = now.isPlaying, playbackSpeed = now.speed)
        return mix.artwork
    }

    private fun completedArtwork(
        now: AutomixPlayback,
        songId: String?,
        instanceId: Long = now.instanceId,
    ): AutomixArtworkState? {
        val mix = completed ?: return null
        val incomingSongId = mix.artwork.incomingSongId
        if (mix.instanceId != instanceId || songId != incomingSongId || now.current?.key != mix.incomingKey ||
            now.current?.song?.id != incomingSongId
        ) {
            completed = null
            return null
        }
        val played = (now.positionMs - mix.incomingPositionMs).coerceAtLeast(0L)
        mix.elapsedMs = maxOf(mix.elapsedMs, mix.elapsedBeforeHandoffMs + played)
        return mix.artwork.copy(
            positionMs = mix.artwork.endMs + mix.elapsedMs,
            isPlaying = now.isPlaying,
            playbackSpeed = now.speed,
        )
    }

    /** Drops the armed splice's artwork, keeping a finished handoff's until it settles. */
    @Synchronized
    fun disarm() {
        armed = null
        // A paused player may never deliver another tick after an edit or failed preload.
        val current = _state.value ?: return
        if (!current.isComplete) _state.value = current.settlingArtwork
    }
}
