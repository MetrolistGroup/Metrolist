package com.metrolist.shared.cast

import com.metrolist.shared.playback.remote.ReceiverMedia
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.AsyncTimeout
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.NodeList
import org.xml.sax.SAXException
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

internal data class DlnaDescriptor(
    val location: String,
    val id: String,
    val name: String,
    val avTransportType: String,
    val avTransportUrl: String,
    val renderingControlType: String?,
    val renderingControlUrl: String?,
    val groupRenderingControlType: String?,
    val groupRenderingControlUrl: String?,
    val isSonos: Boolean,
    val isSamsung: Boolean,
)

internal suspend fun fetchDlnaDescriptor(location: String): DlnaDescriptor = withContext(Dispatchers.IO) { requestDlnaDescriptor(location) }

private fun requestDlnaDescriptor(location: String): DlnaDescriptor {
    val locationUri = validatedLocalHttpUri(location)
    val response = localHttpRequest(locationUri, "GET")
    check(response.status in 200..299) { "DLNA descriptor fetch failed with HTTP ${response.status}" }
    val document = parseXml(response.body)
    val device = document.elements("device").firstOrNull() ?: error("Missing DLNA device")
    val manufacturer = device.text("manufacturer")
    val isSonos = manufacturer?.contains("Sonos", ignoreCase = true) == true
    val isSamsung = manufacturer?.contains("Samsung", ignoreCase = true) == true
    // Sonos friendlyName is "<ip> - <model> - RINCON_…"; roomName is what users recognize.
    val name =
        device.text("roomName")?.trim()?.takeIf { isSonos && it.isNotEmpty() }
            ?: device.text("friendlyName")?.trim()?.takeIf(String::isNotEmpty)
            ?: error("Missing DLNA name")
    val id = device.text("UDN")?.trim()?.takeIf(String::isNotEmpty) ?: locationUri.toString()
    val services = document.elements("service")
    val avTransport =
        services.firstOrNull { it.serviceType("AVTransport") != null } ?: error("Missing AVTransport service")
    val renderingControl = services.firstOrNull { it.serviceType("RenderingControl") != null }
    val avTransportType = requireNotNull(avTransport.serviceType("AVTransport"))
    val avTransportUrl = resolveLocalControlUrl(locationUri, requireNotNull(avTransport.text("controlURL")))
    val renderingType = renderingControl?.serviceType("RenderingControl")
    val renderingUrl = renderingControl?.text("controlURL")?.let { resolveLocalControlUrl(locationUri, it) }
    val groupRendering = services.firstOrNull { isSonos && it.serviceType(SONOS_GROUP_RENDERING_CONTROL) != null }
    return DlnaDescriptor(
        location = location,
        id = id,
        name = name,
        avTransportType = avTransportType,
        avTransportUrl = avTransportUrl,
        renderingControlType = renderingType,
        renderingControlUrl = renderingUrl,
        groupRenderingControlType = groupRendering?.serviceType(SONOS_GROUP_RENDERING_CONTROL),
        groupRenderingControlUrl = groupRendering?.text("controlURL")?.let { resolveLocalControlUrl(locationUri, it) },
        isSonos = isSonos,
        isSamsung = isSamsung,
    )
}

