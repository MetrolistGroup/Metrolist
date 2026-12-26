package com.metrolist.shared.playlistimport

import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack
import com.metrolist.shared.playlistimport.PlaylistImportManager.Destination
import kotlinx.serialization.Serializable

@Serializable
internal data class PendingSong(
    val index: Int,
    val source: CsvTrack,
    val selectedId: String?,
    val attempted: Boolean = selectedId != null,
    val selectedLabel: String? = null,
)

@Serializable
internal data class SavedOccurrence(
    val index: Int,
    val songId: String,
    val mappingId: Int?,
    val setVideoId: String?,
    val source: CsvTrack? = null,
)

@Serializable
internal data class PendingImport(
    val id: String,
    val revision: String,
    val name: String,
    val account: String,
    val provider: ImportSourceType?,
    val favorites: Boolean,
    val remote: Boolean,
    val playlistId: String?,
    val browseId: String?,
    val songs: List<PendingSong>,
    val saved: List<SavedOccurrence> = emptyList(),
    val writing: Boolean = false,
    val creatingLocal: Boolean = false,
    val creatingRemote: Boolean = false,
    val failedIndices: Set<Int> = emptySet(),
    val beforeMappings: Set<Int>? = null,
    val beforeRemote: Set<String>? = null,
    val sourceYouTubePlaylistId: String? = null,
    val placing: List<SavedOccurrence> = emptyList(),
    val remoteReceipts: Map<Int, String> = emptyMap(),
) {
    val creationUncertain get() = writing && creatingRemote && remote && playlistId == null && browseId == null

    fun destination(current: PlaylistEntity?): Destination? =
        when {
            favorites -> {
                Destination.Favorites
            }

            playlistId != null -> {
                current
                    ?.takeIf { it.id == playlistId && it.browseId == browseId && it.isLocal != remote && it.isEditable }
                    ?.let { Destination.EXISTING(it) }
            }

            // A crash after requesting creation but before receiving an ID must not create a second playlist.
            writing && remote -> {
                null
            }

            remote -> {
                Destination.NewSynced
            }

            else -> {
                Destination.NewLocal
            }
        }

    fun forReview(current: PlaylistEntity?): ReviewPlaylist {
        val destination = destination(current)
        val committed = placing.mapTo(mutableSetOf()) { it.index } + remoteReceipts.keys
        return ReviewPlaylist(
            name = current?.name ?: name,
            tracks = songs.map { it.source },
            destination = destination ?: if (remote) Destination.NewSynced else Destination.NewLocal,
            provider = provider,
            pendingId = id,
            blocked = destination == null || account != reviewAccount(),
            creationUncertain = creationUncertain,
            revision = revision,
            account = account,
            selectedIds = songs.map { it.selectedId },
            selectedLabels = songs.map { it.selectedLabel },
            committedIndices = songs.mapIndexedNotNull { i, song -> i.takeIf { song.index in committed } }.toSet(),
            sourceYouTubePlaylistId = sourceYouTubePlaylistId,
        )
    }
}
