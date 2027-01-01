package com.metrolist.shared.playback

import androidx.compose.runtime.snapshotFlow
import coil3.BitmapImage
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.maxBitmapSize
import coil3.size.Precision
import coil3.size.Size
import com.metrolist.shared.api.artwork.AnimatedArtworkService
import com.metrolist.shared.api.artwork.CanvasContentSource
import com.metrolist.shared.api.artwork.isEnabled
import com.metrolist.shared.cast.CastState
import com.metrolist.shared.deviceconnect.DcLocalPlaybackState
import com.metrolist.shared.equalizer.AudioSpectrumMeter
import com.metrolist.shared.equalizer.EqualizerProfiles
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.action_like
import com.metrolist.shared.generated.resources.menu_love_song
import com.metrolist.shared.generated.resources.menu_unlove_song
import com.metrolist.shared.generated.resources.unlike
import com.metrolist.shared.listentogether.PlaybackReadiness
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.artworkExplicitness
import com.metrolist.shared.network.OfflineModeException
import com.metrolist.shared.network.endWhenOfflineModeBlocks
import com.metrolist.shared.settings.AnimatedCoverResolution
import com.metrolist.shared.settings.MixedPlaylists
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.storage.IosPlaybackCache
import com.metrolist.shared.storage.IosPlaybackCapture
import com.metrolist.shared.ui.playback.preferredPlaybackDurationMs
import com.metrolist.shared.ui.settings.iosAppResourceEnvironment
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.utils.normalizePlaybackTempo
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import com.metrolist.shared.youtube.playback.PlaybackResource
import com.metrolist.shared.youtube.playback.withFreshClientPlaybackNonce
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.CValue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.readValue
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString.Companion.encodeUtf8
import org.jetbrains.compose.resources.getString
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.impl.use
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionOptionKey
import platform.AVFAudio.AVAudioSessionInterruptionOptionShouldResume
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeEnded
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionPortAirPlay
import platform.AVFAudio.AVAudioSessionPortBluetoothA2DP
import platform.AVFAudio.AVAudioSessionPortBluetoothHFP
import platform.AVFAudio.AVAudioSessionPortBluetoothLE
import platform.AVFAudio.AVAudioSessionPortCarAudio
import platform.AVFAudio.AVAudioSessionPortDescription
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.AVAudioSessionRouteChangePreviousRouteKey
import platform.AVFAudio.AVAudioSessionRouteChangeReasonKey
import platform.AVFAudio.AVAudioSessionRouteChangeReasonNewDeviceAvailable
import platform.AVFAudio.AVAudioSessionRouteChangeReasonOldDeviceUnavailable
import platform.AVFAudio.AVAudioSessionRouteDescription
import platform.AVFAudio.currentRoute
import platform.AVFAudio.outputVolume
import platform.AVFAudio.setActive
import platform.AVFoundation.AVAsset
import platform.AVFoundation.AVAudioTimePitchAlgorithmSpectral
import platform.AVFoundation.AVAudioTimePitchAlgorithmVarispeed
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerActionAtItemEndAdvance
import platform.AVFoundation.AVPlayerActionAtItemEndPause
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemDidPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeErrorKey
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemNewAccessLogEntryNotification
import platform.AVFoundation.AVPlayerItemNewErrorLogEntryNotification
import platform.AVFoundation.AVPlayerItemStatusFailed
import platform.AVFoundation.AVPlayerItemStatusReadyToPlay
import platform.AVFoundation.AVPlayerItemTimeJumpedNotification
import platform.AVFoundation.AVPlayerTimeControlStatusPlaying
import platform.AVFoundation.AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate
import platform.AVFoundation.AVQueuePlayer
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.CMTimeRangeValue
import platform.AVFoundation.actionAtItemEnd
import platform.AVFoundation.addPeriodicTimeObserverForInterval
import platform.AVFoundation.allowsExternalPlayback
import platform.AVFoundation.audioTimePitchAlgorithm
import platform.AVFoundation.automaticallyWaitsToMinimizeStalling
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.duration
import platform.AVFoundation.error
import platform.AVFoundation.forwardPlaybackEndTime
import platform.AVFoundation.loadedTimeRanges
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.prerollAtRate
import platform.AVFoundation.preventsDisplaySleepDuringVideoPlayback
import platform.AVFoundation.rate
import platform.AVFoundation.removeTimeObserver
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.seekToTime
import platform.AVFoundation.status
import platform.AVFoundation.timeControlStatus
import platform.AVFoundation.volume
import platform.CoreGraphics.CGSizeMake
import platform.CoreMedia.CMTime
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.CoreMedia.CMTimeRangeGetEnd
import platform.CoreMedia.kCMTimeInvalid
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.Foundation.NSUnderlyingErrorKey
import platform.Foundation.NSValue
import platform.Foundation.create
import platform.MediaPlayer.MPChangePlaybackPositionCommandEvent
import platform.MediaPlayer.MPMediaItemArtwork
import platform.MediaPlayer.MPMediaItemPropertyAlbumTitle
import platform.MediaPlayer.MPMediaItemPropertyArtist
import platform.MediaPlayer.MPMediaItemPropertyArtwork
import platform.MediaPlayer.MPMediaItemPropertyPlaybackDuration
import platform.MediaPlayer.MPMediaItemPropertyTitle
import platform.MediaPlayer.MPNowPlayingInfoCenter
import platform.MediaPlayer.MPNowPlayingInfoPropertyElapsedPlaybackTime
import platform.MediaPlayer.MPNowPlayingInfoPropertyMediaType
import platform.MediaPlayer.MPNowPlayingInfoPropertyPlaybackQueueCount
import platform.MediaPlayer.MPNowPlayingInfoPropertyPlaybackQueueIndex
import platform.MediaPlayer.MPNowPlayingInfoPropertyPlaybackRate
import platform.MediaPlayer.MPRemoteCommand
import platform.MediaPlayer.MPRemoteCommandCenter
import platform.MediaPlayer.MPRemoteCommandHandlerStatusCommandFailed
import platform.MediaPlayer.MPRemoteCommandHandlerStatusSuccess
import platform.UIKit.UIImage
import platform.darwin.NSObjectProtocol
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.time.TimeSource

internal sealed interface IosPlaybackOverlapEvent {
    val outgoing: Pair<Long, SongItem>
    val incoming: Pair<Long, SongItem>

    data class Started(
        override val outgoing: Pair<Long, SongItem>,
        override val incoming: Pair<Long, SongItem>,
    ) : IosPlaybackOverlapEvent

    data class Finished(
        override val outgoing: Pair<Long, SongItem>,
        override val incoming: Pair<Long, SongItem>,
    ) : IosPlaybackOverlapEvent

    data class Cancelled(
        override val outgoing: Pair<Long, SongItem>,
        override val incoming: Pair<Long, SongItem>,
        val resumed: Pair<Long, SongItem>,
    ) : IosPlaybackOverlapEvent
}

// A bridge file is rendered this long before the fade so the route never has to rebuild audio it already buffered.
private const val CROSSFADE_BRIDGE_LEAD_MS = 60_000L

// The least time between starting a bridge and its fade, which leaves room for rendering. A fade that was not planned
// before the song started is moved this far ahead.
private const val CROSSFADE_BRIDGE_LATE_MS = 5_000L

// How long the next song may take to be prepared after a seek close to the fade.
private const val CROSSFADE_BRIDGE_PREPARE_MS = 2_000L
private const val CROSSFADE_BRIDGE_QUEUE_MARGIN_MS = 1_500L
private const val CROSSFADE_BRIDGE_MIN_FADE_MS = 1_000L

// How much of the next song plays after its fade, so the bridge file always holds more than its mixed start even when
// the decoded length differs a little from the reported one.
private const val CROSSFADE_BRIDGE_INCOMING_REST_MS = 1_000L
private const val CROSSFADE_BRIDGE_MAX_SONG_MS = 10 * 60_000L
private const val CROSSFADE_BRIDGE_JOIN_TIMEOUT_MS = 1_000L

