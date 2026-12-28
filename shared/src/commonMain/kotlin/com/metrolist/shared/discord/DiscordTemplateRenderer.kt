package com.metrolist.shared.discord

import com.metrolist.shared.api.isAlbumBrowseId
import com.metrolist.shared.utils.ShareUrls

object DiscordTemplateRenderer {
    fun render(
        template: String,
        title: String,
        artist: String,
        album: String?,
        songId: String = "",
        artistId: String = "",
        albumId: String = "",
        unknownAlbum: String = "",
        playlist: String? = null,
    ): String {
        val artistUrl = if (artistId.isNotEmpty()) "https://music.youtube.com/channel/$artistId" else ""
        val songUrl = if (songId.isNotEmpty()) "${DiscordDefaults.YOUTUBE_WATCH_URL}$songId" else ""
        val albumUrl =
            when {
                albumId.isAlbumBrowseId() -> ShareUrls.album(albumId)
                albumId.isNotEmpty() -> "https://music.youtube.com/playlist?list=$albumId"
                else -> songUrl
            }
        return template
            // First, so that a song title spelling out the token cannot reveal the playlist.
            .replace("{playlist.name}", playlist.orEmpty())
            .replace("{playlist_name}", playlist.orEmpty())
            .replace("{song.name}", title)
            .replace("{song_name}", title)
            .replace("{song.title}", title)
            .replace("{song_title}", title)
            .replace("{song.url}", songUrl)
            .replace("{song_url}", songUrl)
            .replace("{artist.name}", artist)
            .replace("{artist_name}", artist)
            .replace("{artist.url}", artistUrl)
            .replace("{artist_url}", artistUrl)
            .replace("{album.name}", album ?: unknownAlbum)
            .replace("{album_name}", album ?: unknownAlbum)
            .replace("{album.url}", albumUrl)
            .replace("{album_url}", albumUrl)
            .replace("{video_id}", songId)
            .replace("{video.id}", songId)
            .replace("{song.id}", songId)
            .replace("{song_id}", songId)
    }
}
