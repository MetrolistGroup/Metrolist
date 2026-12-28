package com.metrolist.shared.cast

import androidx.compose.runtime.snapshotFlow
import com.metrolist.shared.cast.sendspin.SendspinCredentialStore
import com.metrolist.shared.cast.sendspin.SendspinPairing
import com.metrolist.shared.cast.sendspin.SendspinPlayerSession
import com.metrolist.shared.cast.sendspin.SendspinSourceSession
import com.metrolist.shared.cast.sendspin.isSendspinPath
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import com.metrolist.shared.youtube.playback.StreamResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.BindException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

internal class CastOperationLock {
    private val mutex = Mutex()

    @Volatile
    var remoteStopRequested = false
        private set

    suspend fun <T> withLock(block: suspend CastOperationLock.() -> T): T = mutex.withLock { block() }

    suspend fun <T> withStopMarker(block: suspend () -> T): T =
        mutex.withLock {
            remoteStopRequested = true
            block()
        }

    fun markMediaActive() {
        remoteStopRequested = false
    }
}

class JvmCastManager(
    private val scope: CoroutineScope,
    private val discoveryFactory: () -> MdnsCastDiscovery,
    private val localAddresses: () -> List<InetAddress>,
    private val appVersion: String,
    private val settings: Settings = Settings.shared,
    private val streamPort: Int = 57643,
    private val streamRequestTimeoutMs: Long = 15_000L,
    private val streamResolver: () -> StreamResolver? = { GlobalYouTubeRepository.streamResolver },
) {
    private var mdnsDiscovery: MdnsCastDiscovery? = null
    private val devicesById = linkedMapOf<String, CastDevice>()
    private val devicesLock = Any()
    private val operationLock = CastOperationLock()
    private val _devices = MutableStateFlow<List<CastDevice>>(emptyList())
    val devices: StateFlow<List<CastDevice>> = _devices.asStateFlow()
    private val _state = MutableStateFlow(CastState())
    val state: StateFlow<CastState> = _state.asStateFlow()
    private val discovering = AtomicBoolean(false)
    private val discoveryGeneration = AtomicLong()
    private var discoveryJob: Job? = null
    private var sessionStateJob: Job? = null
    private var streamRequestJob: Job? = null
    private var session: CastSession? = null
    private var proxy: CastProxyServer? = null
    private var mediaGeneration = 0L

    private val enabledJob =
        scope.launch {
            snapshotFlow { settings.castEnabled }.collect { enabled ->
                if (!enabled) {
                    SendspinPairing.cancel()
                    stopDiscovery()
                    discoveryJob?.join()
                    operationLock.withLock {
                        disconnectLocked(stopRemote = true, finalState = _state.value.afterDisconnect())
                    }
                }
            }
        }

    fun startDiscovery() {
        if (!settings.castEnabled || !discovering.compareAndSet(false, true)) return
        val generation = discoveryGeneration.incrementAndGet()
        val previousDiscovery = discoveryJob
        discoveryJob =
            scope.launch(Dispatchers.IO) {
                previousDiscovery?.join()
                try {
                    if (!settings.castEnabled || !discovering.get()) return@launch
                    val discovery = mdnsDiscovery ?: discoveryFactory().also { mdnsDiscovery = it }
                    val sonosLocations = MutableStateFlow<Map<String, String>>(emptyMap())
                    discovery.start(
                        { device ->
                            if (device.protocol == CastProtocol.SONOS) {
                                val endpoint = device.endpoint ?: return@start
                                sonosLocations.update { current ->
                                    if (current.size >= MAX_DLNA_DEVICES && device.id !in current) return@update current
                                    current + (device.id to endpoint)
                                }
                            } else {
                                addDevice(device, generation)
                            }
                        },
                        { id ->
                            sonosLocations.update { it - id }
                            removeDevice(id, generation)
                        },
                    ) { error ->
                        PlaybackEventLog.error(
                            PlaybackEventKind.NETWORK,
                            "CastDiscovery",
                            "mDNS discovery failed: ${error.name}",
                            IllegalStateException("mDNS discovery failed: ${error.name}"),
                        )
                        if (discovering.get()) showError(error)
                    }
                    discoverRenderers(sonosLocations, generation)
                } finally {
                    withContext(NonCancellable + Dispatchers.IO) { mdnsDiscovery?.stop() }
                }
            }
    }

    fun stopDiscovery() {
        discovering.set(false)
        discoveryGeneration.incrementAndGet()
        discoveryJob?.cancel()
        synchronized(devicesLock) {
            devicesById.clear()
            publishDevices()
        }
    }

    fun showError(error: CastError) {
        if (settings.castEnabled) _state.value = _state.value.copy(error = error)
    }

    suspend fun cast(
        device: CastDevice,
        media: CastMedia,
        positionMs: Long,
        autoplay: Boolean,
        volume: Float,
        shouldCommit: () -> Boolean = { true },
    ): Boolean {
        var proxyOwnsMedia = false
        val cancelCount = SendspinPairing.cancelCount
        try {
            return operationLock.withLock {
                if (!settings.castEnabled || !shouldCommit()) return@withLock false
                disconnectLocked(stopRemote = true)
                markMediaActive()
                val nextMediaGeneration = ++mediaGeneration
                _state.value =
                    CastState(
                        status = CastConnectionStatus.CONNECTING,
                        device = device,
                        volume = volume.coerceIn(0f, 1f),
                        mediaGeneration = nextMediaGeneration,
                        queueEntry = media.queueEntry,
                        mediaVideoId = media.resource.musicVideoId ?: media.resource.videoId,
                    )
                if (!media.resource.isCastStream(device.protocol)) {
                    _state.value = CastState(error = CastError.UNSUPPORTED_STREAM, mediaGeneration = nextMediaGeneration)
                    return@withLock false
                }
                var stage = "resolve_receiver"
                try {
                    val (nextProxy, nextSession) =
                        withContext(Dispatchers.IO) {
                            val receiverAddress = resolveReceiverAddress(device.host)
                            stage = "select_route"
                            val localAddress = localAddressFor(receiverAddress)
                            stage = "start_proxy"
                            val nextProxy =
                                CastProxyServer(
                                    receiverAddress,
                                    localAddress,
                                    media,
                                    streamPort = streamPort,
                                    progressiveMp4 = device.protocol == CastProtocol.DLNA,
                                    refreshResource = { current ->
                                        runBlocking { refreshCastResource(current, device.protocol, streamResolver()) }
                                    },
                                ).also {
                                    proxy = it
                                    proxyOwnsMedia = true
                                }
                            stage = "create_session"
                            val nextSession: CastSession =
                                when (device.protocol) {
                                    CastProtocol.FCAST -> FcastSession(scope, receiverAddress, device.port, appVersion)
                                    CastProtocol.GOOGLE_CAST -> GoogleCastSession(scope, receiverAddress, device.port)
                                    CastProtocol.DLNA, CastProtocol.SONOS -> DlnaSession(scope, requireNotNull(device.endpoint))
                                    CastProtocol.SENDSPIN -> SendspinPlayerSession(scope, device, sendspinCredentials())
                                    CastProtocol.SENDSPIN_SERVER -> SendspinSourceSession(scope, device, sendspinCredentials(), appVersion)
                                }
                            session = nextSession
                            nextProxy to nextSession
                        }
                    // A disconnect that ran before the session existed could not cancel its pairing.
                    if (!settings.castEnabled || !shouldCommit() || SendspinPairing.cancelCount != cancelCount) {
                        disconnectLocked(stopRemote = false)
                        return@withLock false
                    }
                    stage = "load_session"
                    nextSession.load(
                        mediaUrl = nextProxy.mediaUrl(),
                        media = media,
                        positionMs = positionMs.coerceAtLeast(0L),
                        autoplay = autoplay,
                        volume = volume.coerceIn(0f, 1f),
                        mediaGeneration = nextMediaGeneration,
                    )
                    if (!settings.castEnabled || !shouldCommit()) {
                        disconnectLocked(stopRemote = true)
                        return@withLock false
                    }
                    _state.value =
                        _state.value.copy(
                            status = CastConnectionStatus.CONNECTED,
                            device = nextSession.state.value.movedTo ?: device,
                            isPlaying = autoplay,
                            isBuffering = nextSession.state.value.isBuffering,
                            positionMs = positionMs.coerceAtLeast(0L),
                            durationMs = media.durationMs,
                            volume = nextSession.state.value.volume,
                            hasEnded = false,
                            error = null,
                        )
                    observeSessionState(nextSession, device, nextMediaGeneration)
                    if (autoplay) watchStreamRequest(nextProxy, nextMediaGeneration)
                    true
                } catch (e: CancellationException) {
                    disconnectLocked(stopRemote = false)
                    throw e
                } catch (error: Exception) {
                    PlaybackEventLog.error(
                        PlaybackEventKind.NETWORK,
                        "Cast",
                        "Connection failed during $stage (${device.protocol})",
                        error,
                    )
                    Logger.w(
                        TAG,
                        "connection failed protocol=${device.protocol} stage=$stage type=${error::class.simpleName ?: "unknown"}",
                    )
                    disconnectLocked(
                        stopRemote = false,
                        finalState =
                            CastState(
                                error =
                                    (
                                        if (stage == "start_proxy" &&
                                            error is BindException
                                        ) {
                                            CastError.STREAM_PORT_UNAVAILABLE
                                        } else {
                                            error.castErrorOr(CastError.CONNECTION_FAILED)
                                        }
                                    ).takeIf { shouldCommit() },
                                mediaGeneration = nextMediaGeneration,
                            ),
                    )
                    false
                }
            }
        } finally {
            if (!proxyOwnsMedia) media.resource.discardCastTemporaryFile()
        }
    }

    suspend fun replaceMedia(
        media: CastMedia,
        positionMs: Long,
        autoplay: Boolean,
        volume: Float,
        shouldCommit: () -> Boolean = { true },
    ): Boolean {
        var proxyOwnsMedia = false
        try {
            return operationLock.withLock {
                val activeSession = session
                val device = _state.value.device
                val activeProxy = proxy
                if (!settings.castEnabled || !shouldCommit() || activeSession == null || device == null || activeProxy == null) {
                    return@withLock false
                }
                if (!media.resource.isCastStream(device.protocol)) {
                    showError(CastError.UNSUPPORTED_STREAM)
                    return@withLock false
                }
                var stagedUrl: String? = null
                var loadStarted = false
                val nextMediaGeneration = mediaGeneration + 1L
                try {
                    val replacementUrl =
                        activeProxy.stageMedia(media).also {
                            stagedUrl = it
                            proxyOwnsMedia = true
                        }
                    sessionStateJob?.cancelAndJoin()
                    sessionStateJob = null
                    if (!shouldCommit()) {
                        activeProxy.discardMedia(replacementUrl)
                        stagedUrl = null
                        observeSessionState(activeSession, device, mediaGeneration)
                        return@withLock false
                    }

                    suspend fun load() {
                        loadStarted = true
                        // Session observation is suspended until the replacement finishes.
                        _state.value = _state.value.copy(isBuffering = true)
                        activeSession.load(
                            mediaUrl = replacementUrl,
                            media = media,
                            positionMs = positionMs.coerceAtLeast(0L),
                            autoplay = autoplay,
                            volume = volume.coerceIn(0f, 1f),
                            mediaGeneration = nextMediaGeneration,
                        )
                    }
                    try {
                        load()
                        check(activeSession.state.value.connected) { "Cast receiver disconnected during media load" }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        // A receiver that is still connected often accepts the same track after a transient load failure.
                        if (!activeSession.state.value.connected || !shouldCommit()) throw error
                        Logger.w(TAG, "media replacement retry protocol=${device.protocol} type=${error::class.simpleName ?: "unknown"}")
                        delay(REPLACE_RETRY_DELAY_MS.milliseconds)
                        if (!settings.castEnabled) {
                            activeProxy.discardMedia(replacementUrl)
                            stagedUrl = null
                            disconnectLocked(
                                stopRemote = true,
                                finalState = _state.value.afterDisconnect(error = null, mediaGeneration = mediaGeneration),
                            )
                            return@withLock false
                        }
                        if (!activeSession.state.value.connected) throw error
                        if (!shouldCommit()) {
                            activeProxy.discardMedia(replacementUrl)
                            stagedUrl = null
                            resumeAbandonedReplacementLocked(
                                activeSession = activeSession,
                                device = device,
                                loadStarted = loadStarted,
                                nextMediaGeneration = nextMediaGeneration,
                                stopRemote = false,
                            )
                            return@withLock false
                        }
                        load()
                        check(activeSession.state.value.connected) { "Cast receiver disconnected during media load" }
                    }
                    if (!settings.castEnabled || !shouldCommit()) {
                        activeProxy.discardMedia(replacementUrl)
                        stagedUrl = null
                        if (!settings.castEnabled) {
                            disconnectLocked(
                                stopRemote = true,
                                finalState = _state.value.afterDisconnect(error = null, mediaGeneration = mediaGeneration),
                            )
                        } else {
                            resumeAbandonedReplacementLocked(
                                activeSession = activeSession,
                                device = device,
                                loadStarted = loadStarted,
                                nextMediaGeneration = nextMediaGeneration,
                                stopRemote = true,
                            )
                        }
                        return@withLock false
                    }
                    withContext(NonCancellable) {
                        markMediaActive()
                        mediaGeneration = nextMediaGeneration
                        activeProxy.commitMedia(replacementUrl)
                        stagedUrl = null
                        _state.value =
                            _state.value.copy(
                                status = CastConnectionStatus.CONNECTED,
                                device = activeSession.state.value.movedTo ?: device,
                                isPlaying = autoplay,
                                isBuffering = activeSession.state.value.isBuffering,
                                positionMs = positionMs.coerceAtLeast(0L),
                                durationMs = media.durationMs,
                                volume = activeSession.state.value.volume,
                                hasEnded = false,
                                error = null,
                                mediaGeneration = nextMediaGeneration,
                                queueEntry = media.queueEntry,
                                mediaVideoId = media.resource.musicVideoId ?: media.resource.videoId,
                            )
                        observeSessionState(activeSession, device, nextMediaGeneration)
                        if (autoplay) watchStreamRequest(activeProxy, nextMediaGeneration)
                    }
                    true
                } catch (e: CancellationException) {
                    stagedUrl?.let(activeProxy::discardMedia)
                    resumeAbandonedReplacementLocked(
                        activeSession = activeSession,
                        device = device,
                        loadStarted = loadStarted,
                        nextMediaGeneration = nextMediaGeneration,
                        stopRemote = false,
                    )
                    throw e
                } catch (error: Exception) {
                    PlaybackEventLog.error(
                        PlaybackEventKind.NETWORK,
                        "Cast",
                        "Media replacement failed (${device.protocol})",
                        error,
                    )
                    Logger.w(
                        TAG,
                        "media replacement failed protocol=${device.protocol} type=${error::class.simpleName ?: "unknown"}",
                    )
                    stagedUrl?.let(activeProxy::discardMedia)
                    val lastState = _state.value
                    disconnectLocked(
                        stopRemote = false,
                        finalState = lastState.afterDisconnect(error.castErrorOr(CastError.PLAYBACK_FAILED), mediaGeneration),
                    )
                    false
                }
            }
        } finally {
            if (!proxyOwnsMedia) media.resource.discardCastTemporaryFile()
        }
    }

    suspend fun play() =
        control {
            it.play()
            operationLock.markMediaActive()
            proxy?.let { activeProxy -> watchStreamRequest(activeProxy, mediaGeneration) }
        }

    suspend fun pause() =
        control {
            streamRequestJob?.cancel()
            it.pause()
        }

    suspend fun stop() {
        operationLock.withStopMarker {
            streamRequestJob?.cancel()
            controlLocked { it.stop() }
            _state.value = _state.value.copy(isPlaying = false, isBuffering = false, hasEnded = false)
        }
    }

    suspend fun seekTo(positionMs: Long) =
        control {
            val targetMs = positionMs.coerceAtLeast(0L)
            it.seekTo(targetMs)
            _state.value = _state.value.copy(positionMs = targetMs, seekGeneration = _state.value.seekGeneration + 1L)
        }

    suspend fun setVolume(volume: Float) = control { it.setVolume(volume.coerceIn(0f, 1f)) }

    suspend fun disconnect(stopRemote: Boolean = true) {
        // A cast that waits for a pairing code holds the lock until the user answers.
        SendspinPairing.cancel()
        operationLock.withLock { disconnectLocked(stopRemote) }
    }

    suspend fun release() {
        enabledJob.cancelAndJoin()
        stopDiscovery()
        discoveryJob?.join()
        disconnect()
        mdnsDiscovery?.close()
    }

    fun closeImmediately() {
        enabledJob.cancel()
        stopDiscovery()
        streamRequestJob?.cancel()
        streamRequestJob = null
        sessionStateJob?.cancel()
        sessionStateJob = null
        val oldSession = session
        val oldProxy = proxy
        session = null
        proxy = null
        thread(name = "cast-close", isDaemon = true) {
            val _ = runCatching { oldSession?.close() }
            val _ = runCatching { oldProxy?.close() }
        }
        mdnsDiscovery?.close()
        _state.value = CastState()
    }

    private fun sendspinCredentials() = SendspinCredentialStore(settings)

    private fun watchStreamRequest(
        activeProxy: CastProxyServer,
        generation: Long,
    ) {
        streamRequestJob?.cancel()
        streamRequestJob =
            scope.launch {
                delay(streamRequestTimeoutMs)
                val current = _state.value
                if (proxy === activeProxy && current.isConnected && current.mediaGeneration == generation &&
                    !activeProxy.hasMediaRequest
                ) {
                    showError(CastError.STREAM_UNREACHABLE)
                }
            }
    }

    private suspend fun resumeAbandonedReplacementLocked(
        activeSession: CastSession,
        device: CastDevice,
        loadStarted: Boolean,
        nextMediaGeneration: Long,
        stopRemote: Boolean,
    ) {
        withContext(NonCancellable) {
            if (stopRemote) {
                val _ = runCatching { activeSession.stop() }
            }
            if (session !== activeSession || !activeSession.state.value.connected) {
                disconnectLocked(
                    stopRemote = false,
                    finalState = _state.value.afterDisconnect(error = null, mediaGeneration = mediaGeneration),
                )
                return@withContext
            }
            val observedGeneration = if (loadStarted) nextMediaGeneration else mediaGeneration
            if (observedGeneration != mediaGeneration) {
                mediaGeneration = observedGeneration
                _state.value =
                    _state.value.copy(
                        isPlaying = false,
                        isBuffering = false,
                        hasEnded = false,
                        mediaGeneration = observedGeneration,
                        // The abandoned load may have changed what the receiver is playing.
                        queueEntry = null,
                        mediaVideoId = null,
                    )
            }
            observeSessionState(activeSession, device, observedGeneration)
        }
    }

    private fun observeSessionState(
        activeSession: CastSession,
        device: CastDevice,
        expectedMediaGeneration: Long,
    ) {
        sessionStateJob =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                activeSession.state.collect { playback ->
                    if (
                        session !== activeSession ||
                        _state.value.mediaGeneration != expectedMediaGeneration ||
                        playback.mediaGeneration != expectedMediaGeneration
                    ) {
                        return@collect
                    }
                    if (!playback.connected) {
                        val lastState = _state.value
                        scope.launch {
                            operationLock.withLock {
                                if (
                                    session !== activeSession ||
                                    _state.value.mediaGeneration != expectedMediaGeneration
                                ) {
                                    return@withLock
                                }
                                disconnectLocked(
                                    stopRemote = false,
                                    finalState = lastState.afterDisconnect(playback.failure ?: CastError.PLAYBACK_FAILED),
                                )
                            }
                        }
                        return@collect
                    }
                    _state.value =
                        _state.value.copy(
                            status = CastConnectionStatus.CONNECTED,
                            device = playback.movedTo ?: device,
                            isPlaying = playback.isPlaying,
                            isBuffering = playback.isBuffering,
                            positionMs = playback.positionMs,
                            durationMs = playback.durationMs,
                            volume = playback.volume,
                            hasEnded = acceptedCastPlaybackEnd(playback.hasEnded, operationLock.remoteStopRequested),
                            error = _state.value.error.takeUnless { it == CastError.STREAM_UNREACHABLE && proxy?.hasMediaRequest == true },
                            mediaGeneration = expectedMediaGeneration,
                        )
                }
            }
    }

    private suspend fun control(block: suspend (CastSession) -> Unit) {
        operationLock.withLock { controlLocked(block) }
    }

    private suspend fun controlLocked(block: suspend (CastSession) -> Unit) {
        if (!settings.castEnabled) return
        val activeSession = session ?: return
        try {
            block(activeSession)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            PlaybackEventLog.error(PlaybackEventKind.NETWORK, "Cast", "Receiver control request failed", error)
            val lastState = _state.value
            disconnectLocked(
                stopRemote = false,
                finalState = lastState.afterDisconnect(error.castErrorOr(CastError.PLAYBACK_FAILED)),
            )
        }
    }

    private suspend fun disconnectLocked(
        stopRemote: Boolean,
        finalState: CastState = CastState(error = _state.value.error, mediaGeneration = _state.value.mediaGeneration),
    ) {
        withContext(NonCancellable) {
            operationLock.markMediaActive()
            val oldSession = session
            val oldProxy = proxy
            session = null
            proxy = null
            streamRequestJob?.cancel()
            streamRequestJob = null
            sessionStateJob?.cancel()
            sessionStateJob = null
            completeCastDisconnect(
                finalState = finalState,
                closeResources = {
                    withContext(Dispatchers.IO) {
                        if (oldSession != null && stopRemote) {
                            val _ = runCatching { oldSession.stop() }
                        }
                        val _ = runCatching { oldSession?.close() }
                        val _ = runCatching { oldProxy?.close() }
                    }
                },
                publish = { _state.value = it },
            )
        }
    }

    private fun resolveReceiverAddress(host: String): InetAddress {
        val cleanHost = host.substringBefore('%')
        val addresses = InetAddress.getAllByName(cleanHost)
        return addresses
            .filter { !it.isAnyLocalAddress && !it.isMulticastAddress }
            .minByOrNull { if (it is Inet4Address) 0 else 1 }
            ?: error("Cast receiver address unavailable for host=$host")
    }

    private fun localAddressFor(receiverAddress: InetAddress): InetAddress {
        var routeProbeFailure: Throwable? = null
        val connectedAddress =
            runCatching {
                DatagramSocket().use { socket ->
                    socket.connect(receiverAddress, 9)
                    socket.localAddress.takeUnless { it.isAnyLocalAddress || it.isLoopbackAddress }
                }
            }.onFailure { routeProbeFailure = it }.getOrNull()
        if (connectedAddress != null) return connectedAddress

        val candidates = localAddresses()
        val sameFamily = candidates.filter { it.javaClass == receiverAddress.javaClass }
        val receiverBytes = receiverAddress.address
        val subnetMatch =
            sameFamily.firstOrNull { candidate ->
                val candBytes = candidate.address
                candBytes.size == receiverBytes.size &&
                    candBytes.size >= 2 &&
                    candBytes[0] == receiverBytes[0] &&
                    candBytes[1] == receiverBytes[1]
            }
        if (subnetMatch != null) return subnetMatch

        sameFamily.firstOrNull()?.let { return it }
        candidates.firstOrNull { isLocalNetworkAddress(it) && !it.isLoopbackAddress }?.let { return it }

        val failure = IllegalStateException("No route to Cast receiver ($receiverAddress)", routeProbeFailure)
        PlaybackEventLog.error(
            PlaybackEventKind.NETWORK,
            "CastDiscovery",
            "Could not determine the local route to the receiver",
            failure,
        )
        throw failure
    }

    private fun addDevice(
        device: CastDevice,
        generation: Long,
    ) {
        synchronized(devicesLock) {
            if (!settings.castEnabled || !discovering.get() || generation != discoveryGeneration.get()) return
            devicesById[device.id] = device
            publishDevices()
        }
    }

    private fun removeDevice(
        id: String,
        generation: Long,
    ) {
        synchronized(devicesLock) {
            if (generation != discoveryGeneration.get()) return
            devicesById.remove(id)
            publishDevices()
        }
    }

    private fun publishDevices() {
        _devices.value =
            devicesById.values.sortedWith(compareBy<CastDevice> { it.name.lowercase() }.thenBy { it.protocol.ordinal })
    }

    private suspend fun discoverRenderers(
        sonosLocations: StateFlow<Map<String, String>>,
        generation: Long,
    ) {
        val failedLocations = ConcurrentHashMap.newKeySet<String>()
        var lastSummary: Map<String, String>? = null
        ssdpScans().combine(sonosLocations) { scan, sonos -> scan to sonos }.collect { (scan, sonos) ->
            val ssdp = scan?.locations.orEmpty()
            val devices = discoverDlna(sonos.values, ssdp, failedLocations).take(MAX_DLNA_DEVICES)
            synchronized(devicesLock) {
                if (!settings.castEnabled || !discovering.get() || generation != discoveryGeneration.get()) return@collect
                if (sonos != sonosLocations.value) return@collect
                devicesById.replaceDlnaDevices(devices)
                publishDevices()
            }
            val summary =
                mapOf(
                    "ipv4Interfaces" to (scan?.interfaces?.toString() ?: "pending"),
                    "ssdpLocations" to ssdp.size.toString(),
                    "sonosMdns" to sonos.size.toString(),
                    "sonosTargets" to devices.count { it.protocol == CastProtocol.SONOS }.toString(),
                    "dlnaTargets" to devices.count { it.protocol == CastProtocol.DLNA }.toString(),
                )
            if (summary != lastSummary) {
                PlaybackEventLog.info(PlaybackEventKind.NETWORK, "[CastDiscovery] Renderer discovery", details = summary)
                lastSummary = summary
            }
        }
    }

    private data class SsdpScan(
        val interfaces: Int,
        val locations: List<String>,
    )

    private fun ssdpScans() =
        flow<SsdpScan?> {
            // Publish mDNS results even while the first SSDP search is still running.
            emit(null)
            var failureLogged = false
            while (discovering.get() && settings.castEnabled) {
                val addresses = runCatching { localAddresses().filterIsInstance<Inet4Address>().distinct() }
                val results =
                    coroutineScope {
                        addresses
                            .getOrDefault(emptyList())
                            .map { address ->
                                async(Dispatchers.IO) { runCatching { searchSsdp(address) } }
                            }.awaitAll()
                    }
                val failure = addresses.exceptionOrNull() ?: results.firstNotNullOfOrNull { it.exceptionOrNull() }
                if (failure != null && !failureLogged) {
                    PlaybackEventLog.error(PlaybackEventKind.NETWORK, "CastDiscovery", "SSDP discovery failed", failure)
                }
                failureLogged = failure != null
                emit(SsdpScan(results.size, results.flatMap { it.getOrDefault(emptyList()) }.distinct().take(MAX_DLNA_DEVICES)))
                delay(DISCOVERY_INTERVAL_MS.milliseconds)
            }
        }

    private suspend fun discoverDlna(
        sonosLocations: Collection<String>,
        ssdpLocations: List<String>,
        failedLocations: MutableSet<String>,
    ): List<CastDevice> {
        // Each source is capped separately. Failed descriptions must not cost the other source a slot.
        val locations = (sonosLocations.filterNot(::isOwnLocation) + ssdpLocations).distinct()
        val requests = Semaphore(MAX_DLNA_DEVICES)
        val discovered =
            coroutineScope {
                locations
                    .map { location ->
                        async(Dispatchers.IO) {
                            runCatching {
                                val descriptor = requests.withPermit { fetchDlnaDescriptor(location) }
                                check(descriptor.isSonos || location in ssdpLocations) { "Unexpected Sonos device description" }
                                val uri = URI(location)
                                CastDevice(
                                    id = "dlna:${descriptor.id}",
                                    name = descriptor.name,
                                    protocol = if (descriptor.isSonos) CastProtocol.SONOS else CastProtocol.DLNA,
                                    host = uri.host,
                                    port = uri.port.takeIf { it >= 0 } ?: 80,
                                    endpoint = location,
                                )
                            }.onFailure { error ->
                                if (error is CancellationException) throw error
                                if (failedLocations.add(location)) {
                                    PlaybackEventLog.error(
                                        PlaybackEventKind.NETWORK,
                                        "CastDiscovery",
                                        "DLNA device description failed",
                                        error,
                                    )
                                }
                            }.getOrNull()
                        }
                    }.awaitAll()
                    .filterNotNull()
                    .distinctBy { it.id }
            }
        val sonos = discovered.filter { it.protocol == CastProtocol.SONOS }
        return discovered - sonos.toSet() + sonosGroupDevices(sonos)
    }

    private fun searchSsdp(localAddress: Inet4Address): List<String> {
        val requests =
            SSDP_SEARCH_TARGETS.map { searchTarget ->
                (
                    "M-SEARCH * HTTP/1.1\r\n" +
                        "HOST: 239.255.255.250:1900\r\n" +
                        "MAN: \"ssdp:discover\"\r\n" +
                        "MX: 2\r\n" +
                        "ST: $searchTarget\r\n\r\n"
                ).toByteArray(Charsets.US_ASCII)
            }
        val target = InetSocketAddress("239.255.255.250", 1900)
        val locations = linkedSetOf<String>()
        MulticastSocket(null).use { socket ->
            socket.bind(InetSocketAddress(localAddress, 0))
            NetworkInterface.getByInetAddress(localAddress)?.let { socket.networkInterface = it }
            repeat(2) { requests.forEach { bytes -> socket.send(DatagramPacket(bytes, bytes.size, target)) } }
            val started = TimeSource.Monotonic.markNow()
            val buffer = ByteArray(65_507)
            while (locations.size < MAX_DLNA_DEVICES) {
                val remaining = SSDP_TIMEOUT_MS - started.elapsedNow().inWholeMilliseconds
                if (remaining <= 0) break
                socket.soTimeout = remaining.toInt()
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: java.net.SocketTimeoutException) {
                    break
                }
                if (!isLocalNetworkAddress(packet.address)) continue
                val location = parseSsdpLocation(packet.data.copyOf(packet.length).toString(Charsets.UTF_8)) ?: continue
                // Only a renderer running on this device may send requests back to it.
                if (isOwnLocation(location) && !isOwnAddress(packet.address)) continue
                locations.add(location)
            }
        }
        return locations.toList()
    }

    private companion object {
        const val TAG = "JvmCastManager"
        const val DISCOVERY_INTERVAL_MS = 15_000L
        const val SSDP_TIMEOUT_MS = 3_000
        const val MAX_DLNA_DEVICES = 32
        const val REPLACE_RETRY_DELAY_MS = 1_000L

        // Sonos players answer ZonePlayer searches reliably; generic renderers answer MediaRenderer.
        val SSDP_SEARCH_TARGETS =
            listOf(
                "urn:schemas-upnp-org:device:MediaRenderer:1",
                "urn:schemas-upnp-org:device:ZonePlayer:1",
            )
    }
}

