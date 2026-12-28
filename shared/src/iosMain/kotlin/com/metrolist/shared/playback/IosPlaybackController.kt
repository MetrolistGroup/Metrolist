package com.metrolist.shared.playback

import androidx.compose.runtime.snapshotFlow
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.api.musicvideo.CounterpartPositionMap
import com.metrolist.shared.api.musicvideo.MusicVideoResolver
import com.metrolist.shared.api.musicvideo.MusicVideoResult
import com.metrolist.shared.cast.CastConnectionStatus
import com.metrolist.shared.cast.CastDevice
import com.metrolist.shared.cast.CastError
import com.metrolist.shared.cast.CastMedia
import com.metrolist.shared.cast.CastState
import com.metrolist.shared.cast.IosCastManager
import com.metrolist.shared.cast.IosCastNetwork
import com.metrolist.shared.cast.discardIosCastFile
import com.metrolist.shared.cast.resolveIosCastResource
import com.metrolist.shared.cast.shouldHandleCastPlaybackEnd
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.Event
import com.metrolist.shared.db.localUtcOffsetMinutes
import com.metrolist.shared.db.recordRelatedSongs
import com.metrolist.shared.db.upsertHistorySong
import com.metrolist.shared.db.withDatabaseTransaction
import com.metrolist.shared.deviceconnect.DcLocalPlaybackState
import com.metrolist.shared.deviceconnect.DcPlaybackAction
import com.metrolist.shared.deviceconnect.DcPlaybackCommand
import com.metrolist.shared.deviceconnect.DcPlaybackSnapshot
import com.metrolist.shared.deviceconnect.DcRepeatMode
import com.metrolist.shared.deviceconnect.DcScrobbleSession
import com.metrolist.shared.deviceconnect.DcSyncError
import com.metrolist.shared.deviceconnect.DeviceConnectPlaybackPort
import com.metrolist.shared.deviceconnect.DeviceConnectRemote
import com.metrolist.shared.deviceconnect.isDeviceConnectShareable
import com.metrolist.shared.deviceconnect.sameDcQueue
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.song_mix_title
import com.metrolist.shared.generated.resources.sponsorblock_skipped
import com.metrolist.shared.listentogether.ListenTogetherManager
import com.metrolist.shared.listentogether.PlaybackReadiness
import com.metrolist.shared.listentogether.listenTogetherControls
import com.metrolist.shared.model.RadioQueueChip
import com.metrolist.shared.model.RadioQueuePage
import com.metrolist.shared.model.RadioRecommendationHistory
import com.metrolist.shared.model.RepeatMode
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.buildRadioQueueRecommendations
import com.metrolist.shared.model.canSwitchToMusicVideo
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.model.isVideoSong
import com.metrolist.shared.model.selectRadioQueueChip
import com.metrolist.shared.playback.QUEUE_SOURCE_AUTO_MIX
import com.metrolist.shared.playback.automaticSleepTimerStart
import com.metrolist.shared.playback.sponsorblock.observeSponsorBlockSkipping
import com.metrolist.shared.scrobble.ScrobbleManager
import com.metrolist.shared.settings.ResumeOnOpenMode
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.PodcastLibrary
import com.metrolist.shared.state.PodcastPlaybackProgress
import com.metrolist.shared.storage.IosAudioDownloadManager
import com.metrolist.shared.ui.playback.PlaybackController
import com.metrolist.shared.ui.playback.PlaybackError
import com.metrolist.shared.ui.playback.PlaybackUiState
import com.metrolist.shared.ui.playback.isQualifiedLocalPlay
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.utils.normalizePlaybackTempo
import com.metrolist.shared.youtube.extraction.models.toContentHints
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import com.metrolist.shared.youtube.playback.PlaybackResource
import com.metrolist.shared.youtube.playback.StreamResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.jetbrains.compose.resources.getString
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.UIKit.UIApplicationWillTerminateNotification
import platform.UIKit.UIBackgroundTaskIdentifier
import platform.UIKit.UIBackgroundTaskInvalid
import platform.UIKit.UIDevice
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private const val SUGGESTION_PREPARE_LEAD_MS = 10_000L

private class PromotedSuggestion(
    val playbackInstanceId: Long,
    val queueIdentity: Any?,
    val entryKey: Long,
    val song: SongItem,
) {
    var restoreToSuggestions: Boolean = true
}

// AVFoundation plays Opus-in-MP4 only from iOS 17; iOS 16 decodes the remuxed asset as silence.
private val iosOpusRemuxSupported: Boolean =
    (
        UIDevice.currentDevice.systemVersion
            .substringBefore('.')
            .toIntOrNull() ?: 0
    ) >= 17

