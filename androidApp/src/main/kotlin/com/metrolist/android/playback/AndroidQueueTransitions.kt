package com.metrolist.android.playback

import android.os.SystemClock
import androidx.compose.runtime.snapshotFlow
import androidx.media3.common.Player
import com.metrolist.android.deviceconnect.AndroidDeviceConnect
import com.metrolist.android.listentogether.AndroidListenTogetherManager
import com.metrolist.innertubex.extraction.strategy.PlaybackClientCatalog
import com.metrolist.shared.api.musicvideo.MusicVideoResolver
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.canSwitchToAudioTrack
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.model.isVideoSong
import com.metrolist.shared.model.previewThumbnailUrl
import com.metrolist.shared.playback.MixingPair
import com.metrolist.shared.playback.MixingTransitionChanges
import com.metrolist.shared.playback.PLAYBACK_FORWARD_PRE_CACHE_COUNT
import com.metrolist.shared.playback.PLAYBACK_PRE_CACHE_DELAY_MS
import com.metrolist.shared.playback.PlaybackCrossfadeController
import com.metrolist.shared.playback.PlaybackCrossfadeSkip
import com.metrolist.shared.playback.SleepTimerController
import com.metrolist.shared.playback.audioQualityOf
import com.metrolist.shared.playback.automix.AUTOMIX_ARM_LEAD_MS
import com.metrolist.shared.playback.automix.Automix
import com.metrolist.shared.playback.automix.AutomixArtworkState
import com.metrolist.shared.playback.automix.AutomixArtworkTracker
import com.metrolist.shared.playback.automix.AutomixTransition
import com.metrolist.shared.playback.ffmpeg.DirectPlaybackCache
import com.metrolist.shared.playback.isMixingTransition
import com.metrolist.shared.playback.normalizationGain
import com.metrolist.shared.playback.playbackCrossfadeDurationMs
import com.metrolist.shared.playback.playbackCrossfadeGains
import com.metrolist.shared.playback.playbackCrossfadeProgress
import com.metrolist.shared.playback.songsShareAlbum
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.MixedPlaylists
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

// The coordinator and ExoPlayer must agree on when to use the playlist path instead of ordinary crossfade.
internal fun AndroidPlaybackPlayer.isMixingPair(
    outgoing: SongItem?,
    incoming: SongItem,
): Boolean =
    Automix.isSupported && isMixingTransition(mixingOrigin, isShuffleEnabled, outgoing, incoming) &&
        !AndroidListenTogetherManager.playbackRequired.value && AndroidListenTogetherManager.currentManager?.isInRoom?.value != true

/** Whether [song] can be one side of a blend. */
internal fun AndroidPlaybackPlayer.isMixing(song: SongItem): Boolean = isMixingPair(song, song)

