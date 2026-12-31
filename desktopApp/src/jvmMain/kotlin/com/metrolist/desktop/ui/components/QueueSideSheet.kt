@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.desktop.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.metrolist.desktop.state.app.AppState
import com.metrolist.desktop.state.content.PlaylistAlbumState
import com.metrolist.desktop.state.content.PodcastState
import com.metrolist.desktop.state.playback.ListenTogetherState
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.desktop.state.playback.SuggestedSongKeys
import com.metrolist.desktop.storage.DownloadManager
import com.metrolist.desktop.storage.DownloadState
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.queue
import com.metrolist.shared.generated.resources.remove_from_queue
import com.metrolist.shared.generated.resources.removed_from_queue
import com.metrolist.shared.generated.resources.undo
import com.metrolist.shared.model.RepeatMode
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.model.previewAspectRatio
import com.metrolist.shared.playback.QueueOrigin
import com.metrolist.shared.playback.QueueRemoval
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.displayNames
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.ui.components.PopupVisibility
import com.metrolist.shared.ui.player.PlaylistInfo
import com.metrolist.shared.ui.player.QueueEvent
import com.metrolist.shared.ui.player.QueueScreen
import com.metrolist.shared.ui.player.QueueScreenState
import com.metrolist.shared.ui.player.QueueTrack
import com.metrolist.shared.utils.formatQueueDuration
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

private var queueRemovalUndoJob: Job? = null

