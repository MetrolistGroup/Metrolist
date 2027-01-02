package com.metrolist.android.playback

import android.app.AppOpsManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences
import androidx.media3.common.VideoSize
import androidx.media3.common.util.StuckPlayerException
import androidx.media3.common.util.Util
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.util.EventLogger
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ExtractorsFactory
import com.metrolist.android.App
import com.metrolist.android.BuildConfig
import com.metrolist.innertubex.extraction.generateClientPlaybackNonce
import com.metrolist.innertubex.extraction.strategy.PlaybackClientCatalog
import com.metrolist.innertubex.sabr.ExperimentalSabrApi
import com.metrolist.innertubex.sabr.findSabrProtocolException
import com.metrolist.shared.deviceconnect.DcLocalPlaybackState
import com.metrolist.shared.deviceconnect.DeviceConnectControllerClock
import com.metrolist.shared.equalizer.AudioSpectrumMeter
import com.metrolist.shared.equalizer.EqualizerProfiles
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isLive
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.network.OfflineModeDataSourceFactory
import com.metrolist.shared.playback.MusicQueue
import com.metrolist.shared.playback.MusicQueueSnapshot
import com.metrolist.shared.playback.PlaybackFailure
import com.metrolist.shared.playback.PlaybackFailureCategory
import com.metrolist.shared.playback.PlaybackFailureClassifier
import com.metrolist.shared.playback.PlaybackNetworkRecovery
import com.metrolist.shared.playback.PlaybackProgressTimeoutException
import com.metrolist.shared.playback.PlaybackProgressWatchdog
import com.metrolist.shared.playback.PlaybackRecoveryPolicy
import com.metrolist.shared.playback.PlaybackSeekSource
import com.metrolist.shared.playback.PlaybackStallAction
import com.metrolist.shared.playback.QueuePlaybackRequest
import com.metrolist.shared.playback.QueueRemoval
import com.metrolist.shared.playback.SeekableMediaSource
import com.metrolist.shared.playback.TokenlessStreamRenewal
import com.metrolist.shared.playback.YouTubePlaybackReporter
import com.metrolist.shared.playback.asManuallyAddedQueueItem
import com.metrolist.shared.playback.automix.AUTOMIX_ARM_LEAD_MS
import com.metrolist.shared.playback.automix.AutomixCache
import com.metrolist.shared.playback.automix.AutomixTransition
import com.metrolist.shared.playback.enqueueSongs
import com.metrolist.shared.playback.ffmpeg.DirectPlaybackCache
import com.metrolist.shared.playback.ffmpeg.HttpRangeInputStream
import com.metrolist.shared.playback.ffmpeg.SabrInputStream
import com.metrolist.shared.playback.findPlaybackHttpStatusCode
import com.metrolist.shared.playback.normalizationGain
import com.metrolist.shared.playback.playbackAudioQuality
import com.metrolist.shared.playback.playbackCrossfadeGains
import com.metrolist.shared.playback.playbackCrossfadeProgress
import com.metrolist.shared.playback.playbackFailureCategory
import com.metrolist.shared.playback.playbackOutputGain
import com.metrolist.shared.playback.songsShareAlbum
import com.metrolist.shared.settings.MixedPlaylists
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.ui.sound.MetroEasterEggState
import com.metrolist.shared.utils.normalizePlaybackTempo
import com.metrolist.shared.youtube.benchmark.PlaybackBenchmarkPlayer
import com.metrolist.shared.youtube.logging.MetrolistInnerTubeLogger
import com.metrolist.shared.youtube.playback.PlaybackBandwidthMeter
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLevel
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import com.metrolist.shared.youtube.playback.PlaybackResource
import com.metrolist.shared.youtube.playback.matchingLiveState
import com.metrolist.shared.youtube.playback.publisherPodcastDataSource
import com.metrolist.shared.youtube.playback.sabrAudioPlaybackChunks
import com.metrolist.shared.youtube.playback.sabrVideoPlaybackChunks
import com.metrolist.shared.youtube.playback.toPlaybackLogDetails
import com.metrolist.shared.youtube.playback.withClientPlaybackNonce
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.util.WeakHashMap
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

private const val PREPARATION_TIMEOUT_MS = 15_000L
private const val RELEASE_STATS_TIMEOUT_MS = 2_000L
private const val MUSIC_VIDEO_TAG = "MusicVideo"
private const val RESTART_CURRENT_ITEM_THRESHOLD_MS = 5_000L
private const val SWITCH_READY_BUFFER_MS = 500L
private const val CATCH_UP_LEAD_MS = 40L
private const val STARVED_BUFFER_MS = 1_000L
private const val FAILED_LOAD_STALL_MS = 2_000L
private const val STALL_DETAILS_DELAY_MS = 1_000L
private const val SWITCH_RETARGET_THRESHOLD_MS = 100L
private const val MAX_SWITCH_RETARGETS = 3
private const val STATE_UPDATE_INTERVAL_MS = 100L
private const val FADE_OUT_UPDATE_INTERVAL_MS = 20L
private const val FADE_OUT_STALL_TIMEOUT_MS = 1_000L

internal fun queuePlaybackSongToRetry(
    selectedSong: SongItem?,
    loadedSong: SongItem?,
    hasLoadedTrack: Boolean,
    trackChangePending: Boolean,
): SongItem? {
    val song = selectedSong ?: loadedSong ?: return null
    return song.takeIf { trackChangePending || !hasLoadedTrack || loadedSong?.id != song.id }
}

internal fun queuePlaybackRequestFlow() =
    MutableSharedFlow<QueuePlaybackRequest>(
        replay = 1,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

internal class PlaybackTransitionState {
    private val _pending = MutableStateFlow(false)
    private val _queuePending = MutableStateFlow(false)
    private val recoveryIds = mutableSetOf<Long>()

    val pending: StateFlow<Boolean> = _pending.asStateFlow()
    val queuePending: StateFlow<Boolean> = _queuePending.asStateFlow()
    val recovering: Boolean get() = recoveryIds.isNotEmpty()

    fun beginQueue() {
        _queuePending.value = true
        publish()
    }

    fun finishQueue() {
        _queuePending.value = false
        publish()
    }

    fun beginRecovery(transitionId: Long) {
        recoveryIds += transitionId
        publish()
    }

    fun finishRecovery(transitionId: Long) {
        recoveryIds -= transitionId
        publish()
    }

    fun clear() {
        _queuePending.value = false
        recoveryIds.clear()
        publish()
    }

    private fun publish() {
        _pending.value = _queuePending.value || recoveryIds.isNotEmpty()
    }
}

internal fun shouldRestartCurrentItem(
    playbackPositionMs: Long,
    currentQueueIndex: Int,
): Boolean = playbackPositionMs >= RESTART_CURRENT_ITEM_THRESHOLD_MS || currentQueueIndex <= 0

internal fun shouldWrapToLastItem(
    repeatAll: Boolean,
    playbackPositionMs: Long,
    currentQueueIndex: Int,
    lastQueueIndex: Int,
    isLive: Boolean = false,
): Boolean =
    repeatAll && currentQueueIndex == 0 && lastQueueIndex > 0 &&
        (isLive || playbackPositionMs < RESTART_CURRENT_ITEM_THRESHOLD_MS)

internal fun AndroidPlaybackPlayer.skipToPrevious(
    repeatAll: Boolean,
    resumePlayback: Boolean,
) {
    val lastIndex = songQueue.value.lastIndex
    if (shouldWrapToLastItem(
            repeatAll,
            currentPosition.value,
            currentMediaItemIndex.value,
            lastIndex,
            isLive = currentSong.value?.isLive == true,
        )
    ) {
        skipToQueueItem(lastIndex, resumePlayback = resumePlayback, backward = true)
    } else {
        skipToPrevious(resumePlayback)
    }
}

internal fun MusicQueue.selectFirstIfUnselected(): Boolean {
    if (currentSong() != null || items.value.isEmpty()) return false
    skipTo(0)
    return true
}

internal fun shouldRequestQueueCurrent(
    currentSong: SongItem?,
    queueSong: SongItem,
    pendingSong: SongItem?,
): Boolean = currentSong == null || (currentSong !== queueSong && pendingSong !== queueSong)

internal fun catchUpPlaybackPosition(
    requestedPositionMs: Long,
    sourcePositionAtPrepareMs: Long,
    sourcePositionNowMs: Long,
): Long = (requestedPositionMs + sourcePositionNowMs - sourcePositionAtPrepareMs).coerceAtLeast(0L)

internal fun shouldRetargetWarmedReplacement(
    targetPositionMs: Long,
    replacementPositionMs: Long,
    isPlaying: Boolean,
): Boolean = abs(targetPositionMs - replacementPositionMs) > if (isPlaying) SWITCH_RETARGET_THRESHOLD_MS else 0L

internal fun warmReplacementCatchUpSpeed(sourceSpeed: Float): Float = (sourceSpeed * 2f).coerceAtLeast(0.5f)

internal enum class WarmReplacementAction { RETARGET, CATCH_UP, DRAIN, WAIT_FOR_SOURCE, WAIT, COMMIT, FAILED }

internal fun warmReplacementAction(
    targetPositionMs: Long,
    replacementPositionMs: Long,
    sourcePlaying: Boolean,
    candidateReady: Boolean,
    candidatePlaying: Boolean,
    buffered: Boolean,
    retargets: Int,
    sourceSeekPending: Boolean = false,
    preservePosition: Boolean = false,
    catchUpAudioDrained: Boolean = true,
    catchingUp: Boolean = false,
): WarmReplacementAction {
    if (!catchUpAudioDrained) return WarmReplacementAction.DRAIN
    if (!candidateReady) return WarmReplacementAction.WAIT
    // Without a lead, draining the faster audio can leave the replacement a few milliseconds behind and restart the catch-up.
    if (catchingUp && sourcePlaying && !sourceSeekPending && replacementPositionMs < targetPositionMs + CATCH_UP_LEAD_MS) {
        return WarmReplacementAction.CATCH_UP
    }
    if (shouldRetargetWarmedReplacement(targetPositionMs, replacementPositionMs, sourcePlaying) ||
        (preservePosition && replacementPositionMs < targetPositionMs)
    ) {
        if (preservePosition && sourcePlaying && replacementPositionMs > targetPositionMs && !sourceSeekPending) {
            return WarmReplacementAction.WAIT_FOR_SOURCE
        }
        if (!sourcePlaying || retargets == 0 || sourceSeekPending) {
            return if (retargets < MAX_SWITCH_RETARGETS) WarmReplacementAction.RETARGET else WarmReplacementAction.FAILED
        }
        return if (targetPositionMs > replacementPositionMs) WarmReplacementAction.CATCH_UP else WarmReplacementAction.WAIT_FOR_SOURCE
    }
    return if ((!sourcePlaying || candidatePlaying) && buffered) WarmReplacementAction.COMMIT else WarmReplacementAction.WAIT
}

internal fun shouldEnableVideoTrack(
    hasVideo: Boolean,
    preserveWarmTrack: Boolean,
    hasSurface: Boolean,
): Boolean = hasVideo && (preserveWarmTrack || hasSurface)

internal fun shouldEnableVideoTrackAfterWarmup(
    hasVideo: Boolean,
    hasSurface: Boolean,
    keepVideoTrackForTransition: Boolean = false,
): Boolean = hasVideo && (hasSurface || keepVideoTrackForTransition)

internal enum class AndroidPlaybackPlayerRole(
    val handlesAudioFocus: Boolean,
) {
    PRIMARY(true),
    SECONDARY(false),
}

// Users who deny the take-audio-focus app op to mix with other apps could play in v13. Media3 refuses to play
// when the focus request fails, so skip its focus handling only when the configured op mode itself is denied
// (using the raw check so MODE_FOREGROUND is not misread as MODE_IGNORED during background startup).
internal fun appMayTakeAudioFocus(context: Context): Boolean =
    runCatching {
        val appOps = context.getSystemService(AppOpsManager::class.java) ?: return true
        val mode =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
                appOps.checkOpRawNoThrow(OPSTR_TAKE_AUDIO_FOCUS, Process.myUid(), context.packageName, null)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                @Suppress("DEPRECATION")
                appOps.unsafeCheckOpRawNoThrow(OPSTR_TAKE_AUDIO_FOCUS, Process.myUid(), context.packageName)
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(OPSTR_TAKE_AUDIO_FOCUS, Process.myUid(), context.packageName)
            }
        mode != AppOpsManager.MODE_IGNORED && mode != AppOpsManager.MODE_ERRORED
    }.getOrDefault(true)

private const val OPSTR_TAKE_AUDIO_FOCUS = "android:take_audio_focus"

internal fun transferPlaybackAudioFocus(
    retirePrimary: () -> Unit,
    enablePromotedPlayer: () -> Unit,
) {
    retirePrimary()
    enablePromotedPlayer()
}

internal fun replaceAudioOutput(
    outgoing: Player,
    incoming: Player,
    releaseOutgoing: () -> Unit,
    promoteIncoming: () -> Unit,
) {
    incoming.volume = 0f
    outgoing.volume = 0f
    outgoing.pause()
    // Volume and pause messages use separate playback threads; release must finish before unmuting.
    releaseOutgoing()
    promoteIncoming()
}

internal fun cancelSecondaryPlayback(
    detachPlayer: () -> Unit,
    closeSources: () -> Unit,
    stopReporting: () -> Unit,
    releasePlayer: () -> Unit,
) {
    detachPlayer()
    closeSources()
    stopReporting()
    releasePlayer()
}

internal fun effectivePlaybackVolume(
    userVolume: Float,
    audioOutputEnabled: Boolean,
): Float = if (audioOutputEnabled) userVolume else 0f