internal class IosPlaybackController(
    private val player: MusicPlayer,
    private val resolver: StreamResolver,
    private val database: MusicDatabase,
    private val scope: CoroutineScope,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val audioStorage: IosAudioDownloadManager? = null,
    private val persistenceDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val musicVideoResolver: MusicVideoResolver = MusicVideoResolver(),
    private val videoSongLookup: (suspend (String) -> SongItem?)? = null,
    private val videoPlaybackDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val repository: () -> YouTubeRepository = { GlobalYouTubeRepository.instance },
) : PlaybackController {
    override val supportsVideoPlayback = true
    private val castManager = IosCastManager(scope)
    internal val castOwnsPlayback: Boolean get() = castManager.state.value.status != CastConnectionStatus.DISCONNECTED
    override val supportsCasting: Boolean get() = IosCastNetwork.provider != null
    override val castingRequiresForeground = true
    override val playbackVolume: StateFlow<Float>
        get() = effectivePlaybackVolume
    override val canSkipNext: Boolean
        get() = !guestLocked && presentationState.value.canSkipNext(allowSuggestions = !isFiniteQueue || canAutoLoadMore)
    override val canSkipPrevious: Boolean
        get() {
            if (guestLocked) return false
            val base = presentationState.value
            return base.currentQueueIndex in base.queue.indices &&
                (base.currentQueueIndex > 0 || positionFlow.value > 3000L || base.repeatMode == RepeatMode.ALL)
        }

    private var listenTogether: ListenTogetherManager? = null
    private val mutableGuestLocked = MutableStateFlow(false)
    internal val guestLockedFlow: StateFlow<Boolean> = mutableGuestLocked.asStateFlow()
    override val canSkipNextFlow: Flow<Boolean>
        get() =
            combine(
                presentationState,
                guestLockedFlow,
                snapshotFlow { Settings.shared.autoLoadMore to Settings.shared.disableLoadMoreWhenRepeatAll },
            ) { _, _, _ -> canSkipNext }.distinctUntilChanged()
    private val wrappedSharedPlayback = MutableStateFlow(false)
    override val wrappedSoundtrackAllowed =
        combine(wrappedSharedPlayback, castManager.state) { shared, cast ->
            !shared && cast.status == CastConnectionStatus.DISCONNECTED
        }
    override val playbackCommandGeneration: Long get() = player.playbackCommands.value
    override val playbackCommands = player.playbackCommands
    private val selectionGeneration = MutableStateFlow(0L)
    override val explicitPlaybackGeneration: Long get() = selectionGeneration.value

    override fun reserveExplicitPlaybackGeneration(): Long = selectionGeneration.updateAndGet { it + 1 }

    internal val guestLocked: Boolean get() = listenTogether?.isGuestPlaybackLocked == true
    private val inListenTogether: Boolean get() = listenTogether?.isInRoom?.value == true
    internal var deviceConnectRemote: DeviceConnectRemote? = null
        private set
    internal val deviceConnectOwnsPlayback: Boolean get() = deviceConnectRemote?.willStartRemotePlayback == true
    private val controllerPlayback = MutableStateFlow<DcLocalPlaybackState?>(null)
    private var pendingCastAutomaticTimer: SleepTimerState? = null
    private var pendingCastAutomaticTimerRevision: Long = 0L
    private var pendingCastAutomaticTimerDeadline: Long? = null
    private var timerExpiredPlaybackGeneration = 0L
    private var controllerPlaybackProvisional = false
    private var playbackBeforeController: DcLocalPlaybackState? = null
    private val deviceVolume = MutableStateFlow(player.volume.value)
    private val effectivePlaybackVolume =
        combine(castManager.state, deviceVolume) { cast, local ->
            if (cast.isConnected) cast.volume else local
        }.stateIn(scope, SharingStarted.Eagerly, player.volume.value)
    private var deviceAudioOutputEnabled = true
    private var deviceDesiredPlaying = false
    internal val externalReportingEnabled = MutableStateFlow(true)
    internal val isFollowingDeviceConnect = MutableStateFlow(false)
    private var appliedDeviceSession: String? = null
    private var appliedDeviceTrackRevision = -1L

    internal fun bindDeviceConnect(remote: DeviceConnectRemote) {
        deviceConnectRemote = remote
        player.isDeviceConnectFollower = { remote.isFollowing }
        deviceDesiredPlaying = player.wantsPlayback
        remote.attach(deviceConnectPlayback)
        scope.launch {
            remote.state.collect {
                isFollowingDeviceConnect.value = remote.isFollowing
                wrappedSharedPlayback.value = remote.isActive || listenTogether?.hasActiveOrPendingRoom == true
            }
        }
        scope.launch {
            combine(
                presentationState,
                player.readiness,
                snapshotFlow { Settings.shared.autoLoadMore to Settings.shared.disableLoadMoreWhenRepeatAll },
            ) { _, _, _ -> Unit }.collect { remote.localStateChanged() }
        }
        scope.launch {
            player.volume.collect { if (controllerPlayback.value == null) deviceVolume.value = it }
        }
    }

    private fun connectedQueue(): MusicQueueSnapshot =
        controllerPlayback.value?.queue ?: pendingPlayback.value?.queueSnapshot ?: player.queueSnapshot()

    private fun interceptDeviceCommand(
        command: DcPlaybackCommand,
        expectedQueue: MusicQueueSnapshot = connectedQueue(),
        requireActiveSession: Boolean = false,
    ): Boolean {
        // Count selections before Device Connect can intercept them. Automatic advances go straight to requestPlayback.
        when (command.action) {
            DcPlaybackAction.NEXT,
            DcPlaybackAction.PREVIOUS,
            DcPlaybackAction.SELECT,
            DcPlaybackAction.REPLACE_QUEUE,
            -> reserveExplicitPlaybackGeneration()

            else -> Unit
        }
        return !castOwnsPlayback && deviceConnectRemote?.intercept(
            command,
            expectedQueue = expectedQueue,
            requireActiveSession = requireActiveSession,
        ) == true
    }

    internal fun bindListenTogether(manager: ListenTogetherManager) {
        listenTogether = manager
        player.isListenTogetherGuest = { manager.isGuestPlaybackLocked }
        player.isListenTogetherActive = { manager.isInRoom.value }
        scope.launch {
            combine(manager.isInRoom, manager.roomRequestPending, manager.persistedRoomSession) { active, pending, persisted ->
                active || pending || persisted
            }.collect { wrappedSharedPlayback.value = it || deviceConnectRemote?.isActive == true }
        }
        scope.launch {
            combine(manager.role, manager.isInRoom) { _, active -> active }.collect { active ->
                mutableGuestLocked.value = manager.isGuestPlaybackLocked
                if (active) {
                    if (castOwnsPlayback) stopCastForRemotePlayback()
                    preResolveJob?.cancel()
                    preResolveKey = null
                    player.cancelCrossfadeTransition()
                    revokePromotedSuggestion()
                    pendingCastAutomaticTimer = null
                    pendingCastAutomaticTimerDeadline = null
                    sleepTimerController.cancel()
                } else if (pendingPlayback.value == null && player.loadError.value == null) {
                    playbackError.value = null
                }
                player.updateRemotePlaybackLock()
                player.updateRemoteSkipAvailability(!guestLocked && canSkipNext, !guestLocked && canSkipPrevious)
            }
        }
        scope.launch {
            combine(manager.role, manager.isInRoom, snapshotFlow { Settings.shared.listenTogetherEnabled }) { role, active, enabled ->
                listenTogetherControls(enabled, role, active).playbackLocked
            }.distinctUntilChanged().collect { locked ->
                if (locked && (isVideoModeActive.value || isVideoResolving.value || videoModeJob?.isActive == true)) {
                    videoModeRequestId++
                    videoModeJob?.cancel()
                    clearVideoMode()
                }
            }
        }
    }

    private val scrobbleManager = ScrobbleManager(scope)
    private val explicitRadioState = MutableStateFlow(false)
    private var explicitDeviceRadio by explicitRadioState::value
    private var deviceRecommendationsLocked = false
    private var pendingExplicitDeviceRadio = false
    private val canLoadDeviceRecommendations: Boolean
        get() =
            deviceAudioOutputEnabled && !guestLocked && !inListenTogether && !castOwnsPlayback &&
                !deviceRecommendationsLocked && (!isFiniteQueue || canAutoLoadMore)

    private fun SongItem.isUsableDeviceRecommendation(): Boolean = !isUnavailable && isDeviceConnectShareable

    private val deviceConnectPlayback =
        object : DeviceConnectPlaybackPort {
            override fun onRemoteSelection() {
                reserveExplicitPlaybackGeneration()
            }

            override fun onExplicitRadioRequest() {
                pendingExplicitDeviceRadio = true
                radioJob?.cancel()
            }

            override val canStartDefaultPlayback: Boolean
                get() = !guestLocked && !inListenTogether && !castOwnsPlayback

            override val canExtendFiniteQueue: Boolean
                get() = canAutoLoadMore && !deviceRecommendationsLocked

            override suspend fun snapshot(): DcLocalPlaybackState =
                withContext(Dispatchers.Main) {
                    controllerPlayback.value?.let { return@withContext it }
                    val preserveEndedIntent =
                        deviceConnectRemote?.isActive == true &&
                            player.readiness.value == PlaybackReadiness.IDLE && pendingPlayback.value == null
                    val failed = playbackError.value != null
                    val playing =
                        if (failed) {
                            false
                        } else if (preserveEndedIntent) {
                            deviceDesiredPlaying
                        } else {
                            (pendingPlayback.value?.startPlaying ?: player.wantsPlayback).also { deviceDesiredPlaying = it }
                        }
                    DcLocalPlaybackState(
                        queue = connectedQueue(),
                        title = queueTitle.value,
                        repeatMode = DcRepeatMode.valueOf(repeatMode.value.name),
                        playing = playing,
                        positionMs = currentPositionMs(),
                        durationMs = state.value.durationMs,
                        speed = player.playbackSpeed.value,
                        pitch = player.playbackPitch.value,
                        ready = !failed && pendingPlayback.value == null && player.readiness.value == PlaybackReadiness.READY,
                        finite = isFiniteQueue,
                        scrobbleSession = scrobbleManager.session(),
                        volume = player.volume.value,
                        explicitRadioQueue = explicitDeviceRadio,
                        recommendationsLocked = deviceRecommendationsLocked,
                        canExtendQueue =
                            canLoadDeviceRecommendations && activeSong?.startsRadio == true &&
                                suggestedTracks.value.any { it.isUsableDeviceRecommendation() },
                        playbackError = DcSyncError.UNAVAILABLE.takeIf { failed },
                    )
                }

            override suspend fun apply(
                snapshot: DcPlaybackSnapshot,
                positionMs: Long,
                shouldCommit: () -> Boolean,
            ) {
                withContext(Dispatchers.Main) {
                    if (!shouldCommit() || !deviceAudioOutputEnabled || guestLocked || inListenTogether) return@withContext
                    if (castOwnsPlayback) stopCastForRemotePlayback()
                    if (!shouldCommit() || !deviceAudioOutputEnabled || guestLocked || inListenTogether) return@withContext
                    val playback = snapshot.playback
                    if (deviceConnectRemote?.isActive == true && appliedDeviceSession != snapshot.sessionId) cancelLocalPreloading()
                    deviceDesiredPlaying = playback.playing
                    val song = playback.queue.displayedItems.getOrNull(playback.queue.currentIndex)
                    val trackChanged = appliedDeviceSession != snapshot.sessionId || appliedDeviceTrackRevision != snapshot.trackRevision
                    if (song == null) {
                        cancelDeviceLocalPlayback(clearSelection = true)
                        player.editQueue { restore(playback.queue) }
                        queueTitle.value = playback.title
                        savePlaybackState()
                        return@withContext
                    }
                    repeatMode.value = RepeatMode.valueOf(playback.repeatMode.name)
                    val needsLoad =
                        trackChanged || player.currentSong.value?.id != song.id ||
                            player.currentPlaybackResource.value == null || player.loadError.value != null || pendingPlayback.value != null
                    var loadingGeneration = 0L
                    if (needsLoad) {
                        clearRadioState()
                        requestPlayback(
                            song,
                            playback.queue.displayedItems,
                            playback.queue.currentIndex,
                            startPositionMs = positionMs,
                            startPlaying = false,
                            preserveShuffle = false,
                            deviceQueue = playback.queue,
                            shouldCommit = shouldCommit,
                        ) ?: error("Device Connect queue could not be loaded")
                        loadingGeneration = requestGeneration
                        val loading = resolveJob
                        try {
                            loading?.join()
                        } catch (cancelled: CancellationException) {
                            if (resolveJob === loading) {
                                ++requestGeneration
                                loading?.cancel()
                                discardPendingPlayback()
                            }
                            throw cancelled
                        }
                        if (!shouldCommit()) return@withContext
                        check(pendingPlayback.value == null && player.loadError.value == null && player.currentSong.value?.id == song.id) {
                            "Device Connect playback failed"
                        }
                    }
                    if (!shouldCommit()) return@withContext
                    player.editQueue { restore(playback.queue) }
                    isShuffled.value = playback.queue.isShuffled
                    setQueueSource(playback.title, playback.explicitRadioQueue)
                    isFiniteQueue = playback.finite
                    deviceRecommendationsLocked = playback.recommendationsLocked
                    recommendationsSongsOnly = playback.queue.recommendationsSongsOnly
                    player.setPlaybackSpeed(playback.speed)
                    playback.pitch?.let(player::setPlaybackPitch)
                    if (needsLoad || abs(player.currentPositionMs() - positionMs) > 1_500L) player.seekTo(positionMs)
                    if (trackChanged) {
                        playback.scrobbleSession?.let { scrobbleManager.resumePlaybackSession(song, it, playing = false) }
                    }
                    appliedDeviceSession = snapshot.sessionId
                    appliedDeviceTrackRevision = snapshot.trackRevision
                    val timerExpired =
                        loadingGeneration != 0L && timerExpiredPlaybackGeneration == loadingGeneration
                    if (timerExpired) deviceDesiredPlaying = false
                    setPlayingFromListenTogether(if (timerExpired) false else playback.playing)
                    if (!deviceRecommendationsLocked &&
                        (pendingExplicitDeviceRadio || (suggestedTracks.value.isEmpty() && radioJob?.isActive != true)) && song.startsRadio
                    ) {
                        pendingExplicitDeviceRadio = false
                        bootstrapRecommendations(song.id)
                    }
                    savePlaybackState()
                }
            }

            override suspend fun skipsFailedTrack(error: Throwable): Boolean =
                withContext(Dispatchers.Main) { !guestLocked && skipsFailedSongs(wantsPlayback = true) }

            override suspend fun setControllerPlayback(
                playback: DcLocalPlaybackState?,
                provisional: Boolean,
            ) {
                withContext(Dispatchers.Main) {
                    val wasProvisional = controllerPlaybackProvisional
                    if (playback != null && provisional && !wasProvisional) {
                        controllerPlayback.value?.let { playbackBeforeController = it }
                    }
                    val previous =
                        if (playback == null && wasProvisional) {
                            playbackBeforeController ?: controllerPlayback.value?.takeUnless { it.queue.displayedItems.isEmpty() }
                        } else {
                            controllerPlayback.value
                        }
                    if (playback == null && previous != null) {
                        if (!wasProvisional) clearRadioState()
                        val song = previous.queue.displayedItems.getOrNull(previous.queue.currentIndex)
                        player.editQueue { restore(previous.queue) }
                        pendingPlayback.value =
                            song?.let {
                                PendingPlayback(
                                    ++requestGeneration,
                                    it,
                                    previous.queue,
                                    previous.positionMs,
                                    isLoading = false,
                                    startPlaying = false,
                                )
                            }
                        player.pause()
                        setQueueSource(previous.title, previous.explicitRadioQueue)
                        repeatMode.value = RepeatMode.valueOf(previous.repeatMode.name)
                        isShuffled.value = previous.queue.isShuffled
                        isFiniteQueue = previous.finite
                        deviceRecommendationsLocked = previous.recommendationsLocked
                        recommendationsSongsOnly = previous.queue.recommendationsSongsOnly
                    }
                    controllerPlaybackProvisional = playback != null && provisional
                    controllerPlayback.value = playback
                    player.updateDeviceConnectPlayback(playback)
                    deviceVolume.value = playback?.volume ?: player.volume.value
                    if (playback != null) {
                        val song = playback.queue.displayedItems.getOrNull(playback.queue.currentIndex)
                        scrobbleManager.setReportingEnabled(false, song, playback.playing, playback.scrobbleSession)
                    }
                    if (!provisional) playbackBeforeController = null
                    val changed =
                        wasProvisional || playback == null || previous?.copy(positionMs = playback.positionMs) != playback ||
                            (!playback.playing && previous?.positionMs != playback.positionMs)
                    if (!provisional && changed) savePlaybackState()
                }
            }

            override suspend fun setPlaying(playing: Boolean): Unit =
                withContext(Dispatchers.Main) {
                    if (!deviceAudioOutputEnabled) return@withContext
                    deviceDesiredPlaying = playing
                    if (playing && player.currentPlaybackResource.value == null) {
                        val pending = pendingPlayback.value
                        val song = pending?.song ?: activeSong ?: return@withContext
                        requestPlayback(song, activeQueue, activeIndex, currentPositionMs(), startPlaying = true, explicitStart = true)
                    } else {
                        setPlayingFromListenTogether(playing)
                    }
                }

            override suspend fun seekTo(positionMs: Long) = withContext(Dispatchers.Main) { seekFromListenTogether(positionMs) }

            override suspend fun setSpeed(speed: Float) = withContext(Dispatchers.Main) { player.setPlaybackSpeed(speed) }

            override suspend fun setVolume(volume: Float) =
                withContext(Dispatchers.Main) {
                    if (volume.isFinite()) player.setVolume((volume.coerceIn(0f, 1f) * 100).roundToInt())
                }

            override suspend fun setAudioOutputEnabled(enabled: Boolean) =
                withContext(Dispatchers.Main) {
                    val enteringControllerMode = !enabled && deviceAudioOutputEnabled
                    if (enteringControllerMode) playbackBeforeController = snapshot()
                    if (!enabled && castOwnsPlayback) stopCastForRemotePlayback()
                    deviceAudioOutputEnabled = enabled
                    isFollowingDeviceConnect.value = !enabled
                    if (enteringControllerMode) cancelDeviceLocalPlayback()
                }

            override suspend fun extendQueue(
                shouldCommit: () -> Boolean,
                acceptCandidate: (DcLocalPlaybackState) -> Boolean,
            ): DcLocalPlaybackState? =
                withContext(Dispatchers.Main) {
                    if (!shouldCommit() || !canLoadDeviceRecommendations) return@withContext null
                    val song = activeSong?.takeIf { it.startsRadio } ?: return@withContext null
                    if (suggestedTracks.value.none { it.isUsableDeviceRecommendation() }) {
                        radioJob?.takeIf { it.isActive }?.await()?.let { throw it }
                        if (!shouldCommit() || !canLoadDeviceRecommendations) return@withContext null
                        if (suggestedTracks.value.none { it.isUsableDeviceRecommendation() }) {
                            val seedId = currentRadioSeedId ?: song.id
                            val previous = radioJob
                            if (radioContinuation == null) {
                                bootstrapRecommendations(seedId, currentRadioPlaylistId, currentRadioParams)
                            } else {
                                continueRadioIfNeeded(seedId)
                            }
                            radioJob?.takeIf { it !== previous }?.await()?.let { throw it }
                        }
                    }
                    if (!shouldCommit() || !canLoadDeviceRecommendations) return@withContext null
                    val songs = suggestedTracks.value.filter { it.isUsableDeviceRecommendation() }.take(6)
                    if (songs.isEmpty()) return@withContext null
                    val queue =
                        MusicQueue().apply {
                            restore(connectedQueue())
                            addToQueue(songs, false)
                        }
                    val candidate = snapshot().copy(queue = queue.snapshot())
                    if (!shouldCommit() || !acceptCandidate(candidate)) return@withContext null
                    suggestedTracks.value = suggestedTracks.value.filterNot { it in songs }
                    editQueue { restore(candidate.queue) }
                    snapshot()
                }

            override suspend fun acknowledge(snapshot: DcPlaybackSnapshot) {
                withContext(Dispatchers.Main) {
                    if (appliedDeviceSession != snapshot.sessionId) cancelLocalPreloading()
                    appliedDeviceSession = snapshot.sessionId
                    appliedDeviceTrackRevision = snapshot.trackRevision
                    deviceDesiredPlaying = snapshot.playback.playing
                }
            }

            override fun setExternalReportingEnabled(
                enabled: Boolean,
                session: DcScrobbleSession?,
            ) {
                if (externalReportingEnabled.value != enabled) {
                    takeListeningRecord(listeningSession)?.let(::recordListeningPlay)
                    listeningSession = null
                }
                externalReportingEnabled.value = enabled
                scrobbleManager.setReportingEnabled(enabled, activeSong, player.isPlaying.value, session)
            }
        }

    private fun cancelLocalPreloading() {
        preResolveJob?.cancel()
        preResolveKey = null
        player.cancelCrossfadeTransition()
    }

    private fun cancelDeviceLocalPlayback(clearSelection: Boolean = false) {
        ++requestGeneration
        resolveJob?.cancel()
        audioQualityReloadJob?.cancel()
        queuedContinuePlayback?.cancel()
        queuedContinuePlayback = null
        preResolveJob?.cancel()
        preResolveKey = null
        radioJob?.cancel()
        sleepTimerController.cancel()
        videoModeRequestId++
        videoModeJob?.cancel()
        clearVideoMode()
        player.cancelCrossfadeTransition()
        revokePromotedSuggestion()
        pendingPlayback.value = null
        playbackError.value = null
        if (clearSelection) player.clearSelection() else player.stop()
    }

    private val podcastProgress =
        PodcastPlaybackProgress(
            CoroutineScope(scope.coroutineContext + persistenceDispatcher),
            save = { song, position, duration, metadata ->
                PodcastLibrary.updatePlaybackPosition(database, song, position, duration, metadata)
            },
            onError = { Logger.e("IosPlaybackController", "Failed to persist podcast progress", it) },
        )

    private val persistenceJson =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    private val checkpointPersistence =
        QueueCheckpointPersistence(
            writeQueue = { Settings.shared.persistentPlaybackState = it },
            writePosition = { Settings.shared.persistentPlaybackPosition = it },
        )

    private data class CheckpointWrite(
        val state: QueuePlaybackState?,
        val completion: CompletableDeferred<Unit>,
    )

    private val checkpointRequests = Channel<CheckpointWrite>(Channel.UNLIMITED)
    private val checkpointWriter =
        scope.launch(persistenceDispatcher) {
            suspend fun persistBatch(first: CheckpointWrite) {
                var latest = first
                val completions = mutableListOf(first.completion)
                while (true) {
                    val next = checkpointRequests.tryReceive().getOrNull() ?: break
                    latest = next
                    completions += next.completion
                }
                try {
                    checkpointPersistence.persist(latest.state)
                    completions.forEach { it.complete(Unit) }
                } catch (error: Exception) {
                    completions.forEach { it.completeExceptionally(error) }
                    logIosPlaybackError("Playback checkpoint failed", error)
                    Logger.w("IosPlaybackController", "Playback checkpoint failed type=${error::class.simpleName}")
                }
            }
            try {
                for (write in checkpointRequests) persistBatch(write)
            } finally {
                checkpointRequests.close()
                withContext(NonCancellable) {
                    checkpointRequests.tryReceive().getOrNull()?.let { persistBatch(it) }
                }
            }
        }

    private fun submitCheckpoint(state: QueuePlaybackState?): CompletableDeferred<Unit> {
        val completion = CompletableDeferred<Unit>()
        if (checkpointRequests.trySend(CheckpointWrite(state, completion)).isFailure) completion.cancel()
        return completion
    }

    private data class PendingPlayback(
        val generation: Long,
        val song: SongItem,
        val queueSnapshot: MusicQueueSnapshot,
        val startPositionMs: Long,
        val isLoading: Boolean = true,
        val startPlaying: Boolean = true,
        val resumePositionPending: Boolean = false,
        val notifyPlaybackStart: Boolean = false,
    ) {
        val queue: List<SongItem>
            get() = queueSnapshot.displayedItems
        val index: Int
            get() = queueSnapshot.currentIndex
    }

    private fun MusicQueueSnapshot.entriesOrNull(): List<MusicQueueEntry>? {
        val keys = displayedEntryKeys?.takeIf { it.size == displayedItems.size } ?: return null
        return displayedItems.mapIndexed { index, song -> MusicQueueEntry(keys[index], song) }
    }

    private val baseState =
        combine(
            player.currentSong,
            player.isPlaying,
            player.duration,
            player.queueState,
            player.currentPlaybackResource,
        ) { song, isPlaying, duration, queueState, resource ->
            PlaybackUiState(
                currentSong = song,
                isPlaying = isPlaying,
                durationMs = duration,
                queue = queueState.entries.map { it.song },
                queueEntries = queueState.entries,
                currentQueueIndex = queueState.currentIndex,
                isAudioProcessingAvailable = canUseIosAudioProcessingTap(resource, resource?.url.orEmpty()),
                playbackResource = resource,
            )
        }.combine(
            combine(
                player.playbackSpeed,
                player.playbackPitch,
                player.isPitchProcessingAvailable,
                player.isWaitingToPlay,
            ) { speed, pitch, pitchAvailable, waiting ->
                listOf(speed, pitch, pitchAvailable, waiting)
            },
        ) { state, meta ->
            state.copy(
                playbackSpeed = meta[0] as Float,
                playbackPitch = meta[1] as Float,
                isPitchProcessingAvailable = meta[2] as Boolean,
                isLoading = (meta[3] as Boolean) && state.isPlaying,
            )
        }
    private val pendingPlayback = MutableStateFlow<PendingPlayback?>(null)
    private var backwardDestination: Long? = null
    private val activeSong: SongItem?
        get() =
            controllerPlayback.value?.let { it.queue.displayedItems.getOrNull(it.queue.currentIndex) }
                ?: pendingPlayback.value?.song ?: player.currentSong.value
    private val activeQueue: List<SongItem>
        get() = controllerPlayback.value?.queue?.displayedItems ?: pendingPlayback.value?.queue ?: player.songQueue.value
    private val activeIndex: Int
        get() = controllerPlayback.value?.queue?.currentIndex ?: pendingPlayback.value?.index ?: player.currentMediaItemIndex.value
    private val failureSkipBudget = PlaybackFailureSkipBudget()
    private val playbackError = MutableStateFlow<PlaybackError?>(null)
    private val canApplyListenTogetherPlayback: Boolean
        get() {
            if (!guestLocked) return true
            val roomTrackId =
                listenTogether
                    ?.roomState
                    ?.value
                    ?.currentTrack
                    ?.id ?: return false
            val pending = pendingPlayback.value
            if (pending != null) return pending.isLoading && pending.song.id == roomTrackId
            return player.currentSong.value?.id == roomTrackId &&
                player.currentPlaybackResource.value?.videoId == roomTrackId &&
                playbackError.value == null && player.loadError.value == null
        }
    private val isShuffled = MutableStateFlow(player.isShuffleEnabled)
    private val repeatMode = MutableStateFlow(RepeatMode.OFF)
    private val queueTitle = MutableStateFlow<String?>(null)
    private val queueChips = MutableStateFlow<List<RadioQueueChip>>(emptyList())
    private val isQueueLoading = MutableStateFlow(false)
    private val suggestedTracks = MutableStateFlow<List<SongItem>>(emptyList())
    private val videoPlaybackResource = MutableStateFlow<PlaybackResource?>(null)
    private val videoPositionMap = MutableStateFlow<CounterpartPositionMap?>(null)
    private val isVideoModeActive = MutableStateFlow(false)
    private val isVideoResolving = MutableStateFlow(false)
    private var videoModeJob: Job? = null
    private var videoModeRequestId = 0L
    private var videoModeSongId: String? = null
    private val failedVideoResourceIds = mutableSetOf<String>()
    private var deferredVideoModeSongId: String? = null
    private var videoSurfacePlayer: IosMusicVideoSurfacePlayer? = null
    private var videoSurfaceUrl: String? = null
    private var videoSurfaceHeaders: Map<String, String>? = null

    private val coreState =
        combine(baseState, pendingPlayback, playbackError) { base, pending, error ->
            base.copy(
                currentSong = pending?.song ?: base.currentSong,
                isPlaying = base.isPlaying && pending == null,
                durationMs = if (pending != null) (pending.song.duration?.times(1000L) ?: 0L) else base.durationMs,
                queue = pending?.queue ?: base.queue,
                queueEntries = if (pending != null) pending.queueSnapshot.entriesOrNull() else base.queueEntries,
                currentQueueIndex = pending?.index ?: base.currentQueueIndex,
                backwardDestination = backwardDestination,
                isLoading = pending?.isLoading == true || (pending == null && base.isLoading),
                error = error,
            )
        }

    private val videoState =
        combine(
            videoPlaybackResource,
            videoPositionMap,
            isVideoModeActive,
            isVideoResolving,
        ) { resource, positionMap, active, resolving ->
            listOf(resource, positionMap, active, resolving)
        }

    private val extendedState =
        combine(coreState, queueTitle, queueChips, isQueueLoading, suggestedTracks) { base, title, chips, loading, suggested ->
            base.copy(queueTitle = title, queueChips = chips, isQueueLoading = loading, suggestedTracks = suggested)
        }.combine(explicitRadioState) { state, radio ->
            state.copy(isRadioQueue = radio)
        }.combine(castManager.state) { base, cast ->
            base.copy(
                castState = cast,
                isPlaying = if (cast.isConnected && pendingPlayback.value == null) cast.isPlaying else base.isPlaying,
                isLoading = if (castOwnsPlayback) pendingPlayback.value?.isLoading == true || cast.isBuffering else base.isLoading,
                durationMs = if (cast.isConnected && pendingPlayback.value == null) cast.durationMs else base.durationMs,
                playbackSpeed = if (castOwnsPlayback) 1f else base.playbackSpeed,
                isAudioProcessingAvailable = base.isAudioProcessingAvailable && !castOwnsPlayback,
                isPitchProcessingAvailable = base.isPitchProcessingAvailable && !castOwnsPlayback,
            )
        }.combine(castManager.devices) { base, devices -> base.copy(castDevices = devices) }
            .combine(videoState) { state, video ->
                state.copy(
                    videoPlaybackResource = video[0] as PlaybackResource?,
                    videoPositionMap = video[1] as CounterpartPositionMap?,
                    isVideoModeActive = video[2] as Boolean,
                    retimeLyricsOnVideoMode = false,
                    isVideoResolving = video[3] as Boolean,
                )
            }

    private val sleepTimerPlayer =
        object : SleepTimerPlayer {
            override val isAvailable: Boolean
                get() = player.currentSong.value != null
            override val currentPositionMs: Long
                get() = currentPositionMs()
            override val durationMs: Long
                get() = if (castOwnsPlayback) castManager.state.value.durationMs else player.duration.value
            override val playbackProgress =
                combine(player.sleepTimerProgress, castManager.state) { local, cast ->
                    if (cast.isConnected) cast.positionMs to cast.durationMs else local
                }
            override val queueState = player.queueState
            override var pauseAtEndOfMediaItems: Boolean = false

            override fun pause() {
                if (castOwnsPlayback) {
                    pendingPlayback.value = pendingPlayback.value?.copy(startPlaying = false)
                    scope.launch { castManager.pause() }
                } else {
                    pendingPlayback.value?.let { pending ->
                        pendingPlayback.value = pending.copy(startPlaying = false)
                        timerExpiredPlaybackGeneration = pending.generation
                    }
                    player.pause()
                }
            }

            override fun cancelCrossfadeTransition() {
                preResolveJob?.cancel()
                preResolveKey = null
                player.cancelCrossfadeTransition()
                revokePromotedSuggestion()
            }

            override fun setSleepTimerGain(gain: Float) {
                player.setSleepTimerGain(gain)
            }
        }

    private val sleepTimerController = SleepTimerController(scope, sleepTimerPlayer)

    override val presentationState: StateFlow<PlaybackUiState> =
        combine(
            extendedState,
            isShuffled,
            repeatMode,
            sleepTimerController.state,
        ) { base, shuffled, repeat, sleepState ->
            base.copy(
                isShuffled = shuffled,
                repeatMode = repeat,
                sleepTimerState = sleepState,
            )
        }.combine(controllerPlayback) { local, remote ->
            if (remote == null) {
                local
            } else {
                local.copy(
                    currentSong = remote.queue.displayedItems.getOrNull(remote.queue.currentIndex),
                    queue = remote.queue.displayedItems,
                    queueEntries = remote.queue.entriesOrNull(),
                    currentQueueIndex = remote.queue.currentIndex,
                    backwardDestination = null,
                    queueTitle = remote.title,
                    isRadioQueue = remote.explicitRadioQueue,
                    isPlaying = remote.playing,
                    durationMs = remote.durationMs,
                    isLoading = !remote.ready && remote.playbackError == null,
                    isShuffled = remote.queue.isShuffled,
                    repeatMode = RepeatMode.valueOf(remote.repeatMode.name),
                    playbackSpeed = remote.speed,
                    playbackPitch = remote.pitch ?: local.playbackPitch,
                    isPitchProcessingAvailable = true,
                    playbackResource = null,
                    isAudioProcessingAvailable = false,
                    queueChips = emptyList(),
                    suggestedTracks = emptyList(),
                    canExtendQueue = remote.canExtendQueue,
                    error = remote.playbackError?.let { PlaybackError.STREAM_UNAVAILABLE },
                    isVideoModeActive = false,
                    isVideoResolving = false,
                    videoPlaybackResource = null,
                )
            }
        }.stateIn(scope, SharingStarted.Eagerly, PlaybackUiState())

    override val positionFlow: StateFlow<Long> =
        combine(pendingPlayback, player.currentPosition, controllerPlayback, castManager.state) { pending, position, remote, cast ->
            remote?.positionMs ?: pending?.startPositionMs
                ?: if (cast.isConnected && cast.mediaVideoId == player.currentSong.value?.id &&
                    player.currentPlaybackResource.value == null
                ) {
                    cast.positionMs
                } else {
                    position
                }
        }.stateIn(scope, SharingStarted.Eagerly, 0L)

    override val bufferedPositionFlow: StateFlow<Long> =
        combine(pendingPlayback, player.bufferedPosition, controllerPlayback) { pending, buffered, remote ->
            if (remote != null || pending != null) 0L else buffered
        }.stateIn(scope, SharingStarted.Eagerly, 0L)

    // Keep synchronous snapshots current without copying the full state on unobserved position samples.
    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    override val state: StateFlow<PlaybackUiState> =
        object : StateFlow<PlaybackUiState> {
            override val value: PlaybackUiState
                get() =
                    presentationState.value.copy(
                        positionMs = positionFlow.value,
                        bufferedPositionMs = bufferedPositionFlow.value,
                    )

            override val replayCache: List<PlaybackUiState>
                get() = listOf(value)

            override suspend fun collect(collector: FlowCollector<PlaybackUiState>): Nothing {
                combine(presentationState, positionFlow, bufferedPositionFlow) { base, position, buffered ->
                    base.copy(positionMs = position, bufferedPositionMs = buffered)
                }.distinctUntilChanged().collect(collector)
                awaitCancellation()
            }
        }

    private var resolveJob: Job? = null
    private val audioRecovery = IosAudioRecovery()

    override fun currentPositionMs(): Long {
        controllerPlayback.value?.let { return it.positionMs }
        pendingPlayback.value?.let { return it.startPositionMs }
        val cast = castManager.state.value
        return if (cast.isConnected && cast.mediaVideoId != null && cast.mediaVideoId == player.currentSong.value?.id &&
            player.currentPlaybackResource.value == null
        ) {
            cast.positionMs
        } else {
            player.currentPositionMs()
        }
    }

    private var audioQualityReloadJob: Job? = null
    private var preResolveJob: Job? = null
    private val recommendationHistory = RadioRecommendationHistory()
    private var radioJob: Deferred<Exception?>? = null
    private var radioContinuation: String? = null
    private var radioContinuationClassic: Boolean = Settings.shared.classicRecommendations
    private var radioExplicitFeed = false
    private var deferredRadioBootstrap = false
    private var currentRadioSeedId: String? = null
    private var currentRadioPlaylistId: String? = null
    private var currentRadioParams: String? = null
    private var isFiniteQueue = false
    private var recommendationsSongsOnly = false
    private val canAutoLoadMore: Boolean
        get() =
            Settings.shared.autoLoadMore &&
                repeatMode.value != RepeatMode.ONE &&
                !(repeatMode.value == RepeatMode.ALL && Settings.shared.disableLoadMoreWhenRepeatAll)
    private var preResolveKey: String? = null
    private val hasPromotedSuggestion = MutableStateFlow(false)
    private var promotedSuggestion: PromotedSuggestion? = null
        set(value) {
            field = value
            hasPromotedSuggestion.value = value != null
        }
    private var requestGeneration = 0L

    private data class ListeningSession(
        var instanceId: Long,
        var song: SongItem,
        val clock: ListeningHistoryClock,
    )

    private data class CrossfadeScrobbleSnapshot(
        val song: SongItem,
        val session: DcScrobbleSession?,
        val startedAt: TimeMark,
    )

    private var listeningSession: ListeningSession? = null
    private var crossfadeOutgoingListeningSession: ListeningSession? = null
    private var crossfadeScrobbleSnapshot: CrossfadeScrobbleSnapshot? = null
    private var queuedContinuePlayback: Job? = null
    internal var isLocalPlaybackOwner: () -> Boolean = { !castOwnsPlayback && !deviceConnectOwnsPlayback }

    init {
        player.playbackCache = audioStorage?.playbackCache
        player.canResumeOnBluetoothConnect = {
            scope.isActive && !guestLocked && isLocalPlaybackOwner() &&
                presentationState.value.castState.status == CastConnectionStatus.DISCONNECTED &&
                pendingPlayback.value == null && queuedContinuePlayback?.isActive != true &&
                resolveJob?.isActive != true && audioQualityReloadJob?.isActive != true &&
                !isVideoResolving.value && playbackError.value == null
        }
        player.onPlaybackStarted = ::startAutomaticSleepTimerIfDue
        player.onRemoteCastPlayPause = { playing ->
            if (castOwnsPlayback) {
                Settings.shared.pendingContinuePlayback = false
                val pending = pendingPlayback.value
                if (playing == null) {
                    togglePlayPause()
                } else if (pending != null) {
                    pendingPlayback.value = pending.copy(startPlaying = playing)
                } else {
                    scope.launch { if (playing) castManager.play() else castManager.pause() }
                }
                true
            } else {
                false
            }
        }
        player.onRemoteTogglePlayPause = {
            if (deviceConnectRemote?.isActive == true) {
                togglePlayPause()
                true
            } else {
                false
            }
        }
        player.onRemotePlay = remotePlay@{
            if (castOwnsPlayback) return@remotePlay true
            if (interceptDeviceCommand(DcPlaybackCommand(DcPlaybackAction.PLAY))) return@remotePlay true
            if (!deviceAudioOutputEnabled) return@remotePlay true
            Settings.shared.pendingContinuePlayback = false
            val pending = pendingPlayback.value
            if (pending != null && pending.isLoading) {
                if (!pending.startPlaying) {
                    val canNotifyPlaybackStart =
                        pending.notifyPlaybackStart ||
                            (
                                !player.wantsPlayback &&
                                    !player.isPlaying.value &&
                                    controllerPlayback.value?.playing != true
                            )
                    pendingPlayback.value =
                        pending.copy(startPlaying = true, notifyPlaybackStart = canNotifyPlaybackStart)
                    savePlaybackState()
                }
                true
            } else if (queuedContinuePlayback?.isActive == true) {
                true
            } else if (pending != null || (player.currentPlaybackResource.value == null && activeSong != null)) {
                togglePlayPause()
                true
            } else {
                false
            }
        }
        player.onRemotePause = remotePause@{
            if (castOwnsPlayback) return@remotePause false
            if (interceptDeviceCommand(DcPlaybackCommand(DcPlaybackAction.PAUSE))) return@remotePause true
            val cancelledQueued = queuedContinuePlayback?.isActive == true
            queuedContinuePlayback?.cancel()
            queuedContinuePlayback = null
            val pending = pendingPlayback.value?.takeIf { it.startPlaying }
            if (pending != null) pendingPlayback.value = pending.copy(startPlaying = false)
            val handled = cancelledQueued || pending != null
            if (handled) savePlaybackState()
            handled
        }
        scope.launch {
            var handledEnd: CastState? = null
            var hadReceiver = false
            castManager.state.collect { cast ->
                if (cast.isConnected && sleepTimerController.isAutomatic) {
                    sleepTimerController.cancel()
                }
                sleepTimerController.setFadeOutAvailable(cast.status == CastConnectionStatus.DISCONNECTED)
                player.updateCastPlayback(cast)
                if (cast.status == CastConnectionStatus.DISCONNECTED && hadReceiver) {
                    updateCastPodcastProgress(cast)
                    podcastProgress.flush()
                } else {
                    updatePodcastProgress()
                }
                hadReceiver = cast.status != CastConnectionStatus.DISCONNECTED && cast.mediaGeneration > 0L
                if (cast.isConnected && cast.isPlaying && !cast.hasEnded) handledEnd = null
                if (shouldHandleCastPlaybackEnd(cast, handledEnd?.mediaGeneration) && pendingPlayback.value == null &&
                    !guestLocked && !inListenTogether && !deviceConnectOwnsPlayback
                ) {
                    handledEnd = cast
                    savePlaybackState()
                    if (sleepTimerController.isStopAfterCurrentSong) {
                        sleepTimerController.onEndOfMediaItem()
                    } else if (repeatMode.value ==
                        RepeatMode.ONE
                    ) {
                        activeSong?.let { requestPlayback(it, activeQueue, activeIndex, startPlaying = true) }
                    } else {
                        if (activeIndex == activeQueue.lastIndex && repeatMode.value != RepeatMode.ALL && canAutoLoadMore &&
                            suggestedTracks.value.isEmpty()
                        ) {
                            val generation = requestGeneration
                            scope.launch {
                                fun completionIsCurrent(): Boolean {
                                    val current = castManager.state.value
                                    return handledEnd === cast && generation == requestGeneration &&
                                        pendingPlayback.value == null && current.isConnected &&
                                        current.mediaGeneration == cast.mediaGeneration && current.hasEnded &&
                                        current.queueEntry == cast.queueEntry && !guestLocked && !inListenTogether &&
                                        !deviceConnectOwnsPlayback
                                }

                                if (!completionIsCurrent()) return@launch
                                radioJob?.join()
                                if (!completionIsCurrent()) return@launch
                                if (suggestedTracks.value.isEmpty() && canAutoLoadMore) {
                                    currentRadioSeedId?.let { seedId ->
                                        if (radioContinuation != null) {
                                            continueRadioIfNeeded(seedId)
                                        } else {
                                            bootstrapRecommendations(seedId, currentRadioPlaylistId, currentRadioParams)
                                        }
                                        radioJob?.join()
                                    }
                                }
                                if (!completionIsCurrent()) return@launch
                                if (sleepTimerController.isStopAfterCurrentSong) {
                                    sleepTimerController.onEndOfMediaItem()
                                } else {
                                    skipToNextFromListenTogether(startPlaying = true)
                                }
                            }
                            return@collect
                        }
                        skipToNextFromListenTogether(startPlaying = true)
                    }
                }
            }
        }
        scope.launch {
            snapshotFlow { Settings.shared.castEnabled }.collect { enabled -> if (!enabled && castOwnsPlayback) disconnectCast() }
        }
        restorePersistedPlayback()
        scope.launch {
            player.isPlaying.collect { playing ->
                if (playing) Settings.shared.pendingContinuePlayback = false
            }
        }
        scope.launch {
            snapshotFlow { Settings.shared.pendingContinuePlayback }
                .distinctUntilChanged()
                .drop(1)
                .collect { pending ->
                    if (!pending) savePlaybackState()
                }
        }
        scope.launch {
            snapshotFlow { Settings.shared.musicVideoPlaybackEnabled }.distinctUntilChanged().collect { enabled ->
                if (!enabled) {
                    videoModeRequestId++
                    videoModeJob?.cancel()
                    clearVideoMode()
                }
            }
        }
        scope.launch {
            var observedSongId = player.currentSong.value?.id
            player.currentSong.collect { song ->
                val songId = song?.id
                if (songId != observedSongId) {
                    observedSongId = songId
                    if (songId == deferredVideoModeSongId || songId == videoModeSongId) return@collect
                    deferredVideoModeSongId = null
                    videoModeRequestId++
                    videoModeJob?.cancel()
                    clearVideoMode()
                }
            }
        }
        scope.launch {
            sleepTimerController.state.collect { timer ->
                player.setStopAfterSongFade(timer.stopAfterCurrentSong && timer.fadeOut)
            }
        }
        scope.launch {
            val center = NSNotificationCenter.defaultCenter
            val observer =
                center.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, NSOperationQueue.mainQueue) {
                    castManager.enterBackground()
                    var task = UIBackgroundTaskInvalid

                    fun finish() {
                        if (task != UIBackgroundTaskInvalid) {
                            UIApplication.sharedApplication.endBackgroundTask(task)
                            task = UIBackgroundTaskInvalid
                        }
                    }
                    task = UIApplication.sharedApplication.beginBackgroundTaskWithName("MetrolistPlaybackCheckpoint") { finish() }
                    val checkpoint = savePlaybackState()
                    val podcastWrite = podcastProgress.flush()
                    scope.launch {
                        try {
                            checkpoint.await()
                            podcastWrite?.join()
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                        } finally {
                            finish()
                        }
                    }
                }
            val foregroundObserver =
                center.addObserverForName(UIApplicationWillEnterForegroundNotification, null, NSOperationQueue.mainQueue) {
                    castManager.enterForeground()
                }
            val terminationObserver =
                center.addObserverForName(UIApplicationWillTerminateNotification, null, NSOperationQueue.mainQueue) {
                    val checkpoint = savePlaybackState()
                    val podcastWrite = podcastProgress.flush()
                    runBlocking {
                        val _ = runCatching { checkpoint.await() }
                        podcastWrite?.join()
                    }
                }
            try {
                awaitCancellation()
            } finally {
                center.removeObserver(observer)
                center.removeObserver(terminationObserver)
                center.removeObserver(foregroundObserver)
                castManager.closeImmediately()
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
                    Settings.shared.sponsorBlockEnabled && !guestLocked && !castOwnsPlayback && !isFollowingDeviceConnect.value &&
                        presentationState.value.castState.status == CastConnectionStatus.DISCONNECTED &&
                        !player.queueTransitionPending && !player.crossfadeTransitionPending &&
                        pendingPlayback.value == null &&
                        player.currentPlaybackResource.value?.videoId == player.currentSong.value?.id
                },
                seekTo = { position -> seekToAutomatic(position) },
                onSkipped = { PlaybackSnackbarEvents.emit(Res.string.sponsorblock_skipped) },
                onSegmentStartsChanged = player::setSponsorBlockSegmentStarts,
                currentPositionMs = player::currentPositionMs,
            )
        }
        scope.launch {
            TokenlessStreamRenewal.observe(
                player.currentPlaybackResource,
                player.currentPosition,
                isActive = {
                    !castOwnsPlayback && player.isPlaying.value && pendingPlayback.value == null &&
                        !player.isCrossfadeReportingActive.value
                },
            ) { resource ->
                val song = player.currentSong.value ?: return@observe false
                val instance = player.playbackInstance.value?.first
                val generation = requestGeneration
                val isCurrent = {
                    requestGeneration == generation && player.playbackInstance.value?.first == instance &&
                        player.currentPlaybackResource.value === resource && !player.isCrossfadeReportingActive.value
                }
                TokenlessStreamRenewal.renew(
                    resource,
                    player::currentPositionMs,
                    isCurrent = isCurrent,
                    resolve = { excluded ->
                        resolveIosAudioResource(
                            playbackAudioQuality(),
                            refresh = true,
                            forceAac = audioRecovery.forceAac(song.id),
                            allowOpusRemux = iosOpusRemuxSupported,
                        ) { quality, _, allowHls ->
                            resolver.resolveRemote(
                                song.id,
                                song
                                    .toContentHints(wantVideo = false)
                                    .withIosAudioCapabilities(allowHls)
                                    .copy(playbackClientOverrideId = null),
                                quality,
                                song,
                                refresh = true,
                                excludedProfiles = excluded + audioRecovery.excludedProfiles(song.id),
                            )
                        }
                    },
                    replace = { fresh -> player.replacePlaybackResourceInBackground(song, fresh, isCurrent) },
                )
            }
        }
        scope.launch {
            var lastAudioQuality = Settings.shared.audioQuality
            snapshotFlow { Settings.shared.audioQuality }.distinctUntilChanged().collect { quality ->
                if (quality == lastAudioQuality) return@collect
                if (castOwnsPlayback) {
                    lastAudioQuality = quality
                    return@collect
                }
                lastAudioQuality = quality
                preResolveJob?.cancel()
                preResolveKey = null
                audioQualityReloadJob?.cancel()
                player.cancelCrossfadeTransition()
                val pending = pendingPlayback.value
                if (pending != null) {
                    requestPlayback(pending.song, pending.queue, pending.index, pending.startPositionMs)
                    return@collect
                }
                val song = player.currentSong.value ?: return@collect
                if (player.currentPlaybackResource.value == null || player.currentPlaybackResource.value?.clientName == "local" ||
                    player.loadError.value != null
                ) {
                    return@collect
                }
                val playbackInstanceId = player.playbackInstance.value?.first ?: return@collect
                audioQualityReloadJob =
                    scope.launch {
                        try {
                            val resource = resolveAudioResource(song)
                            currentCoroutineContext().ensureActive()
                            if (player.playbackInstance.value?.first != playbackInstanceId || player.currentSong.value?.id != song.id) {
                                return@launch
                            }
                            player.replacePlaybackResource(song, resource)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            logIosPlaybackError("Audio quality update failed for ${song.id}", error)
                            Logger.w("IosPlaybackController", "Audio quality update failed id=${song.id} type=${error::class.simpleName}")
                        }
                    }
            }
        }
        scope.launch {
            combine(player.isPlaying, player.currentSong, player.isCrossfadeReportingActive) { playing, song, overlapping ->
                Triple(playing, song, overlapping)
            }.collectLatest { (playing, song, overlapping) ->
                if (externalReportingEnabled.value && !overlapping && crossfadeScrobbleSnapshot == null) {
                    scrobbleManager.onPlayerStateChanged(playing, song)
                }
            }
        }
        @OptIn(ExperimentalCoroutinesApi::class)
        scope.launch {
            player.currentSong
                .map { it?.isPodcast == true }
                .distinctUntilChanged()
                .flatMapLatest { isPodcast ->
                    if (!isPodcast) {
                        emptyFlow()
                    } else {
                        combine(player.currentSong, player.currentPosition, player.isPlaying) { _, _, _ -> Unit }
                    }
                }.collect { updatePodcastProgress() }
        }
        scope.launch {
            val ownerPlaying =
                combine(player.isPlaying, castManager.state) { localPlaying, cast ->
                    if (cast.status != CastConnectionStatus.DISCONNECTED) cast.isConnected && cast.isPlaying else localPlaying
                }.distinctUntilChanged()
            observePlaybackCheckpoints(ownerPlaying, snapshotFlow { Settings.shared.persistentQueue }) {
                try {
                    savePlaybackState().await()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                }
            }
        }
        @OptIn(ExperimentalCoroutinesApi::class)
        scope.launch {
            player.isPlaying
                .flatMapLatest { playing ->
                    if (playing) emptyFlow() else player.currentPosition
                }.collect { savePlaybackState() }
        }
        scope.launch {
            combine(
                player.songQueue,
                player.currentMediaItemIndex,
                repeatMode,
                pendingPlayback,
                snapshotFlow { Settings.shared.persistentQueue },
            ) { _, _, _, _, _ ->
                savePlaybackState()
            }.collect()
        }
        scope.launch {
            // AVPlayer loads the video itself, outside the guarded HTTP client.
            PlaybackNetworkStateStore.blocked.collect { blocked ->
                if (!blocked || videoPlaybackResource.value?.networkUrl == null) return@collect
                videoModeRequestId++
                videoModeJob?.cancel()
                clearVideoMode()
            }
        }
        scope.launch {
            player.queuePlaybackRequests.collect { request ->
                val queue = player.songQueue.value
                val index =
                    player.currentMediaItemIndex.value.takeIf { queue.getOrNull(it) == request.song }
                        ?: queue.indexOfFirst { it === request.song }.takeIf { it >= 0 } ?: queue.indexOf(request.song)
                val resumePositionMs =
                    if ((player.currentPlaybackResource.value == null || player.loadError.value != null) &&
                        player.currentSong.value == request.song
                    ) {
                        player.currentPositionMs()
                    } else {
                        null
                    }
                requestPlayback(request.song, queue, index.coerceAtLeast(0), resumePositionMs, explicitStart = true)
            }
        }
        scope.launch {
            snapshotFlow { Settings.shared.pauseListenHistory }.collect(::updateListeningHistoryPrivacy)
        }
        scope.launch {
            combine(player.playbackInstance, player.isPlaying, player.isCrossfadeReportingActive) { instance, playing, overlapping ->
                Triple(instance, playing, overlapping)
            }.collect { (instance, playing, overlapping) ->
                if (!overlapping && crossfadeOutgoingListeningSession == null) {
                    updateListeningPlayback(instance, playing)
                } else {
                    listeningSession?.clock?.update(playing, Settings.shared.pauseListenHistory)
                    crossfadeOutgoingListeningSession?.clock?.update(playing, Settings.shared.pauseListenHistory)
                }
            }
        }
        scope.launch {
            player.playbackOverlapEvents.collect(::handlePlaybackOverlapEvent)
        }
        scope.launch {
            snapshotFlow { Settings.shared.skipSilence }.distinctUntilChanged().collect { enabled ->
                if (enabled) {
                    val song = player.currentSong.value ?: return@collect
                    try {
                        audioStorage?.getCachedPlaybackResource(song, allowOpusRemux = iosOpusRemuxSupported)?.let {
                            player.analyzeSilenceFromCache(song, it)
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        logIosPlaybackError("Cached audio lookup failed for ${song.id}", error)
                        Logger.w("IosPlaybackController", "Cached audio lookup failed id=${song.id} type=${error::class.simpleName}")
                    }
                }
            }
        }
        val completedPlaybackTargets = mutableMapOf<Long, Pair<SongItem, PlaybackResource>>()
        val completedPlaybackTargetsLock = Mutex()

        fun rememberPlaybackTarget(
            instance: Pair<Long, SongItem>,
            resource: PlaybackResource,
        ) {
            completedPlaybackTargets[instance.first] = instance.second to resource
            while (completedPlaybackTargets.size > 8) completedPlaybackTargets.remove(completedPlaybackTargets.keys.first())
        }
        scope.launch {
            combine(player.playbackInstance, player.currentPlaybackResource) { instance, resource ->
                if (instance != null && resource != null && resource.videoId == instance.second.id) {
                    instance to resource
                } else {
                    null
                }
            }.collect { target ->
                target ?: return@collect
                completedPlaybackTargetsLock.withLock { rememberPlaybackTarget(target.first, target.second) }
            }
        }
        scope.launch {
            var outgoingTarget: Pair<Long, SongItem>? = null
            combine(player.crossfadeCacheInstance, player.isCrossfadeReportingActive) { outgoing, active ->
                outgoing to active
            }.collect { (outgoing, active) ->
                if (outgoing != null) {
                    outgoingTarget = outgoing
                } else if (!active) {
                    val finished = outgoingTarget ?: return@collect
                    outgoingTarget = null
                    if (player.playbackInstance.value?.first == finished.first) return@collect
                    val target =
                        completedPlaybackTargetsLock.withLock { completedPlaybackTargets.remove(finished.first) }
                            ?: return@collect
                    scope.launch { cachePlaybackAudio(target.first, target.second) }
                }
            }
        }
        scope.launch {
            player.completedPlaybackInstances.collect { completedInstanceId ->
                val target =
                    completedPlaybackTargetsLock.withLock { completedPlaybackTargets.remove(completedInstanceId) }
                        ?: return@collect
                scope.launch { cachePlaybackAudio(target.first, target.second) }
            }
        }
        scope.launch {
            player.onEOF.collect { endedInstanceId ->
                val target =
                    completedPlaybackTargetsLock.withLock { completedPlaybackTargets.remove(endedInstanceId) }
                        ?: return@collect
                scope.launch { cachePlaybackAudio(target.first, target.second) }
            }
        }
        scope.launch {
            var preResolveInstance: Long? = null
            combine(player.playbackInstance, player.currentPosition, player.duration, suggestedTracks) { instance, pos, dur, _ ->
                Triple(instance?.first, pos, dur)
            }.collect { (instance, pos, dur) ->
                // The incoming song's instance is published while the outgoing one is still current.
                // Clear the key so a cancelled fade can prepare the next track again.
                if (player.isCrossfadeReportingActive.value) {
                    preResolveKey = null
                    return@collect
                }
                if (preResolveInstance != instance) {
                    preResolveJob?.cancel()
                    preResolveKey = null
                    preResolveInstance = instance
                }
                if (deviceConnectRemote?.isActive != true && deviceAudioOutputEnabled && !inListenTogether &&
                    !sleepTimerController.isStopAfterCurrentSong &&
                    dur > 0L &&
                    (pos >= 15_000L || pos >= dur - 30_000L)
                ) {
                    val queueState = presentationState.value
                    val queue = queueState.queue
                    val outgoingIndex = queueState.currentQueueIndex
                    val nextIndex = outgoingIndex + 1
                    val nextQueuedSong =
                        queue.getOrNull(nextIndex) ?: if (repeatMode.value == RepeatMode.ALL) queue.firstOrNull() else null
                    val nextSong =
                        nextQueuedSong ?: suggestedTracks.value.firstOrNull().takeIf {
                            repeatMode.value != RepeatMode.ONE && (!isFiniteQueue || canAutoLoadMore)
                        }
                    val nextQueueIndex = if (nextIndex <= queue.lastIndex) nextIndex else 0
                    val playbackInstanceId = instance ?: return@collect
                    val nextSongKey = nextSong?.let { "$playbackInstanceId:$outgoingIndex:$nextQueueIndex:${it.id}" }
                    if (nextSong != null && (nextQueuedSong == null || nextQueueIndex != presentationState.value.currentQueueIndex) &&
                        nextSongKey != preResolveKey
                    ) {
                        preResolveKey = nextSongKey
                        preResolveJob?.cancel()
                        preResolveJob =
                            scope.launch {
                                val expectedCurrentSongId = player.currentSong.value?.id ?: return@launch
                                val expectedIndex = player.currentMediaItemIndex.value
                                var preparedQueueIndex = if (nextIndex <= presentationState.value.queue.lastIndex) nextIndex else 0
                                try {
                                    var resource = resolveAudioResource(nextSong)
                                    currentCoroutineContext().ensureActive()
                                    if (nextSong.isPodcast && PodcastLibrary.resumePosition(
                                            database,
                                            nextSong,
                                            durationMs = resource.durationSeconds?.times(1000L) ?: 0L,
                                        ) > 0L
                                    ) {
                                        return@launch
                                    }
                                    if (nextQueuedSong == null) {
                                        // Queue the suggestion just before the crossfade window so it can be prepared
                                        // and faded into. Earlier promotion would show an unplayed recommendation in the queue,
                                        // but AirPlay buffers so far ahead that the fade needs the song as early as possible.
                                        combine(player.currentPosition, player.duration) { position, duration ->
                                            Settings.shared.crossfadeEnabled && duration > 0L &&
                                                (player.airPlayRoute || duration - position <= suggestionPrepareLeadMs())
                                        }.first { it }
                                        // Waiting can outlive a signed URL; the resolver reuses only fresh cache entries.
                                        resource = resolveAudioResource(nextSong)
                                        currentCoroutineContext().ensureActive()
                                        if (guestLocked || pendingPlayback.value != null || inListenTogether ||
                                            sleepTimerController.isStopAfterCurrentSong ||
                                            !Settings.shared.crossfadeEnabled ||
                                            repeatMode.value != RepeatMode.OFF ||
                                            (isFiniteQueue && !canAutoLoadMore) ||
                                            player.playbackInstance.value?.first != playbackInstanceId ||
                                            player.currentSong.value?.id != expectedCurrentSongId ||
                                            player.currentMediaItemIndex.value != expectedIndex ||
                                            expectedIndex != player.songQueue.value.lastIndex ||
                                            suggestedTracks.value.firstOrNull()?.id != nextSong.id
                                        ) {
                                            return@launch
                                        }
                                        suggestedTracks.value = suggestedTracks.value.filterNot { it.id == nextSong.id }
                                        preparedQueueIndex = expectedIndex + 1
                                        editQueue {
                                            addToQueue(listOf(nextSong), false)
                                            val promotedQueue = snapshot()
                                            promotedSuggestion =
                                                promotedQueue.displayedEntryKeys?.getOrNull(preparedQueueIndex)?.let { key ->
                                                    PromotedSuggestion(playbackInstanceId, promotedQueue.undoIdentity, key, nextSong)
                                                }
                                        }
                                        preResolveKey = "$playbackInstanceId:$expectedIndex:$preparedQueueIndex:${nextSong.id}"
                                    }
                                    val wrapsQueue = preparedQueueIndex == 0 && expectedIndex == player.songQueue.value.lastIndex
                                    if (player.playbackInstance.value?.first == playbackInstanceId &&
                                        player.currentSong.value?.id == expectedCurrentSongId &&
                                        player.currentMediaItemIndex.value == expectedIndex &&
                                        player.songQueue.value
                                            .getOrNull(preparedQueueIndex)
                                            ?.id == nextSong.id &&
                                        repeatMode.value != RepeatMode.ONE &&
                                        (!wrapsQueue || repeatMode.value == RepeatMode.ALL)
                                    ) {
                                        player.prepareNext(nextSong, resource, preparedQueueIndex)
                                    }
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Exception) {
                                }
                            }
                    }
                }
            }
        }
        scope.launch {
            combine(
                snapshotFlow {
                    Triple(Settings.shared.autoLoadMore, Settings.shared.disableLoadMoreWhenRepeatAll, Settings.shared.crossfadeEnabled)
                },
                repeatMode,
                player.isCrossfadeReportingActive,
            ) { _, mode, overlapping ->
                (!Settings.shared.crossfadeEnabled || mode != RepeatMode.OFF || (isFiniteQueue && !canAutoLoadMore)) to overlapping
            }.distinctUntilChanged()
                .collect { (disallowed, overlapping) ->
                    if (disallowed) {
                        if (!overlapping) revokePromotedSuggestion()
                    } else {
                        preResolveJob?.cancel()
                        preResolveKey = null
                    }
                }
        }
        @OptIn(ExperimentalCoroutinesApi::class)
        scope.launch {
            hasPromotedSuggestion
                .flatMapLatest { active ->
                    if (!active) {
                        emptyFlow()
                    } else {
                        combine(player.playbackInstance, player.currentPosition, player.duration) { instance, position, duration ->
                            Triple(instance?.first, position, duration)
                        }
                    }
                }.collect { (instance, position, duration) ->
                    val promoted = promotedSuggestion ?: return@collect
                    // Replaying an earlier entry or seeking back leaves the preparation window.
                    // The extra lead allows small duration corrections before demoting the suggestion.
                    if (instance != null &&
                        (
                            instance != promoted.playbackInstanceId ||
                                (
                                    !player.airPlayRoute && duration > 0L &&
                                        duration - position > suggestionPrepareLeadMs() + SUGGESTION_PREPARE_LEAD_MS
                                )
                        ) &&
                        pendingPlayback.value == null && !player.isCrossfadeReportingActive.value
                    ) {
                        revokePromotedSuggestion()
                        preResolveJob?.cancel()
                        preResolveKey = null
                    }
                }
        }
        scope.launch {
            combine(player.currentMediaItemIndex, pendingPlayback) { _, pending -> pending?.queueSnapshot ?: player.queueSnapshot() }
                .collect { queue ->
                    val promoted = promotedSuggestion ?: return@collect
                    if (queue.undoIdentity === promoted.queueIdentity &&
                        queue.displayedEntryKeys?.getOrNull(queue.currentIndex) == promoted.entryKey
                    ) {
                        promotedSuggestion = null
                    }
                }
        }
        scope.launch {
            repeatMode.collect { mode ->
                val index = player.currentMediaItemIndex.value
                val lastIndex = player.songQueue.value.lastIndex
                if (mode == RepeatMode.ONE || (mode == RepeatMode.OFF && index == lastIndex)) {
                    preResolveJob?.cancel()
                    preResolveKey = null
                    player.cancelCrossfadeTransition()
                }
            }
        }
        scope.launch {
            combine(
                presentationState,
                positionFlow.map { it > 3_000L }.distinctUntilChanged(),
                guestLockedFlow,
                snapshotFlow { Settings.shared.autoLoadMore to Settings.shared.disableLoadMoreWhenRepeatAll },
            ) { _, _, _, _ ->
                (!guestLocked && canSkipNext) to (!guestLocked && canSkipPrevious)
            }.distinctUntilChanged().collect { (next, previous) ->
                player.updateRemoteSkipAvailability(next, previous)
            }
        }
        scope.launch {
            player.transitionRequests.collect { song ->
                scrobbleManager.onPlaybackInstanceStart(song)
                savePlaybackState()
            }
        }
        scope.launch {
            player.nextTrackRequests.collect {
                if (interceptDeviceCommand(
                        DcPlaybackCommand(DcPlaybackAction.NEXT, startPlaying = localSongChangeStartsPlayback()),
                    )
                ) {
                    return@collect
                }
                if (!guestLocked && !(pendingPlayback.value == null && canApplyListenTogetherPlayback && player.finishCrossfadeForSkip())) {
                    skipToNextFromListenTogether(explicitStart = true)
                }
            }
        }
        scope.launch {
            player.previousTrackRequests.collect {
                if (!interceptDeviceCommand(DcPlaybackCommand(DcPlaybackAction.PREVIOUS, startPlaying = localSongChangeStartsPlayback())) &&
                    !guestLocked
                ) {
                    skipToPreviousFromListenTogether(explicitStart = true)
                }
            }
        }
        scope.launch {
            player.seekRequests.collect { (position, relative) ->
                val base = if (relative) currentPositionMs() else 0L
                seekTo(base + position.coerceIn(-base, Long.MAX_VALUE - base))
            }
        }
        scope.launch {
            player.onEOF.collect { endedPlaybackInstanceId ->
                if (!player.consumePendingEof(endedPlaybackInstanceId)) return@collect
                savePlaybackState()
                if (guestLocked || !deviceAudioOutputEnabled) return@collect
                if (sleepTimerController.isStopAfterCurrentSong) {
                    if (deviceConnectRemote?.isActive == true) {
                        interceptDeviceCommand(DcPlaybackCommand(DcPlaybackAction.PAUSE))
                    }
                    sleepTimerController.onEndOfMediaItem()
                    return@collect
                }
                if (deviceConnectRemote?.isActive == true) {
                    deviceConnectRemote?.playbackEnded()
                    return@collect
                }
                if (pendingPlayback.value != null) return@collect
                if (repeatMode.value == RepeatMode.ONE) {
                    activeSong?.let { requestPlayback(it, activeQueue, activeIndex, startPlaying = true) }
                } else {
                    if (activeIndex == activeQueue.lastIndex && repeatMode.value != RepeatMode.ALL && canAutoLoadMore &&
                        suggestedTracks.value.isEmpty()
                    ) {
                        val generation = requestGeneration
                        val song = player.currentSong.value
                        val index = player.currentMediaItemIndex.value

                        fun completionIsCurrent(): Boolean =
                            generation == requestGeneration && pendingPlayback.value == null && player.playbackInstance.value == null &&
                                player.currentSong.value == song && player.currentMediaItemIndex.value == index

                        radioJob?.join()
                        if (!completionIsCurrent()) return@collect
                        if (suggestedTracks.value.isEmpty() && canAutoLoadMore) {
                            currentRadioSeedId?.let { seedId ->
                                if (radioContinuation != null) {
                                    continueRadioIfNeeded(seedId)
                                } else {
                                    bootstrapRecommendations(seedId, currentRadioPlaylistId, currentRadioParams)
                                }
                                radioJob?.join()
                            }
                        }
                        if (!completionIsCurrent()) return@collect
                    }
                    skipToNextFromListenTogether(startPlaying = true)
                }
            }
        }
        scope.launch {
            combine(
                player.currentMediaItemIndex,
                player.songQueue,
                repeatMode,
                snapshotFlow { Settings.shared.autoLoadMore to Settings.shared.disableLoadMoreWhenRepeatAll },
            ) { idx, q, _, _ -> idx to q }.collect { (idx, q) ->
                if (!deviceAudioOutputEnabled || deviceRecommendationsLocked) return@collect
                if (deferredRadioBootstrap && canAutoLoadMore && radioJob?.isActive != true) {
                    currentRadioSeedId?.let { seedId ->
                        bootstrapRecommendations(seedId, currentRadioPlaylistId, currentRadioParams)
                    }
                }
                if (q.isNotEmpty() && idx >= q.size - 3) {
                    currentRadioSeedId?.let { seedId ->
                        continueRadioIfNeeded(seedId)
                    }
                }
            }
        }
        scope.launch {
            player.sabrPreparationFailures.collect { failure ->
                val song = player.currentSong.value ?: return@collect
                if (song.id != failure.resource.videoId || pendingPlayback.value != null) return@collect
                audioRecovery.select(song.id)
                val retry = audioRecovery.retry(failure)
                val generation = requestGeneration
                val instance = player.playbackInstance.value?.first
                val current = player.currentPlaybackResource.value
                val reloadJob = audioQualityReloadJob
                val isCurrent = {
                    requestGeneration == generation && player.currentSong.value?.id == song.id &&
                        player.playbackInstance.value?.first == instance && player.currentPlaybackResource.value === current &&
                        pendingPlayback.value == null
                }
                reportAudioCaptureFailure(failure)
                if (!retry || !isCurrent() || audioQualityReloadJob !== reloadJob) return@collect
                audioQualityReloadJob?.cancel()
                audioQualityReloadJob =
                    scope.launch {
                        try {
                            val fresh =
                                resolveAudioResource(
                                    song,
                                    skipCachedAudio = true,
                                    refresh = PlaybackRecoveryPolicy.requiresFreshUrl(failure.category),
                                )
                            player.replacePlaybackResourceInBackground(song, fresh, isCurrent)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            Logger.w("IosPlaybackController", "SABR preparation recovery failed")
                        }
                    }
            }
        }
        scope.launch {
            player.currentPosition.collect { position ->
                if (player.isPlaying.value) failureSkipBudget.observeProgress(requestGeneration, position)
            }
        }
        scope.launch {
            player.loadError.collect { error ->
                if (error == null) return@collect
                yield()
                if (player.loadError.value == null) return@collect
                val failure = player.audioCaptureFailure
                val pending = pendingPlayback.value
                if (pending?.isLoading == true) return@collect
                val song = pending?.song ?: player.currentSong.value
                if (failure != null && song != null && song.id == failure.resource.videoId &&
                    player.currentPlaybackResource.value === failure.resource && audioRecovery.also { it.select(song.id) }.retry(failure)
                ) {
                    requestPlayback(
                        song,
                        pending?.queue ?: player.songQueue.value,
                        pending?.index ?: player.currentMediaItemIndex.value,
                        pending?.startPositionMs ?: player.currentPositionMs(),
                        startPlaying = pending?.startPlaying ?: failure.startPlaying,
                    )
                } else {
                    handleTerminalPlaybackFailure(pending?.startPlaying ?: player.failedPlaybackWanted)
                }
            }
        }
    }

    private fun skipsFailedSongs(wantsPlayback: Boolean): Boolean =
        shouldSkipAfterPlaybackFailure(
            Settings.shared.autoSkipNextOnError,
            wantsPlayback,
            PlaybackNetworkStateStore.current.connected,
            repeatMode.value == RepeatMode.ONE,
            sleepTimerController.isStopAfterCurrentSong,
        )

    private fun handleTerminalPlaybackFailure(wantedPlayback: Boolean) {
        val advance =
            !guestLocked && skipsFailedSongs(wantedPlayback) && failureSkipBudget.tryAdvance(requestGeneration, explicitPlaybackGeneration)
        val generation = requestGeneration
        player.pause()
        pendingPlayback.value = pendingPlayback.value?.copy(isLoading = false, startPlaying = false)
        playbackError.value = PlaybackError.STREAM_UNAVAILABLE
        if (advance) {
            scope.launch {
                if (generation == requestGeneration) skipToNextFromListenTogether(startPlaying = true)
            }
        }
    }

    suspend fun resolveAndPlayVideo(videoId: String): Boolean {
        if (guestLocked) return false
        val generation = requestGeneration
        val song = repository().getSongMetadata(videoId)
        currentCoroutineContext().ensureActive()
        if (generation != requestGeneration) throw CancellationException()
        if (song == null) return false
        play(song)
        return true
    }

    private fun localSongChangeStartsPlayback(): Boolean =
        shouldPlayAfterSongChange(
            keepPaused = Settings.shared.keepPausedOnSongChange,
            hasCurrentSong = activeSong != null,
            playbackRequested =
                controllerPlayback.value?.playing ?: pendingPlayback.value?.startPlaying
                    ?: if (castOwnsPlayback) castManager.state.value.isPlaying else player.wantsPlayback,
        )

    override fun play(
        song: SongItem,
        queue: List<SongItem>,
        songsOnly: Boolean,
    ) {
        val songs = queue.ifEmpty { listOf(song) }
        val index = songs.indexOfFirst { it === song }.takeIf { it >= 0 } ?: songs.indexOf(song).coerceAtLeast(0)
        play(song, if (song.startsRadio) queue else songs, songsOnly, index)
    }

    // Podcast episodes and local files have no YouTube radio, so they stay a finite single-item queue.
    private val SongItem.startsRadio: Boolean get() = !isPodcast && !isLocal && !id.startsWith("local_")

    private fun play(
        song: SongItem,
        queue: List<SongItem>,
        songsOnly: Boolean,
        index: Int,
        shuffle: Boolean = false,
        title: String? = null,
    ) {
        if (guestLocked) return
        val songs = queue.ifEmpty { listOf(song) }
        if (songs.none { !it.isUnavailable }) return
        val shuffleNewQueue = shuffle || retainQueueShuffle()
        if (interceptDeviceCommand(
                DcPlaybackCommand(
                    DcPlaybackAction.REPLACE_QUEUE,
                    songs = songs,
                    index = index,
                    title = title,
                    finite = queue.isNotEmpty(),
                    songsOnly = songsOnly,
                    enabled = shuffleNewQueue,
                    preserveHistory = false,
                    startPlaying = localSongChangeStartsPlayback(),
                ),
            )
        ) {
            return
        }
        explicitDeviceRadio = false
        deviceRecommendationsLocked = false
        clearRadioState()
        recommendationsSongsOnly = songsOnly
        isFiniteQueue = queue.isNotEmpty()
        val selectedSong =
            requestPlayback(
                song,
                songs,
                index,
                startPlaying = localSongChangeStartsPlayback(),
                explicitStart = true,
                preserveShuffle = false,
                shuffle = shuffleNewQueue,
            ) ?: return
        if (queue.size <= 1 && selectedSong.startsRadio) bootstrapRecommendations(selectedSong.id)
    }

    private fun retainQueueShuffle(): Boolean =
        Settings.shared.persistentShuffleAcrossQueues && (controllerPlayback.value?.queue?.isShuffled ?: isShuffled.value)

    override fun playQueue(
        songs: List<SongItem>,
        startIndex: Int,
        queueTitle: String?,
    ) {
        if (guestLocked) return
        if (songs.none { !it.isUnavailable }) return
        val adjustedIndex = startIndex.coerceIn(0, songs.lastIndex.coerceAtLeast(0))
        val seed = songs.getOrNull(adjustedIndex) ?: return
        if (interceptDeviceCommand(
                DcPlaybackCommand(
                    DcPlaybackAction.REPLACE_QUEUE,
                    songs = songs,
                    index = adjustedIndex,
                    title = queueTitle,
                    finite = true,
                    enabled = retainQueueShuffle(),
                    preserveHistory = false,
                    startPlaying = localSongChangeStartsPlayback(),
                ),
            )
        ) {
            return
        }
        play(seed, songs, songsOnly = false, index = adjustedIndex, title = queueTitle)
        this.queueTitle.value = queueTitle
        if (songs.size > 1) activeSong?.let { bootstrapRecommendations(it.id) }
    }

    override fun shuffleQueue(
        songs: List<SongItem>,
        queueTitle: String?,
        songsOnly: Boolean,
    ) {
        val playable = songs.filterNot { it.isUnavailable }
        val index = playable.randomShuffleStartIndex(activeSong?.id) ?: return
        if (guestLocked) return
        if (interceptDeviceCommand(
                DcPlaybackCommand(
                    DcPlaybackAction.REPLACE_QUEUE,
                    songs = playable,
                    index = index,
                    title = queueTitle,
                    enabled = true,
                    finite = true,
                    songsOnly = songsOnly,
                    preserveHistory = false,
                    startPlaying = localSongChangeStartsPlayback(),
                ),
            )
        ) {
            return
        }
        play(playable[index], playable, songsOnly, index, shuffle = true, title = queueTitle)
        this.queueTitle.value = queueTitle
        if (playable.size > 1) activeSong?.let { bootstrapRecommendations(it.id) }
    }

    override val wantsPlayback: Boolean get() = pendingPlayback.value?.startPlaying ?: player.wantsPlayback

    override fun togglePlayPause() {
        if (guestLocked) return
        if (castOwnsPlayback) {
            val pending = pendingPlayback.value
            if (pending != null) {
                pendingPlayback.value = pending.copy(startPlaying = !pending.startPlaying)
            } else {
                scope.launch { if (castManager.state.value.isPlaying) castManager.pause() else castManager.play() }
            }
            return
        }
        val playing = controllerPlayback.value?.playing ?: pendingPlayback.value?.startPlaying ?: player.isPlaying.value
        if (interceptDeviceCommand(DcPlaybackCommand(if (playing) DcPlaybackAction.PAUSE else DcPlaybackAction.PLAY))) return
        if (pendingPlayback.value?.isLoading == true) return
        val snapshot = presentationState.value
        if (snapshot.error == null && player.isPlaying.value) {
            player.pause()
        } else if (snapshot.error == null && player.currentPlaybackResource.value != null && player.loadError.value == null) {
            player.resume()
        } else {
            val current = activeSong ?: snapshot.currentSong
            current?.let {
                requestPlayback(
                    it,
                    activeQueue,
                    activeIndex.coerceAtLeast(0),
                    currentPositionMs(),
                    explicitStart = true,
                )
            }
        }
    }

    override fun toggleVideoMode() = setVideoMode(!isVideoModeActive.value)

    internal fun musicVideoSurfacePlayer(
        url: String,
        headers: Map<String, String>,
    ): IosMusicVideoSurfacePlayer {
        if (videoSurfaceUrl != url || videoSurfaceHeaders != headers) {
            releaseMusicVideoSurfacePlayer()
            videoSurfaceUrl = url
            videoSurfaceHeaders = headers.toMap()
            videoSurfacePlayer = IosMusicVideoSurfacePlayer(url, headers)
        }
        return checkNotNull(videoSurfacePlayer)
    }

    override fun setVideoMode(wantVideo: Boolean) {
        if (castOwnsPlayback || controllerPlayback.value != null || !deviceAudioOutputEnabled) return
        videoModeRequestId++
        val requestId = videoModeRequestId
        videoModeJob?.cancel()
        val pendingSong = pendingPlayback.value?.song
        if (pendingSong != null) {
            deferredVideoModeSongId =
                pendingSong.id.takeIf { wantVideo && Settings.shared.musicVideoPlaybackEnabled && !guestLocked }
            clearVideoMode()
            return
        }
        if (!wantVideo || !Settings.shared.musicVideoPlaybackEnabled || guestLocked) {
            deferredVideoModeSongId = null
            clearVideoMode()
            return
        }
        val song = player.currentSong.value
        if (song == null || song.isLocal || song.isUploaded || song.id.startsWith("local_") ||
            (!song.isVideoSong && !song.isPodcast && !song.canSwitchToMusicVideo)
        ) {
            deferredVideoModeSongId = null
            clearVideoMode()
            return
        }
        deferredVideoModeSongId = null
        videoModeSongId = song.id
        isVideoResolving.value = true
        videoModeJob =
            scope.launch {
                try {
                    val resolvedVideo =
                        if (song.isVideoSong || song.isPodcast) {
                            MusicVideoResult.Found(song.id)
                        } else {
                            withContext(videoPlaybackDispatcher) { musicVideoResolver.resolveMusicVideo(song) }
                        } as? MusicVideoResult.Found ?: return@launch
                    if (resolvedVideo.videoId != song.id && resolvedVideo.positionMap == null) return@launch
                    val videoSong =
                        if (resolvedVideo.videoId == song.id) {
                            song
                        } else {
                            resolvedVideo.targetSong
                                ?: withContext(videoPlaybackDispatcher) {
                                    videoSongLookup?.invoke(resolvedVideo.videoId)
                                        ?: repository().getSongMetadata(resolvedVideo.videoId)
                                }
                        } ?: return@launch
                    val hints =
                        videoSong.toContentHints(wantVideo = true).withIosAudioCapabilities(
                            allowHls = true,
                            allowSabr = false,
                            allowBoundedRange = false,
                        )
                    val refreshFailedResource = videoSong.id in failedVideoResourceIds
                    val resource =
                        withContext(videoPlaybackDispatcher) {
                            if (refreshFailedResource) {
                                resolver.refresh(videoSong.id, hints, playbackAudioQuality(), videoSong)
                            } else {
                                resolver.resolve(videoSong.id, hints, playbackAudioQuality(), videoSong)
                            }
                        }
                    if (requestId != videoModeRequestId || player.currentSong.value?.id != song.id) return@launch
                    if (!resource.hasDirectVideo || resource.musicVideoId != null) {
                        failedVideoResourceIds += videoSong.id
                        return@launch
                    }
                    videoPositionMap.value = resolvedVideo.positionMap
                    videoPlaybackResource.value = resource
                    failedVideoResourceIds -= videoSong.id
                    isVideoModeActive.value = true
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Logger.w("IosPlaybackController", "Video resolution failed id=${song.id} type=${error::class.simpleName}")
                } finally {
                    if (requestId == videoModeRequestId) isVideoResolving.value = false
                }
            }
    }

    private fun clearVideoMode() {
        isVideoResolving.value = false
        isVideoModeActive.value = false
        videoPlaybackResource.value = null
        videoPositionMap.value = null
        videoModeSongId = null
        releaseMusicVideoSurfacePlayer()
    }

    internal fun releaseMusicVideoSurfacePlayer() {
        videoSurfacePlayer?.close()
        videoSurfacePlayer = null
        videoSurfaceUrl = null
        videoSurfaceHeaders = null
    }

    override fun reportVideoPlaybackFailure() {
        videoPlaybackResource.value?.videoId?.let(failedVideoResourceIds::add)
        videoModeRequestId++
        videoModeJob?.cancel()
        clearVideoMode()
    }

    override fun seekTo(positionMs: Long) {
        if (guestLocked) return
        if (interceptDeviceCommand(DcPlaybackCommand(DcPlaybackAction.SEEK, positionMs = positionMs.coerceAtLeast(0L)))) return
        seekFromListenTogether(positionMs)
        listenTogether?.sendSeek(currentPositionMs())
    }

    internal fun seekToAutomatic(positionMs: Long) {
        if (guestLocked) return
        seekFromListenTogether(positionMs, publishCommand = false)
        listenTogether?.sendSeek(player.currentPositionMs())
    }

    internal fun seekFromListenTogether(
        positionMs: Long,
        publishCommand: Boolean = true,
    ) {
        if (!canApplyListenTogetherPlayback) return
        if (castOwnsPlayback) {
            val duration = presentationState.value.durationMs
            val target = positionMs.coerceIn(0L, duration.takeIf { it > 0L } ?: Long.MAX_VALUE)
            val pending = pendingPlayback.value
            if (pending != null) {
                pendingPlayback.value = pending.copy(startPositionMs = target, resumePositionPending = false)
            } else {
                scope.launch {
                    castManager.seekTo(target)
                    savePlaybackState()
                }
            }
            return
        }
        val pending = pendingPlayback.value
        val duration = if (pending != null) pending.song.duration?.times(1000L) else player.duration.value
        val target = positionMs.coerceIn(0L, duration?.takeIf { it > 0L } ?: Long.MAX_VALUE)
        if (pending != null) {
            pendingPlayback.value = pending.copy(startPositionMs = target)
        } else {
            player.seekTo(target, publishCommand = publishCommand)
        }
        savePlaybackState()
    }

    override fun skipToNext() {
        if (guestLocked) return
        if (interceptDeviceCommand(DcPlaybackCommand(DcPlaybackAction.NEXT, startPlaying = localSongChangeStartsPlayback()))) return
        if (!castOwnsPlayback && pendingPlayback.value == null && canApplyListenTogetherPlayback && player.finishCrossfadeForSkip()) return
        skipToNextFromListenTogether(startPlaying = localSongChangeStartsPlayback(), explicitStart = true)
    }

    internal fun skipToNextFromListenTogether(
        startPlaying: Boolean =
            pendingPlayback.value?.startPlaying
                ?: if (castOwnsPlayback) castManager.state.value.isPlaying else player.isPlaying.value,
        explicitStart: Boolean = false,
    ) {
        if (!canApplyListenTogetherPlayback) return
        val queue = activeQueue
        val index = activeIndex + 1
        val nextSong =
            queue.getOrNull(index)
                ?: if (repeatMode.value == RepeatMode.ALL) queue.firstOrNull() else null
        val nextIndex = if (index <= queue.lastIndex) index else 0
        if (nextSong != null) {
            requestPlayback(nextSong, queue, nextIndex, startPlaying = startPlaying, explicitStart = explicitStart)
        } else if (!isFiniteQueue || canAutoLoadMore) {
            suggestedTracks.value.firstOrNull()?.let { playSuggestedTrack(it, startPlaying, explicitStart) }
        }
    }

    override fun skipToPrevious() {
        if (guestLocked) return
        if (interceptDeviceCommand(DcPlaybackCommand(DcPlaybackAction.PREVIOUS, startPlaying = localSongChangeStartsPlayback()))) return
        if ((currentPositionMs()) > 3000L) {
            seekTo(0L)
        } else {
            skipToPreviousFromListenTogether(startPlaying = localSongChangeStartsPlayback(), explicitStart = true)
        }
    }

    internal fun skipToPreviousFromListenTogether(
        startPlaying: Boolean =
            pendingPlayback.value?.startPlaying
                ?: if (castOwnsPlayback) castManager.state.value.isPlaying else player.isPlaying.value,
        explicitStart: Boolean = false,
    ) {
        if (!canApplyListenTogetherPlayback) return
        if ((currentPositionMs()) > 3000L) {
            seekFromListenTogether(0L)
            return
        }
        val queue = activeQueue
        val index = activeIndex - 1
        val prevSong =
            queue.getOrNull(index)
                ?: if (repeatMode.value == RepeatMode.ALL) queue.lastOrNull() else null
        val prevIndex = if (index >= 0) index else queue.lastIndex
        prevSong?.let {
            requestPlayback(
                it,
                queue,
                prevIndex,
                startPlaying = startPlaying,
                explicitStart = explicitStart,
                backward = prevIndex != activeIndex,
            )
        }
    }

    override fun setPlaybackSpeed(speed: Float) {
        if (inListenTogether || castOwnsPlayback) return
        val normalized = normalizePlaybackTempo(speed) ?: return
        val linkedPitch = normalized.takeIf { Settings.shared.varispeed }
        if (interceptDeviceCommand(DcPlaybackCommand(DcPlaybackAction.SPEED, speed = normalized))) {
            if (linkedPitch != null) interceptDeviceCommand(DcPlaybackCommand(DcPlaybackAction.PITCH, pitch = linkedPitch))
            return
        }
        Settings.shared.playbackSpeed = normalized
        player.setPlaybackSpeed(normalized)
        if (Settings.shared.varispeed) setPlaybackPitch(normalized)
    }

    override fun setPlaybackVolume(volume: Float) {
        if (!volume.isFinite() || guestLocked) return
        val normalized = volume.coerceIn(0f, 1f)
        if (castOwnsPlayback) {
            scope.launch { castManager.setVolume(normalized) }
            return
        }
        if (interceptDeviceCommand(DcPlaybackCommand(DcPlaybackAction.VOLUME, volume = normalized))) return
        player.setVolume((normalized * 100).roundToInt())
    }

    override fun setPlaybackPitch(pitch: Float) {
        if (castOwnsPlayback) return
        val normalized = normalizePlaybackTempo(pitch) ?: return
        if (interceptDeviceCommand(DcPlaybackCommand(DcPlaybackAction.PITCH, pitch = normalized))) return
        Settings.shared.playbackPitch = normalized
        player.setPlaybackPitch(normalized)
    }

    override fun startRadio(song: SongItem) {
        if (guestLocked) return
        val title = runBlocking { getString(Res.string.song_mix_title, song.title) }
        if (interceptDeviceCommand(
                DcPlaybackCommand(
                    DcPlaybackAction.REPLACE_QUEUE,
                    songs = listOf(song),
                    index = 0,
                    title = title,
                    finite = false,
                    explicitRadioQueue = true,
                    preserveCurrentTrack = true,
                    startPlaying = localSongChangeStartsPlayback(),
                ),
            )
        ) {
            return
        }
        deviceRecommendationsLocked = false
        val current = player.currentSong.value
        val localResourceMissing = !castOwnsPlayback && player.currentPlaybackResource.value == null
        if (pendingPlayback.value != null || current?.id != song.id || localResourceMissing || player.loadError.value != null) {
            play(song, emptyList())
            setQueueSource(title, explicitRadio = true)
            return
        }
        preResolveJob?.cancel()
        preResolveKey = null
        player.cancelCrossfadeTransition()
        clearRadioState()
        setQueueSource(title, explicitRadio = true)
        recommendationsSongsOnly = false
        editQueue { syncQueue(listOf(current), 0, Settings.shared.persistentShuffleAcrossQueues, Settings.shared.useLegacyShuffle) }
        bootstrapRecommendations(song.id)
    }

    override fun selectQueueChip(chipId: String) {
        if (guestLocked || controllerPlayback.value != null) return
        val chip = queueChips.value.firstOrNull { it.id == chipId } ?: return
        if (chip.isSelected) return
        val seedId = currentRadioSeedId ?: presentationState.value.currentSong?.id ?: return
        bootstrapRecommendations(
            seedSongId = seedId,
            playlistId = chip.playlistId,
            params = chip.params,
            selectedChipId = chip.id,
        )
    }

    private fun <T> editQueue(edit: MusicQueue.() -> T): T {
        val pending = pendingPlayback.value
        val result =
            if (pending == null) {
                player.editQueue(edit).also { isShuffled.value = player.isShuffleEnabled }
            } else {
                val queue = MusicQueue().apply { restore(pending.queueSnapshot) }
                queue.edit().also {
                    pendingPlayback.value = pending.copy(queueSnapshot = queue.snapshot())
                    isShuffled.value = queue.isShuffled
                }
            }
        savePlaybackState()
        return result
    }

    override fun playNext(songs: List<SongItem>) {
        if (guestLocked) return
        if (interceptDeviceCommand(
                DcPlaybackCommand(
                    DcPlaybackAction.PLAY_NEXT,
                    songs = songs,
                    preventDuplicates = Settings.shared.preventDuplicateTracksInQueue,
                ),
            )
        ) {
            return
        }
        enqueueSelected(songs, playNext = true, preventDuplicates = Settings.shared.preventDuplicateTracksInQueue)
        selectIdleQueue()
    }

    override fun addToQueue(songs: List<SongItem>) {
        if (guestLocked) return
        if (interceptDeviceCommand(
                DcPlaybackCommand(
                    DcPlaybackAction.ADD,
                    songs = songs,
                    preventDuplicates = Settings.shared.preventDuplicateTracksInQueue,
                    addBeforeUpcoming = Settings.shared.addToQueueBeforeUpcoming,
                ),
            )
        ) {
            return
        }
        // Over AirPlay a suggestion can wait in the queue for most of the song; an added song still plays before it.
        if (player.duration.value - player.currentPosition.value > suggestionPrepareLeadMs()) revokePromotedSuggestion()
        enqueueSelected(songs, playNext = false, preventDuplicates = Settings.shared.preventDuplicateTracksInQueue)
        selectIdleQueue()
    }

    private fun selectIdleQueue() {
        if (pendingPlayback.value != null || player.currentSong.value != null) return
        val queue = player.songQueue.value
        val first = queue.firstOrNull() ?: return
        requestPlayback(first, queue, 0, startPlaying = false)
    }

    internal fun addToQueueFromListenTogether(song: SongItem) {
        if (canApplyListenTogetherPlayback) enqueueSelected(listOf(song), playNext = false, preventDuplicates = false)
    }

    private fun enqueueSelected(
        songs: List<SongItem>,
        playNext: Boolean,
        preventDuplicates: Boolean,
    ) = editQueue {
        enqueueSongs(
            this,
            songs.map(SongItem::asManuallyAddedQueueItem),
            playNext,
            preventDuplicates,
            beforeUpcoming = Settings.shared.addToQueueBeforeUpcoming,
        )
    }

    internal fun setQueueTitleFromListenTogether(title: String?) {
        if (!canApplyListenTogetherPlayback) return
        queueTitle.value = title
        savePlaybackState()
    }

    internal fun replaceUpcomingFromListenTogether(songs: List<SongItem>) {
        if (canApplyListenTogetherPlayback) editQueue { replaceUpcomingQueue(songs) }
    }

    internal fun setPlayingFromListenTogether(playing: Boolean) {
        if (playing) timerExpiredPlaybackGeneration = 0L
        val pending = pendingPlayback.value
        if (pending != null) {
            if (canApplyListenTogetherPlayback) pendingPlayback.value = pending.copy(startPlaying = playing)
        } else if (playing && canApplyListenTogetherPlayback && playbackError.value == null && player.loadError.value == null) {
            player.resume()
        } else {
            player.pause()
        }
    }

    internal suspend fun playQueueFromListenTogether(
        songs: List<SongItem>,
        startIndex: Int,
        title: String?,
        shouldCommit: () -> Boolean,
    ): String? {
        deviceConnectRemote?.stopAndAwait(clearPeers = false)
        val song = songs.getOrNull(startIndex) ?: return null
        val selected =
            requestPlayback(
                song,
                songs,
                startIndex,
                startPositionMs = 0L,
                startPlaying = false,
                preserveShuffle = false,
                shouldCommit = shouldCommit,
            ) ?: return null
        val job = resolveJob
        job?.invokeOnCompletion { error ->
            if (error == null && resolveJob === job) {
                if (pendingPlayback.value != null) {
                    discardPendingPlayback()
                } else if (shouldCommit()) {
                    clearRadioState()
                    isFiniteQueue = true
                    setQueueSource(title, explicitRadio = false)
                    savePlaybackState()
                }
            }
        }
        try {
            job?.join()
        } catch (error: CancellationException) {
            if (resolveJob === job && pendingPlayback.value != null) {
                ++requestGeneration
                job?.cancel()
                if (player.loadError.value == null) playbackError.value = null
                discardPendingPlayback()
            }
            throw error
        }
        return selected.id
    }

    private fun discardPendingPlayback() {
        deferredVideoModeSongId = null
        pendingPlayback.value = null
        isShuffled.value = player.isShuffleEnabled
        player.cancelQueueTransition()
        player.pause()
        savePlaybackState()
    }

    private fun suggestionPrepareLeadMs(): Long = (Settings.shared.crossfadeDuration * 1000f).toLong() + SUGGESTION_PREPARE_LEAD_MS

    private fun revokePromotedSuggestion(restoreToSuggestions: Boolean = true) {
        val promoted = promotedSuggestion ?: return
        if (!restoreToSuggestions) promoted.restoreToSuggestions = false
        val pending = pendingPlayback.value
        val queue = pending?.queueSnapshot ?: player.queueSnapshot()
        val index = queue.displayedEntryKeys?.indexOf(promoted.entryKey) ?: -1
        // Keep ownership while a fade can still be canceled back to the outgoing track.
        if (pending == null && queue.undoIdentity === promoted.queueIdentity &&
            index == queue.currentIndex + 1 && player.isCrossfadeReportingActive.value
        ) {
            return
        }
        promotedSuggestion = null
        if (guestLocked) return
        // A replaced queue, a consumed entry or the selected item is not an unused promotion.
        if (queue.undoIdentity !== promoted.queueIdentity || index <= queue.currentIndex ||
            queue.displayedItems.getOrNull(index)?.id != promoted.song.id
        ) {
            return
        }
        // The player discards preparation whose queue entry disappears; other entries keep theirs.
        editQueue { removeAt(setOf(index)) }
        if (promoted.restoreToSuggestions) {
            suggestedTracks.value = listOf(promoted.song) + suggestedTracks.value.filterNot { it.id == promoted.song.id }
        }
    }

    override fun playQueueIndex(
        index: Int,
        backward: Boolean,
    ) {
        if (guestLocked) return
        if (interceptDeviceCommand(
                DcPlaybackCommand(
                    DcPlaybackAction.SELECT,
                    index = index,
                    startPlaying = localSongChangeStartsPlayback(),
                    preservePlaying = backward && Settings.shared.keepPausedOnSongChange,
                ),
                requireActiveSession = backward,
            )
        ) {
            return
        }
        val queue = activeQueue
        queue.getOrNull(index)?.let {
            requestPlayback(
                it,
                queue,
                index,
                startPlaying = localSongChangeStartsPlayback(),
                explicitStart = true,
                backward = backward,
            )
        }
    }

    override fun playSuggestedTrack(song: SongItem) {
        reserveExplicitPlaybackGeneration()
        playSuggestedTrack(song, startPlaying = localSongChangeStartsPlayback(), explicitStart = true)
    }

    private fun playSuggestedTrack(
        song: SongItem,
        startPlaying: Boolean,
        explicitStart: Boolean,
    ) {
        if (guestLocked || controllerPlayback.value != null) return
        if (suggestedTracks.value.none { it.id == song.id }) return
        // A suggestion that was queued ahead of its fade would stay behind the chosen one without being played.
        revokePromotedSuggestion()
        val queue = activeQueue
        suggestedTracks.value = suggestedTracks.value.filterNot { it.id == song.id }
        requestPlayback(song, queue + song, queue.size, startPlaying = startPlaying, explicitStart = explicitStart)
    }

    // Device Connect applies CLEAR asynchronously and can reject it, so a swipe there snaps back rather than hide live playback.
    private val canDismissLocally: Boolean
        get() = !guestLocked && deviceConnectRemote?.isActive != true && controllerPlayback.value == null

    override fun prepareDismissal(): (() -> Boolean)? {
        if (!canDismissLocally) return null
        val expectedGeneration = requestGeneration
        val expectedSongId = activeSong?.id ?: return null
        return {
            val current = canDismissLocally && requestGeneration == expectedGeneration && activeSong?.id == expectedSongId
            if (current) stop()
            current
        }
    }

    private fun stop() {
        reserveExplicitPlaybackGeneration()
        if (castOwnsPlayback) scope.launch { castManager.stop() }
        flushPodcastProgress()
        cancelDeviceLocalPlayback(clearSelection = true)
        clearRadioState()
        player.editQueue { restore(MusicQueueSnapshot()) }
        backwardDestination = null
        Settings.shared.pendingContinuePlayback = false
        savePlaybackState()
    }

    override fun removeQueueItem(index: Int) {
        removeQueueItems(setOf(index))
    }

    private var deviceQueueUndo: QueueUndo? = null

    override fun removeQueueItems(indices: Set<Int>): QueueRemoval? {
        if (guestLocked) return null
        val remote = deviceConnectRemote
        if (remote?.isActive == true) {
            val sessionId = remote.state.value.sessionId ?: return null
            val revision = remote.queueRevision ?: return null
            val before = connectedQueue()
            val valid = indices.filterTo(mutableSetOf()) { it in before.displayedItems.indices && it != before.currentIndex }
            if (valid.isEmpty()) return null
            val queue = MusicQueue().apply { restore(before) }
            val removal = queue.removeAt(valid) ?: return null
            if (interceptDeviceCommand(
                    DcPlaybackCommand(DcPlaybackAction.REMOVE, indices = valid, expectedTrackRevision = remote.trackRevision),
                    expectedQueue = before,
                )
            ) {
                val batch =
                    deviceQueueUndo?.takeIf {
                        it.sessionId == sessionId && it.queueRevision == revision && sameDcQueue(it.after, before)
                    } ?: QueueUndo(emptyList(), before, before, sessionId, revision)
                deviceQueueUndo =
                    batch.copy(removals = batch.removals + removal, after = queue.snapshot(), queueRevision = revision + 1L)
                return removal
            }
        }
        deviceQueueUndo = null
        return editQueue { removeAt(indices - currentIndex.value) }
    }

    override fun pendingQueueRemovals(): List<QueueRemoval>? = deviceQueueUndo?.removals

    override fun discardQueueUndo(removals: List<QueueRemoval>) {
        if (deviceQueueUndo?.removals?.any { pending -> removals.any { it === pending } } == true) deviceQueueUndo = null
    }

    override fun restoreQueueItems(removals: List<QueueRemoval>) {
        if (guestLocked) return
        val undo = deviceQueueUndo
        if (undo != null) {
            deviceQueueUndo = null
            val remote = deviceConnectRemote ?: return
            if (removals.size != undo.removals.size || removals.zip(undo.removals).any { (left, right) -> left !== right } ||
                remote.state.value.sessionId != undo.sessionId
            ) {
                remote.reportError(DcSyncError.STALE_QUEUE)
                return
            }
            val _ =
                remote.intercept(
                    DcPlaybackCommand(
                        DcPlaybackAction.RESTORE_QUEUE,
                        queue = undo.before,
                        indices = undo.originalRemovalIndices(),
                        preserveCurrentTrack = true,
                    ),
                    expectedQueueRevision = undo.queueRevision,
                    expectedSessionId = undo.sessionId,
                    expectedQueue = undo.after,
                )
            return
        }
        if (deviceConnectRemote?.isActive == true) return
        editQueue { restore(removals) }
    }

    override fun moveQueueItem(
        from: Int,
        to: Int,
    ) {
        if (!guestLocked && !interceptDeviceCommand(DcPlaybackCommand(DcPlaybackAction.MOVE, index = from, toIndex = to))) {
            editQueue { move(from, to) }
        }
    }

    override fun reorderQueue(order: List<Int>): Boolean {
        if (guestLocked) return false
        if (interceptDeviceCommand(DcPlaybackCommand(DcPlaybackAction.REORDER, order = order))) return true
        editQueue { reorder(order) }
        return true
    }

    override fun toggleShuffle() {
        if (!guestLocked &&
            !interceptDeviceCommand(DcPlaybackCommand(DcPlaybackAction.SHUFFLE, enabled = !presentationState.value.isShuffled))
        ) {
            editQueue { toggleShuffle(legacyShuffle = Settings.shared.useLegacyShuffle) }
        }
    }

    override fun toggleRepeat() {
        if (guestLocked) return
        val newMode =
            when (presentationState.value.repeatMode) {
                RepeatMode.OFF -> RepeatMode.ALL
                RepeatMode.ALL -> RepeatMode.ONE
                RepeatMode.ONE -> RepeatMode.OFF
            }
        if (interceptDeviceCommand(DcPlaybackCommand(DcPlaybackAction.REPEAT, repeatMode = DcRepeatMode.valueOf(newMode.name)))) return
        repeatMode.value = newMode
    }

    override fun startSleepTimer(
        durationMs: Long,
        fadeOut: Boolean,
        finishCurrentSong: Boolean,
    ) {
        if (guestLocked || controllerPlayback.value != null) return
        sleepTimerController.setFadeOutAvailable(!castOwnsPlayback)
        sleepTimerController.start(durationMs, fadeOut, finishCurrentSong)
    }

    private fun startAutomaticSleepTimerIfDue() {
        pendingPlayback.value = pendingPlayback.value?.copy(notifyPlaybackStart = false)
        if (guestLocked ||
            controllerPlayback.value != null ||
            castOwnsPlayback ||
            deviceConnectRemote?.isFollowing == true
        ) {
            return
        }
        val settings = Settings.shared
        val start =
            automaticSleepTimerStart(
                enabled = settings.automaticSleepTimerEnabled,
                timerActive = sleepTimerController.state.value.isActive,
                schedule = settings.automaticSleepTimerSchedule,
                defaults = settings.sleepTimerDefaults,
            ) ?: return
        sleepTimerController.setFadeOutAvailable(!castOwnsPlayback)
        sleepTimerController.start(
            start.durationMs,
            start.fadeOut,
            start.finishCurrentSong,
            automatic = true,
        )
    }

    override fun stopSleepTimerAfterCurrentSong(fadeOut: Boolean) {
        if (guestLocked || controllerPlayback.value != null) return
        sleepTimerController.setFadeOutAvailable(!castOwnsPlayback)
        sleepTimerController.stopAfterCurrentSong(fadeOut)
    }

    override fun stopSleepTimerAtEndOfPlaylist(fadeOut: Boolean) {
        if (guestLocked || controllerPlayback.value != null) return
        sleepTimerController.setFadeOutAvailable(!castOwnsPlayback)
        sleepTimerController.stopAtEndOfPlaylist(fadeOut)
    }

    override fun cancelSleepTimer() {
        sleepTimerController.cancel()
    }

    // Discord shows a radio queue's title, so another queue's title must never be seen next to the radio flag.
    private fun setQueueSource(
        title: String?,
        explicitRadio: Boolean,
    ) {
        queueTitle.value = null
        explicitDeviceRadio = explicitRadio
        queueTitle.value = title
    }

    private fun clearRadioState() {
        radioJob?.cancel()
        radioJob = null
        currentRadioSeedId = null
        currentRadioPlaylistId = null
        currentRadioParams = null
        isFiniteQueue = false
        radioContinuation = null
        deferredRadioBootstrap = false
        queueTitle.value = null
        queueChips.value = emptyList()
        suggestedTracks.value = emptyList()
        isQueueLoading.value = false
    }

    private fun bootstrapRecommendations(
        seedSongId: String,
        playlistId: String? = null,
        params: String? = null,
        selectedChipId: String? = null,
    ) {
        radioJob?.cancel()
        preResolveJob?.cancel()
        preResolveKey = null
        revokePromotedSuggestion(restoreToSuggestions = false)
        // Classic starts with the video id alone; explicit chip choices keep their playlist.
        val requestClassic = Settings.shared.classicRecommendations
        val explicitFeed = selectedChipId != null || params != null || (playlistId != null && playlistId != "RDAMVM$seedSongId")
        radioExplicitFeed = explicitFeed
        val requestPlaylistId = playlistId ?: if (requestClassic) null else "RDAMVM$seedSongId"
        if (selectedChipId == null) {
            currentRadioSeedId = seedSongId
            currentRadioPlaylistId = requestPlaylistId
            currentRadioParams = params
            radioContinuation = null
            suggestedTracks.value = emptyList()
            deferredRadioBootstrap = isFiniteQueue && !canAutoLoadMore
            if (deferredRadioBootstrap) {
                isQueueLoading.value = false
                return
            }
        }
        radioJob =
            scope.async {
                isQueueLoading.value = true
                try {
                    val page =
                        loadRadioRecommendations(
                            if (requestPlaylistId == null && !explicitFeed) {
                                repository().startRadioQueue(seedSongId, classic = requestClassic)
                            } else {
                                repository().startRadioQueue(
                                    videoId = seedSongId,
                                    playlistId = requestPlaylistId,
                                    params = params,
                                )
                            },
                            seedSongId,
                            isBootstrap = true,
                            requestClassic = requestClassic,
                            finiteQueue = selectedChipId == null && isFiniteQueue,
                        ) ?: return@async null
                    currentRadioSeedId = seedSongId
                    currentRadioPlaylistId = requestPlaylistId
                    currentRadioParams = params
                    if (selectedChipId != null) isFiniteQueue = false
                    deferredRadioBootstrap = false
                    revokePromotedSuggestion(restoreToSuggestions = false)
                    suggestedTracks.value = page.songs
                    recommendationHistory.remember(page.songs)
                    radioContinuation = page.continuation
                    radioContinuationClassic = requestClassic
                    val chips =
                        if (selectedChipId != null) {
                            page.chips.selectRadioQueueChip(selectedChipId)
                        } else {
                            page.chips
                        }
                    queueChips.value = chips
                    savePlaybackState()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logIosPlaybackError("Failed to load radio recommendations", e)
                    Logger.w("IosPlaybackController", "Failed to load radio recommendations type=${e::class.simpleName}")
                    return@async e
                } finally {
                    if (currentCoroutineContext().isActive) isQueueLoading.value = false
                }
                null
            }
    }

    private fun continueRadioIfNeeded(seedSongId: String) {
        if (!canAutoLoadMore) return
        // Continuations belong to the recommendations mode that fetched them; a
        // mode change starts a fresh radio instead of reusing the old feed.
        if (!radioExplicitFeed && radioContinuationClassic != Settings.shared.classicRecommendations) {
            radioContinuation = null
            bootstrapRecommendations(seedSongId)
            return
        }
        val continuation = radioContinuation ?: return
        if (radioJob?.isActive == true) return
        val requestClassic = Settings.shared.classicRecommendations
        radioJob =
            scope.async {
                isQueueLoading.value = true
                try {
                    val page =
                        loadRadioRecommendations(
                            repository().continueRadioQueue(continuation),
                            seedSongId,
                            isBootstrap = false,
                            requestClassic = requestClassic,
                        )
                            ?: return@async null
                    suggestedTracks.value += page.songs
                    recommendationHistory.remember(page.songs)
                    radioContinuation = page.continuation
                    radioContinuationClassic = requestClassic
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logIosPlaybackError("Failed to continue radio queue", e)
                    Logger.w("IosPlaybackController", "Failed to continue radio queue type=${e::class.simpleName}")
                    return@async e
                } finally {
                    if (currentCoroutineContext().isActive) isQueueLoading.value = false
                }
                null
            }
    }

    private suspend fun loadRadioRecommendations(
        firstPage: RadioQueuePage,
        seedSongId: String,
        isBootstrap: Boolean,
        finiteQueue: Boolean = isFiniteQueue,
        requestClassic: Boolean,
    ): RadioQueuePage? =
        recommendationHistory.select(
            firstPage = firstPage,
            classic = requestClassic,
            isCurrent = {
                val allowed =
                    (radioExplicitFeed || requestClassic == Settings.shared.classicRecommendations) &&
                        (canAutoLoadMore || (isBootstrap && !finiteQueue))
                if (!allowed && isBootstrap) deferredRadioBootstrap = true
                allowed
            },
            filter = { songs ->
                val retainedSuggestions = if (isBootstrap) emptyList() else suggestedTracks.value
                val excludedIds =
                    (player.songQueue.value + activeQueue + retainedSuggestions).mapTo(mutableSetOf()) { it.id } +
                        setOfNotNull(seedSongId, player.currentSong.value?.id, pendingPlayback.value?.song?.id)
                buildRadioQueueRecommendations(
                    songs,
                    excludedIds,
                    QUEUE_SOURCE_AUTO_MIX,
                    { false },
                    songsOnly = recommendationsSongsOnly,
                )
            },
            loadMore = { repository().continueRadioQueue(it) },
        )

    private fun newListeningSession(
        instanceId: Long,
        song: SongItem,
        playing: Boolean = false,
    ): ListeningSession {
        val origin = timeSource.markNow()
        val clock = ListeningHistoryClock { origin.elapsedNow().inWholeMilliseconds }
        clock.update(playing, Settings.shared.pauseListenHistory)
        return ListeningSession(instanceId, song, clock)
    }

    internal fun updateListeningHistoryPrivacy(paused: Boolean) {
        listeningSession?.clock?.setHistoryPaused(paused)
        crossfadeOutgoingListeningSession?.clock?.setHistoryPaused(paused)
    }

    internal fun updateListeningPlayback(
        instance: Pair<Long, SongItem>?,
        playing: Boolean,
    ) {
        if (!externalReportingEnabled.value) return
        val current = listeningSession
        val record = if (instance?.first != current?.instanceId) takeListeningRecord(current) else null
        if (instance?.first != current?.instanceId) {
            listeningSession = instance?.let { newListeningSession(it.first, it.second) }
        } else if (instance != null) {
            current?.song = instance.second
        }
        listeningSession?.clock?.update(playing, Settings.shared.pauseListenHistory)
        record?.let(::recordListeningPlay)
    }

    internal fun handlePlaybackOverlapEvent(event: IosPlaybackOverlapEvent) {
        when (event) {
            is IosPlaybackOverlapEvent.Started -> {
                updateListeningPlayback(event.outgoing, playing = true)
                crossfadeOutgoingListeningSession = listeningSession
                listeningSession = newListeningSession(event.incoming.first, event.incoming.second, playing = true)
                if (scrobbleManager.session()?.songId != event.outgoing.second.id) {
                    scrobbleManager.onPlayerStateChanged(isPlaying = true, song = event.outgoing.second)
                }
                crossfadeScrobbleSnapshot =
                    CrossfadeScrobbleSnapshot(
                        song = event.outgoing.second,
                        session = scrobbleManager.pauseAndGetSession(),
                        startedAt = timeSource.markNow(),
                    )
                scrobbleManager.onPlaybackInstanceStart(event.incoming.second)
            }

            is IosPlaybackOverlapEvent.Finished -> {
                takeListeningRecord(crossfadeOutgoingListeningSession)?.let(::recordListeningPlay)
                crossfadeOutgoingListeningSession = null
                crossfadeScrobbleSnapshot?.let { snapshot ->
                    snapshot.session?.let { session ->
                        val overlapMs =
                            snapshot.startedAt
                                .elapsedNow()
                                .inWholeMilliseconds
                                .coerceAtLeast(0L)
                        scrobbleManager.scrobbleSessionIfThresholdReached(
                            snapshot.song,
                            session.copy(accumulatedPlayedMs = session.accumulatedPlayedMs + overlapMs),
                        )
                    }
                }
                crossfadeScrobbleSnapshot = null
            }

            is IosPlaybackOverlapEvent.Cancelled -> {
                takeListeningRecord(listeningSession)?.let(::recordListeningPlay)
                listeningSession =
                    crossfadeOutgoingListeningSession?.apply {
                        instanceId = event.resumed.first
                        song = event.resumed.second
                    }
                if (!player.isPlaying.value) listeningSession?.let(::accumulatePlayTime)
                crossfadeOutgoingListeningSession = null
                crossfadeScrobbleSnapshot?.let { snapshot ->
                    val overlapMs =
                        snapshot.startedAt
                            .elapsedNow()
                            .inWholeMilliseconds
                            .coerceAtLeast(0L)
                    val session = snapshot.session
                    if (session != null) {
                        scrobbleManager.resumePlaybackSession(
                            snapshot.song,
                            session.copy(accumulatedPlayedMs = session.accumulatedPlayedMs + overlapMs),
                            playing = player.isPlaying.value,
                        )
                    } else {
                        scrobbleManager.onPlayerStateChanged(isPlaying = player.isPlaying.value, song = event.resumed.second)
                    }
                }
                crossfadeScrobbleSnapshot = null
            }
        }
    }

    private fun accumulatePlayTime(session: ListeningSession) {
        session.clock.update(playing = false, historyPaused = Settings.shared.pauseListenHistory)
    }

    private fun takeListeningRecord(session: ListeningSession?): Pair<SongItem, Long>? {
        session ?: return null
        accumulatePlayTime(session)
        return (session.song to session.clock.elapsedMs()).also { session.clock.reset() }
    }

    private fun recordListeningPlay(record: Pair<SongItem, Long>) {
        scope.launch { recordQualifiedPlay(record) }
    }

    private suspend fun recordQualifiedPlay(record: Pair<SongItem, Long>?) {
        val (song, playTimeMs) = record ?: return
        if (!isQualifiedLocalPlay(playTimeMs, Settings.shared.historyDuration, Settings.shared.pauseListenHistory)) return
        try {
            val playedAt = Clock.System.now()
            val utcOffsetMinutes = localUtcOffsetMinutes(playedAt.toEpochMilliseconds())
            database.withDatabaseTransaction {
                val dao = database.dao()
                dao.upsertHistorySong(song)
                dao.incrementTotalPlayTime(song.id, playTimeMs)
                dao.insert(
                    Event(
                        songId = song.id,
                        timestamp = playedAt.toLocalDateTime(TimeZone.UTC),
                        playTime = playTimeMs,
                        source = "LOCAL",
                        utcOffsetMinutes = utcOffsetMinutes,
                        playlistId = song.queuePlaylist?.id,
                    ),
                )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logIosPlaybackError("Failed to record local play for ${song.id}", error)
            Logger.w("IosPlaybackController", "Failed to record local play id=${song.id}")
        }
        if (Settings.shared.useLocalHomeRecommendations) recordRelatedSongs(song.id)
    }

    private suspend fun recordRelatedSongs(songId: String) {
        try {
            database.recordRelatedSongs(songId) { repository().startRadio(it) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logIosPlaybackError("Failed to record related songs for $songId", error)
            Logger.w("IosPlaybackController", "Failed to record related songs id=$songId")
        }
    }

    private fun requestPlayback(
        requestedSong: SongItem,
        queue: List<SongItem>,
        index: Int,
        startPositionMs: Long? = null,
        startPlaying: Boolean = true,
        explicitStart: Boolean = false,
        preserveShuffle: Boolean = true,
        shuffle: Boolean = false,
        backward: Boolean = false,
        deviceQueue: MusicQueueSnapshot? = null,
        shouldCommit: () -> Boolean = { true },
    ): SongItem? {
        if (!shouldCommit() || !deviceAudioOutputEnabled) return null
        val pendingQueue =
            MusicQueue().apply {
                restore(pendingPlayback.value?.queueSnapshot ?: player.queueSnapshot())
                val songs = queue.ifEmpty { listOf(requestedSong) }
                if (deviceQueue != null) {
                    restore(deviceQueue)
                } else if (shuffle) {
                    setQueue(songs, index)
                    toggleShuffle(preserveHistory = false, legacyShuffle = Settings.shared.useLegacyShuffle)
                } else if (preserveShuffle) {
                    syncQueue(songs, index, Settings.shared.persistentShuffleAcrossQueues, Settings.shared.useLegacyShuffle)
                } else {
                    setQueue(songs, index)
                }
            }
        val song = pendingQueue.currentItem() ?: return null
        if (castOwnsPlayback && !inListenTogether) {
            val device = castManager.state.value.device ?: return null
            requestCastPlayback(device, pendingQueue.snapshot(), startPositionMs, startPlaying, backward)
            return song
        }

        audioRecovery.select(song.id)
        if (song.id != player.currentSong.value?.id && deferredVideoModeSongId != song.id) {
            deferredVideoModeSongId = null
            videoModeRequestId++
            videoModeJob?.cancel()
            clearVideoMode()
        }
        Settings.shared.pendingContinuePlayback = false
        queuedContinuePlayback?.cancel()
        queuedContinuePlayback = null
        resolveJob?.cancel()
        audioQualityReloadJob?.cancel()
        preResolveJob?.cancel()
        preResolveKey = null
        val generation = ++requestGeneration
        val timerExpired = restorePendingCastAutomaticTimer()
        if (timerExpired) timerExpiredPlaybackGeneration = generation
        val effectiveStartPlaying = if (timerExpired) false else startPlaying
        val initialPosition = startPositionMs ?: 0L
        val podcastWrite = flushPodcastProgress()
        val previousSong = player.currentSong.value
        val failedResource = player.currentPlaybackResource.value.takeIf { player.loadError.value != null }
        val failedCaptureResource = player.audioCaptureFailure?.resource
        val refreshFailedUrl =
            failedResource?.videoId == song.id && failedResource === failedCaptureResource &&
                player.audioCaptureFailure?.category?.let(PlaybackRecoveryPolicy::requiresFreshUrl) == true
        val existingPending = pendingPlayback.value
        val shouldNotifyPlaybackStart =
            effectiveStartPlaying &&
                (
                    existingPending?.notifyPlaybackStart == true ||
                        (
                            explicitStart &&
                                !player.wantsPlayback &&
                                !player.isPlaying.value &&
                                existingPending?.startPlaying != true &&
                                controllerPlayback.value?.playing != true
                        )
                )
        player.suspendForQueueTransition(song.id)
        val snapshot = pendingQueue.snapshot()
        backwardDestination = if (backward) snapshot.displayedEntryKeys?.getOrNull(snapshot.currentIndex) else null
        pendingPlayback.value =
            PendingPlayback(
                generation,
                song,
                snapshot,
                initialPosition,
                startPlaying = effectiveStartPlaying,
                notifyPlaybackStart = shouldNotifyPlaybackStart,
            )
        isShuffled.value = pendingQueue.isShuffled
        playbackError.value = null
        resolveJob =
            scope.launch {
                var bgTaskId: UIBackgroundTaskIdentifier = UIBackgroundTaskInvalid
                try {
                    bgTaskId =
                        UIApplication.sharedApplication.beginBackgroundTaskWithName("MetrolistPlaybackResolution") {
                            if (bgTaskId != UIBackgroundTaskInvalid) {
                                UIApplication.sharedApplication.endBackgroundTask(bgTaskId)
                                bgTaskId = UIBackgroundTaskInvalid
                            }
                        }
                    if (castOwnsPlayback && inListenTogether) castManager.disconnect()
                    podcastWrite?.join()
                    val resumePosition = PodcastLibrary.resumePosition(database, song, startPositionMs ?: 0L.takeIf { guestLocked })
                    currentCoroutineContext().ensureActive()
                    if (generation != requestGeneration || !shouldCommit() || !deviceAudioOutputEnabled) return@launch
                    pendingPlayback.value =
                        pendingPlayback.value?.let { pending ->
                            if (pending.startPositionMs == initialPosition) {
                                pending.copy(startPositionMs = resumePosition)
                            } else {
                                pending
                            }
                        }
                    val failedCachedVideoId = failedResource?.takeIf { it.clientName == "local" }?.videoId
                    if (failedCachedVideoId != null) {
                        try {
                            audioStorage?.invalidateCachedAudio(failedCachedVideoId, requireNotNull(failedResource).url)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            logIosPlaybackError("Cached audio invalidation failed for ${song.id}", error)
                            Logger.w(
                                "IosPlaybackController",
                                "Cached audio invalidation failed id=${song.id} type=${error::class.simpleName}",
                            )
                        }
                    } else {
                        failedResource
                            ?.takeUnless {
                                it === failedCaptureResource && player.audioCaptureFailure?.shouldExcludeProfile != true
                            }?.let { failed ->
                                val captureFailure = player.audioCaptureFailure?.takeIf { it.resource === failed }
                                if (captureFailure != null) {
                                    reportAudioCaptureFailure(captureFailure)
                                } else {
                                    resolver.reportPlaybackFailure(
                                        videoId = failed.videoId,
                                        clientName = failed.clientName,
                                        responseCode = null,
                                        profileId = failed.profileId,
                                        hints =
                                            (previousSong?.toContentHints(wantVideo = false) ?: ContentHints())
                                                .withIosAudioCapabilities(allowHls = !failed.isDirectFile && !failed.isSabr),
                                        category = PlaybackFailureCategory.UNKNOWN,
                                    )
                                }
                            }
                    }
                    var resource = resolveAudioResource(song, skipCachedAudio = failedCachedVideoId == song.id, refresh = refreshFailedUrl)
                    currentCoroutineContext().ensureActive()
                    if (generation != requestGeneration || !shouldCommit() || !deviceAudioOutputEnabled) return@launch
                    if (song.isPodcast && song.duration == null && pendingPlayback.value?.startPositionMs == resumePosition &&
                        startPositionMs == null && !guestLocked
                    ) {
                        val position =
                            PodcastLibrary.resumePosition(
                                database,
                                song,
                                durationMs =
                                    resource.durationSeconds?.times(1000L) ?: 0L,
                            )
                        currentCoroutineContext().ensureActive()
                        if (generation != requestGeneration || !shouldCommit() || !deviceAudioOutputEnabled) return@launch
                        pendingPlayback.value = pendingPlayback.value?.copy(startPositionMs = position)
                    }
                    var pending = pendingPlayback.value?.takeIf { it.generation == generation } ?: return@launch
                    player.play(
                        song,
                        resource,
                        startPlaying = pending.startPlaying,
                        startPositionMs = pending.startPositionMs,
                        notifyPlaybackStart = pending.notifyPlaybackStart,
                    )
                    while (player.loadError.value != null) {
                        val failure = player.audioCaptureFailure?.takeIf { it.resource === resource } ?: break
                        if (!audioRecovery.retry(failure)) break
                        if (failure.shouldExcludeProfile) reportAudioCaptureFailure(failure)
                        resource =
                            resolveAudioResource(
                                song,
                                skipCachedAudio = true,
                                refresh = PlaybackRecoveryPolicy.requiresFreshUrl(failure.category),
                            )
                        currentCoroutineContext().ensureActive()
                        if (generation != requestGeneration || !shouldCommit() || !deviceAudioOutputEnabled) return@launch
                        pending = pendingPlayback.value?.takeIf { it.generation == generation } ?: return@launch
                        player.play(
                            song,
                            resource,
                            startPlaying = pending.startPlaying,
                            startPositionMs = pending.startPositionMs,
                            notifyPlaybackStart = pending.notifyPlaybackStart,
                        )
                    }
                    check(player.loadError.value == null) { "iOS player rejected playback resource" }
                    player.editQueue { restore(pending.queueSnapshot) }
                    pendingPlayback.value = null
                    if (deferredVideoModeSongId == song.id) {
                        deferredVideoModeSongId = null
                        setVideoMode(true)
                    }
                    if (previousSong?.id == song.id) scrobbleManager.onPlaybackInstanceStart(song)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (generation != requestGeneration || !shouldCommit() || !deviceAudioOutputEnabled) return@launch
                    if (deferredVideoModeSongId == song.id) deferredVideoModeSongId = null
                    logIosPlaybackError("Playback resolution failed for ${song.id}", error)
                    handleTerminalPlaybackFailure(pendingPlayback.value?.startPlaying == true)
                    previousSong?.let { previous ->
                        val currentQueue = player.songQueue.value
                        val previousIndex =
                            currentQueue.indexOfFirst { it === previous }.takeIf { it >= 0 }
                                ?: currentQueue.indexOf(previous)
                        if (previousIndex >= 0) player.syncQueue(currentQueue, previousIndex)
                    }
                    Logger.w("IosPlaybackController", "Playback resolution failed id=${song.id} type=${error::class.simpleName}")
                } finally {
                    if (bgTaskId != UIBackgroundTaskInvalid) {
                        UIApplication.sharedApplication.endBackgroundTask(bgTaskId)
                        bgTaskId = UIBackgroundTaskInvalid
                    }
                }
            }
        return song
    }

    private suspend fun cachePlaybackAudio(
        song: SongItem,
        resource: PlaybackResource,
    ) {
        if (!resource.url.startsWith("https://", ignoreCase = true)) return
        try {
            val storage = audioStorage ?: return
            storage.cacheSong(song, resource)
            if (Settings.shared.skipSilence) {
                storage.getCachedPlaybackResource(song, allowOpusRemux = iosOpusRemuxSupported)?.let {
                    player.analyzeSilenceFromCache(song, it)
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logIosPlaybackError("Audio cache failed for ${song.id}", error)
            Logger.w("IosPlaybackController", "Audio cache failed id=${song.id} type=${error::class.simpleName}")
        }
    }

    private suspend fun reportAudioCaptureFailure(failure: IosAudioCaptureFailure) {
        if (!failure.shouldExcludeProfile) return
        if (audioRecovery.reloadPlayerConfig) {
            resolver.refreshPlayerConfigAfterStreamRejection()
            return
        }
        val resource = failure.resource
        val song = player.songQueue.value.firstOrNull { it.id == resource.videoId }
        resolver.reportPlaybackFailure(
            resource.videoId,
            resource.clientName,
            failure.cause?.findPlaybackHttpStatusCode(),
            resource.profileId,
            hints = (song?.toContentHints(wantVideo = false) ?: ContentHints()).withIosAudioCapabilities(),
            category = failure.category,
        )
    }

    override val addManualCastDevice: ((String) -> Unit)?
        get() = if (supportsCasting) castManager::addManualDevice else null

    override fun startCastDiscovery() = castManager.startDiscovery()

    override fun stopCastDiscovery() = castManager.stopDiscovery()

    override fun castTo(device: CastDevice) {
        if (guestLocked || deviceConnectRemote?.isActive == true || !Settings.shared.castEnabled || !supportsCasting) return
        if (inListenTogether) {
            castManager.showError(CastError.LISTEN_TOGETHER_ACTIVE)
            return
        }
        val queue = pendingPlayback.value?.queueSnapshot ?: player.queueSnapshot()
        if (queue.displayedItems.getOrNull(queue.currentIndex) == null) {
            castManager.showError(CastError.NO_MEDIA)
            return
        }
        val position = currentPositionMs().takeUnless { pendingPlayback.value?.resumePositionPending == true }
        val playing = pendingPlayback.value?.startPlaying ?: presentationState.value.isPlaying
        // Reserve ownership before any resolver suspension, so route recovery cannot resume local output.
        castManager.reserve(device)
        videoModeRequestId++
        videoModeJob?.cancel()
        clearVideoMode()
        requestCastPlayback(device, queue, position, playing)
    }

    private fun requestCastPlayback(
        device: CastDevice,
        queue: MusicQueueSnapshot,
        positionMs: Long?,
        autoplay: Boolean,
        backward: Boolean = false,
    ) {
        val song = queue.displayedItems.getOrNull(queue.currentIndex) ?: return
        val progress = flushPodcastProgress()
        val storedResource = player.currentPlaybackResource.value?.takeIf { it.videoId == song.id }
        val reservation = castManager.reserve(device)
        val automaticTimerSnapshot =
            pendingCastAutomaticTimer
                ?: sleepTimerController.state.value.takeIf { sleepTimerController.isAutomatic }
        if (pendingCastAutomaticTimer == null && automaticTimerSnapshot != null) {
            pendingCastAutomaticTimerDeadline = sleepTimerController.activeDeadlineRealtimeMs
            sleepTimerController.cancel()
            pendingCastAutomaticTimer = automaticTimerSnapshot
            pendingCastAutomaticTimerRevision = sleepTimerController.revision
        }
        Settings.shared.pendingContinuePlayback = false
        queuedContinuePlayback?.cancel()
        queuedContinuePlayback = null
        resolveJob?.cancel()
        audioQualityReloadJob?.cancel()
        preResolveJob?.cancel()
        preResolveKey = null
        player.cancelCrossfadeTransition()
        if (player.currentPlaybackResource.value != null) player.stop()
        val generation = ++requestGeneration
        backwardDestination = if (backward) queue.displayedEntryKeys?.getOrNull(queue.currentIndex) else null
        pendingPlayback.value =
            PendingPlayback(generation, song, queue, positionMs ?: 0L, startPlaying = autoplay, resumePositionPending = positionMs == null)
        playbackError.value = null
        isShuffled.value = queue.isShuffled
        resolveJob =
            scope.launch {
                var resource: PlaybackResource? = null
                var delivered = false
                try {
                    progress?.join()
                    resource = resolveIosCastResource(song, device.protocol, resolver, audioStorage, storedResource)
                    currentCoroutineContext().ensureActive()
                    if (generation != requestGeneration || !castOwnsPlayback) return@launch
                    if (resource == null) {
                        castManager.showError(CastError.UNSUPPORTED_STREAM)
                        castManager.disconnect()
                        return@launch
                    }
                    val requested = pendingPlayback.value?.takeIf { it.generation == generation } ?: return@launch
                    val resumePosition =
                        PodcastLibrary.resumePosition(
                            database,
                            song,
                            requested.startPositionMs.takeUnless { requested.resumePositionPending },
                            durationMs = song.duration?.times(1_000L) ?: resource.durationSeconds?.times(1_000L) ?: 0L,
                        )
                    currentCoroutineContext().ensureActive()
                    if (generation != requestGeneration || !castOwnsPlayback) return@launch
                    val pending =
                        pendingPlayback.value?.takeIf { it.generation == generation }?.let {
                            if (it.resumePositionPending) it.copy(startPositionMs = resumePosition, resumePositionPending = false) else it
                        } ?: return@launch
                    pendingPlayback.value = pending
                    val entry =
                        MusicQueue()
                            .apply { restore(pending.queueSnapshot) }
                            .state.value
                            .let { it.entries.getOrNull(it.currentIndex) }
                    val media = CastMedia(song, song.thumbnail, resource, song.duration?.times(1_000L) ?: 0L, entry)
                    if (!castManager.load(device, media, pending.startPositionMs, pending.startPlaying, reservation)) return@launch
                    delivered = true
                    pendingCastAutomaticTimer = null
                    pendingCastAutomaticTimerDeadline = null
                    if (generation != requestGeneration) return@launch
                    val latest = pendingPlayback.value?.takeIf { it.generation == generation } ?: return@launch
                    if (player.currentPlaybackResource.value != null) player.stop()
                    player.restoreQueue(latest.queueSnapshot)
                    pendingPlayback.value = null
                    player.updateCastPlayback(castManager.state.value)
                    if (latest.startPositionMs != pending.startPositionMs) castManager.seekTo(latest.startPositionMs)
                    if (latest.startPlaying != pending.startPlaying) {
                        if (latest.startPlaying) castManager.play() else castManager.pause()
                    }
                    updatePodcastProgress()
                    savePlaybackState()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (generation == requestGeneration) {
                        castManager.disconnect()
                        castManager.showError(CastError.PLAYBACK_FAILED)
                        logIosPlaybackError("Cast playback resolution failed", error)
                    }
                } finally {
                    if (!delivered) resource?.takeUnless(castManager::ownsResource)?.discardIosCastFile()
                    if (generation == requestGeneration &&
                        !delivered
                    ) {
                        pendingPlayback.value = pendingPlayback.value?.copy(isLoading = false, startPlaying = false)
                        restorePendingCastAutomaticTimer()
                    }
                }
            }
    }

    private fun restorePendingCastAutomaticTimer(): Boolean {
        val snapshot = pendingCastAutomaticTimer
        val deadline = pendingCastAutomaticTimerDeadline
        pendingCastAutomaticTimer = null
        pendingCastAutomaticTimerDeadline = null
        if (snapshot != null && sleepTimerController.revision == pendingCastAutomaticTimerRevision) {
            sleepTimerController.setFadeOutAvailable(!castOwnsPlayback)
            if (snapshot.stopAfterCurrentSong) {
                sleepTimerController.stopAfterCurrentSong(snapshot.fadeOut, automatic = true)
            } else {
                val remaining =
                    deadline?.let { sleepTimerController.remainingUntilRealtimeMs(it) }
                        ?: (snapshot.remainingMs ?: snapshot.totalDurationMs)
                if (remaining != null && remaining > 0L) {
                    sleepTimerController.start(remaining, snapshot.fadeOut, snapshot.finishCurrentSong, automatic = true)
                } else if (remaining != null && remaining == 0L) {
                    if (snapshot.finishCurrentSong) {
                        sleepTimerController.stopAfterCurrentSong(snapshot.fadeOut, automatic = true)
                    } else {
                        return true
                    }
                }
            }
        }
        return false
    }

    internal suspend fun stopCastForRemotePlayback() {
        if (!castOwnsPlayback) return
        val disconnectTarget = castManager.captureDisconnectTarget()
        val progress = flushPodcastProgress()
        val pending = pendingPlayback.value
        val generation = ++requestGeneration
        resolveJob?.cancel()
        progress?.join()
        castManager.disconnect(expectedTarget = disconnectTarget)
        if (generation != requestGeneration) return
        pending?.queueSnapshot?.let(player::restoreQueue)
        pendingPlayback.value = null
        player.updateCastPlayback(castManager.state.value)
    }

    override fun disconnectCast() {
        if (!castOwnsPlayback) return
        val disconnectTarget = castManager.captureDisconnectTarget()
        val progress = flushPodcastProgress()
        val queue = pendingPlayback.value?.queueSnapshot ?: player.queueSnapshot()
        val song = queue.displayedItems.getOrNull(queue.currentIndex)
        val position = currentPositionMs().takeUnless { pendingPlayback.value?.resumePositionPending == true }
        val autoplay = pendingPlayback.value?.startPlaying ?: castManager.state.value.isPlaying
        val generation = ++requestGeneration
        resolveJob?.cancel()
        resolveJob =
            scope.launch {
                progress?.join()
                castManager.disconnect(expectedTarget = disconnectTarget)
                if (generation != requestGeneration || song == null) return@launch
                player.restoreQueue(queue)
                pendingPlayback.value = null
                player.updateCastPlayback(castManager.state.value)
                val timerExpired = restorePendingCastAutomaticTimer()
                requestPlayback(song, queue.displayedItems, queue.currentIndex, position, if (timerExpired) false else autoplay)
            }
    }

    private suspend fun resolveAudioResource(
        song: SongItem,
        skipCachedAudio: Boolean = false,
        refresh: Boolean = false,
    ): PlaybackResource {
        val excludedProfiles = audioRecovery.excludedProfiles(song.id)
        if (!skipCachedAudio && !refresh && excludedProfiles.isEmpty()) {
            try {
                audioStorage?.getCachedPlaybackResource(song, allowOpusRemux = iosOpusRemuxSupported)?.let { return it }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                logIosPlaybackError("Cached audio lookup failed for ${song.id}", error)
                Logger.w("IosPlaybackController", "Cached audio lookup failed id=${song.id} type=${error::class.simpleName}")
            }
        }
        val quality = playbackAudioQuality()
        return resolveIosAudioResource(
            quality,
            refresh = refresh,
            forceAac = audioRecovery.forceAac(song.id),
            allowOpusRemux = iosOpusRemuxSupported,
        ) { requestedQuality, isRefresh, allowHls ->
            val hints =
                song.toContentHints(wantVideo = false).withIosAudioCapabilities(allowHls)
            if (excludedProfiles.isEmpty() && !isRefresh) {
                resolver.resolve(song.id, hints, requestedQuality, song)
            } else {
                resolver.resolveRemote(
                    song.id,
                    if (excludedProfiles.isEmpty()) hints else hints.copy(playbackClientOverrideId = null),
                    requestedQuality,
                    song,
                    refresh = true,
                    excludedProfiles = excludedProfiles,
                )
            }
        }
    }

    private fun updateCastPodcastProgress(cast: CastState): Boolean {
        if (!deviceAudioOutputEnabled || !externalReportingEnabled.value) return false
        val receiverSong = cast.queueEntry?.song ?: return false
        if (cast.mediaVideoId != receiverSong.id || cast.mediaGeneration <= 0L) return false
        podcastProgress.update(
            receiverSong,
            cast.positionMs,
            cast.durationMs,
            cast.status != CastConnectionStatus.DISCONNECTED && cast.isPlaying && !cast.isBuffering,
        )
        return true
    }

    private fun updatePodcastProgress() {
        if (!deviceAudioOutputEnabled || !externalReportingEnabled.value) return
        val cast = castManager.state.value
        if (cast.status != CastConnectionStatus.DISCONNECTED && updateCastPodcastProgress(cast)) return
        if (pendingPlayback.value != null || player.playbackInstance.value == null) return
        podcastProgress.update(player.currentSong.value, player.currentPositionMs(), player.duration.value, player.isPlaying.value)
    }

    private fun flushPodcastProgress(): Job? {
        updatePodcastProgress()
        return podcastProgress.flush()
    }

    private fun savePlaybackState(): CompletableDeferred<Unit> {
        if (controllerPlaybackProvisional) return CompletableDeferred(Unit)
        flushPodcastProgress()
        if (!Settings.shared.persistentQueue) {
            return submitCheckpoint(null)
        }
        val pending = pendingPlayback.value
        val remote = controllerPlayback.value
        val queue = queueForPersistence(remote?.queue ?: pending?.queueSnapshot ?: player.queueSnapshot())
        if (queue.displayedItems.isEmpty()) {
            return submitCheckpoint(null)
        }
        val state =
            QueuePlaybackState(
                queue =
                    queue.copy(
                        currentIndex = queue.currentIndex.coerceIn(queue.displayedItems.indices),
                        recommendationsSongsOnly = remote?.queue?.recommendationsSongsOnly ?: recommendationsSongsOnly,
                    ),
                positionMs = currentPositionMs(),
                repeatMode = remote?.let { RepeatMode.valueOf(it.repeatMode.name) } ?: repeatMode.value,
                queueTitle = if (remote != null) remote.title else queueTitle.value,
                explicitRadioQueue = remote?.explicitRadioQueue ?: explicitDeviceRadio,
                radioSeedSongId = currentRadioSeedId.takeIf { remote == null },
                radioPlaylistId = currentRadioPlaylistId.takeIf { remote == null },
                radioParams = currentRadioParams.takeIf { remote == null },
                radioQueueFinite = remote?.finite ?: isFiniteQueue,
                wasPlaying =
                    if (remote !=
                        null
                    ) {
                        false
                    } else {
                        pending?.startPlaying
                            ?: if (castOwnsPlayback) {
                                castManager.state.value.isPlaying
                            } else {
                                player.isPlaying.value ||
                                    Settings.shared.pendingContinuePlayback
                            }
                    },
            )
        return submitCheckpoint(state)
    }

    private fun queueForPersistence(queue: MusicQueueSnapshot): MusicQueueSnapshot {
        val promoted = promotedSuggestion ?: return queue
        if (queue.undoIdentity == null || queue.undoIdentity !== promoted.queueIdentity ||
            player.playbackInstance.value?.first != promoted.playbackInstanceId || player.isCrossfadeReportingActive.value
        ) {
            return queue
        }
        val keys = queue.displayedEntryKeys ?: return queue
        val index = keys.indexOf(promoted.entryKey)
        if (keys.size != queue.displayedItems.size || queue.currentIndex !in queue.displayedItems.indices ||
            index <= queue.currentIndex || queue.displayedItems.getOrNull(index)?.id != promoted.song.id
        ) {
            return queue
        }
        val originalIndices = queue.originalIndices
        if (originalIndices.size != queue.displayedItems.size || queue.originalItems.size != queue.displayedItems.size ||
            originalIndices.toSet().size != queue.originalItems.size ||
            originalIndices.indices.any { queue.originalItems.getOrNull(originalIndices[it]) != queue.displayedItems[it] }
        ) {
            return queue
        }
        val originalIndex = originalIndices[index]
        // Checkpoints omit only the unused owned occurrence, leaving the live queue and explicit duplicates intact.
        return queue
            .copy(
                displayedItems = queue.displayedItems.filterIndexed { entryIndex, _ -> entryIndex != index },
                originalItems = queue.originalItems.filterIndexed { entryIndex, _ -> entryIndex != originalIndex },
                originalIndices =
                    originalIndices.filterIndexed { entryIndex, _ -> entryIndex != index }.map {
                        if (it > originalIndex) it - 1 else it
                    },
            ).also {
                it.undoIdentity = queue.undoIdentity
                it.displayedEntryKeys = keys.filterIndexed { entryIndex, _ -> entryIndex != index }
            }
    }

    private fun restorePersistedPlayback() {
        Settings.shared.pendingContinuePlayback = false
        if (!Settings.shared.persistentQueue) return
        val raw = Settings.shared.persistentPlaybackState
        if (raw.isBlank()) return
        try {
            val jsonElement = persistenceJson.parseToJsonElement(raw).jsonObject
            var queueSnapshot: MusicQueueSnapshot
            var posMs: Long
            var repMode: RepeatMode
            val qTitle: String? = jsonElement["queueTitle"]?.jsonPrimitive?.contentOrNull
            val radioSeed: String? =
                (jsonElement["radioSeedSongId"] ?: jsonElement["radioQueueSeedSongId"])?.jsonPrimitive?.contentOrNull
            val radioPlaylist: String? =
                (jsonElement["radioPlaylistId"] ?: jsonElement["radioQueuePlaylistId"])?.jsonPrimitive?.contentOrNull
            val radioParams: String? =
                (jsonElement["radioParams"] ?: jsonElement["radioQueueParams"])?.jsonPrimitive?.contentOrNull

            when {
                jsonElement.containsKey("queue") && jsonElement["queue"] is JsonArray -> {
                    val songs =
                        persistenceJson.decodeFromJsonElement(
                            ListSerializer(SongItem.serializer()),
                            jsonElement.getValue("queue"),
                        )
                    val currentIndex = jsonElement["currentIndex"]?.jsonPrimitive?.intOrNull ?: 0
                    posMs = jsonElement["positionMs"]?.jsonPrimitive?.longOrNull ?: 0L
                    repMode =
                        jsonElement["repeatMode"]?.jsonPrimitive?.contentOrNull?.let { name ->
                            runCatching { RepeatMode.valueOf(name) }.getOrNull()
                        } ?: RepeatMode.OFF
                    queueSnapshot =
                        MusicQueueSnapshot(
                            songs,
                            songs,
                            currentIndex,
                            isShuffled = jsonElement["isShuffled"]?.jsonPrimitive?.booleanOrNull ?: false,
                        )
                }

                jsonElement.containsKey("queueSongs") -> {
                    val songs =
                        persistenceJson.decodeFromJsonElement(
                            ListSerializer(SongItem.serializer()),
                            jsonElement.getValue("queueSongs"),
                        )
                    val currentIndex = jsonElement["currentMediaItemIndex"]?.jsonPrimitive?.intOrNull ?: 0
                    posMs = jsonElement["currentPosition"]?.jsonPrimitive?.longOrNull ?: 0L
                    val repeatInt = jsonElement["repeatMode"]?.jsonPrimitive?.intOrNull ?: 0
                    repMode =
                        when (repeatInt) {
                            1 -> RepeatMode.ONE
                            2 -> RepeatMode.ALL
                            else -> RepeatMode.OFF
                        }
                    queueSnapshot =
                        MusicQueueSnapshot(
                            songs,
                            songs,
                            currentIndex,
                            isShuffled = jsonElement["shuffleModeEnabled"]?.jsonPrimitive?.booleanOrNull ?: false,
                        )
                }

                jsonElement.containsKey("queue") && jsonElement["queue"] is JsonObject -> {
                    queueSnapshot = persistenceJson.decodeFromJsonElement(StoredQueueSnapshotSerializer, jsonElement.getValue("queue"))
                    posMs = jsonElement["positionMs"]?.jsonPrimitive?.longOrNull ?: 0L
                    repMode =
                        jsonElement["repeatMode"]?.jsonPrimitive?.contentOrNull?.let { name ->
                            runCatching { RepeatMode.valueOf(name) }.getOrNull()
                        } ?: RepeatMode.OFF
                }

                else -> {
                    return
                }
            }

            val revision = jsonElement["revision"]?.jsonPrimitive?.contentOrNull
            var wasPlaying =
                jsonElement["wasPlaying"]?.jsonPrimitive?.booleanOrNull
                    ?: jsonElement["playWhenReady"]?.jsonPrimitive?.booleanOrNull
                    ?: false
            val rawCheckpoint = Settings.shared.persistentPlaybackPosition
            val checkpoint =
                runCatching {
                    persistenceJson.decodeFromString(QueuePositionCheckpoint.serializer(), rawCheckpoint)
                }.getOrNull()?.takeIf { it.revision == revision && it.currentIndex in queueSnapshot.displayedItems.indices }
            if (checkpoint != null) {
                queueSnapshot = queueSnapshot.copy(currentIndex = checkpoint.currentIndex)
                posMs = checkpoint.positionMs
                repMode = checkpoint.repeatMode
                wasPlaying = checkpoint.wasPlaying
            } else if (rawCheckpoint.isNotBlank()) {
                runCatching { persistenceJson.parseToJsonElement(rawCheckpoint).jsonObject }.getOrNull()?.let { androidCheckpoint ->
                    val checkpointRevision = androidCheckpoint["revision"]?.jsonPrimitive?.contentOrNull
                    val checkpointIndex = androidCheckpoint["currentIndex"]?.jsonPrimitive?.intOrNull
                    if (
                        checkpointRevision != null &&
                        checkpointRevision == revision &&
                        checkpointIndex != null &&
                        checkpointIndex in queueSnapshot.displayedItems.indices
                    ) {
                        queueSnapshot = queueSnapshot.copy(currentIndex = checkpointIndex)
                        androidCheckpoint["positionMs"]?.jsonPrimitive?.longOrNull?.let { posMs = it }
                        androidCheckpoint["repeatMode"]?.jsonPrimitive?.intOrNull?.let { repeatInt ->
                            repMode =
                                when (repeatInt) {
                                    1 -> RepeatMode.ONE
                                    2 -> RepeatMode.ALL
                                    else -> RepeatMode.OFF
                                }
                        }
                        androidCheckpoint["playWhenReady"]?.jsonPrimitive?.booleanOrNull?.let { wasPlaying = it }
                    }
                }
            }
            if (queueSnapshot.displayedItems.isEmpty() || queueSnapshot.currentIndex !in queueSnapshot.displayedItems.indices) return
            recommendationsSongsOnly = queueSnapshot.recommendationsSongsOnly
            currentRadioSeedId = radioSeed
            currentRadioPlaylistId = radioPlaylist
            this.currentRadioParams = radioParams
            isFiniteQueue = jsonElement["radioQueueFinite"]?.jsonPrimitive?.booleanOrNull ?: (queueSnapshot.displayedItems.size > 1)
            setQueueSource(qTitle, jsonElement["explicitRadioQueue"]?.jsonPrimitive?.booleanOrNull ?: false)
            val rememberModes = Settings.shared.rememberShuffleAndRepeat
            repeatMode.value = if (rememberModes) repMode else RepeatMode.OFF
            player.restoreQueue(queueSnapshot.forRestore(rememberModes))
            isShuffled.value = player.isShuffleEnabled
            if (posMs > 0L) {
                player.seekTo(posMs)
            }
            val resumeMode = Settings.shared.resumeOnOpenMode
            Settings.shared.pendingContinuePlayback = resumeMode == ResumeOnOpenMode.ASK && wasPlaying
            if (resumeMode == ResumeOnOpenMode.CONTINUE && wasPlaying) {
                queuedContinuePlayback =
                    scope.launch {
                        queuedContinuePlayback = null
                        togglePlayPause()
                    }
            }
            if (radioSeed != null) {
                bootstrapRecommendations(
                    seedSongId = radioSeed,
                    playlistId = radioPlaylist,
                    params = radioParams,
                )
            }
        } catch (e: Exception) {
            logIosPlaybackError("Failed to restore persisted playback", e)
            Logger.w("IosPlaybackController", "Failed to restore persisted playback type=${e::class.simpleName}")
        }
    }
}

private fun logIosPlaybackError(
    message: String,
    error: Throwable,
) {
    PlaybackEventLog.error(PlaybackEventKind.OTHER, "IosPlaybackController", message, error)
}
