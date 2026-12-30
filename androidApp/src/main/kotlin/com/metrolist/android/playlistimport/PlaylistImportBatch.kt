package com.metrolist.android.playlistimport

import com.metrolist.shared.playlistimport.ImportSourceType
import com.metrolist.shared.playlistimport.ImportedPlaylistData
import com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack
import com.metrolist.shared.spotifyimport.SpotifyImportManager

internal fun SpotifyImportManager.LoadedPlaylist.preparePlaylistPreview(
    source: String,
    provider: ImportSourceType,
    tracks: List<CsvTrack>,
): ImportedPlaylistData =
    ImportedPlaylistData(
        title = name,
        tracks = tracks,
        source = source,
        provider = provider,
        coverUrl = image,
    )