@OptIn(ExperimentalSabrApi::class)
class ExoPlaybackPlayer(
    context: Context,
    private val onPlaybackCommand: () -> Unit = {},
    private val onAudioFocusLost: () -> Unit = {},
    private val isVideoTransitionPending: () -> Boolean = { false },
    private val isCasting: () -> Boolean = { false },
    private val sabrPlaybackCache: SabrPlaybackCache = SabrPlaybackCache(),
    private val carConnected: StateFlow<Boolean> = MutableStateFlow(false),
) : AndroidPlaybackPlayer {
    private val context = context.applicationContext
    private val startup = (this.context as App).startup

    // The Android Auto connection provider only exists on phones, so native car builds are checked directly.
    private val isAutomotive = this.context.packageManager.hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE)
    private val powerManager = this.context.getSystemService(PowerManager::class.java)
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())

    // Not tied to scope, so events queued during release() still reach the log.
    private val diagnosticScope = CoroutineScope(Dispatchers.IO.limitedParallelism(1) + SupervisorJob())
    private val playbackReporters = linkedSetOf<YouTubePlaybackReporter>()
    private var playbackReporter =
        YouTubePlaybackReporter.create(scope, GlobalYouTubeRepository.instance).also(playbackReporters::add)
    private val queue = MusicQueue()
    private val playbackAudioAttributes =
        AudioAttributes
            .Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()
    private val silenceSupport = mutableMapOf<ExoPlayer, SilenceSkippingSupport>()
    private val normalizationProcessors = WeakHashMap<ExoPlayer, NormalizationAudioProcessor>()
    private val spliceProcessors = WeakHashMap<ExoPlayer, AutomixSpliceAudioProcessor>()

    override var mixingOrigin by mutableStateOf<String?>(null)

    private fun isMixQueue(): Boolean = mixingOrigin?.let(MixedPlaylists::isMixed) == true

    /** The preload that starts where an armed Automix splice hands over. */
    private var automixToken: AndroidPlaybackPlayer.PlaybackPreloadToken? = null

    private var automixHandoffMs = C.TIME_UNSET
    private var automixTransition: AutomixTransition? = null
    private var automixOutgoingKey: Long? = null
    private val audioTrackConfigurations = WeakHashMap<ExoPlayer, AudioTrackConfig>()

    // Media3 hides a load error for as long as unplayed samples sit in an output that is too empty to start.
    private val failedLoads = WeakHashMap<ExoPlayer, FailedLoad>()
    private var lastOutputSample: OutputSample? = null
    private var stalledOutputPositionMs: Long? = null
    private val playerInstanceIds = WeakHashMap<Player, Long>()
    private val pendingVolumeLogs = mutableMapOf<Player, Job>()
    private val systemAudioEffects = SystemAudioEffects(this.context)
    private var exo = createPlayer()
    private val _playbackState = MutableStateFlow(exo.playbackState)
    private val tempoPitchLock = Any()
    private val eventLogger = EventLogger(MUSIC_VIDEO_TAG)
    private val forwardedPlayerListeners = linkedSetOf<Player.Listener>()
    private var preferredAudioDevice: AudioDeviceInfo? = null

    // Some devices fail offloaded writes mid-track; keep offload off until the system build changes.
    private var offloadFailed = Settings.shared.audioOffloadFailedBuild == Build.FINGERPRINT
    private val offloadSleepStallTracker = OffloadSleepStallTracker()
    private val sleepingForOffloadState = MutableStateFlow(false)
    private val progressWatchdog = PlaybackProgressWatchdog()
    private var audioOutputEnabled = true
    private var outputRecoveryState = AudioOutputRecoveryState()
    private val a2dpMonitor = BluetoothA2dpMonitor(this.context) { maybeRecoverAudioOutput(a2dpStateChanged = true) }

    // Cars only route media audio from the app holding focus, so a car overrides mixing.
    private fun wantsAudioFocus() = !Settings.shared.playAlongsideOtherApps || isAutomotive || carConnected.value

    private fun shouldHandleAudioFocus() = wantsAudioFocus() && appMayTakeAudioFocus(context)

    private fun createPlayer(
        bufferForPlaybackMs: Int = 750,
        bufferForPlaybackAfterRebufferMs: Int = 2_000,
        role: AndroidPlaybackPlayerRole = AndroidPlaybackPlayerRole.PRIMARY,
        sharedAudioSessionId: Int? = null,
    ): ExoPlayer {
        // In a Mix the sink can already be playing the next song while the main thread still owns the old one.
        lateinit var splice: AutomixSpliceAudioProcessor
        val normalization =
            NormalizationAudioProcessor { if (splice.mixing) it.normalizationGain() else it.normalizationGain().coerceAtLeast(1f) }
        splice = AutomixSpliceAudioProcessor(normalization).apply { mixing = isMixQueue() }
        lateinit var createdPlayer: ExoPlayer
        var routeObserved = false
        val silence =
            SilenceSkippingSupport(
                context,
                normalization,
                splice = splice,
                onAudioOutputEvent = { event, details ->
                    scope.launch {
                        recordPlaybackState(
                            "Android audio output $event.",
                            details,
                            outputPlayer = createdPlayer,
                        )
                        // Media3 silently replaces a stalled offloaded track, and the replacement can stay mute.
                        // Any player's stall counts: offload is per build, and the player may have been swapped since.
                        if (event == "offload_stalled") {
                            markOffloadFailed(outputOffloaded = true)
                            updateOffloadPreferences(exo)
                            nextPlayer?.let { updateOffloadPreferences(it) }
                        }
                    }
                },
                onOutputSignal = { signal ->
                    scope.launch {
                        if (createdPlayer === exo) {
                            val initialRoute = !routeObserved
                            if (signal.routeId != null) routeObserved = true
                            maybeRecoverAudioOutput(if (initialRoute) signal.copy(initialRoute = true) else signal)
                        }
                    }
                },
            )
        silence.renderersFactory.setEnableAudioOutputPlaybackParameters(Settings.shared.audioTrackPlaybackParams)
        val handleAudioFocus = role.handlesAudioFocus && shouldHandleAudioFocus()
        return ExoPlayer
            .Builder(context)
            .setRenderersFactory(silence.renderersFactory)
            .setLoadControl(createPlaybackLoadControl(bufferForPlaybackMs, bufferForPlaybackAfterRebufferMs))
            .setAudioAttributes(playbackAudioAttributes, handleAudioFocus)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
            .apply {
                createdPlayer = this
                // Media3 allocates new sessions on its playback thread.
                if (sharedAudioSessionId != null && sharedAudioSessionId > 0) setAudioSessionId(sharedAudioSessionId)
                setHandleAudioBecomingNoisy(true)
                repeatMode =
                    if (role == AndroidPlaybackPlayerRole.PRIMARY && repeatOneEnabled) {
                        Player.REPEAT_MODE_ONE
                    } else {
                        Player.REPEAT_MODE_OFF
                    }
                normalizationProcessors[this] = normalization
                spliceProcessors[this] = splice
                silenceSupport[this] = silence
                silence.attach(this)
                val player = this
                PlaybackEventLog.info(
                    PlaybackEventKind.PLAYER,
                    "Android player created.",
                    details =
                        mapOf(
                            "playerId" to Integer.toHexString(System.identityHashCode(player)),
                            "playerRole" to role.name,
                            "handleAudioFocus" to handleAudioFocus.toString(),
                        ),
                )
                addListener(
                    object : Player.Listener {
                        private var lastVolume = player.volume

                        override fun onVolumeChanged(volume: Float) {
                            val muteChanged = (lastVolume == 0f) != (volume == 0f)
                            lastVolume = volume
                            if (muteChanged) {
                                pendingVolumeLogs.remove(player)?.cancel()
                                recordPlayerOutput(player, "volume")
                            } else if (player !in pendingVolumeLogs) {
                                pendingVolumeLogs[player] =
                                    scope.launch {
                                        delay(500L.milliseconds)
                                        pendingVolumeLogs.remove(player)
                                        recordPlayerOutput(player, "volume")
                                    }
                            }
                        }

                        override fun onEvents(
                            player: Player,
                            events: Player.Events,
                        ) {
                            if (events.containsAny(
                                    Player.EVENT_PLAY_WHEN_READY_CHANGED,
                                    Player.EVENT_IS_PLAYING_CHANGED,
                                    Player.EVENT_PLAYBACK_STATE_CHANGED,
                                    Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
                                )
                            ) {
                                pendingVolumeLogs.remove(player)?.cancel()
                                val changes =
                                    buildList {
                                        if (events.contains(
                                                Player.EVENT_PLAY_WHEN_READY_CHANGED,
                                            )
                                        ) {
                                            add(if (player.playWhenReady) "play" else "pause")
                                        }
                                        if (events.contains(
                                                Player.EVENT_IS_PLAYING_CHANGED,
                                            )
                                        ) {
                                            add(if (player.isPlaying) "started" else "stopped")
                                        }
                                        if (events.contains(Player.EVENT_VOLUME_CHANGED)) add("volume")
                                        if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)) add("state")
                                        if (events.contains(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED)) add("speed")
                                    }
                                recordPlayerOutput(player, changes.joinToString(" "))
                            }
                        }
                    },
                )
                addAnalyticsListener(
                    object : AnalyticsListener {
                        override fun onAudioTrackInitialized(
                            eventTime: AnalyticsListener.EventTime,
                            audioTrackConfig: AudioTrackConfig,
                        ) {
                            audioTrackConfigurations[player] = audioTrackConfig
                            if (player === exo) {
                                recordPlaybackState("Android AudioTrack initialized.")
                            } else {
                                recordPlayerOutput(player, "AudioTrack initialized")
                            }
                        }

                        override fun onAudioTrackReleased(
                            eventTime: AnalyticsListener.EventTime,
                            audioTrackConfig: AudioTrackConfig,
                        ) {
                            if (player === exo) {
                                recordPlaybackState("Android AudioTrack released.")
                            } else {
                                recordPlayerOutput(player, "AudioTrack released")
                            }
                            audioTrackConfigurations.remove(player)
                        }

                        override fun onLoadStarted(
                            eventTime: AnalyticsListener.EventTime,
                            loadEventInfo: LoadEventInfo,
                            mediaLoadData: MediaLoadData,
                            retryCount: Int,
                        ) {
                            if (failedLoads[player]?.windowIndex == eventTime.windowIndex) failedLoads.remove(player)
                        }

                        override fun onLoadError(
                            eventTime: AnalyticsListener.EventTime,
                            loadEventInfo: LoadEventInfo,
                            mediaLoadData: MediaLoadData,
                            error: IOException,
                            wasCanceled: Boolean,
                        ) {
                            if (!wasCanceled) return
                            failedLoads[player] = FailedLoad(error, eventTime.windowIndex)
                            PlaybackEventLog.warn(
                                PlaybackEventKind.PLAYER,
                                "Android media load failed.",
                                videoId = player.currentMediaItem?.mediaId,
                                details =
                                    mapOf(
                                        "playerId" to Integer.toHexString(System.identityHashCode(player)),
                                        "windowIndex" to eventTime.windowIndex.toString(),
                                        "playbackPositionMs" to player.currentPosition.coerceAtLeast(0L).toString(),
                                        "bufferedPositionMs" to player.bufferedPosition.coerceAtLeast(0L).toString(),
                                    ),
                                error = error,
                            )
                        }
                    },
                )
            }
    }

    private fun releasePlayer(player: ExoPlayer) {
        spliceProcessors.remove(player)?.disarm()
        pendingVolumeLogs.remove(player)?.cancel()
        failedLoads.remove(player)
        recordPlayerOutput(player, "release requested")
        systemAudioEffects.detach(player)
        silenceSupport.remove(player)?.close()
        player.release()
        recordPlayerOutput(player, "released")
        if (player !== exo && exo in silenceSupport) updateOffloadPreferences(exo)
    }

    private fun recordPlayerOutput(
        player: Player,
        action: String,
    ) {
        PlaybackEventLog.info(
            PlaybackEventKind.PLAYER,
            "Android player output $action.",
            videoId = player.currentMediaItem?.mediaId,
            details =
                mapOf(
                    "playerId" to Integer.toHexString(System.identityHashCode(player)),
                    "primaryPlayerId" to playerId(),
                    "playbackInstanceId" to (playerInstanceIds[player]?.toString() ?: "preparing"),
                    "activePlaybackInstanceId" to currentInstance.toString(),
                    "playerRole" to
                        when (player) {
                            exo -> "primary"
                            nextPlayer -> "crossfade"
                            else -> "replacement"
                        },
                    "playWhenReady" to player.playWhenReady.toString(),
                    "isPlaying" to player.isPlaying.toString(),
                    "playerVolume" to player.volume.toString(),
                    "playbackPositionMs" to player.currentPosition.toString(),
                    "playbackSpeed" to player.playbackParameters.speed.toString(),
                    "playerState" to playbackStateName(player.playbackState),
                ),
        )
    }

    private val instanceCounter = AtomicLong()
    private var eofInstance = 0L
    private var lastEofInstance = 0L
    private var currentResource: PlaybackResource? = null

    private data class PromotedQueueOccurrence(
        val entryKey: Long,
        val playbackInstance: Long,
        val requestGeneration: Long,
    )

    private var preloadedQueueOccurrence: PromotedQueueOccurrence? = null
    private val playbackInstanceIdState = MutableStateFlow(0L)
    override val playbackInstanceId = playbackInstanceIdState.asStateFlow()
    private var currentInstance: Long
        get() = playbackInstanceIdState.value
        set(value) {
            playbackInstanceIdState.value = value
            if (value > 0L) playerInstanceIds[exo] = value
        }
    private var recoveryReportingFloor: RecoveryReportingFloor? = null

    private var minimumPositionMs = 0L
    private var currentSongValue: SongItem? = null
    private var activeAudioSource: SeekableMediaSource? = null
    private var activeMediaSource: MediaSource? = null
    private var activeVideoSourcePrepared = false
    private var activeVideoSource: SeekableMediaSource? = null
        set(value) {
            field = value
            activeVideoSourcePrepared = false
        }
    private var nextPlayer: ExoPlayer? = null
    private var nextPlaylistIndex = C.INDEX_UNSET
    private var nextPlaylistQueueEntryKey: Long? = null
    private var nextPlaylistSong: SongItem? = null
    private var nextPlaylistSourceSong: SongItem? = null
    private var nextPlaylistPreviousPositionMs: Long? = null
    private var nextPlaylistFailure: ((Throwable) -> Unit)? = null
    private var nextAudioSource: SeekableMediaSource? = null
    private var nextVideoSource: SeekableMediaSource? = null
    private var nextMediaSource: MediaSource? = null
    private var nextResource: PlaybackResource? = null
    private var nextToken: AndroidPlaybackPlayer.PlaybackPreloadToken? = null
    private var nextExpectedCurrentInstanceId = 0L
    private var nextExpectedCurrentVideoId: String? = null
    private var nextStarted = false
    private var nextHeldAtStart = false
    private var nextFailed = false
    private var nextPlaybackReporter: YouTubePlaybackReporter? = null
    private var nextPlayerListener: Player.Listener? = null
    private var nextProgressJob: Job? = null
    private var nextGeneration = 0L

    // The previous main player while it fades out under the promoted incoming track.
    private class FadingOutPlayer(
        val player: ExoPlayer,
        val songId: String?,
        val reporter: YouTubePlaybackReporter,
        val instanceId: Long,
        val resource: PlaybackResource?,
        val audioSource: SeekableMediaSource?,
        val startPositionMs: Long,
        val endPositionMs: Long,
    ) {
        var gain = 1f
        var job: Job? = null
        var lastProgressPositionMs = startPositionMs
        var stalledSinceMs: Long? = null

        // Wall time the tail spent playing since promotion; buffering and silence-skip seeks add nothing.
        private var playedMs = 0L
        private var playingSinceMs: Long? = null

        // Rendering changes are applied when they happen, so buffering that starts between fade ticks adds nothing.
        private val renderingListener =
            object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) = setRendering(isPlaying)

                // The tail gives up audio focus at promotion, so a loss still in flight for that request is not its own;
                // a real loss reaches the promoted player, which ends the tail.
                override fun onPlayWhenReadyChanged(
                    playWhenReady: Boolean,
                    reason: Int,
                ) {
                    if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS) player.playWhenReady = true
                }
            }

        fun startSampling() {
            setRendering(player.isPlaying)
            player.addListener(renderingListener)
        }

        @Synchronized
        private fun setRendering(rendering: Boolean) {
            playedMs()
            if (!rendering) {
                playingSinceMs = null
            } else if (playingSinceMs == null) {
                playingSinceMs = SystemClock.elapsedRealtime()
            }
        }

        /** Played time up to this moment, including the interval since the last tick. */
        @Synchronized
        fun playedMs(): Long {
            val nowMs = SystemClock.elapsedRealtime()
            playingSinceMs?.let {
                playedMs += (nowMs - it).coerceAtLeast(0L)
                playingSinceMs = nowMs
            }
            return playedMs
        }

        @Synchronized
        fun stopSampling(): Long {
            player.removeListener(renderingListener)
            playedMs()
            playingSinceMs = null
            return playedMs
        }

        fun positionMs(): Long = player.currentPosition.coerceAtLeast(0L)
    }

    // Device Connect toggles reporting off the main thread and reads the tail's reporter.
    @Volatile
    private var fadingOut: FadingOutPlayer? = null
        set(value) {
            field = value
            fadingOutSongIdState.value = value?.songId
        }
    private val fadingOutSongIdState = MutableStateFlow<String?>(null)
    override val fadingOutSongId: StateFlow<String?> = fadingOutSongIdState.asStateFlow()

    override fun fadingOutPlayedSampler(songId: String): (() -> Long)? =
        fadingOut?.takeIf { it.songId == songId }?.let { tail -> tail::playedMs }

    private var requestCounter = 0L
    private var repeatOneEnabled = false
    private val _repeatLoopCount = MutableStateFlow(0L)
    override val repeatLoopCount: StateFlow<Long> = _repeatLoopCount.asStateFlow()
    private var playbackRecoveryCounter = 0L
    private var pendingNetworkRecovery: PlaybackFailure? = null
    private var failedBufferPositionMs = 0L
    private var queueTrackChangePending = false
    private var speculativeQueueReplacementPreparation = false
    private var controllerClock: DeviceConnectControllerClock? = null
    private var progressJob: Job? = null
    private var lastReportingSampleAtMs = Long.MIN_VALUE
    private var lastReportedInstance = 0L
    private var liveSessionStartElapsedRealtimeMs = 0L
    private var liveSessionAccumulatedMs = 0L

    private var sleepTimerGain = 1f
    private var transitionGain = 1f
    private var nextTransitionGain = 0f

    private val _currentSong = MutableStateFlow<SongItem?>(null)
    private val _isPlaying = MutableStateFlow(false)
    private val _wantsPlayback = MutableStateFlow(false)
    private val _playbackSuppressionReason = MutableStateFlow(Player.PLAYBACK_SUPPRESSION_REASON_NONE)
    private val _volume = MutableStateFlow(1f)
    private val displayVolumeState = MutableStateFlow(_volume.value)
    private val _playbackSpeed = MutableStateFlow(1f)
    private val _playbackPitch = MutableStateFlow(1f)
    private val _currentPosition = MutableStateFlow(0L)
    private val _bufferedPosition = MutableStateFlow(0L)
    private val _duration = MutableStateFlow(0L)
    private val _currentPlaybackResource = MutableStateFlow<PlaybackResource?>(null)
    private val playbackTransitions = PlaybackTransitionState()
    private val _loadError = MutableStateFlow<String?>(null)
    private val queuePlaybackRequestsState = queuePlaybackRequestFlow()
    private val onEOFPlaybackInstanceState = MutableSharedFlow<Long>(extraBufferCapacity = 1)
    private val streamFailureState = MutableSharedFlow<AndroidPlaybackRecoveryRequest>(extraBufferCapacity = 1)
    override val currentSong: StateFlow<SongItem?> = _currentSong.asStateFlow()
    override val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()
    override val wantsPlayback: Boolean get() = controllerClock?.playback?.playing ?: exo.playWhenReady

    override fun setExternalReportingEnabled(enabled: Boolean) {
        playbackReporter.setReportingEnabled(enabled)
        // A fading-out song was current until promotion, so it stops reporting along with the current one.
        fadingOut?.reporter?.setReportingEnabled(enabled)
    }

    override val wantsPlaybackState: StateFlow<Boolean> = _wantsPlayback.asStateFlow()
    override val playbackSuppressionReason: StateFlow<Int> = _playbackSuppressionReason.asStateFlow()
    override val volume: StateFlow<Float> = displayVolumeState.asStateFlow()
    override val localVolume: StateFlow<Float> get() = _volume
    override val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()
    override val playbackPitch: StateFlow<Float> = _playbackPitch.asStateFlow()
    override val currentPosition: StateFlow<Long> = _currentPosition.asStateFlow()
    override val nextPlaybackPositionMs: Long
        get() = nextPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L
    override val nextPlaybackDurationMs: Long
        get() = nextPlayer?.duration?.takeIf { it >= 0L } ?: 0L
    override val isNextPlaybackRendering: Boolean
        get() = nextPlayer?.isPlaying == true
    override val canFadeOutAfterPromotion: Boolean
        get() =
            nextPlaylistIndex == C.INDEX_UNSET &&
                !Settings.shared.videoViewerVisible &&
                activeVideoSource == null && activeVideoSurface == null &&
                nextVideoSource == null && nextResource?.hasVideo != true
    override val bufferedPosition: StateFlow<Long> = _bufferedPosition.asStateFlow()
    override val duration: StateFlow<Long> = _duration.asStateFlow()
    override val currentPlaybackResource: StateFlow<PlaybackResource?> = _currentPlaybackResource.asStateFlow()
    override val playbackStateFlow: StateFlow<Int> = _playbackState.asStateFlow()
    override val playbackTransitionPending: StateFlow<Boolean> = playbackTransitions.pending
    override val queueRequestPending: StateFlow<Boolean> = playbackTransitions.queuePending
    override val songQueue: StateFlow<List<SongItem>> = queue.songs
    override val queueSnapshots: StateFlow<MusicQueueSnapshot> = queue.snapshots
    override val queueState = queue.state
    override val currentMediaItemIndex: StateFlow<Int> = queue.currentIndex
    override val queuePlaybackRequests: SharedFlow<QueuePlaybackRequest> = queuePlaybackRequestsState
    override val latestQueuePlaybackRequestId: Long get() = requestCounter
    override val onEOFPlaybackInstance: SharedFlow<Long> = onEOFPlaybackInstanceState
    override val streamFailure: SharedFlow<AndroidPlaybackRecoveryRequest> = streamFailureState
    override val shuffleEnabled: StateFlow<Boolean> = queue.shuffleEnabled
    override val currentPlaybackInstanceId: Long get() = currentInstance
    override val playbackCompletedAtEof: Boolean get() = currentInstance != 0L && lastEofInstance == currentInstance
    override val loadError: StateFlow<String?> = _loadError.asStateFlow()
    override var videoEnabled = false
    override var videoFrameListener: ((Any) -> Unit)? = null

    private lateinit var playbackListener: Player.Listener

    private fun createPlaybackListener(source: ExoPlayer): Player.Listener =
        object : Player.Listener {
            override fun onPlayWhenReadyChanged(
                playWhenReady: Boolean,
                reason: Int,
            ) {
                if (source !== exo || controllerClock != null) return
                // Media3 keeps focus while paused, so this also reports another app that starts playing during a pause.
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS) onAudioFocusLost()
                syncNextPlayback()
                _wantsPlayback.value = playWhenReady
                recordPlaybackState("Android playback intent changed.", mapOf("playWhenReadyReason" to reason.toString()))
            }

            override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
                if (source !== exo || controllerClock != null) return
                if (playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS) onAudioFocusLost()
                syncNextPlayback()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (source !== exo || controllerClock != null) return
                _isPlaying.value = isPlaying
                sabrPlaybackCache.setPlaying(isPlaying)
                recordPlaybackState("Android audio rendering changed.")
                val isLive = currentResource?.isLive == true || currentSongValue?.isLive == true || exo.isCurrentMediaItemLive
                if (isLive) {
                    val now = SystemClock.elapsedRealtime()
                    if (isPlaying) {
                        liveSessionStartElapsedRealtimeMs = now
                    } else if (liveSessionStartElapsedRealtimeMs > 0L) {
                        liveSessionAccumulatedMs += (now - liveSessionStartElapsedRealtimeMs).coerceAtLeast(0L)
                        liveSessionStartElapsedRealtimeMs = 0L
                    }
                }
                Timber.tag(MUSIC_VIDEO_TAG).d(
                    "playing changed player=%s instance=%d videoId=%s hasVideo=%s playing=%s positionMs=%d",
                    playerId(),
                    currentInstance,
                    currentResource?.videoId,
                    currentResource?.hasVideo,
                    isPlaying,
                    exo.currentPosition.coerceAtLeast(0L),
                )
            }

            override fun onEvents(
                player: Player,
                events: Player.Events,
            ) {
                if (source !== exo || player !== source || controllerClock != null) return
                _wantsPlayback.value = player.playWhenReady
                _playbackSuppressionReason.value = player.playbackSuppressionReason
                updateProgressState(reportSample = false)
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (source !== exo || controllerClock != null) return
                PlaybackEventLog.info(
                    PlaybackEventKind.PLAYER,
                    "Android native position discontinuity.",
                    videoId = currentResource?.videoId,
                    details =
                        mapOf(
                            "playbackInstanceId" to currentInstance.toString(),
                            "queueRequestId" to latestQueuePlaybackRequestId.toString(),
                            "playerId" to Integer.toHexString(System.identityHashCode(source)),
                            "reason" to reason.toString(),
                            "fromPositionMs" to oldPosition.positionMs.toString(),
                            "toPositionMs" to newPosition.positionMs.toString(),
                        ),
                )
                if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION &&
                    nextPlaylistIndex != C.INDEX_UNSET && newPosition.mediaItemIndex == nextPlaylistIndex
                ) {
                    val completedInstance = currentInstance
                    nextPlaylistPreviousPositionMs = oldPosition.positionMs.coerceAtLeast(0L)
                    removeFinishedPlaylistItems()
                    if (currentInstance == completedInstance) completePlaybackAtEof(oldPosition.positionMs.coerceAtLeast(0L))
                } else if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION &&
                    repeatOneEnabled &&
                    oldPosition.mediaItemIndex == newPosition.mediaItemIndex &&
                    newPosition.mediaItemIndex != nextPlaylistIndex
                ) {
                    val previousInstance = currentInstance
                    val endPositionMs = oldPosition.positionMs.coerceAtLeast(0L)
                    if (previousInstance > 0L) {
                        playbackReporter.onPlaybackEnded(previousInstance, endPositionMs)
                    }
                    currentResource = currentResource?.withClientPlaybackNonce(generateClientPlaybackNonce())
                    _currentPlaybackResource.value = currentResource
                    currentInstance = instanceCounter.incrementAndGet()
                    eofInstance = currentInstance
                    lastEofInstance = 0L
                    minimumPositionMs = newPosition.positionMs.coerceAtLeast(0L)
                    _currentPosition.value = minimumPositionMs
                    _bufferedPosition.value = exo.bufferedPosition.coerceAtLeast(0L)
                    _repeatLoopCount.value += 1L
                    updateProgressState(reportSample = true)
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (source !== exo || controllerClock != null) return
                _playbackState.value = state
                recordPlaybackState("Android playback state changed.")
                if (state == Player.STATE_READY) {
                    activeVideoSourcePrepared = true
                    updateVideoProducer(activeVideoSource, expectsVideoSurface())
                }
                Timber.tag(MUSIC_VIDEO_TAG).d(
                    "state changed player=%s instance=%d videoId=%s state=%s playWhenReady=%s loading=%s positionMs=%d bufferedMs=%d",
                    playerId(),
                    currentInstance,
                    currentResource?.videoId,
                    playbackStateName(state),
                    exo.playWhenReady,
                    exo.isLoading,
                    exo.currentPosition.coerceAtLeast(0L),
                    exo.bufferedPosition.coerceAtLeast(0L),
                )
                if (state == Player.STATE_ENDED) completePlaybackAtEof()
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (source !== exo) return
                Timber.tag(MUSIC_VIDEO_TAG).d(
                    "video size player=%s instance=%d videoId=%s width=%d height=%d pixelRatio=%s",
                    playerId(),
                    currentInstance,
                    currentResource?.videoId,
                    videoSize.width,
                    videoSize.height,
                    videoSize.pixelWidthHeightRatio,
                )
            }

            override fun onRenderedFirstFrame() {
                if (source !== exo) return
                Timber.tag(MUSIC_VIDEO_TAG).d(
                    "first frame player=%s instance=%d videoId=%s positionMs=%d surface=%s format=%s",
                    playerId(),
                    currentInstance,
                    currentResource?.videoId,
                    exo.currentPosition.coerceAtLeast(0L),
                    surfaceName(activeVideoSurface),
                    exo.videoFormat,
                )
            }

            override fun onSurfaceSizeChanged(
                width: Int,
                height: Int,
            ) {
                if (source !== exo) return
                Timber.tag(MUSIC_VIDEO_TAG).d(
                    "surface size player=%s instance=%d width=%d height=%d surface=%s",
                    playerId(),
                    currentInstance,
                    width,
                    height,
                    surfaceName(activeVideoSurface),
                )
            }

            override fun onPlayerError(error: PlaybackException) {
                if (source !== exo) return
                // A queue request clears the old resource before Media3 can deliver its last error.
                if (currentResource == null || speculativeQueueReplacementPreparation) {
                    disableFailedOffload(error)
                    return
                }
                Timber.tag(MUSIC_VIDEO_TAG).e(
                    "player error player=%s instance=%d videoId=%s code=%d type=%s positionMs=%d hasVideo=%s",
                    playerId(),
                    currentInstance,
                    currentResource?.videoId,
                    error.errorCode,
                    error::class.simpleName,
                    exo.currentPosition.coerceAtLeast(0L),
                    currentResource?.hasVideo,
                )
                if (shouldCompleteStuckPlayback(error, currentInstance, eofInstance)) {
                    completePlaybackAtEof()
                    return
                }
                playbackReporter.onPlaybackInterrupted(currentInstance, exo.currentPosition.coerceAtLeast(0L))
                reportPlaybackFailure(error)
            }
        }

    private lateinit var networkLoadListener: AnalyticsListener

    private fun createNetworkLoadListener(source: ExoPlayer): AnalyticsListener =
        object : AnalyticsListener {
            override fun onAudioSinkError(
                eventTime: AnalyticsListener.EventTime,
                audioSinkError: Exception,
            ) {
                if (source !== exo || !offloadRequested()) return
                val errorCode =
                    when (audioSinkError) {
                        is AudioSink.InitializationException -> PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED
                        is AudioSink.WriteException -> PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED
                        else -> return
                    }
                // Media3 can retry recoverable sink errors forever without calling onPlayerError.
                val error = PlaybackException("Audio offload output failed", audioSinkError, errorCode)
                if (currentResource == null ||
                    speculativeQueueReplacementPreparation
                ) {
                    disableFailedOffload(error)
                } else {
                    reportPlaybackFailure(error)
                }
            }

            override fun onAudioUnderrun(
                eventTime: AnalyticsListener.EventTime,
                bufferSize: Int,
                bufferSizeMs: Long,
                elapsedSinceLastFeedMs: Long,
            ) {
                if (source !== exo) return
                recordPlaybackState(
                    "Android audio output underrun.",
                    mapOf(
                        "audioBufferBytes" to bufferSize.toString(),
                        "audioBufferMs" to bufferSizeMs.toString(),
                        "lastAudioFeedMs" to elapsedSinceLastFeedMs.toString(),
                    ),
                    level = PlaybackEventLevel.WARN,
                )
            }

            override fun onLoadError(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData,
                error: IOException,
                wasCanceled: Boolean,
            ) {
                if (source !== exo) return
                if (nextPlaylistIndex != C.INDEX_UNSET && eventTime.windowIndex == nextPlaylistIndex &&
                    source.currentMediaItemIndex != nextPlaylistIndex
                ) {
                    if (wasCanceled) {
                        val onFailure = nextPlaylistFailure
                        cancelNextInternal()
                        onFailure?.invoke(error)
                    }
                    return
                }
                val category = error.media3PlaybackFailureCategory()
                if (!wasCanceled && (PlaybackNetworkRecovery.handles(category) || PlaybackRecoveryPolicy.requiresFreshUrl(category))) {
                    reportPlaybackFailure(error)
                }
            }
        }

    private lateinit var offloadListener: ExoPlayer.AudioOffloadListener

    private fun createOffloadListener(source: ExoPlayer): ExoPlayer.AudioOffloadListener =
        object : ExoPlayer.AudioOffloadListener {
            override fun onSleepingForOffloadChanged(sleepingForOffload: Boolean) {
                if (source !== exo) return
                sleepingForOffloadState.value = sleepingForOffload
                if (sleepingForOffload && offloadRequested()) {
                    offloadSleepStallTracker.onSleepingForOffload(SystemClock.elapsedRealtime())
                    silenceSupport[source]?.pollPlaybackHead()
                } else if (!sleepingForOffload) {
                    offloadSleepStallTracker.reset()
                }
                recordPlaybackState("Android offload sleep changed.")
            }
        }

    init {
        scope.launch {
            startup.await()
            snapshotFlow {
                Triple(
                    EqualizerProfiles.configuration,
                    Triple(Settings.shared.skipSilence, Settings.shared.crossfadeEnabled, isMixQueue()),
                    Settings.shared.audioNormalization to Settings.shared.loudnessLevel,
                )
            }.combine(AudioSpectrumMeter.hasConsumers) { _, _ -> Unit }
                .collect { applyAudioPreferences() }
        }
        attachPlayerListeners(exo)
        scope.launch {
            snapshotFlow { Settings.shared.playAlongsideOtherApps }
                .combine(carConnected) { _, _ -> }
                .drop(1)
                .collect { exo.setAudioAttributes(playbackAudioAttributes, shouldHandleAudioFocus()) }
        }
        scope.launch {
            ProcessLifecycleOwner
                .get()
                .lifecycle.currentStateFlow
                .map { it.isAtLeast(Lifecycle.State.STARTED) }
                .distinctUntilChanged()
                .collect { foreground ->
                    recordPlaybackState("Android playback foreground changed.", mapOf("appForeground" to foreground.toString()))
                }
        }
        Timber.tag(MUSIC_VIDEO_TAG).d("ExoPlayer created player=%s", playerId())
        progressJob =
            scope.launch {
                val appVisible =
                    ProcessLifecycleOwner
                        .get()
                        .lifecycle.currentStateFlow
                        .map { it.isAtLeast(Lifecycle.State.STARTED) }
                combine(
                    _isPlaying,
                    _wantsPlayback,
                    _playbackState,
                    appVisible,
                    _playbackSpeed,
                ) { playing, wantsPlayback, state, visible, speed ->
                    Triple(shouldSamplePlaybackProgress(playing, wantsPlayback, state), visible, speed)
                }.combine(snapshotFlow { Settings.shared.crossfadeEnabled to Settings.shared.crossfadeDuration }) { playback, crossfade ->
                    playback to crossfade
                }.combine(sleepingForOffloadState) { state, sleeping ->
                    state to sleeping
                }.collectLatest { (state, sleeping) ->
                    val (playback, crossfade) = state
                    val (sampleProgress, visible, speed) = playback
                    updateProgressState(reportSample = true)
                    // UI consumers interpolate; background sampling stays fast while offload needs stall checks.
                    while (sampleProgress && controllerClock == null) {
                        val positionMs = exo.currentPosition.coerceAtLeast(0L)
                        val urgentBackgroundCheck =
                            !visible &&
                                (
                                    sleeping ||
                                        positionMs < NEXT_TRACK_PRELOAD_DELAY_MS + 1_000L ||
                                        (
                                            currentResource?.let(TokenlessStreamRenewal::needsRenewal) == true &&
                                                positionMs < TokenlessStreamRenewal.RENEW_AFTER_MEDIA_MS
                                        ) ||
                                        (Settings.shared.sponsorBlockEnabled && currentSongValue?.isPodcast == true)
                                )
                        val pollIntervalMs =
                            playbackPollIntervalMs(
                                fineProgressActive = visible,
                                positionMs = positionMs,
                                durationMs = exo.duration,
                                playbackSpeed = speed,
                                crossfadeEnabled = crossfade.first,
                                crossfadeDurationMs = (crossfade.second * 1_000f).toLong().coerceAtLeast(1_000L),
                                urgentBackgroundCheck = urgentBackgroundCheck,
                            )
                        delay(pollIntervalMs.milliseconds)
                        updateProgressState(reportSample = true)
                    }
                }
            }
    }

    override fun play(
        song: SongItem,
        url: String,
        startPlaying: Boolean,
    ) = play(song, resourceFor(song, url), startPlaying)

    override fun play(
        song: SongItem,
        resource: PlaybackResource,
        startPlaying: Boolean,
    ) {
        onPlaybackCommand()
        requestCounter++
        outputRecoveryState = outputRecoveryState.cancelUserRecovery()
        playbackTransitions.clear()
        queueTrackChangePending = false
        val token = requestCounter
        scope.launch {
            prepareAndPlay(
                song = song,
                resource = resource,
                resumePlayback = startPlaying,
                shouldCommit = { requestCounter == token },
                onPrepareFailure = { error ->
                    // Preparation failures come from media sources or replacement players, never the active output.
                    reportPlaybackFailure(error ?: IOException("Media3 audio preparation failed"), activeOutputFailure = false)
                },
            )
        }
    }

    override fun setControllerPlayback(playback: DcLocalPlaybackState?) {
        if (playback == null) {
            if (controllerClock == null) return
            _currentPosition.value = getRealtimePositionMs()
            controllerClock = null
            displayVolumeState.value = _volume.value
            _isPlaying.value = false
            _wantsPlayback.value = false
            _playbackSuppressionReason.value = Player.PLAYBACK_SUPPRESSION_REASON_NONE
            _playbackState.value = Player.STATE_IDLE
            return
        }
        if (controllerClock == null) {
            stop()
            exo.clearMediaItems()
        }
        controllerClock = DeviceConnectControllerClock(playback)
        displayVolumeState.value = playback.volume
        val song = playback.queue.displayedItems.getOrNull(playback.queue.currentIndex)
        currentSongValue = song
        _currentSong.value = song
        _currentPosition.value = playback.positionMs
        _duration.value = playback.durationMs
        _bufferedPosition.value = playback.positionMs
        setPlaybackSpeed(playback.speed)
        playback.pitch?.let(::setPlaybackPitch)
        _wantsPlayback.value = playback.playing
        _playbackSuppressionReason.value = Player.PLAYBACK_SUPPRESSION_REASON_NONE
        _isPlaying.value = playback.playing && playback.ready
        _playbackState.value =
            when {
                playback.playbackError != null -> Player.STATE_IDLE
                playback.ready -> Player.STATE_READY
                else -> Player.STATE_BUFFERING
            }
    }

    override fun pause() {
        onPlaybackCommand()
        logCommand("pause")
        finishFadingOut()
        exo.pause()
        if (nextStarted) nextPlayer?.pause()
        maybeRecoverAudioOutput(userAction = AudioOutputUserAction.PAUSE)
    }

    override fun resume() {
        onPlaybackCommand()
        logCommand("resume")
        if (currentResource == null && retryPendingQueuePlayback()) return
        if (currentSong.value?.isLive == true) {
            recordSeek(exo, 0L, PlaybackSeekSource("queue_restore", mapOf("reason" to "resume_ended")))
            exo.seekToDefaultPosition()
        }
        exo.play()
        exo.playerError?.let(::reportPlaybackFailure)
        syncNextPlayback()
        maybeRecoverAudioOutput(userAction = AudioOutputUserAction.RESUME)
    }

    override fun stop() {
        onPlaybackCommand()
        outputRecoveryState = outputRecoveryState.cancelUserRecovery()
        controllerClock = null
        displayVolumeState.value = _volume.value
        requestCounter++
        playbackTransitions.clear()
        finishFadingOut()
        cancelNextInternal()
        val stoppedInstance = currentInstance
        val stoppedPosition = exo.currentPosition.coerceAtLeast(0L)
        Timber.tag(MUSIC_VIDEO_TAG).d(
            "stop player=%s instance=%d videoId=%s positionMs=%d hasVideo=%s",
            playerId(),
            stoppedInstance,
            currentResource?.videoId,
            stoppedPosition,
            currentResource?.hasVideo,
        )
        exo.pause()
        exo.stop()
        sabrPlaybackCache.release(activeAudioSource)
        activeAudioSource?.closePlaybackSource()
        activeAudioSource = null
        activeVideoSource?.closePlaybackSource()
        activeVideoSource = null
        activeMediaSource = null
        currentResource = null
        updateOffloadPreferences(exo)
        currentSongValue = null
        queueTrackChangePending = false
        currentInstance = 0L
        liveSessionStartElapsedRealtimeMs = 0L
        liveSessionAccumulatedMs = 0L
        recoveryReportingFloor = null
        eofInstance = 0L
        _currentSong.value = null
        _isPlaying.value = false
        minimumPositionMs = 0L
        _currentPosition.value = 0L
        _bufferedPosition.value = 0L
        _duration.value = 0L
        _currentPlaybackResource.value = null
        _loadError.value = null
        if (stoppedInstance > 0L) playbackReporter.onPlaybackStopped(stoppedInstance, stoppedPosition)
    }

    override fun seekTo(position: Long) = seekTo(position, PlaybackSeekSource.Other)

    override fun seekTo(
        position: Long,
        source: PlaybackSeekSource,
    ) {
        if (currentSong.value?.isLive == true) return
        onPlaybackCommand()
        finishFadingOut()
        if (nextStarted) cancelNextInternal()
        val target = position.coerceAtLeast(0L)
        if (automixHandoffMs != C.TIME_UNSET && target >= automixHandoffMs) {
            val outgoingPositionMs = exo.currentPosition.coerceAtLeast(0L)
            nextPlaylistPreviousPositionMs = outgoingPositionMs
            exo.seekToDefaultPosition(nextPlaylistIndex)
            completePlaybackAtEof(outgoingPositionMs)
            return
        }
        if (automixTransition?.let { target < it.fadeStartMs } == true && (isShuffleEnabled || !isMixQueue())) {
            cancelNextInternal()
            applyAudioPreferences()
        }
        recordSeek(exo, target, source)
        if (queueTrackChangePending && currentResource == null) {
            request(queue.currentSong(), target, resumePlayback = exo.playWhenReady)
            return
        }
        minimumPositionMs = target
        Timber.tag(MUSIC_VIDEO_TAG).d(
            "seek player=%s instance=%d videoId=%s fromMs=%d toMs=%d hasVideo=%s",
            playerId(),
            currentInstance,
            currentResource?.videoId,
            exo.currentPosition.coerceAtLeast(0L),
            target,
            currentResource?.hasVideo,
        )
        playbackReporter.onSeek(
            playbackInstanceId = currentInstance,
            fromPositionMs = exo.currentPosition.coerceAtLeast(0L),
            toPositionMs = target,
            continuePlaying = exo.playWhenReady,
        )
        recoveryReportingFloor = null
        activeAudioSource?.updatePlaybackPosition(target)
        activeVideoSource?.updatePlaybackPosition(target)
        exo.seekTo(target)
        // A waiting Mix replacement reads the real player clock as soon as the seek is published.
        _currentPosition.value = target
        maybeRecoverAudioOutput(userAction = AudioOutputUserAction.SEEK)
    }

    private fun recordSeek(
        player: ExoPlayer,
        targetMs: Long,
        source: PlaybackSeekSource,
        videoId: String? = currentResource?.videoId,
    ) {
        PlaybackEventLog.info(
            PlaybackEventKind.PLAYER,
            "Android seek requested.",
            videoId = videoId,
            details =
                source.logDetails +
                    mapOf(
                        "playbackInstanceId" to currentInstance.toString(),
                        "queueRequestId" to latestQueuePlaybackRequestId.toString(),
                        "playerId" to Integer.toHexString(System.identityHashCode(player)),
                        "playerRole" to if (player === exo) "primary" else "secondary",
                        "fromPositionMs" to player.currentPosition.coerceAtLeast(0L).toString(),
                        "toPositionMs" to targetMs.toString(),
                    ),
        )
    }

    override fun setVolume(level: Float) {
        _volume.value = level.coerceIn(0f, 1f)
        if (controllerClock == null) displayVolumeState.value = _volume.value
        applyPlaybackGains()
    }

    override fun setSleepTimerGain(gain: Float) {
        sleepTimerGain = gain.coerceIn(0f, 1f)
        applyPlaybackGains()
    }

    private fun canReopenCurrentSource(): Boolean {
        val uri = exo.currentMediaItem?.localConfiguration?.uri ?: return false
        return if (uri.scheme == "file") uri.path?.let { File(it).canRead() } == true else PlaybackNetworkStateStore.current.connected
    }

    override fun applyAudioPreferences() {
        val splice = spliceProcessors[exo]
        val mixing = isMixQueue()
        val inBlend = nextStarted || automixTransition?.let { getRealtimePositionMs() >= it.fadeStartMs } == true
        val reselect =
            splice != null && splice.mixing != mixing && mixingOrigin != null && activeMediaSource is AutomixMediaSource &&
                !queueTrackChangePending && (exo.playbackState == Player.STATE_READY || exo.playbackState == Player.STATE_BUFFERING)
        // Mix turned on during a song starts with the next one, because only a mixed queue opens sources that can be spliced.
        val unprepared = mixing && activeMediaSource !is AutomixMediaSource
        // A removed download or offline stream may only exist in the current buffered period.
        val deferMode = unprepared || inBlend || (reselect && !canReopenCurrentSource())
        val restart = reselect && !deferMode
        if (!deferMode) splice?.mixing = mixing
        if (restart) exo.stop()
        // Keep the rendered ratio and outgoing gain together until a replacement can be armed.
        val holdGain = automixTransition?.let { !canArmAutomixSplice(it, AUTOMIX_ARM_LEAD_MS) } == true
        normalizationProcessors.forEach { (player, processor) ->
            if (!holdGain || player !== exo) processor.refreshGain()
        }
        applyPlaybackGains()
        if (restart) exo.prepare()
    }

    override fun setAudioOutputEnabled(enabled: Boolean) {
        audioOutputEnabled = enabled
        applyPlaybackGains()
    }

    override fun playbackSpeed() = _playbackSpeed.value

    private fun currentTempoPitch(): PlaybackParameters {
        synchronized(tempoPitchLock) {
            return PlaybackParameters(_playbackSpeed.value, _playbackPitch.value)
        }
    }

    private fun applyTempoPitch(
        speed: Float,
        pitch: Float,
    ) {
        val normalizedSpeed = normalizePlaybackTempo(speed) ?: return
        val normalizedPitch = normalizePlaybackTempo(pitch) ?: return
        val parameters: PlaybackParameters
        synchronized(tempoPitchLock) {
            if (_playbackSpeed.value == normalizedSpeed && _playbackPitch.value == normalizedPitch) return
            _playbackSpeed.value = normalizedSpeed
            _playbackPitch.value = normalizedPitch
            parameters = PlaybackParameters(normalizedSpeed, normalizedPitch)
            setPlaybackParameters(exo, parameters)
            nextPlayer?.let { setPlaybackParameters(it, parameters) }
            fadingOut?.player?.playbackParameters = parameters
        }
    }

    override fun setPlaybackSpeed(speed: Float) {
        val normalizedSpeed = normalizePlaybackTempo(speed) ?: return
        synchronized(tempoPitchLock) {
            if (_playbackSpeed.value == normalizedSpeed) return
            _playbackSpeed.value = normalizedSpeed
            val parameters = PlaybackParameters(normalizedSpeed, _playbackPitch.value)
            setPlaybackParameters(exo, parameters)
            nextPlayer?.let { setPlaybackParameters(it, parameters) }
            fadingOut?.player?.playbackParameters = parameters
        }
    }

    override fun setPlaybackPitch(pitch: Float) {
        val normalizedPitch = normalizePlaybackTempo(pitch) ?: return
        synchronized(tempoPitchLock) {
            if (_playbackPitch.value == normalizedPitch) return
            _playbackPitch.value = normalizedPitch
            val parameters = PlaybackParameters(_playbackSpeed.value, normalizedPitch)
            setPlaybackParameters(exo, parameters)
            nextPlayer?.let { setPlaybackParameters(it, parameters) }
            fadingOut?.player?.playbackParameters = parameters
        }
    }

    override fun setTempoPitch(
        speed: Float,
        pitch: Float,
    ) = applyTempoPitch(speed, pitch)

    override fun setQueue(
        songs: List<SongItem>,
        startIndex: Int,
        startPlaying: Boolean,
        startPositionMs: Long,
        preparePlayback: Boolean,
        recommendationsSongsOnly: Boolean,
        castAutoplay: Boolean?,
    ) {
        cancelNextInternal()
        queue.setQueue(songs, startIndex, recommendationsSongsOnly)
        if (preparePlayback) {
            request(queue.currentSong(), startPositionMs, resumePlayback = startPlaying, castAutoplay = castAutoplay)
        } else {
            val current = queue.currentSong()
            currentSongValue = current
            _currentSong.value = current
            _duration.value = current?.duration?.times(1000L) ?: 0L
            _currentPosition.value = startPositionMs.coerceAtLeast(0L)
        }
    }

    override fun queueSnapshot(): MusicQueueSnapshot = queue.snapshot()

    override fun restoreQueue(
        snapshot: MusicQueueSnapshot,
        currentTrackChanged: Boolean,
    ) {
        requestCounter++
        playbackTransitions.clear()
        queue.restore(snapshot)
        queueTrackChangePending = queueTrackChangePending || currentTrackChanged
    }

    override fun cancelPendingQueuePlayback() {
        requestCounter++
        outputRecoveryState = outputRecoveryState.cancelUserRecovery()
        playbackTransitions.clear()
        queueTrackChangePending = true
    }

    override val playbackState: Int
        get() = if (controllerClock != null) _playbackState.value else exo.playbackState

    override val isReady: Boolean
        get() = controllerClock?.playback?.ready ?: (exo.playbackState == Player.STATE_READY)

    override fun appendPlaylistSongs(songs: List<SongItem>) {
        queue.appendPage(songs)
        cancelNextIfQueueTargetChanged()
        prepareEnqueuedCurrent(queue) { song, resume -> request(song, resumePlayback = resume) }
    }

    override fun insertQueueItems(
        index: Int,
        songs: List<SongItem>,
    ) {
        queue.addToQueue(
            songs.map(SongItem::asManuallyAddedQueueItem),
            preventDuplicates = Settings.shared.preventDuplicateTracksInQueue,
            insertIndex = index,
        )
        cancelNextIfQueueTargetChanged()
        prepareEnqueuedCurrent(queue) { song, resume -> request(song, resumePlayback = resume) }
    }

    override fun addToQueue(
        song: SongItem,
        playNext: Boolean,
    ) = addToQueue(listOf(song), playNext)

    override fun addToQueue(
        songs: List<SongItem>,
        playNext: Boolean,
    ) {
        enqueueSongs(
            queue,
            songs,
            playNext,
            preventDuplicates = Settings.shared.preventDuplicateTracksInQueue,
            beforeUpcoming = Settings.shared.addToQueueBeforeUpcoming,
        )
        cancelNextIfQueueTargetChanged()
        prepareEnqueuedCurrent(queue) { song, resume -> request(song, resumePlayback = resume) }
    }

    override fun removeQueueItem(index: Int) {
        removeQueueItems(setOf(index))
    }

    override fun removeQueueItems(indices: Set<Int>): QueueRemoval? {
        val occurrence = preloadedQueueOccurrence
        val resource = currentResource
        val playbackInstance = currentInstance
        val queueEntry = currentQueueEntryKey()
        val wasTransitioningToNext = nextStarted
        val removal = queue.removeAt(indices) ?: return null
        cancelNextIfQueueTargetChanged()
        val removedCurrent = removal.items.any { it.index == removal.previousCurrentIndex }
        // Preload promotion can normalize the loaded metadata without replacing the queue entry.
        val keptPlayingOccurrence =
            !removedCurrent && occurrence != null && occurrence.playbackInstance == playbackInstance &&
                occurrence.requestGeneration == requestCounter &&
                occurrence.entryKey == queueEntry && occurrence.entryKey == currentQueueEntryKey() &&
                currentInstance == playbackInstance && resource != null && currentResource === resource &&
                currentSongValue?.id == resource.videoId && queue.currentSong()?.id == resource.videoId &&
                controllerClock == null && !queueTrackChangePending && !playbackTransitions.pending.value &&
                !speculativeQueueReplacementPreparation && !wasTransitioningToNext && !nextStarted &&
                (nextPlaylistIndex == C.INDEX_UNSET || exo.currentMediaItemIndex != nextPlaylistIndex) &&
                exo.playbackState == Player.STATE_READY && exo.playerError == null
        if (!keptPlayingOccurrence) syncCurrentSong(removedCurrent)
        return removal
    }

    override fun restoreQueueItems(removal: QueueRemoval) {
        queue.restore(removal)
        cancelNextIfQueueTargetChanged()
        syncCurrentSong()
    }

    private fun currentQueueEntryKey(): Long? = queue.state.value.let { it.entries.getOrNull(it.currentIndex)?.key }

    private fun syncCurrentSong(
        stopIfEmpty: Boolean = false,
        resumePlayback: Boolean = exo.playWhenReady,
    ) {
        val current = queue.currentSong()
        if (current == null) {
            if (stopIfEmpty) stop()
            return
        }
        val pending = queuePlaybackRequestsState.replayCache.lastOrNull()
        if (shouldRequestQueueCurrent(_currentSong.value, current, pending?.song)) request(current, resumePlayback = resumePlayback)
    }

    override fun moveQueueItem(
        fromIndex: Int,
        toIndex: Int,
        updatedItem: SongItem?,
    ) {
        // Play next and recommendation promotions supply the item to keep or update.
        if (queue.move(fromIndex, toIndex, updatedItem) && updatedItem == null) mixingOrigin = null
        cancelNextIfQueueTargetChanged()
    }

    override fun reorderQueue(order: List<Int>) {
        if (queue.reorder(order)) mixingOrigin = null
        cancelNextIfQueueTargetChanged()
    }

    override fun updateQueueItems(updates: Map<Int, SongItem>) {
        queue.updateItems(updates)
        cancelNextIfQueueTargetChanged()
    }

    override fun replaceUpcomingQueue(songs: List<SongItem>) {
        queue.replaceUpcomingQueue(songs)
        cancelNextIfQueueTargetChanged()
    }

    override var onPreloadedPlaybackCommitted: ((SongItem, PlaybackResource) -> Unit)? = null
    override var consumePreloadedNext: (() -> Boolean)? = null
    override var skipDuringCrossfade: (() -> Boolean)? = null
    override var startPreloadedNextAtEof: ((Long) -> Unit)? = null

    override fun skipToNext(resumePlayback: Boolean) {
        skipToNext(resumePlayback = resumePlayback, backward = false)
    }

    private fun skipToNext(
        resumePlayback: Boolean,
        backward: Boolean,
    ) {
        val destination = if (backward) queue.state.value.let { it.entries.getOrNull(it.currentIndex + 1)?.key } else null
        if (resumePlayback && nextStarted && skipDuringCrossfade?.invoke() == true) {
            MetroEasterEggState.markSkip(destination)
            return
        }
        advanceWithPreloadedNext(
            ready =
                resumePlayback && wantsPlayback && !nextStarted &&
                    (nextPlaylistIndex != C.INDEX_UNSET || nextPlayer?.playbackState == Player.STATE_READY),
            consume = {
                MetroEasterEggState.markSkip(destination)
                consumePreloadedNext?.invoke() == true
            },
            advance = { request(queue.next(), resumePlayback = resumePlayback, backward = backward) },
        )
    }

    override fun skipToPrevious(resumePlayback: Boolean) {
        val isLive = currentSong.value?.isLive == true
        if (!isLive && shouldRestartCurrentItem(exo.currentPosition, queue.currentIndex.value)) {
            Timber.tag(MUSIC_VIDEO_TAG).d(
                "previous restarts current item instance=%d videoId=%s positionMs=%d queueIndex=%d",
                currentInstance,
                currentResource?.videoId,
                exo.currentPosition,
                queue.currentIndex.value,
            )
            seekTo(0L, PlaybackSeekSource("queue_restore", mapOf("reason" to "previous_restart")))
        } else {
            Timber.tag(MUSIC_VIDEO_TAG).d(
                "previous selects queue item instance=%d videoId=%s positionMs=%d queueIndex=%d",
                currentInstance,
                currentResource?.videoId,
                exo.currentPosition,
                queue.currentIndex.value,
            )
            request(queue.previous(), resumePlayback = resumePlayback, backward = true)
        }
    }

    override fun skipToQueueItem(
        index: Int,
        positionMs: Long,
        resumePlayback: Boolean,
        backward: Boolean,
    ) {
        if (resumePlayback && wantsPlayback && positionMs == 0L && index == queue.currentIndex.value + 1) {
            skipToNext(resumePlayback = resumePlayback, backward = backward)
        } else {
            request(queue.skipTo(index), positionMs, resumePlayback, backward)
        }
    }

    override fun toggleShuffle(preserveHistory: Boolean): Boolean {
        val legacy = Settings.shared.useLegacyShuffle
        if (mixingOrigin != null && queue.isShuffled && !legacy) {
            // Unshuffling retains the played prefix, which may no longer be in playlist order.
            val snapshot = queue.snapshots.value
            if ((0..snapshot.currentIndex).any { snapshot.originalIndices[it] != it }) mixingOrigin = null
        }
        queue.toggleShuffle(preserveHistory, legacyShuffle = legacy)
        cancelNextIfQueueTargetChanged()
        return queue.isShuffled
    }

    override fun restoreShuffleMode(enabled: Boolean) {
        queue.restoreShuffleMode(enabled)
        cancelNextIfQueueTargetChanged()
    }

    override fun setRepeatOne(enabled: Boolean) {
        if (repeatOneEnabled == enabled) return
        repeatOneEnabled = enabled
        if (enabled) {
            cancelNextInternal()
        }
        exo.repeatMode = if (enabled) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    override fun setPreferredDevice(device: Any?) {
        preferredAudioDevice = device as? AudioDeviceInfo
        exo.setPreferredAudioDevice(preferredAudioDevice)
        nextPlayer?.setPreferredAudioDevice(preferredAudioDevice)
        applyAudioPreferences()
    }

    override fun getAudioSessionId() = exo.audioSessionId

    private fun getLiveSessionPositionMs(): Long {
        val now = SystemClock.elapsedRealtime()
        val start = liveSessionStartElapsedRealtimeMs
        return if (exo.isPlaying && start > 0L) {
            liveSessionAccumulatedMs + (now - start).coerceAtLeast(0L)
        } else {
            liveSessionAccumulatedMs
        }
    }

    override fun getRealtimePositionMs(): Long =
        controllerClock?.positionMs()
            ?: run {
                val isLive = currentResource?.isLive == true || currentSongValue?.isLive == true || exo.isCurrentMediaItemLive
                if (isLive) {
                    getLiveSessionPositionMs()
                } else if (currentInstance == 0L) {
                    _currentPosition.value
                } else {
                    maxOf(minimumPositionMs, exo.currentPosition.coerceAtLeast(0L)).also { minimumPositionMs = it }
                }
            }

    override fun release() {
        a2dpMonitor.close()
        requestCounter++
        playbackTransitions.clear()
        // Invalidate both streams before release so neither retains a capture just to discard it.
        sabrPlaybackCache.clear()
        finishFadingOut()
        cancelNextInternal()
        progressJob?.cancel()
        val stoppedInstance = currentInstance
        val stoppedPosition = exo.currentPosition.coerceAtLeast(0L)
        Timber.tag(MUSIC_VIDEO_TAG).d(
            "release player=%s instance=%d videoId=%s positionMs=%d surface=%s",
            playerId(),
            stoppedInstance,
            currentResource?.videoId,
            stoppedPosition,
            surfaceName(activeVideoSurface),
        )
        currentInstance = 0L
        liveSessionStartElapsedRealtimeMs = 0L
        liveSessionAccumulatedMs = 0L
        recoveryReportingFloor = null
        sabrPlaybackCache.release(activeAudioSource)
        activeAudioSource?.closePlaybackSource()
        activeAudioSource = null
        activeVideoSource?.closePlaybackSource()
        activeVideoSource = null
        activeMediaSource = null
        // cancelNextInternal() can promote the queued track and start a new capture after the first clear.
        sabrPlaybackCache.clear()
        releasePlayer(exo)
        if (stoppedInstance > 0L) playbackReporter.onPlaybackStopped(stoppedInstance, stoppedPosition)
        val reporters = playbackReporters.toList()
        scope.launch(Dispatchers.IO) {
            try {
                withTimeoutOrNull(RELEASE_STATS_TIMEOUT_MS.milliseconds) {
                    reporters.forEach { it.awaitPendingPings() }
                }
            } finally {
                scope.cancel()
            }
        }
    }

    private var activeVideoSurface: Any? = null

    private fun expectsVideoSurface(): Boolean = activeVideoSurface != null || isVideoTransitionPending()

    // Warming an offscreen decoder can block MediaCodec while Android reclaims background codecs.
    private fun canWarmVideoTrack(): Boolean =
        ProcessLifecycleOwner
            .get()
            .lifecycle.currentState
            .isAtLeast(Lifecycle.State.STARTED)

    override fun setVideoSurface(surface: Any?) {
        Timber.tag(MUSIC_VIDEO_TAG).d(
            "surface attach player=%s instance=%d videoId=%s old=%s new=%s",
            playerId(),
            currentInstance,
            currentResource?.videoId,
            surfaceName(activeVideoSurface),
            surfaceName(surface),
        )
        activeVideoSurface = surface
        recordPlaybackState("Android playback surface changed.")
        updateVideoProducer(activeVideoSource, surface != null)
        setVideoTrackEnabled(exo, surface != null)
        applyVideoSurface(exo, surface)
    }

    override fun clearVideoSurface(surface: Any?) {
        if (surface == null || activeVideoSurface === surface) {
            Timber.tag(MUSIC_VIDEO_TAG).d(
                "surface clear player=%s instance=%d videoId=%s requested=%s active=%s",
                playerId(),
                currentInstance,
                currentResource?.videoId,
                surfaceName(surface),
                surfaceName(activeVideoSurface),
            )
            activeVideoSurface = null
            updateVideoProducer(activeVideoSource, false)
            removeVideoSurface(exo, surface)
            setVideoTrackEnabled(exo, false)
        } else {
            Timber.tag(MUSIC_VIDEO_TAG).d(
                "surface clear ignored player=%s instance=%d requested=%s active=%s",
                playerId(),
                currentInstance,
                surfaceName(surface),
                surfaceName(activeVideoSurface),
            )
        }
    }

    override fun reconcileVideoSurfaceState() {
        if (activeVideoSurface == null && !isVideoTransitionPending() && currentResource?.hasVideo == true) {
            updateVideoProducer(activeVideoSource, false)
            setVideoTrackEnabled(exo, false)
        }
    }

    override fun updateCommittedSongMetadata(
        expectedPlaybackInstanceId: Long,
        song: SongItem,
    ) {
        if (currentInstance != expectedPlaybackInstanceId) return
        val current = currentSongValue ?: return
        if (current.id != song.id) return
        val base =
            song.copy(
                queuePlaylist = current.queuePlaylist,
                originalQueueItemId = current.originalQueueItemId ?: song.originalQueueItemId,
                playlistOccurrenceId = current.playlistOccurrenceId ?: song.playlistOccurrenceId,
            )
        val merged = currentResource?.let(base::matchingLiveState) ?: base
        currentSongValue = merged
        _currentSong.value = merged
        if (queue.currentSong()?.id == merged.id) {
            queue.replaceCurrent(merged)
        }
    }

    override fun getVideoSize(): VideoSize = exo.videoSize

    override fun addPlayerListener(listener: Player.Listener) {
        forwardedPlayerListeners += listener
        exo.addListener(listener)
    }

    override fun removePlayerListener(listener: Player.Listener) {
        forwardedPlayerListeners -= listener
        exo.removeListener(listener)
    }

    private fun attachPlayerListeners(player: ExoPlayer) {
        systemAudioEffects.attach(player)
        _playbackState.value = player.playbackState
        sleepingForOffloadState.value = player.isSleepingForOffload
        playbackListener = createPlaybackListener(player)
        networkLoadListener = createNetworkLoadListener(player)
        offloadListener = createOffloadListener(player)
        player.addListener(playbackListener)
        player.addAnalyticsListener(networkLoadListener)
        player.addAudioOffloadListener(offloadListener)
        forwardedPlayerListeners.forEach(player::addListener)
        if (BuildConfig.DEBUG) player.addAnalyticsListener(eventLogger)
    }

    private fun detachPlayerListeners(player: ExoPlayer) {
        player.removeListener(playbackListener)
        player.removeAnalyticsListener(networkLoadListener)
        player.removeAudioOffloadListener(offloadListener)
        forwardedPlayerListeners.forEach(player::removeListener)
        if (BuildConfig.DEBUG) player.removeAnalyticsListener(eventLogger)
    }

    override fun retryPendingQueuePlayback(
        positionMs: Long,
        resumePlayback: Boolean,
    ): Boolean {
        if (playbackTransitions.recovering) return false
        pendingNetworkRecovery
            ?.takeIf {
                it.playbackInstanceId == currentInstance && it.videoId == queue.currentSong()?.id
            }?.let { failure ->
                minimumPositionMs = positionMs.coerceAtLeast(0L)
                recordSeek(exo, minimumPositionMs, PlaybackSeekSource("recovery", mapOf("reason" to "network_retry")))
                exo.seekTo(minimumPositionMs)
                exo.playWhenReady = resumePlayback
                emitPlaybackFailure(failure.copy(playbackPositionMs = positionMs, resumePlayback = resumePlayback))
                return true
            }
        val song =
            queuePlaybackSongToRetry(
                selectedSong = queue.currentSong(),
                loadedSong = currentSongValue,
                hasLoadedTrack = currentInstance != 0L && currentResource != null && exo.playbackState != Player.STATE_IDLE,
                trackChangePending = queueTrackChangePending,
            ) ?: return false
        request(song, positionMs, resumePlayback)
        return true
    }

    override fun setPendingPlaybackIntent(
        requestId: Long,
        resumePlayback: Boolean,
    ) {
        if (queueTrackChangePending) setPendingPlaybackIntent(exo, requestId, requestCounter, resumePlayback)
    }

    override fun finishPlaybackTransition(requestId: Long) {
        if (requestCounter == requestId) playbackTransitions.finishQueue()
    }

    override fun finishPlaybackRecovery(transitionId: Long) {
        playbackTransitions.finishRecovery(transitionId)
    }

    override fun keepResumedStream(failure: PlaybackFailure): Boolean {
        if (!PlaybackNetworkRecovery.handles(failure.category) || currentInstance != failure.playbackInstanceId ||
            exo.playerError != null || failedLoad() != null || (activeAudioSource as? SabrInputStream)?.streamFailure != null
        ) {
            return false
        }
        // Audio buffered before the failure keeps playing, so only new audio shows that the stream loads again.
        val bufferedMs = exo.bufferedPosition
        if (bufferedMs <= failedBufferPositionMs && (exo.duration <= 0L || bufferedMs < exo.duration)) return false
        pendingNetworkRecovery = null
        recordPlaybackState("The interrupted stream plays again; dropping its replacement.")
        return true
    }

    override fun finishInterruptedPlayback(
        playbackInstanceId: Long,
        positionMs: Long,
    ) {
        if (currentInstance == playbackInstanceId) {
            playbackReporter.onPlaybackStopped(playbackInstanceId, positionMs)
            exo.stop()
        }
    }

    override suspend fun prepareNextTrack(
        resource: PlaybackResource,
        expectedCurrentPlaybackInstanceId: Long,
        expectedCurrentVideoId: String?,
        startPaused: Boolean,
        queueSongId: String,
        positionMs: Long,
        playbackSong: SongItem?,
        sourceSong: SongItem?,
        mixSource: File?,
        onFailure: (Throwable) -> Unit,
    ): AndroidPlaybackPlayer.PlaybackPreloadToken? =
        withContext(Dispatchers.Main.immediate) {
            if (
                currentInstance != expectedCurrentPlaybackInstanceId ||
                currentResource?.videoId != expectedCurrentVideoId
            ) {
                return@withContext null
            }
            PlaybackEventLog.info(
                PlaybackEventKind.PLAYER,
                "Android next track preparation started.",
                videoId = resource.videoId,
                details =
                    mapOf(
                        "queueSongId" to queueSongId,
                        "audioVideoId" to (resource.sabrBootstrap?.videoId ?: resource.musicVideoId ?: resource.videoId),
                        "currentPlaybackInstanceId" to expectedCurrentPlaybackInstanceId.toString(),
                        "playbackPositionMs" to positionMs.toString(),
                    ),
            )
            cancelNextInternal(preserveTransitionGain = !nextStarted && transitionGain < 1f)
            if (currentInstance != expectedCurrentPlaybackInstanceId || currentResource?.videoId != expectedCurrentVideoId) {
                return@withContext null
            }
            val mixing = isMixQueue()
            if (spliceProcessors[exo]?.mixing != mixing) applyAudioPreferences()
            val mixPair = mixing && queue.peekNext()?.let { isMixingPair(currentSong.value, it) } == true
            val gapless =
                startPaused && positionMs == 0L && !resource.hasVideo && !resource.isLive &&
                    currentResource?.hasVideo == false && currentResource?.isLive == false &&
                    // The next song cannot join a player whose renderers were chosen for the other mode.
                    spliceProcessors[exo]?.mixing == mixing &&
                    (
                        !Settings.shared.crossfadeEnabled || mixPair ||
                            (Settings.shared.crossfadeGapless && songsShareAlbum(queue.currentSong(), queue.peekNext()))
                    )
            if (mixSource != null || gapless) {
                return@withContext try {
                    val mediaSource =
                        if (mixSource != null) {
                            val item =
                                MediaItem
                                    .Builder()
                                    .setUri(Uri.fromFile(mixSource))
                                    .setTag(resource)
                                    .build()
                            val source =
                                ProgressiveMediaSource
                                    .Factory(
                                        FileDataSource.Factory(),
                                        resource.audioExtractorsFactory(),
                                    ).createMediaSource(item)
                            val mix = AutomixMediaSource(source, positionMs * 1000)
                            mix.takeIf { AutomixCache.retain(mixSource, it) } ?: return@withContext null
                        } else {
                            buildSource(
                                resource,
                                onAudioSourceOpened = { nextAudioSource = it },
                                onVideoSourceOpened = { nextVideoSource = it },
                            )
                        }
                    val token =
                        AndroidPlaybackPlayer.PlaybackPreloadToken(
                            generation = ++nextGeneration,
                            playerInstanceId = instanceCounter.incrementAndGet(),
                            videoId = resource.videoId,
                            queueSongId = queueSongId,
                        )
                    nextResource = resource
                    nextToken = token
                    nextExpectedCurrentInstanceId = expectedCurrentPlaybackInstanceId
                    nextExpectedCurrentVideoId = expectedCurrentVideoId
                    nextPlaybackReporter =
                        YouTubePlaybackReporter.create(scope, GlobalYouTubeRepository.instance).also(playbackReporters::add)
                    nextPlaylistFailure = onFailure
                    nextPlaylistIndex = exo.currentMediaItemIndex + 1
                    nextPlaylistQueueEntryKey =
                        queue.state.value.entries
                            .getOrNull(queue.currentIndex.value + 1)
                            ?.key
                    nextPlaylistSourceSong = sourceSong ?: queue.peekNext()?.let(SongMetadataState::apply)
                    nextPlaylistSong = playbackSong ?: nextPlaylistSourceSong
                    nextMediaSource = mediaSource
                    exo.addMediaSource(nextPlaylistIndex, mediaSource)
                    updateOffloadPreferences(exo)
                    token
                } catch (error: Exception) {
                    cancelNextInternal()
                    if (error is CancellationException) throw error
                    onFailure(error)
                    null
                }
            }
            val separateAudioSession = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)
            // A PCM preload can move system effects off an offloaded track sharing its session.
            if (!separateAudioSession && (offloadRequested() || audioTrackConfigurations[exo]?.offload == true)) {
                return@withContext null
            }
            val candidate =
                createPlayer(
                    bufferForPlaybackMs = SWITCH_READY_BUFFER_MS.toInt(),
                    role = AndroidPlaybackPlayerRole.SECONDARY,
                    // Xiaomi can stall a shared session after a muted preload idles in the background.
                    sharedAudioSessionId = if (separateAudioSession) null else exo.audioSessionId,
                )
            normalizationProcessors[candidate]?.resource = resource
            if (startPaused && Settings.shared.crossfadeEnabled) {
                silenceSupport.getValue(candidate).playoutTracker.waitingForStart = true
            }
            var candidateAudioSource: SeekableMediaSource? = null
            var candidateVideoSource: SeekableMediaSource? = null
            val generation = ++nextGeneration
            val loadFailure = CompletableDeferred<Throwable>()
            var preparing = true

            fun reportFailure(error: Throwable) {
                if (generation != nextGeneration || (!preparing && nextPlayer !== candidate)) return
                if (!loadFailure.complete(error)) return
                onFailure(error)
                if (nextPlayer === candidate) cancelNextInternal()
            }
            try {
                candidate.addAnalyticsListener(
                    object : AnalyticsListener {
                        override fun onLoadError(
                            eventTime: AnalyticsListener.EventTime,
                            loadEventInfo: LoadEventInfo,
                            mediaLoadData: MediaLoadData,
                            error: IOException,
                            wasCanceled: Boolean,
                        ) {
                            // A paused preload may never drain its buffer and surface onPlayerError.
                            if (wasCanceled) reportFailure(error)
                        }
                    },
                )
                candidate.volume = 0f
                setPlaybackParameters(candidate, currentTempoPitch())
                candidate.setPreferredAudioDevice(preferredAudioDevice)
                setVideoTrackEnabled(
                    candidate,
                    shouldEnableVideoTrack(
                        hasVideo = resource.hasVideo,
                        preserveWarmTrack = canWarmVideoTrack(),
                        hasSurface = activeVideoSurface != null,
                    ),
                )
                val mediaSource =
                    buildSource(
                        resource = resource,
                        onAudioSourceOpened = { candidateAudioSource = it },
                        onVideoSourceOpened = { candidateVideoSource = it },
                    )
                val preparation =
                    withTimeoutOrNull(PREPARATION_TIMEOUT_MS.milliseconds) {
                        when (
                            val ready =
                                coroutineScope {
                                    val preparation =
                                        async {
                                            awaitPlayerReady(candidate) {
                                                val initialPositionMs = positionMs.coerceAtLeast(0L)
                                                candidateAudioSource?.updatePlaybackPosition(initialPositionMs)
                                                candidateVideoSource?.updatePlaybackPosition(initialPositionMs)
                                                recordSeek(
                                                    candidate,
                                                    initialPositionMs,
                                                    PlaybackSeekSource(
                                                        "queue_restore",
                                                        mapOf("reason" to "preload"),
                                                    ),
                                                    resource.videoId,
                                                )
                                                candidate.setMediaSource(mediaSource, initialPositionMs)
                                                candidate.prepare()
                                            }
                                        }
                                    try {
                                        select {
                                            preparation.onAwait { it }
                                            loadFailure.onAwait { MediaPreparationResult.Failed(it) }
                                        }
                                    } finally {
                                        preparation.cancel()
                                    }
                                }
                        ) {
                            is MediaPreparationResult.Failed -> {
                                ready
                            }

                            MediaPreparationResult.Ready -> {
                                while (
                                    candidate.playbackState == Player.STATE_READY && !loadFailure.isCompleted &&
                                    !hasSwitchBuffer(candidate.bufferedPosition, candidate.currentPosition, candidate.duration)
                                ) {
                                    delay(50L.milliseconds)
                                }
                                if (loadFailure.isCompleted) {
                                    MediaPreparationResult.Failed(loadFailure.await())
                                } else if (candidate.playerError != null) {
                                    MediaPreparationResult.Failed(candidate.playerError!!)
                                } else {
                                    MediaPreparationResult.Ready
                                }
                            }
                        }
                    } ?: MediaPreparationResult.Failed(TimeoutException("Media3 next-track preparation timed out"))
                if (preparation is MediaPreparationResult.Failed) {
                    reportFailure(preparation.error)
                    candidateAudioSource?.closePlaybackSource()
                    candidateVideoSource?.closePlaybackSource()
                    releasePlayer(candidate)
                    return@withContext null
                }
                if (
                    generation != nextGeneration ||
                    currentInstance != expectedCurrentPlaybackInstanceId ||
                    currentResource?.videoId != expectedCurrentVideoId
                ) {
                    candidateAudioSource?.closePlaybackSource()
                    candidateVideoSource?.closePlaybackSource()
                    releasePlayer(candidate)
                    return@withContext null
                }
                val token =
                    AndroidPlaybackPlayer.PlaybackPreloadToken(
                        generation = generation,
                        playerInstanceId = instanceCounter.incrementAndGet(),
                        videoId = resource.videoId,
                        queueSongId = queueSongId,
                    )
                playerInstanceIds[candidate] = token.playerInstanceId
                val reporter = YouTubePlaybackReporter.create(scope, GlobalYouTubeRepository.instance)
                val listener =
                    object : Player.Listener {
                        override fun onIsPlayingChanged(isPlaying: Boolean) {
                            if (controllerClock != null) return
                            if (!isCurrentNext(candidate, token)) return
                            nextProgressJob?.cancel()
                            reportNextPlaybackSample(candidate, token, resource, reporter)
                            if (isPlaying) {
                                nextProgressJob =
                                    scope.launch {
                                        while (isCurrentNext(candidate, token) && candidate.isPlaying) {
                                            delay(STATE_UPDATE_INTERVAL_MS.milliseconds)
                                            reportNextPlaybackSample(candidate, token, resource, reporter)
                                        }
                                    }
                            }
                        }

                        override fun onPlaybackStateChanged(state: Int) {
                            if (!isCurrentNext(candidate, token) || state != Player.STATE_ENDED) return
                            nextFailed = true
                            reporter.onPlaybackEnded(token.playerInstanceId, candidate.currentPosition.coerceAtLeast(0L))
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            if (!isCurrentNext(candidate, token)) return
                            nextFailed = true
                            reporter.onPlaybackInterrupted(token.playerInstanceId, candidate.currentPosition.coerceAtLeast(0L))
                            Timber.tag(MUSIC_VIDEO_TAG).e(
                                "next-track playback failed videoId=%s code=%d type=%s",
                                resource.videoId,
                                error.errorCode,
                                error::class.simpleName,
                            )
                            reportFailure(error)
                        }
                    }
                playbackReporters += reporter
                setPlaybackParameters(candidate, currentTempoPitch())
                candidate.setPreferredAudioDevice(preferredAudioDevice)
                nextPlayer = candidate
                nextAudioSource = candidateAudioSource
                nextVideoSource = candidateVideoSource
                nextMediaSource = mediaSource
                setVideoTrackEnabled(candidate, false)
                (candidateVideoSource as? SabrInputStream)?.suspendProducer()
                nextResource = resource
                updateOffloadPreferences(candidate)
                nextToken = token
                nextExpectedCurrentInstanceId = expectedCurrentPlaybackInstanceId
                nextExpectedCurrentVideoId = expectedCurrentVideoId
                nextStarted = false
                nextFailed = false
                nextPlaybackReporter = reporter
                nextPlayerListener = listener
                preparing = false
                candidate.addListener(listener)
                nextStarted = !startPaused
                syncNextPlayback()
                token
            } catch (error: CancellationException) {
                candidateAudioSource?.closePlaybackSource()
                candidateVideoSource?.closePlaybackSource()
                releasePlayer(candidate)
                throw error
            } catch (error: Exception) {
                reportFailure(error)
                candidateAudioSource?.closePlaybackSource()
                candidateVideoSource?.closePlaybackSource()
                releasePlayer(candidate)
                Timber.tag(MUSIC_VIDEO_TAG).w(
                    "next-track prepare failed videoId=%s type=%s",
                    resource.videoId,
                    error::class.simpleName,
                )
                null
            }
        }

    override fun swapToPreloadedQueueNext(
        token: AndroidPlaybackPlayer.PlaybackPreloadToken,
        resource: PlaybackResource,
        song: SongItem?,
        transitionGain: Float,
        fadeOutEndPositionMs: Long?,
    ): Boolean = swapToPreloaded(token, resource, song, transitionGain, fadeOutEndPositionMs)

    override fun cancelNext() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            cancelNextInternal()
        } else {
            scope.launch { cancelNextInternal() }
        }
    }

    override fun setTransitionVolume(level: Float) {
        transitionGain = (level / 100f).coerceIn(0f, 1f)
        applyPlaybackGains()
    }

    override fun setNextVolume(level: Float) {
        nextTransitionGain = (level / 100f).coerceIn(0f, 1f)
        applyPlaybackGains()
    }

    private fun setPlaybackParameters(
        player: ExoPlayer,
        parameters: PlaybackParameters,
    ) {
        if (parameters.speed == 1f && parameters.pitch == 1f) {
            player.playbackParameters = parameters
            updateOffloadPreferences(player, parameters)
        } else {
            updateOffloadPreferences(player, parameters)
            player.playbackParameters = parameters
        }
    }

    private fun updateOffloadPreferences(
        player: ExoPlayer,
        parameters: PlaybackParameters = player.playbackParameters,
    ) {
        val resource =
            if (player === exo) {
                currentResource
            } else if (player === nextPlayer) {
                nextResource
            } else {
                null
            }
        val normalizationGain = resource.normalizationGain()
        val canOffload =
            startup.isReady && player === exo && normalizationProcessors[player] != null &&
                silenceSupport.keys.none { it !== player && it.audioSessionId == player.audioSessionId } &&
                (nextPlaylistIndex == C.INDEX_UNSET || nextResource.normalizationGain() <= 1f) &&
                AudioOffloadEligibility(
                    equalizer = EqualizerProfiles.configuration,
                    normalizationGain = normalizationGain,
                    skipSilence = Settings.shared.skipSilence,
                    speed = parameters.speed,
                    pitch = parameters.pitch,
                    // Offload bypasses the splice, which a mixed playlist's queue needs.
                    crossfade = Settings.shared.crossfadeEnabled || spliceProcessors[player]?.mixing == true,
                    meterActive = AudioSpectrumMeter.hasConsumers.value,
                    audioResourceAvailable = resource != null,
                    outputFailed = offloadFailed,
                ).canOffload
        val requireGapless =
            nextPlaylistIndex != C.INDEX_UNSET &&
                Settings.shared.crossfadeGapless &&
                songsShareAlbum(currentSongValue, nextPlaylistSong)
        val mode =
            if (canOffload) AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED else AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
        val current = player.trackSelectionParameters.audioOffloadPreferences
        if (current.audioOffloadMode == mode && (!canOffload || current.isGaplessSupportRequired == requireGapless)) {
            silenceSupport[player]?.audioOffloadPreferences = current
            return
        }
        val preferences =
            AudioOffloadPreferences
                .Builder()
                .setAudioOffloadMode(mode)
                .setIsGaplessSupportRequired(requireGapless)
                .build()
        silenceSupport[player]?.audioOffloadPreferences = preferences
        player.trackSelectionParameters =
            player.trackSelectionParameters
                .buildUpon()
                .setAudioOffloadPreferences(preferences)
                .build()
    }

    override fun setCrossfadeProgress(
        progress: Float,
        durationMs: Long,
    ) {
        val tail = fadingOut
        val outgoing = tail?.player ?: exo
        val incoming = if (tail != null) exo else nextPlayer ?: return
        val (outgoingGain, incomingGain) = playbackCrossfadeGains(progress)
        if (tail == null) {
            transitionGain = outgoingGain
            nextTransitionGain = incomingGain
        } else {
            tail.gain = outgoingGain
            transitionGain = incomingGain
        }
        val outgoingTracker = silenceSupport.getValue(outgoing).playoutTracker
        val incomingTracker = silenceSupport.getValue(incoming).playoutTracker
        val outgoingOutput = outgoingTracker.pcmOutput
        if (outgoingOutput != null && incomingTracker.pcmOutput != null) {
            val duration = durationMs.coerceAtLeast(1L)
            val speed = _playbackSpeed.value
            outgoingTracker.fade = PcmCrossfade.Fade(incoming = false, progress, duration, speed, outgoingOutput)
            incomingTracker.fade = PcmCrossfade.Fade(incoming = true, progress, duration, speed, outgoingOutput)
        } else {
            outgoingTracker.fade = null
            incomingTracker.fade = null
        }
        applyPlaybackGains()
    }

    private fun applyPlaybackGains() {
        normalizationProcessors[exo]?.let {
            it.resource = currentResource
        }
        nextPlayer?.let { player ->
            normalizationProcessors[player]?.let {
                it.resource = nextResource
            }
        }
        updateOffloadPreferences(exo)
        nextPlayer?.let { updateOffloadPreferences(it) }
        applyPlayerGain(exo, currentResource, transitionGain)
        nextPlayer?.let { applyPlayerGain(it, nextResource, nextTransitionGain) }
        fadingOut?.let { tail ->
            normalizationProcessors[tail.player]?.resource = tail.resource
            applyPlayerGain(tail.player, tail.resource, tail.gain)
        }
    }

    private fun applyPlayerGain(
        player: ExoPlayer,
        resource: PlaybackResource?,
        gain: Float,
    ) {
        val tracker = silenceSupport[player]?.playoutTracker ?: return
        player.volume =
            playbackOutputGain(
                effectivePlaybackVolume(_volume.value, audioOutputEnabled),
                sleepTimerGain,
                if (tracker.fade == null) gain else 1f,
                if (spliceProcessors[player]?.mixing == true) 1f else resource.normalizationGain().coerceAtMost(1f),
            )
        if (player === exo || (player === nextPlayer && nextStarted)) tracker.waitingForStart = false
    }

    override val automixSpliceSampleRate: Int?
        get() = if (activeMediaSource is AutomixMediaSource) spliceProcessors[exo]?.spliceSampleRate else null

    override fun armAutomixSplice(
        token: AndroidPlaybackPlayer.PlaybackPreloadToken,
        transition: AutomixTransition,
    ): Boolean {
        if (token != nextToken || nextPlaylistIndex == C.INDEX_UNSET || currentInstance != nextExpectedCurrentInstanceId) return false
        if (nextMediaSource !is AutomixMediaSource || !canArmAutomixSplice(transition, AUTOMIX_ARM_LEAD_MS)) return false
        val periodUid = exo.currentTimeline.getUidOfPeriod(exo.currentPeriodIndex)
        val next = nextResource ?: return false
        val endUs = (transition.endFrame * C.MICROS_PER_SECOND + transition.sampleRate / 2) / transition.sampleRate
        val clipped = clippedItem(endUs) ?: return false
        if (spliceProcessors[exo]?.arm(transition, periodUid, next) != true) return false
        automixToken = token
        automixHandoffMs = endUs / 1000
        automixTransition = transition
        automixOutgoingKey = currentQueueEntryKey()
        exo.replaceMediaItem(exo.currentMediaItemIndex, clipped)
        return true
    }

    // Offloaded audio bypasses the processors, and a splice armed late would jump into the middle of the mix.
    override fun canArmAutomixSplice(
        transition: AutomixTransition,
        leadMs: Long,
    ): Boolean =
        activeMediaSource is AutomixMediaSource && audioTrackConfigurations[exo]?.offload != true &&
            getRealtimePositionMs() < transition.fadeStartMs - leadMs &&
            spliceProcessors[exo]?.accepts(transition) == true

    private fun clippedItem(endUs: Long): MediaItem? {
        val item = exo.currentMediaItem ?: return null
        val clip =
            item.clippingConfiguration
                .buildUpon()
                .setEndPositionUs(endUs)
                .build()
        return item
            .buildUpon()
            .setClippingConfiguration(clip)
            .build()
            .takeIf { activeMediaSource?.canUpdateMediaItem(it) == true }
    }

    private fun disarmAutomixSplice(reason: String = "preload cancelled") {
        if (automixToken != null) {
            normalizationProcessors[exo]?.refreshGain()
            if (exo.currentMediaItemIndex == nextPlaylistIndex) {
                val source = nextMediaSource as? AutomixMediaSource
                exo.createMessage { _, _ -> source?.clearEntry() }.send()
            } else {
                clippedItem(C.TIME_END_OF_SOURCE)?.let { exo.replaceMediaItem(exo.currentMediaItemIndex, it) }
            }
        }
        automixToken = null
        automixHandoffMs = C.TIME_UNSET
        automixTransition = null
        automixOutgoingKey = null
        spliceProcessors.values.forEach { it.disarm(reason) }
    }

    /** A replaced or reused player dropped the splice, so the preload would start the next song past a mix nobody heard. */
    private fun isAutomixSpliceLost(token: AndroidPlaybackPlayer.PlaybackPreloadToken): Boolean =
        token == automixToken && spliceProcessors[exo]?.isArmed != true

    override fun startNextPlayback(): Boolean {
        if (playbackTransitions.recovering) return false
        if (nextPlaylistIndex != C.INDEX_UNSET) return exo.currentMediaItemIndex == nextPlaylistIndex
        if (!isPreloadedPlaybackActive(nextToken ?: return false)) return false
        nextStarted = true
        if (nextTransitionGain == 0f) {
            setCrossfadeProgress(0f, _duration.value - getRealtimePositionMs())
        } else {
            applyPlaybackGains()
        }
        syncNextPlayback()
        return true
    }

    override fun holdNextPlaybackAtStart() {
        val candidate = nextPlayer ?: return
        if (!nextStarted) return
        candidate.pause()
        recordSeek(candidate, 0L, PlaybackSeekSource("replacement", mapOf("reason" to "crossfade_hold")))
        candidate.seekTo(0L)
        nextHeldAtStart = true
    }

    override fun resumeNextPlayback() {
        if (nextStarted) {
            nextHeldAtStart = false
            syncNextPlayback()
        }
    }

    private fun syncNextPlayback() {
        if (nextStarted) nextPlayer?.let(systemAudioEffects::attach)
        nextPlayer?.playWhenReady =
            exo.playWhenReady && nextStarted && !nextHeldAtStart &&
            exo.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS
    }

    override fun isPreloadedPlaybackActive(token: AndroidPlaybackPlayer.PlaybackPreloadToken): Boolean {
        val candidate = if (nextPlaylistIndex != C.INDEX_UNSET) exo else nextPlayer ?: return false
        return token == nextToken &&
            !nextFailed &&
            !isAutomixSpliceLost(token) &&
            (candidate === exo || nextStarted || spliceProcessors[candidate]?.mixing == isMixQueue()) &&
            candidate.playerError == null &&
            candidate.playbackState != Player.STATE_ENDED
    }

    private fun isCurrentNext(
        candidate: ExoPlayer,
        token: AndroidPlaybackPlayer.PlaybackPreloadToken,
    ): Boolean = candidate === nextPlayer && token == nextToken

    private fun reportNextPlaybackSample(
        candidate: ExoPlayer,
        token: AndroidPlaybackPlayer.PlaybackPreloadToken,
        resource: PlaybackResource,
        reporter: YouTubePlaybackReporter,
    ) {
        if (!isCurrentNext(candidate, token)) return
        reporter.onPlaybackSample(
            playbackInstanceId = token.playerInstanceId,
            resource = resource,
            positionMs = candidate.currentPosition.coerceAtLeast(0L),
            isRendering = candidate.isPlaying,
            wantsPlayback = candidate.playWhenReady,
            playbackSpeed = _playbackSpeed.value,
        )
    }

    private fun retirePlaybackReporter(reporter: YouTubePlaybackReporter) {
        scope.launch {
            reporter.awaitPendingPings()
            playbackReporters -= reporter
        }
    }

    private fun cancelNextIfQueueTargetChanged() {
        val cancelMix =
            automixTransition?.let {
                automixOutgoingKey != currentQueueEntryKey() ||
                    ((isShuffleEnabled || mixingOrigin == null) && getRealtimePositionMs() < it.fadeStartMs)
            } == true
        if (cancelMix ||
            isPreloadedQueueTargetChanged(nextToken, queue.peekNext()?.id) ||
            (
                nextPlaylistIndex != C.INDEX_UNSET &&
                    nextPlaylistQueueEntryKey !=
                    queue.state.value.entries
                        .getOrNull(queue.currentIndex.value + 1)
                        ?.key
            )
        ) {
            cancelNextInternal()
        }
    }

    private fun removeFinishedPlaylistItems() {
        val currentIndex = exo.currentMediaItemIndex
        if (currentIndex <= 0) return
        // Queue promotion can run later, so keep its preload index aligned with the trimmed playlist.
        if (nextPlaylistIndex != C.INDEX_UNSET) nextPlaylistIndex -= currentIndex
        exo.removeMediaItems(0, currentIndex)
    }

    private fun cancelNextInternal(preserveTransitionGain: Boolean = false) {
        nextGeneration++
        val playlistIndex = nextPlaylistIndex
        val isPlayingPreload = playlistIndex in 0 until exo.mediaItemCount && playlistIndex == exo.currentMediaItemIndex
        val token = nextToken
        val resource = nextResource
        if (isPlayingPreload && token != null && resource != null) {
            val selectedSong = nextPlaylistSong
            val sourceSong = nextPlaylistSourceSong
            val queueSong = queue.peekNext()?.let(SongMetadataState::apply)
            val song =
                if (selectedSong != null && sourceSong != null && queueSong != null) {
                    mergeSelectedQueueSong(selectedSong, sourceSong, queueSong)
                } else {
                    selectedSong
                }
            if (swapToPreloaded(token, resource, song, 1f)) return
        }
        disarmAutomixSplice()
        val restorePositionMs = nextPlaylistPreviousPositionMs ?: _currentPosition.value
        if (isPlayingPreload) exo.stop()
        nextPlaylistIndex = C.INDEX_UNSET
        nextPlaylistQueueEntryKey = null
        nextPlaylistSong = null
        nextPlaylistSourceSong = null
        nextPlaylistPreviousPositionMs = null
        nextPlaylistFailure = null
        if (playlistIndex in 0 until exo.mediaItemCount && !isPlayingPreload) exo.removeMediaItem(playlistIndex)
        val candidate = nextPlayer
        val reporter = nextPlaybackReporter
        val listener = nextPlayerListener
        val audioSource = nextAudioSource
        val videoSource = nextVideoSource
        nextProgressJob?.cancel()
        nextProgressJob = null
        nextPlayerListener = null
        nextPlayer = null
        nextAudioSource = null
        nextVideoSource = null
        nextMediaSource = null
        nextResource = null
        nextToken = null
        nextExpectedCurrentInstanceId = 0L
        nextExpectedCurrentVideoId = null
        nextStarted = false
        nextHeldAtStart = false
        nextFailed = false
        nextPlaybackReporter = null
        cancelSecondaryPlayback(
            detachPlayer = { listener?.let { candidate?.removeListener(it) } },
            closeSources = {
                audioSource?.closePlaybackSource()
                videoSource?.closePlaybackSource()
            },
            stopReporting = {
                if (token != null && reporter != null) {
                    reporter.onPlaybackStopped(token.playerInstanceId, candidate?.currentPosition?.coerceAtLeast(0L) ?: 0L)
                    retirePlaybackReporter(reporter)
                }
            },
            releasePlayer = { candidate?.let(::releasePlayer) },
        )
        // An outgoing tail owns the promoted track's gain until it finishes.
        if (!preserveTransitionGain && fadingOut == null) {
            transitionGain = 1f
            silenceSupport[exo]?.playoutTracker?.fade = null
        }
        nextTransitionGain = 0f
        if (isPlayingPreload) restoreCurrentPlaylistItem(restorePositionMs)
        applyPlaybackGains()
    }

    private fun restoreCurrentPlaylistItem(positionMs: Long) {
        val resource = currentResource ?: return
        sabrPlaybackCache.release(activeAudioSource)
        activeAudioSource?.closePlaybackSource()
        activeVideoSource?.closePlaybackSource()
        activeAudioSource = null
        activeVideoSource = null
        try {
            val source =
                buildSource(
                    resource,
                    onAudioSourceOpened = { activeAudioSource = it },
                    onVideoSourceOpened = { activeVideoSource = it },
                    deferAudioStart = true,
                )
            activeAudioSource?.updatePlaybackPosition(positionMs)
            recordSeek(exo, positionMs, PlaybackSeekSource("queue_restore", mapOf("reason" to "cancel_playing_preload")), resource.videoId)
            exo.setMediaSource(source, positionMs)
            activeMediaSource = source
            exo.prepare()
            sabrPlaybackCache.start(
                currentSongValue?.id ?: resource.videoId,
                resource,
                activeAudioSource,
                exo.isPlaying,
                newPlayback = false,
            )
        } catch (error: Exception) {
            reportPlaybackFailure(error)
        }
    }

    private fun swapToPreloaded(
        token: AndroidPlaybackPlayer.PlaybackPreloadToken,
        resource: PlaybackResource,
        playbackSong: SongItem?,
        initialTransitionGain: Float,
        fadeOutEndPositionMs: Long? = null,
    ): Boolean {
        finishFadingOut()
        if (!isPreloadedPlaybackActive(token)) return false
        val playlistIndex = nextPlaylistIndex
        val usesPlaylist = playlistIndex != C.INDEX_UNSET
        val candidate = if (usesPlaylist) exo else nextPlayer ?: return false
        if (
            resource != nextResource ||
            currentInstance != nextExpectedCurrentInstanceId ||
            currentResource?.videoId != nextExpectedCurrentVideoId
        ) {
            return false
        }
        if (usesPlaylist &&
            nextPlaylistQueueEntryKey !=
            queue.state.value.entries
                .getOrNull(queue.currentIndex.value + 1)
                ?.key
        ) {
            return false
        }
        val queueSong = queue.peekNext()?.takeIf { it.id == token.queueSongId } ?: return false
        val nextEntryKey = queue.state.value.let { it.entries.getOrNull(it.currentIndex + 1)?.key }
        val promotionGeneration = requestCounter
        val song = playbackSong ?: queueSong
        if (song.id != resource.videoId) return false
        val incomingReporter = nextPlaybackReporter ?: return false
        val previous = exo
        val previousReporter = playbackReporter
        val previousInstance = currentInstance
        val previousPosition = nextPlaylistPreviousPositionMs ?: previous.currentPosition.coerceAtLeast(0L)
        val shouldPlay = previous.playWhenReady
        val keepOutgoingTail = fadeOutEndPositionMs != null && canFadeOutAfterPromotion && previous.isPlaying
        if (usesPlaylist) {
            if (candidate.currentMediaItemIndex != playlistIndex) {
                if (token == automixToken) candidate.seekToDefaultPosition(playlistIndex) else candidate.seekTo(playlistIndex, 0L)
            }
        } else {
            removeVideoSurface(previous, activeVideoSurface)
            detachPlayerListeners(previous)
        }
        if (usesPlaylist && token != automixToken && isMixQueue()) {
            Timber.tag("Automix").d("Handed over to %s PCM join skipped: plain gapless preload", resource.videoId)
        }
        disarmAutomixSplice("promoted before matching PCM")
        nextProgressJob?.cancel()
        nextProgressJob = null
        nextPlayerListener?.let(candidate::removeListener)
        nextPlayerListener = null
        exo = candidate
        val mixing = isMixQueue()
        if (spliceProcessors[candidate]?.mixing != mixing) {
            spliceProcessors[candidate]?.mixing = mixing
            normalizationProcessors[candidate]?.refreshGain()
        }
        candidate.repeatMode = if (repeatOneEnabled) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        if (!usesPlaylist) offloadSleepStallTracker.reset()
        val outgoingAudioSource = activeAudioSource
        // Snapshot the outgoing cache entry before the incoming track takes ownership; the tail keeps its source open.
        sabrPlaybackCache.release(outgoingAudioSource)
        if (keepOutgoingTail) {
            fadingOut =
                FadingOutPlayer(
                    player = previous,
                    songId = currentSongValue?.id,
                    reporter = previousReporter,
                    instanceId = previousInstance,
                    resource = currentResource,
                    audioSource = outgoingAudioSource,
                    startPositionMs = previousPosition,
                    endPositionMs = requireNotNull(fadeOutEndPositionMs),
                ).also(FadingOutPlayer::startSampling)
        } else {
            outgoingAudioSource?.closePlaybackSource()
        }
        activeVideoSource?.closePlaybackSource()
        activeAudioSource = nextAudioSource
        activeVideoSource = nextVideoSource
        activeMediaSource = nextMediaSource
        updateVideoProducer(activeVideoSource, activeVideoSurface != null)
        nextPlayer = null
        nextPlaylistIndex = C.INDEX_UNSET
        nextPlaylistQueueEntryKey = null
        nextPlaylistSong = null
        nextPlaylistSourceSong = null
        nextPlaylistPreviousPositionMs = null
        nextPlaylistFailure = null
        nextAudioSource = null
        nextVideoSource = null
        nextMediaSource = null
        nextResource = null
        nextToken = null
        nextExpectedCurrentInstanceId = 0L
        nextExpectedCurrentVideoId = null
        nextStarted = false
        nextHeldAtStart = false
        nextFailed = false
        nextPlaybackReporter = null
        currentResource = resource
        _currentPlaybackResource.value = resource
        currentInstance = token.playerInstanceId
        playbackReporter = incomingReporter
        eofInstance = currentInstance
        lastEofInstance = 0L
        minimumPositionMs = candidate.currentPosition.coerceAtLeast(0L)
        _currentPosition.value = minimumPositionMs
        _bufferedPosition.value = candidate.bufferedPosition.coerceAtLeast(0L)
        val effectiveSong = song.matchingLiveState(resource)
        _duration.value =
            playbackDurationMs(
                backendDurationMs = candidate.duration,
                selectedSong = effectiveSong,
                playbackPrepared = true,
                isLive = resource.isLive || effectiveSong.isLive || candidate.isCurrentMediaItemLive,
            )
        if (!usesPlaylist) attachPlayerListeners(candidate)
        setVideoTrackEnabled(candidate, activeVideoSurface != null)
        applyVideoSurface(candidate, activeVideoSurface)
        if (!keepOutgoingTail) silenceSupport[candidate]?.playoutTracker?.fade = null
        // Without a retained tail nothing would ramp the incoming gain, so it starts at full volume.
        transitionGain = if (fadeOutEndPositionMs != null && !keepOutgoingTail) 1f else initialTransitionGain.coerceIn(0f, 1f)
        nextTransitionGain = 0f
        if (usesPlaylist) {
            removeFinishedPlaylistItems()
            applyPlaybackGains()
        } else {
            transferPlaybackAudioFocus(
                retirePrimary = {
                    if (keepOutgoingTail) {
                        // The tail keeps playing without audio focus so the promoted player can take it.
                        previous.setAudioAttributes(playbackAudioAttributes, false)
                    } else {
                        previous.playWhenReady = false
                        releasePlayer(previous)
                    }
                },
                enablePromotedPlayer = {
                    applyPlaybackGains()
                    candidate.setAudioAttributes(playbackAudioAttributes, shouldHandleAudioFocus())
                    candidate.playWhenReady = shouldPlay
                },
            )
        }
        _isPlaying.value = candidate.isPlaying
        _playbackSuppressionReason.value = candidate.playbackSuppressionReason
        queue.next()
        preloadedQueueOccurrence =
            if (effectiveSong.id != queueSong.id || effectiveSong.isLive != queueSong.isLive) {
                queue.replaceCurrent(effectiveSong)
                null
            } else {
                nextEntryKey
                    ?.takeIf {
                        effectiveSong !== queueSong && it == currentQueueEntryKey() && requestCounter == promotionGeneration
                    }?.let { PromotedQueueOccurrence(it, currentInstance, promotionGeneration) }
            }
        sabrPlaybackCache.start(effectiveSong.id, resource, activeAudioSource, candidate.isPlaying, newPlayback = true)
        onPreloadedPlaybackCommitted?.invoke(effectiveSong, resource)
        currentSongValue = effectiveSong
        _currentSong.value = effectiveSong
        _loadError.value = null
        PlaybackEventLog.info(
            PlaybackEventKind.PLAYER,
            if (usesPlaylist) "Android playlist advanced to next track." else "Android next player promoted to main.",
            videoId = resource.videoId,
            details =
                mapOf(
                    "queueSongId" to effectiveSong.id,
                    "playbackInstanceId" to currentInstance.toString(),
                    "playbackPositionMs" to getRealtimePositionMs().toString(),
                    "playWhenReady" to candidate.playWhenReady.toString(),
                ),
        )
        val tail = fadingOut
        if (tail != null) {
            tail.job = scope.launch { runFadeOut(tail) }
        } else {
            if (previousInstance > 0L) previousReporter.onPlaybackStopped(previousInstance, previousPosition)
            retirePlaybackReporter(previousReporter)
        }
        return true
    }

    // Runs on the outgoing player's own clock so the fade still completes if the promoted player buffers.
    private suspend fun runFadeOut(tail: FadingOutPlayer) {
        while (currentCoroutineContext().isActive && fadingOut === tail) {
            val promotedHeld = !exo.playWhenReady || exo.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE
            val tailStopped = !tail.player.isPlaying
            val nowMs = SystemClock.elapsedRealtime()
            val tailPositionMs = tail.positionMs()
            tail.audioSource?.updatePlaybackPosition(tailPositionMs)
            if (tailPositionMs > tail.lastProgressPositionMs) {
                tail.lastProgressPositionMs = tailPositionMs
                tail.stalledSinceMs = null
            } else if (tail.stalledSinceMs == null) {
                tail.stalledSinceMs = nowMs
            }
            // A tail that stops advancing would hold the promoted track at reduced gain, so it ends after a short stall.
            val tailStalled = tail.stalledSinceMs?.let { nowMs - it >= FADE_OUT_STALL_TIMEOUT_MS } == true
            val progress =
                playbackCrossfadeProgress(
                    tail.startPositionMs,
                    tail.endPositionMs,
                    tailPositionMs,
                    outgoingHasEnded = tail.player.playbackState == Player.STATE_ENDED,
                )
            if (promotedHeld || tailStopped || tailStalled || progress >= 1f) {
                finishFadingOut()
                return
            }
            setCrossfadeProgress(progress, tail.endPositionMs - tail.startPositionMs)
            tail.reporter.onPlaybackSample(
                playbackInstanceId = tail.instanceId,
                resource = tail.resource,
                positionMs = tailPositionMs,
                isRendering = tail.player.isPlaying,
                wantsPlayback = tail.player.playWhenReady,
                playbackSpeed = _playbackSpeed.value,
            )
            delay(FADE_OUT_UPDATE_INTERVAL_MS)
        }
    }

    private fun finishFadingOut() {
        val tail = fadingOut ?: return
        // The cache entry was snapshotted at promotion; the fade-out time and a download finished during it still count.
        sabrPlaybackCache.completeReleased(tail.audioSource, tail.stopSampling())
        fadingOut = null
        tail.job?.cancel()
        if (tail.instanceId > 0L) tail.reporter.onPlaybackStopped(tail.instanceId, tail.positionMs())
        retirePlaybackReporter(tail.reporter)
        tail.player.playWhenReady = false
        releasePlayer(tail.player)
        tail.audioSource?.closePlaybackSource()
        silenceSupport[exo]?.playoutTracker?.fade = null
        transitionGain = 1f
        applyPlaybackGains()
    }

    override fun invalidateActiveStreamForNetworkChange() {
        if (!shouldRecoverPlaybackOnNetworkChange(currentResource, exo.playerError != null, exo.playWhenReady)) return
        exo.playerError?.let(::reportPlaybackFailure)
    }

    override suspend fun refreshPlaybackResource(wantVideo: Boolean): Boolean {
        val song = currentSongValue ?: return false
        val resource = currentResource ?: return false
        val instance = currentInstance
        val resolver = GlobalYouTubeRepository.streamResolver ?: return false
        return try {
            val refreshed =
                resolver.refresh(
                    resource.videoId,
                    song.toAndroidContentHints(wantVideo = wantVideo),
                    sourceSong = song,
                )
            if (currentInstance != instance || currentSongValue?.id != song.id || currentResource !== resource) {
                false
            } else {
                closeActiveVideoSource()
                currentResource = refreshed
                _currentPlaybackResource.value = refreshed
                applyPlaybackGains()
                true
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            false
        }
    }

    override fun createSabrVideoSource(resource: PlaybackResource): SeekableMediaSource? {
        closeActiveVideoSource()
        return resource.sabrVideoBootstrap?.let { bootstrap ->
            SabrInputStream(
                mediaSize = bootstrap.selectedVideoContentLengthBytes ?: resource.videoContentLengthBytes,
                streamFactory = { initial, position ->
                    sabrVideoPlaybackChunks(
                        partialSegments = true,
                        httpClient = GlobalYouTube.client,
                        bootstrap = bootstrap,
                        playbackPositionMs = position,
                        initialPlayerTimeMs = initial,
                        logger = MetrolistInnerTubeLogger,
                        tokenSupplier = resource.sabrTokenSupplier,
                        onAttestationPending = resource.onSabrAttestationPending,
                    )
                },
                seekPrerollMs = SabrInputStream.VIDEO_SEEK_PREROLL_MS,
                initialPlayerTimeMs = getRealtimePositionMs(),
                tempDirectory = context.cacheDir,
            ).also { activeVideoSource = it }
        }
    }

    override suspend fun prepareAndPlay(
        song: SongItem,
        resource: PlaybackResource,
        positionMs: Long,
        resumePlayback: Boolean,
        shouldCommit: () -> Boolean,
        onPrepareFailure: (Throwable?) -> Unit,
        recoveryPlaybackInstanceId: Long?,
        replaceCurrentQueueItem: Boolean,
        positionMsProvider: (() -> Long)?,
        playWhenReadyProvider: (() -> Boolean)?,
        replaceInForeground: Boolean,
        freshAudioSession: Boolean,
        stageQueueReplacement: Boolean,
        seekSource: PlaybackSeekSource?,
    ): Boolean =
        withContext(Dispatchers.Main.immediate) {
            finishFadingOut()
            Timber.tag(MUSIC_VIDEO_TAG).d(
                "prepare requested player=%s videoId=%s positionMs=%d resume=%s recoveryInstance=%s replaceQueueItem=%s %s",
                playerId(),
                resource.videoId,
                positionMs,
                resumePlayback,
                recoveryPlaybackInstanceId,
                replaceCurrentQueueItem,
                resourceSummary(resource),
            )
            val preparedResource =
                if (recoveryPlaybackInstanceId == null) {
                    resource
                } else {
                    if (
                        recoveryPlaybackInstanceId != currentInstance ||
                        currentResource?.videoId != resource.videoId
                    ) {
                        Timber.tag(MUSIC_VIDEO_TAG).d(
                            "prepare rejected stale recovery requestedInstance=%s currentInstance=%d requestedVideoId=%s currentVideoId=%s",
                            recoveryPlaybackInstanceId,
                            currentInstance,
                            resource.videoId,
                            currentResource?.videoId,
                        )
                        return@withContext false
                    }
                    currentResource
                        ?.playbackTracking
                        ?.clientPlaybackNonce
                        ?.let(resource::withClientPlaybackNonce)
                        ?: resource
                }
            if (!shouldCommit()) {
                Timber.tag(MUSIC_VIDEO_TAG).d(
                    "prepare discarded before commit videoId=%s currentInstance=%d recoveryInstance=%s",
                    preparedResource.videoId,
                    currentInstance,
                    recoveryPlaybackInstanceId,
                )
                return@withContext false
            }
            cancelNextInternal()

            val previousPlayer = exo
            val queueSongAtPreparation = queue.currentSong()?.let(SongMetadataState::apply)
            val previousResource = currentResource
            val previousAudioSource = activeAudioSource
            val previousVideoSource = activeVideoSource
            val previousMediaSource = activeMediaSource
            val previousInstance = currentInstance
            val previousPosition = previousPlayer.currentPosition.coerceAtLeast(0L)
            val prepareInBackground =
                stageQueueReplacement || (previousInstance > 0L && (freshAudioSession || !replaceInForeground) && !queueTrackChangePending)
            val preparationSeekSource =
                seekSource ?: PlaybackSeekSource(
                    if (recoveryPlaybackInstanceId != null) "recovery" else "queue_restore",
                    mapOf("reason" to if (freshAudioSession) "fresh_audio_session" else "prepare"),
                )

            fun recoveryPosition(): Long = positionAcrossStreams(previousResource, preparedResource, getRealtimePositionMs())
            val initialTargetPosition = if (recoveryPlaybackInstanceId != null) recoveryPosition() else positionMs.coerceAtLeast(0L)

            val targetPlaying =
                playbackIntentForPreparation(
                    player = previousPlayer,
                    resumePlayback = resumePlayback,
                    preserveCurrentIntent = prepareInBackground || queueTrackChangePending || recoveryPlaybackInstanceId != null,
                    playWhenReadyProvider = playWhenReadyProvider,
                )

            fun warmingPlayback() = targetPlaying() && previousPlayer.isPlaying

            fun currentTargetPosition(): Long =
                if (recoveryPlaybackInstanceId != null) {
                    recoveryPosition()
                } else {
                    positionMsProvider?.invoke()?.coerceAtLeast(0L)
                        ?: catchUpPlaybackPosition(
                            initialTargetPosition,
                            previousPosition,
                            previousPlayer.currentPosition,
                        )
                }
            // A stuck output still counts as playing, and a replacement cannot line up with a position that never moves.
            val stalledSourceReplacement =
                recoveryPlaybackInstanceId != null &&
                    (!previousPlayer.isPlaying || previousPlayer.currentPosition == stalledOutputPositionMs)
            var nextAudioSource: SeekableMediaSource? = null
            var nextVideoSource: SeekableMediaSource? = null
            Timber.tag(MUSIC_VIDEO_TAG).d(
                "media source building videoId=%s hasVideo=%s directVideo=%s sabrVideo=%s background=%s",
                preparedResource.videoId,
                preparedResource.hasVideo,
                preparedResource.hasDirectVideo,
                preparedResource.hasSabrVideo,
                prepareInBackground,
            )
            val preparationDetails =
                preparationSeekSource.logDetails +
                    mapOf(
                        "queueSongId" to (queueSongAtPreparation?.id ?: "none"),
                        "targetSongId" to song.id,
                        "audioVideoId" to (
                            preparedResource.sabrBootstrap?.videoId ?: preparedResource.musicVideoId ?: preparedResource.videoId
                        ),
                        "previousResourceId" to (currentResource?.videoId ?: "none"),
                        "previousPlaybackInstanceId" to previousInstance.toString(),
                        "queueRequestId" to latestQueuePlaybackRequestId.toString(),
                        "recoveryPlaybackInstanceId" to (recoveryPlaybackInstanceId?.toString() ?: "none"),
                        "replaceCurrentQueueItem" to replaceCurrentQueueItem.toString(),
                        "prepareInBackground" to prepareInBackground.toString(),
                        "freshAudioSession" to freshAudioSession.toString(),
                        "hasVideo" to preparedResource.hasVideo.toString(),
                    )
            PlaybackEventLog.info(
                PlaybackEventKind.PLAYER,
                "Android main player preparation started.",
                videoId = preparedResource.videoId,
                clientName = preparedResource.clientName,
                profileId = preparedResource.profileId,
                details = preparationDetails + mapOf("playbackPositionMs" to initialTargetPosition.toString()),
            )
            val cachedAudioSource =
                (previousAudioSource as? SabrInputStream)?.takeIf {
                    recoveryPlaybackInstanceId == null && currentResource?.hasSameSabrAudio(preparedResource) == true
                }
            val mediaSource =
                try {
                    buildSource(
                        resource = preparedResource,
                        onAudioSourceOpened = { source -> nextAudioSource = source },
                        onVideoSourceOpened = { source -> nextVideoSource = source },
                        deferAudioStart = cachedAudioSource != null,
                        initialPositionMs = initialTargetPosition,
                    )
                } catch (error: Exception) {
                    for (source in listOfNotNull(nextAudioSource, nextVideoSource)) {
                        try {
                            source.closePlaybackSource()
                        } catch (closeError: Exception) {
                            error.addSuppressed(closeError)
                        }
                    }
                    if (error is CancellationException) throw error
                    recordPlaybackFailure(
                        message = "Android media source construction failed.",
                        failure =
                            createPlaybackFailure(
                                stage = "prepare",
                                error = error,
                                resource = preparedResource,
                                player = previousPlayer,
                                playbackInstanceId = recoveryPlaybackInstanceId,
                            ),
                        resource = preparedResource,
                        player = previousPlayer,
                    )
                    onPrepareFailure(error)
                    return@withContext false
                }
            nextAudioSource?.updatePlaybackPosition(initialTargetPosition)
            nextVideoSource?.updatePlaybackPosition(initialTargetPosition)
            try {
                if (cachedAudioSource != null) {
                    withContext(Dispatchers.IO) {
                        (nextAudioSource as? SabrInputStream)?.shareCachedDataFrom(cachedAudioSource)
                    }
                }
            } catch (error: Throwable) {
                nextAudioSource?.closePlaybackSource()
                nextVideoSource?.closePlaybackSource()
                throw error
            }

            if (
                !isCurrentPreparedQueueReplacement(
                    requestIsCurrent = shouldCommit(),
                    playerIsCurrent = exo === previousPlayer,
                    expectedPlaybackInstanceId = previousInstance,
                    currentPlaybackInstanceId = currentInstance,
                )
            ) {
                nextAudioSource?.closePlaybackSource()
                nextVideoSource?.closePlaybackSource()
                return@withContext false
            }
            val candidate =
                if (prepareInBackground) {
                    createPlayer(
                        bufferForPlaybackMs = SWITCH_READY_BUFFER_MS.toInt(),
                        bufferForPlaybackAfterRebufferMs = SWITCH_READY_BUFFER_MS.toInt(),
                        role = AndroidPlaybackPlayerRole.SECONDARY,
                        sharedAudioSessionId = if (freshAudioSession) null else previousPlayer.audioSessionId,
                    )
                } else {
                    previousPlayer
                }
            spliceProcessors[candidate]?.mixing = isMixQueue()
            normalizationProcessors[candidate]?.resource = preparedResource
            setVideoTrackEnabled(
                candidate,
                shouldEnableVideoTrack(
                    hasVideo = preparedResource.hasVideo,
                    preserveWarmTrack = (prepareInBackground && canWarmVideoTrack()) || isVideoTransitionPending(),
                    hasSurface = activeVideoSurface != null,
                ),
            )
            var sourceCommitted = false
            var foregroundSourceReplaced = false
            var sourceSeekPending = false

            fun rollbackForegroundReplacement() {
                if (prepareInBackground || sourceCommitted || exo !== previousPlayer || currentInstance != previousInstance ||
                    queueTrackChangePending
                ) {
                    return
                }
                currentResource = previousResource
                normalizationProcessors[previousPlayer]?.resource = previousResource
                setVideoTrackEnabled(previousPlayer, previousResource?.hasVideo == true && activeVideoSurface != null)
                applyPlaybackGains()
                if (!foregroundSourceReplaced) return
                when {
                    previousMediaSource != null -> {
                        val restorePlayWhenReady = previousPlayer.playWhenReady
                        previousAudioSource?.updatePlaybackPosition(previousPosition)
                        previousVideoSource?.updatePlaybackPosition(previousPosition)
                        previousPlayer.setMediaSource(previousMediaSource, previousPosition)
                        previousPlayer.prepare()
                        previousPlayer.playWhenReady = restorePlayWhenReady
                        _wantsPlayback.value = restorePlayWhenReady
                    }

                    previousResource != null -> {
                        restoreCurrentPlaylistItem(previousPosition)
                    }

                    else -> {
                        previousPlayer.stop()
                        previousPlayer.clearMediaItems()
                    }
                }
            }
            val sourceSeekListener =
                object : Player.Listener {
                    override fun onPositionDiscontinuity(
                        oldPosition: Player.PositionInfo,
                        newPosition: Player.PositionInfo,
                        reason: Int,
                    ) {
                        if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
                            sourceSeekPending = true
                        }
                    }
                }
            if (prepareInBackground) previousPlayer.addListener(sourceSeekListener)
            try {
                if (prepareInBackground) {
                    candidate.volume = 0f
                    setPlaybackParameters(candidate, currentTempoPitch())
                    candidate.setPreferredAudioDevice(preferredAudioDevice)
                    candidate.playWhenReady = !stalledSourceReplacement && warmingPlayback()
                    val preparation =
                        if (stalledSourceReplacement) {
                            prepareStreamReplacement(candidate) {
                                recordSeek(candidate, initialTargetPosition, preparationSeekSource, preparedResource.videoId)
                                candidate.setMediaSource(mediaSource, initialTargetPosition)
                                candidate.prepare()
                            }
                        } else {
                            withTimeoutOrNull(PREPARATION_TIMEOUT_MS.milliseconds) {
                                when (
                                    val ready =
                                        awaitPlayerReady(candidate) {
                                            recordSeek(candidate, initialTargetPosition, preparationSeekSource, preparedResource.videoId)
                                            candidate.setMediaSource(mediaSource, initialTargetPosition)
                                            candidate.prepare()
                                        }
                                ) {
                                    is MediaPreparationResult.Failed -> {
                                        ready
                                    }

                                    MediaPreparationResult.Ready -> {
                                        var retargets = 0
                                        var catchUpUsed = false
                                        var playoutCheckpoint: AudioPlayoutTracker.Checkpoint? = null
                                        val playoutTracker = checkNotNull(silenceSupport[candidate]).playoutTracker
                                        while (shouldCommit() && exo === previousPlayer) {
                                            val liveTargetPosition = currentTargetPosition()
                                            candidate.playerError?.let {
                                                return@withTimeoutOrNull MediaPreparationResult.Failed(it)
                                            }
                                            when (
                                                warmReplacementAction(
                                                    targetPositionMs = liveTargetPosition,
                                                    replacementPositionMs = candidate.currentPosition,
                                                    sourcePlaying = warmingPlayback(),
                                                    candidateReady = candidate.playbackState == Player.STATE_READY,
                                                    candidatePlaying = candidate.isPlaying,
                                                    buffered =
                                                        hasSwitchBuffer(
                                                            candidate.bufferedPosition,
                                                            candidate.currentPosition,
                                                            candidate.duration,
                                                        ),
                                                    retargets = retargets,
                                                    sourceSeekPending = sourceSeekPending,
                                                    preservePosition = recoveryPlaybackInstanceId != null,
                                                    catchUpAudioDrained = playoutCheckpoint?.let(playoutTracker::hasPlayed) != false,
                                                    catchingUp = catchUpUsed,
                                                )
                                            ) {
                                                WarmReplacementAction.RETARGET -> {
                                                    candidate.playWhenReady = warmingPlayback()
                                                    setPlaybackParameters(candidate, currentTempoPitch())
                                                    // Seeking flushes the sped-up audio. Draining it would restart a paused replacement.
                                                    catchUpUsed = false
                                                    retargets++
                                                    sourceSeekPending = false
                                                    Timber.tag(MUSIC_VIDEO_TAG).d(
                                                        "replacement retarget videoId=%s fromMs=%d toMs=%d bufferedMs=%d",
                                                        preparedResource.videoId,
                                                        candidate.currentPosition,
                                                        liveTargetPosition,
                                                        candidate.bufferedPosition,
                                                    )
                                                    nextAudioSource?.updatePlaybackPosition(liveTargetPosition)
                                                    nextVideoSource?.updatePlaybackPosition(liveTargetPosition)
                                                    recordSeek(
                                                        candidate,
                                                        liveTargetPosition,
                                                        preparationSeekSource,
                                                        preparedResource.videoId,
                                                    )
                                                    candidate.seekTo(liveTargetPosition)
                                                }

                                                WarmReplacementAction.FAILED -> {
                                                    return@withTimeoutOrNull MediaPreparationResult.Failed(
                                                        IOException("Media3 replacement did not converge"),
                                                    )
                                                }

                                                WarmReplacementAction.CATCH_UP -> {
                                                    catchUpUsed = true
                                                    candidate.playWhenReady = true
                                                    val snapshot = currentTempoPitch()
                                                    val catchUpSpeed = warmReplacementCatchUpSpeed(snapshot.speed)
                                                    if (candidate.playbackParameters.speed !=
                                                        catchUpSpeed
                                                    ) {
                                                        setPlaybackParameters(candidate, PlaybackParameters(catchUpSpeed, snapshot.pitch))
                                                    }
                                                }

                                                WarmReplacementAction.DRAIN -> {
                                                    candidate.playWhenReady = true
                                                    setPlaybackParameters(candidate, currentTempoPitch())
                                                }

                                                WarmReplacementAction.WAIT_FOR_SOURCE -> {
                                                    candidate.playWhenReady = false
                                                    setPlaybackParameters(candidate, currentTempoPitch())
                                                }

                                                WarmReplacementAction.COMMIT -> {
                                                    val tempo = currentTempoPitch()
                                                    setPlaybackParameters(candidate, tempo)
                                                    if (!catchUpUsed) break
                                                    catchUpUsed = false
                                                    val checkpoint = CompletableDeferred<AudioPlayoutTracker.Checkpoint>()
                                                    candidate
                                                        .createMessage { _, _ ->
                                                            checkpoint.complete(playoutTracker.checkpoint(tempo))
                                                        }.send()
                                                    playoutCheckpoint = checkpoint.await()
                                                }

                                                WarmReplacementAction.WAIT -> {
                                                    candidate.playWhenReady = warmingPlayback()
                                                    setPlaybackParameters(candidate, currentTempoPitch())
                                                }
                                            }
                                            delay(15L.milliseconds)
                                        }
                                        MediaPreparationResult.Ready
                                    }
                                }
                            } ?: MediaPreparationResult.Failed(TimeoutException("Media3 replacement preparation timed out"))
                        }
                    if (preparation is MediaPreparationResult.Failed) {
                        Timber.tag(MUSIC_VIDEO_TAG).w(
                            "replacement prepare failed videoId=%s type=%s",
                            preparedResource.videoId,
                            preparation.error::class.simpleName,
                        )
                        val failure =
                            createPlaybackFailure(
                                stage = "prepare",
                                error = preparation.error,
                                resource = preparedResource,
                                player = candidate,
                                playbackInstanceId = recoveryPlaybackInstanceId,
                            )
                        recordPlaybackFailure(
                            message = "Android Media3 preparation failed.",
                            failure = failure,
                            resource = preparedResource,
                            player = candidate,
                        )
                        onPrepareFailure(preparation.error)
                        return@withContext false
                    }
                }

                if (
                    !shouldCommit() ||
                    exo !== previousPlayer ||
                    (
                        recoveryPlaybackInstanceId != null &&
                            (
                                recoveryPlaybackInstanceId != currentInstance ||
                                    currentResource?.videoId != preparedResource.videoId
                            )
                    )
                ) {
                    Timber.tag(MUSIC_VIDEO_TAG).d(
                        "prepare discarded after warmup videoId=%s currentInstance=%d recoveryInstance=%s",
                        preparedResource.videoId,
                        currentInstance,
                        recoveryPlaybackInstanceId,
                    )
                    return@withContext false
                }

                val targetPosition =
                    if (prepareInBackground || recoveryPlaybackInstanceId != null) {
                        currentTargetPosition()
                    } else {
                        initialTargetPosition
                    }
                val continuePlaying = targetPlaying()
                if (freshAudioSession && (
                        candidate === previousPlayer || candidate.audioSessionId <= 0 ||
                            candidate.audioSessionId == previousPlayer.audioSessionId
                    )
                ) {
                    onPrepareFailure(IOException("Media3 replacement did not create a fresh audio session"))
                    return@withContext false
                }
                if (
                    prepareInBackground && !stalledSourceReplacement &&
                    (
                        shouldRetargetWarmedReplacement(targetPosition, candidate.currentPosition, warmingPlayback()) ||
                            (recoveryPlaybackInstanceId != null && candidate.currentPosition < targetPosition)
                    )
                ) {
                    onPrepareFailure(IOException("Media3 replacement lost position convergence"))
                    return@withContext false
                }
                val previousStopPosition = previousPlayer.currentPosition.coerceAtLeast(0L)
                val committedPosition =
                    when {
                        prepareInBackground && !stalledSourceReplacement -> candidate.currentPosition.coerceAtLeast(0L)
                        stalledSourceReplacement && !sourceSeekPending -> maxOf(targetPosition, candidate.currentPosition)
                        else -> targetPosition
                    }

                if (prepareInBackground) {
                    setPlaybackParameters(candidate, currentTempoPitch())
                    candidate.setPreferredAudioDevice(preferredAudioDevice)
                    nextAudioSource?.updatePlaybackPosition(committedPosition)
                    nextVideoSource?.updatePlaybackPosition(committedPosition)
                    if (stalledSourceReplacement) {
                        recordSeek(candidate, committedPosition, preparationSeekSource, preparedResource.videoId)
                        candidate.seekTo(committedPosition)
                    }
                    candidate.playWhenReady = continuePlaying
                    val surface = activeVideoSurface
                    removeVideoSurface(previousPlayer, surface)
                    detachPlayerListeners(previousPlayer)
                    // Keep the shared effects session open while the outgoing player releases.
                    if (!freshAudioSession) systemAudioEffects.attach(candidate)
                    replaceAudioOutput(
                        outgoing = previousPlayer,
                        incoming = candidate,
                        releaseOutgoing = { releasePlayer(previousPlayer) },
                        promoteIncoming = {
                            offloadSleepStallTracker.reset()
                            exo = candidate
                            candidate.repeatMode = if (repeatOneEnabled) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                            currentResource = preparedResource
                            activeAudioSource = nextAudioSource
                            activeVideoSource = nextVideoSource
                            activeMediaSource = mediaSource
                            val keepVideoTrack = isVideoTransitionPending()
                            updateVideoProducer(activeVideoSource, surface != null || (preparedResource.hasVideo && keepVideoTrack))
                            sourceCommitted = true
                            attachPlayerListeners(candidate)
                            setVideoTrackEnabled(
                                candidate,
                                shouldEnableVideoTrackAfterWarmup(
                                    preparedResource.hasVideo,
                                    surface != null,
                                    keepVideoTrackForTransition = keepVideoTrack,
                                ),
                            )
                            applyVideoSurface(candidate, surface)
                            candidate.setAudioAttributes(playbackAudioAttributes, shouldHandleAudioFocus())
                            applyPlaybackGains()
                            candidate.playWhenReady = continuePlaying
                        },
                    )
                } else {
                    if (
                        shouldAwaitQueueReplacementReadiness(prepareInBackground, replaceCurrentQueueItem) ||
                        (replaceInForeground && previousInstance > 0L)
                    ) {
                        val preparation =
                            try {
                                speculativeQueueReplacementPreparation = true
                                withTimeoutOrNull(PREPARATION_TIMEOUT_MS.milliseconds) {
                                    awaitPlayerReady(candidate) {
                                        foregroundSourceReplaced = true
                                        recordSeek(candidate, targetPosition, preparationSeekSource, preparedResource.videoId)
                                        candidate.setMediaSource(mediaSource, targetPosition)
                                        candidate.prepare()
                                    }
                                }
                            } finally {
                                speculativeQueueReplacementPreparation = false
                            } ?: MediaPreparationResult.Failed(TimeoutException("Media3 initial queue replacement preparation timed out"))
                        if (
                            !isCurrentPreparedQueueReplacement(
                                requestIsCurrent = shouldCommit(),
                                playerIsCurrent = exo === previousPlayer,
                                expectedPlaybackInstanceId = previousInstance,
                                currentPlaybackInstanceId = currentInstance,
                            )
                        ) {
                            Timber.tag(MUSIC_VIDEO_TAG).d(
                                "initial queue replacement discarded after readiness videoId=%s currentInstance=%d",
                                preparedResource.videoId,
                                currentInstance,
                            )
                            return@withContext false
                        }
                        if (preparation is MediaPreparationResult.Failed) {
                            Timber.tag(MUSIC_VIDEO_TAG).w(
                                "initial queue replacement prepare failed videoId=%s type=%s",
                                preparedResource.videoId,
                                preparation.error::class.simpleName,
                            )
                            val failure =
                                createPlaybackFailure(
                                    stage = "prepare",
                                    error = preparation.error,
                                    resource = preparedResource,
                                    player = candidate,
                                    playbackInstanceId = recoveryPlaybackInstanceId,
                                )
                            recordPlaybackFailure(
                                message = "Android Media3 preparation failed.",
                                failure = failure,
                                resource = preparedResource,
                                player = candidate,
                            )
                            onPrepareFailure(preparation.error)
                            return@withContext false
                        }
                    } else {
                        foregroundSourceReplaced = true
                        recordSeek(candidate, targetPosition, preparationSeekSource, preparedResource.videoId)
                        candidate.setMediaSource(mediaSource, targetPosition)
                        candidate.prepare()
                    }
                    activeAudioSource = nextAudioSource
                    activeVideoSource = nextVideoSource
                    activeMediaSource = mediaSource
                    updateVideoProducer(
                        activeVideoSource,
                        activeVideoSurface != null || (preparedResource.hasVideo && isVideoTransitionPending()),
                    )
                    sourceCommitted = true
                }
                val currentQueueSong = queue.currentSong()?.let(SongMetadataState::apply)
                val baseSong =
                    if (!stageQueueReplacement && replaceCurrentQueueItem && queueSongAtPreparation != null &&
                        currentQueueSong?.id == queueSongAtPreparation.id
                    ) {
                        mergeSelectedQueueSong(song, queueSongAtPreparation, currentQueueSong)
                    } else {
                        song
                    }
                val committedSong = baseSong.matchingLiveState(preparedResource)
                sabrPlaybackCache.release(previousAudioSource)
                previousAudioSource?.closePlaybackSource()
                previousVideoSource?.closePlaybackSource()
                currentResource = preparedResource
                applyPlaybackGains()
                // Cold counterpart readiness can suspend; never restore the intent captured before it.
                if (!prepareInBackground) candidate.playWhenReady = targetPlaying()
                _wantsPlayback.value = candidate.playWhenReady
                _playbackSuppressionReason.value = candidate.playbackSuppressionReason
                sabrPlaybackCache.start(
                    committedSong.id,
                    preparedResource,
                    activeAudioSource,
                    candidate.isPlaying,
                    newPlayback = queueTrackChangePending || currentSongValue?.id != committedSong.id,
                )
                currentSongValue = committedSong
                _currentSong.value = committedSong
                _currentPlaybackResource.value = preparedResource
                _loadError.value = null
                currentInstance = instanceCounter.incrementAndGet()
                liveSessionStartElapsedRealtimeMs =
                    if (preparedResource.isLive && candidate.playWhenReady) {
                        SystemClock.elapsedRealtime()
                    } else {
                        0L
                    }
                liveSessionAccumulatedMs = 0L
                PlaybackEventLog.info(
                    PlaybackEventKind.PLAYER,
                    "Android main player preparation committed.",
                    videoId = preparedResource.videoId,
                    clientName = preparedResource.clientName,
                    profileId = preparedResource.profileId,
                    details =
                        preparationDetails +
                            mapOf(
                                "playbackInstanceId" to currentInstance.toString(),
                                "playerId" to playerId(),
                                "playbackPositionMs" to committedPosition.toString(),
                                "playWhenReady" to candidate.playWhenReady.toString(),
                                "volume" to candidate.volume.toString(),
                            ),
                )
                minimumPositionMs =
                    if (recoveryPlaybackInstanceId != null && previousResource?.musicVideoId == preparedResource.musicVideoId) {
                        maxOf(minimumPositionMs, committedPosition)
                    } else {
                        committedPosition
                    }
                queueTrackChangePending = false
                if (prepareInBackground) {
                    _isPlaying.value = candidate.isPlaying
                    updateProgressState(reportSample = false)
                }
                if (recoveryPlaybackInstanceId != null) {
                    recoveryReportingFloor = RecoveryReportingFloor(currentInstance, committedPosition)
                    playbackReporter.onPlaybackRecovered(
                        previousPlaybackInstanceId = recoveryPlaybackInstanceId,
                        playbackInstanceId = currentInstance,
                        positionMs = committedPosition,
                        format = preparedResource.itag,
                    )
                } else {
                    recoveryReportingFloor = null
                    if (previousInstance > 0L) playbackReporter.onPlaybackStopped(previousInstance, previousStopPosition)
                }
                eofInstance = currentInstance
                lastEofInstance = 0L
                if (!stageQueueReplacement && (replaceCurrentQueueItem || committedSong.isLive != (currentQueueSong?.isLive == true))) {
                    queue.replaceCurrent(committedSong)
                }
                Timber.tag(MUSIC_VIDEO_TAG).d(
                    "prepare committed player=%s instance=%d videoId=%s positionMs=%d resume=%s background=%s audioSource=%s videoSource=%s",
                    playerId(),
                    currentInstance,
                    preparedResource.videoId,
                    committedPosition,
                    candidate.playWhenReady,
                    prepareInBackground,
                    if (preparedResource.isSabr) "sabr" else "direct",
                    when {
                        !preparedResource.hasVideo -> "none"
                        preparedResource.hasSabrVideo -> "sabr"
                        else -> "direct"
                    },
                )
                true
            } finally {
                previousPlayer.removeListener(sourceSeekListener)
                rollbackForegroundReplacement()
                if (candidate !== exo) releasePlayer(candidate)
                if (!sourceCommitted) {
                    nextAudioSource?.closePlaybackSource()
                    nextVideoSource?.closePlaybackSource()
                }
            }
        }

    private fun updateVideoProducer(
        source: SeekableMediaSource?,
        visible: Boolean,
    ) {
        val sabr = source as? SabrInputStream ?: return
        if (visible) {
            sabr.resumeProducer(exo.currentPosition.coerceAtLeast(0L))
        } else if (activeVideoSourcePrepared || exo.playbackState == Player.STATE_READY) {
            // Merged sources still need their initial container probe before audio can become ready.
            activeVideoSourcePrepared = true
            setVideoTrackEnabled(exo, false)
            sabr.suspendProducer()
        }
    }

    private fun buildSource(
        resource: PlaybackResource,
        onAudioSourceOpened: (SeekableMediaSource) -> Unit = {},
        onVideoSourceOpened: (SeekableMediaSource) -> Unit = {},
        deferAudioStart: Boolean = false,
        initialPositionMs: Long = 0L,
    ): MediaSource =
        buildMediaSource(
            context = context,
            resource = resource,
            httpClient = GlobalYouTube.client,
            onAudioSourceOpened = onAudioSourceOpened,
            onVideoSourceOpened = onVideoSourceOpened,
            deferAudioStart = deferAudioStart,
            initialPositionMs = initialPositionMs,
        ).let { source ->
            if (source is ProgressiveMediaSource && !resource.isLive && !resource.hasVideo && isMixQueue()) {
                AutomixMediaSource(source, 0L)
            } else {
                source
            }
        }

    private fun request(
        song: SongItem?,
        positionMs: Long = 0L,
        resumePlayback: Boolean = true,
        backward: Boolean = false,
        castAutoplay: Boolean? = null,
    ) {
        song ?: return
        finishFadingOut()
        MetroEasterEggState.markSkip(if (backward) currentQueueEntryKey() else null)
        cancelNextInternal()
        val startPositionMs = positionMs.coerceAtLeast(0L)
        requestCounter++
        outputRecoveryState = outputRecoveryState.cancelUserRecovery()
        queueTrackChangePending = true
        playbackTransitions.beginQueue()
        val stoppedInstance = currentInstance
        val stoppedPosition = exo.currentPosition.coerceAtLeast(0L)
        stopForPlaybackRequest(exo, resumePlayback)
        closeActiveVideoSource()
        sabrPlaybackCache.release(activeAudioSource)
        activeAudioSource?.closePlaybackSource()
        activeAudioSource = null
        activeMediaSource = null
        currentResource = null
        updateOffloadPreferences(exo)
        currentInstance = 0L
        liveSessionStartElapsedRealtimeMs = 0L
        liveSessionAccumulatedMs = 0L
        recoveryReportingFloor = null
        currentSongValue = song
        _currentSong.value = song
        _currentPlaybackResource.value = null
        minimumPositionMs = startPositionMs
        _currentPosition.value = startPositionMs
        _duration.value = song.duration?.times(1000L) ?: 0L
        _isPlaying.value = false
        _loadError.value = null
        if (stoppedInstance > 0L) playbackReporter.onPlaybackStopped(stoppedInstance, stoppedPosition)
        queuePlaybackRequestsState.tryEmit(
            QueuePlaybackRequest(requestCounter, song, startPositionMs, resumePlayback, backward, castAutoplay),
        )
    }

    private fun resourceFor(
        song: SongItem,
        url: String,
    ) = PlaybackResource(song.id, url, emptyMap(), null, null)

    private var lastEarlyStreamFailure: Throwable? = null

    private fun updateProgressState(reportSample: Boolean) {
        if (controllerClock != null) return
        val isLive = currentResource?.isLive == true || currentSongValue?.isLive == true || exo.isCurrentMediaItemLive
        val position = if (isLive) getLiveSessionPositionMs() else getRealtimePositionMs()
        val progressPosition = playbackProgressPositionMs(isLive, exo.currentPosition, position)
        _currentPosition.value = position
        _bufferedPosition.value = if (isLive) position else exo.bufferedPosition.coerceAtLeast(0L)
        _duration.value =
            playbackDurationMs(
                backendDurationMs = exo.duration,
                selectedSong = currentSongValue,
                playbackPrepared = currentInstance > 0L,
                isLive = isLive,
            )
        val now = SystemClock.elapsedRealtime()
        if (reportSample &&
            (
                lastReportedInstance != currentInstance ||
                    lastReportingSampleAtMs == Long.MIN_VALUE ||
                    now - lastReportingSampleAtMs >= 1_000L ||
                    !exo.isPlaying
            )
        ) {
            lastReportingSampleAtMs = now
            lastReportedInstance = currentInstance
            reportingPositionForSample(currentInstance, position)?.let { reportingPosition ->
                playbackReporter.onPlaybackSample(
                    playbackInstanceId = currentInstance,
                    resource = currentResource,
                    positionMs = reportingPosition,
                    isRendering = exo.isPlaying,
                    wantsPlayback = exo.playWhenReady,
                    playbackSpeed = _playbackSpeed.value,
                )
            }
        }
        updateSourcePosition()
        val streamFailure = (activeAudioSource as? SabrInputStream)?.streamFailure
        if (streamFailure != null && streamFailure !== lastEarlyStreamFailure &&
            !playbackTransitions.recovering && !nextStarted && streamFailureState.subscriptionCount.value > 0
        ) {
            lastEarlyStreamFailure = streamFailure
            reportPlaybackFailure(streamFailure)
        }
        maybeRecoverAudioOutput()
        if (!offloadRequested()) offloadSleepStallTracker.reset()
        val expectProgress =
            shouldMonitorPlaybackProgress(
                playWhenReady = exo.playWhenReady,
                suppressionReason = exo.playbackSuppressionReason,
                playbackState = exo.playbackState,
                transitionPending = playbackTransitions.pending.value,
                offloadRequested = offloadRequested(),
                hasBufferedAudio = hasSwitchBuffer(exo.bufferedPosition, exo.currentPosition, exo.duration),
            )
        if (expectProgress) {
            lastOutputSample =
                OutputSample(
                    playbackInstanceId = currentInstance,
                    playbackState = exo.playbackState,
                    bufferedAheadMs = exo.totalBufferedDuration,
                    loading = exo.isLoading,
                    offloadRequested = offloadRequested(),
                    // Media3 releases the output before it reports an error, and its details go with it.
                    audioDetails =
                        if (progressWatchdog.stalledForMs(now) >= STALL_DETAILS_DELAY_MS) {
                            silenceSupport[exo]?.audioDiagnosticDetails().orEmpty()
                        } else {
                            emptyMap()
                        },
                )
        }
        val streamDurationMs = if (isLive) 0L else exo.duration.coerceAtLeast(0L)
        val nearEnd = progressWatchdog.isNearEnd(progressPosition, streamDurationMs)
        // An empty buffer or a running recovery may wait minutes for the network, but not for the last moments of a song.
        val waitsForEnd =
            nearEnd && exo.playWhenReady && exo.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
                (exo.playbackState == Player.STATE_READY || exo.playbackState == Player.STATE_BUFFERING) &&
                !playbackTransitions.queuePending.value
        val stallAction =
            progressWatchdog.observe(
                playbackInstanceId = currentInstance,
                positionMs = progressPosition,
                durationMs = streamDurationMs,
                expectProgress = expectProgress || waitsForEnd,
                nowMs = now,
            )
        val playbackProgressStalledMs = progressWatchdog.stalledForMs(now)
        // Only a new position ends the stall. The watchdog also restarts after a failed recovery attempt.
        if (expectProgress && exo.currentPosition != stalledOutputPositionMs) stalledOutputPositionMs = null
        if (sleepingForOffloadState.value && offloadRequested() &&
            offloadSleepStallTracker.shouldDisableOffload(
                sample = silenceSupport[exo]?.pollPlaybackHead(),
                expectProgress = expectProgress,
                nowMs = now,
            )
        ) {
            markOffloadFailed()
            updateOffloadPreferences(exo)
            nextPlayer?.let { updateOffloadPreferences(it) }
            progressWatchdog.rearm(now)
            recordPlaybackState(
                "Android audio offload disabled after playback stalled.",
                mapOf("progressStalledMs" to playbackProgressStalledMs.toString()),
            )
        } else if (stallAction == PlaybackStallAction.FINISH) {
            finishStalledPlayback(playbackProgressStalledMs)
        } else if (
            stallAction == PlaybackStallAction.RECOVER ||
            (!nearEnd && playbackProgressStalledMs >= FAILED_LOAD_STALL_MS && failedLoad() != null)
        ) {
            stalledOutputPositionMs = exo.currentPosition
            reportPlaybackFailure(
                PlaybackException(
                    "Playback output stopped advancing",
                    PlaybackProgressTimeoutException(),
                    PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
                ),
            )
        }
    }

    private fun markOffloadFailed(
        activeOutputFailure: Boolean = true,
        outputOffloaded: Boolean = silenceSupport[exo]?.lastOutputOffloaded == true,
    ) {
        offloadFailed = true
        // The preference can be enabled while Media3 chose PCM; only an offloaded output failure applies to the build.
        if (activeOutputFailure && outputOffloaded) {
            Settings.shared.audioOffloadFailedBuild = Build.FINGERPRINT
        }
    }

    private fun offloadRequested(): Boolean =
        !offloadFailed && exo.trackSelectionParameters.audioOffloadPreferences.audioOffloadMode ==
            AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED

    private fun reportingPositionForSample(
        playbackInstanceId: Long,
        positionMs: Long,
    ): Long? {
        if (playbackInstanceId <= 0L) return null
        val floor = recoveryReportingFloor ?: return positionMs
        if (floor.playbackInstanceId != playbackInstanceId) {
            recoveryReportingFloor = null
            return positionMs
        }
        if (positionMs < floor.resumePositionMs) return null
        recoveryReportingFloor = null
        return positionMs
    }

    private fun updateSourcePosition() {
        activeAudioSource?.updatePlaybackPosition(_currentPosition.value)
        if (activeVideoSurface != null) activeVideoSource?.updatePlaybackPosition(_currentPosition.value)
    }

    private fun closeActiveVideoSource() {
        if (activeVideoSource != null) {
            Timber.tag(MUSIC_VIDEO_TAG).d(
                "video source close instance=%d videoId=%s positionMs=%d",
                currentInstance,
                currentResource?.videoId,
                _currentPosition.value,
            )
        }
        activeVideoSource?.closePlaybackSource()
        activeVideoSource = null
    }

    private fun completePlaybackAtEof() = completePlaybackAtEof(exo.currentPosition.coerceAtLeast(0L))

    private fun completePlaybackAtEof(positionMs: Long) {
        if (controllerClock != null) return
        if (eofInstance != currentInstance || lastEofInstance == currentInstance) return
        val completedInstance = currentInstance
        val completedReporter = playbackReporter
        lastEofInstance = completedInstance
        // The promoted track can end before the outgoing tail does, so silence the tail before reporting the end.
        finishFadingOut()
        startPreloadedNextAtEof?.invoke(completedInstance)
        completedReporter.onPlaybackEnded(completedInstance, positionMs)
        onEOFPlaybackInstanceState.tryEmit(completedInstance)
    }

    /** Ends a song whose last moments never arrived. */
    private fun finishStalledPlayback(stalledMs: Long) {
        if (eofInstance != currentInstance || lastEofInstance == currentInstance) return
        recordPlaybackState("The end of the song did not arrive; finishing it.", mapOf("progressStalledMs" to stalledMs.toString()))
        val positionMs = exo.currentPosition.coerceAtLeast(0L)
        // A queued next song continues on this player. Without one, the player would keep loading the finished song.
        if (nextPlaylistIndex == C.INDEX_UNSET) exo.stop()
        completePlaybackAtEof(positionMs)
    }

    private fun failedLoad(): IOException? = failedLoads[exo]?.takeIf { it.windowIndex == exo.currentMediaItemIndex }?.error

    /** An output with too little audio to play looks stuck, so its stall belongs to the load that starved it. */
    private fun stallCause(error: Throwable): Throwable {
        if (!error.isStalledOutput()) return error
        failedLoads.remove(exo)?.takeIf { it.windowIndex == exo.currentMediaItemIndex }?.let { return it.error }
        val sample = lastOutputSample?.takeIf { it.playbackInstanceId == currentInstance } ?: return error
        if (!sample.loading || sample.bufferedAheadMs >= STARVED_BUFFER_MS) return error
        return TimeoutException("Stream stalled before the output could play").apply { addSuppressed(error) }
    }

    private fun disableFailedOffload(
        error: Throwable,
        activeOutputFailure: Boolean = true,
    ) {
        if (!offloadRequested() || !isOffloadOutputFailure(error, silenceSupport[exo]?.lastOutputOffloaded == true)) return
        markOffloadFailed(activeOutputFailure)
        updateOffloadPreferences(exo)
        nextPlayer?.let { updateOffloadPreferences(it) }
    }

    private fun reportPlaybackFailure(
        playerError: Throwable,
        activeOutputFailure: Boolean = true,
    ) {
        val error = stallCause(playerError)
        disableFailedOffload(error, activeOutputFailure)
        val failure =
            createPlaybackFailure(
                stage = "audio_stream",
                error = error,
                resource = currentResource,
                player = exo,
                playbackInstanceId = currentInstance,
            )
        if (!PlaybackNetworkRecovery.handles(failure.category) && !PlaybackRecoveryPolicy.requiresFreshUrl(failure.category)) {
            _loadError.value = "Media3 playback failed"
        }
        Timber.tag(MUSIC_VIDEO_TAG).e(
            "failure classified instance=%d videoId=%s category=%s mediaSourceFailure=%s hasVideo=%s type=%s",
            currentInstance,
            currentResource?.videoId,
            failure.category,
            failure.isMediaSourceFailure,
            currentResource?.hasVideo,
            error::class.simpleName,
        )
        recordPlaybackFailure(
            message = "Android Media3 playback failed.",
            failure = failure,
            resource = currentResource,
            player = exo,
            // Media3 resets the player before it reports an error, so its state at the stall comes from the last sample.
            extraDetails =
                lastOutputSample
                    ?.takeIf { playerError.isStalledOutput() && it.playbackInstanceId == currentInstance }
                    ?.let {
                        it.audioDetails +
                            mapOf(
                                "stalledPlayerState" to playbackStateName(it.playbackState),
                                "stalledBufferedAheadMs" to it.bufferedAheadMs.toString(),
                                "stalledLoading" to it.loading.toString(),
                                "offloadRequested" to it.offloadRequested.toString(),
                            )
                    }.orEmpty(),
        )
        emitPlaybackFailure(failure)
    }

    private fun maybeRecoverAudioOutput(
        signal: AudioOutputSignal? = null,
        userAction: AudioOutputUserAction? = null,
        a2dpStateChanged: Boolean = false,
    ) {
        if (signal?.routeId != null) a2dpMonitor.setRoute(signal.a2dpAddress)
        val decision =
            decideAudioOutputRecovery(
                state = outputRecoveryState,
                signal = signal,
                eligible =
                    controllerClock == null && !isCasting() && !isVideoTransitionPending() && audioOutputEnabled && exo.volume > 0f &&
                        currentInstance > 0L && currentResource != null && exo.isPlaying &&
                        !playbackTransitions.pending.value && !nextStarted && transitionGain == 1f &&
                        streamFailureState.subscriptionCount.value > 0,
                nowMs = SystemClock.elapsedRealtime(),
                a2dpPlaying = a2dpMonitor.playing,
                audioSessionId = exo.audioSessionId,
                userAction = userAction,
                a2dpStateChanged = a2dpStateChanged,
            )
        outputRecoveryState = decision.state
        if (!decision.rebuild) return
        recordPlaybackState(
            "Android Bluetooth output recovery requested.",
            mapOf(
                "outputRecoveryRouteId" to decision.state.routeId.toString(),
                "outputRecoverySignal" to decision.reason.orEmpty(),
            ),
        )
        emitPlaybackFailure(
            PlaybackFailure(
                stage = "audio_output",
                message = "Bluetooth audio output failure: ${decision.reason}",
                sourceName = "Media3",
                videoId = currentResource?.videoId,
                playbackInstanceId = currentInstance,
                playbackPositionMs = getRealtimePositionMs(),
                resumePlayback = wantsPlayback,
                isMediaSourceFailure = false,
                category = PlaybackFailureCategory.RENDERER,
            ),
            freshAudioSession = true,
        )
    }

    private fun emitPlaybackFailure(
        failure: PlaybackFailure,
        freshAudioSession: Boolean = false,
    ) {
        if (streamFailureState.subscriptionCount.value == 0 || playbackTransitions.recovering) return
        if (PlaybackNetworkRecovery.handles(failure.category)) pendingNetworkRecovery = failure
        failedBufferPositionMs = exo.bufferedPosition
        val transitionId = ++playbackRecoveryCounter
        playbackTransitions.beginRecovery(transitionId)
        if (!streamFailureState.tryEmit(AndroidPlaybackRecoveryRequest(transitionId, failure, freshAudioSession))) {
            playbackTransitions.finishRecovery(transitionId)
        }
    }

    private fun createPlaybackFailure(
        stage: String,
        error: Throwable,
        resource: PlaybackResource?,
        player: Player,
        playbackInstanceId: Long?,
    ): PlaybackFailure {
        val httpStatusCode = error.findMedia3HttpStatusCode()
        val category = error.media3PlaybackFailureCategory()
        val outputFailure = category == PlaybackFailureCategory.DECODER || category == PlaybackFailureCategory.RENDERER
        // Codes from 4000 are decoder, output and DRM errors. Below that, a new stream replaces unreadable or unparsable media.
        val mediaSourceFailure =
            when ((error as? PlaybackException)?.errorCode) {
                in 2000..2999 -> true
                null, in 1000..3999 -> !outputFailure
                else -> false
            }
        return PlaybackFailure(
            stage = stage,
            message = "Media3 playback failed",
            cause = error,
            sourceName = "Media3",
            code = (error as? PlaybackException)?.errorCodeName,
            httpStatusCode = httpStatusCode,
            videoId = resource?.videoId,
            playbackInstanceId = playbackInstanceId,
            playbackPositionMs = if (player === exo) getRealtimePositionMs() else player.currentPosition.coerceAtLeast(0L),
            resumePlayback = player.playWhenReady,
            isMediaSourceFailure = mediaSourceFailure,
            shouldExcludePlaybackProfile = mediaSourceFailure,
            category = category,
        )
    }

    private fun recordPlaybackFailure(
        message: String,
        failure: PlaybackFailure,
        resource: PlaybackResource?,
        player: Player,
        extraDetails: Map<String, String> = emptyMap(),
    ) {
        val details =
            buildMap {
                putAll(extraDetails)
                resource?.let { putAll(it.toPlaybackLogDetails()) }
                putAll(failure.toPlaybackLogDetails())
                put("playerState", playbackStateName(player.playbackState))
                put("playerLoading", player.isLoading.toString())
                put("playbackSuppressionReason", player.playbackSuppressionReason.toString())
                put("bufferedPositionMs", player.bufferedPosition.coerceAtLeast(0L).toString())
                (failure.cause as? PlaybackException)?.let {
                    put("media3ErrorCode", it.errorCode.toString())
                    put("media3ErrorCodeName", it.errorCodeName)
                }
            }
        val timestampMs = Clock.System.now().toEpochMilliseconds()
        diagnosticScope.launch {
            PlaybackEventLog.record(
                level = PlaybackEventLevel.ERROR,
                kind = PlaybackEventKind.PLAYER,
                message = message,
                videoId = failure.videoId,
                clientName = resource?.clientName,
                profileId = resource?.profileId,
                details =
                    details +
                        mapOf(
                            "screenInteractive" to powerManager.isInteractive.toString(),
                            "powerSaveMode" to powerManager.isPowerSaveMode.toString(),
                        ),
                error = failure.cause,
                timestampMs = timestampMs,
            )
        }
    }

    private fun playbackStateDetails(): Map<String, String> =
        mapOf(
            "playbackInstanceId" to currentInstance.toString(),
            "playerId" to playerId(),
            "audioSessionId" to exo.audioSessionId.toString(),
            "playerVolume" to exo.volume.toString(),
            "userVolume" to _volume.value.toString(),
            "audioOutputEnabled" to audioOutputEnabled.toString(),
            "transitionGain" to transitionGain.toString(),
            "sleepTimerGain" to sleepTimerGain.toString(),
            "preferredAudioDevice" to preferredAudioDevice.diagnosticId(),
            "playerState" to playbackStateName(exo.playbackState),
            "playWhenReady" to exo.playWhenReady.toString(),
            "isPlaying" to exo.isPlaying.toString(),
            "publishedPlaying" to _isPlaying.value.toString(),
            "publishedWantsPlayback" to _wantsPlayback.value.toString(),
            "playbackPositionMs" to exo.currentPosition.coerceAtLeast(0L).toString(),
            "bufferedPositionMs" to exo.bufferedPosition.coerceAtLeast(0L).toString(),
            "playbackSuppressionReason" to exo.playbackSuppressionReason.toString(),
            "transitionPending" to playbackTransitions.pending.value.toString(),
            "offloadRequested" to offloadRequested().toString(),
            "audioTrackOffload" to audioTrackConfigurations[exo]?.offload.toString(),
            "audioTrackEncoding" to audioTrackConfigurations[exo]?.encoding.toString(),
            "audioTrackBufferBytes" to audioTrackConfigurations[exo]?.bufferSize.toString(),
            "sleepingForOffload" to exo.isSleepingForOffload.toString(),
            "normalizationGain" to normalizationProcessors[exo]?.normalizationGain.toString(),
            "audioTrackPlaybackParams" to Settings.shared.audioTrackPlaybackParams.toString(),
            "progressStalledMs" to progressWatchdog.stalledForMs(SystemClock.elapsedRealtime()).toString(),
            "nextPlayerId" to nextPlayer?.let { Integer.toHexString(System.identityHashCode(it)) }.toString(),
            "nextAudioSessionId" to nextPlayer?.audioSessionId.toString(),
            "nextPlayerVolume" to nextPlayer?.volume.toString(),
            "nextTransitionGain" to nextTransitionGain.toString(),
            "nextNormalizationGain" to nextPlayer?.let { normalizationProcessors[it]?.normalizationGain }.toString(),
            "nextStarted" to nextStarted.toString(),
            "nextHeldAtStart" to nextHeldAtStart.toString(),
            "nextPlaying" to (nextPlayer?.isPlaying == true).toString(),
            "nextWantsPlayback" to (nextPlayer?.playWhenReady == true).toString(),
        ) + silenceSupport[exo]?.audioDiagnosticDetails().orEmpty()

    private fun outputDiagnosticDetails(player: ExoPlayer): Map<String, String> =
        buildMap {
            putAll(silenceSupport[player]?.audioDiagnosticDetails().orEmpty())
            put("outputPlayerId", Integer.toHexString(System.identityHashCode(player)))
            put("outputPlayerVolume", player.volume.toString())
            put("outputPlayerWantsPlayback", player.playWhenReady.toString())
            put("outputPlayerSuppressionReason", player.playbackSuppressionReason.toString())
            put("outputNormalizationGain", normalizationProcessors[player]?.normalizationGain.toString())
            put(
                "outputPlayerRole",
                if (player === exo) {
                    "primary"
                } else if (player === nextPlayer) {
                    "next"
                } else {
                    "candidate_or_retired"
                },
            )
            if (startup.isReady) {
                val equalizer = EqualizerProfiles.configuration
                put("metroEqEnabled", (equalizer.profile != null).toString())
                put("metroEqPreampDb", equalizer.preampDb.toString())
            }
            put("appSessionEffects", "none; MetroEQ and normalization process PCM")
            put("externalSessionEffects", "requires AudioFlinger dump")
        }

    private fun MutableMap<String, String>.addAudioManagerDetails() {
        try {
            val manager = context.getSystemService(AudioManager::class.java)
            put("audioMode", manager.mode.toString())
            put("musicStreamVolume", manager.getStreamVolume(AudioManager.STREAM_MUSIC).toString())
            put("musicStreamMuted", manager.isStreamMute(AudioManager.STREAM_MUSIC).toString())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2) {
                put("spatializerEnabled", manager.spatializer.isEnabled.toString())
                put("spatializerAvailable", manager.spatializer.isAvailable.toString())
            }
        } catch (error: RuntimeException) {
            put("audioManagerDiagnosticsError", error.javaClass.simpleName)
        }
    }

    private fun recordPlaybackState(
        message: String,
        details: Map<String, String> = emptyMap(),
        level: PlaybackEventLevel = PlaybackEventLevel.INFO,
        outputPlayer: ExoPlayer? = null,
    ) {
        // Snapshot player state on its looper before querying Android services over Binder.
        val resource = currentResource
        val state = playbackStateDetails()
        val output = outputPlayer?.let { outputDiagnosticDetails(it) }
        val timestampMs = Clock.System.now().toEpochMilliseconds()
        diagnosticScope.launch {
            PlaybackEventLog.record(
                level,
                PlaybackEventKind.PLAYER,
                message,
                videoId = resource?.videoId,
                clientName = resource?.clientName,
                profileId = resource?.profileId,
                details =
                    buildMap {
                        putAll(state)
                        put("screenInteractive", powerManager.isInteractive.toString())
                        if (output != null) {
                            putAll(output)
                            addAudioManagerDetails()
                        }
                        putAll(details)
                    },
                timestampMs = timestampMs,
            )
        }
    }

    private fun logCommand(command: String) {
        recordPlaybackState("Android playback command $command.")
        Timber.tag(MUSIC_VIDEO_TAG).d(
            "command=%s player=%s instance=%d videoId=%s positionMs=%d hasVideo=%s",
            command,
            playerId(),
            currentInstance,
            currentResource?.videoId,
            exo.currentPosition.coerceAtLeast(0L),
            currentResource?.hasVideo,
        )
    }

    private fun playerId(): String = Integer.toHexString(System.identityHashCode(exo))
}