internal class DlnaSession(
    private val scope: CoroutineScope,
    private val descriptorLocation: String,
) : CastSession {
    private val _state = MutableStateFlow(CastSessionState())
    override val state: StateFlow<CastSessionState> = _state.asStateFlow()

    @Volatile private lateinit var descriptor: DlnaDescriptor
    private var pollingJob: Job? = null
    private var handoffSeekJob: Job? = null
    private var mediaDurationMs = 0L
    private var lastPoll: TimeMark? = null

    @Volatile private var lastVolumePoll: TimeMark? = null

    @Volatile private var lastPlayingPositionMs: Long? = null

    @Volatile private var lastPlayingTrackUri: String? = null

    private val pollingLock = Any()
    private val seekLock = Any()
    private val volumeLock = Any()
    private val seekGeneration = AtomicLong(0L)

    private var restartPending = false

    @Volatile private var mediaUrl: String? = null

    /** Whether the Sonos speaker reported [mediaUrl] as its track, so that a different URI means something replaced it. */
    private var mediaObserved = false
    private var foreignTrackPolls = 0
    private var groupVolumeSnapshotTaken = false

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
        check(!closed)
        handoffSeekJob?.cancel()
        handoffSeekJob = null
        synchronized(pollingLock) { pollingJob.also { pollingJob = null } }?.cancelAndJoin()
        try {
            this@DlnaSession.mediaGeneration = mediaGeneration
            seekGeneration.incrementAndGet()
            restartPending = false
            pendingStartSeekMs = null
            val replacing = ::descriptor.isInitialized
            if (!replacing) descriptor = requestDlnaDescriptor(descriptorLocation)
            if (descriptor.isSonos) selectSonosCoordinator()
            if (replacing) {
                val _ = runCatching { stop() }
            }
            synchronized(seekLock) {
                this@DlnaSession.mediaUrl = media.url
                mediaObserved = false
                foreignTrackPolls = 0
            }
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
                    Logger.w("DlnaSession", "SetAVTransportURI rejected: ${error.message}")
                }
            }
            setUriFailure?.let { throw it }
            synchronized(seekLock) {
                if (closed) return@withContext
                mediaDurationMs = media.durationMs
                _state.value = _state.value.withAcceptedDlnaTrack(mediaDurationMs, mediaGeneration)
            }
            normalizeSonosPlayMode()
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
                        Logger.w("DlnaSession", "Seek before Play rejected: ${error.message}")
                        false
                    }
            if (autoplay) {
                val handoffSeekGeneration = seekGeneration.get()
                play()
                if (!seekedBeforePlay && !seekAfterPlaybackStarts(positionMs, mediaGeneration, handoffSeekGeneration)) {
                    startPositionMs = 0L
                }
            } else if (!seekedBeforePlay) {
                pendingStartSeekMs = positionMs
            }
            _state.value =
                CastSessionState(
                    connected = true,
                    isPlaying = autoplay,
                    isBuffering = autoplay,
                    positionMs = startPositionMs,
                    durationMs = media.durationMs,
                    volume = readVolume(logFailure = false) ?: _state.value.volume,
                    mediaGeneration = mediaGeneration,
                    movedTo = movedTo,
                )
            lastVolumePoll = TimeSource.Monotonic.markNow()
        } finally {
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
                        val failure = runCatching { pollState() }.exceptionOrNull()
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
    ): Boolean {
        val startedAt = TimeSource.Monotonic.markNow()
        var polls = 0
        while (
            polls++ < HANDOFF_SEEK_POLLS &&
            startedAt.elapsedNow().inWholeMilliseconds < HANDOFF_SEEK_TIMEOUT_MS &&
            !closed &&
            !stopRequested &&
            mediaGeneration == expectedMediaGeneration &&
            seekGeneration.get() == expectedSeekGeneration
        ) {
            val transportState =
                runCatching {
                    soap(
                        descriptor.avTransportUrl,
                        descriptor.avTransportType,
                        "GetTransportInfo",
                        "<InstanceID>0</InstanceID>",
                        logFailure = false,
                    ).text("CurrentTransportState")
                }.getOrNull()
            if (transportState == "PLAYING" || transportState == "PAUSED_PLAYBACK") break
            delay(HANDOFF_SEEK_POLL_MS.milliseconds)
        }
        return try {
            sendHandoffSeek(positionMs, expectedMediaGeneration, expectedSeekGeneration)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Playing from the start beats tearing down the session the user just started.
            PlaybackEventLog.warn(
                PlaybackEventKind.NETWORK,
                "[DlnaSession] Renderer rejected the handoff seek; playing from the start",
                details = mapOf("error" to (error.message ?: error.javaClass.simpleName)),
            )
            false
        }
    }

    private fun sendHandoffSeek(
        positionMs: Long,
        expectedMediaGeneration: Long,
        expectedSeekGeneration: Long,
    ): Boolean =
        synchronized(seekLock) {
            if (closed || stopRequested || mediaGeneration != expectedMediaGeneration || seekGeneration.get() != expectedSeekGeneration) {
                return false
            }
            soap(
                descriptor.avTransportUrl,
                descriptor.avTransportType,
                "Seek",
                "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>${formatDlnaTime(positionMs)}</Target>",
                logFailure = false,
            )
            seekGeneration.incrementAndGet()
            restartPending = false
            pendingStartSeekMs = null
            lastPlayingPositionMs = null
            lastPlayingTrackUri = null
            true
        }

    private fun scheduleDeferredHandoffSeek(
        positionMs: Long,
        expectedMediaGeneration: Long,
        expectedSeekGeneration: Long,
    ) {
        synchronized(seekLock) {
            if (closed || stopRequested || mediaGeneration != expectedMediaGeneration || seekGeneration.get() != expectedSeekGeneration) {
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
                    target?.takeIf { it > 0L }?.let { Triple(it, mediaGeneration, seekGeneration.get()) }
                }
            if (deferredSeek != null) {
                val (targetMs, generation, expectedSeekGeneration) = deferredSeek
                // Try immediately while Play is warm; if the renderer is still transitioning, finish off the manager lock.
                val applied =
                    try {
                        sendHandoffSeek(targetMs, generation, expectedSeekGeneration)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        false
                    }
                if (!applied) scheduleDeferredHandoffSeek(targetMs, generation, expectedSeekGeneration)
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
            synchronized(seekLock) {
                seekGeneration.incrementAndGet()
                restartPending = false
                pendingStartSeekMs = null
                handoffSeekJob?.cancel()
                handoffSeekJob = null
                lastPlayingPositionMs = null
                lastPlayingTrackUri = null
                transportCommand(
                    "Seek",
                    "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>${formatDlnaTime(positionMs)}</Target>",
                )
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
                // Readbacks run in order so that an older one cannot replace a newer volume.
                synchronized(volumeLock) {
                    val actualVolume = readVolume(logFailure = false) ?: requestedVolume / 100f
                    synchronized(seekLock) {
                        _state.value = _state.value.copy(volume = actualVolume)
                        lastVolumePoll = TimeSource.Monotonic.markNow()
                    }
                }
            }.onFailure {
                Logger.w("DlnaSession", "Volume control failed: ${it::class.simpleName}")
            }
            Unit
        }

    override suspend fun stop() =
        withContext(Dispatchers.IO) {
            stopRequested = true
            pendingStartSeekMs = null
            seekGeneration.incrementAndGet()
            handoffSeekJob?.cancel()
            handoffSeekJob = null
            transportCommand("Stop", "<InstanceID>0</InstanceID>")
            Unit
        }

    private fun pollState() {
        val pollIntervalMs = lastPoll?.elapsedNow()?.inWholeMilliseconds?.coerceAtLeast(POLL_INTERVAL_MS) ?: POLL_INTERVAL_MS
        lastPoll = TimeSource.Monotonic.markNow()
        val (pollGeneration, pollSeekGeneration) = synchronized(seekLock) { mediaGeneration to seekGeneration.get() }
        val volumePoll = lastVolumePoll
        // A slow receiver must not hold the lock, or a seek waits for these replies. The seek generation drops stale ones.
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
        val volumeDue = volumePoll?.elapsedNow()?.inWholeMilliseconds?.let { it >= VOLUME_POLL_INTERVAL_MS } != false
        val polledVolume = if (volumeDue) readVolume(logFailure = false) else null
        synchronized(seekLock) {
            if (closed || pollGeneration != mediaGeneration || pollSeekGeneration != seekGeneration.get()) return
            val current = _state.value
            val trackUri = position.text("TrackURI")
            if (descriptor.isSonos && isForeignSonosTrack(trackUri)) return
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
            // Keep unapplied handoff seek targets out of observed progress so completion checks only see renderer position.
            val observedPositionMs = reportedPositionMs ?: lastPlayingPositionMs ?: 0L
            val positionMs =
                when {
                    externalStartSeekMs != null && externalStartSeekMs > 0L -> externalStartSeekMs
                    transportState == "STOPPED" && !stopRequested && pendingStartSeekMs != null -> pendingStartSeekMs ?: current.positionMs
                    else -> reportedPositionMs ?: current.positionMs
                }
            val durationMs = dlnaTrackDurationMs(mediaDurationMs, current.durationMs, position.text("TrackDuration"), descriptor.isSamsung)
            val transportOk = transportStatus.equals("OK", ignoreCase = true)
            // setVolume may have finished during this poll and stored a newer volume.
            val volume = polledVolume?.takeIf { lastVolumePoll == volumePoll } ?: current.volume
            if (volumeDue) lastVolumePoll = TimeSource.Monotonic.markNow()
            // A speaker that leaves its group stops, while the rest of the group keeps playing under a new coordinator.
            if (descriptor.isSonos && transportState == "STOPPED" && current.isPlaying && !stopRequested &&
                lastPlayingPositionMs != null &&
                !castPlaybackEndedNearDuration(
                    wasPlaying = true,
                    isStopped = true,
                    positionMs = observedPositionMs,
                    durationMs = durationMs,
                    lastPlayingPositionMs = lastPlayingPositionMs ?: observedPositionMs,
                    pollIntervalMs = pollIntervalMs,
                ) && followSonosMedia()
            ) {
                return
            }
            val isPlaying = transportState == "PLAYING" || transportState == "TRANSITIONING"
            val isBuffering = transportState == "TRANSITIONING"
            if (closed || pollGeneration != mediaGeneration || pollSeekGeneration != seekGeneration.get()) return
            if (!trackUri.isNullOrEmpty() && lastPlayingTrackUri != null && trackUri != lastPlayingTrackUri) {
                restartPending = false
                lastPlayingPositionMs = null
                lastPlayingTrackUri = trackUri
            }
            val wasPlaying = current.isPlaying && lastPlayingPositionMs != null
            val restarted =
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
                val _ =
                    runCatching {
                        soap(
                            descriptor.avTransportUrl,
                            descriptor.avTransportType,
                            "Stop",
                            "<InstanceID>0</InstanceID>",
                            logFailure = false,
                        )
                    }.getOrThrow()
                restartPending = false
                lastPlayingPositionMs = null
                lastPlayingTrackUri = null
            } else if (transportState == "PLAYING" && externalStartSeekMs == null) {
                lastPlayingPositionMs = observedPositionMs
                lastPlayingTrackUri = trackUri
            }
            val endedWithoutDuration =
                durationMs <= 0L && wasPlaying && transportState == "STOPPED" &&
                    (lastPlayingPositionMs ?: 0L) > 0L && transportOk
            _state.value =
                CastSessionState(
                    connected = true,
                    isPlaying = isPlaying,
                    isBuffering = isBuffering,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    volume = volume,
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
        normalizeSonosPlayMode()
    }

    /** Commands sent to a Sonos speaker that joined or left a group fail, so retry once at the group that has the track. */
    private fun transportCommand(
        action: String,
        arguments: String,
    ) {
        try {
            soap(descriptor.avTransportUrl, descriptor.avTransportType, action, arguments, logFailure = false)
        } catch (error: IllegalStateException) {
            if (error is SonosUpnpDisabledException || !descriptor.isSonos || !followSonosMedia()) throw error
            soap(descriptor.avTransportUrl, descriptor.avTransportType, action, arguments, logFailure = false)
        }
    }

    /** Groups can change in the Sonos app at any time, and only the current coordinator accepts transport commands. */
    private fun selectSonosCoordinator() {
        val groups =
            try {
                requestSonosGroups(descriptor.location)
            } catch (error: SonosUpnpDisabledException) {
                throw error
            } catch (error: Exception) {
                Logger.w("DlnaSession", "Sonos topology unavailable: ${error.message}")
                return
            }
        val group = groups.firstOrNull { group -> group.members.any { it.id == descriptor.id } } ?: return
        if (group.coordinator.id == descriptor.id) return
        val receiver = group.toCastDevice(descriptor.location) ?: return
        runCatching { requestDlnaDescriptor(checkNotNull(receiver.endpoint)) }
            .onSuccess { moveTo(it, receiver) }
            .onFailure { Logger.w("DlnaSession", "Sonos coordinator unavailable: ${it.message}") }
    }

    /** Moves the session to another Sonos group that holds the loaded track. Returns false when no group does. */
    private fun followSonosMedia(): Boolean {
        val groups = runCatching { requestSonosGroups(descriptor.location) }.getOrNull() ?: return false
        return groups.any { group ->
            if (group.coordinator.id == descriptor.id) return@any false
            val receiver = group.toCastDevice(descriptor.location) ?: return@any false
            runCatching {
                val candidate = requestDlnaDescriptor(checkNotNull(receiver.endpoint))
                val position =
                    soap(
                        candidate.avTransportUrl,
                        candidate.avTransportType,
                        "GetPositionInfo",
                        "<InstanceID>0</InstanceID>",
                        logFailure = false,
                    )
                sonosPlaysMedia(position.text("TrackURI"), mediaUrl).also { if (it) moveTo(candidate, receiver) }
            }.getOrDefault(false)
        }
    }

    private fun moveTo(
        next: DlnaDescriptor,
        receiver: CastDevice,
    ) {
        descriptor = next
        movedTo = receiver
        foreignTrackPolls = 0
        groupVolumeSnapshotTaken = false
        lastVolumePoll = null
        PlaybackEventLog.info(PlaybackEventKind.NETWORK, "[DlnaSession] Sonos group coordinator changed")
    }

    /**
     * Whether the speaker reports a track other than the loaded one. Follows the track if it moved to another group and
     * closes the session if something else replaced it, because its end would otherwise advance the Metrolist queue.
     */
    private fun isForeignSonosTrack(trackUri: String?): Boolean {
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

    /** Returns false when the receiver has no group volume, so the caller can set the volume of the single renderer. */
    private fun setGroupVolume(percent: Int): Boolean {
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
        }.onFailure { Logger.w("DlnaSession", "Group volume control failed: ${it.message}") }.isSuccess
    }

    private fun normalizeSonosPlayMode() {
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
            }.getOrNull() ?: return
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
            }
    }

    private fun readVolume(logFailure: Boolean = true): Float? = readGroupVolume() ?: readRendererVolume(logFailure)

    private fun readGroupVolume(): Float? {
        val url = descriptor.groupRenderingControlUrl ?: return null
        val type = descriptor.groupRenderingControlType ?: return null
        return runCatching {
            soap(url, type, "GetGroupVolume", "<InstanceID>0</InstanceID>", logFailure = false)
                .text("CurrentVolume")
                ?.toFloatOrNull()
                ?.div(100f)
                ?.coerceIn(0f, 1f)
        }.getOrNull()
    }

    private fun readRendererVolume(logFailure: Boolean): Float? {
        val url = descriptor.renderingControlUrl ?: return null
        val type = descriptor.renderingControlType ?: return null
        return runCatching {
            soap(url, type, "GetVolume", "<InstanceID>0</InstanceID><Channel>Master</Channel>", logFailure = logFailure)
                .text("CurrentVolume")
                ?.toFloatOrNull()
                ?.div(100f)
                ?.coerceIn(0f, 1f)
        }.getOrNull()
    }

    private fun soap(
        url: String,
        serviceType: String,
        action: String,
        arguments: String,
        logFailure: Boolean = true,
    ): Document {
        val endpoint = validatedLocalHttpUri(url)
        val envelope =
            """<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body><u:$action xmlns:u="${xmlEscape(
                serviceType,
            )}">$arguments</u:$action></s:Body></s:Envelope>"""
        val response =
            try {
                localHttpRequest(
                    uri = endpoint,
                    method = "POST",
                    headers =
                        mapOf(
                            "Content-Type" to "text/xml; charset=utf-8",
                            "SOAPACTION" to "\"$serviceType#$action\"",
                        ),
                    body = envelope.toByteArray(Charsets.UTF_8),
                )
            } catch (error: Exception) {
                if (logFailure) {
                    PlaybackEventLog.error(PlaybackEventKind.NETWORK, "DlnaSession", "SOAP $action request failed", error)
                }
                throw error
            }
        if (response.status !in 200..299) {
            if (response.status == 403 && descriptor.isSonos) throw SonosUpnpDisabledException()
            val error = IllegalStateException("SOAP $action failed with HTTP ${response.status}${upnpErrorSummary(response.body)}")
            if (logFailure) {
                PlaybackEventLog.error(PlaybackEventKind.NETWORK, "DlnaSession", "SOAP $action request failed", error)
            }
            throw error
        }
        return try {
            parseXml(response.body)
        } catch (error: Exception) {
            if (logFailure) {
                PlaybackEventLog.error(PlaybackEventKind.NETWORK, "DlnaSession", "SOAP $action response could not be parsed", error)
            }
            throw error
        }
    }

    override fun close() = close(failure = null)

    private fun close(failure: CastError?) {
        val jobToCancel =
            synchronized(pollingLock) {
                if (closed) return
                closed = true
                pollingJob.also { pollingJob = null }
            }
        handoffSeekJob?.cancel()
        jobToCancel?.cancel()
        _state.value = CastSessionState(mediaGeneration = mediaGeneration, failure = failure)
    }
}

