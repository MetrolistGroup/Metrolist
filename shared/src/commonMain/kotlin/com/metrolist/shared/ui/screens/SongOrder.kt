package com.metrolist.shared.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.metrolist.shared.model.PlaylistSongSort
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.SortDirection
import com.metrolist.shared.model.playlistOccurrenceIdentity
import com.metrolist.shared.ui.playback.LocalPlaybackController

private fun SongItem.matchesOccurrence(other: SongItem): Boolean =
    this === other || (id == other.id && playlistOccurrenceIdentity() == other.playlistOccurrenceIdentity())

internal class SongOrder(
    val songs: List<SongItem>?,
    val whenReady: ((List<SongItem>) -> Unit) -> Unit,
) {
    fun clickTrack(
        displayed: List<SongItem>,
        index: Int,
        selecting: Boolean,
        click: (SongItem, List<SongItem>, Int) -> Unit,
    ) {
        val song = displayed[index]
        // Search can hide earlier copies of the same song.
        val full = songs ?: displayed
        val fullIndex =
            if (full.size == displayed.size) {
                index
            } else {
                var copy = (0 until index).count { displayed[it] == song }
                full.indexOfFirst { it == song && copy-- == 0 }.takeIf { it >= 0 } ?: return
            }
        val priorOccurrences = (0 until fullIndex).count { full[it].matchesOccurrence(song) }

        fun dispatch(queue: List<SongItem>) {
            // The final album page can recreate tracks with a total count. History sorts keep repeats in order.
            var occurrence = priorOccurrences
            val target = queue.indexOfFirst { it.matchesOccurrence(song) && occurrence-- == 0 }
            if (target >= 0) click(queue[target], queue, target)
        }
        if (selecting) songs?.let(::dispatch) else whenReady(::dispatch)
    }
}

private class PendingPlayback(
    var source: List<SongItem>,
) {
    var action: ((List<SongItem>) -> Unit)? = null
}

@Composable
internal fun rememberSongOrder(
    id: String,
    source: List<SongItem>,
    sorted: List<SongItem>?,
    sort: PlaylistSongSort?,
    direction: SortDirection,
    query: String,
    selecting: Boolean,
): SongOrder {
    val playback = LocalPlaybackController.current
    var previous by remember(id) { mutableStateOf<Pair<List<SongItem>, List<SongItem>>?>(null) }
    // Only the latest tap for this view can run when the history query finishes.
    val pending =
        remember(playback, id, sort, direction, query, selecting) {
            PendingPlayback(source)
        }
    SideEffect {
        val old = pending.source
        if (pending.action != null && old !== source &&
            (source.size < old.size || old.indices.any { !old[it].matchesOccurrence(source[it]) })
        ) {
            pending.action = null
        }
        pending.source = source
        if (sorted != null) {
            previous = source to sorted
            val action = pending.action
            pending.action = null
            action?.invoke(sorted)
        }
    }
    val visible = sorted ?: previous?.let { (oldSource, oldOrder) -> if (source == oldSource) oldOrder else source }
    return remember(visible, sorted, pending) {
        SongOrder(visible) { action ->
            if (sorted == null) {
                val generation = playback.reserveExplicitPlaybackGeneration()
                pending.action = { queue ->
                    if (playback.explicitPlaybackGeneration == generation) action(queue)
                }
            } else {
                action(sorted)
            }
        }
    }
}