internal class ExoPlaybackBenchmarkPlayer(
    context: Context,
) : PlaybackBenchmarkPlayer {
    private val context = context.applicationContext
    private val silence = SilenceSkippingSupport(this.context)
    private val exo =
        ExoPlayer
            .Builder(this.context)
            .setRenderersFactory(silence.renderersFactory)
            .build()
            .also(silence::attach)
    private val activeSources = mutableListOf<SeekableMediaSource>()

    @Volatile
    private var playbackFailure: Throwable? = null

    override val failure: Throwable?
        get() = playbackFailure

    init {
        exo.addListener(
            object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    playbackFailure = error
                }
            },
        )
    }

    override suspend fun prepare(
        resource: PlaybackResource,
        httpClient: HttpClient,
        onResponseStatus: (Int) -> Unit,
    ): Boolean =
        withContext(Dispatchers.Main.immediate) {
            playbackFailure = null
            exo.stop()
            activeSources.forEach(SeekableMediaSource::close)
            activeSources.clear()
            val result =
                withTimeoutOrNull(PREPARATION_TIMEOUT_MS.milliseconds) {
                    awaitPlayerReady(exo) {
                        exo.setMediaSource(
                            buildMediaSource(
                                context = context,
                                resource = resource,
                                httpClient = httpClient,
                                onResponseStatus = onResponseStatus,
                                onAudioSourceOpened = { activeSources += it },
                                onVideoSourceOpened = { activeSources += it },
                            ),
                        )
                        exo.prepare()
                    }
                }
            result == MediaPreparationResult.Ready
        }

    override suspend fun play() =
        withContext(Dispatchers.Main.immediate) {
            exo.play()
        }

    override suspend fun seekTo(positionMs: Long) =
        withContext(Dispatchers.Main.immediate) {
            activeSources.forEach { it.updatePlaybackPosition(positionMs.coerceAtLeast(0L)) }
            PlaybackSeekSource("other", mapOf("reason" to "benchmark")).record(exo.currentPosition, positionMs.coerceAtLeast(0L), null)
            exo.seekTo(positionMs.coerceAtLeast(0L))
        }

    override suspend fun currentPosition(): Long =
        withContext(Dispatchers.Main.immediate) {
            exo.currentPosition.coerceAtLeast(0L).also { position -> activeSources.forEach { it.updatePlaybackPosition(position) } }
        }

    override suspend fun duration(): Long =
        withContext(Dispatchers.Main.immediate) {
            exo.duration.takeIf { it >= 0L } ?: 0L
        }

    override suspend fun isPlaying(): Boolean =
        withContext(Dispatchers.Main.immediate) {
            exo.isPlaying
        }

    override suspend fun wantsPlayback(): Boolean =
        withContext(Dispatchers.Main.immediate) {
            exo.playWhenReady
        }

    override suspend fun close() =
        withContext(Dispatchers.Main.immediate) {
            activeSources.forEach(SeekableMediaSource::close)
            activeSources.clear()
            silence.close()
            exo.release()
        }
}

