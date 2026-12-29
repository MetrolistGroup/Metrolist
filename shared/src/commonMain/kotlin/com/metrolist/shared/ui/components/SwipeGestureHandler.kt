package com.metrolist.shared.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.add_to_queue
import com.metrolist.shared.generated.resources.play_next
import com.metrolist.shared.generated.resources.remove_from_playlist
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlist.PlaylistSaveNotice
import com.metrolist.shared.playlist.PlaylistSaves
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.haptics.HapticEvent
import com.metrolist.shared.ui.haptics.rememberMetrolistHaptics
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.playback.LocalPlaybackController
import com.metrolist.shared.ui.theme.gridCellShape
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import me.saket.swipe.SwipeAction
import me.saket.swipe.SwipeableActionsBox
import me.saket.swipe.rememberSwipeableActionsState
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.sign

private val SwipeThreshold = 64.dp

/** Shape of the row being swiped. Grouped lists override it because it depends on the row's position. */
internal val LocalSwipeRowShape = compositionLocalOf<Shape> { gridCellShape() }

/** Color a row without its own background paints while it is swiped, so the action does not show through it. */
internal val LocalSwipeRowColor = compositionLocalOf { Color.Transparent }

private class SwipeFeedbackVisuals(
    override val message: String,
) : SnackbarVisuals {
    override val actionLabel: String? = null
    override val withDismissAction = false
    override val duration = SnackbarDuration.Short
}

/** Swipe confirmations can replace each other, but must never wait behind an action prompt. */
suspend fun SnackbarHostState.showSwipeFeedback(message: String) {
    fun needsPlaylistControls(notices: List<PlaylistSaveNotice>) = notices.any { it.progress != null || it.error != null }

    if (needsPlaylistControls(PlaylistSaves.notices.value)) return
    val current = currentSnackbarData
    if (current != null) {
        if (current.visuals !is SwipeFeedbackVisuals) return
        current.dismiss()
        snapshotFlow { currentSnackbarData }.first { it !== current }
    }

    coroutineScope {
        val visuals = SwipeFeedbackVisuals(message)
        // Start inline so we can cancel a queued confirmation before it appears after an unrelated prompt.
        val feedback = launch(start = CoroutineStart.UNDISPATCHED) { showSnackbar(visuals) }
        if (currentSnackbarData?.visuals !== visuals) {
            feedback.cancel()
            return@coroutineScope
        }

        // PlaylistSnackbarHost renders Cancel and Retry separately when the snackbar slot is free.
        val playlistWatcher =
            launch(start = CoroutineStart.UNDISPATCHED) {
                PlaylistSaves.notices.first(::needsPlaylistControls)
                feedback.cancel()
            }
        feedback.join()
        playlistWatcher.cancel()
    }
}

