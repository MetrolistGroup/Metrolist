package com.metrolist.shared.playback

import com.metrolist.shared.model.RadioQueuePage
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.utils.Logger
import kotlinx.coroutines.CancellationException

/** [seed] followed by its radio, to queue behind the current song. Only [seed] if the radio cannot be loaded. */
suspend fun radioUpcoming(
    seed: SongItem,
    classic: Boolean = Settings.shared.classicRecommendations,
): RadioQueuePage {
    val page =
        try {
            GlobalYouTubeRepository.instance.startRadioQueue(seed.id, classic = classic)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Logger.w("RadioUpcoming", "Failed to load radio (${error::class.simpleName})")
            RadioQueuePage(songs = emptyList(), chips = emptyList())
        }
    val others = page.songs.filterNot { it.id == seed.id || it.isUnavailable || BlockedContent.isHiddenFromFeeds(it) }
    // The picked song stays when recommendations are cleared; its radio does not.
    val radio = others.distinctBy(SongItem::id).map { it.copy(queueSourceTitle = QUEUE_SOURCE_RECOMMENDED) }
    return page.copy(songs = listOf(seed.asManuallyAddedQueueItem()) + radio)
}

/**
 * These upcoming songs without what [history] already holds, its last song being the current one.
 * The first one was picked by the user, so it stays even if it played before.
 */
fun List<SongItem>.notAlreadyPlayed(history: List<SongItem>): List<SongItem> {
    val played = history.mapTo(mutableSetOf(), SongItem::id)
    val currentId = history.lastOrNull()?.id
    return filterIndexed { index, song -> song.id != currentId && (index == 0 || song.id !in played) }
}

/** What the user put in the queue, leaving out recommendations that append on their own while a radio loads. */
fun List<SongItem>.userQueuedIds(): List<String> =
    filterNot { it.queueSourceTitle.isRecommendationGeneratedQueueSource() }
        .map(SongItem::id)