internal fun stopForPlaybackRequest(
    player: Player,
    resumePlayback: Boolean,
) {
    player.stop()
    player.playWhenReady = resumePlayback
}

internal fun setPendingPlaybackIntent(
    player: Player,
    requestId: Long,
    currentRequestId: Long,
    resumePlayback: Boolean,
) {
    if (requestId == currentRequestId) player.playWhenReady = resumePlayback
}

internal fun playbackIntentForPreparation(
    player: Player,
    resumePlayback: Boolean,
    preserveCurrentIntent: Boolean,
    playWhenReadyProvider: (() -> Boolean)? = null,
): () -> Boolean {
    // Queue requests establish intent before discovery; only standalone cold loads initialize it here.
    if (!preserveCurrentIntent) player.playWhenReady = playWhenReadyProvider?.invoke() ?: resumePlayback
    return playWhenReadyProvider ?: { player.playWhenReady }
}

internal suspend fun prepareStreamReplacement(
    player: Player,
    prepare: () -> Unit,
): MediaPreparationResult {
    player.playWhenReady = false
    return withTimeoutOrNull(PREPARATION_TIMEOUT_MS) {
        awaitPlayerReady(player, prepare)
    } ?: MediaPreparationResult.Failed(TimeoutException("Stream replacement source did not become ready"))
}

