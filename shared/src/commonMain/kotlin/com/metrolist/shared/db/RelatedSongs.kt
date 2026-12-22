package com.metrolist.shared.db

import com.metrolist.shared.db.entities.RelatedSongMap
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isNonMusicalVideo
import com.metrolist.shared.model.isPodcast

private const val RELATED_SONGS_LIMIT = 20

/** Stores the songs YouTube relates to [songId] for history-based Quick picks, unless they are already known. */
suspend fun MusicDatabase.recordRelatedSongs(
    songId: String,
    fetchRadio: suspend (String) -> List<SongItem>,
) {
    // Local files have no YouTube watch id, so their relations cannot be fetched.
    if (songId.startsWith("local_")) return
    val dao = dao()
    if (dao.hasRelatedSongs(songId)) return
    val related =
        fetchRadio(songId)
            .filter { it.id.isNotBlank() && it.id != songId && !it.isNonMusicalVideo && !it.isPodcast }
            .distinctBy { it.id }
            .take(RELATED_SONGS_LIMIT)
    if (related.isEmpty()) return
    withDatabaseTransaction {
        // Recheck inside the transaction: overlapping qualified plays of the
        // same seed could both pass the check above before either write.
        if (dao.hasRelatedSongs(songId)) return@withDatabaseTransaction
        related.forEach { relatedSong ->
            dao.upsertHistorySong(relatedSong)
            dao.insert(RelatedSongMap(songId = songId, relatedSongId = relatedSong.id))
        }
    }
}
