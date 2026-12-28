package com.metrolist.shared.playback

import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.utils.Logger
import kotlinx.coroutines.CancellationException

/** [seed] followed by its radio, to queue behind the current song. Only [seed] if the radio cannot be loaded. */
suspend fun radioUpcoming(seed: SongItem): List<SongItem> {
    val radio =
        try {
            GlobalYouTubeRepository.instance.startRadio(seed.id)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Logger.w("RadioUpcoming", "Failed to load radio (${error::class.simpleName})")
            emptyList()
        }
    val others = radio.filterNot { it.id == seed.id || it.isUnavailable || BlockedContent.isHiddenFromFeeds(it) }
    // The picked song stays when recommendations are cleared; its radio does not.
    return listOf(seed.asManuallyAddedQueueItem()) +
        others.distinctBy(SongItem::id).map { it.copy(queueSourceTitle = QUEUE_SOURCE_RECOMMENDED) }
}

/** What the user put in the queue, leaving out recommendations that append on their own while a radio loads. */
fun List<SongItem>.userQueuedIds(): List<String> =
    filterNot { it.queueSourceTitle.isRecommendationGeneratedQueueSource() }
        .map(SongItem::id)