internal suspend fun awaitPlayerReady(
    player: Player,
    prepare: () -> Unit,
): MediaPreparationResult {
    val result = CompletableDeferred<MediaPreparationResult>()
    val listener =
        object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) result.complete(MediaPreparationResult.Ready)
            }

            override fun onPlayerError(error: PlaybackException) {
                result.complete(MediaPreparationResult.Failed(error))
            }
        }
    try {
        player.addListener(listener)
        prepare()
        return result.await()
    } catch (cancelled: CancellationException) {
        player.stop()
        throw cancelled
    } finally {
        // Stay on the caller's player dispatcher; cancellation handlers run on the cancelling thread.
        player.removeListener(listener)
    }
}

@OptIn(ExperimentalSabrApi::class)
private fun buildAudioMediaSource(
    context: Context,
    resource: PlaybackResource,
    httpClient: HttpClient,
    onResponseStatus: (Int) -> Unit = {},
    onAudioSourceOpened: (SeekableMediaSource) -> Unit = {},
    deferStart: Boolean = false,
    initialPositionMs: Long = 0L,
): MediaSource {
    val captured =
        if (Settings.shared.maxSongCacheSize != 0 &&
            (
                Settings.shared.devtoolsPlaybackClient == PlaybackClientCatalog.AUTOMATIC_ID ||
                    Settings.shared.devtoolsPlaybackClient == PlaybackClientCatalog.SABR_FIRST_ID
            )
        ) {
            DirectPlaybackCache.openComplete(resource)
        } else {
            null
        }
    val factory: DataSource.Factory =
        if (captured != null) {
            captured.also(onAudioSourceOpened)
            DataSource.Factory { SeekableMediaDataSource(captured) }
        } else if (resource.isSabr) {
            val bootstrap = resource.sabrBootstrap ?: error("Missing SABR audio bootstrap")
            val source =
                SabrInputStream(
                    mediaSize = bootstrap.contentLengthBytes ?: resource.contentLengthBytes,
                    expectedDurationMs = bootstrap.durationMs,
                    streamFactory = { initial, position ->
                        sabrAudioPlaybackChunks(
                            partialSegments = true,
                            httpClient = httpClient,
                            bootstrap = bootstrap,
                            tokenSupplier = resource.sabrTokenSupplier,
                            onAttestationPending = resource.onSabrAttestationPending,
                            playbackPositionMs = position,
                            initialPlayerTimeMs = initial,
                            onResponse = { diagnostics ->
                                diagnostics.httpStatus?.let(onResponseStatus)
                                PlaybackBandwidthMeter.recordSample(diagnostics.responseBytes, diagnostics.networkReadMs)
                            },
                            logger = MetrolistInnerTubeLogger,
                        )
                    },
                    tempDirectory = context.cacheDir,
                    startImmediately = !deferStart,
                    initialPlayerTimeMs = initialPositionMs,
                ).also(onAudioSourceOpened)
            DataSource.Factory { SeekableMediaDataSource(source) }
        } else {
            buildDirectDataSourceFactory(context, resource, false, onResponseStatus, onAudioSourceOpened)
        }
    val mediaUri =
        when {
            captured != null -> "metrolist://captured/${resource.videoId}"
            resource.isSabr -> "metrolist://sabr/${resource.videoId}"
            else -> resource.url
        }
    val audioFactory =
        DataSource.Factory {
            val source = factory.createDataSource()
            if (source is SeekableMediaDataSource || resource.clientName == "local") BufferedAudioDataSource(source) else source
        }
    return buildStreamingMediaSource(
        audioFactory,
        mediaUri,
        resource.mimeType,
        keepBufferDuringNetworkRecovery = true,
        tag = resource,
        extractorsFactory = resource.audioExtractorsFactory(),
    )
}

