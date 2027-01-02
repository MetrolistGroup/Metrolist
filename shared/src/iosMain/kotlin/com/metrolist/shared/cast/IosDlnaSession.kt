package com.metrolist.shared.cast

import com.metrolist.shared.playback.remote.ReceiverMedia
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

internal class IosDlnaSession(
    private val scope: CoroutineScope,
    private val descriptorLocation: String,
    private val onReceiversChanged: (Set<String>) -> Unit,
) : CastSession {
    private val _state = MutableStateFlow(CastSessionState())
    override val state: StateFlow<CastSessionState> = _state.asStateFlow()

    @Volatile private lateinit var descriptor: IosDlnaDescriptor
    private var pollingJob: Job? = null
    private var handoffSeekJob: Job? = null
    private var loadJob: Job? = null
    private var mediaDurationMs = 0L
    private var lastPoll: TimeMark? = null
    private var lastVolumePoll: TimeMark? = null
    private var volumeRevision = 0L

    @Volatile private var lastPlayingPositionMs: Long? = null

    @Volatile private var lastPlayingTrackUri: String? = null

    private val pollingLock = SynchronizedObject()
    private val seekLock = SynchronizedObject()
    private val seekGeneration = atomic(0L)
    private var explicitSeekGeneration: Long? = null

    private var restartPending = false

    @Volatile private var mediaUrl: String? = null

    /** Whether the Sonos speaker reported [mediaUrl] as its track, so that a different URI means something replaced it. */
    @Volatile private var mediaObserved = false

    @Volatile private var foreignTrackPolls = 0

    @Volatile private var groupVolumeSnapshotTaken = false

    @Volatile private var movedTo: CastDevice? = null

    @Volatile private var pendingStartSeekMs: Long? = null

    @Volatile private var stopRequested = false

    @Volatile
    private var mediaGeneration = 0L

    @Volatile
    private var closed = false

    override suspend fun load(
        media: ReceiverMedia,
        positionMs: Long,
        autoplay: Boolean,
        volume: Float,
        mediaGeneration: Long,
    ) = withContext(Dispatchers.IO) {
        val loading = currentCoroutineContext().job
        synchronized(seekLock) {
            if (closed) throw CancellationException("DLNA session closed")
            loadJob = loading
        }
        try {
            loading.ensureActive()
            synchronized(pollingLock) { pollingJob.also { pollingJob = null } }?.cancelAndJoin()
            synchronized(seekLock) { handoffSeekJob.also { handoffSeekJob = null } }?.cancelAndJoin()
            this@IosDlnaSession.mediaGeneration = mediaGeneration
            seekGeneration.incrementAndGet()
            restartPending = false
            pendingStartSeekMs = null
            val replacing = ::descriptor.isInitialized
            if (!replacing) descriptor = fetchDlnaDescriptor(descriptorLocation)
            if (descriptor.isSonos) selectSonosCoordinator()
            if (replacing) {
                val _ = runCatching { stop() }.onFailure { if (it is CancellationException) throw it }
            }
            this@IosDlnaSession.mediaUrl = media.url
            mediaObserved = false
            foreignTrackPolls = 0
            lastPoll = null
            lastVolumePoll = null
            lastPlayingPositionMs = null
            lastPlayingTrackUri = null
            stopRequested = false
            // The receiver may switch tracks even if the SetAVTransportURI reply never arrives.
            synchronized(seekLock) {
                mediaDurationMs = 0L
                _state.value = _state.value.copy(durationMs = 0L)
            }
            var setUriFailure: Exception? = null
            for (didl in dlnaMetadataCandidates(media)) {
                try {
                    soap(
                        descriptor.avTransportUrl,
                        descriptor.avTransportType,
                        "SetAVTransportURI",
                        "<InstanceID>0</InstanceID><CurrentURI>${xmlEscape(
                            media.url,
                        )}</CurrentURI><CurrentURIMetaData>${xmlEscape(didl)}</CurrentURIMetaData>",
                        logFailure = false,
                    )
                    setUriFailure = null
                    break
                } catch (error: CancellationException) {
                    throw error
                } catch (error: SonosUpnpDisabledException) {
                    throw error
                } catch (error: Exception) {
                    setUriFailure = error
                    Logger.w("IosDlnaSession", "SetAVTransportURI rejected: ${error.message}")
                }
            }
            setUriFailure?.let { throw it }
            synchronized(seekLock) {
                if (closed) return@withContext
                mediaDurationMs = media.durationMs
                _state.value = _state.value.withAcceptedDlnaTrack(mediaDurationMs, mediaGeneration)
            }
            normalizeSonosPlayMode()
            val receiverVolume = readVolume(logFailure = false)
            // Samsung and many other renderers reject Seek while STOPPED (UPnP 701), so retry it once playback starts.
            var startPositionMs = positionMs
            val seekedBeforePlay =
                positionMs <= 0L ||
                    try {
                        seekTo(positionMs)
                        true
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Logger.w("IosDlnaSession", "Seek before Play rejected: ${error.message}")
                        false
                    }
            if (autoplay) {
                val handoffSeekGeneration = seekGeneration.value
                play()
                if (!seekedBeforePlay && !seekAfterPlaybackStarts(positionMs, mediaGeneration, handoffSeekGeneration)) {
                    startPositionMs = 0L
                }
            } else if (!seekedBeforePlay) {
                pendingStartSeekMs = positionMs
            }
            loading.ensureActive()
            synchronized(seekLock) {
                if (closed) return@withContext
                _state.value =
                    CastSessionState(
                        connected = true,
                        isPlaying = autoplay,
                        isBuffering = autoplay,
                        positionMs = startPositionMs,
                        durationMs = media.durationMs,
                        volume = receiverVolume ?: _state.value.volume,
                        mediaGeneration = mediaGeneration,
                        movedTo = movedTo,
                    )
                lastVolumePoll = TimeSource.Monotonic.markNow()
            }
        } finally {
            synchronized(seekLock) { if (loadJob === loading) loadJob = null }
            // Restart polling if an abandoned replacement left the session connected.
            ensurePolling()
        }
    }

    private fun ensurePolling() {
        synchronized(pollingLock) {
            if (closed || pollingJob?.isActive == true || !::descriptor.isInitialized) return
            pollingJob =
                scope.launch(Dispatchers.IO) {
                    var consecutiveErrors = 0
                    while (isActive && !closed) {
                        delay((if (_state.value.isPlaying) POLL_INTERVAL_MS else IDLE_POLL_INTERVAL_MS).milliseconds)
                        val failure =
                            try {
                                pollState()
                                null
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                error
                            }
                        if (failure == null) {
                            consecutiveErrors = 0
                        } else {
                            consecutiveErrors++
                            if (consecutiveErrors >= MAX_CONSECUTIVE_POLL_ERRORS) {
                                close(failure.castErrorOr(CastError.PLAYBACK_FAILED))
                            }
                        }
                    }
                }
        }
    }

    private suspend fun seekAfterPlaybackStarts(
        positionMs: Long,
        expectedMediaGeneration: Long,
        expectedSeekGeneration: Long,
    ): Boolean =
        withTimeoutOrNull(HANDOFF_SEEK_TIMEOUT_MS) {
            val startedAt = TimeSource.Monotonic.markNow()
            var polls = 0
            while (
                polls++ < HANDOFF_SEEK_POLLS &&
                startedAt.elapsedNow().inWholeMilliseconds < HANDOFF_SEEK_TIMEOUT_MS &&
                !closed &&
                !stopRequested &&
                mediaGeneration == expectedMediaGeneration &&
                seekGeneration.value == expectedSeekGeneration
            ) {
                val transportState =
                    try {
                        soap(
                            descriptor.avTransportUrl,
                            descriptor.avTransportType,
                            "GetTransportInfo",
                            "<InstanceID>0</InstanceID>",
                            logFailure = false,
                        ).text("CurrentTransportState")
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
                if (transportState == "PLAYING" || transportState == "PAUSED_PLAYBACK") break
                delay(HANDOFF_SEEK_POLL_MS.milliseconds)
            }
            if (startedAt.elapsedNow().inWholeMilliseconds >= HANDOFF_SEEK_TIMEOUT_MS) return@withTimeoutOrNull false
            try {
                sendHandoffSeek(positionMs, expectedMediaGeneration, expectedSeekGeneration)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // Playing from the start beats tearing down the session the user just started.
                PlaybackEventLog.warn(
                    PlaybackEventKind.NETWORK,
                    "[IosDlnaSession] Renderer rejected the handoff seek; playing from the start",
                    details = mapOf("error" to (error.message ?: error::class.toString())),
                )
                false
            }
        } ?: false

    private suspend fun sendHandoffSeek(
        positionMs: Long,
        expectedMediaGeneration: Long,
        expectedSeekGeneration: Long,
    ): Boolean {
        currentCoroutineContext().ensureActive()
        synchronized(seekLock) {
            if (closed || stopRequested || mediaGeneration != expectedMediaGeneration || seekGeneration.value != expectedSeekGeneration) {
                return false
            }
        }
        soap(
            descriptor.avTransportUrl,
            descriptor.avTransportType,
            "Seek",
            "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>${formatDlnaTime(positionMs)}</Target>",
            logFailure = false,
        )
        currentCoroutineContext().ensureActive()
        return synchronized(seekLock) {
            if (closed || stopRequested || mediaGeneration != expectedMediaGeneration || seekGeneration.value != expectedSeekGeneration) {
                return false
            }
            seekGeneration.incrementAndGet()
            restartPending = false
            pendingStartSeekMs = null
            lastPlayingPositionMs = null
            lastPlayingTrackUri = null
            true
        }
    }

    private fun scheduleDeferredHandoffSeek(
        positionMs: Long,
        expectedMediaGeneration: Long,
        expectedSeekGeneration: Long,
    ) {
        synchronized(seekLock) {
            if (closed || stopRequested || mediaGeneration != expectedMediaGeneration || seekGeneration.value != expectedSeekGeneration) {
                return
            }
            handoffSeekJob?.cancel()
            handoffSeekJob =
                scope.launch(Dispatchers.IO) {
                    seekAfterPlaybackStarts(positionMs, expectedMediaGeneration, expectedSeekGeneration)
                }
        }
    }

    override suspend fun play() =
        withContext(Dispatchers.IO) {
            stopRequested = false
            transportCommand("Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")
            val deferredSeek =
                synchronized(seekLock) {
                    val target = pendingStartSeekMs
                    pendingStartSeekMs = null
                    target?.takeIf { it > 0L }?.let { Triple(it, mediaGeneration, seekGeneration.value) }
                }
            if (deferredSeek != null) {
                val (targetMs, generation, expectedSeekGeneration) = deferredSeek
                scheduleDeferredHandoffSeek(targetMs, generation, expectedSeekGeneration)
            }
            Unit
        }

    override suspend fun pause() =
        withContext(Dispatchers.IO) {
            transportCommand("Pause", "<InstanceID>0</InstanceID>")
            Unit
        }

    override suspend fun seekTo(positionMs: Long) =
        withContext(Dispatchers.IO) {
            val (generation, seekToCancel) =
                synchronized(seekLock) {
                    val generation = seekGeneration.incrementAndGet()
                    explicitSeekGeneration = generation
                    restartPending = false
                    pendingStartSeekMs = null
                    lastPlayingPositionMs = null
                    lastPlayingTrackUri = null
                    generation to handoffSeekJob.also { handoffSeekJob = null }
                }
            try {
                seekToCancel?.cancelAndJoin()
                transportCommand(
                    "Seek",
                    "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>${formatDlnaTime(positionMs)}</Target>",
                )
            } finally {
                synchronized(seekLock) {
                    if (explicitSeekGeneration == generation) {
                        explicitSeekGeneration = null
                        seekGeneration.incrementAndGet()
                        lastPlayingPositionMs = null
                        lastPlayingTrackUri = null
                    }
                }
            }
            Unit
        }

    override suspend fun setVolume(volume: Float) =
        withContext(Dispatchers.IO) {
            val requestedVolume = dlnaVolumePercent(volume)
            runCatching {
                if (!setGroupVolume(requestedVolume)) {
                    soap(
                        descriptor.renderingControlUrl ?: return@withContext,
                        descriptor.renderingControlType ?: return@withContext,
                        "SetVolume",
                        "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredVolume>$requestedVolume</DesiredVolume>",
                    )
                }
            }.onSuccess {
                val actualVolume = readVolume(logFailure = false) ?: requestedVolume / 100f
                synchronized(seekLock) {
                    if (closed) return@onSuccess
                    volumeRevision++
                    _state.value = _state.value.copy(volume = actualVolume)
                    lastVolumePoll = TimeSource.Monotonic.markNow()
                }
            }.onFailure {
                if (it is CancellationException) throw it
                Logger.w("IosDlnaSession", "Volume control failed: ${it::class.simpleName}")
            }
            Unit
        }

    override suspend fun stop() =
        withContext(Dispatchers.IO) {
            val seekToCancel =
                synchronized(seekLock) {
                    stopRequested = true
                    pendingStartSeekMs = null
                    seekGeneration.incrementAndGet()
                    handoffSeekJob.also { handoffSeekJob = null }
                }
            seekToCancel?.cancelAndJoin()
            transportCommand("Stop", "<InstanceID>0</InstanceID>")
            Unit
        }

    private suspend fun pollState() {
        val (pollGeneration, pollSeekGeneration, pollVolumeRevision) =
            synchronized(seekLock) {
                if (closed || explicitSeekGeneration != null) return
                Triple(mediaGeneration, seekGeneration.value, volumeRevision)
            }
        val pollIntervalMs = lastPoll?.elapsedNow()?.inWholeMilliseconds?.coerceAtLeast(POLL_INTERVAL_MS) ?: POLL_INTERVAL_MS
        lastPoll = TimeSource.Monotonic.markNow()
        val position =
            soap(
                descriptor.avTransportUrl,
                descriptor.avTransportType,
                "GetPositionInfo",
                "<InstanceID>0</InstanceID>",
            )
        val transport =
            soap(
                descriptor.avTransportUrl,
                descriptor.avTransportType,
                "GetTransportInfo",
                "<InstanceID>0</InstanceID>",
            )
        val trackUri = position.text("TrackURI")
        if (descriptor.isSonos) {
            if (isForeignSonosTrack(trackUri) || leftSonosGroup(position, transport, pollIntervalMs)) return
        }
        val pollVolume = lastVolumePoll?.elapsedNow()?.inWholeMilliseconds?.let { it >= VOLUME_POLL_INTERVAL_MS } != false
        val volume =
            if (pollVolume) {
                readVolume(logFailure = false)
            } else {
                null
            }
        normalizeSonosPlayMode()
        var restarted = false
        val nextState =
            synchronized(seekLock) {
                if (closed || pollGeneration != mediaGeneration || pollSeekGeneration != seekGeneration.value) return
                val current = _state.value
                val transportState = transport.text("CurrentTransportState")
                val transportStatus = transport.text("CurrentTransportStatus")
                val reportedPositionMs = position.text("RelTime")?.let(::parseDlnaTime)
                val externalStartSeekMs =
                    if (transportState == "PLAYING" && !stopRequested) {
                        pendingStartSeekMs.also { pendingStartSeekMs = null }
                    } else {
                        null
                    }
                if (externalStartSeekMs != null && externalStartSeekMs > 0L) {
                    scheduleDeferredHandoffSeek(externalStartSeekMs, pollGeneration, pollSeekGeneration)
                }
                // Completion checks use renderer progress, excluding unapplied handoff seek targets.
                val observedPositionMs = reportedPositionMs ?: lastPlayingPositionMs ?: 0L
                val positionMs =
                    when {
                        externalStartSeekMs != null && externalStartSeekMs > 0L -> {
                            externalStartSeekMs
                        }

                        transportState == "STOPPED" && !stopRequested && pendingStartSeekMs != null -> {
                            pendingStartSeekMs
                                ?: current.positionMs
                        }

                        else -> {
                            reportedPositionMs ?: current.positionMs
                        }
                    }
                val durationMs =
                    dlnaTrackDurationMs(mediaDurationMs, current.durationMs, position.text("TrackDuration"), descriptor.isSamsung)
                val transportOk = transportStatus.equals("OK", ignoreCase = true)
                val isPlaying = transportState == "PLAYING" || transportState == "TRANSITIONING"
                val isBuffering = transportState == "TRANSITIONING"
                if (!trackUri.isNullOrEmpty() && lastPlayingTrackUri != null && trackUri != lastPlayingTrackUri) {
                    restartPending = false
                    lastPlayingPositionMs = null
                    lastPlayingTrackUri = trackUri
                }
                val wasPlaying = current.isPlaying && lastPlayingPositionMs != null
                restarted =
                    descriptor.isSonos &&
                    (
                        restartPending ||
                            castPlaybackRestartedNearDuration(
                                wasPlaying = wasPlaying,
                                isPlaying = transportState == "PLAYING",
                                sameMedia = trackUri != null && trackUri == lastPlayingTrackUri,
                                positionMs = observedPositionMs,
                                durationMs = durationMs,
                                lastPlayingPositionMs = lastPlayingPositionMs ?: observedPositionMs,
                                pollIntervalMs = pollIntervalMs,
                            )
                    )
                if (restarted) {
                    restartPending = true
                } else if (transportState == "PLAYING" && externalStartSeekMs == null) {
                    lastPlayingPositionMs = observedPositionMs
                    lastPlayingTrackUri = trackUri
                }
                val endedWithoutDuration =
                    durationMs <= 0L && wasPlaying && transportState == "STOPPED" &&
                        (lastPlayingPositionMs ?: 0L) > 0L && transportOk
                CastSessionState(
                    connected = true,
                    isPlaying = isPlaying,
                    isBuffering = isBuffering,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    volume = volume ?: current.volume,
                    hasEnded =
                        !stopRequested && (
                            (current.hasEnded && transportState == "STOPPED") ||
                                castPlaybackEndedNearDuration(
                                    current.isPlaying,
                                    transportState == "STOPPED",
                                    observedPositionMs,
                                    durationMs,
                                    lastPlayingPositionMs = lastPlayingPositionMs ?: observedPositionMs,
                                    pollIntervalMs = pollIntervalMs,
                                ) || endedWithoutDuration || restarted
                        ),
                    mediaGeneration = pollGeneration,
                    movedTo = movedTo,
                )
            }
        if (restarted) {
            if (closed || pollGeneration != mediaGeneration || pollSeekGeneration != seekGeneration.value) return
            soap(
                descriptor.avTransportUrl,
                descriptor.avTransportType,
                "Stop",
                "<InstanceID>0</InstanceID>",
                logFailure = false,
            )
        }
        synchronized(seekLock) {
            if (closed || pollGeneration != mediaGeneration || pollSeekGeneration != seekGeneration.value) return
            if (restarted) {
                restartPending = false
                lastPlayingPositionMs = null
                lastPlayingTrackUri = null
            }
            val volumeIsCurrent = pollVolumeRevision == volumeRevision
            if (pollVolume && volumeIsCurrent) lastVolumePoll = TimeSource.Monotonic.markNow()
            _state.value = nextState.copy(volume = if (volumeIsCurrent) nextState.volume else _state.value.volume)
        }
    }

    /** Commands sent to a Sonos speaker that joined or left a group fail, so retry once at the group that has the track. */
    private suspend fun transportCommand(
        action: String,
        arguments: String,
    ) {
        try {
            soap(descriptor.avTransportUrl, descriptor.avTransportType, action, arguments, logFailure = false)
        } catch (error: CancellationException) {
            throw error
        } catch (error: IllegalStateException) {
            if (error is SonosUpnpDisabledException || !descriptor.isSonos || !followSonosMedia()) throw error
            soap(descriptor.avTransportUrl, descriptor.avTransportType, action, arguments, logFailure = false)
        }
    }

    /** Groups can change in the Sonos app at any time, and only the current coordinator accepts transport commands. */
    private suspend fun selectSonosCoordinator() {
        val groups =
            try {
                requestSonosGroups(descriptor.location, sessionControl = true)
            } catch (error: CancellationException) {
                throw error
            } catch (error: SonosUpnpDisabledException) {
                throw error
            } catch (error: Exception) {
                Logger.w("IosDlnaSession", "Sonos topology unavailable: ${error.message}")
                return
            }
        val group = groups.firstOrNull { group -> group.members.any { it.id == descriptor.id } } ?: return
        allowStreamRequests(group)
        if (group.coordinator.id == descriptor.id) return
        val receiver = group.toCastDevice() ?: return
        runCatching { fetchDlnaDescriptor(checkNotNull(receiver.endpoint)) }
            .onSuccess { moveTo(it, receiver) }
            .onFailure {
                if (it is CancellationException) throw it
                Logger.w("IosDlnaSession", "Sonos coordinator unavailable: ${it.message}")
            }
    }

    /** Moves the session to another Sonos group that holds the loaded track. Returns false when no group does. */
    private suspend fun followSonosMedia(): Boolean {
        val groups =
            runCatching { requestSonosGroups(descriptor.location, sessionControl = true) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrNull() ?: return false
        return groups.any { group ->
            if (group.coordinator.id == descriptor.id) return@any false
            val receiver = group.toCastDevice() ?: return@any false
            runCatching {
                val candidate = fetchDlnaDescriptor(checkNotNull(receiver.endpoint))
                val position =
                    soap(
                        candidate.avTransportUrl,
                        candidate.avTransportType,
                        "GetPositionInfo",
                        "<InstanceID>0</InstanceID>",
                        logFailure = false,
                    )
                sonosPlaysMedia(position.text("TrackURI"), mediaUrl).also {
                    if (it) {
                        allowStreamRequests(group)
                        moveTo(candidate, receiver)
                    }
                }
            }.onFailure { if (it is CancellationException) throw it }.getOrDefault(false)
        }
    }

    private fun allowStreamRequests(group: SonosGroup) {
        val hosts = group.members.mapNotNull { runCatching { validatedIosCastUrl(it.location).host }.getOrNull() }
        onReceiversChanged(hosts.toSet() + validatedIosCastUrl(descriptor.location).host)
    }

    private fun moveTo(
        next: IosDlnaDescriptor,
        receiver: CastDevice,
    ) {
        descriptor = next
        movedTo = receiver
        foreignTrackPolls = 0
        groupVolumeSnapshotTaken = false
        lastVolumePoll = null
        PlaybackEventLog.info(PlaybackEventKind.NETWORK, "[IosDlnaSession] Sonos group coordinator changed")
    }

    /**
     * Whether the speaker reports a track other than the loaded one. Follows the track if it moved to another group and
     * closes the session if something else replaced it, because its end would otherwise advance the Metrolist queue.
     */
    private suspend fun isForeignSonosTrack(trackUri: String?): Boolean {
        if (sonosPlaysMedia(trackUri, mediaUrl)) {
            mediaObserved = true
            foreignTrackPolls = 0
            return false
        }
        if (trackUri.isNullOrEmpty() || (!mediaObserved && sonosPlaysFromThisDevice(trackUri, mediaUrl))) return false
        if (followSonosMedia()) return true
        // Right after a load the speaker may still report the source it played before.
        val allowedPolls = if (mediaObserved) MAX_FOREIGN_TRACK_POLLS else MAX_STARTUP_FOREIGN_TRACK_POLLS
        if (++foreignTrackPolls >= allowedPolls) close(CastError.RECEIVER_TAKEN_OVER)
        return true
    }

    /** A speaker that leaves its group stops, while the rest of the group keeps playing under a new coordinator. */
    private suspend fun leftSonosGroup(
        position: IosCastXml,
        transport: IosCastXml,
        pollIntervalMs: Long,
    ): Boolean {
        val lastPositionMs = lastPlayingPositionMs ?: return false
        val current = _state.value
        if (transport.text("CurrentTransportState") != "STOPPED" || !current.isPlaying || stopRequested) return false
        val ended =
            castPlaybackEndedNearDuration(
                wasPlaying = true,
                isStopped = true,
                positionMs = position.text("RelTime")?.let(::parseDlnaTime) ?: lastPositionMs,
                durationMs =
                    dlnaTrackDurationMs(mediaDurationMs, current.durationMs, position.text("TrackDuration"), descriptor.isSamsung),
                lastPlayingPositionMs = lastPositionMs,
                pollIntervalMs = pollIntervalMs,
            )
        return !ended && followSonosMedia()
    }

    /** Returns false when the receiver has no group volume, so the caller can set the volume of the single renderer. */
    private suspend fun setGroupVolume(percent: Int): Boolean {
        val url = descriptor.groupRenderingControlUrl ?: return false
        val type = descriptor.groupRenderingControlType ?: return false
        return runCatching {
            // The snapshot holds the balance between rooms, which a group turned down to zero no longer shows.
            if (!groupVolumeSnapshotTaken || _state.value.volume > 0f) {
                soap(url, type, "SnapshotGroupVolume", "<InstanceID>0</InstanceID>", logFailure = false)
                groupVolumeSnapshotTaken = true
            }
            soap(
                url,
                type,
                "SetGroupVolume",
                "<InstanceID>0</InstanceID><DesiredVolume>$percent</DesiredVolume>",
                logFailure = false,
            )
        }.onFailure {
            if (it is CancellationException) throw it
            Logger.w("IosDlnaSession", "Group volume control failed: ${it.message}")
        }.isSuccess
    }

    private suspend fun normalizeSonosPlayMode() {
        if (!descriptor.isSonos) return
        val mode =
            runCatching {
                soap(
                    descriptor.avTransportUrl,
                    descriptor.avTransportType,
                    "GetTransportSettings",
                    "<InstanceID>0</InstanceID>",
                    logFailure = false,
                ).text("PlayMode")
            }.onFailure { if (it is CancellationException) throw it }.getOrNull() ?: return
        if (mode == "NORMAL") return
        val _ =
            runCatching {
                soap(
                    descriptor.avTransportUrl,
                    descriptor.avTransportType,
                    "SetPlayMode",
                    "<InstanceID>0</InstanceID><NewPlayMode>NORMAL</NewPlayMode>",
                    logFailure = false,
                )
            }.onFailure { if (it is CancellationException) throw it }
    }

    private suspend fun readVolume(logFailure: Boolean = true): Float? = readGroupVolume() ?: readRendererVolume(logFailure)

    private suspend fun readGroupVolume(): Float? {
        val url = descriptor.groupRenderingControlUrl ?: return null
        val type = descriptor.groupRenderingControlType ?: return null
        return runCatching {
            soap(url, type, "GetGroupVolume", "<InstanceID>0</InstanceID>", logFailure = false)
                .text("CurrentVolume")
                ?.toFloatOrNull()
                ?.div(100f)
                ?.coerceIn(0f, 1f)
        }.onFailure { if (it is CancellationException) throw it }.getOrNull()
    }

    private suspend fun readRendererVolume(logFailure: Boolean): Float? {
        val url = descriptor.renderingControlUrl ?: return null
        val type = descriptor.renderingControlType ?: return null
        return runCatching {
            soap(url, type, "GetVolume", "<InstanceID>0</InstanceID><Channel>Master</Channel>", logFailure = logFailure)
                .text("CurrentVolume")
                ?.toFloatOrNull()
                ?.div(100f)
                ?.coerceIn(0f, 1f)
        }.onFailure { if (it is CancellationException) throw it }.getOrNull()
    }

    private suspend fun soap(
        url: String,
        serviceType: String,
        action: String,
        arguments: String,
        logFailure: Boolean = true,
    ): IosCastXml {
        val endpoint = validatedIosCastUrl(url)
        val envelope =
            """<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:$action xmlns:u="${xmlEscape(
                serviceType,
            )}">$arguments</u:$action></s:Body></s:Envelope>"""
        val result =
            try {
                currentCoroutineContext().ensureActive()
                if (closed) throw CancellationException("DLNA session closed")
                iosCastHttpRequestCancellable(
                    url = endpoint.toString(),
                    method = "POST",
                    headers =
                        mapOf(
                            "Content-Type" to "text/xml; charset=utf-8",
                            "SOAPACTION" to "\"$serviceType#$action\"",
                        ),
                    body = envelope.encodeToByteArray(),
                    sessionControl = true,
                ) { response ->
                    runCatching {
                        if (response.status !in 200..299) {
                            if (response.status == 403 && descriptor.isSonos) throw SonosUpnpDisabledException()
                            val error =
                                IllegalStateException(
                                    "SOAP $action failed with HTTP ${response.status}${iosUpnpErrorSummary(response.body)}",
                                )
                            if (logFailure) {
                                PlaybackEventLog.error(PlaybackEventKind.NETWORK, "IosDlnaSession", "SOAP $action request failed", error)
                            }
                            throw error
                        }
                        try {
                            parseIosCastXml(response.body)
                        } catch (error: Exception) {
                            if (logFailure) {
                                PlaybackEventLog.error(
                                    PlaybackEventKind.NETWORK,
                                    "IosDlnaSession",
                                    "SOAP $action response could not be parsed",
                                    error,
                                )
                            }
                            throw error
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (logFailure) {
                    PlaybackEventLog.error(PlaybackEventKind.NETWORK, "IosDlnaSession", "SOAP $action request failed", error)
                }
                throw error
            }
        return result.getOrThrow()
    }

    override fun close() = close(failure = null)

    private fun close(failure: CastError?) {
        val loadsToCancel =
            synchronized(seekLock) {
                if (closed) return
                closed = true
                seekGeneration.incrementAndGet()
                _state.value = CastSessionState(mediaGeneration = mediaGeneration, failure = failure)
                listOf(loadJob, handoffSeekJob).also {
                    loadJob = null
                    handoffSeekJob = null
                }
            }
        val jobToCancel =
            synchronized(pollingLock) {
                pollingJob.also { pollingJob = null }
            }
        loadsToCancel.forEach { it?.cancel() }
        jobToCancel?.cancel()
    }
}

private const val POLL_INTERVAL_MS = 1_000L
private const val IDLE_POLL_INTERVAL_MS = 5_000L
private const val VOLUME_POLL_INTERVAL_MS = 15_000L
private const val MAX_CONSECUTIVE_POLL_ERRORS = 5
private const val MAX_FOREIGN_TRACK_POLLS = 2
private const val MAX_STARTUP_FOREIGN_TRACK_POLLS = 5
private const val HANDOFF_SEEK_POLLS = 20
private const val HANDOFF_SEEK_POLL_MS = 250L
private const val HANDOFF_SEEK_TIMEOUT_MS = 5_000L
