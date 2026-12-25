package com.metrolist.desktop.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.metrolist.desktop.state.app.AppState
import com.metrolist.desktop.state.app.UiState
import com.metrolist.desktop.state.playback.ListenTogetherState
import com.metrolist.desktop.state.playback.LyricsState
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.action_like
import com.metrolist.shared.generated.resources.collapse
import com.metrolist.shared.generated.resources.expand
import com.metrolist.shared.generated.resources.lyrics
import com.metrolist.shared.generated.resources.menu_repeat_all
import com.metrolist.shared.generated.resources.menu_repeat_off
import com.metrolist.shared.generated.resources.menu_repeat_one
import com.metrolist.shared.generated.resources.more_lyrics_options
import com.metrolist.shared.generated.resources.more_options
import com.metrolist.shared.generated.resources.next
import com.metrolist.shared.generated.resources.pause
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.previous
import com.metrolist.shared.generated.resources.queue
import com.metrolist.shared.generated.resources.repeat_mode_description
import com.metrolist.shared.generated.resources.share
import com.metrolist.shared.generated.resources.sleep_timer
import com.metrolist.shared.generated.resources.sleep_timer_end_current_song_description
import com.metrolist.shared.generated.resources.sleep_timer_end_of_playlist_description
import com.metrolist.shared.generated.resources.sleep_timer_remaining
import com.metrolist.shared.generated.resources.stopping_after_current_song
import com.metrolist.shared.generated.resources.stopping_at_end_of_playlist
import com.metrolist.shared.generated.resources.unlike
import com.metrolist.shared.model.RepeatMode
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.ui.components.PlayerMenuAction
import com.metrolist.shared.ui.components.VintageClassicActionButtons
import com.metrolist.shared.ui.components.VintageClassicBottomBar
import com.metrolist.shared.ui.components.VintageClassicControls
import com.metrolist.shared.ui.components.VintageClassicControlsText
import com.metrolist.shared.ui.components.formatSleepTimerRemaining
import com.metrolist.shared.ui.components.isLikedAsState
import com.metrolist.shared.utils.ShareUrls
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun ClassicPlayerTransportControls(
    isPlaying: Boolean,
    buttonHeight: Dp,
    modifier: Modifier = Modifier,
    onUserInteract: () -> Unit = {},
    track: SongItem? = PlayerState.currentTrack,
) {
    val repeatMode = PlayerState.repeatMode
    VintageClassicControls(
        text =
            VintageClassicControlsText(
                repeat =
                    stringResource(
                        Res.string.repeat_mode_description,
                        stringResource(
                            when (repeatMode) {
                                RepeatMode.OFF -> Res.string.menu_repeat_off
                                RepeatMode.ONE -> Res.string.menu_repeat_one
                                RepeatMode.ALL -> Res.string.menu_repeat_all
                            },
                        ),
                    ),
                previous = stringResource(Res.string.previous),
                play = stringResource(Res.string.play),
                pause = stringResource(Res.string.pause),
                next = stringResource(Res.string.next),
                like = stringResource(Res.string.action_like),
                unlike = stringResource(Res.string.unlike),
            ),
        isPlaying = isPlaying,
        isLoading = PlayerState.isPlaybackLoading,
        repeatMode =
            when (repeatMode) {
                RepeatMode.OFF -> 0
                RepeatMode.ONE -> 1
                RepeatMode.ALL -> 2
            },
        isLiked = track?.let { SongLikeState.isLikedAsState(it.id) } == true,
        onToggleRepeat = {
            onUserInteract()
            PlayerState.cycleRepeatMode()
        },
        onSkipPrevious =
            if (PlayerState.canSkipPrevious) {
                {
                    onUserInteract()
                    PlayerState.skipPrevious()
                }
            } else {
                null
            },
        onTogglePlay = {
            onUserInteract()
            PlayerState.togglePlay()
        },
        onSkipNext = {
            onUserInteract()
            PlayerState.skipNext()
        },
        onToggleLike = {
            onUserInteract()
            track?.let { PlayerState.toggleLike(it) }
        },
        contentColor = MaterialTheme.colorScheme.primary,
        buttonColor = MaterialTheme.colorScheme.primary,
        onButtonColor = MaterialTheme.colorScheme.onPrimary,
        favoriteContentColor = MaterialTheme.colorScheme.primary.takeIf { Settings.shared.monochromePlayerControls },
        buttonSize = buttonHeight,
        modifier = modifier,
    )
}