@OptIn(ExperimentalSabrApi::class)
internal fun buildVideoMediaSource(
    context: Context,
    resource: PlaybackResource,
    httpClient: HttpClient,
    onResponseStatus: (Int) -> Unit = {},
    onVideoSourceOpened: (SeekableMediaSource) -> Unit = {},
    sabrSeekPrerollMs: Long = SabrInputStream.VIDEO_SEEK_PREROLL_MS,
    cacheDataSource: ((DataSource.Factory) -> DataSource.Factory)? = null,
    initialPositionMs: Long = 0L,
): MediaSource? {
    val factory =
        buildVideoDataSourceFactory(
            context,
            resource,
            httpClient,
            onResponseStatus,
            onVideoSourceOpened,
            sabrSeekPrerollMs,
            deferStart = cacheDataSource != null,
            initialPositionMs = initialPositionMs,
        ) ?: return null
    val videoUri = if (resource.hasSabrVideo) "metrolist://sabr-video/${resource.videoId}" else resource.videoUrl ?: return null
    val mimeType = resource.videoMimeType ?: resource.mimeType.takeIf { resource.videoUrl == resource.url }
    return buildStreamingMediaSource(cacheDataSource?.invoke(factory) ?: factory, videoUri, mimeType)
}

@OptIn(ExperimentalSabrApi::class)
internal fun buildVideoDataSourceFactory(
    context: Context,
    resource: PlaybackResource,
    httpClient: HttpClient,
    onResponseStatus: (Int) -> Unit = {},
    onVideoSourceOpened: (SeekableMediaSource) -> Unit = {},
    sabrSeekPrerollMs: Long = SabrInputStream.VIDEO_SEEK_PREROLL_MS,
    deferStart: Boolean = false,
    initialPositionMs: Long = 0L,
): DataSource.Factory? {
    if (!resource.hasVideo) return null
    return if (resource.hasSabrVideo) {
        val bootstrap = resource.sabrVideoBootstrap ?: return null
        val source =
            SabrInputStream(
                mediaSize = bootstrap.selectedVideoContentLengthBytes ?: resource.videoContentLengthBytes,
                streamFactory = { initial, position ->
                    sabrVideoPlaybackChunks(
                        partialSegments = true,
                        httpClient = httpClient,
                        bootstrap = bootstrap,
                        playbackPositionMs = position,
                        onResponse = { diagnostics ->
                            diagnostics.httpStatus?.let(onResponseStatus)
                            PlaybackBandwidthMeter.recordSample(diagnostics.responseBytes, diagnostics.networkReadMs)
                        },
                        initialPlayerTimeMs = initial,
                        logger = MetrolistInnerTubeLogger,
                        tokenSupplier = resource.sabrTokenSupplier,
                        onAttestationPending = resource.onSabrAttestationPending,
                    )
                },
                tempDirectory = context.cacheDir,
                seekPrerollMs = sabrSeekPrerollMs,
                startImmediately = !deferStart,
                initialPlayerTimeMs = initialPositionMs,
            ).also(onVideoSourceOpened)
        DataSource.Factory { SeekableMediaDataSource(source) }
    } else if (resource.hasDirectVideo) {
        buildDirectDataSourceFactory(context, resource, true, onResponseStatus, onVideoSourceOpened)
    } else {
        return null
    }
}

