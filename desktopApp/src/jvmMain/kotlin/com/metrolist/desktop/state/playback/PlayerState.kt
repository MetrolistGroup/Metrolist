/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.state.playback

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.metrolist.desktop.deviceconnect.DesktopDeviceConnect
import com.metrolist.desktop.playback.PlaybackErrorReporter
import com.metrolist.desktop.state.app.AppState
import com.metrolist.desktop.state.app.UiState
import com.metrolist.desktop.state.auth.AuthState
import com.metrolist.desktop.storage.DownloadManager
import com.metrolist.desktop.storage.SongCacheManager
import com.metrolist.desktop.utils.ComposeTrayManager
import com.metrolist.desktop.window.playbackWindowVisibility
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.strategy.PlaybackClientCatalog
import com.metrolist.shared.BuildConfig
import com.metrolist.shared.api.musicvideo.CounterpartPositionMap
import com.metrolist.shared.api.musicvideo.MusicTrackResult
import com.metrolist.shared.api.musicvideo.MusicVideoResolver
import com.metrolist.shared.api.musicvideo.MusicVideoResult
import com.metrolist.shared.cast.CastConnectionStatus
import com.metrolist.shared.cast.CastDevice
import com.metrolist.shared.cast.JmDnsCastDiscovery
import com.metrolist.shared.cast.JvmCastManager
import com.metrolist.shared.cast.discardCastTemporaryFile
import com.metrolist.shared.cast.forQueueEntry
import com.metrolist.shared.cast.isCastTemporaryFile
import com.metrolist.shared.cast.resolveCastResource
import com.metrolist.shared.cast.shouldHandleCastPlaybackEnd
import com.metrolist.shared.cast.systemCastNetworkAddresses
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.deviceconnect.DcLocalPlaybackState
import com.metrolist.shared.deviceconnect.DcPlaybackAction
import com.metrolist.shared.deviceconnect.DcPlaybackCommand
import com.metrolist.shared.deviceconnect.DcPlaybackSnapshot
import com.metrolist.shared.deviceconnect.DcRepeatMode
import com.metrolist.shared.deviceconnect.DcScrobbleSession
import com.metrolist.shared.deviceconnect.DeviceConnectPlaybackPort
import com.metrolist.shared.deviceconnect.isDeviceConnectShareable
import com.metrolist.shared.discord.DiscordRpcManager
import com.metrolist.shared.discord.resolveDiscordPlaylistName
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.error_audio_output_unavailable
import com.metrolist.shared.generated.resources.music_video_unavailable
import com.metrolist.shared.generated.resources.playback_error_no_music_video
import com.metrolist.shared.generated.resources.playback_error_offline_mode
import com.metrolist.shared.generated.resources.playback_error_track_not_found
import com.metrolist.shared.generated.resources.playback_error_track_unavailable
import com.metrolist.shared.generated.resources.playback_error_unable_to_play_link
import com.metrolist.shared.generated.resources.song_mix_title
import com.metrolist.shared.generated.resources.sponsorblock_skipped
import com.metrolist.shared.model.AlbumTiny
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.MUSIC_VIDEO_TYPE_LIVE
import com.metrolist.shared.model.MUSIC_VIDEO_TYPE_VIDEO
import com.metrolist.shared.model.RadioRecommendationHistory
import com.metrolist.shared.model.RepeatMode
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.indexOfPlaylistOccurrence
import com.metrolist.shared.model.isLive
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.model.isVideoSong
import com.metrolist.shared.model.moveSelection
import com.metrolist.shared.model.playlistOccurrenceIdentity
import com.metrolist.shared.model.previewThumbnailUrl
import com.metrolist.shared.playback.CACHED_AUDIO_PROFILE_ID
import com.metrolist.shared.playback.DESKTOP_PRELOAD_MIN_POSITION_MS
import com.metrolist.shared.playback.IncompleteCachedAudioException
import com.metrolist.shared.playback.MusicPlayer
import com.metrolist.shared.playback.MusicQueue
import com.metrolist.shared.playback.MusicQueueSnapshot
import com.metrolist.shared.playback.PLAYBACK_FORWARD_PRE_CACHE_COUNT
import com.metrolist.shared.playback.PLAYBACK_PRE_CACHE_DELAY_MS
import com.metrolist.shared.playback.PlaybackCrossfadeState
import com.metrolist.shared.playback.PlaybackErrorContext
import com.metrolist.shared.playback.PlaybackFailure
import com.metrolist.shared.playback.PlaybackFailureCategory
import com.metrolist.shared.playback.PlaybackFailureClassifier
import com.metrolist.shared.playback.PlaybackFailureSkipBudget
import com.metrolist.shared.playback.PlaybackNetworkRecovery
import com.metrolist.shared.playback.PlaybackRecoveryAction
import com.metrolist.shared.playback.PlaybackRecoveryBudget
import com.metrolist.shared.playback.PlaybackRecoveryPolicy
import com.metrolist.shared.playback.PlaybackSeekSource
import com.metrolist.shared.playback.QueueRemoval
import com.metrolist.shared.playback.TokenlessStreamRenewal
import com.metrolist.shared.playback.VideoFrame
import com.metrolist.shared.playback.VideoPlayerStats
import com.metrolist.shared.playback.asManuallyAddedQueueItem
import com.metrolist.shared.playback.audioQualityOf
import com.metrolist.shared.playback.automaticSleepTimerStart
import com.metrolist.shared.playback.automix.Automix
import com.metrolist.shared.playback.enqueueOrStartQueue
import com.metrolist.shared.playback.enqueueSongs
import com.metrolist.shared.playback.ffmpeg.DirectPlaybackCache
import com.metrolist.shared.playback.ffmpeg.isAudioOutputUnavailable
import com.metrolist.shared.playback.findPlaybackHttpStatusCode
import com.metrolist.shared.playback.hasSameStructure
import com.metrolist.shared.playback.isAtPlaylistEnd
import com.metrolist.shared.playback.isMixingTransition
import com.metrolist.shared.playback.isRecommendationGeneratedQueueSource
import com.metrolist.shared.playback.mixingPair
import com.metrolist.shared.playback.nextOfflineQueueIndex
import com.metrolist.shared.playback.observePlaybackCheckpoints
import com.metrolist.shared.playback.playbackAudioQuality
import com.metrolist.shared.playback.playbackCrossfadeDurationMs
import com.metrolist.shared.playback.randomShuffleStartIndex
import com.metrolist.shared.playback.shouldPlayAfterSongChange
import com.metrolist.shared.playback.shouldSkipAfterPlaybackFailure
import com.metrolist.shared.playback.songsShareAlbum
import com.metrolist.shared.playback.sponsorblock.observeSponsorBlockSkipping
import com.metrolist.shared.playlist.PlaylistSave
import com.metrolist.shared.scrobble.ScrobbleManager
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.MixedPlaylists
import com.metrolist.shared.settings.ResumeOnOpenMode
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.PodcastLibrary
import com.metrolist.shared.state.PodcastPlaybackProgress
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.ui.sound.MetroEasterEggState
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.utils.XdgUtils
import com.metrolist.shared.youtube.extraction.models.toContentHints
import com.metrolist.shared.youtube.playback.JvmPlaybackNetworkMonitor
import com.metrolist.shared.youtube.playback.PlaybackErrorMessages
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import com.metrolist.shared.youtube.playback.PlaybackResource
import com.metrolist.shared.youtube.playback.WebPoTokenHealth
import com.metrolist.shared.youtube.playback.formatPlaybackLogDetails
import com.metrolist.shared.youtube.playback.matchingLiveState
import com.metrolist.shared.youtube.playback.playbackErrorResource
import com.metrolist.shared.youtube.playback.playbackSessionIdentityFingerprint
import com.metrolist.shared.youtube.playback.startsWithTokenlessAudio
import com.metrolist.shared.youtube.playback.throwableDiagnostics
import com.metrolist.shared.youtube.playback.toPlaybackLogDetails
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.getString
import org.koin.core.context.GlobalContext
import java.io.File
import java.lang.ref.WeakReference
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val WINDOWS_ABSOLUTE_PATH = Regex("^[A-Za-z]:[\\\\/].*")
private val URI_SCHEME_PREFIX = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

internal fun validatedLocalMediaUrl(
    value: String?,
    relativeTo: Path? = null,
): String? {
    val raw = value?.trim()?.takeIf(String::isNotEmpty) ?: return null
    if (raw.startsWith("//") || raw.startsWith("\\\\")) return null
    return runCatching {
        val path =
            when {
                WINDOWS_ABSOLUTE_PATH.matches(raw) || URI_SCHEME_PREFIX.find(raw) == null -> {
                    relativeTo?.resolve(raw) ?: Path.of(raw)
                }

                else -> {
                    val uri = URI(raw)
                    if (!uri.scheme.equals("file", ignoreCase = true) || !uri.authority.isNullOrEmpty()) return null
                    Path.of(uri)
                }
            }
        val canonical = path.toRealPath()
        canonical.takeIf { Files.isRegularFile(it) }?.toUri()?.toString()
    }.getOrNull()
}

internal fun localPlaybackResource(
    videoId: String,
    hints: ContentHints,
): PlaybackResource? {
    val uri = validatedLocalMediaUrl(hints.endpointParams ?: videoId.takeIf { it.startsWith("file:") }) ?: return null
    return PlaybackResource(
        videoId = videoId,
        url = uri,
        headers = emptyMap(),
        loudnessDb = null,
        expiresAt = null,
        clientName = "local",
        profileId = "device-file",
    )
}

internal fun shouldRequestDesktopVideo(
    showVideoViewer: Boolean,
    showVideoFullscreen: Boolean,
    isVideoSong: Boolean,
    synchronizedPlayback: Boolean = false,
    videoPlaybackEnabled: Boolean = true,
): Boolean = videoPlaybackEnabled && (showVideoViewer || showVideoFullscreen) && (isVideoSong || !synchronizedPlayback)

internal fun shouldRefreshVideoForManualRequest(
    isVideoAvailable: Boolean,
    currentResourceHasVideo: Boolean,
): Boolean = !isVideoAvailable || !currentResourceHasVideo

internal fun hasFreshVideoResource(
    resource: PlaybackResource?,
    now: Instant,
): Boolean = resource?.hasVideo == true && resource.expiresAt?.let { it > now + 60.seconds } != false

internal fun counterpartPlaybackPosition(
    positionMs: Long,
    positionMap: CounterpartPositionMap?,
    switchToVideo: Boolean,
): Long =
    when {
        positionMap == null -> positionMs
        switchToVideo -> positionMap.mapPosition(positionMs)
        else -> positionMap.reversed().mapPosition(positionMs)
    }

internal fun shouldCommitVideoCounterpartResolution(
    requestedSongId: String,
    currentSongId: String?,
    requestedGeneration: Long,
    currentGeneration: Long,
    requestedPlaybackInstanceId: Long,
    currentPlaybackInstanceId: Long,
): Boolean =
    requestedSongId == currentSongId && requestedGeneration == currentGeneration &&
        requestedPlaybackInstanceId == currentPlaybackInstanceId

internal fun shouldSwitchToCounterpartAudio(
    songId: String,
    resource: PlaybackResource,
): Boolean = resource.videoId == songId && resource.musicVideoId != null

internal fun originalAudioResource(
    songId: String,
    resource: PlaybackResource?,
): PlaybackResource? = resource?.takeIf { it.videoId == songId && it.musicVideoId == null }

internal fun shouldResolveOriginalAudio(
    songId: String,
    resource: PlaybackResource,
    retainedSongId: String?,
): Boolean = shouldSwitchToCounterpartAudio(songId, resource) && retainedSongId != songId

internal data class AttestationRecoveryScope(
    val playbackGeneration: Long,
    val sessionGeneration: Long,
    val videoId: String,
    val profileId: String,
)

internal class DesktopAttestationRecoveryTracker(
    private val retryWindowMs: Long = 120_000L,
) {
    private val refreshTimes = mutableMapOf<AttestationRecoveryScope, Long>()

    fun action(
        category: PlaybackFailureCategory,
        scope: AttestationRecoveryScope?,
        nowMs: Long,
        defaultAction: PlaybackRecoveryAction,
    ): PlaybackRecoveryAction {
        refreshTimes.entries.removeAll { (key, refreshedAtMs) ->
            nowMs - refreshedAtMs !in 0 until retryWindowMs ||
                (
                    scope != null &&
                        (key.playbackGeneration != scope.playbackGeneration || key.sessionGeneration != scope.sessionGeneration)
                )
        }
        return if (
            category == PlaybackFailureCategory.SABR_ATTESTATION &&
            scope != null &&
            refreshTimes.containsKey(scope) &&
            defaultAction == PlaybackRecoveryAction.REFRESH_TOKEN
        ) {
            PlaybackRecoveryAction.RETRY_CLIENT
        } else {
            defaultAction
        }
    }

    fun recordRefresh(
        scope: AttestationRecoveryScope,
        nowMs: Long,
    ) {
        refreshTimes[scope] = nowMs
    }

    fun clear() {
        refreshTimes.clear()
    }
}

internal fun isTokenlessSabrAttestationFailure(
    category: PlaybackFailureCategory,
    resource: PlaybackResource?,
): Boolean =
    category == PlaybackFailureCategory.SABR_ATTESTATION &&
        resource?.sabrBootstrap?.let { it.poToken?.isNotEmpty() != true } == true

internal fun desktopStreamRecoveryHints(
    hints: ContentHints,
    resource: PlaybackResource?,
    category: PlaybackFailureCategory,
    action: PlaybackRecoveryAction,
): ContentHints {
    if (category == PlaybackFailureCategory.URL_EXPIRED) return hints
    val retryHints =
        hints.copy(
            playbackClientOverrideId =
                resource
                    ?.profileId
                    ?.let(PlaybackClientCatalog::manifestIdFromProfileId)
                    ?.takeIf {
                        action == PlaybackRecoveryAction.REFRESH_TOKEN && !isTokenlessSabrAttestationFailure(category, resource) &&
                            !WebPoTokenHealth.tokensRejected()
                    },
        )
    return if (category == PlaybackFailureCategory.SABR_ATTESTATION) {
        retryHints.copy(sabrFirst = false)
    } else {
        retryHints
    }
}

internal fun desktopPlaybackSabrFirst(
    hints: ContentHints,
    forceDirect: Boolean,
    devtoolsPlaybackSelection: String,
): Boolean =
    !forceDirect &&
        (hints.sabrFirst || devtoolsPlaybackSelection == PlaybackClientCatalog.SABR_FIRST_ID)

internal fun canUseDesktopVideoResource(
    song: SongItem?,
    resource: PlaybackResource?,
    synchronizedPlayback: Boolean,
): Boolean =
    song != null && resource != null &&
        (!synchronizedPlayback || (song.isVideoSong && (resource.musicVideoId ?: resource.videoId) == song.id))

internal fun retainedAnimatedCoverUrl(
    previousSongId: String?,
    nextSongId: String?,
    previousAlbumId: String?,
    nextAlbumId: String?,
    animatedCoverUrl: String?,
    animatedCoversEnabled: Boolean,
): String? =
    animatedCoverUrl.takeIf {
        animatedCoversEnabled &&
            previousSongId != null &&
            previousSongId == nextSongId &&
            previousAlbumId == nextAlbumId
    }

internal fun resolvedAnimatedCoverUrl(
    currentTrack: SongItem?,
    animatedCoverUrl: String?,
    animatedCoverSongId: String?,
): String? = animatedCoverUrl.takeIf { currentTrack?.id != null && currentTrack.id == animatedCoverSongId }

data class ListenTogetherPlaybackRequest(
    val song: SongItem,
    val queue: List<SongItem> = emptyList(),
    val startIndex: Int = 0,
)

internal fun deviceConnectCanReusePlayback(
    localQueue: MusicQueueSnapshot,
    incomingQueue: MusicQueueSnapshot,
    currentSongId: String?,
    ready: Boolean,
    currentResourceId: String? = currentSongId,
): Boolean {
    if (!ready || currentSongId == null || currentResourceId != currentSongId ||
        currentSongId != incomingQueue.displayedItems.getOrNull(incomingQueue.currentIndex)?.id
    ) {
        return false
    }

    fun MusicQueueSnapshot.withoutAccountTokens() =
        copy(
            displayedItems = displayedItems.map { it.copy(libraryAddToken = null, libraryRemoveToken = null) },
            originalItems = originalItems.map { it.copy(libraryAddToken = null, libraryRemoveToken = null) },
        )
    return localQueue.withoutAccountTokens() == incomingQueue.withoutAccountTokens()
}

internal fun MusicPlayer.setPlaying(playing: Boolean) {
    if (playing) resume() else pause()
}

object PlayerState {
    private val _explicitPlaybackGeneration = MutableStateFlow(0L)
    val playbackCommands = _explicitPlaybackGeneration.asStateFlow()
    val explicitPlaybackGeneration: Long
        get() = _explicitPlaybackGeneration.value
    private val _playbackReplacementGeneration = AtomicLong(0L)
    val playbackReplacementGeneration: Long
        get() = _playbackReplacementGeneration.get()

    fun reserveExplicitPlaybackGeneration(): Long {
        _playbackReplacementGeneration.incrementAndGet()
        return _explicitPlaybackGeneration.updateAndGet { it + 1 }
    }

    fun reserveQueueAdditionGeneration(): Long {
        _explicitPlaybackGeneration.updateAndGet { it + 1 }
        return _playbackReplacementGeneration.get()
    }

    private val _listenTogetherPlaybackRequests = MutableSharedFlow<ListenTogetherPlaybackRequest>(extraBufferCapacity = 1)
    val listenTogetherPlaybackRequests: SharedFlow<ListenTogetherPlaybackRequest> = _listenTogetherPlaybackRequests.asSharedFlow()
    private val database by lazy { GlobalContext.get().get<MusicDatabase>() }
    private val musicVideoResolver by lazy { GlobalContext.get().get<MusicVideoResolver>() }
    private val scope = CoroutineScope(Dispatchers.Main + Job())
    private val castNetworkAddresses = ::systemCastNetworkAddresses
    val castManager =
        JvmCastManager(
            scope = scope,
            discoveryFactory = { JmDnsCastDiscovery(castNetworkAddresses) },
            localAddresses = castNetworkAddresses,
            appVersion = BuildConfig.APP_VERSION,
        )
    private val playbackNetworkMonitor =
        JvmPlaybackNetworkMonitor(
            scope,
            playbackUrl = { player.currentPlaybackResource.value?.networkUrl },
        ) { if (!networkRecoveryActive) player.invalidateActiveStreamForNetworkChange() }

    @Volatile private var networkRecoveryActive = false
    private var interruptedNetworkPlaybackInstanceId: Long? = null
    var isReconnecting by mutableStateOf(false)
        private set
    private var lastBlockedAutoSkipSongId: String? = null
    private val failureSkipBudget = PlaybackFailureSkipBudget()
    private val attestationRecovery = DesktopAttestationRecoveryTracker()
    private const val REPORTING_TAG = "DeviceConnectReporting"
    private const val DISCORD_CLOCK_TOLERANCE_MS = 250L
    private const val TRANSITION_PREPARATION_LEAD_MS = 30_000L
    private const val DIRECT_RENEWAL_SETUP_TIMEOUT_MS = 10_000L

    private data class PlaybackFetchResult(
        val resource: PlaybackResource? = null,
        val failure: Throwable? = null,
    )

    private data class PlaybackPreCacheSelection(
        val currentSongId: String?,
        val upcomingSongIds: List<String>,
        val reached: Boolean,
        val connected: Boolean,
        val enabled: Boolean,
        val audioQuality: String,
    )

    private val playbackTransitions = DesktopPlaybackTransitions(scope)
    internal val playbackTransitionGeneration: Long get() = playbackTransitions.generation
    private var playbackTransitionJob: Job?
        get() = playbackTransitions.job
        set(job) {
            playbackTransitions.job = job
            val generation = playbackTransitionGeneration
            job?.invokeOnCompletion {
                scope.launch {
                    if (playbackTransitionJob === job && isCurrentPlaybackTransition(generation)) isPlaybackResolving = false
                }
            }
        }
    private var automaticCacheJob: Job? = null
    private var preCacheJob: Job? = null

    private val completedCachePlaybackInstanceId = MutableStateFlow(0L)
    private var automaticCacheAllowedForCurrentTrack = true
    private val restoration = DesktopPlaybackRestoration()
    private var initialRecommendationsGeneration: Long? = null
    private val enrichedAlbums = linkedMapOf<String, AlbumTiny>()
    private val enrichedCounterparts = linkedMapOf<String, SongItem>()
    private var pendingResumePosition: Pair<String, Long>? = null
    private var restoredWasPlaying = false
    private var pendingAutoResumeJob: Job? = null

    private val dependenciesReady = CompletableDeferred<Unit>()
    private val sessionReady = CompletableDeferred<Unit>()

    fun onDependenciesReady() {
        dependenciesReady.complete(Unit)
    }

    fun onSessionReady() {
        sessionReady.complete(Unit)
    }

    private fun clearPendingResumePrompt() {
        showContinuePlaybackPrompt = false
        restoredWasPlaying = false
        pendingAutoResumeJob?.cancel()
        pendingAutoResumeJob = null
    }

    fun dismissContinuePlaybackPrompt() {
        clearPendingResumePrompt()
        persistPlaybackState(flushPodcast = false)
    }

    private var appliedDeviceQueue: Triple<String, Long, String>? = null
    private val playbackStatePersistence = PlaybackStatePersistence()
    private val playbackStateWrites =
        PlaybackStateWriteQueue(scope, persist = { write ->
            playbackStatePersistence.persist(
                snapshot = write.snapshot,
                positionMs = write.positionMs,
                repeatMode = write.repeatMode,
                finite = write.finite,
                explicitRadioQueue = write.explicitRadioQueue,
                recommendationsLocked = write.recommendationsLocked,
                title = write.title,
                wasPlaying = write.wasPlaying,
                mixingOrigin = write.mixingOrigin,
                force = write.force,
            )
        })
    private val podcastProgress =
        PodcastPlaybackProgress(
            scope,
            save = { song, position, duration, metadata ->
                PodcastLibrary.updatePlaybackPosition(database, song, position, duration, metadata)
            },
            onError = { Logger.e("PlayerState", "Failed to persist podcast progress", it) },
        )
    private val deviceConnect get() = DesktopDeviceConnect.manager.remote

    @Volatile
    internal var externalReportingEnabled = true
    private val syncSession by lazy { DesktopDeviceConnectSession(queue) { deviceConnect } }

    @Volatile private var pendingExplicitRadioRequest = false

    @Volatile private var explicitRadioRequestGeneration = 0L

    @Volatile private var deviceRadioBootstrapJob: Job? = null
    private var deviceRadioBootstrapPending = false
    private var deviceRadioBootstrapGeneration = -1L
    private var deviceRadioBootstrapSessionId: String? = null

    @Volatile private var deviceRadioBootstrapRetryJob: Job? = null
    private var controllerPlayback: DcLocalPlaybackState? = null
    private var controllerTrackRevision: Long? = null
    private var controllerPlaybackProvisional = false
    internal val confirmedControllerPlayback: DcLocalPlaybackState?
        get() = controllerPlayback.takeUnless { controllerPlaybackProvisional }

    private val deviceConnectPlayback =
        object : DeviceConnectPlaybackPort {
            override fun onRemoteSelection() {
                reserveExplicitPlaybackGeneration()
            }

            override fun onExplicitRadioRequest() {
                explicitRadioRequestGeneration++
                pendingExplicitRadioRequest = true
                deviceRadioBootstrapJob?.cancel()
            }

            override val canStartDefaultPlayback: Boolean get() = castManager.state.value.status == CastConnectionStatus.DISCONNECTED

            override suspend fun snapshot(): DcLocalPlaybackState =
                withContext(Dispatchers.Main) {
                    controllerPlayback?.let { return@withContext it.copy(positionMs = player.currentPlaybackPositionMs()) }
                    DcLocalPlaybackState(
                        queue = queue.snapshots.value,
                        title = syncSession.title,
                        repeatMode = DcRepeatMode.valueOf(repeatMode.name),
                        playing = if (deviceConnect.isActive) syncSession.desiredPlaying else player.wantsPlayback,
                        positionMs = pendingResumePosition?.second ?: player.currentPlaybackPositionMs(),
                        durationMs = if (pendingResumePosition != null) playbackDuration.value else player.duration.value,
                        speed = if (deviceConnect.isActive) syncSession.baseSpeed else player.playbackSpeed(),
                        pitch = player.playbackPitch.value,
                        volume = localVolume,
                        ready =
                            player.playbackReady && player.loadFailure.value == null &&
                                (!deviceConnect.isActive || syncSession.ready),
                        finite = syncSession.finite,
                        explicitRadioQueue = syncSession.explicitRadioQueue,
                        recommendationsLocked = syncSession.recommendationsLocked,
                        canExtendQueue = currentTrack?.let(::canLoadRecommendations) == true,
                        scrobbleSession = scrobbleManager.session(),
                    )
                }

            override suspend fun apply(
                snapshot: DcPlaybackSnapshot,
                positionMs: Long,
                shouldCommit: () -> Boolean,
            ) {
                applyDeviceConnectSnapshot(snapshot, positionMs, shouldCommit)
            }

            override suspend fun skipsFailedTrack(error: Throwable): Boolean =
                skipsFailedDeviceTrack(PlaybackFailureClassifier.fromThrowable(error), wantsPlayback = true)

            override suspend fun setControllerPlayback(
                playback: DcLocalPlaybackState?,
                provisional: Boolean,
            ) = withContext(Dispatchers.Main) {
                val previousControllerPlayback = confirmedControllerPlayback
                controllerPlaybackProvisional = provisional && playback != null
                if (playback != null) {
                    if (externalReportingEnabled) return@withContext
                    if (controllerPlayback == null) {
                        beginPlaybackTransition(allowAutomaticCache = false)
                        stopVideo()
                    }
                    isPlaybackResolving = !playback.ready && playback.playbackError == null
                    val previousQueue = controllerPlayback?.queue
                    val trackRevision = deviceConnect.trackRevision
                    val queueReplaced = previousQueue != playback.queue
                    if (queueReplaced) {
                        checkDeviceMixingOrigin(playback)
                        queue.restore(playback.queue)
                        shuffleEnabled = playback.queue.isShuffled
                        queueChanged(persist = false)
                    }
                    localRepeatMode = RepeatMode.valueOf(playback.repeatMode.name)
                    syncSession.applyPlayback(playback)
                    syncSession.setReady(false)
                    desiredPlayback.value = playback.playing
                    val track = playback.queue.displayedItems.getOrNull(playback.queue.currentIndex)
                    val previousTrack = previousQueue?.let { it.displayedItems.getOrNull(it.currentIndex) }
                    if (previousTrack?.id != track?.id || (queueReplaced && controllerTrackRevision != trackRevision)) {
                        updateCurrentTrack(track)
                    } else if (previousTrack != track) {
                        updateTrackMetadata(track, startArtworkFetch = true)
                    }
                    controllerTrackRevision = trackRevision
                }
                if (playback == null && controllerPlayback != null) {
                    controllerTrackRevision = null
                    isPlaybackResolving = false
                    desiredPlayback.value = false
                }
                if (playback != null) {
                    deviceRadioBootstrapPending =
                        playback.explicitRadioQueue &&
                        !playback.finite &&
                        !playback.recommendationsLocked &&
                        playback.queue.displayedItems.size == 1
                    if (!deviceRadioBootstrapPending) deviceRadioBootstrapJob?.cancel()
                }
                // Compare against the running clock before the new snapshot resets its anchor.
                val positionChanged =
                    playback != null && playback.playing && playback.ready &&
                        abs(playback.positionMs - player.currentPlaybackPositionMs()) >= DISCORD_CLOCK_TOLERANCE_MS * playback.speed
                controllerPlayback = playback
                remoteVolume = playback?.volume
                volumeState.value = volume
                player.setControllerPlayback(playback)
                if (playback == null || provisional) {
                    if (previousControllerPlayback != null) DiscordRpcManager.clear()
                } else {
                    val stateChanged = previousControllerPlayback?.copy(positionMs = playback.positionMs) != playback
                    if (stateChanged || positionChanged) DiscordRpcState.updateDiscordRpc()
                    if (stateChanged || (!playback.playing && previousControllerPlayback?.positionMs != playback.positionMs)) {
                        persistPlaybackState()
                    }
                }
                if (playback != null) {
                    scrobbleManager.setReportingEnabled(false, player.currentSong.value, playback.playing, playback.scrobbleSession)
                }
            }

            override suspend fun setPlaying(playing: Boolean) =
                withContext(Dispatchers.Main) {
                    setPlayingFromSync(playing)
                }

