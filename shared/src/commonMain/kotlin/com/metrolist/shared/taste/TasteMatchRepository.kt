/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.taste

import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.historyArtistStatistics
import com.metrolist.shared.db.historySongStatistics
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlist.addSongToStoredPlaylist
import com.metrolist.shared.playlist.createStoredLocalPlaylist
import kotlin.time.Clock

suspend fun MusicDatabase.tasteSnapshot(): TasteSnapshot {
    val now = Clock.System.now().toEpochMilliseconds()
    return TasteSnapshot(
        artists =
            historyArtistStatistics(0L, now)
                .sortedByDescending { it.playTimeMs }
                .map { it.name }
                .take(TasteMatch.MAX_ARTISTS),
        trackIds =
            historySongStatistics(0L, now)
                .sortedByDescending { it.playTimeMs }
                .map { it.songId }
                .filter(TasteMatch::isTrackId)
                .take(TasteMatch.MAX_TRACKS),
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