internal fun MutableMap<String, CastDevice>.replaceDlnaDevices(discovered: List<CastDevice>) {
    entries.removeAll { it.value.protocol == CastProtocol.DLNA || it.value.protocol == CastProtocol.SONOS }
    discovered.forEach { put(it.id, it) }
}

internal suspend fun completeCastDisconnect(
    finalState: CastState,
    closeResources: suspend () -> Unit,
    publish: (CastState) -> Unit,
) {
    closeResources()
    publish(finalState)
}

internal fun CastState.afterDisconnect(
    error: CastError? = this.error,
    mediaGeneration: Long = this.mediaGeneration,
): CastState =
    copy(
        status = CastConnectionStatus.DISCONNECTED,
        device = null,
        // The app resumes a playing track locally, which must not answer someone else starting music on the speaker.
        isPlaying = isPlaying && error != CastError.RECEIVER_TAKEN_OVER,
        isBuffering = false,
        error = error,
        mediaGeneration = mediaGeneration,
    )

fun systemCastNetworkAddresses(): List<InetAddress> =
    runCatching {
        NetworkInterface
            .getNetworkInterfaces()
            ?.toList()
            .orEmpty()
            .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            .flatMap { it.inetAddresses.toList() }
            .filter { isLocalNetworkAddress(it) && !it.isLoopbackAddress }
    }.getOrDefault(emptyList())

