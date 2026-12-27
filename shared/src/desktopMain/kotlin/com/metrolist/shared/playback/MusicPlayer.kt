package com.metrolist.shared.playback

import androidx.compose.runtime.snapshotFlow
import com.metrolist.innertubex.sabr.ExperimentalSabrApi
import com.metrolist.innertubex.sabr.findSabrProtocolException
import com.metrolist.shared.deviceconnect.DcLocalPlaybackState
import com.metrolist.shared.deviceconnect.DeviceConnectControllerClock
import com.metrolist.shared.model.MUSIC_VIDEO_TYPE_LIVE
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isLive
import com.metrolist.shared.playback.PlaybackFailureCategory
import com.metrolist.shared.playback.PlaybackFailureClassifier
import com.metrolist.shared.playback.automix.AUTOMIX_ARM_LEAD_MS
import com.metrolist.shared.playback.automix.AutomixTransition
import com.metrolist.shared.playback.ffmpeg.AudioOutputFormat
import com.metrolist.shared.playback.ffmpeg.AudioPlayer
import com.metrolist.shared.playback.ffmpeg.AudioPlayerFailureSource
import com.metrolist.shared.playback.ffmpeg.AudioRenderer
import com.metrolist.shared.playback.ffmpeg.CapturedPlaybackStream
import com.metrolist.shared.playback.ffmpeg.DirectPlaybackCache
import com.metrolist.shared.playback.ffmpeg.Frame
import com.metrolist.shared.playback.ffmpeg.HttpRangeInputStream
import com.metrolist.shared.playback.ffmpeg.SabrInputStream
import com.metrolist.shared.playback.ffmpeg.audioOutputDeviceReconnects
import com.metrolist.shared.playback.ffmpeg.directMediaHttpClient
import com.metrolist.shared.playback.ffmpeg.isAudioOutputUnavailable
import com.metrolist.shared.playback.sponsorblock.SponsorBlockClient
import com.metrolist.shared.playback.sponsorblock.SponsorBlockSegment
import com.metrolist.shared.playback.sponsorblock.canSkipPodcastSegments
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.youtube.extraction.models.toContentHints
import com.metrolist.shared.youtube.logging.MetrolistInnerTubeLogger
import com.metrolist.shared.youtube.playback.PlaybackErrorMessages
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import com.metrolist.shared.youtube.playback.PlaybackResource
import com.metrolist.shared.youtube.playback.sabrAudioPlaybackChunks
import com.metrolist.shared.youtube.playback.sabrVideoPlaybackChunks
import com.metrolist.shared.youtube.playback.toPlaybackLogDetails
import com.metrolist.shared.youtube.playback.withClientPlaybackNonce
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.util.WeakHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