@Composable
internal fun DesktopQueueContent(
    onDismiss: () -> Unit,
    colorScheme: ColorScheme = MaterialTheme.colorScheme,
    modifier: Modifier = Modifier,
) {
    val queueState by PlayerState.queue.state.collectAsState()
    val metadataRevision by SongMetadataState.revision.collectAsState()
    val isListenTogetherGuest = ListenTogetherState.isListenTogetherGuest()
    val relatedSongs = PlayerState.relatedSongs
    val suggestionKeys = remember { SuggestedSongKeys() }
    val keyedSuggestions = remember(relatedSongs) { suggestionKeys.update(relatedSongs) }
    val isQueueLocked = Settings.shared.isQueueLocked
    val artistAliases = Settings.shared.artistNameAliases
    var selectedEntryKeys by remember { mutableStateOf(setOf<Long>()) }
    var menuSong by remember { mutableStateOf<Pair<Long, SongItem>?>(null) }
    var menuExpanded by remember { mutableStateOf(false) }
    var menuOffset by remember { mutableStateOf(DpOffset.Zero) }
    var showSleepDialog by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(queueState.entries, keyedSuggestions.keys) {
        val available = queueState.entries.mapTo(mutableSetOf()) { it.key } + keyedSuggestions.keys
        selectedEntryKeys = selectedEntryKeys.intersect(available)
    }

    val videoId = PlayerState.currentTrack?.id
    LaunchedEffect(videoId) {
        if (videoId != null) PlayerState.fetchRelated(videoId)
    }

    fun showRemovalUndo(removal: QueueRemoval) {
        queueRemovalUndoJob?.cancel()
        queueRemovalUndoJob =
            AppState.scope.launch {
                val count = removal.items.size
                val result =
                    AppState.snackbarHostState.showSnackbar(
                        message = getPluralString(Res.plurals.removed_from_queue, count, count),
                        actionLabel = getString(Res.string.undo),
                        duration = SnackbarDuration.Short,
                    )
                if (result == SnackbarResult.ActionPerformed) PlayerState.restoreQueueItems(removal)
            }
    }

    fun SongItem.toQueueTrack(
        entryKey: Long,
        queueIndex: Int,
        isSuggested: Boolean,
    ) = QueueTrack(
        id = id,
        title = title,
        artist = artists.displayNames(),
        thumbnailUrl = thumbnail,
        duration = duration?.times(1000L),
        isExplicit = isExplicit,
        isLiked = false,
        isSaved = false,
        isDownloaded = false,
        isSuggested = isSuggested,
        canRemove = !isSuggested,
        queueIndex = queueIndex,
        entryKey = entryKey,
        uniqueKey = if (isSuggested) "rec_$entryKey" else entryKey.toString(),
        thumbnailAspectRatio = previewAspectRatio,
        checkAiLabel = !isLocal && !isUploaded && !isPodcast && !isUnavailable,
    )

    val queueSongs = remember(queueState.entries, metadataRevision) { queueState.entries.map { SongMetadataState.apply(it.song) } }
    val baseTracks =
        remember(queueState.entries, queueSongs, artistAliases) {
            queueState.entries.mapIndexed { index, entry ->
                queueSongs[index].toQueueTrack(entry.key, index, isSuggested = false)
            }
        }
    val baseSuggestedTracks =
        remember(keyedSuggestions, metadataRevision, artistAliases) {
            keyedSuggestions.map { (key, song) ->
                SongMetadataState.apply(song).toQueueTrack(key, -1, isSuggested = true)
            }
        }
    val songIds = remember(baseTracks, baseSuggestedTracks) { (baseTracks + baseSuggestedTracks).mapTo(hashSetOf()) { it.id } }
    var likedIds by remember(songIds) { mutableStateOf<Set<String>>(songIds.filterTo(hashSetOf(), SongLikeState::isLiked)) }
    LaunchedEffect(songIds) {
        SongLikeState.likedSongIdsForDisplay.collect { likedIds = it.intersect(songIds) }
    }
    var downloadedIds by remember(songIds) {
        mutableStateOf<Set<String>>(songIds.filterTo(hashSetOf()) { DownloadManager.downloadStates.value[it] == DownloadState.DOWNLOADED })
    }
    LaunchedEffect(songIds) {
        DownloadManager.downloadStates.collect { states ->
            downloadedIds = songIds.filterTo(hashSetOf()) { states[it] == DownloadState.DOWNLOADED }
        }
    }
    val trackFlags = remember(baseTracks) { QueueTrackFlags(baseTracks) }
    val tracks = remember(trackFlags, likedIds, downloadedIds, isQueueLocked) { trackFlags.update(likedIds, downloadedIds, isQueueLocked) }
    val suggestedTrackFlags = remember(baseSuggestedTracks) { QueueTrackFlags(baseSuggestedTracks) }
    val suggestedTracks =
        remember(suggestedTrackFlags, likedIds, downloadedIds, isQueueLocked) {
            suggestedTrackFlags.update(likedIds, downloadedIds, isQueueLocked)
        }
    val totalDuration =
        remember(queueSongs) {
            val duration = queueSongs.sumOf { it.duration ?: 0L }.takeIf { queueSongs.all { song -> song.duration != null } }
            formatQueueDuration(duration?.times(1000L))
        }

    val queueOrigin by remember(queueState) { derivedStateOf { PlayerState.queueOrigin(queueState) } }

    fun songFor(entryKey: Long): SongItem? =
        if (entryKey < 0) {
            keyedSuggestions[entryKey]
        } else {
            queueState.entries.firstOrNull { it.key == entryKey }?.song
        }

    fun selectedSongs() =
        queueState.entries.filter { it.key in selectedEntryKeys }.map { it.song } +
            suggestedTracks.filter { it.entryKey in selectedEntryKeys }.mapNotNull { songFor(it.entryKey) }

    Surface(
        modifier = modifier.fillMaxHeight(),
        shape = RoundedCornerShape(16.dp),
        color = colorScheme.surface,
        tonalElevation = 1.dp,
    ) {
        Box(Modifier.fillMaxSize()) {
            QueueScreen(
                queueState =
                    QueueScreenState(
                        playlist =
                            PlaylistInfo(
                                name = queueOrigin?.title ?: stringResource(Res.string.queue),
                                trackCount = queueSongs.size,
                                totalDuration = totalDuration,
                                origin = queueOrigin,
                            ),
                        tracks = tracks,
                        suggestedTracks = suggestedTracks,
                        isShuffleOn = PlayerState.shuffleEnabled,
                        repeatMode =
                            when (PlayerState.repeatMode) {
                                RepeatMode.OFF -> 0
                                RepeatMode.ONE -> 1
                                RepeatMode.ALL -> 2
                            },
                        isQueueLoading = PlayerState.isRelatedLoading && queueSongs.isEmpty(),
                        selectedEntryKeys = selectedEntryKeys,
                        currentEntryKey = queueState.entries.getOrNull(queueState.currentIndex)?.key,
                        isPlaying = PlayerState.isPlaying,
                    ),
                isListenTogetherGuest = isListenTogetherGuest,
                isDesktopPanel = true,
                onOpenOrigin = { origin ->
                    when (origin) {
                        is QueueOrigin.Playlist -> PlaylistAlbumState.fetchPlaylistData(origin.id)
                        is QueueOrigin.Album -> PlaylistAlbumState.fetchAlbumData(origin.id)
                        is QueueOrigin.Podcast -> PodcastState.fetch(origin.id)
                    }
                },
                onDismiss = onDismiss,
                backHandlerEnabled = false,
                reorderEnabled = !isQueueLocked,
                snackbarHostState = snackbarHostState,
                onEvent = { event ->
                    when (event) {
                        is QueueEvent.PlayTrack -> {
                            if (event.entryKey < 0) {
                                songFor(event.entryKey)?.let { PlayerState.playTrack(it, relatedSongs) }
                            } else {
                                PlayerState.playQueueOccurrence(event.entryKey)
                            }
                        }

                        is QueueEvent.OpenTrackMenu -> {
                            menuSong = songFor(event.entryKey)?.let { event.entryKey to it }
                            menuOffset = event.offset
                            menuExpanded = menuSong != null
                        }

                        is QueueEvent.AddTrackToPlaylist -> {
                            songFor(event.entryKey)?.let { PlayerState.showAddToPlaylistSongs = listOf(it) }
                        }

                        is QueueEvent.DownloadTrack -> {
                            songFor(event.entryKey)?.let(DownloadManager::download)
                        }

                        is QueueEvent.ToggleTrackLike -> {
                            songFor(event.entryKey)?.let(SongLikeState::toggleLike)
                        }

                        is QueueEvent.SelectChip -> {}

                        is QueueEvent.SelectTrack -> {
                            selectedEntryKeys = selectedEntryKeys + event.entryKey
                        }

                        is QueueEvent.DeselectTrack -> {
                            selectedEntryKeys = selectedEntryKeys - event.entryKey
                        }

                        is QueueEvent.ReorderTrack -> {
                            if (event.fromEntryKey >= 0 && event.toEntryKey >= 0) {
                                PlayerState.moveQueueItem(event.fromEntryKey, event.toEntryKey, selectedEntryKeys)
                            }
                        }

                        QueueEvent.CommitReorder, QueueEvent.CollapseToolbar -> {}

                        is QueueEvent.RemoveTrack -> {
                            PlayerState.removeQueueOccurrence(event.entryKey)?.let(::showRemovalUndo)
                        }

                        QueueEvent.SelectAll -> {
                            selectedEntryKeys = tracks.mapTo(mutableSetOf()) { it.entryKey }
                        }

                        QueueEvent.AddSelectedToPlaylist -> {
                            PlayerState.showAddToPlaylistSongs = selectedSongs()
                        }

                        QueueEvent.ClearSelection -> {
                            selectedEntryKeys = emptySet()
                        }

                        QueueEvent.DeleteSelected -> {
                            if (!isQueueLocked) {
                                val indices =
                                    queueState.entries
                                        .withIndex()
                                        .filter { (_, entry) -> entry.key in selectedEntryKeys }
                                        .mapTo(mutableSetOf()) { it.index }
                                PlayerState.removeQueueItems(indices)?.let(::showRemovalUndo)
                            }
                            selectedEntryKeys = emptySet()
                        }

                        QueueEvent.DownloadSelected -> {
                            DownloadManager.downloadAll(selectedSongs())
                            selectedEntryKeys = emptySet()
                        }

                        QueueEvent.LikeSelected -> {
                            SongLikeState.addLikes(selectedSongs())
                            selectedEntryKeys = emptySet()
                        }

                        QueueEvent.ToggleShuffle -> {
                            PlayerState.toggleShuffle()
                        }

                        QueueEvent.CycleRepeat -> {
                            PlayerState.cycleRepeatMode()
                        }

                        QueueEvent.ToggleSleepTimer -> {
                            showSleepDialog = true
                        }

                        QueueEvent.TogglePlayPause -> {
                            PlayerState.togglePlay()
                        }

                        QueueEvent.Previous -> {
                            PlayerState.skipPrevious()
                        }

                        QueueEvent.Next -> {
                            PlayerState.skipNext()
                        }

                        QueueEvent.Dismiss -> {
                            onDismiss()
                        }
                    }
                },
            )

            menuSong?.let { (entryKey, song) ->
                SongContextMenu(
                    song = song,
                    expanded = menuExpanded,
                    offset = menuOffset,
                    onRemoveFromPlaylist =
                        if (!isListenTogetherGuest && tracks.any { it.entryKey == entryKey && it.canRemove }) {
                            { PlayerState.removeQueueOccurrence(entryKey)?.let(::showRemovalUndo) }
                        } else {
                            null
                        },
                    removeLabel = stringResource(Res.string.remove_from_queue),
                    onDismiss = { menuExpanded = false },
                )
            }
        }
    }

    PopupVisibility(visible = showSleepDialog) {
        SleepTimerDialog(onDismiss = { showSleepDialog = false })
    }
}

private class QueueTrackFlags(
    private var tracks: List<QueueTrack>,
) {
    fun update(
        likedIds: Set<String>,
        downloadedIds: Set<String>,
        isLocked: Boolean,
    ): List<QueueTrack> {
        var changed = false
        val updated =
            tracks.map { track ->
                val liked = track.id in likedIds
                val downloaded = track.id in downloadedIds
                val canRemove = !track.isSuggested && !isLocked
                if (track.isLiked == liked && track.isDownloaded == downloaded && track.canRemove == canRemove) {
                    track
                } else {
                    changed = true
                    track.copy(isLiked = liked, isDownloaded = downloaded, canRemove = canRemove)
                }
            }
        if (changed) tracks = updated
        return tracks
    }
}
