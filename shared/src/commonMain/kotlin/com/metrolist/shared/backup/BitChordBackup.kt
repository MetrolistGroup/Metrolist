/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okio.BufferedSource

private const val MAX_BITCHORD_BYTES = 32L * 1024 * 1024
private val bitChordJson = Json { ignoreUnknownKeys = true }

@Serializable
private data class BitChordBackup(
    val app: String,
    val version: Int,
    val listening: List<Month>,
) {
    @Serializable
    data class Month(
        val month: String,
        val tracks: List<Track> = emptyList(),
    )

    @Serializable
    data class Track(
        val id: String,
        val title: String = "",
        val artist: String = "",
        val artistId: String? = null,
        val album: String? = null,
        val albumId: String? = null,
        val art: String? = null,
        val ms: Long = 0,
        val last: Long = 0,
        val podcast: Boolean = false,
    )
}

internal fun BufferedSource.readBitChordBackupOrNull(): ForeignLibrary? {
    if (exhausted()) return null
    val first = peek().readByte().toInt().toChar()
    if (first != '{' && !first.isWhitespace()) return null
    if (request(MAX_BITCHORD_BYTES + 1)) throw UnsupportedForeignLibraryException()
    val backup =
        try {
            bitChordJson.decodeFromString<BitChordBackup>(readUtf8())
        } catch (_: SerializationException) {
            throw UnsupportedForeignLibraryException()
        }
    if (backup.app != "bitchord" || backup.version != 1) throw UnsupportedForeignLibraryException()

    val songs = mutableMapOf<String, ForeignSong>()
    val plays = mutableListOf<ForeignPlay>()
    val months = mutableSetOf<String>()
    for (bucket in backup.listening.sortedBy { it.month }) {
        if (!months.add(bucket.month)) throw UnsupportedForeignLibraryException()
        val seen = mutableSetOf<String>()
        for (track in bucket.tracks) {
            if (!isYouTubeVideoId(track.id)) continue
            val previous = songs[track.id]
            val total = previous?.totalPlayTimeMs ?: 0L
            if (!seen.add(track.id) || track.ms !in 0L..(Long.MAX_VALUE - total)) throw UnsupportedForeignLibraryException()
            val artist = track.artist.takeIf(String::isNotBlank)?.let { ForeignArtist(track.artistId?.youtubeChannelId(), it) }
            songs[track.id] =
                ForeignSong(
                    id = track.id,
                    title = track.title.ifBlank { previous?.title.orEmpty() },
                    artists = artist?.let { listOf(it) } ?: previous?.artists.orEmpty(),
                    albumId = track.albumId ?: previous?.albumId,
                    albumName = track.album ?: previous?.albumName,
                    thumbnailUrl = track.art.remoteArtwork() ?: previous?.thumbnailUrl,
                    totalPlayTimeMs = total + track.ms,
                    isEpisode = track.podcast || previous?.isEpisode == true,
                )
            // Replay records the last listen in each month, but only the whole month's duration.
            if (track.last > 0) plays += ForeignPlay(track.id, track.last, 0, playTimeKnown = false)
        }
    }
    return ForeignLibrary(ForeignLibraryFamily.BITCHORD, songs.values.toList(), emptyList(), plays, emptyList(), emptyList())
}
