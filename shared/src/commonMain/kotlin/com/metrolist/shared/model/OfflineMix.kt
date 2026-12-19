/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.model

import com.metrolist.shared.db.entities.Song
import kotlin.math.ln
import kotlin.math.ln1p
import kotlin.random.Random

fun List<SongItem>.offlineMix(
    metadata: Map<String, Song>,
    recommendations: Set<String>,
    limit: Int = 100,
): List<SongItem> {
    // Sample without replacement. Logarithmic listening time keeps new downloads competitive.
    val ranked =
        distinctBy { it.id }
            .filterNot { it.isPodcast || it.isNonMusicalVideo || metadata[it.id]?.song?.isEpisode == true }
            .map { item ->
                val song = metadata[item.id]?.song
                val minutes = (song?.totalPlayTime ?: 0L).coerceAtLeast(0L) / 60_000.0
                val weight = 1.0 + ln1p(minutes) + if (song?.liked == true) 2.0 else 0.0
                item to -ln(1.0 - Random.nextDouble()) / weight
            }.sortedBy { it.second }

    // Give each artist a turn before repeating one, retaining rank within each round.
    val discoveries = ranked.filter { it.first.id in recommendations }.take(limit / 4)
    val reserved = discoveries.mapTo(mutableSetOf()) { it.first.id }
    val selected = discoveries + ranked.filterNot { it.first.id in reserved }.take(limit - discoveries.size)
    val appearances = mutableMapOf<String, Int>()
    return selected
        .sortedBy { it.second }
        .map { (item, _) ->
            val artist = item.artists.firstOrNull()
            val key = artist?.id ?: artist?.name ?: item.id
            val round = appearances[key] ?: 0
            appearances[key] = round + 1
            item to round
        }.sortedBy { it.second }
        .map { it.first }
}