/** UPnP faults carry the reason (e.g. 701 "Transition not available") in the SOAP body, not the HTTP status. */
private fun upnpErrorSummary(body: ByteArray): String {
    val document = runCatching { parseXml(body) }.getOrNull() ?: return ""
    val code = document.text("errorCode")?.trim()?.takeIf(String::isNotEmpty) ?: return ""
    val description =
        document
            .text("errorDescription")
            ?.trim()
            ?.take(120)
            ?.takeIf(String::isNotEmpty)
    return " (UPnP $code${description?.let { " $it" }.orEmpty()})"
}

private fun validatedLocalHttpUri(value: String): URI {
    val uri = URI(value)
    require(uri.scheme.equals("http", true))
    require(uri.userInfo == null && uri.host != null)
    require(InetAddress.getAllByName(uri.host).all(::isLocalNetworkAddress))
    return uri
}

private fun resolveLocalControlUrl(
    base: URI,
    controlUrl: String,
): String {
    val control = validatedLocalHttpUri(base.resolve(controlUrl.trim()).toString())
    require(control.host.equals(base.host, ignoreCase = true)) { "DLNA control URL points to another host" }
    return control.toString()
}

/** The type goes into the raw SOAPACTION header, so anything other than a plain URN is treated as a missing service. */
private fun Element.serviceType(name: String): String? =
    text("serviceType")?.trim()?.takeIf { it.contains(":$name:") && UPNP_SERVICE_TYPE.matches(it) }

