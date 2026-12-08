/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */
@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.android.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metrolist.android.LocalMiniPlayerBottomInset
import com.metrolist.android.playback.LocalPlayerConnection
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.PersonalAlbumPlaylist
import com.metrolist.shared.db.PersonalAlbumPlaylistPreview
import com.metrolist.shared.db.addItemToAlbumPlaylist
import com.metrolist.shared.db.createAlbumPlaylist
import com.metrolist.shared.db.deleteAlbumPlaylist
import com.metrolist.shared.db.moveItemInAlbumPlaylist
import com.metrolist.shared.db.observeAlbumPlaylistItems
import com.metrolist.shared.db.observeAlbumPlaylistPreviews
import com.metrolist.shared.db.observeAlbumPlaylists
import com.metrolist.shared.db.removeItemFromAlbumPlaylist
import com.metrolist.shared.db.renameAlbumPlaylist
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.add_to_personal_album_playlist
import com.metrolist.shared.generated.resources.already_in_playlist_name
import com.metrolist.shared.generated.resources.artist_play_all
import com.metrolist.shared.generated.resources.back
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.create_playlist
import com.metrolist.shared.generated.resources.delete
import com.metrolist.shared.generated.resources.delete_playlist_question
import com.metrolist.shared.generated.resources.error_occurred
import com.metrolist.shared.generated.resources.loading
import com.metrolist.shared.generated.resources.more_options
import com.metrolist.shared.generated.resources.move_down
import com.metrolist.shared.generated.resources.move_up
import com.metrolist.shared.generated.resources.personal_album_playlist_empty
import com.metrolist.shared.generated.resources.personal_album_playlist_playback_error
import com.metrolist.shared.generated.resources.personal_album_playlists
import com.metrolist.shared.generated.resources.personal_album_playlists_empty
import com.metrolist.shared.generated.resources.personal_collection_items
import com.metrolist.shared.generated.resources.playlist_create_action
import com.metrolist.shared.generated.resources.playlist_name
import com.metrolist.shared.generated.resources.playlist_unavailable
import com.metrolist.shared.generated.resources.remove_from_playlist
import com.metrolist.shared.generated.resources.rename
import com.metrolist.shared.generated.resources.rename_playlist
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.ui.components.GridCard
import com.metrolist.shared.ui.components.LibraryItemContainer
import com.metrolist.shared.ui.components.ListCard
import com.metrolist.shared.ui.components.LoadingScreen
import com.metrolist.shared.ui.components.PlaylistHeader
import com.metrolist.shared.ui.components.YTListItem
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.menu.PersonalAlbumPlaylistPlaybackException
import com.metrolist.shared.ui.menu.loadPersonalAlbumPlaylistQueue
import com.metrolist.shared.ui.navigation.AdaptiveWidthBreakpoint
import com.metrolist.shared.ui.navigation.widthBreakpoint
import com.metrolist.shared.ui.theme.gridCellShape
import com.metrolist.shared.ui.tv.tvFocusHighlight
import com.metrolist.shared.utils.highResolutionArtworkUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import timber.log.Timber
import androidx.compose.foundation.lazy.grid.items as gridItems