internal class AndroidQueueTransitions(
    private val player: AndroidPlaybackPlayer,
    private val scope: CoroutineScope,
    private val audioCacheManager: AudioCacheManager,
    private val musicVideoResolver: MusicVideoResolver,
    private val queue: AndroidQueueCoordinator,
    private val isCasting: () -> Boolean,
    private val fetchPlaybackResource: suspend (SongItem, Boolean, Boolean) -> PlaybackResource?,
    private val onPreloadFailure: suspend (PlaybackResource, SongItem, Boolean, Throwable) -> Unit,
    private val onAdvance: suspend () -> Unit,
    /** A mixed playlist's saved transition and stored analyses for a pair. */
    private val mixingPair: suspend (
        playlistId: String,
        from: SongItem,
        to: SongItem,
    ) -> MixingPair? = { _, _, _ -> null },
    private val episodeResumePosition: suspend (SongItem, Long) -> Long,
) {
    companion object {
        private const val TAG = "MusicService"
        private const val NEXT_RENDER_WAIT_TIMEOUT_MS = 5_000L
        private const val AUTOMIX_TAG = "Automix"
        private const val NEXT_TRACK_PRELOAD_MAX_ATTEMPTS = 3
        private const val NEXT_TRACK_PRELOAD_RETRY_DELAY_MS = 5_000L
    }

    private data class ForwardPreCacheKey(
        val sessionId: Long,
        val instanceId: Long,
        val upcomingIds: List<String>,
        val cacheSize: Int,
        val clientMode: String,
        val audioQuality: String,
    )

    private data class ForwardPreCacheSettings(
        val cacheSize: Int,
        val clientMode: String,
        val audioQuality: String,
    )

    private var nextTrackPreloadJob: Job? = null
    private var nextTrackPreloadToken: AndroidPlaybackPlayer.PlaybackPreloadToken? = null
    private val nextTrackPreloadResourceState = MutableStateFlow<PlaybackResource?>(null)
    private var nextTrackPreloadResource: PlaybackResource?
        get() = nextTrackPreloadResourceState.value
        set(value) {
            nextTrackPreloadResourceState.value = value
        }
    private var nextTrackPreloadSong: SongItem? = null
    private var nextTrackPreloadSourceSong: SongItem? = null
    private var nextTrackPreloadExpectedInstanceId = 0L
    private var nextTrackPreloadAudioQuality: String? = null
    private var nextTrackPreloadAttempt: NextTrackPreloadAttempt? = null

    /** An attempt whose blend went wrong mid-swap, so preparing it again keeps to the plain preload. */
    private var plainOnlyAttempt: NextTrackPreloadAttempt? = null
    private var lostPreload: NextTrackPreloadAttempt? = null
    private var lostPreloadCount = 0
    private val nextTrackPreloadInvalidation = MutableStateFlow(0L)
    private var crossfadeJob: Job? = null
    var isCrossfading = false
        private set
    private val crossfadeCompletionGuard = CrossfadeCompletionGuard()
    private val crossfadeController = PlaybackCrossfadeController<SongItem>()
    private var crossfadeFramesActive = false
    private var crossfadeSkip: PlaybackCrossfadeSkip? = null
    val crossfadeState: StateFlow<AndroidCrossfadeState?> = crossfadeController.state
    private val automixArtwork = AutomixArtworkTracker()
    val automixArtworkState: StateFlow<AutomixArtworkState?> = automixArtwork.state
    private var armedAutomix: ArmedAutomix? = null

    val unclippedDurationMs: Long get() = armedAutomix?.originalDurationMs ?: player.duration.value
    val hasStartedMix: Boolean
        get() =
            armedAutomix?.let {
                player.isPreloadedPlaybackActive(it.token) && player.getRealtimePositionMs() >= it.transition.fadeStartMs
            } == true

    private val queuePreCacheScheduler = QueuePreCacheScheduler(scope)
    private val deferredSabrCacheSongs = linkedMapOf<String, SongItem>()
    private val pendingAutomaticCacheSongs = linkedMapOf<String, SongItem>()
    private val cacheRetryPolicy = CacheRetryPolicy(SystemClock::elapsedRealtime)
    private var cacheQueueSessionId: Long? = null
    private var preCacheJob: Job? = null

    fun observe(sleepTimer: SleepTimerController) {
        player.consumePreloadedNext = {
            // Before the mix starts, a skip plays the next song from its beginning rather than where the mix leaves it.
            val automix = armedAutomix
            if (automix != null && player.getRealtimePositionMs() < automix.transition.fadeStartMs) {
                false
            } else {
                consumePreloadedNext(player.currentPlaybackInstanceId)
            }
        }
        player.skipDuringCrossfade = ::finishCrossfadeForSkip

        scope.launch {
            nextTrackPreloadTriggers(
                playbackPosition = player.currentPosition,
                currentMediaItemIndex = player.currentMediaItemIndex,
                songQueue = player.songQueue,
                repeatMode = queue.repeatMode,
                invalidation = nextTrackPreloadInvalidation,
                currentPlaybackInstanceId = { player.currentPlaybackInstanceId },
                hasMore = { queue.playlistPage?.hasMore == true },
                stopAfterCurrentSong = { sleepTimer.isStopAfterCurrentSong },
                isPreloadedTargetActive = { instanceId, nextVideoId ->
                    val token = nextTrackPreloadToken
                    token != null && token.queueSongId == nextVideoId &&
                        nextTrackPreloadExpectedInstanceId == instanceId &&
                        player.isPreloadedPlaybackActive(token)
                },
            ).collectLatest { trigger ->
                val attempt = nextTrackPreloadAttempt
                if (!isCrossfading && attempt != null &&
                    (attempt.currentPlaybackInstanceId != trigger.currentPlaybackInstanceId || attempt.nextVideoId != trigger.nextVideoId)
                ) {
                    cancelNextTrackPreload()
                } else if (trigger.shouldPreload && trigger.nextVideoId != null) {
                    if (!trigger.hasValidPreload) {
                        while (isCrossfading) delay(CROSSFADE_UPDATE_INTERVAL_MS.milliseconds)
                        // A lost blend is prepared again. A lost plain preload gets a bounded number of retries.
                        nextTrackPreloadToken?.let { token ->
                            if (player.isPreloadedPlaybackActive(token)) return@collectLatest
                            val lostMix = armedAutomix != null
                            cancelNextTrackPreload(resetAttempt = lostMix, reason = "the preload was lost")
                            if (!lostMix && allowLostPreloadRetry(trigger)) delay(NEXT_TRACK_PRELOAD_RETRY_DELAY_MS.milliseconds)
                        }
                        delay(NEXT_TRACK_PRELOAD_SETTLE_DELAY_MS.milliseconds)
                        scheduleNextTrackPreload(trigger)
                    }
                } else if (nextTrackPreloadToken != null || nextTrackPreloadJob?.isActive == true) {
                    // A restart of the same song can make a late blend playable again.
                    val keepMix =
                        nextTrackPreloadSourceSong?.let { isMixing(player.currentSong.value, it) } == true &&
                            (trigger.hasValidPreload || nextTrackPreloadJob?.isActive == true) &&
                            shouldPreloadNextTrack(
                                Long.MAX_VALUE,
                                trigger.nextVideoId,
                                queue.repeatMode.value,
                                sleepTimer.isStopAfterCurrentSong,
                            )
                    if (!keepMix) cancelNextTrackPreload()
                }
            }
        }

        scope.launch {
            combine(
                player.currentPosition,
                player.currentSong,
                player.isPlaying,
                player.playbackSpeed,
                player.queueState,
            ) { _, _, _, _, _ -> }.collect { updateAutomixArtwork(player.currentPlaybackInstanceId) }
        }

        scope.launch {
            combine(
                player.currentPosition,
                player.duration,
                player.isPlaying,
            ) { position, duration, isPlaying ->
                Triple(position, duration, isPlaying)
            }.collect { (position, duration, isPlaying) ->
                armedAutomix?.let { automix ->
                    val transition = automix.transition
                    if (!player.isPreloadedPlaybackActive(automix.token)) {
                        cancelNextTrackPreload(reason = "the player dropped the splice")
                    } else if (position >= transition.fadeStartMs) {
                        if (crossfadeController.state.value == null) {
                            crossfadeController.start(automix.nextSong, player.currentSong.value)
                        }
                        crossfadeController.update(playbackCrossfadeProgress(transition.fadeStartMs, transition.fadeEndMs, position))
                    } else {
                        crossfadeController.cancel()
                    }
                    return@collect
                }
                val songs = player.songQueue.value
                val next =
                    nextQueuedIndex(
                        songs.size,
                        player.currentMediaItemIndex.value,
                        queue.repeatMode.value,
                        queue.playlistPage?.hasMore == true,
                    )?.let(songs::getOrNull)
                        ?: return@collect
                val current = player.currentSong.value
                val isGapless =
                    Settings.shared.crossfadeGapless && songsShareAlbum(current, next)
                val crossfadeDurationMs =
                    playbackCrossfadeDurationMs(
                        enabled = Settings.shared.crossfadeEnabled,
                        preserveSameAlbumGapless = Settings.shared.crossfadeGapless,
                        sameAlbum = isGapless,
                        configuredDurationMs = (Settings.shared.crossfadeDuration * 1_000f).toLong().coerceAtLeast(1_000L),
                        outgoingDurationMs = duration,
                        incomingDurationMs = next.duration?.takeIf { it > 0L }?.times(1_000L) ?: duration,
                    )
                if (
                    shouldStartAndroidCrossfade(
                        playbackPositionMs = position,
                        durationMs = duration,
                        crossfadeDurationMs = crossfadeDurationMs,
                        isPlaying = isPlaying,
                        crossfadeEnabled = Settings.shared.crossfadeEnabled && !isMixing(current, next),
                        // A new fade waits for the previous outgoing tail so it is not cut off.
                        isCrossfading = isCrossfading || player.fadingOutSongId.value != null,
                        repeatMode = queue.repeatMode.value,
                        isGapless = isGapless,
                        stopAfterCurrentSong = sleepTimer.isStopAfterCurrentSong,
                    )
                ) {
                    startAndroidCrossfade()
                }
            }
        }

        scope.launch {
            combine(
                player.currentMediaItemIndex,
                player.songQueue,
                player.currentPlaybackResource,
                player.playbackStateFlow,
                nextTrackPreloadResourceState,
            ) { currentIndex, queue, resource, playbackState, preloaded ->
                val currentSongId = queue.getOrNull(currentIndex)?.id
                listOf(resource?.videoId, currentSongId, playbackState, preloaded?.videoId)
            }.combine(queue.repeatMode) { targets, repeat -> targets to repeat }
                .distinctUntilChanged()
                .collect { scheduleQueuePreCache(queue.queueSessionId) }
        }

        scope.launch {
            var previousFadingOutSongId: String? = null
            player.fadingOutSongId.collect { songId ->
                if (songId == null && previousFadingOutSongId != null) scheduleQueuePreCache(queue.queueSessionId)
                previousFadingOutSongId = songId
            }
        }

        scope.launch {
            combine(player.isPlaying, player.currentSong) { playing, song -> playing to song }
                .distinctUntilChanged()
                .collect { (playing, _) -> if (playing) scheduleQueuePreCache(queue.queueSessionId) }
        }

        scope.launch {
            snapshotFlow {
                listOf(
                    Settings.shared.videoViewerVisible,
                    Settings.shared.crossfadeEnabled,
                    Settings.shared.crossfadeGapless,
                )
            }.distinctUntilChanged()
                .collect { cancelNextTrackPreload(reason = "a playback setting changed") }
        }

        scope.launch {
            combine(
                snapshotFlow { player.mixingOrigin?.let(MixedPlaylists::isMixed) == true },
                player.shuffleEnabled,
                AndroidListenTogetherManager.playbackRequired,
            ) { mixed, shuffled, room -> mixed to (mixed && !shuffled && !room) }
                .distinctUntilChanged()
                .drop(1)
                .collect { (_, eligible) ->
                    if (isCrossfading) return@collect
                    // The player cancels a changed occurrence. Let an unchanged audible pair finish.
                    if (hasStartedMix && !AndroidListenTogetherManager.playbackRequired.value) return@collect
                    val gapless =
                        !Settings.shared.crossfadeEnabled ||
                            (Settings.shared.crossfadeGapless && songsShareAlbum(player.currentSong.value, nextTrackPreloadSourceSong))
                    if (!eligible && gapless && armedAutomix == null &&
                        nextTrackPreloadToken?.let(player::isPreloadedPlaybackActive) == true
                    ) {
                        // Stop the render but keep the ordinary source already queued at zero.
                        nextTrackPreloadJob?.cancel()
                        nextTrackPreloadJob = null
                    } else {
                        cancelNextTrackPreload(reason = "Mix eligibility changed")
                    }
                }
        }

        scope.launch {
            snapshotFlow { Settings.shared.maxSongCacheSize }
                .distinctUntilChanged()
                .collect { cacheSize ->
                    // Captures that fit the new limit stay, so the song that plays still fills and reaches the cache.
                    withContext(Dispatchers.IO) {
                        if (cacheSize == 0) {
                            DirectPlaybackCache.clear()
                        } else {
                            DirectPlaybackCache.retainWithin(playbackCaptureBudgetBytes(cacheSize))
                        }
                    }
                    audioCacheManager.sabrPlaybackCache.clear()
                    if (cacheSize == 0) {
                        preCacheJob?.cancel()
                        preCacheJob = null
                        deferredSabrCacheSongs.clear()
                        pendingAutomaticCacheSongs.clear()
                        cancelSongCache()
                    } else {
                        scheduleQueuePreCache(queue.queueSessionId)
                    }
                }
        }

        // Pre-cache up to two upcoming audio tracks independently of renderer preload, including repeat-all wraps and queue moves.
        scope.launch {
            combine(
                combine(player.currentPosition, player.isPlaying) { pos, playing -> playing && pos >= PLAYBACK_PRE_CACHE_DELAY_MS },
                player.currentMediaItemIndex,
                player.songQueue,
                queue.repeatMode,
                PlaybackNetworkStateStore.state.map { it.connected },
            ) { reached, currentIndex, songs, repeatMode, connected ->
                val upcomingIds =
                    if (!reached || !connected) {
                        emptyList()
                    } else {
                        upcomingPreCacheSongs(
                            queue = songs,
                            currentIndex = currentIndex,
                            repeatMode = repeatMode,
                            hasMore = queue.playlistPage?.hasMore == true,
                            maxCount = PLAYBACK_FORWARD_PRE_CACHE_COUNT,
                        ).map { it.id }
                    }
                ForwardPreCacheKey(
                    sessionId = queue.queueSessionId,
                    instanceId = player.currentPlaybackInstanceId,
                    upcomingIds = upcomingIds,
                    cacheSize = Settings.shared.maxSongCacheSize,
                    clientMode = Settings.shared.devtoolsPlaybackClient,
                    audioQuality = Settings.shared.audioQuality,
                )
            }.combine(
                snapshotFlow {
                    ForwardPreCacheSettings(
                        cacheSize = Settings.shared.maxSongCacheSize,
                        clientMode = Settings.shared.devtoolsPlaybackClient,
                        audioQuality = Settings.shared.audioQuality,
                    )
                },
            ) { key, settings ->
                key.copy(
                    cacheSize = settings.cacheSize,
                    clientMode = settings.clientMode,
                    audioQuality = settings.audioQuality,
                )
            }.distinctUntilChanged()
                .collect { key ->
                    if (key.upcomingIds.isEmpty()) {
                        preCacheJob?.cancel()
                        preCacheJob = null
                    } else {
                        scheduleForwardPreCache(key.sessionId, key.instanceId, nextTrackPreloadResource, key.audioQuality)
                    }
                }
        }

        // Fetches the rest of the current stream once playback passes 1/3 of the song, so skipped tracks are not cached needlessly.
        scope.launch {
            combine(
                player.currentPlaybackResource,
                PlaybackNetworkStateStore.state.map { it.connected },
            ) { resource, connected -> cacheableAudioResource(resource)?.takeIf { connected && it.isDirectFile } }
                .distinctUntilChanged()
                .collectLatest { resource ->
                    if (resource == null) return@collectLatest
                    combine(
                        player.isPlaying,
                        player.currentPosition,
                        player.duration,
                    ) { isPlaying, positionMs, durationMs ->
                        val thresholdMs =
                            if (durationMs > 0L) {
                                durationMs / 3L
                            } else {
                                (Settings.shared.historyDuration * 1_000L).toLong()
                            }
                        isPlaying && positionMs >= thresholdMs
                    }.first { it }
                    withContext(Dispatchers.IO) { DirectPlaybackCache.complete(resource) }
                }
        }
    }

    /** Allows a bounded number of new attempts after the player dropped a prepared track, for example when its stream failed. */
    private fun allowLostPreloadRetry(trigger: NextTrackPreloadTrigger): Boolean {
        val lost = nextTrackPreloadAttempt ?: return false
        // Another song or playback instance gets its own attempt.
        if (lost.currentPlaybackInstanceId != trigger.currentPlaybackInstanceId || lost.nextVideoId != trigger.nextVideoId) return false
        lostPreloadCount = if (lostPreload == lost) lostPreloadCount + 1 else 1
        lostPreload = lost
        if (lostPreloadCount > NEXT_TRACK_PRELOAD_MAX_ATTEMPTS) return false
        nextTrackPreloadAttempt = null
        return true
    }

    fun scheduleNextTrackPreload(trigger: NextTrackPreloadTrigger) {
        if (trigger.invalidationGeneration != nextTrackPreloadInvalidation.value) return
        if (isCasting() && player.mixingOrigin?.let(MixedPlaylists::isMixed) == true) return
        if (AndroidDeviceConnect.manager.remote.isFollowing || AndroidListenTogetherManager.isGuestPlaybackLocked) return
        val nextVideoId = trigger.nextVideoId ?: return
        val preloadToken = nextTrackPreloadToken
        if (
            preloadToken?.queueSongId == trigger.nextVideoId &&
            nextTrackPreloadExpectedInstanceId == trigger.currentPlaybackInstanceId &&
            player.isPreloadedPlaybackActive(preloadToken)
        ) {
            return
        }
        val sessionId = queue.queueSessionId
        val currentVideoId = player.currentPlaybackResource.value?.videoId ?: return
        val nextSong =
            player.songQueue.value
                .getOrNull(player.currentMediaItemIndex.value + 1)
                ?.takeIf { it.id == trigger.nextVideoId } ?: return
        if (SoundProof.matches(nextSong)) return
        val sourceSong = SongMetadataState.apply(nextSong)
        val wantNextVideo =
            shouldRequestQueueVideo(
                isVideoSong = nextSong.isVideoSong,
                isVideoModeActive = Settings.shared.videoViewerVisible,
                isLocal = nextSong.isLocal || nextSong.id.startsWith("local_"),
                isPodcast = nextSong.isPodcast,
                videoPlaybackEnabled = Settings.shared.musicVideoPlaybackEnabled,
            )
        val attempt = NextTrackPreloadAttempt(trigger.currentPlaybackInstanceId, nextSong.id, wantNextVideo)
        if (nextTrackPreloadAttempt == attempt) return
        cancelNextTrackPreload(resetAttempt = false)
        nextTrackPreloadAttempt = attempt
        nextTrackPreloadJob =
            scope.launch {
                var attempts = 0
                while (isCurrentPreloadTarget(sessionId, trigger, currentVideoId, nextSong, wantNextVideo)) {
                    if (prepareNextTrack(sessionId, trigger, currentVideoId, nextSong, sourceSong, wantNextVideo, attempt)) return@launch
                    if (++attempts == NEXT_TRACK_PRELOAD_MAX_ATTEMPTS) return@launch
                    delay(NEXT_TRACK_PRELOAD_RETRY_DELAY_MS.milliseconds)
                    PlaybackNetworkStateStore.state.first { it.connected }
                }
            }
    }

    /**
     * Returns whether the attempt is settled; false means that preparing the track failed and can be retried.
     * For a Mix pair it stays active to replace the preload with the blend and to follow later edits.
     */
    private suspend fun prepareNextTrack(
        sessionId: Long,
        trigger: NextTrackPreloadTrigger,
        currentVideoId: String,
        nextSong: SongItem,
        sourceSong: SongItem,
        wantNextVideo: Boolean,
        attempt: NextTrackPreloadAttempt,
    ): Boolean {
        val preloadAudioQuality = Settings.shared.audioQuality
        val cachedAudio =
            if (!wantNextVideo && sourceSong.canSwitchToAudioTrack) {
                audioCacheManager.getCachedPlaybackResource(sourceSong)
            } else {
                null
            }
        val selection =
            resolveAndroidAudioTrackSelection(
                sourceSong = sourceSong,
                positionMs = 0L,
                wantVideo = wantNextVideo,
                cachedAudio = cachedAudio,
                allowCounterpartLookup =
                    canSwapToAudioCounterpart(
                        videoPlaybackEnabled = Settings.shared.musicVideoPlaybackEnabled,
                        networkConnected = PlaybackNetworkStateStore.current.connected,
                        // The shared queue must keep its track IDs, so a session target plays each entry as queued.
                        remotePlaybackActive = AndroidDeviceConnect.manager.remote.isActive,
                        guestPlaybackLocked = AndroidListenTogetherManager.isGuestPlaybackLocked,
                        mixed = player.isMixing(sourceSong),
                    ),
                isCounterpartAllowed = { !BlockedContent.isBlocked(it) && !SoundProof.matches(it) },
                resolveMusicTrack = musicVideoResolver::resolveMusicTrack,
            )
        var playbackSong = selection.song
        var playbackPositionMs = selection.positionMs
        var resource = selection.cachedAudio ?: fetchPlaybackResource(playbackSong, wantNextVideo, false)
        if (resource == null && playbackSong.id != nextSong.id) {
            playbackSong = sourceSong
            playbackPositionMs = 0L
            resource = cachedAudio ?: fetchPlaybackResource(playbackSong, wantNextVideo, false)
        }
        if (resource == null) return false
        if (!isCurrentPreloadTarget(sessionId, trigger, currentVideoId, nextSong, wantNextVideo)) return true
        if (playbackSong.isPodcast && episodeResumePosition(playbackSong, resource.durationSeconds?.times(1000L) ?: 0L) > 0L) {
            return true
        }

        suspend fun prepare(
            prepared: PlaybackResource,
            positionMs: Long,
            mixSource: File? = null,
        ) = player.prepareNextTrack(
            resource = prepared,
            expectedCurrentPlaybackInstanceId = trigger.currentPlaybackInstanceId,
            expectedCurrentVideoId = currentVideoId,
            startPaused = true,
            queueSongId = nextSong.id,
            positionMs = positionMs,
            playbackSong = playbackSong,
            sourceSong = sourceSong,
            mixSource = mixSource,
            onFailure = preloadFailureHandler(prepared, playbackSong, wantNextVideo),
        )

        var token = prepare(resource, playbackPositionMs)
        if (token == null && playbackSong.id != nextSong.id) {
            playbackSong = sourceSong
            playbackPositionMs = 0L
            resource = cachedAudio ?: fetchPlaybackResource(playbackSong, wantNextVideo, false) ?: return false
            token = prepare(resource, playbackPositionMs)
        }
        val preparedToken = token ?: return false
        if (!isCurrentPreloadTarget(sessionId, trigger, currentVideoId, nextSong, wantNextVideo)) {
            if (player.isPreloadedPlaybackActive(preparedToken)) player.cancelNext()
            return true
        }
        nextTrackPreloadToken = preparedToken
        nextTrackPreloadResource = resource
        nextTrackPreloadSong = playbackSong
        nextTrackPreloadSourceSong = sourceSong
        nextTrackPreloadExpectedInstanceId = trigger.currentPlaybackInstanceId
        nextTrackPreloadAudioQuality = preloadAudioQuality.takeIf { it == Settings.shared.audioQuality }
        if (wantNextVideo || playbackPositionMs != 0L || !isMixing(player.currentSong.value, nextSong)) return true
        val origin = queue.mixingOrigin ?: return true
        val from = player.songQueue.value.getOrNull(player.currentMediaItemIndex.value) ?: return true
        // Never apply playlist edits or beat times to a different recording.
        if (currentVideoId != (from.originalQueueItemId ?: from.id) ||
            resource.videoId != (nextSong.originalQueueItemId ?: nextSong.id)
        ) {
            Timber.tag(AUTOMIX_TAG).d("Mix skipped for %s: %s -> %s plays other recordings", nextSong.id, currentVideoId, resource.videoId)
            return true
        }
        val edits = MixingTransitionChanges.forPair(origin, from.id, nextSong.id, includeCurrent = attempt != plainOnlyAttempt)

        fun gainRatio() = resource.normalizationGain() / player.currentPlaybackResource.value.normalizationGain()

        val gains =
            snapshotFlow { Settings.shared.audioNormalization to Settings.shared.loudnessLevel }
                .combine(player.currentPlaybackResource) { _, _ -> gainRatio() }
                .distinctUntilChanged()
        edits.combine(gains) { _, gain -> gain }.collectLatest { gain ->
            fun isCurrentMix() =
                isCurrentPreloadTarget(sessionId, trigger, currentVideoId, nextSong, wantNextVideo) &&
                    isMixing(player.currentSong.value, nextSong) && origin == player.mixingOrigin && gain == gainRatio()

            try {
                // The sink can already have written the mix ahead of the playback head.
                armedAutomix?.let { armed ->
                    player.currentPosition.first { player.canArmAutomixSplice(armed.transition, AUTOMIX_ARM_LEAD_MS) }
                }
                if (!isCurrentMix()) return@collectLatest
                // The ordinary preload is still a valid gapless fallback.
                if (armedAutomix != null || nextTrackPreloadToken == null) {
                    endAutomix("the transition or normalization changed")
                    nextTrackPreloadToken = null
                    nextTrackPreloadToken = prepare(resource, playbackPositionMs) ?: return@collectLatest
                }
                prepareAutomix(
                    resource,
                    nextSong,
                    isCurrent = ::isCurrentMix,
                ) { transition, file ->
                    if (!isCurrentMix() || !player.canArmAutomixSplice(transition, AUTOMIX_ARM_LEAD_MS)) return@prepareAutomix
                    val mixToken = prepare(resource, transition.nextStartMs, file)
                    val originalDurationMs = player.duration.value
                    if (mixToken != null && isCurrentMix() && player.armAutomixSplice(mixToken, transition)) {
                        nextTrackPreloadToken = mixToken
                        armedAutomix = ArmedAutomix(mixToken, transition, playbackSong, originalDurationMs)
                        armAutomixArtwork(trigger.currentPlaybackInstanceId, transition, playbackSong, origin)
                        Timber.tag(AUTOMIX_TAG).d(
                            "Armed %s -> %s, blend at %d",
                            currentVideoId,
                            nextSong.id,
                            transition.fadeStartMs,
                        )
                    } else {
                        nextTrackPreloadToken = null
                        nextTrackPreloadToken = prepare(resource, playbackPositionMs)
                    }
                }
            } finally {
                // Failed with nothing preloaded: let a new trigger prepare the plain preload again.
                if (nextTrackPreloadToken == null && currentCoroutineContext().isActive && nextTrackPreloadAttempt == attempt) {
                    plainOnlyAttempt = attempt
                    nextTrackPreloadAttempt = null
                    nextTrackPreloadInvalidation.value++
                    nextTrackPreloadJob?.cancel()
                }
            }
        }
        return true
    }

    /** Keep the gapless preload until the replacement PCM is ready. */
    private suspend fun prepareAutomix(
        nextResource: PlaybackResource,
        nextSong: SongItem,
        isCurrent: () -> Boolean,
        preload: suspend (AutomixTransition, File) -> Unit,
    ) {
        val current = player.currentSong.value

        fun skip(reason: String) {
            Timber.tag(TAG).d("Mix skipped for %s: %s", nextSong.id, reason)
        }
        val currentResource = player.currentPlaybackResource.value ?: return skip("nothing playing")
        if (currentResource.hasVideo || currentResource.isLive || nextResource.isLive) return skip("video or live playback")
        val playlistSong = player.songQueue.value.getOrNull(player.currentMediaItemIndex.value) ?: current
        val pair = playlistSong?.let { song -> queue.mixingOrigin?.let { mixingPair(it, song, nextSong) } }
        if (!isMixing(current, nextSong)) return skip("mix disabled")
        if (!Automix.isSupported) return skip("unsupported device")
        if (pair?.spec?.preset?.isNone == true) return skip("no transition set for this pair")
        val outgoingFile =
            audioCacheManager.automixSourceFile(current ?: return skip("nothing playing"), currentResource, use = MixSourceUse.OUTGOING)
                ?: return skip("no local audio for current song")
        val incomingFile =
            audioCacheManager.automixSourceFile(nextTrackPreloadSong ?: nextSong, nextResource, use = MixSourceUse.INCOMING)
                ?: return skip("no local audio for next song")
        if (!isCurrent()) return skip("queue changed")
        Automix
            .renderForQueue(
                current = currentResource,
                outgoingFile = outgoingFile,
                next = nextResource,
                incomingFile = incomingFile,
                pair = pair,
                playbackPosition = player.currentPosition,
                positionMs = player::getRealtimePositionMs,
                isCurrent = isCurrent,
                lead = AUTOMIX_ARM_LEAD_MS,
                outputSampleRate = player.automixSpliceSampleRate ?: return skip("no active splice format"),
            )?.let { preload(it, incomingFile) }
    }

    private fun isMixing(
        outgoing: SongItem?,
        incoming: SongItem,
    ): Boolean = player.isMixingPair(outgoing, incoming) && !isCasting()

    /** Forgets the armed splice; the player drops the splice itself with its preload. */
    private fun endAutomix(disarmReason: String? = null) {
        automixArtwork.disarm()
        if (armedAutomix == null) return
        disarmReason?.let { Timber.tag(AUTOMIX_TAG).d("Disarmed: %s", it) }
        armedAutomix = null
        crossfadeController.cancel()
    }

    private fun armAutomixArtwork(
        playbackInstanceId: Long,
        transition: AutomixTransition,
        nextSong: SongItem,
        mixingOrigin: String,
    ) {
        val currentSong = player.currentSong.value ?: return
        val queueState = player.queueState.value
        val outgoing = queueState.entries.getOrNull(queueState.currentIndex) ?: return
        val incoming = queueState.entries.getOrNull(queueState.currentIndex + 1) ?: return
        automixArtwork.arm(
            AutomixArtworkState(
                mixingOrigin = mixingOrigin,
                transitionId = "$playbackInstanceId:${incoming.key}:${nextSong.id}",
                outgoingSongId = currentSong.id,
                incomingSong = nextSong,
                outgoingArtworkUrl = currentSong.previewThumbnailUrl,
                outgoingDurationMs = player.duration.value,
                incomingDurationMs = player.nextPlaybackDurationMs.takeIf { it > 0L } ?: nextSong.duration?.times(1_000L) ?: 0L,
                timeline = transition.timeline,
                positionMs = player.currentPosition.value,
                startMs = transition.fadeStartMs,
                endMs = transition.fadeEndMs,
                isPlaying = player.isPlaying.value,
                playbackSpeed = player.playbackSpeed.value,
            ),
            playbackInstanceId,
            queueState,
            outgoingQueueSongId = outgoing.song.id,
            incomingQueueSongId = incoming.song.id,
        )
    }

    private fun updateAutomixArtwork(playbackInstanceId: Long) =
        automixArtwork.update(
            playbackInstanceId = playbackInstanceId,
            currentSongId = player.currentSong.value?.id,
            queue = player.queueState.value,
            positionMs = player.currentPosition.value,
            isPlaying = player.isPlaying.value,
            playbackSpeed = player.playbackSpeed.value,
        )

    private fun scheduleForwardPreCache(
        sessionId: Long,
        expectedInstanceId: Long,
        preloadedNextResource: PlaybackResource?,
        audioQualitySetting: String = Settings.shared.audioQuality,
    ) {
        preCacheJob?.cancel()
        preCacheJob = null
        if (Settings.shared.maxSongCacheSize == 0 || !PlaybackNetworkStateStore.current.connected) return
        if (Settings.shared.devtoolsPlaybackClient != PlaybackClientCatalog.AUTOMATIC_ID &&
            Settings.shared.devtoolsPlaybackClient != PlaybackClientCatalog.SABR_FIRST_ID
        ) {
            return
        }
        if (AndroidDeviceConnect.manager.remote.isFollowing || AndroidListenTogetherManager.isGuestPlaybackLocked) return
        val upcoming =
            upcomingPreCacheSongs(
                queue = player.songQueue.value,
                currentIndex = player.currentMediaItemIndex.value,
                repeatMode = queue.repeatMode.value,
                hasMore = queue.playlistPage?.hasMore == true,
                maxCount = PLAYBACK_FORWARD_PRE_CACHE_COUNT,
            )
        if (upcoming.isEmpty()) return
        val quality = audioQualityOf(audioQualitySetting)
        val preloadedQueueSongId = nextTrackPreloadToken?.queueSongId
        val preloadedAudioQuality = nextTrackPreloadAudioQuality
        preCacheJob =
            scope.launch(Dispatchers.IO) {
                for ((index, candidate) in upcoming.withIndex()) {
                    if (sessionId != queue.queueSessionId || player.currentPlaybackInstanceId != expectedInstanceId ||
                        Settings.shared.audioQuality != audioQualitySetting
                    ) {
                        return@launch
                    }
                    if (!PlaybackNetworkStateStore.current.connected || Settings.shared.maxSongCacheSize == 0) return@launch
                    if (BlockedContent.isBlocked(candidate) ||
                        audioCacheManager.isDownloaded(candidate.id, readSpanProbe = true) ||
                        audioCacheManager.isCached(candidate.id, readSpanProbe = true)
                    ) {
                        continue
                    }
                    val resource =
                        if (index == 0 && preloadedNextResource != null &&
                            preloadedAudioQuality == audioQualitySetting &&
                            (preloadedNextResource.videoId == candidate.id || preloadedQueueSongId == candidate.id)
                        ) {
                            preloadedNextResource
                        } else {
                            fetchPlaybackResource(candidate, false, true)
                        } ?: continue
                    if (sessionId != queue.queueSessionId || player.currentPlaybackInstanceId != expectedInstanceId ||
                        Settings.shared.audioQuality != audioQualitySetting
                    ) {
                        return@launch
                    }
                    audioCacheManager.prefetchPlayback(resource, audioQuality = quality)
                }
            }
    }

    private fun preloadFailureHandler(
        resource: PlaybackResource,
        song: SongItem,
        wantVideo: Boolean,
    ): (Throwable) -> Unit =
        { error ->
            scope.launch(Dispatchers.IO) { onPreloadFailure(resource, song, wantVideo, error) }
        }

    fun invalidateMixForCast() {
        if (armedAutomix != null || (!isCrossfading && player.mixingOrigin?.let(MixedPlaylists::isMixed) == true)) {
            cancelNextTrackPreload(reason = "Cast ownership changed")
        }
    }

    fun cancelNextTrackPreload(
        resetAttempt: Boolean = true,
        reason: String = "the queue or playback changed",
    ) {
        nextTrackPreloadJob?.cancel()
        nextTrackPreloadJob = null
        nextTrackPreloadToken = null
        nextTrackPreloadResource = null
        nextTrackPreloadSong = null
        nextTrackPreloadSourceSong = null
        nextTrackPreloadExpectedInstanceId = 0L
        nextTrackPreloadAudioQuality = null
        if (resetAttempt) {
            nextTrackPreloadAttempt = null
            plainOnlyAttempt = null
            nextTrackPreloadInvalidation.value++
        }
        endAutomix(reason)
        player.cancelNext()
    }

    fun startAndroidCrossfade() {
        if (AndroidDeviceConnect.manager.remote.isFollowing || AndroidListenTogetherManager.isGuestPlaybackLocked) return
        val token = nextTrackPreloadToken ?: return
        val resource = nextTrackPreloadResource ?: return
        val expectedInstanceId = nextTrackPreloadExpectedInstanceId
        if (player.currentSong.value == null) return
        val nextSong = nextTrackPreloadSong ?: player.songQueue.value.firstOrNull { it.id == token.queueSongId } ?: return
        if (expectedInstanceId != player.currentPlaybackInstanceId) return
        if (!isPreloadedPlaybackModeCurrent()) {
            cancelNextTrackPreload()
            return
        }
        isCrossfading = true
        crossfadeFramesActive = false
        crossfadeSkip = null
        crossfadeCompletionGuard.arm(expectedInstanceId)
        crossfadeJob?.cancel()
        crossfadeJob =
            scope.launch {
                if (!isPreloadedPlaybackModeCurrent() || !player.startNextPlayback()) {
                    val advanceAfterAbort = crossfadeCompletionGuard.takeConsumedCompletion()
                    crossfadeCompletionGuard.clear()
                    cancelNextTrackPreload(resetAttempt = false)
                    isCrossfading = false
                    if (advanceAfterAbort) onAdvance()
                    return@launch
                }
                val endPositionMs = player.duration.value
                val renderWaitStartedAt = SystemClock.elapsedRealtime()
                while (
                    isActive && isPreloadedPlaybackModeCurrent() && player.isPreloadedPlaybackActive(token) &&
                    !player.isNextPlaybackRendering &&
                    SystemClock.elapsedRealtime() - renderWaitStartedAt < NEXT_RENDER_WAIT_TIMEOUT_MS
                ) {
                    delay(CROSSFADE_UPDATE_INTERVAL_MS.milliseconds)
                }
                if (!isPreloadedPlaybackModeCurrent() || !player.isPreloadedPlaybackActive(token) || !player.isNextPlaybackRendering) {
                    val advanceAfterAbort = crossfadeCompletionGuard.takeConsumedCompletion()
                    crossfadeCompletionGuard.clear()
                    cancelNextTrackPreload()
                    isCrossfading = false
                    crossfadeJob = null
                    if (advanceAfterAbort) onAdvance()
                    return@launch
                }
                val startPositionMs = player.getRealtimePositionMs()
                var progress = if (crossfadeCompletionGuard.hasConsumedCompletion) 1f else 0f
                // The incoming song becomes current once it is audible; the outgoing player only fades out.
                // Podcast SponsorBlock skips seek the current episode, which would cut the fade short, so a fade from or into
                // an episode keeps the swap at the fade's end.
                if (player.canFadeOutAfterPromotion &&
                    player.currentSong.value?.isPodcast != true &&
                    !nextSong.isPodcast &&
                    expectedInstanceId == player.currentPlaybackInstanceId &&
                    player.swapToPreloadedQueueNext(
                        token,
                        resource,
                        preloadedQueueSongForPromotion(),
                        transitionGain = playbackCrossfadeGains(progress).second,
                        fadeOutEndPositionMs = endPositionMs,
                    )
                ) {
                    crossfadeCompletionGuard.discardConsumedCompletion()
                    nextTrackPreloadJob?.cancel()
                    nextTrackPreloadJob = null
                    nextTrackPreloadToken = null
                    nextTrackPreloadResource = null
                    nextTrackPreloadSong = null
                    nextTrackPreloadSourceSong = null
                    nextTrackPreloadExpectedInstanceId = 0L
                    nextTrackPreloadAttempt = null
                    isCrossfading = false
                    crossfadeJob = null
                    return@launch
                }
                crossfadeController.start(
                    nextSong = nextSong,
                    outgoingSong = player.currentSong.value,
                    positionMs = player.nextPlaybackPositionMs,
                    durationMs = player.nextPlaybackDurationMs,
                )
                val playbackActive =
                    combine(player.wantsPlaybackState, player.isPlaying, player.playbackStateFlow) { requested, playing, state ->
                        requested && (playing || state == Player.STATE_ENDED)
                    }
                crossfadeFramesActive = true
                runCrossfadeFrames(playbackActive) {
                    if (AndroidDeviceConnect.manager.remote.isFollowing || AndroidListenTogetherManager.isGuestPlaybackLocked) {
                        cancelAndroidCrossfade()
                        cancelNextTrackPreload()
                        return@launch
                    }
                    if (!isPreloadedPlaybackModeCurrent() || !player.isPreloadedPlaybackActive(token)) {
                        val advanceAfterAbort = crossfadeCompletionGuard.takeConsumedCompletion()
                        player.setTransitionVolume(100f)
                        crossfadeFramesActive = false
                        crossfadeController.cancel()
                        crossfadeCompletionGuard.clear()
                        cancelNextTrackPreload()
                        isCrossfading = false
                        crossfadeJob = null
                        if (advanceAfterAbort) onAdvance()
                        return@launch
                    }
                    progress =
                        maxOf(
                            progress,
                            playbackCrossfadeProgress(
                                startPositionMs,
                                endPositionMs,
                                player.getRealtimePositionMs(),
                                outgoingHasEnded = crossfadeCompletionGuard.hasConsumedCompletion,
                            ),
                        )
                    crossfadeSkip?.let {
                        progress =
                            maxOf(
                                progress,
                                it.progress(player.nextPlaybackPositionMs, playing = true, clockSpeed = player.playbackSpeed.value),
                            )
                    }
                    player.setCrossfadeProgress(progress, endPositionMs - startPositionMs)
                    crossfadeController.update(
                        progress = progress,
                        positionMs = player.nextPlaybackPositionMs,
                        durationMs = player.nextPlaybackDurationMs,
                    )
                    progress < 1f
                }
                crossfadeController.complete()
                crossfadeFramesActive = false
                crossfadeSkip = null
                var advanceAfterAbort = false
                if (
                    expectedInstanceId == player.currentPlaybackInstanceId && isPreloadedPlaybackModeCurrent() &&
                    player.swapToPreloadedQueueNext(token, resource, preloadedQueueSongForPromotion())
                ) {
                    crossfadeCompletionGuard.discardConsumedCompletion()
                    nextTrackPreloadJob?.cancel()
                    nextTrackPreloadJob = null
                    nextTrackPreloadToken = null
                    nextTrackPreloadResource = null
                    nextTrackPreloadSong = null
                    nextTrackPreloadSourceSong = null
                    nextTrackPreloadExpectedInstanceId = 0L
                    nextTrackPreloadAttempt = null
                } else {
                    crossfadeController.cancel()
                    advanceAfterAbort = crossfadeCompletionGuard.takeConsumedCompletion()
                    cancelNextTrackPreload(resetAttempt = false)
                    if (!advanceAfterAbort && expectedInstanceId == player.currentPlaybackInstanceId) player.skipToNext()
                }
                isCrossfading = false
                crossfadeJob = null
                if (advanceAfterAbort) onAdvance()
            }
    }

    // Skipping during an audible fade finishes it quickly and keeps the incoming track playing instead of restarting it.
    private fun finishCrossfadeForSkip(): Boolean {
        val state = crossfadeController.state.value ?: return false
        if (!crossfadeFramesActive || crossfadeJob?.isActive != true || !player.isPlaying.value || state.progress >= 1f) return false
        // The incoming position only advances while audio plays, so pauses and late frames cannot skew the skip ramp.
        if (crossfadeSkip == null) crossfadeSkip = PlaybackCrossfadeSkip(state.progress, player.nextPlaybackPositionMs)
        return true
    }

    fun cancelAndroidCrossfade() {
        crossfadeJob?.cancel()
        crossfadeJob = null
        crossfadeFramesActive = false
        crossfadeSkip = null
        crossfadeController.cancel()
        crossfadeCompletionGuard.clear()
        player.cancelNext()
        isCrossfading = false
    }

    fun cancelSongCache() {
        queuePreCacheScheduler.cancel()
    }

    // A song still fading out stays deferred until its tail's playback time has been counted.
    private fun activeSabrCacheIds(): Set<String> =
        activeSabrCacheTargets(
            current = player.currentPlaybackResource.value,
            currentSongId = player.currentSong.value?.id,
            playbackState = player.playbackStateFlow.value,
            preloaded = nextTrackPreloadResource,
            preloadedSongId = nextTrackPreloadToken?.queueSongId,
        ) + listOfNotNull(player.fadingOutSongId.value)

    fun scheduleQueuePreCache(sessionId: Long) {
        if (cacheQueueSessionId != sessionId) {
            cacheQueueSessionId = sessionId
            deferredSabrCacheSongs.clear()
            cacheRetryPolicy.reset()
        }
        if (Settings.shared.maxSongCacheSize == 0) {
            deferredSabrCacheSongs.clear()
            cancelSongCache()
            return
        }
        val currentResource = player.currentPlaybackResource.value
        val currentSong = player.currentSong.value
        pendingAutomaticCacheSongs.clear()
        automaticCacheTracks(currentSong, currentResource, player.isPlaying.value)
            .forEach { pendingAutomaticCacheSongs[it.id] = it }
        val targets = (deferredSabrCacheSongs.values + pendingAutomaticCacheSongs.values).distinctBy { it.id }
        if (targets.isEmpty()) return
        queuePreCacheScheduler.schedule {
            cacheQueueSequentially(
                targets = targets.filter { cacheRetryPolicy.canAttempt(it.id) },
                isCurrent = { sessionId == queue.queueSessionId },
                isCached = { id ->
                    audioCacheManager.isCached(id, readSpanProbe = true).also { cached ->
                        if (cached) {
                            audioCacheManager.sabrPlaybackCache.discard(id)
                            deferredSabrCacheSongs.remove(id)
                            pendingAutomaticCacheSongs.remove(id)
                            cacheRetryPolicy.succeeded(id)
                        }
                    }
                },
                cache = { song ->
                    if (!song.isLocal) {
                        cacheWhenSabrReleased(
                            song = song,
                            deferred = deferredSabrCacheSongs,
                            activeIds = ::activeSabrCacheIds,
                            resolve = {
                                val direct =
                                    player.currentPlaybackResource.value?.takeIf { it.videoId == song.id && !it.isSabr }
                                        ?: nextTrackPreloadResource?.takeIf { it.videoId == song.id && !it.isSabr }
                                val sabr = audioCacheManager.sabrPlaybackCache.candidate(song.id)
                                if (direct != null) {
                                    direct
                                } else if (sabr?.capture != null) {
                                    sabr.resource
                                } else if ((sabr != null || deferredSabrCacheSongs.containsKey(song.id)) &&
                                    sabr?.canDownload(Settings.shared.historyDuration) != true
                                ) {
                                    deferredSabrCacheSongs.remove(song.id)
                                    null
                                } else {
                                    fetchPlaybackResource(song, false, true).also { if (it == null) cacheRetryPolicy.failed(song.id) }
                                }
                            },
                            store = { resource ->
                                audioCacheManager.cacheSong(
                                    song = song,
                                    resource = resource,
                                    playbackInstanceId = player.currentPlaybackInstanceId,
                                    isCurrentSong = song.id == player.currentSong.value?.id,
                                )
                                audioCacheManager.isCached(resource.musicVideoId ?: song.id, readSpanProbe = true).also { cached ->
                                    if (cached) {
                                        pendingAutomaticCacheSongs.remove(song.id)
                                        cacheRetryPolicy.succeeded(song.id)
                                    } else if (resource.isSabr) {
                                        cacheRetryPolicy.failed(song.id)
                                    }
                                }
                            },
                        )
                    }
                },
                onFailure = { song, error ->
                    cacheRetryPolicy.failed(song.id)
                    Timber.tag(TAG).w(error, "Failed to cache song in queue: %s", song.id)
                },
            )
        }
    }

    fun consumeCrossfadeCompletion(completedPlaybackInstanceId: Long?): Boolean =
        crossfadeCompletionGuard.consume(completedPlaybackInstanceId)

    fun startPreloadedNextAtEof(completedPlaybackInstanceId: Long): Boolean {
        val token = nextTrackPreloadToken ?: return false
        if (!isPreloadedPlaybackModeCurrent()) {
            cancelNextTrackPreload()
            return false
        }
        if (nextTrackPreloadResource == null || nextTrackPreloadExpectedInstanceId != completedPlaybackInstanceId ||
            player.songQueue.value
                .getOrNull(player.currentMediaItemIndex.value + 1)
                ?.id != token.queueSongId ||
            !player.isPreloadedPlaybackActive(token)
        ) {
            return false
        }
        player.setNextVolume(100f)
        return player.startNextPlayback().also { if (!it) player.setNextVolume(0f) }
    }

    fun consumePreloadedNext(completedPlaybackInstanceId: Long): Boolean {
        val token = nextTrackPreloadToken ?: return false
        val resource = nextTrackPreloadResource ?: return false
        if (!isPreloadedPlaybackModeCurrent() || nextTrackPreloadExpectedInstanceId != completedPlaybackInstanceId ||
            AndroidDeviceConnect.manager.remote.isFollowing || AndroidListenTogetherManager.isGuestPlaybackLocked
        ) {
            cancelNextTrackPreload()
            return false
        }
        // Sample the outgoing song's last moment before the swap replaces it.
        updateAutomixArtwork(completedPlaybackInstanceId)
        val swapped = player.swapToPreloadedQueueNext(token, resource, preloadedQueueSongForPromotion())
        if (swapped) {
            automixArtwork.complete(
                playbackInstanceId = player.currentPlaybackInstanceId,
                queue = player.queueState.value,
                positionMs = player.currentPosition.value,
                isPlaying = player.isPlaying.value,
                playbackSpeed = player.playbackSpeed.value,
            )
        }
        endAutomix("the handover failed".takeUnless { swapped })
        // A render still running is for a change that has now happened.
        nextTrackPreloadJob?.cancel()
        nextTrackPreloadJob = null
        nextTrackPreloadToken = null
        nextTrackPreloadResource = null
        nextTrackPreloadSong = null
        nextTrackPreloadSourceSong = null
        nextTrackPreloadExpectedInstanceId = 0L
        nextTrackPreloadAudioQuality = null
        nextTrackPreloadAttempt = null
        if (swapped) crossfadeController.cancel() else player.cancelNext()
        return swapped
    }

    private fun isPreloadedPlaybackModeCurrent(): Boolean {
        val sourceSong = nextTrackPreloadSourceSong ?: return false
        if (SoundProof.matches(sourceSong) || nextTrackPreloadSong?.let { SoundProof.matches(it) } == true) return false
        val attempt = nextTrackPreloadAttempt ?: return false
        return isQueuePlaybackModeCurrent(
            song = sourceSong,
            requestedWantVideo = attempt.wantVideo,
            currentVideoViewerVisible = Settings.shared.videoViewerVisible,
            videoPlaybackEnabled = Settings.shared.musicVideoPlaybackEnabled,
        )
    }

    private fun preloadedQueueSongForPromotion(): SongItem? {
        val sourceSong = nextTrackPreloadSourceSong ?: return nextTrackPreloadSong
        val selectedSong = nextTrackPreloadSong ?: return null
        val queueSong =
            player.songQueue.value
                .getOrNull(player.currentMediaItemIndex.value + 1)
                ?.takeIf { it.id == nextTrackPreloadToken?.queueSongId }
                ?.let(SongMetadataState::apply) ?: return selectedSong
        return mergeSelectedQueueSong(selectedSong, sourceSong, queueSong)
    }

    private fun isCurrentPreloadTarget(
        sessionId: Long,
        trigger: NextTrackPreloadTrigger,
        currentVideoId: String,
        nextSong: SongItem,
        wantVideo: Boolean,
    ): Boolean =
        !AndroidDeviceConnect.manager.remote.isFollowing &&
            !AndroidListenTogetherManager.isGuestPlaybackLocked &&
            sessionId == queue.queueSessionId &&
            trigger.invalidationGeneration == nextTrackPreloadInvalidation.value &&
            player.currentPlaybackInstanceId == trigger.currentPlaybackInstanceId &&
            player.currentPlaybackResource.value?.videoId == currentVideoId &&
            player.songQueue.value
                .getOrNull(player.currentMediaItemIndex.value + 1)
                ?.id == nextSong.id &&
            shouldRequestQueueVideo(
                isVideoSong = nextSong.isVideoSong,
                isVideoModeActive = Settings.shared.videoViewerVisible,
                isLocal = nextSong.isLocal || nextSong.id.startsWith("local_"),
                isPodcast = nextSong.isPodcast,
                videoPlaybackEnabled = Settings.shared.musicVideoPlaybackEnabled,
            ) == wantVideo

    private class ArmedAutomix(
        val token: AndroidPlaybackPlayer.PlaybackPreloadToken,
        val transition: AutomixTransition,
        val nextSong: SongItem,
        val originalDurationMs: Long,
    )

    internal data class NextTrackPreloadAttempt(
        val currentPlaybackInstanceId: Long,
        val nextVideoId: String,
        val wantVideo: Boolean,
    )
}

internal suspend fun cacheQueueSequentially(
    targets: List<SongItem>,
    isCurrent: () -> Boolean,
    isCached: suspend (String) -> Boolean,
    cache: suspend (SongItem) -> Unit,
    onFailure: (SongItem, Exception) -> Unit,
) {
    for (song in targets) {
        if (!isCurrent()) return
        try {
            if (!isCached(song.id)) cache(song)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            onFailure(song, error)
        }
    }
}