/**
 * Whether a description URL received from the network has a literal LAN address other than loopback. Host names are
 * refused because they can resolve to a different address on each request.
 */
internal fun isLanRendererLocation(location: String): Boolean {
    val uri = runCatching { URI(location) }.getOrNull() ?: return false
    val host = uri.host ?: return false
    if (!uri.scheme.equals("http", true) || !(host.startsWith('[') || IPV4_LITERAL.matches(host))) return false
    val address = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return false
    return isLocalNetworkAddress(address) && !address.isLoopbackAddress && !address.isAnyLocalAddress
}

/** Whether [location], which must have a literal address, points back at this device. */
internal fun isOwnLocation(location: String): Boolean = isOwnAddress(InetAddress.getByName(URI(location).host))

internal fun isOwnAddress(address: InetAddress): Boolean =
    runCatching { NetworkInterface.getByInetAddress(address) != null }.getOrDefault(false)

internal fun isLocalNetworkAddress(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress || address.isSiteLocalAddress) return true
    val bytes = address.address
    return address is Inet6Address && bytes.isNotEmpty() && (bytes[0].toInt() and 0xfe) == 0xfc
}

private data class LocalHttpResponse(
    val status: Int,
    val body: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as LocalHttpResponse

        if (status != other.status) return false
        if (!body.contentEquals(other.body)) return false

        return true
    }

    override fun hashCode(): Int {
        var result = status
        result = 31 * result + body.contentHashCode()
        return result
    }
}

