package com.metrolist.shared.ui.wrapped

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.ui.playback.PlaybackController
import com.metrolist.shared.ui.playback.PlaybackUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.time.TimeSource

@Composable
fun rememberWrappedSoundtrack(
    controller: PlaybackController,
    chapterSongs: List<SongItem>,
    chapter: Int,
    cycleExcerpts: Boolean,
): WrappedSoundtrack {
    val scope = rememberCoroutineScope()
    val currentSongs by rememberUpdatedState(chapterSongs)
    val soundtrack = remember(controller) { WrappedSoundtrack(controller, { currentSongs }, scope) }
    LaunchedEffect(soundtrack, controller) {
        controller.wrappedSoundtrackAllowed.collect { soundtrack.setAllowed(it) }
    }
    LaunchedEffect(soundtrack, controller, soundtrack.enabled) {
        val updates = if (soundtrack.enabled) controller.state else controller.presentationState
        updates.collect { soundtrack.onPlaybackChanged(it) }
    }
    LaunchedEffect(soundtrack, controller) {
        controller.playbackCommands.collect { soundtrack.onPlaybackCommand() }
    }
    LaunchedEffect(soundtrack, controller) {
        controller.playbackVolume?.collect { soundtrack.updateVolume() }
    }
    LaunchedEffect(soundtrack, chapter, cycleExcerpts) { soundtrack.selectChapter(chapter, cycleExcerpts) }
    LaunchedEffect(soundtrack, chapterSongs) { soundtrack.syncChapterSongs() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { soundtrack.stop() }
    DisposableEffect(soundtrack) { onDispose { soundtrack.stop() } }
    return soundtrack
}

/** Plays one song per chapter: [songs] holds each chapter's song, in chapter order. */
class WrappedSoundtrack internal constructor(
    private val controller: PlaybackController,
    private val songs: () -> List<SongItem>,
    private val scope: CoroutineScope,
) {
    var enabled by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    private var allowed by mutableStateOf(false)
    private var playback by mutableStateOf(controller.state.value)
    val canStartQuiz: Boolean
        get() =
            allowed &&
                !playback.isLoading && !playback.isReconnecting && !playback.isVideoResolving &&
                !playback.sleepTimerState.isActive && !playback.sleepTimerState.stopAfterCurrentSong
    val available: Boolean
        get() =
            allowed && controller.playbackVolume != null && (if (enabled) sessionSongs else songs()).isNotEmpty() &&
                !playback.isLoading && !playback.isReconnecting &&
                !playback.isVideoResolving && !playback.sleepTimerState.isActive && !playback.sleepTimerState.stopAfterCurrentSong

    private var normalPlayback: PlaybackUiState? = null
    private var normalGeneration = 0L
    private var normalCommandGeneration: Long? = null
    private var pausedPositionMs: Long? = null
    private var heldNormalPlaybackForQuiz = false
    private var pendingQuizPause = false
    private var job: Job? = null
    private var player: WrappedAudioPlayer? = null
    private var incoming: WrappedAudioPlayer? = null
    private var library: WrappedAudioLibrary? = null
    private var sessionDownloadScope: CoroutineScope? = null
    private var sessionSlots: Semaphore? = null
    private var prepared: List<Deferred<String>> = emptyList()
    private var transitionJob: Job? = null
    private var excerptJob: Job? = null
    private var chapter = 0
    private var cycleExcerpts = false
    private var activeIndex = -1
    private var selectionId = 0L
    private var voiceId = 0L
    private var activeVoice = 0L
    private var pendingVoice = 0L
    private var outgoingGain = 1f
    private var incomingGain = 0f
    var playingSong by mutableStateOf<SongItem?>(null)
        private set
    private var sessionSongs: List<SongItem> = emptyList()
    private var pendingSelection: Job? = null
    private var songIndex = 0
    private var sessionId = 0L

    internal fun setAllowed(value: Boolean) {
        allowed = value
        if (!value && enabled) stop(resume = false)
    }

    internal fun onPlaybackChanged(value: PlaybackUiState) {
        playback = value
        if (enabled && (!available || (pausedPositionMs != null && !ownsPausedPlayback()))) stop(resume = false)
    }

    internal fun onPlaybackCommand() {
        if (enabled && normalCommandGeneration?.let { it != controller.playbackCommandGeneration } == true) stop(resume = false)
    }

    internal fun updateVolume() {
        controller.playbackVolume?.value?.let {
            player?.setVolume(it * outgoingGain)
            incoming?.setVolume(it * incomingGain)
        }
    }

    internal fun selectChapter(
        value: Int,
        cycleExcerpts: Boolean,
    ) {
        chapter = value
        this.cycleExcerpts = cycleExcerpts
        pendingSelection?.cancel()
        if (enabled && prepared.isNotEmpty() && !cycleExcerpts) {
            val index = songIndexFor(value) ?: return
            if (index == songIndex) return
            selectionId++
            transitionJob?.cancel()
            transitionJob = null
            pendingVoice = 0L
            incoming?.close()
            incoming = null
            outgoingGain = 1f
            updateVolume()
            loading = player == null
            songIndex = activeIndex
            playingSong = sessionSongs.getOrNull(activeIndex)
            val pending = prepared[index]
            if (pending.isCompleted) {
                if (!pending.isCancelled) changeSong(index) else onChapterDownloadFailed()
                return
            }
            // Keep the current song while the chapter's own song downloads, then switch if the chapter is still showing.
            val session = sessionId
            pendingSelection =
                scope.launch {
                    val ready =
                        try {
                            pending.await()
                            true
                        } catch (error: CancellationException) {
                            currentCoroutineContext().ensureActive()
                            false
                        } catch (_: Exception) {
                            false
                        }
                    if (enabled && session == sessionId && chapter == value) {
                        if (ready) changeSong(index) else onChapterDownloadFailed()
                    }
                }
        }
    }

    private fun onChapterDownloadFailed() {
        failed = true
        if (player == null) fail() else loading = false
    }

    internal fun syncChapterSongs() {
        if (!enabled) return
        val knownIds = sessionSongs.map { it.id }.toSet()
        val additions =
            songs()
                .distinctBy { it.id }
                .filter { it.id !in knownIds }
                .take((12 - sessionSongs.size).coerceAtLeast(0))
        if (additions.isNotEmpty()) {
            sessionSongs = sessionSongs + additions
            if (prepared.isNotEmpty()) {
                val files = library
                val dlScope = sessionDownloadScope
                val slots = sessionSlots
                if (files != null && dlScope != null && slots != null) {
                    val session = sessionId
                    val extra =
                        additions.map { song ->
                            dlScope.async {
                                try {
                                    slots.withPermit { files.prepare(song) }
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (error: Exception) {
                                    if (session == sessionId) failed = true
                                    throw error
                                }
                            }
                        }
                    prepared = prepared + extra
                }
            }
        }
        if (!cycleExcerpts) selectChapter(chapter, false)
    }

    fun toggle() {
        if (enabled) {
            stop()
            return
        }
        if (!available) return
        failed = false
        val session = ++sessionId
        sessionSongs = songs().distinctBy { it.id }.take(12)
        sessionSlots = Semaphore(2)
        sessionDownloadScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
        enabled = true
        loading = true
        songIndex = if (cycleExcerpts) 0 else songIndexFor(chapter) ?: 0
        // Commands on regular playback cancel the soundtrack from now on, including during the opening download.
        normalCommandGeneration = controller.playbackCommandGeneration
        job =
            scope.launch {
                try {
                    val files =
                        createWrappedAudioLibrary {
                            scope.launch { if (session == sessionId) stop(resume = false) }
                        }
                    library = files
                    supervisorScope {
                        // Normal playback keeps going while the opening song downloads alone, so the switch is immediate.
                        var first = async { files.prepare(sessionSongs[songIndex]) }
                        first.join()
                        if (!enabled || session != sessionId) return@supervisorScope
                        var attempts = 1
                        while (first.isCancelled && cycleExcerpts && attempts < sessionSongs.size) {
                            failed = true
                            songIndex = (songIndex + 1) % sessionSongs.size
                            first = async { files.prepare(sessionSongs[songIndex]) }
                            first.join()
                            if (!enabled || session != sessionId) return@supervisorScope
                            attempts++
                        }
                        if (first.isCancelled) {
                            fail()
                            return@supervisorScope
                        }
                        normalPlayback = controller.state.value
                        normalGeneration = controller.playbackReplacementGeneration
                        if (normalPlayback?.isPlaying == true) {
                            controller.togglePlayPause()
                        }
                        normalCommandGeneration = controller.playbackCommandGeneration
                        if (normalPlayback?.isPlaying == true) {
                            check(withTimeoutOrNull(3_000) { controller.state.first { !it.isPlaying } } != null)
                        }
                        if (!enabled || session != sessionId) return@supervisorScope
                        pausedPositionMs = controller.currentPositionMs()
                        if (!ownsPausedPlayback()) {
                            stop(resume = false)
                            return@supervisorScope
                        }
                        files.activate()
                        val slots = sessionSlots ?: Semaphore(2).also { sessionSlots = it }
                        prepared =
                            sessionSongs.indices.map { index ->
                                if (index == songIndex) {
                                    first
                                } else {
                                    async { slots.withPermit { files.prepare(sessionSongs[index]) } }
                                }
                            }
                        changeSong(songIndex)
                        // The reader may have moved on while the opening song downloaded.
                        if (!cycleExcerpts) selectChapter(chapter, false)
                        prepared.forEach { pending ->
                            try {
                                pending.await()
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                                if (session == sessionId) failed = true
                            }
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    if (session == sessionId) fail()
                }
            }
    }

    private fun changeSong(
        index: Int,
        restart: Boolean = false,
    ) {
        if (!enabled || prepared.isEmpty() || (!restart && index == activeIndex && transitionJob?.isActive != true)) return
        val session = sessionId
        val selection = ++selectionId
        songIndex = index
        pendingVoice = 0L
        incoming?.close()
        incoming = null
        transitionJob?.cancel()
        outgoingGain = 1f
        updateVolume()
        excerptJob?.cancel()
        transitionJob =
            scope.launch {
                var next: WrappedAudioPlayer? = null
                try {
                    loading = true
                    val path =
                        try {
                            prepared[index].await()
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            if (enabled && session == sessionId && selection == selectionId) {
                                failed = true
                                if (cycleExcerpts) {
                                    playNext()
                                } else if (player == null) {
                                    fail()
                                } else {
                                    loading = false
                                }
                            }
                            return@launch
                        }
                    if (!enabled || session != sessionId || selection != selectionId) return@launch
                    val voice = ++voiceId
                    val voiceTransition = currentCoroutineContext()[Job]
                    pendingVoice = voice
                    val current =
                        createWrappedAudioPlayer(
                            onEnded = {
                                scope.launch {
                                    voiceTransition?.join()
                                    val currentTransition = transitionJob
                                    if (currentTransition !== voiceTransition) currentTransition?.join()
                                    if (session == sessionId && activeVoice == voice && songIndex == index &&
                                        incoming == null
                                    ) {
                                        if (cycleExcerpts) playNext() else changeSong(index, restart = true)
                                    }
                                }
                            },
                            onFailure = {
                                scope.launch {
                                    if (session == sessionId &&
                                        (activeVoice == voice || pendingVoice == voice)
                                    ) {
                                        fail()
                                    }
                                }
                            },
                            onInterrupted = {
                                scope.launch {
                                    if (session == sessionId &&
                                        (activeVoice == voice || pendingVoice == voice)
                                    ) {
                                        stop(resume = false)
                                    }
                                }
                            },
                            volume = 0f,
                        )
                    next = current
                    incoming = current
                    incomingGain = 0f
                    outgoingGain = 1f
                    updateVolume()
                    current.prepare(path)
                    current.play()
                    playingSong = sessionSongs[index]
                    loading = false
                    val previous = player
                    if (previous != null) {
                        val start = TimeSource.Monotonic.markNow()
                        do {
                            val progress = (start.elapsedNow().inWholeMilliseconds / 800f).coerceIn(0f, 1f)
                            outgoingGain = cos(progress * PI.toFloat() / 2f)
                            incomingGain = sin(progress * PI.toFloat() / 2f)
                            updateVolume()
                            if (progress == 1f) break
                            delay(20)
                        } while (true)
                        previous.close()
                    }
                    player = current
                    incoming = null
                    next = null
                    activeIndex = index
                    activeVoice = voice
                    pendingVoice = 0L
                    outgoingGain = 1f
                    incomingGain = 0f
                    updateVolume()
                    if (cycleExcerpts) {
                        excerptJob =
                            scope.launch {
                                delay(15_000)
                                if (session == sessionId) playNext()
                            }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    if (session == sessionId) fail()
                } finally {
                    next?.close()
                    if (session == sessionId && selection == selectionId) {
                        if (incoming === next) incoming = null
                        pendingVoice = 0L
                        outgoingGain = 1f
                        updateVolume()
                    }
                }
            }
    }

    // Read the report's current chapter songs, so chapters added by a later refresh map to their own song.
    private fun songIndexFor(chapter: Int): Int? {
        val id = songs().getOrNull(chapter)?.id ?: return null
        return sessionSongs.indexOfFirst { it.id == id }.takeIf { it >= 0 }
    }

    private fun playNext() {
        if (sessionSongs.isEmpty()) return
        // Skip songs whose download failed; one pass at most.
        val next =
            (1..sessionSongs.size)
                .map { (songIndex + it) % sessionSongs.size }
                .firstOrNull { index -> prepared.getOrNull(index)?.let { !(it.isCompleted && it.isCancelled) } ?: true }
                ?: return fail()
        changeSong(next, restart = true)
    }

    private fun fail() {
        if (!enabled) return
        failed = true
        stop()
    }

    private fun ownsPausedPlayback(): Boolean {
        val saved = normalPlayback ?: return false
        val current = controller.state.value
        return controller.playbackReplacementGeneration == normalGeneration &&
            normalCommandGeneration == controller.playbackCommandGeneration && !current.isPlaying &&
            current.currentSong == saved.currentSong && current.queue == saved.queue &&
            current.currentQueueIndex == saved.currentQueueIndex &&
            pausedPositionMs?.let { abs(controller.currentPositionMs() - it) <= 1_000L } != false
    }

    internal suspend fun suspendForQuiz(): Boolean {
        val current = controller.state.value
        if (!allowed || current.isLoading || current.isReconnecting || current.isVideoResolving ||
            current.sleepTimerState.isActive || current.sleepTimerState.stopAfterCurrentSong
        ) {
            return false
        }
        if (enabled) {
            stop(resume = false, preserveForQuiz = true)
            if (heldNormalPlaybackForQuiz) return true
        }
        val state = controller.state.value
        if (state.isLoading || state.isReconnecting || state.isVideoResolving ||
            state.sleepTimerState.isActive || state.sleepTimerState.stopAfterCurrentSong
        ) {
            return false
        }
        if (state.isPlaying) {
            normalPlayback = state
            normalGeneration = controller.playbackReplacementGeneration
            pausedPositionMs = controller.currentPositionMs()
            heldNormalPlaybackForQuiz = true
            pendingQuizPause = true
            controller.togglePlayPause()
            normalCommandGeneration = controller.playbackCommandGeneration
            val paused =
                try {
                    withTimeoutOrNull(3_000) { controller.state.first { !it.isPlaying } } != null
                } catch (e: CancellationException) {
                    pausedPositionMs = controller.currentPositionMs()
                    throw e
                }
            pendingQuizPause = false
            pausedPositionMs = controller.currentPositionMs()
            if (!paused || !ownsPausedPlayback()) {
                heldNormalPlaybackForQuiz = false
                normalPlayback = null
                normalCommandGeneration = null
                pausedPositionMs = null
                return false
            }
        }
        return true
    }

    internal fun restoreAfterQuiz() {
        if (!heldNormalPlaybackForQuiz) return
        val saved = normalPlayback
        val current = controller.state.value
        val ownsPendingPause =
            pendingQuizPause &&
                saved != null &&
                controller.playbackReplacementGeneration == normalGeneration &&
                normalCommandGeneration == controller.playbackCommandGeneration &&
                current.currentSong == saved.currentSong &&
                current.queue == saved.queue &&
                current.currentQueueIndex == saved.currentQueueIndex
        val shouldResume = saved?.isPlaying == true && (ownsPausedPlayback() || ownsPendingPause)
        heldNormalPlaybackForQuiz = false
        pendingQuizPause = false
        normalPlayback = null
        normalCommandGeneration = null
        pausedPositionMs = null
        if (shouldResume) controller.togglePlayPause()
    }

    internal fun stop(
        resume: Boolean = true,
        preserveForQuiz: Boolean = false,
    ) {
        if (!enabled) return
        val keepForQuiz = preserveForQuiz && normalPlayback?.isPlaying == true && ownsPausedPlayback()
        val resumeNormalPlayback = !keepForQuiz && resume && normalPlayback?.isPlaying == true && ownsPausedPlayback()
        sessionId++
        enabled = false
        loading = false
        job?.cancel()
        job = null
        transitionJob?.cancel()
        transitionJob = null
        excerptJob?.cancel()
        excerptJob = null
        prepared.forEach { it.cancel() }
        prepared = emptyList()
        sessionDownloadScope?.cancel()
        sessionDownloadScope = null
        sessionSlots = null
        incoming?.close()
        incoming = null
        runCatching { player?.close() }.onFailure { failed = true }
        player = null
        library?.close()
        library = null
        activeIndex = -1
        activeVoice = 0L
        pendingVoice = 0L
        playingSong = null
        sessionSongs = emptyList()
        pendingSelection?.cancel()
        pendingSelection = null
        if (keepForQuiz) {
            heldNormalPlaybackForQuiz = true
        } else {
            heldNormalPlaybackForQuiz = false
            normalPlayback = null
            normalCommandGeneration = null
            pausedPositionMs = null
        }
        // The normal player stays loaded, preserving duplicate queue entries, radio state and shuffle order.
        if (resumeNormalPlayback) controller.togglePlayPause()
    }
}

internal interface WrappedAudioPlayer {
    suspend fun prepare(path: String)

    suspend fun prepareStream(
        url: String,
        headers: Map<String, String> = emptyMap(),
        startPositionMs: Long = 0L,
        contentLengthBytes: Long? = null,
        requireBoundedRange: Boolean = false,
        useRangeChunks: Boolean = false,
        rangeChunkSizeBytes: Long = 1_048_576L,
    ) {}

    suspend fun playAndAwaitStart() {
        play()
    }

    fun isCurrentlyPlaying(): Boolean = true

    fun currentPositionMs(): Long = 0L

    fun seekTo(positionMs: Long) {}

    fun play()

    fun setVolume(volume: Float)

    fun close()
}

internal expect fun createWrappedAudioPlayer(
    onEnded: () -> Unit,
    onFailure: () -> Unit,
    onInterrupted: () -> Unit,
    volume: Float,
): WrappedAudioPlayer
