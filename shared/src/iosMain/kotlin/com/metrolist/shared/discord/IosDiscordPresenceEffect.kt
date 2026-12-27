package com.metrolist.shared.discord

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.discord_button1_text_default
import com.metrolist.shared.generated.resources.discord_button2_text_default
import com.metrolist.shared.generated.resources.discord_unknown_album
import com.metrolist.shared.generated.resources.unknown_artist
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.ui.playback.PlaybackUiState
import com.metrolist.shared.ui.settings.IntegrationPlaybackState
import com.metrolist.shared.ui.settings.IosAppearanceProvider
import com.metrolist.shared.ui.settings.buildMobileDiscordPlaybackUpdate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.stringResource
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationState

@OptIn(ExperimentalCoroutinesApi::class)
@Composable
internal fun IosDiscordPresenceEffect(
    playback: StateFlow<PlaybackUiState>,
    playbackSpeed: StateFlow<Float>,
    reportingEnabled: StateFlow<Boolean>,
    isGuest: () -> Boolean,
) {
    IosAppearanceProvider {
        val latestPlayback = rememberUpdatedState(playback)
        val latestSpeed = rememberUpdatedState(playbackSpeed)
        val latestReporting = rememberUpdatedState(reportingEnabled)
        val unknownArtist = rememberUpdatedState(stringResource(Res.string.unknown_artist))
        val unknownAlbum = rememberUpdatedState(stringResource(Res.string.discord_unknown_album))
        val button1 = rememberUpdatedState(stringResource(Res.string.discord_button1_text_default))
        val button2 = rememberUpdatedState(stringResource(Res.string.discord_button2_text_default))
        DisposableEffect(Unit) {
            DiscordRpcManager.setForeground(
                UIApplication.sharedApplication.applicationState != UIApplicationState.UIApplicationStateBackground,
            )
            val center = NSNotificationCenter.defaultCenter
            val background =
                center.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, NSOperationQueue.mainQueue) {
                    DiscordRpcManager.setForeground(false)
                }
            val active =
                center.addObserverForName(UIApplicationDidBecomeActiveNotification, null, NSOperationQueue.mainQueue) {
                    DiscordRpcManager.setForeground(true)
                }
            onDispose {
                center.removeObserver(background)
                center.removeObserver(active)
                DiscordRpcManager.setForeground(false)
            }
        }
        LaunchedEffect(Unit) {
            maintainDiscordPlaybackSession(
                updates =
                    combine(
                        snapshotFlow { Settings.shared.enableDiscordIntegration },
                        discordSettingsVisible,
                        snapshotFlow { latestReporting.value }.flatMapLatest { it },
                    ) { enabled, settingsVisible, reporting -> (enabled to settingsVisible) to reporting }
                        .flatMapLatest { (visibility, reporting) ->
                            val (enabled, settingsVisible) = visibility
                            if (!reporting || (!enabled && !settingsVisible)) {
                                flowOf(DiscordPlaybackUpdate(false, null, null))
                            } else {
                                snapshotFlow { latestPlayback.value to latestSpeed.value }
                                    .flatMapLatest { (states, speeds) ->
                                        combine(states, speeds, SongMetadataState.revision) { state, speed, _ -> state to speed }
                                    }.map { (state, speed) ->
                                        state.currentSong?.let { song ->
                                            IntegrationPlaybackState(
                                                song = SongMetadataState.apply(song),
                                                positionMs = state.positionMs / 1_000L * 1_000L,
                                                durationMs = state.durationMs,
                                                isPlaying = state.isPlaying,
                                                playbackSpeed = speed,
                                                isLoading = state.isLoading,
                                                playlistName = state.discordPlaylistName(isGuest()),
                                            )
                                        }
                                    }.distinctUntilChanged()
                                    .flatMapLatest { playbackState ->
                                        snapshotFlow {
                                            val settings = Settings.shared
                                            buildMobileDiscordPlaybackUpdate(
                                                playback = playbackState,
                                                settings = settings,
                                                unknownArtist = unknownArtist.value,
                                                unknownAlbum = unknownAlbum.value,
                                                button1Default = button1.value,
                                                button2Default = button2.value,
                                            )
                                        }
                                    }
                            }
                        },
                connect = { DiscordRpcManager.init(GlobalYouTube.client) },
                disconnect = { DiscordRpcManager.destroy() },
                publish = { update ->
                    val activity = update.activity
                    if (activity == null) {
                        DiscordRpcManager.clear()
                    } else {
                        DiscordRpcManager.setActivity(
                            activity,
                            update.songId,
                            update.isPlaying && !update.isLoading,
                            isLoading = update.isLoading,
                        )
                    }
                },
            )
        }
    }
}
