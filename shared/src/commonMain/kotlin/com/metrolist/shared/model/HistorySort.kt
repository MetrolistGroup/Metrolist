package com.metrolist.shared.model

import com.metrolist.shared.utils.containsNormalized
import com.metrolist.shared.utils.normalizeForSearch

enum class HistorySortMode {
    DATE_LISTENED,
    TITLE,
    ARTIST,
    PLAY_TIME,
}

fun <T> List<T>.filterAndSortHistory(
    query: String,
    sortMode: HistorySortMode,
    extractTitle: (T) -> String,
    extractArtists: (T) -> String,
    extractAlbum: (T) -> String?,
    extractPlayedAt: (T) -> Long,
    extractPlayTimeMs: (T) -> Long?,
    checkCancelled: () -> Unit = {},
    direction: SortDirection = sortMode.defaultDirection,
    extractRemoteOrder: (T) -> Int = { 0 },
): List<T> {
    val normalized = query.trim().normalizeForSearch()
    val filtered =
        if (normalized.isEmpty()) {
            this
        } else {
            filter { entry ->
                checkCancelled()
                extractTitle(entry).containsNormalized(normalized) ||
                    extractArtists(entry).containsNormalized(normalized) ||
                    extractAlbum(entry)?.containsNormalized(normalized) == true
            }
        }
    val sorted =
        when (sortMode) {
            HistorySortMode.DATE_LISTENED -> {
                filtered.sortedWith(
                    compareByDescending<T> {
                        checkCancelled()
                        extractPlayedAt(it)
                    }.thenByDescending(extractRemoteOrder),
                )
            }

            HistorySortMode.TITLE -> {
                filtered.sortedBy {
                    checkCancelled()
                    extractTitle(it).lowercase()
                }
            }

            HistorySortMode.ARTIST -> {
                filtered.sortedBy {
                    checkCancelled()
                    extractArtists(it).lowercase()
                }
            }

            HistorySortMode.PLAY_TIME -> {
                filtered.sortedByDescending {
                    checkCancelled()
                    extractPlayTimeMs(it) ?: 0L
                }
            }
        }
    return if (direction == sortMode.defaultDirection) sorted else sorted.asReversed()
}

val HistorySortMode.defaultDirection: SortDirection
    get() =
        if (this in
            setOf(HistorySortMode.TITLE, HistorySortMode.ARTIST)
        ) {
            SortDirection.ASCENDING
        } else {
            SortDirection.DESCENDING
        }
