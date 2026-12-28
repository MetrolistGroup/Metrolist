package com.metrolist.android.playback

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.OpenableColumns
import android.support.v4.media.session.MediaSessionCompat
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.runtime.snapshotFlow
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Rating
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import androidx.media3.session.SizeLimitedBitmapLoader
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.metrolist.android.App
import com.metrolist.android.MainActivity
import com.metrolist.android.R
import com.metrolist.android.cast.AndroidMdnsCastDiscovery
import com.metrolist.android.constants.MediaSessionConstants
import com.metrolist.android.data.PlayHistoryRepository
import com.metrolist.android.deviceconnect.AndroidDeviceConnect
import com.metrolist.android.deviceconnect.DeviceConnectMediaRouter
import com.metrolist.android.listentogether.AndroidListenTogetherManager
import com.metrolist.android.models.PersistPlayerState
import com.metrolist.android.models.PlaybackPersistenceWriter
import com.metrolist.android.models.readPersistPlayerState
import com.metrolist.android.models.restorePlayerState
import com.metrolist.android.models.writePersistPlayerState
import com.metrolist.android.utils.isAndroidTv
import com.metrolist.android.widget.EXTRA_WIDGET_COMMAND_TOKEN
import com.metrolist.android.widget.MetrolistWidgetManager
import com.metrolist.android.widget.MusicWidgetReceiver
import com.metrolist.android.widget.WIDGET_COMMAND_TOKEN
import com.metrolist.android.widget.WidgetControls
import com.metrolist.android.widget.sampleWidgetProgress
import com.metrolist.android.widget.shouldSampleWidgetProgress
import com.metrolist.android.widget.widgetScreenInteractive
import com.metrolist.innertubex.extraction.TokenProvider
import com.metrolist.innertubex.extraction.strategy.PlaybackClientCatalog
import com.metrolist.shared.BuildConfig
import com.metrolist.shared.api.PlaylistPage
import com.metrolist.shared.api.musicvideo.MusicVideoResolver
import com.metrolist.shared.cast.CAST_TEMPORARY_FILE_PROFILE
import com.metrolist.shared.cast.CastConnectionStatus
import com.metrolist.shared.cast.CastDevice
import com.metrolist.shared.cast.CastError
import com.metrolist.shared.cast.CastMedia
import com.metrolist.shared.cast.CastProtocol
import com.metrolist.shared.cast.CastState
import com.metrolist.shared.cast.JvmCastManager
import com.metrolist.shared.cast.createCastTemporaryFile
import com.metrolist.shared.cast.deleteCastTemporaryFile
import com.metrolist.shared.cast.discardCastTemporaryFile
import com.metrolist.shared.cast.forQueueEntry
import com.metrolist.shared.cast.isPlayableOn
import com.metrolist.shared.cast.resolveCastResource
import com.metrolist.shared.cast.shouldHandleCastPlaybackEnd
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.deviceconnect.DcPlaybackAction
import com.metrolist.shared.deviceconnect.DcPlaybackCommand
import com.metrolist.shared.deviceconnect.DcRepeatMode
import com.metrolist.shared.deviceconnect.DcSyncError
import com.metrolist.shared.deviceconnect.DeviceConnectManager
import com.metrolist.shared.discord.DiscordActivityBuilder
import com.metrolist.shared.discord.DiscordDefaults
import com.metrolist.shared.discord.DiscordRpcManager
import com.metrolist.shared.discord.PresenceStatus
import com.metrolist.shared.discord.discordPlaybackTimestamps
import com.metrolist.shared.discord.resolveDiscordButtonLabel
import com.metrolist.shared.discord.resolveDiscordPlaylistName
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.playback_unable_to_play_queued_track
import com.metrolist.shared.generated.resources.search_no_results
import com.metrolist.shared.model.RadioQueueChip
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.canSwitchToAudioTrack
import com.metrolist.shared.model.isLive
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.model.isVideoSong
import com.metrolist.shared.model.playlistOccurrenceIdentity
import com.metrolist.shared.model.previewThumbnailUrl
import com.metrolist.shared.playback.CACHED_AUDIO_PROFILE_ID
import com.metrolist.shared.playback.MusicQueueEntry
import com.metrolist.shared.playback.PauseOnMuteController
import com.metrolist.shared.playback.PlaybackErrorContext
import com.metrolist.shared.playback.PlaybackFailure
import com.metrolist.shared.playback.PlaybackFailureCategory
import com.metrolist.shared.playback.PlaybackFailureClassifier
import com.metrolist.shared.playback.PlaybackNetworkRecovery
import com.metrolist.shared.playback.PlaybackRecoveryAction
import com.metrolist.shared.playback.PlaybackRecoveryBudget
import com.metrolist.shared.playback.PlaybackRecoveryPolicy
import com.metrolist.shared.playback.PlaybackSeekSource
import com.metrolist.shared.playback.PlaybackSnackbarEvents
import com.metrolist.shared.playback.QueuePlaybackRequest
import com.metrolist.shared.playback.SleepTimerController
import com.metrolist.shared.playback.SleepTimerState
import com.metrolist.shared.playback.TokenlessStreamRenewal
import com.metrolist.shared.playback.asManuallyAddedQueueItem
import com.metrolist.shared.playback.automaticSleepTimerStart
import com.metrolist.shared.playback.automix.Automix
import com.metrolist.shared.playback.automix.MixPreviewSource
import com.metrolist.shared.playback.enqueueOrStartQueue
import com.metrolist.shared.playback.ffmpeg.DirectPlaybackCache
import com.metrolist.shared.playback.findPlaybackHttpStatusCode
import com.metrolist.shared.playback.fromPlaylist
import com.metrolist.shared.playback.isMediaTransportFailure
import com.metrolist.shared.playback.mixingPair
import com.metrolist.shared.playback.nextOfflineQueueIndex
import com.metrolist.shared.playback.normalizationGain
import com.metrolist.shared.playback.observePlaybackCheckpoints
import com.metrolist.shared.playback.playbackAudioQuality
import com.metrolist.shared.playback.playbackNormalizationGain
import com.metrolist.shared.playback.shouldSkipAfterPlaybackFailure
import com.metrolist.shared.playback.sponsorblock.observeSponsorBlockSkipping
import com.metrolist.shared.scrobble.ScrobbleManager
import com.metrolist.shared.scrobble.ScrobbleSessions
import com.metrolist.shared.settings.AutomotiveSongPlaybackMode
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.MusicVideoQuality
import com.metrolist.shared.settings.ResumeOnOpenMode
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.displayName
import com.metrolist.shared.settings.displayNames
import com.metrolist.shared.settings.getAutomotivePinnedPlaylists
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.PodcastLibrary
import com.metrolist.shared.state.PodcastPlaybackProgress
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.utils.normalizePlaybackTempo
import com.metrolist.shared.youtube.benchmark.PlaybackBenchmarkRunner
import com.metrolist.shared.youtube.playback.AndroidPodcastResolver
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import com.metrolist.shared.youtube.playback.PlaybackResource
import com.metrolist.shared.youtube.playback.StreamResolver
import com.metrolist.shared.youtube.playback.matchingLiveState
import com.metrolist.shared.youtube.playback.playbackErrorResource
import com.metrolist.shared.youtube.playback.playbackSessionIdentityFingerprint
import com.metrolist.shared.youtube.playback.toPlaybackLogDetails
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.getString
import org.koin.android.ext.android.inject
import org.koin.core.component.KoinComponent
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import android.provider.Settings as AndroidSettings
import com.metrolist.shared.generated.resources.Res as SharedRes
import com.metrolist.shared.generated.resources.start_radio as sharedStartRadio

private const val QUEUE_RESOLVE_RETRY_DELAY_MS = 350L
private const val CONTENT_METADATA_TIMEOUT_MS = 2_000L

// How long a start command that arrives during a cold start waits for startup before the service gives it up.
private const val STARTUP_START_TIMEOUT_MS = 10_000L
private const val MAX_CAST_STAGED_BYTES = 512L * 1024 * 1024
private const val MIN_CAST_FREE_BYTES = 16L * 1024 * 1024

// The local player stays paused while a Cast receiver plays.
// The receiver keeps playing the previous entry until it loads the selected one, so only its current entry counts.
internal fun isPlaybackActive(
    player: AndroidPlaybackPlayer,
    castState: StateFlow<CastState>?,
): Boolean {
    val cast = castState?.value?.takeIf { it.isConnected } ?: return player.isPlaying.value
    // A restart reuses the queue key while the receiver still plays the previous occurrence.
    return !player.queueRequestPending.value && cast.forQueueEntry(player.queueState.value)?.isActivelyPlaying == true
}

internal suspend fun observeAndroidScrobbles(
    player: AndroidPlaybackPlayer,
    castState: StateFlow<CastState>? = null,
    continuesPlayback: (requestId: Long?) -> Boolean = { false },
    onState: (SongItem?, Boolean, Boolean) -> Unit,
) {
    var previousInstance = player.currentPlaybackInstanceId
    var previousQueueKey = player.queueState.value.let { it.entries.getOrNull(it.currentIndex)?.key }
    var previousQueueIndex = player.queueState.value.currentIndex
    var previousRepeatLoopCount = player.repeatLoopCount.value
    var previousRequestId =
        player.queuePlaybackRequests.replayCache
            .lastOrNull()
            ?.requestId
    merge(
        combine(
            player.currentSong,
            player.isPlaying,
            player.queueState,
            player.playbackInstanceId,
            player.duration,
        ) { _, _, _, _, _ -> Unit },
        player.repeatLoopCount.map { Unit },
        player.queuePlaybackRequests.map { Unit },
        if (castState != null) player.queueRequestPending.map { Unit } else emptyFlow(),
        castState?.map { Triple(it.isConnected, it.isActivelyPlaying, it.queueEntry?.key) }?.distinctUntilChanged()?.map { } ?: emptyFlow(),
    ).map {
        val queue = player.queueState.value
        val queueKey = queue.entries.getOrNull(queue.currentIndex)?.key
        Triple(
            player.currentSong.value?.let { song ->
                val duration =
                    player.duration.value
                        .takeIf { it > 0L }
                        ?.div(1000L)
                        ?.takeIf { it > 0L }
                if (!song.isLive && song.duration?.takeIf { it > 0L } == null && duration != null) song.copy(duration = duration) else song
            } to isPlaybackActive(player, castState),
            Triple(queueKey, queue.currentIndex, player.currentPlaybackInstanceId),
            player.queuePlaybackRequests.replayCache
                .lastOrNull()
                ?.requestId,
        )
    }.distinctUntilChanged()
        .collect { (songAndPlaying, queueAndInstance, requestId) ->
            val (song, playing) = songAndPlaying
            val (queueKey, queueIndex, instance) = queueAndInstance
            val repeatLoopCount = player.repeatLoopCount.value
            val repeatLoopChanged = repeatLoopCount != previousRepeatLoopCount
            val queueOccurrenceChanged = queueIndex != previousQueueIndex && queueKey != previousQueueKey
            val newPlayback =
                repeatLoopChanged ||
                    (requestId != previousRequestId && !continuesPlayback(requestId)) ||
                    (queueOccurrenceChanged && instance != previousInstance)
            onState(song, playing, newPlayback)
            previousRepeatLoopCount = repeatLoopCount
            // Queue and instance flows may arrive in either order; retain the old occurrence until both change.
            if (!queueOccurrenceChanged || newPlayback) {
                if (queueKey != previousQueueKey || queueIndex != previousQueueIndex || requestId != previousRequestId) {
                    previousInstance = instance
                }
                previousQueueKey = queueKey
                previousQueueIndex = queueIndex
            }
            previousRequestId = requestId
        }
}

