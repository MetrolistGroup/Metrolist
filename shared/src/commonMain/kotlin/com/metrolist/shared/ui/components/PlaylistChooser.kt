/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.metrolist.shared.db.entities.Playlist
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.add
import com.metrolist.shared.generated.resources.add_to_playlist
import com.metrolist.shared.generated.resources.already_in_playlist
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.close
import com.metrolist.shared.generated.resources.create_playlist
import com.metrolist.shared.generated.resources.playlist_membership_all_synced
import com.metrolist.shared.generated.resources.playlist_membership_sync_failed
import com.metrolist.shared.generated.resources.playlist_membership_sync_failed_count
import com.metrolist.shared.generated.resources.playlist_membership_sync_progress
import com.metrolist.shared.generated.resources.playlist_membership_synced
import com.metrolist.shared.generated.resources.playlist_membership_syncing
import com.metrolist.shared.generated.resources.playlist_update_failed
import com.metrolist.shared.generated.resources.save
import com.metrolist.shared.generated.resources.search
import com.metrolist.shared.generated.resources.search_no_results
import com.metrolist.shared.generated.resources.song_count
import com.metrolist.shared.model.PlaylistPickerSort
import com.metrolist.shared.model.sortedForPlaylistPicker
import com.metrolist.shared.settings.LibraryContentSort
import com.metrolist.shared.settings.LibraryFilterType
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.theme.ComponentShapes
import com.metrolist.shared.ui.theme.rememberMotionDurationScale
import com.metrolist.shared.ui.theme.rememberReducedMotion
import com.metrolist.shared.ui.theme.spatialMotion
import com.metrolist.shared.ui.tv.RequestTvFocus
import com.metrolist.shared.ui.tv.tvFocusHighlight
import com.metrolist.shared.ui.utils.DragScrollableColumn
import com.metrolist.shared.utils.containsNormalized
import com.metrolist.shared.utils.normalizeForSearch
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PlaylistChooser(
    playlists: List<Playlist>,
    playtimes: Map<String, Long?>,
    membership: Set<String>,
    onDismiss: () -> Unit,
    onChoosePlaylist: (Playlist) -> Unit,
    selectedIds: Set<String>,
    failedIds: Set<String>,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
    onCreatePlaylist: (() -> Unit)? = null,
    busy: Boolean = false,
    failed: Boolean = false,
    sheet: Boolean = false,
    readOnlyPlaylists: List<Playlist> = emptyList(),
    removableIds: Set<String> = emptySet(),
    syncStates: Map<String, PlaylistSyncState> = emptyMap(),
) {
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
    val inPickerOrder: (List<Playlist>) -> List<Playlist> = { list ->
        list.sortedForPlaylistPicker(
            sort,
            direction,
            name = { it.title },
            addedAt = { it.playlist.bookmarkedAt ?: it.playlist.createdAt },
            lastUpdated = { it.playlist.lastUpdateTime },
            songCount = { it.songCount },
            id = { it.playlist.browseId ?: it.id },
            librarySorting = librarySorting,
            manualOrder = manualOrder,
            lastPlays = lastPlays,
            playtime = { playtimes[it.id] },
        )
    }
    // Read-only rows follow every selectable playlist, each group in the picker's order.
    val sortedPlaylists =
        remember(playlists, readOnlyPlaylists, sort, direction, librarySorting, lastPlays, manualOrder, playtimes) {
            inPickerOrder(playlists) + inPickerOrder(readOnlyPlaylists)
        }
    PlaylistChooserContent(
        playlists =
            sortedPlaylists.map { playlist ->
                PlaylistChoice(
                    id = playlist.id,
                    title = playlist.title,
                    artwork = libraryArtwork(playlist.id, playlist.thumbnailUrl, playlist.playlist.customThumbnailUrl),
                    songCount = playlist.songCount,
                )
            },
        membership = membership,
        onDismiss = onDismiss,
        onChoosePlaylist = { id -> playlists.firstOrNull { it.id == id }?.let(onChoosePlaylist) },
        selectedIds = selectedIds,
        failedIds = failedIds,
        onAdd = onAdd,
        modifier = modifier,
        onCreatePlaylist = onCreatePlaylist,
        busy = busy,
        failed = failed,
        sheet = sheet,
        readOnlyIds = remember(readOnlyPlaylists) { readOnlyPlaylists.mapTo(mutableSetOf()) { it.id } },
        removableIds = removableIds,
        syncStates = syncStates,
    )
}