            override suspend fun seekTo(positionMs: Long) =
                withContext(Dispatchers.Main) {
                    seekToPositionInternal(positionMs)
                }

            override suspend fun setVolume(volume: Float) =
                withContext(Dispatchers.Main) {
                    applyVolumeLevel(volume)
                }

            override suspend fun setSpeed(speed: Float) =
                withContext(Dispatchers.Main) {
                    applyPlaybackSpeed(speed)
                }

            override suspend fun setAudioOutputEnabled(enabled: Boolean) =
                withContext(Dispatchers.Main) {
                    syncSession.setAudioOutputEnabled(enabled)
                    updateVideoAudioRouting()
                }

            override suspend fun extendQueue(
                shouldCommit: () -> Boolean,
                acceptCandidate: (DcLocalPlaybackState) -> Boolean,
            ): DcLocalPlaybackState? =
                withContext(Dispatchers.Main) {
                    if (!shouldCommit()) return@withContext null
                    loadRecommendations(
                        candidateLimit = 6,
                        playImmediately = false,
                        shouldCommit = shouldCommit,
                        acceptCandidate = { candidate -> acceptCandidate(snapshot().copy(queue = candidate)) },
                    )
                    snapshot().takeIf { shouldCommit() }
                }

            override suspend fun acknowledge(snapshot: DcPlaybackSnapshot) =
                withContext(Dispatchers.Main) {
                    if (syncSession.sessionId == null) {
                        syncSession.setReady(
                            deviceConnectCanReusePlayback(
                                queue.snapshots.value,
                                snapshot.playback.queue,
                                player.currentSong.value?.id,
                                player.playbackReady && player.loadFailure.value == null,
                                player.currentPlaybackResource.value?.let { it.musicVideoId ?: it.videoId } ?: player.currentSong.value?.id,
                            ),
                        )
                    }
                    syncSession.acknowledge(snapshot)
                }

            override fun setExternalReportingEnabled(
                enabled: Boolean,
                session: DcScrobbleSession?,
            ) {
                val reportingChanged = externalReportingEnabled != enabled
                externalReportingEnabled = enabled
                if (reportingChanged) Logger.i(REPORTING_TAG, "platform reporting enabled=$enabled")
                player.setExternalReportingEnabled(enabled)
                val song = player.currentSong.value
                scrobbleManager.setReportingEnabled(enabled, song, player.isAudible, session)
                if (!enabled) {
                    if (reportingChanged) DiscordRpcManager.clear()
                } else {
                    if (reportingChanged) resetPlaybackTimeTracking(song)
                    DiscordRpcState.updateDiscordRpc()
                }
            }
        }

    suspend fun release() {
        withContext(Dispatchers.Main) {
            // A fading-out song's scrobble is queued before the scope that would finish it is cancelled.
            scrobbleManager.finishFadingOutSession()
            runCatching { finalizeHistory(close = true) }.exceptionOrNull()?.let {
                Logger.e("PlayerState", "Failed to record final listening session", it)
            }
            val preserveStoredSession = restoration.stop()
            runCatching { if (!preserveStoredSession && !controllerPlaybackProvisional) flushPlaybackState() }.exceptionOrNull()?.let {
                Logger.e("PlayerState", "Failed to persist final playback state", it)
            }
        }
        deviceConnect.detach(deviceConnectPlayback)
        ListenTogetherState.close()
        playbackTransitionJob?.cancel()
        videoModeRequestJob?.cancel()
        val _ = runCatching { video.close() }
        castTimerVolume.setGain(castManager.state.value, 1f)?.let { castManager.setVolume(it) }
        castManager.release()
        playbackNetworkMonitor.stop()
        scope.coroutineContext[Job]?.cancelAndJoin()
    }

    private fun beginPlaybackTransition(
        allowAutomaticCache: Boolean = true,
        resumePosition: Pair<String, Long>? = null,
        preservePreparedNext: Boolean = false,
        preserveCast: Boolean = false,
        preserveCurrent: Boolean = false,
    ): Long {
        val generation = playbackTransitions.begin()
        clearAutomaticSleepTimerPendingStart()
        if (preserveCurrent) return generation
        MetroEasterEggState.markSkip(backwardDestination = null)
        flushPodcastProgress()
        pendingResumePosition = resumePosition
        radio.cancelPrefetch()
        isPlaybackResolving = true
        restoration.invalidate()
        automaticCacheAllowedForCurrentTrack = allowAutomaticCache
        automaticCacheJob?.cancel()
        if (!preservePreparedNext) transitions.cancel()
        attestationRecovery.clear()
        video.resetCrashRecovery()
        video.discardSource()
        showPlayerError = false
        playerErrorMessage = ""
        playerErrorDetails = ""
        if (castManager.state.value.status != CastConnectionStatus.DISCONNECTED &&
            (!preserveCast || !castManager.state.value.isConnected)
        ) {
            scope.launch { castManager.disconnect() }
        }
        return generation
    }

    internal fun isCurrentPlaybackTransition(generation: Long): Boolean = generation == playbackTransitionGeneration

    private suspend fun <T> withTrackedPlaybackTransition(
        generation: Long,
        keepPendingReplay: () -> Boolean,
        block: suspend () -> T,
    ): T =
        try {
            withContext(Dispatchers.IO) { block() }
        } finally {
            if (!keepPendingReplay()) history.cancelReplay(generation)
            scope.launch {
                if (isCurrentPlaybackTransition(generation)) {
                    isPlaybackResolving = false
                    playbackTransitions.finish(generation)
                }
            }
        }

    val player =
        MusicPlayer(
            playbackCacheCapture = SongCacheManager::capturePlayback,
            playbackCompleteStream = SongCacheManager::openCapturedPlayback,
        ).apply { setPreferredDevice(Settings.shared.audioOutputDevice.ifEmpty { null }) }
    val queue = MusicQueue()
    internal val playbackConnected = MutableStateFlow(true)
    internal val desiredPlayback = MutableStateFlow(false)
    private val localQueueRemovalPlaybackIntents = mutableListOf<Pair<WeakReference<QueueRemoval>, Boolean>>()
    var currentTrack: SongItem? by mutableStateOf(null)
        private set
    var currentTrackOccurrenceId: String? by mutableStateOf(null)
        private set
    private val artwork = DesktopAnimatedArtwork(scope)
    val animatedCoverSongId: String? get() = artwork.animatedCoverSongId
    val animatedCoverUrl: String? get() = artwork.animatedCoverUrl

    val currentArtworkUrl: String? get() = currentTrack?.previewThumbnailUrl
    internal var artworkPreview by mutableStateOf(PlayerArtworkPreview())
        private set
    var isPlaying by mutableStateOf(false)
        private set
    private var isPlaybackResolving by mutableStateOf(false)
    private var isPlaybackStalled by mutableStateOf(false)
    val isPlaybackLoading: Boolean get() = isPlaybackResolving || isPlaybackStalled
    var bufferedProgress by mutableStateOf(0f)
        private set
    internal val playbackUiVisible = playbackWindowVisibility().stateIn(scope, SharingStarted.Eagerly, false)
    internal val mediaPositionDiscontinuities = MutableSharedFlow<Long>(extraBufferCapacity = 1)
    val playbackPosition = MutableStateFlow(0L)
    val playbackBufferedPosition = MutableStateFlow(0L)
    val playbackDuration = MutableStateFlow(0L)
    private var localVolume by Settings.shared::volume
    private var remoteVolume by mutableStateOf<Float?>(null)
    val volume: Float get() = remoteVolume ?: localVolume
    internal val volumeState = MutableStateFlow(volume)
    var previousVolume by Settings.shared::previousVolume
    var crossfadeEnabled by Settings.shared::crossfadeEnabled
    var crossfadeDuration by Settings.shared::crossfadeDuration
    val isCrossfading: Boolean get() = transitions.isCrossfading
    val mix: StateFlow<PlaybackCrossfadeState<SongItem>?> get() = transitions.mix
    private val transitions by lazy {
        DesktopQueueTransitions(
            scope,
            player,
            queue,
            video,
            fetch = { fetchPlaybackResource(it) },
            onSongChanged = { song, resource, previousSongId ->
                if (previousSongId == song.id && externalReportingEnabled) {
                    // A repeated song fading into itself still keeps its outgoing occurrence's session.
                    player.fadingOutSongId.value?.takeIf { it == song.id }?.let {
                        player.fadingOutPlayedSampler(it)?.let { playedMs -> scrobbleManager.detachFadingOutSession(it, playedMs) }
                    }
                    scrobbleManager.onPlayerStateChanged(player.isAudible, song, newPlayback = true)
                }
                updateCurrentTrack(song, startArtworkFetch = true)
                if (!resource.hasVideo) attachBackgroundVideoResource(song, playbackTransitionGeneration)
            },
            onUnconsumedEof = { skipNext(fromEOF = true) },
            episodeResumePosition = { song, duration -> podcastResumePosition(song, duration) ?: 0L },
            allowed = { !sleepTimerStopAfterCurrentSong && repeatMode != RepeatMode.ONE && !deviceConnect.isActive },
            mixingOriginFor = ::mixingOriginFor,
            mixingPair = { from, to ->
                mixingOrigin?.let { database.dao().mixingPair(it, from, to) }
            },
        )
    }

    val isExpanded: Boolean get() = UiState.playerPresentation.isExpanded
    var isFullscreen: Boolean
        get() = UiState.playerPresentation.isFullscreen
        set(value) {
            UiState.playerPresentation.isFullscreen = value
        }
    var shuffleEnabled by Settings.shared::shuffleEnabled

    /** The playlist the queue started from when it was played in the playlist's own order; see [isMixingTransition]. */
    var mixingOrigin: String? by mutableStateOf(null)
        private set

    private val mixedPlaylist by derivedStateOf {
        mixingOrigin?.takeIf { Automix.isSupported && MixedPlaylists.isMixed(it) }
    }

    internal val isMixingPlaylist get() = mixedPlaylist != null

    private fun mixingOriginFor(next: SongItem): String? =
        mixingOrigin?.takeIf { origin ->
            !ListenTogetherState.listenTogetherManager.isInRoom.value &&
                isMixingTransition(origin, queue.shuffleEnabled.value, currentTrack, next) { it == mixedPlaylist }
        }

    private var localRepeatMode by mutableStateOf(RepeatMode.OFF)
    var repeatMode: RepeatMode
        get() = localRepeatMode
        set(value) {
            if (deviceConnect.intercept(DcPlaybackCommand(DcPlaybackAction.REPEAT, repeatMode = DcRepeatMode.valueOf(value.name)))) return
            if (isListenTogetherGuest()) return
            localRepeatMode = value
            transitions.queueChanged()
            if (value == RepeatMode.ALL) {
                radio.reset()
                transitions.cancel()
                queue.removeAt(
                    queue.items.value.indices
                        .filter { index ->
                            index != queue.currentIndex.value &&
                                queue.items.value[index]
                                    .queueSourceTitle
                                    .isRecommendationGeneratedQueueSource()
                        }.toSet(),
                )
                queueChanged()
            }
        }
    var isSubtitleActive by mutableStateOf(false)

    private val video =
        DesktopVideoLifecycle(
            scope,
            player,
            queue,
            status = {
                DesktopVideoPlaybackStatus(
                    currentTrack,
                    playbackTransitionGeneration,
                    ::keepsCanonicalMedia,
                    isPlaying,
                    volume,
                    syncSession.audioOutputEnabled,
                    isVideoPresented,
                )
            },
            onUnavailable = {
                val manualRequestFailed = manualVideoSongId == currentTrack?.id && manualVideoSongId != null
                markVideoUnavailable()
                if (manualRequestFailed) {
                    UiState.showVideoViewer = false
                    UiState.showVideoFullscreen = false
                    scope.launch {
                        reportPlayerError(getString(Res.string.music_video_unavailable))
                    }
                }
            },
            fetchSource = { song, wantVideo ->
                fetchPlaybackResource(song.id, song.toContentHints().copy(wantVideo = wantVideo), song = song)
            },
        )
    val videoFrame: VideoFrame? get() = video.videoFrame
    val isVideoAvailable: Boolean get() = video.isVideoAvailable
    val isVideoResolving: Boolean get() = video.isVideoResolving
    val isVideoActive: Boolean get() = video.isVideoActive
    private var videoWindowVisible by mutableStateOf(false)
    private val isVideoPresented: Boolean
        get() =
            Settings.shared.musicVideoPlaybackEnabled && !deviceConnect.isFollowing && currentTrack != null &&
                shouldPresentDesktopVideo(videoWindowVisible, UiState.showVideoViewer, UiState.showVideoFullscreen, isExpanded)

    internal fun setVideoWindowVisible(visible: Boolean) {
        videoWindowVisible = visible
    }

    val mvPositionMap: CounterpartPositionMap? get() = video.mvPositionMap
    val mvVideoId: String? get() = video.mvVideoId
    val mvResolutionFailedForSong: String? get() = video.mvResolutionFailedForSong
    private val videoPlaybackResource: PlaybackResource? get() = video.videoPlaybackResource
    private var videoModeRequestJob: Job? = null
    private var videoModeRequestId = 0L
    private var manualVideoSongId: String? = null

    private fun startVideo(
        force: Boolean = false,
        startMs: Long? = null,
        resetRecovery: Boolean = true,
    ) {
        if (!deviceConnect.isFollowing) video.startVideo(force, startMs, resetRecovery)
    }

    private fun stopVideo() = video.stopVideo()

    private fun updateVideoAudioRouting(level: Float = volume) = video.updateVideoAudioRouting(level)

    fun getVideoStats(): VideoPlayerStats = video.getVideoStats()

    fun copyVideoDebugInfo() = video.copyVideoDebugInfo()

    fun toggleVideoViewer() {
        if (deviceConnect.isFollowing || !Settings.shared.musicVideoPlaybackEnabled) return
        if (UiState.showVideoViewer) {
            closeVideoViewer()
            return
        }
        val song = currentTrack ?: return
        val resource = videoPlaybackResource ?: player.currentPlaybackResource.value ?: return
        if (!isVideoAvailable || !hasFreshVideoResource(resource, Clock.System.now())) {
            refreshVideoForViewer(song)
            return
        }
        UiState.showVideoViewer = true
        scope.launch {
            val attached =
                if (shouldSwitchToCounterpartAudio(song.id, resource)) {
                    video.switchToVideoAudio(song, resource)
                } else if (player.currentPlaybackResource.value?.hasVideo == true) {
                    true
                } else {
                    player.attachVideoResource(resource)
                }
            if (!attached) {
                if (
                    currentTrack?.id == song.id &&
                    (UiState.showVideoViewer || UiState.showVideoFullscreen)
                ) {
                    refreshVideoForViewer(song)
                }
                return@launch
            }
            if (!UiState.showVideoViewer && !UiState.showVideoFullscreen) return@launch
            LyricsState.retimeCurrentLyricsIfPossible()
            startVideo()
        }
    }

    fun requestVideoMode() {
        if (deviceConnect.isFollowing || !Settings.shared.musicVideoPlaybackEnabled) return
        val song = currentTrack ?: return
        if (song.id.startsWith("local_")) return
        if (
            !shouldRefreshVideoForManualRequest(
                isVideoAvailable = isVideoAvailable,
                currentResourceHasVideo =
                    hasFreshVideoResource(
                        videoPlaybackResource ?: player.currentPlaybackResource.value,
                        Clock.System.now(),
                    ),
            )
        ) {
            toggleVideoViewer()
            return
        }
        if (keepsCanonicalMedia()) {
            selectVideoMode(song, playbackTransitionGeneration)
        } else {
            manualVideoSongId = song.id
            refreshVideoForViewer(song)
        }
    }

    private fun refreshVideoForViewer(song: SongItem) {
        video.setResolving(true)
        UiState.showVideoViewer = true
        video.setVideoResource(null)
        attachBackgroundVideoResource(song, playbackTransitionGeneration)
    }

    internal fun keepsCanonicalMedia(): Boolean = deviceConnect.isActive || ListenTogetherState.listenTogetherManager.isInRoom.value

    internal suspend fun resolveVideoCounterpartForLyrics(song: SongItem): Pair<String?, CounterpartPositionMap?> =
        video.resolveCounterpartForLyrics(song)

    private fun selectVideoMode(
        song: SongItem,
        generation: Long,
        resolvedVideo: MusicVideoResult.Found? = null,
    ) {
        val sessionId = deviceConnect.state.value.sessionId
        val queueRevision = deviceConnect.queueRevision
        val trackRevision = deviceConnect.trackRevision
        val playbackInstanceId = player.currentPlaybackInstanceId
        val queueIndex = queue.currentIndex.value
        videoModeRequestJob?.cancel()
        val requestId = ++videoModeRequestId

        fun isCurrentRequest(): Boolean =
            Settings.shared.musicVideoPlaybackEnabled && requestId == videoModeRequestId && isCurrentPlaybackTransition(generation) &&
                sessionId == deviceConnect.state.value.sessionId

        fun isCurrentSource(): Boolean =
            isCurrentRequest() && player.currentPlaybackInstanceId == playbackInstanceId &&
                currentTrack?.id == song.id && queue.currentIndex.value == queueIndex

        videoModeRequestJob =
            scope.launch {
                video.setResolving(true)
                try {
                    val resolved =
                        resolvedVideo ?: if (song.isVideoSong || song.isPodcast) {
                            MusicVideoResult.Found(song.id)
                        } else {
                            withContext(Dispatchers.IO) { musicVideoResolver.resolveMusicVideo(song) } as? MusicVideoResult.Found
                        }
                    if (!isCurrentSource()) return@launch
                    val target =
                        if (resolved?.videoId == song.id) {
                            song
                        } else {
                            resolved?.let {
                                withContext(Dispatchers.IO) { GlobalYouTubeRepository.instance.getSongMetadata(it.videoId) }
                            }
                        }
                    if (!isCurrentSource()) return@launch
                    if (target == null || resolved == null) {
                        reportPlayerError(getString(Res.string.playback_error_no_music_video))
                        return@launch
                    }
                    val positionMs = player.currentPlaybackPositionMs()
                    val mappedPosition = resolved.positionMap?.mapPosition(positionMs) ?: positionMs
                    if (target.id != song.id &&
                        deviceConnect.intercept(
                            DcPlaybackCommand(
                                DcPlaybackAction.REPLACE_CURRENT,
                                songs = listOf(target),
                                positionMs = mappedPosition,
                                expectedTrackRevision = trackRevision,
                            ),
                            expectedQueueRevision = queueRevision,
                            expectedSessionId = sessionId,
                        )
                    ) {
                        UiState.showVideoViewer = true
                        return@launch
                    }
                    if (target.id != song.id && isListenTogetherGuest()) return@launch
                    val resource =
                        withContext(Dispatchers.IO) {
                            fetchPlaybackResource(target.id, target.toContentHints().copy(wantVideo = true), song = target)
                        }
                    if (!isCurrentSource()) return@launch
                    if (resource == null || !resource.hasVideo || (resource.musicVideoId ?: resource.videoId) != target.id) {
                        reportPlayerError(getString(Res.string.playback_error_no_music_video))
                        return@launch
                    }
                    if (target.id != song.id) {
                        if (deviceConnect.isActive || isListenTogetherGuest()) return@launch
                        val playing = player.wantsPlayback
                        val currentPosition = player.currentPlaybackPositionMs()
                        val targetPosition = resolved.positionMap?.mapPosition(currentPosition) ?: currentPosition
                        val prepared =
                            withContext(Dispatchers.IO) {
                                player.playRecovered(
                                    song = target,
                                    resource = resource,
                                    positionMs = targetPosition,
                                    resumePlayback = playing,
                                    shouldCommit = {
                                        isCurrentRequest() && currentTrack?.id == song.id && queue.currentIndex.value == queueIndex &&
                                            !deviceConnect.isActive && !isListenTogetherGuest()
                                    },
                                    replaceCurrentQueueItem = true,
                                )
                            }
                        if (!prepared || !isCurrentRequest()) return@launch
                        queue.replaceCurrent(target)
                        queueChanged()
                        updateCurrentTrack(target, startArtworkFetch = true)
                        desiredPlayback.value = playing
                        ListenTogetherState.listenTogetherManager.publishHostPlaybackChange(trackChanged = true)
                    } else {
                        if (!player.attachVideoResource(resource)) return@launch
                    }
                    UiState.showVideoViewer = true
                    video.setAvailability(true)
                    video.setCounterpart(target.id, resolved.positionMap)
                    LyricsState.retimeCurrentLyricsIfPossible()
                    startVideo(force = true)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (isCurrentRequest()) showPlaybackFetchError(error)
                } finally {
                    if (requestId == videoModeRequestId) video.setResolving(false)
                }
            }
    }

    fun closeVideoViewer() {
        videoModeRequestId++
        videoModeRequestJob?.cancel()
        video.setResolving(false)
        video.resetCrashRecovery()
        UiState.showVideoViewer = false
        UiState.showVideoFullscreen = false
        stopVideo()
        LyricsState.restoreOriginalLyricsIfRetimed()
        video.restoreOriginalAudioSource()
    }

    private suspend fun onTrackPlaybackStarted(
        song: SongItem,
        resource: PlaybackResource,
        generation: Long,
        startedPlaying: Boolean = true,
    ) {
        if (deviceConnect.isActive && !deviceConnect.isFollowing) {
            syncSession.setPlaying(startedPlaying)
            syncSession.setReady(true)
            desiredPlayback.value = startedPlaying
            deviceConnect.localStateChanged(trackChanged = true)
        }
        if (resource.hasVideo) {
            withContext(Dispatchers.Main) {
                video.setVideoResource(resource)
                video.setAvailability(true)
                if (song.isVideoSong || UiState.showVideoViewer || UiState.showVideoFullscreen || isVideoActive) {
                    LyricsState.retimeCurrentLyricsIfPossible()
                }
                if (startedPlaying && (UiState.showVideoViewer || UiState.showVideoFullscreen || isVideoActive)) {
                    startVideo()
                }
            }
        } else {
            if (resource.isSabr) {
                withContext(Dispatchers.Main) { markVideoUnavailable() }
            } else {
                attachBackgroundVideoResource(song, generation)
            }
        }
        startAutomaticSleepTimerIfPending()
    }

    internal fun markVideoUnavailable() {
        manualVideoSongId = null
        video.markUnavailable()
    }

    fun toggleExpandedMode() {
        if (isExpanded) exitExpanded() else enterExpanded()
    }

    fun enterExpanded() {
        UiState.playerPresentation.enterExpanded()
        UiState.isPlayerExpanded = true
    }

    fun exitExpanded() {
        UiState.isPlayerExpanded = false
        UiState.playerPresentation.exitExpanded()
    }

    fun toggleFullscreenVideo() {
        UiState.playerPresentation.toggleFullscreenVideo()
        UiState.isPlayerExpanded = isExpanded
        if (UiState.showVideoFullscreen) {
            if (!isVideoActive && !UiState.showVideoViewer) requestVideoMode()
        } else {
            closeVideoViewer()
        }
    }

    fun closeFullscreenPlayer() {
        UiState.playerPresentation.closePlayer()
        UiState.isPlayerExpanded = isExpanded
    }

    private val recommendationHistory = RadioRecommendationHistory()
    private val radio = DesktopQueueRadio(scope, queue, ::queueChanged, recommendationHistory = recommendationHistory)

    var swapPlayerControls by Settings.shared::swapPlayerControls
    var animatedGradient by Settings.shared::animatedGradient

    var showPlayerError by mutableStateOf(false)
    var showContinuePlaybackPrompt by mutableStateOf(false)
    var playerErrorMessage by mutableStateOf("")
        private set
    var playerErrorDetails by mutableStateOf("")
        private set

    private fun reportPlayerError(
        message: String,
        error: Throwable? = null,
        failure: PlaybackFailure? = null,
    ) {
        playerErrorMessage = message
        // Offline mode explains itself, so the refused requests are no use to the user.
        val explained = PlaybackNetworkStateStore.blocked.value || (error == null && failure == null)
        playerErrorDetails = if (explained) "" else playbackErrorDetails(error, failure)
        showPlayerError = true
    }

    private suspend fun Flow<PlaybackFailure>.collectUntilResumed(recover: suspend (PlaybackFailure) -> Unit) =
        collect { failure ->
            PlaybackNetworkRecovery.untilResumed(
                positionMs = player::currentPlaybackPositionMs,
                keepStream = { failure.playbackInstanceId?.let(player::keepResumedStream) == true },
            ) { recover(failure) }
        }

    private fun canAdvanceAfterFailure(): Boolean =
        !isListenTogetherGuest() && !deviceConnect.isFollowing &&
            (
                queue.peekNext() != null || (repeatMode == RepeatMode.ALL && queue.items.value.isNotEmpty()) ||
                    queue.currentItem()?.let(::canLoadRecommendations) == true
            ) &&
            if (deviceConnect.isActive) {
                deviceConnect.canSkipFailedTrack
            } else {
                failureSkipBudget.canAdvance(playbackTransitionGeneration, explicitPlaybackGeneration)
            }

    private fun skipsFailedTracks(wantsPlayback: Boolean = playbackTransitions.playbackIntent(desiredPlayback.value)): Boolean =
        shouldSkipAfterPlaybackFailure(
            Settings.shared.autoSkipNextOnError,
            wantsPlayback,
            PlaybackNetworkStateStore.current.connected,
            repeatMode == RepeatMode.ONE,
            sleepTimerStopAfterCurrentSong,
        )

    // Offline mode moves on to a saved song regardless of the setting for skipping broken ones.
    private fun skipsToSavedSong(category: PlaybackFailureCategory): Boolean =
        PlaybackNetworkStateStore.blocked.value && PlaybackNetworkRecovery.handles(category) &&
            savedQueueIndex(backward = false) != null

    private suspend fun skipsFailedDeviceTrack(
        category: PlaybackFailureCategory,
        wantsPlayback: Boolean,
    ): Boolean =
        withContext(Dispatchers.Main) {
            wantsPlayback && (skipsToSavedSong(category) || skipsFailedTracks(wantsPlayback = true))
        }

    private fun handleTerminalPlaybackFailure(category: PlaybackFailureCategory) {
        if (deviceConnect.isActive && !deviceConnect.isFollowing) {
            // The session owns the queue, so it decides what follows and tells the controllers.
            val wantsPlayback = syncSession.desiredPlaying
            deviceConnect.playbackFailed { skipsFailedDeviceTrack(category, wantsPlayback) }
            syncSession.setReady(false)
            transitions.cancel()
            player.pause()
            isPlaybackResolving = false
            return
        }
        val skipsToSavedSong = desiredPlayback.value && skipsToSavedSong(category)
        if (skipsToSavedSong) showPlayerError = false
        val advance =
            canAdvanceAfterFailure() && (skipsToSavedSong || skipsFailedTracks()) &&
                failureSkipBudget.tryAdvance(playbackTransitionGeneration, explicitPlaybackGeneration)
        val generation = playbackTransitionGeneration
        clearAutomaticSleepTimerPendingStart()
        transitions.cancel()
        player.pause()
        isPlaybackResolving = false
        if (advance) {
            scope.launch {
                if (isCurrentPlaybackTransition(generation)) skipNext(fromFailure = true)
            }
        }
    }

    private suspend fun fetchSelectedPlaybackResource(
        song: SongItem,
        generation: Long,
        canCommit: () -> Boolean = { true },
    ): PlaybackResource? {
        var failure: Throwable? = null
        val resolved = AtomicReference<PlaybackResource?>(null)
        var delivered = false
        val resource =
            try {
                if (castManager.state.value.isConnected) {
                    withContext(Dispatchers.Main) {
                        castPlayback
                            .resolveTrack(song, onFailure = { failure = it }) {
                                isCurrentPlaybackTransition(generation) && canCommit()
                            }?.also(resolved::set)
                    }
                } else {
                    fetchPlaybackResourceWhenReachable(
                        song,
                        isCurrent = { isCurrentPlaybackTransition(generation) && canCommit() },
                        onFailure = { failure = it },
                    )
                }.also { delivered = true }
            } finally {
                if (!delivered) resolved.get()?.discardCastTemporaryFile()
            }
        if (resource == null) {
            withContext(Dispatchers.Main) {
                if (isCurrentPlaybackTransition(generation) && canCommit()) {
                    player.beginPendingPlayback(song)
                    updateCurrentTrack(song, startArtworkFetch = true)
                    reportPlayerError(
                        failure?.let { playbackFetchErrorMessage(it) } ?: getString(Res.string.playback_error_track_unavailable),
                        failure,
                    )
                    handleTerminalPlaybackFailure(PlaybackFailureClassifier.fromThrowable(failure))
                }
            }
        }
        return resource
    }