@Composable
fun SwipeGestureHandler(
    onSwipeLeft: () -> Unit,
    onSwipeRight: () -> Unit,
    onFeedback: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    removeOnSwipeLeft: Boolean = false,
    enableSwipeRight: Boolean = true,
    content: @Composable () -> Unit,
) {
    // A remote cannot swipe, and changing containers when selection starts would drop the row's focus.
    if (!enabled || LocalIsTv.current) {
        Box(modifier) { content() }
        return
    }

    val inheritedFeedback = LocalHapticFeedback.current
    val haptics = rememberMetrolistHaptics()
    val thresholdHaptics =
        remember(haptics) {
            object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                    haptics.perform(HapticEvent.DRAG_SNAP)
                }
            }
        }
    val playNext = stringResource(Res.string.play_next)
    val leftAction = stringResource(if (removeOnSwipeLeft) Res.string.remove_from_playlist else Res.string.add_to_queue)

    val currentOnSwipeLeft by rememberUpdatedState(onSwipeLeft)
    val currentOnSwipeRight by rememberUpdatedState(onSwipeRight)
    val currentOnFeedback by rememberUpdatedState(onFeedback)

    fun commit(
        action: () -> Unit,
        label: String?,
    ) {
        action()
        haptics.perform(HapticEvent.CONFIRM)
        label?.let(currentOnFeedback)
    }

    // SwipeActionBackground draws the actions, because the library cannot draw them behind the row's corners.
    val startAction =
        remember(playNext, haptics) {
            SwipeAction(
                onSwipe = { commit(currentOnSwipeRight, playNext) },
                icon = {},
                background = Color.Transparent,
            )
        }
    val endAction =
        remember(leftAction, removeOnSwipeLeft, haptics) {
            SwipeAction(
                onSwipe = { commit(currentOnSwipeLeft, if (removeOnSwipeLeft) null else leftAction) },
                icon = {},
                background = Color.Transparent,
            )
        }

    val swipeState = rememberSwipeableActionsState()
    val thresholdPx = with(LocalDensity.current) { SwipeThreshold.toPx() }
    val direction by remember(swipeState) { derivedStateOf { sign(swipeState.offset.value) } }
    val isThresholdReached by remember(swipeState, thresholdPx) {
        derivedStateOf { swipeState.isResettingOnRelease || abs(swipeState.offset.value) > thresholdPx }
    }
    // The offset is absolute, so a positive one uncovers the end action in right-to-left layouts.
    val isStartAction = (direction > 0f) == (LocalLayoutDirection.current == LayoutDirection.Ltr)
    val isActionVisible = direction != 0f && (enableSwipeRight || !isStartAction)
    val isRemoveAction = removeOnSwipeLeft && !isStartAction
    val colorScheme = MaterialTheme.colorScheme

    Box(modifier.clip(LocalSwipeRowShape.current)) {
        if (isActionVisible) {
            SwipeActionBackground(
                icon =
                    when {
                        isStartAction -> MetrolistIcons.AutoMirrored.Filled.PlaylistPlay
                        isRemoveAction -> MetrolistIcons.Outlined.Delete
                        else -> MetrolistIcons.AutoMirrored.Filled.QueueMusic
                    },
                contentDescription = if (isStartAction) playNext else leftAction,
                alignment = if (isStartAction) Alignment.CenterStart else Alignment.CenterEnd,
                isThresholdReached = isThresholdReached,
                // The current song's row is primaryContainer, so no action uses that color.
                containerColor = if (isRemoveAction) colorScheme.errorContainer else colorScheme.secondaryContainer,
                contentColor = if (isRemoveAction) colorScheme.onErrorContainer else colorScheme.onSecondaryContainer,
                modifier = Modifier.matchParentSize(),
            )
        }
        CompositionLocalProvider(LocalHapticFeedback provides thresholdHaptics) {
            SwipeableActionsBox(
                state = swipeState,
                swipeThreshold = SwipeThreshold,
                backgroundUntilSwipeThreshold = Color.Transparent,
                startActions = if (enableSwipeRight) listOf(startAction) else emptyList(),
                endActions = listOf(endAction),
            ) {
                CompositionLocalProvider(
                    LocalHapticFeedback provides inheritedFeedback,
                    LocalSwipeRowColor provides if (isActionVisible) colorScheme.surfaceContainer else Color.Transparent,
                ) { content() }
            }
        }
    }
}

@Composable
fun SongSwipeActions(
    song: SongItem,
    onFeedback: (String) -> Unit,
    enabled: Boolean = true,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val playback = LocalPlaybackController.current
    val removeFromPlaylist = onRemoveFromPlaylist.takeIf { Settings.shared.swipeToRemoveSong }
    SwipeGestureHandler(
        onSwipeLeft = { if (removeFromPlaylist != null) removeFromPlaylist() else playback.addToQueue(listOf(song)) },
        onSwipeRight = { playback.playNext(listOf(song)) },
        onFeedback = onFeedback,
        enabled = enabled && (removeFromPlaylist != null || Settings.shared.swipeToSong),
        removeOnSwipeLeft = removeFromPlaylist != null,
        enableSwipeRight = Settings.shared.swipeToSong,
        content = content,
    )
}
