/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.desktop.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metrolist.desktop.state.app.UiState
import com.metrolist.desktop.state.auth.AuthState
import com.metrolist.desktop.state.content.LibraryContentState
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.desktop.ui.screens.PlaylistNameDialog
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.could_not_add_to_playlist
import com.metrolist.shared.generated.resources.create_playlist_dialog_title
import com.metrolist.shared.generated.resources.error_unknown
import com.metrolist.shared.generated.resources.no_editable_playlists
import com.metrolist.shared.generated.resources.playlist_create_action
import com.metrolist.shared.generated.resources.sign_in
import com.metrolist.shared.generated.resources.sign_in_to_add_playlists
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.PlaylistPickerSort
import com.metrolist.shared.model.exactSongCount
import com.metrolist.shared.model.sortedForPlaylistPicker
import com.metrolist.shared.playlist.PlaylistDestination
import com.metrolist.shared.settings.HiddenLibraryItem
import com.metrolist.shared.settings.HiddenLibraryItems
import com.metrolist.shared.settings.LibraryContentSort
import com.metrolist.shared.settings.LibraryFilterType
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.ui.components.ContainedLoadingIndicator
import com.metrolist.shared.ui.components.Dialog
import com.metrolist.shared.ui.components.PlaylistChoice
import com.metrolist.shared.ui.components.PlaylistChooserContent
import com.metrolist.shared.ui.components.PlaylistDuplicatePrompt
import com.metrolist.shared.ui.components.PopupVisibility
import com.metrolist.shared.ui.components.libraryArtwork
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.theme.MdSpacing
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
fun AddToPlaylistDialog() {
    val songs = PlayerState.showAddToPlaylistSongs
    if (songs.isEmpty()) return
    val hiddenVersion by HiddenLibraryItems.version.collectAsState()
    val playlists =
        remember(PlayerState.userPlaylists, hiddenVersion, Settings.shared.hiddenLibraryPlaylistsJson) {
            val hiddenKeys = HiddenLibraryItems.keys()
            PlayerState.userPlaylists.filterNot { HiddenLibraryItem.from(it).key in hiddenKeys }
        }
    val songCounts = remember(playlists) { playlists.associate { it.id to it.exactSongCount } }
    val sort = Settings.shared.playlistPickerSort
    val direction = Settings.shared.playlistPickerSortDirection
    val librarySorting = Settings.shared.librarySorting(LibraryFilterType.PLAYLISTS)
    val lastPlays =
        if (sort == PlaylistPickerSort.LIBRARY && librarySorting.sort == LibraryContentSort.RECENTLY_PLAYED) {
            SongMetadataState.playlistLastPlays().orEmpty()
        } else {
            emptyMap()
        }
    val manualOrder = Settings.shared.libraryManualOrder
    // Saved online playlists are not editable while signed out; they follow the selectable ones and only show membership.
    val readOnlyIds = remember(playlists) { playlists.filterNot(PlaylistItem::isEditable).mapTo(mutableSetOf()) { it.id } }
    val sortedPlaylists =
        remember(playlists, sort, direction, librarySorting, lastPlays, manualOrder) {
            val (selectable, readOnly) = playlists.partition(PlaylistItem::isEditable)
            listOf(selectable, readOnly).flatMap { group ->
                group.sortedForPlaylistPicker(
                    sort,
                    direction,
                    name = { it.title },
                    addedAt = { it.libraryAddedAt },
                    lastUpdated = { it.libraryUpdatedAt },
                    songCount = { songCounts[it.id] },
                    id = { it.id },
                    librarySorting = librarySorting,
                    manualOrder = manualOrder,
                    lastPlays = lastPlays,
                    playtime = { it.playtime },
                )
            }
        }
    var selectedIds by remember(songs) { mutableStateOf(emptySet<String>()) }
    val save = remember(songs) { PlayerState.newPlaylistSave() }
    val prompt = remember(songs) { PlaylistDuplicatePrompt() }
    val scope = rememberCoroutineScope()
    var failedIds by remember(songs) { mutableStateOf(emptySet<String>()) }
    var deselectedIds by remember(songs) { mutableStateOf(emptySet<String>()) }
    var removing by remember(songs) { mutableStateOf(false) }
    var removedIds by remember(songs) { mutableStateOf(emptySet<String>()) }
    var addErrorPlaylist by remember(songs) { mutableStateOf<String?>(null) }
    var addInProgress by remember(songs) { mutableStateOf(false) }
    var creating by remember(songs) { mutableStateOf(false) }
    var name by remember(songs) { mutableStateOf("") }
    var createdPlaylistId by remember(songs) { mutableStateOf<String?>(null) }

    LaunchedEffect(songs, AuthState.isSignedIn) {
        PlayerState.fetchUserPlaylists(songs, AuthState.isSignedIn)
    }
    LaunchedEffect(PlayerState.userPlaylistMembershipMissing) {
        // An uncheck of a playlist without the song has nothing to remove, so its removal error goes too.
        val missing = { id: String -> id.removePrefix("VL") in PlayerState.userPlaylistMembershipMissing }
        deselectedIds = deselectedIds.filterNotTo(mutableSetOf(), missing)
        failedIds = failedIds.filterNotTo(mutableSetOf(), missing)
    }

    fun dismiss() {
        if (addInProgress) return
        PlayerState.dismissAddToPlaylist()
    }

    fun submit(
        destinations: List<PlaylistDestination>,
        onPrepared: () -> Unit = PlayerState::dismissAddToPlaylist,
    ) {
        if (destinations.isEmpty()) {
            PlayerState.dismissAddToPlaylist()
            return
        }
        scope.launch {
            try {
                val start = save.prepare(destinations, songs, prompt::choose)
                onPrepared()
                start()
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                addInProgress = false
                addErrorPlaylist = destinations.joinToString { it.name }
            }
        }
    }

    val membership =
        playlists
            .filter { it.id.removePrefix("VL") in PlayerState.userPlaylistMembership && it.id !in removedIds }
            .mapTo(mutableSetOf()) { it.id }
    // A single song starts checked in the editable playlists that contain it; unchecking one removes it on confirm.
    // Only local rows keyed by a stored local ID have membership read from the database; imported copies use their source's ID.
    // Editable YouTube Music rows are listed only while signed in, and their membership comes from YouTube.
    val removableIds =
        if (songs.size == 1) {
            playlists
                .filter { it.isEditable && (!it.isLocal || it.id.startsWith("LP")) && it.id in membership }
                .mapTo(mutableSetOf()) { it.id }
        } else {
            emptySet()
        }

    fun addSelected() {
        submit(
            sortedPlaylists
                .filter { it.id in selectedIds && it.id !in removableIds && it.id !in readOnlyIds }
                .map { PlaylistDestination(it.id, it.title, it.isLocal) },
        )
    }

    Dialog(onDismissRequest = ::dismiss) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            PlaylistChooserContent(
                playlists =
                    sortedPlaylists.takeUnless { PlayerState.isUserPlaylistsLoading }.orEmpty().map { playlist ->
                        PlaylistChoice(
                            id = playlist.id,
                            title = playlist.title,
                            artwork = libraryArtwork(playlist.id, playlist.thumbnail, playlist.customThumbnail),
                            songCount = songCounts[playlist.id],
                            author = playlist.author,
                        )
                    },
                membership = membership,
                readOnlyIds = readOnlyIds,
                removableIds = removableIds,
                onDismiss = ::dismiss,
                onChoosePlaylist = { id ->
                    if (id in removableIds) {
                        // A row picked before its membership loaded is no longer an addition.
                        selectedIds = selectedIds - id
                        deselectedIds = if (id in deselectedIds) deselectedIds - id else deselectedIds + id
                    } else {
                        deselectedIds = deselectedIds - id
                        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
                    }
                    failedIds = failedIds - id
                },
                selectedIds = (selectedIds - removableIds) + (removableIds - deselectedIds),
                failedIds = failedIds,
                busy = addInProgress,
                onAdd = add@{
                    // A reload clears the playlist list, so neither plan can be built until it returns.
                    if (PlayerState.isUserPlaylistsLoading) return@add
                    addErrorPlaylist = null
                    failedIds = emptySet()
                    addInProgress = true
                    // Unchecks were validated when made, so a membership or list reload in progress cannot drop them.
                    val removals = deselectedIds.toList()
                    if (removals.isEmpty()) {
                        addSelected()
                    } else {
                        removing = true
                        PlayerState.removeFromPlaylists(
                            playlistIds = removals,
                            song = songs.single(),
                            onPlaylistRemoved = { id ->
                                removedIds = removedIds + id
                                deselectedIds = deselectedIds - id
                            },
                            onResult = { id, result ->
                                removing = false
                                if (result.isSuccess) {
                                    addSelected()
                                } else {
                                    addInProgress = false
                                    // A playlist confirmed missing during its removal had nothing to remove, so it keeps no error.
                                    if (id != null && id.removePrefix("VL") !in PlayerState.userPlaylistMembershipMissing) {
                                        failedIds = failedIds + id
                                    }
                                }
                            },
                        )
                    }
                },
                onCreatePlaylist = { creating = true },
                onCancel = if (removing) PlayerState::cancelPlaylistAddition else null,
                modifier = Modifier.widthIn(max = 560.dp).heightIn(max = 600.dp).padding(vertical = 16.dp),
                statusContent = {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        addErrorPlaylist?.let {
                            Text(
                                stringResource(Res.string.could_not_add_to_playlist, it, stringResource(Res.string.error_unknown)),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        when {
                            !AuthState.isSignedIn && !PlayerState.isUserPlaylistsLoading && playlists.isEmpty() -> {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = MdSpacing.sm),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(MdSpacing.sm),
                                ) {
                                    Icon(
                                        MetrolistIcons.Outlined.AccountCircle,
                                        contentDescription = null,
                                        modifier = Modifier.size(40.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                    )
                                    Text(
                                        stringResource(Res.string.sign_in_to_add_playlists),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Button(
                                        onClick = {
                                            dismiss()
                                            UiState.showSignIn = true
                                            UiState.showSwitchChannel = false
                                        },
                                        shapes = ButtonDefaults.shapes(),
                                    ) {
                                        Text(stringResource(Res.string.sign_in))
                                    }
                                }
                            }

                            PlayerState.isUserPlaylistsLoading -> {
                                Box(Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) {
                                    ContainedLoadingIndicator()
                                }
                            }

                            playlists.isEmpty() -> {
                                Box(Modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) {
                                    Text(stringResource(Res.string.no_editable_playlists))
                                }
                            }
                        }
                    }
                },
            )
        }
    }
    prompt.Dialog()
    PopupVisibility(visible = creating) {
        PlaylistNameDialog(
            title = stringResource(Res.string.create_playlist_dialog_title),
            confirmActionLabel = stringResource(Res.string.playlist_create_action),
            value = name,
            onValueChange = { if (!addInProgress && createdPlaylistId == null) name = it },
            onDismiss = { if (!addInProgress) creating = false },
        ) {
            if (!addInProgress) {
                addInProgress = true

                fun save(id: String) {
                    creating = false
                    submit(listOf(PlaylistDestination(id, name, id.startsWith("LP")))) {
                        addInProgress = false
                        name = ""
                        createdPlaylistId = null
                        addErrorPlaylist = null
                        if (deselectedIds.isEmpty()) dismiss()
                    }
                }
                val existing = createdPlaylistId
                if (existing != null) {
                    save(existing)
                } else {
                    LibraryContentState.createPlaylist(name) { result ->
                        result
                            .onSuccess { id ->
                                createdPlaylistId = id
                                save(id)
                            }.onFailure {
                                addInProgress = false
                                creating = false
                                addErrorPlaylist = name
                            }
                    }
                }
            }
        }
    }
}
