package com.metrolist.shared.playlistimport

import com.metrolist.shared.api.YouTubeRepository.PlaybackTrackingSession
import com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack
import com.metrolist.shared.playlistimport.PlaylistImportManager.Destination
import com.metrolist.shared.playlistimport.PlaylistImportManager.IncompleteImportException
import com.metrolist.shared.playlistimport.PlaylistImportManager.Resolution
import com.metrolist.shared.playlistimport.PlaylistImportManager.TrackResolution
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class PlaylistImportBatchResult(
    val completedCount: Int,
    val failures: List<Pair<String, Throwable>>,
    val summary: ImportProgressState.Completed,
    private val unsavedTracks: List<CsvTrack> = emptyList(),
) {
    fun exception(message: String): PlaylistImportBatchException {
        val missing =
            failures.flatMap { (_, error) ->
                val partial = error as? IncompleteImportException
                // The combined review already includes every unresolved source entry.
                partial?.missingTracks?.dropLast(partial.unresolvedCount).orEmpty()
            }
        return PlaylistImportBatchException(message, unsavedTracks + missing + summary.unresolvedTracks)
    }
}

class PlaylistImportBatchException(
    message: String,
    val missingTracks: List<CsvTrack>,
) : Exception(message)

/** Account imports use one destination per source, but ask for all replacement decisions together. */
suspend fun importPlaylistBatch(
    manager: PlaylistImportManager,
    playlists: List<ImportedPlaylistData>,
    title: String,
    destination: Destination,
    session: PlaybackTrackingSession = manager.importSession(),
    update: (ImportProgressState) -> Unit,
): PlaylistImportBatchResult {
    require(destination == Destination.NewLocal || destination == Destination.NewSynced)
    // Never redirect a confirmed update when sign-in changes between review and import.
    val updates = playlists.mapNotNull { it.existingDestination }
    if (updates.any { it.isLocal == destination.isRemote } || updates.distinctBy { it.id }.size != updates.size) {
        throw ImportException(ImportErrorKey.Generic)
    }

    fun ImportedPlaylistData.target() = existingDestination?.let { Destination.EXISTING(it) } ?: destination

    val failures = mutableListOf<Pair<String, Throwable>>()
    val unsavedTracks = mutableListOf<CsvTrack>()
    val total = playlists.sumOf { it.tracks.size }
    val sources = mutableListOf<ImportedPlaylistData>()
    val outcomes = mutableListOf<TrackResolution>()
    val headings = mutableMapOf<Int, ImportedPlaylistData>()
    var first: Resolution? = null
    var processed = 0
    for (data in playlists) {
        currentCoroutineContext().ensureActive()
        try {
            val resolution = manager.matchForImport(data.tracks, data.target(), data.provider, processed, total, true, session, update)
            if (first == null) first = resolution
            if (resolution.outcomes.isNotEmpty()) headings[outcomes.size] = data
            sources.add(data)
            outcomes.addAll(resolution.outcomes)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            failures.add(data.title to error)
            // This source never reached the combined review.
            unsavedTracks.addAll(data.tracks)
        }
        processed += data.tracks.size
    }

    val initial =
        first?.let {
            manager.checkSession(it)
            Resolution(outcomes, it.session)
        }
    val reviewed =
        if (initial != null && initial.matches.size < outcomes.size) {
            UnmatchedSongReview(title, manager, initial, destination, null, headings).awaitChoices(update)
        } else {
            initial?.withoutRepeats(destination, headings)
        }

    var imported = 0
    var completed = 0
    var offset = 0
    if (reviewed != null) {
        val matchCount = reviewed.matches.size
        update(ImportProgressState.SavingToLibrary(0, matchCount))
        for (source in sources) {
            val end = offset + source.tracks.size
            val part = Resolution(reviewed.outcomes.subList(offset, end), reviewed.session)
            offset = end
            try {
                currentCoroutineContext().ensureActive()
                // A user can skip every row of one playlist in a combined review.
                if (part.matches.isEmpty()) continue
                val result =
                    manager
                        .importResolvedTracks(
                            source.title,
                            part,
                            source.target(),
                            source.provider,
                            coverUrl = source.coverUrl,
                        ) { saved, _, _ -> update(ImportProgressState.SavingToLibrary(imported + saved, matchCount)) }
                        .getOrThrow()
                imported += result.importedSongCount
                completed++
            } catch (error: CancellationException) {
                val saved = imported + ((error as? PlaylistImportManager.CancelledImportException)?.importedSongCount ?: 0)
                if (saved > 0) update(ImportProgressState.Cancelled(saved, title))
                throw error
            } catch (error: Exception) {
                if (error is IncompleteImportException) {
                    imported += error.importedSongCount
                } else {
                    // Creation or validation failed before any writes. Skipped rows stay excluded.
                    part.matches.mapTo(unsavedTracks) { it.first }
                }
                failures.add(source.title to error)
            }
        }
    }
    return PlaylistImportBatchResult(
        completed,
        failures,
        ImportProgressState.Completed(
            playlistTitle = title,
            totalSourceTracks = total,
            resolvedTracks = reviewed?.matches?.size ?: 0,
            importedTracks = imported,
            destinationName = title,
            unresolvedTracks = reviewed?.unresolved.orEmpty(),
            searchLimited = reviewed?.searchLimited == true,
        ),
        unsavedTracks,
    )
}
