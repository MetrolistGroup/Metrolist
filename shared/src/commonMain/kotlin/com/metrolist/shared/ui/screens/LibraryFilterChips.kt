/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.screens

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

data class LibraryFilterChip(
    val filter: LibraryFilter,
    val visible: Boolean,
)

/**
 * Serializes the order and visibility of the top Library filter chips to the [libraryFilterChips]
 * preference. An empty or unreadable value, a value that lists a filter that no longer exists, and a
 * filter added to [LibraryFilter] after the value was saved are all tolerated without losing data.
 */
object LibraryFilterChips {
    // Today's chip order. The single source of truth for the default, so users who never open the
    // setting keep the current layout.
    private val DefaultOrder: List<LibraryFilter> =
        listOf(
            LibraryFilter.PLAYLISTS,
            LibraryFilter.ARTISTS,
            LibraryFilter.ALBUMS,
            LibraryFilter.PODCASTS,
            LibraryFilter.DOWNLOADED,
            LibraryFilter.LIKED,
            LibraryFilter.TRACKS,
        )

    // Any filter missing from DefaultOrder (a newly added enum value) falls in at the end, visible.
    private val FullDefaultOrder: List<LibraryFilter> =
        DefaultOrder + LibraryFilter.entries.filterNot { it in DefaultOrder }

    val Default: List<LibraryFilterChip> = FullDefaultOrder.map { LibraryFilterChip(it, visible = true) }

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class StoredChip(
        val filter: String,
        val visible: Boolean = true,
    )

    fun decode(value: String): List<LibraryFilterChip> {
        if (value.isBlank()) return Default
        val stored = runCatching { json.decodeFromString<List<StoredChip>>(value) }.getOrNull() ?: return Default
        val byName = LibraryFilter.entries.associateBy(LibraryFilter::name)
        val chips = mutableListOf<LibraryFilterChip>()
        val seen = mutableSetOf<LibraryFilter>()
        for (entry in stored) {
            val filter = byName[entry.filter] ?: continue
            if (!seen.add(filter)) continue
            chips.add(LibraryFilterChip(filter, entry.visible))
        }
        for (filter in FullDefaultOrder) {
            if (seen.add(filter)) chips.add(LibraryFilterChip(filter, visible = true))
        }
        return chips
    }

    fun encode(chips: List<LibraryFilterChip>): String = json.encodeToString(chips.map { StoredChip(it.filter.name, it.visible) })

    /**
     * The library filters to offer as chips, in saved order, given the stored configuration and whether
     * podcasts are hidden globally. Hidden chips, and the Podcasts chip when [hidePodcasts] is set, are
     * dropped. An unset or unreadable value decodes to the full default order, so it is only empty when the
     * user has deliberately hidden every remaining chip (hiding all but Podcasts, then hiding Podcasts
     * globally); an explicitly hidden chip is never resurrected. This is the single source of truth shared
     * by the chip bar, the effective-filter check and the startup picker, so a shown chip always filters and
     * a hidden one is never offered as a view or a startup destination.
     */
    fun usableFilters(
        value: String,
        hidePodcasts: Boolean,
    ): List<LibraryFilter> =
        decode(value)
            .filter(LibraryFilterChip::visible)
            .map(LibraryFilterChip::filter)
            .filterNot { hidePodcasts && it == LibraryFilter.PODCASTS }

    /**
     * The selected filter, or null when its chip is hidden. Callers use this to read and write the sort,
     * grid and view-mode preferences of the view actually on screen, so a hidden selection that falls back
     * to the unfiltered library never reads from or writes to the hidden filter's preference bucket.
     */
    fun normalize(
        selected: LibraryFilter?,
        value: String,
        hidePodcasts: Boolean,
    ): LibraryFilter? = selected?.takeIf { it in usableFilters(value, hidePodcasts) }
}
