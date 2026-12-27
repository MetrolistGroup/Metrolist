package com.metrolist.android.playback

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.media3.common.Player
import com.metrolist.android.deviceconnect.AndroidDeviceConnect
import com.metrolist.android.deviceconnect.toDeviceConnectRepeatMode
import com.metrolist.android.listentogether.AndroidListenTogetherManager
import com.metrolist.android.models.restorePlayerState
import com.metrolist.shared.api.PlaylistPage
import com.metrolist.shared.cast.CastDevice
import com.metrolist.shared.cast.CastState
import com.metrolist.shared.deviceconnect.DcPlaybackAction
import com.metrolist.shared.deviceconnect.DcPlaybackCommand
import com.metrolist.shared.deviceconnect.DcSyncError
import com.metrolist.shared.deviceconnect.DeviceConnectManager
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.error_unknown
import com.metrolist.shared.generated.resources.playlist_unavailable
import com.metrolist.shared.model.RadioQueueChip
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isLive
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.playback.CACHED_AUDIO_PROFILE_ID
import com.metrolist.shared.playback.MusicQueue
import com.metrolist.shared.playback.MusicQueueEntry
import com.metrolist.shared.playback.MusicQueueSnapshot
import com.metrolist.shared.playback.MusicQueueState
import com.metrolist.shared.playback.PlaybackSeekSource
import com.metrolist.shared.playback.PlayerSession
import com.metrolist.shared.playback.QUEUE_SOURCE_ADDED_MANUALLY
import com.metrolist.shared.playback.QueueRemoval
import com.metrolist.shared.playback.QueueUndo
import com.metrolist.shared.playback.SleepTimerState
import com.metrolist.shared.playback.automix.MixPreviewSource
import com.metrolist.shared.playback.ffmpeg.DirectPlaybackCache
import com.metrolist.shared.playback.fromPlaylist
import com.metrolist.shared.playback.isRecommendationGeneratedQueueSource
import com.metrolist.shared.playback.isRecommendedQueueSource
import com.metrolist.shared.playback.shouldPlayAfterSongChange
import com.metrolist.shared.settings.MusicVideoQuality
import com.metrolist.shared.settings.ResumeOnOpenMode
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.utils.normalizePlaybackTempo
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.getString
import timber.log.Timber

val LocalPlayerConnection = staticCompositionLocalOf<PlayerConnection?> { null }

data class ListenTogetherPlaybackRequest(
    val song: SongItem,
    val queue: List<SongItem> = emptyList(),
    val startIndex: Int = 0,
    val queueTitle: String? = null,
    val shuffleModeEnabled: Boolean? = null,
)

internal fun SongItem?.canSeekPodcast(
    enabled: Boolean,
    resourceLive: Boolean,
): Boolean = enabled && this != null && isPodcast && !isLive && !resourceLive

internal class PodcastSkipPresses {
    private var songId: String? = null
    private var forward = false
    private var lastPressMs = 0L
    private var count = 0

    fun reset() {
        count = 0
    }

    fun shouldSeek(
        id: String,
        forward: Boolean,
        pressedAtMs: Long = SystemClock.elapsedRealtime(),
    ): Boolean {
        if (songId != id || this.forward != forward || pressedAtMs - lastPressMs > 700L) reset()
        songId = id
        this.forward = forward
        lastPressMs = pressedAtMs
        if (++count < 3) return true
        reset()
        return false
    }
}

internal fun canSkipToNext(
    isServiceConnected: Boolean,
    isDeviceConnectActive: Boolean,
    queue: MusicQueueSnapshot,
    repeatMode: Int,
    isPlaybackLocked: Boolean,
    hasPlaylistContinuation: Boolean = false,
    podcastSeekActive: Boolean = false,
): Boolean =
    (isServiceConnected || isDeviceConnectActive) && !isPlaybackLocked &&
        queue.currentIndex in queue.displayedItems.indices &&
        (
            podcastSeekActive || queue.currentIndex < queue.displayedItems.lastIndex || repeatMode == Player.REPEAT_MODE_ALL ||
                hasPlaylistContinuation
        )

internal fun canSkipToPrevious(
    isServiceConnected: Boolean,
    isDeviceConnectActive: Boolean,
    queue: MusicQueueSnapshot,
    repeatMode: Int,
    isPlaybackLocked: Boolean,
    isLive: Boolean,
): Boolean {
    if ((!isServiceConnected && !isDeviceConnectActive) || isPlaybackLocked) return false
    if (isLive) {
        return queue.currentIndex in queue.displayedItems.indices &&
            (queue.currentIndex > 0 || (repeatMode == Player.REPEAT_MODE_ALL && queue.displayedItems.size > 1))
    }
    return true
}

internal fun preparePlayerDismissal(
    currentRequestId: () -> Long?,
    stop: () -> Unit,
): () -> Unit {
    val expectedRequestId = currentRequestId()
    return {
        if (expectedRequestId != null && expectedRequestId == currentRequestId()) stop()
    }
}

internal fun queueEntryIndex(
    state: MusicQueueState,
    entryKey: Long,
): Int? = state.entries.indexOfFirst { it.key == entryKey }.takeIf { it >= 0 }

internal fun queueEntryIndices(
    state: MusicQueueState,
    entryKeys: Set<Long>,
): Set<Int>? {
    val indices =
        buildSet {
            state.entries.forEachIndexed { index, entry ->
                if (entry.key in entryKeys) add(index)
            }
        }
    return indices.takeIf { it.size == entryKeys.size }
}

