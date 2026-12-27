/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.taste

import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.api.lastfm.LastFmListen
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.historyStatisticsSnapshot
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlist.addSongToStoredPlaylist
import com.metrolist.shared.playlist.createStoredLocalPlaylist
import kotlin.time.Clock

/** All-time taste, counting the [lastFm] scrobbles the way Statistics does. */
suspend fun MusicDatabase.tasteSnapshot(lastFm: List<LastFmListen> = emptyList()): TasteSnapshot {
    val statistics =
        historyStatisticsSnapshot(0L, Clock.System.now().toEpochMilliseconds(), catalogArtistIds = true, lastFm = lastFm)
    return TasteMatch.snapshotOf(
        artists = statistics.artists.sortedByDescending { it.playTimeMs }.map { it.name },
        trackIds = statistics.songs.sortedByDescending { it.playTimeMs }.map { it.songId },
    )
}

/** Saves [songs] as a new local playlist and returns how many could be added. */
suspend fun saveTasteBlend(
    database: MusicDatabase,
    repository: YouTubeRepository,
    name: String,
    songs: List<SongItem>,
): Result<Int> =
    createStoredLocalPlaylist(database, name).mapCatching { playlist ->
        songs.count { song -> addSongToStoredPlaylist(database, repository, playlist.id, song).isSuccess }
    }
