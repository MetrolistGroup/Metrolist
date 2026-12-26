/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.remoteapi

import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.model.SongItem
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.math.roundToInt

private const val MAX_OVERLAPS = 3
private const val PERIODS = 5
private const val TOP_ARTISTS = 25
private const val MOST_PLAYED = 50
private const val TOP_ARTISTS_PER_PERIOD = 12
private const val SAMPLE_PER_PERIOD = 12
private const val SECONDS_PER_HOUR = 3600
private const val MS_PER_MINUTE = 60_000
private const val MS_PER_SECOND = 1_000

internal class PlaylistContents(
    val playlist: PlaylistEntity,
    val songs: List<SongItem>,
    // Null when it is unknown.
    val songCount: Int? = songs.size,
) {
    val songIds = songs.mapTo(linkedSetOf()) { it.id }
    val isComplete = songCount != null && songs.size >= songCount
}

/** One short row per playlist, so a client can judge a whole library without reading every song. */
internal fun analyzePlaylists(
    contents: List<PlaylistContents>,
    likedIds: List<String>,
    sampleSize: Int,
): JsonObject {
    val likedPositions = likedIds.withIndex().associate { (position, id) -> id to position }
    val playlistsBySong = mutableMapOf<String, MutableList<PlaylistContents>>()
    contents.forEach { entry -> entry.songIds.forEach { playlistsBySong.getOrPut(it, ::mutableListOf).add(entry) } }
    return buildJsonObject {
        put("liked_songs", likedIds.size)
        putJsonArray("playlists") {
            contents.forEach { entry ->
                val positions = entry.songIds.mapNotNull(likedPositions::get).sorted()
                val overlaps =
                    entry.songIds
                        .flatMap { playlistsBySong.getValue(it) }
                        .filter { it !== entry }
                        .groupingBy { it }
                        .eachCount()
                        .entries
                        .sortedByDescending { it.value }
                        .take(MAX_OVERLAPS)
                addJsonObject {
                    put("playlist_id", entry.playlist.id)
                    put("name", entry.playlist.name)
                    put("editable", entry.playlist.isEditable)
                    entry.songCount?.let { put("song_count", it) }
                    // The other values cover only stored songs.
                    if (!entry.isComplete) put("stored_songs", entry.songs.size)
                    put("liked_count", positions.size)
                    if (positions.isNotEmpty()) put("median_liked_position", positions[positions.size / 2])
                    putJsonArray("overlaps") {
                        overlaps.forEach { (other, songs) ->
                            addJsonObject {
                                put("playlist_id", other.playlist.id)
                                put("name", other.playlist.name)
                                put("songs", songs)
                            }
                        }
                    }
                    putJsonArray("sample") {
                        entry.songs.spread(sampleSize).forEach { add(it.label()) }
                    }
                }
            }
        }
    }
}

/** Takes songs from the whole list, because the first ones often come from one artist or evening. */
private fun List<SongItem>.spread(count: Int): List<SongItem> = if (size <= count) this else List(count) { this[it * size / count] }

internal class PlayedSong(
    val song: SongItem,
    playTimeMs: Long,
) {
    val minutes = playTimeMs / MS_PER_MINUTE

    /** Listening time in song lengths, so a long track does not outrank a short one that is played more often. */
    val fullPlays = song.duration?.takeIf { it > 0 }?.let { (playTimeMs.toDouble() / MS_PER_SECOND / it).roundToInt() }
}

/** Counts for a listener profile. Periods are equal parts of the liked songs, because likes from YouTube Music carry no dates. */
internal fun analyzeListening(
    liked: List<SongItem>,
    played: List<PlayedSong>,
    playlists: List<PlaylistContents>,
): JsonObject {
    val likesByArtist = liked.artistCounts()
    val durations = liked.mapNotNull { it.duration }.filter { it > 0 }.sorted()
    val songs = playlists.flatMap { it.songs }.associateBy { it.id }
    val playlistCounts = playlists.flatMap { it.songIds }.groupingBy { it }.eachCount()
    return buildJsonObject {
        put("liked_songs", liked.size)
        put("artists", likesByArtist.size)
        put("artists_with_one_song", likesByArtist.values.count { it == 1 })
        if (durations.isNotEmpty()) {
            put("total_hours", durations.sum() / SECONDS_PER_HOUR)
            put("median_seconds", durations[durations.size / 2])
            put("longest_quarter_from_seconds", durations[durations.size * 3 / 4])
        }
        putArtists("top_artists", likesByArtist, TOP_ARTISTS)
        putJsonArray("periods") {
            if (liked.isNotEmpty()) {
                liked.chunked((liked.size + PERIODS - 1) / PERIODS).forEach { part ->
                    addJsonObject {
                        put("songs", part.size)
                        putArtists("top_artists", part.artistCounts(), TOP_ARTISTS_PER_PERIOD)
                        putJsonArray("sample") { part.spread(SAMPLE_PER_PERIOD).forEach { add(it.label()) } }
                    }
                }
            }
        }
        putJsonArray("most_played") {
            played
                .sortedWith(compareByDescending<PlayedSong> { it.fullPlays ?: 0 }.thenByDescending { it.minutes })
                .take(MOST_PLAYED)
                .forEach { entry ->
                    addJsonObject {
                        put("song", entry.song.label())
                        entry.fullPlays?.let { put("full_plays", it) }
                        put("minutes", entry.minutes)
                    }
                }
        }
        put("incomplete_playlists", playlists.count { !it.isComplete })
        putJsonArray("in_most_playlists") {
            playlistCounts.entries
                .filter { it.value > 1 }
                .sortedByDescending { it.value }
                .take(TOP_ARTISTS)
                .forEach { (id, count) ->
                    addJsonObject {
                        put("song", songs.getValue(id).label())
                        put("playlists", count)
                    }
                }
        }
    }
}