private fun withDlnaSocket(request: (Socket) -> LocalHttpResponse): LocalHttpResponse =
    Socket().use { socket ->
        // A per-read timeout resets whenever the renderer sends another byte.
        val deadline =
            object : AsyncTimeout() {
                override fun timedOut() {
                    runCatching { socket.close() }
                }
            }
        deadline.timeout(HTTP_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        deadline.withTimeout { request(socket) }
    }

private fun localHttpRequest(
    uri: URI,
    method: String,
    headers: Map<String, String> = emptyMap(),
    body: ByteArray = ByteArray(0),
): LocalHttpResponse {
    val address =
        InetAddress
            .getAllByName(uri.host)
            .sortedBy { if (it is Inet4Address) 0 else 1 }
            .firstOrNull(::isLocalNetworkAddress)
            ?: error("Invalid local address for host=${uri.host}")
    val port = uri.port.takeIf { it >= 0 } ?: 80
    val target =
        buildString {
            append(uri.rawPath?.takeIf(String::isNotEmpty) ?: "/")
            uri.rawQuery?.let { append('?').append(it) }
        }
    // URI.host keeps the brackets around IPv6 literals.
    val bareHost = uri.host.removeSurrounding("[", "]")
    val host = if (bareHost.contains(':')) "[$bareHost]" else bareHost
    return withDlnaSocket { socket ->
        socket.connect(InetSocketAddress(address, port), HTTP_TIMEOUT_MS)
        socket.soTimeout = HTTP_TIMEOUT_MS
        val output = BufferedOutputStream(socket.getOutputStream())
        output.write(
            buildString {
                append("$method $target HTTP/1.1\r\n")
                append(if (port == 80) "Host: $host\r\n" else "Host: $host:$port\r\n")
                append("Connection: close\r\n")
                headers.forEach { (name, value) -> append("$name: $value\r\n") }
                if (body.isNotEmpty()) append("Content-Length: ${body.size}\r\n")
                append("\r\n")
            }.toByteArray(Charsets.US_ASCII),
        )
        output.write(body)
        output.flush()

        val input = BufferedInputStream(socket.getInputStream())
        var status: Int
        val responseHeaders = linkedMapOf<String, String>()
        var headerBytes = 0
        // Skip interim 1xx responses such as 100 Continue.
        do {
            val statusLine = readHttpLine(input) ?: error("Missing HTTP status")
            status = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: error("Invalid HTTP status")
            responseHeaders.clear()
            headerBytes += statusLine.length
            while (true) {
                val line = readHttpLine(input) ?: error("Incomplete HTTP headers")
                headerBytes += line.length
                require(headerBytes <= MAX_HTTP_HEADER_BYTES)
                if (line.isEmpty()) break
                val separator = line.indexOf(':')
                if (separator > 0) responseHeaders[line.substring(0, separator).trim().lowercase()] = line.substring(separator + 1).trim()
            }
        } while (status in 100..199)
        val responseBody =
            if (responseHeaders["transfer-encoding"]?.contains("chunked", true) == true) {
                readChunkedBody(input)
            } else {
                val length = responseHeaders["content-length"]?.toIntOrNull()
                if (length != null) {
                    require(length in 0..MAX_XML_BYTES)
                    input.readUpTo(length).also { require(it.size == length) }
                } else {
                    readUntilEof(input)
                }
            }
        LocalHttpResponse(status, responseBody)
    }
}

private fun readChunkedBody(input: BufferedInputStream): ByteArray {
    val output = ByteArrayOutputStream()
    while (true) {
        val size = readHttpLine(input)?.substringBefore(';')?.trim()?.toIntOrNull(16) ?: error("Invalid chunk")
        if (size == 0) {
            while (true) {
                if (readHttpLine(input).isNullOrEmpty()) break
            }
            return output.toByteArray()
        }
        require(size > 0 && output.size() + size <= MAX_XML_BYTES)
        val chunk = input.readUpTo(size)
        require(chunk.size == size)
        output.write(chunk)
        require(readHttpLine(input)?.isEmpty() == true)
    }
}

private fun readUntilEof(input: BufferedInputStream): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) return output.toByteArray()
        require(output.size() + count <= MAX_XML_BYTES)
        output.write(buffer, 0, count)
    }
}

