package com.metrolist.shared.ui.mobile

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlist.PlaylistDestination
import com.metrolist.shared.playlist.PlaylistSave
import com.metrolist.shared.playlist.createStoredLocalPlaylist
import com.metrolist.shared.playlist.createStoredPlaylist
import com.metrolist.shared.playlist.removeSongFromStoredPlaylist
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.ui.components.PlaylistDuplicatePrompt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal class MobilePlaylistWorkflow(
    private val database: MusicDatabase,
    private val scope: CoroutineScope,
    private val create: suspend (String, Boolean) -> Result<PlaylistEntity>,
    private val canCreateRemote: () -> Boolean,
) {
    var songs by mutableStateOf<List<SongItem>>(emptyList())
        private set
    val song: SongItem? get() = songs.firstOrNull()
    val prompt = PlaylistDuplicatePrompt()
    private lateinit var save: PlaylistSave
    var creating by mutableStateOf(false)
        private set
    val name = TextFieldState()
    var createLocally by mutableStateOf(true)
    val remoteCreationAvailable: Boolean get() = canCreateRemote()
    var busy by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var selectedPlaylists by mutableStateOf<List<PlaylistEntity>>(emptyList())
        private set

    // Editable playlists that already contain a single chosen song. They show as checked, and unchecking one removes the song.
    private var removable by mutableStateOf<List<PlaylistEntity>>(emptyList())
    private var deselectedIds by mutableStateOf<Set<String>>(emptySet())

    // The latest membership, applied once the workflow is idle so updates that arrive while busy are not lost.
    private var containing: List<PlaylistEntity> = emptyList()

    // Playlists the song was played from that YouTube says no longer contain it, such as after an edit on another device.
    private var missing: Set<String> = emptySet()
    val removableIds: Set<String> get() = removable.mapTo(mutableSetOf()) { it.id }
    val selectedIds: Set<String>
        get() = selectedPlaylists.mapTo(mutableSetOf()) { it.id } + (removableIds - deselectedIds)
    private val removals: List<PlaylistEntity> get() = removable.filter { it.id in deselectedIds }
    var failedIds by mutableStateOf<Set<String>>(emptySet())
        private set

    // An addition that failed, so clearing removal errors leaves its message.
    private var additionFailed = false

    fun select(song: SongItem) = select(listOf(song))

    fun select(songs: List<SongItem>) {
        if (busy) return
        this.songs = songs.toList()
        save = PlaylistSave(database)
        selectedPlaylists = emptyList()
        removable = emptyList()
        deselectedIds = emptySet()
        containing = emptyList()
        missing = emptySet()
        failedIds = emptySet()
        additionFailed = false
        failed = false
    }

    fun dismissSong() {
        if (!busy) {
            songs = emptyList()
            failed = false
        }
    }

    fun showCreate() {
        if (busy) return
        creating = true
        createLocally = !canCreateRemote()
        failed = false
    }

    fun dismissCreate() {
        if (busy) return
        creating = false
        name.clearText()
        if (failedIds.isNotEmpty()) failed = true
    }

    fun showContainingPlaylists(
        playlists: List<PlaylistEntity>,
        missingIds: Set<String> = missing,
    ) {
        containing = playlists
        missing = missingIds
        if (busy || songs.size != 1) return
        // Membership reloads start empty and fill in, so a known playlist leaves only when its removal succeeds.
        val known = removableIds
        // A YouTube Music playlist can only lose the song while the account can still edit it.
        val remoteEditable = canCreateRemote()
        removable =
            removable.filterNot { it.id in missingIds } +
            playlists.filter { it.isEditable && (it.isLocal || it.browseId == null || remoteEditable) && it.id !in known }
        // An uncheck of a playlist without the song has nothing to remove, so its removal error goes too.
        deselectedIds = deselectedIds - missingIds
        if (failedIds.any { it in missingIds }) {
            failedIds = failedIds - missingIds
            // The create dialog's error belongs to the creation.
            if (failedIds.isEmpty() && !creating && !additionFailed) failed = false
        }
        val ids = removableIds
        selectedPlaylists = selectedPlaylists.filterNot { it.id in ids }
    }

    // A playlist deleted or hidden while the sheet is open can no longer be a removal target.
    fun keepAvailablePlaylists(ids: Set<String>) {
        val discarded = removableIds - ids
        removable = removable.filter { it.id in ids }
        deselectedIds = deselectedIds intersect ids
        // Only a discarded failure is cleared; a playlist creation error stays until retry or dismissal.
        if (failedIds.any { it in discarded }) {
            failedIds = failedIds - discarded
            failed = failedIds.isNotEmpty()
        }
        containing = containing.filter { it.id in ids }
    }

    fun togglePlaylist(playlist: PlaylistEntity) {
        if (busy) return
        if (playlist.id in removableIds) {
            deselectedIds = if (playlist.id in deselectedIds) deselectedIds - playlist.id else deselectedIds + playlist.id
        } else {
            // A tap during a membership reload is the latest choice, so it overrides an earlier uncheck.
            deselectedIds = deselectedIds - playlist.id
            selectedPlaylists =
                if (selectedPlaylists.any { it.id == playlist.id }) {
                    selectedPlaylists.filterNot { it.id == playlist.id }
                } else {
                    selectedPlaylists + playlist
                }
        }
        failedIds = failedIds - playlist.id
        failed = failedIds.isNotEmpty()
    }

    fun addSelected() {
        if (busy || songs.isEmpty() || (selectedPlaylists.isEmpty() && removals.isEmpty())) return
        busy = true
        scope.launch {
            try {
                finishSelected(applyRemovals = true)
            } finally {
                busy = false
                showContainingPlaylists(containing)
            }
        }
    }

    fun createPlaylist() {
        if (busy || name.text.isBlank()) return
        val requestedName = name.text.toString().trim()
        val hasSongs = songs.isNotEmpty()
        val local = createLocally
        busy = true
        failed = false
        scope.launch {
            try {
                val playlist = create(requestedName, local).getOrNull()
                if (playlist == null) {
                    failed = true
                    return@launch
                }
                creating = false
                name.clearText()
                if (hasSongs) {
                    selectedPlaylists = selectedPlaylists + playlist
                    finishSelected(applyRemovals = false)
                }
            } finally {
                busy = false
                showContainingPlaylists(containing)
            }
        }
    }

    private suspend fun finishSelected(applyRemovals: Boolean) {
        if (applyRemovals) failedIds = emptySet()
        additionFailed = false
        failed = failedIds.isNotEmpty()
        try {
            val destinations = selectedPlaylists.map { PlaylistDestination(it.id, it.name, it.isLocal || it.browseId == null) }
            val submit = save.prepare(destinations, songs, prompt::choose)
            if (applyRemovals) removeDeselected()
            if (!applyRemovals || failedIds.isEmpty()) {
                if (destinations.isNotEmpty()) submit()
                selectedPlaylists = emptyList()
                if (removals.isEmpty()) songs = emptyList()
            }
        } catch (error: CancellationException) {
            currentCoroutineContext().ensureActive()
            additionFailed = true
            failed = true
        } catch (_: Exception) {
            additionFailed = true
            failed = true
        }
    }

    private suspend fun removeDeselected() {
        val song = songs.singleOrNull() ?: return
        for (playlist in removals) {
            if (playlist.id in failedIds || playlist.id !in deselectedIds) continue
            currentCoroutineContext().ensureActive()
            if (removeSongFromStoredPlaylist(database, GlobalYouTubeRepository.instance, playlist.id, song).isSuccess) {
                // The deferred snapshot predates the removal.
                containing = containing.filterNot { it.id == playlist.id }
                removable = removable.filterNot { it.id == playlist.id }
                deselectedIds = deselectedIds - playlist.id
            } else if (playlist.id in deselectedIds) {
                // A target that left the chooser during its removal has no row to retry, so it keeps no error.
                failedIds = failedIds + playlist.id
                failed = true
            }
        }
    }
}