private fun List<SongItem>.artistCounts(): Map<String, Int> =
    flatMap { song -> song.artists.map { it.name }.distinct() }.filter(String::isNotBlank).groupingBy { it }.eachCount()

private fun JsonObjectBuilder.putArtists(
    key: String,
    counts: Map<String, Int>,
    limit: Int,
) {
    putJsonArray(key) {
        counts.entries.sortedByDescending { it.value }.take(limit).forEach { (name, songs) ->
            addJsonObject {
                put("name", name)
                put("songs", songs)
            }
        }
    }
}

private fun SongItem.label(): String = "${artists.firstOrNull()?.name.orEmpty()} - $title"

internal fun exportPlaylists(
    contents: List<PlaylistContents>,
    unreadIds: List<String>,
): JsonObject =
    buildJsonObject {
        putJsonArray("unread_playlist_ids") { unreadIds.forEach { add(it) } }
        putJsonArray("playlists") {
            contents.forEach { entry ->
                addJsonObject {
                    put("playlist_id", entry.playlist.id)
                    put("name", entry.playlist.name)
                    entry.playlist.browseId?.let { put("youtube_playlist_id", it) }
                    putJsonArray("video_ids") { entry.songs.forEach { add(it.id) } }
                }
            }
        }
    }

/** The IDs that occur here more often than in [other], once for each extra copy. */
private fun List<String>.minusCopies(other: List<String>): List<String> {
    val copies = other.groupingBy { it }.eachCount()
    return groupingBy { it }.eachCount().flatMap { (id, count) -> List((count - (copies[id] ?: 0)).coerceAtLeast(0)) { id } }
}

/** Lists what changed since an export. Unchanged playlists only count. */
internal fun comparePlaylists(
    exported: JsonArray,
    contents: List<PlaylistContents>,
    unreadIds: List<String>,
): JsonObject {
    val current = contents.associateBy { it.playlist.id }
    val changes =
        exported.mapNotNull { element ->
            val old = element as? JsonObject ?: throw ApiException("Expected the playlists array of export_playlists.")
            val id = old.text("playlist_id") ?: throw ApiException("Each exported playlist needs a playlist_id.")
            val oldVideoIds = old["video_ids"] as? JsonArray ?: throw ApiException("Each exported playlist needs a video_ids array.")
            if (id in unreadIds) return@mapNotNull null
            val oldSongs = oldVideoIds.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            val now = current[id]
            val newSongs = now?.songs?.map { it.id }
            val renamed = now != null && now.playlist.name != old.text("name")
            val added = newSongs?.minusCopies(oldSongs).orEmpty()
            val removed = newSongs?.let { oldSongs.minusCopies(it) }.orEmpty()
            // Only songs with the same number of copies as before can show whether the order changed.
            val changedIds = (added + removed).toSet()
            val reordered = newSongs != null && newSongs.filterNot { it in changedIds } != oldSongs.filterNot { it in changedIds }
            if (now != null && !renamed && !reordered && added.isEmpty() && removed.isEmpty()) return@mapNotNull null
            buildJsonObject {
                put("playlist_id", id)
                put("name", old.text("name"))
                if (now == null) put("missing", true)
                if (renamed) put("new_name", now?.playlist?.name)
                if (reordered) put("reordered", true)
                if (added.isNotEmpty()) putJsonArray("added_video_ids") { added.forEach { add(it) } }
                if (removed.isNotEmpty()) putJsonArray("removed_video_ids") { removed.forEach { add(it) } }
            }
        }
    return buildJsonObject {
        put("unchanged", exported.size - changes.size - unreadIds.size)
        put("changed", JsonArray(changes))
        putJsonArray("unread_playlist_ids") { unreadIds.forEach { add(it) } }
    }
}

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
