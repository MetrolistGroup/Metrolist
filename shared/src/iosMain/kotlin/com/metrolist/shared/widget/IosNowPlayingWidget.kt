package com.metrolist.shared.widget

import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import com.metrolist.shared.model.RepeatMode
import com.metrolist.shared.playback.IosPlaybackController
import com.metrolist.shared.playback.MusicPlayer
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.ui.playback.PlaybackUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplicationWillTerminateNotification
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

private const val SNAPSHOT_KEY = "MetrolistWidgetSnapshot"
private const val ARTWORK_PREFIX = "now-playing-"
private const val ARTWORK_SIZE = 600
private const val SEEK_TOLERANCE_MS = 2_000L
private val ARTWORK_WAIT = 400.milliseconds

// Decoded by NowPlayingSnapshot in iosApp/MetrolistWidget/WidgetSupport.swift.
@Serializable
private data class WidgetSnapshot(
    val title: String?,
    val artists: String?,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val rate: Float,
    val updatedAtMs: Long,
    val canPlayPause: Boolean,
    val canSkipNext: Boolean,
    val canSkipPrevious: Boolean,
    val canLike: Boolean,
    val isLiked: Boolean,
    val canShuffle: Boolean,
    val isShuffled: Boolean,
    val canRepeat: Boolean,
    val repeatMode: RepeatMode,
    val artwork: String?,
    val palette: WidgetPalette,
)

private data class WidgetArtwork(
    val url: String?,
    val file: String?,
    val seed: Color?,
)

object IosNowPlayingWidget {
    private var controller: IosPlaybackController? = null
    private var player: MusicPlayer? = null
    private var job: Job? = null

