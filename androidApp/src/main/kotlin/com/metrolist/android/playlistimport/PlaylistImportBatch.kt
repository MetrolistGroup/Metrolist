package com.metrolist.android.playlistimport

import com.metrolist.shared.playlistimport.ImportSourceType
import com.metrolist.shared.playlistimport.ImportedPlaylistData
import com.metrolist.shared.playlistimport.PlaylistImportManager
import com.metrolist.shared.spotifyimport.SpotifyImportManager

internal fun preparePlaylistBatch(
    playlists: List<SpotifyImportManager.LoadedPlaylist>,
    source: String,
    provider: ImportSourceType,
): List<ImportedPlaylistData> =
    playlists.map { playlist ->
        ImportedPlaylistData(
            title = playlist.name,
            tracks =
                playlist.tracks.map {
                    PlaylistImportManager
                        .CsvTrack(
                            it.title,
                            it.artist,
                            null,
                            album = it.album,
                            durationSeconds = it.durationSeconds,
                            isExplicit = it.isExplicit,
                        )
                },
            source = source,
            provider = provider,
            coverUrl = playlist.image,
        )
    }

internal fun preparePlaylistPreview(
    playlist: SpotifyImportManager.LoadedPlaylist?,
    fallbackTitle: String,
    source: String,
    provider: ImportSourceType,
): ImportedPlaylistData =
    if (playlist == null) {
        ImportedPlaylistData(fallbackTitle, emptyList(), source = source, provider = provider, sourcePlaylistCount = 0)
    } else {
        preparePlaylistBatch(listOf(playlist), source, provider).single()
    }
