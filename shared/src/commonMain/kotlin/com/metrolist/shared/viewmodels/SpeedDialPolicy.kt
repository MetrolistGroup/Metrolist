package com.metrolist.shared.viewmodels

import com.metrolist.shared.db.daos.SpeedDialDao
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.PodcastItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.canonicalHomeItemId
import kotlin.random.Random

internal const val SPEED_DIAL_ITEM_LIMIT = SpeedDialDao.MAX_PINNED_ITEMS

fun shouldShowSpeedDialSurprise(
    mediaItemCount: Int,
    isPinned: Boolean,
): Boolean = isPinned || mediaItemCount > 0

internal fun speedDialRecommendations(
    listenAgain: List<YTItem>,
    quickPicks: List<SongItem>,
    localHistory: List<SongItem>,
    otherShelves: List<List<YTItem>>,
    excludedPlaylistIds: Set<String> = emptySet(),
): List<YTItem> {
    val balancedHomeItems =
        buildList {
            repeat(otherShelves.maxOfOrNull { it.size } ?: 0) { index ->
                otherShelves.forEach { shelf -> shelf.getOrNull(index)?.let(::add) }
            }
        }
    // General home shelves (seasonal, genre, podcast) only fill the slots the listener's own items leave free.
    return (listenAgain + quickPicks + localHistory + balancedHomeItems)
        .filterNot { it is SongItem && it.isUnavailable }
        .filterNot { it is PlaylistItem && (it.isEditable || canonicalHomeItemId(it) in excludedPlaylistIds) }
        .distinctBy(::canonicalHomeItemId)
}

// A refresh reorders only the recommendations Speed Dial shows next to the pins and the Surprise tile,
// so filler from further down the list never moves into view. Pinned candidates keep their own positions,
// so unpinning one later restores it at its original priority instead of promoting lower-priority filler.
internal fun List<YTItem>.shuffledWithinSpeedDial(
    pinnedIds: Set<String>,
    random: Random = Random.Default,
): List<YTItem> {
    val visibleSlots = (SPEED_DIAL_ITEM_LIMIT - 1 - pinnedIds.size).coerceAtLeast(0)
    val slots = indices.filter { canonicalHomeItemId(this[it]) !in pinnedIds }.take(visibleSlots)
    val shuffled = slots.map { this[it] }.shuffled(random)
    return toMutableList().also { result -> slots.forEachIndexed { index, slot -> result[slot] = shuffled[index] } }
}

// A shelf is shown only while every gate (the shelf's own toggle and, for personal shelves, Keep listening or Quick picks) is visible.
internal data class SpeedDialGate(
    val key: String,
    val title: String,
    val legacyKey: String? = null,
)

internal class SpeedDialShelf(
    val items: List<YTItem>,
    val gates: List<SpeedDialGate> = emptyList(),
)

// The full, uncapped candidate pool in priority order. It is kept so a later visibility change can pick again.
internal class SpeedDialPool(
    val listenAgain: List<SpeedDialShelf> = emptyList(),
    val quickPicks: List<SpeedDialShelf> = emptyList(),
    val localHistory: List<SpeedDialShelf> = emptyList(),
    val otherShelves: List<SpeedDialShelf> = emptyList(),
    val excludedPlaylistIds: Set<String> = emptySet(),
) {
    /**
     * Candidates in priority order after every rule the renderer applies, before any limit is taken.
     * [hiddenItemIds] come from the same helper the shelf builder uses and [isExcluded] covers Hide from Home and blocked content.
     */
    fun eligible(
        isGateVisible: (SpeedDialGate) -> Boolean,
        hiddenItemIds: Set<String>,
        isExcluded: (YTItem) -> Boolean,
    ): List<YTItem> {
        val all = listenAgain + quickPicks + localHistory + otherShelves
        val (visible, gatedOut) = all.partition { shelf -> shelf.gates.all(isGateVisible) }
        val hidden = hiddenItemIds + gatedOut.flatMap { shelf -> shelf.items.map(::canonicalHomeItemId) }
        val visibleSet = visible.toSet()

        fun List<SpeedDialShelf>.items() = filter { it in visibleSet }.flatMap { it.items }
        return speedDialRecommendations(
            listenAgain = listenAgain.items(),
            quickPicks = quickPicks.items().filterIsInstance<SongItem>(),
            localHistory = localHistory.items().filterIsInstance<SongItem>(),
            otherShelves = otherShelves.filter { it in visibleSet }.map { it.items },
            excludedPlaylistIds = excludedPlaylistIds,
        ).filterNot { canonicalHomeItemId(it) in hidden || isExcluded(it) }
    }
}