    // Called on the main actor by PlaybackControlIntent, which iOS runs in the app process.
    fun handle(command: String) {
        when (command) {
            "playPause" -> {
                controller?.togglePlayPause()
            }

            "next" -> {
                player?.handleRemoteSkip(next = true)
            }

            "previous" -> {
                player?.handleRemoteSkip(next = false)
            }

            "shuffle" -> {
                controller?.toggleShuffle()
            }

            "repeat" -> {
                controller?.toggleRepeat()
            }

            "like" -> {
                controller
                    ?.presentationState
                    ?.value
                    ?.currentSong
                    ?.let(SongLikeState::toggleLike)
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun bind(
        controller: IosPlaybackController,
        player: MusicPlayer,
        scope: CoroutineScope,
    ) {
        unbind()
        this.controller = controller
        this.player = player
        val artwork =
            controller.presentationState
                .map { state -> state.currentSong?.let(SongMetadataState::apply)?.thumbnail }
                .distinctUntilChanged()
                .transformLatest { url ->
                    if (url == null) {
                        emit(WidgetArtwork(null, null, null))
                        return@transformLatest
                    }
                    coroutineScope {
                        val loaded =
                            async {
                                val file =
                                    IosWidgets.storeImage(widgetImageName(ARTWORK_PREFIX, url, ARTWORK_SIZE)) {
                                        widgetImageBytes(url, ARTWORK_SIZE)
                                    }
                                WidgetArtwork(url, file, widgetArtworkSeed(url))
                            }
                        // Cached artwork lands with the song; slow artwork must not hold back the title and controls.
                        val quick = withTimeoutOrNull(ARTWORK_WAIT) { loaded.await() }
                        if (quick == null) emit(WidgetArtwork(url, null, null))
                        emit(quick ?: loaded.await())
                    }
                }
        val artworkWithPalette =
            combine(artwork, widgetThemeSettings()) { art, theme -> art to widgetPalette(theme, art.seed) }
        job =
            scope.launch {
                var written: WidgetSnapshot? = null
                // Local playback ends with the app, but the widget would keep advancing the stored track until its end.
                // A cast receiver or a followed Device Connect host keeps playing.
                val center = NSNotificationCenter.defaultCenter
                val terminationObserver =
                    center.addObserverForName(UIApplicationWillTerminateNotification, null, NSOperationQueue.mainQueue) {
                        if (controller.castOwnsPlayback || controller.isFollowingDeviceConnect.value) {
                            return@addObserverForName
                        }
                        written?.stopped(controller.currentPositionMs())?.let { paused ->
                            IosWidgets.writeBeforeTermination(SNAPSHOT_KEY, Json.encodeToString(paused))
                            written = paused
                        }
                    }
                try {
                    combine(
                        combine(
                            controller.presentationState,
                            controller.guestLockedFlow,
                            SongMetadataState.revision,
                            combine(player.playbackCommands, player.automaticSeeks) { command, autoSeek -> command to autoSeek },
                            combine(
                                player.currentPosition.map { it > 3_000L }.distinctUntilChanged(),
                                snapshotFlow { Settings.shared.autoLoadMore to Settings.shared.disableLoadMoreWhenRepeatAll },
                            ) { canRestart, autoLoad -> canRestart to autoLoad },
                        ) { presentation, _, _, _, _ -> presentation },
                        artworkWithPalette,
                        SongLikeState.likedSongIdsForDisplay,
                    ) { presentation, (art, palette), likedIds ->
                        presentation.toSnapshot(controller, art, palette, likedIds)
                    }.collect { snapshot ->
                        if (written?.let(snapshot::matches) != true) {
                            IosWidgets.write(SNAPSHOT_KEY, Json.encodeToString(snapshot))
                            // Older artwork goes only once no stored snapshot points at it.
                            snapshot.artwork?.let { IosWidgets.pruneImages(ARTWORK_PREFIX, setOf(it)) }
                            written = snapshot
                        }
                    }
                } finally {
                    center.removeObserver(terminationObserver)
                }
            }
    }

    internal fun unbind() {
        job?.cancel()
        job = null
        controller = null
        player = null
    }
}

// The widget extrapolates progress itself, so position changes only matter after a seek.
private fun WidgetSnapshot.matches(previous: WidgetSnapshot): Boolean {
    if (copy(positionMs = 0L, updatedAtMs = 0L) != previous.copy(positionMs = 0L, updatedAtMs = 0L)) return false
    val expectedMs = previous.positionMs + ((updatedAtMs - previous.updatedAtMs) * previous.rate).toLong()
    return abs(positionMs - expectedMs) <= SEEK_TOLERANCE_MS
}

/** This snapshot paused at [positionMs], or null when it already shows no playback. */
private fun WidgetSnapshot.stopped(positionMs: Long): WidgetSnapshot? =
    takeIf { isPlaying || rate > 0f }?.copy(
        isPlaying = false,
        positionMs = positionMs.coerceAtLeast(0L),
        rate = 0f,
        updatedAtMs = Clock.System.now().toEpochMilliseconds(),
    )

private fun PlaybackUiState.toSnapshot(
    controller: IosPlaybackController,
    artwork: WidgetArtwork,
    palette: WidgetPalette,
    likedIds: Set<String>,
): WidgetSnapshot {
    val song = currentSong?.let { SongMetadataState.apply(it) }
    return WidgetSnapshot(
        title = song?.title?.takeIf(String::isNotBlank),
        artists = song?.artists?.joinToString { it.name }?.takeIf(String::isNotBlank),
        isPlaying = isPlaying,
        positionMs = controller.currentPositionMs().coerceAtLeast(0L),
        durationMs = durationMs.takeIf { it > 0L } ?: song?.duration?.times(1_000L) ?: 0L,
        rate = if (isPlaying && !isLoading) playbackSpeed else 0f,
        updatedAtMs = Clock.System.now().toEpochMilliseconds(),
        // Listen Together guests cannot control playback.
        canPlayPause = song != null && !controller.guestLocked,
        canSkipNext = controller.canSkipNext,
        canSkipPrevious = controller.canSkipPrevious,
        canLike = song != null,
        isLiked = song != null && song.id in likedIds,
        canShuffle = song != null && !controller.guestLocked,
        isShuffled = isShuffled,
        canRepeat = song != null && !controller.guestLocked,
        repeatMode = repeatMode,
        // Artwork still loading belongs to the previous song.
        artwork = artwork.file?.takeIf { song != null && artwork.url == song.thumbnail },
        palette = palette,
    )
}