fun mdnsCastDeviceId(
    protocol: CastProtocol,
    serviceName: String,
): String = "${protocol.name.lowercase()}:$serviceName"

/** The TXT keys that hold the friendly name and the location, which is a path for Sendspin and a URL for Sonos. */
fun CastProtocol.mdnsNameKey(): String = if (isSendspin) "name" else "fn"

fun CastProtocol.mdnsLocationKey(): String = if (isSendspin) "path" else "location"

fun mdnsCastDevice(
    protocol: CastProtocol,
    serviceName: String,
    addresses: List<InetAddress>,
    port: Int,
    friendlyName: String?,
    location: String?,
): CastDevice? {
    val id = mdnsCastDeviceId(protocol, serviceName)
    if (protocol.isSendspin && location?.let(::isSendspinPath) != true) return null
    val ipv4 = addresses.filterIsInstance<Inet4Address>()
    if (protocol != CastProtocol.SONOS) {
        val host = (ipv4.firstOrNull() ?: addresses.firstOrNull())?.hostAddress ?: return null
        return CastDevice(
            id,
            friendlyName?.takeIf(String::isNotBlank) ?: serviceName,
            protocol,
            host,
            port,
            location.takeIf { protocol.isSendspin },
        )
    }

    // Sonos can advertise a different port for its control API and its UPnP description.
    val hosts =
        ipv4.filter { it.isSiteLocalAddress || it.isLinkLocalAddress }.sortedBy { it.isLinkLocalAddress }.mapNotNull { it.hostAddress }
    val host = hosts.firstOrNull() ?: return null
    val endpoint = location?.trim()?.takeIf(String::isNotEmpty) ?: "http://$host:1400/xml/device_description.xml"
    val uri = runCatching { URI(endpoint) }.getOrNull() ?: return null
    if (!uri.scheme.equals("http", true) || uri.userInfo != null || uri.host !in hosts) return null
    val httpPort = if (uri.port == -1) 80 else uri.port
    if (httpPort !in 1..65535) return null
    return CastDevice(id, serviceName, protocol, uri.host, httpPort, endpoint)
}

internal fun parseSsdpLocation(response: String): String? {
    if (response
            .lineSequence()
            .firstOrNull()
            ?.split(' ')
            ?.getOrNull(1) != "200"
    ) {
        return null
    }
    return response
        .lineSequence()
        .mapNotNull { line ->
            val separator = line.indexOf(':')
            if (separator <= 0 || !line.substring(0, separator).trim().equals("location", true)) return@mapNotNull null
            line.substring(separator + 1).trim().takeIf(String::isNotEmpty)
        }.firstOrNull()
        ?.takeIf(::isLanRendererLocation)
}