class PlayerConnection(
    private val context: Context,
    private val scope: CoroutineScope,
) : PlayerSession {
    internal fun playFromSearch(request: VoiceSearchRequest) {
        Settings.shared.pendingContinuePlayback = false
        playWhenConnected(reserveExplicitPlaybackGeneration()) { musicService?.playFromSearch(request) }
    }

    private var musicService: MusicService? = null
    val playbackCommandGeneration: Long get() = musicService?.playbackCommandGeneration ?: 0L

    @OptIn(ExperimentalCoroutinesApi::class)
    val playbackCommands: Flow<Long> get() = _isConnected.flatMapLatest { musicService?.playbackCommands ?: flowOf(0L) }

    private var queueUndo: QueueUndo? = null
    private var pauseCommandRevision = 0L
    internal val explicitPlaybackGeneration: Long get() = PlaybackSelections.current
    private var playlistRequestJob: Job? = null

    private val podcastPresses = PodcastSkipPresses()

    internal fun reserveExplicitPlaybackGeneration(): Long {
        val generation = PlaybackSelections.select()
        playlistRequestJob?.cancel()
        playlistRequestJob = null
        return generation
    }

    private val readinessListener =
        object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                updatePlaybackState(playbackState)
            }

            override fun onEvents(
                player: Player,
                events: Player.Events,
            ) {
                updatePlaybackState(player.playbackState)
            }
        }

    private fun updatePlaybackState(state: Int) {
        _playbackState.value =
            when (state) {
                Player.STATE_READY -> PlaybackState.READY
                Player.STATE_BUFFERING -> PlaybackState.BUFFERING
                Player.STATE_ENDED -> PlaybackState.ENDED
                else -> PlaybackState.IDLE
            }
    }

    private val _isConnected = MutableStateFlow(false)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val playlistPageState: Flow<PlaylistPage?> =
        _isConnected.flatMapLatest { connected ->
            if (connected) musicService?.playlistPageState ?: flowOf(null) else flowOf(null)
        }

    private val _currentSong = MutableStateFlow<SongItem?>(null)
    override val currentSong: StateFlow<SongItem?> = _currentSong.asStateFlow()
    private val listenTogetherPlaybackRequestsState =
        MutableSharedFlow<ListenTogetherPlaybackRequest>(extraBufferCapacity = 1)
    val listenTogetherPlaybackRequests: SharedFlow<ListenTogetherPlaybackRequest> = listenTogetherPlaybackRequestsState

    private val _isPlaying = MutableStateFlow(false)
    override val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()
    private val wantsPlaybackMutableState = MutableStateFlow(false)
    override val wantsPlaybackState: StateFlow<Boolean> = wantsPlaybackMutableState.asStateFlow()

    private val _volume = MutableStateFlow(1f)
    override val volume: StateFlow<Float> = _volume.asStateFlow()

    private val _playbackSpeedFlow = MutableStateFlow(1f)
    override val playbackSpeedFlow: StateFlow<Float> = _playbackSpeedFlow.asStateFlow()
    private val _playbackPitchFlow = MutableStateFlow(1f)
    val playbackPitchFlow: StateFlow<Float> = _playbackPitchFlow.asStateFlow()

    private val _currentPosition = MutableStateFlow(0L)
    override val currentPosition: StateFlow<Long> = _currentPosition.asStateFlow()

    private val _bufferedPosition = MutableStateFlow(0L)
    override val bufferedPosition: StateFlow<Long> = _bufferedPosition.asStateFlow()

    // Kept with the resource it describes, so a new track never shows the stored share of the previous one.
    private var storedSong: Pair<PlaybackResource, Float>? = null

    private val _duration = MutableStateFlow(0L)
    override val duration: StateFlow<Long> = _duration.asStateFlow()

    private val _shuffleModeEnabled = MutableStateFlow(false)
    override val shuffleModeEnabled: StateFlow<Boolean> = _shuffleModeEnabled.asStateFlow()

    private val _repeatMode = MutableStateFlow(0)
    override val repeatMode: StateFlow<Int> = _repeatMode.asStateFlow()

    private val _progress = MutableStateFlow(0f)
    override val progress: StateFlow<Float> = _progress.asStateFlow()

    private val _bufferedProgress = MutableStateFlow(0f)
    override val bufferedProgress: StateFlow<Float> = _bufferedProgress.asStateFlow()

    private val _queueSongs = MutableStateFlow<List<SongItem>>(emptyList())
    override val queueSongs: StateFlow<List<SongItem>> = _queueSongs.asStateFlow()
    private val _queueSnapshot = MutableStateFlow(MusicQueueSnapshot())
    val queueSnapshot: StateFlow<MusicQueueSnapshot> = _queueSnapshot.asStateFlow()
    private val _queueState = MutableStateFlow(MusicQueueState())
    override val queueState: StateFlow<MusicQueueState> =
        combine(_queueState, playlistPageState) { queue, page ->
            queue.copy(hasQueueContinuation = page?.hasMore == true)
        }.stateIn(scope, SharingStarted.Eagerly, _queueState.value)

    private val _currentMediaItemIndex = MutableStateFlow(-1)
    override val currentMediaItemIndex: StateFlow<Int> = _currentMediaItemIndex.asStateFlow()

    private val _isQueueLoading = MutableStateFlow(false)
    override val isQueueLoading: StateFlow<Boolean> = _isQueueLoading.asStateFlow()

    private val _isReconnecting = MutableStateFlow(false)
    override val isReconnecting: StateFlow<Boolean> = _isReconnecting.asStateFlow()
    private val _isPlaybackLoading = MutableStateFlow(false)
    override val isPlaybackLoading: StateFlow<Boolean> = _isPlaybackLoading.asStateFlow()

    private val _queueTitle = MutableStateFlow<String?>(null)
    override val queueTitle: StateFlow<String?> = _queueTitle.asStateFlow()

    private val _queueChips = MutableStateFlow<List<RadioQueueChip>>(emptyList())
    override val queueChips: StateFlow<List<RadioQueueChip>> = _queueChips.asStateFlow()

    private val _isVideoModeActive = MutableStateFlow(false)
    override val isVideoModeActive: StateFlow<Boolean> = _isVideoModeActive.asStateFlow()

    private val _isVideoModeResolving = MutableStateFlow(false)
    override val isVideoModeResolving: StateFlow<Boolean> = _isVideoModeResolving.asStateFlow()

    private val _currentPlaybackResource = MutableStateFlow<PlaybackResource?>(null)
    override val currentPlaybackResource: StateFlow<PlaybackResource?> = _currentPlaybackResource.asStateFlow()
    override val videoPlaybackResource: StateFlow<PlaybackResource?> = currentPlaybackResource

    private val _loadError = MutableStateFlow<String?>(null)
    val loadError: StateFlow<String?> = _loadError.asStateFlow()

    private val crossfadeStateValue = MutableStateFlow<AndroidCrossfadeState?>(null)
    internal val crossfadeState: StateFlow<AndroidCrossfadeState?> = crossfadeStateValue.asStateFlow()

    private val _isVideoViewerVisible = MutableStateFlow(Settings.shared.videoViewerVisible)
    override val isVideoViewerVisible: StateFlow<Boolean> = _isVideoViewerVisible.asStateFlow()

    private val _sleepTimerState = MutableStateFlow(SleepTimerState())
    override val sleepTimerState: StateFlow<SleepTimerState> = _sleepTimerState.asStateFlow()

    private val _castDevices = MutableStateFlow<List<CastDevice>>(emptyList())
    override val castDevices: StateFlow<List<CastDevice>> = _castDevices.asStateFlow()

    private val _castState = MutableStateFlow(CastState())
    override val castState: StateFlow<CastState> = _castState.asStateFlow()

    val videoPlayer: Player?
        get() = musicService?.media3Player

    val audioSessionId: Int
        get() = musicService?.player?.getAudioSessionId() ?: 0

    val canSkipPrevious: StateFlow<Boolean> =
        combine(
            combine(
                _isConnected,
                AndroidDeviceConnect.manager.remote.state,
                _queueSnapshot,
            ) { isConnected, deviceConnectState, queue ->
                Triple(isConnected, deviceConnectState, queue)
            },
            _repeatMode,
            AndroidListenTogetherManager.isGuestPlaybackLockedFlow,
            _currentSong,
        ) { (isConnected, deviceConnectState, queue), repeatMode, isPlaybackLocked, song ->
            canSkipToPrevious(
                isConnected || queue.displayedItems.isNotEmpty(),
                deviceConnectState.sessionId != null,
                queue,
                repeatMode,
                isPlaybackLocked,
                song?.isLive == true || _currentPlaybackResource.value?.isLive == true,
            )
        }.stateIn(scope, SharingStarted.Eagerly, true)
    override val podcastSeekActive =
        combine(
            _currentSong,
            _currentPlaybackResource,
            snapshotFlow { Settings.shared.podcastSeekOnSkip },
            AndroidListenTogetherManager.isGuestPlaybackLockedFlow,
        ) { song, resource, enabled, locked ->
            !locked && song.canSeekPodcast(enabled, resource?.isLive == true)
        }.stateIn(scope, SharingStarted.Eagerly, false)

    override val canSkipNext: StateFlow<Boolean> =
        combine(
            combine(
                _isConnected,
                AndroidDeviceConnect.manager.remote.state,
                _queueSnapshot,
            ) { isConnected, deviceConnectState, queue -> Triple(isConnected, deviceConnectState, queue) },
            _repeatMode,
            AndroidListenTogetherManager.isGuestPlaybackLockedFlow,
            playlistPageState,
        ) { (isConnected, deviceConnectState, queue), repeatMode, isPlaybackLocked, playlistPage ->
            canSkipToNext(
                isConnected || queue.displayedItems.isNotEmpty(),
                deviceConnectState.sessionId != null,
                queue,
                repeatMode,
                isPlaybackLocked,
                hasPlaylistContinuation = playlistPage?.hasMore == true,
            )
        }.stateIn(scope, SharingStarted.Eagerly, false)

    // Buttons can seek within the last episode. Artwork swipes still need a next track.
    val canPressNext =
        combine(canSkipNext, podcastSeekActive) { hasNext, canSeek -> hasNext || canSeek }
            .stateIn(scope, SharingStarted.Eagerly, false)

    enum class PlaybackState {
        IDLE,
        BUFFERING,
        READY,
        ENDED,
    }

    private val _playbackState = MutableStateFlow(PlaybackState.IDLE)
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private val pendingCommands = PendingPlaybackCommands()
    private var bindingRequested = false
    private var connectionJob: Job? = null
    private var previewJob: Job? = null
    private var previewWriterRevision: Long? = null
    private var previewStateRevision: String? = null
    private var pendingDismissContinuePlayback = false
    private var observationScope: CoroutineScope? = null

    private fun deferUntilConnected(command: () -> Unit): Boolean {
        if (!pendingCommands.defer(command)) return false
        ensureConnected()
        return true
    }

    private fun playWhenConnected(
        generation: Long,
        command: () -> Unit,
    ) {
        val play: () -> Unit = { if (generation == explicitPlaybackGeneration) command() }
        if (!deferUntilConnected(play)) play()
    }

    suspend fun awaitConnected() {
        ensureConnected()
        withTimeout(5_000L) { isConnected.first { it } }
    }

    fun ensureConnected() {
        if (bindingRequested) return
        bindingRequested = true
        previewJob?.cancel()
        try {
            val intent = Intent(context, MusicService::class.java).putExtra("internal_bind", true)
            if (!context.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)) bindingFailed()
        } catch (error: RuntimeException) {
            Timber.w(error, "Could not bind playback service")
            bindingFailed()
        }
    }

    private fun bindingFailed() {
        bindingRequested = false
        pendingCommands.clear()
        scope.launch { _loadError.value = getString(Res.string.error_unknown) }
    }

    private fun disconnect() {
        connectionJob?.cancel()
        observationScope?.cancel()
        observationScope = null
        musicService?.player?.removePlayerListener(readinessListener)
        musicService = null
        pendingCommands.disconnected()
        crossfadeStateValue.value = null
        updatePlaybackState(Player.STATE_IDLE)
        _isConnected.value = false
        _isPlaying.value = false
        wantsPlaybackMutableState.value = false
    }

    private val serviceConnection =
        object : ServiceConnection {
            override fun onServiceConnected(
                name: ComponentName?,
                service: IBinder?,
            ) {
                val binder = service as MusicService.MusicBinder
                val s = binder.getService()
                connectionJob?.cancel()
                connectionJob =
                    scope.launch {
                        s.awaitPlaybackRestore()
                        observationScope?.cancel()
                        musicService?.player?.removePlayerListener(readinessListener)
                        musicService = s
                        observationScope = CoroutineScope(scope.coroutineContext + Job(scope.coroutineContext[Job]))
                        observeService(s)
                        _isConnected.value = true
                        pendingCommands.connected()
                    }
            }

            override fun onServiceDisconnected(name: ComponentName?) = disconnect()

            override fun onBindingDied(name: ComponentName?) {
                disconnect()
                context.unbindService(this)
                bindingRequested = false
                ensureConnected()
            }

            override fun onNullBinding(name: ComponentName?) {
                context.unbindService(this)
                bindingFailed()
            }
        }

    init {
        scope.launch {
            AndroidDeviceConnect.manager.state.collect { state ->
                if (state.peers.any { it.state == DeviceConnectManager.PeerState.CONNECTED }) ensureConnected()
            }
        }
        scope.launch {
            MusicService.running.dropWhile { !it }.collect { running ->
                if (running) {
                    ensureConnected()
                } else if (bindingRequested) {
                    context.unbindService(serviceConnection)
                    bindingRequested = false
                    disconnect()
                }
            }
        }
        if (!MusicService.running.value) {
            Settings.shared.pendingContinuePlayback = false
        }
        refreshPersistedPreview()
    }

    fun refreshPersistedPreview() {
        if (bindingRequested || musicService != null || MusicService.running.value) return
        if (!Settings.shared.persistentQueue) {
            Settings.shared.pendingContinuePlayback = false
            return
        }
        if (previewJob?.isActive == true) return
        previewJob =
            scope.launch {
                MusicService.awaitFinalPlaybackState()
                val writerRevision = MusicService.playbackPersistenceRevision()
                val restored =
                    withContext(Dispatchers.IO) {
                        runCatching {
                            restorePlayerState()
                                ?.restoredPlaybackState(Settings.shared.rememberShuffleAndRepeat, queueBlockFilter())
                        }.onFailure { Timber.w(it, "Could not restore playback preview") }.getOrNull()
                    } ?: return@launch
                if (bindingRequested || musicService != null || MusicService.running.value) return@launch
                val (state, snapshot) = restored
                previewWriterRevision = writerRevision
                previewStateRevision = state.revision
                _queueSnapshot.value = snapshot
                _queueSongs.value = snapshot.displayedItems
                _currentMediaItemIndex.value = snapshot.currentIndex
                val song = snapshot.displayedItems.getOrNull(snapshot.currentIndex)
                _queueTitle.value = state.queueTitle
                _currentPosition.value = state.currentPosition
                _duration.value = (song?.duration ?: 0) * 1000L
                _shuffleModeEnabled.value = snapshot.isShuffled
                _repeatMode.value = if (Settings.shared.rememberShuffleAndRepeat) state.repeatMode else Player.REPEAT_MODE_OFF
                _volume.value = state.volume
                val resumeMode = Settings.shared.resumeOnOpenMode
                Settings.shared.pendingContinuePlayback =
                    resumeMode != ResumeOnOpenMode.NOTHING && state.playWhenReady && song != null
                if (resumeMode == ResumeOnOpenMode.NOTHING && state.playWhenReady) {
                    consumePersistedPlayWhenReady(writerRevision, state.revision)
                }
                updateProgress()
                _currentSong.value = song
            }
    }

    fun clearPendingContinuePlayback(consumePersistedState: Boolean = true) {
        Settings.shared.pendingContinuePlayback = false
        if (!consumePersistedState) {
            pendingDismissContinuePlayback = false
            return
        }
        val service = musicService
        if (service != null) {
            pendingDismissContinuePlayback = false
            service.savePlaybackState()
        } else if (bindingRequested || MusicService.running.value) {
            pendingDismissContinuePlayback = true
        } else {
            pendingDismissContinuePlayback = true
            val writerRevision = previewWriterRevision ?: return
            consumePersistedPlayWhenReady(writerRevision, previewStateRevision)
        }
    }

    private fun consumePersistedPlayWhenReady(
        expectedWriterRevision: Long,
        expectedStateRevision: String?,
    ) {
        scope.launch(Dispatchers.IO) {
            val consumed =
                MusicService.consumePersistedPlayWhenReady(
                    expectedWriterRevision = expectedWriterRevision,
                    expectedStateRevision = expectedStateRevision,
                    shouldCommit = { musicService == null && !bindingRequested },
                )
            if (consumed) {
                withContext(Dispatchers.Main) {
                    if (musicService == null && !bindingRequested && !MusicService.running.value) {
                        pendingDismissContinuePlayback = false
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeService(service: MusicService) {
        val scope = checkNotNull(observationScope)
        val player = service.player
        if (pendingDismissContinuePlayback) {
            pendingDismissContinuePlayback = false
            scope.launch {
                service.awaitPlaybackRestore()
                if (!player.wantsPlayback) {
                    Settings.shared.pendingContinuePlayback = false
                    service.savePlaybackState()
                }
            }
        }
        updatePlaybackState(player.playbackState)
        player.addPlayerListener(readinessListener)
        wantsPlaybackMutableState.value = player.wantsPlayback
        _shuffleModeEnabled.value = player.isShuffleEnabled
        _repeatMode.value = service.repeatMode.value
        scope.launch {
            player.isPlaying.collect {
                if (!_castState.value.isConnected) _isPlaying.value = it
            }
        }
        scope.launch {
            player.wantsPlaybackState.collect { wantsPlaybackMutableState.value = it }
        }
        scope.launch {
            player.volume.collect {
                if (!_castState.value.isConnected) _volume.value = it
            }
        }
        scope.launch {
            player.playbackSpeed.collect { _playbackSpeedFlow.value = it }
        }
        scope.launch {
            player.playbackPitch.collect { _playbackPitchFlow.value = it }
        }
        scope.launch {
            combine(player.currentSong, player.currentPosition, player.duration, player.bufferedPosition) { _, _, _, _ ->
                if (!_castState.value.isConnected) {
                    _currentSong.value = player.currentSong.value
                    _currentPosition.value = player.currentPosition.value
                    _duration.value = player.duration.value
                    _bufferedPosition.value = player.bufferedPosition.value
                    updateProgress()
                } else {
                    _currentSong.value = player.currentSong.value
                }
            }.collect {}
        }
        scope.launch {
            service.castManager.devices.collect { _castDevices.value = it }
        }
        scope.launch {
            service.castManager.state.collect { state ->
                _castState.value = state
                if (state.isConnected) {
                    _isPlaying.value = state.isPlaying
                    _volume.value = state.volume
                    _currentPosition.value = state.positionMs
                    _duration.value = state.durationMs
                    updateProgress()
                }
            }
        }
        scope.launch {
            player.queueState.collect { _queueState.value = it }
        }
        scope.launch {
            player.queueSnapshots.collect {
                _queueSnapshot.value = it
                _queueSongs.value = it.displayedItems
                _currentMediaItemIndex.value = it.currentIndex
                _shuffleModeEnabled.value = it.isShuffled
            }
        }
        scope.launch {
            service.repeatMode.collect { _repeatMode.value = it }
        }
        scope.launch {
            service.shuffleModeEnabled.collect { _shuffleModeEnabled.value = it }
        }
        scope.launch {
            player.playbackStateFlow.collect {
                _playbackState.value =
                    when (it) {
                        Player.STATE_BUFFERING -> PlaybackState.BUFFERING
                        Player.STATE_READY -> PlaybackState.READY
                        Player.STATE_ENDED -> PlaybackState.ENDED
                        else -> PlaybackState.IDLE
                    }
            }
        }
        scope.launch {
            service.isReconnecting.collect { _isReconnecting.value = it }
        }
        scope.launch {
            service.isQueueLoading.collect { _isQueueLoading.value = it }
        }
        scope.launch {
            combine(
                service.isPlaybackLoading,
                _playbackState,
                wantsPlaybackMutableState,
                _castState.map { it.isConnected to it.isBuffering }.distinctUntilChanged(),
            ) { resolving, state, wantsPlayback, cast ->
                resolving || if (cast.first) cast.second else wantsPlayback && state == PlaybackState.BUFFERING
            }.collect { _isPlaybackLoading.value = it }
        }
        scope.launch {
            service.queueTitle.collect { _queueTitle.value = it }
        }
        scope.launch {
            service.queueChips.collect { _queueChips.value = it }
        }
        scope.launch {
            player.currentPlaybackResource.collect {
                _currentPlaybackResource.value = it
                updateProgress()
            }
        }
        // A stored song can play to its end offline, so its buffered track runs past the player's own buffer.
        scope.launch {
            player.currentPlaybackResource
                .flatMapLatest { resource ->
                    when {
                        resource == null -> {
                            flowOf(0f)
                        }

                        resource.profileId == CACHED_AUDIO_PROFILE_ID -> {
                            flowOf(1f)
                        }

                        // A partial capture is neither contiguous nor measured in playback time, so only a complete one counts.
                        else -> {
                            cacheableAudioResource(resource)?.let(DirectPlaybackCache::coverage)?.map { if (it >= 1f) 1f else 0f }
                                ?: flowOf(0f)
                        }
                    }.map { fraction -> resource?.let { it to fraction } }
                }.distinctUntilChanged()
                .collect {
                    storedSong = it
                    updateProgress()
                }
        }
        scope.launch {
            player.loadError.collect { _loadError.value = it }
        }
        scope.launch {
            service.crossfadeState.collect { transition ->
                crossfadeStateValue.value = transition
            }
        }
        scope.launch {
            service.isVideoModeActive.collect {
                _isVideoModeActive.value = it
                updateProgress()
            }
        }
        scope.launch {
            service.isVideoModeResolving.collect { _isVideoModeResolving.value = it }
        }
        scope.launch {
            service.isVideoViewerVisible.collect {
                _isVideoViewerVisible.value = it
                updateProgress()
            }
        }
        scope.launch {
            service.sleepTimerController.state.collect { _sleepTimerState.value = it }
        }
    }

    private fun updateProgress() {
        val isLive = _currentSong.value?.isLive == true || _currentPlaybackResource.value?.isLive == true
        if (isLive) {
            _progress.value = 1f
            _bufferedProgress.value = 1f
            return
        }
        val dur = _duration.value
        if (dur > 0) {
            _progress.value = (_currentPosition.value.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            val inVideoMode = _isVideoModeActive.value || _isVideoViewerVisible.value
            val buffered = (_bufferedPosition.value.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            _bufferedProgress.value =
                when {
                    inVideoMode -> buffered

                    // A cast receiver streams on its own, so this phone's buffer and stored audio say nothing about it.
                    _castState.value.isConnected -> 0f

                    // In audio mode the buffered track shows how far the song plays without the network: the player's buffer,
                    // or all of it once the song is stored.
                    else -> maxOf(buffered, storedSong?.takeIf { it.first === _currentPlaybackResource.value }?.second ?: 0f)
                }
        } else {
            _progress.value = 0f
            _bufferedProgress.value = 0f
        }
    }

    fun playSong(
        song: SongItem,
        url: String,
        startPositionMs: Long = 0L,
        startVideo: Boolean = false,
    ) {
        Settings.shared.pendingContinuePlayback = false
        if (song.isUnavailable) return
        val generation = reserveExplicitPlaybackGeneration()
        if (AndroidListenTogetherManager.isGuestPlaybackLocked) {
            listenTogetherPlaybackRequestsState.tryEmit(ListenTogetherPlaybackRequest(song = song))
            return
        }
        if (AndroidDeviceConnect.intercept(
                DcPlaybackCommand(
                    DcPlaybackAction.REPLACE_QUEUE,
                    songs = listOf(song),
                    index = 0,
                    finite = !song.startsRadio,
                    explicitRadioQueue = song.startsRadio,
                    positionMs = startPositionMs,
                ),
            )
        ) {
            return
        }
        playWhenConnected(generation) { playSongInternal(song, url, startPositionMs, startVideo) }
    }

    private fun localSongChangeStartsPlayback(sessionPlaying: Boolean? = null): Boolean =
        _castState.value.isConnected ||
            shouldPlayAfterSongChange(
                keepPaused = Settings.shared.keepPausedOnSongChange,
                hasCurrentSong = sessionPlaying != null || _currentSong.value != null,
                playbackRequested = sessionPlaying ?: (musicService?.player?.wantsPlayback == true),
            )

    private fun playSongInternal(
        song: SongItem,
        url: String,
        startPositionMs: Long = 0L,
        startVideo: Boolean = false,
    ) {
        if (url.isBlank() && song.startsRadio) {
            musicService?.playSongRadio(
                song,
                startPositionMs = startPositionMs,
                startPlaying = localSongChangeStartsPlayback(),
                startVideo = startVideo,
            )
        } else if (url.isBlank()) {
            musicService?.playQueue(
                listOf(song),
                finite = true,
                startPositionMs = startPositionMs,
                startPlaying = localSongChangeStartsPlayback(),
                startVideo = startVideo,
            )
        } else {
            musicService?.player?.play(song, url, startPlaying = localSongChangeStartsPlayback())
        }
    }

    // Podcast episodes and local files have no YouTube radio to follow them.
    private val SongItem.startsRadio: Boolean get() = !isPodcast && !isLocal && !id.startsWith("local_")

    fun playNext(song: SongItem) {
        addToQueue(song, playNext = true)
    }

    fun playNext(
        index: Int,
        expectedQueue: MusicQueueSnapshot = _queueSnapshot.value,
    ) {
        val player = musicService?.player ?: return
        if (player.queueSnapshot() != expectedQueue) return
        val entryKey =
            player.queueState.value.entries
                .getOrNull(index)
                ?.key ?: return
        playNextQueueEntry(entryKey)
    }

    override fun playNextQueueEntry(entryKey: Long) {
        if (deferUntilConnected { playNextQueueEntry(entryKey) }) return
        val player = musicService?.player ?: return
        val state = player.queueState.value
        val index = queueEntryIndex(state, entryKey) ?: return
        val currentIndex = state.currentIndex.takeIf { it >= 0 } ?: return
        if (index == currentIndex) return
        val targetIndex = if (index < currentIndex) currentIndex else (currentIndex + 1).coerceAtMost(state.entries.lastIndex)
        val updatedSong = state.promotedSuggestion(index)
        if (index == targetIndex && updatedSong == null) return
        moveQueueEntry(entryKey, state.entries[targetIndex].key, updatedSong ?: state.entries[index].song)
    }

    fun playPlaylist(
        playlistId: String,
        title: String,
        shuffle: Boolean = false,
    ) = playPagedCollection(title, shuffle, playlistId) {
        GlobalYouTubeRepository.instance.run {
            val page = getPlaylistPlaybackPage(playlistId)
            if (shuffle) completePlaylistPage(page, applyContentFilters = false) else page
        }
    }

    fun playAlbum(
        albumId: String,
        title: String,
        shuffle: Boolean = false,
    ) = playPagedCollection(title, shuffle) { GlobalYouTubeRepository.instance.getAlbumPlaybackPage(albumId) }

    fun queuePlaylist(
        playlistId: String,
        playNext: Boolean,
    ) = queueCollection(playNext) {
        GlobalYouTubeRepository.instance.run {
            completePlaylistPage(getPlaylistPlaybackPage(playlistId), applyContentFilters = false).songs.fromPlaylist(playlistId)
        }
    }

    fun queueAlbum(
        albumId: String,
        playNext: Boolean,
    ) = queueCollection(playNext) {
        GlobalYouTubeRepository.instance
            .getAlbum(albumId)
            ?.songs
            .orEmpty()
    }

    private fun queueCollection(
        playNext: Boolean,
        load: suspend () -> List<SongItem>,
    ) {
        scope.launch {
            try {
                val songs = playableQueueSongs(withContext(Dispatchers.IO) { load() })
                if (songs.isEmpty()) {
                    Toast.makeText(context, getString(Res.string.playlist_unavailable), Toast.LENGTH_SHORT).show()
                } else {
                    addToQueue(songs, playNext)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(context, getString(Res.string.error_unknown), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun playPagedCollection(
        title: String,
        shuffle: Boolean,
        playlistId: String? = null,
        load: suspend () -> PlaylistPage?,
    ) {
        val generation = reserveExplicitPlaybackGeneration()
        playlistRequestJob =
            scope.launch {
                try {
                    val page =
                        withContext(Dispatchers.IO) {
                            var loaded = load()
                            while (loaded != null && loaded.hasMore && playableQueueSongs(loaded.songs).isEmpty()) {
                                loaded = GlobalYouTubeRepository.instance.continuePlaylistPage(loaded, applyContentFilters = false)
                            }
                            loaded
                        }
                    if (generation != explicitPlaybackGeneration) return@launch
                    playlistRequestJob = null
                    val songs =
                        page
                            ?.songs
                            ?.let(::playableQueueSongs)
                            .orEmpty()
                            .fromPlaylist(playlistId)
                    if (songs.isEmpty()) {
                        Toast.makeText(context, getString(Res.string.playlist_unavailable), Toast.LENGTH_SHORT).show()
                    } else if (shuffle) {
                        shuffleQueue(songs, title, finite = true, playlistPage = page)
                    } else {
                        playQueue(
                            songs,
                            queueTitle = title,
                            finite = true,
                            playlistPage = page,
                            startVideo = false,
                            mixingOrigin = playlistId,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (generation ==
                        explicitPlaybackGeneration
                    ) {
                        Toast.makeText(context, getString(Res.string.error_unknown), Toast.LENGTH_SHORT).show()
                    }
                }
            }
    }

    private fun shouldFilterOfflineShuffleLocally(): Boolean =
        !PlaybackNetworkStateStore.current.connected &&
            !AndroidListenTogetherManager.isGuestPlaybackLocked &&
            !AndroidDeviceConnect.manager.remote.willStartRemotePlayback &&
            !AndroidDeviceConnect.manager.remote.hasActiveOrPendingSession &&
            !_castState.value.isConnected

    fun shuffleQueue(
        songs: List<SongItem>,
        queueTitle: String? = null,
        finite: Boolean = false,
        playlistPage: PlaylistPage? = null,
        songsOnly: Boolean = false,
    ) {
        val playableSongs = playableQueueSongs(songs)
        if (playableSongs.isEmpty()) return
        if (shouldFilterOfflineShuffleLocally()) {
            Settings.shared.pendingContinuePlayback = false
            val generation = reserveExplicitPlaybackGeneration()
            playWhenConnected(generation) {
                val initialCommandGeneration = playbackCommandGeneration
                val initialPauseRevision = pauseCommandRevision
                scope.launch {
                    val availableIds =
                        withContext(Dispatchers.IO) {
                            musicService
                                ?.offlinePlayableSongIds(playableSongs.mapTo(mutableSetOf()) { it.id })
                                .orEmpty()
                        }
                    if (generation != explicitPlaybackGeneration) return@launch
                    val pausedDuringLookup =
                        (pauseCommandRevision != initialPauseRevision || playbackCommandGeneration != initialCommandGeneration) &&
                            !wantsPlayback
                    val filterLocally = shouldFilterOfflineShuffleLocally()
                    val filtered =
                        if (filterLocally) {
                            playableSongs.filter { song ->
                                song.isLocal || song.id.startsWith("local_") || song.id in availableIds
                            }
                        } else {
                            playableSongs
                        }
                    val queueUnchanged = !filterLocally || filtered.isEmpty() || filtered.size == playableSongs.size
                    val targetSongs = if (queueUnchanged) playableSongs else filtered
                    playConnectedQueue(
                        generation,
                        targetSongs,
                        targetSongs.indices.random(),
                        queueTitle,
                        finite,
                        shuffleModeEnabled = true,
                        playlistPage = playlistPage.takeIf { queueUnchanged },
                        songsOnly = songsOnly,
                        startVideo = false,
                        startPlaying = if (pausedDuringLookup) false else null,
                    )
                }
            }
            return
        }
        playQueue(
            playableSongs,
            playableSongs.indices.random(),
            queueTitle,
            finite,
            shuffleModeEnabled = true,
            playlistPage = playlistPage,
            songsOnly = songsOnly,
            startVideo = false,
        )
    }

    fun playQueue(
        songs: List<SongItem>,
        startIndex: Int = 0,
        queueTitle: String? = null,
        finite: Boolean = false,
        shuffleModeEnabled: Boolean? = null,
        playlistPage: PlaylistPage? = null,
        songsOnly: Boolean = false,
        startVideo: Boolean = false,
        mixingOrigin: String? = null,
    ) {
        Settings.shared.pendingContinuePlayback = false
        if (songs.any { it.isUnavailable }) {
            val queue = MusicQueue().apply { setQueue(songs, startIndex) }
            if (queue.items.value.isNotEmpty()) {
                playQueue(
                    queue.items.value,
                    queue.currentIndex.value,
                    queueTitle,
                    finite,
                    shuffleModeEnabled,
                    playlistPage,
                    songsOnly,
                    startVideo,
                    mixingOrigin,
                )
            }
            return
        }
        val generation = reserveExplicitPlaybackGeneration()
        playWhenConnected(generation) {
            playConnectedQueue(
                generation,
                songs,
                startIndex,
                queueTitle,
                finite,
                shuffleModeEnabled,
                playlistPage,
                songsOnly,
                startVideo,
                mixingOrigin = mixingOrigin,
            )
        }
    }

    internal fun playQueueAtGeneration(
        generation: Long,
        songs: List<SongItem>,
        shuffle: Boolean,
    ) {
        if (songs.isEmpty()) return
        playWhenConnected(generation) {
            Settings.shared.pendingContinuePlayback = false
            playConnectedQueue(
                generation,
                songs,
                startIndex = if (shuffle) songs.indices.random() else 0,
                queueTitle = null,
                finite = true,
                shuffleModeEnabled = shuffle,
                playlistPage = null,
                songsOnly = false,
                startVideo = false,
                startPlaying = true,
            )
        }
    }

    private fun playConnectedQueue(
        generation: Long,
        songs: List<SongItem>,
        startIndex: Int,
        queueTitle: String?,
        finite: Boolean,
        shuffleModeEnabled: Boolean?,
        playlistPage: PlaylistPage?,
        songsOnly: Boolean,
        startVideo: Boolean,
        startPlaying: Boolean? = null,
        mixingOrigin: String? = null,
    ) {
        // Synced queue snapshots have no continuation cursor in the wire protocol.
        if (playlistPage?.hasMore == true &&
            (AndroidListenTogetherManager.isGuestPlaybackLocked || AndroidDeviceConnect.manager.remote.willStartRemotePlayback)
        ) {
            playlistRequestJob =
                scope.launch {
                    try {
                        val complete =
                            withContext(Dispatchers.IO) {
                                GlobalYouTubeRepository.instance.completePlaylistPage(
                                    playlistPage,
                                    applyContentFilters = false,
                                )
                            }
                        if (generation == explicitPlaybackGeneration) {
                            playlistRequestJob = null
                            val additions = playableQueueSongs(complete.songs.drop(playlistPage.songs.size))
                            playQueue(
                                songs + additions.fromPlaylist(songs.firstOrNull()?.queuePlaylistId),
                                startIndex,
                                queueTitle,
                                finite,
                                shuffleModeEnabled,
                                songsOnly = songsOnly,
                                startVideo = startVideo,
                                mixingOrigin = mixingOrigin,
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        if (generation ==
                            explicitPlaybackGeneration
                        ) {
                            Toast.makeText(context, getString(Res.string.error_unknown), Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            return
        }
        if (AndroidListenTogetherManager.isGuestPlaybackLocked) {
            val selectedSong = songs.getOrElse(startIndex) { songs.firstOrNull() } ?: return
            listenTogetherPlaybackRequestsState.tryEmit(
                ListenTogetherPlaybackRequest(
                    song = selectedSong,
                    queue = songs,
                    startIndex = startIndex,
                    queueTitle = queueTitle,
                    shuffleModeEnabled = shuffleModeEnabled,
                ),
            )
            return
        }
        musicService?.playQueue(
            songs,
            startIndex,
            queueTitle = queueTitle,
            finite = finite,
            shuffleModeEnabled = shuffleModeEnabled,
            playlistPage = playlistPage,
            songsOnly = songsOnly,
            startPlaying = startPlaying ?: localSongChangeStartsPlayback(),
            mixingOrigin = mixingOrigin,
            startVideo = startVideo,
            castAutoplay = startPlaying,
        )
    }

    private val widgetPlaybackMutex = Mutex()

    suspend fun togglePlayPauseFromWidget() {
        if (!_isConnected.value) {
            togglePlayPause()
            return
        }
        widgetPlaybackMutex.withLock {
            val service = musicService ?: return@withLock
            val requestId = service.player.latestQueuePlaybackRequestId
            val commandGeneration = service.playbackCommandGeneration
            val needsPromotion =
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM &&
                    !AndroidListenTogetherManager.isGuestPlaybackLocked &&
                    !_castState.value.isConnected &&
                    !AndroidDeviceConnect.manager.remote.willStartRemotePlayback &&
                    !service.player.wantsPlayback &&
                    service.player.currentPlaybackResource.value != null &&
                    service.player.playbackStateFlow.value != Player.STATE_IDLE
            runWidgetPlaybackCommand(
                needsPromotion = needsPromotion,
                promote = service::promotePlaybackToForeground,
                isCurrent = {
                    musicService === service && service.player.latestQueuePlaybackRequestId == requestId &&
                        service.playbackCommandGeneration == commandGeneration &&
                        (
                            !needsPromotion || (
                                !service.player.wantsPlayback && !_castState.value.isConnected &&
                                    !AndroidDeviceConnect.manager.remote.willStartRemotePlayback
                            )
                        )
                },
                command = ::togglePlayPause,
            )
        }
    }

    fun play() {
        pendingDismissContinuePlayback = false
        Settings.shared.pendingContinuePlayback = false
        if (deferUntilConnected { play() }) return
        if (AndroidListenTogetherManager.isGuestPlaybackLocked) return
        if (AndroidDeviceConnect.intercept(DcPlaybackCommand(DcPlaybackAction.PLAY), expectedQueue = _queueSnapshot.value)) return
        val service = musicService ?: return
        if (_castState.value.isConnected) {
            if (!_castState.value.isPlaying) service.toggleCastPlayback()
        } else if (!service.player.wantsPlayback && !service.player.retryPendingQueuePlayback()) {
            service.player.resume()
        }
    }

    /** The playback intent that [togglePlayPause] flips: the cast state while casting, else the player's. */
    val wantsPlayback: Boolean
        get() = _castState.value.takeIf { it.isConnected }?.isPlaying ?: (musicService?.player?.wantsPlayback == true)

    fun pausePlayback() = setPlayback(false)

    fun resumePlayback() = setPlayback(true)

    private suspend fun awaitMixingService(): MusicService? {
        repeat(2) {
            try {
                awaitConnected()
                return musicService
            } catch (_: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
            }
        }
        return null
    }

    /** Queues the songs of a mixed playlist for background BPM/key analysis, waiting for the service at a cold start. */
    suspend fun enqueueMixingAnalysis(
        playlistId: String,
        songs: List<SongItem>,
    ) {
        if (songs.isEmpty()) return
        ensureConnected()
        isConnected.first { it }
        musicService?.mixingAnalysis?.enqueue(playlistId, songs)
    }

    /** Analyzes the pair open in the transition editor before the rest of its playlist. */
    suspend fun analyzeMixingFirst(
        playlistId: String,
        songs: List<SongItem>,
    ) {
        ensureConnected()
        isConnected.first { it }
        musicService?.mixingAnalysis?.focus(playlistId, songs)
    }

    fun stopAnalyzingMixingFirst(songs: List<SongItem>) {
        musicService?.mixingAnalysis?.unfocus(songs)
    }

    /** A local copy of [song] for the transition editor's live preview. */
    suspend fun mixPreviewSource(song: SongItem): MixPreviewSource? = awaitMixingService()?.mixPreviewSource(song)

    @OptIn(ExperimentalCoroutinesApi::class)
    val mixPreviewVolume: Flow<Float> get() = isConnected.flatMapLatest { musicService?.player?.localVolume ?: flowOf(0f) }

    @OptIn(ExperimentalCoroutinesApi::class)
    val mixPreviewPlaybackStarts: Flow<Boolean>
        get() =
            isConnected
                .flatMapLatest { musicService?.player?.isPlaying ?: flowOf(false) }
                .distinctUntilChanged()
                .drop(1)
                .filter { it && musicService?.player?.isPlaying?.value == true && !AndroidDeviceConnect.manager.remote.isFollowing }

    suspend fun pauseForMixPreview(): Boolean {
        val player = musicService?.player ?: return false
        if (AndroidListenTogetherManager.isGuestPlaybackLocked) return false
        val remote = AndroidDeviceConnect.manager.remote
        if (remote.isFollowing || castState.value.isConnected || !player.wantsPlayback) return true
        // A Device Connect session sends the pause to its other devices first, then applies it here.
        pausePlayback()
        val paused = withTimeoutOrNull(3_000L) { player.wantsPlaybackState.first { !it } } != null
        return paused && !remote.isFollowing
    }

    override fun togglePlayPause() = setPlayback(null)

    private fun setPlayback(requested: Boolean?) {
        pendingDismissContinuePlayback = false
        Settings.shared.pendingContinuePlayback = false
        if (deferUntilConnected { setPlayback(requested) }) return
        if (AndroidListenTogetherManager.isGuestPlaybackLocked) return
        if (requested == false) pauseCommandRevision++
        val service = musicService ?: return
        val casting = service.castManager.state.value
        val current = if (casting.isConnected) casting.isPlaying else service.player.wantsPlayback
        // Only local playback has immediate intent. Remote reports can lag several commands.
        if (requested == current && !casting.isConnected && !AndroidDeviceConnect.manager.remote.hasActiveOrPendingSession) return
        val playing = requested ?: !current
        if (!playing) pauseCommandRevision++
        val action = if (playing) DcPlaybackAction.PLAY else DcPlaybackAction.PAUSE
        if (AndroidDeviceConnect.intercept(DcPlaybackCommand(action), expectedQueue = _queueSnapshot.value)) return
        if (casting.isConnected) {
            service.setCastPlayback(playing)
        } else if (!playing) {
            service.player.pause()
        } else if (!service.player.retryPendingQueuePlayback()) {
            service.player.resume()
        }
    }

    override fun seekTo(position: Long) = seekTo(position, PlaybackSeekSource.Other)

    override fun seekTo(
        position: Long,
        source: PlaybackSeekSource,
    ) {
        if (_currentSong.value?.isLive == true || _currentPlaybackResource.value?.isLive == true) return
        if (AndroidListenTogetherManager.isGuestPlaybackLocked) return
        val command = DcPlaybackCommand(DcPlaybackAction.SEEK, positionMs = position)
        if (AndroidDeviceConnect.intercept(command, expectedQueue = currentQueueSnapshot())) return
        seekToInternal(position, publishToRoom = true, source = source)
    }

    private fun seekToInternal(
        position: Long,
        publishToRoom: Boolean = false,
        source: PlaybackSeekSource = PlaybackSeekSource.Other,
    ) {
        if (deferUntilConnected { seekToInternal(position, publishToRoom, source) }) return
        val service = musicService ?: return
        if (_castState.value.isConnected) {
            service.seekCastTo(position)
        } else {
            service.updatePendingRestorePosition(position)
            service.seekTo(position, source)
        }
        if (publishToRoom) AndroidListenTogetherManager.currentManager?.sendSeek(position)
    }

    override fun setVolume(volume: Float) {
        if (AndroidDeviceConnect.intercept(DcPlaybackCommand(DcPlaybackAction.VOLUME, volume = volume))) return
        if (deferUntilConnected { setVolume(volume) }) return
        val service = musicService ?: return
        if (_castState.value.isConnected) {
            service.setCastVolume(volume)
        } else {
            service.player.setVolume(volume)
            Settings.shared.volume = volume.coerceIn(0f, 1f)
        }
    }

    override fun startCastDiscovery() {
        if (deferUntilConnected { startCastDiscovery() }) return
        musicService?.startCastDiscovery()
    }

    override fun stopCastDiscovery() {
        if (bindingRequested && deferUntilConnected { stopCastDiscovery() }) return
        musicService?.stopCastDiscovery()
    }

    override fun castTo(device: CastDevice) {
        if (deferUntilConnected { castTo(device) }) return
        musicService?.castTo(device)
    }

    override fun disconnectCast() {
        if (bindingRequested && deferUntilConnected { disconnectCast() }) return
        musicService?.disconnectCast()
    }

    override fun skipToNext() = skip(forward = true, pressedAtMs = SystemClock.elapsedRealtime())

    override fun skipToPrevious() = skip(forward = false, pressedAtMs = SystemClock.elapsedRealtime())

    override fun skipToNextTrack() = skip(forward = true)

    override fun skipToPreviousTrack() = skip(forward = false)

    private var pendingSkipGeneration: Long? = null

    private fun skip(
        forward: Boolean,
        pressedAtMs: Long? = null,
        expectedSongId: String? = null,
    ) {
        if (AndroidListenTogetherManager.isGuestPlaybackLocked) return
        val deferred = !pendingCommands.ready
        if (!deferred && pressedAtMs != null && seekOnPodcastPress(forward, pressedAtMs)) return

        // Cancel older loads now. Consecutive deferred presses share a generation until a newer selection wins.
        val generation =
            pendingSkipGeneration?.takeIf { deferred && it == explicitPlaybackGeneration }
                ?: reserveExplicitPlaybackGeneration()
        if (deferred) pendingSkipGeneration = generation
        playWhenConnected(generation) {
            pendingSkipGeneration = null
            if (AndroidListenTogetherManager.isGuestPlaybackLocked) return@playWhenConnected
            if (deferred && pressedAtMs != null && seekOnPodcastPress(forward, pressedAtMs)) return@playWhenConnected
            val player = musicService?.player ?: return@playWhenConnected
            if (expectedSongId != null && player.currentSong.value?.id != expectedSongId) return@playWhenConnected
            podcastPresses.reset()
            if (!forward) {
                skipPreviousTrack()
            } else if (!AndroidDeviceConnect.intercept(DcPlaybackCommand(DcPlaybackAction.NEXT))) {
                skipToNextInternal(local = true)
            }
        }
    }

    private fun skipToNextInternal(local: Boolean = false) {
        if (deferUntilConnected { skipToNextInternal(local) }) return
        val player = musicService?.player ?: return
        val resumePlayback = if (local && !_castState.value.isConnected) localSongChangeStartsPlayback() else player.wantsPlayback
        if (musicService?.extendPlaylistBeforeSkip(resumePlayback) == true) return
        val mode = _repeatMode.value
        val index = player.currentMediaItemIndex.value
        val lastIndex = player.songQueue.value.lastIndex
        if (mode == Player.REPEAT_MODE_ALL && index == lastIndex && lastIndex >= 0) {
            player.skipToQueueItem(0, resumePlayback = resumePlayback)
        } else {
            player.skipToNext(resumePlayback)
        }
    }

    private fun skipPreviousTrack() {
        if (currentSeekablePodcast() != null) {
            val queue = currentQueueSnapshot()
            val index =
                when {
                    queue.currentIndex > 0 -> queue.currentIndex - 1
                    _repeatMode.value == Player.REPEAT_MODE_ALL -> queue.displayedItems.lastIndex
                    else -> return
                }
            if (index !in queue.displayedItems.indices) return
            if (AndroidDeviceConnect.interceptPreviousEpisode(index, queue)) return
            val player = musicService?.player ?: return
            if (player.queueSnapshot() != queue) return
            player.skipToQueueItem(
                index,
                resumePlayback = if (_castState.value.isConnected) player.wantsPlayback else localSongChangeStartsPlayback(),
                backward = index != queue.currentIndex,
            )
            return
        }
        if (AndroidDeviceConnect.intercept(DcPlaybackCommand(DcPlaybackAction.PREVIOUS))) return
        skipToPreviousInternal(local = true)
    }

    private fun skipToPreviousInternal(local: Boolean = false) {
        if (deferUntilConnected { skipToPreviousInternal(local) }) return
        val player = musicService?.player ?: return
        player.skipToPrevious(
            repeatAll = _repeatMode.value == Player.REPEAT_MODE_ALL,
            resumePlayback = if (local && !_castState.value.isConnected) localSongChangeStartsPlayback() else player.wantsPlayback,
        )
    }

    private fun currentSeekablePodcast(): SongItem? {
        // The connection's flows can still show the previous song just after restore.
        val player = musicService?.player ?: return null
        return player.currentSong.value?.takeIf {
            it.canSeekPodcast(Settings.shared.podcastSeekOnSkip, player.currentPlaybackResource.value?.isLive == true)
        }
    }

    private fun seekOnPodcastPress(
        forward: Boolean,
        pressedAtMs: Long,
    ): Boolean {
        val song = currentSeekablePodcast() ?: return false
        if (!podcastPresses.shouldSeek(song.id, forward, pressedAtMs)) return false
        val current = if (_castState.value.isConnected) _currentPosition.value else currentPositionMs()
        val delta = Settings.shared.seekDurationSeconds * 1000L
        val target = if (forward) current + delta else current - delta
        seekTo(
            target.coerceIn(0L, _duration.value.takeIf { it > 0L } ?: Long.MAX_VALUE),
            PlaybackSeekSource("podcast_seek", mapOf("command" to if (forward) "skip_next" else "skip_previous")),
        )
        return true
    }

    fun skipToQueueItem(index: Int) {
        skipToQueueItem(index, _queueSnapshot.value)
    }

    fun skipToQueueItem(
        index: Int,
        expectedQueue: MusicQueueSnapshot = _queueSnapshot.value,
        toIndex: Int = -1,
    ) {
        if (deferUntilConnected { skipToQueueItem(index, expectedQueue, toIndex) }) return
        if (AndroidListenTogetherManager.isGuestPlaybackLocked) return
        val player = musicService?.player ?: return
        if (player.queueSnapshot() != expectedQueue) return
        PlaybackSelections.select()
        if (AndroidDeviceConnect.intercept(
                DcPlaybackCommand(DcPlaybackAction.SELECT, index = index, toIndex = toIndex),
                expectedQueue = expectedQueue,
            )
        ) {
            return
        }
        if (toIndex >= 0 && toIndex != index) player.moveQueueItem(index, toIndex)
        player.skipToQueueItem(if (toIndex >= 0) toIndex else index, resumePlayback = localSongChangeStartsPlayback())
    }

    override fun skipToQueueEntry(
        entryKey: Long,
        backward: Boolean,
    ) {
        if (deferUntilConnected { skipToQueueEntry(entryKey, backward) }) return
        if (AndroidListenTogetherManager.isGuestPlaybackLocked) return
        val player = musicService?.player ?: return
        val state = player.queueState.value
        val index = queueEntryIndex(state, entryKey) ?: return
        val updatedSong = state.promotedSuggestion(index)
        val targetIndex = if (updatedSong != null) state.currentIndex + 1 else index
        val expectedQueue = player.queueSnapshot()
        PlaybackSelections.select()
        if (AndroidDeviceConnect.intercept(
                DcPlaybackCommand(
                    DcPlaybackAction.SELECT,
                    index = index,
                    toIndex = targetIndex,
                    promoteSuggestion = updatedSong != null,
                    preservePlaying = backward && Settings.shared.keepPausedOnSongChange,
                    startPlaying =
                        if (backward) localSongChangeStartsPlayback(AndroidDeviceConnect.manager.remote.sessionPlaying) else null,
                ),
                expectedQueue = expectedQueue,
                requireActiveSession = backward,
            )
        ) {
            return
        }
        if (updatedSong != null) player.moveQueueItem(index, targetIndex, updatedSong)
        player.skipToQueueItem(targetIndex, resumePlayback = localSongChangeStartsPlayback(), backward = backward)
    }

    fun setPlaybackPitch(pitch: Float) {
        val normalizedPitch = normalizePlaybackTempo(pitch) ?: return
        if (AndroidDeviceConnect.manager.remote.intercept(DcPlaybackCommand(DcPlaybackAction.PITCH, pitch = normalizedPitch))) return
        Settings.shared.playbackPitch = normalizedPitch
        musicService?.player?.setPlaybackPitch(normalizedPitch)
    }

    override fun setPlaybackSpeed(speed: Float) {
        val normalizedSpeed = normalizePlaybackTempo(speed) ?: return
        if (AndroidDeviceConnect.intercept(DcPlaybackCommand(DcPlaybackAction.SPEED, speed = normalizedSpeed))) return
        Settings.shared.playbackSpeed = normalizedSpeed
        musicService?.player?.setPlaybackSpeed(normalizedSpeed)
    }

    fun setRepeatMode(mode: Int) {
        if (deferUntilConnected { setRepeatMode(mode) }) return
        if (AndroidDeviceConnect.intercept(
                DcPlaybackCommand(DcPlaybackAction.REPEAT, repeatMode = mode.toDeviceConnectRepeatMode()),
            )
        ) {
            return
        }
        musicService?.media3Player?.repeatMode = mode
        _repeatMode.value = mode
    }

    override fun cycleRepeatMode() {
        val nextMode = (_repeatMode.value + 1) % 3
        setRepeatMode(nextMode)
    }

    override fun toggleShuffle() {
        if (deferUntilConnected { toggleShuffle() }) return
        if (AndroidDeviceConnect.intercept(
                DcPlaybackCommand(
                    DcPlaybackAction.SHUFFLE,
                    enabled = !_shuffleModeEnabled.value,
                ),
            )
        ) {
            return
        }
        val service = musicService
        _shuffleModeEnabled.value =
            if (service != null) {
                val enabled = !service.player.isShuffleEnabled
                service.media3Player?.shuffleModeEnabled = enabled
                enabled
            } else {
                !_shuffleModeEnabled.value
            }
    }

    override fun startSleepTimer(
        durationMs: Long,
        fadeOut: Boolean,
        finishCurrentSong: Boolean,
    ) {
        if (deferUntilConnected { startSleepTimer(durationMs, fadeOut, finishCurrentSong) }) return
        musicService?.sleepTimerController?.start(durationMs, fadeOut, finishCurrentSong)
    }

    override fun stopAfterCurrentSong(fadeOut: Boolean) {
        if (deferUntilConnected { stopAfterCurrentSong(fadeOut) }) return
        musicService?.sleepTimerController?.stopAfterCurrentSong(fadeOut)
    }

    override fun stopAtEndOfPlaylist(fadeOut: Boolean) {
        if (deferUntilConnected { stopAtEndOfPlaylist(fadeOut) }) return
        musicService?.sleepTimerController?.stopAtEndOfPlaylist(fadeOut)
    }

    override fun cancelSleepTimer() {
        if (bindingRequested && deferUntilConnected { cancelSleepTimer() }) return
        musicService?.sleepTimerController?.cancel()
    }

    override fun startRadio(song: SongItem) {
        if (song.isUnavailable) return
        playWhenConnected(reserveExplicitPlaybackGeneration()) {
            if (AndroidListenTogetherManager.isGuestPlaybackLocked) {
                listenTogetherPlaybackRequestsState.tryEmit(ListenTogetherPlaybackRequest(song = song))
            } else {
                musicService?.playMix(song, startPlaying = localSongChangeStartsPlayback())
            }
        }
    }

    override fun selectQueueChip(chipId: String) {
        if (deferUntilConnected { selectQueueChip(chipId) }) return
        musicService?.selectQueueChip(chipId)
    }

    fun addToQueue(index: Int) {
        val entryKey =
            _queueState.value.entries
                .getOrNull(index)
                ?.key ?: return
        addQueueEntry(entryKey)
    }

    override fun addQueueEntry(entryKey: Long) {
        if (deferUntilConnected { addQueueEntry(entryKey) }) return
        if (AndroidListenTogetherManager.isGuestPlaybackLocked) return
        val player = musicService?.player ?: return
        val state = player.queueState.value
        val index = queueEntryIndex(state, entryKey) ?: return
        val song = state.entries[index].song
        if (song.queueSourceTitle.isRecommendedQueueSource() && index > state.currentIndex) {
            promoteRecommendation(state, state.entries[index], playNext = false, playlistId = song.queuePlaylistId)
        } else {
            addToQueue(song)
        }
    }

    private fun promoteRecommendation(
        state: MusicQueueState,
        entry: MusicQueueEntry,
        playNext: Boolean,
        playlistId: String?,
    ) {
        val targetIndex =
            if (playNext) {
                if (state.currentIndex < 0) return
                state.currentIndex + 1
            } else {
                state.addToQueueIndex(Settings.shared.addToQueueBeforeUpcoming)
            }
        moveQueueEntry(
            entry.key,
            state.entries[targetIndex].key,
            entry.song.copy(queueSourceTitle = QUEUE_SOURCE_ADDED_MANUALLY, queuePlaylistId = playlistId),
        )
    }

    override fun addToQueue(
        song: SongItem,
        playNext: Boolean,
    ) = addToQueue(listOf(song), playNext)

    fun addDownloadedAlbumToQueue(
        songs: List<SongItem>,
        downloadedSongIds: Set<String>,
        playNext: Boolean = false,
    ) {
        if (deferUntilConnected { addDownloadedAlbumToQueue(songs, downloadedSongIds, playNext) }) return
        val remotePlayback =
            _castState.value.isConnected || AndroidListenTogetherManager.currentManager?.hasActiveOrPendingRoom == true ||
                AndroidDeviceConnect.manager.remote.willStartRemotePlayback
        addToQueue(downloadedAlbumQueueSongs(songs, downloadedSongIds, remotePlayback), playNext)
    }

    fun addToQueue(
        songs: List<SongItem>,
        playNext: Boolean = false,
    ) {
        if (AndroidListenTogetherManager.isGuestPlaybackLocked || songs.isEmpty()) return
        if (deferUntilConnected { addToQueue(songs, playNext) }) return
        val preparedSongs =
            playableQueueSongs(songs).map { song ->
                if (song.queueSourceTitle.isRecommendationGeneratedQueueSource()) {
                    song.copy(queueSourceTitle = QUEUE_SOURCE_ADDED_MANUALLY)
                } else {
                    song
                }
            }
        val action = if (playNext) DcPlaybackAction.PLAY_NEXT else DcPlaybackAction.ADD
        if (AndroidDeviceConnect.intercept(
                DcPlaybackCommand(
                    action,
                    songs = preparedSongs,
                    preventDuplicates = Settings.shared.preventDuplicateTracksInQueue,
                    addBeforeUpcoming = Settings.shared.addToQueueBeforeUpcoming,
                ),
            )
        ) {
            return
        }
        val service = musicService
        if (service == null) return
        if (service.player.currentSong.value == null) {
            service.addToQueue(preparedSongs, playNext)
        } else {
            val state = service.player.queueState.value
            val recommendationIds =
                state.entries
                    .drop(state.currentIndex + 1)
                    .filter { it.song.queueSourceTitle.isRecommendedQueueSource() }
                    .mapTo(mutableSetOf()) { it.song.id }
            if (preparedSongs.none { it.id in recommendationIds }) {
                service.addToQueue(preparedSongs, playNext)
                return
            }
            (if (playNext) preparedSongs.asReversed() else preparedSongs).forEach { song ->
                val state = service.player.queueState.value
                val existingEntry =
                    state.entries
                        .withIndex()
                        .firstOrNull { (index, entry) ->
                            index > state.currentIndex && entry.song.id == song.id &&
                                entry.song.queueSourceTitle.isRecommendedQueueSource()
                        }?.value
                if (existingEntry != null) {
                    promoteRecommendation(state, existingEntry, playNext, song.queuePlaylistId)
                } else {
                    service.addToQueue(listOf(song), playNext)
                }
            }
        }
    }

    private fun addToLocalQueue(
        song: SongItem,
        playNext: Boolean,
    ) {
        if (deferUntilConnected { addToLocalQueue(song, playNext) }) return
        val service = musicService
        if (service != null) {
            service.addToQueue(listOf(song), playNext)
        }
    }

    override fun removeQueueEntry(entryKey: Long): QueueRemoval? = removeQueueEntries(setOf(entryKey))

    override fun removeQueueEntries(entryKeys: Set<Long>): QueueRemoval? {
        val player = musicService?.player ?: return null
        val indices = queueEntryIndices(player.queueState.value, entryKeys) ?: return null
        return removeQueueItems(indices, player.queueSnapshot())
    }

    fun removeQueueItems(
        indices: Set<Int>,
        expectedQueue: MusicQueueSnapshot = _queueSnapshot.value,
    ): QueueRemoval? {
        val player = musicService?.player ?: return null
        val sync = AndroidDeviceConnect.manager.remote
        if (AndroidListenTogetherManager.isGuestPlaybackLocked || player.queueSnapshot() != expectedQueue) return null
        val previewQueue = MusicQueue().apply { restore(expectedQueue) }
        val removal = previewQueue.removeAt(indices) ?: return null
        val validIndices = removal.items.mapTo(mutableSetOf()) { it.index }
        val after = previewQueue.snapshot()
        if (AndroidDeviceConnect.intercept(
                DcPlaybackCommand(DcPlaybackAction.REMOVE, indices = validIndices),
                expectedQueue = expectedQueue,
            )
        ) {
            queueUndo =
                (
                    queueUndo ?: QueueUndo(
                        emptyList(),
                        expectedQueue,
                        expectedQueue,
                        sync.state.value.sessionId,
                        sync.queueRevision,
                    )
                ).append(
                    removal,
                    expectedQueue,
                    after,
                    sync.state.value.sessionId,
                    sync.queueRevision,
                    sync.queueRevision?.plus(1),
                )
            return removal
        }
        val localRemoval = player.removeQueueItems(validIndices) ?: return null
        if (player.queueSnapshot().displayedItems.isEmpty()) musicService?.clearPersistedPlaybackState()
        queueUndo =
            (queueUndo ?: QueueUndo(emptyList(), expectedQueue, expectedQueue, null, null))
                .append(localRemoval, expectedQueue, player.queueSnapshot(), null, null)
        return localRemoval
    }

    override fun pendingQueueRemovals(): List<QueueRemoval> = queueUndo?.removals.orEmpty()

    override fun discardQueueUndo(removals: List<QueueRemoval>) {
        if (queueUndo?.removals == removals) queueUndo = null
    }

    override fun restoreQueueItems(removals: List<QueueRemoval>) {
        val player = musicService?.player ?: return
        val sync = AndroidDeviceConnect.manager.remote
        val undo = queueUndo
        queueUndo = null
        if (undo == null || undo.removals != removals ||
            !undo.isCurrent(player.queueSnapshot(), sync.state.value.sessionId, sync.queueRevision)
        ) {
            sync.reportError(DcSyncError.STALE_QUEUE)
            return
        }
        if (sync.intercept(
                DcPlaybackCommand(
                    DcPlaybackAction.RESTORE_QUEUE,
                    queue = undo.before,
                    indices = undo.originalRemovalIndices(),
                ),
                expectedQueueRevision = undo.queueRevision,
            )
        ) {
            return
        }
        if (AndroidListenTogetherManager.isGuestPlaybackLocked) return
        removals.asReversed().forEach(player::restoreQueueItems)
    }

    fun moveQueueItem(
        from: Int,
        to: Int,
        expectedQueue: MusicQueueSnapshot = _queueSnapshot.value,
        updatedItem: SongItem? = null,
    ) {
        if (AndroidListenTogetherManager.isGuestPlaybackLocked) return
        val player = musicService?.player ?: return
        if (player.queueSnapshot() != expectedQueue) return
        if (AndroidDeviceConnect.intercept(
                DcPlaybackCommand(
                    DcPlaybackAction.MOVE,
                    songs = listOfNotNull(updatedItem),
                    index = from,
                    toIndex = to,
                ),
                expectedQueue = expectedQueue,
            )
        ) {
            return
        }
        player.moveQueueItem(from, to, updatedItem)
    }

    override fun moveQueueEntry(
        fromEntryKey: Long,
        toEntryKey: Long,
        updatedItem: SongItem?,
    ): Boolean {
        if (AndroidListenTogetherManager.isGuestPlaybackLocked) return false
        val player = musicService?.player ?: return false
        val state = player.queueState.value
        val from = queueEntryIndex(state, fromEntryKey) ?: return false
        val to = queueEntryIndex(state, toEntryKey) ?: return false
        val expectedQueue = player.queueSnapshot()
        if (AndroidDeviceConnect.intercept(
                DcPlaybackCommand(
                    DcPlaybackAction.MOVE,
                    songs = listOfNotNull(updatedItem?.takeUnless { it === state.entries[from].song }),
                    index = from,
                    toIndex = to,
                ),
                expectedQueue = expectedQueue,
            )
        ) {
            return true
        }
        player.moveQueueItem(from, to, updatedItem)
        return true
    }

    override fun reorderQueueEntries(entryKeys: List<Long>): Boolean {
        if (AndroidListenTogetherManager.isGuestPlaybackLocked) return false
        val player = musicService?.player ?: return false
        val entries = player.queueState.value.entries
        if (entryKeys.size != entries.size || entryKeys.toSet() != entries.map { it.key }.toSet()) return false
        val indices = entries.withIndex().associate { it.value.key to it.index }
        val order = entryKeys.map(indices::getValue)
        val expectedQueue = player.queueSnapshot()
        if (!AndroidDeviceConnect.intercept(
                DcPlaybackCommand(DcPlaybackAction.REORDER, order = order),
                expectedQueue = expectedQueue,
            )
        ) {
            player.reorderQueue(order)
        }
        return true
    }

    override fun onSongDisliked(songId: String) {
        if (currentSong.value?.id == songId) skip(forward = true, expectedSongId = songId)
    }

    override fun blockArtist(artistId: String) {
    }

    fun getCurrentPlaybackResource(): PlaybackResource? = _currentPlaybackResource.value

    override fun changeMusicVideoResolution(quality: MusicVideoQuality) {
        if (deferUntilConnected { changeMusicVideoResolution(quality) }) return
        musicService?.changeMusicVideoResolution(quality)
    }

    override fun toggleVideoMode() {
        if (deferUntilConnected { toggleVideoMode() }) return
        musicService?.toggleVideoMode()
    }

    override fun setVideoMode(wantVideo: Boolean) {
        if (deferUntilConnected { setVideoMode(wantVideo) }) return
        musicService?.setVideoMode(wantVideo)
    }

    fun stop() {
        val generation = reserveExplicitPlaybackGeneration()
        if (AndroidDeviceConnect.intercept(DcPlaybackCommand(DcPlaybackAction.CLEAR))) return
        if (musicService == null && !bindingRequested) {
            previewJob?.cancel()
            _currentSong.value = null
            _queueSongs.value = emptyList()
            _queueSnapshot.value = MusicQueueSnapshot()
            _currentMediaItemIndex.value = -1
            _currentPosition.value = 0L
            _duration.value = 0L
            Settings.shared.pendingContinuePlayback = false
            MusicService.clearPlaybackPreview()
            updateProgress()
            return
        }
        playWhenConnected(generation) { musicService?.player?.stop() }
    }

    fun prepareDismissal(): () -> Unit {
        if (musicService == null && !bindingRequested) {
            val expected = _queueSnapshot.value
            return { if (musicService == null && !bindingRequested && _queueSnapshot.value == expected) stop() }
        }
        val player = musicService?.player
        return preparePlayerDismissal(
            currentRequestId = { player?.takeIf { it === musicService?.player }?.latestQueuePlaybackRequestId },
            stop = { stop() },
        )
    }

    fun applyAudioPreferences() {
        musicService?.player?.applyAudioPreferences()
    }

    override fun currentPositionMs(): Long = musicService?.player?.getRealtimePositionMs() ?: _currentPosition.value

    override fun currentQueueEntry(): MusicQueueEntry? {
        val queue = musicService?.player?.queueState?.value ?: _queueState.value
        return queue.entries.getOrNull(queue.currentIndex)
    }

    fun currentQueueIndex(): Int? = _currentMediaItemIndex.value.takeIf { it >= 0 }

    fun currentQueueSnapshot(): MusicQueueSnapshot = musicService?.player?.queueSnapshot() ?: _queueSnapshot.value

    override fun queueSong(entryKey: Long): SongItem? {
        val state = _queueState.value
        return queueEntryIndex(state, entryKey)?.let { state.entries[it].song }
    }

    override fun queueSongs(entryKeys: Set<Long>): List<SongItem> {
        val state = _queueState.value
        val indices = queueEntryIndices(state, entryKeys) ?: return emptyList()
        return indices.sorted().map { state.entries[it].song }
    }

    fun playbackSpeed(): Float = _playbackSpeedFlow.value

    fun playbackInstanceId(): Long? = musicService?.player?.currentPlaybackInstanceId?.takeIf { it > 0L }

    suspend fun playQueueFromRemote(
        songs: List<SongItem>,
        startIndex: Int,
        title: String?,
        expectedSelection: Long?,
        onSelection: (Long) -> Unit,
    ): String? {
        awaitConnected()
        if (expectedSelection != null && expectedSelection != explicitPlaybackGeneration) return null
        onSelection(reserveExplicitPlaybackGeneration())
        return musicService?.playQueueFromRemote(songs, startIndex, title)
    }

    fun setQueueTitleFromRemote(title: String?) {
        if (deferUntilConnected { setQueueTitleFromRemote(title) }) return
        musicService?.setQueueTitleFromRemote(title)
    }

    fun replaceUpcomingQueueFromRemote(songs: List<SongItem>) {
        if (deferUntilConnected { replaceUpcomingQueueFromRemote(songs) }) return
        musicService?.player?.let { player ->
            player.mixingOrigin = null
            if (_currentSong.value == null) {
                player.setQueue(songs, startIndex = -1)
                if (player.queueSnapshot().displayedItems.isEmpty()) musicService?.clearPersistedPlaybackState()
            } else {
                player.replaceUpcomingQueue(songs)
            }
        }
    }

    fun addToQueueFromRemote(song: SongItem) {
        addToLocalQueue(song, playNext = false)
    }

    fun skipToNextFromRemote() {
        skipToNextInternal()
    }

    fun skipToPreviousFromRemote() {
        skipToPreviousInternal()
    }

    fun setPlayingFromRemote(playing: Boolean) {
        if (deferUntilConnected { setPlayingFromRemote(playing) }) return
        if (playing) musicService?.player?.resume() else musicService?.player?.pause()
    }

    fun seekToFromRemote(positionMs: Long) {
        seekToInternal(positionMs, source = PlaybackSeekSource("listen_together"))
    }

    fun setPlaybackSpeedFromRemote(speed: Float) {
        if (deferUntilConnected { setPlaybackSpeedFromRemote(speed) }) return
        val normalizedSpeed = normalizePlaybackTempo(speed) ?: return
        musicService?.player?.setPlaybackSpeed(normalizedSpeed)
    }

    fun setVolumeFromRemote(volume: Float) {
        if (deferUntilConnected { setVolumeFromRemote(volume) }) return
        musicService?.player?.setVolume(volume)
    }
}