internal fun shouldRetryPlaybackLoad(
    error: IOException,
    errorCount: Int,
): Boolean =
    error.findSabrProtocolException() == null &&
        (error.findPlaybackHttpStatusCode() ?: error.findMedia3HttpStatusCode()) !in setOf(401, 403, 404, 410) &&
        errorCount <= 3

internal class PlaybackLoadErrorHandlingPolicy(
    private val keepBufferDuringNetworkRecovery: Boolean = false,
) : DefaultLoadErrorHandlingPolicy() {
    override fun getMinimumLoadableRetryCount(dataType: Int): Int =
        if (keepBufferDuringNetworkRecovery) Int.MAX_VALUE else super.getMinimumLoadableRetryCount(dataType)

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
        if (keepBufferDuringNetworkRecovery && PlaybackNetworkRecovery.handles(loadErrorInfo.exception.media3PlaybackFailureCategory())) {
            // Active playback owns the bounded reconnect wait; keep Media3's buffered samples meanwhile.
            (loadErrorInfo.errorCount * 1_000L).coerceAtMost(10_000L)
        } else if (shouldRetryPlaybackLoad(loadErrorInfo.exception, loadErrorInfo.errorCount)) {
            super.getRetryDelayMsFor(loadErrorInfo)
        } else {
            C.TIME_UNSET
        }
}