internal fun <T> personalizedSection(
    apiItems: List<T>,
    localFallback: List<T>,
    isFiltered: Boolean,
): List<T> = apiItems.takeIf { it.isNotEmpty() } ?: localFallback.takeUnless { isFiltered }.orEmpty()

internal fun mergeSpeedDialItems(
    pinned: List<YTItem>,
    recommendations: List<YTItem>,
): List<YTItem> {
    val pins = enrichSpeedDialPins(pinned, recommendations.associateBy { it.id }).distinctBy(::canonicalHomeItemId)
    val mediaItemLimit = maxOf(SPEED_DIAL_ITEM_LIMIT - 1, pins.size)
    return (pins + recommendations)
        .distinctBy(::canonicalHomeItemId)
        .take(mediaItemLimit)
}

internal fun enrichSpeedDialPins(
    pinned: List<YTItem>,
    metadata: Map<String, YTItem>,
): List<YTItem> =
    pinned.map { pin ->
        val stored = metadata[pin.id]
        when {
            pin is SongItem && stored is SongItem -> {
                stored.withFallbackMetadata(pin)
            }

            pin is AlbumItem && stored is AlbumItem -> {
                stored.copy(
                    title = stored.title.ifBlank { pin.title },
                    thumbnail = stored.thumbnail.orFallback(pin.thumbnail),
                    artists = stored.artists.withFallbackMetadata(pin.artists),
                    year = stored.year.orFallback(pin.year),
                    playlistId = stored.playlistId.orFallback(pin.playlistId),
                    isExplicit = stored.isExplicit || pin.isExplicit,
                    type = stored.type.orFallback(pin.type),
                    isNew = stored.isNew || pin.isNew,
                )
            }

            pin is ArtistItem && stored is ArtistItem -> {
                stored.copy(
                    title = stored.title.ifBlank { pin.title },
                    thumbnail = stored.thumbnail.orFallback(pin.thumbnail),
                    subscribers = stored.subscribers.orFallback(pin.subscribers),
                    banner = stored.banner.orFallback(pin.banner),
                    description = stored.description.orFallback(pin.description),
                    monthlyListeners = stored.monthlyListeners.orFallback(pin.monthlyListeners),
                    viewCount = stored.viewCount.orFallback(pin.viewCount),
                    radioEndpointParams = stored.radioEndpointParams.orFallback(pin.radioEndpointParams),
                    isSubscribed = stored.isSubscribed || pin.isSubscribed,
                )
            }

            pin is PlaylistItem && stored is PlaylistItem -> {
                stored.copy(
                    title = stored.title.ifBlank { pin.title },
                    thumbnail = pin.thumbnail.orFallback(stored.thumbnail),
                    author = stored.author.orFallback(pin.author),
                    songCount = stored.songCount.orFallback(pin.songCount),
                    playEndpointParams = stored.playEndpointParams.orFallback(pin.playEndpointParams),
                    radioEndpointParams = stored.radioEndpointParams.orFallback(pin.radioEndpointParams),
                    isEditable = stored.isEditable || pin.isEditable,
                    description = stored.description.orFallback(pin.description),
                )
            }

            pin is PlaylistItem && stored == null && !pin.isLocal -> {
                pin.withRemoteBrowseAlias(metadata)
            }

            pin is PodcastItem && stored is PodcastItem -> {
                stored.copy(
                    title = stored.title.ifBlank { pin.title },
                    thumbnail = stored.thumbnail.orFallback(pin.thumbnail),
                    author = stored.author.orFallback(pin.author),
                    episodeCount = stored.episodeCount.orFallback(pin.episodeCount),
                    channelId = stored.channelId.orFallback(pin.channelId),
                )
            }

            else -> {
                pin
            }
        }
    }

private fun PlaylistItem.withRemoteBrowseAlias(metadata: Map<String, YTItem>): PlaylistItem {
    val alias = if (id.startsWith("VL")) id.removePrefix("VL") else "VL$id"
    val remote = (metadata[alias] as? PlaylistItem)?.takeUnless { it.isLocal } ?: return this
    return copy(
        thumbnail = thumbnail.orFallback(remote.thumbnail),
        playEndpointParams = playEndpointParams.orFallback(remote.playEndpointParams),
        radioEndpointParams = radioEndpointParams.orFallback(remote.radioEndpointParams),
    )
}

private fun String?.orFallback(fallback: String?): String? = takeUnless { it.isNullOrBlank() } ?: fallback