    private suspend fun fetchSelectedPlaybackResourceOnIo(
        song: SongItem,
        generation: Long,
        canCommit: () -> Boolean = { true },
    ): PlaybackResource? {
        val resolved = AtomicReference<PlaybackResource?>(null)
        var delivered = false
        return try {
            withContext(Dispatchers.IO) {
                fetchSelectedPlaybackResource(song, generation, canCommit)?.also(resolved::set)
            }.also { delivered = true }
        } finally {
            if (!delivered) resolved.get()?.discardCastTemporaryFile()
        }
    }

    private fun playbackErrorDetails(
        error: Throwable?,
        failure: PlaybackFailure?,
    ): String {
        val details =
            buildMap {
                currentTrack?.let {
                    put("videoId", it.id)
                    putAll(it.toPlaybackLogDetails())
                }
                player.currentPlaybackResource.value?.let { putAll(it.toPlaybackLogDetails()) }
                failure?.let { putAll(it.toPlaybackLogDetails()) }
                putAll(throwableDiagnostics(error))
            }
        return PlaybackErrorMessages.describe(error) + "\n\n" + formatPlaybackLogDetails(details).trimIndent()
    }

    val likedSongs: List<SongItem>
        get() = SongLikeState.likedSongs.value
    private val library = DesktopPlaybackLibrary(scope, database = { database })
    val userPlaylists get() = library.userPlaylists
    val userPlaylistMembership get() = library.userPlaylistMembership
    val isUserPlaylistsLoading get() = library.isUserPlaylistsLoading
    var showAddToPlaylistSongs: List<SongItem>
        get() = library.showAddToPlaylistSongs
        set(value) {
            library.showAddToPlaylistSongs = value
        }

    var showAddToPlaylistSong: SongItem?
        get() = library.showAddToPlaylistSong
        set(value) {
            library.showAddToPlaylistSong = value
        }

    internal val scrobbleManager = ScrobbleManager(scope)

    private fun refreshCurrentTrackOccurrenceId(track: SongItem?) {
        currentTrackOccurrenceId =
            track?.let { song ->
                queue.state.value
                    .let { state -> state.entries.getOrNull(state.currentIndex) }
                    ?.takeIf { it.song.id == song.id }
                    ?.key
                    ?.toString()
                    ?: song.id
            }
    }

    internal fun updateCurrentTrack(
        newTrack: SongItem?,
        startArtworkFetch: Boolean = true,
    ) {
        refreshCurrentTrackOccurrenceId(newTrack)
        updateTrackMetadata(newTrack, startArtworkFetch)
    }

    private fun updateTrackMetadata(
        newTrack: SongItem?,
        startArtworkFetch: Boolean,
    ) {
        val nextTrack = newTrack?.let(SongMetadataState::apply)
        if (currentTrack?.id != nextTrack?.id) {
            playbackDuration.value =
                if (!castManager.state.value.isConnected && player.currentSong.value?.id == nextTrack?.id) {
                    player.duration.value.takeIf { it > 0L } ?: ((nextTrack?.duration ?: 0L) * 1000L)
                } else {
                    (nextTrack?.duration ?: 0L) * 1000L
                }
        }
        currentTrack = nextTrack
        if (nextTrack == null) DiscordRpcManager.clear()
        artworkPreview = artworkPreview.forTrack(currentTrack?.id, currentArtworkUrl)
        artwork.updateTrack(currentTrack, startArtworkFetch)
    }

