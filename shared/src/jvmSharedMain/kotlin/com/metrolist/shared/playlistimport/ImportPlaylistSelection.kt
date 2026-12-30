package com.metrolist.shared.playlistimport

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.spotifyimport.SpotifyImportManager

/** Keep choices per source playlist across preview, destination and back navigation. */
class ImportPlaylistSelection(
    private val playlists: List<SpotifyImportManager.LoadedPlaylist>,
) {
    private val selections =
        playlists.map { playlist ->
            // Only materialize picker metadata for playlists the listener opens.
            ImportSongSelection(playlist.tracks.size) { playlist.tracks.map(SpotifyImportManager.ImportTrack::toCsvTrack) }
        }

    fun selection(index: Int): ImportSongSelection = selections[index]

    val totalCount = selections.sumOf { it.size }
    val selectedCount by derivedStateOf { selections.sumOf { it.selectedCount } }
    val playlistCount by derivedStateOf { selections.count { it.hasSelection } }
    val canImport get() = selectedCount > 0 && selections.none { it.comparing }

    fun suggestedDestination(
        index: Int,
        library: List<PlaylistEntity>,
        synced: Boolean,
    ): PlaylistEntity? {
        if (playlists.size < 2) return null
        val title = playlists[index].name.trim()
        if (title.isEmpty() || playlists.count { it.name.trim().equals(title, ignoreCase = true) } != 1) return null
        return library.singleOrNull { playlist ->
            playlist.isEditable && playlist.isLocal != synced && (playlist.isLocal || !playlist.browseId.isNullOrBlank()) &&
                playlist.name.trim().equals(title, ignoreCase = true) && selections.none { it.updateTarget?.id == playlist.id }
        }
    }

    fun selectedImports(
        source: String,
        provider: ImportSourceType,
    ): List<ImportedPlaylistData> =
        playlists.mapIndexedNotNull { index, playlist ->
            val choice = selections[index]
            if (!choice.hasSelection) return@mapIndexedNotNull null
            ImportedPlaylistData(
                title = playlist.name,
                tracks = choice.selectedTracks,
                source = source,
                provider = provider,
                coverUrl = playlist.image,
                existingDestination = choice.updateTarget,
            )
        }
}
