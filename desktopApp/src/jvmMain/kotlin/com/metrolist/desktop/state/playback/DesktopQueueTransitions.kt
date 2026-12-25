package com.metrolist.desktop.state.playback

import androidx.compose.runtime.snapshotFlow
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.model.previewThumbnailUrl
import com.metrolist.shared.playback.MixingPair
import com.metrolist.shared.playback.MixingTransitionChanges
import com.metrolist.shared.playback.MusicPlayer
import com.metrolist.shared.playback.MusicQueue
import com.metrolist.shared.playback.PlaybackCrossfadeSkip
import com.metrolist.shared.playback.automix.AUTOMIX_REPLACE_LEAD_MS
import com.metrolist.shared.playback.automix.Automix
import com.metrolist.shared.playback.automix.AutomixArtworkState
import com.metrolist.shared.playback.automix.AutomixArtworkTracker
import com.metrolist.shared.playback.automix.AutomixSources
import com.metrolist.shared.playback.automix.AutomixTransition
import com.metrolist.shared.playback.normalizationGain
import com.metrolist.shared.playback.playbackCrossfadeGains
import com.metrolist.shared.settings.MixedPlaylists
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.withIndex
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class DesktopQueueTransitions(
    private val scope: CoroutineScope,
    private val player: MusicPlayer,
    private val queue: MusicQueue,
    private val video: DesktopVideoLifecycle,
    private val fetch: suspend (SongItem) -> PlaybackResource?,
    private val onSongChanged: (SongItem, PlaybackResource, String?) -> Unit,
    private val onUnconsumedEof: () -> Unit,
    private val episodeResumePosition: suspend (SongItem, Long) -> Long,
    private val mixingOriginFor: (SongItem) -> String?,
    private val allowed: () -> Boolean = { true },
    /** A mixed playlist's saved transition and stored analyses for a pair. */
    private val mixingPair: suspend (fromSongId: String, toSongId: String) -> MixingPair? = { _, _ -> null },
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
    private var attemptedPreload: Triple<Long, Long, String?>? = null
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
    private val artwork = AutomixArtworkTracker()
    val automixArtwork: StateFlow<AutomixArtworkState?> = artwork.state
    private var armedAutomix: AutomixTransition? = null
    private var armedMixStale = false

    /** The transition being rendered while the plain preload stands by. */
    private var mixJob: Job? = null

    /** An attempt whose blend went wrong mid-swap, so preparing it again keeps to the plain preload. */
    private var plainOnlyAttempt: Any? = null

    /** The next song is loaded and, when it has one, its transition armed. */
    val isPrepared: Boolean get() = preloadToken != null && mixJob?.isActive != true

    init {
        scope.launch {
            combine(
                player.currentPosition,
                player.currentSong,
                player.isPlaying,
                player.playbackSpeed,
                queue.state,
            ) { _, _, _, _, _ -> }.collect {
                if (armedAutomix != null && preloadToken?.let(player::isPreloadedNextActive) == false) artwork.disarm()
                updateAutomixArtwork()
            }
        }
    }

    fun retireCurrentPlayback() {
        retiredPlaybackInstanceId = player.currentPlaybackInstanceId
        pendingEof = false
    }

    fun cancel() {
        if (armedAutomix != null) Logger.d("Automix", "Disarmed: the queue or playback changed")
        crossfadeJob?.cancel()
        attemptedPreload = null
        targetKey = null
        targetSongId = null
        preloadJob?.cancel()
        preloadJob = null
        mixJob = null
        preloadToken = null
        preloadSong = null
        preloadResource = null
        preloadInstanceId = 0L
        armedAutomix = null
        artwork.disarm()
        player.cancelNext()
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
        if (attemptedPreload?.third != null) queueChanged()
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
        // Before the mix starts, a skip plays the next song from its beginning rather than where the mix leaves it.
        if (armedAutomix?.let { player.currentPosition.value < it.fadeStartMs } == true) return false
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
            // Stop observing the old pair, including any render still in flight.
            preloadJob?.cancel()
            preloadJob = null
            mixJob = null
            val previousSongId = player.currentSong.value?.id
            // Sample the outgoing song's last moment before the swap replaces it.
            updateAutomixArtwork()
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
                if (armedAutomix != null) Logger.d("Automix", "Handed over to ${song.id}")
                armedAutomix = null
                artwork.complete(
                    playbackInstanceId = player.currentPlaybackInstanceId,
                    queue = queue.state.value,
                    positionMs = player.currentPosition.value,
                    isPlaying = player.isPlaying.value,
                    playbackSpeed = player.playbackSpeed.value,
                )
                onSongChanged(song, resource, previousSongId)
                return true
            }
            artwork.disarm()
            player.cancelNext()
        }
        return false
    }

    /** The splice uses the song's own clock. A seek before its start can keep it and its preload. */
    fun keepMixForSeek(positionMs: Long): Boolean =
        mixJob != null && hasCurrentTarget() && matchesMixingOrigin() &&
            armedAutomix?.let { !armedMixStale && positionMs < it.fadeStartMs } != false

    fun resumeMixHandoff() {
        preloadToken?.let(player::allowContinuousTransition)
    }

    private fun matchesMixingOrigin(): Boolean = attemptedPreload?.third == queue.peekNext()?.let(mixingOriginFor)

    fun queueChanged() {
        if (targetKey == null) return
        if (allowed() && hasCurrentTarget()) {
            // Shuffle or playlist membership can change even when the next occurrence stays put.
            if (isCrossfading || matchesMixingOrigin()) return
            if (!player.releaseOutputHandoff(preserveStartedMix = !ListenTogetherState.listenTogetherManager.isInRoom.value)) return
        }
        val ended = pendingEof
        cancel()
        if (ended) scope.launch { onUnconsumedEof() }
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
        mixingOrigin: String? = null,
    ) {
        queueChanged()
        if (!allowed()) return
        val state = queue.state.value
        val target = state.entries.getOrNull(state.currentIndex + 1)?.takeIf { it.song == next } ?: return
        val instanceId = player.currentPlaybackInstanceId
        val attempt = Triple(instanceId, target.key, mixingOrigin)
        if (attemptedPreload == attempt || mixingOrigin != mixingOriginFor(next)) return
        if (preloadJob != null) {
            if (isCrossfading || !player.releaseOutputHandoff(preserveStartedMix = true)) return
            cancel()
        }
        attemptedPreload = attempt
        targetKey = target.key
        targetSongId = target.song.id
        val videoId = player.currentPlaybackResource.value?.videoId ?: player.currentSong.value?.id
        val crossfades = mixingOrigin == null && !gapless && Settings.shared.crossfadeEnabled && fadeDurationMs > 0L
        preloadInstanceId = instanceId
        preloadJob =
            scope.launch {
                val resource = withContext(Dispatchers.IO) { fetch(next) } ?: return@launch
                if (!allowed() || !hasCurrentTarget() || player.currentPlaybackInstanceId != instanceId) return@launch
                if (next.isPodcast && episodeResumePosition(next, resource.durationSeconds?.times(1000L) ?: 0L) > 0L) return@launch

                suspend fun prepare(startPositionMs: Long): MusicPlayer.PlaybackPreloadToken? =
                    withContext(Dispatchers.IO) {
                        val context = currentCoroutineContext()
                        player.prepareNextTrack(
                            resource,
                            instanceId,
                            videoId,
                            startPaused = true,
                            shouldCommit = { context.isActive },
                            song = next,
                            continuous = !crossfades,
                            startPositionMs = startPositionMs,
                        )
                    }

                val token = prepare(0L) ?: return@launch
                if (!allowed() || !hasCurrentTarget() || player.currentPlaybackInstanceId != instanceId) {
                    player.cancelNext()
                    return@launch
                }
                preloadSong = next
                preloadResource = resource
                preloadToken = token
                if (crossfades) {
                    crossfadeJob = launch { crossfade(next, resource, token, fadeDurationMs) }
                } else {
                    player.allowContinuousTransition(token)
                }
                if (mixingOrigin == null) return@launch
                val from = queue.currentItem() ?: return@launch
                val edits = MixingTransitionChanges.forPair(mixingOrigin, from.id, next.id, includeCurrent = attempt != plainOnlyAttempt)
                val current = player.currentPlaybackResource.value ?: return@launch
                val ratios = snapshotFlow { resource.normalizationGain() / current.normalizationGain() }
                var armedRequest: Pair<Int, Float>? = null
                edits.withIndex().combine(ratios) { edit, ratio -> edit.index to ratio }.collect { request ->
                    mixJob?.cancel()
                    val ratio = request.second
                    val armed = armedAutomix
                    val gainChange = armedRequest?.first == request.first
                    // Already written audio can finish, but a rewind must use the latest edit and gain.
                    armedMixStale = armed != null && armedRequest != request
                    if (armed != null && gainChange &&
                        (!armedMixStale || player.currentPlaybackPositionMs() >= armed.fadeStartMs - AUTOMIX_REPLACE_LEAD_MS)
                    ) {
                        return@collect
                    }
                    mixJob =
                        launch mix@{
                            try {
                                // Keep a usable splice until a replacement for the new gain is ready.
                                if ((armed != null && !gainChange) || preloadToken == null) {
                                    if (!player.releaseOutputHandoff(preserveStartedMix = true)) return@mix
                                    armedAutomix = null
                                    artwork.disarm()
                                    preloadToken = null
                                    preloadToken = prepare(0L)?.also { player.allowContinuousTransition(it) } ?: return@mix
                                }
                                MixingAnalysis.awaitPair(mixingOrigin, from, next)
                                if (!MixedPlaylists.isMixed(mixingOrigin)) return@mix
                                val transition = prepareAutomix(resource, next, instanceId, ratio) ?: return@mix
                                val deadline = minOf(armedAutomix?.fadeStartMs ?: Long.MAX_VALUE, transition.fadeStartMs)
                                if (player.currentPlaybackPositionMs() >= deadline - AUTOMIX_REPLACE_LEAD_MS ||
                                    !player.releaseOutputHandoff(preserveStartedMix = true)
                                ) {
                                    return@mix
                                }
                                armedAutomix = null
                                artwork.disarm()
                                preloadToken = null
                                var mixToken = prepare(transition.nextStartMs)
                                if (mixToken != null && allowed() && hasCurrentTarget() && mixingOriginFor(next) == mixingOrigin &&
                                    player.armAutomixSplice(mixToken, transition, ratio)
                                ) {
                                    armedAutomix = transition
                                    armedRequest = request
                                    armedMixStale = false
                                    armAutomixArtwork(transition, next, instanceId, mixingOrigin)
                                    Logger.d("Automix", "Armed $videoId -> ${next.id}, blend at ${transition.fadeStartMs}")
                                } else {
                                    mixToken = prepare(0L)
                                }
                                preloadToken = mixToken
                                mixToken?.let(player::allowContinuousTransition)
                            } finally {
                                // Failed with nothing preloaded: let the next near-end call prepare the plain preload again.
                                if (isActive && preloadToken == null && attemptedPreload == attempt) {
                                    plainOnlyAttempt = attempt
                                    attemptedPreload = null
                                    preloadJob?.cancel()
                                }
                            }
                        }
                }
            }
    }

    /**
     * Renders a mixed playlist's transition into the current track's outro. Null keeps the normal gapless change:
     * components not installed, no local audio, or a render that finished too late.
     */
    private suspend fun prepareAutomix(
        nextResource: PlaybackResource,
        next: SongItem,
        instanceId: Long,
        incomingGain: Float,
    ): AutomixTransition? {
        fun skip(reason: String): AutomixTransition? {
            Logger.d("Mix", "Skipped ${next.id}: $reason")
            return null
        }

        fun isCurrent() = allowed() && hasCurrentTarget() && player.currentPlaybackInstanceId == instanceId
        val current = player.currentPlaybackResource.value ?: return skip("nothing playing")
        if (current.hasVideo || current.isLive || nextResource.hasVideo || nextResource.isLive) return skip("video or live playback")
        if (!Automix.isSupported) return skip("unsupported device")
        // The queue keeps the playlist's own song; playback may have swapped it for an audio counterpart with another id.
        val playlistSong = queue.currentItem() ?: player.currentSong.value
        val pair = playlistSong?.let { mixingPair(it.id, next.id) }
        if (pair?.spec?.preset?.isNone == true) return skip("no transition set for this pair")
        val outgoingFile = AutomixSources.file(current) ?: return skip("no local audio for current song")
        val incomingFile = AutomixSources.file(nextResource) ?: return skip("no local audio for next song")
        if (!isCurrent()) return skip("queue changed")
        return Automix.renderForQueue(
            current = current,
            outgoingFile = outgoingFile,
            next = nextResource,
            incomingFile = incomingFile,
            pair = pair,
            playbackPosition = player.currentPosition,
            positionMs = { player.currentPosition.value },
            isCurrent = ::isCurrent,
            outputSampleRate = player.outputSampleRate ?: return skip("no active output"),
            incomingGain = incomingGain,
        )
    }

    private fun armAutomixArtwork(
        transition: AutomixTransition,
        next: SongItem,
        instanceId: Long,
        mixingOrigin: String,
    ) {
        val current = player.currentSong.value ?: return
        val state = queue.state.value
        val outgoing = state.entries.getOrNull(state.currentIndex) ?: return
        val incoming = state.entries.getOrNull(state.currentIndex + 1) ?: return
        artwork.arm(
            AutomixArtworkState(
                mixingOrigin = mixingOrigin,
                transitionId = "$instanceId:${incoming.key}:${next.id}",
                outgoingSongId = current.id,
                incomingSong = next,
                outgoingArtworkUrl = current.previewThumbnailUrl,
                outgoingDurationMs = player.duration.value,
                incomingDurationMs = player.nextPlaybackDurationMs.takeIf { it > 0L } ?: next.duration?.times(1_000L) ?: 0L,
                timeline = transition.timeline,
                positionMs = player.currentPosition.value,
                startMs = transition.fadeStartMs,
                endMs = transition.fadeEndMs,
                isPlaying = player.isPlaying.value,
                playbackSpeed = player.playbackSpeed.value,
            ),
            instanceId,
            state,
            outgoingQueueSongId = outgoing.song.id,
            incomingQueueSongId = incoming.song.id,
        )
    }

    private fun updateAutomixArtwork() =
        artwork.update(
            playbackInstanceId = player.currentPlaybackInstanceId,
            currentSongId = player.currentSong.value?.id,
            queue = queue.state.value,
            positionMs = player.currentPosition.value,
            isPlaying = player.isPlaying.value,
            playbackSpeed = player.playbackSpeed.value,
        )

    private suspend fun crossfade(
        next: SongItem,
        resource: PlaybackResource,
        token: MusicPlayer.PlaybackPreloadToken,
        fadeDurationMs: Long,
    ) {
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
