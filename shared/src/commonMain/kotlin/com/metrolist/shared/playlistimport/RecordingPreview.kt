package com.metrolist.shared.playlistimport

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleStartEffect
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.ui.playback.LocalPlaybackController
import com.metrolist.shared.ui.playback.PlaybackController
import com.metrolist.shared.ui.wrapped.WrappedAudioLibrary
import com.metrolist.shared.ui.wrapped.WrappedAudioPlayer
import com.metrolist.shared.ui.wrapped.createWrappedAudioLibrary
import com.metrolist.shared.ui.wrapped.createWrappedAudioPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

@Composable
internal fun rememberRecordingPreview(): RecordingPreview {
    val controller = LocalPlaybackController.current
    val scope = rememberCoroutineScope()
    val preview = remember(controller, scope) { RecordingPreview(controller, scope) }
    LaunchedEffect(preview) {
        launch { controller.state.collect { preview.checkPlayback() } }
        launch { controller.playbackCommands.collect { preview.checkPlayback() } }
        controller.playbackVolume?.collect { preview.updateVolume() }
    }
    LifecycleStartEffect(preview) {
        onStopOrDispose { preview.stop() }
    }
    return preview
}

/** Audition one suggestion without loading it into the queue or recording a listen. */
internal class RecordingPreview(
    private val controller: PlaybackController,
    private val scope: CoroutineScope,
) {
    var activeId by mutableStateOf<String?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    private var independent = false
    private var muted = false
    private var sharingFocus = false
    private var job: Job? = null
    private var player: WrappedAudioPlayer? = null
    private var library: WrappedAudioLibrary? = null
    private var interrupted: PausedTrack? = null
    private var pausing = false
    private var command = 0L
    private var generation = 0L

    private data class PausedTrack(
        val songId: String?,
        val entryKey: Long?,
        val index: Int,
        val position: Long,
    )

    private fun currentTrack(): PausedTrack {
        val queue = controller.currentQueueState()
        return PausedTrack(
            controller.state.value.currentSong
                ?.id,
            queue.entries.getOrNull(queue.currentIndex)?.key,
            queue.currentIndex,
            controller.currentPositionMs(),
        )
    }

    fun checkPlayback() {
        if (job == null || pausing) return
        if (independent) {
            if (sharingFocus && !controller.recordingPreviewSharesAudioFocus) stop(resume = false)
            return
        }
        if (!unchanged() || (!loading && (controller.wantsPlayback || controller.state.value.isPlaying))) {
            stop(resume = false)
        }
    }

    private fun unchanged(): Boolean {
        if (command != controller.playbackCommandGeneration || generation != controller.playbackReplacementGeneration) return false
        val saved = interrupted ?: return true
        val current = currentTrack()
        return saved.songId == current.songId && saved.entryKey == current.entryKey && saved.index == current.index &&
            abs(current.position - saved.position) <= 1_000L
    }

    fun updateVolume() {
        player?.setVolume(controller.recordingPreviewVolume)
    }

    fun toggle(song: SongItem) {
        if (song.id == activeId) return stop()
        // Keep the original pause when moving directly from one suggestion to another.
        if (job != null) {
            val keepPause = controller.canPauseForRecordingPreview && unchanged()
            release()
            if (!keepPause) interrupted = null
        }
        independent = !controller.canPauseForRecordingPreview
        failed = false
        activeId = song.id
        loading = true
        command = controller.playbackCommandGeneration
        generation = controller.playbackReplacementGeneration
        job =
            scope.launch(start = CoroutineStart.LAZY) {
                val owner = coroutineContext[Job]

                fun finish(
                    resume: Boolean = true,
                    error: Boolean = false,
                ) {
                    scope.launch {
                        if (job === owner) {
                            stop(resume)
                            failed = error
                        }
                    }
                }

                try {
                    val files = createWrappedAudioLibrary { finish(resume = false) }
                    library = files
                    val audio =
                        createWrappedAudioPlayer(
                            onEnded = { finish() },
                            onFailure = { finish(error = true) },
                            onInterrupted = { finish(resume = false) },
                            volume = controller.recordingPreviewVolume,
                        )
                    player = audio
                    check(withTimeoutOrNull(30_000) { audio.prepare(files.prepare(song)) } != null)
                    ensureActive()
                    if (!controller.canPauseForRecordingPreview) independent = true
                    if (independent) {
                        // A preview belongs to this device. Never pause a room, cast target or connected device.
                        interrupted = null
                        muted = true
                        controller.setRecordingPreviewMuted(true)
                        sharingFocus = controller.recordingPreviewSharesAudioFocus
                    } else if (!pauseLocalPlayback()) {
                        return@launch
                    }
                    if (!sharingFocus) files.activate()
                    ensureActive()
                    if (!independent && !localPlaybackPaused()) return@launch
                    audio.play()
                    loading = false
                    delay(30_000)
                } catch (error: Exception) {
                    ensureActive()
                    failed = true
                } finally {
                    if (job === owner) stop(clearError = false)
                }
            }
        job?.start()
    }

    private fun localPlaybackPaused(): Boolean = controller.canPauseForRecordingPreview && unchanged() && !controller.wantsPlayback

    private suspend fun pauseLocalPlayback(): Boolean {
        if (!unchanged() || !controller.canPauseForRecordingPreview) return false
        if (controller.wantsPlayback && interrupted == null) {
            val track = currentTrack()
            // A command notification may arrive synchronously for our own pause.
            pausing = true
            try {
                controller.pausePlayback()
                interrupted = track
                command = controller.playbackCommandGeneration
                generation = controller.playbackReplacementGeneration
            } finally {
                pausing = false
            }
        }
        check(withTimeoutOrNull(3_000) { controller.state.first { !it.isPlaying } } != null)
        return localPlaybackPaused()
    }

    private fun release() {
        val previous = job
        job = null
        previous?.cancel()
        player?.close()
        player = null
        library?.close()
        library = null
        if (muted) {
            controller.setRecordingPreviewMuted(false)
            muted = false
        }
        sharingFocus = false
        loading = false
        activeId = null
    }

    fun stop(
        resume: Boolean = true,
        clearError: Boolean = true,
    ) {
        release()
        val restore = resume && interrupted != null && localPlaybackPaused()
        interrupted = null
        if (clearError) failed = false
        if (restore) controller.resumePlayback()
    }
}