internal fun buildStreamingMediaSource(
    dataSourceFactory: DataSource.Factory,
    uri: String,
    mimeType: String?,
    keepBufferDuringNetworkRecovery: Boolean = false,
    tag: Any? = null,
    extractorsFactory: ExtractorsFactory = DefaultExtractorsFactory(),
): MediaSource {
    val item =
        MediaItem
            .Builder()
            .setUri(uri)
            .setMimeType(mimeType)
            .setTag(tag)
            .build()
    val type = Util.inferContentTypeForUriAndMimeType(checkNotNull(item.localConfiguration).uri, mimeType)
    val factory =
        if (type == C.CONTENT_TYPE_OTHER) {
            // The default 1 MiB check interval can parse a minute of audio before applying backpressure.
            ProgressiveMediaSource
                .Factory(dataSourceFactory, extractorsFactory)
                .setContinueLoadingCheckIntervalBytes(65_536)
                .setLoadErrorHandlingPolicy(PlaybackLoadErrorHandlingPolicy(keepBufferDuringNetworkRecovery))
        } else {
            DefaultMediaSourceFactory(
                dataSourceFactory,
            ).setLoadErrorHandlingPolicy(PlaybackLoadErrorHandlingPolicy(keepBufferDuringNetworkRecovery))
        }
    return factory.createMediaSource(item)
}

private fun buildDirectDataSourceFactory(
    context: Context,
    resource: PlaybackResource,
    video: Boolean,
    onResponseStatus: (Int) -> Unit,
    onSourceOpened: (SeekableMediaSource) -> Unit,
): DataSource.Factory {
    val size = if (video) resource.videoContentLengthBytes else resource.contentLengthBytes
    val url = if (video) checkNotNull(resource.videoUrl) else resource.url
    if (url.startsWith("${LegacyAudioFile.SCHEME}:")) {
        val path = checkNotNull(url.toUri().path)
        val manifest = checkNotNull(LegacyAudioFile.fromPath(context, path))
        val source = LegacyAudioSource(manifest).also(onSourceOpened)
        return DataSource.Factory { SeekableMediaDataSource(source) }
    }
    if (!video) {
        resource.publisherPodcastDataSource()?.let { return StatusReportingHttpDataSourceFactory(it, onResponseStatus) }
    }
    val boundedHttp = url.startsWith("https://")
    if ((boundedHttp || resource.requireBoundedRange || resource.useRangeChunks) && size != null && size > 0L) {
        val source =
            HttpRangeInputStream(
                url = url,
                requestHeaders = resource.headers,
                mediaSize = size,
                chunkSize = directMediaChunkSize(resource, video),
                prefetchAhead = !video,
                targetRequestDurationMs = if (video) null else 10_000L,
                cacheCapture =
                    if (!video && Settings.shared.maxSongCacheSize != 0) {
                        DirectPlaybackCache.begin(
                            resource,
                            playbackCaptureDirectory(context),
                            playbackCaptureBudgetBytes(Settings.shared.maxSongCacheSize),
                            audioQuality = playbackAudioQuality(),
                        )
                    } else {
                        null
                    },
                onResponseStatus = onResponseStatus,
            ).also(onSourceOpened)
        return DataSource.Factory { SeekableMediaDataSource(source) }
    }
    return DefaultDataSource.Factory(
        context,
        StatusReportingHttpDataSourceFactory(
            OfflineModeDataSourceFactory(DefaultHttpDataSource.Factory().setDefaultRequestProperties(resource.headers)),
            onResponseStatus,
        ),
    )
}

internal fun buildMediaSource(
    context: Context,
    resource: PlaybackResource,
    httpClient: HttpClient,
    onResponseStatus: (Int) -> Unit = {},
    onAudioSourceOpened: (SeekableMediaSource) -> Unit = {},
    onVideoSourceOpened: (SeekableMediaSource) -> Unit = {},
    deferAudioStart: Boolean = false,
    initialPositionMs: Long = 0L,
): MediaSource {
    val audioSource =
        buildAudioMediaSource(
            context,
            resource,
            httpClient,
            onResponseStatus,
            onAudioSourceOpened,
            deferAudioStart,
            initialPositionMs,
        )
    val videoSource =
        if (resource.videoUrl == resource.url) {
            null
        } else {
            buildVideoMediaSource(
                context,
                resource,
                httpClient,
                onResponseStatus,
                onVideoSourceOpened,
                initialPositionMs = initialPositionMs,
            )
        }
    Timber.tag(MUSIC_VIDEO_TAG).d(
        "media source built videoId=%s merged=%s audioMime=%s videoMime=%s videoItag=%s size=%sx%s",
        resource.videoId,
        videoSource != null,
        resource.mimeType,
        resource.videoMimeType,
        resource.videoItag,
        resource.videoWidth,
        resource.videoHeight,
    )

    return if (videoSource != null) {
        MergingMediaSource(true, true, audioSource, videoSource)
    } else {
        audioSource
    }
}

private fun playbackStateName(state: Int): String =
    when (state) {
        Player.STATE_IDLE -> "idle"
        Player.STATE_BUFFERING -> "buffering"
        Player.STATE_READY -> "ready"
        Player.STATE_ENDED -> "ended"
        else -> "unknown($state)"
    }

internal fun Throwable.findMedia3HttpStatusCode(): Int? =
    generateSequence(this) { current -> current.cause?.takeUnless { it === current } }
        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
        .firstOrNull()
        ?.responseCode

private fun hasSwitchBuffer(
    bufferedPositionMs: Long,
    targetPositionMs: Long,
    durationMs: Long,
): Boolean =
    bufferedPositionMs - targetPositionMs >= SWITCH_READY_BUFFER_MS ||
        (durationMs >= 0L && bufferedPositionMs >= durationMs)

private fun setVideoTrackEnabled(
    player: ExoPlayer,
    enabled: Boolean,
) {
    player.trackSelectionParameters =
        player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !enabled)
            .build()
}

private fun applyVideoSurface(
    player: ExoPlayer,
    surface: Any?,
) {
    when (surface) {
        is Surface -> player.setVideoSurface(surface)
        is SurfaceHolder -> player.setVideoSurfaceHolder(surface)
        is SurfaceView -> player.setVideoSurfaceView(surface)
        is TextureView -> player.setVideoTextureView(surface)
        else -> player.clearVideoSurface()
    }
}

private fun removeVideoSurface(
    player: ExoPlayer,
    surface: Any?,
) {
    when (surface) {
        is Surface -> player.clearVideoSurface(surface)
        is SurfaceHolder -> player.clearVideoSurfaceHolder(surface)
        is SurfaceView -> player.clearVideoSurfaceView(surface)
        is TextureView -> player.clearVideoTextureView(surface)
        else -> player.clearVideoSurface()
    }
}

private fun surfaceName(surface: Any?): String =
    surface?.let { "${it::class.java.simpleName}@${Integer.toHexString(System.identityHashCode(it))}" } ?: "none"

private fun resourceSummary(resource: PlaybackResource): String =
    "client=${resource.clientName} profile=${resource.profileId} musicVideoId=${resource.musicVideoId} " +
        "audioItag=${resource.itag} audioMime=${resource.mimeType} audioCodec=${resource.codecs} audioBitrate=${resource.bitrate} " +
        "hasVideo=${resource.hasVideo} directVideo=${resource.hasDirectVideo} sabrVideo=${resource.hasSabrVideo} " +
        "videoItag=${resource.videoItag} videoMime=${resource.videoMimeType} videoCodec=${resource.videoCodecs} " +
        "videoSize=${resource.videoWidth}x${resource.videoHeight} videoBitrate=${resource.videoBitrate} " +
        "availableHeights=${resource.availableVideoHeights}"

// WebM extractors read headers a byte at a time. Avoid a file read or chunk lock for each field.
private class BufferedAudioDataSource(
    private val upstream: DataSource,
) : DataSource by upstream {
    private val bytes = ByteArray(DEFAULT_BUFFER_SIZE)
    private var position = 0
    private var limit = 0

    override fun open(dataSpec: DataSpec): Long {
        position = 0
        limit = 0
        return upstream.open(dataSpec)
    }

    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        if (length == 0) return 0
        if (position == limit) {
            if (length >= bytes.size) return upstream.read(buffer, offset, length)
            val count = upstream.read(bytes, 0, bytes.size)
            if (count == C.RESULT_END_OF_INPUT) return count
            position = 0
            limit = count
        }
        val count = minOf(length, limit - position)
        bytes.copyInto(buffer, offset, position, position + count)
        position += count
        return count
    }
}

private class SeekableMediaDataSource(
    private val source: SeekableMediaSource,
) : BaseDataSource(source !is LegacyAudioSource) {
    private var opened = false
    private var uri = Uri.EMPTY
    private var readPosition = 0L
    private var bytesRemaining = C.LENGTH_UNSET.toLong()

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        source.seekToMediaPosition(dataSpec.position)
        readPosition = dataSpec.position
        val available = source.mediaSize?.minus(dataSpec.position)?.coerceAtLeast(0L)
        bytesRemaining =
            when {
                dataSpec.length != C.LENGTH_UNSET.toLong() -> available?.let { minOf(it, dataSpec.length) } ?: dataSpec.length
                available != null -> available
                else -> C.LENGTH_UNSET.toLong()
            }
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val requested =
            if (bytesRemaining == C.LENGTH_UNSET.toLong()) length else minOf(length.toLong(), bytesRemaining).toInt()
        val count = source.readAtMediaPosition(readPosition, buffer, offset, requested)
        if (count <= 0) return C.RESULT_END_OF_INPUT
        readPosition += count
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) bytesRemaining -= count
        bytesTransferred(count)
        return count
    }

    override fun close() {
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    override fun getUri(): Uri = uri
}

private class StatusReportingHttpDataSourceFactory(
    private val delegate: HttpDataSource.Factory,
    private val onResponseStatus: (Int) -> Unit,
) : DataSource.Factory {
    override fun createDataSource(): DataSource {
        val dataSource = delegate.createDataSource()
        return object : DataSource by dataSource {
            override fun open(dataSpec: DataSpec): Long =
                try {
                    dataSource.open(dataSpec)
                } finally {
                    dataSource.responseCode.takeIf { it > 0 }?.let(onResponseStatus)
                }
        }
    }
}

private data class RecoveryReportingFloor(
    val playbackInstanceId: Long,
    val resumePositionMs: Long,
)

internal sealed interface MediaPreparationResult {
    data object Ready : MediaPreparationResult

    data class Failed(
        val error: Throwable,
    ) : MediaPreparationResult
}

internal fun shouldRecoverPlaybackOnNetworkChange(
    resource: PlaybackResource?,
    hasError: Boolean,
    wantsPlayback: Boolean,
): Boolean = resource != null && resource.clientName != "local" && hasError && wantsPlayback

internal fun prepareEnqueuedCurrent(
    queue: MusicQueue,
    request: (SongItem, Boolean) -> Unit,
) {
    if (queue.selectFirstIfUnselected()) queue.currentSong()?.let { request(it, true) }
}

private fun SeekableMediaSource.closePlaybackSource() {
    if (this is SabrInputStream) closeAsync() else close()
}

internal fun directMediaChunkSize(
    resource: PlaybackResource,
    video: Boolean,
): Int {
    val limit = resource.rangeChunkSizeBytes.coerceIn(1L, if (video) Int.MAX_VALUE.toLong() else 1_048_576L)
    val bitrate = if (video) resource.videoBitrate else resource.bitrate
    val size = if (video) resource.videoContentLengthBytes else resource.contentLengthBytes
    val duration = resource.durationSeconds?.takeIf { it > 0L }
    val bytesPerSecond =
        bitrate?.takeIf { it > 0 }?.let { it.toLong() / 8L }
            ?: if (size != null && size > 0L && duration != null) size / duration else null
    val secondsPerRange = if (video) 4L else 60L
    return minOf(limit, bytesPerSecond?.coerceIn(1L, Int.MAX_VALUE / secondsPerRange)?.times(secondsPerRange) ?: limit).toInt()
}

internal inline fun advanceWithPreloadedNext(
    ready: Boolean,
    consume: () -> Boolean,
    advance: () -> Unit,
) {
    if (!ready || !consume()) advance()
}

private fun Throwable.stuckPlayerCause(): StuckPlayerException? =
    generateSequence(this) { it.cause?.takeUnless { cause -> cause === it } }
        .filterIsInstance<StuckPlayerException>()
        .firstOrNull()

private class FailedLoad(
    val error: IOException,
    val windowIndex: Int,
)

private class OutputSample(
    val playbackInstanceId: Long,
    val playbackState: Int,
    val bufferedAheadMs: Long,
    val loading: Boolean,
    val offloadRequested: Boolean,
    val audioDetails: Map<String, String>,
)

private fun Throwable.isStalledOutput(): Boolean =
    cause is PlaybackProgressTimeoutException || stuckPlayerCause()?.stuckType == StuckPlayerException.STUCK_PLAYING_NO_PROGRESS

private fun isOffloadOutputFailure(
    error: Throwable,
    outputOffloaded: Boolean,
): Boolean =
    when ((error as? PlaybackException)?.errorCode) {
        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
        -> true

        // An offloaded track that never advances trips Media3's stuck detector before the progress watchdog.
        else -> outputOffloaded && error.stuckPlayerCause()?.stuckType == StuckPlayerException.STUCK_PLAYING_NO_PROGRESS
    }

internal fun shouldCompleteStuckPlayback(
    error: Throwable,
    playbackInstanceId: Long,
    eofInstanceId: Long,
): Boolean =
    playbackInstanceId > 0L && playbackInstanceId == eofInstanceId &&
        error.stuckPlayerCause()?.stuckType == StuckPlayerException.STUCK_PLAYING_NOT_ENDING

internal fun Throwable.media3PlaybackFailureCategory(): PlaybackFailureCategory =
    findSabrProtocolException()?.playbackFailureCategory()
        ?: findMedia3HttpStatusCode()?.let(PlaybackFailureClassifier::fromHttpStatus)
        // Media3 wraps stuck playback in ERROR_CODE_TIMEOUT, outside its source-error range.
        ?: stuckPlayerCause()?.let {
            when (it.stuckType) {
                StuckPlayerException.STUCK_BUFFERING_NOT_LOADING,
                StuckPlayerException.STUCK_BUFFERING_NO_PROGRESS,
                -> PlaybackFailureCategory.TIMEOUT

                else -> PlaybackFailureCategory.RENDERER
            }
        }
        ?: when ((this as? PlaybackException)?.errorCode) {
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            -> PlaybackFailureCategory.DECODER

            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
            -> PlaybackFailureCategory.RENDERER

            else -> if (isUnexpectedVideoCodecFailure()) PlaybackFailureCategory.RENDERER else PlaybackFailureClassifier.fromThrowable(this)
        }