@Composable
internal fun rememberMobilePlaylistWorkflow(
    database: MusicDatabase,
    scope: CoroutineScope,
): MobilePlaylistWorkflow =
    remember(database, scope) {
        MobilePlaylistWorkflow(
            database = database,
            scope = scope,
            canCreateRemote = { GlobalYouTubeRepository.instance.canManagePlaylists() },
            create = { name, local ->
                val repository = GlobalYouTubeRepository.instance
                when {
                    local -> {
                        createStoredLocalPlaylist(database, name)
                    }

                    !repository.canManagePlaylists() -> {
                        Result.failure(IllegalStateException("Playlist authentication required"))
                    }

                    else -> {
                        createStoredPlaylist(database, repository, name)
                            .mapCatching { id ->
                                checkNotNull(database.dao().findPlaylistEntity(id))
                            }.onFailure { if (it is CancellationException) throw it }
                    }
                }
            },
        )
    }

@Composable
fun rememberSongsPlaylistAdder(database: MusicDatabase): (List<SongItem>) -> Unit {
    val workflow = rememberMobilePlaylistWorkflow(database, rememberCoroutineScope())
    if (workflow.song != null || workflow.creating) {
        MobilePlaylistActions(workflow, database)
    }
    return remember(workflow) { workflow::select }
}