@Composable
fun PersonalAlbumPlaylistsScreen(
    onBack: () -> Unit,
    onOpenPlaylist: (Long) -> Unit,
) {
    val database: MusicDatabase = koinInject()
    val previews by remember(database) { database.observeAlbumPlaylistPreviews() }.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val mutationError = stringResource(Res.string.error_occurred)
    var creating by rememberSaveable { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<PersonalAlbumPlaylist?>(null) }
    var deleting by remember { mutableStateOf<PersonalAlbumPlaylist?>(null) }

    AlbumPlaylistScaffold(
        title = stringResource(Res.string.personal_album_playlists),
        onBack = onBack,
        snackbar = snackbar,
        floatingAction = {
            ExtendedFloatingActionButton(
                onClick = { creating = true },
                icon = { Icon(MetrolistIcons.Default.Add, contentDescription = null) },
                text = { Text(stringResource(Res.string.create_playlist)) },
                modifier = Modifier.tvFocusHighlight(MaterialTheme.shapes.large),
            )
        },
    ) { bottomInset ->
        val displayedPreviews = previews
        when {
            displayedPreviews == null -> {
                LoadingScreen(Modifier.padding(bottom = bottomInset))
            }

            displayedPreviews.isEmpty() -> {
                Box(Modifier.fillMaxSize().padding(bottom = bottomInset), contentAlignment = Alignment.Center) {
                    AlbumPlaylistMessage(stringResource(Res.string.personal_album_playlists_empty))
                }
            }

            else -> {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(140.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = bottomInset),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    gridItems(displayedPreviews, key = { it.playlist.id }) { preview ->
                        AlbumPlaylistCard(
                            preview = preview,
                            onClick = { onOpenPlaylist(preview.playlist.id) },
                            onRename = { renaming = preview.playlist },
                            onDelete = { deleting = preview.playlist },
                        )
                    }
                }
            }
        }
    }

    if (creating) {
        AlbumPlaylistNameDialog(onDismiss = { creating = false }) { name ->
            val playlistId = database.createAlbumPlaylist(name)
            creating = false
            onOpenPlaylist(playlistId)
        }
    }
    renaming?.let { playlist ->
        AlbumPlaylistNameDialog(initialName = playlist.name, onDismiss = { renaming = null }) { name ->
            database.renameAlbumPlaylist(playlist.id, name)
            renaming = null
        }
    }
    deleting?.let { playlist ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(Res.string.delete_playlist_question)) },
            text = { Text(playlist.name) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch {
                        if (!performAlbumPlaylistAction { database.deleteAlbumPlaylist(playlist.id) }) {
                            snackbar.showSnackbar(mutationError)
                        }
                    }
                }) { Text(stringResource(Res.string.delete)) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text(stringResource(Res.string.cancel)) }
            },
        )
    }
}

