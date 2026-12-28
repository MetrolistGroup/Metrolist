package com.metrolist.shared.playback

import com.metrolist.shared.model.SongItem
import kotlin.random.Random

/** The share of the average gap that a song of a group may move, so the spacing is not predictable. */
private const val GAP_JITTER = 0.4

/** How far ahead to look for a song to swap with when two related songs end up next to each other. */
private const val SWAP_DISTANCE = 16

/** How many places to try for a song that joins a shuffled queue, and how far around each to look for related songs. */
private const val INSERT_ATTEMPTS = 6
private const val INSERT_DISTANCE = 16

private class ShuffleKeys(
    song: SongItem,
) {
    val songId = song.id
    val artist = song.artists.firstOrNull()?.let { it.id?.takeIf(String::isNotBlank) ?: it.name.trim().takeIf(String::isNotEmpty) }
    val album =
        song.album?.let { album ->
            album.id?.takeIf(String::isNotBlank) ?: album.name.takeIf(String::isNotBlank)?.let { "$it\n$artist" }
        }

    fun isRelatedTo(other: ShuffleKeys): Boolean =
        songId == other.songId || (artist != null && artist == other.artist) || (album != null && album == other.album)
}

/** Songs without an artist or album count as a group of their own. */
private val shuffleGroupings: List<(ShuffleKeys) -> String> = listOf({ it.artist ?: it.songId }, { it.album ?: it.songId }, { it.songId })

/** Shuffles the songs and keeps those of the same artist or album, and copies of the same song, apart. */
fun List<SongItem>.spreadShuffled(random: Random = Random.Default): List<SongItem> = spreadShuffled(null, random) { it }

/** Also keeps songs related to [after], which plays right before the result, away from its start. */
internal fun <T> List<T>.spreadShuffled(
    after: SongItem?,
    random: Random = Random.Default,
    song: (T) -> SongItem,
): List<T> {
    if (size < 2) return this
    val keys = mapTo(ArrayList(size + 1)) { ShuffleKeys(song(it)) }
    if (after != null) keys += ShuffleKeys(after)
    val spread = spread(keys.indices.toList(), keys, 0, random)
    // The spacing is circular, so the order can start right behind the song that plays before it.
    val start = if (after != null) spread.indexOf(size) + 1 else 0
    val order = (spread.subList(start, spread.size) + spread.subList(0, start)).filterTo(ArrayList(size)) { it < size }
    separateNeighbours(order, keys, keys.getOrNull(size))
    return order.map(::get)
}

/** Gives each group evenly spaced places on a circle, from a random start and with some jitter. */
private fun spread(
    items: List<Int>,
    keys: List<ShuffleKeys>,
    level: Int,
    random: Random,
): List<Int> {
    val grouping = shuffleGroupings.getOrNull(level) ?: return items.shuffled(random)
    val groups = items.groupBy { grouping(keys[it]) }.values
    if (groups.size == 1) return spread(items, keys, level + 1, random)
    return groups
        .flatMap { group ->
            val ordered = if (group.size == 1) group else spread(group, keys, level + 1, random)
            val start = random.nextDouble()
            ordered.mapIndexed { index, item -> item to (index + start + GAP_JITTER * random.nextDouble()) / group.size % 1.0 }
        }.sortedBy { it.second }
        .map { it.first }
}

private fun separateNeighbours(
    order: MutableList<Int>,
    keys: List<ShuffleKeys>,
    before: ShuffleKeys?,
) {
    // Songs of a group that fills most of the list have to meet. Separating them early would only pile them up at the end.
    val artists = order.groupingBy { keys[it].artist }.eachCount()
    val albums = order.groupingBy { keys[it].album }.eachCount()

    fun canSeparate(count: Int?) = count != null && count * 2 <= order.size

    fun clash(
        first: ShuffleKeys,
        second: ShuffleKeys,
    ) = first.songId == second.songId ||
        (first.artist != null && first.artist == second.artist && canSeparate(artists[first.artist])) ||
        (first.album != null && first.album == second.album && canSeparate(albums[first.album]))

    var previous = before
    for (index in order.indices) {
        val current = keys[order[index]]
        val last = previous
        if (last != null && clash(last, current)) {
            val nearby = index + 1..minOf(index + SWAP_DISTANCE, order.lastIndex)
            val swap =
                nearby.firstOrNull { !clash(last, keys[order[it]]) }
                    ?: if (last.songId == current.songId) {
                        // Only copies of this song are left when there is no other one.
                        (index + 1..order.lastIndex).firstOrNull { keys[order[it]].songId != last.songId } ?: return
                    } else {
                        index
                    }
            order[index] = order[swap].also { order[swap] = order[index] }
        }
        previous = keys[order[index]]
    }
}

/** Adds [items] at random places in [range], away from related songs, without changing the order of the others. */
internal fun <T> MutableList<T>.insertSpread(
    items: List<T>,
    range: IntRange,
    random: Random = Random.Default,
    song: (T) -> SongItem,
) {
    val keys = mapTo(ArrayList(size + items.size)) { ShuffleKeys(song(it)) }

    fun distanceToRelated(
        place: Int,
        added: ShuffleKeys,
    ): Int =
        (0 until INSERT_DISTANCE).firstOrNull { distance ->
            keys.getOrNull(place - 1 - distance)?.isRelatedTo(added) == true || keys.getOrNull(place + distance)?.isRelatedTo(added) == true
        } ?: INSERT_DISTANCE

    items.forEachIndexed { index, item ->
        val added = ShuffleKeys(song(item))
        var place = 0
        var best = -1
        repeat(INSERT_ATTEMPTS) {
            if (best == INSERT_DISTANCE) return@repeat
            val candidate = random.nextInt(range.first, range.last + index + 1)
            val distance = distanceToRelated(candidate, added)
            if (distance > best) {
                place = candidate
                best = distance
            }
        }
        add(place, item)
        keys.add(place, added)
    }
}

/** Picks the first song of a new shuffled queue. It differs from [currentSongId] when there is another song. */
fun List<SongItem>.randomShuffleStartIndex(currentSongId: String?): Int? =
    indices.filter { this[it].id != currentSongId }.randomOrNull() ?: indices.randomOrNull()