@OptIn(ExperimentalSabrApi::class)
class MusicPlayer(
    private val playbackCacheCapture: (PlaybackResource) -> DirectPlaybackCache.Capture? = { null },
    private val playbackCompleteStream: (PlaybackResource) -> CapturedPlaybackStream? = { null },
    private val mediaHttpClient: OkHttpClient = directMediaHttpClient,
    private val rendererFactory: (Int, Int, Any?) -> AudioRenderer = ::AudioRenderer,
) {
    private class SampleSnapshot(
        val hasController: Boolean,
        val instanceId: Long,
        val controlGeneration: Long,
        val playbackPlayer: AudioPlayer,
        val currentResource: PlaybackResource?,
        val currentReporter: YouTubePlaybackReporter,
        val preloadPlayer: AudioPlayer?,
        val preloadResource: PlaybackResource?,
        val preloadReporter: YouTubePlaybackReporter?,
        val preloadInstanceId: Long,
        val speed: Float,
        val song: SongItem?,
    )

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val playbackReporters = linkedSetOf<YouTubePlaybackReporter>()
    private var playbackReporter =
        YouTubePlaybackReporter(scope, GlobalYouTubeRepository.instance).also(playbackReporters::add)

    /**
     * Resolves a replacement for a direct stream the media server rejected with HTTP 403 mid-playback.
     * A replacement with the same format and size continues the same download without a gap.
     * Call the completion callback after refreshing player configuration.
     */
    @Volatile
    var directStreamRenewal: (suspend (PlaybackResource, SongItem, PlaybackRecoveryAction, () -> Unit) -> PlaybackResource?)? = null

    // Keep renewed resources for recovery and promotion of prepared players. Guarded by playerLock.
    private val renewedResources = WeakHashMap<AudioPlayer, PlaybackResource>()

    // Replacement players share recovery state with the outgoing player to keep URL refreshes bounded.
    private val recoveryStates = WeakHashMap<AudioPlayer, RecoveryState>()

    // Resolved fallbacks for recovery in stored order, with the resource that held the selected video when each was stored.
    private val pendingRecoveryResources = WeakHashMap<AudioPlayer, ArrayDeque<Pair<PlaybackResource, PlaybackResource?>>>()
    private val activeDirectRenewals = WeakHashMap<AudioPlayer, CompletableDeferred<Unit>>()

    @Volatile
    var isCrossfading = false
        set(value) {
            field = value
            sampleChanges.trySend(Unit)
        }

    private val _playbackStateChanges = MutableStateFlow(0L)
    val playbackStateChanges: StateFlow<Long> = _playbackStateChanges.asStateFlow()

    private val sampleChanges = Channel<Unit>(Channel.CONFLATED)
    private val playerLock = Any()
    private var controlStateGeneration = 0L
    private var seekGeneration = 0L
    private var earlyStreamFailureInstanceId = 0L
    private var progressUiVisible = false
    private var transitionSampling: Triple<Long, Long?, Long?>? = null
    private var crossfadeSampling: Pair<Long, Long?>? = null
    private var sponsorBlockSampling: Pair<String?, List<SponsorBlockSegment>> = null to emptyList()

    fun setProgressUiVisible(visible: Boolean) {
        synchronized(playerLock) {
            if (progressUiVisible == visible) return
            progressUiVisible = visible
            sampleChanges.trySend(Unit)
        }
    }

    fun setTransitionSampling(
        instanceId: Long,
        remainingOutputMs: Long?,
        preparationRemainingMs: Long? = null,
    ) {
        synchronized(playerLock) {
            val next = Triple(instanceId, remainingOutputMs, preparationRemainingMs)
            if (transitionSampling == next) return
            transitionSampling = next
            sampleChanges.trySend(Unit)
        }
    }

    fun setCrossfadeSampling(remainingOutputMs: Long?) {
        synchronized(playerLock) {
            crossfadeSampling = currentPlaybackInstanceId to remainingOutputMs
            sampleChanges.trySend(Unit)
        }
    }

    @Volatile
    private var audioPlayer: AudioPlayer
    private var automixToken: PlaybackPreloadToken? = null
    private var automixGains: Pair<Float, Float>? = null
    private var nextPlayer: AudioPlayer? = null

    // The previous main player while it fades out under the promoted incoming track.
    private class FadingOutPlayer(
        val player: AudioPlayer,
        val songId: String?,
        val reporter: YouTubePlaybackReporter?,
        val instanceId: Long,
        val resource: PlaybackResource?,
        val startPositionMs: Long,
        val fadeDurationMs: Long,
    ) {
        var gain = 1f
        var job: Job? = null

        // Media time played since promotion, which drives the fade's progress.
        var fadeElapsedMs = 0.0

        // Output already consumed at the last sample, so only newly played audio counts as listening.
        private var lastRenderedOutputMs = player.renderedOutputMs()
        private var playedMs = 0L
        private var sampling = true

        /** Audio this tail has played since promotion, read from the output it has consumed so far. */
        @Synchronized
        fun playedMs(): Long {
            if (sampling) {
                val renderedOutputMs = player.renderedOutputMs()
                playedMs += (renderedOutputMs - lastRenderedOutputMs).coerceAtLeast(0L)
                lastRenderedOutputMs = maxOf(lastRenderedOutputMs, renderedOutputMs)
            }
            return playedMs
        }

        /** Takes the final reading before the player closes. */
        @Synchronized
        fun stopSampling() {
            playedMs()
            sampling = false
        }
    }

    private var fadingOut: FadingOutPlayer? = null
        set(value) {
            field = value
            _fadingOutSongId.value = value?.songId
        }
    private val _fadingOutSongId = MutableStateFlow<String?>(null)

    /** The song still fading out under the promoted track, or null when no tail is audible. */
    val fadingOutSongId: StateFlow<String?> = _fadingOutSongId.asStateFlow()

    /**
     * Reads how much audio [songId]'s fading-out player has actually played since promotion, or null when that
     * song is not the current tail. Stalls and skipped silence never advance it, and it is safe to call from any
     * thread, so callers can read it at the exact boundary they need.
     */
    fun fadingOutPlayedSampler(songId: String): (() -> Long)? =
        synchronized(playerLock) { fadingOut?.takeIf { it.songId == songId } }?.let { tail -> tail::playedMs }

    /** Whether the current track stopped because it reached its end rather than a user pause. */
    val currentPlaybackReachedEnd: Boolean
        get() = synchronized(playerLock) { audioPlayer.reachedEnd }

    // Renewal candidates waiting to take over; pause() and resume() stop and pre-start their output under playerLock.
    private val warmingCandidates = mutableSetOf<AudioPlayer>()
    private var primaryVideoId: String? = null
    private var nextVideoId: String? = null
    private var nextPlaybackResource: PlaybackResource? = null
        set(value) {
            if (field == value) return
            field = value
            _playbackStateChanges.update { it + 1L }
        }
    private var nextPlaybackReporter: YouTubePlaybackReporter? = null

    private var activeAudioIsLocal = false
    private var nextExpectedCurrentInstanceId = 0L
    private var nextExpectedCurrentVideoId: String? = null
    private var nextStartsPaused = false

    // Set once the prepared next song is prebuffered and registered with the queue, so it can continue on the current output.
    private var nextContinuous = false
    private var nextGeneration = 0L
    private var recoveryReportingFloor: RecoveryReportingFloor? = null
    private val playbackInstanceCounter = AtomicLong(0L)
    private val queuePlaybackRequestCounter = AtomicLong(0L)
    private val pendingTransitionCounter = AtomicLong(0L)
    private var currentPendingTransitionId = 0L

    @Volatile
    var currentPlaybackInstanceId = 0L
        private set(value) {
            field = value
            _playbackStateChanges.update { it + 1L }
        }

    private var nextPlaybackInstanceId = 0L
    private var currentVolume = 1f
    private var sleepTimerGain = 1f
    private var transitionGain = 1f
    private var nextTransitionGain = 0f

    @Volatile
    private var audioOutputEnabled = true

    private val preferredDeviceState = MutableStateFlow<String?>(null)
    private val preferredDevice get() = preferredDeviceState.value

    var videoFrameListener: ((Any) -> Unit)? = null
        @Suppress("UNCHECKED_CAST")
        set(value) {
            field = value
            val listener = value as? ((Frame) -> Unit)
            audioPlayer.videoFrameListener = listener
            nextPlayer?.videoFrameListener = listener
        }

    var videoEnabled = false
        set(value) {
            field = value
            audioPlayer.videoEnabled = value
            nextPlayer?.videoEnabled = value
        }

    @Volatile
    private var reportedNextPlayerFailure = false

    val nextPlayerFailed: Boolean
        get() = synchronized(playerLock) { reportedNextPlayerFailure || nextPlayer == null || nextPlayer?.hasFailed == true }

    val nextPlaybackDurationMs: Long
        get() = synchronized(playerLock) { nextPlayer?.getDuration() ?: 0L }

    @Volatile private var controllerClock: DeviceConnectControllerClock? = null

    private val _currentSong = MutableStateFlow<SongItem?>(null)
    val currentSong: StateFlow<SongItem?> = _currentSong.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()
    private val _isStalled = MutableStateFlow(false)
    val isStalled: StateFlow<Boolean> = _isStalled.asStateFlow()

    /** Whether the listener hears the song. [isPlaying] stays true while a stalled stream leaves the output empty. */
    val isAudible: Boolean get() = isPlaying.value && !isStalled.value
    val audibleChanges: Flow<Boolean> =
        combine(isPlaying, isStalled) { playing, stalled -> playing && !stalled }.distinctUntilChanged()

    @Volatile
    private var pendingPlaybackIntent: Boolean? = null

    val wantsPlayback: Boolean
        get() = controllerClock?.playback?.playing ?: pendingPlaybackIntent ?: audioPlayer.wantsPlayback

    fun setExternalReportingEnabled(enabled: Boolean) {
        playbackReporter.setReportingEnabled(enabled)
        // A fading-out song was current until promotion, so it stops reporting along with the current one.
        synchronized(playerLock) { fadingOut?.reporter }?.setReportingEnabled(enabled)
    }

    val playbackReady: Boolean
        get() {
            val player = audioPlayer
            return currentPlaybackInstanceId != 0L && player.isPrepared && !player.hasFailed
        }

    private val _volume = MutableStateFlow(1f)
    val volume: StateFlow<Float> = _volume.asStateFlow()

    private val _playbackSpeed = MutableStateFlow(1f)
    private val _playbackPitch = MutableStateFlow(1f)
    val playbackPitch: StateFlow<Float> = _playbackPitch.asStateFlow()
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    private val _currentPosition = MutableStateFlow(0L)
    val currentPosition: StateFlow<Long> = _currentPosition.asStateFlow()

    private val _bufferedPosition = MutableStateFlow(0L)
    val bufferedPosition: StateFlow<Long> = _bufferedPosition.asStateFlow()

    private val _duration = MutableStateFlow(0L)
    val duration: StateFlow<Long> = _duration.asStateFlow()

    private val _onEOF = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val onEOF: SharedFlow<Unit> = _onEOF.asSharedFlow()

    private val _onEOFPlaybackInstance = MutableSharedFlow<Long>(extraBufferCapacity = 1)
    val onEOFPlaybackInstance: SharedFlow<Long> = _onEOFPlaybackInstance.asSharedFlow()

    private val _loadError = MutableStateFlow<String?>(null)
    val loadError: StateFlow<String?> = _loadError.asStateFlow()

    private val _loadFailure = MutableStateFlow<PlaybackFailure?>(null)
    val loadFailure: StateFlow<PlaybackFailure?> = _loadFailure.asStateFlow()

    private val _streamError = MutableSharedFlow<String>()
    val streamError: SharedFlow<String> = _streamError.asSharedFlow()

    private val _streamFailure = MutableSharedFlow<PlaybackFailure>()
    val streamFailure: SharedFlow<PlaybackFailure> = _streamFailure.asSharedFlow()

    private val _currentPlaybackResource = MutableStateFlow<PlaybackResource?>(null)
    val currentPlaybackResource: StateFlow<PlaybackResource?> = _currentPlaybackResource.asStateFlow()

    val recoveryBudget: PlaybackRecoveryBudget?
        get() = synchronized(playerLock) { recoveryStates[audioPlayer]?.budget }

    suspend fun takeRecoveryResource(
        playbackInstanceId: Long,
        shouldContinue: () -> Boolean,
    ): PlaybackResource? {
        while (true) {
            val renewal =
                synchronized(playerLock) {
                    if (currentPlaybackInstanceId != playbackInstanceId || !shouldContinue()) return null
                    activeDirectRenewals[audioPlayer] ?: run {
                        val pending =
                            pendingRecoveryResources[audioPlayer]?.let { queue ->
                                queue.removeFirstOrNull().also { if (queue.isEmpty()) pendingRecoveryResources.remove(audioPlayer) }
                            }
                        if (pending != null) return pending.first.withVideoSelectedSince(pending.second)
                        val renewed = renewedResources.remove(audioPlayer)
                        if (renewed == null) return null
                        // Video attached after renewal must not replace the audio the decoder still reads.
                        return _currentPlaybackResource.value
                            ?.takeIf {
                                it.hasVideo && it.videoId == renewed.videoId &&
                                    (it.musicVideoId ?: it.videoId) == (renewed.musicVideoId ?: renewed.videoId)
                            }?.let { renewed.withVideoFrom(it) }
                            ?: renewed
                    }
                }
            awaitDirectRenewal(renewal) { currentPlaybackInstanceId == playbackInstanceId && shouldContinue() }
        }
    }

    private suspend fun awaitDirectRenewal(
        renewal: CompletableDeferred<Unit>,
        shouldContinue: () -> Boolean,
    ) {
        coroutineScope {
            val obsolete = async { playbackStateChanges.first { !shouldContinue() } }
            try {
                select<Unit> {
                    renewal.onAwait {}
                    obsolete.onAwait {}
                }
            } finally {
                obsolete.cancel()
            }
        }
    }

    fun resetRecoveryBudget(
        playbackInstanceId: Long,
        nowMs: Long,
    ) {
        synchronized(playerLock) {
            if (currentPlaybackInstanceId != playbackInstanceId) return
            val state = recoveryStates.getOrPut(audioPlayer) { RecoveryState() }
            val reset = PlaybackRecoveryBudget.starting(nowMs)
            state.budget =
                state.budget?.let {
                    reset.copy(urlRefreshesRemaining = it.urlRefreshesRemaining, playerConfigReloaded = it.playerConfigReloaded)
                } ?: reset
        }
    }

    fun decideRecovery(
        playbackInstanceId: Long,
        category: PlaybackFailureCategory,
        nowMs: Long,
        resource: PlaybackResource?,
        positionMs: Long,
        duringRecovery: Boolean,
    ): PlaybackRecoveryDecision? =
        synchronized(playerLock) {
            if (currentPlaybackInstanceId != playbackInstanceId) return@synchronized null
            recoveryStates.getOrPut(audioPlayer) { RecoveryState() }.decide(category, nowMs, resource, positionMs, duringRecovery)
        }

    fun consumeRecoveryRequest(playbackInstanceId: Long): PlaybackRecoveryBudget? =
        synchronized(playerLock) {
            if (currentPlaybackInstanceId != playbackInstanceId) return@synchronized null
            val state = recoveryStates[audioPlayer] ?: return@synchronized null
            state.budget
                ?.takeIf { it.requestsRemaining > 0 }
                ?.consumeRequest()
                ?.also { state.budget = it }
        }

    /** Lets a stalled stream that plays again carry on without a replacement. */
    fun keepResumedStream(playbackInstanceId: Long): Boolean {
        val resource =
            synchronized(playerLock) {
                if (currentPlaybackInstanceId != playbackInstanceId || activeDirectRenewals[audioPlayer] != null ||
                    !audioPlayer.clearPlaybackStall()
                ) {
                    return false
                }
                _currentPlaybackResource.value
            }
        PlaybackEventLog.info(
            PlaybackEventKind.RECOVERY,
            "The stalled stream plays again; dropping its replacement.",
            videoId = resource?.videoId,
            clientName = resource?.clientName,
            profileId = resource?.profileId,
        )
        return true
    }

    /**
     * Stops current and later recovery candidates of [playbackInstanceId] admitting renewals until
     * [reopenRecoveryRenewalAdmission] or a candidate commit. Returns whether an admitted renewal is still running.
     */
    fun closeRecoveryRenewalAdmission(playbackInstanceId: Long): Boolean =
        synchronized(playerLock) {
            if (currentPlaybackInstanceId != playbackInstanceId) return@synchronized false
            val state = recoveryStates[audioPlayer] ?: return@synchronized false
            state.candidateAdmissionClosed = true
            state.admittedRenewals > 0
        }

    fun reopenRecoveryRenewalAdmission(playbackInstanceId: Long) {
        synchronized(playerLock) {
            if (currentPlaybackInstanceId == playbackInstanceId) recoveryStates[audioPlayer]?.candidateAdmissionClosed = false
        }
    }

    private val _queuePlaybackRequests =
        MutableSharedFlow<QueuePlaybackRequest>(
            replay = 1,
            extraBufferCapacity = 1,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    val queuePlaybackRequests: SharedFlow<QueuePlaybackRequest> = _queuePlaybackRequests.asSharedFlow()
    val latestQueuePlaybackRequestId: Long
        get() = queuePlaybackRequestCounter.get()

    private val queue = MusicQueue()
    val songQueue: StateFlow<List<SongItem>> = queue.songs
    val currentMediaItemIndex: StateFlow<Int> = queue.currentIndex

    init {
        audioPlayer = createAudioPlayer()
        val settings = Settings.shared
        scope.launch {
            snapshotFlow { settings.audioNormalization to settings.loudnessLevel }
                .collectLatest { synchronized(playerLock) { applyPlaybackGains() } }
        }

        scope.launch {
            preferredDeviceState.collectLatest { device ->
                if (device == null) return@collectLatest
                audioOutputDeviceReconnects(device).collect {
                    finishFadingOut()
                    synchronized(playerLock) {
                        audioPlayer.reopenOutput()
                        nextPlayer?.reopenOutput()
                        warmingCandidates.forEach(AudioPlayer::reopenOutput)
                    }
                }
            }
        }

        scope.launch {
            combine(currentSong, snapshotFlow { settings.sponsorBlockEnabled }) { song, enabled -> song to enabled }
                .collectLatest { (song, enabled) ->
                    val segments =
                        if (canSkipPodcastSegments(song, enabled)) {
                            SponsorBlockClient.shared.segments(song, enabled)
                        } else {
                            emptyList()
                        }
                    synchronized(playerLock) {
                        sponsorBlockSampling = song?.id to segments
                        sampleChanges.trySend(Unit)
                    }
                }
        }
        scope.launch {
            var lastPlaying = false
            var healthyPlaybackInstanceId = 0L
            val progressWatchdog = PlaybackProgressWatchdog()
            var stateChanged = true
            while (isActive) {
                currentSong.first { it != null }
                sampleChanges.tryReceive()
                val (expectedSampleInstanceId, needsSampling, alreadyPlaying) =
                    synchronized(playerLock) {
                        Triple(
                            currentPlaybackInstanceId,
                            audioPlayer.needsProgressSampling || nextPlayer?.needsProgressSampling == true,
                            audioPlayer.isPlaying(),
                        )
                    }
                if (stateChanged && needsSampling && !alreadyPlaying) {
                    delay(50.milliseconds)
                }
                var healthyPlayback: Pair<PlaybackResource, SongItem>? = null
                var stalledPlayer: Pair<AudioPlayer, PlaybackStallAction>? = null
                var stalledPlaybackInstanceId = 0L
                var sampledSong: SongItem? = null
                var sampledInstanceId = 0L
                var bufferedPosition = 0L
                var stalled = false
                val sampleSnapshot =
                    synchronized(playerLock) {
                        if (currentPlaybackInstanceId != expectedSampleInstanceId) {
                            stateChanged = true
                            return@synchronized null
                        }
                        sampledSong = _currentSong.value
                        sampledInstanceId = currentPlaybackInstanceId
                        SampleSnapshot(
                            hasController = controllerClock != null,
                            instanceId = currentPlaybackInstanceId,
                            controlGeneration = controlStateGeneration,
                            playbackPlayer = audioPlayer,
                            currentResource = currentPlaybackResource.value,
                            currentReporter = playbackReporter,
                            preloadPlayer = nextPlayer,
                            preloadResource = nextPlaybackResource,
                            preloadReporter = nextPlaybackReporter,
                            preloadInstanceId = nextPlaybackInstanceId,
                            speed = _playbackSpeed.value,
                            song = sampledSong,
                        )
                    } ?: continue
                var staleSample = false
                if (
                    sampleSnapshot.preloadPlayer != null &&
                    sampleSnapshot.preloadResource != null &&
                    sampleSnapshot.preloadReporter != null &&
                    sampleSnapshot.preloadInstanceId > 0L
                ) {
                    val preloadPos = sampleSnapshot.preloadPlayer.getCurrentPosition()
                    val preloadRendering = sampleSnapshot.preloadPlayer.isPlaying()
                    val preloadWants = sampleSnapshot.preloadPlayer.wantsPlayback
                    synchronized(playerLock) {
                        if (sampleSnapshot.controlGeneration != controlStateGeneration) {
                            staleSample = true
                        } else if (
                            nextPlayer === sampleSnapshot.preloadPlayer &&
                            nextPlaybackInstanceId == sampleSnapshot.preloadInstanceId &&
                            nextPlaybackReporter === sampleSnapshot.preloadReporter
                        ) {
                            sampleSnapshot.preloadReporter.onPlaybackSample(
                                playbackInstanceId = sampleSnapshot.preloadInstanceId,
                                resource = sampleSnapshot.preloadResource,
                                positionMs = preloadPos,
                                isRendering = preloadRendering,
                                wantsPlayback = preloadWants,
                                playbackSpeed = sampleSnapshot.speed,
                            )
                        }
                    }
                }
                val (playing, position, duration) =
                    if (sampleSnapshot.hasController) {
                        Triple(_isPlaying.value, _currentPosition.value, _duration.value)
                    } else if (sampleSnapshot.instanceId == 0L) {
                        Triple(false, _currentPosition.value, _duration.value)
                    } else {
                        val playbackPlayer = sampleSnapshot.playbackPlayer
                        val playing = playbackPlayer.isPlaying()
                        val position = playbackPlayer.getCurrentPosition()
                        val duration = playbackPlayer.getDuration()
                        bufferedPosition = playbackPlayer.getBufferedPositionMs()
                        synchronized(playerLock) {
                            if (sampleSnapshot.controlGeneration != controlStateGeneration) {
                                staleSample = true
                            } else if (currentPlaybackInstanceId == sampleSnapshot.instanceId && audioPlayer === playbackPlayer) {
                                if (playing && position >= 30_000L && healthyPlaybackInstanceId != currentPlaybackInstanceId) {
                                    val resource = currentPlaybackResource.value
                                    val song = _currentSong.value
                                    if (resource != null && song != null && resource.videoId == song.id) {
                                        healthyPlaybackInstanceId = currentPlaybackInstanceId
                                        healthyPlayback = resource to song
                                    }
                                }
                                reportingPositionForSample(currentPlaybackInstanceId, position)?.let { reportingPosition ->
                                    if (playbackReporter === sampleSnapshot.currentReporter) {
                                        sampleSnapshot.currentReporter.onPlaybackSample(
                                            playbackInstanceId = sampleSnapshot.instanceId,
                                            resource = currentPlaybackResource.value,
                                            positionMs = reportingPosition,
                                            isRendering = playing,
                                            wantsPlayback = playbackPlayer.wantsPlayback,
                                            playbackSpeed = _playbackSpeed.value,
                                        )
                                    }
                                }
                                val nowMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime())
                                progressWatchdog
                                    .observe(
                                        playbackInstanceId = currentPlaybackInstanceId,
                                        positionMs = position,
                                        durationMs = duration,
                                        expectProgress = playbackPlayer.waitsForStream,
                                        nowMs = nowMs,
                                        deferTimeout = activeDirectRenewals[playbackPlayer] != null,
                                    )?.let {
                                        stalledPlayer = playbackPlayer to it
                                        stalledPlaybackInstanceId = currentPlaybackInstanceId
                                    }
                                stalled = progressWatchdog.stalledForMs(nowMs) >= STALL_INDICATOR_MS
                            }
                        }
                        Triple(playing, position, duration)
                    }
                if (staleSample) {
                    sampleChanges.trySend(Unit)
                    stateChanged = true
                    continue
                }
                healthyPlayback?.let { (resource, song) ->
                    scope.launch(Dispatchers.IO) {
                        GlobalYouTubeRepository.streamResolver?.reportPlaybackSuccess(
                            resource.profileId,
                            song.toContentHints().copy(wantVideo = resource.hasVideo),
                        )
                    }
                }
                stalledPlayer?.let { (playbackPlayer, action) ->
                    synchronized(playerLock) {
                        if (
                            sampleSnapshot.controlGeneration != controlStateGeneration ||
                            audioPlayer !== playbackPlayer ||
                            currentPlaybackInstanceId != stalledPlaybackInstanceId ||
                            (action == PlaybackStallAction.RECOVER && activeDirectRenewals[playbackPlayer] != null)
                        ) {
                            progressWatchdog.rearm(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()))
                            if (sampleSnapshot.controlGeneration != controlStateGeneration) {
                                staleSample = true
                            }
                            return@synchronized
                        }
                        val resource = currentPlaybackResource.value
                        PlaybackEventLog.warn(
                            PlaybackEventKind.PLAYER,
                            if (action == PlaybackStallAction.FINISH) {
                                "The end of the song did not arrive; finishing it."
                            } else {
                                "Playback position stopped advancing; requesting bounded recovery."
                            },
                            videoId = resource?.videoId ?: _currentSong.value?.id,
                            clientName = resource?.clientName,
                            profileId = resource?.profileId,
                            details = mapOf("playbackInstanceId" to stalledPlaybackInstanceId.toString()),
                        )
                        when (action) {
                            PlaybackStallAction.RECOVER -> {
                                playbackPlayer.reportPlaybackStall(PlaybackProgressTimeoutException())
                            }

                            PlaybackStallAction.FINISH -> {
                                if (!playbackPlayer.finishStalledPlayback()) {
                                    progressWatchdog.rearm(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()))
                                }
                            }
                        }
                    }
                }
                requestBufferedStreamRecovery()?.let { _streamFailure.emit(it) }
                if (playing != lastPlaying) {
                    lastPlaying = playing
                    val resource = currentPlaybackResource.value
                    PlaybackEventLog.info(
                        PlaybackEventKind.PLAYER,
                        if (playing) "Audio is actually playing." else "Audio is not rendering (paused or stalled).",
                        videoId = resource?.videoId ?: _currentSong.value?.id,
                        clientName = resource?.clientName,
                        profileId = resource?.profileId,
                    )
                }
                synchronized(playerLock) {
                    if (sampledInstanceId == currentPlaybackInstanceId && controllerClock == null) {
                        if (sampleSnapshot.controlGeneration == controlStateGeneration) {
                            _isPlaying.value = playing
                            _isStalled.value = stalled
                            _currentPosition.value = position
                            _bufferedPosition.value = boundedBufferedPosition(position, bufferedPosition, duration)
                            _duration.value = duration
                        } else {
                            staleSample = true
                        }
                    }
                }
                if (staleSample) {
                    sampleChanges.trySend(Unit)
                }
                synchronized(playerLock) {
                    if (duration > 0L && sampledInstanceId == currentPlaybackInstanceId) {
                        queue.updateCurrentDuration((duration + 999L) / 1000L, sampledSong)?.let { updatedSong ->
                            if (_currentSong.value?.id == updatedSong.id) _currentSong.value = updatedSong
                        }
                    }
                }
                val waitMs =
                    synchronized(playerLock) {
                        if (!audioPlayer.needsProgressSampling && nextPlayer?.needsProgressSampling != true) {
                            null
                        } else {
                            desktopPlaybackSampleDelayMs(
                                visible = progressUiVisible,
                                crossfading = isCrossfading,
                                starting = !playing,
                                positionMs = position,
                                durationMs = duration,
                                speed = _playbackSpeed.value,
                                transitionRemainingMs =
                                    listOfNotNull(
                                        transitionSampling?.takeIf { it.first == sampledInstanceId }?.second,
                                        crossfadeSampling?.takeIf { it.first == sampledInstanceId }?.second,
                                    ).maxOrNull(),
                                preparationRemainingMs = transitionSampling?.takeIf { it.first == sampledInstanceId }?.third,
                                segment =
                                    sponsorBlockSampling.takeIf { it.first == sampledSong?.id }?.second?.firstOrNull {
                                        it.endMs > position && (duration <= 0L || it.endMs <= duration)
                                    },
                            )
                        }
                    }
                stateChanged = sampleChanges.awaitPlaybackSample(waitMs)
            }
        }
    }

    fun play(
        song: SongItem,
        url: String,
    ) {
        play(song, url, expectedPendingTransitionId = null)
    }

    fun playPending(
        song: SongItem,
        url: String,
        pendingTransitionId: Long,
        startPaused: Boolean = false,
        shouldCommit: () -> Boolean = { true },
    ): Boolean = play(song, url, expectedPendingTransitionId = pendingTransitionId, startPaused, shouldCommit)

    private fun play(
        song: SongItem,
        url: String,
        expectedPendingTransitionId: Long?,
        startPaused: Boolean = false,
        shouldCommit: () -> Boolean = { true },
    ): Boolean {
        if (!shouldCommit()) return false
        finishFadingOut()
        cancelNext()
        val (playbackPlayer, playbackInstanceId) =
            replacePrimaryPlayer(song.id, resource = null, expectedPendingTransitionId, startPaused) ?: return false
        _loadError.value = null
        _loadFailure.value = null
        _currentSong.value = song
        val prepared = playbackPlayer.prepareFile(url, startPaused = true)
        return finishPreparingPlayback(playbackPlayer, playbackInstanceId, song.id, prepared, startPaused, shouldCommit)
    }

    fun play(
        song: SongItem,
        resource: PlaybackResource,
        startPaused: Boolean = false,
    ) {
        play(song, resource, expectedPendingTransitionId = null, startPaused = startPaused)
    }

    fun playPending(
        song: SongItem,
        resource: PlaybackResource,
        pendingTransitionId: Long,
        startPaused: Boolean = false,
        shouldCommit: () -> Boolean = { true },
    ): Boolean = play(song, resource, expectedPendingTransitionId = pendingTransitionId, startPaused, shouldCommit)

    private fun play(
        song: SongItem,
        resource: PlaybackResource,
        expectedPendingTransitionId: Long?,
        startPaused: Boolean = false,
        shouldCommit: () -> Boolean = { true },
    ): Boolean {
        if (!shouldCommit()) return false
        finishFadingOut()
        cancelNext()
        val (playbackPlayer, playbackInstanceId) =
            replacePrimaryPlayer(resource.videoId, resource, expectedPendingTransitionId, startPaused) ?: return false
        _loadError.value = null
        _loadFailure.value = null
        _currentPosition.value = 0L
        _bufferedPosition.value = 0L
        _duration.value = 0L
        val effectiveSong =
            if (resource.isLive && !song.isLive) {
                song.copy(musicVideoType = MUSIC_VIDEO_TYPE_LIVE)
            } else {
                song
            }
        _currentSong.value = effectiveSong
        PlaybackEventLog.info(
            PlaybackEventKind.PLAYER,
            "Preparing ${if (resource.isSabr) "SABR" else "direct"} playback via ${resource.clientName}/${resource.profileId}.",
            videoId = resource.videoId,
            clientName = resource.clientName,
            profileId = resource.profileId,
            details = song.toPlaybackLogDetails() + resource.toPlaybackLogDetails(),
        )
        val prepared = playbackPlayer.prepareResource(resource, startPaused = true, song = song)
        return finishPreparingPlayback(playbackPlayer, playbackInstanceId, resource.videoId, prepared, startPaused, shouldCommit)
    }

    private fun finishPreparingPlayback(
        playbackPlayer: AudioPlayer,
        playbackInstanceId: Long,
        videoId: String,
        prepared: Boolean,
        startPaused: Boolean,
        shouldCommit: () -> Boolean,
    ): Boolean {
        val accepted =
            synchronized(playerLock) {
                val canCommit = shouldCommit()
                if (audioPlayer !== playbackPlayer || currentPlaybackInstanceId != playbackInstanceId) {
                    false
                } else if (!canCommit) {
                    primaryVideoId = null
                    currentPlaybackInstanceId = 0L
                    recoveryReportingFloor = null
                    _currentPlaybackResource.value = null
                    false
                } else if (!prepared) {
                    reportPrepareFailure(videoId, playbackInstanceId, playbackPlayer.prepareFailure, resumePlayback = !startPaused)
                    false
                } else {
                    if (pendingPlaybackIntent == true) playbackPlayer.resume()
                    pendingPlaybackIntent = null
                    true
                }
            }
        if (!accepted) playbackPlayer.close()
        return accepted
    }

    fun shouldDeferSabrCache(
        videoId: String,
        completedInstanceId: Long,
    ): Boolean =
        synchronized(playerLock) {
            shouldDeferSabrCache(
                songId = videoId,
                current = _currentPlaybackResource.value,
                currentInstanceId = currentPlaybackInstanceId,
                completedInstanceId = completedInstanceId,
                preloaded = nextPlaybackResource?.let { it.isSabr && (it.videoId == videoId || it.musicVideoId == videoId) } == true,
            )
        }

    suspend fun playRecovered(
        song: SongItem,
        resource: PlaybackResource,
        positionMs: Long,
        resumePlayback: Boolean,
        handoffPosition: ((Long) -> Long)? = null,
        shouldCommit: () -> Boolean = { true },
        onPrepareFailure: (Throwable?) -> Unit = {},
        recoveryPlaybackInstanceId: Long? = null,
        replaceCurrentQueueItem: Boolean = false,
        warmReplacement: Boolean = false,
        retainFallback: Boolean = false,
        onOutgoingResource: (PlaybackResource) -> Unit = {},
    ): Boolean {
        val recoveryState =
            synchronized(playerLock) {
                if (recoveryPlaybackInstanceId == null) {
                    RecoveryState()
                } else {
                    if (currentPlaybackInstanceId != recoveryPlaybackInstanceId || primaryVideoId != resource.videoId) return false
                    recoveryStates.getOrPut(audioPlayer) { RecoveryState() }
                }
            }
        var nextResource = resource
        // Fallbacks of failed candidates, each with the resource that held the selected video when it was taken.
        val fallbacks = ArrayDeque<Pair<PlaybackResource, PlaybackResource?>>()
        try {
            while (shouldCommit()) {
                currentCoroutineContext().ensureActive()
                val recovered =
                    prepareRecoveryCandidate(
                        song = song,
                        resource = nextResource,
                        positionMs = positionMs,
                        resumePlayback = resumePlayback,
                        handoffPosition = handoffPosition,
                        shouldCommit = shouldCommit,
                        onPrepareFailure = onPrepareFailure,
                        recoveryPlaybackInstanceId = recoveryPlaybackInstanceId,
                        recoveryState = recoveryState,
                        replaceCurrentQueueItem = replaceCurrentQueueItem,
                        warmReplacement = warmReplacement,
                        onResolvedFallback = { fallbacks.addAll(it) },
                        retainFallback = retainFallback,
                        onOutgoingResource = onOutgoingResource,
                    )
                if (recovered || retainFallback) return recovered
                nextResource =
                    synchronized(playerLock) {
                        val (fallback, selected) = fallbacks.removeFirstOrNull() ?: return false
                        if (recoveryPlaybackInstanceId == null) fallback else fallback.withVideoSelectedSince(selected)
                    }
            }
            return false
        } finally {
            // Fallbacks this call did not reach stay available to the next recovery attempt.
            if (recoveryPlaybackInstanceId != null && fallbacks.isNotEmpty()) {
                synchronized(playerLock) {
                    fallbacks.forEach { (fallback, selected) ->
                        retainRecoveryFallback(fallback.withVideoSelectedSince(selected), recoveryPlaybackInstanceId, recoveryState)
                    }
                }
            }
        }
    }

    // Caller holds playerLock. Queues a resolved fallback for the next recovery attempt on the failed player.
    private fun retainRecoveryFallback(
        fallback: PlaybackResource,
        recoveryPlaybackInstanceId: Long,
        recoveryState: RecoveryState,
    ) {
        val active = _currentPlaybackResource.value ?: return
        if (
            currentPlaybackInstanceId == recoveryPlaybackInstanceId &&
            primaryVideoId == fallback.videoId &&
            recoveryStates[audioPlayer] === recoveryState &&
            (active.musicVideoId ?: active.videoId) == (fallback.musicVideoId ?: fallback.videoId)
        ) {
            pendingRecoveryResources.getOrPut(audioPlayer) { ArrayDeque() }.addLast(fallback to active)
        }
    }

    private suspend fun prepareRecoveryCandidate(
        song: SongItem,
        resource: PlaybackResource,
        positionMs: Long,
        resumePlayback: Boolean,
        handoffPosition: ((Long) -> Long)?,
        shouldCommit: () -> Boolean,
        onPrepareFailure: (Throwable?) -> Unit,
        recoveryPlaybackInstanceId: Long?,
        recoveryState: RecoveryState,
        replaceCurrentQueueItem: Boolean,
        warmReplacement: Boolean,
        onResolvedFallback: (List<Pair<PlaybackResource, PlaybackResource?>>) -> Unit,
        retainFallback: Boolean,
        onOutgoingResource: (PlaybackResource) -> Unit,
    ): Boolean {
        var selectedVideo: PlaybackResource? = null
        val preparedResource =
            synchronized(playerLock) {
                if (recoveryPlaybackInstanceId == null) {
                    resource
                } else {
                    if (
                        currentPlaybackInstanceId != recoveryPlaybackInstanceId ||
                        primaryVideoId != resource.videoId
                    ) {
                        return false
                    }
                    selectedVideo = currentPlaybackResource.value
                    currentPlaybackResource.value
                        ?.playbackTracking
                        ?.clientPlaybackNonce
                        ?.let(resource::withClientPlaybackNonce)
                        ?: resource
                }
            }
        val candidate =
            createAudioPlayer().also {
                it.setVolume(0f)
                it.setNormalizationGain(preparedResource.normalizationGain())
                it.videoEnabled = videoEnabled
                it.videoFrameListener = audioPlayer.videoFrameListener
            }
        var committed = false
        var interruptedSource: AudioPlayer? = null
        var sourcePausedForHandoff = false

        // Caller holds playerLock. Takes every resolved fallback in stored order. Recovery fallbacks take video
        // selected after this candidate started preparing, not after their renewal resolved.
        fun takeFallbacks(): List<PlaybackResource> {
            val pending = pendingRecoveryResources.remove(candidate)
            val renewed = renewedResources.remove(candidate)
            val fallbacks = pending?.map { it.first }.orEmpty() + listOfNotNull(renewed)
            if (recoveryPlaybackInstanceId == null) return fallbacks
            return fallbacks.map { it.withVideoSelectedSince(selectedVideo) }
        }

        // Caller holds playerLock.
        fun retainOnFailedPlayer(fallbacks: List<PlaybackResource>) {
            if (recoveryPlaybackInstanceId == null) return
            fallbacks.forEach { retainRecoveryFallback(it, recoveryPlaybackInstanceId, recoveryState) }
        }

        fun resumeInterruptedSource() {
            if (!sourcePausedForHandoff) return
            sourcePausedForHandoff = false
            val source = interruptedSource ?: return
            synchronized(playerLock) {
                if (audioPlayer === source && source.wantsPlayback) source.resume()
            }
        }

        suspend fun reportPreparationFailure(error: Throwable?) {
            resumeInterruptedSource()
            val renewal =
                synchronized(playerLock) {
                    // Stop new renewals while an in-flight renewal hands off its fallback.
                    recoveryStates.remove(candidate)
                    activeDirectRenewals[candidate]
                }
            if (renewal != null && shouldCommit()) {
                // Await admitted work with its resolver timeout and this attempt's cancellation.
                awaitDirectRenewal(renewal, shouldCommit)
            }
            val fallbacks =
                synchronized(playerLock) {
                    if (activeDirectRenewals[candidate] === renewal) activeDirectRenewals.remove(candidate)
                    val fallbacks = takeFallbacks()
                    if (retainFallback) {
                        retainOnFailedPlayer(fallbacks)
                        emptyList()
                    } else {
                        fallbacks.map { it to _currentPlaybackResource.value }
                    }
                }
            if (fallbacks.isNotEmpty()) onResolvedFallback(fallbacks)
            onPrepareFailure(error)
        }
        try {
            PlaybackEventLog.info(
                PlaybackEventKind.PLAYER,
                "Preparing ${if (preparedResource.isSabr) "SABR" else "direct"} playback candidate via " +
                    "${preparedResource.clientName}/${preparedResource.profileId}.",
                videoId = preparedResource.videoId,
                clientName = preparedResource.clientName,
                profileId = preparedResource.profileId,
                details = song.toPlaybackLogDetails() + preparedResource.toPlaybackLogDetails(),
            )
            if (!candidate.prepareResource(preparedResource, startPaused = true, song = song, recoveryState = recoveryState)) {
                reportPreparationFailure(candidate.prepareFailure)
                PlaybackEventLog.debug(
                    PlaybackEventKind.PLAYER,
                    "Playback candidate preparation did not complete.",
                    videoId = preparedResource.videoId,
                    clientName = preparedResource.clientName,
                    profileId = preparedResource.profileId,
                    error = candidate.prepareFailure,
                )
                return false
            }
            currentCoroutineContext().ensureActive()
            var alignedSeekGeneration: Long? = null
            var targetPositionMs =
                if (handoffPosition == null) {
                    positionMs
                } else {
                    val position =
                        synchronized(playerLock) {
                            if (
                                recoveryPlaybackInstanceId == null ||
                                currentPlaybackInstanceId != recoveryPlaybackInstanceId ||
                                primaryVideoId != preparedResource.videoId
                            ) {
                                null
                            } else {
                                audioPlayer.let { source ->
                                    interruptedSource = source
                                    if (!warmReplacement) {
                                        alignedSeekGeneration = seekGeneration
                                        if (source.wantsPlayback) {
                                            source.pauseForHandoff()
                                            sourcePausedForHandoff = true
                                        }
                                    }
                                    handoffPosition(source.getCurrentPosition())
                                }
                            }
                        }
                    if (position == null) {
                        return false
                    }
                    position
                }.coerceAtLeast(0L)
            val warmingReplacement = warmReplacement && interruptedSource != null

            suspend fun preparePausedHandoff(source: AudioPlayer): Boolean {
                if (!shouldCommit()) return false
                synchronized(playerLock) {
                    if (audioPlayer === source && source.wantsPlayback) {
                        source.pauseForHandoff()
                        sourcePausedForHandoff = true
                    }
                    alignedSeekGeneration = seekGeneration
                    targetPositionMs =
                        (handoffPosition?.invoke(source.getCurrentPosition()) ?: source.getCurrentPosition()).coerceAtLeast(0L)
                }
                val finished = AtomicBoolean(false)
                val ready =
                    coroutineScope {
                        val prepareJob =
                            async(Dispatchers.IO) {
                                val ok =
                                    candidate.seekToAwait(targetPositionMs, PAUSED_HANDOFF_TIMEOUT_MS) &&
                                        candidate.prebuffer()
                                finished.compareAndSet(false, true) && ok
                            }
                        val timeoutWatcher =
                            launch(start = CoroutineStart.UNDISPATCHED) {
                                try {
                                    delay(PAUSED_HANDOFF_TIMEOUT_MS)
                                    if (finished.compareAndSet(false, true)) candidate.close()
                                } catch (cancelled: CancellationException) {
                                    if (finished.compareAndSet(false, true)) candidate.close()
                                    throw cancelled
                                }
                            }
                        try {
                            prepareJob.await()
                        } finally {
                            if (finished.compareAndSet(false, true)) candidate.close()
                            timeoutWatcher.cancel()
                        }
                    }
                if (!ready) {
                    reportPreparationFailure(
                        candidate.prepareFailure ?: IllegalStateException("Audio handoff did not become ready"),
                    )
                    return false
                }
                return true
            }

            if (warmingReplacement) {
                val source = interruptedSource
                var leadMs = WARM_REPLACEMENT_INITIAL_LEAD_MS
                var candidateSeekSucceeded = false
                val alignment =
                    withTimeoutOrNull(RECOVERY_SEEK_TIMEOUT_MS) {
                        var stalled = false
                        var alignmentAttempts = 0

                        fun advancing() = source.wantsPlayback && !stalled
                        while (shouldCommit() && alignmentAttempts < MAX_WARM_ALIGNMENT_ATTEMPTS) {
                            alignmentAttempts++
                            val playing = advancing()
                            val positionMs = source.getCurrentPosition()
                            val durationMs = source.getDuration()
                            val remainingMs = if (durationMs > 0L) (durationMs - positionMs).coerceAtLeast(0L) else Long.MAX_VALUE
                            targetPositionMs = positionMs + if (playing && remainingMs >= leadMs) leadMs else 0L
                            val attemptStart = TimeSource.Monotonic.markNow()
                            if (!candidate.seekToAwait(targetPositionMs, RECOVERY_SEEK_TIMEOUT_MS) || !candidate.prebuffer()) {
                                return@withTimeoutOrNull WarmAlignmentResult.FAILED
                            }
                            candidateSeekSucceeded = true
                            val prepareElapsedMs = attemptStart.elapsedNow().inWholeMilliseconds
                            synchronized(playerLock) {
                                warmingCandidates += candidate
                                candidate.setOutputWarm(advancing())
                            }
                            var lastPositionMs = source.getCurrentPosition()
                            var lastProgress = TimeSource.Monotonic.markNow()
                            while (shouldCommit() && playing == advancing() && lastPositionMs < targetPositionMs - 20L) {
                                delay(10L)
                                val currentPositionMs = source.getCurrentPosition()
                                if (currentPositionMs != lastPositionMs) {
                                    lastPositionMs = currentPositionMs
                                    lastProgress = TimeSource.Monotonic.markNow()
                                } else if (lastProgress.elapsedNow() >= WARM_REPLACEMENT_STALL) {
                                    stalled = true
                                }
                            }
                            if (!shouldCommit()) return@withTimeoutOrNull WarmAlignmentResult.CANCELLED
                            val alignedNow =
                                synchronized(playerLock) {
                                    if (playing == advancing() && abs(source.getCurrentPosition() - targetPositionMs) <= 100L) {
                                        alignedSeekGeneration = seekGeneration
                                        true
                                    } else {
                                        false
                                    }
                                }
                            if (alignedNow) {
                                return@withTimeoutOrNull WarmAlignmentResult.ALIGNED
                            }
                            // Adapt the lead so a slower seek/prebuffer can still converge ahead of the moving source.
                            leadMs = (prepareElapsedMs + 500L).coerceIn(WARM_REPLACEMENT_INITIAL_LEAD_MS, WARM_REPLACEMENT_MAX_LEAD_MS)
                        }
                        if (!shouldCommit()) WarmAlignmentResult.CANCELLED else WarmAlignmentResult.NEEDS_HANDOFF_PAUSE
                    }
                val resolvedAlignment =
                    if (alignment == null && candidateSeekSucceeded && candidate.prepareFailure == null && shouldCommit()) {
                        WarmAlignmentResult.NEEDS_HANDOFF_PAUSE
                    } else {
                        alignment
                    }
                when (resolvedAlignment) {
                    WarmAlignmentResult.ALIGNED -> {}

                    WarmAlignmentResult.CANCELLED -> {
                        return false
                    }

                    WarmAlignmentResult.FAILED, null -> {
                        reportPreparationFailure(candidate.prepareFailure ?: IllegalStateException("Audio seek did not become ready"))
                        return false
                    }

                    WarmAlignmentResult.NEEDS_HANDOFF_PAUSE -> {
                        if (!preparePausedHandoff(source)) return false
                    }
                }
            } else if (targetPositionMs > 0L && !candidate.seekToAwait(targetPositionMs, RECOVERY_SEEK_TIMEOUT_MS)) {
                reportPreparationFailure(candidate.prepareFailure ?: IllegalStateException("Audio seek did not become ready"))
                return false
            }
            if (!warmingReplacement && !candidate.prebuffer()) {
                reportPreparationFailure(candidate.prepareFailure ?: IllegalStateException("Audio prebuffer did not become ready"))
                return false
            }
            if (!shouldCommit()) {
                return false
            }
            currentCoroutineContext().ensureActive()
            cancelNext()
            var committedInstanceId = 0L
            var resumeCommittedPlayback = resumePlayback
            var stoppedPlayback: Pair<Long, Long>? = null
            var previous: AudioPlayer? = null
            for (commitAttempt in 0..1) {
                var seekRaced = false
                previous =
                    synchronized(playerLock) {
                        if (!shouldCommit()) return@synchronized null
                        if (
                            recoveryPlaybackInstanceId != null &&
                            (
                                currentPlaybackInstanceId != recoveryPlaybackInstanceId ||
                                    primaryVideoId != preparedResource.videoId
                            )
                        ) {
                            return@synchronized null
                        }
                        if (
                            alignedSeekGeneration != null &&
                            (
                                seekGeneration != alignedSeekGeneration ||
                                    (
                                        interruptedSource === audioPlayer &&
                                            abs(
                                                (
                                                    handoffPosition?.invoke(audioPlayer.getCurrentPosition())
                                                        ?: audioPlayer.getCurrentPosition()
                                                ).coerceAtLeast(0L) - targetPositionMs,
                                            ) > 100L
                                    )
                            )
                        ) {
                            seekRaced = true
                            return@synchronized null
                        }
                        val old = audioPlayer
                        // A completed player no longer requests playback, so a pending intent (including pause or resume
                        // during recovery) decides whether the replacement plays.
                        if (interruptedSource === old) resumeCommittedPlayback = pendingPlaybackIntent ?: old.wantsPlayback
                        pendingPlaybackIntent = null
                        if (warmingReplacement) old.pauseForHandoff()
                        if (recoveryPlaybackInstanceId == null) {
                            stoppedPlayback = currentPlaybackInstanceId.takeIf { it > 0L }?.let { it to old.getCurrentPosition() }
                        }
                        candidate.setAudioOutputEnabled(audioOutputEnabled)
                        candidate.setPreferredDevice(preferredDevice)
                        _currentPlaybackResource.value?.let(onOutgoingResource)
                        recoveryStates.remove(old)
                        recoveryStates[candidate] = recoveryState
                        recoveryState.candidateAdmissionClosed = false
                        audioPlayer = candidate
                        val committedResource = renewedResources.remove(candidate) ?: preparedResource
                        if (recoveryPlaybackInstanceId != null) {
                            // Later recovery compares retained fallbacks with the video selected before this candidate prepared.
                            pendingRecoveryResources[candidate]?.replaceAll { it.first to selectedVideo }
                        }
                        _currentPlaybackResource.value =
                            if (recoveryPlaybackInstanceId == null) {
                                committedResource
                            } else {
                                committedResource.withVideoSelectedSince(selectedVideo)
                            }
                        activeAudioIsLocal = preparedResource.clientName == "local"
                        applyPlaybackGains()
                        val nextPlaybackInstanceId = playbackInstanceCounter.incrementAndGet()
                        currentPlaybackInstanceId = nextPlaybackInstanceId
                        committedInstanceId = nextPlaybackInstanceId
                        primaryVideoId = preparedResource.videoId
                        currentPendingTransitionId = 0L
                        if (replaceCurrentQueueItem) queue.replaceCurrent(song)
                        warmingCandidates -= candidate
                        if (resumeCommittedPlayback && interruptedSource != null) candidate.resume() else candidate.setOutputWarm(false)
                        if (recoveryPlaybackInstanceId != null) {
                            recoveryReportingFloor =
                                RecoveryReportingFloor(
                                    playbackInstanceId = nextPlaybackInstanceId,
                                    resumePositionMs = targetPositionMs,
                                )
                            playbackReporter.onPlaybackRecovered(
                                previousPlaybackInstanceId = recoveryPlaybackInstanceId,
                                playbackInstanceId = nextPlaybackInstanceId,
                                positionMs = targetPositionMs,
                                format = preparedResource.itag,
                            )
                        } else {
                            recoveryReportingFloor = null
                        }
                        committed = true
                        old
                    }
                if (committed || !seekRaced) break
                val source = interruptedSource
                if (commitAttempt == 0 && source != null && preparePausedHandoff(source)) {
                    continue
                }
                return false
            }
            if (!committed) {
                return false
            }
            previous?.closeAsync()
            stoppedPlayback?.let { (instanceId, stoppedPositionMs) ->
                playbackReporter.onPlaybackStopped(instanceId, stoppedPositionMs)
            }
            return synchronized(playerLock) {
                if (audioPlayer !== candidate || currentPlaybackInstanceId != committedInstanceId) return@synchronized false
                _loadError.value = null
                _loadFailure.value = null
                _currentPosition.value = targetPositionMs
                _duration.value = candidate.getDuration()
                _currentSong.value = song
                if (resumeCommittedPlayback && interruptedSource == null) candidate.resume()
                true
            }
        } finally {
            if (!committed) {
                synchronized(playerLock) {
                    recoveryStates.remove(candidate)
                    activeDirectRenewals.remove(candidate)
                    warmingCandidates -= candidate
                    // A cancelled attempt leaves its resolved fallbacks for the next attempt on the failed player.
                    retainOnFailedPlayer(takeFallbacks())
                }
                candidate.close()
                resumeInterruptedSource()
            }
        }
    }

    suspend fun prepareAndPlay(
        song: SongItem,
        resource: PlaybackResource,
        positionMs: Long = 0L,
        resumePlayback: Boolean = true,
        shouldCommit: () -> Boolean = { true },
        onPrepareFailure: (Throwable?) -> Unit = {},
        recoveryPlaybackInstanceId: Long? = null,
        replaceCurrentQueueItem: Boolean = false,
    ): Boolean =
        withContext(Dispatchers.IO) {
            playRecovered(
                song = song,
                resource = resource,
                positionMs = positionMs,
                resumePlayback = resumePlayback,
                shouldCommit = shouldCommit,
                onPrepareFailure = onPrepareFailure,
                recoveryPlaybackInstanceId = recoveryPlaybackInstanceId,
                replaceCurrentQueueItem = replaceCurrentQueueItem,
            )
        }

    fun setControllerPlayback(playback: DcLocalPlaybackState?) {
        if (playback == null) {
            synchronized(playerLock) {
                if (controllerClock == null) return
                controlStateGeneration++
                _currentPosition.value = currentPlaybackPositionMs()
                controllerClock = null
                _isPlaying.value = false
            }
            return
        }
        if (controllerClock == null) stop()
        synchronized(playerLock) {
            controlStateGeneration++
            controllerClock = DeviceConnectControllerClock(playback)
            _currentSong.value = playback.queue.displayedItems.getOrNull(playback.queue.currentIndex)
            _currentPosition.value = playback.positionMs
            _duration.value = playback.durationMs
            _bufferedPosition.value = playback.positionMs
            _playbackSpeed.value = playback.speed
            playback.pitch?.let { _playbackPitch.value = it }
            _isPlaying.value = playback.playing && playback.ready
            _isStalled.value = false
        }
    }

    fun pause() {
        PlaybackEventLog.info(
            PlaybackEventKind.PLAYER,
            "Pause requested.",
            videoId = _currentSong.value?.id,
            clientName = currentPlaybackResource.value?.clientName,
            profileId = currentPlaybackResource.value?.profileId,
        )
        synchronized(playerLock) {
            controlStateGeneration++
            if (pendingPlaybackIntent != null) pendingPlaybackIntent = false
            finishFadingOut()
            audioPlayer.pause()
            if (controllerClock == null) _isPlaying.value = false
            val next = nextPlayer
            if (next?.adoptedOutput == true) {
                // The next song's player owns the output and is playing this song's queued tail.
                next.pause()
                nextStartsPaused = false
            } else if (isCrossfading) {
                next?.pause()
            } else {
                next?.setOutputWarm(false)
            }
            warmingCandidates.forEach { it.setOutputWarm(false) }
        }
    }

    fun resume() {
        PlaybackEventLog.info(
            PlaybackEventKind.PLAYER,
            "Resume requested.",
            videoId = _currentSong.value?.id,
            clientName = currentPlaybackResource.value?.clientName,
            profileId = currentPlaybackResource.value?.profileId,
        )
        synchronized(playerLock) {
            controlStateGeneration++
            if (pendingPlaybackIntent != null) pendingPlaybackIntent = true
            audioPlayer.resume()
            if (controllerClock == null && audioPlayer.isPlaying()) _isPlaying.value = true
            val next = nextPlayer
            if (next?.adoptedOutput == true) {
                next.resume()
                nextStartsPaused = true
                if (controllerClock == null && next.isPlaying()) _isPlaying.value = true
            } else if (isCrossfading && !nextStartsPaused) {
                next?.resume()
            } else {
                next?.setOutputWarm(true)
            }
            warmingCandidates.forEach { it.setOutputWarm(true) }
        }
    }

    fun stop() {
        stopPlayback(replacementSong = null)
    }

    fun beginPendingPlayback(song: SongItem): Long = stopPlayback(replacementSong = song)

    private fun stopPlayback(replacementSong: SongItem?): Long {
        controllerClock = null
        finishFadingOut()
        cancelNext()
        var stoppedPlayback: Pair<Long, Long>? = null
        var pendingTransitionId = 0L
        synchronized(playerLock) {
            controlStateGeneration++
            pendingTransitionId = pendingTransitionCounter.incrementAndGet()
            currentPendingTransitionId = pendingTransitionId
            stoppedPlayback = currentPlaybackInstanceId.takeIf { it > 0L }?.let { it to audioPlayer.getMeasuredCurrentPosition() }
            primaryVideoId = null
            currentPlaybackInstanceId = 0L
            recoveryReportingFloor = null
            _currentPlaybackResource.value = null
            activeAudioIsLocal = false
            pendingPlaybackIntent = if (replacementSong != null) pendingPlaybackIntent ?: audioPlayer.wantsPlayback else null
            audioPlayer.closeAsync()
            warmingCandidates.forEach { it.setOutputWarm(false) }
            _loadError.value = null
            _loadFailure.value = null
            _currentPosition.value = 0L
            _bufferedPosition.value = 0L
            _duration.value = replacementSong?.duration?.times(1000L) ?: 0L
            _isPlaying.value = false
            _currentSong.value = replacementSong
        }
        stoppedPlayback?.let { (instanceId, positionMs) ->
            playbackReporter.onPlaybackStopped(instanceId, positionMs)
        }
        return pendingTransitionId
    }

    fun seekTo(position: Long) {
        if (_currentSong.value?.isLive == true) return
        PlaybackEventLog.info(
            PlaybackEventKind.PLAYER,
            "Seek requested to ${position}ms.",
            videoId = _currentSong.value?.id,
            clientName = currentPlaybackResource.value?.clientName,
            profileId = currentPlaybackResource.value?.profileId,
        )
        finishFadingOut()
        val normalizedPosition = position.coerceAtLeast(0L)
        synchronized(playerLock) {
            val playbackPlayer = audioPlayer
            val playbackInstanceId = currentPlaybackInstanceId
            val fromPositionMs = playbackPlayer.getMeasuredCurrentPosition()
            if (!playbackPlayer.seekTo(position)) return
            controlStateGeneration++
            seekGeneration++
            recoveryReportingFloor = null
            playbackReporter.onSeek(
                playbackInstanceId = playbackInstanceId,
                fromPositionMs = fromPositionMs,
                toPositionMs = normalizedPosition,
                continuePlaying = playbackPlayer.wantsPlayback,
            )
            if (controllerClock == null) {
                _currentPosition.value = normalizedPosition
            }
        }
    }

    fun finishInterruptedPlayback(
        playbackInstanceId: Long,
        positionMs: Long,
    ) {
        synchronized(playerLock) {
            if (currentPlaybackInstanceId == playbackInstanceId) {
                playbackReporter.onPlaybackStopped(playbackInstanceId, positionMs)
            }
        }
    }

    fun setVolume(level: Int) = setVolumeFraction(level / 100f)

    fun setVolumeFraction(level: Float) {
        if (!level.isFinite()) return
        synchronized(playerLock) {
            currentVolume = level.coerceIn(0f, 1f)
            _volume.value = currentVolume
            applyPlaybackGains()
        }
    }

    fun setTransitionVolume(level: Float) {
        synchronized(playerLock) {
            transitionGain = (level / 100f).coerceIn(0f, 1f)
            applyPlaybackGains()
        }
    }

    fun setSleepTimerGain(gain: Float) {
        synchronized(playerLock) {
            sleepTimerGain = gain.coerceIn(0f, 1f)
            applyPlaybackGains()
        }
    }

    val outputSampleRate: Int? get() = audioPlayer.outputFormat?.sampleRate

    val outputVolume: Float
        get() =
            synchronized(playerLock) {
                outputGain(automixGains?.first ?: _currentPlaybackResource.value.normalizationGain(), transitionGain)
            }

    private fun outputGain(
        normalization: Float,
        transition: Float,
    ): Float =
        playbackOutputGain(
            currentVolume,
            sleepTimerGain,
            transition,
            normalization.coerceAtMost(1f),
        )

    private fun applyPlaybackGains() {
        var currentGain = _currentPlaybackResource.value.normalizationGain()
        val nextGain = nextPlaybackResource?.normalizationGain() ?: 1f
        automixGains?.let { (outgoing, incoming) ->
            // The splice contains this ratio. Hold the outgoing gain until replacement or handoff if it changed.
            if (nextGain / currentGain != incoming / outgoing) {
                currentGain = outgoing
            } else if (currentGain != outgoing) {
                automixGains = currentGain to nextGain
            }
        }
        audioPlayer.setNormalizationGain(currentGain)
        nextPlayer?.setNormalizationGain(nextGain)
        audioPlayer.setVolume(outputGain(currentGain, transitionGain))
        nextPlayer?.setVolume(outputGain(nextGain, nextTransitionGain))
        fadingOut?.let { tail ->
            val gain = tail.resource.normalizationGain()
            tail.player.setNormalizationGain(gain)
            tail.player.setVolume(outputGain(gain, tail.gain), endOfFade = tail.gain == 0f)
        }
    }

    fun setAudioOutputEnabled(enabled: Boolean) {
        synchronized(playerLock) {
            if (audioOutputEnabled == enabled) return
            audioOutputEnabled = enabled
            audioPlayer.setAudioOutputEnabled(enabled)
            nextPlayer?.setAudioOutputEnabled(enabled)
            fadingOut?.player?.setAudioOutputEnabled(enabled)
        }
    }

    fun playbackSpeed(): Float = _playbackSpeed.value

    fun setPlaybackPitch(pitch: Float) {
        require(pitch.isFinite() && pitch in 0.5f..2f)
        synchronized(playerLock) {
            audioPlayer.setPlaybackPitch(pitch)
            nextPlayer?.setPlaybackPitch(pitch)
            fadingOut?.player?.setPlaybackPitch(pitch)
            _playbackPitch.value = pitch
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        require(speed.isFinite() && speed in 0.5f..2f)
        synchronized(playerLock) {
            audioPlayer.setPlaybackSpeed(speed)
            nextPlayer?.setPlaybackSpeed(speed)
            fadingOut?.player?.setPlaybackSpeed(speed)
            _playbackSpeed.value = speed
            sampleChanges.trySend(Unit)
        }
    }

    fun setQueue(
        songs: List<SongItem>,
        startIndex: Int = 0,
        startPlaying: Boolean = false,
    ) {
        synchronized(playerLock) {
            cancelNext()
            queue.setQueue(songs, startIndex)
            if (startPlaying) queue.currentSong()?.let(::requestQueuePlayback)
        }
    }

    fun addToQueue(
        song: SongItem,
        playNext: Boolean = false,
    ) {
        synchronized(playerLock) {
            cancelNext()
            if (playNext) queue.playNext(song) else queue.addToQueue(song)
        }
    }

    fun removeQueueItem(index: Int) {
        synchronized(playerLock) {
            cancelNext()
            val removal = queue.removeAt(setOf(index)) ?: return
            val current = queue.currentSong()
            if (current == null) {
                if (removal.items.any { it.index == removal.previousCurrentIndex }) stop()
                return
            }

            val pending = _queuePlaybackRequests.replayCache.lastOrNull()
            val requestAlreadyMatches = pending?.song === current
            if (_currentSong.value !== current && !requestAlreadyMatches) {
                requestQueuePlayback(current)
            }
        }
    }

    fun moveQueueItem(
        from: Int,
        to: Int,
    ) {
        synchronized(playerLock) {
            cancelNext()
            queue.move(from, to)
        }
    }

    fun replaceUpcomingQueue(songs: List<SongItem>) {
        synchronized(playerLock) {
            cancelNext()
            queue.replaceUpcomingQueue(songs)
        }
    }

    fun skipToNext() {
        synchronized(playerLock) {
            queue.next()?.let(::requestQueuePlayback)
        }
    }

    fun skipToPrevious() {
        synchronized(playerLock) {
            queue.previous()?.let(::requestQueuePlayback)
        }
    }

    fun skipToQueueItem(index: Int) {
        synchronized(playerLock) {
            queue.skipTo(index)?.let(::requestQueuePlayback)
        }
    }

    fun toggleShuffle(): Boolean {
        synchronized(playerLock) {
            cancelNext()
            queue.toggleShuffle()
            return queue.isShuffled
        }
    }

    fun restoreShuffleMode(enabled: Boolean) {
        synchronized(playerLock) {
            queue.restoreShuffleMode(enabled)
        }
    }

    val isShuffleEnabled: Boolean
        get() = queue.isShuffled

    fun retryPendingQueuePlayback(): Boolean {
        synchronized(playerLock) {
            if (!shouldRetryPlayback(playbackReady, _loadFailure.value != null)) return false
            val pending = _currentSong.value ?: return false
            val current = queue.currentSong()?.takeIf { it === pending } ?: return false
            requestQueuePlayback(current)
            return true
        }
    }

    private fun requestQueuePlayback(song: SongItem) {
        val request =
            QueuePlaybackRequest(
                requestId = queuePlaybackRequestCounter.incrementAndGet(),
                song = song,
            )
        beginPendingPlayback(song)
        _queuePlaybackRequests.tryEmit(
            request,
        )
    }

    fun setPreferredDevice(device: String?) {
        if (preferredDevice == device) return
        // A device switch reopens output streams, so the tail stops instead of moving with it.
        finishFadingOut()
        synchronized(playerLock) {
            preferredDeviceState.value = device
            audioPlayer.setPreferredDevice(device)
            nextPlayer?.setPreferredDevice(device)
            warmingCandidates.forEach { it.setPreferredDevice(device) }
            // The device switch reopens idle streams stopped.
            if (audioPlayer.wantsPlayback) {
                nextPlayer?.setOutputWarm(true)
                warmingCandidates.forEach { it.setOutputWarm(true) }
            }
        }
    }

    fun getAudioSessionId(): Int = audioPlayer.getAudioSessionId()

    fun release() {
        // Cancelling the scope would interrupt the fade job before it closes the outgoing player.
        finishFadingOut()
        var releasedPlayer: AudioPlayer? = null
        val playback =
            synchronized(playerLock) {
                val stopped = currentPlaybackInstanceId.takeIf { it > 0L }?.let { it to audioPlayer.getCurrentPosition() }
                primaryVideoId = null
                currentPlaybackInstanceId = 0L
                recoveryReportingFloor = null
                _currentPlaybackResource.value = null
                activeAudioIsLocal = false
                releasedPlayer = audioPlayer
                stopped
            }
        releasedPlayer?.closeAsync()
        playback?.let { (instanceId, positionMs) -> playbackReporter.onPlaybackStopped(instanceId, positionMs) }
        cancelNext()
        val reporters = synchronized(playerLock) { playbackReporters.toList() }
        runBlocking {
            withTimeoutOrNull(RELEASE_STATS_TIMEOUT_MS.milliseconds) {
                reporters.forEach { it.awaitPendingPings() }
            }
        }
        scope.cancel()
    }

    fun prepareNextTrack(
        resource: PlaybackResource,
        expectedCurrentPlaybackInstanceId: Long = currentPlaybackInstanceId,
        expectedCurrentVideoId: String? = primaryVideoId,
        startPaused: Boolean = false,
        shouldCommit: () -> Boolean = { true },
        song: SongItem? = null,
        continuous: Boolean = false,
        startPositionMs: Long = 0L,
    ): PlaybackPreloadToken? {
        val preloadPlayer =
            createAudioPlayer().also {
                it.videoEnabled = videoEnabled
                it.videoFrameListener = videoFrameListener
            }
        val preloadReporter = YouTubePlaybackReporter(scope, GlobalYouTubeRepository.instance)
        var previousPlayer: AudioPlayer? = null
        var previousReporter: YouTubePlaybackReporter? = null
        var previousPlaybackInstanceId = 0L
        var outputFormat: AudioOutputFormat? = null
        val generation =
            synchronized(playerLock) {
                if (!shouldCommit() || currentPlaybackInstanceId != expectedCurrentPlaybackInstanceId ||
                    primaryVideoId != expectedCurrentVideoId
                ) {
                    return null
                }
                disarmAutomixSplice()
                nextGeneration++
                previousPlayer = nextPlayer
                previousReporter = nextPlaybackReporter
                previousPlaybackInstanceId = nextPlaybackInstanceId

                preloadPlayer.setAudioOutputEnabled(audioOutputEnabled)
                preloadPlayer.setPreferredDevice(preferredDevice)
                nextPlayer = preloadPlayer
                nextVideoId = resource.videoId
                nextPlaybackResource = resource
                nextTransitionGain = 0f
                applyPlaybackGains()
                nextPlaybackReporter = preloadReporter
                playbackReporters += preloadReporter
                nextPlaybackInstanceId = playbackInstanceCounter.incrementAndGet()
                nextExpectedCurrentInstanceId = expectedCurrentPlaybackInstanceId
                nextExpectedCurrentVideoId = expectedCurrentVideoId
                nextStartsPaused = startPaused
                nextContinuous = false
                // Decoding at the current output's rate and layout lets the next song share its output line.
                if (continuous) outputFormat = audioPlayer.outputFormat
                reportedNextPlayerFailure = false
                nextGeneration
            }
        previousReporter?.let { reporter ->
            reporter.onPlaybackStopped(previousPlaybackInstanceId, previousPlayer?.getCurrentPosition() ?: 0L)
            retirePlaybackReporter(reporter)
        }
        previousPlayer?.close()
        return try {
            val prepared = preloadPlayer.prepareResource(resource, startPaused = true, song = song, outputFormat = outputFormat)
            if (!prepared) {
                discardPreparedNext(preloadPlayer, generation)
                return null
            }
            if (startPositionMs > 0L && !preloadPlayer.seekToAwait(startPositionMs, PRELOAD_SEEK_TIMEOUT_MS)) {
                discardPreparedNext(preloadPlayer, generation)
                return null
            }
            if (!preloadPlayer.prebuffer(startPositionMs = startPositionMs)) {
                discardPreparedNext(preloadPlayer, generation)
                return null
            }
            val token =
                synchronized(playerLock) {
                    if (
                        !shouldCommit() || nextPlayer !== preloadPlayer || nextGeneration != generation ||
                        currentPlaybackInstanceId != expectedCurrentPlaybackInstanceId ||
                        primaryVideoId != expectedCurrentVideoId
                    ) {
                        null
                    } else {
                        if (!startPaused && audioPlayer.wantsPlayback) {
                            preloadPlayer.resume()
                        } else {
                            preloadPlayer.setOutputWarm(audioPlayer.wantsPlayback)
                        }
                        PlaybackPreloadToken(generation, nextPlaybackInstanceId, resource.videoId)
                    }
                }
            if (token == null) discardPreparedNext(preloadPlayer, generation)
            token
        } catch (e: Exception) {
            PlaybackEventLog.warn(
                PlaybackEventKind.PLAYER,
                "Next-track preparation failed.",
                videoId = resource.videoId,
                clientName = resource.clientName,
                profileId = resource.profileId,
                details = mapOf("failureType" to (e::class.simpleName ?: "unknown")),
            )
            discardPreparedNext(preloadPlayer, generation)
            null
        }
    }

    /** Splices [transition] into the current track, ahead of the preload [token] that starts where it hands over. */
    fun armAutomixSplice(
        token: PlaybackPreloadToken,
        transition: AutomixTransition,
        incomingGain: Float,
    ): Boolean =
        synchronized(playerLock) {
            val outgoing = _currentPlaybackResource.value.normalizationGain()
            val incoming = nextPlaybackResource.normalizationGain()
            if (incoming / outgoing != incomingGain) return false
            // A splice armed late would jump into the middle of the mix.
            val armed =
                isPreloadedNextActive(token) &&
                    audioPlayer.getMeasuredCurrentPosition() < transition.fadeStartMs - AUTOMIX_ARM_LEAD_MS &&
                    audioPlayer.armAutomix(transition, incomingGain)
            if (armed) {
                automixToken = token
                automixGains = outgoing to incoming
                applyPlaybackGains()
            }
            armed
        }

    private fun disarmAutomixSplice() {
        synchronized(playerLock) {
            automixToken = null
            automixGains = null
            audioPlayer.disarmAutomix()
        }
    }

    /**
     * The current song lost its splice without playing it, so the preload would start the next song past a mix nobody
     * heard. A handed-over output means the mix played.
     */
    private fun isAutomixSpliceLost(token: PlaybackPreloadToken): Boolean =
        token == automixToken && !audioPlayer.isAutomixArmed && nextPlayer?.adoptedOutput != true

    private fun discardPreparedNext(
        player: AudioPlayer,
        generation: Long,
    ) {
        var reporter: YouTubePlaybackReporter? = null
        var playbackInstanceId = 0L
        synchronized(playerLock) {
            if (nextPlayer === player && nextGeneration == generation) {
                disarmAutomixSplice()
                reporter = nextPlaybackReporter
                playbackInstanceId = nextPlaybackInstanceId
                nextGeneration++
                nextPlayer = null
                nextVideoId = null
                nextPlaybackResource = null
                nextPlaybackReporter = null
                nextExpectedCurrentInstanceId = 0L
                nextExpectedCurrentVideoId = null
                nextStartsPaused = false
                nextContinuous = false
                nextPlaybackInstanceId = 0L
                reportedNextPlayerFailure = false
            }
        }
        reporter?.let {
            it.onPlaybackStopped(playbackInstanceId, player.getCurrentPosition())
            retirePlaybackReporter(it)
        }
        player.close()
    }

    fun queuedOutputMs(): Long = synchronized(playerLock) { audioPlayer }.queuedOutputMs()

    fun setNextVolume(level: Float) {
        synchronized(playerLock) {
            nextTransitionGain = (level / 100f).coerceIn(0f, 1f)
            applyPlaybackGains()
        }
    }

    fun isPreloadedNextActive(token: PlaybackPreloadToken): Boolean =
        synchronized(playerLock) {
            val next = nextPlayer ?: return false
            !next.hasFailed && !isAutomixSpliceLost(token) && token.generation == nextGeneration &&
                token.playerInstanceId == nextPlaybackInstanceId &&
                currentPlaybackInstanceId == nextExpectedCurrentInstanceId && primaryVideoId == nextExpectedCurrentVideoId
        }

    /**
     * Revoke the successor before a seek or preload change. Leave an adopted output for EOF to promote.
     * With [preserveStartedMix], disarm only if the renderer has yet to write the first mixed frame.
     */
    fun releaseOutputHandoff(preserveStartedMix: Boolean = false): Boolean =
        synchronized(playerLock) {
            val next = nextPlayer ?: return true
            if (preserveStartedMix && automixToken != null && !audioPlayer.disarmAutomix(onlyIfPending = true)) return false
            // Revoking takes the successor's seekLock, so adoptedOutput is final once it returns.
            next.setOutputAdoptionAllowed(false)
            nextContinuous = false
            !next.adoptedOutput
        }

    /** Lets the prepared next song take over the output once the queue can promote it at the current song's end. */
    fun allowContinuousTransition(token: PlaybackPreloadToken): Boolean =
        synchronized(playerLock) {
            val next = nextPlayer
            if (next == null || !isPreloadedNextActive(token) || nextPlayerFailed || isCrossfading) return false
            nextContinuous = true
            next.setOutputAdoptionAllowed(true)
            true
        }

    fun startNextPlayback(token: PlaybackPreloadToken): Boolean =
        synchronized(playerLock) {
            if (!isPreloadedNextActive(token) || nextPlayerFailed) return false
            nextStartsPaused = false
            nextContinuous = false
            if (audioPlayer.wantsPlayback) nextPlayer?.resume()
            true
        }

    fun swapToNext(
        token: PlaybackPreloadToken,
        resource: PlaybackResource? = null,
        initialTransitionGain: Float = 1f,
        startPlaying: Boolean? = null,
        fadeOutDurationMs: Long? = null,
        beforeResume: () -> Unit = {},
    ): Boolean {
        finishFadingOut()
        var stoppedPlayback: Pair<Long, Long>? = null
        var tail: FadingOutPlayer? = null
        var previousPlayer: AudioPlayer? = null
        var previousReporter: YouTubePlaybackReporter? = null
        var previousResource: PlaybackResource? = null
        var previousSongId: String? = null
        var resumePromotedPlayer = false
        synchronized(playerLock) {
            val next = nextPlayer ?: return false
            if (next.hasFailed || isAutomixSpliceLost(token)) return false
            if (
                token.generation != nextGeneration || token.playerInstanceId != nextPlaybackInstanceId ||
                currentPlaybackInstanceId != nextExpectedCurrentInstanceId ||
                primaryVideoId != nextExpectedCurrentVideoId || token.videoId != nextVideoId
            ) {
                return false
            }
            val requestedResource = resource ?: nextPlaybackResource ?: return false
            val activeResource = renewedResources.remove(next) ?: requestedResource
            val promotedReporter = nextPlaybackReporter ?: return false
            stoppedPlayback = currentPlaybackInstanceId.takeIf { it > 0L }?.let { it to audioPlayer.getMeasuredCurrentPosition() }
            disarmAutomixSplice()
            previousPlayer = audioPlayer
            previousReporter = playbackReporter
            previousResource = _currentPlaybackResource.value
            previousSongId = _currentSong.value?.id

            next.setAudioOutputEnabled(audioOutputEnabled)
            next.setPreferredDevice(preferredDevice)
            recoveryStates.remove(audioPlayer)
            audioPlayer = next
            playbackReporter = promotedReporter
            resumePromotedPlayer = startPlaying ?: nextStartsPaused
            if (startPlaying == false) next.pause()
            _currentPlaybackResource.value = activeResource
            activeAudioIsLocal = nextPlaybackResource?.clientName == "local"
            nextPlayer = null
            primaryVideoId = nextVideoId
            nextVideoId = null
            nextPlaybackResource = null
            nextPlaybackReporter = null
            nextExpectedCurrentInstanceId = 0L
            nextExpectedCurrentVideoId = null
            nextStartsPaused = false
            nextContinuous = false
            currentPlaybackInstanceId = nextPlaybackInstanceId
            recoveryReportingFloor = null
            nextPlaybackInstanceId = 0L
            reportedNextPlayerFailure = false
            transitionGain = initialTransitionGain.coerceIn(0f, 1f)
            nextTransitionGain = 0f
            applyPlaybackGains()
            beforeResume()
            _currentPosition.value = next.getFastCurrentPosition()
            _bufferedPosition.value = next.getBufferedPositionMs()
            _duration.value = next.getDuration()
            val outgoing = previousPlayer
            if (fadeOutDurationMs != null && fadeOutDurationMs > 0L && outgoing.isPlaying()) {
                tail =
                    FadingOutPlayer(
                        player = outgoing,
                        songId = previousSongId,
                        reporter = previousReporter,
                        instanceId = stoppedPlayback?.first ?: 0L,
                        resource = previousResource,
                        startPositionMs = outgoing.getCurrentPosition(),
                        fadeDurationMs = fadeOutDurationMs,
                    )
                fadingOut = tail
                applyPlaybackGains()
            } else {
                outgoing.closeAsync()
                // Without a tail nothing would ramp the incoming gain, so it plays at full volume.
                if (fadeOutDurationMs != null) {
                    transitionGain = 1f
                    applyPlaybackGains()
                }
            }
            if (resumePromotedPlayer) next.resume() else next.setOutputWarm(false)
            controlStateGeneration++
            _isPlaying.value = resumePromotedPlayer || next.isPlaying()
        }
        isCrossfading = initialTransitionGain < 1f && tail == null && fadeOutDurationMs == null
        val fading = tail
        if (fading != null) {
            fading.job = scope.launch { runFadeOut(fading) }
            return true
        }
        stoppedPlayback?.let { (instanceId, positionMs) ->
            previousReporter?.let { reporter ->
                reporter.onPlaybackStopped(instanceId, positionMs)
                retirePlaybackReporter(reporter)
            }
        }
        return true
    }

    // Runs on the outgoing player's own clock so the fade still completes if the promoted player stalls.
    private suspend fun runFadeOut(tail: FadingOutPlayer) {
        var lastPositionMs = tail.startPositionMs
        var stalledSinceMs: Long? = null
        while (currentCoroutineContext().isActive) {
            val progress =
                synchronized(playerLock) {
                    if (fadingOut !== tail) return
                    val positionMs = tail.player.getCurrentPosition()
                    val nowMs = System.nanoTime() / 1_000_000L
                    if (positionMs > lastPositionMs) {
                        stalledSinceMs = null
                    } else if (stalledSinceMs == null) {
                        stalledSinceMs = nowMs
                    }
                    // A tail whose stream stops advancing would hold the promoted track at reduced gain.
                    if (stalledSinceMs?.let { nowMs - it >= FADE_OUT_STALL_TIMEOUT_MS } == true) return@synchronized null
                    if (tail.player.isPlaying()) {
                        tail.fadeElapsedMs +=
                            (positionMs - lastPositionMs).coerceAtLeast(0L) / _playbackSpeed.value.toDouble()
                    }
                    lastPositionMs = positionMs
                    val progress = (tail.fadeElapsedMs / tail.fadeDurationMs).toFloat().coerceIn(0f, 1f)
                    val (outgoingGain, incomingGain) = playbackCrossfadeGains(progress)
                    tail.gain = outgoingGain
                    transitionGain = incomingGain
                    applyPlaybackGains()
                    tail.reporter?.onPlaybackSample(
                        playbackInstanceId = tail.instanceId,
                        resource = tail.resource,
                        positionMs = positionMs,
                        isRendering = tail.player.isPlaying(),
                        wantsPlayback = tail.player.wantsPlayback,
                        playbackSpeed = _playbackSpeed.value,
                    )
                    progress
                }
            if (progress == null) {
                finishFadingOut(tail)
                return
            }
            if (progress >= 1f) break
            delay(FADE_OUT_FRAME_MS)
        }
        // Gains apply when PCM is queued, so the muted tail stays open until its queued audio has played.
        delay(tail.player.queuedOutputMs().coerceIn(0L, 1_000L))
        finishFadingOut(tail)
    }

    private fun finishFadingOut(expected: FadingOutPlayer? = null) {
        val tail =
            synchronized(playerLock) {
                val tail = fadingOut ?: return
                if (expected != null && tail !== expected) return
                // Clearing the tail lets history and scrobbling consume its final reading.
                tail.player.pause()
                tail.stopSampling()
                fadingOut = null
                transitionGain = 1f
                applyPlaybackGains()
                tail
            }
        // The fade job finishes its own tail, so only an external stop cancels it.
        if (expected == null) tail.job?.cancel()
        tail.reporter?.let { reporter ->
            if (tail.instanceId > 0L) reporter.onPlaybackStopped(tail.instanceId, tail.player.getCurrentPosition())
            retirePlaybackReporter(reporter)
        }
        tail.player.closeAsync()
    }

    fun swapToPreloadedQueueNext(
        token: PlaybackPreloadToken,
        resource: PlaybackResource,
    ): Boolean {
        val nextSong = queue.peekNext()?.takeIf { it.id == token.videoId } ?: return false
        return swapToNext(
            token,
            resource,
            beforeResume = {
                queue.next()
                _currentSong.value = nextSong
                _loadError.value = null
                _loadFailure.value = null
            },
        )
    }

    fun cancelNext() {
        var cancelledReporter: YouTubePlaybackReporter? = null
        var cancelledPlaybackInstanceId = 0L
        val cancelledPlayer =
            synchronized(playerLock) {
                disarmAutomixSplice()
                val player = nextPlayer
                cancelledReporter = nextPlaybackReporter
                cancelledPlaybackInstanceId = nextPlaybackInstanceId
                nextGeneration++
                nextPlayer = null
                nextVideoId = null
                nextPlaybackResource = null
                nextPlaybackReporter = null
                nextExpectedCurrentInstanceId = 0L
                nextExpectedCurrentVideoId = null
                nextStartsPaused = false
                nextContinuous = false
                nextPlaybackInstanceId = 0L
                reportedNextPlayerFailure = false
                // An outgoing tail owns the promoted track's gain until it finishes.
                if (fadingOut == null) transitionGain = 1f
                nextTransitionGain = 0f
                applyPlaybackGains()
                player
            }
        if (cancelledPlayer != null) {
            // An output-handoff already holding the successor finishes or fails before the close begins.
            cancelledPlayer.setOutputAdoptionAllowed(false)
            cancelledReporter?.let {
                it.onPlaybackStopped(cancelledPlaybackInstanceId, cancelledPlayer.getCurrentPosition())
                retirePlaybackReporter(it)
            }
            cancelledPlayer.closeAsync()
        }
    }

    private fun retirePlaybackReporter(reporter: YouTubePlaybackReporter) {
        scope.launch {
            reporter.awaitPendingPings()
            synchronized(playerLock) { playbackReporters -= reporter }
        }
    }

    fun setCurrentSong(
        song: SongItem,
        resource: PlaybackResource? = null,
    ) {
        synchronized(playerLock) {
            _currentSong.value = song
            if (resource != null) {
                _currentPlaybackResource.value = resource
                applyPlaybackGains()
            }
        }
    }

    /** Merges video metadata and streams into the active audio resource without altering the audio stream identity. */
    fun attachVideoResource(resource: PlaybackResource): Boolean =
        synchronized(playerLock) {
            val current = _currentPlaybackResource.value
            if (
                current == null ||
                resource.videoId != primaryVideoId ||
                !resource.hasVideo ||
                current.videoId != resource.videoId ||
                (current.musicVideoId ?: current.videoId) != (resource.musicVideoId ?: resource.videoId)
            ) {
                return false
            }
            _currentPlaybackResource.value = current.withVideoFrom(resource)
            true
        }

    fun invalidateActiveStreamForNetworkChange(forceRecovery: Boolean = false) {
        val failure =
            synchronized(playerLock) {
                val song = _currentSong.value ?: return
                val resource = _currentPlaybackResource.value ?: return
                if (resource.videoId != song.id || activeAudioIsLocal) return
                // Route snapshots can change while the active connection still carries audio.
                if (!forceRecovery && !audioPlayer.hasFailed) return
                PlaybackFailure(
                    stage = "network_change",
                    message = "Playback network changed",
                    cause = PlaybackNetworkChangedException(),
                    videoId = song.id,
                    playbackInstanceId = currentPlaybackInstanceId,
                    playbackPositionMs = audioPlayer.getCurrentPosition(),
                    resumePlayback = audioPlayer.wantsPlayback,
                    shouldExcludePlaybackProfile = false,
                    category = PlaybackFailureCategory.NETWORK,
                )
            }
        scope.launch { _streamFailure.emit(failure) }
    }

    suspend fun refreshPlaybackResource(wantVideo: Boolean): Boolean {
        val snapshot =
            synchronized(playerLock) {
                val song = _currentSong.value ?: return false
                val resource = _currentPlaybackResource.value ?: return false
                Triple(song, resource, currentPlaybackInstanceId)
            }
        val (song, resource, playbackInstanceId) = snapshot
        val resolver = GlobalYouTubeRepository.streamResolver ?: return false

        return try {
            val hints = song.toContentHints().copy(wantVideo = wantVideo)
            val refreshed = resolver.refresh(resource.videoId, hints, sourceSong = song)
            synchronized(playerLock) {
                val latest = _currentPlaybackResource.value ?: return false
                if (
                    currentPlaybackInstanceId != playbackInstanceId ||
                    _currentSong.value?.id != song.id
                ) {
                    return false
                }
                if (wantVideo) {
                    if (!latest.hasSameVideoSource(resource) ||
                        refreshed.videoId != latest.videoId ||
                        (refreshed.musicVideoId ?: refreshed.videoId) != (latest.musicVideoId ?: latest.videoId)
                    ) {
                        return false
                    }
                    _currentPlaybackResource.value = latest.withVideoFrom(refreshed)
                } else {
                    if (latest !== resource) return false
                    _currentPlaybackResource.value = refreshed
                }
                applyPlaybackGains()
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    fun currentPlaybackPositionMs(): Long {
        controllerClock?.let { return it.positionMs() }
        val player = audioPlayer
        return if (currentPlaybackInstanceId == 0L) _currentPosition.value else player.getFastCurrentPosition()
    }

    fun currentAudioPtsMs(): Long? = audioPlayer.currentAudioPtsMs()

    private fun reportPrepareFailure(
        videoId: String,
        playbackInstanceId: Long,
        cause: Throwable?,
        resumePlayback: Boolean,
    ) {
        val failure =
            PlaybackFailure(
                stage = "audio_prepare",
                message = "Unable to prepare audio",
                cause = cause,
                videoId = videoId,
                playbackInstanceId = playbackInstanceId,
                resumePlayback = resumePlayback,
                isReportable = cause?.isAudioOutputUnavailable() != true,
                isMediaSourceFailure = cause?.isAudioOutputUnavailable() != true,
                shouldExcludePlaybackProfile = cause?.isMediaTransportFailure() == true,
                category =
                    if (cause?.isAudioOutputUnavailable() == true) {
                        PlaybackFailureCategory.RENDERER
                    } else {
                        PlaybackFailureClassifier.fromThrowable(cause)
                    },
            )
        val (resource, logDetails) =
            synchronized(playerLock) {
                if (currentPlaybackInstanceId != playbackInstanceId) return
                val resource = currentPlaybackResource.value
                if (
                    resource != null && !resource.isSabr &&
                    !resource.url.startsWith("http://", ignoreCase = true) &&
                    !resource.url.startsWith("https://", ignoreCase = true)
                ) {
                    _loadError.value = failure.message
                    _loadFailure.value = failure
                }
                resource to playerLogDetails()
            }
        scope.launch {
            if (synchronized(playerLock) { currentPlaybackInstanceId != playbackInstanceId }) return@launch
            _streamFailure.emit(failure)
            PlaybackEventLog.error(
                PlaybackEventKind.PLAYER,
                "Unable to prepare audio for $videoId. ${PlaybackErrorMessages.describe(cause)}",
                videoId = videoId,
                clientName = resource?.clientName,
                profileId = resource?.profileId,
                details = logDetails,
                error = cause,
            )
        }
    }

    private fun playerLogDetails(extra: Map<String, String> = emptyMap()): Map<String, String> =
        buildMap {
            putAll(extra)
            _currentSong.value?.let { putAll(it.toPlaybackLogDetails()) }
            currentPlaybackResource.value?.let { putAll(it.toPlaybackLogDetails()) }
            put("positionMs", audioPlayer.getCurrentPosition().toString())
            put("durationMs", audioPlayer.getDuration().toString())
            put("isPlaying", audioPlayer.isPlaying().toString())
        }

    private fun requestBufferedStreamRecovery(): PlaybackFailure? =
        synchronized(playerLock) {
            if (controllerClock != null || isCrossfading || currentPlaybackInstanceId == 0L ||
                earlyStreamFailureInstanceId == currentPlaybackInstanceId || _streamFailure.subscriptionCount.value == 0 ||
                audioPlayer.hasFailed ||
                currentPlaybackResource.value?.isSabr != true
            ) {
                return null
            }
            val error = audioPlayer.streamFailure ?: return null
            earlyStreamFailureInstanceId = currentPlaybackInstanceId
            PlaybackFailure(
                stage = "audio_stream",
                message = "SABR producer failed while audio remains buffered",
                cause = error,
                sourceName = AudioPlayerFailureSource.STREAM.name,
                videoId = primaryVideoId,
                playbackInstanceId = currentPlaybackInstanceId,
                playbackPositionMs = audioPlayer.getCurrentPosition(),
                resumePlayback = audioPlayer.wantsPlayback,
                sabrFailureKind = error.findSabrProtocolException()?.kind,
                shouldExcludePlaybackProfile = true,
            )
        }

    // Cut-off cached audio goes to recovery instead of handing its output to the next song.
    private fun endsCachedAudioEarly(player: AudioPlayer): Boolean =
        !player.endedAtAutomixHandoff && currentPlaybackResource.value?.profileId == CACHED_AUDIO_PROFILE_ID &&
            cachedAudioEndedEarly(player.getCurrentPosition(), player.getDuration(), _currentSong.value?.duration?.times(1000L))

    // Recovery drops the cache entry and continues from the network where the cached file ran out.
    private fun incompleteCachedAudioFailure(completedPlayer: AudioPlayer): PlaybackFailure? {
        val videoId = primaryVideoId
        if (completedPlayer.endedAtAutomixHandoff || controllerClock != null || isCrossfading || currentPlaybackInstanceId == 0L ||
            videoId == null ||
            _streamFailure.subscriptionCount.value == 0 || currentPlaybackResource.value?.profileId != CACHED_AUDIO_PROFILE_ID
        ) {
            return null
        }
        val positionMs = completedPlayer.getCurrentPosition()
        val durationMs = completedPlayer.getDuration()
        if (!cachedAudioEndedEarly(positionMs, durationMs, _currentSong.value?.duration?.times(1000L))) return null
        // Completion already cleared the player's playback request; keep playing so recovery resumes at the cut point.
        pendingPlaybackIntent = true
        return PlaybackFailure(
            stage = "audio_stream",
            message = "Cached audio ended before its duration",
            cause = IncompleteCachedAudioException(positionMs, durationMs),
            sourceName = AudioPlayerFailureSource.STREAM.name,
            videoId = videoId,
            playbackInstanceId = currentPlaybackInstanceId,
            playbackPositionMs = positionMs,
            resumePlayback = true,
            category = PlaybackFailureCategory.UNKNOWN,
        )
    }

    private fun createAudioPlayer(): AudioPlayer =
        AudioPlayer(
            rendererFactory = rendererFactory,
            gaplessSuccessor = { ending ->
                synchronized(playerLock) {
                    nextPlayer
                        ?.takeIf {
                            nextContinuous && ending === audioPlayer && !isCrossfading && controllerClock == null &&
                                currentPlaybackInstanceId == nextExpectedCurrentInstanceId &&
                                primaryVideoId == nextExpectedCurrentVideoId && !endsCachedAudioEarly(ending)
                        }?.also {
                            // Gain applies as PCM is queued, so the next song's first sample needs its full gain.
                            nextTransitionGain = 1f
                            applyPlaybackGains()
                        }
                }
            },
            onStateChanged = {
                sampleChanges.trySend(Unit)
                _playbackStateChanges.update { it + 1L }
            },
            onPlaybackCompleted = { completedPlayer ->
                scope.launch {
                    var incompleteCachedAudio: PlaybackFailure? = null
                    val completed =
                        synchronized(playerLock) {
                            when (completedPlayer) {
                                audioPlayer -> {
                                    // The promoted track can end before the outgoing tail does.
                                    finishFadingOut()
                                    incompleteCachedAudio = incompleteCachedAudioFailure(completedPlayer)
                                    currentPlaybackInstanceId
                                        .takeIf { it > 0L && primaryVideoId != null && incompleteCachedAudio == null }
                                        ?.let { Triple(it, playbackReporter, true) }
                                }

                                fadingOut?.player -> {
                                    finishFadingOut()
                                    null
                                }

                                nextPlayer -> {
                                    reportedNextPlayerFailure = true
                                    _playbackStateChanges.update { it + 1L }
                                    nextPlaybackReporter?.let { Triple(nextPlaybackInstanceId, it, false) }
                                }

                                else -> {
                                    null
                                }
                            }
                        }
                    incompleteCachedAudio?.let {
                        _streamFailure.emit(it)
                        return@launch
                    }
                    if (completed != null) {
                        completed.second.onPlaybackEnded(
                            playbackInstanceId = completed.first,
                            positionMs = completedPlayer.getCurrentPosition(),
                        )
                        if (completed.third) {
                            _onEOFPlaybackInstance.emit(completed.first)
                            _onEOF.emit(Unit)
                        } else {
                            retirePlaybackReporter(completed.second)
                        }
                    }
                }
            },
            onPlaybackFailed = { failedPlayer, error ->
                scope.launch {
                    val failedPositionMs = failedPlayer.getCurrentPosition()
                    val resumePlayback = failedPlayer.shouldResumeAfterFailure
                    var failedReporter: YouTubePlaybackReporter? = null
                    var failedPlaybackInstanceId = 0L
                    var failedNextPlayer = false
                    val failedPlayback: Pair<String, Long>? =
                        synchronized(playerLock) {
                            when (failedPlayer) {
                                audioPlayer -> {
                                    failedReporter = playbackReporter
                                    failedPlaybackInstanceId = currentPlaybackInstanceId
                                    primaryVideoId
                                        ?.takeUnless {
                                            earlyStreamFailureInstanceId == currentPlaybackInstanceId &&
                                                failedPlayer.failureSource == AudioPlayerFailureSource.STREAM
                                        }?.let { it to currentPlaybackInstanceId }
                                }

                                fadingOut?.player -> {
                                    finishFadingOut()
                                    null
                                }

                                nextPlayer -> {
                                    failedReporter = nextPlaybackReporter
                                    failedPlaybackInstanceId = nextPlaybackInstanceId
                                    failedNextPlayer = true
                                    nextPlayer = null
                                    nextVideoId = null
                                    nextPlaybackResource = null
                                    nextPlaybackReporter = null
                                    nextExpectedCurrentInstanceId = 0L
                                    nextExpectedCurrentVideoId = null
                                    nextStartsPaused = false
                                    nextContinuous = false
                                    nextPlaybackInstanceId = 0L
                                    reportedNextPlayerFailure = true
                                    _playbackStateChanges.update { it + 1L }
                                    null
                                }

                                else -> {
                                    null
                                }
                            }
                        }
                    if (failedNextPlayer) failedPlayer.closeAsync()
                    failedReporter?.let { reporter ->
                        if (failedNextPlayer) {
                            reporter.onPlaybackStopped(failedPlaybackInstanceId, failedPositionMs)
                            retirePlaybackReporter(reporter)
                        } else {
                            reporter.onPlaybackInterrupted(failedPlaybackInstanceId, failedPositionMs)
                        }
                    }
                    if (failedPlayback != null) {
                        _streamError.emit("Audio stream failed")
                        _streamFailure.emit(
                            PlaybackFailure(
                                stage = "audio_stream",
                                message = "Audio stream failed",
                                cause = error,
                                sourceName = failedPlayer.failureSource?.name,
                                videoId = failedPlayback.first,
                                playbackInstanceId = failedPlayback.second,
                                sabrFailureKind = error.findSabrProtocolException()?.kind,
                                playbackPositionMs = failedPositionMs,
                                resumePlayback = resumePlayback,
                                isReportable = !error.isAudioOutputUnavailable(),
                                isMediaSourceFailure = failedPlayer.failureSource != AudioPlayerFailureSource.RENDERER,
                                shouldExcludePlaybackProfile = failedPlayer.failureSource == AudioPlayerFailureSource.STREAM,
                                category =
                                    when (failedPlayer.failureSource) {
                                        AudioPlayerFailureSource.DECODER -> {
                                            PlaybackFailureCategory.DECODER
                                        }

                                        AudioPlayerFailureSource.RENDERER -> {
                                            PlaybackFailureCategory.RENDERER
                                        }

                                        AudioPlayerFailureSource.STREAM -> {
                                            error.findSabrProtocolException()?.playbackFailureCategory()
                                                ?: PlaybackFailureClassifier.fromThrowable(error)
                                        }

                                        null -> {
                                            PlaybackFailureClassifier.fromThrowable(error)
                                        }
                                    },
                            ),
                        )
                        val resource = currentPlaybackResource.value
                        PlaybackEventLog.error(
                            PlaybackEventKind.STREAM,
                            "Audio stream failed for ${failedPlayback.first} at ${failedPositionMs}ms. ${PlaybackErrorMessages.describe(
                                error,
                            )}",
                            videoId = failedPlayback.first,
                            clientName = resource?.clientName,
                            profileId = resource?.profileId,
                            details =
                                playerLogDetails(
                                    mapOf(
                                        "failedPositionMs" to failedPositionMs.toString(),
                                        "resumePlayback" to resumePlayback.toString(),
                                    ),
                                ),
                            error = error,
                        )
                    }
                }
            },
        ).also {
            it.setPlaybackSpeed(_playbackSpeed.value)
            it.setPlaybackPitch(_playbackPitch.value)
            it.setAudioOutputEnabled(audioOutputEnabled)
            it.setPreferredDevice(preferredDevice)
        }

    private fun replacePrimaryPlayer(
        videoId: String,
        resource: PlaybackResource?,
        expectedPendingTransitionId: Long? = null,
        startPaused: Boolean,
    ): Pair<AudioPlayer, Long>? {
        var stoppedPlayback: Pair<Long, Long>? = null
        var previousPlayer: AudioPlayer? = null
        val replacement =
            synchronized(playerLock) {
                if (
                    expectedPendingTransitionId != null &&
                    currentPendingTransitionId != expectedPendingTransitionId
                ) {
                    return@synchronized null
                }
                stoppedPlayback = currentPlaybackInstanceId.takeIf { it > 0L }?.let { it to audioPlayer.getMeasuredCurrentPosition() }
                previousPlayer = audioPlayer
                pendingPlaybackIntent = !startPaused
                recoveryStates.remove(audioPlayer)
                audioPlayer =
                    createAudioPlayer().also {
                        it.videoEnabled = videoEnabled
                        it.videoFrameListener = videoFrameListener
                    }
                _currentPlaybackResource.value = resource
                activeAudioIsLocal = resource?.clientName == "local"
                transitionGain = 1f
                applyPlaybackGains()
                currentPlaybackInstanceId = playbackInstanceCounter.incrementAndGet()
                recoveryReportingFloor = null
                primaryVideoId = videoId
                currentPendingTransitionId = 0L
                audioPlayer to currentPlaybackInstanceId
            }
        if (replacement == null) return null
        previousPlayer?.closeAsync()
        stoppedPlayback?.let { (instanceId, positionMs) ->
            playbackReporter.onPlaybackStopped(instanceId, positionMs)
        }
        return replacement
    }

    private fun reportingPositionForSample(
        playbackInstanceId: Long,
        positionMs: Long,
    ): Long? {
        val floor = recoveryReportingFloor ?: return positionMs
        if (floor.playbackInstanceId != playbackInstanceId) {
            recoveryReportingFloor = null
            return positionMs
        }
        if (positionMs < floor.resumePositionMs) return null
        recoveryReportingFloor = null
        return positionMs
    }

    private fun AudioPlayer.prepareResource(
        resource: PlaybackResource,
        startPaused: Boolean,
        song: SongItem? = null,
        recoveryState: RecoveryState? = null,
        outputFormat: AudioOutputFormat? = null,
    ): Boolean {
        val state = recoveryState ?: RecoveryState()
        synchronized(playerLock) {
            recoveryStates[this] = state
            pendingRecoveryResources.remove(this)
            activeDirectRenewals.remove(this)
        }
        return playbackCompleteStream(resource)?.let { input ->
            prepareStream(input, resource.maximumDirectInputSize(), startPaused, outputFormat)
        } ?: resource.sabrInputStream()?.let { input ->
            prepareStream(input, resource.maximumSabrInputSize(), startPaused, outputFormat)
        } ?: resource.httpRangeInputStream(song, this, state)?.let { input ->
            prepareStream(input, resource.maximumDirectInputSize(), startPaused, outputFormat)
        } ?: prepareFile(resource.url, resource.headers, startPaused, outputFormat)
    }

    private fun PlaybackResource.httpRangeInputStream(
        song: SongItem?,
        owner: AudioPlayer,
        recoveryState: RecoveryState,
    ): HttpRangeInputStream? {
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) return null
        val mediaSize = contentLengthBytes?.takeIf { it > 0L } ?: return null
        // Native FFmpeg URL opening cannot reliably cancel; bound direct media through the HTTP stream.
        return HttpRangeInputStream(
            httpClient = mediaHttpClient,
            url = url,
            requestHeaders = headers,
            mediaSize = mediaSize,
            // Keep each ahead read small enough to finish while the decoder consumes its current range.
            chunkSize =
                (
                    rangeChunkSizeBytes
                        .takeIf { it > 0L }
                        ?: DEFAULT_HTTP_RANGE_CHUNK_BYTES
                ).coerceIn(1L, HTTP_AUDIO_READ_AHEAD_CHUNK_BYTES).toInt(),
            prefetchAhead = true,
            cacheCapture = playbackCacheCapture(this),
            renewUrl =
                song?.let { song ->
                    directStreamRenewal?.let { renew -> directUrlRenewal(this, song, owner, mediaSize, recoveryState, renew) }
                },
        )
    }

    private fun directUrlRenewal(
        initial: PlaybackResource,
        song: SongItem,
        owner: AudioPlayer,
        mediaSize: Long,
        recoveryState: RecoveryState,
        renew: suspend (PlaybackResource, SongItem, PlaybackRecoveryAction, () -> Unit) -> PlaybackResource?,
    ): suspend () -> Pair<String, Map<String, String>>? {
        var current = initial
        return renewal@{
            val nowMs = System.nanoTime() / 1_000_000L
            val positionMs = owner.getCurrentPosition()
            val category = PlaybackFailureCategory.CDN_FORBIDDEN
            val completion = CompletableDeferred<Unit>()
            val (previousBudget, reservedBudget, action) =
                synchronized(playerLock) {
                    if (recoveryStates[owner] !== recoveryState) return@renewal null
                    if (recoveryState.candidateAdmissionClosed && owner !== audioPlayer) return@renewal null
                    val previous = recoveryState.budget
                    val decision = recoveryState.decide(category, nowMs, current, positionMs, duringRecovery = false)
                    if (decision.action == PlaybackRecoveryAction.NONE) return@renewal null
                    val reserved = decision.budget.consumeRequest()
                    recoveryState.budget = reserved
                    recoveryState.admittedRenewals++
                    activeDirectRenewals[owner] = completion
                    Triple(previous, reserved, decision.action)
                }
            try {
                var configurationRefreshed = false
                val resolved =
                    try {
                        renew(current, song, action) { configurationRefreshed = true }
                    } catch (cancelled: CancellationException) {
                        synchronized(playerLock) {
                            if (!configurationRefreshed && recoveryState.budget === reservedBudget) recoveryState.budget = previousBudget
                        }
                        throw cancelled
                    }
                val replacement =
                    resolved?.takeIf {
                        it.videoId == current.videoId &&
                            (it.musicVideoId ?: it.videoId) == (current.musicVideoId ?: current.videoId)
                    } ?: return@renewal null
                val canContinueDirect =
                    replacement.sabrBootstrap == null && replacement.contentLengthBytes == mediaSize &&
                        current.itag != null && replacement.itag == current.itag &&
                        (
                            replacement.url.startsWith("http://", ignoreCase = true) ||
                                replacement.url.startsWith("https://", ignoreCase = true)
                        )
                // Point the slot of the player that owns this stream at the replacement, so reporting and recovery use it.
                val renewedResource =
                    synchronized(playerLock) {
                        if (activeDirectRenewals[owner] !== completion) return@renewal null
                        val attached =
                            when {
                                audioPlayer === owner -> _currentPlaybackResource.value
                                nextPlayer === owner -> nextPlaybackResource
                                else -> renewedResources[owner]
                            } ?: current
                        // A continuing decoder keeps reading the owner's video; only a fallback player may take fresh video.
                        val renewed =
                            if (attached.hasVideo &&
                                (canContinueDirect || !replacement.hasVideo || !attached.hasSameVideoSource(current)) &&
                                (attached.musicVideoId ?: attached.videoId) == (replacement.musicVideoId ?: replacement.videoId)
                            ) {
                                replacement.withVideoFrom(attached)
                            } else {
                                replacement
                            }
                        when {
                            !canContinueDirect -> {
                                val selected = if (nextPlayer === owner) nextPlaybackResource else _currentPlaybackResource.value
                                pendingRecoveryResources.getOrPut(owner) { ArrayDeque() }.addLast(renewed to selected)
                            }

                            audioPlayer === owner -> {
                                // A stopped player keeps its instance but must not republish the old resource.
                                if (currentPlaybackInstanceId > 0L && primaryVideoId == renewed.videoId) {
                                    _currentPlaybackResource.value = renewed
                                    renewedResources[owner] = renewed
                                }
                            }

                            else -> {
                                if (nextPlayer === owner) nextPlaybackResource = renewed
                                renewedResources[owner] = renewed
                            }
                        }
                        renewed
                    }
                if (!canContinueDirect) return@renewal null
                current = renewedResource
                current.url to current.headers
            } finally {
                synchronized(playerLock) {
                    recoveryState.admittedRenewals--
                    if (activeDirectRenewals[owner] === completion) activeDirectRenewals.remove(owner)
                    completion.complete(Unit)
                }
            }
        }
    }

    private fun PlaybackResource.hasSameVideoSource(other: PlaybackResource): Boolean =
        videoUrl == other.videoUrl && videoItag == other.videoItag && sabrVideoBootstrap == other.sabrVideoBootstrap &&
            musicVideoId == other.musicVideoId && musicVideoPositionMap == other.musicVideoPositionMap &&
            (videoClientName ?: clientName) == (other.videoClientName ?: other.clientName) &&
            (videoProfileId ?: profileId) == (other.videoProfileId ?: other.profileId) &&
            (videoHeaders ?: headers) == (other.videoHeaders ?: other.headers)

    // Caller holds playerLock. Video selected after [selected] replaces this recovery resource's video.
    private fun PlaybackResource.withVideoSelectedSince(selected: PlaybackResource?): PlaybackResource =
        _currentPlaybackResource.value
            ?.takeIf {
                it.hasVideo && it.videoId == videoId &&
                    (it.musicVideoId ?: it.videoId) == (musicVideoId ?: videoId) &&
                    selected?.hasSameVideoSource(it) != true
            }?.let { withVideoFrom(it) }
            ?: this

    private fun PlaybackResource.withVideoFrom(video: PlaybackResource): PlaybackResource =
        copy(
            videoUrl = video.videoUrl,
            videoHeaders = video.videoHeaders ?: video.headers,
            videoClientName = video.videoClientName ?: video.clientName,
            videoProfileId = video.videoProfileId ?: video.profileId,
            videoWidth = video.videoWidth,
            videoHeight = video.videoHeight,
            videoMimeType = video.videoMimeType,
            videoCodecs = video.videoCodecs,
            videoBitrate = video.videoBitrate,
            videoItag = video.videoItag,
            videoContentLengthBytes = video.videoContentLengthBytes,
            sabrVideoBootstrap = video.sabrVideoBootstrap,
            sabrVideoTokenSupplier = video.sabrVideoTokenSupplier ?: video.sabrTokenSupplier,
            onSabrVideoAttestationPending = video.onSabrVideoAttestationPending ?: video.onSabrAttestationPending,
            availableVideoHeights = video.availableVideoHeights,
            counterpartSource = video.counterpartSource,
            musicVideoId = video.musicVideoId,
            musicVideoPositionMap = video.musicVideoPositionMap,
        )

    private fun PlaybackResource.sabrInputStream(): SabrInputStream? {
        val bootstrap = sabrBootstrap ?: return null
        return SabrInputStream(
            mediaSize = bootstrap.contentLengthBytes ?: contentLengthBytes,
            expectedDurationMs = bootstrap.durationMs,
            streamFactory = { initialPlayerTimeMs, playbackPositionMs ->
                sabrAudioPlaybackChunks(
                    partialSegments = true,
                    httpClient = GlobalYouTube.client,
                    bootstrap = bootstrap,
                    tokenSupplier = sabrTokenSupplier,
                    onAttestationPending = onSabrAttestationPending,
                    playbackPositionMs = playbackPositionMs,
                    initialPlayerTimeMs = initialPlayerTimeMs,
                    logger = MetrolistInnerTubeLogger,
                )
            },
        )
    }

    fun createSabrVideoSource(resource: PlaybackResource): SeekableMediaSource? {
        val bootstrap = resource.sabrVideoBootstrap ?: return null
        if (bootstrap.selectedVideoFormat == null) return null
        return SabrInputStream(
            mediaSize = bootstrap.selectedVideoContentLengthBytes ?: resource.videoContentLengthBytes,
            streamFactory = { initialPlayerTimeMs, playbackPositionMs ->
                sabrVideoPlaybackChunks(
                    partialSegments = true,
                    httpClient = GlobalYouTube.client,
                    bootstrap = bootstrap,
                    playbackPositionMs = playbackPositionMs,
                    initialPlayerTimeMs = initialPlayerTimeMs,
                    logger = MetrolistInnerTubeLogger,
                    tokenSupplier = resource.sabrVideoTokenSupplier ?: resource.sabrTokenSupplier,
                    onAttestationPending = resource.onSabrVideoAttestationPending ?: resource.onSabrAttestationPending,
                )
            },
            seekPrerollMs = SabrInputStream.VIDEO_SEEK_PREROLL_MS,
        )
    }

    private fun PlaybackResource.maximumSabrInputSize(): Int =
        (sabrBootstrap?.contentLengthBytes ?: contentLengthBytes)
            ?.coerceIn(1L, Int.MAX_VALUE.toLong() - 8L)
            ?.toInt()
            ?: 1

    private fun PlaybackResource.maximumDirectInputSize(): Int =
        contentLengthBytes
            ?.coerceIn(1L, Int.MAX_VALUE.toLong() - 8L)
            ?.toInt()
            ?: 1

    private data class RecoveryReportingFloor(
        val playbackInstanceId: Long,
        val resumePositionMs: Long,
    )

    private class RecoveryState(
        var budget: PlaybackRecoveryBudget? = null,
    ) {
        var admittedRenewals = 0
        var candidateAdmissionClosed = false

        fun decide(
            category: PlaybackFailureCategory,
            nowMs: Long,
            resource: PlaybackResource?,
            positionMs: Long,
            duringRecovery: Boolean,
        ): PlaybackRecoveryDecision =
            PlaybackRecoveryPolicy
                .decide(
                    category,
                    (budget ?: PlaybackRecoveryBudget.starting(nowMs)).forPlaybackFailure(positionMs, nowMs, category, duringRecovery),
                    nowMs,
                    resource,
                    positionMs,
                ).also { budget = it.budget }
    }

    data class PlaybackPreloadToken(
        val generation: Long,
        val playerInstanceId: Long,
        val videoId: String,
    )

    private enum class WarmAlignmentResult {
        ALIGNED,
        CANCELLED,
        FAILED,
        NEEDS_HANDOFF_PAUSE,
    }

    companion object {
        private const val STALL_INDICATOR_MS = 1_000L
        private const val FADE_OUT_FRAME_MS = 16L
        private const val FADE_OUT_STALL_TIMEOUT_MS = 1_000L
        private const val DEFAULT_HTTP_RANGE_CHUNK_BYTES = 1_048_576L
        private const val HTTP_AUDIO_READ_AHEAD_CHUNK_BYTES = 524_288L
        private const val RELEASE_STATS_TIMEOUT_MS = 1_000L
        private const val RECOVERY_SEEK_TIMEOUT_MS = 15_000L
        private const val PRELOAD_SEEK_TIMEOUT_MS = 15_000L
        private const val PAUSED_HANDOFF_TIMEOUT_MS = 3_000L
        private const val WARM_REPLACEMENT_INITIAL_LEAD_MS = 1_000L
        private const val WARM_REPLACEMENT_MAX_LEAD_MS = 4_000L
        private const val MAX_WARM_ALIGNMENT_ATTEMPTS = 3
    }
}

internal fun boundedBufferedPosition(
    positionMs: Long,
    bufferedPositionMs: Long,
    durationMs: Long,
): Long = if (durationMs > 0L) maxOf(positionMs, bufferedPositionMs).coerceIn(0L, durationMs) else 0L

internal fun shouldRetryPlayback(
    playbackReady: Boolean,
    hasLoadFailure: Boolean,
): Boolean = !playbackReady || hasLoadFailure

internal fun shouldDeferSabrCache(
    songId: String,
    current: PlaybackResource?,
    currentInstanceId: Long,
    completedInstanceId: Long,
    preloaded: Boolean,
): Boolean =
    preloaded || (
        current?.isSabr == true && currentInstanceId != completedInstanceId &&
            (current.videoId == songId || current.musicVideoId == songId)
    )