    init {
        scope.launch { playbackUiVisible.collect(player::setProgressUiVisible) }
        scope.launch { playbackUiVisible.collect(DiscordRpcManager::setForeground) }
        scope.launch {
            player.isPlaying.collect { playing ->
                if (playing) startAutomaticSleepTimerIfPending()
            }
        }
        scope.launch {
            combine(
                castManager.state,
                deviceConnect.state,
                ListenTogetherState.listenTogetherManager.isInRoom,
                ListenTogetherState.listenTogetherManager.role,
            ) { cast, _, _, _ ->
                cast.isConnected ||
                    deviceConnect.isFollowing ||
                    ListenTogetherState.listenTogetherManager.isGuestPlaybackLocked
            }.distinctUntilChanged()
                .collect { remote ->
                    if (remote) {
                        clearAutomaticSleepTimerPendingStart()
                        if (sleepTimerAutomatic) clearSleepTimer()
                    }
                }
        }
        scope.launch {
            observeSponsorBlockSkipping(
                currentSong = player.currentSong,
                currentPosition = player.currentPosition,
                duration = player.duration,
                isPlaying = player.isPlaying,
                enabled = snapshotFlow { Settings.shared.sponsorBlockEnabled },
                canSeek = {
                    Settings.shared.sponsorBlockEnabled && !castManager.state.value.isConnected &&
                        !isListenTogetherGuest() && !deviceConnect.isFollowing
                },
                seekTo = { seekToPosition(it, userAction = false) },
                onSkipped = {
                    scope.launch { AppState.snackbarHostState.showSnackbar(getString(Res.string.sponsorblock_skipped)) }
                },
            )
        }
        scope.launch {
            snapshotFlow { Settings.shared.songCacheEnabled }.distinctUntilChanged().collect { enabled ->
                if (!enabled) {
                    automaticCacheJob?.cancel()
                    withContext(Dispatchers.IO) { SongCacheManager.cancelPendingCache(clearSessionCaptures = false) }
                }
            }
        }
        scope.launch {
            combine(
                DiscordRpcManager.accessTokenFlow.map { it != null }.distinctUntilChanged(),
                DiscordRpcManager.settingsRevision,
                snapshotFlow { Settings.shared.enableDiscordIntegration to Settings.shared.discordRpcShowArtistIcon },
            ) { _, _, (enabled, _) -> enabled }.collect { enabled ->
                DiscordRpcState.onTrackChanged(currentTrack, scope)
                if (enabled) DiscordRpcState.updateDiscordRpc() else DiscordRpcManager.clear()
            }
        }
        scope.launch {
            snapshotFlow { ComposeTrayManager.windowVisible }.collect(playbackNetworkMonitor::setForegroundActive)
        }
        playbackNetworkMonitor.setPlaybackActive(false)
        playbackNetworkMonitor.start()
        scope.launch {
            combine(player.playbackStateChanges, player.currentPlaybackResource) { _, resource ->
                player.wantsPlayback && resource != null && resource.clientName != "local"
            }.distinctUntilChanged().collect(playbackNetworkMonitor::setPlaybackActive)
        }
        scope.launch {
            SongMetadataState.revision.collectLatest {
                currentTrack?.let {
                    updateTrackMetadata(it, startArtworkFetch = false)
                    DiscordRpcState.updateDiscordRpc()
                }
            }
        }
        scope.launch {
            snapshotFlow {
                Settings.shared.audioNormalization to Settings.shared.loudnessLevel
            }.collectLatest { updateVideoAudioRouting() }
        }
        scope.launch {
            player.currentPlaybackResource.collectLatest { updateVideoAudioRouting() }
        }
        updateVideoAudioRouting()
        val playbackSpeed = Settings.shared.playbackSpeed.coerceIn(0.5f, 2f)
        player.setPlaybackSpeed(playbackSpeed)
        video.setPlaybackSpeed(playbackSpeed)
        player.setPlaybackPitch(Settings.shared.playbackPitch.coerceIn(0.5f, 2f))

        // Initialize UiState here: creating its states inside the snapshotFlow read snapshot throws.
        UiState.showVideoViewer
        scope.launch {
            snapshotFlow { isVideoPresented }.collect { video.updateVisibility() }
        }
        scope.launch {
            snapshotFlow {
                val song = currentTrack
                val isVideoContext =
                    song != null &&
                        (song.isVideoSong || isVideoActive || UiState.showVideoViewer || UiState.showVideoFullscreen)
                Triple(song?.id, isVideoContext, mvVideoId)
            }.distinctUntilChanged()
                .collectLatest {
                    LyricsState.syncLyricsOffsetForVideoMode()
                }
        }

        scope.launch {
            player.loadFailure.collectLatest { failure ->
                if (failure != null) {
                    val resource = player.currentPlaybackResource.value
                    PlaybackErrorReporter.report(
                        failure = failure,
                        context =
                            PlaybackErrorContext(
                                stage = failure.stage,
                                videoId = currentTrack?.id,
                                clientName = resource?.clientName,
                                profileId = resource?.profileId,
                                recovered = false,
                            ),
                    )
                    reportPlayerError(
                        if (failure.cause?.isAudioOutputUnavailable() ==
                            true
                        ) {
                            getString(Res.string.error_audio_output_unavailable)
                        } else {
                            failure.message
                        },
                        failure.cause,
                        failure,
                    )
                    PlaybackEventLog.error(
                        PlaybackEventKind.PLAYER,
                        "Terminal load failure (${failure.stage}): ${failure.message}. ${PlaybackErrorMessages.describe(failure.cause)}",
                        videoId = currentTrack?.id ?: failure.videoId,
                        clientName = resource?.clientName,
                        profileId = resource?.profileId,
                        details =
                            buildMap {
                                put("stage", failure.stage)
                                failure.sourceName?.let { put("sourceName", it) }
                                failure.code?.let { put("code", it) }
                                failure.sabrFailureKind?.let { put("sabrKind", it.name) }
                                put("playbackPositionMs", failure.playbackPositionMs.toString())
                                resource?.let { putAll(it.toPlaybackLogDetails()) }
                                currentTrack?.let { putAll(it.toPlaybackLogDetails()) }
                            },
                        error = failure.cause,
                    )
                } else if (isPlaybackResolving || player.playbackReady) {
                    showPlayerError = false
                }
            }
        }

        scope.launch {
            TokenlessStreamRenewal.observe(
                player.currentPlaybackResource,
                player.currentPosition,
                isActive = {
                    player.wantsPlayback && !isPlaybackResolving && !transitions.isCrossfading &&
                        !castManager.state.value.isConnected &&
                        !deviceConnect.isFollowing && !networkRecoveryActive
                },
            ) { resource ->
                val song = player.currentSong.value ?: return@observe false
                val resolver = GlobalYouTubeRepository.streamResolver ?: return@observe false
                val instance = player.currentPlaybackInstanceId
                val generation = playbackTransitionGeneration
                val isCurrent = {
                    isCurrentPlaybackTransition(generation) && player.currentPlaybackInstanceId == instance &&
                        player.currentPlaybackResource.value === resource && !transitions.isCrossfading && !isPlaybackResolving &&
                        !castManager.state.value.isConnected && !deviceConnect.isFollowing
                }
                TokenlessStreamRenewal.renew(
                    resource,
                    player::currentPlaybackPositionMs,
                    isCurrent,
                    resolve = { excluded ->
                        resolver.resolveRemote(
                            song.id,
                            song
                                .toContentHints(
                                    wantVideo =
                                        resource.musicVideoId != null ||
                                            (
                                                resource.hasVideo &&
                                                    (UiState.showVideoViewer || UiState.showVideoFullscreen || isVideoActive)
                                            ),
                                ).copy(playbackClientOverrideId = null),
                            playbackAudioQuality(),
                            song,
                            refresh = true,
                            excludedProfiles = excluded,
                        )
                    },
                ) { fresh ->
                    withContext(Dispatchers.IO) {
                        val context = currentCoroutineContext()
                        player.playRecovered(
                            song,
                            fresh,
                            positionMs = player.currentPlaybackPositionMs(),
                            resumePlayback = player.wantsPlayback,
                            handoffPosition = { it },
                            shouldCommit = { context.isActive && isCurrent() },
                            recoveryPlaybackInstanceId = instance,
                            warmReplacement = true,
                        )
                    }
                }
            }
        }

        // A direct URL rejected mid-song (typically a web PO token YouTube stops honouring after the first
        // megabyte) is found by the read-ahead long before playback reaches it. Resolve a replacement then,
        // so the download continues on the new URL instead of the song stopping when the buffer runs out.
        player.directStreamRenewal = renewal@{ failed, track, action, onConfigurationRefreshed ->
            val resolver = GlobalYouTubeRepository.streamResolver ?: return@renewal null
            // Keep the failed stream's video intent only while video presentation is active.
            val hints =
                desktopStreamRecoveryHints(
                    track.toContentHints(
                        wantVideo =
                            failed.musicVideoId != null ||
                                (
                                    failed.hasVideo &&
                                        (UiState.showVideoViewer || UiState.showVideoFullscreen || isVideoActive)
                                ),
                    ),
                    failed,
                    PlaybackFailureCategory.CDN_FORBIDDEN,
                    action,
                )
            val excludedProfiles =
                withTimeoutOrNull(DIRECT_RENEWAL_SETUP_TIMEOUT_MS) {
                    if (action == PlaybackRecoveryAction.RELOAD_PLAYER_CONFIG) {
                        resolver.refreshPlayerConfigAfterStreamRejection()
                        onConfigurationRefreshed()
                        emptySet()
                    } else {
                        resolver.reportPlaybackFailure(
                            failed.videoId,
                            failed.clientName,
                            403,
                            failed.profileId,
                            hints,
                            PlaybackFailureCategory.CDN_FORBIDDEN,
                        )
                        setOf(failed.profileId)
                    }
                } ?: return@renewal null
            resolver.resolveRemote(
                failed.videoId,
                hints,
                playbackAudioQuality(),
                sourceSong = track,
                refresh = true,
                excludedProfiles = excludedProfiles,
            )
        }

        scope.launch {
            player.streamFailure.collectUntilResumed collect@{ failure ->
                val failedVideoId = failure.videoId
                val failedPlaybackInstanceId = failure.playbackInstanceId ?: return@collect
                if (!transitions.acceptsPlaybackEvent(failedPlaybackInstanceId) ||
                    interruptedNetworkPlaybackInstanceId == failedPlaybackInstanceId
                ) {
                    return@collect
                }
                val track =
                    transitions.failedOutgoingTrack(failedVideoId, failedPlaybackInstanceId)
                        ?: if (failedVideoId != null) {
                            player.currentSong.value?.takeIf { it.id == failedVideoId } ?: return@collect
                        } else {
                            currentTrack ?: return@collect
                        }
                val videoId = track.id
                val incompleteCachedAudio = failure.cause is IncompleteCachedAudioException
                if (incompleteCachedAudio) withContext(Dispatchers.IO) { SongCacheManager.discardCachedSong(videoId) }
                if (!PlaybackRecoveryPolicy.canRecover(failure)) {
                    reportPlayerError(failure.message, failure.cause, failure)
                    handleTerminalPlaybackFailure(failure.category)
                    player.finishInterruptedPlayback(failedPlaybackInstanceId, failure.playbackPositionMs)
                    return@collect
                }

                val generation = playbackTransitionGeneration
                val collectorContext = currentCoroutineContext()
                val completedBefore = player.currentPlaybackReachedEnd

                // A song whose last moments are missing can finish during its recovery, which leaves nothing to recover.
                fun isCurrentRecovery() =
                    collectorContext.isActive && isCurrentPlaybackTransition(generation) &&
                        player.currentPlaybackInstanceId == failedPlaybackInstanceId && currentTrack?.id == videoId &&
                        (completedBefore || !player.currentPlaybackReachedEnd)
                val resolver = GlobalYouTubeRepository.streamResolver ?: return@collect
                var resource = player.currentPlaybackResource.value
                var hints =
                    track.toContentHints(
                        wantVideo =
                            resource?.musicVideoId != null ||
                                (
                                    resource?.hasVideo == true &&
                                        (UiState.showVideoViewer || UiState.showVideoFullscreen || isVideoActive)
                                ),
                    )
                val playbackError = failure.cause ?: IllegalStateException(failure.message)
                var recoveryError = playbackError
                var category =
                    failure.category.takeUnless { it == PlaybackFailureCategory.UNKNOWN }
                        ?: PlaybackFailureClassifier.fromThrowable(recoveryError)
                // Any exclusion resolves remote-only, so recovery never reopens a cached file that could not be deleted yet.
                val excludedProfiles = if (incompleteCachedAudio) mutableSetOf(CACHED_AUDIO_PROFILE_ID) else mutableSetOf()
                var budget =
                    (player.recoveryBudget ?: PlaybackRecoveryBudget.starting(System.nanoTime() / 1_000_000L))
                        .forPlaybackFailure(failure.playbackPositionMs, System.nanoTime() / 1_000_000L, category)
                var attempts = 0
                var pendingResource: PlaybackResource? = null

                while (
                    !(failure.isMediaSourceFailure && category == PlaybackFailureCategory.NETWORK) &&
                    isCurrentRecovery()
                ) {
                    var resolvedResource = pendingResource ?: player.takeRecoveryResource(failedPlaybackInstanceId, ::isCurrentRecovery)
                    pendingResource = null
                    if (!isCurrentRecovery()) return@collect
                    if (resolvedResource == null) {
                        val recoveryNowMs = System.nanoTime() / 1_000_000L
                        val decision =
                            player.decideRecovery(
                                playbackInstanceId = failedPlaybackInstanceId,
                                category = category,
                                nowMs = recoveryNowMs,
                                resource = resource,
                                positionMs = failure.playbackPositionMs,
                                duringRecovery = attempts > 0,
                            ) ?: break
                        budget = decision.budget
                        val attestationScope =
                            if (category == PlaybackFailureCategory.SABR_ATTESTATION) {
                                resource?.profileId?.let {
                                    AttestationRecoveryScope(
                                        playbackGeneration = generation,
                                        sessionGeneration = GlobalYouTube.playbackSessionGeneration,
                                        videoId = videoId,
                                        profileId = it,
                                    )
                                }
                            } else {
                                null
                            }
                        val action =
                            attestationRecovery.action(
                                category = category,
                                scope = attestationScope,
                                nowMs = recoveryNowMs,
                                defaultAction = decision.action,
                            )
                        if (action == PlaybackRecoveryAction.NONE) {
                            pendingResource = player.takeRecoveryResource(failedPlaybackInstanceId, ::isCurrentRecovery)
                            if (pendingResource != null) continue
                            if (!isCurrentRecovery()) return@collect
                            break
                        }
                        attempts++

                        val shouldReportProfileFailure =
                            resource != null &&
                                action != PlaybackRecoveryAction.RELOAD_PLAYER_CONFIG &&
                                (
                                    category == PlaybackFailureCategory.CDN_FORBIDDEN ||
                                        category == PlaybackFailureCategory.SABR_PROTOCOL ||
                                        category == PlaybackFailureCategory.SABR_ATTESTATION ||
                                        action == PlaybackRecoveryAction.RETRY_CLIENT
                                )
                        if (shouldReportProfileFailure) {
                            resolver.reportPlaybackFailure(
                                videoId = videoId,
                                clientName = resource.clientName,
                                responseCode = recoveryError.findPlaybackHttpStatusCode(),
                                profileId = resource.profileId,
                                hints = hints,
                                category = category,
                            )
                            if (category != PlaybackFailureCategory.URL_EXPIRED) {
                                excludedProfiles += resource.profileId
                            }
                        }

                        resolvedResource =
                            if (
                                action == PlaybackRecoveryAction.RETRY_SAME_URL ||
                                action == PlaybackRecoveryAction.REBUILD_RENDERER
                            ) {
                                resource
                            } else if (budget.requestsRemaining <= 0) {
                                null
                            } else {
                                budget = player.consumeRecoveryRequest(failedPlaybackInstanceId) ?: continue
                                when (action) {
                                    PlaybackRecoveryAction.REFRESH_TOKEN -> {
                                        resolver.invalidateAttestation()
                                        attestationScope?.let { attestationRecovery.recordRefresh(it, recoveryNowMs) }
                                    }

                                    PlaybackRecoveryAction.RELOAD_PLAYER_CONFIG -> {
                                        resolver.refreshPlayerConfigAfterStreamRejection()
                                    }

                                    PlaybackRecoveryAction.INVALIDATE_NETWORK -> {
                                        resolver.invalidateNetworkScope(PlaybackNetworkStateStore.current)
                                    }

                                    else -> {}
                                }
                                // Music video streams fail in ways their audio does not, so the last request asks for the audio alone.
                                val requestHints = if (budget.requestsRemaining <= 0) hints.copy(wantVideo = false) else hints
                                val retryHints = desktopStreamRecoveryHints(requestHints, resource, category, action)
                                try {
                                    withContext(Dispatchers.IO) {
                                        val excluded =
                                            excludedProfiles +
                                                PlaybackRecoveryPolicy.recoveryExclusions(
                                                    category,
                                                    resource,
                                                    failure.playbackPositionMs,
                                                    action,
                                                )
                                        if (excluded.isEmpty()) {
                                            resolver.refresh(videoId, retryHints, playbackAudioQuality(), sourceSong = track)
                                        } else {
                                            resolver.resolveRemote(
                                                videoId,
                                                retryHints.copy(playbackClientOverrideId = null),
                                                playbackAudioQuality(),
                                                sourceSong = track,
                                                refresh = true,
                                                excludedProfiles = excluded,
                                            )
                                        }
                                    }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (error: Exception) {
                                    recoveryError = error
                                    category = PlaybackFailureClassifier.fromThrowable(error)
                                    if (hints.wantVideo && category == PlaybackFailureCategory.PLAYABILITY) {
                                        hints = hints.copy(wantVideo = false)
                                    }
                                    PlaybackRecoveryPolicy.retainCurrentResourceAfterFailedRefresh(action, resource)
                                }
                            }
                    }
                    budget = player.recoveryBudget ?: budget
                    val nextResource = resolvedResource ?: continue

                    var prepareFailure: Throwable? = null
                    val recovered =
                        withContext(Dispatchers.IO) {
                            player.playRecovered(
                                song = track,
                                resource = nextResource,
                                positionMs = player.currentPlaybackPositionMs(),
                                resumePlayback = player.wantsPlayback,
                                handoffPosition = { it },
                                shouldCommit = ::isCurrentRecovery,
                                onPrepareFailure = { prepareFailure = it },
                                retainFallback = true,
                                recoveryPlaybackInstanceId = failedPlaybackInstanceId,
                                warmReplacement =
                                    !nextResource.isLive &&
                                        (PlaybackNetworkRecovery.handles(failure, category) || resource?.isSabr == true),
                            )
                        }
                    if (recovered) {
                        showPlayerError = false
                        return@collect
                    }
                    resource = nextResource
                    recoveryError = prepareFailure ?: IllegalStateException("Refreshed stream could not be prepared")
                    category = PlaybackFailureClassifier.fromThrowable(recoveryError)
                    budget = player.recoveryBudget ?: budget
                    if (PlaybackRecoveryPolicy.requiresFreshUrl(category)) {
                        budget =
                            budget.forPlaybackFailure(
                                failure.playbackPositionMs,
                                System.nanoTime() / 1_000_000L,
                                category,
                                duringRecovery = true,
                            )
                    }
                }

                val networkFailure = PlaybackNetworkRecovery.handles(failure, category)
                if (networkFailure) {
                    networkRecoveryActive = true
                    try {
                        var recoveredPlaybackInstanceId: Long? = null
                        val recovered =
                            PlaybackNetworkRecovery.recover(
                                isCurrent = { !PlaybackNetworkStateStore.blocked.value && isCurrentRecovery() },
                                connected = { PlaybackNetworkStateStore.current.connected },
                                wantsPlayback = { player.wantsPlayback },
                                positionMs = { pendingResumePosition?.second ?: player.currentPlaybackPositionMs() },
                                onReconnecting = { isReconnecting = it },
                                connectedStallLimitMs = {
                                    if (canAdvanceAfterFailure() && skipsFailedTracks()) {
                                        PlaybackNetworkRecovery.START_STALL_LIMIT_MS
                                    } else {
                                        PlaybackNetworkRecovery.INTERRUPTED_STALL_LIMIT_MS
                                    }
                                },
                                stateChanges =
                                    merge(
                                        player.playbackStateChanges.map { Unit },
                                        PlaybackNetworkStateStore.state.map { Unit },
                                    ),
                                finishAfterDeadline = {
                                    isCurrentRecovery() && player.closeRecoveryRenewalAdmission(failedPlaybackInstanceId)
                                },
                            ) {
                                val recoveryContext = currentCoroutineContext()
                                attempts++
                                player.reopenRecoveryRenewalAdmission(failedPlaybackInstanceId)
                                try {
                                    resolver.invalidateNetworkScope(PlaybackNetworkStateStore.current)
                                    val retainedResource =
                                        pendingResource ?: player.takeRecoveryResource(failedPlaybackInstanceId) {
                                            recoveryContext.isActive && isCurrentRecovery()
                                        }
                                    pendingResource = null
                                    if (!recoveryContext.isActive || !isCurrentRecovery()) return@recover false
                                    val fresh =
                                        retainedResource ?: withContext(Dispatchers.IO) {
                                            val excluded =
                                                excludedProfiles +
                                                    PlaybackRecoveryPolicy.recoveryExclusions(
                                                        category,
                                                        resource,
                                                        failure.playbackPositionMs,
                                                    )
                                            if (excluded.isEmpty()) {
                                                resolver.refresh(videoId, hints, playbackAudioQuality(), sourceSong = track)
                                            } else {
                                                resolver.resolveRemote(
                                                    videoId,
                                                    hints.copy(playbackClientOverrideId = null),
                                                    playbackAudioQuality(),
                                                    sourceSong = track,
                                                    refresh = true,
                                                    excludedProfiles = excluded,
                                                )
                                            }
                                        }
                                    withContext(Dispatchers.IO) {
                                        player
                                            .playRecovered(
                                                song = track,
                                                resource = fresh,
                                                positionMs = pendingResumePosition?.second ?: player.currentPlaybackPositionMs(),
                                                resumePlayback = player.wantsPlayback,
                                                handoffPosition = { pendingResumePosition?.second ?: it },
                                                shouldCommit = { recoveryContext.isActive && isCurrentRecovery() },
                                                onPrepareFailure = { it?.let { error -> recoveryError = error } },
                                                retainFallback = true,
                                                recoveryPlaybackInstanceId = failedPlaybackInstanceId,
                                                warmReplacement = !fresh.isLive && pendingResumePosition == null,
                                            ).also { if (it) recoveredPlaybackInstanceId = player.currentPlaybackInstanceId }
                                    }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (error: Exception) {
                                    recoveryError = error
                                    false
                                }
                            }
                        // A commit records its instance before the attempt can be cancelled, so it still counts as recovered.
                        if (recovered || recoveredPlaybackInstanceId != null) {
                            if (!isCurrentPlaybackTransition(generation) || currentTrack?.id != videoId) return@collect
                            player.resetRecoveryBudget(
                                recoveredPlaybackInstanceId ?: return@collect,
                                System.nanoTime() / 1_000_000L,
                            )
                            interruptedNetworkPlaybackInstanceId = null
                            pendingResumePosition = null
                            showPlayerError = false
                            return@collect
                        }
                    } finally {
                        player.reopenRecoveryRenewalAdmission(failedPlaybackInstanceId)
                        networkRecoveryActive = false
                    }
                }

                if (isCurrentRecovery()) {
                    PlaybackErrorReporter.report(
                        failure =
                            if (recoveryError === playbackError) {
                                failure
                            } else {
                                failure.copy(cause = recoveryError, category = PlaybackFailureClassifier.fromThrowable(recoveryError))
                            },
                        context =
                            PlaybackErrorContext(
                                stage = "stream_retry_exhausted",
                                videoId = videoId,
                                clientName = resource?.clientName,
                                profileId = resource?.profileId,
                                recovered = false,
                                retryCount = attempts,
                                resource = resource,
                            ),
                    )
                    reportPlayerError(
                        if (recoveryError.isAudioOutputUnavailable()) {
                            getString(
                                Res.string.error_audio_output_unavailable,
                            )
                        } else if (networkFailure && PlaybackNetworkStateStore.blocked.value) {
                            getString(Res.string.playback_error_offline_mode)
                        } else {
                            failure.message
                        },
                        recoveryError,
                        failure,
                    )
                    if (networkFailure) interruptedNetworkPlaybackInstanceId = failedPlaybackInstanceId
                    val position = player.currentPlaybackPositionMs()
                    pendingResumePosition = videoId to position
                    handleTerminalPlaybackFailure(category)
                    player.finishInterruptedPlayback(failedPlaybackInstanceId, position)
                }
            }
        }

        scope.launch {
            player.currentPosition
                .map { it / 1000L * 1000L }
                .distinctUntilChanged()
                .collect { position ->
                    if (player.isPlaying.value) failureSkipBudget.observeProgress(playbackTransitionGeneration, position)
                }
        }
        scope.launch {
            player.isPlaying.collect {
                if (!deviceConnect.isActive && !isPlaybackResolving) desiredPlayback.value = player.wantsPlayback
                deviceConnect.localStateChanged()
            }
        }

        scope.launch {
            combine(
                player.isStalled,
                desiredPlayback,
                castManager.state.map { it.isConnected to it.isBuffering }.distinctUntilChanged(),
            ) { stalled, wanted, cast -> if (cast.first) cast.second else stalled && wanted }
                .collect { isPlaybackStalled = it }
        }
        scope.launch {
            snapshotFlow { isPlaybackLoading }.collect { DiscordRpcState.updateDiscordRpc() }
        }

        scope.launch {
            var wasConnected = false
            var handledEndGeneration: Long? = null
            var checkpointSeekGeneration: Long? = null
            combine(castManager.state, playbackTransitions.pendingState) { _, _ -> castManager.state.value }.collect { castState ->
                val disconnected = wasConnected && !castState.isConnected
                val connectionLost =
                    disconnected &&
                        (castState.error != null || !Settings.shared.castEnabled) &&
                        castPlayback.shouldResumeAfterDisconnect(castState)
                if (castState.isConnected && !wasConnected && sleepTimerGain < 1f) applySleepTimerGain(sleepTimerGain)
                // Presence reads the mirrored isPlaying, so it refreshes only after the write below.
                val presenceChanged =
                    castState.isConnected != wasConnected || (castState.isConnected && castState.isPlaying != isPlaying)
                wasConnected = castState.isConnected
                if (!castState.isConnected) {
                    handledEndGeneration = null
                    castTimerVolume.setGain(castState, 1f)
                    // The local audible collector ignores changes while casting, so resync history from the local player.
                    if (disconnected) history.onPlayingChanged(player.isAudible)
                }
                if (castState.isConnected) {
                    isPlaying = castState.isPlaying
                    history.onPlayingChanged(castState.isActivelyPlaying)
                    playbackPosition.value = castState.positionMs
                    playbackDuration.value = castState.durationMs
                    val requestedVolume = castTimerVolume.requestedVolume(castState)
                    localVolume = requestedVolume
                    volumeState.value = requestedVolume
                } else if (connectionLost) {
                    resumeLocalAfterCast(castState.positionMs, castState.isPlaying)
                }
                if (presenceChanged) DiscordRpcState.updateDiscordRpc()
                val checkpoint = castState.forQueueEntry(queue.state.value)
                if (checkpoint != null && (!checkpoint.isPlaying || checkpoint.seekGeneration != checkpointSeekGeneration)) {
                    persistPlaybackState(flushPodcast = false)
                }
                checkpointSeekGeneration = checkpoint?.seekGeneration
                val latest = castManager.state.value
                if (shouldHandleCastPlaybackEnd(latest, handledEndGeneration)) {
                    if (playbackTransitions.advance(latest, queue.state.value) { advanceCastQueue() }) {
                        handledEndGeneration = latest.mediaGeneration
                    }
                }
            }
        }
        scope.launch {
            combine(player.currentPosition, player.duration) { position, duration ->
                position to duration
            }.collect { (playerPosition, playerDuration) ->
                if (!castManager.state.value.isConnected) {
                    val position = pendingResumePosition?.second ?: playerPosition
                    val duration = if (pendingResumePosition != null) (queue.currentItem()?.duration ?: 0L) * 1000L else playerDuration
                    playbackPosition.value = position
                    playbackDuration.value = duration
                }
            }
        }
        scope.launch {
            // Native state changes include seek requests and completion, including automatic silence skips.
            // The cast collector refreshes presence for receiver play state changes.
            combine(
                player.playbackSpeed,
                player.duration,
                player.playbackStateChanges,
            ) { _, _, _ -> Unit }.collect {
                DiscordRpcState.updateDiscordRpc()
            }
        }
        scope.launch {
            snapshotFlow { Settings.shared.pauseListenHistory }.collect(history::onHistoryPausedChanged)
        }
        scope.launch {
            player.fadingOutSongId.collect {
                if (it != null) return@collect
                // Both finished sessions are taken at once and the write runs apart, so this collector
                // never suspends and cannot miss a later completion.
                scrobbleManager.finishFadingOutSession()
                history.takeTail()?.let { tail ->
                    scope.launch(start = CoroutineStart.ATOMIC) {
                        try {
                            recordHistoryTail(tail)
                            refreshHistory()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            Logger.e("PlayerState", "Failed to record the outgoing song's listening session", error)
                        }
                    }
                }
            }
        }
        scope.launch {
            player.isPlaying.collectLatest {
                if (castManager.state.value.isConnected) return@collectLatest
                isPlaying = it
                if (it) video.resume() else video.pause()
                DiscordRpcState.updateDiscordRpc()
                persistPlaybackState()
                if (it) rearmPendingExplicitRadioBootstrap()
            }
        }
        scope.launch {
            player.audibleChanges.collect { if (!castManager.state.value.isConnected) history.onPlayingChanged(it) }
        }
        scope.launch {
            PlaybackNetworkStateStore.state
                .map { it.connected }
                .distinctUntilChanged()
                .collect { connected ->
                    if (connected && !castManager.state.value.isConnected) rearmPendingExplicitRadioBootstrap()
                }
        }

        scope.launch {
            player.currentSong.collectLatest { song ->
                coroutineScope {
                    val previousSongId = history.currentSongId
                    val previousTrack = currentTrack

                    if (previousTrack?.id != song?.id) refreshCurrentTrackOccurrenceId(song)
                    updateTrackMetadata(song, startArtworkFetch = true)
                    DiscordRpcState.updateDiscordRpc()
                    if (previousSongId != song?.id) markVideoUnavailable()
                    song?.let {
                        player.currentPlaybackResource.value?.takeIf(PlaybackResource::hasVideo)?.let { resource ->
                            video.setVideoResource(resource)
                            video.retainOriginalAudioForCounterpart(it, resource)
                        }
                        video.setAvailability(!deviceConnect.isFollowing && (it.isVideoSong || videoPlaybackResource != null))
                        if (isVideoAvailable && (UiState.showVideoViewer || UiState.showVideoFullscreen)) startVideo()

                        if (it.isVideoSong) {
                            LyricsState.retimeCurrentLyricsIfPossible()
                            launch {
                                val s =
                                    enrichedCounterparts[it.id]
                                        ?: (musicVideoResolver.resolveMusicTrack(it) as? MusicTrackResult.Found)?.song
                                if (s != null && currentTrack?.id == it.id) {
                                    enrichedCounterparts[it.id] = s
                                    if (enrichedCounterparts.size > 64) enrichedCounterparts.remove(enrichedCounterparts.keys.first())
                                    updateTrackMetadata(
                                        currentTrack?.copy(
                                            thumbnail = s.thumbnail ?: it.thumbnail,
                                            album = s.album ?: it.album,
                                        ),
                                        startArtworkFetch = true,
                                    )
                                    DiscordRpcState.updateDiscordRpc()
                                }
                            }
                        }

                        PlaybackErrorReporter.setActivePlayback(
                            song = it,
                            resource = player.currentPlaybackResource.value?.takeIf { resource -> resource.videoId == it.id },
                        )
                    } ?: run {
                        video.setAvailability(false)
                        if (UiState.showVideoViewer || UiState.showVideoFullscreen) closeVideoViewer()
                        PlaybackErrorReporter.clearActivePlayback()
                    }
                    if (song?.id != lastBlockedAutoSkipSongId) {
                        lastBlockedAutoSkipSongId = null
                    }
                    if (song != null && isSongBlocked(song)) {
                        autoSkipBlockedSong(song.id)
                        return@coroutineScope
                    }
                    if (song != null) {
                        maybePrefetchRecommendationsForCurrentQueue(song)
                        if (previousSongId != song.id) finalizeHistory(nextSong = song)
                        DiscordRpcState.onTrackChanged(song, scope)
                        if (previousSongId != song.id || previousTrack?.id != song.id || LyricsState.currentLyricsSongId != song.id) {
                            if (LyricsState.currentLyricsSongId != song.id) {
                                LyricsState.clearLyrics()
                            }
                            val shouldFetchLyrics =
                                UiState.showLyricsDrawer ||
                                    (UiState.showVideoFullscreen && UiState.showVideoFullscreenLyrics) ||
                                    isSubtitleActive
                            if (shouldFetchLyrics && LyricsState.currentLyricsSongId != song.id) {
                                LyricsState.fetchLyrics(song)
                            }
                        }
                        if (song.album?.id.isNullOrBlank()) {
                            launch {
                                val album = enrichedAlbums[song.id] ?: GlobalYouTubeRepository.instance.resolveSongAlbum(song)
                                if (album != null && currentTrack?.id == song.id) {
                                    enrichedAlbums[song.id] = album
                                    if (enrichedAlbums.size > 64) enrichedAlbums.remove(enrichedAlbums.keys.first())
                                    updateTrackMetadata(currentTrack?.copy(album = album), startArtworkFetch = true)
                                    DiscordRpcState.updateDiscordRpc()
                                }
                            }
                        }
                        refreshHistory()
                        if (previousSongId == song.id) history.updateMetadata(song)
                    } else {
                        finalizeHistory()
                        LyricsState.clearLyrics()
                        DiscordRpcState.onTrackChanged(null, scope)
                    }
                    DiscordRpcState.updateDiscordRpc()
                    persistPlaybackState()
                }
            }
        }
        scope.launch {
            player.currentPosition.map { it / 1000L }.distinctUntilChanged().collect {
                updatePodcastProgress()
            }
        }
        scope.launch {
            combine(player.currentSong, player.isPlaying) { _, _ -> Unit }.collect { updatePodcastProgress() }
        }
        scope.launch {
            snapshotFlow { UiState.isWindowFocused }.distinctUntilChanged().collect { focused ->
                if (!focused) persistPlaybackState()
            }
        }
        scope.launch {
            combine(player.audibleChanges, player.currentSong) { audible, song ->
                audible to song
            }.collectLatest { (audible, song) ->
                if (externalReportingEnabled) {
                    player.fadingOutSongId.value?.takeIf { it != song?.id }?.let {
                        player.fadingOutPlayedSampler(it)?.let { playedMs -> scrobbleManager.detachFadingOutSession(it, playedMs) }
                    }
                    scrobbleManager.onPlayerStateChanged(audible, song)
                }
            }
        }
        scope.launch {
            combine(player.isPlaying, player.currentSong) { playing, song ->
                playing to song
            }.collectLatest { (playing, song) ->
                if (playing && song != null) {
                    player.currentPlaybackResource.value
                        ?.takeIf { it.videoId == song.id }
                        ?.let { scheduleAutomaticCache(song, it) }
                } else if (song == null) {
                    automaticCacheJob?.cancel()
                }
            }
        }
        // Complete the active direct capture early so a mid-song network outage cannot interrupt playback.
        scope.launch {
            combine(
                player.currentPlaybackResource,
                PlaybackNetworkStateStore.state.map { it.connected },
            ) { resource, connected ->
                resource?.takeIf {
                    connected && it.isDirectFile && !it.isMuxedProgressive && it.clientName != "local" &&
                        SongCacheManager.getMaxCacheSizeMB() != 0L &&
                        (
                            Settings.shared.devtoolsPlaybackClient == PlaybackClientCatalog.AUTOMATIC_ID ||
                                Settings.shared.devtoolsPlaybackClient == PlaybackClientCatalog.SABR_FIRST_ID
                        )
                }
            }.distinctUntilChanged().collectLatest { resource ->
                if (resource == null) return@collectLatest
                combine(player.isPlaying, player.currentPosition, player.duration) { playing, pos, dur ->
                    val thresholdMs = if (dur > 0L) minOf(5_000L, dur / 3L) else 5_000L
                    playing && pos >= thresholdMs
                }.first { it }
                withContext(Dispatchers.IO) { DirectPlaybackCache.complete(resource) }
            }
        }
        scope.launch {
            val preCacheReached =
                combine(
                    player.currentPosition.map { it >= PLAYBACK_PRE_CACHE_DELAY_MS }.distinctUntilChanged(),
                    player.isPlaying,
                ) { delayReached, playing -> playing && delayReached }.distinctUntilChanged()
            combine(
                preCacheReached,
                player.currentSong,
                queue.state,
                PlaybackNetworkStateStore.state.map { it.connected },
                snapshotFlow {
                    Triple(
                        repeatMode,
                        Settings.shared.devtoolsPlaybackClient == PlaybackClientCatalog.AUTOMATIC_ID ||
                            Settings.shared.devtoolsPlaybackClient == PlaybackClientCatalog.SABR_FIRST_ID,
                        Settings.shared.audioQuality,
                    )
                },
            ) { reached, song, state, connected, (mode, autoClient, audioQualitySetting) ->
                val upcomingIds =
                    if (mode == RepeatMode.ONE || state.entries.isEmpty() || state.currentIndex !in state.entries.indices) {
                        emptyList()
                    } else {
                        buildList(PLAYBACK_FORWARD_PRE_CACHE_COUNT) {
                            for (offset in 1..PLAYBACK_FORWARD_PRE_CACHE_COUNT) {
                                val rawIndex = state.currentIndex + offset
                                val index =
                                    when {
                                        rawIndex < state.entries.size -> rawIndex
                                        mode == RepeatMode.ALL && state.entries.size > 1 -> rawIndex % state.entries.size
                                        else -> continue
                                    }
                                val candidate = state.entries[index].song
                                if (candidate.id != song?.id && !candidate.isLocal && !candidate.id.startsWith("local_") &&
                                    !isSongBlocked(candidate) && candidate.id !in this
                                ) {
                                    add(candidate.id)
                                }
                            }
                        }
                    }
                PlaybackPreCacheSelection(
                    currentSongId = song?.id,
                    upcomingSongIds = upcomingIds,
                    reached = reached,
                    connected = connected,
                    enabled = autoClient && SongCacheManager.getMaxCacheSizeMB() != 0L,
                    audioQuality = audioQualitySetting,
                )
            }.distinctUntilChanged().collectLatest { selection ->
                preCacheJob?.cancel()
                preCacheJob = null
                if (!selection.reached || !selection.connected || !selection.enabled || selection.upcomingSongIds.isEmpty()) {
                    return@collectLatest
                }
                val quality = audioQualityOf(selection.audioQuality)
                preCacheJob =
                    scope.launch {
                        dependenciesReady.await()
                        sessionReady.await()
                        val sessionFingerprint = GlobalYouTube.innerTube.sessionSnapshot().playbackSessionIdentityFingerprint()
                        for (songId in selection.upcomingSongIds) {
                            if (currentTrack?.id != selection.currentSongId || Settings.shared.audioQuality != selection.audioQuality) {
                                return@launch
                            }
                            val target = queue.items.value.firstOrNull { it.id == songId } ?: continue
                            if (target.isLocal || target.id.startsWith("local_") || isSongBlocked(target)) continue
                            if (DownloadManager.isDownloaded(target.id) || SongCacheManager.isSongCached(target.id) ||
                                SongCacheManager.getSessionPreCachedResource(target.id, quality, sessionFingerprint) != null
                            ) {
                                continue
                            }
                            val resource =
                                withContext(Dispatchers.IO) {
                                    fetchPlaybackResource(
                                        target.id,
                                        target.toContentHints().copy(wantVideo = false),
                                        showError = false,
                                        song = target,
                                    )
                                } ?: continue
                            if (currentTrack?.id != selection.currentSongId || Settings.shared.audioQuality != selection.audioQuality) {
                                return@launch
                            }
                            withContext(Dispatchers.IO) {
                                SongCacheManager.prefetchPlayback(resource, audioQuality = quality)
                            }
                        }
                    }
            }
        }
        scope.launch {
            combine(
                player.bufferedPosition,
                playbackDuration,
                snapshotFlow { isVideoPresented to video.videoFrame?.timestampMs?.div(1000L) },
            ) { audioBuf, duration, (presented, _) ->
                val videoBuf = if (presented && duration > 0L) video.bufferedPositionMs(duration) else 0L
                val combinedBuf =
                    when {
                        !presented || duration <= 0L -> 0L
                        audioBuf > 0L && videoBuf > 0L -> minOf(audioBuf, videoBuf)
                        else -> maxOf(audioBuf, videoBuf)
                    }
                combinedBuf to duration
            }.collect { (buffered, duration) ->
                playbackBufferedPosition.value = buffered
                // Whole buffered seconds: the bar cannot show finer steps, and each change recomposes its readers.
                bufferedProgress =
                    if (duration > 0L) ((buffered / 1000L * 1000L).toFloat() / duration).coerceIn(0f, 1f) else 0f
            }
        }

        scope.launch {
            player.onEOFPlaybackInstance.collect { completedPlaybackInstanceId ->
                if (!transitions.acceptsPlaybackEvent(completedPlaybackInstanceId)) return@collect
                flushPodcastProgress()
                completedCachePlaybackInstanceId.value = completedPlaybackInstanceId
                if (deviceConnect.isActive) {
                    if (sleepTimerStopAfterCurrentSong) {
                        setPlaybackPlaying(false)
                        clearSleepTimer()
                    } else {
                        deviceConnect.playbackEnded()
                    }
                    return@collect
                }
                if (sleepTimerStopAfterCurrentSong) {
                    transitions.cancel()
                    setPlaybackPlaying(false)
                    clearSleepTimer()
                    return@collect
                }
                if (transitions.onEof(completedPlaybackInstanceId)) return@collect

                skipNext(fromEOF = true)
            }
        }

        scope.launch {
            combine(
                player.duration,
                combine(queue.state, queue.shuffleEnabled, ListenTogetherState.listenTogetherManager.isInRoom) { _, _, _ -> },
                player.playbackSpeed,
                player.playbackStateChanges,
                snapshotFlow {
                    Triple(
                        Triple(crossfadeEnabled, crossfadeDuration, mixedPlaylist),
                        Settings.shared.crossfadeGapless to repeatMode,
                        Triple(sleepTimerStopAfterCurrentSong, sleepTimerFadeOut, deviceConnect.isActive),
                    )
                },
            ) { dur, _, speed, _, _ -> dur to speed }
                .collectLatest { (dur, speed) ->
                    transitions.queueChanged()
                    if (dur <= 0L || transitions.isCrossfading || deviceConnect.isActive ||
                        sleepTimerStopAfterCurrentSong
                    ) {
                        player.setTransitionSampling(
                            player.currentPlaybackInstanceId,
                            60_000L.takeIf { sleepTimerStopAfterCurrentSong && sleepTimerFadeOut && !deviceConnect.isActive },
                        )
                        return@collectLatest
                    }
                    val next = queue.peekNext()
                    if (next == null || repeatMode == RepeatMode.ONE) {
                        player.setTransitionSampling(player.currentPlaybackInstanceId, null)
                        return@collectLatest
                    }
                    val gapless =
                        Settings.shared.crossfadeGapless && songsShareAlbum(currentTrack, next)
                    val origin = mixingOriginFor(next)
                    val threshold =
                        if (crossfadeEnabled && origin == null) {
                            playbackCrossfadeDurationMs(
                                enabled = true,
                                preserveSameAlbumGapless = Settings.shared.crossfadeGapless,
                                sameAlbum = gapless,
                                configuredDurationMs = (crossfadeDuration * 1000f).toLong(),
                                outgoingDurationMs = (dur / speed).toLong(),
                                incomingDurationMs = ((next.duration?.times(1000L) ?: dur) / speed).toLong(),
                            )
                        } else {
                            0L
                        }
                    player.setTransitionSampling(player.currentPlaybackInstanceId, threshold, threshold + TRANSITION_PREPARATION_LEAD_MS)
                    // A mix renders ahead, so it takes the next song as soon as this one is underway.
                    val leadThreshold =
                        if (origin != null) Long.MAX_VALUE else threshold + TRANSITION_PREPARATION_LEAD_MS
                    player.currentPosition.collect { pos ->
                        if (transitions.isCrossfading) return@collect
                        val remaining = desktopRemainingOutputMs(pos, dur, speed)
                        if (remaining in 1L..leadThreshold &&
                            pos > DESKTOP_PRELOAD_MIN_POSITION_MS && repeatMode != RepeatMode.ONE
                        ) {
                            transitions.nearEnd(next, gapless, threshold, origin)
                        }
                    }
                }
        }

        scope.launch {
            val playing =
                combine(player.isPlaying, castManager.state, queue.state) { localPlaying, remote, queueState ->
                    remote.forQueueEntry(queueState)?.isPlaying ?: localPlaying
                }
            observePlaybackCheckpoints(playing, snapshotFlow { Settings.shared.persistentQueue }) {
                persistPlaybackState(flushPodcast = false)
            }
        }
        restoration.start(scope) { restorePersistedPlayback() }
        scope.launch(Dispatchers.IO) {
            dependenciesReady.await()
            sessionReady.await()
            PlaybackNetworkStateStore.state.first { it.connected }
            // Audio that starts without a PO token would only load the token browser to take memory.
            val mintPoToken = !GlobalYouTube.innerTube.startsWithTokenlessAudio(playbackAudioQuality())
            GlobalYouTubeRepository.streamResolver?.prewarm(mintPoToken)
        }
        scope.launch {
            restoration.await()
            syncSession.setPlaying(player.wantsPlayback)
            desiredPlayback.value = syncSession.desiredPlaying
            syncSession.setReady(player.currentPlaybackInstanceId != 0L)

            fun applyRestoredResumeMode() {
                when (Settings.shared.resumeOnOpenMode) {
                    ResumeOnOpenMode.CONTINUE -> {
                        if (queue.currentItem() != null && !player.wantsPlayback) {
                            play()
                        }
                    }

                    ResumeOnOpenMode.ASK -> {
                        if (queue.currentItem() != null && !player.wantsPlayback) {
                            showContinuePlaybackPrompt = true
                        }
                    }

                    ResumeOnOpenMode.NOTHING -> {
                        if (!player.wantsPlayback) {
                            persistPlaybackState(flushPodcast = false)
                        }
                    }
                }
            }

            val hadRestoredPlayback = restoredWasPlaying.also { restoredWasPlaying = false }
            if (hadRestoredPlayback) {
                if (Settings.shared.resumeOnOpenMode == ResumeOnOpenMode.NOTHING) {
                    if (!player.wantsPlayback) persistPlaybackState(flushPodcast = false)
                } else if (sessionReady.isCompleted) {
                    applyRestoredResumeMode()
                } else {
                    pendingAutoResumeJob?.cancel()
                    pendingAutoResumeJob =
                        scope.launch {
                            sessionReady.await()
                            pendingAutoResumeJob = null
                            applyRestoredResumeMode()
                        }
                }
            }
            deviceConnect.attach(deviceConnectPlayback)
            deviceConnect.state.collectLatest {
                if (deviceConnect.isActive) {
                    cancelCrossfadeForManualAction()
                    if (deviceConnect.isFollowing) radio.reset()
                } else {
                    syncSession.disconnected()
                }
            }
        }
    }

    private fun updatePodcastProgress() {
        if (pendingResumePosition != null || !player.playbackReady) return
        podcastProgress.update(
            player.currentSong.value,
            video.originalSongPosition(player.currentPlaybackPositionMs()),
            player.duration.value,
            player.isPlaying.value,
        )
    }

    private fun flushPodcastProgress(): Job? {
        updatePodcastProgress()
        return podcastProgress.flush()
    }

    private fun persistPlaybackState(flushPodcast: Boolean = true) {
        if (restoration.pending || controllerPlaybackProvisional) return
        if (flushPodcast) flushPodcastProgress()
        playbackStateWrites.submit(
            PlaybackStateWrite(
                queue.snapshots.value,
                persistedPlaybackPositionMs(),
                repeatMode,
                finite = syncSession.finite,
                explicitRadioQueue = syncSession.explicitRadioQueue,
                recommendationsLocked = syncSession.recommendationsLocked,
                title = syncSession.title,
                wasPlaying = persistedWasPlaying(),
                mixingOrigin = mixingOrigin,
            ),
        )
    }

    private fun persistedWasPlaying(): Boolean =
        castManager.state.value
            .forQueueEntry(queue.state.value)
            ?.isPlaying
            ?: (
                player.wantsPlayback ||
                    (
                        (restoredWasPlaying || pendingAutoResumeJob?.isActive == true) &&
                            Settings.shared.resumeOnOpenMode != ResumeOnOpenMode.NOTHING
                    ) ||
                    showContinuePlaybackPrompt
            )

    private fun persistedPlaybackPositionMs(): Long =
        castManager.state.value
            .forQueueEntry(queue.state.value)
            ?.let { remote ->
                desktopCastCheckpointPosition(
                    remote,
                    player.currentPlaybackResource.value?.let { it.musicVideoId ?: it.videoId },
                    video::originalSongPosition,
                )
            }
            ?: pendingResumePosition?.second
            ?: video.originalSongPosition(player.currentPlaybackPositionMs())

    private suspend fun flushPlaybackState() {
        flushPodcastProgress()?.join()
        if (controllerPlaybackProvisional) return
        playbackStateWrites.flush(
            PlaybackStateWrite(
                queue.snapshots.value,
                persistedPlaybackPositionMs(),
                repeatMode,
                finite = syncSession.finite,
                explicitRadioQueue = syncSession.explicitRadioQueue,
                recommendationsLocked = syncSession.recommendationsLocked,
                title = syncSession.title,
                wasPlaying = persistedWasPlaying(),
                mixingOrigin = mixingOrigin,
                force = true,
            ),
        )
    }

    private suspend fun restorePersistedPlayback() {
        dependenciesReady.await()
        val generation = playbackTransitionGeneration
        val state = withContext(Dispatchers.IO) { playbackStatePersistence.restore() } ?: return
        if (!isCurrentPlaybackTransition(generation) || queue.items.value.isNotEmpty()) return
        val restoreQueue = state.queue
        queue.restore(restoreQueue)
        mixingOrigin = state.mixingOrigin
        shuffleEnabled = restoreQueue.isShuffled
        localRepeatMode = state.repeatMode
        syncSession.setPersistedQueueFlags(state.finite, state.explicitRadioQueue, state.recommendationsLocked, state.title)
        radio.syncQueue()
        updateCurrentTrack(queue.currentItem(), startArtworkFetch = true)

        pendingResumePosition = queue.currentItem()?.id?.let { it to state.positionMs.coerceAtLeast(0L) }
        playbackPosition.value = state.positionMs.coerceAtLeast(0L)
        playbackDuration.value = (queue.currentItem()?.duration ?: 0L) * 1000L
        val restoredSeed = queue.items.value.singleOrNull()
        if (!state.finite && state.explicitRadioQueue && restoredSeed != null) {
            deviceRadioBootstrapPending = true
            startPendingExplicitRadioBootstrap(restoredSeed, syncSession.sessionId)
        }
        restoredWasPlaying = state.wasPlaying
    }

    private fun queueChanged(persist: Boolean = true) {
        transitions.queueChanged()
        invalidatePersistedRestore()
        radio.syncQueue()
        if (persist) persistPlaybackState()
        // A new queue can keep the current song, and then no track change refreshes the presence.
        if (currentTrack != null && queue.currentItem()?.id == currentTrack?.id) DiscordRpcState.updateDiscordRpc()
    }

    /** The name Discord shows for the current queue. A Listen Together guest's title comes from the host. */
    internal fun discordPlaylistName(): String? =
        resolveDiscordPlaylistName(
            playlist = queue.currentItem()?.queuePlaylist,
            albumName = currentTrack?.album?.name,
            queueTitle = syncSession.title,
            isRadioQueue = syncSession.explicitRadioQueue && !isListenTogetherGuest(),
        )

    private fun invalidatePersistedRestore() {
        restoration.invalidate()
    }

    private fun remainingQueuedSongs(): Int {
        val currentIndex = queue.currentIndex.value
        if (currentIndex !in queue.items.value.indices) return 0
        return (queue.items.value.size - currentIndex - 1).coerceAtLeast(0)
    }

    private fun canLoadRecommendations(song: SongItem): Boolean =
        Settings.shared.autoLoadMore && repeatMode == RepeatMode.OFF && !isListenTogetherGuest() && !deviceConnect.isFollowing &&
            !syncSession.finite && !syncSession.recommendationsLocked && queue.currentItem()?.id == song.id

    private fun maybePrefetchRecommendationsForCurrentQueue(song: SongItem) {
        if (repeatMode != RepeatMode.OFF || !canLoadRecommendations(song) ||
            initialRecommendationsGeneration == playbackTransitionGeneration
        ) {
            return
        }
        if (remainingQueuedSongs() > 1) return
        val generation = playbackTransitionGeneration
        radio.prefetch(song) { isCurrentPlaybackTransition(generation) && canLoadRecommendations(song) }
    }

    internal fun replaceQueue(
        songs: List<SongItem>,
        startIndex: Int = 0,
        resetRecommendations: Boolean = true,
        songsOnly: Boolean = false,
        shuffleModeEnabled: Boolean? = null,
        explicitRadioQueue: Boolean = false,
        mixingOrigin: String? = null,
        title: String? = null,
    ) {
        val startSong = songs.getOrNull(startIndex)
        val blocked = BlockedContent.snapshot()
        val filteredSongs = BlockedContent.filterPlayableSongs(songs, blocked)
        if (filteredSongs.isEmpty()) return
        clearPendingResumePrompt()
        pendingResumePosition = null
        val adjustedStartIndex =
            if (startSong != null && !startSong.isUnavailable && !blocked.isBlocked(startSong)) {
                songs.take(startIndex).count { !it.isUnavailable && !blocked.isBlocked(it) }
            } else {
                startIndex.coerceIn(0, filteredSongs.lastIndex)
            }

        if (resetRecommendations) {
            radio.reset()
            // Restarting the same queue (resetRecommendations = false) keeps where it came from.
            this.mixingOrigin = mixingOrigin
        }
        val retainShuffle = shuffleModeEnabled ?: (Settings.shared.persistentShuffleAcrossQueues && shuffleEnabled)
        syncSession.resetQueueMetadata()
        syncSession.setPersistedQueueFlags(
            finite = false,
            explicitRadioQueue = explicitRadioQueue,
            recommendationsLocked = false,
            title = title,
        )
        queue.setQueue(filteredSongs, adjustedStartIndex, recommendationsSongsOnly = songsOnly)
        shuffleEnabled = retainShuffle
        if (retainShuffle) {
            queue.toggleShuffle(
                preserveHistory = false,
                legacyShuffle = Settings.shared.useLegacyShuffle,
            )
        }
        queueChanged()
    }

    // Device Connect drops transient playlist ids. Keep the origin only for the same ordered occurrences.
    private fun checkDeviceMixingOrigin(playback: DcLocalPlaybackState) {
        if (mixingOrigin == null) return
        val local = queue.snapshots.value
        val incoming = playback.queue
        if (playback.explicitRadioQueue || local.isShuffled != incoming.isShuffled || local.originalIndices != incoming.originalIndices ||
            local.displayedItems.size != incoming.displayedItems.size ||
            local.displayedItems.indices.any {
                val before = local.displayedItems[it]
                val after = incoming.displayedItems[it]
                before.id != after.id || before.queueSourceTitle != after.queueSourceTitle ||
                    before.playlistOccurrenceIdentity() != after.playlistOccurrenceIdentity()
            }
        ) {
            mixingOrigin = null
            transitions.cancel()
        }
    }

    private suspend fun applyDeviceConnectSnapshot(
        snapshot: DcPlaybackSnapshot,
        positionMs: Long,
        shouldCommit: () -> Boolean,
    ) = withContext(Dispatchers.Main) {
        if (!shouldCommit()) return@withContext
        val state = snapshot.playback
        val queueIdentity = Triple(snapshot.sessionId, snapshot.queueRevision, snapshot.queueStateId)
        val samePendingRadioSeed =
            deviceRadioBootstrapPending && state.explicitRadioQueue && state.queue.displayedItems.size == 1 &&
                syncSession.sessionId == snapshot.sessionId &&
                queue.items.value
                    .singleOrNull()
                    ?.id ==
                state.queue.displayedItems
                    .single()
                    .id
        val startsExplicitRadio =
            state.explicitRadioQueue && state.queue.displayedItems.size == 1 &&
                (pendingExplicitRadioRequest || !syncSession.explicitRadioQueue || syncSession.sessionId != snapshot.sessionId)
        pendingExplicitRadioRequest = false
        if (state.finite) {
            deviceRadioBootstrapPending = false
            deviceRadioBootstrapJob?.cancel()
        } else if (startsExplicitRadio) {
            deviceRadioBootstrapPending = true
        } else if (appliedDeviceQueue != queueIdentity && !samePendingRadioSeed) {
            deviceRadioBootstrapPending = false
            deviceRadioBootstrapJob?.cancel()
        }
        val reuseInitialTrack =
            syncSession.sessionId == null && !deviceConnect.isFollowing &&
                deviceConnectCanReusePlayback(
                    queue.snapshots.value,
                    state.queue,
                    player.currentSong.value?.id,
                    player.playbackReady,
                    player.currentPlaybackResource.value?.let { it.musicVideoId ?: it.videoId } ?: player.currentSong.value?.id,
                )
        val trackChanged =
            !reuseInitialTrack &&
                (syncSession.sessionId != snapshot.sessionId || syncSession.trackRevision != snapshot.trackRevision)
        if (reuseInitialTrack) syncSession.setReady(true)
        syncSession.apply(snapshot)
        localRepeatMode = RepeatMode.valueOf(state.repeatMode.name)
        if (appliedDeviceQueue != queueIdentity) {
            checkDeviceMixingOrigin(state)
            if (!queue.snapshots.value.hasSameStructure(state.queue)) queue.restore(state.queue)
            appliedDeviceQueue = queueIdentity
            radio.syncQueue()
        }
        if (queue.currentIndex.value != state.queue.currentIndex) {
            if (state.queue.currentIndex < 0) queue.restore(state.queue) else queue.skipTo(state.queue.currentIndex)
        }
        shuffleEnabled = state.queue.isShuffled
        clearPendingResumePrompt()
        invalidatePersistedRestore()
        pendingResumePosition = null
        persistPlaybackState()
        val track = queue.currentItem()
        if (track == null) {
            beginPlaybackTransition(allowAutomaticCache = false)
            player.stop()
            updateCurrentTrack(null)
            syncSession.setReady(false)
            return@withContext
        }
        val loadedResourceId = player.currentPlaybackResource.value?.let { it.musicVideoId ?: it.videoId }
        val needsTrackLoad =
            trackChanged || player.currentSong.value?.id != track.id ||
                (loadedResourceId != null && loadedResourceId != track.id) || !syncSession.ready
        if (isSongBlocked(track) || (needsTrackLoad && !track.isDeviceConnectShareable)) {
            beginPlaybackTransition(allowAutomaticCache = false)
            player.stop()
            updateCurrentTrack(track)
            syncSession.setReady(false)
            reportPlayerError(getString(Res.string.playback_error_track_unavailable))
            return@withContext
        }
        if (needsTrackLoad) {
            syncSession.setReady(false)
            var fetchFailure: Throwable? = null
            val loaded =
                playTrackInternalSuspend(
                    track,
                    emptyList(),
                    startPaused = true,
                    resumeCurrent = !trackChanged,
                    // Outside a session this runs on the Device Connect event loop, which must not wait for the network.
                    wantsPlayback = { state.playing && deviceConnect.isActive },
                    shouldCommit = shouldCommit,
                    onFetchFailure = { fetchFailure = it },
                )
            if (!shouldCommit()) return@withContext
            syncSession.setReady(loaded)
            if (!loaded) {
                // A stream that was found but did not start has its own recovery, which reports its failure later.
                val failure = fetchFailure ?: return@withContext
                if (deviceConnect.isActive) throw failure
                desiredPlayback.value = state.playing
                handleTerminalPlaybackFailure(PlaybackFailureClassifier.fromThrowable(failure))
                return@withContext
            }
            seekToPositionInternal(positionMs)
        }
        if (!shouldCommit()) return@withContext
        applyPlaybackSpeed(state.speed)
        state.pitch?.let(player::setPlaybackPitch)
        setPlayingFromSync(state.playing)
        scrobbleManager.setReportingEnabled(
            externalReportingEnabled,
            track,
            player.isAudible,
            state.scrobbleSession,
        )
        if (!deviceConnect.isFollowing) {
            if (deviceRadioBootstrapPending) {
                startPendingExplicitRadioBootstrap(track, snapshot.sessionId)
            } else {
                maybePrefetchRecommendationsForCurrentQueue(track)
            }
        }
    }

    internal fun setPlayingFromSync(playing: Boolean) {
        syncSession.setPlaying(playing)
        desiredPlayback.value = playing
        video.resetSeek()
        player.setPlaying(playing)
        if (playing) {
            video.resume()
        } else {
            video.pause()
        }
    }

    internal fun currentQueueTitle(): String? = syncSession.title

    internal fun setQueueTitleFromSync(title: String?) {
        syncSession.setTitle(title)
    }

    fun isLiked(songId: String): Boolean = SongLikeState.isLiked(songId)

    fun isDisliked(songId: String): Boolean = SongLikeState.isDisliked(songId)

    fun toggleDislike(song: SongItem) {
        val disliked = SongLikeState.toggleDislike(song)
        if (disliked) {
            relatedSongs = relatedSongs.filterNot { it.id == song.id }
            if (deviceConnect.isActive) {
                removeQueueItems(
                    queue.items.value.indices
                        .filter { queue.items.value[it].id == song.id && it != queue.currentIndex.value }
                        .toSet(),
                )
            } else {
                queue.removeSongs(setOf(song.id), keepCurrent = true)
                queueChanged()
            }
            if (currentTrack?.id == song.id) {
                autoSkipBlockedSong(song.id)
            }
        }
    }

    var sleepTimerEnabled by mutableStateOf(false)
        private set
    val sleepTimerTimeLeftMs = MutableStateFlow(0L)
    private var sleepTimerDeadline: SleepTimerDeadline? = null

    /** The time left now. [sleepTimerTimeLeftMs] only counts down while a window shows it. */
    val currentSleepTimerTimeLeftMs: Long get() = sleepTimerDeadline?.remainingMs() ?: sleepTimerTimeLeftMs.value
    var sleepTimerStopAfterCurrentSong by mutableStateOf(false)
        private set
    var sleepTimerFinishCurrentSong by mutableStateOf(false)
        private set
    var sleepTimerStopAtEndOfPlaylist by mutableStateOf(false)
        private set
    internal var sleepTimerJob: Job? = null
    private var sleepTimerPlaylistJob: Job? = null
    private var sleepTimerGain = 1f
    private var sleepTimerAutomatic = false
    private var sleepTimerSuspendedForCast = false
    private var sleepTimerRevision = 0L
    private var automaticSleepTimerPendingStart = false
    private var automaticSleepTimerPendingSongId: String? = null
    var sleepTimerFadeOut by mutableStateOf(false)
        private set

    private data class AutomaticSleepTimerSnapshot(
        val deadline: SleepTimerDeadline?,
        val stopAfterCurrentSong: Boolean,
        val finishCurrentSong: Boolean,
        val fadeOut: Boolean,
    )

    private fun suspendAutomaticSleepTimerForCast(): Pair<AutomaticSleepTimerSnapshot, Long>? {
        if (!sleepTimerEnabled || !sleepTimerAutomatic) return null
        val snapshot =
            AutomaticSleepTimerSnapshot(
                sleepTimerDeadline,
                sleepTimerStopAfterCurrentSong,
                sleepTimerFinishCurrentSong,
                sleepTimerFadeOut,
            )
        clearAutomaticSleepTimerPendingStart()
        clearSleepTimer()
        sleepTimerSuspendedForCast = true
        return snapshot to sleepTimerRevision
    }

    private fun restoreAutomaticSleepTimerAfterCast(
        snapshot: AutomaticSleepTimerSnapshot,
        revision: Long,
        handoffGeneration: Long,
    ) {
        if (sleepTimerRevision != revision) return
        if (castManager.state.value.isConnected || deviceConnect.isFollowing || isListenTogetherGuest()) return
        val cancelTransition = playbackTransitionGeneration == handoffGeneration
        if (snapshot.stopAfterCurrentSong) {
            startSleepTimer(
                0L,
                stopAfterCurrentSong = true,
                fadeOut = snapshot.fadeOut,
                cancelTransition = cancelTransition,
                automatic = true,
            )
            return
        }
        val deadline = snapshot.deadline ?: return
        val remainingMs = deadline.remainingMs()
        when {
            remainingMs > 0L -> {
                startSleepTimer(
                    remainingMs,
                    stopAfterCurrentSong = false,
                    fadeOut = snapshot.fadeOut,
                    finishCurrentSong = snapshot.finishCurrentSong,
                    automatic = true,
                )
            }

            snapshot.finishCurrentSong -> {
                startSleepTimer(
                    0L,
                    stopAfterCurrentSong = true,
                    fadeOut = snapshot.fadeOut,
                    cancelTransition = cancelTransition,
                    automatic = true,
                )
            }

            else -> {
                setPlaybackPlaying(false)
            }
        }
    }

    private fun markAutomaticSleepTimerStart(songId: String? = null) {
        if (castManager.state.value.isConnected || deviceConnect.isFollowing) return
        automaticSleepTimerPendingStart = true
        automaticSleepTimerPendingSongId = songId
    }

    private fun clearAutomaticSleepTimerPendingStart() {
        automaticSleepTimerPendingStart = false
        automaticSleepTimerPendingSongId = null
    }

    private fun startAutomaticSleepTimerIfPending() {
        if (!automaticSleepTimerPendingStart || !player.playbackReady || !player.isPlaying.value) return
        val pendingSongId = automaticSleepTimerPendingSongId
        if (pendingSongId != null && player.currentSong.value?.id != pendingSongId) return
        clearAutomaticSleepTimerPendingStart()
        if (castManager.state.value.isConnected || deviceConnect.isFollowing) return
        val settings = Settings.shared
        val start =
            automaticSleepTimerStart(
                enabled = settings.automaticSleepTimerEnabled,
                timerActive = sleepTimerEnabled || sleepTimerSuspendedForCast,
                schedule = settings.automaticSleepTimerSchedule,
                defaults = settings.sleepTimerDefaults,
            ) ?: return
        startSleepTimer(
            start.durationMs,
            stopAfterCurrentSong = false,
            fadeOut = start.fadeOut,
            finishCurrentSong = start.finishCurrentSong,
            automatic = true,
        )
    }

    private val castTimerVolume = DesktopSleepTimerCastVolume()

    private val related =
        DesktopRelatedSongs(scope, { currentTrack?.id }) { videoId ->
            BlockedContent
                .filterPlayableSongs(GlobalYouTubeRepository.instance.startRadio(videoId))
                .filterNot { it.id == videoId }
                .take(25)
        }
    var relatedSongs: List<SongItem>
        get() = related.songs
        private set(value) {
            related.songs = value
        }
    val isRelatedLoading: Boolean get() = related.loading

    val historyEntries get() = library.historyEntries
    val topSongs get() = library.topSongs

    private val history = DesktopPlaybackHistory()

    internal val mediaControls =
        combine(
            snapshotFlow { Triple(currentTrack, isPlaybackResolving, isListenTogetherGuest()) },
            queue.state,
            playbackPosition,
            snapshotFlow { repeatMode to Settings.shared.autoLoadMore },
            combine(player.currentSong, player.currentPlaybackResource) { song, resource ->
                song?.isLive == true || resource?.isLive == true
            },
        ) { (track, loading, guest), queueState, position, (repeat, autoplay), backendIsLive ->
            desktopMediaControls(
                hasTrack = track != null,
                loading = loading,
                guest = guest,
                queueSize = queueState.entries.size,
                currentIndex = queueState.currentIndex,
                positionMs = position,
                isLiveStream = track?.isLive == true || backendIsLive,
                repeatMode = repeat,
                autoLoadMore = autoplay,
            )
        }.stateIn(scope, SharingStarted.Eagerly, DesktopMediaControls())

    var showMiniplayer by Settings.shared::showMiniplayer
    var miniplayerFocusMode by Settings.shared::miniplayerFocusMode

    fun toggleShuffle() {
        if (!isListenTogetherGuest()) _explicitPlaybackGeneration.updateAndGet { it + 1 }
        if (deviceConnect.intercept(DcPlaybackCommand(DcPlaybackAction.SHUFFLE, enabled = !shuffleEnabled))) return
        if (isListenTogetherGuest()) return
        invalidatePersistedRestore()
        val legacy = Settings.shared.useLegacyShuffle
        if (mixingOrigin != null && queue.isShuffled && !legacy) {
            // Unshuffling keeps the played prefix, even if it is no longer in playlist order.
            val snapshot = queue.snapshots.value
            if ((0..snapshot.currentIndex).any { snapshot.originalIndices[it] != it }) mixingOrigin = null
        }
        shuffleEnabled = !shuffleEnabled
        queue.toggleShuffle(legacyShuffle = legacy)
        transitions.queueChanged()
        persistPlaybackState()
    }

    fun cycleRepeatMode() =
        selectRepeatMode(
            when (repeatMode) {
                RepeatMode.OFF -> RepeatMode.ALL
                RepeatMode.ALL -> RepeatMode.ONE
                RepeatMode.ONE -> RepeatMode.OFF
            },
        )

    fun selectRepeatMode(mode: RepeatMode) {
        if (isListenTogetherGuest()) return
        invalidatePersistedRestore()
        repeatMode = mode
        persistPlaybackState()
    }

    fun setVolumeLevel(level: Float) {
        if (!level.isFinite()) return
        val volumeLevel = level.coerceIn(0f, 1f)
        if (deviceConnect.intercept(DcPlaybackCommand(DcPlaybackAction.VOLUME, volume = volumeLevel))) return
        applyVolumeLevel(volumeLevel)
    }

    private fun applyVolumeLevel(volumeLevel: Float) {
        localVolume = volumeLevel
        volumeState.value = volumeLevel
        if (castManager.state.value.isConnected) {
            val outputVolume = castTimerVolume.setRequestedVolume(volumeLevel)
            scope.launch { castManager.setVolume(outputVolume) }
        } else {
            updateVideoAudioRouting(volumeLevel)
        }
    }

    fun startCastDiscovery() = castManager.startDiscovery()

    fun stopCastDiscovery() = castManager.stopDiscovery()

    private val castPlayback by lazy {
        DesktopCastPlayback(scope, player, queue, video::stopVideo, castManager, playbackTransitions) { song, castProtocol, onFailure ->
            if (castProtocol != null) {
                resolveCastResource(
                    song = song,
                    protocol = castProtocol,
                    hints = song.toContentHints(wantVideo = false),
                    audioQuality = playbackAudioQuality(),
                    workDirectory = File(XdgUtils.getXdgCacheHome(), "metrolist/cast"),
                    storedResources = {
                        listOf(
                            player.currentPlaybackResource.value,
                            DownloadManager.getLocalPlaybackResource(song.id, song),
                            runCatching { SongCacheManager.getCachedPlaybackResource(song.id, song) }.getOrNull(),
                            song.toContentHints(wantVideo = false).takeIf { it.isLocal == true || song.id.startsWith("local_") }?.let {
                                localPlaybackResource(song.id, it)
                            },
                        )
                    },
                    onFailure = onFailure,
                )
            } else {
                fetchPlaybackResource(song, showError = true, onFailure = onFailure)
            }
        }
    }

    fun castTo(device: CastDevice) {
        if (!Settings.shared.castEnabled) return
        if (isListenTogetherGuest() || deviceConnect.isActive) return
        if (castManager.state.value.device
                ?.id != device.id
        ) {
            restoreCastTimerVolume()
        }
        if (playbackTransitions.pending) return
        var handoffGeneration = 0L
        var timerSnapshot: AutomaticSleepTimerSnapshot? = null
        var timerRevision = 0L
        playbackTransitionJob =
            castPlayback.castTo(
                device,
                current = {
                    DesktopCastHandoffState(
                        currentTrack,
                        currentArtworkUrl,
                        currentMediaPositionMs(),
                        playbackDuration.value,
                        isPlaying,
                        volume,
                        player.currentPlaybackInstanceId,
                    )
                },
                onStarted = {
                    handoffGeneration = playbackTransitionGeneration
                    suspendAutomaticSleepTimerForCast()?.let { (snapshot, revision) ->
                        timerSnapshot = snapshot
                        timerRevision = revision
                    }
                },
                onFinished = { connected ->
                    sleepTimerSuspendedForCast = false
                    val snapshot = timerSnapshot
                    timerSnapshot = null
                    if (!connected && snapshot != null) {
                        restoreAutomaticSleepTimerAfterCast(snapshot, timerRevision, handoffGeneration)
                    }
                },
            )
    }

    fun disconnectCast() {
        restoreCastTimerVolume()
        castPlayback.disconnect { currentTrack }
    }

    private fun restoreCastTimerVolume() {
        val remote = castManager.state.value
        val restored = castTimerVolume.setGain(remote, 1f) ?: return
        scope.launch {
            if (castManager.state.value.device
                    ?.id == remote.device?.id
            ) {
                castManager.setVolume(restored)
            }
        }
    }

    private suspend fun resumeLocalAfterCast(
        positionMs: Long,
        resumePlayback: Boolean,
    ) {
        if (!playbackTransitions.disconnect()) castPlayback.resumeLocal({ currentTrack }, positionMs, resumePlayback)
    }

    private fun advanceCastQueue() {
        skipNext(fromEOF = true)
    }

    internal fun replaceUpcomingQueueFromListenTogether(songs: List<SongItem>) {
        mixingOrigin = null
        if (player.currentSong.value == null) {
            queue.setQueue(songs, startIndex = -1)
        } else {
            queue.replaceUpcomingQueue(songs)
        }
        queueChanged()
    }

    internal fun addToQueueFromListenTogether(song: SongItem) {
        mixingOrigin = null
        enqueueSongs(
            queue,
            listOf(song.asManuallyAddedQueueItem()),
            playNext = false,
            preventDuplicates = Settings.shared.preventDuplicateTracksInQueue,
            beforeUpcoming = Settings.shared.addToQueueBeforeUpcoming,
        )
        queueChanged()
    }

    fun setPlaybackSpeed(speed: Float) {
        if (!speed.isFinite()) return
        val normalizedSpeed = speed.coerceIn(0.5f, 2f)
        if (deviceConnect.intercept(DcPlaybackCommand(DcPlaybackAction.SPEED, speed = normalizedSpeed))) return
        if (ListenTogetherState.listenTogetherManager.isInRoom.value) return
        Settings.shared.playbackSpeed = normalizedSpeed
        applyPlaybackSpeed(normalizedSpeed)
    }

    internal fun applyPlaybackSpeed(speed: Float) {
        val normalizedSpeed = speed.coerceIn(0.5f, 2f)
        player.setPlaybackSpeed(normalizedSpeed)
        video.setPlaybackSpeed(normalizedSpeed)
    }

    fun setPlaybackPitch(pitch: Float) {
        if (!pitch.isFinite()) return
        val normalizedPitch = pitch.coerceIn(0.5f, 2f)
        if (deviceConnect.intercept(DcPlaybackCommand(DcPlaybackAction.PITCH, pitch = normalizedPitch))) return
        Settings.shared.playbackPitch = normalizedPitch
        player.setPlaybackPitch(normalizedPitch)
    }

    fun setVideoTargetSize(
        width: Int,
        height: Int,
    ) {
        video.setTargetSize(width, height)
    }

    fun setVideoCropTargetSize(
        width: Int,
        height: Int,
    ) {
        video.setTargetSize(width, height, fillViewport = true)
    }

    fun isListenTogetherGuest(): Boolean = ListenTogetherState.listenTogetherManager.isGuestPlaybackLocked

    fun playQueueOccurrence(
        key: Long,
        startPlayingOverride: Boolean? = null,
        requireActiveSession: Boolean = false,
        explicitStart: Boolean = true,
    ) {
        val state = queue.state.value
        val index = state.entries.indexOfFirst { it.key == key }
        val entry = state.entries.getOrNull(index) ?: return
        playTrack(
            entry.song,
            queue.items.value,
            startIndex = index,
            queueEntryKey = key,
            startPlayingOverride = startPlayingOverride,
            requireActiveSession = requireActiveSession,
            explicitStart = explicitStart,
        )
    }

    private fun localSongChangeStartsPlayback(): Boolean =
        castManager.state.value.isConnected ||
            shouldPlayAfterSongChange(
                keepPaused = Settings.shared.keepPausedOnSongChange,
                hasCurrentSong = currentTrack != null,
                playbackRequested = if (isPlaybackResolving) desiredPlayback.value else player.wantsPlayback,
            )

    fun shuffleQueue(
        songs: List<SongItem>,
        songsOnly: Boolean = false,
        advanceGeneration: Boolean = true,
        expectedReplacementGeneration: Long? = null,
    ) {
        val playable = BlockedContent.filterPlayableSongs(songs)
        val startIndex = playable.randomShuffleStartIndex(currentTrack?.id) ?: return
        playTrack(
            playable[startIndex],
            playable,
            songsOnly,
            shuffleModeEnabled = true,
            startIndex = startIndex,
            advanceGeneration = advanceGeneration,
            expectedReplacementGeneration = expectedReplacementGeneration,
        )
    }

    fun playTrack(
        track: SongItem,
        list: List<SongItem>? = null,
        songsOnly: Boolean = false,
        shuffleModeEnabled: Boolean? = null,
        startIndex: Int? = null,
        queueEntryKey: Long? = null,
        startPlayingOverride: Boolean? = null,
        advanceGeneration: Boolean = true,
        expectedReplacementGeneration: Long? = null,
        requireActiveSession: Boolean = false,
        mixingOrigin: String? = null,
        explicitStart: Boolean = true,
    ) {
        if (expectedReplacementGeneration != null &&
            playbackReplacementGeneration != expectedReplacementGeneration
        ) {
            return
        }
        if (track.isUnavailable) return
        if (list?.any { it.isUnavailable } == true) {
            val playableList = list.filterNot { it.isUnavailable }
            val playableStartIndex = startIndex?.let { list.take(it).count { song -> !song.isUnavailable } }
            playTrack(
                track,
                playableList,
                songsOnly,
                shuffleModeEnabled,
                startIndex = playableStartIndex,
                queueEntryKey = queueEntryKey,
                startPlayingOverride = startPlayingOverride,
                requireActiveSession = requireActiveSession,
                advanceGeneration = advanceGeneration,
                expectedReplacementGeneration = expectedReplacementGeneration,
                mixingOrigin = mixingOrigin,
                explicitStart = explicitStart,
            )
            return
        }
        if (advanceGeneration) {
            _playbackReplacementGeneration.incrementAndGet()
            _explicitPlaybackGeneration.updateAndGet { it + 1 }
        }
        val songs = list?.takeIf { it.isNotEmpty() } ?: listOf(track)
        val index = songs.indexOfPlaylistOccurrence(track).coerceAtLeast(0)
        val action = if (list === queue.items.value) DcPlaybackAction.SELECT else DcPlaybackAction.REPLACE_QUEUE
        if (deviceConnect.intercept(
                DcPlaybackCommand(
                    action,
                    songs = songs,
                    index = startIndex ?: index,
                    finite = list != null,
                    enabled = shuffleModeEnabled ?: (Settings.shared.persistentShuffleAcrossQueues && shuffleEnabled),
                    preserveHistory = false,
                ),
                expectedQueue = queue.snapshots.value,
                requireActiveSession = requireActiveSession,
            )
        ) {
            return
        }
        if (isListenTogetherGuest()) {
            val startIndex = startIndex ?: list?.indexOfFirst { it.id == track.id }?.coerceAtLeast(0) ?: 0
            _listenTogetherPlaybackRequests.tryEmit(
                ListenTogetherPlaybackRequest(
                    song = track,
                    queue = list ?: emptyList(),
                    startIndex = startIndex,
                ),
            )
            return
        }

        playTrackInternal(
            track,
            list,
            startPaused = !(startPlayingOverride ?: localSongChangeStartsPlayback()),
            songsOnly = songsOnly || (list === queue.items.value && queue.recommendationsSongsOnly),
            shuffleModeEnabled = shuffleModeEnabled,
            startIndex = startIndex,
            queueEntryKey = queueEntryKey,
            expectedReplacementGeneration = expectedReplacementGeneration,
            mixingOrigin = mixingOrigin,
            explicitStart = explicitStart,
        )
    }

    /**
     * Resolves [song] for playback. When the network is what stops it, keeps trying while [isCurrent] and
     * [wantsPlayback] hold, as recovery does for a song that already plays, and only then reports the failure.
     */
    private suspend fun fetchPlaybackResourceWhenReachable(
        song: SongItem,
        isCurrent: () -> Boolean,
        wantsPlayback: () -> Boolean = { playbackTransitions.playbackIntent(desiredPlayback.value) },
        onFailure: (Throwable) -> Unit = {},
    ): PlaybackResource? {
        var failure: Throwable? = null

        fun isNetworkFailure() = failure?.let { PlaybackNetworkRecovery.handles(PlaybackFailureClassifier.fromThrowable(it)) } == true

        suspend fun fetch(): PlaybackResource? {
            failure = null
            return fetchPlaybackResource(song, onFailure = { failure = it })
        }
        fetch()?.let { return it }
        var resource: PlaybackResource? = null
        // Offline mode lasts until the user turns it off, so waiting for a connection would never end.
        if (isNetworkFailure() && !PlaybackNetworkStateStore.blocked.value && isCurrent() && wantsPlayback()) {
            var retryable = true
            PlaybackNetworkRecovery.recover(
                isCurrent = { retryable && !PlaybackNetworkStateStore.blocked.value && isCurrent() && wantsPlayback() },
                connected = { PlaybackNetworkStateStore.current.connected },
                wantsPlayback = wantsPlayback,
                positionMs = { 0L },
                onReconnecting = { isReconnecting = it },
                stateChanges = merge(desiredPlayback.map { Unit }, PlaybackNetworkStateStore.state.map { Unit }),
                stallLimitMs = PlaybackNetworkRecovery.START_STALL_LIMIT_MS,
                attemptTimeoutMs = PlaybackNetworkRecovery.START_STALL_LIMIT_MS,
            ) {
                GlobalYouTubeRepository.streamResolver?.invalidateNetworkScope(PlaybackNetworkStateStore.current)
                val previousFailure = failure
                try {
                    resource = fetch()
                } finally {
                    // A cancelled attempt reports nothing, so the failure that started the wait still explains it.
                    if (resource == null && failure == null) failure = previousFailure
                }
                if (resource == null) retryable = isNetworkFailure()
                resource != null
            }
        }
        resource?.let { return it }
        failure?.let {
            onFailure(it)
            reportPlaybackFetchFailure(it, song.id, song, isCurrent)
        }
        return null
    }

    internal suspend fun fetchPlaybackResource(
        song: SongItem,
        showError: Boolean = false,
        onFailure: (Throwable) -> Unit = {},
        canShowError: () -> Boolean = { true },
    ): PlaybackResource? =
        selectDesktopPlaybackResource(
            song = song,
            showVideoViewer = UiState.showVideoViewer,
            showVideoFullscreen = UiState.showVideoFullscreen,
            synchronizedPlayback = keepsCanonicalMedia(),
            videoPlaybackEnabled = Settings.shared.musicVideoPlaybackEnabled,
            forcedClientId = forcedPlaybackClientId(),
            showError = showError,
            storedAudio = {
                withContext(Dispatchers.IO) {
                    val wantVideo =
                        shouldRequestDesktopVideo(
                            showVideoViewer = UiState.showVideoViewer,
                            showVideoFullscreen = UiState.showVideoFullscreen,
                            isVideoSong = song.isVideoSong,
                            synchronizedPlayback = keepsCanonicalMedia(),
                            videoPlaybackEnabled = Settings.shared.musicVideoPlaybackEnabled,
                        )
                    DownloadManager.getLocalPlaybackResource(song.id, song)
                        ?: try {
                            SongCacheManager.getCachedPlaybackResource(song.id, song)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            null
                        }
                        ?: if (!wantVideo || !PlaybackNetworkStateStore.current.connected) {
                            SongCacheManager.getSessionPreCachedResource(
                                song.id,
                                playbackAudioQuality(),
                                GlobalYouTube.innerTube.sessionSnapshot().playbackSessionIdentityFingerprint(),
                            )
                        } else {
                            null
                        }
                }
            },
            fetchByHints = { hints, reportError ->
                fetchPlaybackResource(song.id, hints, reportError, song, onFailure = onFailure, canShowError = canShowError)
            },
        )

    internal suspend fun fetchPlaybackResource(
        videoId: String,
        hints: ContentHints,
        showError: Boolean = false,
        song: SongItem? = null,
        forceDirect: Boolean = false,
        audioQuality: AudioQuality? = null,
        onFailure: (Throwable) -> Unit = {},
        canShowError: () -> Boolean = { true },
    ): PlaybackResource? {
        val isLiveStream = hints.isLive == true || song?.isLive == true
        val playbackHints =
            hints.copy(
                isLive = if (isLiveStream) true else hints.isLive,
                wantVideo = hints.wantVideo && Settings.shared.musicVideoPlaybackEnabled,
                playbackClientOverrideId =
                    when {
                        forceDirect -> null
                        else -> forcedPlaybackClientId() ?: if (isLiveStream) "ANDROID" else null
                    },
                sabrFirst = desktopPlaybackSabrFirst(hints, forceDirect, Settings.shared.devtoolsPlaybackClient),
            )
        val result = resolvePlaybackResource(videoId, playbackHints, song, audioQuality, forceDirect)
        val failure = result.failure
        if (failure != null) onFailure(failure)
        if (showError && failure != null) reportPlaybackFetchFailure(failure, videoId, song, canShowError)
        return result.resource
            ?.takeUnless { keepsCanonicalMedia() && (it.musicVideoId ?: it.videoId) != videoId }
            ?.copy(videoId = videoId)
    }

    private suspend fun reportPlaybackFetchFailure(
        failure: Throwable,
        videoId: String,
        song: SongItem?,
        canShowError: () -> Boolean,
    ) {
        val shouldShow =
            withContext(Dispatchers.Main) {
                canShowError().also { allowed ->
                    if (allowed) showPlaybackFetchError(failure)
                }
            }
        if (!shouldShow) return
        PlaybackErrorReporter.report(
            error = failure,
            context =
                PlaybackErrorContext(
                    stage = "stream_resolve_direct",
                    videoId = videoId,
                    recovered = false,
                    song = song,
                ),
        )
    }

    private suspend fun resolvePlaybackResource(
        videoId: String,
        hints: ContentHints,
        sourceSong: SongItem?,
        audioQuality: AudioQuality? = null,
        forceRemote: Boolean = false,
    ): PlaybackFetchResult =
        try {
            val resource =
                if (hints.isLocal == true || videoId.startsWith("local_")) {
                    localPlaybackResource(videoId, hints)
                } else {
                    val resolver =
                        GlobalYouTubeRepository.streamResolver
                            ?: throw IllegalStateException("Stream resolver is not available")
                    if (forceRemote) {
                        resolver.resolveRemote(videoId, hints, audioQuality ?: playbackAudioQuality(), sourceSong = sourceSong)
                    } else {
                        resolver.resolve(videoId, hints, audioQuality ?: playbackAudioQuality(), sourceSong = sourceSong)
                    }
                }
            PlaybackFetchResult(resource = resource)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PlaybackFetchResult(failure = e)
        }

    private suspend fun showPlaybackFetchError(error: Throwable) {
        reportPlayerError(playbackFetchErrorMessage(error), error)
        PlaybackEventLog.error(
            PlaybackEventKind.RESOLVE,
            PlaybackErrorMessages.describe(error),
            videoId = currentTrack?.id,
            clientName = player.currentPlaybackResource.value?.clientName,
            profileId = player.currentPlaybackResource.value?.profileId,
            details =
                buildMap {
                    currentTrack?.let { putAll(it.toPlaybackLogDetails()) }
                    player.currentPlaybackResource.value?.let { putAll(it.toPlaybackLogDetails()) }
                },
            error = error,
        )
    }

    private suspend fun playbackFetchErrorMessage(error: Throwable): String = getString(error.playbackErrorResource(AuthState.isSignedIn))

    internal fun playTrackInternal(
        track: SongItem,
        list: List<SongItem>? = null,
        startPaused: Boolean = false,
        songsOnly: Boolean = false,
        shuffleModeEnabled: Boolean? = null,
        startIndex: Int? = null,
        queueEntryKey: Long? = null,
        expectedReplacementGeneration: Long? = null,
        resumeCurrent: Boolean = false,
        mixingOrigin: String? = null,
        explicitStart: Boolean = true,
    ) {
        clearPendingResumePrompt()
        cancelCrossfadeForManualAction()
        val restorePosition = pendingResumePosition?.takeIf { list?.isEmpty() == true && it.first == track.id }
        val generation = beginPlaybackTransition(resumePosition = restorePosition, preserveCast = true)

        fun isAllowedByReplacement(): Boolean =
            expectedReplacementGeneration == null || playbackReplacementGeneration == expectedReplacementGeneration

        desiredPlayback.value = !startPaused
        playbackTransitionJob =
            scope.launch {
                if (!isCurrentPlaybackTransition(generation) || !isAllowedByReplacement()) return@launch
                val playableTrack: SongItem
                if (!list.isNullOrEmpty()) {
                    val startIndex = startIndex ?: list.indexOfPlaylistOccurrence(track).takeIf { it >= 0 } ?: 0
                    if (queueEntryKey != null) {
                        val currentEntries = queue.state.value.entries
                        val currentIndex = currentEntries.indexOfFirst { it.key == queueEntryKey }
                        if (currentIndex < 0) {
                            if (isCurrentPlaybackTransition(generation)) {
                                isPlaybackResolving = false
                                desiredPlayback.value = player.wantsPlayback
                            }
                            return@launch
                        }
                        queue.skipTo(currentIndex)
                    } else if (list === queue.items.value) {
                        queue.skipTo(startIndex)
                    } else {
                        replaceQueue(
                            list,
                            startIndex,
                            songsOnly = songsOnly,
                            shuffleModeEnabled = shuffleModeEnabled,
                            mixingOrigin = mixingOrigin,
                        )
                    }
                    playableTrack = queue
                        .currentItem()
                        ?.takeIf { current -> !isSongBlocked(current) && (queueEntryKey != null || list.any { it.id == current.id }) }
                        ?: return@launch
                    Logger.i("PlayerState", "Set up queue with ${list.size} songs, starting at index $startIndex")
                } else if (list == null) {
                    if (isSongBlocked(track)) return@launch
                    replaceQueue(listOf(track), 0)
                    playableTrack = queue.currentItem()?.takeIf { !isSongBlocked(it) } ?: return@launch
                    Logger.i("PlayerState", "Set up single-song queue")
                } else {
                    if (isSongBlocked(track)) return@launch
                    playableTrack = track
                }

                val resumePosition =
                    pendingResumePosition?.takeIf { it.first == playableTrack.id }?.second
                        ?: podcastResumePosition(playableTrack)
                if (!isCurrentPlaybackTransition(generation) || !isAllowedByReplacement()) return@launch
                pendingResumePosition = resumePosition?.let { playableTrack.id to it }
                val isReplay = history.selectPlayback(playableTrack.id, generation, resumeCurrent)
                if (isReplay) {
                    coroutineContext[Job]?.invokeOnCompletion { cause ->
                        if (cause != null || !isAllowedByReplacement()) history.cancelReplay(generation)
                    }
                }
                if (playCastTrack(
                        playableTrack,
                        generation,
                        !startPaused,
                        resumePosition ?: 0L,
                        canCommit = ::isAllowedByReplacement,
                        onLoaded = { if (isReplay) finalizeHistory(nextSong = playableTrack, replayGeneration = generation) },
                    )
                ) {
                    history.cancelReplay(generation)
                    return@launch
                }

                suspend fun commitPlaybackHistory(song: SongItem): Boolean {
                    if (!isCurrentPlaybackTransition(generation) || !isAllowedByReplacement()) return false
                    if (!isReplay) return true
                    finalizeHistory(nextSong = song, replayGeneration = generation)
                    return isCurrentPlaybackTransition(generation) && isAllowedByReplacement()
                }

                fun preparePaused() = resumePosition != null || !playbackTransitions.playbackIntent(desiredPlayback.value)
                val forcedClientId = forcedPlaybackClientId()
                val localResource =
                    withContext(Dispatchers.IO) {
                        if (forcedClientId == null) DownloadManager.getLocalPlaybackResource(playableTrack.id, playableTrack) else null
                    }
                val cachedResource =
                    if (forcedClientId == null && localResource == null) {
                        withContext(
                            Dispatchers.IO,
                        ) { runCatching { SongCacheManager.getCachedPlaybackResource(playableTrack.id, playableTrack) }.getOrNull() }
                    } else {
                        null
                    }
                if (!isCurrentPlaybackTransition(generation) || !isAllowedByReplacement()) return@launch
                val pendingTransitionId = player.beginPendingPlayback(playableTrack)
                if (currentTrack?.id != playableTrack.id || history.currentSongId != playableTrack.id) {
                    LyricsState.clearLyrics()
                    val shouldFetchLyrics =
                        UiState.showLyricsDrawer ||
                            (UiState.showVideoFullscreen && UiState.showVideoFullscreenLyrics) ||
                            isSubtitleActive
                    if (shouldFetchLyrics) {
                        LyricsState.fetchLyrics(playableTrack)
                    }
                }
                updateCurrentTrack(playableTrack, startArtworkFetch = true)
                markVideoUnavailable()
                video.setResolving(true)
                if (localResource != null) {
                    if (!isCurrentPlaybackTransition(generation) || !isAllowedByReplacement()) return@launch
                    val played =
                        withContext(Dispatchers.IO) {
                            player.playPending(playableTrack, localResource, pendingTransitionId, preparePaused()) {
                                isCurrentPlaybackTransition(generation) && isAllowedByReplacement()
                            }
                        }
                    if (played && commitPlaybackHistory(playableTrack)) {
                        if (explicitStart && !startPaused && playbackTransitions.playbackIntent(desiredPlayback.value)) {
                            markAutomaticSleepTimerStart()
                        }
                        attachBackgroundVideoResource(playableTrack, generation)
                        startAutomaticSleepTimerIfPending()
                        Logger.i("PlayerState", "Started local playback")
                    } else if (isCurrentPlaybackTransition(generation)) {
                        clearAutomaticSleepTimerPendingStart()
                        if (!played) video.setResolving(false)
                    }
                } else if (cachedResource != null) {
                    if (!isCurrentPlaybackTransition(generation) || !isAllowedByReplacement()) return@launch
                    val played =
                        withContext(Dispatchers.IO) {
                            player.playPending(playableTrack, cachedResource, pendingTransitionId, preparePaused()) {
                                isCurrentPlaybackTransition(generation) && isAllowedByReplacement()
                            }
                        }
                    if (played && commitPlaybackHistory(playableTrack)) {
                        if (explicitStart && !startPaused && playbackTransitions.playbackIntent(desiredPlayback.value)) {
                            markAutomaticSleepTimerStart()
                        }
                        attachBackgroundVideoResource(playableTrack, generation)
                        startAutomaticSleepTimerIfPending()
                        Logger.i("PlayerState", "Started cached playback")
                    } else if (isCurrentPlaybackTransition(generation)) {
                        clearAutomaticSleepTimerPendingStart()
                        if (!played) video.setResolving(false)
                    }
                } else {
                    val resource =
                        withContext(Dispatchers.IO) {
                            fetchSelectedPlaybackResource(
                                playableTrack,
                                generation,
                                canCommit = ::isAllowedByReplacement,
                            )
                        }
                    if (resource != null && isCurrentPlaybackTransition(generation) && isAllowedByReplacement()) {
                        val liveTrack = playableTrack.matchingLiveState(resource)
                        if (liveTrack !== playableTrack) {
                            queue.replaceCurrent(liveTrack)
                            withContext(Dispatchers.Main) {
                                updateTrackMetadata(liveTrack, startArtworkFetch = false)
                            }
                        }
                        if (!isCurrentPlaybackTransition(generation) || !isAllowedByReplacement()) return@launch
                        val played =
                            withContext(Dispatchers.IO) {
                                player.playPending(liveTrack, resource, pendingTransitionId, preparePaused()) {
                                    isCurrentPlaybackTransition(generation) && isAllowedByReplacement()
                                }
                            }
                        if (played && commitPlaybackHistory(liveTrack)) {
                            if (explicitStart && !startPaused && playbackTransitions.playbackIntent(desiredPlayback.value)) {
                                markAutomaticSleepTimerStart()
                            }
                            onTrackPlaybackStarted(liveTrack, resource, generation)
                            Logger.i("PlayerState", "Started playback")
                        } else if (isCurrentPlaybackTransition(generation)) {
                            clearAutomaticSleepTimerPendingStart()
                            if (!played) video.setResolving(false)
                        }
                    } else if (isCurrentPlaybackTransition(generation)) {
                        clearAutomaticSleepTimerPendingStart()
                        video.setResolving(false)
                    }
                }
                if (resumePosition != null && playableTrack.duration == null && restorePosition == null &&
                    pendingResumePosition?.second == resumePosition
                ) {
                    val position = podcastResumePosition(playableTrack, player.duration.value)
                    if (!isCurrentPlaybackTransition(generation) || !isAllowedByReplacement()) return@launch
                    pendingResumePosition = position?.let { playableTrack.id to it }
                }
                if (completeDesktopPlaybackResume(
                        positionMs = pendingResumePosition?.second ?: resumePosition,
                        prepared = player.playbackReady,
                        currentTransition = isCurrentPlaybackTransition(generation) && isAllowedByReplacement(),
                        desiredPlaying = { desiredPlayback.value },
                        seek = player::seekTo,
                        setPlaying = player::setPlaying,
                    )
                ) {
                    pendingResumePosition = null
                    persistPlaybackState()
                }
            }
    }

    /** Waits until playback starts, for Listen Together synchronization. */
    internal suspend fun playTrackInternalSuspend(
        track: SongItem,
        list: List<SongItem>? = null,
        startIndex: Int? = null,
        startPaused: Boolean = false,
        resumeCurrent: Boolean = false,
        // Synchronized songs load paused and start later, so startPaused does not say whether playback is wanted.
        wantsPlayback: () -> Boolean = { true },
        onSelection: (Long) -> Unit = {},
        shouldCommit: () -> Boolean = { true },
        onFetchFailure: (Throwable) -> Unit = {},
    ): Boolean {
        val generation =
            withContext(Dispatchers.Main) {
                if (!shouldCommit()) return@withContext null
                beginPlaybackTransition(allowAutomaticCache = false).also(onSelection)
            } ?: return false

        val loadContext = currentCoroutineContext()

        fun isCurrent(): Boolean = loadContext.isActive && shouldCommit() && isCurrentPlaybackTransition(generation)
        return withTrackedPlaybackTransition(generation, keepPendingReplay = { list?.isEmpty() == true && isCurrent() }) {
            val stagedQueue =
                withContext(Dispatchers.Main) {
                    if (!isCurrent()) return@withContext null
                    val songs = list ?: listOf(track)
                    if (songs.isEmpty()) return@withContext null
                    val index = startIndex ?: songs.indexOfPlaylistOccurrence(track).takeIf { it >= 0 } ?: 0
                    val selected = songs.getOrNull(index)
                    val blocked = BlockedContent.snapshot()
                    val playable = BlockedContent.filterPlayableSongs(songs, blocked)
                    val adjustedIndex =
                        if (selected != null && !selected.isUnavailable && !blocked.isBlocked(selected)) {
                            songs.take(index).count { !it.isUnavailable && !blocked.isBlocked(it) }
                        } else {
                            index.coerceIn(0, playable.lastIndex.coerceAtLeast(0))
                        }
                    MusicQueue().apply { setQueue(playable, adjustedIndex) }.also {
                        if (it.currentItem() != null) player.pause()
                    }
                }
            val playableTrack =
                if (list?.isEmpty() == true) track.takeIf { !isSongBlocked(it) } else stagedQueue?.currentItem()
            if (playableTrack == null) return@withTrackedPlaybackTransition false

            val forcedClientId = forcedPlaybackClientId()
            val localResource =
                withContext(Dispatchers.IO) {
                    if (forcedClientId == null) DownloadManager.getLocalPlaybackResource(playableTrack.id, playableTrack) else null
                }
            val cachedResource =
                if (forcedClientId == null && localResource == null) {
                    withContext(
                        Dispatchers.IO,
                    ) { runCatching { SongCacheManager.getCachedPlaybackResource(playableTrack.id, playableTrack) }.getOrNull() }
                } else {
                    null
                }
            if (!isCurrent()) return@withTrackedPlaybackTransition false
            val (isReplay, pendingTransitionId) =
                withContext(Dispatchers.Main) {
                    if (!isCurrent()) return@withContext null
                    val isReplay = history.selectPlayback(playableTrack.id, generation, resumeCurrent)
                    val pendingTransitionId = if (stagedQueue == null) player.beginPendingPlayback(playableTrack) else null
                    if (pendingTransitionId != null) {
                        if (currentTrack?.id != playableTrack.id || history.currentSongId != playableTrack.id) {
                            LyricsState.clearLyrics()
                            val shouldFetchLyrics =
                                UiState.showLyricsDrawer ||
                                    (UiState.showVideoFullscreen && UiState.showVideoFullscreenLyrics) ||
                                    isSubtitleActive
                            if (shouldFetchLyrics) LyricsState.fetchLyrics(playableTrack)
                        }
                        updateCurrentTrack(playableTrack, startArtworkFetch = true)
                        markVideoUnavailable()
                    }
                    video.setResolving(true)
                    isReplay to pendingTransitionId
                } ?: return@withTrackedPlaybackTransition false
            if (!isCurrent()) return@withTrackedPlaybackTransition false

            suspend fun prepareTrack(
                song: SongItem,
                resource: PlaybackResource,
            ): Boolean =
                if (pendingTransitionId != null) {
                    player.playPending(song, resource, pendingTransitionId, startPaused, ::isCurrent)
                } else {
                    player.prepareAndPlay(song, resource, resumePlayback = !startPaused, shouldCommit = ::isCurrent)
                }
            if (localResource != null) {
                if (!isCurrent()) return@withTrackedPlaybackTransition false
                if (!prepareTrack(playableTrack, localResource)) {
                    withContext(Dispatchers.Main) {
                        if (isCurrent()) video.setResolving(false)
                    }
                    return@withTrackedPlaybackTransition false
                }
                attachBackgroundVideoResource(playableTrack, generation)
                Logger.i("PlayerState", "Started local playback (suspend)")
            } else if (cachedResource != null) {
                if (!isCurrent()) return@withTrackedPlaybackTransition false
                if (!prepareTrack(playableTrack, cachedResource)) {
                    withContext(Dispatchers.Main) {
                        if (isCurrent()) video.setResolving(false)
                    }
                    return@withTrackedPlaybackTransition false
                }
                attachBackgroundVideoResource(playableTrack, generation)
                Logger.i("PlayerState", "Started cached playback (suspend)")
            } else {
                val resource =
                    fetchPlaybackResourceWhenReachable(playableTrack, ::isCurrent, wantsPlayback, onFetchFailure)
                if (resource != null && isCurrent()) {
                    val liveTrack = playableTrack.matchingLiveState(resource)
                    if (liveTrack !== playableTrack) (stagedQueue ?: queue).replaceCurrent(liveTrack)
                    if (!prepareTrack(liveTrack, resource)) {
                        withContext(Dispatchers.Main) {
                            if (isCurrent()) video.setResolving(false)
                        }
                        return@withTrackedPlaybackTransition false
                    }
                    if (resource.hasVideo) {
                        withContext(Dispatchers.Main) {
                            video.setAvailability(true)
                            if (playableTrack.isVideoSong || UiState.showVideoViewer || UiState.showVideoFullscreen || isVideoActive) {
                                LyricsState.retimeCurrentLyricsIfPossible()
                            }
                            if (UiState.showVideoViewer || UiState.showVideoFullscreen || isVideoActive) {
                                startVideo()
                            }
                        }
                    } else {
                        if (resource.isSabr) {
                            withContext(Dispatchers.Main) { markVideoUnavailable() }
                        } else {
                            attachBackgroundVideoResource(playableTrack, generation)
                        }
                    }
                    Logger.i("PlayerState", "Started playback (suspend)")
                } else {
                    withContext(Dispatchers.Main) {
                        if (isCurrent()) video.setResolving(false)
                    }
                    return@withTrackedPlaybackTransition false
                }
            }

            var waited = 0L
            while (isCurrent() && currentTrack?.id != playableTrack.id && waited < 5000L) {
                delay(50.milliseconds)
                waited += 50
            }
            withContext(Dispatchers.Main) {
                if (!isCurrent() || currentTrack?.id != playableTrack.id) return@withContext false
                if (stagedQueue != null) replaceQueue(stagedQueue.items.value, stagedQueue.currentIndex.value)
                if (isReplay) finalizeHistory(nextSong = playableTrack, replayGeneration = generation)
                isCurrent()
            }
        }
    }

    private suspend fun podcastResumePosition(
        song: SongItem,
        durationMs: Long = song.duration?.times(1000L) ?: 0L,
    ): Long? {
        if (!song.isPodcast || isListenTogetherGuest() || deviceConnect.isActive) return null
        podcastProgress.flush()?.join()
        return withContext(Dispatchers.IO) { PodcastLibrary.resumePosition(database, song, durationMs = durationMs) }
    }

    private suspend fun playCastTrack(
        song: SongItem,
        generation: Long,
        startPlaying: Boolean,
        positionMs: Long = 0L,
        resource: PlaybackResource? = null,
        canCommit: () -> Boolean = { true },
        onLoaded: suspend () -> Unit = {},
    ): Boolean {
        return when (
            castPlayback.replaceTrack(song, positionMs, startPlaying, resource) {
                isCurrentPlaybackTransition(generation) && canCommit()
            }
        ) {
            DesktopCastTrackResult.LOCAL -> {
                false
            }

            DesktopCastTrackResult.SUPERSEDED -> {
                true
            }

            DesktopCastTrackResult.LOADED -> {
                if (!isCurrentPlaybackTransition(generation) || !canCommit()) return true
                player.beginPendingPlayback(song)
                updateCurrentTrack(song, startArtworkFetch = true)
                markVideoUnavailable()
                pendingResumePosition = null
                isPlaybackResolving = false
                playbackTransitions.finish(generation)
                onLoaded()
                true
            }
        }
    }

    private suspend fun playQueueTrack(
        song: SongItem,
        resource: PlaybackResource,
        generation: Long,
        startPlaying: Boolean,
        automaticStart: Boolean = false,
    ) {
        var handedOff = false
        try {
            val previousSongId = player.currentSong.value?.id
            val position = podcastResumePosition(song, (song.duration ?: resource.durationSeconds)?.times(1000L) ?: 0L)
            if (!isCurrentPlaybackTransition(generation)) return
            pendingResumePosition = song.id to (position ?: 0L)
            handedOff = true
            // The song observer only closes a play when the song ID changes, so a duplicate queue entry closes it here.
            if (playCastTrack(
                    song,
                    generation,
                    startPlaying,
                    position ?: 0L,
                    resource,
                    onLoaded = { if (previousSongId == song.id) finalizeHistory(nextSong = song) },
                )
            ) {
                return
            }
            val localResource =
                if (resource.isCastTemporaryFile()) {
                    var fallbackFailure: Throwable? = null
                    val fetched =
                        withContext(Dispatchers.IO) {
                            fetchPlaybackResourceWhenReachable(
                                song,
                                isCurrent = { isCurrentPlaybackTransition(generation) },
                                onFailure = { fallbackFailure = it },
                            )
                        }
                    if (fetched == null) {
                        if (isCurrentPlaybackTransition(generation)) {
                            player.beginPendingPlayback(song)
                            updateCurrentTrack(song, startArtworkFetch = true)
                            reportPlayerError(
                                fallbackFailure?.let { playbackFetchErrorMessage(it) }
                                    ?: getString(Res.string.playback_error_track_unavailable),
                                fallbackFailure,
                            )
                            handleTerminalPlaybackFailure(PlaybackFailureClassifier.fromThrowable(fallbackFailure))
                        }
                        return
                    }
                    fetched
                } else {
                    resource
                }
            if (!isCurrentPlaybackTransition(generation)) return
            withContext(Dispatchers.IO) {
                player.play(
                    song,
                    localResource,
                    startPaused = !playbackTransitions.playbackIntent(desiredPlayback.value) || position != null,
                )
            }
            if (!isCurrentPlaybackTransition(generation)) {
                clearAutomaticSleepTimerPendingStart()
                return
            }
            if (automaticStart && playbackTransitions.playbackIntent(desiredPlayback.value)) {
                markAutomaticSleepTimerStart()
            }
            refreshCurrentTrackOccurrenceId(song)
            if (completeDesktopPlaybackResume(
                    positionMs = pendingResumePosition?.second,
                    prepared = player.playbackReady,
                    currentTransition = true,
                    desiredPlaying = { playbackTransitions.playbackIntent(desiredPlayback.value) },
                    seek = { if (it > 0L || position != null) player.seekTo(it) },
                    setPlaying = player::setPlaying,
                )
            ) {
                pendingResumePosition = null
            }
            if (previousSongId == song.id && externalReportingEnabled) {
                scrobbleManager.onPlayerStateChanged(startPlaying, song, newPlayback = true)
            }
            if (automaticStart && player.loadError.value != null) {
                clearAutomaticSleepTimerPendingStart()
            }
            onTrackPlaybackStarted(song, localResource, generation)
        } finally {
            if (!handedOff) resource.discardCastTemporaryFile()
        }
    }

    private fun attachBackgroundVideoResource(
        song: SongItem,
        generation: Long,
    ) = video.attachBackgroundResource(song, generation)

    fun skipNext(
        fromEOF: Boolean = false,
        fromListenTogether: Boolean = false,
        fromRemoteControl: Boolean = false,
        fromFailure: Boolean = false,
    ) {
        if (!fromEOF && !fromFailure && !fromListenTogether) {
            _playbackReplacementGeneration.incrementAndGet()
            _explicitPlaybackGeneration.updateAndGet { it + 1 }
        }
        if ((fromEOF || fromFailure) && deviceConnect.isActive) {
            deviceConnect.playbackEnded()
            return
        }
        if (!fromEOF && !fromFailure && !fromListenTogether && deviceConnect.intercept(DcPlaybackCommand(DcPlaybackAction.NEXT))) return
        if ((!fromEOF || fromFailure) && !fromListenTogether && isListenTogetherGuest()) return

        if (fromEOF && sleepTimerStopAfterCurrentSong) {
            setPlaybackPlaying(false)
            clearSleepTimer()
            return
        }
        if (!fromEOF && !fromFailure && !castManager.state.value.isConnected && transitions.finishCrossfadeForSkip()) return
        if (!(fromEOF && repeatMode == RepeatMode.ONE) &&
            skipToSavedSong(
                backward = false,
                startPlaying =
                    when {
                        fromEOF || fromFailure -> true
                        fromListenTogether || fromRemoteControl -> player.wantsPlayback
                        else -> null
                    },
                stopWithoutTarget = fromEOF || fromFailure,
                canRepeatCurrent = fromEOF,
                explicitStart = !fromEOF && !fromFailure && !fromListenTogether,
            )
        ) {
            return
        }

        val startPlaying =
            if (fromEOF || fromFailure || fromListenTogether || fromRemoteControl || castManager.state.value.isConnected) {
                fromEOF || fromFailure || (
                    castManager.state.value
                        .takeIf { it.isConnected }
                        ?.isPlaying ?: player.wantsPlayback
                )
            } else {
                localSongChangeStartsPlayback()
            }
        val explicitStart = !fromEOF && !fromFailure && !fromListenTogether && startPlaying
        if (!castManager.state.value.isConnected && !fromEOF && queue.peekNext()?.let(::isSongBlocked) != true &&
            transitions.promoteNext(startPlaying) {
                beginPlaybackTransition(preservePreparedNext = true)
                desiredPlayback.value = startPlaying
                if (explicitStart) markAutomaticSleepTimerStart()
                stopVideo()
            }
        ) {
            isPlaybackResolving = false
            playbackTransitions.finish(playbackTransitionGeneration)
            startAutomaticSleepTimerIfPending()
            val resource = player.currentPlaybackResource.value
            val song = player.currentSong.value
            if (resource?.hasVideo == true && song != null) {
                val generation = playbackTransitionGeneration
                playbackTransitionJob =
                    scope.launch {
                        if (isCurrentPlaybackTransition(generation)) onTrackPlaybackStarted(song, resource, generation)
                    }
            } else if (resource?.isSabr == true) {
                markVideoUnavailable()
            }
            return
        }
        val previousError = playerErrorMessage to playerErrorDetails
        val previousResumePosition = pendingResumePosition
        val generation = beginPlaybackTransition(preserveCast = true)
        desiredPlayback.value = startPlaying
        playbackTransitionJob =
            scope.launch {
                stopVideo()
                val track = currentTrack
                var decision =
                    decidePlaybackQueueTransition(
                        repeatMode = repeatMode,
                        fromEof = fromEOF,
                        currentTrack = track?.takeUnless(::isSongBlocked),
                        queueItems = queue.items.value,
                        currentIndex = queue.currentIndex.value,
                        autoLoadMore = Settings.shared.autoLoadMore,
                    )
                if (decision.action == PlaybackQueueAction.REPLAY_CURRENT) {
                    val replaySong = decision.song ?: return@launch
                    // The song ID does not change on a replay, so the song observer cannot close the previous play.
                    if (playCastTrack(
                            replaySong,
                            generation,
                            startPlaying,
                            onLoaded = { finalizeHistory(nextSong = replaySong) },
                        )
                    ) {
                        return@launch
                    }
                    val resource = withContext(Dispatchers.IO) { fetchSelectedPlaybackResource(replaySong, generation) }
                    if (resource != null && isCurrentPlaybackTransition(generation)) {
                        withContext(Dispatchers.IO) {
                            player.play(
                                replaySong,
                                resource,
                                startPaused = !playbackTransitions.playbackIntent(desiredPlayback.value),
                            )
                        }
                        if (!isCurrentPlaybackTransition(generation)) {
                            clearAutomaticSleepTimerPendingStart()
                            return@launch
                        }
                        if (explicitStart && playbackTransitions.playbackIntent(desiredPlayback.value)) {
                            markAutomaticSleepTimerStart()
                        }
                        onTrackPlaybackStarted(replaySong, resource, generation)
                        finalizeHistory(nextSong = replaySong)
                        scrobbleManager.onPlaybackInstanceStart(replaySong)
                        return@launch
                    }
                    if (resource == null) return@launch
                    decision =
                        decidePlaybackQueueTransition(
                            repeatMode = repeatMode,
                            fromEof = fromEOF,
                            currentTrack = track,
                            queueItems = queue.items.value,
                            currentIndex = queue.currentIndex.value,
                            repeatCurrentAttempted = true,
                            autoLoadMore = Settings.shared.autoLoadMore,
                        )
                }

                if (decision.action == PlaybackQueueAction.PLAY_NEXT && decision.song != null) {
                    var resolveFailure: Throwable? = null
                    val next =
                        resolveNextQueueOccurrence(
                            queue,
                            { isCurrentPlaybackTransition(generation) },
                            onDiscard = { it.discardCastTemporaryFile() },
                        ) { target ->
                            val targetKey = queue.state.value.let { it.entries.getOrNull(it.currentIndex + 1)?.key }
                            if (castManager.state.value.isConnected) {
                                castPlayback.resolveTrack(target, onFailure = { resolveFailure = it }) {
                                    isCurrentPlaybackTransition(generation) &&
                                        queue.state.value.let { it.entries.getOrNull(it.currentIndex + 1)?.key } == targetKey
                                }
                            } else {
                                withContext(Dispatchers.IO) {
                                    fetchPlaybackResourceWhenReachable(
                                        target,
                                        isCurrent = {
                                            isCurrentPlaybackTransition(generation) &&
                                                queue.state.value.let { it.entries.getOrNull(it.currentIndex + 1)?.key } == targetKey
                                        },
                                        onFailure = { resolveFailure = it },
                                    )
                                }
                            }
                        }
                    if (next != null) {
                        val resource = next.second
                        if (resource != null) {
                            playQueueTrack(next.first, resource, generation, startPlaying, explicitStart)
                        } else {
                            player.beginPendingPlayback(next.first)
                            updateCurrentTrack(next.first, startArtworkFetch = true)
                            reportPlayerError(
                                resolveFailure?.let { playbackFetchErrorMessage(it) }
                                    ?: getString(Res.string.playback_error_track_unavailable),
                                resolveFailure,
                            )
                            handleTerminalPlaybackFailure(PlaybackFailureClassifier.fromThrowable(resolveFailure))
                        }
                        return@launch
                    }
                    if (!isCurrentPlaybackTransition(generation) || queue.peekNext() != null) return@launch
                    decision =
                        decidePlaybackQueueTransition(
                            repeatMode,
                            fromEOF,
                            track,
                            queue.items.value,
                            queue.currentIndex.value,
                            repeatCurrentAttempted = true,
                            autoLoadMore = Settings.shared.autoLoadMore,
                        )
                }
                if (decision.action == PlaybackQueueAction.RESTART_QUEUE) {
                    val first = queue.skipTo(0)
                    queueChanged()
                    if (first != null) {
                        val resource = fetchSelectedPlaybackResourceOnIo(first, generation)
                        if (resource != null) {
                            if (isCurrentPlaybackTransition(generation)) {
                                playQueueTrack(first, resource, generation, startPlaying, explicitStart)
                            } else {
                                resource.discardCastTemporaryFile()
                            }
                        }
                    }
                } else if (decision.action == PlaybackQueueAction.AUTOPLAY) {
                    tryLoadAndQueueRecommendations(startPlaying, explicitStart)
                    // Without a recommendation to move to, the failed song stays, so its error must stay with it.
                    if (fromFailure && isCurrentPlaybackTransition(generation) && queue.currentItem()?.id == track?.id) {
                        desiredPlayback.value = false
                        isPlaybackResolving = false
                        playbackTransitions.finish(generation)
                        pendingResumePosition = previousResumePosition
                        playerErrorMessage = previousError.first
                        playerErrorDetails = previousError.second
                        showPlayerError = true
                    }
                }
            }
    }

    internal fun skipNextFromListenTogether() {
        skipNext(fromListenTogether = true)
    }

    private suspend fun tryLoadAndQueueRecommendations(
        startPlaying: Boolean,
        automaticStart: Boolean = false,
    ) {
        loadRecommendations(
            candidateLimit = 4,
            playImmediately = true,
            startPlaying = startPlaying,
            automaticStart = automaticStart,
        )
    }

    private suspend fun loadRecommendations(
        candidateLimit: Int,
        playImmediately: Boolean,
        startPlaying: Boolean = player.wantsPlayback,
        automaticStart: Boolean = false,
        shouldCommit: () -> Boolean = { true },
        acceptCandidate: (suspend (MusicQueueSnapshot) -> Boolean)? = null,
    ) {
        val seed = currentTrack ?: return
        val generation = playbackTransitionGeneration
        val canCommit = { shouldCommit() && isCurrentPlaybackTransition(generation) && canLoadRecommendations(seed) }
        val next = radio.load(candidateLimit, seed, playImmediately, canCommit, acceptCandidate) ?: return

        fun canPlay() =
            shouldCommit() && isCurrentPlaybackTransition(generation) &&
                Settings.shared.autoLoadMore && !deviceConnect.isFollowing && !syncSession.finite && !isListenTogetherGuest() &&
                currentTrack?.id == seed.id && queue.currentItem()?.id == next.id
        if (!canPlay()) return
        val resource = fetchSelectedPlaybackResourceOnIo(next, generation, canCommit = ::canPlay) ?: return
        if (!canPlay()) {
            resource.discardCastTemporaryFile()
            return
        }
        playQueueTrack(next, resource, generation, startPlaying, automaticStart)
    }

    /**
     * While offline mode is on, moves to the nearest queued song that plays from storage. Returns false when the normal
     * skip already does the right thing.
     */
    private fun skipToSavedSong(
        backward: Boolean,
        startPlaying: Boolean?,
        stopWithoutTarget: Boolean = false,
        canRepeatCurrent: Boolean = false,
        explicitStart: Boolean = true,
    ): Boolean {
        if (!PlaybackNetworkStateStore.blocked.value || castManager.state.value.isConnected) return false
        val state = queue.state.value
        val neighbor = state.currentIndex + if (backward) -1 else 1
        if (neighbor !in state.entries.indices && repeatMode != RepeatMode.ALL) return false
        val target =
            savedQueueIndex(backward)
                ?: state.currentIndex.takeIf { index ->
                    canRepeatCurrent && repeatMode == RepeatMode.ALL &&
                        state.entries
                            .getOrNull(index)
                            ?.song
                            ?.let(::playsFromStorage) == true
                }
        when {
            target == neighbor -> {
                return false
            }

            target != null -> {
                playQueueOccurrence(
                    state.entries[target].key,
                    startPlayingOverride = startPlaying,
                    explicitStart = explicitStart,
                )
            }

            stopWithoutTarget -> {
                setPlaybackPlaying(false)
            }
        }
        return true
    }

    private fun savedQueueIndex(backward: Boolean): Int? =
        nextOfflineQueueIndex(queue.items.value, queue.currentIndex.value, repeatMode == RepeatMode.ALL, backward, ::playsFromStorage)

    private fun playsFromStorage(song: SongItem): Boolean =
        song.isLocal || DownloadManager.getLocalAudioPath(song.id) != null || SongCacheManager.getCachedFilePath(song.id) != null

    fun skipPrevious(
        fromListenTogether: Boolean = false,
        fromRemoteControl: Boolean = false,
    ) {
        val currentPos = currentMediaPositionMs()
        val isLive = isLiveStream

        val previousIndex =
            queue.state.value.let { desktopPreviousQueueIndex(it.currentIndex, it.entries.lastIndex, repeatMode, isLive) }
        if (!fromListenTogether) {
            if ((isLive || currentPos <= 3_000L) && previousIndex != null) {
                _playbackReplacementGeneration.incrementAndGet()
            }
            _explicitPlaybackGeneration.updateAndGet { it + 1 }
        }
        if (!fromListenTogether && deviceConnect.intercept(DcPlaybackCommand(DcPlaybackAction.PREVIOUS))) return
        if (!fromListenTogether && isListenTogetherGuest()) return

        if ((isLiveStream || currentPos <= 3_000L) && previousIndex != null &&
            skipToSavedSong(
                backward = true,
                startPlaying = player.wantsPlayback.takeIf { fromListenTogether || fromRemoteControl },
                explicitStart = !fromListenTogether,
            )
        ) {
            return
        }

        val startPlaying =
            if (fromListenTogether || fromRemoteControl ||
                castManager.state.value.isConnected
            ) {
                castManager.state.value
                    .takeIf { it.isConnected }
                    ?.isPlaying ?: player.wantsPlayback
            } else {
                localSongChangeStartsPlayback()
            }
        cancelCrossfadeForManualAction()
        val changesTrack = previousIndex != null && (isLive || currentPos <= 3_000L)
        val restartPosition = desktopPreviousRestartPosition(pendingResumePosition, currentPos, isLive, previousIndex != null)
        val generation = beginPlaybackTransition(resumePosition = restartPosition, preserveCast = true)
        desiredPlayback.value = startPlaying
        playbackTransitionJob =
            scope.launch {
                val previous = if (isLive || currentPos <= 3_000L) previousIndex?.let(queue::skipTo) else null
                if (previous != null) {
                    MetroEasterEggState.markSkip(queue.state.value.let { it.entries.getOrNull(it.currentIndex)?.key })
                    val resource = fetchSelectedPlaybackResourceOnIo(previous, generation)
                    if (resource != null) {
                        if (isCurrentPlaybackTransition(generation)) {
                            playQueueTrack(
                                previous,
                                resource,
                                generation,
                                startPlaying,
                                automaticStart = !fromListenTogether && startPlaying && changesTrack,
                            )
                        } else {
                            resource.discardCastTemporaryFile()
                        }
                    }
                } else if (!isLive) {
                    seekToPositionInternal(0)
                }
            }
    }

    val isLiveStream: Boolean
        get() =
            currentTrack?.isLive == true ||
                player.currentSong.value?.isLive == true ||
                player.currentPlaybackResource.value?.isLive == true

    val canSkipPrevious: Boolean
        get() = if (isLiveStream) queue.hasPrevious() else true

    val canSeek: Boolean
        get() = !isLiveStream

    internal fun skipPreviousFromListenTogether() {
        skipPrevious(fromListenTogether = true)
    }

    fun addToQueue(
        songs: List<SongItem>,
        advanceGeneration: Boolean = true,
        expectedReplacementGeneration: Long? = null,
    ) {
        if (expectedReplacementGeneration != null &&
            playbackReplacementGeneration != expectedReplacementGeneration
        ) {
            return
        }
        val filteredSongs = BlockedContent.filterPlayableSongs(songs)
        if (advanceGeneration && !isListenTogetherGuest() && filteredSongs.isNotEmpty()) {
            _explicitPlaybackGeneration.updateAndGet { it + 1 }
        }
        if (deviceConnect.intercept(
                DcPlaybackCommand(
                    DcPlaybackAction.ADD,
                    songs = filteredSongs,
                    preventDuplicates = Settings.shared.preventDuplicateTracksInQueue,
                    addBeforeUpcoming = Settings.shared.addToQueueBeforeUpcoming,
                ),
            )
        ) {
            return
        }
        if (isListenTogetherGuest() || filteredSongs.isEmpty()) return

        enqueueSongs(filteredSongs, playNext = false, expectedReplacementGeneration = expectedReplacementGeneration)
    }

    fun addToQueue(song: SongItem) = addToQueue(listOf(song))

    fun blockArtist(artist: ArtistTiny) {
        val artistId = artist.id ?: return
        BlockedContent.blockArtist(artist)
        relatedSongs = relatedSongs.filterNot { song -> song.artists.any { it.id == artistId } }
        removeQueueItems(
            queue.items.value.indices
                .filter { index ->
                    index != queue.currentIndex.value &&
                        queue.items.value[index]
                            .artists
                            .any { it.id == artistId }
                }.toSet(),
        )
        currentTrack?.takeIf { song -> song.artists.any { it.id == artistId } }?.let { song ->
            autoSkipBlockedSong(song.id)
        }
    }

    fun stopSleepTimerAtEndOfPlaylist(fadeOut: Boolean) {
        if (isListenTogetherGuest()) return
        clearSleepTimer()
        waitForPlaylistEnd(fadeOut)
        sleepTimerPlaylistJob =
            scope.launch {
                // Songs added or removed while waiting or on the last song move the end, so arm and disarm as the queue changes.
                var armed: Boolean? = null
                var previousKey: Long? = null
                queue.state.collect { state ->
                    val key = state.entries.getOrNull(state.currentIndex)?.key
                    val atEnd = state.isAtPlaylistEnd()
                    if (atEnd != armed) {
                        if (atEnd) {
                            // Promotion to the last song may happen mid-crossfade into it, which must finish.
                            startSleepTimer(
                                0L,
                                stopAfterCurrentSong = true,
                                fadeOut = fadeOut,
                                stopAtEndOfPlaylist = true,
                                cancelTransition = armed == null || key == previousKey,
                            )
                        } else {
                            waitForPlaylistEnd(fadeOut)
                        }
                        armed = atEnd
                    }
                    previousKey = key
                }
            }
    }

    private fun waitForPlaylistEnd(fadeOut: Boolean) {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        sleepTimerRevision++
        sleepTimerDeadline = null
        applySleepTimerGain(1f)
        sleepTimerStopAfterCurrentSong = false
        sleepTimerTimeLeftMs.value = 0L
        sleepTimerStopAtEndOfPlaylist = true
        sleepTimerFadeOut = fadeOut
        sleepTimerAutomatic = false
        sleepTimerEnabled = true
    }

    fun startSleepTimer(
        durationMs: Long,
        stopAfterCurrentSong: Boolean,
        fadeOut: Boolean,
        finishCurrentSong: Boolean = false,
        stopAtEndOfPlaylist: Boolean = false,
        cancelTransition: Boolean = true,
        automatic: Boolean = false,
    ) {
        if (isListenTogetherGuest() || (!stopAfterCurrentSong && durationMs <= 0L)) return
        sleepTimerRevision++
        if (!stopAtEndOfPlaylist) {
            sleepTimerPlaylistJob?.cancel()
            sleepTimerPlaylistJob = null
        }
        sleepTimerJob?.cancel()
        sleepTimerDeadline = null
        applySleepTimerGain(1f)
        sleepTimerStopAfterCurrentSong = stopAfterCurrentSong
        sleepTimerStopAtEndOfPlaylist = stopAtEndOfPlaylist
        sleepTimerFinishCurrentSong = finishCurrentSong
        sleepTimerFadeOut = fadeOut
        sleepTimerAutomatic = automatic
        sleepTimerEnabled = true
        if (stopAfterCurrentSong) {
            // Without a cancel, sleepTimerStopAfterCurrentSong still blocks preparing the song after this one.
            if (cancelTransition) transitions.cancel()
            sleepTimerTimeLeftMs.value = 0L
            sleepTimerJob =
                scope.launch {
                    endOfSongSleepTimerProgress(playbackPosition, playbackDuration, player.playbackSpeed).collect { (remaining, gain) ->
                        sleepTimerTimeLeftMs.value = remaining ?: 0L
                        if (fadeOut) applySleepTimerGain(gain)
                    }
                }
            return
        }
        val deadline = SleepTimerDeadline(durationMs)
        sleepTimerDeadline = deadline
        sleepTimerTimeLeftMs.value = durationMs
        sleepTimerJob =
            scope.launch {
                deadline.awaitExpiry(
                    fadeOut,
                    sleepTimerTimeLeftMs,
                    playbackUiVisible,
                    playbackChanges = combine(playbackPosition, snapshotFlow { isPlaying }) { _, _ -> Unit },
                    applyGain = ::applySleepTimerGain,
                    finishCurrentSong = finishCurrentSong,
                )
                if (sleepTimerAutomatic && (castManager.state.value.isConnected || deviceConnect.isFollowing)) {
                    clearSleepTimer()
                    return@launch
                }
                if (finishCurrentSong) {
                    startSleepTimer(
                        0L,
                        stopAfterCurrentSong = true,
                        fadeOut = fadeOut,
                        automatic = sleepTimerAutomatic,
                    )
                } else {
                    if (castManager.state.value.isConnected) {
                        _explicitPlaybackGeneration.updateAndGet { it + 1 }
                        playbackTransitions.setPlaying(false)
                        castManager.pause()
                    } else {
                        setPlaybackPlaying(false)
                    }
                    clearSleepTimer()
                }
            }
    }

    private fun applySleepTimerGain(gain: Float) {
        sleepTimerGain = gain
        player.setSleepTimerGain(gain)
        updateVideoAudioRouting()
        val remote = castManager.state.value
        val outputVolume = castTimerVolume.setGain(remote, gain) ?: return
        scope.launch {
            if (castManager.state.value.device
                    ?.id == remote.device?.id
            ) {
                castManager.setVolume(outputVolume)
            }
        }
    }

    fun clearSleepTimer() {
        sleepTimerSuspendedForCast = false
        sleepTimerRevision++
        sleepTimerPlaylistJob?.cancel()
        sleepTimerPlaylistJob = null
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        sleepTimerEnabled = false
        sleepTimerDeadline = null
        sleepTimerTimeLeftMs.value = 0L
        sleepTimerStopAfterCurrentSong = false
        sleepTimerFinishCurrentSong = false
        sleepTimerStopAtEndOfPlaylist = false
        sleepTimerFadeOut = false
        sleepTimerAutomatic = false
        applySleepTimerGain(1f)
    }

    fun refreshHistory() = library.refreshHistory()

    fun fetchRelated(videoId: String) = related.fetch(videoId)

    fun playNext(
        songs: List<SongItem>,
        advanceGeneration: Boolean = true,
        expectedReplacementGeneration: Long? = null,
    ) {
        if (expectedReplacementGeneration != null &&
            playbackReplacementGeneration != expectedReplacementGeneration
        ) {
            return
        }
        val filteredSongs = BlockedContent.filterPlayableSongs(songs)
        if (advanceGeneration && !isListenTogetherGuest() && filteredSongs.isNotEmpty()) {
            _explicitPlaybackGeneration.updateAndGet { it + 1 }
        }
        if (deviceConnect.intercept(
                DcPlaybackCommand(
                    DcPlaybackAction.PLAY_NEXT,
                    songs = filteredSongs,
                    preventDuplicates = Settings.shared.preventDuplicateTracksInQueue,
                ),
            )
        ) {
            return
        }
        if (isListenTogetherGuest() || filteredSongs.isEmpty()) return

        enqueueSongs(filteredSongs, playNext = true, expectedReplacementGeneration = expectedReplacementGeneration)
    }

    private fun enqueueSongs(
        songs: List<SongItem>,
        playNext: Boolean,
        expectedReplacementGeneration: Long? = null,
    ) {
        enqueueOrStartQueue(
            songs = songs,
            currentSong = currentTrack,
            preventDuplicates = Settings.shared.preventDuplicateTracksInQueue,
            startQueue = { additions, startPlaying ->
                if (expectedReplacementGeneration != null &&
                    playbackReplacementGeneration != expectedReplacementGeneration
                ) {
                    return@enqueueOrStartQueue
                }
                replaceQueue(additions.map(SongItem::asManuallyAddedQueueItem))
                val track = queue.currentItem() ?: return@enqueueOrStartQueue
                updateCurrentTrack(track, startArtworkFetch = true)
                desiredPlayback.value = startPlaying
                playTrackInternal(
                    track,
                    emptyList(),
                    startPaused = !startPlaying,
                    expectedReplacementGeneration = expectedReplacementGeneration,
                )
            },
            enqueue = { added ->
                val additions = added.map(SongItem::asManuallyAddedQueueItem)
                if (expectedReplacementGeneration != null &&
                    playbackReplacementGeneration != expectedReplacementGeneration
                ) {
                    return@enqueueOrStartQueue
                }
                enqueueSongs(
                    queue,
                    additions,
                    playNext,
                    preventDuplicates = Settings.shared.preventDuplicateTracksInQueue,
                    beforeUpcoming = Settings.shared.addToQueueBeforeUpcoming,
                )
                queueChanged()
            },
        )
    }

    fun playNext(song: SongItem) = playNext(listOf(song))

    fun removeQueueItems(
        indices: Set<Int>,
        expectedQueue: MusicQueueSnapshot = queue.snapshots.value,
        isUserAction: Boolean = true,
    ): QueueRemoval? {
        if (isListenTogetherGuest()) return null
        if (isUserAction) _explicitPlaybackGeneration.updateAndGet { it + 1 }
        val state = queue.state.value
        val targetCurrentIndex =
            if (deviceConnect.isActive) {
                syncSession.targetCurrentIndex.takeIf { it in state.entries.indices } ?: state.currentIndex
            } else {
                state.currentIndex
            }
        val currentRemoved = targetCurrentIndex in indices
        val nextEntry =
            if (currentRemoved) {
                state.entries
                    .withIndex()
                    .firstOrNull { (index, entry) ->
                        index > targetCurrentIndex && index !in indices && !isSongBlocked(entry.song)
                    }
            } else {
                null
            }
        val nextEntryKey = nextEntry?.value?.key
        val nextEntryIndex = nextEntry?.index
        val connectedSession = deviceConnect.isActive
        val wasPlaying =
            when {
                castManager.state.value.isConnected -> castPlayback.playbackIntent(castManager.state.value.isPlaying)
                isPlaybackResolving -> desiredPlayback.value
                else -> player.wantsPlayback
            }
        val removal =
            if (connectedSession) {
                syncSession.remove(indices, expectedQueue, nextEntryIndex)
            } else {
                queue
                    .removeAt(
                        indices,
                        advanceCurrentToSuccessor = currentRemoved,
                        successorIndex = nextEntryIndex,
                    ).also { removal ->
                        if (removal != null) {
                            if (currentRemoved) {
                                playbackPosition.value = 0L
                                playbackDuration.value =
                                    nextEntryKey
                                        ?.let { key ->
                                            queue.state.value.entries
                                                .firstOrNull { it.key == key }
                                                ?.song
                                                ?.duration
                                        }?.times(1_000L) ?: 0L
                                transitions.retireCurrentPlayback()
                            }
                            queueChanged()
                        }
                    }
            } ?: return null
        if (currentRemoved && !connectedSession) {
            localQueueRemovalPlaybackIntents.removeAll { it.first.get() == null }
            if (nextEntryKey == null) {
                localQueueRemovalPlaybackIntents += WeakReference(removal) to wasPlaying
                stop()
            } else {
                playQueueOccurrence(nextEntryKey)
            }
        }
        return removal
    }

    fun removeQueueOccurrence(key: Long): QueueRemoval? {
        if (isListenTogetherGuest() || Settings.shared.isQueueLocked) return null
        val state = queue.state.value
        val index = state.entries.indexOfFirst { it.key == key }
        if (index < 0) return null
        return removeQueueItems(setOf(index), queue.snapshots.value)
    }

    fun moveQueueItem(
        fromKey: Long,
        toKey: Long,
        selectedEntryKeys: Set<Long> = emptySet(),
    ) {
        if (isListenTogetherGuest() || Settings.shared.isQueueLocked) return
        val state = queue.state.value
        val from = state.entries.indexOfFirst { it.key == fromKey }
        val to = state.entries.indexOfFirst { it.key == toKey }
        if (from < 0 || to < 0 || from == to) return
        val selected =
            state.entries.indices.filterTo(mutableSetOf()) {
                state.entries[it].key in selectedEntryKeys
            }
        reorderQueue(
            state.entries.indices
                .toList()
                .moveSelection(from, to, selected),
        )
    }

    fun reorderQueue(order: List<Int>): Boolean {
        if (isListenTogetherGuest() || Settings.shared.isQueueLocked) return false
        val expectedQueue = queue.snapshots.value
        if (order.size != expectedQueue.displayedItems.size || order.toSet() != expectedQueue.displayedItems.indices.toSet()) return false
        _explicitPlaybackGeneration.updateAndGet { it + 1 }
        if (deviceConnect.intercept(
                DcPlaybackCommand(DcPlaybackAction.REORDER, order = order),
                expectedQueue = expectedQueue,
            )
        ) {
            return true
        }
        if (mixingOrigin != null && order.indices.any { order[it] != it }) mixingOrigin = null
        queue.reorder(order)
        queueChanged()
        return true
    }

    fun restoreQueueItems(removal: QueueRemoval) {
        if (isListenTogetherGuest()) return
        _explicitPlaybackGeneration.updateAndGet { it + 1 }
        if (syncSession.restore(removal)) return
        val previousSize = queue.state.value.entries.size
        queue.restore(removal)
        val restored = queue.state.value.entries.size == previousSize + removal.items.size
        queueChanged()
        if (restored && removal.items.any { it.index == removal.previousCurrentIndex } &&
            queue.currentIndex.value == removal.previousCurrentIndex
        ) {
            val startPlayingOverride =
                consumeLocalQueueRemovalPlaybackIntent(removal) ?: when {
                    castManager.state.value.isConnected -> castPlayback.playbackIntent(castManager.state.value.isPlaying)
                    isPlaybackResolving -> desiredPlayback.value
                    else -> player.wantsPlayback
                }
            queue.state.value.entries
                .getOrNull(queue.currentIndex.value)
                ?.key
                ?.let { playQueueOccurrence(it, startPlayingOverride) }
        }
    }

    private fun consumeLocalQueueRemovalPlaybackIntent(removal: QueueRemoval): Boolean? {
        val iterator = localQueueRemovalPlaybackIntents.iterator()
        var intent: Boolean? = null
        while (iterator.hasNext()) {
            val (reference, wasPlaying) = iterator.next()
            val candidate = reference.get()
            if (candidate == null || candidate === removal) {
                if (candidate === removal) intent = wasPlaying
                iterator.remove()
            }
        }
        return intent
    }

    fun moveQueueItem(
        from: Int,
        to: Int,
        expectedQueue: MusicQueueSnapshot = queue.snapshots.value,
    ) {
        if (!isListenTogetherGuest()) _explicitPlaybackGeneration.updateAndGet { it + 1 }
        if (deviceConnect.intercept(
                DcPlaybackCommand(DcPlaybackAction.MOVE, index = from, toIndex = to),
                expectedQueue = expectedQueue,
            )
        ) {
            return
        }
        if (isListenTogetherGuest()) return
        if (from != to && from in queue.items.value.indices && to in queue.items.value.indices) mixingOrigin = null
        queue.move(from, to)
        queueChanged()
    }

    fun toggleLike(song: SongItem) {
        SongLikeState.toggleLike(song)
    }

    private val radioPlayback by lazy {
        DesktopRadioPlayback(
            scope,
            beginTransition = { preserveCurrent -> beginPlaybackTransition(preserveCast = true, preserveCurrent = preserveCurrent) },
            replaceQueue = { song, title, generation ->
                initialRecommendationsGeneration = generation
                deviceRadioBootstrapPending = false
                deviceRadioBootstrapJob?.cancel()
                replaceQueue(listOf(song), explicitRadioQueue = true, title = title)
            },
            play = play@{ song, generation, startPlaying, positionMs ->
                desiredPlayback.value = playbackTransitions.playbackIntent(startPlaying)
                if (!playCastTrack(song, generation, startPlaying, positionMs)) {
                    pendingResumePosition = song.id to positionMs
                    val resource = withContext(Dispatchers.IO) { fetchSelectedPlaybackResource(song, generation) }
                    if (resource != null && isCurrentPlaybackTransition(generation)) {
                        withContext(Dispatchers.IO) {
                            player.play(
                                song,
                                resource,
                                startPaused = !playbackTransitions.playbackIntent(desiredPlayback.value) || positionMs > 0L,
                            )
                        }
                        if (!isCurrentPlaybackTransition(generation)) {
                            clearAutomaticSleepTimerPendingStart()
                            return@play
                        }
                        if (playbackTransitions.playbackIntent(desiredPlayback.value)) {
                            markAutomaticSleepTimerStart()
                        }
                        if (completeDesktopPlaybackResume(
                                positionMs = pendingResumePosition?.second,
                                prepared = player.playbackReady,
                                currentTransition = true,
                                desiredPlaying = { playbackTransitions.playbackIntent(desiredPlayback.value) },
                                seek = { if (it > 0L) player.seekTo(it) },
                                setPlaying = player::setPlaying,
                            )
                        ) {
                            pendingResumePosition = null
                        }
                        onTrackPlaybackStarted(song, resource, generation)
                    }
                }
            },
            recommendations = { song, generation -> freshRadioRecommendations(song.id, generation) },
            appendRecommendations = ::appendRadioRecommendations,
        )
    }

    // A lone song starts its radio; guests still send it as a Listen Together request.
    fun playSongRadio(song: SongItem) {
        if (isListenTogetherGuest()) return playTrack(song)
        startRadio(song, title = null, startPlaying = localSongChangeStartsPlayback())
    }

    fun startRadio(song: SongItem) =
        startRadio(song, title = runBlocking { getString(Res.string.song_mix_title, song.title) }, startPlaying = true)

    private fun startRadio(
        song: SongItem,
        title: String?,
        startPlaying: Boolean,
    ) {
        if (!isListenTogetherGuest() && !isSongBlocked(song)) {
            _playbackReplacementGeneration.incrementAndGet()
            _explicitPlaybackGeneration.updateAndGet { it + 1 }
        }
        if (deviceConnect.intercept(
                DcPlaybackCommand(
                    DcPlaybackAction.REPLACE_QUEUE,
                    songs = listOf(song),
                    index = 0,
                    title = title,
                    finite = false,
                    explicitRadioQueue = true,
                    positionMs = if (currentTrack?.id == song.id) player.currentPlaybackPositionMs() else 0L,
                    preserveCurrentTrack = true,
                ),
            )
        ) {
            return
        }
        if (isListenTogetherGuest() || isSongBlocked(song)) return

        cancelCrossfadeForManualAction()
        playbackTransitionJob =
            radioPlayback.start(
                song,
                title,
                localPrepared = player.currentSong.value?.id == song.id && player.playbackReady && !isPlaybackResolving,
                remote = castManager.state.value,
                startPlaying = startPlaying,
            )
    }

    private suspend fun freshRadioRecommendations(
        seedId: String,
        generation: Long,
    ): DesktopRadioBootstrap? {
        val classic = Settings.shared.classicRecommendations
        val repository = GlobalYouTubeRepository.instance
        val firstPage = repository.startRadioQueue(seedId)
        val page =
            recommendationHistory.select(
                firstPage = firstPage,
                classic = classic,
                filter = { songs -> songs.filter { it.id != seedId && !it.isUnavailable && !BlockedContent.isHiddenFromFeeds(it) } },
                isCurrent = { isCurrentPlaybackTransition(generation) },
                loadMore = { repository.continueRadioQueue(it) },
            ) ?: return null
        return DesktopRadioBootstrap(page.copy(songs = firstPage.songs.filter { it.id == seedId } + page.songs), classic)
    }

    private fun appendRadioRecommendations(
        bootstrap: DesktopRadioBootstrap?,
        generation: Long,
    ): Boolean {
        if (!isCurrentPlaybackTransition(generation)) return false
        initialRecommendationsGeneration = null
        if (bootstrap == null) return false
        radio.acceptBootstrap(bootstrap)
        val blocked = BlockedContent.feedSnapshot()
        val existing = queue.items.value.mapTo(mutableSetOf()) { it.id }
        val additions = bootstrap.page.songs.filter { !it.isUnavailable && !blocked.isBlocked(it) && existing.add(it.id) }
        if (additions.isEmpty()) return false
        queue.addToQueue(additions)
        recommendationHistory.remember(additions)
        queueChanged()
        return true
    }

    private fun startPendingExplicitRadioBootstrap(
        seed: SongItem,
        expectedSessionId: String?,
        armRetry: Boolean = true,
    ) {
        val generation = playbackTransitionGeneration
        if (
            deviceRadioBootstrapJob?.isActive == true &&
            deviceRadioBootstrapGeneration == generation &&
            deviceRadioBootstrapSessionId == expectedSessionId
        ) {
            return
        }
        deviceRadioBootstrapRetryJob = null
        deviceRadioBootstrapJob?.cancel()
        deviceRadioBootstrapGeneration = generation
        deviceRadioBootstrapSessionId = expectedSessionId
        val requestGeneration = explicitRadioRequestGeneration
        val job =
            scope.launch {
                try {
                    val songs = freshRadioRecommendations(seed.id, generation)
                    if (requestGeneration == explicitRadioRequestGeneration &&
                        deviceRadioBootstrapPending &&
                        isCurrentPlaybackTransition(generation) &&
                        syncSession.sessionId == expectedSessionId &&
                        queue.items.value
                            .singleOrNull()
                            ?.id == seed.id &&
                        syncSession.explicitRadioQueue &&
                        !syncSession.finite &&
                        !syncSession.recommendationsLocked &&
                        !deviceConnect.isFollowing
                    ) {
                        val appended = appendRadioRecommendations(songs, generation)
                        if (appended) deviceRadioBootstrapPending = false
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Logger.w("PlayerState", "Failed to start remote radio (${error::class.simpleName})")
                }
            }
        deviceRadioBootstrapJob = job
        if (armRetry) armDeviceRadioBootstrapRetry(job)
    }

    private fun rearmPendingExplicitRadioBootstrap(armRetry: Boolean = true) {
        if (!deviceRadioBootstrapPending || !syncSession.explicitRadioQueue || deviceConnect.isFollowing) return
        val seed =
            queue.items.value
                .singleOrNull()
                ?.takeIf { it.id == currentTrack?.id } ?: return
        val activeJob = deviceRadioBootstrapJob
        if (
            activeJob?.isActive == true &&
            deviceRadioBootstrapGeneration == playbackTransitionGeneration &&
            deviceRadioBootstrapSessionId == syncSession.sessionId
        ) {
            if (armRetry) armDeviceRadioBootstrapRetry(activeJob)
            return
        }
        startPendingExplicitRadioBootstrap(seed, syncSession.sessionId, armRetry)
    }

    private fun armDeviceRadioBootstrapRetry(job: Job) {
        if (deviceRadioBootstrapRetryJob === job) return
        deviceRadioBootstrapRetryJob = job
        job.invokeOnCompletion { cause ->
            if (deviceRadioBootstrapRetryJob !== job) return@invokeOnCompletion
            deviceRadioBootstrapRetryJob = null
            if (cause is CancellationException) return@invokeOnCompletion
            scope.launch {
                if (PlaybackNetworkStateStore.current.connected && !castManager.state.value.isConnected) {
                    rearmPendingExplicitRadioBootstrap(armRetry = false)
                }
            }
        }
    }

    fun playFromId(videoId: String) {
        if (isListenTogetherGuest()) return
        if (deviceConnect.willStartRemotePlayback) {
            val generation = playbackTransitionGeneration
            scope.launch {
                val song = withContext(Dispatchers.IO) { GlobalYouTubeRepository.instance.getSongMetadata(videoId) }
                if (song != null && isCurrentPlaybackTransition(generation)) playTrack(song)
            }
            return
        }
        cancelCrossfadeForManualAction()
        val previousDesiredPlayback = desiredPlayback.value
        val commandGeneration = explicitPlaybackGeneration
        val generation = beginPlaybackTransition(preserveCast = true)
        desiredPlayback.value = true
        initialRecommendationsGeneration = generation
        playbackTransitionJob =
            scope.launch {
                try {
                    val recommendations =
                        async(Dispatchers.IO) {
                            if (!Settings.shared.autoLoadMore) return@async null
                            try {
                                freshRadioRecommendations(videoId, generation)
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                                null
                            }
                        }
                    val playerInfo =
                        withContext(Dispatchers.IO) {
                            GlobalYouTubeRepository.instance.getSongPlayerInformation(videoId)
                        }
                    val target =
                        playerInfo?.let { info ->
                            val title = info.title?.takeIf(String::isNotBlank) ?: return@let null
                            SongItem(
                                id = videoId,
                                title = title,
                                artists = info.artist?.let { listOf(ArtistTiny(id = null, name = it)) }.orEmpty(),
                                thumbnail = info.thumbnail,
                                duration = info.durationSeconds,
                                album = null,
                                musicVideoType =
                                    if (info.isLive) {
                                        MUSIC_VIDEO_TYPE_LIVE
                                    } else {
                                        info.musicVideoType ?: MUSIC_VIDEO_TYPE_VIDEO
                                    },
                            )
                        }
                            ?: withContext(Dispatchers.IO) { GlobalYouTubeRepository.instance.getSongMetadata(videoId) }
                            ?: recommendations
                                .await()
                                ?.page
                                ?.songs
                                ?.firstOrNull { it.id == videoId }
                            ?: run {
                                if (isCurrentPlaybackTransition(generation)) {
                                    if (explicitPlaybackGeneration == commandGeneration) {
                                        clearAutomaticSleepTimerPendingStart()
                                        if (!previousDesiredPlayback) desiredPlayback.value = false
                                    }
                                    reportPlayerError(getString(Res.string.playback_error_track_not_found))
                                }
                                return@launch
                            }
                    if (!isCurrentPlaybackTransition(generation)) return@launch
                    if (isSongBlocked(target)) {
                        if (explicitPlaybackGeneration == commandGeneration) {
                            clearAutomaticSleepTimerPendingStart()
                            if (!previousDesiredPlayback) desiredPlayback.value = false
                        }
                        return@launch
                    }
                    if (isCurrentPlaybackTransition(generation)) {
                        replaceQueue(listOf(target), 0)
                        if (playCastTrack(target, generation, true)) {
                            clearAutomaticSleepTimerPendingStart()
                            val songs = recommendations.await()
                            if (Settings.shared.autoLoadMore) appendRadioRecommendations(songs, generation)
                            return@launch
                        }
                        val resource = withContext(Dispatchers.IO) { fetchPlaybackResource(target, showError = false) }
                        if (resource != null && isCurrentPlaybackTransition(generation)) {
                            val startPaused =
                                withContext(Dispatchers.IO) {
                                    val paused = !playbackTransitions.playbackIntent(desiredPlayback.value)
                                    player.play(target, resource, startPaused = paused)
                                    paused
                                }
                            if (!isCurrentPlaybackTransition(generation)) {
                                clearAutomaticSleepTimerPendingStart()
                            } else {
                                if (!startPaused && playbackTransitions.playbackIntent(desiredPlayback.value)) {
                                    markAutomaticSleepTimerStart(target.id)
                                } else {
                                    clearAutomaticSleepTimerPendingStart()
                                }
                                onTrackPlaybackStarted(target, resource, generation, startedPlaying = !startPaused)
                            }
                        } else if (resource == null && isCurrentPlaybackTransition(generation)) {
                            if (explicitPlaybackGeneration == commandGeneration) {
                                clearAutomaticSleepTimerPendingStart()
                                if (!previousDesiredPlayback) desiredPlayback.value = false
                            }
                            reportPlayerError(getString(Res.string.playback_error_unable_to_play_link))
                        }
                    }
                    val songs = recommendations.await()
                    if (Settings.shared.autoLoadMore) appendRadioRecommendations(songs, generation)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    if (isCurrentPlaybackTransition(generation)) {
                        if (explicitPlaybackGeneration == commandGeneration) {
                            clearAutomaticSleepTimerPendingStart()
                            if (!previousDesiredPlayback) desiredPlayback.value = false
                        }
                        reportPlayerError(getString(Res.string.playback_error_unable_to_play_link))
                    }
                }
            }
    }

    fun fetchUserPlaylists(
        songs: List<SongItem>,
        signedIn: Boolean,
    ) = library.fetchUserPlaylists(songs, signedIn)

    fun newPlaylistSave() = PlaylistSave(database)

    fun removeFromPlaylists(
        playlistIds: List<String>,
        song: SongItem,
        onPlaylistRemoved: (String) -> Unit,
        onResult: (String?, Result<Unit>) -> Unit,
    ) = library.removeFromPlaylists(playlistIds, song, onPlaylistRemoved, onResult)

    fun cancelPlaylistAddition() = library.cancelPlaylistAddition()

    fun dismissAddToPlaylist() = library.dismissAddToPlaylist()

    fun fetchUserPlaylists(
        song: SongItem,
        signedIn: Boolean,
    ) = library.fetchUserPlaylists(song, signedIn)

    fun togglePlay() {
        if (isListenTogetherGuest()) return
        if (deviceConnect.isActive) {
            setPlaybackPlaying(!syncSession.desiredPlaying)
        } else {
            togglePlayInternal()
        }
    }

    /** The playback intent that [togglePlay] flips. */
    val wantsPlayback: Boolean
        get() =
            when {
                deviceConnect.isActive -> syncSession.desiredPlaying

                castManager.state.value.isConnected -> castPlayback.playbackIntent(castManager.state.value.isPlaying)

                // A track still resolving has not reached the player, so the pending intent is the one to flip.
                isPlaybackResolving -> desiredPlayback.value

                else -> player.wantsPlayback
            }

    fun play() = setPlaybackPlaying(true)

    fun pause() = setPlaybackPlaying(false)

    fun setPlaybackPlaying(playing: Boolean) {
        clearPendingResumePrompt()
        if (!isListenTogetherGuest()) _explicitPlaybackGeneration.updateAndGet { it + 1 }
        if (deviceConnect.intercept(
                DcPlaybackCommand(if (playing) DcPlaybackAction.PLAY else DcPlaybackAction.PAUSE),
                expectedQueue = queue.snapshots.value,
            )
        ) {
            syncSession.requestPlaying(playing)
            return
        }
        if (isListenTogetherGuest()) return
        playbackTransitions.setPlaying(playing)
        if (playing) playInternal() else pauseInternal()
    }

    fun stop() {
        clearPendingResumePrompt()
        if (!isListenTogetherGuest()) {
            _playbackReplacementGeneration.incrementAndGet()
            _explicitPlaybackGeneration.updateAndGet { it + 1 }
        }
        if (deviceConnect.intercept(DcPlaybackCommand(DcPlaybackAction.PAUSE))) return
        if (isListenTogetherGuest()) return
        playbackTransitions.begin()
        playbackTransitionJob?.cancel()
        playbackTransitionJob = null
        isPlaybackResolving = false
        clearAutomaticSleepTimerPendingStart()
        cancelCrossfadeForManualAction()
        if (castManager.state.value.isConnected) scope.launch { castManager.stop() }
        flushPodcastProgress()
        pendingResumePosition = null
        player.stop()
        stopVideo()
        updateCurrentTrack(null)
        persistPlaybackState()
    }

    internal fun togglePlayInternal() {
        setPlaybackPlaying(!wantsPlayback)
    }

    private fun playInternal() {
        clearPendingResumePrompt()
        desiredPlayback.value = true
        if (!player.isPlaying.value && currentTrack != null) markAutomaticSleepTimerStart()
        if (castManager.state.value.isConnected) {
            castPlayback.setPlaying(true)
            return
        }
        invalidatePersistedRestore()
        video.resetSeek()
        if (interruptedNetworkPlaybackInstanceId == player.currentPlaybackInstanceId) {
            interruptedNetworkPlaybackInstanceId = null
            showPlayerError = false
            player.resume()
            player.invalidateActiveStreamForNetworkChange(forceRecovery = true)
            return
        }
        if (retryPendingTrack()) return
        player.setPlaying(true)
        isPlaying = player.isPlaying.value
        if (isVideoActive) {
            video.resume()
        } else if (isVideoAvailable) {
            startVideo()
        }
        persistPlaybackState()
    }

    private fun pauseInternal() {
        clearPendingResumePrompt()
        desiredPlayback.value = false
        clearAutomaticSleepTimerPendingStart()
        if (castManager.state.value.isConnected) {
            castPlayback.setPlaying(false)
            return
        }
        invalidatePersistedRestore()
        video.resetSeek()
        player.setPlaying(false)
        isPlaying = false
        video.pause()
        persistPlaybackState()
    }

    private fun retryPendingTrack(): Boolean {
        val track = currentTrack ?: return false
        if (networkRecoveryActive) return false
        if (player.playbackReady && player.loadFailure.value == null && !showPlayerError) return false
        playTrackInternal(track, emptyList(), resumeCurrent = true)
        return true
    }

    private fun cancelCrossfadeForManualAction() = transitions.cancel()

    fun seekRelative(deltaMs: Long) {
        if (isLiveStream) return
        val newPos = (currentMediaPositionMs() + deltaMs).coerceAtLeast(0L)
        val duration = playbackDuration.value
        seekToPosition(if (duration > 0L) newPos.coerceAtMost(duration) else newPos)
    }

    internal fun currentMediaPositionMs(): Long =
        when {
            castManager.state.value.isConnected -> castManager.state.value.positionMs
            else -> pendingResumePosition?.second ?: player.currentPlaybackPositionMs()
        }

    private suspend fun seekCastTo(positionMs: Long) {
        val remote = castManager.state.value
        val targetMs = positionMs.coerceAtLeast(0L)
        castManager.seekTo(targetMs)
        val current = castManager.state.value
        if (current.isConnected && current.device?.id == remote.device?.id && current.mediaGeneration == remote.mediaGeneration) {
            mediaPositionDiscontinuities.emit(targetMs)
        }
    }

    fun seekToPosition(
        positionMs: Long,
        source: PlaybackSeekSource,
    ) {
        source.record(currentMediaPositionMs(), positionMs, currentTrack?.id)
        seekToPosition(positionMs)
    }

    fun seekToPosition(positionMs: Long) = seekToPosition(positionMs, userAction = true)

    private fun seekToPosition(
        positionMs: Long,
        userAction: Boolean,
    ) {
        if (isLiveStream) return
        if (deviceConnect.intercept(DcPlaybackCommand(DcPlaybackAction.SEEK, positionMs = positionMs))) return
        if (isListenTogetherGuest()) return
        if (userAction) _explicitPlaybackGeneration.updateAndGet { it + 1 }
        val dur = playbackDuration.value
        val targetMs = if (dur > 0) positionMs.coerceIn(0, dur) else positionMs.coerceAtLeast(0)
        // Publish only a seek this player will apply.
        if (!castManager.state.value.isConnected && !player.releaseOutputHandoff()) return
        ListenTogetherState.listenTogetherManager.sendSeek(targetMs)
        seekToPositionInternal(targetMs)
    }

    fun seekToPositionInternal(positionMs: Long) {
        if (isLiveStream) return
        if (castManager.state.value.isConnected) {
            scope.launch { seekCastTo(positionMs) }
            return
        }
        // The current song may already have ended into the next one's output, which its pending EOF promotes.
        if (!player.releaseOutputHandoff()) return
        val dur = player.duration.value
        val targetMs = if (dur > 0) positionMs.coerceIn(0, dur) else positionMs.coerceAtLeast(0)
        val keepMix = pendingResumePosition == null && transitions.keepMixForSeek(targetMs)
        if (!keepMix) cancelCrossfadeForManualAction()
        invalidatePersistedRestore()
        pendingResumePosition?.let {
            pendingResumePosition = it.first to targetMs
            playbackPosition.value = targetMs
            mediaPositionDiscontinuities.tryEmit(targetMs)
            persistPlaybackState()
            return
        }
        player.seekTo(targetMs)
        if (keepMix) transitions.resumeMixHandoff()
        video.seekTo(targetMs)
        persistPlaybackState()
        podcastProgress.flush(force = true)
    }

    fun seekTo(fraction: Float) {
        if (isLiveStream) return
        if (!fraction.isFinite()) return
        if (deviceConnect.intercept(
                DcPlaybackCommand(
                    DcPlaybackAction.SEEK,
                    positionMs =
                        (
                            fraction.coerceIn(0f, 1f) *
                                playbackDuration.value
                        ).toLong(),
                ),
            )
        ) {
            return
        }
        if (isListenTogetherGuest()) return
        _explicitPlaybackGeneration.updateAndGet { it + 1 }

        if (castManager.state.value.isConnected) {
            val targetMs = (fraction.coerceIn(0f, 1f) * playbackDuration.value).toLong()
            scope.launch { seekCastTo(targetMs) }
            return
        }
        if (!player.releaseOutputHandoff()) return
        if (playbackDuration.value <= 0L) cancelCrossfadeForManualAction()
        invalidatePersistedRestore()
        val dur = player.duration.value
        if (dur > 0) {
            val positionMs = (fraction * dur).toLong()
            ListenTogetherState.listenTogetherManager.sendSeek(positionMs)
        }
        seekToInternal(fraction)
        persistPlaybackState()
    }

    internal fun seekToInternal(fraction: Float) {
        if (isLiveStream) return
        val dur = playbackDuration.value
        if (dur > 0) {
            val targetMs = (fraction * dur).toLong()
            seekToPositionInternal(targetMs)
        }
    }

    fun resetPlaybackTimeTracking(songId: String) {
        history.reset(songId, currentTrack?.takeIf { it.id == songId })
    }

    internal fun resetPlaybackTimeTracking(song: SongItem?) {
        history.reset(song?.id, song)
        history.onPlayingChanged(isPlaybackActive())
    }

    private fun scheduleAutomaticCache(
        song: SongItem,
        resource: PlaybackResource,
    ) {
        automaticCacheJob?.cancel()
        if (
            (!resource.isDirectFile && !resource.isSabr) || resource.isMuxedProgressive || resource.clientName == "local" ||
            !automaticCacheAllowedForCurrentTrack ||
            !SongCacheManager.automaticCachingEnabled()
        ) {
            return
        }
        val mvId = resource.musicVideoId
        val targetSong =
            if (mvId != null && mvId != song.id) {
                song.copy(id = mvId)
            } else {
                song
            }
        automaticCacheJob =
            scope.launch {
                SongCacheManager.cacheSong(targetSong, resource) {
                    awaitSabrCacheReady(
                        changes =
                            combine(
                                player.playbackStateChanges,
                                player.currentPlaybackResource,
                                completedCachePlaybackInstanceId,
                                snapshotFlow { Settings.shared.songCacheEnabled },
                            ) { _, _, _, _ -> Unit },
                        enabled = { Settings.shared.songCacheEnabled },
                        deferred = {
                            player.shouldDeferSabrCache(targetSong.id, completedCachePlaybackInstanceId.value)
                        },
                    )
                }
            }
    }

    private suspend fun finalizeHistory(
        nextSong: SongItem? = null,
        close: Boolean = false,
        replayGeneration: Long? = null,
    ) {
        history.finalizeSession(
            replayGeneration = replayGeneration,
            nextSong = nextSong,
            isPlaying = ::isPlaybackActive,
            reportingEnabled = externalReportingEnabled,
            minDurationMs = (Settings.shared.historyDuration * 1000).toLong(),
            pauseHistory = Settings.shared.pauseListenHistory,
            close = close,
            tailPlayedMs = history.currentSongId?.takeIf { nextSong != null }?.let(player::fadingOutPlayedSampler),
        )
    }

    // The taken tail has no other owner, so shutdown must not cancel its write.
    private suspend fun recordHistoryTail(tail: Pair<SongItem, Long>) =
        withContext(NonCancellable) {
            history.recordPreviousSong(
                song = tail.first,
                elapsedMs = tail.second,
                reportingEnabled = externalReportingEnabled,
                minDurationMs = (Settings.shared.historyDuration * 1000).toLong(),
                pauseHistory = Settings.shared.pauseListenHistory,
            )
        }

    // The local player stays paused while a Cast receiver plays.
    private fun isPlaybackActive(): Boolean =
        castManager.state.value.let { cast -> if (cast.isConnected) cast.isActivelyPlaying else player.isAudible }

    private fun isSongBlocked(songId: String): Boolean = BlockedContent.isSongBlocked(songId)

    private fun forcedPlaybackClientId(): String? =
        Settings.shared.devtoolsPlaybackClient
            .takeUnless { it == PlaybackClientCatalog.AUTOMATIC_ID }
            ?.takeIf(PlaybackClientCatalog::isDevtoolsOverrideAllowed)

    private fun isSongBlocked(song: SongItem): Boolean = song.isUnavailable || BlockedContent.isBlocked(song)

    private fun autoSkipBlockedSong(songId: String) {
        val currentIsBlocked = currentTrack?.id == songId && currentTrack?.let(::isSongBlocked) == true
        if (!currentIsBlocked && !isSongBlocked(songId)) return
        if (lastBlockedAutoSkipSongId == songId) return
        lastBlockedAutoSkipSongId = songId

        if (deviceConnect.isActive) {
            removeQueueItems(
                queue.items.value.indices
                    .filter { queue.items.value[it].id == songId }
                    .toSet(),
                isUserAction = false,
            )
            return
        }

        scope.launch {
            player.pause()
            queue.removeSongs(setOf(songId), keepCurrent = false)
            queueChanged()
            skipNext(fromEOF = true)
        }
    }
}

internal fun shouldRecoverStalledVideo(
    isVideoActive: Boolean,
    isAudioPlaying: Boolean,
    isVideoResolving: Boolean,
    recoveryActive: Boolean,
    lastVideoFrameMs: Long,
    nowMs: Long,
    timeoutMs: Long,
): Boolean =
    lastVideoFrameMs > 0L &&
        nowMs - lastVideoFrameMs > timeoutMs &&
        isVideoActive &&
        isAudioPlaying &&
        !isVideoResolving &&
        !recoveryActive