data class PlaylistChoice(
    val id: String,
    val title: String,
    val artwork: String?,
    val songCount: Int?,
    val author: String? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistChooserContent(
    playlists: List<PlaylistChoice>,
    membership: Set<String>,
    onDismiss: () -> Unit,
    onChoosePlaylist: (String) -> Unit,
    selectedIds: Set<String>,
    failedIds: Set<String>,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
    onCreatePlaylist: (() -> Unit)? = null,
    busy: Boolean = false,
    failed: Boolean = false,
    // Shown for membership only: greyed out and never selectable.
    readOnlyIds: Set<String> = emptySet(),
    // Already contain the song and start checked; confirming with one unchecked removes the song from it.
    removableIds: Set<String> = emptySet(),
    // How far each YouTube Music playlist's membership lookup has got. Local playlists have no entry.
    syncStates: Map<String, PlaylistSyncState> = emptyMap(),
    onCancel: (() -> Unit)? = null,
    statusContent: @Composable () -> Unit = {},
    // A bottom sheet dismisses by drag, back or scrim, so it drops the close button and fills its full height.
    sheet: Boolean = false,
) {
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val orderedPlaylists =
        remember(playlists, membership, readOnlyIds) {
            // Keep the picker sort within each group, including when membership loads after the list.
            playlists.sortedWith(compareBy<PlaylistChoice> { it.id in readOnlyIds }.thenByDescending { it.id in membership })
        }
    val visiblePlaylists =
        remember(orderedPlaylists, query) {
            val term = query.trim().normalizeForSearch()
            if (term.isEmpty()) orderedPlaylists else orderedPlaylists.filter { it.title.containsNormalized(term) }
        }
    // Only rows the chooser shows count toward the bar, so hidden playlists never hold it open.
    val shownSyncStates =
        remember(syncStates, playlists) {
            val shownIds = playlists.mapTo(mutableSetOf()) { it.id }
            syncStates.filterKeys { it in shownIds }
        }
    val syncTotal = shownSyncStates.size
    val syncAnswered = shownSyncStates.values.count { it != PlaylistSyncState.SYNCING }
    val syncFailed = shownSyncStates.values.count { it == PlaylistSyncState.FAILED }
    val syncPhase = rememberSyncingPhase(running = syncAnswered < syncTotal)
    val syncBar = rememberSyncBarVisibility(syncAnswered, syncTotal)
    val isTv = LocalIsTv.current
    val chooserModifier =
        if (isTv) {
            val focusRequester = remember { FocusRequester() }
            if (!busy) RequestTvFocus(focusRequester)
            // Keep the D-pad on the chooser controls instead of the sheet's scrim and drag handle.
            modifier
                .focusRequester(focusRequester)
                .focusProperties { onExit = { cancelFocusChange() } }
                .focusGroup()
        } else {
            modifier
        }
    Column(chooserModifier.fillMaxWidth()) {
        SheetHeader(
            title = stringResource(Res.string.add_to_playlist),
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = if (sheet) 4.dp else 8.dp, bottom = if (sheet) 8.dp else 12.dp),
            actions = { if (!sheet) SheetCloseButton(onClick = onDismiss, enabled = !busy) },
        )

        if (busy) {
            LinearWavyProgressIndicator(Modifier.fillMaxWidth())
        }

        if (failed) {
            Text(
                text = stringResource(Res.string.playlist_update_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(ComponentShapes.CardShape)
                        .background(MaterialTheme.colorScheme.errorContainer)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }

        statusContent()

        InlineSearchRow(
            isSearchOpen = searchOpen,
            query = query,
            onQueryChange = {
                query = it
                listState.requestScrollToItem(0)
            },
            onClose = {
                query = ""
                searchOpen = false
            },
            onSearchToggle = { searchOpen = true },
            placeholder = stringResource(Res.string.search),
            modifier = Modifier.padding(horizontal = 16.dp),
        ) {
            PlaylistPickerOrderControls()
        }

        DragScrollableColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().weight(1f, fill = sheet),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (onCreatePlaylist != null) {
                item {
                    Material3MenuGroup(
                        items =
                            listOf(
                                Material3MenuItemData(
                                    title = { Text(stringResource(Res.string.create_playlist)) },
                                    icon = {
                                        Icon(
                                            imageVector = MetrolistIcons.AutoMirrored.Outlined.PlaylistAdd,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = if (busy) null else onCreatePlaylist,
                                    cardColors =
                                        CardDefaults.cardColors(
                                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        ),
                                ),
                            ),
                    )
                }
            }

            if (syncBar.currentState || syncBar.targetState) {
                item(key = SYNC_BAR_KEY) { PlaylistSyncBar(syncBar, syncAnswered, syncFailed, syncTotal, syncPhase) }
            }

            if (query.isNotBlank() && playlists.isNotEmpty() && visiblePlaylists.isEmpty()) {
                item {
                    Text(
                        text = stringResource(Res.string.search_no_results),
                        modifier = Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            itemsIndexed(visiblePlaylists, key = { _, playlist -> playlist.id }) { index, playlist ->
                val containsSongs = playlist.id in membership
                val readOnly = playlist.id in readOnlyIds
                val syncState = syncStates[playlist.id]
                val contentModifier = if (readOnly) Modifier.alpha(READ_ONLY_CONTENT_ALPHA) else Modifier
                Material3MenuGroupItem(
                    item =
                        Material3MenuItemData(
                            icon = {
                                PlaylistCoverImage(
                                    url = playlist.artwork,
                                    modifier =
                                        contentModifier
                                            .size(40.dp)
                                            .clip(ComponentShapes.SmallThumbnailShape),
                                )
                            },
                            title = { Text(playlist.title, modifier = contentModifier) },
                            description = {
                                val description =
                                    if (playlist.id in failedIds) {
                                        stringResource(Res.string.playlist_update_failed)
                                    } else {
                                        playlist.songCount?.let { pluralStringResource(Res.plurals.song_count, it, it) }
                                            ?: playlist.author
                                    }
                                Column(contentModifier) {
                                    if (description != null) Text(description)
                                    if (containsSongs) {
                                        Text(stringResource(Res.string.already_in_playlist))
                                    }
                                }
                            },
                            cardColors =
                                if (containsSongs) {
                                    CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                } else {
                                    null
                                },
                            onClick =
                                if (busy || readOnly) {
                                    null
                                } else {
                                    { onChoosePlaylist(playlist.id) }
                                },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (syncState != null) PlaylistSyncIcon(syncState, syncPhase, contentModifier)
                                    Checkbox(
                                        checked = playlist.id in selectedIds,
                                        enabled = !busy && !readOnly,
                                        onCheckedChange = { onChoosePlaylist(playlist.id) },
                                        modifier =
                                            Modifier
                                                .focusProperties { if (isTv) canFocus = false }
                                                .semantics { contentDescription = playlist.title },
                                    )
                                }
                            },
                        ),
                    index = index,
                    count = visiblePlaylists.size,
                )
            }
        }
        val removing = removableIds.any { it !in selectedIds }
        Button(
            onClick = onAdd,
            enabled = !busy && (removing || selectedIds.any { it !in removableIds }),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .then(if (isTv) Modifier.tvFocusHighlight(CircleShape) else Modifier),
            shapes = ButtonDefaults.shapes(),
        ) {
            Text(stringResource(if (removing) Res.string.save else Res.string.add))
        }
        if (busy && onCancel != null) {
            TextButton(
                onClick = onCancel,
                modifier = Modifier.align(Alignment.End).padding(horizontal = 16.dp),
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(stringResource(Res.string.cancel))
            }
        }
    }
}

// Material's opacity for disabled content.
private const val READ_ONLY_CONTENT_ALPHA = 0.38f

/** How far a YouTube Music playlist's membership lookup has got. */
enum class PlaylistSyncState { SYNCING, SYNCED, FAILED }

private const val SYNC_BAR_KEY = "playlist-sync-status"
private const val SYNCING_CYCLE_MILLIS = 1_200
private const val SYNCING_DOT_STAGGER = 0.15f
private const val SYNCING_LABEL_MIN_ALPHA = 0.55f
private const val SYNCING_ICON_MIN_ALPHA = 0.4f
private const val SYNC_BAR_SHOW_DELAY_MILLIS = 300L
private const val SYNC_BAR_EXPAND_MILLIS = 250
private const val SYNC_DONE_SHOWN_MILLIS = 1_400L
private const val SYNC_BAR_COLLAPSE_MILLIS = 350
private const val SYNC_SCALE_IN_MILLIS = 300
private val SyncIconSize = 18.dp
private val SyncBarIconSize = 20.dp

// Null keeps the indicators still when motion is reduced or turned off, or when nothing is syncing.
@Composable
private fun rememberSyncingPhase(running: Boolean): State<Float>? {
    val phase = rememberDecorativeAnimationPhase(SYNCING_CYCLE_MILLIS, running = running)
    val still = rememberReducedMotion() || rememberMotionDurationScale() <= 0f
    return phase.takeIf { running && !still }
}

// Between minAlpha and fully opaque, once per cycle.
private fun pulseAlpha(
    phase: Float,
    minAlpha: Float,
): Float = minAlpha + (1f - minAlpha) * (0.5f + 0.5f * cos(2f * PI.toFloat() * phase))

// The bar appears only once a lookup has kept the user waiting, so answers that are already cached never flash it.
@Composable
private fun rememberSyncBarVisibility(
    answered: Int,
    total: Int,
): MutableTransitionState<Boolean> {
    val visibility = remember { MutableTransitionState(false) }
    val syncing = answered < total
    LaunchedEffect(syncing, total == 0) {
        when {
            total == 0 -> {
                visibility.targetState = false
            }

            syncing -> {
                if (!visibility.targetState) delay(SYNC_BAR_SHOW_DELAY_MILLIS)
                visibility.targetState = true
            }

            visibility.targetState -> {
                delay(SYNC_DONE_SHOWN_MILLIS)
                visibility.targetState = false
            }
        }
    }
    return visibility
}

@Composable
private fun PlaylistSyncBar(
    visibility: MutableTransitionState<Boolean>,
    answered: Int,
    failed: Int,
    total: Int,
    phase: State<Float>?,
) {
    AnimatedVisibility(
        visibleState = visibility,
        enter = expandVertically(spatialMotion(tween(SYNC_BAR_EXPAND_MILLIS))) + fadeIn(),
        exit = shrinkVertically(spatialMotion(tween(SYNC_BAR_COLLAPSE_MILLIS))) + fadeOut(),
    ) {
        val done = answered >= total
        // A finish with failures must not look like success.
        val label =
            if (done && failed > 0) {
                pluralStringResource(Res.plurals.playlist_membership_sync_failed_count, failed, failed)
            } else if (done) {
                stringResource(Res.string.playlist_membership_all_synced)
            } else {
                pluralStringResource(Res.plurals.playlist_membership_sync_progress, total, answered, total)
            }
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (done && failed > 0) {
                    ScaleInIcon(
                        imageVector = MetrolistIcons.Outlined.CloudOff,
                        contentDescription = null,
                        animate = true,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(SyncBarIconSize),
                    )
                } else if (done) {
                    ScaleInIcon(
                        imageVector = MetrolistIcons.Outlined.CloudDone,
                        contentDescription = null,
                        animate = true,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(SyncBarIconSize),
                    )
                } else {
                    MembershipSyncingDots(phase)
                }
            }
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier =
                    Modifier.graphicsLayer {
                        alpha = if (done) 1f else phase?.let { pulseAlpha(it.value, SYNCING_LABEL_MIN_ALPHA) } ?: 1f
                    },
            )
        }
    }
}

@Composable
private fun MembershipSyncingDots(phase: State<Float>?) {
    val color = MaterialTheme.colorScheme.primary
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { index ->
            Box(
                Modifier
                    .graphicsLayer {
                        if (phase != null) {
                            // Each dot rises for half its cycle and rests for the other half, a little after the one before.
                            val t = (phase.value - index * SYNCING_DOT_STAGGER).mod(1f)
                            translationY = -max(0f, sin(2f * PI.toFloat() * t)) * 4.dp.toPx()
                        }
                    }.size(6.dp)
                    .background(color, CircleShape),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaylistSyncIcon(
    state: PlaylistSyncState,
    phase: State<Float>?,
    modifier: Modifier = Modifier,
) {
    val label =
        stringResource(
            when (state) {
                PlaylistSyncState.SYNCING -> Res.string.playlist_membership_syncing
                PlaylistSyncState.SYNCED -> Res.string.playlist_membership_synced
                PlaylistSyncState.FAILED -> Res.string.playlist_membership_sync_failed
            },
        )
    // A row that comes into view already synced shows its icon without the scale-in.
    var sawSyncing by remember { mutableStateOf(state == PlaylistSyncState.SYNCING) }
    LaunchedEffect(state) { if (state == PlaylistSyncState.SYNCING) sawSyncing = true }
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
        modifier = modifier,
    ) {
        val iconModifier = Modifier.size(SyncIconSize)
        when (state) {
            PlaylistSyncState.SYNCING -> {
                Icon(
                    imageVector = MetrolistIcons.Outlined.Cloud,
                    contentDescription = label,
                    tint = tint,
                    modifier = iconModifier.graphicsLayer { alpha = phase?.let { pulseAlpha(it.value, SYNCING_ICON_MIN_ALPHA) } ?: 1f },
                )
            }

            PlaylistSyncState.SYNCED -> {
                ScaleInIcon(MetrolistIcons.Outlined.CloudDone, label, animate = sawSyncing, tint = tint, modifier = iconModifier)
            }

            PlaylistSyncState.FAILED -> {
                Icon(MetrolistIcons.Outlined.CloudOff, label, iconModifier, tint)
            }
        }
    }
}

@Composable
private fun ScaleInIcon(
    imageVector: ImageVector,
    contentDescription: String?,
    animate: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val scale = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) { scale.animateTo(1f, spatialMotion(tween(SYNC_SCALE_IN_MILLIS, easing = FastOutSlowInEasing))) }
    Icon(
        imageVector = imageVector,
        contentDescription = contentDescription,
        tint = tint,
        modifier =
            modifier.graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            },
    )
}
