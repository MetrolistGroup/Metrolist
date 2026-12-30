package com.metrolist.shared.playlistimport

import com.metrolist.innertubex.InnerTubeHttpException
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.import_error_empty_input
import com.metrolist.shared.generated.resources.import_error_empty_playlist
import com.metrolist.shared.generated.resources.import_error_file_read_failed
import com.metrolist.shared.generated.resources.import_error_generic
import com.metrolist.shared.generated.resources.import_error_incomplete_source
import com.metrolist.shared.generated.resources.import_error_local_files_require_local_playlist
import com.metrolist.shared.generated.resources.import_error_no_library_matches
import com.metrolist.shared.generated.resources.import_error_no_tracks_recognized
import com.metrolist.shared.generated.resources.import_error_no_tracks_to_import
import com.metrolist.shared.generated.resources.import_error_resolution_failed
import com.metrolist.shared.generated.resources.import_error_search_limited
import com.metrolist.shared.generated.resources.import_error_track_limit
import com.metrolist.shared.generated.resources.import_error_unsupported_link
import com.metrolist.shared.generated.resources.import_error_unsupported_playlist_entries
import com.metrolist.shared.generated.resources.import_error_youtube_dedicated_flow
import com.metrolist.shared.generated.resources.import_notification_failed
import com.metrolist.shared.generated.resources.import_save_incomplete
import com.metrolist.shared.generated.resources.import_save_remaining
import com.metrolist.shared.generated.resources.import_save_repeats
import com.metrolist.shared.generated.resources.import_unresolved_songs
import com.metrolist.shared.generated.resources.n_song
import com.metrolist.shared.generated.resources.youtube_request_failed_http
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString

fun Throwable?.missingImportTracks(): List<PlaylistImportManager.CsvTrack> =
    when (this) {
        is PlaylistImportManager.IncompleteImportException -> missingTracks
        is PlaylistImportBatchException -> missingTracks
        else -> emptyList()
    }

/** Keep the counts and the reasons together in both the notification and the retained import details. */
suspend fun PlaylistImportBatchResult.statusMessage(counts: String): String =
    buildString {
        append(counts)
        val unresolved = summary.unresolvedTracks.size
        if (unresolved > 0) {
            append('\n')
            append(getPluralString(Res.plurals.import_unresolved_songs, unresolved, unresolved))
        }
        if (summary.searchLimited) {
            append('\n')
            append(getString(Res.string.import_error_search_limited))
        }
        for ((name, error) in failures) {
            // A provider's raw exception can include request URLs and account details.
            val reason =
                when (error) {
                    is PlaylistImportManager.IncompleteImportException, is ImportException -> importErrorMessage(error)
                    is InnerTubeHttpException -> getString(Res.string.youtube_request_failed_http, error.status.value)
                    else -> if (error.cause is ImportException) importErrorMessage(error) else getString(Res.string.import_error_generic)
                }
            append('\n')
            append(getString(Res.string.import_notification_failed, name, reason))
        }
    }

/** Message for a failed import in the Android and desktop backup settings. */
suspend fun importErrorMessage(throwable: Throwable?): String {
    if (throwable is PlaylistImportManager.IncompleteImportException) {
        val count = throwable.confirmedSongCount
        val missing = throwable.failedSongCount
        val unresolved =
            throwable.unresolvedCount.takeIf { it > 0 }?.let {
                getPluralString(Res.plurals.import_unresolved_songs, it, it)
            }
        if (missing > 0 && missing == throwable.unconfirmedRepeats && unresolved == null) {
            return getString(Res.string.import_save_repeats, throwable.playlist.name, count, missing)
        }
        val summary =
            getString(Res.string.import_save_incomplete, getPluralString(Res.plurals.n_song, count, count), throwable.playlist.name)
        val remaining = getString(Res.string.import_save_remaining, getPluralString(Res.plurals.n_song, missing, missing))
        val reason =
            when (val cause = throwable.cause) {
                is InnerTubeHttpException -> getString(Res.string.youtube_request_failed_http, cause.status.value)
                is ImportException -> importErrorMessage(cause)
                else -> null
            }
        return listOfNotNull(summary, remaining, unresolved, reason).joinToString("\n")
    }
    val key = (throwable as? ImportException)?.errorKey ?: (throwable?.cause as? ImportException)?.errorKey
    return when (key) {
        ImportErrorKey.EmptyInput -> getString(Res.string.import_error_empty_input)
        ImportErrorKey.YouTubeDedicatedFlow -> getString(Res.string.import_error_youtube_dedicated_flow)
        ImportErrorKey.InvalidYouTubeUrl -> getString(Res.string.import_error_empty_playlist)
        ImportErrorKey.NoTracksRecognized -> getString(Res.string.import_error_no_tracks_recognized)
        ImportErrorKey.NoTracksToImport -> getString(Res.string.import_error_no_tracks_to_import)
        ImportErrorKey.ResolutionFailed -> getString(Res.string.import_error_resolution_failed)
        ImportErrorKey.SearchLimited -> getString(Res.string.import_error_search_limited)
        ImportErrorKey.IncompleteSource -> getString(Res.string.import_error_incomplete_source)
        ImportErrorKey.NoLibraryMatches -> getString(Res.string.import_error_no_library_matches)
        ImportErrorKey.UnsupportedPlaylistEntries -> getString(Res.string.import_error_unsupported_playlist_entries)
        ImportErrorKey.LocalFilesRequireLocalPlaylist -> getString(Res.string.import_error_local_files_require_local_playlist)
        ImportErrorKey.FileReadFailed -> getString(Res.string.import_error_file_read_failed)
        ImportErrorKey.TooManyTracks -> getString(Res.string.import_error_track_limit, PlaylistImportManager.MAX_PLAYLIST_TRACKS)
        ImportErrorKey.Generic -> getString(Res.string.import_error_generic)
        null -> throwable?.message ?: getString(Res.string.import_error_unsupported_link)
    }
}
