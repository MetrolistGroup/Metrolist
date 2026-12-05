/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.model

import com.metrolist.shared.settings.ArtistNameAliases

enum class SongGroupBy {
    NONE,
    ARTIST,
    ALBUM,
}

/**
 * [key] is the display name for the group's songs. It is null when no artist or album name is
 * known; the UI should label those groups with a localized string. For [SongGroupBy.NONE] there
 * is a single group with a null key, and the UI should ignore the key.
 */
data class SongGroup(
    val key: String?,
    val songs: List<SongItem>,
)

/**
 * Groups songs by primary artist or album ID, falling back to case-insensitive names without an ID.
 * Named groups are sorted alphabetically and unknown groups go last. Songs keep their
 * original order inside each group.
 */
fun List<SongItem>.groupedBy(
    by: SongGroupBy,
    artistAliases: Map<String, String> = if (by == SongGroupBy.ARTIST) ArtistNameAliases.aliases else emptyMap(),
): List<SongGroup> {
    if (by == SongGroupBy.NONE) return listOf(SongGroup(key = null, songs = this))

    fun nameFor(song: SongItem): String? =
        when (by) {
            SongGroupBy.ARTIST -> song.artists.firstOrNull()?.let { ArtistNameAliases.resolve(artistAliases, it.id, it.name) }
            SongGroupBy.ALBUM -> song.album?.name
            SongGroupBy.NONE -> null
        }?.trim()?.takeIf { it.isNotEmpty() }

    return groupBy { song ->
        val id =
            when (by) {
                SongGroupBy.ARTIST -> song.artists.firstOrNull()?.id
                SongGroupBy.ALBUM -> song.album?.id
                SongGroupBy.NONE -> null
            }?.takeIf(String::isNotBlank)
        id to if (id == null) nameFor(song)?.lowercase() else null
    }.map { (_, songs) -> SongGroup(key = songs.firstNotNullOfOrNull(::nameFor), songs = songs) }
        .sortedWith { a, b ->
            when {
                a.key == null && b.key == null -> 0
                a.key == null -> 1
                b.key == null -> -1
                else -> a.key.compareTo(b.key, ignoreCase = true)
            }
        }
}