@Composable
internal fun ClassicPlayerHeaderActions(
    dialogs: PlayerDialogState,
    overflowActions: List<PlayerMenuAction>,
    incoming: SongItem?,
) {
    val track = incoming ?: PlayerState.currentTrack
    PlayerMoreMenu(dialogs, overflowActions = overflowActions) {
        ClassicPlayerActionButtons(
            onShareClick = { track?.let { AppState.shareLink(ShareUrls.song(it.id), it.title) } },
            onShowPlayerMenu = { dialogs.openTitleMenu(incoming) },
        )
    }
}

@Composable
internal fun ClassicPlayerActionButtons(
    onShareClick: () -> Unit,
    onShowPlayerMenu: () -> Unit,
) {
    VintageClassicActionButtons(
        // Desktop keeps lyrics controls in its lyrics pane and retains the player menu here.
        isLyricsVisible = false,
        isLyricsExpanded = false,
        shareDescription = stringResource(Res.string.share),
        expandDescription = stringResource(Res.string.expand),
        collapseDescription = stringResource(Res.string.collapse),
        moreDescription = stringResource(Res.string.more_options),
        moreLyricsDescription = stringResource(Res.string.more_lyrics_options),
        onToggleLyricsExpanded = {},
        onShowLyricsMenu = {},
        onShareClick = onShareClick,
        onShowPlayerMenu = onShowPlayerMenu,
        buttonColor = MaterialTheme.colorScheme.secondaryContainer,
        onButtonColor = MaterialTheme.colorScheme.onSecondaryContainer,
    )
}

@Composable
internal fun ClassicPlayerBottomBar(dialogs: PlayerDialogState) {
    val timerEnabled = PlayerState.sleepTimerEnabled
    val remainingMs = if (timerEnabled) PlayerState.sleepTimerTimeLeftMs.collectAsSecondsState().value else 0L
    val remaining =
        when {
            !timerEnabled -> null
            PlayerState.sleepTimerStopAtEndOfPlaylist -> stringResource(Res.string.stopping_at_end_of_playlist)
            PlayerState.sleepTimerStopAfterCurrentSong -> stringResource(Res.string.stopping_after_current_song)
            else -> formatSleepTimerRemaining(remainingMs)
        }
    val timerDescription =
        when {
            !timerEnabled -> stringResource(Res.string.sleep_timer)
            PlayerState.sleepTimerStopAtEndOfPlaylist -> stringResource(Res.string.sleep_timer_end_of_playlist_description)
            PlayerState.sleepTimerStopAfterCurrentSong -> stringResource(Res.string.sleep_timer_end_current_song_description)
            else -> stringResource(Res.string.sleep_timer_remaining, remaining.orEmpty())
        }
    VintageClassicBottomBar(
        queueText = stringResource(Res.string.queue),
        sleepTimerText = stringResource(Res.string.sleep_timer),
        lyricsText = stringResource(Res.string.lyrics),
        sleepTimerRemaining = remaining,
        isSleepTimerEnabled = timerEnabled,
        onQueueClick = UiState::togglePersistentPlayerDrawer,
        onSleepTimerClick =
            if (!ListenTogetherState.isListenTogetherGuest()) {
                {
                    if (PlayerState.sleepTimerEnabled) PlayerState.clearSleepTimer() else dialogs.showSleep = true
                }
            } else {
                null
            },
        sleepTimerDescription = timerDescription,
        onLyricsClick = { LyricsState.toggleLyricsDrawer() },
        iconColor = MaterialTheme.colorScheme.primary,
        labelColor = playerContentColor(),
    )
}
