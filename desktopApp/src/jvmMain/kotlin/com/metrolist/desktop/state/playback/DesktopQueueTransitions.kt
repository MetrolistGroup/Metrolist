package com.metrolist.desktop.state.playback

import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.model.previewThumbnailUrl
import com.metrolist.shared.playback.MusicPlayer
import com.metrolist.shared.playback.MusicQueue
import com.metrolist.shared.playback.PlaybackCrossfadeSkip
import com.metrolist.shared.playback.automix.Automix
import com.metrolist.shared.playback.automix.AutomixArtworkState
import com.metrolist.shared.playback.automix.AutomixComponentsState
import com.metrolist.shared.playback.automix.AutomixSources
import com.metrolist.shared.playback.normalizationGain
import com.metrolist.shared.playback.playbackCrossfadeGains
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** An armed splice must be in place this long before the mix starts. */
private const val AUTOMIX_ARM_LEAD_MS = 1_000L

internal class DesktopQueueTransitions(
    private val scope: CoroutineScope,
    private val player: MusicPlayer,
    private val queue: MusicQueue,
    private val video: DesktopVideoLifecycle,
    private val fetch: suspend (SongItem) -> PlaybackResource?,
    private val onSongChanged: (SongItem, PlaybackResource, String?) -> Unit,
    private val onUnconsumedEof: () -> Unit,
    private val episodeResumePosition: suspend (SongItem, Long) -> Long,
    private val allowed: () -> Boolean = { true },
    private val artworkAllowed: () -> Boolean,
) {
    private var crossfadeJob: Job? = null
    var isCrossfading = false
        private set
    private val crossfadeSkip = MutableStateFlow<PlaybackCrossfadeSkip?>(null)

    @Volatile
    private var crossfadeProgress = 0f
    private val pendingEofState = MutableStateFlow(false)
    private var pendingEof: Boolean
        get() = pendingEofState.value
        set(value) {
            pendingEofState.value = value
        }
    private var attemptedPreload: Pair<Long, Long>? = null
    private var targetKey: Long? = null
    private var targetSongId: String? = null
    private var originalSong: SongItem? = null
    private var originalInstanceId = 0L
    private var preloadJob: Job? = null
    private var preloadToken: MusicPlayer.PlaybackPreloadToken? = null
    private var preloadSong: SongItem? = null
    private var preloadResource: PlaybackResource? = null
    private var preloadInstanceId = 0L
    private var retiredPlaybackInstanceId: Long? = null

    fun retireCurrentPlayback() {
        retiredPlaybackInstanceId = player.currentPlaybackInstanceId
        pendingEof = false
    }

    private val artwork = DesktopAutomixArtwork()
    private var artworkSequence = 0L
    val automixArtwork = artwork.state

    init {
        scope.launch {
            combine(
                player.currentPosition,
                player.isPlaying,
                player.currentSong,
                queue.state,
                player.playbackSpeed,
            ) { _, _, _, _, _ ->
                if (artworkAllowed()) {
                    artwork.update(
                        playbackInstanceId = player.currentPlaybackInstanceId,
                        currentSongId = player.currentSong.value?.id,
                        queue = queue.state.value,
                        positionMs = player.currentPlaybackPositionMs(),
                        isPlaying = player.isPlaying.value,
                        playbackSpeed = player.playbackSpeed.value,
                    )
                } else {
                    artwork.clear()
                }
            }.collect {}
        }
    }

    fun clearAutomixArtwork() = artwork.clear()

    fun cancel() {
        artwork.clear()
        crossfadeJob?.cancel()
        attemptedPreload = null
        targetKey = null
        targetSongId = null
        preloadJob?.cancel()
        preloadJob = null
        preloadToken = null
        preloadSong = null
        preloadResource = null
        preloadInstanceId = 0L
        player.cancelNext()
        player.disarmAutomixSplice()
        resetCrossfade()
        pendingEof = false
    }

    fun failedOutgoingTrack(
        videoId: String?,
        instanceId: Long,
    ): SongItem? {
        val outgoing = originalSong ?: return null
        if (!isCrossfading || outgoing.id != videoId || originalInstanceId != instanceId) return null
        cancel()
        return outgoing
    }

    // Skipping during a fade finishes it quickly and keeps the incoming track playing instead of restarting it.
    fun finishCrossfadeForSkip(): Boolean {
        if (!isCrossfading || crossfadeJob?.isActive != true || !player.isPlaying.value || player.nextPlayerFailed) return false
        crossfadeSkip.compareAndSet(null, PlaybackCrossfadeSkip(crossfadeProgress, System.nanoTime() / 1_000_000L))
        return true
    }

    fun acceptsPlaybackEvent(instanceId: Long): Boolean {
        if (retiredPlaybackInstanceId != null && player.currentPlaybackInstanceId != retiredPlaybackInstanceId) {
            retiredPlaybackInstanceId = null
        }
        if (instanceId == retiredPlaybackInstanceId) return false
        return (isCrossfading && instanceId == originalInstanceId) || instanceId == player.currentPlaybackInstanceId
    }

    fun onEof(instanceId: Long): Boolean {
        if (!acceptsPlaybackEvent(instanceId)) return true
        if (!allowed() || !hasCurrentTarget()) {
            cancel()
            return false
        }
        if (isCrossfading) {
            pendingEof = true
            return true
        }
        return promotePreparedNext(instanceId)
    }

    fun promoteNext(
        startPlaying: Boolean,
        beforePromotion: () -> Unit,
    ): Boolean {
        if (isCrossfading || !allowed() || !hasCurrentTarget() || queue.peekNext()?.isPodcast == true) return false
        return promotePreparedNext(player.currentPlaybackInstanceId, startPlaying, beforePromotion)
    }

    private fun promotePreparedNext(
        instanceId: Long,
        startPlaying: Boolean? = null,
        beforePromotion: () -> Unit = {},
    ): Boolean {
        val token = preloadToken
        val song = preloadSong
        val resource = preloadResource
        if (token != null && song != null && resource != null && preloadInstanceId == instanceId) {
            if (!player.isPreloadedNextActive(token)) return false
            beforePromotion()
            crossfadeJob?.cancel()
            preloadToken = null
            preloadSong = null
            preloadResource = null
            preloadJob = null
            val previousSongId = player.currentSong.value?.id
            player.setNextVolume(100f)
            if (
                player.swapToNext(
                    token,
                    resource,
                    startPlaying = startPlaying,
                    beforeResume = {
                        queue.getNext()
                        player.setCurrentSong(song)
                    },
                )
            ) {
                targetKey = null
                targetSongId = null
                onSongChanged(song, resource, previousSongId)
                artwork.complete(
                    playbackInstanceId = player.currentPlaybackInstanceId,
                    queue = queue.state.value,
                    positionMs = player.currentPlaybackPositionMs(),
                    isPlaying = player.isPlaying.value,
                    playbackSpeed = player.playbackSpeed(),
                )
                return true
            }
            player.cancelNext()
        }
        artwork.clear()
        return false
    }

    fun queueChanged() {
        if (targetKey != null && (!allowed() || !hasCurrentTarget())) {
            val ended = pendingEof
            cancel()
            if (ended) scope.launch { onUnconsumedEof() }
        }
    }

    private fun hasCurrentTarget(): Boolean =
        targetKey != null &&
            queue.state.value.let {
                val target = it.entries.getOrNull(it.currentIndex + 1)
                target != null && target.key == targetKey && target.song.id == targetSongId
            }

    fun nearEnd(
        next: SongItem,
        gapless: Boolean,
        fadeDurationMs: Long = (Settings.shared.crossfadeDuration * 1_000f).toLong(),
    ) {
        queueChanged()
        if (!allowed()) return
        val state = queue.state.value
        val target = state.entries.getOrNull(state.currentIndex + 1)?.takeIf { it.song == next } ?: return
        val instanceId = player.currentPlaybackInstanceId
        val attempt = instanceId to target.key
        if (attemptedPreload == attempt) return
        attemptedPreload = attempt
        targetKey = target.key
        targetSongId = target.song.id
        val videoId = player.currentPlaybackResource.value?.videoId ?: player.currentSong.value?.id
        preloadInstanceId = instanceId
        preloadJob =
            scope.launch {
                val resource = withContext(Dispatchers.IO) { fetch(next) } ?: return@launch
                if (!allowed() || !hasCurrentTarget() || player.currentPlaybackInstanceId != instanceId) return@launch
                if (next.isPodcast && episodeResumePosition(next, resource.durationSeconds?.times(1000L) ?: 0L) > 0L) return@launch
                val context = currentCoroutineContext()
                val startPositionMs = if (!gapless && !next.isPodcast) armAutomix(next, resource, instanceId) else 0L
                val token =
                    withContext(Dispatchers.IO) {
                        player.prepareNextTrack(
                            resource,
                            instanceId,
                            videoId,
                            startPaused = true,
                            shouldCommit = { context.isActive },
                            song = next,
                            startPositionMs = startPositionMs,
                        )
                    } ?: run {
                        artwork.clear()
                        player.disarmAutomixSplice()
                        return@launch
                    }
                if (!allowed() || !hasCurrentTarget() || player.currentPlaybackInstanceId != instanceId) {
                    artwork.clear()
                    player.disarmAutomixSplice()
                    player.cancelNext()
                    return@launch
                }
                preloadSong = next
                preloadResource = resource
                preloadToken = token
                if (!gapless && Settings.shared.crossfadeEnabled && fadeDurationMs > 0L) {
                    crossfadeJob = launch { crossfade(next, resource, token, fadeDurationMs) }
                }
            }
    }

    private suspend fun crossfade(
        next: SongItem,
        resource: PlaybackResource,
        token: MusicPlayer.PlaybackPreloadToken,
        fadeDurationMs: Long,
    ) {
        artwork.clear()
        player.setCrossfadeSampling(fadeDurationMs)
        // A new fade waits for the previous outgoing tail so it is not cut off.
        combine(
            player.currentPosition,
            player.duration,
            player.playbackSpeed,
            player.isPlaying,
            player.fadingOutSongId,
        ) { position, duration, speed, playing, fadingOutSongId ->
            playing && fadingOutSongId == null && desktopRemainingOutputMs(position, duration, speed) <= fadeDurationMs
        }.first { it }
        if (!allowed() || !hasCurrentTarget() || preloadToken != token || !player.isPreloadedNextActive(token)) {
            player.setCrossfadeSampling(null)
            return
        }
        originalSong = player.currentSong.value
        originalInstanceId = player.currentPlaybackInstanceId
        crossfadeSkip.value = null
        crossfadeProgress = 0f
        isCrossfading = true
        player.isCrossfading = true
        video.stopVideo()
        player.setNextVolume(0f)
        if (!player.startNextPlayback(token)) {
            abortCrossfade()
            return
        }
        // The incoming song becomes current as soon as it starts; the outgoing player then fades out on its own clock.
        // Podcast SponsorBlock skips seek the current episode, which would cut the fade short, so a fade from or into an
        // episode keeps the swap at the fade's end.
        if (!pendingEof && crossfadeSkip.value == null && originalSong?.isPodcast != true && !next.isPodcast &&
            player.swapToNext(
                token,
                resource,
                initialTransitionGain = 0f,
                // A natural end clears the playback intent before the end-of-file handler runs.
                startPlaying = player.wantsPlayback || player.currentPlaybackReachedEnd,
                fadeOutDurationMs = fadeDurationMs,
                beforeResume = {
                    queue.getNext()
                    player.setCurrentSong(next)
                },
            )
        ) {
            preloadToken = null
            preloadSong = null
            preloadResource = null
            targetKey = null
            targetSongId = null
            onSongChanged(next, resource, originalSong?.id)
            player.setNextVolume(0f)
            player.setCrossfadeSampling(null)
            isCrossfading = false
            player.isCrossfading = false
            originalSong = null
            originalInstanceId = 0L
            crossfadeJob = null
            return
        }
        val startPosition = player.currentPosition.value
        val clock = DesktopCrossfadeClock(startPosition, fadeDurationMs)
        var progress = 0f
        while (progress < 1f) {
            if (!allowed() || !hasCurrentTarget() || !player.isPreloadedNextActive(token) || player.nextPlayerFailed) {
                abortCrossfade()
                return
            }
            val sampledPosition = player.currentPosition.value
            val sampledPlaying = player.isPlaying.value
            progress = maxOf(progress, clock.sample(sampledPosition, player.playbackSpeed.value, sampledPlaying, pendingEof))
            crossfadeSkip.value?.let { progress = maxOf(progress, it.progress(System.nanoTime() / 1_000_000L, sampledPlaying)) }
            crossfadeProgress = progress
            if (sampledPlaying || pendingEof) {
                val (outgoingGain, incomingGain) = playbackCrossfadeGains(progress)
                player.setTransitionVolume(outgoingGain * 100f)
                player.setNextVolume(incomingGain * 100f)
            }
            if (progress < 1f && crossfadeSkip.value != null) {
                // A skip ramps on wall-clock frames, so it finishes even if the outgoing clock stalls.
                delay(16L)
            } else if (progress < 1f) {
                combine(
                    player.currentPosition,
                    player.isPlaying,
                    player.playbackStateChanges,
                    pendingEofState,
                    crossfadeSkip,
                ) { position, playing, _, eof, skip ->
                    position != sampledPosition || playing != sampledPlaying || eof || skip != null || player.nextPlayerFailed
                }.first { it }
            }
        }
        // Gains apply when PCM is queued, so keep the muted outgoing player until its queued audio has played; pauses hold the wait.
        var drainMs = player.queuedOutputMs().coerceAtMost(1_000L)
        var drainTickMs = System.nanoTime() / 1_000_000L
        while (drainMs > 0 && !pendingEof) {
            delay(16L)
            val nowMs = System.nanoTime() / 1_000_000L
            if (player.isPlaying.value) drainMs -= nowMs - drainTickMs
            drainTickMs = nowMs
        }
        if (!allowed() || !hasCurrentTarget() || !player.isPreloadedNextActive(token) || player.nextPlayerFailed) {
            abortCrossfade()
            return
        }
        val promoted =
            player.swapToNext(
                token,
                resource,
                startPlaying = pendingEof || player.wantsPlayback,
                beforeResume = {
                    queue.getNext()
                    player.setCurrentSong(next)
                },
            )
        if (!promoted) {
            abortCrossfade()
            return
        }
        preloadToken = null
        preloadSong = null
        preloadResource = null
        targetKey = null
        targetSongId = null
        onSongChanged(next, resource, originalSong?.id)
        player.setTransitionVolume(100f)
        player.setNextVolume(0f)
        player.setCrossfadeSampling(null)
        crossfadeSkip.value = null
        isCrossfading = false
        player.isCrossfading = false
        originalSong = null
        originalInstanceId = 0L
        pendingEof = false
    }

    /**
     * Renders an Automix transition into the current track's outro and returns where the next track
     * resumes after it; 0 keeps the normal gapless change (Automix off or not installed, no local
     * audio, a pair BeatWeave declines, or a render that finished too late).
     */
    private suspend fun armAutomix(
        next: SongItem,
        nextResource: PlaybackResource,
        instanceId: Long,
    ): Long {
        if (!Settings.shared.automixEnabled || !Automix.isSupported) return 0L
        if (Automix.componentsState.value != AutomixComponentsState.READY) {
            Automix.installComponents()
            return 0L
        }
        val current = player.currentPlaybackResource.value ?: return 0L
        val outgoing = player.currentSong.value
        val outgoingFile = AutomixSources.file(current) ?: return 0L
        val incomingFile = AutomixSources.file(nextResource) ?: return 0L
        val transition =
            try {
                withContext(Dispatchers.Default) {
                    val job = coroutineContext.job
                    Automix.prepareTransition(
                        outgoingId = current.videoId,
                        outgoingFile = outgoingFile,
                        incomingId = nextResource.videoId,
                        incomingFile = incomingFile,
                        incomingGain = nextResource.normalizationGain() / current.normalizationGain(),
                        isCancelled = { !job.isActive },
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
        // While this song plays, prepare its own outro so its transition only waits for the next song's intro.
        scope.launch(Dispatchers.Default) {
            val job = coroutineContext.job
            Automix.prepareTail(nextResource.videoId, incomingFile, isCancelled = { !job.isActive })
        }
        if (transition == null) return 0L
        // Splicing after the mix has started would jump into the middle of it.
        if (player.currentPosition.value >= transition.fadeStartMs - AUTOMIX_ARM_LEAD_MS) return 0L
        if (!player.armAutomixSplice(instanceId, transition)) return 0L
        withContext(Dispatchers.Main) {
            if (artworkAllowed() && preloadInstanceId == instanceId && player.currentPlaybackInstanceId == instanceId &&
                outgoing != null && player.currentSong.value?.id == outgoing.id
            ) {
                artwork.arm(
                    artwork =
                        AutomixArtworkState(
                            transitionId = "$instanceId:${++artworkSequence}",
                            outgoingSongId = outgoing.id,
                            incomingSongId = next.id,
                            outgoingArtworkUrl = outgoing.previewThumbnailUrl,
                            incomingArtworkUrl = next.previewThumbnailUrl,
                            positionMs = player.currentPlaybackPositionMs(),
                            startMs = transition.fadeStartMs,
                            endMs = transition.fadeEndMs,
                            isPlaying = player.isPlaying.value,
                            playbackSpeed = player.playbackSpeed(),
                        ),
                    playbackInstanceId = instanceId,
                    queue = queue.state.value,
                )
            }
        }
        return transition.nextStartMs
    }

    private fun resetCrossfade() {
        crossfadeSkip.value = null
        isCrossfading = false
        player.isCrossfading = false
        player.setCrossfadeSampling(null)
        crossfadeJob = null
        originalSong?.let { player.setCurrentSong(it) }
        originalSong = null
        originalInstanceId = 0L
        video.updateVideoAudioRouting()
    }

    private fun abortCrossfade() {
        preloadToken = null
        preloadSong = null
        preloadResource = null
        player.cancelNext()
        resetCrossfade()
        if (pendingEof) {
            pendingEof = false
            scope.launch { onUnconsumedEof() }
        }
    }
}

internal fun desktopRemainingOutputMs(
    positionMs: Long,
    durationMs: Long,
    speed: Float,
): Long = ((durationMs - positionMs).coerceAtLeast(0L) / speed).toLong()

internal class DesktopCrossfadeClock(
    private var lastPositionMs: Long,
    private val durationMs: Long,
) {
    private var elapsedMs = 0.0

    fun sample(
        positionMs: Long,
        speed: Float,
        playing: Boolean,
        ended: Boolean,
    ): Float {
        if (playing) elapsedMs += (positionMs - lastPositionMs).coerceAtLeast(0L) / speed.toDouble()
        lastPositionMs = positionMs
        return if (ended) 1f else (elapsedMs / durationMs).toFloat().coerceIn(0f, 1f)
    }
}
