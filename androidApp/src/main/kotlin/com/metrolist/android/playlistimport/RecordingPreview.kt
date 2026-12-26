/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.playlistimport

import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.metrolist.android.deviceconnect.AndroidDeviceConnect
import com.metrolist.android.listentogether.AndroidListenTogetherManager
import com.metrolist.android.playback.AudioCacheManager
import com.metrolist.android.playback.LocalPlayerConnection
import com.metrolist.android.playback.MediaPreparationResult
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.android.playback.awaitPlayerReady
import com.metrolist.android.playback.buildMediaSource
import com.metrolist.android.playback.toAndroidContentHints
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.SeekableMediaSource
import com.metrolist.shared.playback.playbackAudioQuality
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.state.GlobalYouTubeRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.compose.koinInject

@Composable
internal fun rememberRecordingPreview(): RecordingPreview {
    val context = LocalContext.current.applicationContext
    val connection = LocalPlayerConnection.current
    val cache = koinInject<AudioCacheManager>()
    val scope = rememberCoroutineScope()
    val preview = remember(context, connection, cache, scope) { RecordingPreview(context, connection, cache, scope) }
    LifecycleStartEffect(preview) {
        onStopOrDispose { preview.stop() }
    }
    return preview
}

/** A short local audition, independent of the music service's queue and listening history. */
@OptIn(UnstableApi::class)
internal class RecordingPreview(
    private val context: Context,
    private val connection: PlayerConnection?,
    private val cache: AudioCacheManager,
    private val scope: CoroutineScope,
) {
    var playingId by mutableStateOf<String?>(null)
        private set
    var loadingId by mutableStateOf<String?>(null)
        private set
    var failed by mutableStateOf(false)
        private set
    val sharedPlayback: Boolean
        get() =
            connection?.castState?.value?.isConnected == true ||
                AndroidListenTogetherManager.currentManager?.hasActiveOrPendingRoom == true ||
                AndroidDeviceConnect.manager.remote.hasActiveOrPendingSession

    private var job: Job? = null
    private var active: ExoPlayer? = null
    private var interrupted: PlaybackSnapshot? = null

    // A manual command, a track change or a service rebind revokes permission to resume.
    private class PlaybackSnapshot(
        private val connection: PlayerConnection,
    ) {
        private val player = connection.videoPlayer
        private val command = connection.playbackCommandGeneration
        private val selection = connection.explicitPlaybackGeneration
        private val songId = connection.currentSong.value?.id
        private val index = connection.currentMediaItemIndex.value

        fun unchanged() =
            player === connection.videoPlayer &&
                command == connection.playbackCommandGeneration &&
                selection == connection.explicitPlaybackGeneration &&
                songId == connection.currentSong.value?.id &&
                index == connection.currentMediaItemIndex.value
    }

    fun toggle(song: SongItem) {
        if (song.id == playingId || song.id == loadingId) {
            stop()
            return
        }
        if (connection == null || sharedPlayback) {
            stop()
            failed = true
            return
        }
        // Keep the original pause while switching between suggestions.
        cancel(resume = false)
        val requestedAt = PlaybackSnapshot(connection)
        loadingId = song.id
        job =
            scope.launch(start = CoroutineStart.LAZY) {
                var preview: ExoPlayer? = null
                val sources = mutableListOf<SeekableMediaSource>()
                try {
                    val player =
                        ExoPlayer
                            .Builder(context)
                            .setAudioAttributes(
                                AudioAttributes
                                    .Builder()
                                    .setUsage(C.USAGE_MEDIA)
                                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                                    .build(),
                                connection.shouldTakePreviewAudioFocus(),
                            ).build()
                    preview = player
                    player.setHandleAudioBecomingNoisy(true)
                    val result =
                        withTimeoutOrNull(30_000L) {
                            val resource =
                                withContext(Dispatchers.IO) {
                                    cache.getCachedPlaybackResource(song, touch = false)
                                        ?: checkNotNull(GlobalYouTubeRepository.streamResolver).resolve(
                                            song.id,
                                            song.toAndroidContentHints(wantVideo = false),
                                            playbackAudioQuality(),
                                            sourceSong = song,
                                        )
                                }
                            check(!resource.isLive && (resource.musicVideoId ?: resource.videoId) == song.id)
                            awaitPlayerReady(player) {
                                player.setMediaSource(
                                    buildMediaSource(
                                        context,
                                        resource,
                                        GlobalYouTube.client,
                                        onAudioSourceOpened = { sources += it },
                                        onVideoSourceOpened = { sources += it },
                                    ),
                                )
                                player.prepare()
                            }
                        }
                    ensureActive()
                    check(result == MediaPreparationResult.Ready)
                    if (!requestedAt.unchanged() || interrupted?.unchanged() == false) return@launch
                    check(!sharedPlayback)
                    // Let the current song play until the preview has buffered successfully.
                    if (connection.wantsPlayback) {
                        check(connection.isConnected.value && connection.isPlaying.value)
                        connection.pausePlayback()
                        check(!connection.wantsPlayback)
                        interrupted = PlaybackSnapshot(connection)
                    }
                    val owner = interrupted ?: requestedAt
                    active = player
                    player.volume = connection.volume.value
                    player.play()
                    loadingId = null
                    playingId = song.id
                    withTimeoutOrNull(30_000L) {
                        while (owner.unchanged() && !connection.wantsPlayback && !sharedPlayback) {
                            check(player.playerError == null)
                            if (player.playbackState == Player.STATE_ENDED || !player.playWhenReady ||
                                player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE
                            ) {
                                break
                            }
                            val position = player.currentPosition.coerceAtLeast(0L)
                            sources.forEach { it.updatePlaybackPosition(position) }
                            player.volume = connection.volume.value
                            delay(100)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    ensureActive()
                    failed = true
                } finally {
                    if (job === coroutineContext[Job]) finish(resume = true)
                    preview?.release()
                    withContext(NonCancellable + Dispatchers.IO) {
                        sources.forEach(SeekableMediaSource::close)
                    }
                }
            }
        job?.start()
    }

    fun stop() = cancel(resume = true)

    private fun cancel(resume: Boolean) {
        val previous = job
        failed = false
        finish(resume)
        previous?.cancel()
    }

    private fun finish(resume: Boolean) {
        job = null
        loadingId = null
        playingId = null
        active?.let { player ->
            // Respect lost audio focus and headphone unplug events.
            if (!player.playWhenReady || player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
                interrupted = null
            }
            player.pause()
        }
        active = null
        if (resume) {
            val paused = interrupted
            interrupted = null
            if (paused?.unchanged() == true && connection?.isConnected?.value == true &&
                !connection.wantsPlayback && !sharedPlayback
            ) {
                connection.resumePlayback()
            }
        }
    }
}
