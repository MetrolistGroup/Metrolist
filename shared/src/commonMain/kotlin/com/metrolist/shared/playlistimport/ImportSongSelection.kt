package com.metrolist.shared.playlistimport

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack

/** Source positions stay independent, including repeated recordings and identically named songs. */
class ImportSongSelection internal constructor(
    val size: Int,
    loadTracks: () -> List<CsvTrack>,
) {
    constructor(tracks: List<CsvTrack>) : this(tracks.size, { tracks })

    val tracks by lazy(loadTracks)
    internal var checked by mutableStateOf(BooleanArray(size) { true })
        private set
    internal var comparing by mutableStateOf(false)
    internal var comparison by mutableStateOf<Comparison?>(null)
        private set
    internal val updateTarget get() = comparison?.takeIf { it.updateExisting }?.playlist
    val selectedCount by derivedStateOf { checked.count { it } }
    val hasSelection get() = selectedCount > 0
    val canImport get() = hasSelection && !comparing
    internal val allSelected get() = selectedCount == size
    val selectedTracks get() = filter(tracks)

    internal fun <T> filter(source: List<T>): List<T> {
        require(source.size == size)
        if (allSelected) return source
        val mask = checked
        return source.filterIndexed { index, _ -> mask[index] }
    }

    internal fun selectAll(value: Boolean) {
        checked = BooleanArray(size) { value }
    }

    internal fun setChecked(
        index: Int,
        value: Boolean,
    ) {
        checked = checked.copyOf().also { it[index] = value }
    }

    internal fun setVisible(
        indices: List<Int>?,
        value: Boolean,
    ) {
        if (indices == null) {
            selectAll(value)
        } else {
            checked = checked.copyOf().also { copy -> indices.forEach { copy[it] = value } }
        }
    }

    internal class Comparison(
        val playlist: PlaylistEntity,
        val missing: BooleanArray,
        val previous: BooleanArray,
        val updateExisting: Boolean,
    )

    internal fun selectMissing(
        playlist: PlaylistEntity,
        missing: BooleanArray,
        updateExisting: Boolean,
    ) {
        require(missing.size == size)
        comparison = Comparison(playlist, missing, checked, updateExisting)
        checked = missing
    }

    internal fun undoComparison() {
        checked = comparison?.previous ?: return
        comparison = null
    }

    fun applyTo(data: ImportedPlaylistData): ImportedPlaylistData =
        if (allSelected) data else data.copy(tracks = filter(data.tracks), sourceYouTubePlaylistId = null)
}
