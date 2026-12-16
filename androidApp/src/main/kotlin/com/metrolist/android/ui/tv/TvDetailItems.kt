package com.metrolist.android.ui.tv

import com.metrolist.shared.model.YTItem

/**
 * Maps [this] to list rows. Rows are unique within [scope] even when an item repeats, and keep their
 * ids when the list grows. [payload] chooses what a row carries back to the click handler.
 */
internal fun List<YTItem>.toTrackItems(
    scope: String,
    payload: (YTItem) -> Any = { it },
): List<TvTrackListItem.Track> {
    val seen = HashSet<String>()
    return map { item ->
        val base = "$scope/${item.tvCardId()}"
        var id = base
        var occurrence = 1
        while (!seen.add(id)) id = "${base}_${occurrence++}"
        TvTrackListItem.Track(item.toTvCard(id, enabled = !item.isUnavailable).copy(payload = payload(item)))
    }
}