@OptIn(ExperimentalForeignApi::class)
class MusicPlayer internal constructor(
    initialPlayer: AVPlayer? = null,
    private val activateAudioSession: () -> Unit = { AVAudioSession.sharedInstance().setActive(true, error = null) },
    private val outputVolume: () -> Float,
    private val animatedArtworkService: AnimatedArtworkService = AnimatedArtworkService(GlobalYouTube.client),
) {
    constructor(
        animatedArtworkService: AnimatedArtworkService = AnimatedArtworkService(GlobalYouTube.client),
    ) : this(
        outputVolume = { AVAudioSession.sharedInstance().outputVolume },
        animatedArtworkService = animatedArtworkService,
    )

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var playbackReporter = YouTubePlaybackReporter(scope, GlobalYouTubeRepository.instance)

    private var player: AVPlayer = initialPlayer ?: newPlayer()
    internal var playbackCache: IosPlaybackCache? = null
    internal var onRemotePlay: (() -> Boolean)? = null
    internal var onRemotePause: (() -> Boolean)? = null
    internal var onRemoteTogglePlayPause: (() -> Boolean)? = null
    internal var isDeviceConnectFollower: () -> Boolean = { false }
    internal var canResumeOnBluetoothConnect: () -> Boolean = { false }
    internal var onRemoteCastPlayPause: ((Boolean?) -> Boolean)? = null
    private var castPlaybackState: CastState? = null

    internal fun updateCastPlayback(state: CastState) {
        if (state.isConnected && castPlaybackState == null) configureAudioSession()
        if (castPlaybackState != null && !state.isConnected && state.mediaVideoId == _currentSong.value?.id) {
            _currentPosition.value = state.positionMs
            _duration.value = state.durationMs
        }
        castPlaybackState = state.takeIf { it.isConnected }
        updateNowPlayingInfo()
    }

    internal val sabrPreparationFailures = MutableSharedFlow<IosAudioCaptureFailure>(extraBufferCapacity = 8)
    private val playbackCommandEvents = MutableStateFlow(0L)
    internal val playbackCommands = playbackCommandEvents.asStateFlow()
    private val automaticSeekEvents = MutableStateFlow(0L)
    internal val automaticSeeks = automaticSeekEvents.asStateFlow()
    internal var audioCaptureFailure: IosAudioCaptureFailure? = null
        private set
    private var playbackCapture: IosPlaybackCapture? = null
        set(value) {
            if (field !== value) playbackCache?.release(field)
            field = value
        }
    private var preparedPlayback: PreparedPlayback? = null
    private var fadingOut: FadingOutPlayback? = null
    private var crossfadeStartMs: Long? = null
    private var crossfadeEndMs: Long? = null
    private var crossfadeAwaitingIncoming = false
    private var crossfadeSkipAccepted = false
    private var crossfadeOutgoingInstance: Pair<Long, SongItem>? = null
    private var crossfadeIncomingInstance: Pair<Long, SongItem>? = null
    private var crossfadePlaybackReporter: YouTubePlaybackReporter? = null
    private val crossfadeReportingActiveFlow = MutableStateFlow(false)
    internal val isCrossfadeReportingActive: StateFlow<Boolean> = crossfadeReportingActiveFlow.asStateFlow()
    private val crossfadeCacheInstanceFlow = MutableStateFlow<Pair<Long, SongItem>?>(null)
    internal val crossfadeCacheInstance: StateFlow<Pair<Long, SongItem>?> = crossfadeCacheInstanceFlow.asStateFlow()
    private val crossfadeReportingEvents = MutableSharedFlow<IosPlaybackOverlapEvent>(extraBufferCapacity = 8)
    internal val playbackOverlapEvents: SharedFlow<IosPlaybackOverlapEvent> = crossfadeReportingEvents.asSharedFlow()
    private val completedPlaybackInstanceEvents = MutableSharedFlow<Long>(extraBufferCapacity = 8)
    internal val completedPlaybackInstances: SharedFlow<Long> = completedPlaybackInstanceEvents.asSharedFlow()
    private var silenceAnalysisJob: Job? = null
    private var silenceMapSongId: String? = null
    private var silenceMapPlaybackInstanceId: Long? = null
    private var silenceIntervals: List<SilenceInterval> = emptyList()
    private var lastSilenceSkipEndMs = 0L
    private var nextPlaybackInstanceId = 0L
    private var playbackInstanceId = 0L
    private val sampleChanges = Channel<Unit>(Channel.CONFLATED)
    private var playbackObservation: IosPlaybackObservation? = null
    private var loadedRangesDirty = true
    private var loadedRanges = emptyList<Pair<Long, Long>>()
    private var uiObserving = false
    private var sponsorBlockSongId: String? = null
    private var sponsorBlockSegmentStarts = emptyList<Long>()
    private var isPositionSeekPending = false
    private var volumeObservation: IosKeyValueObservation? = null
    private var stopAfterSongFade = false
    private var singlePlayerRoute = false
    internal var airPlayRoute = false
        private set
    private var crossfadeBridge: CrossfadeBridge? = null

    // Where the current item stops ahead of its real end so a bridge can follow it.
    private var crossfadeSwitchMs: Long? = null

    // The file behind the current item when a bridge crossfade started it, and how much of its start holds the previous tail.
    private var bridgeFile: String? = null
    private var bridgeHeadMs = 0L

    // A Mix file starts at the transition and continues at the incoming cue, which need not be zero.
    private var bridgeOffsetMs = 0L
    internal var mix: IosMix? = null

    private fun songTime(fileMs: Long) = (fileMs + bridgeOffsetMs).coerceAtLeast(0L)

    private fun fileTime(songMs: Long) = (songMs - bridgeOffsetMs).coerceAtLeast(0L)

    // Set while the mixed start of the current bridge file plays, since the previous song can still be heard there.
    private var bridgeOverlap: BridgeOverlap? = null
    private val retiredBridgeFiles = mutableListOf<String>()
    internal val sleepTimerProgress = MutableSharedFlow<Pair<Long, Long>>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    internal fun setUiObserving(observing: Boolean) {
        uiObserving = observing
        sampleChanges.trySend(Unit)
    }

    internal fun setSponsorBlockSegmentStarts(
        songId: String?,
        starts: List<Long>,
    ) {
        sponsorBlockSongId = songId
        sponsorBlockSegmentStarts = starts
        sampleChanges.trySend(Unit)
    }

    internal fun setStopAfterSongFade(enabled: Boolean) {
        if (stopAfterSongFade == enabled) return
        stopAfterSongFade = enabled
        sampleChanges.trySend(Unit)
    }

    internal fun currentPositionMs(): Long =
        castPlaybackState?.positionMs
            ?: nativePositionMs().coerceAtMost(_duration.value.takeIf { it > 0L } ?: Long.MAX_VALUE)

    private fun nativePositionMs(): Long {
        if (isResourceReloadSeekPending || isPositionSeekPending || player.currentItem == null) {
            return _currentPosition.value
        }
        val seconds = CMTimeGetSeconds(player.currentTime())
        return if (seconds.isFinite() && seconds >= 0.0) {
            songTime((seconds * 1000).roundToLong())
        } else {
            _currentPosition.value
        }
    }

    internal var failedPlaybackWanted = false
        private set

    internal var wantsPlayback = false
        private set(value) {
            field = value
            sampleChanges.trySend(Unit)
        }
    private var wasPlayingBeforeInterruption = false
    private var pendingInterruptionRecovery = false
    private var audioSessionInterrupted = false
    private var audioSessionEventGeneration = 0L
    private var bluetoothOutputs = emptySet<String>()
    private val pauseOnMute = PauseOnMuteController()
    private val itemStateObserverTokens = mutableListOf<NSObjectProtocol>()
    private var endObserverToken: NSObjectProtocol? = null
    private var failObserverToken: NSObjectProtocol? = null
    private var interruptionObserverToken: NSObjectProtocol? = null
    private var routeChangeObserverToken: NSObjectProtocol? = null
    private val remoteTargets = mutableListOf<Pair<MPRemoteCommand, Any>>()
    private var publishedDurationMs = -1L
    private var metadataDurationSeconds: Long? = null
    private var artworkJob: Job? = null
    private var animatedArtworkJob: Job? = null
    private var nowPlayingArtworkGeneration = 0L
    private val nowPlayingSong = MutableStateFlow<SongItem?>(null)
    private var deviceConnectPlayback: DcLocalPlaybackState? = null
    private var hasActiveNowPlayingSession = false
    private var nowPlayingArtwork: MPMediaItemArtwork? = null
    private var nowPlayingArtworkImage: UIImage? = null
    private var nowPlayingAnimatedArtwork: Map<String, Any> = emptyMap()
    private var activeAnimatedArtworkIds: Set<String> = emptySet()
    private var animatedArtworkAlbumId: String? = null
    private var animatedArtworkSettingsKey: List<Any>? = null
    private var didEmitEof = false
    private var pendingEofPlaybackInstanceId: Long? = null
    private var isQueueTransitionPending = false
    internal val queueTransitionPending: Boolean
        get() = isQueueTransitionPending
    internal val crossfadeTransitionPending: Boolean
        get() = crossfadeStartMs != null || crossfadeAwaitingIncoming || fadingOut != null || bridgeOverlap != null
    private var resourceReloadGeneration = 0L
    private var isResourceReloadSeekPending = false
    private var audioProcessingReady = true
    private var audioTapInstalled = false
    private var audioTapAttempted = false
    private var audioTapGain = MutableStateFlow(1f)
    private val activePitchAvailability = MutableStateFlow(MutableStateFlow(false))

    @OptIn(ExperimentalCoroutinesApi::class)
    val isPitchProcessingAvailable: StateFlow<Boolean> =
        activePitchAvailability
            .flatMapLatest {
                it
            }.stateIn(scope, SharingStarted.Eagerly, false)

    private data class PreparedPlayback(
        val song: SongItem,
        var resource: PlaybackResource,
        val player: AVPlayer,
        val item: AVPlayerItem,
        val asset: AVAsset,
        val queueIndex: Int,
        val entryKey: Long?,
        val capture: IosPlaybackCapture? = null,
        var audioProcessingReady: Boolean = true,
        var audioTapInstalled: Boolean = false,
        var audioTapAttempted: Boolean = false,
        val audioTapGain: MutableStateFlow<Float> = MutableStateFlow(1f),
        val pitchAvailability: MutableStateFlow<Boolean> = MutableStateFlow(canUseIosAudioProcessingTap(resource, resource.url)),
        var observations: List<IosKeyValueObservation> = emptyList(),
        var positionObserver: Any? = null,
    ) {
        fun closeObservations() {
            observations.forEach { it.close() }
            observations = emptyList()
            positionObserver?.let(player::removeTimeObserver)
            positionObserver = null
        }
    }

    private class FadingOutPlayback(
        val player: AVPlayer,
        val capture: IosPlaybackCapture?,
        val startMs: Long,
        val endMs: Long,
        val bridgeOffsetMs: Long,
        val audioTapInstalled: Boolean,
        val audioTapGain: MutableStateFlow<Float>,
        val outgoing: Pair<Long, SongItem>,
        val incoming: Pair<Long, SongItem>,
        val reporter: YouTubePlaybackReporter,
        val resource: PlaybackResource?,
    ) {
        var timeObserver: Any? = null

        fun positionMs(): Long {
            val seconds = CMTimeGetSeconds(player.currentTime())
            return if (seconds.isFinite() && seconds >= 0.0) ((seconds * 1000).toLong() + bridgeOffsetMs).coerceAtLeast(0L) else endMs
        }
    }

    private class CrossfadeBridge(
        val prepared: PreparedPlayback,
        val path: String,
        var switchMs: Long,
        var fadeMs: Long,
        val configuredFadeMs: Long,
        val origin: String? = null,
    ) {
        var job: Job? = null
        var offsetMs = 0L
        var switchFrame: Long? = null
        var edits: Job? = null
        var rendered = false
        var failed = false
        var item: AVPlayerItem? = null
        var itemReady = false
        var queued = false
        var audioTapInstalled = false
        var audioTapAttempted = false
        var observation: IosKeyValueObservation? = null
        var joinTimeout: Job? = null
        var durationMs = 0L
        var nextSwitchMs: Long? = null
        val audioTapGain = MutableStateFlow(1f)
        val pitchAvailability = MutableStateFlow(prepared.pitchAvailability.value)
        var outgoingGain = 1f
        var incomingGain = 1f
    }

    /** The previous song at [switchMs] plus a file time is what plays in the bridge's mixed start, which ends at [endMs]. */
    private class BridgeOverlap(
        val switchMs: Long,
        val endMs: Long,
        val mixedGain: Float,
        val outgoing: Pair<Long, SongItem>?,
        val incoming: Pair<Long, SongItem>?,
        val reporter: YouTubePlaybackReporter?,
        val resource: PlaybackResource?,
    ) {
        fun withoutReporting(): BridgeOverlap =
            if (outgoing == null) this else BridgeOverlap(switchMs, endMs, mixedGain, null, null, null, null)
    }

    private data class ResourceReloadFallback(
        val item: AVPlayerItem,
        val resource: PlaybackResource?,
        val metadataDurationSeconds: Long?,
        val durationMs: Long,
        val audioTapInstalled: Boolean,
        val audioTapAttempted: Boolean,
        val audioTapGain: MutableStateFlow<Float>,
        val pitchAvailability: MutableStateFlow<Boolean>,
        val capture: IosPlaybackCapture?,
        val bridgeFile: String?,
        val bridgeHeadMs: Long,
        val bridgeOffsetMs: Long,
        val crossfadeSwitchMs: Long?,
    ) {
        // The mixed start without the previous song's reporting, so a failed reload keeps the gain the file was mixed for.
        var mixedStart: BridgeOverlap? = null
    }

    private var resourceReloadFallback: ResourceReloadFallback? = null
        set(value) {
            if (field !== value) {
                playbackCache?.release(field?.capture)
            }
            field = value
        }

    private val _currentSong = MutableStateFlow<SongItem?>(null)
    val currentSong: StateFlow<SongItem?> = _currentSong.asStateFlow()
    private val playbackInstanceFlow = MutableStateFlow<Pair<Long, SongItem>?>(null)
    internal val playbackInstance: StateFlow<Pair<Long, SongItem>?> = playbackInstanceFlow.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()
    private val _isWaitingToPlay = MutableStateFlow(false)
    val isWaitingToPlay: StateFlow<Boolean> = _isWaitingToPlay.asStateFlow()

    private val _volume = MutableStateFlow(1f)
    val volume: StateFlow<Float> = _volume.asStateFlow()
    private var sleepTimerGain: Float = 1f

    fun setSleepTimerGain(gain: Float) {
        sleepTimerGain = gain.coerceIn(0f, 1f)
        applyPlaybackVolume()
    }

    private val _playbackSpeed = MutableStateFlow(normalizePlaybackTempo(Settings.shared.playbackSpeed) ?: 1f)
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()
    private val _playbackPitch = MutableStateFlow(normalizePlaybackTempo(Settings.shared.playbackPitch) ?: 1f)
    val playbackPitch: StateFlow<Float> = _playbackPitch.asStateFlow()

    private val _currentPosition = MutableStateFlow(0L)
    val currentPosition: StateFlow<Long> = _currentPosition.asStateFlow()

    private val _bufferedPosition = MutableStateFlow(0L)
    val bufferedPosition: StateFlow<Long> = _bufferedPosition.asStateFlow()

    private val _duration = MutableStateFlow(0L)
    val duration: StateFlow<Long> = _duration.asStateFlow()

    private val _currentPlaybackResource = MutableStateFlow<PlaybackResource?>(null)
    val currentPlaybackResource: StateFlow<PlaybackResource?> = _currentPlaybackResource.asStateFlow()

    private val transitionRequestsFlow = MutableSharedFlow<SongItem>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    internal val transitionRequests: SharedFlow<SongItem> = transitionRequestsFlow.asSharedFlow()

    private val _queuePlaybackRequests =
        MutableSharedFlow<QueuePlaybackRequest>(
            replay = 0,
            extraBufferCapacity = 64,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    val queuePlaybackRequests: SharedFlow<QueuePlaybackRequest> = _queuePlaybackRequests.asSharedFlow()

    private val nextTrackRequestFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    internal val nextTrackRequests: SharedFlow<Unit> = nextTrackRequestFlow.asSharedFlow()
    private val previousTrackRequestFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    internal val previousTrackRequests: SharedFlow<Unit> = previousTrackRequestFlow.asSharedFlow()
    private val seekRequestFlow =
        MutableSharedFlow<Pair<Long, Boolean>>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    internal val seekRequests: SharedFlow<Pair<Long, Boolean>> = seekRequestFlow.asSharedFlow()

    private var _latestQueuePlaybackRequestId: Long = 0L
    val latestQueuePlaybackRequestId: Long
        get() = _latestQueuePlaybackRequestId

    private val _onEOF =
        MutableSharedFlow<Long>(
            replay = 0,
            extraBufferCapacity = 1,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    val onEOF: SharedFlow<Long> = _onEOF.asSharedFlow()

    internal var isListenTogetherGuest: () -> Boolean = { false }
    internal var isListenTogetherActive: () -> Boolean = { false }
    private val readinessFlow = MutableStateFlow(PlaybackReadiness.IDLE)
    internal val readiness: StateFlow<PlaybackReadiness> = readinessFlow.asStateFlow()

    private val _loadError = MutableStateFlow<String?>(null)
    val loadError: StateFlow<String?> = _loadError.asStateFlow()

    private val queue = MusicQueue()
    val songQueue: StateFlow<List<SongItem>> = queue.songs
    val queueState: StateFlow<MusicQueueState> = queue.state
    val currentMediaItemIndex: StateFlow<Int> = queue.currentIndex

    var videoEnabled: Boolean = false
    var videoFrameListener: ((Any) -> Unit)? = null

    val isShuffleEnabled: Boolean
        get() = queue.isShuffled

    init {
        configureAudioSession(activate = false)
        observeAudioSessionNotifications()
        configureRemoteCommands()

        scope.launch {
            combine(
                nowPlayingSong,
                SongLikeState.likedSongIdsForDisplay,
                snapshotFlow { Settings.shared.appLanguage },
            ) { song, likedIds, language -> (song != null && song.id in likedIds) to language }
                .distinctUntilChanged()
                .collect { (liked, _) ->
                    val environment = iosAppResourceEnvironment()
                    val likeCommand = MPRemoteCommandCenter.sharedCommandCenter().likeCommand
                    likeCommand.active = liked
                    likeCommand.localizedTitle =
                        getString(environment, if (liked) Res.string.menu_unlove_song else Res.string.menu_love_song)
                    likeCommand.localizedShortTitle = getString(environment, if (liked) Res.string.unlike else Res.string.action_like)
                }
        }
        scope.launch {
            snapshotFlow { Settings.shared.audioNormalization to Settings.shared.loudnessLevel }.distinctUntilChanged().collect {
                applyPlaybackVolume()
                sampleChanges.trySend(Unit)
            }
        }
        scope.launch {
            combine(
                snapshotFlow { EqualizerProfiles.configuration.isIdentity },
                snapshotFlow { Settings.shared.audioNormalization to Settings.shared.loudnessLevel },
                _playbackPitch,
                AudioSpectrumMeter.hasConsumers,
            ) { eqIdentity, normalization, pitch, meterActive ->
                listOf(eqIdentity, normalization, pitch, meterActive)
            }.distinctUntilChanged().collect {
                ensureAudioTapIfNeeded()
            }
        }
        scope.launch {
            snapshotFlow { Settings.shared.mixedPlaylistsJson }.collect {
                applyPlaybackVolume()
                ensureAudioTapIfNeeded()
                sampleChanges.trySend(Unit)
            }
        }
        scope.launch {
            snapshotFlow { Triple(Settings.shared.crossfadeEnabled, Settings.shared.crossfadeDuration, Settings.shared.crossfadeGapless) }
                .distinctUntilChanged()
                .collect { (enabled, _, _) ->
                    if (!enabled) {
                        val _ = completeCrossfadeBridge()
                        cancelActiveCrossfade()
                        cancelBridgeHead()
                    }
                    sampleChanges.trySend(Unit)
                }
        }
        scope.launch {
            combine(
                snapshotFlow { Settings.shared.pauseOnMute },
                _isPlaying,
                pauseOnMute.isPausedByMute,
            ) { enabled, playing, pausedByMute ->
                enabled to (playing || pausedByMute)
            }.distinctUntilChanged().collectLatest { (enabled, active) ->
                if (!enabled) {
                    pauseOnMute.reset()
                } else if (active) {
                    val observation =
                        IosKeyValueObservation(AVAudioSession.sharedInstance(), listOf("outputVolume"), scope) {
                            outputVolumeChanged()
                        }
                    volumeObservation = observation
                    try {
                        pauseOnMute.reset(muted = outputVolume() <= 0f)
                        awaitCancellation()
                    } finally {
                        observation.close()
                        if (volumeObservation === observation) volumeObservation = null
                    }
                }
            }
        }
        scope.launch {
            snapshotFlow { Settings.shared.skipSilence }.distinctUntilChanged().collect { enabled ->
                if (enabled) {
                    val song = _currentSong.value
                    val resource = _currentPlaybackResource.value
                    if (song != null && resource != null) startSilenceAnalysis(song, resource)
                } else {
                    silenceAnalysisJob?.cancel()
                    silenceAnalysisJob = null
                    silenceMapSongId = null
                    silenceMapPlaybackInstanceId = null
                    silenceIntervals = emptyList()
                }
                sampleChanges.trySend(Unit)
            }
        }
        scope.launch {
            SongMetadataState.revision.collect { updateNowPlayingInfo() }
        }
        scope.launch {
            PlaybackNetworkStateStore.blocked.collect { blocked -> if (blocked) releaseInternetItems() }
        }
        scope.launch {
            combine(songQueue, currentMediaItemIndex) { _, _ -> Unit }.collect { sampleChanges.trySend(Unit) }
        }
        scope.launch {
            var initialized = false
            combine(
                snapshotFlow { nowPlayingAnimatedArtworkSettingsKey() },
                PlaybackNetworkStateStore.state,
            ) { key, network -> key to Settings.shared.isAnimatedArtworkAllowedOnNetwork(network) }
                .distinctUntilChanged()
                .collect { (_, allowed) ->
                    if (!initialized) {
                        initialized = true
                        return@collect
                    }
                    if (!hasActiveNowPlayingSession) return@collect
                    val song = nowPlayingSong.value ?: return@collect
                    if (!allowed || !isNowPlayingAnimatedArtworkEnabled()) {
                        clearNowPlayingAnimatedArtwork(updateInfo = true)
                    } else {
                        loadNowPlayingAnimatedArtwork(song, forceReload = true)
                    }
                }
        }
        scope.launch {
            var lastPublishedRendering: Boolean? = null
            for (signal in sampleChanges) {
                if (_currentSong.value == null) continue
                purgeRetiredBridgeFiles()
                val _ = completeCrossfadeBridge()
                val activePlayer = player
                val isRendering = activePlayer.timeControlStatus == AVPlayerTimeControlStatusPlaying
                _isWaitingToPlay.value = activePlayer.timeControlStatus == AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate
                val rawCurrentSec = CMTimeGetSeconds(activePlayer.currentTime())
                val currentSec = if (rawCurrentSec.isFinite() && rawCurrentSec >= 0.0) rawCurrentSec else null
                val currentItem = activePlayer.currentItem
                if (currentItem != null) {
                    if (currentItem.status == AVPlayerItemStatusFailed) {
                        handlePlaybackFailed()
                    } else {
                        readinessFlow.value =
                            if (currentItem.status ==
                                AVPlayerItemStatusReadyToPlay
                            ) {
                                PlaybackReadiness.READY
                            } else {
                                PlaybackReadiness.BUFFERING
                            }
                        if (currentItem.status == AVPlayerItemStatusReadyToPlay && isRendering) resourceReloadFallback = null
                        val durSec = CMTimeGetSeconds(currentItem.duration)
                        val actualDurMs = if (durSec.isFinite() && durSec > 0) songTime((durSec * 1000).toLong()) else 0L
                        val durationMs = updatePlaybackDuration(actualDurMs)
                        val nativeEndMs = correctedNativeDurationMs(durationMs, actualDurMs)
                        val currentMs = currentSec?.let { songTime((it * 1000).roundToLong()) } ?: 0L
                        if (loadedRangesDirty) {
                            loadedRangesDirty = false
                            loadedRanges =
                                currentItem.loadedTimeRanges.mapNotNull { value ->
                                    val range = (value as? NSValue)?.CMTimeRangeValue ?: return@mapNotNull null
                                    val start = range.useContents { CMTimeGetSeconds(start.readValue()) }
                                    val end = CMTimeGetSeconds(CMTimeRangeGetEnd(range))
                                    if (start.isFinite() && end.isFinite() && start >= 0.0 && end >= start) {
                                        songTime((start * 1000).toLong()) to songTime((end * 1000).toLong())
                                    } else {
                                        null
                                    }
                                }
                        }
                        _bufferedPosition.value = loadedPlaybackBufferEndMs(currentMs, durationMs, loadedRanges)
                        if (currentSec != null && !isResourceReloadSeekPending && !isPositionSeekPending) {
                            _currentPosition.value = currentMs.coerceAtMost(_duration.value.takeIf { it > 0L } ?: Long.MAX_VALUE)
                            if (bridgeOverlap?.let { currentMs >= it.endMs } == true) finishBridgeOverlap(currentMs)
                            skipDetectedSilence(currentMs)
                            if (!isPositionSeekPending) {
                                updatePreparedPlayback(currentMs, nativeEndMs.takeIf { it > 0L } ?: durationMs)
                                releaseUnusedCrossfadeSwitch(currentMs)
                            }
                            if (player == activePlayer && nativeEndMs != actualDurMs && currentMs >= nativeEndMs) {
                                notifyPlaybackEnded()
                            }
                        }
                    }
                }

                val currentlyRendering =
                    if (player == activePlayer) isRendering else player.timeControlStatus == AVPlayerTimeControlStatusPlaying
                if (lastPublishedRendering != currentlyRendering) {
                    lastPublishedRendering = currentlyRendering
                    if (wantsPlayback || !currentlyRendering) updateNowPlayingInfo()
                }

                val overlap = crossfadeIncomingInstance?.takeIf { crossfadeReportingActiveFlow.value }
                val overlapPlayer = preparedPlayback?.takeIf { overlap != null }?.player
                val overlapPositionSeconds = overlapPlayer?.let { CMTimeGetSeconds(it.currentTime()) }
                if (overlap != null && overlapPlayer != null) {
                    playbackReporter.onPlaybackSample(
                        playbackInstanceId = requireNotNull(crossfadeOutgoingInstance).first,
                        resource = _currentPlaybackResource.value,
                        positionMs = _currentPosition.value,
                        isRendering = currentlyRendering,
                        wantsPlayback = wantsPlayback,
                        playbackSpeed = _playbackSpeed.value,
                    )
                    requireNotNull(crossfadePlaybackReporter).onPlaybackSample(
                        playbackInstanceId = overlap.first,
                        resource = preparedPlayback?.resource,
                        positionMs =
                            overlapPositionSeconds
                                ?.takeIf { it.isFinite() && it >= 0.0 }
                                ?.let { (it * 1000).toLong() }
                                ?: 0L,
                        isRendering = overlapPlayer.timeControlStatus == AVPlayerTimeControlStatusPlaying,
                        wantsPlayback = wantsPlayback,
                        playbackSpeed = _playbackSpeed.value,
                    )
                } else {
                    playbackReporter.onPlaybackSample(
                        playbackInstanceId = playbackInstanceId,
                        resource = _currentPlaybackResource.value,
                        positionMs = _currentPosition.value,
                        isRendering = currentlyRendering,
                        wantsPlayback = wantsPlayback,
                        playbackSpeed = _playbackSpeed.value,
                    )
                    fadingOut?.let(::sampleFadeOut)
                    bridgeOverlap?.let { sampleBridgeTail(it) }
                }
                sleepTimerProgress.tryEmit(_currentPosition.value to _duration.value)
                updatePlaybackObservation()
            }
        }
    }

    // A queue player lets a crossfade bridge follow the current item; with a single item it behaves like AVPlayer.
    private fun newPlayer(): AVPlayer =
        AVQueuePlayer().apply {
            actionAtItemEnd = AVPlayerActionAtItemEndPause
            automaticallyWaitsToMinimizeStalling = true
            preventsDisplaySleepDuringVideoPlayback = false
            // External playback hands the stream to the AirPlay receiver, which plays it silently. The phone must render it.
            allowsExternalPlayback = false
        }

    private fun audioTimePitchAlgorithm(speed: Float) =
        if (speed == 1f) AVAudioTimePitchAlgorithmVarispeed else AVAudioTimePitchAlgorithmSpectral

    private fun normalizationGain(resource: PlaybackResource?): Float =
        playbackNormalizationGain(
            resource?.loudnessDb,
            Settings.shared.audioNormalization,
            Settings.shared.loudnessLevel,
            resource?.perceptualLoudnessDb,
        )

    // AVQueuePlayer can advance before the item observer runs. Keep its volume constant across a Mix handoff.
    private fun normalizeInTap(song: SongItem?): Boolean =
        airPlayRoute || (!singlePlayerRoute && song?.queuePlaylist?.mixingOrigin?.let(MixedPlaylists::isMixed) == true)

    private fun needsAudioTap(
        resource: PlaybackResource?,
        song: SongItem,
    ): Boolean {
        val gain = normalizationGain(resource)
        return (normalizeInTap(song) && gain != 1f) ||
            needsIosAudioProcessingTap(
                equalizerIdentity = EqualizerProfiles.configuration.isIdentity,
                normalizationGain = gain,
                pitch = _playbackPitch.value,
                spectrumMeterActive = AudioSpectrumMeter.hasConsumers.value,
            )
    }

    private fun ensureAudioTapIfNeeded() {
        val song = _currentSong.value ?: return
        val resource = _currentPlaybackResource.value ?: return
        if (!audioTapInstalled && !audioTapAttempted && audioProcessingReady &&
            canUseIosAudioProcessingTap(resource, resource.url) &&
            needsAudioTap(resource, song) &&
            _loadError.value == null &&
            playbackInstanceId > 0L
        ) {
            replacePlaybackResource(song, resource)
        }
        val prepared = preparedPlayback
        if (prepared != null && !prepared.audioTapInstalled && !prepared.audioTapAttempted &&
            prepared.audioProcessingReady &&
            crossfadeStartMs == null && !crossfadeAwaitingIncoming &&
            canUseIosAudioProcessingTap(prepared.resource, prepared.resource.url) &&
            needsAudioTap(prepared.resource, prepared.song)
        ) {
            if (completeCrossfadeBridge()) return
            val nextSong = prepared.song
            val nextResource = prepared.resource
            val nextIndex = prepared.queueIndex
            cancelPreparedPlayback()
            preparedPlayback = createPreparedPlayback(nextSong, nextResource, nextIndex)
        }
    }

    internal fun updatePlaybackDuration(nativeDurationMs: Long): Long {
        val durationMs = preferredPlaybackDurationMs(metadataDurationSeconds, nativeDurationMs)
        if (durationMs <= 0L) return durationMs
        _duration.value = durationMs
        if (publishedDurationMs != durationMs) updateNowPlayingInfo()
        if (metadataDurationSeconds == null && nativeDurationMs > 0L && !isQueueTransitionPending &&
            queue.currentItem()?.id == _currentSong.value?.id
        ) {
            queue.updateCurrentDuration((durationMs + 999L) / 1000L)?.let { updatedSong ->
                _currentSong.value = updatedSong
                playbackInstanceFlow.value =
                    playbackInstanceFlow.value?.let { instance ->
                        if (instance.second.id == updatedSong.id) instance.first to updatedSong else instance
                    }
            }
        }
        return durationMs
    }

    private fun configureAudioSession(activate: Boolean = true) {
        val _ =
            runCatching {
                val session = AVAudioSession.sharedInstance()
                // Reapplying the category to an active session can reconfigure the audio route on resume.
                if (session.category != AVAudioSessionCategoryPlayback) {
                    session.setCategory(AVAudioSessionCategoryPlayback, error = null)
                }
                if (activate) {
                    audioSessionInterrupted = false
                    activateAudioSession()
                    logAudioSession("iOS audio session activated")
                }
            }
    }

    private fun logAudioSession(
        message: String,
        reason: String? = null,
    ) {
        // Reading the live route and sample rate here can block playback on the audio service.
        PlaybackEventLog.info(
            PlaybackEventKind.PLAYER,
            message,
            details =
                buildMap {
                    put("airPlay", airPlayRoute.toString())
                    put("singlePlayerRoute", singlePlayerRoute.toString())
                    put("bluetooth", bluetoothOutputs.isNotEmpty().toString())
                    reason?.let { put("routeChangeReason", it) }
                },
        )
    }

    private fun observeAudioSessionNotifications() {
        val center = NSNotificationCenter.defaultCenter
        val session = AVAudioSession.sharedInstance()
        bluetoothOutputs = session.currentRoute.bluetoothOutputIds()
        singlePlayerRoute = session.currentRoute.hasSinglePlayerOutput()
        airPlayRoute = session.currentRoute.hasAirPlayOutput()
        scope.launch(Dispatchers.IO) { purgeIosCrossfadeBridgeFiles() }
        interruptionObserverToken =
            center.addObserverForName(
                name = AVAudioSessionInterruptionNotification,
                `object` = session,
                queue = NSOperationQueue.mainQueue,
            ) { notification ->
                audioSessionEventGeneration++
                val userInfo = notification?.userInfo ?: return@addObserverForName
                val typeNumber = userInfo[AVAudioSessionInterruptionTypeKey] as? NSNumber ?: return@addObserverForName
                if (isDeviceConnectFollower()) {
                    when (typeNumber.unsignedLongValue) {
                        AVAudioSessionInterruptionTypeBegan -> audioSessionInterrupted = true
                        AVAudioSessionInterruptionTypeEnded -> audioSessionInterrupted = false
                    }
                    wasPlayingBeforeInterruption = false
                    pendingInterruptionRecovery = false
                    return@addObserverForName
                }
                if (typeNumber.unsignedLongValue == AVAudioSessionInterruptionTypeBegan) {
                    audioSessionInterrupted = true
                    val pausedPending = onRemotePause?.invoke() == true
                    if (wantsPlayback) {
                        pause()
                        wasPlayingBeforeInterruption = true
                    } else if (pausedPending) {
                        wasPlayingBeforeInterruption = true
                        pendingInterruptionRecovery = true
                    }
                } else if (typeNumber.unsignedLongValue == AVAudioSessionInterruptionTypeEnded) {
                    audioSessionInterrupted = false
                    val optionsNumber = userInfo[AVAudioSessionInterruptionOptionKey] as? NSNumber
                    val options = optionsNumber?.unsignedLongValue ?: 0UL
                    val shouldResume = (options and AVAudioSessionInterruptionOptionShouldResume) != 0UL
                    if (wasPlayingBeforeInterruption) {
                        wasPlayingBeforeInterruption = false
                        pendingInterruptionRecovery = false
                        if (shouldResume && onRemotePlay?.invoke() != true) {
                            resume()
                        }
                    }
                }
            }

        routeChangeObserverToken =
            center.addObserverForName(
                name = AVAudioSessionRouteChangeNotification,
                `object` = session,
                queue = NSOperationQueue.mainQueue,
            ) { notification ->
                val currentOutputs = session.currentRoute.bluetoothOutputIds()
                val addedOutputs = currentOutputs - bluetoothOutputs
                bluetoothOutputs = currentOutputs
                val wasAirPlay = airPlayRoute
                val wasSinglePlayer = singlePlayerRoute
                airPlayRoute = session.currentRoute.hasAirPlayOutput()
                val singlePlayer = session.currentRoute.hasSinglePlayerOutput()
                if (singlePlayerRoute != singlePlayer) {
                    singlePlayerRoute = singlePlayer
                    if (!singlePlayer && !completeCrossfadeBridge()) discardCrossfadeBridge()
                    // The route switch interrupts the audio itself, so the early end can change with it.
                    if (crossfadeBridge == null) setCrossfadeSwitch(plannedCrossfadeSwitchMs(playbackEndMs(), nativePositionMs()))
                }
                if (wasAirPlay != airPlayRoute || wasSinglePlayer != singlePlayerRoute) {
                    applyPlaybackVolume()
                    ensureAudioTapIfNeeded()
                }
                sampleChanges.trySend(Unit)
                val userInfo = notification?.userInfo ?: return@addObserverForName
                val reasonNumber = userInfo[AVAudioSessionRouteChangeReasonKey] as? NSNumber ?: return@addObserverForName
                logAudioSession("iOS audio route changed", reasonNumber.unsignedLongValue.toString())
                if (isDeviceConnectFollower()) {
                    wasPlayingBeforeInterruption = false
                    pendingInterruptionRecovery = false
                    return@addObserverForName
                }
                if (reasonNumber.unsignedLongValue == AVAudioSessionRouteChangeReasonOldDeviceUnavailable) {
                    wasPlayingBeforeInterruption = false
                    pendingInterruptionRecovery = false
                    val _ = onRemotePause?.invoke()
                    if (wantsPlayback) {
                        pause()
                    }
                } else if (reasonNumber.unsignedLongValue == AVAudioSessionRouteChangeReasonNewDeviceAvailable) {
                    val previousRoute =
                        userInfo[AVAudioSessionRouteChangePreviousRouteKey] as? AVAudioSessionRouteDescription
                            ?: return@addObserverForName
                    val newOutputs = addedOutputs - previousRoute.bluetoothOutputIds()
                    if (newOutputs.isNotEmpty()) resumeOnBluetoothConnect(newOutputs)
                }
            }
    }

    // AVAudioSession can return null outputs during activation despite the non-null binding.
    private fun AVAudioSessionRouteDescription?.outputPorts(): List<AVAudioSessionPortDescription> =
        this?.outputs.orEmpty().filterIsInstance<AVAudioSessionPortDescription>()

    // CarPlay and AirPlay render only the newest player, so the previous one goes silent when the next one starts.
    private fun AVAudioSessionRouteDescription?.hasSinglePlayerOutput(): Boolean =
        hasAirPlayOutput() ||
            outputPorts().any { it.portType == AVAudioSessionPortCarAudio }

    private fun AVAudioSessionRouteDescription?.hasAirPlayOutput(): Boolean = outputPorts().any { it.portType == AVAudioSessionPortAirPlay }

    // AirPlay buffers far ahead and goes silent at a song change that was queued after it reached the early end.
    private fun crossfadeBridgeLeadMs(): Long = if (airPlayRoute) Long.MAX_VALUE else CROSSFADE_BRIDGE_LEAD_MS

    private fun AVAudioSessionRouteDescription?.bluetoothOutputIds(): Set<String> =
        outputPorts()
            .filter { output ->
                output.portType == AVAudioSessionPortBluetoothA2DP ||
                    output.portType == AVAudioSessionPortBluetoothHFP ||
                    output.portType == AVAudioSessionPortBluetoothLE
            }.mapTo(mutableSetOf()) { it.UID }

    private fun canResumeAfterBluetoothConnect(): Boolean =
        Settings.shared.resumeOnBluetoothConnect && canResumeOnBluetoothConnect() &&
            !audioSessionInterrupted && !wasPlayingBeforeInterruption && !pendingInterruptionRecovery &&
            !wantsPlayback && !_isPlaying.value && !isListenTogetherGuest() &&
            !isQueueTransitionPending && !isResourceReloadSeekPending && !isPositionSeekPending && audioProcessingReady &&
            !didEmitEof && _loadError.value == null && _currentPlaybackResource.value != null &&
            _currentSong.value != null && queue.currentItem()?.id == _currentSong.value?.id &&
            player.currentItem?.status == AVPlayerItemStatusReadyToPlay &&
            playbackEndMs().let { it <= 0L || currentPositionMs() < it }

    private fun resumeOnBluetoothConnect(outputs: Set<String>) {
        if (!canResumeAfterBluetoothConnect()) return
        val eventGeneration = audioSessionEventGeneration
        val commandGeneration = playbackCommandEvents.value
        val instanceId = playbackInstanceId
        val queueState = queue.state.value
        val resource = _currentPlaybackResource.value
        scope.launch {
            if (eventGeneration != audioSessionEventGeneration || commandGeneration != playbackCommandEvents.value ||
                instanceId != playbackInstanceId || queueState !== queue.state.value || resource !== _currentPlaybackResource.value ||
                outputs.none { it in AVAudioSession.sharedInstance().currentRoute.bluetoothOutputIds() } ||
                !canResumeAfterBluetoothConnect()
            ) {
                return@launch
            }
            Settings.shared.pendingContinuePlayback = false
            if (onRemotePlay?.invoke() != true) resume()
        }
    }

    fun play(
        song: SongItem,
        url: String,
    ) {
        play(song, url, emptyMap(), resource = null)
    }

    private fun play(
        song: SongItem,
        url: String,
        headers: Map<String, String>,
        resource: PlaybackResource?,
        preservePlaybackInstance: Boolean = false,
        startPlaying: Boolean = true,
        startPositionMs: Long = 0L,
        crossfadePlanPositionMs: Long? = null,
    ): Boolean {
        pauseOnMute.cancelResume()
        val wasPlaying = wantsPlayback
        val positionMs = if (preservePlaybackInstance) currentPositionMs() else startPositionMs.coerceAtLeast(0L)
        if (!preservePlaybackInstance) _loadError.value = null

        val nsUrl =
            NSURL.URLWithString(url) ?: run {
                if (!preservePlaybackInstance) _loadError.value = "invalid-playback-url"
                return false
            }
        if (preservePlaybackInstance) _loadError.value = null
        audioCaptureFailure = null
        val tapCapable = canUseIosAudioProcessingTap(resource, url)
        val shouldInstallTap = tapCapable && needsAudioTap(resource, song)
        val reusablePrepared =
            preparedPlayback?.takeIf {
                !preservePlaybackInstance && it.song.id == song.id && it.resource.url == url &&
                    it.resource.headers == headers && (!shouldInstallTap || it.audioTapInstalled || it.audioTapAttempted)
            }

        discardCrossfadeBridge()
        // The new item does not hold the previous song's tail, so its play ends here even when a failed reload brings the
        // mixed file back.
        val mixedStart = bridgeOverlap
        finishBridgeOverlap(currentPositionMs())
        if (!preservePlaybackInstance) {
            finishFadeOut()
            silenceAnalysisJob?.cancel()
            silenceAnalysisJob = null
            silenceMapSongId = null
            silenceMapPlaybackInstanceId = null
            silenceIntervals = emptyList()
            resourceReloadGeneration++
            isResourceReloadSeekPending = false
            resourceReloadFallback = null
            if (reusablePrepared != null) {
                reusablePrepared.closeObservations()
                reusablePrepared.player.pause()
                preparedPlayback = null
                crossfadeStartMs = null
                crossfadeEndMs = null
                crossfadeAwaitingIncoming = false
            } else {
                cancelPreparedPlayback()
            }
            finishPlaybackReporting()
            cleanupItemObservers()
            playbackInstanceId = ++nextPlaybackInstanceId
            playbackInstanceFlow.value = playbackInstanceId to song
            _currentPosition.value = positionMs
        } else {
            if (resourceReloadFallback == null) {
                player.currentItem?.let { previousItem ->
                    resourceReloadFallback =
                        ResourceReloadFallback(
                            item = previousItem,
                            resource = _currentPlaybackResource.value,
                            metadataDurationSeconds = metadataDurationSeconds,
                            durationMs = _duration.value,
                            audioTapInstalled = audioTapInstalled,
                            audioTapAttempted = audioTapAttempted,
                            audioTapGain = audioTapGain,
                            pitchAvailability = activePitchAvailability.value,
                            capture = playbackCapture?.also { it.users++ },
                            bridgeFile = bridgeFile,
                            bridgeHeadMs = bridgeHeadMs,
                            bridgeOffsetMs = bridgeOffsetMs,
                            crossfadeSwitchMs = crossfadeSwitchMs,
                        )
                }
            }
            mixedStart?.let { overlap ->
                resourceReloadFallback?.takeIf { it.bridgeFile != null && it.mixedStart == null }?.mixedStart = overlap.withoutReporting()
            }
            cleanupItemObservers()
            isResourceReloadSeekPending = false
        }
        readinessFlow.value = PlaybackReadiness.BUFFERING
        _currentPlaybackResource.value = resource
        _currentSong.value = song
        metadataDurationSeconds = song.duration?.takeIf { it > 0L } ?: resource?.durationSeconds?.takeIf { it > 0L }
        _duration.value = preferredPlaybackDurationMs(metadataDurationSeconds, nativeDurationMs = 0L)
        _bufferedPosition.value = 0L
        publishedDurationMs = -1L
        didEmitEof = false
        pendingEofPlaybackInstanceId = null
        if (!preservePlaybackInstance) {
            if (!(pendingInterruptionRecovery && !startPlaying && isQueueTransitionPending)) {
                pendingInterruptionRecovery = false
                wasPlayingBeforeInterruption = false
            }
            loadNowPlayingArtwork(song)
        }

        val capture = if (reusablePrepared != null) reusablePrepared.capture else resource?.let { playbackCache?.acquire(it) }
        if (resource != null && resource.requiresIosAudioCapture && capture == null) {
            audioCaptureFailure = IosAudioCaptureFailure(resource, if (preservePlaybackInstance) wasPlaying else startPlaying)
            val fallback = resourceReloadFallback
            if (preservePlaybackInstance && fallback != null) {
                if (resource.isSabr) sabrPreparationFailures.tryEmit(checkNotNull(audioCaptureFailure))
                restoreReloadFallback(fallback)
            } else {
                _loadError.value = "unsupported-audio-representation"
            }
            return false
        }
        if (capture == null && !nsUrl.isFileURL() && PlaybackNetworkStateStore.blocked.value) {
            val fallback = resourceReloadFallback
            if (preservePlaybackInstance && fallback != null) {
                restoreReloadFallback(fallback)
            } else {
                _loadError.value = "offline-mode"
            }
            return false
        }
        val asset =
            reusablePrepared?.asset ?: capture?.asset ?: AVURLAsset(
                uRL = nsUrl,
                options = headers.takeIf { it.isNotEmpty() }?.let { mapOf("AVURLAssetHTTPHeaderFieldsKey" to it) },
            )
        val playerItem = reusablePrepared?.item ?: AVPlayerItem(asset = asset)
        playerItem.audioTimePitchAlgorithm = audioTimePitchAlgorithm(_playbackSpeed.value)
        retireBridgeFile()
        if (reusablePrepared != null) {
            val previousPlayer = player
            previousPlayer.pause()
            previousPlayer.replaceCurrentItemWithPlayerItem(null)
            player = reusablePrepared.player
            preparedPlayback = null
            val generation = resourceReloadGeneration
            isPositionSeekPending = true
            player.seekToTime(
                CMTimeMakeWithSeconds(0.0, 600),
                toleranceBefore = CMTimeMakeWithSeconds(0.0, 600),
                toleranceAfter = CMTimeMakeWithSeconds(0.0, 600),
            ) {
                if (generation == resourceReloadGeneration) {
                    isPositionSeekPending = false
                    sampleChanges.trySend(Unit)
                }
            }
        } else {
            player.replaceCurrentItemWithPlayerItem(playerItem)
        }
        planCrossfadeSwitch(playerItem, _duration.value, crossfadePlanPositionMs ?: positionMs)
        if (playbackCapture === capture) playbackCache?.release(capture) else playbackCapture = capture
        audioTapInstalled = reusablePrepared?.audioTapInstalled ?: false
        audioTapAttempted = reusablePrepared?.audioTapAttempted ?: shouldInstallTap
        audioTapGain = reusablePrepared?.audioTapGain ?: MutableStateFlow(1f)
        activePitchAvailability.value = reusablePrepared?.pitchAvailability ?: MutableStateFlow(tapCapable)
        audioProcessingReady = reusablePrepared?.audioProcessingReady ?: !shouldInstallTap
        if (reusablePrepared == null && !audioProcessingReady) {
            installIosAudioProcessingTap(
                scope,
                asset,
                playerItem,
                audioTapGain,
                playbackPitch,
                activePitchAvailability.value,
            ) { installed ->
                scope.launch(Dispatchers.Main.immediate) {
                    // currentItem may return a different Kotlin wrapper, so compare the native items.
                    if (player.currentItem != playerItem) return@launch
                    audioTapInstalled = installed
                    audioProcessingReady = true
                    applyPlaybackVolume()
                    if (wantsPlayback && !isResourceReloadSeekPending) {
                        configureAudioSession()
                        player.play()
                        if (_playbackSpeed.value != 1f) player.rate = _playbackSpeed.value
                    }
                }
            }
        }
        observePlayerItem(playerItem)
        resource?.let { startSilenceAnalysis(song, it) }
        if (preservePlaybackInstance) {
            playbackReporter.onPlaybackRecovered(
                previousPlaybackInstanceId = playbackInstanceId,
                playbackInstanceId = playbackInstanceId,
                positionMs = positionMs,
                format = resource?.itag,
            )
        }
        if (!preservePlaybackInstance) {
            isQueueTransitionPending = false
            pendingInterruptionRecovery = false
        }
        applyPlaybackVolume()
        if (!preservePlaybackInstance) {
            wantsPlayback = startPlaying
            _isPlaying.value = startPlaying
        }
        if (preservePlaybackInstance || positionMs > 0L) {
            val generation = ++resourceReloadGeneration
            val instanceId = playbackInstanceId
            if (positionMs > 0L) {
                isResourceReloadSeekPending = true
                player.pause()
                val targetTime = CMTimeMakeWithSeconds(positionMs.toDouble() / 1000.0, 600)
                val zeroCMTime = CMTimeMakeWithSeconds(0.0, 600)
                player.seekToTime(targetTime, toleranceBefore = zeroCMTime, toleranceAfter = zeroCMTime) {
                    if (generation == resourceReloadGeneration) {
                        isResourceReloadSeekPending = false
                        sampleChanges.trySend(Unit)
                        if (wantsPlayback && playbackInstanceId == instanceId && audioProcessingReady) {
                            configureAudioSession()
                            player.play()
                            if (_playbackSpeed.value != 1f) player.rate = _playbackSpeed.value
                        }
                    }
                }
            } else if (wasPlaying && audioProcessingReady) {
                configureAudioSession()
                player.play()
                if (_playbackSpeed.value != 1f) player.rate = _playbackSpeed.value
            } else {
                player.pause()
            }
            _currentPosition.value = positionMs
        } else {
            if (startPlaying && audioProcessingReady) {
                configureAudioSession()
                player.play()
                if (_playbackSpeed.value != 1f) player.rate = _playbackSpeed.value
            } else {
                player.pause()
            }
            wantsPlayback = startPlaying
            _isPlaying.value = startPlaying
        }
        updateNowPlayingInfo()
        return true
    }

    internal fun replacePlaybackResource(
        song: SongItem,
        resource: PlaybackResource,
        crossfadePlanPositionMs: Long? = null,
    ): Boolean {
        if (completeCrossfadeBridge() || _currentSong.value?.id != song.id || playbackInstanceId == 0L) return false
        cancelActiveCrossfade()
        return play(
            song,
            resource.url,
            resource.headers,
            resource,
            preservePlaybackInstance = true,
            crossfadePlanPositionMs = crossfadePlanPositionMs,
        )
    }

    internal suspend fun replacePlaybackResourceInBackground(
        song: SongItem,
        resource: PlaybackResource,
        shouldCommit: () -> Boolean,
    ): Boolean =
        withContext(Dispatchers.Main.immediate) {
            if (!shouldCommit() || _currentSong.value?.id != song.id) return@withContext false
            val source = player
            val instance = playbackInstanceId
            val prepared = createPreparedPlayback(song, resource, queue.currentIndex.value) ?: return@withContext false
            // The replacement takes over while it plays, so it gets the song's early end before it starts.
            val switchMs = crossfadeSwitchMs
            switchMs?.let { prepared.item.forwardPlaybackEndTime = crossfadeSwitchTime(it) }
            var committed = false

            fun isBlocked() = loadsFromInternet(resource, prepared.capture) && PlaybackNetworkStateStore.blocked.value

            fun isCurrent() = shouldCommit() && player === source && playbackInstanceId == instance && !isBlocked()

            suspend fun awaitPlayer(start: (onFinished: (Boolean) -> Unit) -> Unit): Boolean {
                suspend fun await() =
                    suspendCancellableCoroutine<Boolean> { continuation ->
                        start { finished -> if (continuation.isActive) continuation.resume(finished) }
                    }
                if (!loadsFromInternet(resource, prepared.capture)) return await()
                return try {
                    endWhenOfflineModeBlocks { await() }
                } catch (_: OfflineModeException) {
                    false
                }
            }
            try {
                withTimeoutOrNull(if (resource.isSabr) IOS_SABR_PREPARATION_TIMEOUT_MS else 5_000L) {
                    while (isCurrent() && (prepared.item.status != AVPlayerItemStatusReadyToPlay || !prepared.audioProcessingReady)) {
                        if (prepared.item.status == AVPlayerItemStatusFailed) {
                            return@withTimeoutOrNull false
                        }
                        delay(20L)
                    }
                    var stalled = false

                    fun advancing() = wantsPlayback && !stalled
                    while (isCurrent()) {
                        val playing = advancing()
                        val targetMs = currentPositionMs() + if (playing) 1_000L else 0L
                        val sought =
                            awaitPlayer { onFinished ->
                                val time = CMTimeMakeWithSeconds(targetMs.toDouble() / 1000.0, 600)
                                val zero = CMTimeMakeWithSeconds(0.0, 600)
                                prepared.player.seekToTime(time, zero, zero, onFinished)
                            }
                        if (!sought || !isCurrent()) return@withTimeoutOrNull false
                        val ready = awaitPlayer { onFinished -> prepared.player.prerollAtRate(_playbackSpeed.value, onFinished) }
                        if (!ready) return@withTimeoutOrNull false
                        var lastPositionMs = currentPositionMs()
                        var lastProgress = TimeSource.Monotonic.markNow()
                        while (isCurrent() && playing == advancing() && lastPositionMs < targetMs - 20L) {
                            delay(10L)
                            val positionMs = currentPositionMs()
                            if (positionMs != lastPositionMs) {
                                lastPositionMs = positionMs
                                lastProgress = TimeSource.Monotonic.markNow()
                            } else if (lastProgress.elapsedNow() >= WARM_REPLACEMENT_STALL) {
                                stalled = true
                            }
                        }
                        if (!isCurrent() || completeCrossfadeBridge()) return@withTimeoutOrNull false
                        if (playing != advancing() || abs(currentPositionMs() - targetMs) > 100L) continue

                        cancelPreparedPlayback()
                        retireBridgeFile()
                        cleanupItemObservers()
                        prepared.closeObservations()
                        source.pause()
                        player = prepared.player
                        val wantedSwitchMs = crossfadeSwitchMs
                        crossfadeSwitchMs = switchMs
                        setCrossfadeSwitch(wantedSwitchMs)
                        if (playbackCapture ===
                            prepared.capture
                        ) {
                            playbackCache?.release(prepared.capture)
                        } else {
                            playbackCapture = prepared.capture
                        }
                        audioProcessingReady = prepared.audioProcessingReady
                        audioTapInstalled = prepared.audioTapInstalled
                        audioTapAttempted = prepared.audioTapAttempted
                        audioTapGain = prepared.audioTapGain
                        activePitchAvailability.value = prepared.pitchAvailability
                        resourceReloadGeneration++
                        isResourceReloadSeekPending = false
                        resourceReloadFallback = null
                        _currentPosition.value = targetMs
                        _currentPlaybackResource.value = resource
                        _loadError.value = null
                        metadataDurationSeconds = song.duration?.takeIf { it > 0L } ?: resource.durationSeconds?.takeIf { it > 0L }
                        observePlayerItem(prepared.item)
                        playbackReporter.onPlaybackRecovered(instance, instance, targetMs, format = resource.itag)
                        applyPlaybackVolume()
                        if (wantsPlayback) {
                            player.play()
                            if (_playbackSpeed.value != 1f) player.rate = _playbackSpeed.value
                        }
                        source.replaceCurrentItemWithPlayerItem(null)
                        committed = true
                        updateNowPlayingInfo()
                        ensureAudioTapIfNeeded()
                        return@withTimeoutOrNull true
                    }
                    false
                } ?: false
            } finally {
                if (!committed) {
                    if (resource.isSabr && isCurrent() && currentCoroutineContext().isActive) {
                        sabrPreparationFailures.tryEmit(IosAudioCaptureFailure(resource, wantsPlayback, prepared.capture?.failure))
                    }
                    prepared.closeObservations()
                    prepared.player.pause()
                    prepared.player.replaceCurrentItemWithPlayerItem(null)
                    playbackCache?.release(prepared.capture)
                }
            }
        }

    fun play(
        song: SongItem,
        resource: PlaybackResource,
        startPlaying: Boolean = true,
        startPositionMs: Long = 0L,
    ) {
        play(song, resource.url, resource.headers, resource, startPlaying = startPlaying, startPositionMs = startPositionMs)
    }

    fun pause() {
        val _ = completeCrossfadeBridge()
        playbackCommandEvents.update { it + 1 }
        failedPlaybackWanted = false
        _currentPosition.value = currentPositionMs()
        pauseOnMute.cancelResume()
        wasPlayingBeforeInterruption = false
        pendingInterruptionRecovery = false
        // A Next accepted during the fade has already committed to the incoming track, so pause there instead of reverting.
        if (crossfadeSkipAccepted && crossfadeStartMs != null) finishPreparedPlaybackTransition()
        cancelActiveCrossfade()
        finishBridgeOverlap(keepGain = _currentPosition.value < bridgeHeadMs)
        player.pause()
        wantsPlayback = false
        _isPlaying.value = false
        // A pause ends the fade, so the previous song's tail in the bridge must not come back on resume.
        if (!isQueueTransitionPending) {
            val _ = reloadBridgeHead(_currentPosition.value)
        }
        playbackReporter.onPlaybackSample(
            playbackInstanceId = playbackInstanceId,
            resource = _currentPlaybackResource.value,
            positionMs = _currentPosition.value,
            isRendering = false,
            wantsPlayback = false,
            playbackSpeed = _playbackSpeed.value,
        )
        updateNowPlayingInfo()
    }

    /** Whether AVPlayer loads the item itself, outside the guarded HTTP client. */
    private fun loadsFromInternet(
        resource: PlaybackResource?,
        capture: IosPlaybackCapture?,
    ): Boolean = capture == null && resource?.networkUrl != null

    /** Drops every item that [loadsFromInternet]. Play resolves the song again at the same position. */
    private fun releaseInternetItems() {
        if (preparedPlayback?.let { loadsFromInternet(it.resource, it.capture) } == true) cancelPreparedPlayback()
        if (fadingOut?.let { loadsFromInternet(it.resource, it.capture) } == true) finishFadeOut()
        if (resourceReloadFallback?.let { loadsFromInternet(it.resource, it.capture) } == true) resourceReloadFallback = null
        if (!loadsFromInternet(_currentPlaybackResource.value, playbackCapture)) return
        pause()
        resourceReloadGeneration++
        isResourceReloadSeekPending = false
        resourceReloadFallback = null
        cleanupItemObservers()
        player.replaceCurrentItemWithPlayerItem(null)
        _currentPlaybackResource.value = null
        _isWaitingToPlay.value = false
        readinessFlow.value = PlaybackReadiness.IDLE
    }

    internal fun suspendForQueueTransition(nextVideoId: String? = null) {
        val _ = completeCrossfadeBridge()
        if (preparedPlayback?.song?.id != nextVideoId) cancelPreparedPlayback()
        if (_currentSong.value?.id != nextVideoId) {
            resourceReloadFallback = null
            if (_currentPlaybackResource.value?.isSabr == true) playbackCapture = null
        }
        pendingEofPlaybackInstanceId = null
        isQueueTransitionPending = true
        pause()
    }

    internal fun cancelQueueTransition() {
        isQueueTransitionPending = false
        pendingInterruptionRecovery = false
    }

    fun resume() {
        playbackCommandEvents.update { it + 1 }
        pauseOnMute.cancelResume()
        if (isQueueTransitionPending) return
        val _ = completeCrossfadeBridge()
        audioSessionInterrupted = false
        wasPlayingBeforeInterruption = false
        pendingInterruptionRecovery = false
        if (player.currentItem == null || _currentPlaybackResource.value == null || _loadError.value != null) {
            _currentSong.value?.let { emitQueuePlayback(it) }
            return
        }
        // The pause of a song change that was then cancelled left the bridge start in place.
        if (!wantsPlayback) {
            val _ = reloadBridgeHead(currentPositionMs())
        }
        if (isResourceReloadSeekPending || !audioProcessingReady) {
            wantsPlayback = true
            _isPlaying.value = true
            updateNowPlayingInfo()
            return
        }
        configureAudioSession()
        player.play()
        if (_playbackSpeed.value != 1f) {
            player.rate = _playbackSpeed.value
        }
        wantsPlayback = true
        _isPlaying.value = true
        updateNowPlayingInfo()
    }

    internal fun outputVolumeChanged() {
        if (Settings.shared.pauseOnMute && (_isPlaying.value || pauseOnMute.isPausedByMute.value)) {
            pauseOnMute.onVolumeChanged(
                muted = outputVolume() <= 0f,
                enabled = Settings.shared.pauseOnMute,
                playing = _isPlaying.value,
                pause = ::pause,
                resume = ::resume,
            )
        }
    }

    fun stop() {
        pendingEofPlaybackInstanceId = null
        didEmitEof = false
        pauseOnMute.cancelResume()
        readinessFlow.value = PlaybackReadiness.IDLE
        isQueueTransitionPending = false
        wasPlayingBeforeInterruption = false
        pendingInterruptionRecovery = false
        finishBridgeOverlap(currentPositionMs())
        cancelPreparedPlayback()
        silenceAnalysisJob?.cancel()
        silenceAnalysisJob = null
        silenceMapSongId = null
        silenceMapPlaybackInstanceId = null
        silenceIntervals = emptyList()
        resourceReloadGeneration++
        isResourceReloadSeekPending = false
        resourceReloadFallback = null
        finishPlaybackReporting()
        cleanupItemObservers()
        player.replaceCurrentItemWithPlayerItem(null)
        crossfadeSwitchMs = null
        retireBridgeFile()
        purgeRetiredBridgeFiles()
        playbackCapture = null
        _currentPlaybackResource.value = null
        player.pause()
        wantsPlayback = false
        _isPlaying.value = false
        _currentPosition.value = 0L
        deviceConnectPlayback = null
        clearNowPlayingInfo()
    }

    internal fun clearSelection() {
        stop()
        metadataDurationSeconds = null
        publishedDurationMs = -1L
        _duration.value = 0L
        _bufferedPosition.value = 0L
        _isWaitingToPlay.value = false
        _loadError.value = null
        audioCaptureFailure = null
        failedPlaybackWanted = false
        _currentSong.value = null
    }

    fun seekTo(
        position: Long,
        publishCommand: Boolean = true,
    ) {
        // An automatic skip was calculated for the outgoing song.
        if (completeCrossfadeBridge() && (!publishCommand || player.currentItem == null)) return
        if (publishCommand) playbackCommandEvents.update { it + 1 }
        _currentPosition.value = currentPositionMs()
        sampleChanges.trySend(Unit)
        cancelActiveCrossfade()
        finishBridgeOverlap(keepGain = position < bridgeHeadMs)
        // A seek near the end moves the fade, and a seek back gives a bridge that came too late another chance.
        val bridge = crossfadeBridge
        if (bridge != null && (bridge.failed || (bridge.rendered && position >= bridge.switchMs - CROSSFADE_BRIDGE_QUEUE_MARGIN_MS))) {
            discardCrossfadeBridge()
        }
        // A seek interrupts the audio itself, so the early end can follow the new position. A reloaded song already
        // got its end for that position before it started.
        if (!reloadBridgeHead(position) && crossfadeBridge == null) {
            // Over AirPlay, an end this close is set when the bridge is queued, so the short stall comes before the fade.
            setCrossfadeSwitch(
                plannedCrossfadeSwitchMs(playbackEndMs(), position)
                    ?.takeUnless { airPlayRoute && it - position < CROSSFADE_BRIDGE_LEAD_MS },
            )
        }
        lastSilenceSkipEndMs = 0L
        val resumeAfterReloadSeek = isResourceReloadSeekPending && wantsPlayback
        val seekGeneration = ++resourceReloadGeneration
        val seekPlaybackInstanceId = playbackInstanceId
        isResourceReloadSeekPending = false
        didEmitEof = false
        pendingEofPlaybackInstanceId = null
        playbackReporter.onSeek(
            playbackInstanceId = playbackInstanceId,
            fromPositionMs = _currentPosition.value,
            toPositionMs = position,
            continuePlaying = wantsPlayback,
        )
        isPositionSeekPending = true
        val seconds = fileTime(position).toDouble() / 1000.0
        val targetTime = CMTimeMakeWithSeconds(seconds, 600)
        val zeroCMTime = CMTimeMakeWithSeconds(0.0, 600)
        player.seekToTime(
            targetTime,
            toleranceBefore = zeroCMTime,
            toleranceAfter = zeroCMTime,
        ) { _ ->
            if (seekGeneration == resourceReloadGeneration && seekPlaybackInstanceId == playbackInstanceId) {
                isPositionSeekPending = false
                sampleChanges.trySend(Unit)
                if (resumeAfterReloadSeek && wantsPlayback) {
                    configureAudioSession()
                    player.play()
                }
                if (wantsPlayback && _playbackSpeed.value != 1f) {
                    player.rate = _playbackSpeed.value
                }
            }
        }
        _currentPosition.value = position
        if (!publishCommand) automaticSeekEvents.update { it + 1 }
        updateNowPlayingInfo()
    }

    fun setVolume(level: Int) {
        _volume.value = level.coerceIn(0, 100).toFloat() / 100f
        applyPlaybackVolume()
    }

    private fun applyPlaybackVolume(positionMs: Long = nativePositionMs()) {
        val normalizationEnabled = Settings.shared.audioNormalization
        val level = Settings.shared.loudnessLevel
        val resource = _currentPlaybackResource.value
        val nextResource = preparedPlayback?.resource
        val currentNormalizationGain =
            playbackNormalizationGain(resource?.loudnessDb, normalizationEnabled, level, resource?.perceptualLoudnessDb)
        val nextNormalizationGain =
            playbackNormalizationGain(nextResource?.loudnessDb, normalizationEnabled, level, nextResource?.perceptualLoudnessDb)
        val itemGain =
            bridgeOverlap?.mixedGain ?: currentNormalizationGain.takeIf { audioTapInstalled && normalizeInTap(_currentSong.value) }
        audioTapGain.value = itemGain ?: tapNormalizationGain(currentNormalizationGain)
        preparedPlayback?.audioTapGain?.value = tapNormalizationGain(nextNormalizationGain)
        val fading = fadingOut
        val progress =
            if (fading != null) {
                playbackCrossfadeProgress(fading.startMs, fading.endMs, fading.positionMs())
            } else if (crossfadeStartMs != null && crossfadeEndMs != null) {
                playbackCrossfadeProgress(crossfadeStartMs!!, crossfadeEndMs!!, positionMs)
            } else {
                0f
            }
        val (outgoingGain, incomingGain) = playbackCrossfadeGains(progress)
        player.volume =
            playbackOutputGain(
                _volume.value,
                sleepTimerGain,
                if (fading != null) incomingGain else outgoingGain,
                when {
                    itemGain == null -> playerNormalizationGain(currentNormalizationGain, audioTapInstalled)
                    audioTapInstalled -> 1f
                    else -> itemGain
                },
            )
        if (fading != null) {
            val tailNormalizationGain =
                playbackNormalizationGain(fading.resource?.loudnessDb, normalizationEnabled, level, fading.resource?.perceptualLoudnessDb)
            fading.audioTapGain.value = tapNormalizationGain(tailNormalizationGain)
            fading.player.volume =
                playbackOutputGain(
                    _volume.value,
                    sleepTimerGain,
                    outgoingGain,
                    playerNormalizationGain(tailNormalizationGain, fading.audioTapInstalled),
                )
        }
        preparedPlayback?.let { prepared ->
            prepared.player.volume =
                playbackOutputGain(
                    _volume.value,
                    sleepTimerGain,
                    incomingGain,
                    playerNormalizationGain(nextNormalizationGain, prepared.audioTapInstalled),
                )
        }
    }

    private fun tapNormalizationGain(gain: Float): Float = if (airPlayRoute) gain else gain.coerceAtLeast(1f)

    private fun playerNormalizationGain(
        gain: Float,
        tapInstalled: Boolean,
    ): Float =
        when {
            !tapInstalled -> gain
            airPlayRoute -> 1f
            else -> gain.coerceAtMost(1f)
        }

    private fun isNextQueueIndex(index: Int): Boolean {
        val currentIndex = queue.currentIndex.value
        return index == currentIndex + 1 || (index == 0 && currentIndex == queue.songs.value.lastIndex)
    }

    internal fun prepareNext(
        song: SongItem,
        resource: PlaybackResource,
        queueIndex: Int,
    ) {
        if (isListenTogetherActive() || completeCrossfadeBridge()) return
        if (queue.songs.value
                .getOrNull(queueIndex)
                ?.id != song.id || !isNextQueueIndex(queueIndex)
        ) {
            return
        }
        preparedPlayback?.takeIf { it.song.id == song.id && it.queueIndex == queueIndex }?.let { prepared ->
            // A re-resolved stream gets a fresh URL; replacing the incoming player mid-crossfade cuts the transition.
            if (prepared.resource.url == resource.url || crossfadeStartMs != null || crossfadeAwaitingIncoming ||
                crossfadeBridge?.queued == true
            ) {
                return
            }
        }
        cancelPreparedPlayback()
        preparedPlayback = createPreparedPlayback(song, resource, queueIndex)
    }

    private fun createPreparedPlayback(
        song: SongItem,
        resource: PlaybackResource,
        queueIndex: Int,
    ): PreparedPlayback? {
        val url = NSURL.URLWithString(resource.url) ?: return null
        val capture = playbackCache?.acquire(resource)
        if (resource.requiresIosAudioCapture && capture == null) {
            if (resource.isSabr) sabrPreparationFailures.tryEmit(IosAudioCaptureFailure(resource, wantsPlayback))
            return null
        }
        if (capture == null && !url.isFileURL() && PlaybackNetworkStateStore.blocked.value) return null
        val asset =
            capture?.asset ?: AVURLAsset(
                uRL = url,
                options =
                    resource.headers.takeIf { it.isNotEmpty() }?.let {
                        mapOf("AVURLAssetHTTPHeaderFieldsKey" to it)
                    },
            )
        val item = AVPlayerItem(asset = asset)
        item.audioTimePitchAlgorithm = audioTimePitchAlgorithm(_playbackSpeed.value)
        val nextPlayer =
            newPlayer().apply {
                replaceCurrentItemWithPlayerItem(item)
                volume = 0f
            }
        val tapCapable = canUseIosAudioProcessingTap(resource, resource.url)
        val shouldInstallTap = tapCapable && needsAudioTap(resource, song)
        val prepared =
            PreparedPlayback(
                song,
                resource,
                nextPlayer,
                item,
                asset,
                queueIndex,
                entryKey =
                    queue.state.value.entries
                        .getOrNull(queueIndex)
                        ?.key,
                capture = capture,
                audioProcessingReady = !shouldInstallTap,
                audioTapAttempted = shouldInstallTap,
            )
        prepared.observations =
            listOf(
                IosKeyValueObservation(nextPlayer, listOf("timeControlStatus", "rate"), scope) { sampleChanges.trySend(Unit) },
                IosKeyValueObservation(item, listOf("status", "duration"), scope) { sampleChanges.trySend(Unit) },
            )
        prepared.positionObserver =
            nextPlayer.addPeriodicTimeObserverForInterval(CMTimeMakeWithSeconds(1.0, 1000), null) {
                if (preparedPlayback === prepared && crossfadeReportingActiveFlow.value) sampleChanges.trySend(Unit)
            }
        sampleChanges.trySend(Unit)
        if (!prepared.audioProcessingReady) {
            installIosAudioProcessingTap(
                scope,
                asset,
                item,
                prepared.audioTapGain,
                playbackPitch,
                prepared.pitchAvailability,
            ) { installed ->
                scope.launch(Dispatchers.Main.immediate) {
                    prepared.audioTapInstalled = installed
                    prepared.audioProcessingReady = true
                    applyPlaybackVolume()
                    if (preparedPlayback === prepared) {
                        sampleChanges.trySend(Unit)
                    }
                    if (player.currentItem == item) {
                        audioTapInstalled = installed
                        audioProcessingReady = true
                        applyPlaybackVolume()
                        if (wantsPlayback && !isResourceReloadSeekPending) {
                            configureAudioSession()
                            player.play()
                            if (_playbackSpeed.value != 1f) player.rate = _playbackSpeed.value
                        }
                    }
                }
            }
        }
        return prepared
    }

    internal fun cancelCrossfadeTransition() {
        val _ = completeCrossfadeBridge()
        cancelPreparedPlayback()
        cancelBridgeHead()
    }

    // Drops the previous song's tail from a bridge's mixed start, as cancelling a two-player fade stops its tail.
    private fun cancelBridgeHead() {
        val positionMs = currentPositionMs()
        if (bridgeFile == null || positionMs >= bridgeHeadMs) {
            finishBridgeOverlap(positionMs)
        } else {
            val _ = reloadBridgeHead(positionMs)
        }
    }

    // Skipping during a fade finishes it quickly and keeps the incoming track playing instead of restarting it.
    internal fun finishCrossfadeForSkip(): Boolean {
        val startMs = crossfadeStartMs ?: return false
        val endMs = crossfadeEndMs ?: return false
        if (!wantsPlayback || preparedPlayback?.player?.timeControlStatus != AVPlayerTimeControlStatusPlaying) return false
        val positionMs = nativePositionMs()
        crossfadeSkipAccepted = true
        // The window is in media time, which runs at the playback speed.
        val remainingMs = PLAYBACK_CROSSFADE_SKIP_MS * _playbackSpeed.value
        if (endMs - positionMs <= remainingMs) return true
        // Keep the current progress and stretch the window so the rest of the fade takes PLAYBACK_CROSSFADE_SKIP_MS.
        val progress = playbackCrossfadeProgress(startMs, endMs, positionMs)
        val windowMs = (remainingMs / (1f - progress).coerceAtLeast(0.01f)).toLong()
        val newStartMs = positionMs - (progress * windowMs).toLong()
        crossfadeStartMs = newStartMs
        crossfadeEndMs = newStartMs + windowMs
        return true
    }

    private fun beginCrossfadeReporting(prepared: PreparedPlayback) {
        finishBridgeOverlap()
        if (crossfadeReportingActiveFlow.value) return
        val outgoingSong = _currentSong.value ?: return
        val outgoing =
            playbackInstanceFlow.value?.takeIf { it.first == playbackInstanceId }
                ?: (playbackInstanceId to outgoingSong)
        val incoming = ++nextPlaybackInstanceId to prepared.song
        crossfadeOutgoingInstance = outgoing
        crossfadeIncomingInstance = incoming
        crossfadeCacheInstanceFlow.value = outgoing
        crossfadePlaybackReporter = YouTubePlaybackReporter(scope, GlobalYouTubeRepository.instance)
        playbackInstanceId = incoming.first
        crossfadeReportingActiveFlow.value = true
        crossfadeReportingEvents.tryEmit(IosPlaybackOverlapEvent.Started(outgoing, incoming))
        playbackInstanceFlow.value = incoming
        sampleChanges.trySend(Unit)
    }

    private fun cancelCrossfadeReporting(prepared: PreparedPlayback) {
        val incoming = crossfadeIncomingInstance ?: return
        val outgoing = crossfadeOutgoingInstance ?: return
        val seconds = CMTimeGetSeconds(prepared.player.currentTime())
        val positionMs = if (seconds.isFinite() && seconds >= 0.0) (seconds * 1000).toLong() else 0L
        crossfadePlaybackReporter?.onPlaybackStopped(incoming.first, positionMs)
        prepared.resource = prepared.resource.withFreshClientPlaybackNonce()
        prepared.capture?.bind(prepared.resource)
        crossfadePlaybackReporter = null
        val resumed = outgoing
        playbackInstanceId = resumed.first
        crossfadeOutgoingInstance = null
        crossfadeIncomingInstance = null
        crossfadeReportingEvents.tryEmit(IosPlaybackOverlapEvent.Cancelled(outgoing, incoming, resumed))
        playbackInstanceFlow.value = resumed
        crossfadeReportingActiveFlow.value = false
        crossfadeCacheInstanceFlow.value = null
    }

    private fun cancelActiveCrossfade() {
        finishFadeOut()
        val prepared = preparedPlayback ?: return
        if (crossfadeStartMs == null && !crossfadeAwaitingIncoming) return
        cancelCrossfadeReporting(prepared)
        prepared.player.pause()
        prepared.player.seekToTime(
            CMTimeMakeWithSeconds(0.0, 600),
            toleranceBefore = CMTimeMakeWithSeconds(0.0, 600),
            toleranceAfter = CMTimeMakeWithSeconds(0.0, 600),
        )
        crossfadeStartMs = null
        crossfadeEndMs = null
        crossfadeAwaitingIncoming = false
        crossfadeSkipAccepted = false
        applyPlaybackVolume()
        sampleChanges.trySend(Unit)
    }

    private fun cancelPreparedPlayback() {
        discardCrossfadeBridge()
        finishFadeOut()
        preparedPlayback?.let { prepared ->
            prepared.closeObservations()
            cancelCrossfadeReporting(prepared)
            prepared.player.pause()
            prepared.player.replaceCurrentItemWithPlayerItem(null)
            playbackCache?.release(prepared.capture)
        }
        preparedPlayback = null
        crossfadeStartMs = null
        crossfadeEndMs = null
        crossfadeAwaitingIncoming = false
        crossfadeSkipAccepted = false
        applyPlaybackVolume()
        sampleChanges.trySend(Unit)
    }

    private fun preparedFadeDurationMs(
        prepared: PreparedPlayback,
        durationMs: Long,
    ): Long {
        val incomingDuration = CMTimeGetSeconds(prepared.item.duration)
        val knownIncomingDurationMs =
            if (!incomingDuration.isFinite() || incomingDuration <= 0.0) {
                prepared.song.duration?.times(1000L) ?: prepared.resource.durationSeconds?.times(1000L) ?: Long.MAX_VALUE
            } else {
                (incomingDuration * 1000).toLong()
            }
        return playbackCrossfadeDurationMs(
            enabled = Settings.shared.crossfadeEnabled,
            preserveSameAlbumGapless = Settings.shared.crossfadeGapless,
            sameAlbum = songsShareAlbum(_currentSong.value, prepared.song),
            configuredDurationMs = (Settings.shared.crossfadeDuration * 1000f).toLong(),
            outgoingDurationMs = durationMs,
            incomingDurationMs = knownIncomingDurationMs,
        )
    }

    private fun playbackEndMs(): Long {
        val seconds = player.currentItem?.let { CMTimeGetSeconds(it.duration) }
        val nativeMs = seconds?.takeIf { it.isFinite() && it > 0.0 }?.let { (it * 1000).toLong() } ?: 0L
        return correctedNativeDurationMs(_duration.value, if (nativeMs > 0) songTime(nativeMs) else 0L).takeIf { it > 0L }
            ?: _duration.value
    }

    private fun updatePlaybackObservation() {
        val positionMs = nativePositionMs()
        val endMs = playbackEndMs()
        val fadeDurationMs = preparedPlayback?.let { preparedFadeDurationMs(it, endMs) } ?: 0L
        val boundary =
            if (wantsPlayback && !isPositionSeekPending && !isResourceReloadSeekPending) {
                nextIosPlaybackBoundaryMs(
                    positionMs,
                    endMs,
                    fadeDurationMs,
                    silenceIntervals.takeIf { Settings.shared.skipSilence && !isListenTogetherActive() }.orEmpty(),
                    lastSilenceSkipEndMs,
                    preparationDurationMs = _duration.value,
                )
            } else {
                null
            }
        val sleepFadeStart = (_duration.value - 60_000L).coerceAtLeast(1L).takeIf { stopAfterSongFade && _duration.value > 0L }
        val sponsorBlockStart =
            if (wantsPlayback && sponsorBlockSongId == _currentSong.value?.id) {
                // Sample inside the segment so millisecond rounding does not miss its start.
                sponsorBlockSegmentStarts.firstOrNull { it > positionMs }?.plus(1L)
            } else {
                null
            }
        val switchMs = crossfadeSwitchMs
        val bridgeStart =
            ((switchMs ?: (endMs - fadeDurationMs)) - crossfadeBridgeLeadMs())
                .takeIf { singlePlayerRoute && fadeDurationMs > 0L && crossfadeBridge == null }
        val switchRelease = switchMs?.minus(CROSSFADE_BRIDGE_QUEUE_MARGIN_MS)?.takeIf { crossfadeBridge?.queued != true }
        val nextBoundary =
            listOfNotNull(
                boundary,
                sleepFadeStart?.takeIf { wantsPlayback && it > positionMs },
                sponsorBlockStart,
                bridgeStart?.takeIf { wantsPlayback && it > positionMs },
                switchRelease?.takeIf { wantsPlayback && it > positionMs },
                bridgeOverlap?.endMs?.takeIf { wantsPlayback && it > positionMs },
            ).minOrNull()
        playbackObservation?.update(
            intervalMs = if (wantsPlayback) iosPlaybackSampleIntervalMs(uiObserving) else null,
            boundaryMs = nextBoundary?.let(::fileTime),
            fadeIntervalMs =
                when {
                    !wantsPlayback || isPositionSeekPending || isResourceReloadSeekPending -> null
                    crossfadeStartMs != null || fadingOut != null -> 20L
                    sleepFadeStart != null && positionMs >= sleepFadeStart -> 500L
                    else -> null
                },
        )
    }

    private fun updateFade() {
        if (!wantsPlayback || isPositionSeekPending || isResourceReloadSeekPending) return
        val positionMs = nativePositionMs()
        val previousPlayer = player
        val wasCrossfading = crossfadeStartMs != null
        if (wasCrossfading) updatePreparedPlayback(positionMs, playbackEndMs())
        updateFadeOut()
        if (stopAfterSongFade) {
            sleepTimerProgress.tryEmit(positionMs to _duration.value)
        }
        if (previousPlayer != player || (wasCrossfading && crossfadeStartMs == null)) sampleChanges.trySend(Unit)
    }

    private fun updatePreparedPlayback(
        positionMs: Long,
        durationMs: Long,
    ) {
        val prepared = preparedPlayback ?: return
        if (prepared.item.status == AVPlayerItemStatusFailed && prepared.resource.isSabr) {
            sabrPreparationFailures.tryEmit(IosAudioCaptureFailure(prepared.resource, wantsPlayback, prepared.capture?.failure))
            prepared.capture?.markFailed()
        }
        if (prepared.item.status == AVPlayerItemStatusFailed || queue.songs.value
                .getOrNull(prepared.queueIndex)
                ?.id != prepared.song.id ||
            !isNextQueueIndex(prepared.queueIndex)
        ) {
            cancelPreparedPlayback()
            return
        }
        discardStaleMix()
        if (!wantsPlayback || durationMs <= 0L) return
        if (!prepared.audioProcessingReady) {
            if (crossfadeStartMs != null) {
                cancelCrossfadeReporting(prepared)
                crossfadeStartMs = null
                crossfadeEndMs = null
                crossfadeAwaitingIncoming = true
                applyPlaybackVolume()
            }
            return
        }
        if (prepared.item.status != AVPlayerItemStatusReadyToPlay) {
            if (crossfadeStartMs != null) {
                cancelCrossfadeReporting(prepared)
                crossfadeStartMs = null
                crossfadeEndMs = null
                crossfadeAwaitingIncoming = true
                applyPlaybackVolume()
            }
            return
        }
        if (crossfadeStartMs != null && prepared.player.timeControlStatus != AVPlayerTimeControlStatusPlaying) {
            cancelCrossfadeReporting(prepared)
            prepared.player.play()
            crossfadeStartMs = null
            crossfadeEndMs = null
            crossfadeAwaitingIncoming = true
            applyPlaybackVolume()
            return
        }
        if (crossfadeStartMs == null && !crossfadeAwaitingIncoming && updateCrossfadeBridge(prepared, positionMs, durationMs)) return
        if (crossfadeStartMs == null) {
            val fadeDuration = preparedFadeDurationMs(prepared, durationMs)
            if (fadeDuration == 0L && crossfadeAwaitingIncoming) {
                cancelActiveCrossfade()
                return
            }
            if (durationMs - positionMs in 1L..fadeDuration && positionMs > 0L) {
                if (!crossfadeAwaitingIncoming) {
                    crossfadeAwaitingIncoming = true
                    prepared.player.play()
                    if (_playbackSpeed.value != 1f) prepared.player.rate = _playbackSpeed.value
                }
                if (shouldStartPlaybackCrossfade(
                        currentPositionMs = positionMs,
                        durationMs = durationMs,
                        fadeDurationMs = fadeDuration,
                        incomingIsRendering = prepared.player.timeControlStatus == AVPlayerTimeControlStatusPlaying,
                    )
                ) {
                    crossfadeStartMs = positionMs
                    // An accepted Next survives an incoming stall, so the restarted fade keeps the short skip length.
                    crossfadeEndMs =
                        if (crossfadeSkipAccepted) {
                            minOf(durationMs, positionMs + (PLAYBACK_CROSSFADE_SKIP_MS * _playbackSpeed.value).toLong())
                        } else {
                            durationMs
                        }
                    crossfadeAwaitingIncoming = false
                }
            }
        }
        val startMs = crossfadeStartMs
        val endMs = crossfadeEndMs
        if (startMs != null && endMs != null) {
            val progress = playbackCrossfadeProgress(startMs, endMs, positionMs)
            applyPlaybackVolume(positionMs)
            if (progress > 0f && prepared.player.timeControlStatus == AVPlayerTimeControlStatusPlaying) {
                finishFadeOut()
                beginCrossfadeReporting(prepared)
                // The incoming song becomes current while it is audible; the outgoing one only fades out.
                finishPreparedPlaybackTransition(requireIncomingPlaying = true, fadeOutgoing = true)
                return
            }
            if (progress >= 1f) finishPreparedPlaybackTransition(requireIncomingPlaying = true)
        }
    }

    /**
     * CarPlay and AirPlay render only the newest player, so two players cannot overlap there. The fade is rendered into a
     * file that follows the current item in the same player instead. Returns true while that route is active and a fade is
     * due, so the two-player crossfade does not start.
     */
    private fun updateCrossfadeBridge(
        prepared: PreparedPlayback,
        positionMs: Long,
        durationMs: Long,
    ): Boolean {
        val origin = mixOrigin(prepared)
        val configuredFadeMs =
            if (origin == null && singlePlayerRoute &&
                player is AVQueuePlayer
            ) {
                preparedFadeDurationMs(prepared, durationMs)
            } else {
                0L
            }
        // AVQueuePlayer shares its volume across items and can advance before the item observer runs.
        // If the stream cannot apply its own normalization, let it play through instead.
        if ((airPlayRoute || (origin != null && !singlePlayerRoute)) &&
            !audioTapInstalled && normalizationGain(_currentPlaybackResource.value) != 1f
        ) {
            discardCrossfadeBridge()
            setCrossfadeSwitch(null)
            return origin != null || configuredFadeMs > 0L
        }
        var bridge = crossfadeBridge
        // A bridge is mixed for the tap gains at render time, so a change before the switch renders it again.
        if (bridge != null &&
            (
                bridge.prepared !== prepared || bridge.origin != origin || bridge.configuredFadeMs != configuredFadeMs ||
                    (!bridge.failed && crossfadeBridgeGains(prepared) != (bridge.outgoingGain to bridge.incomingGain)) ||
                    (
                        bridge.item != null && bridge.itemReady && !bridge.audioTapInstalled && airPlayRoute &&
                            normalizationGain(prepared.resource) != 1f
                    )
            )
        ) {
            discardCrossfadeBridge()
            bridge = null
        }
        if (origin != null && bridge == null) {
            setCrossfadeSwitch(null)
            bridge = startMixBridge(prepared, origin)
        }
        if (origin == null && configuredFadeMs == 0L) {
            // No fade follows this song after all, so it plays to its real end.
            if (singlePlayerRoute) setCrossfadeSwitch(null)
            return false
        }
        if (bridge == null) {
            if ((crossfadeSwitchMs ?: (durationMs - configuredFadeMs)) - positionMs > crossfadeBridgeLeadMs()) return true
            bridge = startCrossfadeBridge(prepared, positionMs, durationMs, configuredFadeMs)
        }
        // Refresh only after validating the mix. A queued item can become current before its observer runs.
        if (!bridge.failed) {
            bridge.audioTapGain.value =
                if (airPlayRoute) normalizationGain(prepared.resource) else bridge.incomingGain
            if (!bridge.queued && bridge.rendered) queueCrossfadeBridge(bridge, positionMs)
        }
        return true
    }

    // CarPlay ignores player volume, so only the gain applied inside an audio tap reaches the listener there. AirPlay
    // applies it, and the next song's attenuation covers the whole bridge, so the tail is mixed relative to it.
    private fun crossfadeBridgeGains(prepared: PreparedPlayback): Pair<Float, Float> {
        val outgoing = normalizationGain(_currentPlaybackResource.value)
        val incoming = normalizationGain(prepared.resource)
        if (!singlePlayerRoute) return outgoing to incoming
        val outgoingTapGain = if (audioTapInstalled) outgoing.coerceAtLeast(1f) else 1f
        val incomingTapGain = if (airPlayRoute || needsBridgeAudioTap(prepared)) incoming.coerceAtLeast(1f) else 1f
        val tailVolume = if (airPlayRoute) outgoing.coerceAtMost(1f) / incoming.coerceAtMost(1f) else 1f
        return outgoingTapGain * tailVolume to incomingTapGain
    }

    private fun needsBridgeAudioTap(prepared: PreparedPlayback): Boolean =
        canUseIosAudioProcessingTap(prepared.resource, prepared.resource.url) && needsAudioTap(prepared.resource, prepared.song)

    internal fun mixResource(id: String): PlaybackResource? =
        _currentPlaybackResource.value?.takeIf { it.videoId == id && !it.hasVideo }
            ?: preparedPlayback?.resource?.takeIf { it.videoId == id }

    private fun discardStaleMix() {
        val bridge = crossfadeBridge ?: return
        if (bridge.origin != null && bridge.origin != mixOrigin(bridge.prepared)) discardCrossfadeBridge()
    }

    private fun mixOrigin(prepared: PreparedPlayback): String? {
        // Play Next can replace the next occurrence with a manual copy of the same song.
        val next =
            queue.state.value.entries
                .getOrNull(prepared.queueIndex) ?: return null
        if (next.key != prepared.entryKey || next.song.id != prepared.song.id || !isNextQueueIndex(prepared.queueIndex)) return null
        return mixOrigin(next.song)
    }

    private fun mixOrigin(
        next: SongItem,
        song: SongItem? = queue.currentItem(),
    ): String? {
        val origin = song?.queuePlaylist?.mixingOrigin ?: return null
        if (mix == null || stopAfterSongFade || isListenTogetherActive() || !song.canMix || !next.canMix ||
            next.queuePlaylist?.mixingOrigin != origin
        ) {
            return null
        }
        return origin.takeIf { isMixingTransition(origin, isShuffleEnabled, song, next) }
    }

    private fun startMixBridge(
        prepared: PreparedPlayback,
        origin: String,
    ): CrossfadeBridge {
        val bridge = CrossfadeBridge(prepared, newIosCrossfadeBridgePath(".wav"), 0L, 0L, 0L, origin)
        crossfadeBridge = bridge
        val current = _currentPlaybackResource.value
        val from = _currentSong.value
        val incomingSeconds = CMTimeGetSeconds(prepared.item.duration)
        val (outgoingGain, incomingGain) = crossfadeBridgeGains(prepared)
        bridge.outgoingGain = outgoingGain
        bridge.incomingGain = incomingGain
        if (current == null || from == null || !incomingSeconds.isFinite() || incomingSeconds <= 0 ||
            incomingSeconds * 1000 > CROSSFADE_BRIDGE_MAX_SONG_MS || !hasSpaceForIosCrossfadeBridge(incomingSeconds)
        ) {
            failCrossfadeBridge(bridge, "unsupported")
            return bridge
        }
        bridge.edits =
            scope.launch {
                MixingTransitionChanges.forPair(origin, from.id, prepared.song.id, includeCurrent = false).collect {
                    if (crossfadeBridge === bridge && !completeCrossfadeBridge()) {
                        discardCrossfadeBridge()
                        sampleChanges.trySend(Unit)
                    }
                }
            }
        bridge.job =
            scope.launch {
                val result =
                    try {
                        mix?.render(
                            origin,
                            from,
                            prepared.song,
                            current,
                            prepared.resource,
                            incomingGain / outgoingGain,
                            bridge.path,
                            incomingSeconds,
                            CROSSFADE_BRIDGE_QUEUE_MARGIN_MS,
                        ) {
                            crossfadeBridge === bridge && mixOrigin(prepared) == origin
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
                if (crossfadeBridge !== bridge) return@launch
                if (result == null) {
                    bridge.failed = true
                    val _ = NSFileManager.defaultManager.removeItemAtPath(bridge.path, error = null)
                } else {
                    bridge.switchMs = result.switchMs
                    bridge.switchFrame = result.switchFrame
                    bridge.fadeMs = result.resumeMs
                    bridge.offsetMs = result.offsetMs
                    bridge.durationMs = result.durationMs
                    bridge.rendered = true
                }
                sampleChanges.trySend(Unit)
            }
        return bridge
    }

    private fun startCrossfadeBridge(
        prepared: PreparedPlayback,
        positionMs: Long,
        durationMs: Long,
        configuredFadeMs: Long,
    ): CrossfadeBridge {
        val incomingSeconds = CMTimeGetSeconds(prepared.item.duration)
        // The fade ends before the next song does, and the switch planned before that song was known may be too early.
        val maxFadeMs = if (incomingSeconds.isFinite()) (incomingSeconds * 1000).toLong() - CROSSFADE_BRIDGE_INCOMING_REST_MS else 0L
        val plannedMs =
            crossfadeSwitchMs?.takeIf {
                it - positionMs >= CROSSFADE_BRIDGE_LATE_MS && durationMs - it >= CROSSFADE_BRIDGE_MIN_FADE_MS &&
                    durationMs - it <= maxFadeMs
            }
        val switchMs = plannedMs ?: maxOf(durationMs - minOf(configuredFadeMs, maxFadeMs), positionMs + CROSSFADE_BRIDGE_LATE_MS)
        val bridge = CrossfadeBridge(prepared, newIosCrossfadeBridgePath(".wav"), switchMs, durationMs - switchMs, configuredFadeMs)
        crossfadeBridge = bridge
        if (bridge.fadeMs < CROSSFADE_BRIDGE_MIN_FADE_MS || !incomingSeconds.isFinite() ||
            incomingSeconds * 1000 > CROSSFADE_BRIDGE_MAX_SONG_MS || !hasSpaceForIosCrossfadeBridge(incomingSeconds)
        ) {
            failCrossfadeBridge(bridge, "unsupported")
            return bridge
        }
        val outgoing = IosCrossfadeBridgeSource(_currentPlaybackResource.value, playbackCapture, bridgeFile.takeIf { bridgeOffsetMs == 0L })
        val incoming = IosCrossfadeBridgeSource(prepared.resource, prepared.capture)
        val (outgoingGain, incomingGain) = crossfadeBridgeGains(prepared)
        bridge.outgoingGain = outgoingGain
        bridge.incomingGain = incomingGain
        val captures = listOfNotNull(outgoing.capture, incoming.capture)
        captures.forEach { it.retainOwner() }
        bridge.job =
            // Starting inside the try block releases the captures even when the job is cancelled right away.
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val frames =
                    try {
                        renderIosCrossfadeBridge(
                            outgoing,
                            incoming,
                            bridge.path,
                            switchMs / 1000.0,
                            bridge.fadeMs / 1000.0,
                            outgoingGain / incomingGain,
                        )
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    } finally {
                        captures.forEach { playbackCache?.release(it) }
                    }
                if (crossfadeBridge !== bridge) return@launch
                if (frames == null) {
                    failCrossfadeBridge(bridge, "render")
                } else {
                    bridge.rendered = true
                    bridge.durationMs = frames * 1000L / IOS_CROSSFADE_BRIDGE_SAMPLE_RATE
                }
                sampleChanges.trySend(Unit)
            }
        return bridge
    }

    private fun queueCrossfadeBridge(
        bridge: CrossfadeBridge,
        positionMs: Long,
    ) {
        val queuePlayer = player as? AVQueuePlayer
        if (queuePlayer == null || player.currentItem == null) {
            failCrossfadeBridge(bridge, "player")
            return
        }
        val asset = AVURLAsset(uRL = NSURL.fileURLWithPath(bridge.path), options = null)
        val item =
            bridge.item ?: AVPlayerItem(asset = asset).also { created ->
                created.audioTimePitchAlgorithm = audioTimePitchAlgorithm(_playbackSpeed.value)
                bridge.item = created
                bridge.nextSwitchMs =
                    plannedCrossfadeSwitchMs(bridge.durationMs, bridge.fadeMs, bridge.prepared.song, bridge.prepared.queueIndex)?.also {
                        created.forwardPlaybackEndTime = crossfadeSwitchTime(it - bridge.offsetMs)
                    }
                if (needsBridgeAudioTap(bridge.prepared) || bridge.audioTapGain.value != 1f) {
                    // AVQueuePlayer can process the mixed tail before the item change reaches the main thread.
                    // Apply AirPlay attenuation before the tap limits samples, without changing the prepared player.
                    bridge.audioTapAttempted = true
                    installIosAudioProcessingTap(
                        scope,
                        asset,
                        created,
                        bridge.audioTapGain,
                        playbackPitch,
                        bridge.pitchAvailability,
                    ) { installed ->
                        scope.launch(Dispatchers.Main.immediate) {
                            if (crossfadeBridge !== bridge) return@launch
                            bridge.audioTapInstalled = installed
                            if (!installed && bridge.audioTapGain.value != 1f) {
                                // The queued item must apply its gain before the native handoff.
                                failCrossfadeBridge(bridge, "tap")
                            } else {
                                bridge.itemReady = true
                            }
                            sampleChanges.trySend(Unit)
                        }
                    }
                } else {
                    bridge.itemReady = true
                }
            }
        if (!bridge.itemReady) return
        val leadMs = bridge.switchMs - positionMs
        if (leadMs < CROSSFADE_BRIDGE_QUEUE_MARGIN_MS || !queuePlayer.canInsertItem(item, afterItem = null)) {
            failCrossfadeBridge(bridge, "late")
            return
        }
        // A fade that was planned before the song started leaves the playing item untouched.
        val planned = crossfadeSwitchMs == bridge.switchMs
        queuePlayer.insertItem(item, afterItem = null)
        setCrossfadeSwitch(bridge.switchMs, bridge.switchFrame)
        queuePlayer.actionAtItemEnd = AVPlayerActionAtItemEndAdvance
        bridge.queued = true
        bridge.observation = IosKeyValueObservation(queuePlayer, listOf("currentItem"), scope) { val _ = completeCrossfadeBridge() }
        PlaybackEventLog.info(
            PlaybackEventKind.PLAYER,
            "Single-player crossfade queued",
            videoId = bridge.prepared.resource.videoId,
            details =
                mapOf(
                    "leadMs" to leadMs.toString(),
                    "fadeMs" to bridge.fadeMs.toString(),
                    "planned" to planned.toString(),
                ),
        )
    }

    // AVQueuePlayer can advance before the currentItem observer runs on Main. Commands must use the song already playing.
    private fun completeCrossfadeBridge(): Boolean {
        val bridge = crossfadeBridge?.takeIf { it.queued } ?: return false
        val item = bridge.item ?: return false
        if (player.currentItem != item) return false
        if (!finishPreparedPlaybackTransition(bridge = bridge)) {
            // The queue changed right before the join, so the bridge holds the wrong song; end like a normal song end.
            discardCrossfadeBridge()
            crossfadeSwitchMs = null
            if (!didEmitEof && wantsPlayback) {
                _currentPosition.value = bridge.switchMs
                reportPlaybackEnded()
            }
        }
        return true
    }

    private fun failCrossfadeBridge(
        bridge: CrossfadeBridge,
        reason: String,
    ) {
        if (bridge.failed) return
        // The failed bridge stays so the song plays to its end instead of retrying or starting a two-player fade.
        bridge.failed = true
        releaseCrossfadeBridge(bridge)
        PlaybackEventLog.warn(
            PlaybackEventKind.PLAYER,
            "Single-player crossfade unavailable",
            videoId = bridge.prepared.resource.videoId,
            details = mapOf("reason" to reason),
        )
    }

    private fun discardCrossfadeBridge() {
        val bridge = crossfadeBridge ?: return
        crossfadeBridge = null
        if (bridge.origin != null && bridge.queued) setCrossfadeSwitch(null)
        releaseCrossfadeBridge(bridge)
    }

    private fun releaseCrossfadeBridge(bridge: CrossfadeBridge) {
        bridge.edits?.cancel()
        bridge.observation?.close()
        bridge.observation = null
        bridge.joinTimeout?.cancel()
        bridge.joinTimeout = null
        val item = bridge.item
        if (bridge.queued && item != null) {
            val queuePlayer = player as? AVQueuePlayer
            queuePlayer?.removeItem(item)
            queuePlayer?.actionAtItemEnd = AVPlayerActionAtItemEndPause
        }
        bridge.queued = false
        bridge.item = null
        val path = bridge.path
        val job = bridge.job
        bridge.job = null
        if (job == null) {
            val _ = NSFileManager.defaultManager.removeItemAtPath(path, error = null)
        } else {
            // A render that is still running may write the file after this point.
            job.cancel()
            val _ = job.invokeOnCompletion { NSFileManager.defaultManager.removeItemAtPath(path, error = null) }
        }
    }

    private fun crossfadeSwitchTime(switchMs: Long): CValue<CMTime> =
        CMTimeMakeWithSeconds(switchMs / 1000.0, IOS_CROSSFADE_BRIDGE_SAMPLE_RATE)

    /**
     * Where a song stops ahead of its real end so the bridge that holds its fade can follow it, or null when no bridge
     * fade is expected. Moving the end of an item that is playing stalls the audio for a moment, so the end is set while
     * nothing can be heard: before the item starts, on a seek and on a route change.
     */
    private fun plannedCrossfadeSwitchMs(
        durationMs: Long,
        positionMs: Long,
        song: SongItem? = _currentSong.value,
        queueIndex: Int = queue.currentIndex.value,
    ): Long? {
        if (!singlePlayerRoute || durationMs <= 0L || stopAfterSongFade || isListenTogetherActive()) return null
        val next = queue.songs.value.getOrNull(queueIndex + 1)
        if (next != null && mixOrigin(next, song) != null) return null
        val fadeMs =
            playbackCrossfadeDurationMs(
                enabled = Settings.shared.crossfadeEnabled,
                preserveSameAlbumGapless = Settings.shared.crossfadeGapless,
                // Radio adds its next song later, so only a known neighbour from the same album rules the fade out.
                sameAlbum = next != null && songsShareAlbum(song, next),
                configuredDurationMs = (Settings.shared.crossfadeDuration * 1000f).toLong(),
                outgoingDurationMs = durationMs,
                incomingDurationMs = Long.MAX_VALUE,
            )
        // A position close to the end still gets a shorter fade, late enough to prepare and render the next song.
        val switchMs = maxOf(durationMs - fadeMs, positionMs + CROSSFADE_BRIDGE_LATE_MS + CROSSFADE_BRIDGE_PREPARE_MS)
        return switchMs.takeIf { fadeMs >= CROSSFADE_BRIDGE_MIN_FADE_MS && durationMs - it >= CROSSFADE_BRIDGE_MIN_FADE_MS }
    }

    /** Sets the early end of an item that has not been the current one yet. */
    private fun planCrossfadeSwitch(
        item: AVPlayerItem,
        durationMs: Long,
        positionMs: Long,
    ) {
        crossfadeSwitchMs = plannedCrossfadeSwitchMs(durationMs, positionMs)?.also { item.forwardPlaybackEndTime = crossfadeSwitchTime(it) }
    }

    private fun setCrossfadeSwitch(
        switchMs: Long?,
        switchFrame: Long? = null,
    ) {
        val item = player.currentItem
        val target = switchMs.takeIf { item != null }
        if (crossfadeSwitchMs == target) return
        crossfadeSwitchMs = target
        item?.forwardPlaybackEndTime =
            when {
                target == null -> {
                    kCMTimeInvalid.readValue()
                }

                switchFrame != null -> {
                    CMTimeMakeWithSeconds(
                        switchFrame.toDouble() / IOS_CROSSFADE_BRIDGE_SAMPLE_RATE - bridgeOffsetMs / 1000.0,
                        IOS_CROSSFADE_BRIDGE_SAMPLE_RATE,
                    )
                }

                else -> {
                    crossfadeSwitchTime(fileTime(target))
                }
            }
    }

    // Without a queued bridge nothing follows the early end, so the song has to play on past it.
    private fun releaseUnusedCrossfadeSwitch(positionMs: Long) {
        val switchMs = crossfadeSwitchMs ?: return
        if (crossfadeBridge?.queued == true || positionMs < switchMs - CROSSFADE_BRIDGE_QUEUE_MARGIN_MS) return
        // A bridge that is still rendering for a later switch gets the end it needs right away.
        setCrossfadeSwitch(crossfadeBridge?.takeIf { !it.failed }?.switchMs?.takeIf { it > switchMs })
    }

    private fun retireBridgeFile() {
        bridgeFile?.let(retiredBridgeFiles::add)
        bridgeFile = null
        bridgeHeadMs = 0L
        bridgeOffsetMs = 0L
    }

    private fun purgeRetiredBridgeFiles() {
        // A fading tail or a reload fallback can still play a retired file.
        if (retiredBridgeFiles.isEmpty() || fadingOut != null || resourceReloadFallback != null) return
        retiredBridgeFiles.forEach { NSFileManager.defaultManager.removeItemAtPath(it, error = null) }
        retiredBridgeFiles.clear()
    }

    // The start of a bridge file also holds the previous song's tail, so that part is replayed from the song's own stream.
    private fun reloadBridgeHead(positionMs: Long): Boolean {
        if (bridgeFile == null || positionMs >= bridgeHeadMs) return false
        val song = _currentSong.value ?: return false
        val resource = _currentPlaybackResource.value ?: return false
        return replacePlaybackResource(song, resource, crossfadePlanPositionMs = positionMs)
    }

    private fun finishPreparedPlaybackTransition(
        requireIncomingPlaying: Boolean = false,
        fadeOutgoing: Boolean = false,
        bridge: CrossfadeBridge? = null,
    ): Boolean {
        val prepared = preparedPlayback ?: return false
        if (bridge == null &&
            (
                prepared.item.status != AVPlayerItemStatusReadyToPlay ||
                    (requireIncomingPlaying && prepared.player.timeControlStatus != AVPlayerTimeControlStatusPlaying)
            )
        ) {
            cancelPreparedPlayback()
            return false
        }
        if (queue.songs.value
                .getOrNull(prepared.queueIndex)
                ?.id != prepared.song.id || !isNextQueueIndex(prepared.queueIndex)
        ) {
            cancelPreparedPlayback()
            return false
        }
        if (bridge?.origin != null && bridge.origin != mixOrigin(prepared)) return false
        if (bridge == null) discardCrossfadeBridge()
        // The previous song stays audible in the bridge's mixed start, so its play counts until that ends.
        if (bridge != null) beginCrossfadeReporting(prepared)
        // A bridge follows the outgoing item in the same player, and that item stopped at the switch.
        _currentPosition.value = bridge?.switchMs ?: currentPositionMs()
        val oldPlayer = player
        prepared.closeObservations()
        val isSameSongOccurrence = _currentSong.value?.id == prepared.song.id
        val outgoingInstance = crossfadeOutgoingInstance
        val incomingInstance = crossfadeIncomingInstance
        val transitionedSong = queue.skipTo(prepared.queueIndex) ?: return false
        val fadeStartMs = crossfadeStartMs
        val fadeEndMs = crossfadeEndMs
        val outgoingReporter = playbackReporter
        val keepOutgoingTail =
            fadeOutgoing && fadeStartMs != null && fadeEndMs != null && outgoingInstance != null && incomingInstance != null
        if (incomingInstance == null) {
            completedPlaybackInstanceEvents.tryEmit(playbackInstanceId)
            playbackReporter.onPlaybackEnded(playbackInstanceId, _currentPosition.value)
        } else {
            val outgoing = requireNotNull(outgoingInstance)
            val incomingReporter = requireNotNull(crossfadePlaybackReporter)
            // A bridge plays the incoming song in the outgoing player.
            val incomingPlayer = if (bridge != null) oldPlayer else prepared.player
            val incomingSeconds = CMTimeGetSeconds(incomingPlayer.currentTime())
            incomingReporter.onPlaybackSample(
                playbackInstanceId = incomingInstance.first,
                resource = prepared.resource,
                positionMs =
                    if (incomingSeconds.isFinite() &&
                        incomingSeconds >= 0.0
                    ) {
                        ((incomingSeconds * 1000).toLong() + (bridge?.offsetMs ?: 0L)).coerceAtLeast(0L)
                    } else {
                        0L
                    },
                isRendering = incomingPlayer.timeControlStatus == AVPlayerTimeControlStatusPlaying,
                wantsPlayback = wantsPlayback,
                playbackSpeed = _playbackSpeed.value,
            )
            // A fading tail keeps reporting the outgoing song until it stops.
            if (!keepOutgoingTail && bridge == null) playbackReporter.onPlaybackEnded(outgoing.first, _currentPosition.value)
            playbackReporter = incomingReporter
            crossfadePlaybackReporter = null
        }
        cleanupItemObservers()
        val outgoingOffsetMs = bridgeOffsetMs
        retireBridgeFile()
        if (keepOutgoingTail) {
            // The tail keeps its own reference so replacing the current capture does not stop its stream.
            playbackCapture?.let { it.users++ }
            fadingOut =
                FadingOutPlayback(
                    player = oldPlayer,
                    capture = playbackCapture,
                    startMs = requireNotNull(fadeStartMs),
                    endMs = requireNotNull(fadeEndMs),
                    bridgeOffsetMs = outgoingOffsetMs,
                    audioTapInstalled = audioTapInstalled,
                    audioTapGain = audioTapGain,
                    outgoing = requireNotNull(outgoingInstance),
                    incoming = requireNotNull(incomingInstance),
                    reporter = outgoingReporter,
                    resource = _currentPlaybackResource.value,
                ).also { fading ->
                    // The tail runs on its own clock so it still finishes if the incoming player stalls.
                    fading.timeObserver =
                        oldPlayer.addPeriodicTimeObserverForInterval(CMTimeMakeWithSeconds(0.02, 1000), null) { updateFadeOut() }
                }
        } else if (bridge != null) {
            // The queue already moved on inside this player, so only the unused incoming player is released.
            prepared.player.pause()
            prepared.player.replaceCurrentItemWithPlayerItem(null)
            (player as? AVQueuePlayer)?.actionAtItemEnd = AVPlayerActionAtItemEndPause
            bridge.observation?.close()
            bridge.joinTimeout?.cancel()
            crossfadeBridge = null
            crossfadeSwitchMs = bridge.nextSwitchMs
            bridgeFile = bridge.path
            bridge.edits?.cancel()
            bridgeOffsetMs = bridge.offsetMs
            bridgeHeadMs = bridge.fadeMs
            bridgeOverlap =
                BridgeOverlap(
                    switchMs = bridge.switchMs,
                    endMs = bridge.fadeMs,
                    mixedGain = bridge.audioTapGain.value,
                    outgoing = outgoingInstance,
                    incoming = incomingInstance,
                    reporter = outgoingReporter.takeIf { incomingInstance != null },
                    resource = _currentPlaybackResource.value,
                )
        } else {
            oldPlayer.pause()
            oldPlayer.replaceCurrentItemWithPlayerItem(null)
        }
        val incomingWasPlaying = crossfadeStartMs != null || bridge != null
        val incomingItem = bridge?.item ?: prepared.item
        if (bridge == null) player = prepared.player
        if (playbackCapture === prepared.capture) playbackCache?.release(prepared.capture) else playbackCapture = prepared.capture
        audioProcessingReady = bridge != null || prepared.audioProcessingReady
        audioTapInstalled = bridge?.audioTapInstalled ?: prepared.audioTapInstalled
        audioTapAttempted = bridge?.audioTapAttempted ?: prepared.audioTapAttempted
        audioTapGain = bridge?.audioTapGain ?: prepared.audioTapGain
        activePitchAvailability.value = bridge?.pitchAvailability ?: prepared.pitchAvailability
        preparedPlayback = null
        crossfadeStartMs = null
        crossfadeEndMs = null
        crossfadeAwaitingIncoming = false
        crossfadeSkipAccepted = false
        _currentPlaybackResource.value = prepared.resource
        _currentSong.value = transitionedSong
        metadataDurationSeconds = transitionedSong.duration?.takeIf { it > 0L } ?: prepared.resource.durationSeconds?.takeIf { it > 0L }
        if (incomingInstance != null) {
            playbackInstanceId = incomingInstance.first
            playbackInstanceFlow.value = incomingInstance.first to transitionedSong
            if (fadingOut == null && bridge == null) {
                completeCrossfadeReporting()
            } else {
                // The incoming song is current now; the overlap stays open on the tail until it stops.
                crossfadeOutgoingInstance = null
                crossfadeIncomingInstance = null
            }
        } else {
            playbackInstanceId = ++nextPlaybackInstanceId
            playbackInstanceFlow.value = playbackInstanceId to transitionedSong
        }
        val incomingSeconds = CMTimeGetSeconds(player.currentTime())
        _currentPosition.value =
            if (incomingSeconds.isFinite() && incomingSeconds >= 0.0) songTime((incomingSeconds * 1000).toLong()) else 0L
        val nativeSeconds = CMTimeGetSeconds(incomingItem.duration)
        val nativeMs = if (nativeSeconds.isFinite() && nativeSeconds > 0) songTime((nativeSeconds * 1000).toLong()) else 0L
        _duration.value = preferredPlaybackDurationMs(metadataDurationSeconds, nativeMs)
        _bufferedPosition.value = _duration.value
        publishedDurationMs = -1L
        didEmitEof = false
        pendingEofPlaybackInstanceId = null
        _loadError.value = null
        wasPlayingBeforeInterruption = false
        resourceReloadGeneration++
        isResourceReloadSeekPending = false
        resourceReloadFallback = null
        if (bridge == null) {
            crossfadeSwitchMs = null
            if (!incomingWasPlaying) planCrossfadeSwitch(incomingItem, _duration.value, 0L)
        }
        observePlayerItem(incomingItem)
        if (!incomingWasPlaying && wantsPlayback && audioProcessingReady) {
            configureAudioSession()
            player.play()
            if (_playbackSpeed.value != 1f) player.rate = _playbackSpeed.value
        }
        _isPlaying.value = wantsPlayback
        startSilenceAnalysis(transitionedSong, prepared.resource)
        applyPlaybackVolume()
        loadNowPlayingArtwork(transitionedSong)
        updateNowPlayingInfo()
        if (isSameSongOccurrence && incomingInstance == null) transitionRequestsFlow.tryEmit(transitionedSong)
        ensureAudioTapIfNeeded()
        return true
    }

    private fun completeCrossfadeReporting() {
        val incoming = crossfadeIncomingInstance ?: return
        completeCrossfadeReporting(crossfadeOutgoingInstance ?: incoming, incoming)
    }

    private fun completeCrossfadeReporting(
        outgoing: Pair<Long, SongItem>,
        incoming: Pair<Long, SongItem>,
    ) {
        crossfadeOutgoingInstance = null
        crossfadeIncomingInstance = null
        crossfadeReportingEvents.tryEmit(IosPlaybackOverlapEvent.Finished(outgoing, incoming))
        crossfadeReportingActiveFlow.value = false
        crossfadeCacheInstanceFlow.value = null
    }

    private fun bridgeTailPosition(
        overlap: BridgeOverlap,
        positionMs: Long,
    ): Long {
        // A negative offset pins the incoming clock to zero while the outgoing tail keeps playing.
        val elapsed =
            if (bridgeOffsetMs < 0 && positionMs == 0L) {
                val seconds = CMTimeGetSeconds(player.currentTime())
                if (seconds.isFinite()) (seconds * 1000).roundToLong() else 0L
            } else {
                fileTime(positionMs)
            }
        return overlap.switchMs + elapsed.coerceIn(0L, fileTime(overlap.endMs))
    }

    private fun sampleBridgeTail(
        overlap: BridgeOverlap,
        tailPositionMs: Long = bridgeTailPosition(overlap, _currentPosition.value),
    ) {
        val outgoing = overlap.outgoing ?: return
        overlap.reporter?.onPlaybackSample(
            playbackInstanceId = outgoing.first,
            resource = overlap.resource,
            positionMs = tailPositionMs,
            isRendering = player.timeControlStatus == AVPlayerTimeControlStatusPlaying,
            wantsPlayback = wantsPlayback,
            playbackSpeed = _playbackSpeed.value,
        )
    }

    /** Ends the previous song's play where its tail stopped: at the end of the mixed start, or at a pause, seek or new item. */
    private fun finishBridgeOverlap(
        positionMs: Long = _currentPosition.value,
        keepGain: Boolean = false,
    ) {
        val overlap = bridgeOverlap ?: return
        // A pause or seek can still fall back to the mixed file after the outgoing song stops counting.
        bridgeOverlap = if (keepGain) overlap.withoutReporting() else null
        endBridgeOverlap(overlap, positionMs)
    }

    private fun endBridgeOverlap(
        overlap: BridgeOverlap,
        positionMs: Long,
    ) {
        val outgoing = overlap.outgoing
        val incoming = overlap.incoming
        if (outgoing != null && incoming != null) {
            val tailPositionMs = bridgeTailPosition(overlap, positionMs)
            sampleBridgeTail(overlap, tailPositionMs)
            overlap.reporter?.onPlaybackEnded(outgoing.first, tailPositionMs)
            completeCrossfadeReporting(outgoing, incoming)
        }
        applyPlaybackVolume()
    }

    private fun updateFadeOut() {
        val fading = fadingOut ?: return
        if (fading.player.timeControlStatus != AVPlayerTimeControlStatusPlaying ||
            playbackCrossfadeProgress(fading.startMs, fading.endMs, fading.positionMs()) >= 1f
        ) {
            finishFadeOut()
        } else {
            applyPlaybackVolume()
        }
    }

    private fun sampleFadeOut(fading: FadingOutPlayback) {
        fading.reporter.onPlaybackSample(
            playbackInstanceId = fading.outgoing.first,
            resource = fading.resource,
            positionMs = fading.positionMs(),
            isRendering = fading.player.timeControlStatus == AVPlayerTimeControlStatusPlaying,
            wantsPlayback = wantsPlayback,
            playbackSpeed = _playbackSpeed.value,
        )
    }

    private fun finishFadeOut() {
        val fading = fadingOut ?: return
        fadingOut = null
        fading.timeObserver?.let(fading.player::removeTimeObserver)
        sampleFadeOut(fading)
        fading.reporter.onPlaybackEnded(fading.outgoing.first, fading.positionMs())
        fading.player.pause()
        fading.player.replaceCurrentItemWithPlayerItem(null)
        playbackCache?.release(fading.capture)
        completeCrossfadeReporting(fading.outgoing, fading.incoming)
        applyPlaybackVolume()
    }

    internal fun analyzeSilenceFromCache(
        song: SongItem,
        resource: PlaybackResource,
    ) {
        if (_currentSong.value?.id == song.id) startSilenceAnalysis(song, resource)
    }

    private fun startSilenceAnalysis(
        song: SongItem,
        resource: PlaybackResource,
    ) {
        val analysisPlaybackInstanceId = playbackInstanceIdForCurrentPlayer(playbackInstanceId, crossfadeOutgoingInstance?.first)
        if (silenceMapSongId == song.id && silenceMapPlaybackInstanceId == analysisPlaybackInstanceId && silenceAnalysisJob != null) return
        silenceAnalysisJob?.cancel()
        silenceAnalysisJob = null
        silenceMapSongId = null
        silenceMapPlaybackInstanceId = null
        silenceIntervals = emptyList()
        if (!Settings.shared.skipSilence || !resource.url.startsWith("file:", ignoreCase = true)) return
        silenceMapSongId = song.id
        silenceMapPlaybackInstanceId = analysisPlaybackInstanceId
        lastSilenceSkipEndMs = 0L
        silenceAnalysisJob =
            scope.launch {
                val intervals = analyzeIosSilenceMap(resource.url)
                if (playbackInstanceIdForCurrentPlayer(
                        playbackInstanceId,
                        crossfadeOutgoingInstance?.first,
                    ) == analysisPlaybackInstanceId &&
                    _currentSong.value?.id == song.id
                ) {
                    silenceIntervals = intervals
                    sampleChanges.trySend(Unit)
                }
            }
    }

    private fun skipDetectedSilence(positionMs: Long) {
        val currentPlayerInstanceId = playbackInstanceIdForCurrentPlayer(playbackInstanceId, crossfadeOutgoingInstance?.first)
        if (isListenTogetherActive() || !wantsPlayback || !Settings.shared.skipSilence || silenceMapSongId != _currentSong.value?.id ||
            silenceMapPlaybackInstanceId != currentPlayerInstanceId
        ) {
            return
        }
        // A skip inside a bridge's mixed start would cut the previous song's fade.
        if (bridgeOverlap != null) return
        val silence =
            silenceIntervals.firstOrNull { positionMs >= it.startMs && positionMs < it.endMs && it.endMs > lastSilenceSkipEndMs }
                ?: return
        if (silence.endMs - positionMs < 100L) return
        lastSilenceSkipEndMs = silence.endMs
        playbackReporter.onSeek(currentPlayerInstanceId, positionMs, silence.endMs, continuePlaying = wantsPlayback)
        val target = CMTimeMakeWithSeconds(fileTime(silence.endMs).toDouble() / 1000.0, 600)
        val zero = CMTimeMakeWithSeconds(0.0, 600)
        val generation = ++resourceReloadGeneration
        isPositionSeekPending = true
        player.seekToTime(target, toleranceBefore = zero, toleranceAfter = zero) {
            if (generation == resourceReloadGeneration) {
                isPositionSeekPending = false
                sampleChanges.trySend(Unit)
            }
        }
        _currentPosition.value = silence.endMs
        automaticSeekEvents.update { it + 1 }
    }

    fun playbackSpeed(): Float = _playbackSpeed.value

    fun setPlaybackSpeed(speed: Float) {
        val clamped = normalizePlaybackTempo(speed) ?: return
        _playbackSpeed.value = clamped
        val algorithm = audioTimePitchAlgorithm(clamped)
        player.currentItem?.audioTimePitchAlgorithm = algorithm
        preparedPlayback?.item?.audioTimePitchAlgorithm = algorithm
        crossfadeBridge?.item?.audioTimePitchAlgorithm = algorithm
        fadingOut?.player?.currentItem?.audioTimePitchAlgorithm = algorithm
        if (_isPlaying.value && !isResourceReloadSeekPending) player.rate = clamped
        if (crossfadeStartMs != null) preparedPlayback?.player?.rate = clamped
        fadingOut?.player?.rate = clamped
        updateNowPlayingInfo()
    }

    fun setPlaybackPitch(pitch: Float) {
        _playbackPitch.value = normalizePlaybackTempo(pitch) ?: return
    }

    fun setQueue(
        songs: List<SongItem>,
        startIndex: Int = 0,
        startPlaying: Boolean = false,
    ) {
        restoreQueue(MusicQueueSnapshot(songs, songs, startIndex, isShuffled = false))
        if (startPlaying && startIndex in songs.indices) {
            emitQueuePlayback(songs[startIndex])
        }
    }

    internal fun queueSnapshot(): MusicQueueSnapshot = queue.snapshot()

    internal fun <T> editQueue(edit: MusicQueue.() -> T): T {
        if (crossfadeBridge?.origin != null) completeCrossfadeBridge()
        val result = queue.edit()
        discardStaleMix()
        updateNowPlayingInfo()
        if (preparedPlayback != null) sampleChanges.trySend(Unit)
        return result
    }

    internal fun restoreQueue(snapshot: MusicQueueSnapshot) {
        queue.restore(snapshot)
        queue.currentItem()?.let { song ->
            _currentSong.value = song
            metadataDurationSeconds = song.duration?.takeIf { it > 0L }
            val durationMs = preferredPlaybackDurationMs(metadataDurationSeconds, nativeDurationMs = 0L)
            _duration.value = durationMs
            loadNowPlayingArtwork(song)
            updateNowPlayingInfo()
        }
    }

    fun addToQueue(
        song: SongItem,
        playNext: Boolean = false,
    ) {
        if (playNext) {
            queue.playNext(song, Settings.shared.preventDuplicateTracksInQueue)
        } else {
            queue.addToQueue(song, Settings.shared.preventDuplicateTracksInQueue)
        }
    }

    fun removeQueueItem(index: Int) {
        removeQueueItems(setOf(index))
    }

    internal fun removeQueueItems(indices: Set<Int>): QueueRemoval? {
        val removal = queue.removeAt(indices - queue.currentIndex.value) ?: return null
        updateNowPlayingInfo()
        return removal
    }

    internal fun restoreQueueItems(removals: List<QueueRemoval>) {
        queue.restore(removals)
        updateNowPlayingInfo()
    }

    fun moveQueueItem(
        from: Int,
        to: Int,
    ) {
        queue.move(from, to)
    }

    fun replaceUpcomingQueue(songs: List<SongItem>) {
        queue.replaceUpcomingQueue(songs)
    }

    fun syncQueue(
        songs: List<SongItem>,
        index: Int,
    ) {
        editQueue { syncQueue(songs, index, Settings.shared.persistentShuffleAcrossQueues, Settings.shared.useLegacyShuffle) }
    }

    fun skipToNext() {
        nextTrackRequestFlow.tryEmit(Unit)
    }

    fun skipToPrevious() {
        previousTrackRequestFlow.tryEmit(Unit)
    }

    fun skipToQueueItem(index: Int) {
        queue.skipTo(index)?.let { song ->
            emitQueuePlayback(song)
        }
    }

    fun toggleShuffle(): Boolean {
        queue.toggleShuffle(legacyShuffle = Settings.shared.useLegacyShuffle)
        updateNowPlayingInfo()
        return queue.isShuffled
    }

    fun restoreShuffleMode(enabled: Boolean) {
        queue.restoreShuffleMode(enabled)
    }

    fun setPreferredDevice(device: Any?) {}

    fun getAudioSessionId(): Int = 0

    fun release() {
        volumeObservation?.close()
        volumeObservation = null
        cancelPreparedPlayback()
        silenceAnalysisJob?.cancel()
        silenceAnalysisJob = null
        resourceReloadGeneration++
        isResourceReloadSeekPending = false
        resourceReloadFallback = null
        finishPlaybackReporting()
        cleanupItemObservers()
        interruptionObserverToken?.let { NSNotificationCenter.defaultCenter.removeObserver(it) }
        interruptionObserverToken = null
        routeChangeObserverToken?.let { NSNotificationCenter.defaultCenter.removeObserver(it) }
        routeChangeObserverToken = null
        canResumeOnBluetoothConnect = { false }
        player.replaceCurrentItemWithPlayerItem(null)
        retireBridgeFile()
        purgeRetiredBridgeFiles()
        playbackCapture = null
        player.pause()
        remoteTargets.forEach { (command, target) -> command.removeTarget(target) }
        remoteTargets.clear()
        deviceConnectPlayback = null
        clearNowPlayingInfo()
        scope.cancel()
    }

    private fun restoreReloadFallback(fallback: ResourceReloadFallback) {
        fallback.capture?.let { it.users++ }
        if (playbackCapture === fallback.capture) playbackCache?.release(fallback.capture) else playbackCapture = fallback.capture
        resourceReloadFallback = null
        val positionMs = _currentPosition.value.coerceAtMost(fallback.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE)
        player.pause()
        cleanupItemObservers()
        player.replaceCurrentItemWithPlayerItem(fallback.item)
        retireBridgeFile()
        bridgeFile = fallback.bridgeFile?.also { retiredBridgeFiles.remove(it) }
        bridgeHeadMs = fallback.bridgeHeadMs
        bridgeOffsetMs = fallback.bridgeOffsetMs
        bridgeOverlap = fallback.mixedStart
        crossfadeSwitchMs = fallback.crossfadeSwitchMs
        observePlayerItem(fallback.item)
        audioTapInstalled = fallback.audioTapInstalled
        audioTapAttempted = fallback.audioTapAttempted
        audioTapGain = fallback.audioTapGain
        activePitchAvailability.value = fallback.pitchAvailability
        _currentPlaybackResource.value = fallback.resource
        metadataDurationSeconds = fallback.metadataDurationSeconds
        _duration.value = fallback.durationMs
        _bufferedPosition.value = fallback.durationMs
        _currentPosition.value = positionMs
        if (bridgeOverlap != null) applyPlaybackVolume()
        didEmitEof = false
        pendingEofPlaybackInstanceId = null
        val instanceId = playbackInstanceId
        val generation = ++resourceReloadGeneration
        if (positionMs > 0L) {
            isResourceReloadSeekPending = true
            val targetTime = CMTimeMakeWithSeconds(fileTime(positionMs).toDouble() / 1000.0, 600)
            val zeroCMTime = CMTimeMakeWithSeconds(0.0, 600)
            player.seekToTime(targetTime, toleranceBefore = zeroCMTime, toleranceAfter = zeroCMTime) {
                if (generation == resourceReloadGeneration) {
                    isResourceReloadSeekPending = false
                    sampleChanges.trySend(Unit)
                    if (wantsPlayback && playbackInstanceId == instanceId) {
                        configureAudioSession()
                        player.play()
                        if (_playbackSpeed.value != 1f) player.rate = _playbackSpeed.value
                    }
                }
            }
        } else {
            isResourceReloadSeekPending = false
            if (wantsPlayback) {
                configureAudioSession()
                player.play()
                if (_playbackSpeed.value != 1f) player.rate = _playbackSpeed.value
            }
        }
        playbackReporter.onPlaybackRecovered(
            previousPlaybackInstanceId = instanceId,
            playbackInstanceId = instanceId,
            positionMs = positionMs,
            format = fallback.resource?.itag,
        )
        applyPlaybackVolume()
        updateNowPlayingInfo()
    }

    private fun observePlayerItem(playerItem: AVPlayerItem) {
        playbackObservation =
            IosPlaybackObservation(
                player,
                playerItem,
                scope,
                onSample = { sampleChanges.trySend(Unit) },
                onItemChange = { key ->
                    if (key == "loadedTimeRanges") loadedRangesDirty = true
                    sampleChanges.trySend(Unit)
                },
                onFade = { updateFade() },
            )
        // Objective-C getters can return different Kotlin wrappers for the same native item.
        listOf(
            AVPlayerItemNewAccessLogEntryNotification,
            AVPlayerItemNewErrorLogEntryNotification,
            AVPlayerItemTimeJumpedNotification,
        ).forEach { name ->
            itemStateObserverTokens +=
                NSNotificationCenter.defaultCenter.addObserverForName(
                    name = name,
                    `object` = playerItem,
                    queue = NSOperationQueue.mainQueue,
                ) { if (player.currentItem == playerItem) sampleChanges.trySend(Unit) }
        }
        sampleChanges.trySend(Unit)
        endObserverToken =
            NSNotificationCenter.defaultCenter.addObserverForName(
                name = AVPlayerItemDidPlayToEndTimeNotification,
                `object` = playerItem,
                queue = NSOperationQueue.mainQueue,
            ) { _ ->
                if (player.currentItem == playerItem) notifyPlaybackEnded()
            }
        failObserverToken =
            NSNotificationCenter.defaultCenter.addObserverForName(
                name = AVPlayerItemFailedToPlayToEndTimeNotification,
                `object` = playerItem,
                queue = NSOperationQueue.mainQueue,
            ) { notification ->
                if (player.currentItem == playerItem) {
                    handlePlaybackFailed(
                        notification?.userInfo?.get(AVPlayerItemFailedToPlayToEndTimeErrorKey) as? NSError ?: playerItem.error,
                    )
                }
            }
    }

    internal fun handlePlaybackFailed(error: NSError? = player.currentItem?.error) {
        if (_loadError.value == null) {
            failedPlaybackWanted = wantsPlayback
            val failedResource = _currentPlaybackResource.value
            playbackCapture?.let { capture ->
                capture.markFailed()
                val song = _currentSong.value
                val resource = _currentPlaybackResource.value
                if (resource != null && resource.requiresIosAudioCapture) {
                    audioCaptureFailure = IosAudioCaptureFailure(resource, wantsPlayback, capture.failure)
                } else if (resourceReloadFallback == null && playbackInstanceId > 0L && song != null && resource != null) {
                    if (play(song, resource.url, resource.headers, resource, preservePlaybackInstance = true)) {
                        resourceReloadFallback = null
                        return
                    }
                }
            }
            resourceReloadFallback?.let { fallback ->
                if (failedResource?.isSabr == true) {
                    sabrPreparationFailures.tryEmit(IosAudioCaptureFailure(failedResource, wantsPlayback, audioCaptureFailure?.cause))
                }
                restoreReloadFallback(fallback)
                Logger.w("IosMusicPlayer", "Audio quality replacement failed; restored previous stream")
                return
            }
            PlaybackEventLog.error(
                kind = PlaybackEventKind.PLAYER,
                message = "AVPlayer playback failed",
                videoId = failedResource?.videoId,
                clientName = failedResource?.clientName,
                details =
                    buildMap {
                        error?.let {
                            it.domain?.let { domain -> put("errorDomain", domain) }
                            put("errorCode", it.code.toString())
                        }
                    },
            )
            _loadError.value =
                generateSequence(error) { it.userInfo[NSUnderlyingErrorKey] as? NSError }
                    .take(4)
                    .joinToString(prefix = "playback-failed", separator = "") { " ${it.domain}:${it.code}" }
            readinessFlow.value = PlaybackReadiness.FAILED
            cancelPreparedPlayback()
            player.pause()
            wantsPlayback = false
            _isPlaying.value = false
            finishPlaybackReporting()
            updateNowPlayingInfo()
        }
    }

    internal fun notifyPlaybackEnded() {
        if (didEmitEof || !wantsPlayback) return
        if (completeCrossfadeBridge()) return
        crossfadeBridge?.takeIf { it.queued }?.let { bridge ->
            // The queue moves on to the bridge by itself right after the outgoing item reports its end.
            if (bridge.joinTimeout == null) {
                bridge.joinTimeout =
                    scope.launch {
                        delay(CROSSFADE_BRIDGE_JOIN_TIMEOUT_MS)
                        bridge.joinTimeout = null
                        if (crossfadeBridge !== bridge || completeCrossfadeBridge()) return@launch
                        failCrossfadeBridge(bridge, "join")
                        notifyPlaybackEnded()
                    }
            }
            return
        }
        if (crossfadeSwitchMs != null) {
            val endMs = playbackEndMs()
            val stoppedEarly = player.currentItem != null && endMs > 0L && nativePositionMs() < endMs - CROSSFADE_BRIDGE_MIN_FADE_MS
            setCrossfadeSwitch(null)
            if (stoppedEarly) {
                // The item stopped at its early end with no bridge to move on to, so it plays the rest.
                player.play()
                if (_playbackSpeed.value != 1f) player.rate = _playbackSpeed.value
                return
            }
        }
        _currentPosition.value = currentPositionMs()
        val crossfadeWasPending = crossfadeStartMs != null || crossfadeAwaitingIncoming
        preparedPlayback
            ?.takeIf {
                it.item.status == AVPlayerItemStatusReadyToPlay && queue.songs.value
                    .getOrNull(it.queueIndex)
                    ?.id == it.song.id &&
                    isNextQueueIndex(it.queueIndex) &&
                    (!crossfadeWasPending || it.player.timeControlStatus == AVPlayerTimeControlStatusPlaying)
            }?.let {
                if (finishPreparedPlaybackTransition(requireIncomingPlaying = crossfadeWasPending)) return
            }
        if (crossfadeWasPending) cancelPreparedPlayback()
        reportPlaybackEnded()
    }

    private fun reportPlaybackEnded() {
        // The incoming song can end before the outgoing tail does, so silence the tail before reporting the stop.
        finishFadeOut()
        resourceReloadFallback = null
        didEmitEof = true
        val endedPlaybackInstanceId = playbackInstanceId
        pendingEofPlaybackInstanceId = endedPlaybackInstanceId
        readinessFlow.value = PlaybackReadiness.IDLE
        playbackReporter.onPlaybackEnded(playbackInstanceId, _currentPosition.value)
        playbackInstanceId = 0L
        playbackInstanceFlow.value = null
        wantsPlayback = false
        _isPlaying.value = false
        updateNowPlayingInfo()
        _onEOF.tryEmit(endedPlaybackInstanceId)
    }

    internal fun consumePendingEof(playbackInstanceId: Long): Boolean {
        if (pendingEofPlaybackInstanceId != playbackInstanceId) return false
        pendingEofPlaybackInstanceId = null
        return true
    }

    private fun configureRemoteCommands() {
        val center = MPRemoteCommandCenter.sharedCommandCenter()
        register(center.playCommand) {
            if (isListenTogetherGuest()) return@register MPRemoteCommandHandlerStatusCommandFailed
            if (onRemoteCastPlayPause?.invoke(true) == true) {
                playbackCommandEvents.update { it + 1 }
                return@register MPRemoteCommandHandlerStatusSuccess
            }
            Settings.shared.pendingContinuePlayback = false
            pendingInterruptionRecovery = false
            if (onRemotePlay?.invoke() != true) resume()
            MPRemoteCommandHandlerStatusSuccess
        }
        register(center.pauseCommand) {
            if (isListenTogetherGuest()) return@register MPRemoteCommandHandlerStatusCommandFailed
            if (onRemoteCastPlayPause?.invoke(false) == true) {
                playbackCommandEvents.update { it + 1 }
                return@register MPRemoteCommandHandlerStatusSuccess
            }
            Settings.shared.pendingContinuePlayback = false
            wasPlayingBeforeInterruption = false
            pendingInterruptionRecovery = false
            val _ = onRemotePause?.invoke()
            pause()
            MPRemoteCommandHandlerStatusSuccess
        }
        register(center.togglePlayPauseCommand) {
            if (isListenTogetherGuest()) return@register MPRemoteCommandHandlerStatusCommandFailed
            if (onRemoteCastPlayPause?.invoke(null) == true || onRemoteTogglePlayPause?.invoke() == true) {
                playbackCommandEvents.update { it + 1 }
                return@register MPRemoteCommandHandlerStatusSuccess
            }
            Settings.shared.pendingContinuePlayback = false
            if (_isPlaying.value) {
                wasPlayingBeforeInterruption = false
                pendingInterruptionRecovery = false
                val _ = onRemotePause?.invoke()
                pause()
            } else if (onRemotePause?.invoke() == true) {
                wasPlayingBeforeInterruption = false
                pendingInterruptionRecovery = false
            } else {
                pendingInterruptionRecovery = false
                if (onRemotePlay?.invoke() != true) resume()
            }
            MPRemoteCommandHandlerStatusSuccess
        }
        register(center.likeCommand) {
            val song = nowPlayingSong.value ?: return@register MPRemoteCommandHandlerStatusCommandFailed
            SongLikeState.toggleLike(song)
            MPRemoteCommandHandlerStatusSuccess
        }
        register(center.nextTrackCommand) { handleRemoteSkip(next = true) }
        register(center.previousTrackCommand) { handleRemoteSkip(next = false) }
        updateRemoteSkipAvailability(canSkipNext = false, canSkipPrevious = false)
        center.skipForwardCommand.enabled = false
        center.skipBackwardCommand.enabled = false
        register(center.changePlaybackPositionCommand) { event ->
            if (isListenTogetherGuest()) return@register MPRemoteCommandHandlerStatusCommandFailed
            val position =
                (event as? MPChangePlaybackPositionCommandEvent)?.positionTime
                    ?: return@register MPRemoteCommandHandlerStatusCommandFailed
            requestSeek((position * 1000).toLong())
            MPRemoteCommandHandlerStatusSuccess
        }
    }

    internal fun updateRemotePlaybackLock() {
        val center = MPRemoteCommandCenter.sharedCommandCenter()
        val enabled = !isListenTogetherGuest()
        center.playCommand.enabled = enabled
        center.pauseCommand.enabled = enabled
        center.togglePlayPauseCommand.enabled = enabled
        center.changePlaybackPositionCommand.enabled = enabled
    }

    internal fun requestSeek(
        positionMs: Long,
        relative: Boolean = false,
    ) {
        if (isListenTogetherGuest()) return
        seekRequestFlow.tryEmit(positionMs to relative)
    }

    internal fun updateRemoteSkipAvailability(
        canSkipNext: Boolean,
        canSkipPrevious: Boolean,
    ) {
        val center = MPRemoteCommandCenter.sharedCommandCenter()
        center.nextTrackCommand.enabled = canSkipNext
        center.previousTrackCommand.enabled = canSkipPrevious
    }

    internal fun handleRemoteSkip(next: Boolean): Long {
        val center = MPRemoteCommandCenter.sharedCommandCenter()
        val command = if (next) center.nextTrackCommand else center.previousTrackCommand
        if (isListenTogetherGuest() || !command.enabled) return MPRemoteCommandHandlerStatusCommandFailed
        if (next) skipToNext() else skipToPrevious()
        return MPRemoteCommandHandlerStatusSuccess
    }

    private fun register(
        command: MPRemoteCommand,
        handler: (Any?) -> Long,
    ) {
        command.enabled = true
        remoteTargets += command to command.addTargetWithHandler(handler)
    }

    internal fun updateDeviceConnectPlayback(playback: DcLocalPlaybackState?) {
        val previous = deviceConnectPlayback
        deviceConnectPlayback = playback
        val song = playback?.queue?.let { it.displayedItems.getOrNull(it.currentIndex) }
        if (song == null) {
            if (previous != null || playback != null) clearNowPlayingInfo()
            return
        }
        if (!hasActiveNowPlayingSession || nowPlayingSong.value != song) {
            if (!hasActiveNowPlayingSession) configureAudioSession()
            loadNowPlayingArtwork(song)
        }
        updateNowPlayingInfo()
    }

    private fun clearNowPlayingInfo() {
        hasActiveNowPlayingSession = false
        nowPlayingSong.value = null
        nowPlayingArtworkGeneration++
        artworkJob?.cancel()
        artworkJob = null
        nowPlayingArtwork = null
        nowPlayingArtworkImage = null
        clearNowPlayingAnimatedArtwork(updateInfo = false)
        MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = null
    }

    private fun updateNowPlayingInfo() {
        if (!hasActiveNowPlayingSession) return
        val song = SongMetadataState.apply(nowPlayingSong.value ?: return)
        val followed = deviceConnectPlayback.takeIf { castPlaybackState == null }
        publishedDurationMs = _duration.value
        val queueList = followed?.queue?.displayedItems ?: queue.songs.value
        val queueIndex = followed?.queue?.currentIndex ?: queue.currentIndex.value
        MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo =
            mutableMapOf<Any?, Any?>(
                MPMediaItemPropertyTitle to song.title,
                MPMediaItemPropertyArtist to song.artists.joinToString { it.name },
                MPMediaItemPropertyPlaybackDuration to (castPlaybackState?.durationMs ?: followed?.durationMs ?: _duration.value) / 1000.0,
                MPNowPlayingInfoPropertyElapsedPlaybackTime to (followed?.positionMs ?: currentPositionMs()) / 1000.0,
                MPNowPlayingInfoPropertyPlaybackRate to
                    (
                        castPlaybackState?.let { if (it.isPlaying && !it.isBuffering) 1f else 0f }
                            ?: followed?.let { if (it.playing && it.ready) it.speed else 0f }
                            ?: if (_isPlaying.value &&
                                player.timeControlStatus == AVPlayerTimeControlStatusPlaying
                            ) {
                                _playbackSpeed.value
                            } else {
                                0f
                            }
                    ),
                MPNowPlayingInfoPropertyMediaType to 1L,
                MPNowPlayingInfoPropertyPlaybackQueueIndex to if (queueIndex >= 0) queueIndex else 0,
                MPNowPlayingInfoPropertyPlaybackQueueCount to queueList.size,
            ).apply {
                song.album?.name?.let { put(MPMediaItemPropertyAlbumTitle, it) }
                nowPlayingArtwork?.let { put(MPMediaItemPropertyArtwork, it) }
                nowPlayingAnimatedArtwork.forEach { (key, value) -> put(key, value) }
            }
    }

    @OptIn(BetaInteropApi::class)
    private fun loadNowPlayingArtwork(song: SongItem) {
        hasActiveNowPlayingSession = true
        nowPlayingSong.value = song
        val generation = ++nowPlayingArtworkGeneration
        artworkJob?.cancel()
        nowPlayingArtwork = null
        nowPlayingArtworkImage = null
        loadNowPlayingAnimatedArtwork(song)
        val artworkUrl = song.thumbnail ?: return
        artworkJob =
            scope.launch {
                val context = PlatformContext.INSTANCE
                val request =
                    ImageRequest
                        .Builder(context)
                        .data(artworkUrl)
                        .size(600, 600)
                        .maxBitmapSize(Size(600, 600))
                        .precision(Precision.EXACT)
                        .build()
                val bitmap =
                    ((SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image as? BitmapImage)?.bitmap
                        ?: return@launch
                val image =
                    withContext(Dispatchers.Default) {
                        Image.makeFromBitmap(bitmap).use { skiaImage ->
                            (skiaImage.encodeToData(EncodedImageFormat.JPEG, 90) ?: skiaImage.encodeToData())?.use { data ->
                                data.bytes.usePinned { bytes ->
                                    UIImage.imageWithData(NSData.create(bytes.addressOf(0), data.size.toULong()))
                                }
                            }
                        }
                    } ?: return@launch
                if (!isActive || !hasActiveNowPlayingSession || generation != nowPlayingArtworkGeneration ||
                    nowPlayingSong.value != song
                ) {
                    return@launch
                }
                nowPlayingArtworkImage = image
                nowPlayingArtwork = MPMediaItemArtwork(CGSizeMake(600.0, 600.0)) { image }
                updateNowPlayingInfo()
            }
    }

    private fun nowPlayingAnimatedArtworkSettingsKey(): List<Any> =
        listOf(
            Settings.shared.isCanvasEnabled,
            Settings.shared.showsAnimatedCovers,
            Settings.shared.canvasEnabledSources,
            Settings.shared.animatedCoverResolution,
            Settings.shared.disableAnimatedArtworkOnMobileData,
        )

    private fun isNowPlayingAnimatedArtworkEnabled(): Boolean =
        Settings.shared.isAnimatedArtworkAllowedOnNetwork() &&
            CanvasContentSource.APPLE_MUSIC in CanvasContentSource.parseEnabled(Settings.shared.canvasEnabledSources) &&
            CanvasContentSource.APPLE_MUSIC.isEnabled(Settings.shared.isCanvasEnabled, Settings.shared.showsAnimatedCovers)

    private fun clearNowPlayingAnimatedArtwork(updateInfo: Boolean) {
        animatedArtworkJob?.cancel()
        animatedArtworkJob = null
        val hadEntries = nowPlayingAnimatedArtwork.isNotEmpty()
        nowPlayingAnimatedArtwork = emptyMap()
        activeAnimatedArtworkIds = emptySet()
        animatedArtworkAlbumId = null
        animatedArtworkSettingsKey = null
        IosNowPlayingAnimatedArtworkCache.updateActiveArtworkIds(emptySet())
        if (updateInfo && hadEntries) updateNowPlayingInfo()
    }

    private fun loadNowPlayingAnimatedArtwork(
        song: SongItem,
        forceReload: Boolean = false,
    ) {
        if (!IosNowPlayingAnimatedArtworkBridge.isSupported) return
        if (!isNowPlayingAnimatedArtworkEnabled()) {
            clearNowPlayingAnimatedArtwork(updateInfo = true)
            return
        }
        val settingsKey = nowPlayingAnimatedArtworkSettingsKey()
        val albumId = song.album?.id?.takeIf(String::isNotBlank)
        if (!forceReload &&
            albumId != null &&
            albumId == animatedArtworkAlbumId &&
            animatedArtworkSettingsKey == settingsKey &&
            nowPlayingAnimatedArtwork.isNotEmpty()
        ) {
            return
        }
        val artist = song.artists.joinToString(", ") { it.name }.trim()
        if (artist.isBlank()) {
            clearNowPlayingAnimatedArtwork(updateInfo = true)
            return
        }
        clearNowPlayingAnimatedArtwork(updateInfo = true)
        val generation = nowPlayingArtworkGeneration
        animatedArtworkSettingsKey = settingsKey
        animatedArtworkJob =
            scope.launch {
                val result =
                    try {
                        withContext(Dispatchers.IO) {
                            animatedArtworkService.fetchAnimatedCover(
                                title = song.title,
                                artist = artist,
                                album = song.album?.name,
                                explicit = song.artworkExplicitness,
                                // Larger clips exceed the lock screen download limit.
                                resolution = minOf(Settings.shared.animatedCoverResolution, AnimatedCoverResolution.HIGH_1080),
                            )
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
                if (!isActive || !hasActiveNowPlayingSession || generation != nowPlayingArtworkGeneration || nowPlayingSong.value != song ||
                    !isNowPlayingAnimatedArtworkEnabled()
                ) {
                    return@launch
                }
                if (result == null) {
                    clearNowPlayingAnimatedArtwork(updateInfo = true)
                    return@launch
                }
                val squareUrl = result.url.takeUnless { result.squareIsTallFallback }
                val tallUrl = result.tallUrl
                val squareId = squareUrl?.let { "1x1:${it.encodeUtf8().sha256().hex()}" }
                val tallId = tallUrl?.let { "3x4:${it.encodeUtf8().sha256().hex()}" }
                val newActiveIds = setOfNotNull(squareId, tallId)
                if (newActiveIds.isEmpty()) {
                    clearNowPlayingAnimatedArtwork(updateInfo = true)
                    return@launch
                }
                if (newActiveIds == activeAnimatedArtworkIds && nowPlayingAnimatedArtwork.isNotEmpty()) {
                    animatedArtworkAlbumId = albumId
                    return@launch
                }
                val (squarePreview, tallPreview) =
                    withTimeoutOrNull(4_000L) {
                        coroutineScope {
                            val squareDeferred =
                                result.previewImageUrl?.takeIf { squareUrl != null }?.let { url ->
                                    async(Dispatchers.IO) {
                                        runCatching { preloadIosAnimatedArtworkPreviewImage(url, 768, 768) }.getOrNull()
                                    }
                                }
                            val tallDeferred =
                                result.tallPreviewImageUrl?.takeIf { tallUrl != null }?.let { url ->
                                    async(Dispatchers.IO) {
                                        runCatching { preloadIosAnimatedArtworkPreviewImage(url, 768, 1024) }.getOrNull()
                                    }
                                }
                            squareDeferred?.await() to tallDeferred?.await()
                        }
                    } ?: (null to null)
                if (!isActive || !hasActiveNowPlayingSession || generation != nowPlayingArtworkGeneration || nowPlayingSong.value != song ||
                    !isNowPlayingAnimatedArtworkEnabled()
                ) {
                    return@launch
                }
                val spec =
                    IosNowPlayingAnimatedArtworkSpec(
                        squareArtworkId = squareId,
                        squareVideoUrl = squareUrl,
                        squarePreviewImageUrl = result.previewImageUrl.takeIf { squareUrl != null },
                        squarePreviewImage = squarePreview,
                        tallArtworkId = tallId,
                        tallVideoUrl = tallUrl,
                        tallPreviewImageUrl = result.tallPreviewImageUrl.takeIf { tallUrl != null },
                        tallPreviewImage = tallPreview,
                    )
                val entries = IosNowPlayingAnimatedArtworkBridge.createEntries(spec, nowPlayingArtworkImage)
                if (entries.isEmpty()) {
                    clearNowPlayingAnimatedArtwork(updateInfo = true)
                    return@launch
                }
                activeAnimatedArtworkIds = newActiveIds
                animatedArtworkAlbumId = albumId
                IosNowPlayingAnimatedArtworkCache.updateActiveArtworkIds(newActiveIds)
                nowPlayingAnimatedArtwork = entries
                updateNowPlayingInfo()
            }
    }

    private fun emitQueuePlayback(song: SongItem) {
        suspendForQueueTransition()
        _latestQueuePlaybackRequestId++
        _queuePlaybackRequests.tryEmit(
            QueuePlaybackRequest(
                requestId = _latestQueuePlaybackRequestId,
                song = song,
            ),
        )
    }

    private fun finishPlaybackReporting() {
        _currentPosition.value = currentPositionMs()
        if (playbackInstanceId > 0L) {
            playbackReporter.onPlaybackStopped(playbackInstanceId, _currentPosition.value)
            playbackInstanceId = 0L
        }
        playbackInstanceFlow.value = null
    }

    private fun cleanupItemObservers() {
        playbackObservation?.close()
        playbackObservation = null
        isPositionSeekPending = false
        loadedRangesDirty = true
        loadedRanges = emptyList()
        itemStateObserverTokens.forEach { NSNotificationCenter.defaultCenter.removeObserver(it) }
        itemStateObserverTokens.clear()
        endObserverToken?.let {
            NSNotificationCenter.defaultCenter.removeObserver(it)
            endObserverToken = null
        }
        failObserverToken?.let {
            NSNotificationCenter.defaultCenter.removeObserver(it)
            failObserverToken = null
        }
    }
}
