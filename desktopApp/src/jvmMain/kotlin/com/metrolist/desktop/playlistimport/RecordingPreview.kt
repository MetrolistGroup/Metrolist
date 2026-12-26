/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.playlistimport

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.desktop.storage.DownloadManager
import com.metrolist.desktop.storage.SongCacheManager
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.import_picker_preview_error
import com.metrolist.shared.generated.resources.import_picker_preview_shared
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.MusicPlayer
import com.metrolist.shared.youtube.extraction.models.toContentHints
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
import org.jetbrains.compose.resources.StringResource

/** A preview stays local and never enters the main queue. */
internal class RecordingPreview(
    private val scope: CoroutineScope,
) {
    var activeId by mutableStateOf<String?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<StringResource?>(null)
        private set

    private var job: Job? = null
    private var playing: MusicPlayer? = null
    private var interrupted: InterruptedTrack? = null

    private data class InterruptedTrack(
        val instance: Long,
        val command: Long,
        val pendingTransition: Long?,
        val trackId: String? = PlayerState.currentTrack?.id,
        val occurrence: String? = PlayerState.currentTrackOccurrenceId,
    ) {
        // Resolving a track can replace the player instance after we pause it.
        private fun sameLoad() =
            pendingTransition != null && PlayerState.isCurrentPlaybackTransition(pendingTransition) &&
                trackId != null && trackId == PlayerState.currentTrack?.id &&
                occurrence == PlayerState.currentTrackOccurrenceId

        fun unchanged(): Boolean =
            PlayerState.explicitPlaybackGeneration == command &&
                (PlayerState.player.currentPlaybackInstanceId == instance || sameLoad()) &&
                !PlayerState.wantsPlayback &&
                !PlayerState.keepsCanonicalMedia() &&
                !PlayerState.castManager.state.value.isConnected
    }

    fun toggle(song: SongItem) {
        if (activeId == song.id) {
            stop()
            return
        }
        // Keep the original pause across consecutive previews.
        stop(resume = false)
        activeId = song.id
        loading = true
        val requestedAt = PlayerState.explicitPlaybackGeneration
        job =
            scope.launch(start = CoroutineStart.LAZY) {
                var preview: MusicPlayer? = null
                try {
                    val player = MusicPlayer()
                    preview = player
                    player.setExternalReportingEnabled(false)
                    withContext(Dispatchers.IO) {
                        val resource =
                            DownloadManager.getLocalPlaybackResource(song.id, song)
                                ?: SongCacheManager.getCachedPlaybackResource(song.id, song)
                                ?: PlayerState.fetchPlaybackResource(
                                    videoId = song.id,
                                    hints = song.toContentHints(wantVideo = false),
                                    song = song,
                                )
                        ensureActive()
                        check(resource != null && (resource.musicVideoId ?: resource.videoId) == song.id)
                        player.play(song, resource, startPaused = true)
                    }
                    ensureActive()
                    check(player.playbackReady)
                    if (requestedAt != PlayerState.explicitPlaybackGeneration || interrupted?.unchanged() == false) return@launch
                    if (PlayerState.keepsCanonicalMedia() && PlayerState.wantsPlayback) {
                        error = Res.string.import_picker_preview_shared
                        return@launch
                    }
                    if (!PlayerState.castManager.state.value.isConnected && PlayerState.wantsPlayback) {
                        val instance = PlayerState.player.currentPlaybackInstanceId
                        val pending = PlayerState.playbackTransitionGeneration.takeIf { PlayerState.isPlaybackLoading }
                        PlayerState.pause()
                        interrupted = InterruptedTrack(instance, PlayerState.explicitPlaybackGeneration, pending)
                    }
                    val command = PlayerState.explicitPlaybackGeneration
                    playing = player
                    player.setVolumeFraction(PlayerState.player.volume.value)
                    player.resume()
                    loading = false
                    withTimeoutOrNull(30_000L) {
                        while (PlayerState.explicitPlaybackGeneration == command && interrupted?.unchanged() != false) {
                            if (player.currentPlaybackReachedEnd) break
                            check(player.loadFailure.value == null && player.playbackReady)
                            val volume = PlayerState.player.volume.value
                            if (volume != player.volume.value) player.setVolumeFraction(volume)
                            delay(100)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    ensureActive()
                    error = Res.string.import_picker_preview_error
                } finally {
                    if (job === coroutineContext[Job]) finish()
                    withContext(NonCancellable + Dispatchers.IO) { preview?.release() }
                }
            }
        job?.start()
    }

    fun stop(resume: Boolean = true) {
        val previous = job
        job = null
        previous?.cancel()
        error = null
        finish(resume)
    }

    private fun finish(resume: Boolean = true) {
        playing?.pause()
        playing = null
        loading = false
        activeId = null
        if (resume) {
            val paused = interrupted
            interrupted = null
            if (paused?.unchanged() == true) PlayerState.play()
        }
    }
}
