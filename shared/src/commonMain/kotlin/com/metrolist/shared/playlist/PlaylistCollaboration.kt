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

/** One opened invite link. Opening the same link again is a new offer. */
class PlaylistInviteOffer(
    val invite: PlaylistInvite,
)

/** Holds the collaboration dialogs above the menu or link that opened them, which closes first. */
object PlaylistCollaboration {
    var playlist by mutableStateOf<PlaylistItem?>(null)
        private set
    var offer by mutableStateOf<PlaylistInviteOffer?>(null)
        private set

    fun manage(playlist: PlaylistItem) {
        this.playlist = playlist
    }

    /** Asks before joining, because opening a link must not change the account by itself. Other links withdraw the offer. */
    fun offerInvite(link: String?) {
        offer = link?.let(::parsePlaylistInvite)?.let(::PlaylistInviteOffer)
    }

    fun dismissPlaylist() {
        playlist = null
    }

    /** Leaves a newer offer open when an earlier one finishes joining. */
    fun dismissOffer(finished: PlaylistInviteOffer) {
        if (offer === finished) offer = null
    }
}

enum class PlaylistCollaborationFailure {
    CHANNEL_REQUIRED,
    LOAD,
    UPDATE,
    UNLISTED_WITHOUT_LINK,
}

private class UnlistedWithoutLinkException(
    cause: Throwable,
) : Exception(cause)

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
            val wasPrivate = sharing?.isPrivate == true
            if (wasPrivate) {
                repository.makePlaylistUnlisted(playlistId).getOrThrow()
                sharing = sharing?.copy(isPrivate = false)
            }
            link =
                try {
                    repository.createPlaylistInvite(playlistId).getOrThrow()
                } catch (error: Exception) {
                    // The owner must learn that the playlist is already open to anyone with its link, even when a session
                    // change cancelled the invite.
                    if (wasPrivate) throw UnlistedWithoutLinkException(error)
                    throw error
                }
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
                    when (error) {
                        is PlaylistChannelRequiredException -> PlaylistCollaborationFailure.CHANNEL_REQUIRED
                        is UnlistedWithoutLinkException -> PlaylistCollaborationFailure.UNLISTED_WITHOUT_LINK
                        else -> failureKind
                    }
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

/** Loads the playlist an invite opens, so the user knows what they join. */
suspend fun loadInvitedPlaylist(
    repository: YouTubeRepository,
    invite: PlaylistInvite,
): Result<PlaylistItem> =
    try {
        val page =
            repository.getPlaylistPageData(
                invite.playlistId,
                applyContentFilters = false,
                removeUnavailablePlaylistOnNotFound = false,
            )
        check(!page.isOffline && page.hasPlaylistHeader) { "Invited playlist has no online page" }
        Result.success(checkNotNull(page.sections["header"]?.firstOrNull() as? PlaylistItem) { "Invited playlist has no header" })
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Result.failure(error)
    }

/** Joins and then stores the playlist, so it shows up in Library as editable without waiting for the next sync. */
suspend fun joinPlaylist(
    database: MusicDatabase,
    repository: YouTubeRepository,
    invite: PlaylistInvite,
): Result<Unit> =
    playlistMutation {
        val account = LibraryBookmarkMutations.capture().accountKey
        val joined = repository.joinPlaylistCollaboration(invite)
        val header =
            loadInvitedPlaylist(repository, invite).getOrElse {
                joined.getOrThrow()
                throw JoinedPlaylistNotSavedException(it)
            }
        // YouTube refuses the link for the owner and for people who already joined. Both can edit the playlist.
        if (!header.isEditable) joined.getOrThrow()
        val stored = database.dao().findPlaylistEntity(invite.playlistId)
        if (stored?.bookmarkedAt == null || !stored.isEditable) {
            setStoredPlaylistBookmarked(
                database,
                repository,
                invite.playlistId,
                header.copy(isEditable = true),
                bookmarked = true,
                songCount = null,
                requiredAccountKey = account,
            ).onFailure { throw JoinedPlaylistNotSavedException(it) }
        }
        PlaylistChanges.notifyChanged(invite.playlistId)
    }
