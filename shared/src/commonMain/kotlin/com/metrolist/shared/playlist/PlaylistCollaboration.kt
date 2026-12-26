package com.metrolist.shared.playlist

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.metrolist.shared.api.PlaylistChannelRequiredException
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.PlaylistSharing
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.utils.PlaylistInvite
import com.metrolist.shared.utils.parsePlaylistInvite
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Holds the collaboration dialogs above the menu or link that opened them, which closes first. */
object PlaylistCollaboration {
    var playlist by mutableStateOf<PlaylistItem?>(null)
        private set
    var invite by mutableStateOf<PlaylistInvite?>(null)
        private set

    fun manage(playlist: PlaylistItem) {
        this.playlist = playlist
    }

    /** Asks before joining, because opening a link must not change the account by itself. Other links withdraw the offer. */
    fun offerInvite(link: String?) {
        invite = link?.let(::parsePlaylistInvite)
    }

    fun dismissPlaylist() {
        playlist = null
    }

    /** Leaves a newer invite open when an earlier one finishes joining. */
    fun dismissInvite(finished: PlaylistInvite) {
        if (invite == finished) invite = null
    }
}

enum class PlaylistCollaborationFailure {
    CHANNEL_REQUIRED,
    LOAD,
    UPDATE,
}

/** State of the owner's dialog for one playlist. */
internal class PlaylistCollaborationEditor(
    private val scope: CoroutineScope,
    private val playlistId: String,
    private val repository: YouTubeRepository = GlobalYouTubeRepository.instance,
) {
    var sharing by mutableStateOf<PlaylistSharing?>(null)
        private set
    var link by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var failure by mutableStateOf<PlaylistCollaborationFailure?>(null)
        private set

    fun load() = run(PlaylistCollaborationFailure.LOAD) { sharing = repository.playlistSharing(playlistId).getOrThrow() }

    fun createLink() =
        run(PlaylistCollaborationFailure.UPDATE) {
            if (sharing?.isPrivate == true) {
                repository.makePlaylistUnlisted(playlistId).getOrThrow()
                sharing = sharing?.copy(isPrivate = false)
            }
            link = repository.createPlaylistInvite(playlistId).getOrThrow()
            sharing = sharing?.copy(collaborators = sharing?.collaborators.orEmpty())
            PlaylistChanges.notifyChanged(playlistId)
        }

    fun stop() =
        run(PlaylistCollaborationFailure.UPDATE) {
            repository.stopPlaylistCollaboration(playlistId).getOrThrow()
            link = null
            sharing = sharing?.copy(collaborators = null)
            PlaylistChanges.notifyChanged(playlistId)
        }

    private fun run(
        failureKind: PlaylistCollaborationFailure,
        action: suspend () -> Unit,
    ) {
        if (busy) return
        busy = true
        failure = null
        scope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Logger.w("PlaylistCollaboration", "Request failed type=${error::class.simpleName}")
                failure =
                    if (error is PlaylistChannelRequiredException) PlaylistCollaborationFailure.CHANNEL_REQUIRED else failureKind
            } finally {
                busy = false
            }
        }
    }
}

/** The account can edit the playlist, but Library does not have it yet. Joining again retries that part. */
class JoinedPlaylistNotSavedException(
    cause: Throwable,
) : Exception(cause)

/** Joins and then stores the playlist, so it shows up in Library as editable without waiting for the next sync. */
suspend fun joinPlaylist(
    database: MusicDatabase,
    repository: YouTubeRepository,
    invite: PlaylistInvite,
): Result<Unit> =
    playlistMutation {
        val joined = repository.joinPlaylistCollaboration(invite)
        val header =
            try {
                val page =
                    repository.getPlaylistPageData(
                        invite.playlistId,
                        applyContentFilters = false,
                        removeUnavailablePlaylistOnNotFound = false,
                    )
                check(!page.isOffline) { "Joined playlist has no online page" }
                checkNotNull(page.sections["header"]?.firstOrNull() as? PlaylistItem) { "Joined playlist has no header" }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                joined.getOrThrow()
                throw JoinedPlaylistNotSavedException(error)
            }
        // YouTube refuses the link for the owner and for people who already joined. Both can edit the playlist.
        if (!header.isEditable) joined.getOrThrow()
        val stored = database.dao().findPlaylistEntity(invite.playlistId)
        if (stored?.bookmarkedAt == null || !stored.isEditable) {
            setStoredPlaylistBookmarked(database, repository, invite.playlistId, header, bookmarked = true, songCount = null)
                .onFailure { throw JoinedPlaylistNotSavedException(it) }
        }
        PlaylistChanges.notifyChanged(invite.playlistId)
    }