@Composable
fun PersonalAlbumPlaylistScreen(
    playlistId: Long,
    onBack: () -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenPlaylist: (PlaylistItem) -> Unit,
) {
    val database: MusicDatabase = koinInject()
    val playlists by remember(database) { database.observeAlbumPlaylists() }.collectAsStateWithLifecycle(initialValue = null)
    val items by
        remember(database, playlistId) { database.observeAlbumPlaylistItems(playlistId) }.collectAsStateWithLifecycle(initialValue = null)
    val playlist = playlists?.firstOrNull { it.id == playlistId }
    val player = LocalPlayerConnection.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val mutationError = stringResource(Res.string.error_occurred)
    val listState = rememberLazyListState()
    val showPlaylistTitle by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    var playingAll by remember(playlistId) { mutableStateOf(false) }
    var editingItems by remember(playlistId) { mutableStateOf(false) }
    var failedItem by remember(playlistId) { mutableStateOf<YTItem?>(null) }

    fun playAll(playlistName: String) {
        if (player == null || playingAll || editingItems) return
        playingAll = true
        failedItem = null
        scope.launch {
            try {
                val orderedItems = database.observeAlbumPlaylistItems(playlistId).first()
                val songs = loadPersonalAlbumPlaylistQueue(database, orderedItems)
                if (songs.isNotEmpty()) {
                    player.playQueue(songs, queueTitle = playlistName, finite = true, shuffleModeEnabled = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: PersonalAlbumPlaylistPlaybackException) {
                failedItem = e.item
            } catch (e: Exception) {
                Timber.w("Could not play album playlist type=%s", e::class.simpleName)
                snackbar.showSnackbar(mutationError)
            } finally {
                playingAll = false
            }
        }
    }

    fun editItems(action: suspend () -> Unit) {
        if (playingAll || editingItems) return
        editingItems = true
        failedItem = null
        scope.launch {
            val success =
                try {
                    performAlbumPlaylistAction(action)
                } finally {
                    editingItems = false
                }
            if (!success) snackbar.showSnackbar(mutationError)
        }
    }

    AlbumPlaylistScaffold(
        title =
            when {
                playlist == null -> stringResource(Res.string.personal_album_playlists)
                showPlaylistTitle -> playlist.name
                else -> null
            },
        onBack = onBack,
        snackbar = snackbar,
    ) { bottomInset ->
        val orderedItems = items
        when {
            playlists == null || orderedItems == null -> {
                LoadingScreen(Modifier.padding(bottom = bottomInset))
            }

            playlist == null -> {
                Box(Modifier.fillMaxSize().padding(bottom = bottomInset), contentAlignment = Alignment.Center) {
                    AlbumPlaylistMessage(stringResource(Res.string.playlist_unavailable))
                }
            }

            else -> {
                BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    val horizontalHeader = maxWidth.widthBreakpoint >= AdaptiveWidthBreakpoint.MEDIUM
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.widthIn(max = 840.dp).fillMaxSize(),
                        contentPadding = PaddingValues(bottom = bottomInset + 8.dp),
                    ) {
                        item(key = "playlist_header") {
                            AlbumPlaylistHeader(
                                playlist = playlist,
                                items = orderedItems,
                                horizontal = horizontalHeader,
                                playingAll = playingAll,
                                playEnabled = player != null && !playingAll && !editingItems,
                                onPlayAll = { playAll(playlist.name) },
                            )
                        }
                        if (orderedItems.isEmpty()) {
                            item(key = "playlist_empty") {
                                Box(Modifier.fillMaxWidth().padding(top = 16.dp), contentAlignment = Alignment.Center) {
                                    AlbumPlaylistMessage(stringResource(Res.string.personal_album_playlist_empty))
                                }
                            }
                        }

                        failedItem?.let { item ->
                            item(key = "playback_error") {
                                Text(
                                    text = stringResource(Res.string.personal_album_playlist_playback_error, item.title),
                                    color = MaterialTheme.colorScheme.error,
                                    modifier =
                                        Modifier
                                            .padding(horizontal = 16.dp, vertical = 8.dp)
                                            .semantics { liveRegion = LiveRegionMode.Polite },
                                )
                            }
                        }
                        itemsIndexed(orderedItems, key = { _, item -> "${item::class.simpleName}_${item.id}" }) { index, item ->
                            YTListItem(
                                item = item,
                                modifier = Modifier.padding(horizontal = 16.dp).animateItem(),
                                contentPadding = PaddingValues(vertical = 4.dp),
                                onClick = {
                                    when (item) {
                                        is AlbumItem -> onOpenAlbum(item.id)
                                        is PlaylistItem -> onOpenPlaylist(item)
                                        else -> Unit
                                    }
                                },
                                trailingContent = {
                                    AlbumPlaylistMenu(enabled = !playingAll && !editingItems) { dismiss ->
                                        DropdownMenuItem(
                                            enabled = index > 0,
                                            leadingIcon = { Icon(MetrolistIcons.Outlined.KeyboardArrowUp, contentDescription = null) },
                                            text = { Text(stringResource(Res.string.move_up)) },
                                            onClick = {
                                                dismiss()
                                                editItems { database.moveItemInAlbumPlaylist(playlistId, item, -1) }
                                            },
                                        )
                                        DropdownMenuItem(
                                            enabled = index < orderedItems.lastIndex,
                                            leadingIcon = { Icon(MetrolistIcons.Outlined.KeyboardArrowDown, contentDescription = null) },
                                            text = { Text(stringResource(Res.string.move_down)) },
                                            onClick = {
                                                dismiss()
                                                editItems { database.moveItemInAlbumPlaylist(playlistId, item, 1) }
                                            },
                                        )
                                        DropdownMenuItem(
                                            leadingIcon = { Icon(MetrolistIcons.Default.Remove, contentDescription = null) },
                                            text = { Text(stringResource(Res.string.remove_from_playlist)) },
                                            onClick = {
                                                dismiss()
                                                editItems { database.removeItemFromAlbumPlaylist(playlistId, item) }
                                            },
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumPlaylistHeader(
    playlist: PersonalAlbumPlaylist,
    items: List<YTItem>,
    horizontal: Boolean,
    playingAll: Boolean,
    playEnabled: Boolean,
    onPlayAll: () -> Unit,
) {
    val headerPlaylist =
        remember(playlist, items) {
            val artwork =
                items
                    .asSequence()
                    .mapNotNull { it.thumbnail?.takeIf(String::isNotBlank) }
                    .distinct()
                    .take(4)
                    .toList()
            PlaylistItem(
                id = playlist.id.toString(),
                title = playlist.name,
                thumbnail = artwork.singleOrNull()?.let(::highResolutionArtworkUrl),
                isLocal = true,
                artworkThumbnails = artwork.takeIf { it.size > 1 }.orEmpty(),
            )
        }
    PlaylistHeader(
        playlist = headerPlaylist,
        isWide = false,
        isMedium = horizontal,
        mediumArtworkSize = 160.dp,
        songCountLabel = pluralStringResource(Res.plurals.personal_collection_items, items.size, items.size),
        titleModifier = Modifier.semantics { heading() },
        actions =
            if (items.isEmpty()) {
                null
            } else {
                {
                    Button(
                        modifier = Modifier.fillMaxWidth().tvFocusHighlight(CircleShape),
                        enabled = playEnabled,
                        onClick = onPlayAll,
                        shapes = ButtonDefaults.shapes(),
                    ) {
                        Icon(
                            MetrolistIcons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(ButtonDefaults.IconSize),
                        )
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text(stringResource(if (playingAll) Res.string.loading else Res.string.artist_play_all))
                    }
                }
            },
    )
}

@Composable
fun AddToPersonalAlbumPlaylistDialog(
    item: YTItem,
    onDismiss: () -> Unit,
) {
    val database: MusicDatabase = koinInject()
    val previews by remember(database) { database.observeAlbumPlaylistPreviews() }.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    var creating by rememberSaveable { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }

    if (creating) {
        AlbumPlaylistNameDialog(onDismiss = { creating = false }) { name ->
            database.createAlbumPlaylist(name)
            creating = false
        }
    } else {
        AlertDialog(
            onDismissRequest = { if (!adding) onDismiss() },
            title = { Text(stringResource(Res.string.add_to_personal_album_playlist)) },
            text = {
                Column {
                    notice?.let { Text(it, modifier = Modifier.padding(bottom = 8.dp)) }
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        when {
                            previews == null -> item { Text(stringResource(Res.string.loading)) }
                            previews?.isEmpty() == true -> item { Text(stringResource(Res.string.personal_album_playlists_empty)) }
                        }
                        items(previews.orEmpty(), key = { it.playlist.id }) { preview ->
                            val playlist = preview.playlist
                            AlbumPlaylistRow(
                                preview = preview,
                                enabled = !adding,
                                onClick = {
                                    if (!adding) {
                                        adding = true
                                        scope.launch {
                                            var added = false
                                            val success =
                                                performAlbumPlaylistAction {
                                                    added = database.addItemToAlbumPlaylist(playlist.id, item)
                                                }
                                            adding = false
                                            when {
                                                !success -> notice = getString(Res.string.error_occurred)
                                                !added -> notice = getString(Res.string.already_in_playlist_name, playlist.name)
                                                else -> onDismiss()
                                            }
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { creating = true }, enabled = !adding) { Text(stringResource(Res.string.create_playlist)) }
            },
            dismissButton = {
                TextButton(onClick = onDismiss, enabled = !adding) { Text(stringResource(Res.string.cancel)) }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlbumPlaylistScaffold(
    title: String?,
    onBack: () -> Unit,
    snackbar: SnackbarHostState,
    floatingAction: (@Composable () -> Unit)? = null,
    content: @Composable (Dp) -> Unit,
) {
    val miniPlayerInset = LocalMiniPlayerBottomInset.current
    Scaffold(
        modifier = Modifier.windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0),
        floatingActionButton = {
            floatingAction?.let { Box(Modifier.padding(bottom = miniPlayerInset)) { it() } }
        },
        snackbarHost = {
            SnackbarHost(snackbar, modifier = Modifier.padding(bottom = if (floatingAction == null) miniPlayerInset else 0.dp))
        },
        topBar = {
            TopAppBar(
                title = { title?.let { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.tvFocusHighlight(CircleShape), shapes = IconButtonDefaults.shapes()) {
                        Icon(MetrolistIcons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.back))
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            content(miniPlayerInset + if (floatingAction == null) 0.dp else 88.dp)
        }
    }
}

@Composable
private fun AlbumPlaylistCard(
    preview: PersonalAlbumPlaylistPreview,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    LibraryItemContainer(
        isGridView = true,
        onMenuClick = null,
        modifier = Modifier.tvFocusHighlight(gridCellShape()).clickable(role = Role.Button, onClick = onClick),
    ) {
        GridCard(
            title = preview.playlist.name,
            subtitle = pluralStringResource(Res.plurals.personal_collection_items, preview.albumCount, preview.albumCount),
            thumbnail = preview.artworkThumbnails.singleOrNull(),
            localArtwork = preview.artworkThumbnails.takeIf { it.size > 1 },
            icon = MetrolistIcons.Outlined.Album,
            artworkOverlay = {
                AlbumPlaylistMenu(
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
                    onArtwork = true,
                ) { dismiss ->
                    DropdownMenuItem(
                        leadingIcon = { Icon(MetrolistIcons.Default.Edit, contentDescription = null) },
                        text = { Text(stringResource(Res.string.rename)) },
                        onClick = {
                            dismiss()
                            onRename()
                        },
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(MetrolistIcons.Outlined.Delete, contentDescription = null) },
                        text = { Text(stringResource(Res.string.delete)) },
                        onClick = {
                            dismiss()
                            onDelete()
                        },
                    )
                }
            },
        )
    }
}

@Composable
private fun AlbumPlaylistRow(
    preview: PersonalAlbumPlaylistPreview,
    onClick: () -> Unit,
    enabled: Boolean,
) {
    LibraryItemContainer(
        isGridView = false,
        onMenuClick = null,
        modifier =
            Modifier
                .tvFocusHighlight(gridCellShape())
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(vertical = 4.dp),
    ) {
        ListCard(
            title = preview.playlist.name,
            subtitle = pluralStringResource(Res.plurals.personal_collection_items, preview.albumCount, preview.albumCount),
            thumbnail = preview.artworkThumbnails.singleOrNull(),
            localArtwork = preview.artworkThumbnails.takeIf { it.size > 1 },
            icon = MetrolistIcons.Outlined.Album,
        )
    }
}

@Composable
private fun AlbumPlaylistMenu(
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onArtwork: Boolean = false,
    content: @Composable (dismiss: () -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        IconButton(
            enabled = enabled,
            onClick = { expanded = true },
            modifier = Modifier.tvFocusHighlight(CircleShape),
            colors =
                if (onArtwork) {
                    IconButtonDefaults.iconButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                } else {
                    IconButtonDefaults.iconButtonColors()
                },
            shapes = IconButtonDefaults.shapes(),
        ) {
            Icon(MetrolistIcons.Default.MoreVert, contentDescription = stringResource(Res.string.more_options))
        }
        DropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            content { expanded = false }
        }
    }
}

@Composable
private fun AlbumPlaylistMessage(text: String) {
    Text(
        text = text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center,
        modifier =
            Modifier
                .padding(horizontal = 24.dp, vertical = 12.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun AlbumPlaylistNameDialog(
    onDismiss: () -> Unit,
    initialName: String = "",
    onSubmit: suspend (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val nameState = key(initialName) { rememberTextFieldState(initialText = initialName) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val creating = initialName.isEmpty()
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(if (creating) Res.string.create_playlist else Res.string.rename_playlist)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    state = nameState,
                    label = { Text(stringResource(Res.string.playlist_name)) },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    enabled = !saving,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (failed) Text(stringResource(Res.string.error_occurred), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(
                enabled = !saving && nameState.text.isNotBlank(),
                onClick = {
                    if (!saving) {
                        val name = nameState.text.toString().trim()
                        saving = true
                        scope.launch {
                            failed = !performAlbumPlaylistAction { onSubmit(name) }
                            saving = false
                        }
                    }
                },
            ) {
                Text(stringResource(if (creating) Res.string.playlist_create_action else Res.string.rename))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text(stringResource(Res.string.cancel)) } },
    )
}

private suspend fun performAlbumPlaylistAction(action: suspend () -> Unit): Boolean =
    try {
        action()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.w("Could not update album playlist type=%s", e::class.simpleName)
        false
    }