private fun readHttpLine(input: BufferedInputStream): String? {
    val output = ByteArrayOutputStream()
    while (output.size() <= MAX_HTTP_LINE_BYTES) {
        val value = input.read()
        if (value < 0) return null
        if (value == '\n'.code) {
            val bytes = output.toByteArray()
            val length = if (bytes.lastOrNull() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
            return bytes.copyOf(length).toString(Charsets.US_ASCII)
        }
        output.write(value)
    }
    error("HTTP line too long")
}

internal expect fun disallowDlnaDoctype(
    factory: DocumentBuilderFactory,
    bytes: ByteArray,
)

private fun parseXml(bytes: ByteArray): Document {
    require(!bytes.toString(Charsets.UTF_8).contains("<!DOCTYPE", ignoreCase = true))
    val factory = DocumentBuilderFactory.newInstance()
    // XInclude is off by default; Android's factory throws on setXIncludeAware, even when disabling it.
    factory.isNamespaceAware = true
    factory.isExpandEntityReferences = false
    disallowDlnaDoctype(factory, bytes)
    return factory
        .newDocumentBuilder()
        .apply {
            setEntityResolver { _, _ -> throw SAXException("External entities are not allowed") }
        }.parse(ByteArrayInputStream(bytes))
}

private inline fun elementsNamed(
    localName: String,
    namespaced: (String, String) -> NodeList,
    plain: (String) -> NodeList,
): List<Element> {
    val nodes = namespaced("*", localName).takeIf { it.length > 0 } ?: plain(localName)
    return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
}

private fun Document.elements(localName: String): List<Element> = elementsNamed(localName, ::getElementsByTagNameNS, ::getElementsByTagName)

private fun Element.elements(localName: String): List<Element> = elementsNamed(localName, ::getElementsByTagNameNS, ::getElementsByTagName)

private fun Element.text(localName: String): String? = elements(localName).firstOrNull()?.textContent

private fun Document.text(localName: String): String? = elements(localName).firstOrNull()?.textContent

private val UPNP_SERVICE_TYPE = Regex("""urn:[A-Za-z0-9._:-]+""")
private val IPV4_LITERAL = Regex("""\d{1,3}(\.\d{1,3}){3}""")
private const val MAX_XML_BYTES = 1_048_576
private const val MAX_HTTP_HEADER_BYTES = 32_768
private const val MAX_HTTP_LINE_BYTES = 8_192
private const val HTTP_TIMEOUT_MS = 8_000
private const val POLL_INTERVAL_MS = 1_000L
private const val IDLE_POLL_INTERVAL_MS = 5_000L
private const val VOLUME_POLL_INTERVAL_MS = 15_000L
private const val MAX_CONSECUTIVE_POLL_ERRORS = 5
private const val MAX_FOREIGN_TRACK_POLLS = 2
private const val MAX_STARTUP_FOREIGN_TRACK_POLLS = 5
private const val HANDOFF_SEEK_POLLS = 20
private const val HANDOFF_SEEK_POLL_MS = 250L
private const val HANDOFF_SEEK_TIMEOUT_MS = 5_000L

/** Lists the groups of the household that the speaker at [location] belongs to. */
private fun requestSonosGroups(location: String): List<SonosGroup> {
    val control = validatedLocalHttpUri(validatedLocalHttpUri(location).resolve(SONOS_TOPOLOGY_CONTROL_PATH).toString())
    val response =
        localHttpRequest(
            uri = control,
            method = "POST",
            headers =
                mapOf(
                    "Content-Type" to "text/xml; charset=utf-8",
                    "SOAPACTION" to "\"$SONOS_TOPOLOGY_SERVICE#GetZoneGroupState\"",
                ),
            body = SONOS_TOPOLOGY_REQUEST.toByteArray(Charsets.UTF_8),
        )
    if (response.status == 403) throw SonosUpnpDisabledException()
    check(response.status in 200..299) { "Sonos topology request failed with HTTP ${response.status}" }
    val state = parseXml(response.body).text("ZoneGroupState") ?: error("Missing ZoneGroupState")
    return parseXml(state.toByteArray(Charsets.UTF_8)).elements("ZoneGroup").mapNotNull { group ->
        sonosGroup(
            group.getAttribute("Coordinator"),
            (group.elements("ZoneGroupMember") + group.elements("Satellite")).map { member -> member::getAttribute },
        )
    }
}

/**
 * Returns null when the topology that the speaker at [reportedBy] sent gives no usable address for the coordinator.
 * It may name its own host, otherwise only another device on the LAN.
 */
private fun SonosGroup.toCastDevice(reportedBy: String): CastDevice? =
    runCatching {
        val uri = validatedLocalHttpUri(coordinator.location)
        require(
            uri.host == validatedLocalHttpUri(reportedBy).host ||
                (isLanRendererLocation(coordinator.location) && !isOwnLocation(coordinator.location)),
        )
        CastDevice(
            id = "dlna:${coordinator.id}",
            name = name,
            protocol = CastProtocol.SONOS,
            host = uri.host,
            port = uri.port.takeIf { it >= 0 } ?: 80,
            endpoint = coordinator.location,
        )
    }.getOrNull()

/**
 * Lists each visible Sonos group once, at its coordinator. Every grouped, bonded or satellite speaker answers discovery,
 * but only the coordinator accepts transport commands; the others fail with UPnP error 800.
 *
 * A speaker only knows its own household, so every speaker is asked. Speakers that no answer covers stay listed as they
 * were discovered.
 */
internal suspend fun sonosGroupDevices(speakers: List<CastDevice>): List<CastDevice> =
    withContext(Dispatchers.IO) {
        val covered = mutableSetOf<String>()
        val devices = linkedMapOf<String, CastDevice>()
        // Ask at the same time, so that speakers which do not answer delay the list by one timeout at most.
        val answers =
            speakers
                .mapNotNull { speaker -> speaker.endpoint?.let { speaker to it } }
                .map { (speaker, endpoint) ->
                    async { Triple(speaker, endpoint, runCatching { requestSonosGroups(endpoint) }.getOrNull()) }
                }.awaitAll()
        for ((speaker, endpoint, groups) in answers) {
            if (groups == null || speaker.id in covered) continue
            for (group in groups) {
                group.members.mapTo(covered) { "dlna:${it.id}" }
                if (!group.coordinator.visible) continue
                val id = "dlna:${group.coordinator.id}"
                // A known coordinator can still be reached when its topology entry omits Location.
                val device = speakers.firstOrNull { it.id == id }?.copy(name = group.name) ?: group.toCastDevice(endpoint) ?: continue
                devices.putIfAbsent(id, device)
            }
        }
        devices.values + speakers.filter { it.id !in covered }
    }
