package com.metrolist.shared.cast

import com.metrolist.shared.BuildConfig
import com.metrolist.shared.cast.sendspin.SendspinCredentialStore
import com.metrolist.shared.cast.sendspin.SendspinPairing
import com.metrolist.shared.cast.sendspin.SendspinPlayerSession
import com.metrolist.shared.cast.sendspin.SendspinSession
import com.metrolist.shared.cast.sendspin.SendspinSourceSession
import com.metrolist.shared.cast.sendspin.isSendspinPath
import com.metrolist.shared.playback.remote.PlaybackReceiver
import com.metrolist.shared.playback.remote.PlaybackStatus
import com.metrolist.shared.playback.remote.RemotePlayback
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import platform.UIKit.UIApplication
import platform.UIKit.UIBackgroundTaskIdentifier
import platform.UIKit.UIBackgroundTaskInvalid
import kotlin.time.TimeSource

private const val MAX_DISCOVERED_CAST_DEVICES = 128
private const val MAX_MANUAL_CAST_DEVICES = 32
private const val MAX_SONOS_GROUPS = 32

internal class IosCastManager(
    private val scope: CoroutineScope,
) : RemotePlayback {
    override suspend fun status(): PlaybackStatus = state.value.playbackStatus()

    private val mutableState = MutableStateFlow(CastState())
    val state = mutableState.asStateFlow()
    private val mutableDevices = MutableStateFlow<List<CastDevice>>(emptyList())
    val devices = mutableDevices.asStateFlow()
    private val operations = Mutex()
    private var discovery: IosCastHandle? = null
    private var discoveryGeneration = 0L
    private val discovered = mutableMapOf<String, List<CastDevice>>()
    private val lastSeen = mutableMapOf<String, TimeSource.Monotonic.ValueTimeMark>()
    private val serviceRevisions = mutableMapOf<String, Any>()

    // Keep retired requests counted until they finish, including across discovery restarts.
    private val resolving = mutableSetOf<Any>()
    private val manualDevices = mutableMapOf<String, List<CastDevice>>()
    private val manualResolutions = mutableSetOf<String>()
    private var expiryJob: Job? = null
    private var session: CastSession? = null
    private var activeDeviceId: String? = null
    private var proxy: IosCastProxy? = null
    private var observation: Job? = null
    private var streamCheck: Job? = null
    private var media: CastMedia? = null
    private var mediaReservation = 0L
    private var generation = 0L
    private var reservation = 0L
    private var reservedDevice: CastDevice? = null
    private var stopRequested = false
    private var backgroundTask: UIBackgroundTaskIdentifier = UIBackgroundTaskInvalid
    private var backgroundCleanup: Job? = null

    fun enterBackground() {
        stopDiscovery()
        if (state.value.status == CastConnectionStatus.DISCONNECTED || backgroundTask != UIBackgroundTaskInvalid) return
        backgroundTask =
            UIApplication.sharedApplication.beginBackgroundTaskWithName("MetrolistCastStreaming") {
                expireBackgroundTask()
            }
        if (backgroundTask == UIBackgroundTaskInvalid) {
            expireBackgroundTask()
            return
        }
        backgroundCleanup =
            scope.launch {
                while (backgroundTask != UIBackgroundTaskInvalid) {
                    if (UIApplication.sharedApplication.backgroundTimeRemaining <= 5.0) {
                        stopRequested = true
                        val active = session
                        val stopping = scope.launch(Dispatchers.IO) { runCatching { active?.stop() } }
                        try {
                            withTimeoutOrNull(2_000L) { stopping.join() }
                        } finally {
                            stopping.cancel()
                        }
                        if (backgroundTask != UIBackgroundTaskInvalid) expireBackgroundTask()
                        return@launch
                    }
                    delay(1_000L)
                }
            }
    }

    private fun expireBackgroundTask() {
        reservation++
        reservedDevice = null
        generation++
        stopRequested = true
        val previous = state.value
        try {
            closeResources()
        } finally {
            mutableState.value =
                previous.copy(
                    status = CastConnectionStatus.DISCONNECTED,
                    device = null,
                    isPlaying = false,
                    isBuffering = false,
                    hasEnded = false,
                    error = CastError.BACKGROUND_EXPIRED,
                )
            enterForeground()
        }
    }

    fun enterForeground() {
        backgroundCleanup?.cancel()
        backgroundCleanup = null
        val task = backgroundTask
        backgroundTask = UIBackgroundTaskInvalid
        if (task != UIBackgroundTaskInvalid) UIApplication.sharedApplication.endBackgroundTask(task)
    }

    init {
        scope.launch {
            try {
                awaitCancellation()
            } finally {
                closeImmediately()
            }
        }
    }

    fun startDiscovery() {
        if (discovery != null || !Settings.shared.castEnabled) return
        publishDevices()
        val token = ++discoveryGeneration
        discovery =
            IosCastNetwork.provider?.discover({ id, name, host, port, type ->
                scope.launch {
                    if (token != discoveryGeneration || !isIosCastAddress(host) || port !in 1..65535) return@launch
                    if (id !in lastSeen && lastSeen.size >= 128) return@launch
                    lastSeen[id] = TimeSource.Monotonic.markNow()
                    val revision = serviceRevisions.getOrPut(id) { Any() }
                    if (type.startsWith("_googlecast") || type.startsWith("_fcast")) {
                        storeDevices(
                            discovered,
                            id,
                            listOf(
                                CastDevice(
                                    id,
                                    name,
                                    if (type.startsWith("_fcast")) CastProtocol.FCAST else CastProtocol.GOOGLE_CAST,
                                    host,
                                    port,
                                ),
                            ),
                            MAX_DISCOVERED_CAST_DEVICES,
                        )
                        publishDevices()
                    } else if (type.startsWith("_sendspin")) {
                        // The Swift side appends the advertised path to the service type.
                        val path = type.substringAfter(' ')
                        if (!isSendspinPath(path)) return@launch
                        val protocol = if (type.startsWith("_sendspin-server")) CastProtocol.SENDSPIN_SERVER else CastProtocol.SENDSPIN
                        storeDevices(
                            discovered,
                            id,
                            listOf(CastDevice(id, name, protocol, host, port, path)),
                            MAX_DISCOVERED_CAST_DEVICES,
                        )
                        publishDevices()
                    } else if (resolving.size < 32 && resolving.add(revision)) {
                        try {
                            val endpoint = validatedIosCastUrl(type)
                            require(endpoint.host == host)
                            val devices = withContext(Dispatchers.IO) { describeDevices(endpoint.toString()) }
                            if (token == discoveryGeneration && serviceRevisions[id] === revision) {
                                storeDevices(discovered, id, devices, MAX_DISCOVERED_CAST_DEVICES)
                                publishDevices()
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            Logger.w("IosCastDiscovery", "Renderer description unavailable (${error::class.simpleName})")
                        } finally {
                            resolving.remove(revision)
                        }
                    }
                }
            }, { id ->
                scope.launch {
                    if (token == discoveryGeneration) {
                        discovered.remove(id)
                        lastSeen.remove(id)
                        serviceRevisions.remove(id)
                        publishDevices()
                    }
                }
            }, {
                scope.launch { if (token == discoveryGeneration) showError(CastError.DISCOVERY_FAILED) }
            })
        if (discovery == null) showError(CastError.DISCOVERY_FAILED)
        expiryJob =
            scope.launch {
                while (true) {
                    delay(15_000L)
                    val expired = lastSeen.filter { (id, seen) -> id.startsWith("ssdp:") && seen.elapsedNow().inWholeSeconds > 45 }.keys
                    expired.forEach {
                        discovered.remove(it)
                        lastSeen.remove(it)
                        serviceRevisions.remove(it)
                    }
                    publishDevices()
                }
            }
    }

    fun stopDiscovery() {
        discoveryGeneration++
        discovery?.close()
        discovery = null
        expiryJob?.cancel()
        expiryJob = null
        discovered.clear()
        mutableDevices.value = emptyList()
        lastSeen.clear()
        serviceRevisions.clear()
    }

    private fun publishDevices() {
        mutableDevices.value =
            (discovered.values.asSequence() + manualDevices.values.asSequence())
                .flatten()
                .distinctBy(CastDevice::id)
                .sortedBy { it.name.lowercase() }
                .toList()
    }

    private fun storeDevices(
        target: MutableMap<String, List<CastDevice>>,
        id: String,
        devices: List<CastDevice>,
        limit: Int,
    ) {
        val available = limit - target.entries.sumOf { if (it.key == id) 0 else it.value.size }
        val retained = devices.take(available.coerceAtLeast(0))
        if (retained.isEmpty()) target.remove(id) else target[id] = retained
    }

    fun addManualDevice(endpoint: String) {
        scope.launch {
            if (!Settings.shared.castEnabled) return@launch
            val address = endpoint.trim()
            val id = "manual:$address"
            if (id in manualResolutions) return@launch
            if (id !in manualDevices && manualDevices.size + manualResolutions.size >= 32) {
                showError(CastError.DISCOVERY_FAILED)
                return@launch
            }
            manualResolutions.add(id)
            try {
                val devices = withContext(Dispatchers.IO) { describeDevices(address) }
                storeDevices(manualDevices, id, devices, MAX_MANUAL_CAST_DEVICES)
                mutableState.value =
                    state.value.copy(error = if (manualDevices[id].isNullOrEmpty()) CastError.DISCOVERY_FAILED else null)
                publishDevices()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                showError(CastError.CONNECTION_FAILED)
            } finally {
                manualResolutions.remove(id)
            }
        }
    }

    fun showError(error: CastError) {
        mutableState.value = state.value.copy(error = error)
    }

    fun reserve(device: CastDevice): Long {
        reservedDevice = device
        reservation++
        mutableState.value = state.value.copy(status = CastConnectionStatus.CONNECTING, device = device, error = null, hasEnded = false)
        return reservation
    }

    fun ownsResource(resource: PlaybackResource): Boolean = media?.resource?.url == resource.url

    suspend fun load(
        device: CastDevice,
        next: CastMedia,
        positionMs: Long,
        autoplay: Boolean,
        expectedReservation: Long,
    ): Boolean =
        operations.withLock {
            val nextGeneration = ++generation
            val replacing = activeDeviceId == device.id && session?.state?.value?.connected == true && proxy != null
            var active: CastSession? = null
            var activeProxy: IosCastProxy? = null
            var proxyOwnsMedia = false
            try {
                if (reservation != expectedReservation) return@withLock false
                require(Settings.shared.castEnabled && isIosCastAddress(device.host))
                if (!replacing) {
                    // Closing a control socket does not stop audio already buffered by the old receiver.
                    withContext(NonCancellable) { runCatching { session?.stop() } }
                    closeResources()
                    if (reservation != expectedReservation) throw CancellationException("Superseded receiver connection")
                    lateinit var nextProxy: IosCastProxy
                    nextProxy =
                        IosCastProxy(scope, device.host, device.protocol) {
                            scope.launch { failProxy(nextProxy) }
                        }
                    proxy = nextProxy
                    mediaReservation = expectedReservation
                    try {
                        nextProxy.start()
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        showError(CastError.STREAM_PORT_UNAVAILABLE)
                        throw error
                    }
                    session =
                        when (device.protocol) {
                            CastProtocol.FCAST -> {
                                FcastSession(scope, device.host, device.port, BuildConfig.APP_VERSION)
                            }

                            CastProtocol.GOOGLE_CAST -> {
                                GoogleCastSession(scope, device.host, device.port)
                            }

                            CastProtocol.DLNA, CastProtocol.SONOS -> {
                                IosDlnaSession(scope, requireNotNull(device.endpoint), nextProxy::allowReceivers)
                            }

                            CastProtocol.SENDSPIN -> {
                                nextProxy.allowThisDevice()
                                SendspinPlayerSession(scope, device, SendspinCredentialStore(Settings.shared))
                            }

                            CastProtocol.SENDSPIN_SERVER -> {
                                nextProxy.allowThisDevice()
                                SendspinSourceSession(
                                    scope,
                                    device,
                                    SendspinCredentialStore(Settings.shared),
                                    BuildConfig.APP_VERSION,
                                )
                            }
                        }
                }
                // A disconnect that ran before the session existed could not cancel its pairing.
                if (reservation != expectedReservation) throw CancellationException("Superseded receiver connection")
                activeDeviceId = device.id
                val loadingSession = checkNotNull(session).also { active = it }
                val loadingProxy = checkNotNull(proxy).also { activeProxy = it }
                observation?.cancel()
                observation = null
                streamCheck?.cancel()
                streamCheck = null
                stopRequested = false
                val previousMedia = media
                // The proxy drops the old track's connections at once, which must not count as a playback error.
                (loadingSession as? SendspinSession)?.stopReading()
                val receiverMedia = loadingProxy.replace(next)
                // replace() rotates the token immediately, so this resource belongs to the proxy even if LOAD is cancelled.
                media = next
                mediaReservation = expectedReservation
                proxyOwnsMedia = true
                previousMedia?.resource?.takeUnless { it.url == next.resource.url }?.discardIosCastFile()
                loadingSession.load(receiverMedia, positionMs.coerceAtLeast(0L), autoplay, state.value.volume, nextGeneration)
                if (reservation != expectedReservation) throw CancellationException("Superseded cast load")
                val receiver = loadingSession.state.value
                check(receiver.connected) { "Receiver closed during media handoff" }
                receiver.movedTo?.let { activeDeviceId = it.id }
                mutableState.value =
                    CastState(
                        status = CastConnectionStatus.CONNECTED,
                        device = receiver.movedTo ?: device,
                        isPlaying = receiver.isPlaying,
                        isBuffering = receiver.isBuffering,
                        positionMs = receiver.positionMs,
                        durationMs = receiver.durationMs,
                        mediaGeneration = nextGeneration,
                        queueEntry = next.queueEntry,
                        mediaVideoId = next.resource.videoId,
                        volume = receiver.volume,
                    )
                observeSession(loadingSession, nextGeneration, expectedReservation)
                true
            } catch (error: CancellationException) {
                withContext(NonCancellable) {
                    val abandoned = active
                    if (replacing && abandoned != null && session === abandoned && proxy === activeProxy &&
                        abandoned.state.value.connected && reservation != expectedReservation &&
                        reservedDevice?.id == device.id && !stopRequested && Settings.shared.castEnabled
                    ) {
                        resumeAbandonedReplacementLocked(abandoned, nextGeneration)
                    } else {
                        disconnectLocked(stopRemote = true, expectedReservation = expectedReservation)
                    }
                }
                throw error
            } catch (error: Exception) {
                val abandoned = active
                if (replacing && abandoned != null && session === abandoned && proxy === activeProxy &&
                    abandoned.state.value.connected && reservation != expectedReservation &&
                    reservedDevice?.id == device.id && !stopRequested && Settings.shared.castEnabled
                ) {
                    resumeAbandonedReplacementLocked(abandoned, nextGeneration)
                } else {
                    val failure = state.value.error ?: error.castErrorOr(CastError.CONNECTION_FAILED)
                    disconnectLocked(stopRemote = true, expectedReservation = expectedReservation)
                    if (reservation == expectedReservation) failure?.let(::showError)
                    Logger.w("IosCast", "Receiver load failed (${error::class.simpleName})")
                }
                false
            } finally {
                if (!proxyOwnsMedia && !ownsResource(next.resource)) next.resource.discardIosCastFile()
            }
        }

    private fun resumeAbandonedReplacementLocked(
        active: CastSession,
        attemptedGeneration: Long,
    ) {
        val receiver = active.state.value
        val receiverMedia = media.takeIf { receiver.mediaGeneration == attemptedGeneration }
        mutableState.value =
            state.value.copy(
                status = CastConnectionStatus.CONNECTING,
                device = reservedDevice,
                isPlaying = false,
                isBuffering = false,
                hasEnded = false,
                positionMs = receiver.positionMs,
                durationMs = receiver.durationMs,
                volume = receiver.volume,
                mediaGeneration = receiver.mediaGeneration,
                queueEntry = receiverMedia?.queueEntry ?: state.value.queueEntry,
                mediaVideoId = receiverMedia?.resource?.videoId ?: state.value.mediaVideoId,
            )
        observeSession(active, receiver.mediaGeneration, mediaReservation)
    }

    private fun observeSession(
        active: CastSession,
        expectedGeneration: Long,
        expectedReservation: Long,
    ) {
        observation =
            scope.launch {
                active.state.collect { receiver ->
                    if (session !== active || state.value.mediaGeneration != expectedGeneration ||
                        receiver.mediaGeneration != expectedGeneration
                    ) {
                        return@collect
                    }
                    if (!receiver.connected) {
                        fail(receiver.failure ?: CastError.PLAYBACK_FAILED, expectedReservation)
                    } else {
                        // A pending reservation may already show another receiver.
                        val movedTo = receiver.movedTo?.takeIf { reservation == expectedReservation }
                        if (movedTo != null) activeDeviceId = movedTo.id
                        mutableState.value =
                            state.value.copy(
                                device = movedTo ?: state.value.device,
                                isPlaying = receiver.isPlaying,
                                isBuffering = receiver.isBuffering,
                                positionMs = receiver.positionMs,
                                durationMs = receiver.durationMs,
                                volume = receiver.volume,
                                hasEnded = acceptedCastPlaybackEnd(receiver.hasEnded, stopRequested),
                                error =
                                    state.value.error.takeUnless {
                                        it == CastError.STREAM_UNREACHABLE && proxy?.hasMediaRequest?.value == true
                                    },
                            )
                        if (receiver.isPlaying) {
                            checkStream(active, expectedGeneration, expectedReservation)
                        } else {
                            streamCheck?.cancel()
                            streamCheck = null
                        }
                    }
                }
            }
    }

    private fun checkStream(
        active: CastSession,
        expectedGeneration: Long,
        expectedReservation: Long,
    ) {
        if (streamCheck != null || proxy?.hasMediaRequest?.value != false) return
        streamCheck =
            scope.launch {
                delay(15_000L)
                if (session === active && generation == expectedGeneration && reservation == expectedReservation &&
                    state.value.mediaGeneration == expectedGeneration && proxy?.hasMediaRequest?.value == false && state.value.isPlaying
                ) {
                    showError(CastError.STREAM_UNREACHABLE)
                }
            }
    }

    private suspend fun failProxy(failed: IosCastProxy) =
        operations.withLock {
            if (proxy !== failed) return@withLock
            val failedReservation = mediaReservation
            disconnectLocked(stopRemote = true, expectedReservation = failedReservation)
            if (reservation == failedReservation) showError(CastError.STREAM_UNREACHABLE)
        }

    override suspend fun setPlaying(playing: Boolean) =
        control {
            if (playing) stopRequested = false
            it.setPlaying(playing)
        }

    suspend fun stop() =
        control {
            stopRequested = true
            it.stop()
        }

    override suspend fun seekTo(positionMs: Long) =
        control {
            val position = positionMs.coerceAtLeast(0L)
            it.seekTo(position)
            mutableState.value =
                state.value.copy(positionMs = position, hasEnded = false, seekGeneration = state.value.seekGeneration + 1)
        }

    override suspend fun setVolume(volume: Float) = control { it.setVolume(volume.coerceIn(0f, 1f)) }

    private suspend fun control(block: suspend (PlaybackReceiver) -> Unit) =
        operations.withLock {
            val active = session ?: return@withLock
            val expectedReservation = mediaReservation
            try {
                block(active)
            } catch (
                error: CancellationException,
            ) {
                throw error
            } catch (error: Exception) {
                disconnectLocked(stopRemote = true, expectedReservation = expectedReservation)
                if (reservation == expectedReservation) error.castErrorOr(CastError.PLAYBACK_FAILED)?.let(::showError)
            }
        }

    private suspend fun fail(
        error: CastError,
        expectedReservation: Long,
        stopRemote: Boolean = false,
    ) = operations.withLock {
        if (reservation != expectedReservation) return@withLock
        disconnectLocked(stopRemote = stopRemote, expectedReservation = expectedReservation)
        if (reservation == expectedReservation) showError(error)
    }

    class DisconnectTarget internal constructor(
        internal val reservation: Long,
        internal val session: CastSession?,
        internal val mediaReservation: Long,
    )

    fun captureDisconnectTarget(): DisconnectTarget = DisconnectTarget(reservation, session, mediaReservation)

    suspend fun disconnect(
        stopRemote: Boolean = true,
        expectedTarget: DisconnectTarget = captureDisconnectTarget(),
    ) {
        val disconnectReservation =
            if (reservation == expectedTarget.reservation) {
                // A cast that waits for a pairing code holds the lock until the user answers.
                SendspinPairing.cancel()
                reservedDevice = null
                ++reservation
            } else {
                expectedTarget.reservation
            }
        operations.withLock {
            if (reservation != disconnectReservation &&
                (session !== expectedTarget.session || mediaReservation != expectedTarget.mediaReservation)
            ) {
                return@withLock
            }
            disconnectLocked(stopRemote, expectedReservation = disconnectReservation)
        }
    }

    private suspend fun disconnectLocked(
        stopRemote: Boolean,
        expectedReservation: Long = reservation,
    ) {
        observation?.cancel()
        observation = null
        streamCheck?.cancel()
        streamCheck = null
        if (stopRemote) withContext(NonCancellable) { runCatching { session?.stop() } }
        val previous = state.value
        closeResources()
        enterForeground()
        val pending = reservedDevice.takeIf { expectedReservation != reservation }
        mutableState.value =
            previous.copy(
                status = if (pending == null) CastConnectionStatus.DISCONNECTED else CastConnectionStatus.CONNECTING,
                device = pending,
                isPlaying = false,
                isBuffering = false,
                hasEnded = false,
            )
    }

    private fun closeResources() {
        observation?.cancel()
        observation = null
        streamCheck?.cancel()
        streamCheck = null
        session?.close()
        session = null
        activeDeviceId = null
        proxy?.close()
        proxy = null
        media?.resource?.discardIosCastFile()
        media = null
    }

    fun closeImmediately() {
        enterForeground()
        stopDiscovery()
        closeResources()
    }
}

private suspend fun describeDevices(endpoint: String): List<CastDevice> {
    val uri = validatedIosCastUrl(endpoint)
    val descriptor = fetchDlnaDescriptor(endpoint)
    if (!descriptor.isSonos) {
        return listOf(
            CastDevice("dlna:${descriptor.id}", descriptor.name, CastProtocol.DLNA, uri.host, uri.port, endpoint),
        )
    }
    val groups =
        try {
            requestSonosGroups(endpoint)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Keep the speaker listed, so that connecting to it can explain what is wrong.
            Logger.w("IosCastDiscovery", "Sonos topology unavailable (${error::class.simpleName})")
            return listOf(CastDevice("dlna:${descriptor.id}", descriptor.name, CastProtocol.SONOS, uri.host, uri.port, endpoint))
        }
    return groups
        .asSequence()
        .filter { it.coordinator.visible }
        .mapNotNull { it.toCastDevice() }
        .take(MAX_SONOS_GROUPS)
        .toList()
}
