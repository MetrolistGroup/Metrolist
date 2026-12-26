package com.metrolist.shared.playback

import com.metrolist.shared.model.SongItem

fun enqueueOrStartQueue(
    songs: List<SongItem>,
    currentSong: SongItem?,
    preventDuplicates: Boolean,
    startQueue: (List<SongItem>, Boolean) -> Unit,
    enqueue: (List<SongItem>) -> Unit,
) {
    if (songs.isEmpty()) return
    if (currentSong == null) {
        startQueue(if (preventDuplicates) songs.distinctBy { it.id } else songs, false)
    } else {
        enqueue(songs)
    }
}

fun enqueueSongs(
    queue: MusicQueue,
    songs: List<SongItem>,
    playNext: Boolean,
    preventDuplicates: Boolean,
    beforeUpcoming: Boolean,
) {
    if (playNext) {
        queue.playNext(songs.map(SongItem::asManuallyAddedQueueItem), preventDuplicates)
        return
    }
    val additions = if (preventDuplicates) songs.asReversed().distinctBy { it.id }.asReversed() else songs
    val (recommended, selected) = additions.partition { it.queueSourceTitle.isRecommendationGeneratedQueueSource() }
    if (preventDuplicates) queue.removeSongs(additions.mapTo(mutableSetOf()) { it.id }, keepCurrent = true)
    queue.addToQueue(
        selected.map(SongItem::asManuallyAddedQueueItem),
        preventDuplicates,
        queue.state.value.addToQueueIndex(beforeUpcoming),
    )
    queue.addToQueue(recommended, preventDuplicates)
}
