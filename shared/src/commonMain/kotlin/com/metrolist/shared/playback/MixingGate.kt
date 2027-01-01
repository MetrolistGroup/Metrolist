package com.metrolist.shared.playback

import com.metrolist.shared.model.PlaylistSongSort
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.SortDirection
import com.metrolist.shared.model.isLive
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.playback.automix.Automix
import com.metrolist.shared.settings.MixedPlaylists
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf

/** The playlist id to remember for a queue, or null when the list is not played in the playlist's own order (sorted, filtered, shuffled). */
fun mixingQueueOrigin(
    playlistId: String,
    sort: PlaylistSongSort,
    direction: SortDirection,
    searchActive: Boolean,
    shuffled: Boolean,
    matchesPlaylistOrder: Boolean = false,
): String? =
    playlistId.takeIf {
        !shuffled && !searchActive &&
            (
                sort == PlaylistSongSort.ORIGINAL ||
                    (sort == PlaylistSongSort.DATE_ADDED && direction == SortDirection.ASCENDING && matchesPlaylistOrder)
            )
    }

/** [playlistId] when [queue] has the same songs in the same order as [playlist], for screens that sort in the background. */
fun mixingQueueOrigin(
    playlistId: String?,
    queue: List<SongItem>,
    playlist: List<SongItem>,
): String? = playlistId?.takeIf { queue.size == playlist.size && queue.indices.all { queue[it].id == playlist[it].id } }

/**
 * Whether [outgoing] to [incoming] is a Mixing transition: the queue started from a playlist that is still mixed,
 * nothing reordered it, and neither song was added from outside the playlist. Read live, so flipping the switch applies to the next preload.
 */
fun isMixingTransition(
    origin: String?,
    shuffled: Boolean,
    outgoing: SongItem?,
    incoming: SongItem,
    isMixed: (String) -> Boolean = MixedPlaylists::isMixed,
): Boolean =
    origin != null && !shuffled && outgoing != null && isMixed(origin) &&
        outgoing.isFromQueueOrigin() && incoming.isFromQueueOrigin()

/** Global mixes have no playlist identity or saved transition edits. */
sealed interface MixingScope {
    data class Playlist(val id: String) : MixingScope

    data class Global(
        val bars: Int,
        val fallbackSeconds: Double,
    ) : MixingScope
}

fun globalMixScope(): MixingScope.Global? {
    val settings = Settings.shared
    if (!Automix.isSupported || !settings.crossfadeEnabled || !settings.globalMixEnabled) return null
    return MixingScope.Global(
        bars = settings.globalMixBars.takeIf { it in MIXING_BAR_COUNTS } ?: 4,
        fallbackSeconds = settings.crossfadeDuration.coerceIn(1f, 15f).toDouble(),
    )
}

/** Saved playlist transitions take precedence. Global Mix follows the actual queue order. */
fun mixingScopeFor(
    origin: String?,
    shuffled: Boolean,
    outgoing: SongItem?,
    incoming: SongItem,
    respectGapless: Boolean = true,
): MixingScope? {
    if (!Automix.isSupported || outgoing == null) return null
    if (isMixingTransition(origin, shuffled, outgoing, incoming)) return MixingScope.Playlist(requireNotNull(origin))
    if (!outgoing.canMix || !incoming.canMix || outgoing.isLive || incoming.isLive || outgoing.isPodcast || incoming.isPodcast) {
        return null
    }
    if (respectGapless && Settings.shared.crossfadeGapless && songsShareAlbum(outgoing, incoming)) return null
    return globalMixScope()
}

fun MixingScope.transitionChanges(
    from: String,
    to: String,
    includeCurrent: Boolean,
) =
    when (this) {
        is MixingScope.Playlist -> MixingTransitionChanges.forPair(id, from, to, includeCurrent)
        is MixingScope.Global -> if (includeCurrent) flowOf(Unit) else emptyFlow()
    }

private fun SongItem.isFromQueueOrigin(): Boolean =
    queueSourceTitle != QUEUE_SOURCE_ADDED_MANUALLY && !queueSourceTitle.isRecommendationGeneratedQueueSource()