class MusicService :
    MediaLibraryService(),
    KoinComponent {
    companion object {
        private val playbackPersistenceWriter =
            PlaybackPersistenceWriter(
                writePosition = { Settings.shared.persistentPlaybackPosition = it },
                writeStoredValue = ::writePersistPlayerState,
            )
        private var finalPlaybackPersistence: Job? = null
        private var finalPodcastWrite: Job? = null
        private val sessionIds = AtomicLong()
        private const val TAG = "MusicService"
        private const val MUSIC_VIDEO_TAG = "MusicVideo"
        const val ACTION_OPEN_PLAYER = "action_open_player"
        const val ACTION_REFRESH_AUTOMOTIVE_LIBRARY = "action_refresh_automotive_library"
        private const val HEALTHY_PLAYBACK_THRESHOLD_MS = 30_000L
        private const val MAX_HEALTHY_REQUEST_HISTORY = 64
        private const val MAX_CONSECUTIVE_FAILURE_SKIPS = 3

        internal val running = MutableStateFlow(false)

        // Car App 1.9 still requires a MediaSessionCompat token for templated playback controls.
        @Suppress("DEPRECATION")
        internal val compatSessionToken = MutableStateFlow<MediaSessionCompat.Token?>(null)

        @Volatile
        var isRunning: Boolean = false
            private set

        internal suspend fun awaitFinalPlaybackState() {
            finalPlaybackPersistence?.join()
        }

        internal fun clearPlaybackPreview() {
            launchFinalPersistence(playbackPersistenceWriter.requestClear())
        }

        private fun launchFinalPersistence(request: PlaybackPersistenceWriter.Request): Job? {
            finalPlaybackPersistence =
                CoroutineScope(Dispatchers.IO).launch {
                    runCatching { playbackPersistenceWriter.write(request) }
                        .onFailure { Timber.e(it, "Failed to persist playback") }
                }
            return finalPlaybackPersistence
        }

        internal fun playbackPersistenceRevision(): Long = playbackPersistenceWriter.currentRevision()

        internal fun consumePersistedPlayWhenReady(
            expectedWriterRevision: Long,
            expectedStateRevision: String?,
            shouldCommit: () -> Boolean,
        ): Boolean =
            playbackPersistenceWriter.consumePlayWhenReady(
                expectedWriterRevision = expectedWriterRevision,
                expectedStateRevision = expectedStateRevision,
                readState = ::readPersistPlayerState,
                readPosition = { Settings.shared.persistentPlaybackPosition },
                shouldCommit = { !isRunning && !running.value && shouldCommit() },
            )
    }

    private val binder = MusicBinder()
    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val taskRemoved = MutableStateFlow(false)
    private var playbackServiceRequired: StateFlow<Boolean>? = null
    private val listenTogetherForegroundRequired = MutableStateFlow(false)
    private val roomForegroundOwner = RoomForegroundOwner()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaNotificationProvider: PromotedMediaNotificationProvider? = null
    private var foregroundStartCleanupJob: Job? = null

    @Volatile private var isDestroying = false
    private val playbackBenchmark: PlaybackBenchmarkRunner by inject()
    private val youtubeResolver: StreamResolver by inject()
    private val streamResolver: StreamResolver by lazy { AndroidPodcastResolver(youtubeResolver, GlobalYouTube.innerTube, getKoin().get()) }
    private val tokenProvider: TokenProvider by inject()
    private val audioCacheManager: AudioCacheManager by inject()
    private val musicVideoResolver: MusicVideoResolver by inject()
    private val database: MusicDatabase by inject()
    private val playerConnection: PlayerConnection by inject()
    private val widgetManager: MetrolistWidgetManager by inject()

    lateinit var player: AndroidPlaybackPlayer
        private set
    lateinit var castManager: JvmCastManager
        private set
    private val castSelectionGeneration = AtomicLong(0L)
    private var pendingCastHandoffs = 0
    private var pendingCastAutomaticTimer: SleepTimerState? = null
    private var pendingCastAutomaticTimerRevision: Long = 0L
    private var pendingCastAutomaticTimerDeadline: Long? = null
    private var castWakeLock: PowerManager.WakeLock? = null
    private var castWifiLock: WifiManager.WifiLock? = null
    var media3Player: Player? = null
        private set
    private var mediaSession: MediaLibrarySession? = null
    private val playbackCommandEvents = MutableStateFlow(0L)
    internal val playbackCommands = playbackCommandEvents.asStateFlow()
    internal val playbackCommandGeneration: Long get() = playbackCommandEvents.value
    private lateinit var playbackRestoreJob: Job
    private lateinit var automotiveLibrary: AutomotiveMediaLibrary
    private val automotiveRootChildrenLimit = ConcurrentHashMap<MediaSession.ControllerInfo, Int>()
    private val automotiveRootBrowsableOnly = ConcurrentHashMap<MediaSession.ControllerInfo, Boolean>()
    private val automotivePlaybackRequestGate =
        AutomotivePlaybackRequestGate { songs, startIndex, queueTitle, shuffleModeEnabled, playlistPage, songPlaybackMode, replacement ->
            val intent = automotivePlaybackIntent(songPlaybackMode)
            val radioSeed = songs.getOrNull(startIndex)?.takeIf { intent.radioSeed }
            val shuffleEnabled =
                newQueueShuffleEnabled(
                    requestedShuffle = shuffleModeEnabled,
                    currentShuffle = if (player.songQueue.value.isEmpty()) _shuffleModeEnabled.value else player.isShuffleEnabled,
                    persistentShuffle = Settings.shared.persistentShuffleAcrossQueues,
                )
            pendingRadioJob?.cancel()
            pendingRadioJob = null
            queueCoordinator.releaseRadioSeedLock(rearmAutoLoad = false)
            queueCoordinator.clearPendingRadioBootstrapSeed()
            if (!AndroidDeviceConnect.intercept(
                    DcPlaybackCommand(
                        DcPlaybackAction.REPLACE_QUEUE,
                        songs = songs,
                        index = startIndex,
                        title = radioSeed?.let { getString(R.string.song_mix_title, it.title) } ?: queueTitle,
                        finite = radioSeed == null,
                        enabled = shuffleEnabled,
                        preserveHistory = false,
                        recommendationsLocked = intent.selectedSongOnly,
                        repeatMode = intent.remoteRepeatMode,
                        explicitRadioQueue = radioSeed != null,
                    ),
                )
            ) {
                queueCoordinator.replaceQueueSession(songs, startIndex, queueTitle, finite = true, playlistPage = playlistPage) {
                    when {
                        intent.selectedSongOnly -> queueCoordinator.lockRecommendationsForSelectedSong()
                        intent.radioSeed -> queueCoordinator.lockRecommendationsForRadioSeed()
                    }
                    val initialRequestId = player.latestQueuePlaybackRequestId
                    replacement()
                    if (shuffleEnabled) player.toggleShuffle(preserveHistory = false)
                    _shuffleModeEnabled.value = player.isShuffleEnabled
                    if (songPlaybackMode == AutomotiveSongPlaybackMode.RADIO) {
                        songs.getOrNull(startIndex)?.let { song ->
                            val sessionId = queueCoordinator.queueSessionId
                            pendingRadioJob =
                                serviceScope.launch {
                                    awaitAutomotiveRadioSeed(
                                        song = song,
                                        initialRequestId = initialRequestId,
                                        requests = player.queuePlaybackRequests,
                                        currentSong = player.currentSong,
                                        isPlaying =
                                            combine(player.isPlaying, castManager.state) { local, cast ->
                                                local || (cast.isConnected && cast.isPlaying)
                                            },
                                        isPlayingNow = {
                                            player.isPlaying.value ||
                                                castManager.state.value.let { cast -> cast.isConnected && cast.isPlaying }
                                        },
                                        transitionPending = player.playbackTransitionPending,
                                        latestRequestId = { player.latestQueuePlaybackRequestId },
                                        isCurrentSession = { queueCoordinator.queueSessionId == sessionId },
                                        onAbandoned = { queueCoordinator.releaseRadioSeedLock(sessionId) },
                                        playMix = { song, playing ->
                                            queueCoordinator.releaseRadioSeedLock(sessionId)
                                            _repeatMode.value = Player.REPEAT_MODE_OFF
                                            playMix(song, startPlaying = playing, remoteRepeatMode = DcRepeatMode.OFF)
                                        },
                                    )
                                }
                        }
                    }
                }
            } else if (intent.remoteRepeatMode != null) {
                AndroidDeviceConnect.intercept(
                    DcPlaybackCommand(
                        DcPlaybackAction.REPEAT,
                        repeatMode = intent.remoteRepeatMode,
                    ),
                )
            }
        }
    private lateinit var scrobbleManager: ScrobbleManager

    private lateinit var syncPlayback: AndroidDeviceConnectPlayback
    private val podcastWriterScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val podcastProgress by lazy {
        PodcastPlaybackProgress(
            writerScope = podcastWriterScope,
            save = { song, position, duration, metadata ->
                PodcastLibrary.updatePlaybackPosition(database, song, position, duration, metadata)
            },
            onError = { Timber.e(it, "Failed to persist podcast progress") },
        )
    }
    private lateinit var listeningHistory: AndroidListeningHistory
    private val externalReportingEnabled: Boolean get() = listeningHistory.enabled
    lateinit var sleepTimerController: SleepTimerController
        private set

    private lateinit var queueCoordinator: AndroidQueueCoordinator
    private lateinit var transitions: AndroidQueueTransitions
    internal val crossfadeState: StateFlow<AndroidCrossfadeState?> get() = transitions.crossfadeState
    private val _repeatMode = MutableStateFlow(Player.REPEAT_MODE_OFF)
    val repeatMode: StateFlow<Int> = _repeatMode.asStateFlow()
    private val _shuffleModeEnabled = MutableStateFlow(false)
    val shuffleModeEnabled: StateFlow<Boolean> = _shuffleModeEnabled.asStateFlow()
    private val carConnected = MutableStateFlow(false)

    val isQueueLoading: StateFlow<Boolean> get() = queueCoordinator.isQueueLoading
    val isReconnecting = MutableStateFlow(false)
    val isPlaybackLoading: StateFlow<Boolean> get() = queueCoordinator.isPlaybackLoading
    val queueTitle: StateFlow<String?> get() = queueCoordinator.queueTitle
    private val _discordPlaylistName = MutableStateFlow<String?>(null)
    val discordPlaylistName = _discordPlaylistName.asStateFlow()

    internal fun setQueueTitleFromRemote(title: String?) = queueCoordinator.setTitle(title)

    val queueChips: StateFlow<List<RadioQueueChip>> get() = queueCoordinator.queueChips
    val playlistPageState: StateFlow<PlaylistPage?> get() = queueCoordinator.playlistPageState
    private lateinit var videoMode: AndroidVideoModeController
    val isVideoModeActive: StateFlow<Boolean> get() = videoMode.isVideoModeActive
    val isVideoModeResolving: StateFlow<Boolean> get() = videoMode.isVideoModeResolving
    val isVideoViewerVisible: StateFlow<Boolean> get() = videoMode.isVideoViewerVisible

    private val castDisconnectSuppression = CastDisconnectSuppression()
    private var streamRecoveryVideoId: String? = null
    private var streamRecoveryBudget: PlaybackRecoveryBudget? = null
    private var consecutiveFailureSkips = 0
    private var failureSkipRequestId: Long? = null
    private val healthyQueueRequestIds = linkedSetOf<Long>()

    private var lastPersistenceState: PersistPlayerState? = null

    // The service-owned channel can be cancelled before its clear write runs; keep the request for the final checkpoint.
    @Volatile private var pendingPlaybackClear: PlaybackPersistenceWriter.Request? = null
    private val playbackPersistenceRequests = Channel<PlaybackPersistenceWriter.Request>(Channel.CONFLATED)

    private val playbackPersistenceLifecycle = PlaybackPersistenceLifecycle()

    private var pendingRadioJob: Job? = null

    private val connectedAudioOutputs = mutableSetOf<Int>()

    private fun audioDeviceCallback(observer: Job) =
        object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                if (!observer.isActive) return
                val newOutputs =
                    addedDevices.filter { it.isSink && connectedAudioOutputs.add(it.id) }.filter { device ->
                        device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                            device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && device.type == AudioDeviceInfo.TYPE_HEARING_AID) ||
                            (
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                                    (device.type == AudioDeviceInfo.TYPE_BLE_HEADSET || device.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
                            ) ||
                            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && device.type == AudioDeviceInfo.TYPE_BLE_BROADCAST)
                    }

                if (newOutputs.isEmpty() || !canResumeOnBluetoothConnect()) return
                resumeOnBluetoothConnect(
                    BluetoothResume(
                        newOutputs.mapTo(mutableSetOf()) { it.id },
                        player.latestQueuePlaybackRequestId,
                        playbackCommandGeneration,
                    ),
                )
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                if (!observer.isActive) return
                removedDevices.forEach { connectedAudioOutputs.remove(it.id) }
                if (pendingBluetoothResume?.outputs?.none { it in connectedAudioOutputs } == true) pendingBluetoothResume = null
            }
        }

    private class BluetoothResume(
        val outputs: Set<Int>,
        val requestId: Long,
        val commandGeneration: Long,
    )

    private var pendingBluetoothResume: BluetoothResume? = null

    private fun canResumeOnBluetoothConnect() =
        !isDestroying && isRunning && Settings.shared.resumeOnBluetoothConnect &&
            playbackRestoreJob.isCompleted && player.playbackState == Player.STATE_READY && !player.wantsPlayback &&
            player.currentSong.value != null && castManager.state.value.status == CastConnectionStatus.DISCONNECTED &&
            !AndroidDeviceConnect.manager.remote.willStartRemotePlayback &&
            !AndroidListenTogetherManager.isGuestPlaybackLocked && !shouldPauseLocalPlaybackInBackground()

    private fun BluetoothResume.isCurrent() =
        canResumeOnBluetoothConnect() && player.latestQueuePlaybackRequestId == requestId &&
            playbackCommandGeneration == commandGeneration && outputs.any { it in connectedAudioOutputs }

    private fun BluetoothResume.withPendingOutputs(): BluetoothResume {
        val pending = pendingBluetoothResume
        return if (pending != null && pending.requestId == requestId && pending.commandGeneration == commandGeneration) {
            BluetoothResume(outputs + pending.outputs.filter { it in connectedAudioOutputs }, requestId, commandGeneration)
        } else {
            this
        }
    }

    private fun resumeOnBluetoothConnect(request: BluetoothResume) {
        serviceScope.launch {
            if (!request.isCurrent()) return@launch
            val resume = request.withPendingOutputs()
            pendingBluetoothResume = null
            val lifecycle = ProcessLifecycleOwner.get().lifecycle
            val startedBeforePromotion = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && !promotePlaybackToForeground()) {
                // Android 15 grants audio focus only to a foreground service or the top app, so retry when the app is next started.
                if (resume.isCurrent()) {
                    val deferred = resume.withPendingOutputs()
                    pendingBluetoothResume = deferred
                    // The app can become started before its rejected promotion completes.
                    if (!startedBeforePromotion && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        resumeOnBluetoothConnect(deferred)
                    }
                }
                return@launch
            }
            if (resume.isCurrent()) media3Player?.play() else triggerNotificationUpdate()
        }
    }

    private val pauseOnMute = PauseOnMuteController()

    inner class MusicBinder : Binder() {
        fun getService(): MusicService = this@MusicService
    }

    override fun onBind(intent: Intent?): IBinder? {
        if (!(application as App).ensureBoundServiceInfrastructure()) return null
        initializePlaybackIfNeeded()
        if (!::player.isInitialized) return null
        if (intent?.getBooleanExtra("internal_bind", false) == true) return binder
        // System media controls and cars can bind and unbind every few seconds. Without the app's own binding, each round
        // would build and tear down the whole player.
        if (running.value) playerConnection.ensureConnected()
        return super.onBind(intent)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = mediaSession

    // Android delivers the foreground intent only after onCreate returns.
    private fun initializePlaybackIfNeeded(notificationChannelReady: Boolean = false) {
        if (::player.isInitialized || !(application as App).infrastructureReady) return
        isRunning = true

        if (!notificationChannelReady) setupNotificationChannel()
        // An idle session with a restored queue but no current song renders as a blank "is running" card.
        setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_NEVER)
        setListener(
            object : MediaSessionService.Listener {
                override fun onForegroundServiceStartNotAllowedException() {
                    PlaybackEventLog.warn(PlaybackEventKind.PLAYER, "Android playback foreground start was not allowed.")
                }
            },
        )

        mediaNotificationProvider =
            PromotedMediaNotificationProvider(
                this,
                DefaultMediaNotificationProvider
                    .Builder(this)
                    .setChannelId(PLAYBACK_NOTIFICATION_CHANNEL_ID)
                    .setChannelName(R.string.playback_notification_channel_name)
                    .build()
                    .apply {
                        setSmallIcon(R.drawable.ic_notification)
                    },
            )
        setMediaNotificationProvider(checkNotNull(mediaNotificationProvider))
        mediaNotificationProvider?.notificationUpdatedListener = {
            mainHandler.post {
                if (listenTogetherForegroundRequired.value) promoteRoomForeground()
            }
        }

        castManager =
            JvmCastManager(
                scope = serviceScope,
                discoveryFactory = { AndroidMdnsCastDiscovery(this) },
                localAddresses = ::castNetworkAddresses,
                appVersion = BuildConfig.APP_VERSION,
            )
        player =
            ExoPlaybackPlayer(
                this,
                onPlaybackCommand = ::onPlaybackCommand,
                onAudioFocusLost = pauseOnMute::cancelResume,
                isVideoTransitionPending = { ::videoMode.isInitialized && videoMode.isVideoModeResolving.value },
                isCasting = { castManager.state.value.isConnected },
                sabrPlaybackCache = audioCacheManager.sabrPlaybackCache,
                carConnected = carConnected,
            )
        restorePlaybackParameters()
        queueCoordinator =
            AndroidQueueCoordinator(
                context = this,
                player = player,
                scope = serviceScope,
                _repeatMode = _repeatMode,
                _shuffleModeEnabled = _shuffleModeEnabled,
                onSave = ::savePlaybackState,
                onSessionReset = {
                    streamRecoveryVideoId = null
                    streamRecoveryBudget = null
                },
                onVideoSelected = { song -> videoMode.selectVideoForQueue(song) },
                castState = { castManager.state.value },
                onRemotePlay = { serviceScope.launch { castManager.play() } },
            )
        transitions =
            AndroidQueueTransitions(
                player = player,
                scope = serviceScope,
                audioCacheManager = audioCacheManager,
                musicVideoResolver = musicVideoResolver,
                queue = queueCoordinator,
                isCasting = { pendingCastHandoffs > 0 || castManager.state.value.status != CastConnectionStatus.DISCONNECTED },
                mixingPair = { playlistId, from, to ->
                    mixingAnalysis.enqueueAndAwait(playlistId, listOf(from, to))
                    database.dao().mixingPair(playlistId, from.id, to.id)
                },
                fetchPlaybackResource = { song, wantVideo, readSpanProbe ->
                    fetchPlaybackResource(song, wantVideo, readSpanProbe).resource
                },
                episodeResumePosition = { song, duration ->
                    withContext(Dispatchers.IO) { PodcastLibrary.resumePosition(database, song, durationMs = duration) }
                },
                onPreloadFailure = { resource, song, wantVideo, error ->
                    streamResolver.reportPlaybackFailure(
                        videoId = resource.videoId,
                        clientName = resource.clientName,
                        responseCode = error.findPlaybackHttpStatusCode(),
                        profileId = resource.profileId,
                        hints = song.toAndroidContentHints(wantVideo),
                        category = PlaybackFailureClassifier.fromThrowable(error),
                    )
                },
                onAdvance = { advanceQueueAfterCurrent() },
            )
        queueCoordinator.transitions = transitions
        videoMode =
            AndroidVideoModeController(
                player = player,
                scope = serviceScope,
                musicVideoResolver = musicVideoResolver,
                streamResolver = streamResolver,
                fetchPlaybackResource = { song, wantVideo -> fetchPlaybackResource(song, wantVideo).resource },
                onError = ::showPlaybackErrorToast,
                hasCachedAudio = audioCacheManager::hasCachedAudio,
            )
        player.onPreloadedPlaybackCommitted = videoMode::onPreloadedPlaybackCommitted
        automotiveLibrary = AutomotiveMediaLibrary(this, database, audioCacheManager::cachedSongIds)
        val deviceConnectRoutingControllerId =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val router = DeviceConnectMediaRouter(this, serviceScope, player.volume)
                serviceScope.launch { router.followPlayback() }
                router.controllerId
            } else {
                MutableStateFlow(null)
            }
        media3Player =
            MediaSessionPlayer(
                artworkUri = { mediaArtworkUri(this, it) },
                currentArtworkUri = { mediaArtworkUri(this, it, isCurrent = true) },
                currentArtworkAuthority = "$packageName.media-artwork",
                musicPlayer = player,
                repeatMode = _repeatMode,
                shuffleModeEnabled = _shuffleModeEnabled,
                remotePlaybackState = castManager.state,
                onRemotePlaybackChange = ::setCastPlayback,
                onRemoteStop = ::stopCastPlayback,
                onRemoteSeek = ::seekCastTo,
                onLocalSeek = ::updatePendingRestorePosition,
                onRemoteVolumeChange = ::setCastVolume,
                onQueueChanged = ::synchronizeMediaSessionQueue,
                onLocalQueueEdit = { previousEntries, positionMs ->
                    AndroidDeviceConnect.manager.remote.localQueueEdited(previousEntries, player.queueSnapshot(), positionMs)
                },
                onQueueCleared = ::clearPersistedPlaybackState,
                onExplicitPlay = {
                    Settings.shared.pendingContinuePlayback = false
                    playingAtStop = null
                },
                onExplicitPause = {
                    if (!isDestroying && isRunning) {
                        val hadPendingResume = Settings.shared.pendingContinuePlayback || playingAtStop == true
                        Settings.shared.pendingContinuePlayback = false
                        if (playingAtStop != null) {
                            playingAtStop = false
                        }
                        if (hadPendingResume) {
                            savePlaybackState()
                        }
                    }
                },
                extendPlaylistBeforeSkip = ::extendPlaylistBeforeSkip,
                mediaItemResolver = automotiveLibrary::resolveCachedSong,
                queueTitle = queueCoordinator.queueTitle,
                automotivePlaybackRequestGate = automotivePlaybackRequestGate,
                deviceConnectInterceptor = { command, queue -> AndroidDeviceConnect.intercept(command, queue) },
                isDeviceConnectFollowing = { AndroidDeviceConnect.manager.remote.isFollowing },
                deviceConnectFollowing =
                    AndroidDeviceConnect.manager.remote.state
                        .map { AndroidDeviceConnect.manager.remote.isFollowing },
                deviceConnectRoutingControllerId = deviceConnectRoutingControllerId,
                scope = serviceScope,
                awaitLikes = { (application as App).startup.await() },
                carConnected = carConnected,
            )
        scrobbleManager = ScrobbleManager(serviceScope)
        listeningHistory =
            AndroidListeningHistory(player, castManager.state, serviceScope, getKoin().get<PlayHistoryRepository>()::recordLocalPlay)
        syncPlayback =
            AndroidDeviceConnectPlayback(
                player = player,
                queue = queueCoordinator,
                video = videoMode,
                transitions = transitions,
                scrobbleManager = scrobbleManager,
                history = listeningHistory,
                repeatMode = _repeatMode,
                shuffleModeEnabled = _shuffleModeEnabled,
                fetchPlaybackResource = { song, wantVideo -> fetchPlaybackResource(song, wantVideo).resource },
                skipsFailedSongs = { skipsFailedSongs(wantsPlayback = true) },
                isCasting = { castManager.state.value.status != CastConnectionStatus.DISCONNECTED },
                onSave = ::savePlaybackState,
                onQueueCleared = ::clearPersistedPlaybackState,
                onDiscordUpdate = ::syncDiscordState,
            )
        sleepTimerController =
            SleepTimerController(
                scope = serviceScope,
                player =
                    MusicSleepTimerPlayer(
                        player,
                        queueState =
                            combine(player.queueState, queueCoordinator.playlistPageState) { queue, page ->
                                queue.copy(hasQueueContinuation = page?.hasMore == true)
                            },
                        pausePlayback = { media3Player?.pause() },
                        hasRemotePlaybackRoute = { castManager.state.value.isConnected || AndroidDeviceConnect.manager.remote.isFollowing },
                        isFadeOutEnabled = { sleepTimerController.state.value.fadeOut },
                    ) {
                        transitions.cancelAndroidCrossfade()
                        transitions.cancelNextTrackPreload()
                    },
                elapsedRealtimeMs = SystemClock::elapsedRealtime,
            )
        player.startPreloadedNextAtEof = { completedInstance ->
            if (!sleepTimerController.isStopAfterCurrentSong) queueCoordinator.tryStartPreloadedNextAtEof(completedInstance)
        }
        serviceScope.launch {
            var wasRequested = player.wantsPlaybackState.value
            var pendingStart = false
            combine(player.wantsPlaybackState, player.isPlaying) { requested, playing -> requested to playing }
                .collect { (requested, playing) ->
                    if (requested && !wasRequested) pendingStart = true
                    if (!requested) pendingStart = false
                    wasRequested = requested
                    if (!pendingStart || !playing) return@collect
                    pendingStart = false
                    if (castManager.state.value.isConnected || AndroidDeviceConnect.manager.remote.isFollowing) return@collect
                    if (AndroidListenTogetherManager.isGuestPlaybackLocked) return@collect
                    val settings = Settings.shared
                    val start =
                        automaticSleepTimerStart(
                            enabled = settings.automaticSleepTimerEnabled,
                            timerActive =
                                sleepTimerController.state.value.isActive ||
                                    (
                                        pendingCastAutomaticTimer != null &&
                                            sleepTimerController.revision == pendingCastAutomaticTimerRevision
                                    ),
                            schedule = settings.automaticSleepTimerSchedule,
                            defaults = settings.sleepTimerDefaults,
                        ) ?: return@collect
                    sleepTimerController.start(
                        start.durationMs,
                        start.fadeOut,
                        start.finishCurrentSong,
                        automatic = true,
                    )
                }
        }
        serviceScope.launch {
            combine(
                AndroidListenTogetherManager.isGuestPlaybackLockedFlow,
                AndroidDeviceConnect.manager.remote.state
                    .map { AndroidDeviceConnect.manager.remote.isFollowing },
            ) { guestLocked, following -> guestLocked || following }
                .collect { remote ->
                    if (remote) {
                        pendingCastAutomaticTimer = null
                        pendingCastAutomaticTimerDeadline = null
                        if (sleepTimerController.isAutomatic) {
                            sleepTimerController.cancel()
                        }
                    }
                }
        }

        ScrobbleSessions
            .restorePersistedAccounts()

        observeAndroidAutoConnection()
        setupMediaSession()
        observePlaybackEvents()
        observeCastState()
        listeningHistory.start()

        playbackRestoreJob =
            serviceScope.launch {
                (application as App).startup.await()
                if (Settings.shared.hasSavedVolume) player.setVolume(Settings.shared.volume)
                playbackPersistenceLifecycle.restore { restorePersistedPlayback() }
                savePlaybackState()
                AndroidDeviceConnect.manager.remote.attach(syncPlayback.port)
            }
        startPlaybackPersistence()
        startWidgetUpdates()
        startWidgetProgressUpdates()
        observeSettingsChanges()

        running.value = true
        observeServiceLifetime()
        observeListenTogetherForegroundDemand()
        Timber.tag(TAG).d("MusicService created backend=Media3")
    }

    private fun observeServiceLifetime() {
        serviceScope.launch {
            ProcessLifecycleOwner.get().lifecycle.currentStateFlow.collect { state ->
                if (state.isAtLeast(Lifecycle.State.STARTED)) {
                    taskRemoved.value = false
                    pendingBluetoothResume?.let(::resumeOnBluetoothConnect)
                    // A foreground start while visible gains while-in-use capability, which Android 17 needs for background audio.
                    if (player.wantsPlayback) triggerNotificationUpdate()
                }
            }
        }
        serviceScope.launch {
            awaitPlaybackRestore()
            val localPlaybackRequired =
                combine(player.wantsPlaybackState, player.playbackStateFlow) { requested, state ->
                    requested && state != Player.STATE_IDLE && state != Player.STATE_ENDED
                }
            val playbackRequired =
                combine(
                    localPlaybackRequired,
                    isPlaybackLoading,
                    castManager.state,
                    AndroidDeviceConnect.manager.state,
                    AndroidListenTogetherManager.playbackRequired,
                ) { requested, loading, cast, devices, room ->
                    requested || loading || cast.isConnected || room ||
                        devices.peers.any { it.state == DeviceConnectManager.PeerState.CONNECTED }
                }.stateIn(this)
            playbackServiceRequired = playbackRequired
            observePlaybackServiceLifetime(taskRemoved, playbackRequired, snapshotFlow { Settings.shared.stopMusicOnTaskClear }) {
                stopPlaybackService()
            }
        }
        serviceScope.launch {
            if (!isAndroidTv()) return@launch
            ProcessLifecycleOwner
                .get()
                .lifecycle.currentStateFlow
                .map { it.isAtLeast(Lifecycle.State.STARTED) }
                .distinctUntilChanged()
                .collect { foreground ->
                    // On TV, users expect audio to stop when they leave the app; phones keep background playback.
                    if (!foreground && shouldPauseLocalPlaybackInBackground()) {
                        player.pause()
                    }
                }
        }
    }

    private suspend fun stopPlaybackService(stillUnneeded: () -> Boolean = { true }) {
        playingAtStop =
            queueCoordinator.buildPersistPlayerState()?.playWhenReady?.let {
                it || Settings.shared.pendingContinuePlayback
            }
        saveFinalPlaybackState()?.join()
        if (!stillUnneeded()) {
            playingAtStop = null
            return
        }
        isRunning = false
        running.value = false
        pauseAllPlayersAndStopSelf()
    }

    private fun dismissalMayEndService(): Boolean =
        playbackServiceRequired?.value == false &&
            !ProcessLifecycleOwner
                .get()
                .lifecycle.currentState
                .isAtLeast(Lifecycle.State.STARTED)

    private fun shouldPauseLocalPlaybackInBackground(): Boolean =
        isAndroidTv() &&
            Settings.shared.stopMusicOnTaskClear &&
            !ProcessLifecycleOwner
                .get()
                .lifecycle.currentState
                .isAtLeast(Lifecycle.State.STARTED) &&
            !castManager.state.value.isConnected &&
            !AndroidListenTogetherManager.playbackRequired.value &&
            AndroidDeviceConnect.manager.state.value.peers.none {
                it.state == DeviceConnectManager.PeerState.CONNECTED
            }

    private fun observeListenTogetherForegroundDemand() {
        serviceScope.launch {
            AndroidListenTogetherManager.foregroundRequired.collect { required ->
                listenTogetherForegroundRequired.value = required
                when (roomForegroundOwner.onDemandChanged(required)) {
                    RoomForegroundAction.PROMOTE -> {
                        promoteRoomForeground()
                    }

                    RoomForegroundAction.RELEASE_AND_REFRESH -> {
                        // Media3 cannot demote a startForeground it never issued.
                        ServiceCompat.stopForeground(this@MusicService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        triggerNotificationUpdate()
                    }

                    RoomForegroundAction.REFRESH -> {
                        triggerNotificationUpdate()
                    }

                    RoomForegroundAction.NONE -> {
                        // Demand did not change; Media3 keeps its current ownership.
                    }
                }
            }
        }
    }

    private fun promoteRoomForeground() {
        if (isDestroying || !isRunning) return
        setupNotificationChannel()
        val notification =
            mediaNotificationProvider?.latestNotification?.takeIf {
                media3Player?.playbackState != Player.STATE_IDLE
            }
        try {
            promotePlaybackServiceStart(notification)
            roomForegroundOwner.onDirectPromotionStarted()
        } catch (error: RuntimeException) {
            if (isForegroundStartDenied(error)) {
                roomForegroundOwner.onPromotionDenied()
                Timber.w(error, "Room foreground promotion was not allowed")
            } else {
                throw error
            }
        }
    }

    private fun observeAndroidAutoConnection() {
        serviceScope.launch {
            val disconnectState = AndroidAutoDisconnectState()
            androidAutoConnectionTypes(this@MusicService).collect { type ->
                carConnected.value = type == CAR_CONNECTION_NATIVE || type == CAR_CONNECTION_PROJECTION
                if (disconnectState.onConnectionTypeChanged(
                        type,
                        isRemotePlayback = castManager.state.value.isConnected || AndroidDeviceConnect.manager.remote.isFollowing,
                    )
                ) {
                    automotivePlaybackRequestGate.cancelPendingRequests()
                    pendingRadioJob?.cancel()
                    pendingRadioJob = null
                    queueCoordinator.releaseRadioSeedLockKeepingSeed()
                    pauseOnMute.cancelResume()
                    // Pause even after focus loss so its delayed recovery cannot restart on the phone speaker.
                    player.pause()
                }
            }
        }
    }

    internal fun restorePlaybackParameters() {
        val speed = normalizePlaybackTempo(Settings.shared.playbackSpeed) ?: 1f
        val pitch = normalizePlaybackTempo(Settings.shared.playbackPitch) ?: 1f
        Settings.shared.playbackSpeed = speed
        Settings.shared.playbackPitch = pitch
        player.setTempoPitch(speed, pitch)
    }

    internal fun onPlaybackCommand() {
        playbackCommandEvents.update { it + 1 }
        playbackBenchmark.cancel()
        pauseOnMute.cancelResume()
    }

    private suspend fun observeBluetoothOutputs(): Unit =
        withContext(Dispatchers.IO) {
            val audioManager = getSystemService(AudioManager::class.java)
            // Registration reports existing devices too. Only a later connection should resume playback.
            val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            withContext(Dispatchers.Main) {
                outputs.mapTo(connectedAudioOutputs) { it.id }
            }
            val callback = audioDeviceCallback(coroutineContext.job)
            audioManager.registerAudioDeviceCallback(callback, mainHandler)
            try {
                awaitCancellation()
            } finally {
                audioManager.unregisterAudioDeviceCallback(callback)
            }
        }

    private suspend fun observeDeviceMute() =
        withContext(Dispatchers.IO) {
            val audioManager = getSystemService(AudioManager::class.java)
            val changes = Channel<Unit>(Channel.CONFLATED)
            val observer =
                object : ContentObserver(null) {
                    override fun onChange(selfChange: Boolean) {
                        changes.trySend(Unit)
                    }
                }
            contentResolver.registerContentObserver(AndroidSettings.System.CONTENT_URI, true, observer)
            try {
                changes.trySend(Unit)
                for (change in changes) {
                    val muted =
                        audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 ||
                            audioManager.isStreamMute(AudioManager.STREAM_MUSIC)
                    withContext(Dispatchers.Main) { handleDeviceVolumeChanged(muted) }
                }
            } finally {
                contentResolver.unregisterContentObserver(observer)
            }
        }

    private fun handleDeviceVolumeChanged(muted: Boolean) {
        fun ownsLocalPlayback() =
            !castManager.state.value.isConnected &&
                !AndroidDeviceConnect.manager.remote.isFollowing &&
                !AndroidListenTogetherManager.isGuestPlaybackLocked

        pauseOnMute.onVolumeChanged(
            muted = muted,
            enabled = Settings.shared.pauseOnMute,
            playing =
                playbackActiveForDeviceMute(
                    isPlaying = player.isPlaying.value,
                    wantsPlayback = player.wantsPlayback,
                    playbackState = player.playbackState,
                    hasSong = player.currentSong.value != null,
                    isLocalPlayback = ::ownsLocalPlayback,
                ),
            pause = player::pause,
            resume = { if (ownsLocalPlayback()) player.resume() },
        )
    }

    /** Lets the volume keys end a pause caused by muting, and drops that pause once raising the volume must not resume. */
    private suspend fun awaitVolumeRestored(): Unit =
        coroutineScope {
            launch {
                // The speaker has its own volume, so unplugging muted headphones looks like the volume was raised.
                audioBecomingNoisy(this@MusicService).first()
                pauseOnMute.cancelResume()
            }
            launch {
                combine(
                    castManager.state.map { it.isConnected },
                    AndroidDeviceConnect.manager.remote.state
                        .map { AndroidDeviceConnect.manager.remote.isFollowing },
                    AndroidListenTogetherManager.isGuestPlaybackLockedFlow,
                ) { casting, following, guest -> casting || following || guest }.first { it }
                pauseOnMute.cancelResume()
            }
            try {
                keepVolumeKeysActive()
            } catch (error: CancellationException) {
                throw error
            } catch (error: RuntimeException) {
                Timber.w(error, "Volume keys stay inactive with the screen off")
            }
        }

    private fun castNetworkAddresses(): List<InetAddress> {
        val connectivityManager = getSystemService(ConnectivityManager::class.java)
        val network = connectivityManager.activeNetwork ?: return emptyList()
        return connectivityManager
            .getLinkProperties(network)
            ?.linkAddresses
            ?.map { it.address }
            ?.filterNot { it.isAnyLocalAddress || it.isLoopbackAddress || it.isMulticastAddress }
            .orEmpty()
    }

    private fun observeCastState() {
        serviceScope.launch {
            var wasConnected = false
            var handledEndGeneration: Long? = null
            castManager.state.collect { state ->
                if (state.isConnected && pendingCastHandoffs == 0 && sleepTimerController.isAutomatic) {
                    sleepTimerController.cancel()
                }
                val keepAwake = state.isConnected && (state.isPlaying || state.isBuffering || player.playbackTransitionPending.value)
                if (keepAwake) updateCastWakeLocks(true)
                val suppressConnectionLoss = castDisconnectSuppression.onConnectionState(state.isConnected)
                val connectionLost = wasConnected && !state.isConnected && !suppressConnectionLoss
                wasConnected = state.isConnected
                if (!state.isConnected) {
                    handledEndGeneration = null
                }
                if (connectionLost) restoreLocalPlaybackAfterCast(state.positionMs, state.isPlaying)
                try {
                    if (shouldHandleCastPlaybackEnd(state, handledEndGeneration)) {
                        handledEndGeneration = state.mediaGeneration
                        // An ended track is neither playing nor buffering; stay awake while the next one resolves.
                        updateCastWakeLocks(true)
                        handlePlaybackCompletion()
                    }
                } finally {
                    updateCastWakeLocks(shouldHoldCastWakeLocks())
                }
            }
        }
    }

    private fun shouldHoldCastWakeLocks(): Boolean {
        val state = castManager.state.value
        return state.isConnected && (state.isPlaying || state.isBuffering || player.playbackTransitionPending.value)
    }

    // Cast locks span callbacks; playback state changes and onDestroy release them.
    @SuppressLint("Wakelock", "WakelockTimeout")
    private fun updateCastWakeLocks(shouldHold: Boolean) {
        if (shouldHold) {
            val wakeLock =
                castWakeLock
                    ?: getSystemService(PowerManager::class.java)
                        ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Metrolist:CastPlayback")
                        ?.apply { setReferenceCounted(false) }
                        ?.also { castWakeLock = it }
            if (wakeLock != null && !wakeLock.isHeld) {
                wakeLock.acquire()
            }
            val wifiLock =
                castWifiLock
                    ?: applicationContext
                        .getSystemService(WifiManager::class.java)
                        ?.createWifiLock(
                            // WIFI_MODE_FULL_HIGH_PERF stays active screen-off on API 29-33; API 34+ maps it to
                            // LOW_LATENCY, where PARTIAL_WAKE_LOCK + the foreground service keep polling alive.
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                            } else {
                                @Suppress("DEPRECATION")
                                WifiManager.WIFI_MODE_FULL_HIGH_PERF
                            },
                            "Metrolist:CastPlayback",
                        )?.apply { setReferenceCounted(false) }
                        ?.also { castWifiLock = it }
            if (wifiLock != null && !wifiLock.isHeld) {
                wifiLock.acquire()
            }
        } else {
            castWakeLock?.takeIf { it.isHeld }?.release()
            castWifiLock?.takeIf { it.isHeld }?.release()
        }
    }

    fun startCastDiscovery() = castManager.startDiscovery()

    fun stopCastDiscovery() = castManager.stopDiscovery()

    private fun canStartCast(): Boolean {
        val sync = AndroidDeviceConnect.manager.remote
        val guest = AndroidListenTogetherManager.isGuestPlaybackLocked
        if (!guest && !sync.isActive) return true
        sync.reportError(if (guest) DcSyncError.NOT_ALLOWED else DcSyncError.CONFLICT)
        return false
    }

    fun castTo(device: CastDevice) {
        if (!Settings.shared.castEnabled) return
        if (!canStartCast()) return
        val song = player.currentSong.value
        if (song == null) {
            castManager.showError(CastError.NO_MEDIA)
            return
        }
        val sessionId = queueCoordinator.queueSessionId
        val requestId = player.latestQueuePlaybackRequestId
        val playbackInstanceId = player.currentPlaybackInstanceId
        val selectionGeneration = castSelectionGeneration.incrementAndGet()

        fun isCurrentHandoff(): Boolean =
            castSelectionGeneration.get() == selectionGeneration &&
                isCurrentQueuePlaybackTarget(
                    sessionId,
                    queueCoordinator.queueSessionId,
                    requestId,
                    player.latestQueuePlaybackRequestId,
                    song.id,
                    player.currentSong.value?.id,
                ) && player.currentPlaybackInstanceId == playbackInstanceId
        serviceScope.launch {
            val resource = castStream(song, device.protocol)
            var handedOff = false
            try {
                if (!isCurrentHandoff()) return@launch
                if (!canStartCast()) return@launch
                if (resource == null) {
                    castManager.showError(CastError.UNSUPPORTED_STREAM)
                    return@launch
                }
                val durationMs = transitions.unclippedDurationMs
                transitions.invalidateMixForCast()
                // Cancelling a native handoff can promote the next occurrence.
                if (!isCurrentHandoff()) return@launch
                val previousCastState = castManager.state.value.takeIf { it.isConnected }
                val queue = player.queueState.value
                val entry = queue.entries.getOrNull(queue.currentIndex)
                // Removing a duplicate can change the queue key without starting a new playback request.
                val currentCast =
                    previousCastState?.takeIf {
                        entry != null && !player.queueRequestPending.value &&
                            (it.forQueueEntry(queue) != null || it.queueEntry?.song === entry.song)
                    }
                val position = currentCast?.positionMs ?: player.getRealtimePositionMs()
                val playing = previousCastState?.isPlaying ?: player.isPlaying.value
                val volume = previousCastState?.volume ?: player.volume.value
                if (previousCastState == null && playing) player.pause()
                previousCastState?.let { castDisconnectSuppression.beginReplacement() }
                handedOff = true
                pendingCastHandoffs++
                val automaticTimerSnapshot =
                    pendingCastAutomaticTimer
                        ?: sleepTimerController.state.value.takeIf { sleepTimerController.isAutomatic }
                if (pendingCastAutomaticTimer == null && automaticTimerSnapshot != null) {
                    pendingCastAutomaticTimerDeadline = sleepTimerController.activeDeadlineRealtimeMs
                    sleepTimerController.cancel()
                    pendingCastAutomaticTimer = automaticTimerSnapshot
                    pendingCastAutomaticTimerRevision = sleepTimerController.revision
                }
                val connected =
                    try {
                        castManager.cast(
                            device = device,
                            media =
                                CastMedia(
                                    song,
                                    song.previewThumbnailUrl,
                                    resource,
                                    durationMs,
                                    entry,
                                ),
                            positionMs = position,
                            autoplay = playing,
                            volume = volume,
                            shouldCommit = ::isCurrentHandoff,
                        )
                    } finally {
                        previousCastState?.let {
                            castDisconnectSuppression.finishReplacement(
                                disconnected = !castManager.state.value.isConnected,
                            )
                        }
                    }
                if (connected) {
                    pendingCastAutomaticTimer = null
                    pendingCastAutomaticTimerDeadline = null
                } else if (isCurrentHandoff()) {
                    restoreLocalPlaybackAfterCast(position, playing)
                }
            } finally {
                if (handedOff) {
                    pendingCastHandoffs--
                    // A newer local request may have reached its preload delay during the old transfer.
                    if (pendingCastHandoffs == 0) {
                        val snapshot = pendingCastAutomaticTimer
                        val deadline = pendingCastAutomaticTimerDeadline
                        pendingCastAutomaticTimer = null
                        pendingCastAutomaticTimerDeadline = null
                        val localPlaybackOwnsRoute =
                            !castManager.state.value.isConnected &&
                                !AndroidDeviceConnect.manager.remote.isFollowing &&
                                !AndroidListenTogetherManager.isGuestPlaybackLocked
                        if (snapshot != null && localPlaybackOwnsRoute &&
                            sleepTimerController.revision == pendingCastAutomaticTimerRevision
                        ) {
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
                                        sleepTimerController.cancel()
                                        media3Player?.pause()
                                    }
                                }
                            }
                        }
                        if (castManager.state.value.status == CastConnectionStatus.DISCONNECTED) {
                            transitions.invalidateMixForCast()
                        }
                    }
                } else {
                    resource?.discardCastTemporaryFile()
                }
            }
        }
    }

    private suspend fun castStream(
        song: SongItem,
        protocol: CastProtocol?,
    ): PlaybackResource? =
        resolveCastResource(
            song = song,
            protocol = protocol,
            hints = song.toAndroidContentHints(wantVideo = false),
            audioQuality = playbackAudioQuality(),
            workDirectory = File(cacheDir, "cast"),
            storedResources = {
                listOf(player.currentPlaybackResource.value, audioCacheManager.getCachedPlaybackResource(song, touch = false))
            },
            stageStoredResource = { stored, workDirectory ->
                stageAndroidStoredCastResource(stored, protocol, workDirectory)
            },
            resolver = youtubeResolver,
        )

    private suspend fun stageAndroidStoredCastResource(
        resource: PlaybackResource,
        protocol: CastProtocol?,
        workDirectory: File,
    ): PlaybackResource? {
        val url = resource.url
        if (url.startsWith("${LegacyAudioFile.SCHEME}:")) {
            val manifestPath = runCatching { URI(url).path }.getOrNull() ?: return null
            val manifest = LegacyAudioFile.fromPath(this, manifestPath) ?: return null
            val mime =
                resource.mimeType
                    ?.substringBefore(';')
                    ?.trim()
                    ?.takeIf(String::isNotEmpty) ?: return null
            if (!resource.copy(mimeType = mime).isPlayableOn(protocol)) return null
            val temp = createCastTemporaryFile(workDirectory, mime)
            return try {
                val coroutineContext = currentCoroutineContext()
                coroutineContext.ensureActive()
                val legacy = LegacyAudioFile.read(manifest)
                if (legacy.size > MAX_CAST_STAGED_BYTES || workDirectory.usableSpace <= legacy.size + MIN_CAST_FREE_BYTES) {
                    throw IOException("Insufficient space for legacy audio cast")
                }
                legacy.copyTo(temp) { coroutineContext.ensureActive() }
                coroutineContext.ensureActive()
                resource.copy(
                    url = temp.absolutePath,
                    headers = emptyMap(),
                    contentLengthBytes = temp.length(),
                    mimeType = mime,
                    clientName = "local",
                    profileId = CAST_TEMPORARY_FILE_PROFILE,
                    useRangeChunks = false,
                )
            } catch (error: Throwable) {
                deleteCastTemporaryFile(temp)
                throw error
            }
        }
        if (url.startsWith("content://", ignoreCase = true)) {
            val uri = url.toUri()
            val signal = CancellationSignal()
            val providerOperationInFlight = AtomicBoolean(true)
            var temp: File? = null
            return try {
                coroutineScope {
                    val cancellationWatcher =
                        launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                            try {
                                awaitCancellation()
                            } finally {
                                if (providerOperationInFlight.get()) signal.cancel()
                            }
                        }
                    try {
                        currentCoroutineContext().ensureActive()
                        val mime =
                            resource.mimeType
                                ?.substringBefore(';')
                                ?.trim()
                                ?.takeIf(String::isNotEmpty)
                                ?: resolveAndroidContentMimeType(uri, signal)
                                ?: return@coroutineScope null
                        if (!resource.copy(mimeType = mime).isPlayableOn(protocol)) return@coroutineScope null
                        currentCoroutineContext().ensureActive()
                        val targetFile = createCastTemporaryFile(workDirectory, mime).also { temp = it }
                        val descriptor =
                            contentResolver.openAssetFileDescriptor(uri, "r", signal) ?: run {
                                deleteCastTemporaryFile(targetFile)
                                return@coroutineScope null
                            }
                        var written = 0L
                        descriptor.use { afd ->
                            afd.createInputStream().use { source ->
                                targetFile.outputStream().buffered().use { output ->
                                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                    while (true) {
                                        currentCoroutineContext().ensureActive()
                                        val count = source.read(buffer)
                                        if (count < 0) break
                                        written += count
                                        if (written > MAX_CAST_STAGED_BYTES || workDirectory.usableSpace <= count + MIN_CAST_FREE_BYTES) {
                                            throw IOException("Insufficient space for content audio cast")
                                        }
                                        output.write(buffer, 0, count)
                                    }
                                }
                            }
                        }
                        if (written <= 0L) {
                            deleteCastTemporaryFile(targetFile)
                            return@coroutineScope null
                        }
                        resource.copy(
                            url = targetFile.absolutePath,
                            headers = emptyMap(),
                            contentLengthBytes = targetFile.length(),
                            mimeType = mime,
                            clientName = "local",
                            profileId = CAST_TEMPORARY_FILE_PROFILE,
                            useRangeChunks = false,
                        )
                    } finally {
                        providerOperationInFlight.set(false)
                        cancellationWatcher.cancel()
                    }
                }
            } catch (error: Throwable) {
                temp?.let(::deleteCastTemporaryFile)
                throw error
            }
        }
        return null
    }

    private suspend fun resolveAndroidContentMimeType(
        uri: Uri,
        signal: CancellationSignal,
    ): String? {
        // getType() takes no CancellationSignal; run on serviceScope so a cancelled queue request does not wait on a slow provider.
        val providerType =
            withTimeoutOrNull(CONTENT_METADATA_TIMEOUT_MS.milliseconds) {
                serviceScope
                    .async(Dispatchers.IO) {
                        runCatching { contentResolver.getType(uri) }.getOrNull()
                    }.await()
            }?.substringBefore(';')
                ?.trim()
                ?.takeIf(String::isNotEmpty)
        return providerType ?: inferAndroidContentMimeType(uri, signal)
    }

    private fun inferAndroidContentMimeType(
        uri: Uri,
        signal: CancellationSignal,
    ): String? {
        val displayName =
            runCatching {
                contentResolver
                    .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null, signal)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }
            }.getOrNull() ?: uri.lastPathSegment ?: return null
        return when (displayName.substringAfterLast('.', "").lowercase()) {
            "m4a", "mp4", "m4b" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            "ogg", "oga", "opus" -> "audio/ogg"
            "webm", "weba" -> "audio/webm"
            else -> null
        }
    }

    fun disconnectCast() {
        castSelectionGeneration.incrementAndGet()
        serviceScope.launch {
            val remoteState = castManager.state.value
            castDisconnectSuppression.beginExplicitDisconnect()
            try {
                castManager.disconnect()
            } finally {
                castDisconnectSuppression.finishExplicitDisconnect(
                    disconnected = !castManager.state.value.isConnected,
                )
            }
            restoreLocalPlaybackAfterCast(remoteState.positionMs, remoteState.isPlaying)
        }
    }

    private fun restoreLocalPlaybackAfterCast(
        positionMs: Long,
        resumePlayback: Boolean,
    ) {
        // Returning from Cast while the TV app is in the background must not undo its pause-on-background rule.
        val resume = resumePlayback && !shouldPauseLocalPlaybackInBackground()
        if (pendingCastHandoffs == 0) transitions.invalidateMixForCast()
        if (player.retryPendingQueuePlayback(positionMs, resume)) {
            // Reloading the Cast song locally continues the same play in listening history.
            listeningHistory.continueSessionOnRequest(player.latestQueuePlaybackRequestId)
            return
        }
        player.seekTo(positionMs, PlaybackSeekSource("queue_restore", mapOf("reason" to "cast_disconnect")))
        if (resume) player.resume() else player.pause()
    }

    fun toggleCastPlayback() = setCastPlayback(!castManager.state.value.isPlaying)

    private var castPlaybackIntent: Pair<Long, Boolean>? = null

    fun setCastPlayback(playing: Boolean) {
        // A control received while the replacement stream loads supersedes its initial autoplay setting.
        castPlaybackIntent = player.latestQueuePlaybackRequestId to playing
        serviceScope.launch { if (playing) castManager.play() else castManager.pause() }
    }

    fun stopCastPlayback() {
        serviceScope.launch { castManager.stop() }
    }

    fun seekCastTo(positionMs: Long) {
        serviceScope.launch {
            castManager.seekTo(positionMs)
            updateWidgetProgress()
        }
    }

    fun seekTo(
        positionMs: Long,
        source: PlaybackSeekSource = PlaybackSeekSource.Other,
    ) {
        if (player.currentSong.value?.isLive == true) return
        if (transitions.isCrossfading) transitions.cancelAndroidCrossfade()
        player.seekTo(positionMs, source)
    }

    fun setCastVolume(volume: Float) {
        serviceScope.launch { castManager.setVolume(volume) }
    }

    private fun observeSettingsChanges() {
        serviceScope.launch {
            snapshotFlow { Settings.shared.resumeOnBluetoothConnect }.collectLatest { enabled ->
                connectedAudioOutputs.clear()
                pendingBluetoothResume = null
                if (enabled) observeBluetoothOutputs()
            }
        }
        serviceScope.launch {
            snapshotFlow { Settings.shared.pauseOnMute }.collectLatest { enabled ->
                pauseOnMute.reset()
                if (enabled) {
                    coroutineScope {
                        launch { observeDeviceMute() }
                        launch {
                            pauseOnMute.isPausedByMute.collectLatest { paused -> if (paused) awaitVolumeRestored() }
                        }
                    }
                }
            }
        }
        serviceScope.launch {
            combine(
                player.playbackSpeed,
                player.duration,
                player.wantsPlaybackState,
                player.playbackStateFlow,
                isPlaybackLoading,
            ) { _, _, _, _, _ -> Unit }
                .combine(castManager.state.map { it.isBuffering }.distinctUntilChanged()) { _, _ -> Unit }
                .collect { syncDiscordState() }
        }
        serviceScope.launch {
            DiscordRpcManager.settingsRevision.collect { syncDiscordState() }
        }
        serviceScope.launch {
            combine(
                player.queueState,
                player.currentSong,
                queueTitle,
                queueCoordinator.explicitRadioQueue,
                AndroidListenTogetherManager.isGuestPlaybackLockedFlow,
            ) { _, _, _, _, _ -> currentDiscordPlaylistName() }
                .distinctUntilChanged()
                .collect {
                    _discordPlaylistName.value = it
                    syncDiscordState()
                }
        }
        serviceScope.launch {
            combine(
                snapshotFlow { Settings.shared.enableDiscordIntegration },
                player.isPlaying,
                listeningHistory.reportingEnabled,
                castManager.state,
            ) { enabled, playing, reporting, cast -> Triple(enabled, if (cast.isConnected) cast.isPlaying else playing, reporting) }
                .distinctUntilChanged()
                .collectLatest { (enabled, playing, reporting) ->
                    syncDiscordState()
                    if (!enabled || !playing || !reporting) {
                        return@collectLatest
                    }
                    while (isActive) {
                        delay(30_000.milliseconds)
                        syncDiscordState()
                    }
                }
        }
    }

    private fun setupNotificationChannel() {
        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat
                .Builder(PLAYBACK_NOTIFICATION_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(getString(R.string.playback_notification_channel_name))
                .build(),
        )
    }

    @SuppressLint("DiscouragedApi")
    @OptIn(UnstableApi::class)
    private fun setupMediaSession() {
        val platformBitmapLimit = MediaSession.getBitmapDimensionLimit(this)
        // Some ROMs use this integer instead of Media3's dimension resource and recycle oversized artwork.
        val romBitmapLimitId = resources.getIdentifier("config_maxBitmapSizePx", "integer", "android")
        val bitmapLimit =
            if (romBitmapLimitId == 0) {
                platformBitmapLimit
            } else {
                resources.getInteger(romBitmapLimitId).takeIf { it > 0 }?.coerceAtMost(platformBitmapLimit) ?: platformBitmapLimit
            }
        val sessionActivityPendingIntent =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).apply {
                    action = ACTION_OPEN_PLAYER
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val artworkOptions =
            BitmapFactory.Options().apply {
                // System UI crashes on bitmaps whose embedded ICC profile has no Android ColorSpace.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
            }

        val initialLikeFirst = Settings.shared.replaceSystemPreviousWithLike
        val initialButtons = createMediaButtonPreferences(initialLikeFirst)
        mediaSession =
            MediaLibrarySession
                .Builder(this, media3Player!!, AutomotiveSessionCallback())
                // Media3 reserves IDs process-wide until the previous session releases them.
                .setId("$TAG-${sessionIds.incrementAndGet()}")
                .setBitmapLoader(
                    // Media3 only caches its default loader; without this every play/pause notification update decodes the artwork again.
                    CacheBitmapLoader(
                        SizeLimitedBitmapLoader(
                            DataSourceBitmapLoader
                                .Builder(this)
                                .setBitmapFactoryOptions(artworkOptions)
                                .setMaximumOutputDimension(bitmapLimit * 2 - 1)
                                .build(),
                            bitmapLimit,
                            false,
                        ),
                    ),
                ).setCommandButtonsForMediaItems(
                    listOf(
                        CommandButton
                            .Builder(CommandButton.ICON_QUEUE_ADD)
                            .setCustomIconResId(R.drawable.ic_notification_queue_add)
                            .setDisplayName(getString(R.string.add_to_queue))
                            .setSessionCommand(MediaSessionConstants.CommandAddToQueue)
                            .setIconUri("android.resource://$packageName/${R.drawable.ic_notification_queue_add}".toUri())
                            .build(),
                    ),
                ).setSessionActivity(sessionActivityPendingIntent)
                .apply {
                    if (initialLikeFirst) {
                        setMediaButtonPreferences(initialButtons)
                    } else {
                        // Reserving the skip slots can collapse the seek bar when System UI shows the timestamps.
                        @Suppress("DEPRECATION")
                        setCustomLayout(initialButtons)
                    }
                }.build()
                .also(::addSession)
                .also { session ->
                    @Suppress("DEPRECATION")
                    val token = MediaSessionCompat.Token.fromToken(session.platformToken)
                    compatSessionToken.value = token
                }

        serviceScope.launch {
            (application as App).startup.await()
            automotiveLibrary.observeLikedSongs { count ->
                mediaSession?.notifyChildrenChanged(AutomotiveMediaIds.LIKED, count, null)
            }
        }
        serviceScope.launch {
            (application as App).startup.await()
            val startRadioLabel = getString(SharedRes.string.sharedStartRadio)
            combine(
                player.currentSong,
                SongLikeState.likedSongsFlow,
                _repeatMode,
                _shuffleModeEnabled,
                AndroidListenTogetherManager.isGuestPlaybackLockedFlow,
            ) { song, _, repeatMode, shuffle, guestLocked ->
                listOf(song?.id, song?.id?.let(SongLikeState::isLiked), repeatMode, shuffle, guestLocked)
            }.combine(snapshotFlow { Settings.shared.replaceSystemPreviousWithLike }) { state, likeFirst ->
                state to likeFirst
            }.distinctUntilChanged()
                .collect { (_, likeFirst) ->
                    val session = mediaSession ?: return@collect
                    val buttons = createMediaButtonPreferences(likeFirst, createRadioButton(startRadioLabel), createAddToPlaylistButton())
                    if (likeFirst) {
                        session.setMediaButtonPreferences(buttons)
                    } else {
                        if (session.mediaButtonPreferences.isNotEmpty()) {
                            // Clearing preferences alone leaves Media3's slot reservations in the platform extras.
                            session.setMediaButtonPreferences(emptyList())
                            session.setSessionExtras(session.sessionExtras)
                        }
                        @Suppress("DEPRECATION")
                        session.setCustomLayout(buttons)
                    }
                }
        }
    }

    private fun observePlaybackEvents() {
        serviceScope.launch {
            combine(
                player.isPlaying,
                player.wantsPlaybackState,
                player.playbackStateFlow,
                player.currentSong,
                player.duration,
            ) { _, _, _, _, _ -> Unit }.collect { AndroidDeviceConnect.manager.remote.localStateChanged() }
        }
        serviceScope.launch {
            player.currentSong.collectLatest { song ->
                updatePodcastProgress()
                if (song?.isPodcast != true) return@collectLatest
                merge(
                    player.currentPosition.map { Unit },
                    player.isPlaying.map { Unit },
                ).collect { updatePodcastProgress() }
            }
        }
        serviceScope.launch {
            observeSponsorBlockSkipping(
                currentSong = player.currentSong,
                currentPosition = player.currentPosition,
                duration = player.duration,
                isPlaying = player.isPlaying,
                enabled = snapshotFlow { Settings.shared.sponsorBlockEnabled },
                canSeek = {
                    Settings.shared.sponsorBlockEnabled && !castManager.state.value.isConnected &&
                        !AndroidListenTogetherManager.isGuestPlaybackLocked && !AndroidDeviceConnect.manager.remote.isActive
                },
                seekTo = { position ->
                    updatePendingRestorePosition(position)
                    player.seekTo(position, PlaybackSeekSource("sponsorblock"))
                },
                onSkipped = { PlaybackSnackbarEvents.emit(getString(R.string.sponsorblock_skipped)) },
            )
        }
        serviceScope.launch {
            releaseIdleTokenProvider(player.wantsPlaybackState, isPlaybackLoading, tokenProvider)
        }
        serviceScope.launch(Dispatchers.IO) {
            PlaybackNetworkStateStore.state.first { it.connected }
            streamResolver.prewarm()
        }
        serviceScope.launch {
            observeAndroidScrobbles(player) { song, playing, newPlayback ->
                // A repeated song fading into itself is a new occurrence, so its outgoing session is detached too.
                player.fadingOutSongId.value
                    ?.takeIf { it != song?.id || newPlayback }
                    ?.let { id -> player.fadingOutPlayedSampler(id)?.let { scrobbleManager.detachFadingOutSession(id, it) } }
                scrobbleManager.onPlayerStateChanged(playing, song, newPlayback)
            }
        }
        serviceScope.launch {
            player.fadingOutSongId.collect { if (it == null) scrobbleManager.finishFadingOutSession() }
        }
        serviceScope.launch {
            player.isPlaying.collectLatest { isPlaying ->
                if (isPlaying) {
                    playingAtStop = null
                    Settings.shared.pendingContinuePlayback = false
                    pauseOnMute.cancelResume()
                    queueCoordinator.retryPendingRadioBootstrap()
                }
                if (Settings.shared.enableDiscordIntegration) syncDiscordState()
            }
        }

        serviceScope.launch {
            player.currentSong.collectLatest { song ->
                videoMode.onSongChanged(song)
                if (Settings.shared.enableDiscordIntegration) syncDiscordState()
            }
        }
        serviceScope.launch {
            SongMetadataState.revision.collectLatest {
                if (Settings.shared.enableDiscordIntegration) syncDiscordState()
            }
        }

        serviceScope.launch {
            player.queuePlaybackRequests.collectLatest { request ->
                if (castManager.state.value.isConnected) updateCastWakeLocks(true)
                try {
                    playQueueRequest(request)
                } finally {
                    player.finishPlaybackTransition(request.requestId)
                    updateCastWakeLocks(shouldHoldCastWakeLocks())
                }
            }
        }

        serviceScope.launch {
            PlaybackNetworkStateStore.state.collect { network ->
                if (network.connected) {
                    player.invalidateActiveStreamForNetworkChange()
                    queueCoordinator.retryPendingRadioBootstrap()
                }
            }
        }

        serviceScope.launch {
            TokenlessStreamRenewal.observe(
                player.currentPlaybackResource,
                player.currentPosition,
                isActive = {
                    player.wantsPlayback && !player.playbackTransitionPending.value && !transitions.isCrossfading &&
                        !castManager.state.value.isConnected && !AndroidDeviceConnect.manager.remote.isFollowing
                },
            ) { resource ->
                val song = player.currentSong.value ?: return@observe false
                val instance = player.currentPlaybackInstanceId
                val request = player.latestQueuePlaybackRequestId
                val isCurrent = {
                    player.currentPlaybackInstanceId == instance && player.latestQueuePlaybackRequestId == request &&
                        player.currentPlaybackResource.value === resource && !player.playbackTransitionPending.value &&
                        !transitions.isCrossfading && !castManager.state.value.isConnected &&
                        !AndroidDeviceConnect.manager.remote.isFollowing
                }
                TokenlessStreamRenewal.renew(
                    resource,
                    player::getRealtimePositionMs,
                    isCurrent,
                    resolve = { excluded ->
                        streamResolver.resolveRemote(
                            song.id,
                            song
                                .toAndroidContentHints(wantVideo = Settings.shared.videoViewerVisible)
                                .copy(playbackClientOverrideId = null),
                            playbackAudioQuality(),
                            song,
                            refresh = true,
                            excludedProfiles = excluded,
                        )
                    },
                ) { fresh ->
                    player.prepareAndPlay(
                        song,
                        fresh,
                        positionMs = player.getRealtimePositionMs(),
                        resumePlayback = player.wantsPlayback,
                        positionMsProvider = player::getRealtimePositionMs,
                        playWhenReadyProvider = { player.wantsPlayback },
                        shouldCommit = isCurrent,
                        recoveryPlaybackInstanceId = instance,
                        seekSource = PlaybackSeekSource("recovery", mapOf("reason" to "tokenless_renewal")),
                    )
                }
            }
        }

        serviceScope.launch {
            player.streamFailure.collectLatest { request ->
                try {
                    (media3Player as? MediaSessionPlayer)?.setTerminalError(null)
                    PlaybackNetworkRecovery.untilResumed(
                        positionMs = player::getRealtimePositionMs,
                        keepStream = { player.keepResumedStream(request.failure) },
                    ) { handleStreamFailure(request.failure, request.freshAudioSession) }
                } finally {
                    player.finishPlaybackRecovery(request.transitionId)
                }
            }
        }

        serviceScope.launch {
            player.onEOFPlaybackInstance.collect(::handlePlaybackCompletion)
        }
        serviceScope.launch {
            combine(player.currentSong, player.currentPlaybackResource) { _, _ ->
                player.currentSong.value to player.currentPlaybackResource.value
            }.distinctUntilChanged().collect { (song, resource) ->
                when {
                    song == null -> {
                        PlaybackErrorReporter.clearActivePlayback()
                    }

                    resource?.videoId == song.id -> {
                        PlaybackErrorReporter.setActivePlayback(song, resource)
                    }

                    resource != null -> {
                        PlaybackEventLog.warn(
                            PlaybackEventKind.PLAYER,
                            "Android playback media and metadata IDs differ.",
                            videoId = resource.videoId,
                            details =
                                mapOf(
                                    "mediaId" to resource.videoId,
                                    "metadataId" to song.id,
                                    "queueRequestId" to player.latestQueuePlaybackRequestId.toString(),
                                    "playbackInstanceId" to player.currentPlaybackInstanceId.toString(),
                                    "isPlaying" to player.isPlaying.value.toString(),
                                    "transitionPending" to player.playbackTransitionPending.value.toString(),
                                ),
                        )
                    }
                }
            }
        }
        transitions.observe(sleepTimerController)
        serviceScope.launch {
            combine(
                _repeatMode,
                sleepTimerController.state.map { it.stopAfterCurrentSong }.distinctUntilChanged(),
                AndroidListenTogetherManager.isGuestPlaybackLockedFlow,
                AndroidDeviceConnect.manager.remote.state
                    .map { it.sessionId != null }
                    .distinctUntilChanged(),
            ) { mode, stopAfterCurrent, guestLocked, deviceConnectActive ->
                mode == Player.REPEAT_MODE_ONE && !stopAfterCurrent && !guestLocked && !deviceConnectActive
            }.distinctUntilChanged().collect { repeatOne ->
                player.setRepeatOne(repeatOne)
            }
        }
        serviceScope.launch {
            player.repeatLoopCount.drop(1).collect {
                flushPodcastProgress()
                savePlaybackState()
                if (Settings.shared.enableDiscordIntegration) syncDiscordState()
            }
        }
        queueCoordinator.observeSoundProof {
            clearPersistedPlaybackState()
            if (castManager.state.value.isConnected) stopCastPlayback()
        }
        queueCoordinator.observeAutoLoadMore()
        serviceScope.launch {
            combine(
                player.currentPosition
                    .map {
                        it >= HEALTHY_PLAYBACK_THRESHOLD_MS
                    }.distinctUntilChanged(),
                player.currentPlaybackResource,
                player.currentSong,
            ) { healthy, resource, song ->
                Triple(healthy, resource, song)
            }.collectLatest { (healthy, resource, song) ->
                val requestId = player.latestQueuePlaybackRequestId
                if (
                    healthy &&
                    resource != null &&
                    song != null &&
                    requestId !in healthyQueueRequestIds
                ) {
                    consecutiveFailureSkips = 0
                    healthyQueueRequestIds += requestId
                    while (healthyQueueRequestIds.size > MAX_HEALTHY_REQUEST_HISTORY) {
                        healthyQueueRequestIds.remove(healthyQueueRequestIds.first())
                    }
                    withContext(Dispatchers.IO) {
                        streamResolver.reportPlaybackSuccess(
                            profileId = resource.profileId,
                            hints = song.toAndroidContentHints(wantVideo = Settings.shared.videoViewerVisible),
                        )
                    }
                }
            }
        }
    }

    private fun publishTerminalPlaybackError(error: Throwable?) {
        val code = automotivePlaybackErrorCode(error)
        val needsLogin = code == PlaybackException.ERROR_CODE_AUTHENTICATION_EXPIRED
        player.pause()
        val extras =
            Bundle().apply {
                if (needsLogin) {
                    putString(MediaConstants.EXTRAS_KEY_ERROR_RESOLUTION_ACTION_LABEL_COMPAT, getString(R.string.sign_in))
                    putParcelable(
                        MediaConstants.EXTRAS_KEY_ERROR_RESOLUTION_ACTION_INTENT_COMPAT,
                        PendingIntent.getActivity(
                            this@MusicService,
                            0,
                            Intent(this@MusicService, MainActivity::class.java).setAction(Intent.ACTION_APPLICATION_PREFERENCES),
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                        ),
                    )
                }
            }
        val message = getString(if (needsLogin) R.string.sign_in_to_youtube_music else R.string.playback_unable_to_play_queued_track)
        (media3Player as? MediaSessionPlayer)?.setTerminalError(PlaybackException(message, error, code, extras))
    }

    private fun skipsFailedSongs(
        networkConnected: Boolean = PlaybackNetworkStateStore.current.connected,
        wantsPlayback: Boolean = player.wantsPlayback,
    ): Boolean =
        shouldSkipAfterPlaybackFailure(
            autoSkipNextOnError = Settings.shared.autoSkipNextOnError,
            wantsPlayback = wantsPlayback,
            networkConnected = networkConnected,
            repeatOne = repeatMode.value == Player.REPEAT_MODE_ONE,
            stopsAfterCurrentSong = sleepTimerController.isStopAfterCurrentSong,
        )

    private fun canSkipFailedTrack(): Boolean {
        val remote = AndroidDeviceConnect.manager.remote
        if (AndroidListenTogetherManager.isGuestPlaybackLocked || remote.isFollowing) return false
        if (remote.isActive) return remote.canSkipFailedTrack
        // A song the last skip did not start was chosen by the user or reached by finishing another one.
        return player.latestQueuePlaybackRequestId != failureSkipRequestId || consecutiveFailureSkips < MAX_CONSECUTIVE_FAILURE_SKIPS
    }

    private fun hasSongAfterCurrent(): Boolean =
        player.currentMediaItemIndex.value < player.songQueue.value.lastIndex || Settings.shared.autoLoadMore ||
            queueCoordinator.playlistPage?.hasMore == true || repeatMode.value == Player.REPEAT_MODE_ALL

    private suspend fun skipFailedTrackOrStop(
        error: Throwable?,
        skips: Boolean = skipsFailedSongs(),
    ) {
        val remote = AndroidDeviceConnect.manager.remote
        if (remote.isActive && !remote.isFollowing) {
            // The session owns the queue, so it decides what follows and tells the controllers.
            remote.playbackFailed { skips }
            syncPlayback.onTargetTrackFailed()
            player.pause()
            return
        }
        if (!skips || !canSkipFailedTrack()) {
            publishTerminalPlaybackError(error)
            return
        }
        val requestId = player.latestQueuePlaybackRequestId
        val playbackInstanceId = player.currentPlaybackInstanceId
        if (requestId != failureSkipRequestId) consecutiveFailureSkips = 0
        consecutiveFailureSkips++
        // A terminal error would idle the session while the next track plays and drop its notification.
        advanceQueueAfterCurrent()
        failureSkipRequestId = player.latestQueuePlaybackRequestId
        if (failureSkipRequestId == requestId && player.currentPlaybackInstanceId == playbackInstanceId) {
            // The queue has no other song to move to.
            publishTerminalPlaybackError(error)
        }
    }

    /** Rebuilding the decoder would read the same bad samples from a saved file again, so its song is streamed instead. */
    private fun savedAudioRecoveryCategory(
        category: PlaybackFailureCategory,
        song: SongItem,
        resource: PlaybackResource?,
    ): PlaybackFailureCategory =
        if (category == PlaybackFailureCategory.DECODER && PlaybackNetworkStateStore.current.connected &&
            !song.isLocal && resource?.profileId == CACHED_AUDIO_PROFILE_ID
        ) {
            PlaybackFailureCategory.UNKNOWN
        } else {
            category
        }

    /** Drops saved audio the player could not parse, and returns whether [resource] was such a file. */
    private suspend fun dropCorruptAudio(
        videoId: String,
        resource: PlaybackResource?,
        error: Throwable?,
    ): Boolean {
        if (!isMalformedAudioFailure(error)) return false
        DirectPlaybackCache.discard(resource?.videoId ?: videoId)
        if (!isCorruptCachedAudioFailure(resource, error)) return false
        val removed = audioCacheManager.removeCorruptCache(videoId)
        PlaybackEventLog.warn(
            PlaybackEventKind.RECOVERY,
            "Android cached audio was corrupt or incomplete.",
            videoId = videoId,
            details = mapOf("cacheRemoved" to removed.toString()),
            error = error,
        )
        return true
    }

    private suspend fun handleStreamFailure(
        failure: PlaybackFailure,
        freshAudioSession: Boolean = false,
    ) {
        Timber.tag(TAG).e("Playback failure stage=%s category=%s", failure.stage, failure.category)
        val song = player.currentSong.value ?: return
        val videoId = failure.videoId ?: song.id
        val failedPlaybackInstanceId = failure.playbackInstanceId ?: return
        val queueRequestId = player.latestQueuePlaybackRequestId
        if (
            videoId != song.id ||
            failedPlaybackInstanceId != player.currentPlaybackInstanceId
        ) {
            return
        }
        val completedBefore = player.playbackCompletedAtEof

        // A song whose last moments are missing can finish during its recovery, which leaves nothing to recover.
        fun isCurrentRecovery() =
            player.currentPlaybackInstanceId == failedPlaybackInstanceId &&
                player.latestQueuePlaybackRequestId == queueRequestId && player.currentSong.value?.id == videoId &&
                (completedBefore || !player.playbackCompletedAtEof)
        if (freshAudioSession) {
            val resource = player.currentPlaybackResource.value ?: return
            if (transitions.crossfadeState.value != null || videoMode.isVideoModeResolving.value) return
            transitions.cancelNextTrackPreload()
            val previousSessionId = player.getAudioSessionId()
            val recovered =
                try {
                    player.prepareAndPlay(
                        song = song,
                        resource = resource,
                        positionMs = player.getRealtimePositionMs(),
                        resumePlayback = player.wantsPlayback,
                        positionMsProvider = player::getRealtimePositionMs,
                        playWhenReadyProvider = { player.wantsPlayback },
                        shouldCommit = {
                            isCurrentRecovery() && player.currentPlaybackResource.value === resource &&
                                transitions.crossfadeState.value == null && !videoMode.isVideoModeResolving.value
                        },
                        recoveryPlaybackInstanceId = failedPlaybackInstanceId,
                        freshAudioSession = true,
                        seekSource = PlaybackSeekSource("recovery", mapOf("reason" to failure.message)),
                    )
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    PlaybackEventLog.warn(PlaybackEventKind.RECOVERY, "Android Bluetooth output replacement failed.", error = error)
                    false
                }
            PlaybackEventLog.info(
                PlaybackEventKind.RECOVERY,
                "Android Bluetooth output replacement finished.",
                videoId = videoId,
                details =
                    mapOf(
                        "recovered" to recovered.toString(),
                        "previousAudioSessionId" to previousSessionId.toString(),
                        "audioSessionId" to player.getAudioSessionId().toString(),
                        "playbackPositionMs" to player.getRealtimePositionMs().toString(),
                    ),
            )
            return
        }
        val connected = PlaybackNetworkStateStore.current.connected
        val corruptSavedAudio = dropCorruptAudio(videoId, player.currentPlaybackResource.value, failure.cause)
        // Without a connection nothing can replace a corrupt file, so the queue moves on instead of waiting.
        val canRecover = PlaybackRecoveryPolicy.canRecover(failure) && (connected || !corruptSavedAudio)
        transitions.cancelAndroidCrossfade()
        transitions.cancelNextTrackPreload()
        if (!canRecover) {
            failure.cause?.let { cause ->
                PlaybackErrorReporter.report(
                    cause,
                    PlaybackErrorContext(stage = failure.stage, videoId = videoId, recovered = false, song = song),
                )
            }
            player.finishInterruptedPlayback(failedPlaybackInstanceId, failure.playbackPositionMs)
            skipFailedTrackOrStop(failure.cause, skipsFailedSongs(networkConnected = connected || corruptSavedAudio))
            return
        }

        if (streamRecoveryVideoId != videoId) {
            streamRecoveryVideoId = videoId
            streamRecoveryBudget = PlaybackRecoveryBudget.starting(SystemClock.elapsedRealtime())
        }

        var failedResource = player.currentPlaybackResource.value
        var hints = song.toAndroidContentHints(wantVideo = failedResource?.hasVideo ?: Settings.shared.videoViewerVisible)
        var lastFailure = failure.cause ?: IllegalStateException(failure.message)
        var lastHttpStatusCode =
            failure.httpStatusCode ?: lastFailure.findMedia3HttpStatusCode() ?: lastFailure.findPlaybackHttpStatusCode()
        var failureCategory =
            failure.category.takeUnless { it == PlaybackFailureCategory.UNKNOWN }
                ?: lastHttpStatusCode?.let(PlaybackFailureClassifier::fromHttpStatus)
                ?: lastFailure.media3PlaybackFailureCategory()
        failureCategory = savedAudioRecoveryCategory(failureCategory, song, failedResource)
        val excludedProfiles = mutableSetOf<String>()
        var budget =
            (streamRecoveryBudget ?: PlaybackRecoveryBudget.starting(SystemClock.elapsedRealtime()))
                .forPlaybackFailure(failure.playbackPositionMs, SystemClock.elapsedRealtime(), failureCategory)
        var retryNetworkResource = true
        PlaybackEventLog.warn(
            kind = PlaybackEventKind.RECOVERY,
            message = "Android playback recovery started.",
            videoId = videoId,
            clientName = failedResource?.clientName,
            profileId = failedResource?.profileId,
            details = failure.toPlaybackLogDetails(),
            error = failure.cause,
        )
        while (
            failureCategory != PlaybackFailureCategory.NETWORK &&
            budget.canStart(SystemClock.elapsedRealtime()) &&
            isCurrentRecovery()
        ) {
            val decision =
                PlaybackRecoveryPolicy.decide(
                    category = failureCategory,
                    budget = budget,
                    nowMs = SystemClock.elapsedRealtime(),
                    resource = failedResource,
                    positionMs = failure.playbackPositionMs,
                )
            budget = decision.budget
            if (decision.action == PlaybackRecoveryAction.NONE) break
            PlaybackEventLog.info(
                kind = PlaybackEventKind.RECOVERY,
                message = "Trying Android playback recovery action ${decision.action}.",
                videoId = videoId,
                clientName = failedResource?.clientName,
                profileId = failedResource?.profileId,
                details =
                    mapOf(
                        "recoveryAction" to decision.action.name,
                        "failureCategory" to failureCategory.name,
                        "httpStatus" to (lastHttpStatusCode?.toString() ?: "unknown"),
                        "attemptsRemaining" to budget.attemptsRemaining.toString(),
                        "requestsRemaining" to budget.requestsRemaining.toString(),
                    ),
            )

            failedResource
                ?.takeIf {
                    decision.action != PlaybackRecoveryAction.RELOAD_PLAYER_CONFIG && (
                        decision.action == PlaybackRecoveryAction.RETRY_CLIENT ||
                            failureCategory == PlaybackFailureCategory.CDN_FORBIDDEN ||
                            failureCategory == PlaybackFailureCategory.SABR_PROTOCOL ||
                            failureCategory == PlaybackFailureCategory.SABR_ATTESTATION
                    )
                }?.let { resource ->
                    streamResolver.reportPlaybackFailure(
                        videoId = videoId,
                        clientName = resource.clientName,
                        responseCode = lastHttpStatusCode ?: lastFailure.findPlaybackHttpStatusCode(),
                        profileId = resource.profileId,
                        hints = hints,
                        category = failureCategory,
                    )
                    if (failureCategory != PlaybackFailureCategory.URL_EXPIRED) {
                        excludedProfiles += resource.profileId
                    }
                }

            // Music video streams fail in ways their audio does not, so the last request asks for the audio alone.
            if (budget.requestsRemaining <= 1 && hints.wantVideo) hints = song.toAndroidContentHints(wantVideo = false)
            val recoveryResource =
                recoverPlaybackResource(
                    streamResolver = streamResolver,
                    retryNetworkResource = retryNetworkResource,
                    now = Clock.System.now(),
                    action = decision.action,
                    currentResource = failedResource,
                    failure = lastFailure,
                    videoId = videoId,
                    hints = hints,
                    sourceSong = song,
                    budget = budget,
                    positionMs = failure.playbackPositionMs,
                    excludedProfiles = excludedProfiles,
                    category = failureCategory,
                )
            if (decision.action == PlaybackRecoveryAction.INVALIDATE_NETWORK) retryNetworkResource = false
            budget = recoveryResource.budget
            streamRecoveryBudget = budget
            val freshResource = recoveryResource.resource
            if (freshResource == null) {
                lastFailure = recoveryResource.failure ?: lastFailure
                val resolveFailureCategory = lastFailure.media3PlaybackFailureCategory()
                // A configuration retry with no playable response still needs the rejected stream's fallback.
                if (decision.action != PlaybackRecoveryAction.RELOAD_PLAYER_CONFIG ||
                    resolveFailureCategory != PlaybackFailureCategory.PLAYABILITY
                ) {
                    lastHttpStatusCode = lastFailure.findMedia3HttpStatusCode() ?: lastFailure.findPlaybackHttpStatusCode()
                    failureCategory = resolveFailureCategory
                }
                continue
            }

            var prepareFailure: Throwable? = null
            val recovered =
                player.prepareAndPlay(
                    song = song,
                    resource = freshResource,
                    positionMs = player.getRealtimePositionMs(),
                    resumePlayback = player.wantsPlayback,
                    positionMsProvider = player::getRealtimePositionMs,
                    playWhenReadyProvider = { player.wantsPlayback },
                    shouldCommit = ::isCurrentRecovery,
                    onPrepareFailure = { prepareFailure = it },
                    recoveryPlaybackInstanceId = failedPlaybackInstanceId,
                    seekSource = PlaybackSeekSource("recovery", mapOf("reason" to failure.stage, "category" to failure.category.name)),
                )
            if (recovered) {
                videoMode.onQueuePlaybackStarted(song, freshResource.hasVideo, freshResource)
                PlaybackEventLog.info(
                    kind = PlaybackEventKind.RECOVERY,
                    message = "Android playback recovered.",
                    videoId = videoId,
                    clientName = freshResource.clientName,
                    profileId = freshResource.profileId,
                    details =
                        mapOf(
                            "recoveryAction" to decision.action.name,
                            "playbackPositionMs" to failure.playbackPositionMs.toString(),
                            "transport" to if (freshResource.isSabr) "SABR" else "Direct",
                        ),
                )
                return
            }

            failedResource = freshResource
            hints = song.toAndroidContentHints(wantVideo = freshResource.hasVideo)
            lastFailure = prepareFailure ?: IllegalStateException("Refreshed stream could not be prepared")
            lastHttpStatusCode = lastFailure.findMedia3HttpStatusCode() ?: lastFailure.findPlaybackHttpStatusCode()
            failureCategory =
                lastHttpStatusCode?.let(PlaybackFailureClassifier::fromHttpStatus)
                    ?: lastFailure.media3PlaybackFailureCategory()
            if (PlaybackRecoveryPolicy.requiresFreshUrl(failureCategory)) {
                budget =
                    budget.forPlaybackFailure(
                        failure.playbackPositionMs,
                        SystemClock.elapsedRealtime(),
                        failureCategory,
                        duringRecovery = true,
                    )
            }
        }

        val networkFailure = PlaybackNetworkRecovery.handles(failure, failureCategory)
        if (networkFailure) {
            val recovered =
                PlaybackNetworkRecovery.recover(
                    isCurrent = ::isCurrentRecovery,
                    connected = { PlaybackNetworkStateStore.current.connected },
                    wantsPlayback = { player.wantsPlayback },
                    positionMs = player::getRealtimePositionMs,
                    onReconnecting = { isReconnecting.value = it },
                    connectedStallLimitMs = {
                        if (skipsFailedSongs() && canSkipFailedTrack() && hasSongAfterCurrent()) {
                            PlaybackNetworkRecovery.START_STALL_LIMIT_MS
                        } else {
                            PlaybackNetworkRecovery.INTERRUPTED_STALL_LIMIT_MS
                        }
                    },
                    stateChanges = merge(player.wantsPlaybackState.map { Unit }, PlaybackNetworkStateStore.state.map { Unit }),
                ) {
                    val recoveryContext = currentCoroutineContext()
                    try {
                        streamResolver.invalidateNetworkScope(PlaybackNetworkStateStore.current)
                        val excluded =
                            excludedProfiles +
                                PlaybackRecoveryPolicy.recoveryExclusions(failureCategory, failedResource, failure.playbackPositionMs)
                        val fresh =
                            withContext(Dispatchers.IO) {
                                streamResolver.resolveRemote(
                                    videoId,
                                    if (excluded.isEmpty()) hints else hints.copy(playbackClientOverrideId = null),
                                    playbackAudioQuality(),
                                    sourceSong = song,
                                    refresh = true,
                                    excludedProfiles = excluded,
                                )
                            }
                        val committed =
                            player.prepareAndPlay(
                                song = song,
                                resource = fresh,
                                positionMs = player.getRealtimePositionMs(),
                                resumePlayback = player.wantsPlayback,
                                positionMsProvider = player::getRealtimePositionMs,
                                playWhenReadyProvider = { player.wantsPlayback },
                                shouldCommit = { recoveryContext.isActive && isCurrentRecovery() },
                                onPrepareFailure = { error ->
                                    error?.let { lastFailure = it }
                                    hints = song.toAndroidContentHints(wantVideo = fresh.hasVideo)
                                },
                                recoveryPlaybackInstanceId = failedPlaybackInstanceId,
                                seekSource =
                                    PlaybackSeekSource(
                                        "recovery",
                                        mapOf("reason" to failure.stage, "category" to failure.category.name),
                                    ),
                            )
                        if (committed) videoMode.onQueuePlaybackStarted(song, fresh.hasVideo, fresh)
                        committed
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        lastFailure = error
                        false
                    }
                }
            if (recovered) {
                streamRecoveryBudget =
                    PlaybackRecoveryBudget
                        .starting(
                            SystemClock.elapsedRealtime(),
                        ).copy(
                            urlRefreshesRemaining = budget.urlRefreshesRemaining,
                            playerConfigReloaded = budget.playerConfigReloaded,
                        )
                return
            }
        }

        if (isCurrentRecovery()) {
            Timber.tag(TAG).e("Stream recovery exhausted type=%s", lastFailure::class.simpleName)
            PlaybackErrorReporter.report(
                lastFailure,
                PlaybackErrorContext(
                    stage = "stream_retry_exhausted",
                    videoId = videoId,
                    clientName = failedResource?.clientName,
                    profileId = failedResource?.profileId,
                    recovered = false,
                    song = song,
                    resource = failedResource,
                ),
            )
            PlaybackEventLog.error(
                kind = PlaybackEventKind.RECOVERY,
                message = "Android playback recovery exhausted.",
                videoId = videoId,
                clientName = failedResource?.clientName,
                profileId = failedResource?.profileId,
                details =
                    mapOf(
                        "failureCategory" to failureCategory.name,
                        "httpStatus" to (lastHttpStatusCode?.toString() ?: "unknown"),
                        "attemptsRemaining" to budget.attemptsRemaining.toString(),
                        "requestsRemaining" to budget.requestsRemaining.toString(),
                    ),
                error = lastFailure,
            )
            player.finishInterruptedPlayback(failedPlaybackInstanceId, player.getRealtimePositionMs())
            streamRecoveryBudget = null
            skipFailedTrackOrStop(lastFailure)
        }
    }

    private suspend fun playQueueRequest(
        request: QueuePlaybackRequest,
        stagedShouldCommit: (() -> Boolean)? = null,
    ): Boolean {
        playbackBenchmark.cancel()
        (media3Player as? MediaSessionPlayer)?.setTerminalError(null)
        transitions.cancelAndroidCrossfade()
        transitions.cancelNextTrackPreload()
        val remoteState = castManager.state.value.takeIf { it.isConnected }
        videoMode.clearVideoMode(resetViewerPreference = false)
        val sessionId = queueCoordinator.queueSessionId

        fun isCurrentRequest(
            queueSongId: String = request.song.id,
            expectedWantVideo: Boolean? = null,
        ): Boolean =
            if (stagedShouldCommit == null) {
                isCurrentQueueRequest(sessionId, request, queueSongId, expectedWantVideo)
            } else {
                stagedShouldCommit() &&
                    (
                        expectedWantVideo == null ||
                            isQueuePlaybackModeCurrent(
                                song = request.song,
                                requestedWantVideo = expectedWantVideo,
                                currentVideoViewerVisible = Settings.shared.videoViewerVisible,
                                videoPlaybackEnabled = Settings.shared.musicVideoPlaybackEnabled,
                            )
                    )
            }
        if (request.song.isPodcast) finalPodcastWrite?.join()
        podcastProgress.flush()?.join()
        if (stagedShouldCommit == null && !isCurrentRequest()) return false
        val requestedPosition =
            if (stagedShouldCommit == null) queueCoordinator.takeRestorePosition(request.positionMs) else request.positionMs
        val targetPosition =
            withContext(Dispatchers.IO) {
                PodcastLibrary.resumePosition(
                    database,
                    request.song,
                    requestedPosition.takeIf {
                        it > 0L || AndroidListenTogetherManager.isGuestPlaybackLocked || AndroidDeviceConnect.manager.remote.isActive
                    },
                )
            }
        if (!isCurrentRequest()) return false
        if (remoteState != null) {
            val resource = withQueueLoading(isPlaybackLoading = true) { castStream(request.song, remoteState.device?.protocol) }

            fun remoteAutoplay(): Boolean =
                castPlaybackIntent?.takeIf { it.first == request.requestId }?.second
                    ?: request.castAutoplay
                    ?: (remoteState.isPlaying || remoteState.hasEnded)
            var handedOff = false
            val replacementResult =
                try {
                    if (!isCurrentRequest()) return false
                    if (resource == null) castManager.showError(CastError.UNSUPPORTED_STREAM)
                    routeCastQueueReplacement(
                        suppression = castDisconnectSuppression,
                        isCurrentRequest = { isCurrentRequest() },
                        isConnected = { castManager.state.value.isConnected },
                        replace = {
                            if (resource == null) {
                                false
                            } else {
                                handedOff = true
                                castManager.replaceMedia(
                                    media =
                                        CastMedia(
                                            request.song,
                                            request.song.previewThumbnailUrl,
                                            resource,
                                            player.duration.value,
                                            player.queueState.value.let { it.entries.getOrNull(it.currentIndex) },
                                        ),
                                    positionMs = targetPosition,
                                    autoplay = remoteAutoplay(),
                                    volume = remoteState.volume,
                                    shouldCommit = { isCurrentRequest() },
                                )
                            }
                        },
                        disconnect = { castManager.disconnect() },
                        onFailure = { error ->
                            Timber.tag(TAG).w("Cast queue replacement failed type=%s", error::class.simpleName)
                        },
                    )
                } finally {
                    if (!handedOff) resource?.discardCastTemporaryFile()
                }
            when (replacementResult) {
                CastQueueReplacementResult.REMOTE -> {
                    streamRecoveryVideoId = null
                    streamRecoveryBudget = null
                    if ((!queueCoordinator.isFiniteQueue || Settings.shared.autoLoadMore) &&
                        queueCoordinator.recommendationBootstrapJob == null
                    ) {
                        bootstrapRecommendations(queueCoordinator.recommendationSeedSongId ?: request.song.id)
                    }
                    return true
                }

                CastQueueReplacementResult.STALE -> {
                    return false
                }

                CastQueueReplacementResult.LOCAL -> {
                    player.setPendingPlaybackIntent(request.requestId, remoteAutoplay())
                }
            }
        }
        if (!PlaybackNetworkStateStore.current.connected && !request.song.isLocal &&
            !request.song.id.startsWith("local_") &&
            audioCacheManager.getCachedPlaybackResource(request.song, touch = false) == null &&
            request.song.id !in sessionPreCachedSongIds(setOf(request.song.id))
        ) {
            if (stagedShouldCommit != null) return false
            if (!player.wantsPlayback || followsRemoteQueue() || offlineQueueTarget(request) != null) {
                skipUnavailableOfflineSong(sessionId, request)
                return false
            }
        }
        val wantVideo =
            shouldRequestQueueVideo(
                isVideoSong = request.song.isVideoSong,
                isVideoModeActive = Settings.shared.videoViewerVisible,
                videoPlaybackEnabled = Settings.shared.musicVideoPlaybackEnabled,
                isLocal = request.song.isLocal || request.song.id.startsWith("local_"),
                isPodcast = request.song.isPodcast,
            )
        PlaybackEventLog.info(
            PlaybackEventKind.QUEUE,
            "Android queue playback requested.",
            videoId = request.song.id,
            details =
                request.song.toPlaybackLogDetails() +
                    mapOf(
                        "wantVideo" to wantVideo.toString(),
                        "videoViewerVisible" to Settings.shared.videoViewerVisible.toString(),
                        "queueRequestId" to request.requestId.toString(),
                        "playbackPositionMs" to targetPosition.toString(),
                    ),
        )
        val sourceSong = SongMetadataState.apply(request.song)
        val sync = AndroidDeviceConnect.manager.remote
        val syncSessionId = sync.state.value.sessionId
        val syncQueueRevision = sync.queueRevision
        val syncTrackRevision = sync.trackRevision
        var playbackSong = request.song
        var playbackPosition = targetPosition
        var requestHandledBySync = false

        fun canCommitSelection(): Boolean =
            isCurrentRequest(expectedWantVideo = wantVideo) &&
                canCommitAudioTrackSelection(
                    sourceSongId = sourceSong.id,
                    selectedSongId = playbackSong.id,
                    deviceConnectActive = sync.isActive,
                    listenTogetherGuestPlaybackLocked = AndroidListenTogetherManager.isGuestPlaybackLocked,
                )
        var errorReason: String? = null
        var playbackFailure: Throwable? = null
        var urlRecoveryBudget: PlaybackRecoveryBudget? = null

        suspend fun startOnce(): Boolean {
            val cachedAudio =
                if (!wantVideo && sourceSong.canSwitchToAudioTrack) {
                    audioCacheManager.getCachedPlaybackResource(sourceSong)
                } else {
                    null
                }
            val selection =
                resolveAndroidAudioTrackSelection(
                    sourceSong = sourceSong,
                    positionMs = targetPosition,
                    wantVideo = wantVideo,
                    cachedAudio = cachedAudio,
                    allowCounterpartLookup =
                        canSwapToAudioCounterpart(
                            videoPlaybackEnabled = Settings.shared.musicVideoPlaybackEnabled,
                            networkConnected = PlaybackNetworkStateStore.current.connected,
                            guestPlaybackLocked = AndroidListenTogetherManager.isGuestPlaybackLocked,
                            mixed = player.isMixing(sourceSong),
                        ),
                    isCounterpartAllowed = { !BlockedContent.isBlocked(it) && !SoundProof.matches(it) },
                    resolveMusicTrack = musicVideoResolver::resolveMusicTrack,
                )
            playbackSong =
                if (selection.song.id == sourceSong.id) {
                    selection.song
                } else {
                    selection.song.copy(
                        originalQueueItemId = sourceSong.originalQueueItemId ?: sourceSong.id,
                        playlistOccurrenceId = sourceSong.playlistOccurrenceIdentity(),
                    )
                }
            playbackPosition = selection.positionMs
            if (!isCurrentRequest(expectedWantVideo = wantVideo)) return false
            if (sync.isActive && playbackSong.id != sourceSong.id) {
                requestHandledBySync = true
                return sync.intercept(
                    DcPlaybackCommand(
                        DcPlaybackAction.REPLACE_CURRENT,
                        songs = listOf(playbackSong),
                        positionMs = playbackPosition,
                        expectedTrackRevision = syncTrackRevision,
                    ),
                    expectedQueueRevision = syncQueueRevision,
                    expectedSessionId = syncSessionId,
                )
            }
            var hints = playbackSong.toAndroidContentHints(wantVideo = wantVideo)
            var resolveBudget = PlaybackRecoveryBudget.starting(SystemClock.elapsedRealtime())
            val resolveTimeoutMessage = getString(Res.string.playback_unable_to_play_queued_track)

            suspend fun resolveWithinBudget(video: Boolean = wantVideo): PlaybackFetchResult =
                withQueuePlaybackResolveDeadline(resolveBudget.deadlineAtMs, SystemClock::elapsedRealtime) {
                    fetchPlaybackResource(playbackSong, wantVideo = video)
                } ?: PlaybackFetchResult(
                    errorReason = resolveTimeoutMessage,
                    failure = TimeoutException("Queue stream resolution exceeded its deadline"),
                )
            var result =
                selection.cachedAudio?.let { PlaybackFetchResult(resource = it) }
                    ?: resolveWithinBudget()
            if (result.resource == null && result.failure != null && wantVideo) {
                try {
                    cachedAudioResource(wantVideo = true, videoResolutionFailed = true) {
                        audioCacheManager.getCachedPlaybackResource(playbackSong)
                    }?.let { result = PlaybackFetchResult(resource = it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
            while (
                result.resource == null &&
                result.failure != null &&
                PlaybackNetworkStateStore.current.connected &&
                resolveBudget.canStart(SystemClock.elapsedRealtime())
            ) {
                if (!canCommitSelection()) return false
                val category = PlaybackFailureClassifier.fromThrowable(result.failure)
                val decision =
                    PlaybackRecoveryPolicy.decide(
                        category = category,
                        budget = resolveBudget,
                        nowMs = SystemClock.elapsedRealtime(),
                    )
                resolveBudget = decision.budget
                if (decision.action == PlaybackRecoveryAction.NONE) break

                delay(QUEUE_RESOLVE_RETRY_DELAY_MS.milliseconds)
                if (!canCommitSelection()) return false
                result =
                    if (decision.action == PlaybackRecoveryAction.RETRY_SAME_URL ||
                        decision.action == PlaybackRecoveryAction.REBUILD_RENDERER
                    ) {
                        resolveWithinBudget()
                    } else {
                        val recovery =
                            withQueuePlaybackResolveDeadline(resolveBudget.deadlineAtMs, SystemClock::elapsedRealtime) {
                                recoverPlaybackResource(
                                    streamResolver = streamResolver,
                                    retryNetworkResource = false,
                                    now = Clock.System.now(),
                                    action = decision.action,
                                    currentResource = null,
                                    videoId = playbackSong.id,
                                    hints = hints,
                                    sourceSong = playbackSong,
                                    budget = resolveBudget,
                                    category = category,
                                )
                            } ?: RecoveryResourceResult(
                                resource = null,
                                budget = resolveBudget.consumeRequest(),
                                failure =
                                    TimeoutException(
                                        "Queue stream recovery exceeded its deadline during ${decision.action}",
                                    ).apply { initCause(result.failure) },
                            )
                        resolveBudget = recovery.budget
                        PlaybackFetchResult(
                            resource = recovery.resource,
                            failure = recovery.failure,
                            errorReason =
                                recovery.failure?.let {
                                    getString(
                                        it.playbackErrorResource(Settings.shared.innerTubeCookie.isNotBlank()),
                                    )
                                }
                                    ?: resolveTimeoutMessage,
                        )
                    }
            }
            if (result.resource == null) {
                fallbackToOriginalAudioSelection(sourceSong, playbackSong, targetPosition, cachedAudio)?.let { fallback ->
                    playbackSong = fallback.song
                    playbackPosition = fallback.positionMs
                    hints = playbackSong.toAndroidContentHints(wantVideo = false)
                    result = fallback.cachedAudio?.let { PlaybackFetchResult(resource = it) } ?: resolveWithinBudget(video = false)
                }
            }
            errorReason = result.errorReason
            playbackFailure = result.failure
            var resource = result.resource ?: return false
            if (playbackSong.isPodcast && playbackSong.duration == null) {
                playbackPosition =
                    withContext(Dispatchers.IO) {
                        PodcastLibrary.resumePosition(
                            database,
                            playbackSong,
                            requestedPosition.takeIf { it > 0L || AndroidListenTogetherManager.isGuestPlaybackLocked || sync.isActive },
                            durationMs = resource.durationSeconds?.times(1000L) ?: 0L,
                        )
                    }
            }
            var budget = PlaybackRecoveryBudget.starting(SystemClock.elapsedRealtime())
            // Prepare the resolved replacement even when it consumed the final recovery request.
            while (canCommitSelection()) {
                val currentQueueSong =
                    selectionQueueSong(stagedQueueReplacement = stagedShouldCommit != null, sourceSong = sourceSong) {
                        player.songQueue.value
                            .getOrNull(player.currentMediaItemIndex.value)
                            ?.let(SongMetadataState::apply)
                    } ?: return false
                val mergedSong = mergeSelectedQueueSong(playbackSong, sourceSong, currentQueueSong)
                playbackSong = mergedSong.matchingLiveState(resource)
                var prepareFailure: Throwable? = null
                if (wantVideo && resource.hasVideo) {
                    videoMode.markQueueTarget(playbackSong.id)
                }
                if (
                    player.prepareAndPlay(
                        song = playbackSong,
                        resource = resource,
                        positionMs = playbackPosition,
                        resumePlayback = request.resumePlayback,
                        shouldCommit = ::canCommitSelection,
                        playWhenReadyProvider = { if (stagedShouldCommit == null) player.wantsPlayback else false },
                        positionMsProvider = if (stagedShouldCommit == null) null else ({ playbackPosition }),
                        stageQueueReplacement = stagedShouldCommit != null,
                        onPrepareFailure = { prepareFailure = it },
                        replaceCurrentQueueItem = playbackSong.id != request.song.id,
                    )
                ) {
                    if (budget.urlRefreshesRemaining < PlaybackRecoveryBudget.URL_REFRESHES) {
                        urlRecoveryBudget =
                            PlaybackRecoveryBudget.starting(SystemClock.elapsedRealtime()).copy(
                                urlRefreshesRemaining = budget.urlRefreshesRemaining,
                                playerConfigReloaded = budget.playerConfigReloaded,
                            )
                    }
                    return true
                }
                if (!canCommitSelection()) return false

                val currentFailure = prepareFailure ?: IllegalStateException("Prepared stream could not start")
                dropCorruptAudio(playbackSong.id, resource, currentFailure)
                val fallback = fallbackToOriginalAudioSelection(sourceSong, playbackSong, targetPosition, cachedAudio)
                if (fallback != null) {
                    playbackSong = fallback.song
                    playbackPosition = fallback.positionMs
                    hints = playbackSong.toAndroidContentHints(wantVideo = false)
                    val originalAudio =
                        fallback.cachedAudio?.let { PlaybackFetchResult(resource = it) } ?: resolveWithinBudget(video = false)
                    errorReason = originalAudio.errorReason
                    playbackFailure = originalAudio.failure ?: currentFailure
                    resource = originalAudio.resource ?: break
                    continue
                }
                playbackFailure = currentFailure
                val httpStatusCode =
                    currentFailure.findMedia3HttpStatusCode() ?: currentFailure.findPlaybackHttpStatusCode()
                val category =
                    savedAudioRecoveryCategory(
                        httpStatusCode?.let(PlaybackFailureClassifier::fromHttpStatus)
                            ?: currentFailure.media3PlaybackFailureCategory(),
                        playbackSong,
                        resource,
                    )
                if (PlaybackRecoveryPolicy.requiresFreshUrl(category)) {
                    budget = budget.forPlaybackFailure(playbackPosition, SystemClock.elapsedRealtime(), category, duringRecovery = true)
                }
                val decision =
                    PlaybackRecoveryPolicy.decide(
                        category = category,
                        budget = budget,
                        nowMs = SystemClock.elapsedRealtime(),
                        resource = resource,
                        positionMs = playbackPosition,
                    )
                budget = decision.budget
                val action = decision.action
                if (action == PlaybackRecoveryAction.NONE) break

                if (
                    action != PlaybackRecoveryAction.RELOAD_PLAYER_CONFIG && (
                        action == PlaybackRecoveryAction.RETRY_CLIENT ||
                            (
                                currentFailure.isMediaTransportFailure() &&
                                    (
                                        category == PlaybackFailureCategory.CDN_FORBIDDEN ||
                                            category == PlaybackFailureCategory.SABR_PROTOCOL ||
                                            category == PlaybackFailureCategory.SABR_ATTESTATION
                                    )
                            )
                    )
                ) {
                    streamResolver.reportPlaybackFailure(
                        videoId = playbackSong.id,
                        clientName = resource.clientName,
                        responseCode = httpStatusCode,
                        profileId = resource.profileId,
                        hints = hints,
                        category = category,
                    )
                }
                val recovery =
                    recoverPlaybackResource(
                        streamResolver = streamResolver,
                        retryNetworkResource = false,
                        now = Clock.System.now(),
                        action = action,
                        currentResource = resource,
                        failure = currentFailure,
                        videoId = playbackSong.id,
                        hints = hints,
                        sourceSong = playbackSong,
                        budget = budget,
                        category = category,
                    )
                budget = recovery.budget
                resource = recovery.resource ?: run {
                    playbackFailure = recovery.failure ?: currentFailure
                    errorReason =
                        recovery.failure?.let { getString(it.playbackErrorResource(Settings.shared.innerTubeCookie.isNotBlank())) }
                    return false
                }
            }
            return false
        }

        fun failedForNetwork(): Boolean =
            !PlaybackNetworkStateStore.current.connected ||
                playbackFailure?.let { PlaybackNetworkRecovery.handles(it.media3PlaybackFailureCategory()) } == true

        // A song that could not start for lack of a usable connection waits for one, as an interrupted song does.
        suspend fun startWhenReachable(): Boolean {
            if (stagedShouldCommit != null || requestHandledBySync || !canCommitSelection() || !player.wantsPlayback) return false
            if (!failedForNetwork()) return false
            if (!PlaybackNetworkStateStore.current.connected && offlineQueueTarget(request) != null) return false
            var retryable = true
            return PlaybackNetworkRecovery.recover(
                isCurrent = { retryable && !requestHandledBySync && player.wantsPlayback && canCommitSelection() },
                connected = { PlaybackNetworkStateStore.current.connected },
                wantsPlayback = { player.wantsPlayback },
                positionMs = { playbackPosition },
                onReconnecting = { isReconnecting.value = it },
                stateChanges = merge(player.wantsPlaybackState.map { Unit }, PlaybackNetworkStateStore.state.map { Unit }),
                stallLimitMs = PlaybackNetworkRecovery.START_STALL_LIMIT_MS,
                attemptTimeoutMs = PlaybackNetworkRecovery.START_STALL_LIMIT_MS,
            ) {
                streamResolver.invalidateNetworkScope(PlaybackNetworkStateStore.current)
                try {
                    startOnce()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    playbackFailure = error
                    false
                }.also { if (!it) retryable = failedForNetwork() }
            }
        }
        val started = withQueueLoading(isPlaybackLoading = true) { startOnce() || startWhenReachable() }

        if (requestHandledBySync) return false
        if (!isCurrentRequest(playbackSong.id, expectedWantVideo = wantVideo)) return false
        if (!started) {
            if (stagedShouldCommit != null) return false
            if (!PlaybackNetworkStateStore.current.connected) {
                if (!playbackSong.isLocal && !playbackSong.id.startsWith("local_") &&
                    audioCacheManager.getCachedPlaybackResource(playbackSong, touch = false, readSpanProbe = true) == null
                ) {
                    skipUnavailableOfflineSong(sessionId, request)
                } else {
                    player.pause()
                }
                return false
            }
            playbackFailure?.let { error ->
                PlaybackErrorReporter.report(
                    error,
                    PlaybackErrorContext(stage = "queue_start", videoId = playbackSong.id, recovered = false, song = playbackSong),
                )
            }
            PlaybackEventLog.error(
                kind = PlaybackEventKind.PLAYER,
                message = "Android queue playback could not start.",
                videoId = playbackSong.id,
                details =
                    mapOf(
                        "requestedVideo" to wantVideo.toString(),
                        "playbackPositionMs" to playbackPosition.toString(),
                    ),
                error = playbackFailure,
            )
            showPlaybackErrorToast(
                errorReason ?: getString(Res.string.playback_unable_to_play_queued_track),
            )
            skipFailedTrackOrStop(playbackFailure)
            return false
        }

        streamRecoveryVideoId = playbackSong.id.takeIf { urlRecoveryBudget != null }
        streamRecoveryBudget = urlRecoveryBudget
        val hasVideo =
            shouldActivateQueueVideoMode(
                videoRequested = wantVideo,
                resolvedResourceHasVideo = player.currentPlaybackResource.value?.hasVideo == true,
            )
        videoMode.onQueuePlaybackStarted(playbackSong, hasVideo, player.currentPlaybackResource.value)
        if (stagedShouldCommit != null) return true
        syncPlayback.onLocalTrackLoaded()
        AndroidDeviceConnect.manager.remote.localStateChanged(trackChanged = true)
        if ((!queueCoordinator.isFiniteQueue || Settings.shared.autoLoadMore) && queueCoordinator.recommendationBootstrapJob == null) {
            bootstrapRecommendations(queueCoordinator.recommendationSeedSongId ?: request.song.id)
        }
        return true
    }

    private fun sessionPreCachedSongIds(songIds: Set<String>): Set<String> {
        if (songIds.isEmpty()) return emptySet()
        val acceptsSessionCapture =
            Settings.shared.devtoolsPlaybackClient == PlaybackClientCatalog.AUTOMATIC_ID ||
                Settings.shared.devtoolsPlaybackClient == PlaybackClientCatalog.SABR_FIRST_ID
        if (!acceptsSessionCapture) return emptySet()
        val sessionFingerprint = GlobalYouTube.innerTube.sessionSnapshot().playbackSessionIdentityFingerprint()
        return audioCacheManager.sessionPreCachedSongIds(songIds, playbackAudioQuality(), sessionFingerprint)
    }

    private suspend fun offlinePlayableSongIds(songIds: Set<String>): Set<String> {
        if (songIds.isEmpty()) return emptySet()
        val cached = audioCacheManager.cachedSongIds(songIds, readSpanProbe = true)
        val remaining = songIds - cached
        if (remaining.isEmpty()) return cached
        val captured = sessionPreCachedSongIds(remaining)
        return if (captured.isEmpty()) cached else cached + captured
    }

    private suspend fun offlineAvailability(): suspend (String) -> Boolean {
        val ids =
            if (PlaybackNetworkStateStore.current.connected) {
                emptySet()
            } else {
                audioCacheManager.cachedSongIds()
            }
        return { it in ids }
    }

    private fun followsRemoteQueue(): Boolean =
        AndroidListenTogetherManager.isGuestPlaybackLocked || AndroidDeviceConnect.manager.remote.isActive

    /** The queue index of the next song that plays offline, and whether it lies backwards. */
    private suspend fun offlineQueueTarget(request: QueuePlaybackRequest): Pair<Int, Boolean>? {
        val available = offlinePlayableSongIds(player.songQueue.value.mapTo(mutableSetOf()) { it.id })
        // Read the queue after the lookup suspends, so a queue move meanwhile cannot shift the chosen index.
        val songs = player.songQueue.value
        val currentIndex = player.currentMediaItemIndex.value
        val repeatAll = _repeatMode.value == Player.REPEAT_MODE_ALL
        val isPlayable: suspend (SongItem) -> Boolean = { song ->
            song.isLocal || song.id.startsWith("local_") || song.id in available
        }
        // Previous keeps moving backwards; without an earlier playable track it returns forwards as before.
        if (request.backward) {
            nextOfflineQueueIndex(songs, currentIndex, repeatAll, backward = true) { isPlayable(it) }?.let { return it to true }
        }
        return nextOfflineQueueIndex(songs, currentIndex, repeatAll, backward = false) { isPlayable(it) }?.let { it to false }
    }

    private suspend fun skipUnavailableOfflineSong(
        sessionId: Long,
        request: QueuePlaybackRequest,
    ) {
        val target = offlineQueueTarget(request)
        if (!isCurrentQueueRequest(sessionId, request)) return
        if (target != null && !followsRemoteQueue()) {
            player.skipToQueueItem(target.first, resumePlayback = player.wantsPlayback, backward = target.second)
        } else {
            player.pause()
        }
    }

    private fun isCurrentQueueRequest(
        sessionId: Long,
        request: QueuePlaybackRequest,
        queueSongId: String = request.song.id,
        expectedWantVideo: Boolean? = null,
    ): Boolean =
        isCurrentQueuePlaybackTarget(
            expectedSessionId = sessionId,
            currentSessionId = queueCoordinator.queueSessionId,
            expectedRequestId = request.requestId,
            currentRequestId = player.latestQueuePlaybackRequestId,
            expectedQueueSongId = queueSongId,
            currentQueueSongId =
                player.songQueue.value
                    .getOrNull(player.currentMediaItemIndex.value)
                    ?.id,
        ) &&
            (
                expectedWantVideo == null ||
                    isQueuePlaybackModeCurrent(
                        song = request.song,
                        requestedWantVideo = expectedWantVideo,
                        currentVideoViewerVisible = Settings.shared.videoViewerVisible,
                        videoPlaybackEnabled = Settings.shared.musicVideoPlaybackEnabled,
                    )
            )

    private fun createMediaButtonPreferences(
        likeFirst: Boolean,
        vararg extraButtons: CommandButton,
    ): ImmutableList<CommandButton> {
        val likeButton = createLikeButton(likeFirst)
        return ImmutableList.copyOf(
            buildList {
                add(likeButton)
                if (likeFirst && likeButton.isEnabled && media3Player?.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS) == true) {
                    add(
                        CommandButton
                            .Builder(CommandButton.ICON_PREVIOUS)
                            .setCustomIconResId(R.drawable.ic_notification_skip_previous)
                            .setDisplayName(getString(R.string.previous))
                            .setPlayerCommand(Player.COMMAND_SEEK_TO_PREVIOUS)
                            .setSlots(CommandButton.SLOT_OVERFLOW)
                            .build(),
                    )
                }
                add(createRepeatButton())
                add(createShuffleButton())
                addAll(extraButtons)
            },
        )
    }

    private fun createLikeButton(likeFirst: Boolean): CommandButton {
        val song = player.currentSong.value
        val isLiked = song?.id?.let(SongLikeState::isLiked) == true
        val slot = if (likeFirst) CommandButton.SLOT_BACK else CommandButton.SLOT_BACK_SECONDARY
        return CommandButton
            .Builder(if (isLiked) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
            .setCustomIconResId(if (isLiked) R.drawable.ic_notification_heart else R.drawable.ic_notification_heart_outline)
            .setDisplayName(getString(if (isLiked) R.string.remove_from_favorites else R.string.add_to_favorites))
            .setSessionCommand(MediaSessionConstants.CommandToggleLike)
            .setSlots(slot, CommandButton.SLOT_OVERFLOW)
            .setEnabled(song != null)
            .build()
    }

    private fun createShuffleButton(): CommandButton =
        CommandButton
            .Builder(if (_shuffleModeEnabled.value) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF)
            .setCustomIconResId(if (_shuffleModeEnabled.value) R.drawable.ic_notification_shuffle_on else R.drawable.shuffle)
            .setDisplayName(getString(R.string.shuffle))
            .setSessionCommand(MediaSessionConstants.CommandToggleShuffle)
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .setEnabled(player.currentSong.value != null)
            .build()

    private fun createRepeatButton(): CommandButton {
        val mode = _repeatMode.value
        val icon =
            when (mode) {
                Player.REPEAT_MODE_ALL -> CommandButton.ICON_REPEAT_ALL
                Player.REPEAT_MODE_ONE -> CommandButton.ICON_REPEAT_ONE
                else -> CommandButton.ICON_REPEAT_OFF
            }
        val label =
            when (mode) {
                Player.REPEAT_MODE_ALL -> R.string.repeat_mode_all
                Player.REPEAT_MODE_ONE -> R.string.repeat_mode_one
                else -> R.string.repeat_mode_off
            }
        val iconRes =
            when (mode) {
                Player.REPEAT_MODE_ALL -> R.drawable.ic_notification_repeat
                Player.REPEAT_MODE_ONE -> R.drawable.ic_notification_repeat_one
                else -> R.drawable.ic_notification_repeat_off
            }
        return CommandButton
            .Builder(icon)
            .setCustomIconResId(iconRes)
            .setDisplayName(getString(label))
            .setSessionCommand(MediaSessionConstants.CommandToggleRepeat)
            .setSlots(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW)
            .setEnabled(player.currentSong.value != null)
            .build()
    }

    private fun createAddToPlaylistButton(): CommandButton =
        CommandButton
            .Builder(CommandButton.ICON_PLAYLIST_ADD)
            .setCustomIconResId(R.drawable.ic_notification_playlist_add)
            .setDisplayName(getString(R.string.add_to_playlist))
            .setSessionCommand(MediaSessionConstants.CommandAddToTargetPlaylist)
            .setEnabled(player.currentSong.value != null)
            .build()

    private fun createRadioButton(label: String): CommandButton =
        CommandButton
            .Builder(CommandButton.ICON_RADIO)
            .setCustomIconResId(R.drawable.ic_notification_radio)
            .setDisplayName(label)
            .setSessionCommand(MediaSessionConstants.CommandToggleStartRadio)
            .setEnabled(player.currentSong.value != null)
            .build()

    @UnstableApi
    override fun onUpdateNotificationAsync(
        session: MediaSession,
        startInForegroundRequired: Boolean,
    ): ListenableFuture<Void?> {
        val roomForegroundRequired = listenTogetherForegroundRequired.value
        val future =
            super.onUpdateNotificationAsync(
                session,
                shouldKeepPlaybackServiceInForeground(roomForegroundRequired, startInForegroundRequired),
            )
        if (roomForegroundRequired) {
            Futures.addCallback(
                future,
                object : FutureCallback<Void?> {
                    override fun onSuccess(result: Void?) {
                        // Media3 can remove or detach the notification while the player is idle. A
                        // room still needs an active foreground notification to keep keepalives alive.
                        if (listenTogetherForegroundRequired.value) promoteRoomForeground()
                    }

                    override fun onFailure(error: Throwable) {
                        // Media3 rejected its own foreground start; do not retry it outside that path.
                    }
                },
                ContextCompat.getMainExecutor(this@MusicService),
            )
        }
        return future
    }

    internal suspend fun promotePlaybackToForeground(): Boolean {
        val session = mediaSession ?: return false
        return try {
            onUpdateNotificationAsync(session, true).await()
            isPlaybackOngoing
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Timber.w(error, "Playback foreground promotion failed")
            false
        }
    }

    // super.onStartCommand runs in handleStartCommand, which waits for startup when the process starts cold.
    @SuppressLint("MissingSuperCall")
    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val foregroundStart = requiresPlaybackForegroundStart(intent)
        // Media3 promotes synchronously before Android delivers its actionless self-start.
        val alreadyPromoted = foregroundStart && intent?.action == null && ::player.isInitialized && isPlaybackOngoing
        if (foregroundStart && !alreadyPromoted) {
            try {
                if (!::player.isInitialized) setupNotificationChannel()
                // Media buttons and paused notification actions can arrive before a queue is restored.
                promotePlaybackServiceStart(mediaNotificationProvider?.latestNotification)
            } catch (error: RuntimeException) {
                Timber.w(error, "Playback service foreground start failed")
                stopSelf(startId)
                return START_NOT_STICKY
            }
        }
        val app = application as App
        if (!app.startup.isReady && !app.restoringBackup && !app.recovery.isRecovering) {
            serviceScope.launch(start = CoroutineStart.UNDISPATCHED) {
                val ready =
                    try {
                        withTimeoutOrNull(STARTUP_START_TIMEOUT_MS) { app.startup.await() } != null
                    } catch (error: CancellationException) {
                        if (!isActive) throw error
                        false
                    }
                if (ready) {
                    handleStartCommand(intent, flags, startId, foregroundStart)
                } else {
                    // Do not stay foreground for a command that startup will never let us handle.
                    if (foregroundStart && !::player.isInitialized) {
                        ServiceCompat.stopForeground(this@MusicService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    }
                    stopSelf(startId)
                }
            }
        } else {
            handleStartCommand(intent, flags, startId, foregroundStart)
        }
        return START_NOT_STICKY
    }

    private fun handleStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
        foregroundStart: Boolean,
    ) {
        initializePlaybackIfNeeded(notificationChannelReady = foregroundStart)
        if (!::player.isInitialized) {
            if (foregroundStart) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return
        }
        if (foregroundStart) {
            foregroundStartCleanupJob?.cancel()
            foregroundStartCleanupJob =
                serviceScope.launch {
                    delay(10_000L)
                    // A late self-start must not restore a dismissed or empty notification.
                    if (shouldReconcilePlaybackServiceStart(intent, media3Player)) {
                        triggerNotificationUpdate()
                    }
                }
        }
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == MusicWidgetReceiver.ACTION_UPDATE_WIDGET) updateWidgetsNow()
        if (intent?.action == ACTION_REFRESH_AUTOMOTIVE_LIBRARY) {
            mediaSession?.let { session ->
                for (browser in session.getSubscribedControllers(AutomotiveMediaIds.ROOT)) {
                    val count =
                        automotiveLibrary
                            .rootChildren(
                                automotiveRootBrowsableOnly[browser] ?: true,
                                automotiveRootChildrenLimit[browser] ?: 4,
                            ).size
                    session.notifyChildrenChanged(browser, AutomotiveMediaIds.ROOT, count, null)
                }
                session.notifyChildrenChanged(
                    AutomotiveMediaIds.PINNED_PLAYLISTS,
                    Settings.shared.getAutomotivePinnedPlaylists().size,
                    null,
                )
                session.notifyChildrenChanged(
                    AutomotiveMediaIds.COLLECTIONS,
                    automotiveLibrary.rootChildren(browsableOnly = true, childLimit = Int.MAX_VALUE).size,
                    null,
                )
            }
        }
        if (intent?.getStringExtra(EXTRA_WIDGET_COMMAND_TOKEN) == WIDGET_COMMAND_TOKEN) {
            when (intent.action) {
                MusicWidgetReceiver.ACTION_PLAY_PAUSE -> {
                    if (media3Player?.playWhenReady == true) media3Player?.pause() else media3Player?.play()
                }

                MusicWidgetReceiver.ACTION_LIKE -> {
                    toggleFavorite()
                }

                MusicWidgetReceiver.ACTION_NEXT -> {
                    media3Player?.seekToNext()
                }

                MusicWidgetReceiver.ACTION_PREVIOUS -> {
                    media3Player?.seekToPrevious()
                }
            }
        }
    }

    private fun toggleFavorite() {
        val song = player.currentSong.value ?: return
        SongLikeState.toggleLike(song)
        updateWidgetsNow()
    }

    private fun startWidgetUpdates() {
        serviceScope.launch {
            combine(
                combine(
                    combine(
                        widgetSongState(player.currentSong, SongLikeState.likedSongsFlow),
                        widgetPlaybackRequested(player.wantsPlaybackState, castManager.state),
                    ) { (song, liked), requested -> Triple(song, liked, requested) },
                    player.queueSnapshots,
                    _repeatMode,
                    AndroidListenTogetherManager.isGuestPlaybackLockedFlow,
                    combine(
                        player.currentPlaybackResource,
                        player.playbackInstanceId,
                        queueCoordinator.playlistPageState,
                        castManager.state.map { Triple(it.isConnected, it.isPlaying, it.durationMs) }.distinctUntilChanged(),
                    ) { resource, _, _, _ -> resource },
                ) { songState, _, _, _, _ -> songState },
                player.isPlaying,
                player.duration,
                SongMetadataState.revision,
                snapshotFlow { Settings.shared.artistNameAliasesJson to Settings.shared.podcastSeekOnSkip },
            ) { songState, _, _, _, _ -> songState }
                .collectLatest { (song, liked, requested) -> updateWidgetsSnapshot(song, liked, requested) }
        }
    }

    private fun updateWidgetsNow() {
        serviceScope.launch { updateWidgetsSnapshot() }
    }

    private suspend fun updateWidgetsSnapshot(
        currentSong: SongItem? = player.currentSong.value,
        isLiked: Boolean = currentSong?.let { SongLikeState.isLiked(it.id) } == true,
        playbackRequested: Boolean = media3Player?.playWhenReady == true,
    ) {
        val state =
            playbackWidgetState(
                song = currentSong?.let(SongMetadataState::apply),
                isPlaying = media3Player?.isPlaying == true,
                isLiked = isLiked,
                duration = widgetDuration(),
                currentPosition = media3Player?.currentPosition ?: player.getRealtimePositionMs(),
                idleTitle = getString(R.string.not_playing),
                idleArtist = getString(R.string.tap_to_play),
                unknownArtist = getString(R.string.unknown_artist),
            )
        widgetManager.updateWidgets(
            title = state.title,
            artist = state.artist,
            artworkUri = state.artworkUri,
            isPlaying = state.isPlaying,
            isLiked = state.isLiked,
            duration = state.duration,
            currentPosition = state.currentPosition,
            songId = currentSong?.id,
            playbackInstanceId = player.currentPlaybackInstanceId,
            controls =
                WidgetControls(
                    canPlayPause = !AndroidListenTogetherManager.isGuestPlaybackLocked,
                    canPrevious =
                        currentSong != null &&
                            canSkipToPrevious(
                                true,
                                false,
                                player.queueSnapshot(),
                                _repeatMode.value,
                                AndroidListenTogetherManager.isGuestPlaybackLocked,
                                currentSong.isLive || player.currentPlaybackResource.value?.isLive == true,
                            ),
                    canNext =
                        canSkipToNext(
                            true,
                            false,
                            player.queueSnapshot(),
                            _repeatMode.value,
                            AndroidListenTogetherManager.isGuestPlaybackLocked,
                            hasPlaylistContinuation = queueCoordinator.playlistPage?.hasMore == true,
                            podcastSeekActive =
                                currentSong.canSeekPodcast(
                                    Settings.shared.podcastSeekOnSkip,
                                    player.currentPlaybackResource.value?.isLive == true,
                                ),
                        ),
                    canLike = currentSong != null,
                    playbackRequested = playbackRequested,
                ),
        )
    }

    private fun widgetDuration(): Long =
        if (player.currentSong.value?.isLive == true || player.currentPlaybackResource.value?.isLive == true) {
            0
        } else {
            media3Player?.duration ?: player.duration.value
        }

    private fun startWidgetProgressUpdates() {
        val interactive =
            widgetScreenInteractive(this)
                .onEach { if (it) updateWidgetProgressNow() }
                .stateIn(serviceScope, SharingStarted.Eagerly, false)
        val playback =
            combine(
                player.isPlaying,
                combine(player.playbackStateFlow, player.currentPlaybackResource) { state, _ -> state },
                player.currentSong,
                player.duration,
                castManager.state.map { Triple(it.isConnected, it.isPlaying, it.durationMs) }.distinctUntilChanged(),
            ) { _, _, _, _, _ ->
                val session = media3Player
                Triple(session?.isPlaying == true, session?.playbackState == Player.STATE_READY, player.currentSong.value != null)
            }
        val active =
            combine(playback, interactive, widgetManager.hasProgressWidgets) { (playing, ready, hasSong), screenOn, hasWidget ->
                shouldSampleWidgetProgress(playing, ready, hasSong, widgetDuration(), screenOn, hasWidget)
            }
        serviceScope.launch {
            sampleWidgetProgress(active) { updateWidgetProgress() }
        }
        serviceScope.launch {
            castManager.state
                .map { it.seekGeneration }
                .distinctUntilChanged()
                .collect { updateWidgetProgress() }
        }
        player.addPlayerListener(
            object : Player.Listener {
                override fun onPositionDiscontinuity(
                    oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo,
                    reason: Int,
                ) {
                    updateWidgetProgressNow()
                }
            },
        )
    }

    private fun updateWidgetProgressNow() {
        serviceScope.launch { updateWidgetProgress() }
    }

    private suspend fun updateWidgetProgress() {
        if (!widgetManager.hasProgressWidgets.value) return
        val song = player.currentSong.value ?: return
        val duration = widgetDuration()
        if (duration <= 0) return
        widgetManager.updateProgress(
            song.id,
            player.currentPlaybackInstanceId,
            duration,
            media3Player?.currentPosition ?: player.getRealtimePositionMs(),
        )
    }

    private fun updatePodcastProgress() {
        if (player.currentPlaybackInstanceId == 0L) return
        podcastProgress.update(
            player.currentSong.value,
            player.getRealtimePositionMs(),
            player.duration.value,
            player.isPlaying.value,
        )
    }

    private fun flushPodcastProgress(): Job? {
        updatePodcastProgress()
        return podcastProgress.flush()
    }

    private fun startPlaybackPersistence() {
        player.addPlayerListener(
            object : Player.Listener {
                override fun onPositionDiscontinuity(
                    oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo,
                    reason: Int,
                ) {
                    if (reason != Player.DISCONTINUITY_REASON_SEEK && reason != Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) return
                    updatePodcastProgress()
                    podcastProgress.flush(force = true)
                    savePlaybackState()
                }
            },
        )
        serviceScope.launch {
            ProcessLifecycleOwner
                .get()
                .lifecycle.currentStateFlow
                .map { it.isAtLeast(Lifecycle.State.STARTED) }
                .distinctUntilChanged()
                .collect { foreground ->
                    if (foreground) {
                        // Requests fail while Android restricts background network; that is not a YouTube outage.
                        streamResolver.resetExtractionBackoff()
                    } else {
                        flushPodcastProgress()
                        saveFinalPlaybackState()
                    }
                }
        }
        serviceScope.launch(Dispatchers.IO) {
            writePendingPlaybackCheckpoints(playbackPersistenceRequests, playbackPersistenceWriter::write) { error ->
                Timber.e(error, "Failed to persist playback")
            }
        }
        serviceScope.launch {
            val playing =
                combine(player.isPlaying, castManager.state, player.queueState) { localPlaying, remote, queueState ->
                    remote.forQueueEntry(queueState)?.isPlaying ?: localPlaying
                }
            observePlaybackCheckpoints(playing, snapshotFlow { Settings.shared.persistentQueue }) {
                savePlaybackState()
            }
        }
        serviceScope.launch {
            combine(castManager.state, player.queueState) { remote, queue ->
                remote.forQueueEntry(queue)?.let { Triple(it.isPlaying, it.positionMs.takeUnless { _ -> it.isPlaying }, it.seekGeneration) }
            }.distinctUntilChanged().collect { if (it != null) savePlaybackState() }
        }
        serviceScope.launch {
            combine(player.isPlaying, player.currentPosition) { playing, position -> position.takeUnless { playing } }
                .distinctUntilChanged()
                .collect { position -> if (position != null) savePlaybackState() }
        }
        serviceScope.launch {
            combine(player.queueSnapshots, repeatMode, snapshotFlow { player.mixingOrigin }) { queue, repeat, origin ->
                Triple(queue, repeat, origin)
            }.distinctUntilChanged()
                .collect { savePlaybackState() }
        }
        serviceScope.launch {
            snapshotFlow { Settings.shared.persistentQueue }
                .distinctUntilChanged()
                .collect { saveFinalPlaybackState() }
        }
    }

    @Volatile
    private var playingAtStop: Boolean? = null

    private fun buildPersistPlayerState(): PersistPlayerState? =
        if (playbackPersistenceLifecycle.restoring) {
            null
        } else {
            queueCoordinator.buildPersistPlayerState()?.let { state ->
                val preservedPlayWhenReady =
                    playingAtStop ?: if (Settings.shared.pendingContinuePlayback) true else null
                preservedPlayWhenReady?.let { state.copy(playWhenReady = it, playbackState = if (it) 3 else 1) } ?: state
            }
        }

    internal fun savePlaybackState() {
        if (!playbackPersistenceLifecycle.restoring) queueCoordinator.saveShuffleMode()
        val decision =
            decidePlaybackCheckpoint(
                writer = playbackPersistenceWriter,
                lifecycle = playbackPersistenceLifecycle,
                persistentQueue = Settings.shared.persistentQueue,
                previous = lastPersistenceState,
                state = ::buildPersistPlayerState,
            )
        val request = decision.request ?: return
        pendingPlaybackClear = request.takeIf { it.clear }
        lastPersistenceState = decision.state
        playbackPersistenceRequests.trySend(request)
    }

    private fun saveFinalPlaybackState(): Job? {
        if (!playbackPersistenceLifecycle.restoring) queueCoordinator.saveShuffleMode()
        if (!playbackPersistenceLifecycle.canSave(Settings.shared.persistentQueue)) return finalPlaybackPersistence
        if (!Settings.shared.persistentQueue) return clearFinalPersistedPlaybackState()
        val state = buildPersistPlayerState()
        if (state == null) {
            val clear = pendingPlaybackClear
            if (clear != null) {
                pendingPlaybackClear = null
                return launchFinalPersistence(clear)
            }
            // A transient empty queue can still have a queued non-empty checkpoint; flush it before the scope is cancelled.
            val pendingState = lastPersistenceState ?: return finalPlaybackPersistence
            return launchFinalPersistence(playbackPersistenceWriter.request(pendingState))
        }
        pendingPlaybackClear = null
        lastPersistenceState = state
        return launchFinalPersistence(playbackPersistenceWriter.request(state))
    }

    internal fun clearPersistedPlaybackState() {
        lastPersistenceState = null
        val clear = playbackPersistenceWriter.requestClear()
        pendingPlaybackClear = clear
        playbackPersistenceRequests.trySend(clear)
    }

    private fun clearFinalPersistedPlaybackState(): Job? {
        lastPersistenceState = null
        pendingPlaybackClear = null
        return launchFinalPersistence(playbackPersistenceWriter.requestClear())
    }

    internal suspend fun awaitPlaybackRestore() = playbackRestoreJob.join()

    private suspend fun restorePersistedPlayback() {
        queueCoordinator.restoreShuffleMode()
        if (!Settings.shared.persistentQueue) {
            Settings.shared.pendingContinuePlayback = false
            return
        }
        val expectedQueueSessionId = queueCoordinator.queueSessionId
        try {
            awaitFinalPlaybackState()
            val saved = withContext(Dispatchers.IO) { restorePlayerState() }
            if (saved == null) {
                Settings.shared.pendingContinuePlayback = false
                return
            }
            val restoreModes = Settings.shared.rememberShuffleAndRepeat
            val blocked = queueBlockFilter()
            val (state, restoredQueue) =
                withContext(Dispatchers.Default) {
                    saved.restoredPlaybackState(restoreModes, blocked)
                }
            val restoredSongs = restoredQueue.displayedItems
            if (restoredSongs.isEmpty()) {
                Settings.shared.pendingContinuePlayback = false
                clearPersistedPlaybackState()
                return
            }
            val restored = queueCoordinator.restorePersistedQueue(state, restoredQueue, expectedQueueSessionId, restoreModes)
            if (restored) {
                val resumeMode = Settings.shared.resumeOnOpenMode
                Settings.shared.pendingContinuePlayback =
                    resumeMode != ResumeOnOpenMode.NOTHING &&
                    state.playWhenReady &&
                    restoredSongs.getOrNull(restoredQueue.currentIndex) != null
                updateWidgetsSnapshot()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "Failed to restore playback")
            Settings.shared.pendingContinuePlayback = false
            clearPersistedPlaybackState()
        }
    }

    private suspend fun handlePlaybackCompletion(completedPlaybackInstanceId: Long? = null) {
        if (completedPlaybackInstanceId != null && completedPlaybackInstanceId != player.currentPlaybackInstanceId) {
            transitions.consumeCrossfadeCompletion(completedPlaybackInstanceId)
            return
        }
        flushPodcastProgress()
        savePlaybackState()
        if (sleepTimerController.isStopAfterCurrentSong) {
            sleepTimerController.onEndOfMediaItem()
        } else {
            advanceQueueAfterCurrent(completedPlaybackInstanceId)
        }
    }

    private fun resetQueueSession(
        seedSongId: String? = null,
        queueTitle: String? = null,
        finite: Boolean = false,
        sessionId: Long? = null,
    ) {
        queueCoordinator.resetQueueSession(seedSongId, queueTitle, finite, sessionId)
    }

    private fun synchronizeMediaSessionQueue(replacesQueue: Boolean) = queueCoordinator.synchronizeMediaSessionQueue(replacesQueue)

    private fun replaceQueueSession(
        songs: List<SongItem>,
        startIndex: Int,
        queueTitle: String?,
        finite: Boolean,
        replacement: () -> Unit,
    ) = queueCoordinator.replaceQueueSession(songs, startIndex, queueTitle, finite, replacement = replacement)

    fun addToQueue(
        songs: List<SongItem>,
        playNext: Boolean,
    ) {
        enqueueOrStartQueue(
            songs = if (SoundProof.artists.value.isEmpty()) songs else songs.filterNot { SoundProof.matches(it) },
            currentSong = player.currentSong.value,
            preventDuplicates = Settings.shared.preventDuplicateTracksInQueue,
            startQueue = { additions, startPlaying ->
                val prepared = additions.map(SongItem::asManuallyAddedQueueItem)
                replaceQueueSession(prepared, 0, null, finite = true) {
                    player.setQueue(prepared, startPlaying = startPlaying, preparePlayback = true)
                    _shuffleModeEnabled.value = player.isShuffleEnabled
                }
            },
            enqueue = { additions ->
                player.addToQueue(additions, playNext)
            },
        )
    }

    fun playQueue(
        songs: List<SongItem>,
        startIndex: Int = 0,
        queueTitle: String? = null,
        finite: Boolean? = null,
        fromRemote: Boolean = false,
        shuffleModeEnabled: Boolean? = null,
        playlistPage: PlaylistPage? = null,
        songsOnly: Boolean = false,
        startPositionMs: Long = 0L,
        startPlaying: Boolean = true,
        startVideo: Boolean = false,
        castAutoplay: Boolean? = null,
        mixingOrigin: String? = null,
    ) {
        playbackBenchmark.cancel()
        queueCoordinator.playQueue(
            songs,
            startIndex,
            queueTitle,
            finite,
            fromRemote,
            shuffleModeEnabled,
            playlistPage,
            songsOnly,
            startPositionMs,
            startPlaying,
            startVideo,
            castAutoplay = castAutoplay,
            mixingOrigin = mixingOrigin,
        )
    }

    fun playSongRadio(
        song: SongItem,
        startPositionMs: Long,
        startPlaying: Boolean,
        startVideo: Boolean,
    ) {
        playbackBenchmark.cancel()
        queueCoordinator.playSongRadio(song, startPositionMs, startPlaying, startVideo)
    }

    suspend fun playQueueFromRemote(
        songs: List<SongItem>,
        startIndex: Int,
        title: String?,
    ): String? {
        if (castManager.state.value.isConnected) {
            val (playableSongs, selectedIndex) =
                filteredQueueSelection(songs, startIndex, queueBlockFilter()) ?: return null
            playQueue(playableSongs, selectedIndex, queueTitle = title, fromRemote = true, startPlaying = false)
            return playableSongs[selectedIndex].id
        }
        player.pause()
        player.cancelPendingQueuePlayback()
        val requestId = player.latestQueuePlaybackRequestId
        val loaded =
            queueCoordinator.playQueueFromRemote(songs, startIndex, title) { song, isCurrent ->
                playQueueRequest(QueuePlaybackRequest(requestId, song, resumePlayback = false)) {
                    isCurrent() && requestId == player.latestQueuePlaybackRequestId && !castManager.state.value.isConnected
                }
            }
        if (!loaded) return null
        val selectedTrackId = player.currentSong.value?.id ?: return null
        syncPlayback.onLocalTrackLoaded()
        if (Settings.shared.autoLoadMore && queueCoordinator.recommendationBootstrapJob == null) {
            bootstrapRecommendations(queueCoordinator.recommendationSeedSongId ?: selectedTrackId)
        }
        return selectedTrackId
    }

    fun extendPlaylistBeforeSkip(resumePlayback: Boolean? = null): Boolean = queueCoordinator.extendPlaylistBeforeSkip(resumePlayback)

    fun playMix(
        seed: SongItem,
        startPlaying: Boolean,
        remoteRepeatMode: DcRepeatMode? = null,
    ) {
        playbackBenchmark.cancel()
        queueCoordinator.playMix(seed, startPlaying, remoteRepeatMode)
    }

    fun updatePendingRestorePosition(position: Long) = queueCoordinator.updatePendingRestorePosition(position)

    private fun bootstrapRecommendations(seedSongId: String) = queueCoordinator.bootstrapRecommendations(seedSongId)

    fun selectQueueChip(chipId: String) = queueCoordinator.selectQueueChip(chipId)

    private suspend fun advanceQueueAfterCurrent(completedPlaybackInstanceId: Long? = null) =
        queueCoordinator.advanceQueueAfterCurrent(completedPlaybackInstanceId)

    fun toggleVideoMode() = videoMode.toggleVideoMode()

    fun setVideoMode(wantVideo: Boolean) = videoMode.setVideoMode(wantVideo)

    fun changeMusicVideoResolution(quality: MusicVideoQuality) = videoMode.changeMusicVideoResolution(quality)

    private suspend fun <T> withQueueLoading(
        isPlaybackLoading: Boolean = false,
        block: suspend () -> T,
    ): T = queueCoordinator.withQueueLoading(isPlaybackLoading, block)

    /** Background BeatWeave analysis (BPM, key, beats) of the songs in mixed playlists. */
    val mixingAnalysis by lazy {
        Automix.analysisQueue(serviceScope, database.dao(), player.queueState) { song, urgent ->
            audioCacheManager.automixSourceFile(song, urgent = urgent)
        }
    }

    /** A complete local copy of [song] with its loudness gain, for the transition editor's live preview. */
    suspend fun mixPreviewSource(song: SongItem): MixPreviewSource? {
        val resource = fetchPlaybackResource(song, wantVideo = false).resource
        // Analysis may have kept verified audio even when the regular player has no offline source.
        val file = audioCacheManager.automixSourceFile(song, resource, urgent = true, localOnly = resource == null) ?: return null
        if (resource != null) return MixPreviewSource(file.path, resource.normalizationGain())
        return withContext(Dispatchers.IO) {
            val stored = database.dao().format(song.id).first()
            val bytes = file.length()
            if (bytes == 0L) return@withContext null
            val format = stored?.takeIf { it.contentLength == bytes }
            val gain =
                playbackNormalizationGain(
                    loudnessDb = format?.loudnessDb,
                    enabled = Settings.shared.audioNormalization,
                    level = Settings.shared.loudnessLevel,
                    perceptualLoudnessDb = format?.perceptualLoudnessDb,
                )
            MixPreviewSource(file.path, gain)
        }
    }

    private suspend fun fetchPlaybackResource(
        song: SongItem,
        wantVideo: Boolean = song.isVideoSong,
        readSpanProbe: Boolean = false,
    ): PlaybackFetchResult =
        withContext(Dispatchers.IO) {
            val connected = PlaybackNetworkStateStore.current.connected
            // Video mode stays on across songs, but a plain song has no video of its own, so its saved file wins.
            val skipSavedAudio = wantVideo && connected && (song.isVideoSong || song.isPodcast)
            cachedAudioResource(skipSavedAudio) { audioCacheManager.getCachedPlaybackResource(song, readSpanProbe = readSpanProbe) }
                ?.let { return@withContext PlaybackFetchResult(resource = it) }
            if (
                Settings.shared.devtoolsPlaybackClient == PlaybackClientCatalog.AUTOMATIC_ID ||
                Settings.shared.devtoolsPlaybackClient == PlaybackClientCatalog.SABR_FIRST_ID
            ) {
                val sessionFingerprint = GlobalYouTube.innerTube.sessionSnapshot().playbackSessionIdentityFingerprint()
                cachedAudioResource(skipSavedAudio) {
                    audioCacheManager.getSessionPreCachedResource(song, playbackAudioQuality(), sessionFingerprint)
                }?.let { return@withContext PlaybackFetchResult(resource = it) }
            }
            if (!connected && !song.isLocal && !song.id.startsWith("local_")) return@withContext PlaybackFetchResult()
            val hints = song.toAndroidContentHints(wantVideo = wantVideo)
            Timber.tag(MUSIC_VIDEO_TAG).d(
                "resource resolve start videoId=%s wantVideo=%s songIsVideo=%s quality=%s maxVideoHeight=%s",
                song.id,
                wantVideo,
                song.isVideoSong,
                Settings.shared.musicVideoQuality,
                hints.maxVideoHeight,
            )
            try {
                val resource =
                    streamResolver.resolve(
                        song.id,
                        hints,
                        playbackAudioQuality(),
                        sourceSong = song,
                    )
                Timber.tag(MUSIC_VIDEO_TAG).d(
                    "resource resolve success videoId=%s wantVideo=%s client=%s profile=%s hasVideo=%s directVideo=%s sabrVideo=%s audioItag=%s videoItag=%s videoMime=%s videoCodec=%s videoSize=%sx%s availableHeights=%s",
                    song.id,
                    wantVideo,
                    resource.clientName,
                    resource.profileId,
                    resource.hasVideo,
                    resource.hasDirectVideo,
                    resource.hasSabrVideo,
                    resource.itag,
                    resource.videoItag,
                    resource.videoMimeType,
                    resource.videoCodecs,
                    resource.videoWidth,
                    resource.videoHeight,
                    resource.availableVideoHeights,
                )
                PlaybackFetchResult(resource = resource)
            } catch (e: CancellationException) {
                Timber.tag(MUSIC_VIDEO_TAG).d("resource resolve cancelled videoId=%s wantVideo=%s", song.id, wantVideo)
                throw e
            } catch (e: Exception) {
                Timber.tag(MUSIC_VIDEO_TAG).w(e, "resource resolve failed videoId=%s wantVideo=%s", song.id, wantVideo)
                if (wantVideo) {
                    cachedAudioResource(wantVideo = true, videoResolutionFailed = true) {
                        audioCacheManager.getCachedPlaybackResource(song)
                    }?.let { return@withContext PlaybackFetchResult(resource = it) }
                    try {
                        Timber.tag(MUSIC_VIDEO_TAG).d("resource audio fallback start videoId=%s", song.id)
                        val audioResource =
                            streamResolver.resolve(
                                song.id,
                                song.toAndroidContentHints(wantVideo = false),
                                playbackAudioQuality(),
                                sourceSong = song,
                            )
                        Timber.tag(MUSIC_VIDEO_TAG).d(
                            "resource audio fallback success videoId=%s client=%s profile=%s audioItag=%s",
                            song.id,
                            audioResource.clientName,
                            audioResource.profileId,
                            audioResource.itag,
                        )
                        return@withContext PlaybackFetchResult(resource = audioResource)
                    } catch (e2: CancellationException) {
                        Timber.tag(MUSIC_VIDEO_TAG).d("resource audio fallback cancelled videoId=%s", song.id)
                        throw e2
                    } catch (fallbackError: Exception) {
                        Timber.tag(MUSIC_VIDEO_TAG).w(fallbackError, "resource audio fallback failed videoId=%s", song.id)
                    }
                }
                PlaybackFetchResult(
                    failure = e,
                    errorReason = getString(e.playbackErrorResource(Settings.shared.innerTubeCookie.isNotBlank())),
                )
            }
        }

    internal fun playFromSearch(request: VoiceSearchRequest) {
        val generation = PlaybackSelections.reserve()
        serviceScope.launch {
            automotivePlaybackRequestGate.start(AndroidListenTogetherManager.isGuestPlaybackLocked, generation)
            val result =
                try {
                    resolveVoicePlayback(request, generation)
                } catch (error: IllegalArgumentException) {
                    return@launch
                }
            media3Player?.apply {
                setMediaItems(result.mediaItems, result.startIndex, result.startPositionMs)
                prepare()
                play()
            }
        }
    }

    private fun automotiveQueueItem(entry: MusicQueueEntry): MediaItem =
        automotiveLibrary
            .playableItem(entry.song)
            .buildUpon()
            .setMediaId(AutomotiveMediaIds.queueSong(entry.key, entry.song.id))
            .build()

    private suspend fun resolveVoicePlayback(
        request: VoiceSearchRequest,
        generation: Long,
    ): MediaSession.MediaItemsWithStartPosition {
        playbackRestoreJob.join()
        if (!automotivePlaybackRequestGate.isCurrentGeneration(generation)) throw CancellationException()
        if (request.matchQuery.isBlank()) {
            val state = player.queueState.value
            val current = state.entries.getOrNull(state.currentIndex)
            if (current != null && !PlaybackNetworkStateStore.current.connected) {
                val index = offlineQueueEntryIndex(state.entries, state.currentIndex, offlineAvailability())
                if (index != null) {
                    return automotivePlaybackRequestGate.resolve(
                        generation,
                        listOf(automotiveQueueItem(state.entries[index])),
                        0,
                        if (index == state.currentIndex) player.currentPosition.value else C.TIME_UNSET,
                        replacesQueue = false,
                        canApply = !AndroidListenTogetherManager.isGuestPlaybackLocked,
                    )
                }
            }
            if (current != null && !BlockedContent.isBlocked(current.song) && PlaybackNetworkStateStore.current.connected) {
                Settings.shared.pendingContinuePlayback = false
                return automotivePlaybackRequestGate.resolve(
                    generation,
                    listOf(automotiveQueueItem(current)),
                    0,
                    player.currentPosition.value,
                    replacesQueue = false,
                    canApply = !AndroidListenTogetherManager.isGuestPlaybackLocked,
                )
            }
        }
        val voiceQueue = resolveVoiceSongs(request)
        val songs =
            offlineAutomotiveQueue(
                AutomotiveSongResolution(voiceQueue.songs, 0),
                PlaybackNetworkStateStore.current.connected,
                offlineAvailability(),
            )?.songs.orEmpty()
        return automotivePlaybackRequestGate
            .resolve(
                generation,
                songs.map(automotiveLibrary::playableItem),
                0,
                C.TIME_UNSET,
                queueTitle = request.matchQuery.takeIf(String::isNotBlank),
                playlistPage = voiceQueue.playlistPage,
                shuffleModeEnabled = false,
                canApply = !AndroidListenTogetherManager.isGuestPlaybackLocked,
            ).also { Settings.shared.pendingContinuePlayback = false }
    }

    private suspend fun resolveVoiceSongs(request: VoiceSearchRequest): AutomotiveVoiceQueue {
        val songs =
            try {
                withContext(Dispatchers.IO) { automotiveLibrary.resolveVoiceSearch(request) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.tag(TAG).w(error, "Voice search failed")
                AutomotiveVoiceQueue(emptyList())
            }
        if (songs.songs.isEmpty()) {
            val message = getString(Res.string.search_no_results)
            showPlaybackErrorToast(message)
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            throw IllegalArgumentException(message)
        }
        return songs
    }

    private fun showPlaybackErrorToast(reason: String) {
        PlaybackSnackbarEvents.emit(getString(R.string.playback_error_message, reason))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::player.isInitialized) {
            updateWidgetsNow()
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // The lifetime observer retains loading and remote playback; Media3 stops non-playing sessions immediately.
        if (!::player.isInitialized) return
        playbackBenchmark.cancel()
        saveFinalPlaybackState()
        flushPodcastProgress()
        taskRemoved.value = true
    }

    override fun onDestroy() {
        isDestroying = true
        isRunning = false
        if (!::player.isInitialized) {
            podcastWriterScope.cancel()
            serviceScope.cancel()
            super.onDestroy()
            return
        }
        try {
            playbackBenchmark.cancel()
            releasePlaybackState()
        } finally {
            compatSessionToken.value = null
            mediaSession?.release()
            MediaArtworkProvider.controllerPackages.clear()
            updateCastWakeLocks(false)
            MediaArtworkProvider.currentArtwork = null
            player.release()
            super.onDestroy()
        }
    }

    private fun releasePlaybackState() {
        // These writers outlive serviceScope. Only readers need to wait for their writes.
        saveFinalPlaybackState()
        val podcastWrite = flushPodcastProgress()
        if (podcastWrite != null) finalPodcastWrite = podcastWrite
        if (podcastWrite == null) podcastWriterScope.cancel() else podcastWrite.invokeOnCompletion { podcastWriterScope.cancel() }
        // A fading-out song's scrobble is queued before the scope that would finish it is cancelled.
        scrobbleManager.finishFadingOutSession()
        listeningHistory.flush()
        isRunning = false
        running.value = false
        if (Settings.shared.enableDiscordIntegration) {
            DiscordRpcManager.clear()
        }
        syncPlayback.release()
        AndroidDeviceConnect.manager.remote.detach(syncPlayback.port)
        castManager.closeImmediately()
        serviceScope.cancel()
    }

    private data class PlaybackFetchResult(
        val resource: PlaybackResource? = null,
        val errorReason: String? = null,
        val failure: Throwable? = null,
    )

    private fun isAuthorizedExternalMediaController(controller: MediaSession.ControllerInfo): Boolean =
        controller.isPackageNameVerified ||
            packageManager.getPackagesForUid(controller.uid)?.contains(controller.packageName) == true

    private fun isAssistantController(controller: MediaSession.ControllerInfo): Boolean {
        val packages =
            listOf("assistant", "voice_interaction_service")
                .mapNotNull { key ->
                    AndroidSettings.Secure
                        .getString(contentResolver, key)
                        ?.let(ComponentName::unflattenFromString)
                        ?.packageName
                }.toSet()
        return isVoiceSearchController(controller.packageName, controller.isPackageNameVerified, packages)
    }

    private inner class AutomotiveSessionCallback : MediaLibrarySession.Callback {
        override fun onMediaButtonEvent(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent,
        ): Boolean {
            val dismissed = intent.getBooleanExtra(MediaNotification.NOTIFICATION_DISMISSED_EVENT_KEY, false)
            // Ending the service on dismissal keeps the current song and position for restore.
            if (dismissed && dismissalMayEndService()) {
                // The save is async; reopening the app or pressing play meanwhile must keep the service.
                serviceScope.launch { stopPlaybackService(::dismissalMayEndService) }
                return true
            }
            if (dismissed) {
                // Media3 would follow with stop(), which only pauses; consume it so a cast receiver gets a single stop.
                (media3Player as? MediaSessionPlayer)?.clearCurrentSong()
                return true
            }
            return super.onMediaButtonEvent(session, controllerInfo, intent)
        }

        override fun onConnectAsync(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.ConnectionResult> =
            if (controller.controllerVersion == MediaSession.ControllerInfo.LEGACY_CONTROLLER_VERSION) {
                // Legacy browsers block main until this future completes; startup and restore also need main.
                Futures.immediateFuture(connectionResult(session, controller))
            } else {
                serviceScope.future {
                    (application as App).startup.await()
                    playbackRestoreJob.join()
                    connectionResult(session, controller)
                }
            }

        private fun connectionResult(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            Timber.tag(TAG).d(
                "Media controller connected trusted=%s version=%d",
                controller.isTrusted,
                controller.controllerVersion,
            )
            if (!canBrowseLibrary(session, controller)) {
                val authorized = isAuthorizedExternalMediaController(controller)
                val commands = MediaSession.ConnectionResult.DEFAULT_UNTRUSTED_SESSION_COMMANDS.buildUpon()
                if (authorized) {
                    commands.add(SessionCommand.COMMAND_CODE_SESSION_SET_RATING)
                    commands.add(MediaSessionConstants.CommandToggleLike)
                    commands.add(MediaSessionConstants.CommandToggleShuffle)
                    commands.add(MediaSessionConstants.CommandToggleRepeat)
                    commands.add(MediaSessionConstants.CommandToggleStartRadio)
                    MediaArtworkProvider.controllerPackages += controller.packageName
                }
                return MediaSession.ConnectionResult.accept(
                    commands.build(),
                    if (isAssistantController(controller)) {
                        automotivePlayerCommands()
                    } else {
                        externalTransportPlayerCommands()
                    },
                )
            }
            val sessionCommands =
                MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                    .buildUpon()
                    .add(MediaSessionConstants.CommandToggleLike)
                    .add(MediaSessionConstants.CommandToggleRepeat)
                    .add(MediaSessionConstants.CommandToggleShuffle)
                    .add(MediaSessionConstants.CommandToggleStartRadio)
                    .add(MediaSessionConstants.CommandAddToQueue)
                    .add(MediaSessionConstants.CommandAddToTargetPlaylist)
                    .build()
            MediaArtworkProvider.controllerPackages += controller.packageName
            return MediaSession.ConnectionResult.accept(
                sessionCommands,
                automotivePlayerCommands(),
            )
        }

        private fun canBrowseLibrary(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): Boolean =
            canBrowseAutomotiveLibrary(
                // The in-process Android Auto templates browse through their own controller.
                isTrusted =
                    controller.isTrusted ||
                        controller.uid == Process.myUid() ||
                        session.isMediaNotificationController(controller),
                isPackageNameVerified = controller.isPackageNameVerified,
                isAutoCompanion = session.isAutoCompanionController(controller),
            )

        override fun onDisconnected(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ) {
            automotiveRootBrowsableOnly.remove(controller)
            automotiveRootChildrenLimit.remove(controller)
            if (session.connectedControllers.none { it != controller && it.packageName == controller.packageName }) {
                MediaArtworkProvider.controllerPackages -= controller.packageName
            }
            Timber.tag(TAG).d("Media controller disconnected")
            super.onDisconnected(session, controller)
        }

        @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
        override fun onPlayerCommandRequest(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            playerCommand: Int,
        ): Int {
            if (AndroidListenTogetherManager.isGuestPlaybackLocked && isGuestRestrictedPlayerCommand(playerCommand)) {
                return SessionError.ERROR_PERMISSION_DENIED
            }
            if (playerCommand in
                setOf(Player.COMMAND_PLAY_PAUSE, Player.COMMAND_STOP, Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS)
            ) {
                playbackBenchmark.cancel()
            }
            return super.onPlayerCommandRequest(session, controller, playerCommand)
        }

        override fun onSetRating(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            rating: Rating,
        ): ListenableFuture<SessionResult> = setSongRating(player.currentSong.value, rating)

        override fun onSetRating(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaId: String,
            rating: Rating,
        ): ListenableFuture<SessionResult> {
            val id = AutomotiveMediaIds.queueSong(mediaId)?.songId ?: AutomotiveMediaIds.songId(mediaId) ?: mediaId
            val song = player.songQueue.value.firstOrNull { it.id == id } ?: player.currentSong.value?.takeIf { it.id == id }
            return setSongRating(song, rating)
        }

        private fun setSongRating(
            song: SongItem?,
            rating: Rating,
        ): ListenableFuture<SessionResult> {
            val result = setMediaSessionRating(song, rating)
            if (result == SessionResult.RESULT_SUCCESS) updateWidgetsNow()
            return Futures.immediateFuture(SessionResult(result))
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                MediaSessionConstants.ACTION_ADD_TO_TARGET_PLAYLIST -> {
                    val song = player.currentSong.value
                    val playlistId = Settings.shared.androidAutoTargetPlaylist
                    return serviceScope.future {
                        val result =
                            addAutomotiveSongToPlaylist(
                                this@MusicService,
                                database,
                                GlobalYouTubeRepository.instance,
                                playlistId,
                                song,
                            )
                        result.sessionError?.let { Toast.makeText(this@MusicService, it.message, Toast.LENGTH_SHORT).show() }
                        result
                    }
                }

                MediaSessionConstants.ACTION_ADD_TO_QUEUE -> {
                    return serviceScope.future {
                        addAutomotiveSongToQueue(
                            mediaId = args.getString(MediaConstants.EXTRA_KEY_MEDIA_ID),
                            isPlaybackLocked = { AndroidListenTogetherManager.isGuestPlaybackLocked },
                            resolve = { item ->
                                (application as App).startup.await()
                                playbackRestoreJob.join()
                                resolveMediaAdditions(listOf(item))
                            },
                            append = { items -> session.player.addMediaItems(items) },
                        )
                    }
                }

                MediaSessionConstants.ACTION_TOGGLE_LIKE -> {
                    toggleFavorite()
                }

                MediaSessionConstants.ACTION_TOGGLE_REPEAT -> {
                    if (AndroidListenTogetherManager.isGuestPlaybackLocked) {
                        return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
                    }
                    media3Player?.repeatMode = nextMediaSessionRepeatMode(_repeatMode.value)
                }

                MediaSessionConstants.ACTION_TOGGLE_SHUFFLE -> {
                    if (AndroidListenTogetherManager.isGuestPlaybackLocked) {
                        return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
                    }
                    media3Player?.shuffleModeEnabled = !player.isShuffleEnabled
                }

                MediaSessionConstants.ACTION_TOGGLE_START_RADIO -> {
                    if (AndroidListenTogetherManager.isGuestPlaybackLocked) {
                        return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
                    }
                    player.currentSong.value?.let { playMix(it, startPlaying = true) }
                }

                else -> {
                    return super.onCustomCommand(session, controller, customCommand, args)
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val browsableOnly =
                params?.extras?.getBoolean(MediaConstants.EXTRA_KEY_ROOT_CHILDREN_BROWSABLE_ONLY, true) ?: true
            automotiveRootBrowsableOnly[browser] = browsableOnly
            automotiveRootChildrenLimit[browser] =
                params?.extras?.getInt(MediaConstants.EXTRAS_KEY_ROOT_CHILDREN_LIMIT, 4)?.takeIf { it > 0 } ?: 4
            serviceScope.launch {
                (application as App).startup.await()
                automotiveLibrary.refreshLikedSongs()
            }
            PlaybackEventLog.info(
                PlaybackEventKind.PLAYER,
                "Automotive library root requested.",
                details =
                    mapOf(
                        "browsableOnly" to browsableOnly.toString(),
                        "maxCommandsForMediaItems" to browser.maxCommandsForMediaItems.toString(),
                    ),
            )
            return Futures.immediateFuture(LibraryResult.ofItem(automotiveLibrary.rootItem, params))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            serviceScope.future {
                (application as App).startup.await()
                if (page < 0 || pageSize <= 0) {
                    return@future LibraryResult.ofError(SessionError.ERROR_BAD_VALUE, params)
                }
                try {
                    val items =
                        automotiveLibrary.children(
                            parentId = parentId,
                            page = page,
                            pageSize = pageSize,
                            rootBrowsableOnly = automotiveRootBrowsableOnly[browser] ?: true,
                            rootChildLimit = automotiveRootChildrenLimit[browser] ?: 4,
                        )
                    Timber.tag(TAG).d(
                        "Automotive library children loaded root=%s page=%d count=%d",
                        parentId == AutomotiveMediaIds.ROOT,
                        page,
                        items.size,
                    )
                    LibraryResult.ofItemList(items, params)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Timber.tag(TAG).e(error, "Automotive library children failed")
                    LibraryResult.ofError(SessionError.ERROR_IO, params)
                }
            }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            serviceScope.future {
                (application as App).startup.await()
                try {
                    automotiveLibrary.item(mediaId)?.let { LibraryResult.ofItem(it, null) }
                        ?: LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Timber.tag(TAG).e(error, "Automotive library item lookup failed")
                    LibraryResult.ofError(SessionError.ERROR_IO)
                }
            }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> =
            serviceScope.future {
                (application as App).startup.await()
                if (query.isBlank()) {
                    LibraryResult.ofError(SessionError.ERROR_BAD_VALUE, params)
                } else {
                    try {
                        val count = automotiveLibrary.searchSongs(query).size
                        session.notifySearchResultChanged(browser, query, count, params)
                        LibraryResult.ofVoid(params)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Timber.tag(TAG).e(error, "Automotive library search failed")
                        LibraryResult.ofError(SessionError.ERROR_IO, params)
                    }
                }
            }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            serviceScope.future {
                (application as App).startup.await()
                if (query.isBlank() || page < 0 || pageSize <= 0) {
                    LibraryResult.ofError(SessionError.ERROR_BAD_VALUE, params)
                } else {
                    try {
                        LibraryResult.ofItemList(automotiveLibrary.search(query, page, pageSize), params)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Timber.tag(TAG).e(error, "Automotive library search results failed")
                        LibraryResult.ofError(SessionError.ERROR_IO, params)
                    }
                }
            }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<List<MediaItem>> =
            serviceScope.future {
                (application as App).startup.await()
                if (AndroidListenTogetherManager.isGuestPlaybackLocked) throw CancellationException()
                val playable = resolveMediaAdditions(mediaItems)
                if (playable.isEmpty() || AndroidListenTogetherManager.isGuestPlaybackLocked) throw CancellationException()
                playable
            }

        private suspend fun resolveMediaAdditions(mediaItems: List<MediaItem>): List<MediaItem> {
            val resolved =
                mediaItems.flatMap { item ->
                    val query = item.requestMetadata.searchQuery
                    if (query != null) {
                        val queue = resolveVoiceSongs(voiceSearchRequest(query, item.requestMetadata.extras))
                        queue.playlistPage?.let { page ->
                            GlobalYouTubeRepository.instance
                                .completePlaylistPage(page, applyContentFilters = false)
                                .songs
                                .fromPlaylist(queue.songs.firstOrNull()?.queuePlaylist)
                        } ?: queue.songs
                    } else {
                        automotiveLibrary.resolveAddition(item)
                    }
                }
            val playable =
                offlineAutomotiveQueue(
                    AutomotiveSongResolution(BlockedContent.filterSongs(resolved), 0),
                    PlaybackNetworkStateStore.current.connected,
                    offlineAvailability(),
                )?.songs.orEmpty()
            return playable.map(automotiveLibrary::playableItem)
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val generation = if (isForPlayback) PlaybackSelections.reserve() else null
            return serviceScope.future {
                if (generation != null) automotivePlaybackRequestGate.start(AndroidListenTogetherManager.isGuestPlaybackLocked, generation)
                (application as App).startup.await()
                if (generation != null) return@future resolveVoicePlayback(VoiceSearchRequest(""), generation)

                awaitPlaybackRestore()
                val state = player.queueState.value
                val _ = state.entries.getOrNull(state.currentIndex) ?: throw CancellationException()
                MediaSession.MediaItemsWithStartPosition(
                    state.entries.map(::automotiveQueueItem),
                    state.currentIndex,
                    player.currentPosition.value,
                )
            }
        }

        override fun onSetMediaItems(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            // Reserve arrival order now. Untrusted controllers must pass queue validation before taking over.
            val requestGeneration = PlaybackSelections.reserve()
            return serviceScope.future {
                val canBrowse = canBrowseLibrary(session, controller)
                val isAssistant = isAssistantController(controller)
                val canReplaceQueue = canBrowse || isAssistant
                if (canReplaceQueue) {
                    automotivePlaybackRequestGate.start(AndroidListenTogetherManager.isGuestPlaybackLocked, requestGeneration)
                }
                (application as App).startup.await()
                // Legacy controllers can connect before the saved queue is available for item lookup.
                awaitPlaybackRestore()
                if (!canResolveMediaSessionItems(
                        canBrowse = canBrowse,
                        isAssistant = isAssistant,
                        mediaItems = mediaItems,
                        entries = player.queueState.value.entries,
                    )
                ) {
                    throw CancellationException()
                }
                if (!canReplaceQueue) {
                    automotivePlaybackRequestGate.start(
                        AndroidListenTogetherManager.isGuestPlaybackLocked,
                        reservedGeneration = requestGeneration,
                    )
                }
                if (!automotivePlaybackRequestGate.isCurrentGeneration(requestGeneration)) throw CancellationException()
                val requestedItem = mediaItems.singleOrNull()
                val searchQuery = requestedItem?.requestMetadata?.searchQuery
                if (searchQuery != null) {
                    return@future resolveVoicePlayback(
                        voiceSearchRequest(searchQuery, requestedItem.requestMetadata.extras),
                        requestGeneration,
                    )
                }
                val selectedIndex = startIndex.takeIf(mediaItems.indices::contains) ?: 0
                val selectedItem = mediaItems.getOrNull(selectedIndex)
                val queueSelection = selectedItem?.mediaId?.let(AutomotiveMediaIds::queueSong)
                if (queueSelection != null) {
                    val activeQueueIndex = automotiveQueueIndex(selectedItem.mediaId, player.queueState.value.entries)
                    if (activeQueueIndex != null && !PlaybackNetworkStateStore.current.connected) {
                        val entries = player.queueState.value.entries
                        val index = offlineQueueEntryIndex(entries, activeQueueIndex, offlineAvailability())
                        return@future automotivePlaybackRequestGate.resolve(
                            requestGeneration,
                            listOfNotNull(index?.let { automotiveQueueItem(entries[it]) }),
                            0,
                            if (index == activeQueueIndex) startPositionMs else C.TIME_UNSET,
                            replacesQueue = false,
                            canApply = index != null && !AndroidListenTogetherManager.isGuestPlaybackLocked,
                        )
                    }
                    return@future automotivePlaybackRequestGate.resolve(
                        requestGeneration = requestGeneration,
                        mediaItems = mediaItems,
                        startIndex = selectedIndex,
                        startPositionMs = startPositionMs,
                        replacesQueue = false,
                        canApply =
                            activeQueueIndex != null &&
                                !AndroidListenTogetherManager.isGuestPlaybackLocked,
                    )
                }

                val pinnedQueue = requestedItem?.let { automotiveLibrary.resolvePinnedPlaylist(it) }
                val songQueue =
                    requestedItem?.let { item ->
                        resolveAutomotiveSearchSongQueue(
                            item = item,
                            library = automotiveLibrary,
                            mode = Settings.shared.androidAutoSongPlaybackMode,
                        )
                    }
                val individuallyResolvedSongs =
                    if (mediaItems.size != 1 || (pinnedQueue == null && songQueue == null)) {
                        mediaItems.map { item ->
                            if (requestedItem != null && AutomotiveMediaIds.browseSong(item.mediaId) != null && songQueue == null) {
                                null
                            } else {
                                automotiveLibrary.resolveSong(item)
                            }
                        }
                    } else {
                        emptyList()
                    }
                val resolution =
                    resolveAutomotiveSongRequest(
                        requestedItemCount = mediaItems.size,
                        requestedStartIndex = startIndex,
                        pinnedSongs = pinnedQueue?.songs,
                        singleItemQueue = songQueue,
                        individuallyResolvedSongs = individuallyResolvedSongs,
                    )
                val playable =
                    resolution?.let {
                        offlineAutomotiveQueue(
                            it,
                            PlaybackNetworkStateStore.current.connected,
                            offlineAvailability(),
                        )
                    }
                val songs =
                    playable
                        ?.songs
                        .orEmpty()
                        .withPlaylistTitle(requestedItem?.takeIf { songQueue != null }?.let(automotiveLibrary::playlistTitle))
                automotivePlaybackRequestGate.resolve(
                    requestGeneration = requestGeneration,
                    mediaItems = songs.map(automotiveLibrary::playableItem),
                    startIndex = playable?.startIndex ?: startIndex,
                    startPositionMs =
                        if (songQueue?.shuffle == true || playable?.retainsRequestedStartPosition == false) {
                            C.TIME_UNSET
                        } else {
                            startPositionMs
                        },
                    queueTitle =
                        pinnedQueue?.title
                            ?: requestedItem?.takeIf { songQueue != null }?.let { automotiveLibrary.queueTitle(it) },
                    shuffleModeEnabled = pinnedQueue?.shuffle ?: songQueue?.shuffle?.takeIf { it },
                    playlistPage = pinnedQueue?.playlistPage ?: songQueue?.playlistPage,
                    songPlaybackMode = songQueue?.songPlaybackMode,
                    canApply = playable != null && !AndroidListenTogetherManager.isGuestPlaybackLocked,
                )
            }
        }
    }

    /** The name Discord shows for the current queue. A Listen Together guest's title comes from the host. */
    private fun currentDiscordPlaylistName(): String? {
        val queue = player.queueState.value
        val song = queue.entries.getOrNull(queue.currentIndex)?.song ?: player.currentSong.value
        return resolveDiscordPlaylistName(
            playlist = song?.queuePlaylist,
            albumName = (player.currentSong.value ?: song)?.album?.name,
            queueTitle = queueTitle.value,
            isRadioQueue = queueCoordinator.explicitRadioQueue.value && !AndroidListenTogetherManager.isGuestPlaybackLocked,
        )
    }

    private fun syncDiscordState() {
        if (!externalReportingEnabled || !Settings.shared.enableDiscordIntegration) {
            DiscordRpcManager.clear()
            return
        }

        val song =
            player.currentSong.value?.let(SongMetadataState::apply) ?: run {
                DiscordRpcManager.clear()
                return
            }
        val cast = castManager.state.value.takeIf { it.isConnected }
        val isLoading =
            isPlaybackLoading.value ||
                (cast?.isBuffering ?: (player.wantsPlaybackState.value && player.playbackStateFlow.value == Player.STATE_BUFFERING))
        val isPlaying = !isLoading && (cast?.isPlaying ?: player.isPlaying.value)

        val timestamps =
            discordPlaybackTimestamps(
                now = System.currentTimeMillis(),
                positionMs = cast?.positionMs ?: player.currentPosition.value,
                durationMs = cast?.durationMs ?: player.duration.value,
                speed = if (cast != null) 1f else player.playbackSpeed(),
                playing = isPlaying,
            )

        val artistName = song.artists.displayNames().ifEmpty { getString(R.string.unknown_artist) }
        val songTitle = song.title

        val settings = Settings.shared
        val activity =
            DiscordActivityBuilder.build(
                song = song,
                artistName = artistName,
                albumName = song.album?.name,
                artistThumbnail =
                    song.artists
                        .firstOrNull()
                        ?.thumbnail
                        .takeIf { settings.discordRpcShowArtistIcon },
                songTitle = songTitle,
                startTimestamp = timestamps.start,
                endTimestamp = timestamps.end,
                advancedMode = settings.discordAdvancedMode,
                activityType = settings.discordActivityType.toIntOrNull() ?: 2,
                activityName = settings.discordActivityName,
                stateTemplate = settings.discordStateTemplate,
                detailsTemplate = settings.discordDetailsTemplate,
                albumTemplate = settings.discordAlbumTemplate,
                btn1Enabled = settings.discordButton1Enabled,
                btn1Label =
                    resolveDiscordButtonLabel(
                        settings.discordButton1Text,
                        DiscordDefaults.BUTTON1_LABEL,
                        getString(R.string.discord_button1_text_default),
                    ),
                btn1Url = settings.discordButton1Url,
                btn2Enabled = settings.discordButton2Enabled,
                btn2Label =
                    resolveDiscordButtonLabel(
                        settings.discordButton2Text,
                        DiscordDefaults.BUTTON2_LABEL,
                        getString(R.string.discord_button2_text_default),
                    ),
                btn2Url = settings.discordButton2Url,
                basicBtn1Label = getString(R.string.discord_button1_text_default),
                basicBtn2Label = getString(R.string.discord_button2_text_default),
                unknownAlbum = getString(R.string.discord_unknown_album),
                playlistName = currentDiscordPlaylistName(),
            )

        DiscordRpcManager.setActivity(
            activity = activity,
            songId = song.id,
            isPlaying = isPlaying,
            status = PresenceStatus.Online,
            isLoading = isLoading,
        )
    }
}
