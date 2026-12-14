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
    val favorites: List<SavedTrack> = emptyList(),
    val playlists: List<SavedPlaylist> = emptyList(),
    val localPlaylists: String? = null,
) {
    @Serializable
    data class SavedPlaylist(
        val id: String,
        val title: String,
        val songs: List<SavedTrack> = emptyList(),
    )

    @Serializable
    data class SavedTrack(
        val videoId: String,
        val title: String = "",
        val artist: String = "",
        val artistId: String? = null,
        val albumName: String? = null,
        val albumId: String? = null,
        val thumbnailUrl: String? = null,
        val durationText: String? = null,
        val isVideo: Boolean = false,
    )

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
    return try {
        bitChordJson.decodeFromString<BitChordBackup>(readUtf8()).toLibrary()
    } catch (_: SerializationException) {
        throw UnsupportedForeignLibraryException()
    }
}

private fun BitChordBackup.toLibrary(): ForeignLibrary {
    val supported =
        when (app) {
            "bitchord", "bitchard", "chordplay", "laya", "rechord", "tunetable", "zenith" -> version == 1
            "auden" -> version == 2
            else -> false
        }
    if (!supported) throw UnsupportedForeignLibraryException()

    val songs = mutableMapOf<String, ForeignSong>()
    val plays = mutableListOf<ForeignPlay>()
    val months = mutableSetOf<String>()
    for (bucket in listening.sortedBy { it.month }) {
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

    fun merge(
        track: BitChordBackup.SavedTrack,
        liked: Boolean = false,
    ): String? {
        val id = track.videoId.takeIf(::isYouTubeVideoId) ?: return null
        val previous = songs[id] ?: ForeignSong(id, track.title)
        songs[id] =
            previous.copy(
                title = previous.title.ifBlank { track.title },
                artists =
                    previous.artists.ifEmpty {
                        listOfNotNull(
                            track.artist.takeIf(String::isNotBlank)?.let { ForeignArtist(track.artistId?.youtubeChannelId(), it) },
                        )
                    },
                albumId = previous.albumId ?: track.albumId,
                albumName = previous.albumName ?: track.albumName,
                thumbnailUrl = previous.thumbnailUrl ?: track.thumbnailUrl.remoteArtwork(),
                durationSeconds = previous.durationSeconds ?: track.durationText?.let(::parseDurationText),
                isVideo = previous.isVideo || track.isVideo,
                liked = previous.liked || liked,
            )
        return id
    }

    if (app == "bitchard") favorites.forEach { merge(it, liked = true) }
    val saved =
        when {
            app == "bitchard" -> playlists

            // Sonara keeps the BitChord tag but embeds its playlist array as a JSON string.
            app == "bitchord" && localPlaylists != null -> bitChordJson.decodeFromString<List<BitChordBackup.SavedPlaylist>>(localPlaylists)

            else -> emptyList()
        }
    val playlistIds = mutableSetOf<String>()
    val lists =
        saved.map { list ->
            if (list.id.isBlank() || !playlistIds.add(list.id)) throw UnsupportedForeignLibraryException()
            ForeignPlaylist(
                name = list.title,
                browseId = null,
                songIds = list.songs.mapNotNull { merge(it) },
                isEditable = true,
                localCopy = true,
                sourceLocalId = "$app:${list.id}",
            )
        }
    return ForeignLibrary(ForeignLibraryFamily.BITCHORD, songs.values.toList(), lists, plays, emptyList(), emptyList())
}
