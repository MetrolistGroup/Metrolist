package com.metrolist.shared.cast

import com.metrolist.shared.BuildConfig
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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

internal class IosCastManager(
    private val scope: CoroutineScope,
) {
    private val mutableState = MutableStateFlow(CastState())
    val state = mutableState.asStateFlow()
    private val mutableDevices = MutableStateFlow<List<CastDevice>>(emptyList())
    val devices = mutableDevices.asStateFlow()
    private val operations = Mutex()
    private var discovery: IosCastHandle? = null
    private var discoveryGeneration = 0L
    private val discovered = mutableMapOf<String, List<CastDevice>>()
    private val lastSeen = mutableMapOf<String, TimeSource.Monotonic.ValueTimeMark>()
    private val resolving = mutableSetOf<String>()
    private val manualDevices = mutableMapOf<String, List<CastDevice>>()
    private val manualResolutions = mutableSetOf<String>()
    private var expiryJob: Job? = null
    private var session: CastSession? = null
    private var activeDeviceId: String? = null
    private var proxy: IosCastProxy? = null
    private var observation: Job? = null
    private var media: CastMedia? = null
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
                    if (type.startsWith("_googlecast") || type.startsWith("_fcast")) {
                        discovered[id] =
                            listOf(
                                CastDevice(
                                    id,
                                    name,
                                    if (type.startsWith("_fcast")) CastProtocol.FCAST else CastProtocol.GOOGLE_CAST,
                                    host,
                                    port,
                                ),
                            )
                        publishDevices()
                    } else if (resolving.size < 32 && resolving.add(id)) {
                        try {
                            val endpoint = if (type.startsWith("_sonos")) "http://$host:$port/xml/device_description.xml" else type
                            val devices = withContext(Dispatchers.IO) { describeDevices(endpoint) }
                            if (token == discoveryGeneration) {
                                discovered[id] = devices
                                publishDevices()
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            Logger.w("IosCastDiscovery", "Renderer description unavailable (${error::class.simpleName})")
                        } finally {
                            resolving.remove(id)
                        }
                    }
                }
            }, { id ->
                scope.launch {
                    if (token == discoveryGeneration) {
                        discovered.remove(id)
                        lastSeen.remove(id)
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
        resolving.clear()
    }

    private fun publishDevices() {
        mutableDevices.value =
            (discovered.values + manualDevices.values)
                .flatten()
                .distinctBy(CastDevice::id)
                .sortedBy { it.name.lowercase() }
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
                manualDevices[id] = devices
                mutableState.value = state.value.copy(error = null)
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

    suspend fun load(
        device: CastDevice,
        next: CastMedia,
        positionMs: Long,
        autoplay: Boolean,
        expectedReservation: Long,
    ): Boolean =
        operations.withLock {
            val nextGeneration = ++generation
            var committed = false
            try {
                if (reservation != expectedReservation) return@withLock false
                require(Settings.shared.castEnabled && isIosCastAddress(device.host))
                if (session == null || activeDeviceId != device.id) {
                    closeResources()
                    val nextProxy =
                        IosCastProxy(scope, device.host, device.protocol) {
                            scope.launch { fail(CastError.STREAM_UNREACHABLE, expectedReservation, stopRemote = true) }
                        }
                    proxy = nextProxy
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
                            CastProtocol.FCAST -> FcastSession(scope, device.host, device.port, BuildConfig.APP_VERSION)
                            CastProtocol.GOOGLE_CAST -> GoogleCastSession(scope, device.host, device.port)
                            CastProtocol.DLNA, CastProtocol.SONOS -> IosDlnaSession(scope, requireNotNull(device.endpoint))
                        }
                }
                activeDeviceId = device.id
                val active = checkNotNull(session)
                observation?.cancel()
                observation = null
                stopRequested = false
                val url = checkNotNull(proxy).replace(next)
                active.load(url, next, positionMs.coerceAtLeast(0L), autoplay, state.value.volume, nextGeneration)
                if (reservation != expectedReservation) throw CancellationException("Superseded cast load")
                media?.resource?.takeUnless { it.url == next.resource.url }?.discardIosCastFile()
                media = next
                val receiver = active.state.value
                check(receiver.connected) { "Receiver closed during media handoff" }
                mutableState.value =
                    CastState(
                        status = CastConnectionStatus.CONNECTED,
                        device = device,
                        isPlaying = receiver.isPlaying,
                        isBuffering = receiver.isBuffering,
                        positionMs = receiver.positionMs,
                        durationMs = receiver.durationMs,
                        mediaGeneration = nextGeneration,
                        queueEntry = next.queueEntry,
                        mediaVideoId = next.resource.videoId,
                        volume = receiver.volume,
                    )
                observation =
                    scope.launch {
                        active.state.collect { receiver ->
                            if (session !== active || receiver.mediaGeneration != nextGeneration) return@collect
                            if (!receiver.connected) {
                                fail(CastError.PLAYBACK_FAILED, expectedReservation)
                            } else {
                                mutableState.value =
                                    state.value.copy(
                                        isPlaying = receiver.isPlaying,
                                        isBuffering = receiver.isBuffering,
                                        positionMs = receiver.positionMs,
                                        durationMs = receiver.durationMs,
                                        volume = receiver.volume,
                                        hasEnded = acceptedCastPlaybackEnd(receiver.hasEnded, stopRequested),
                                        error =
                                            state.value.error.takeUnless {
                                                it ==
                                                    CastError.STREAM_UNREACHABLE &&
                                                    proxy?.hasMediaRequest?.value == true
                                            },
                                    )
                            }
                        }
                    }
                scope.launch {
                    delay(15_000L)
                    if (session === active && generation == nextGeneration && proxy?.hasMediaRequest?.value == false &&
                        state.value.isPlaying
                    ) {
                        showError(CastError.STREAM_UNREACHABLE)
                    }
                }
                committed = true
                true
            } catch (error: CancellationException) {
                withContext(NonCancellable) { disconnectLocked(stopRemote = true, expectedReservation = expectedReservation) }
                throw error
            } catch (error: Exception) {
                val failure = state.value.error ?: CastError.CONNECTION_FAILED
                disconnectLocked(stopRemote = true, expectedReservation = expectedReservation)
                if (reservation == expectedReservation) showError(failure)
                Logger.w("IosCast", "Receiver load failed (${error::class.simpleName})")
                false
            } finally {
                if (!committed) next.resource.discardIosCastFile()
            }
        }

    suspend fun play() =
        control {
            stopRequested = false
            it.play()
        }

    suspend fun pause() = control { it.pause() }

    suspend fun stop() =
        control {
            stopRequested = true
            it.stop()
        }

    suspend fun seekTo(position: Long) =
        control {
            it.seekTo(position)
            mutableState.value =
                state.value.copy(positionMs = position, hasEnded = false, seekGeneration = state.value.seekGeneration + 1)
        }

    suspend fun setVolume(volume: Float) = control { it.setVolume(volume.coerceIn(0f, 1f)) }

    private suspend fun control(block: suspend (CastSession) -> Unit) =
        operations.withLock {
            val active = session ?: return@withLock
            try {
                block(active)
            } catch (
                error: CancellationException,
            ) {
                throw error
            } catch (_: Exception) {
                disconnectLocked(stopRemote = true)
                showError(CastError.PLAYBACK_FAILED)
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

    suspend fun disconnect(stopRemote: Boolean = true) {
        reservation++
        reservedDevice = null
        operations.withLock { disconnectLocked(stopRemote) }
    }

    private suspend fun disconnectLocked(
        stopRemote: Boolean,
        expectedReservation: Long? = null,
    ) {
        observation?.cancel()
        observation = null
        if (stopRemote) withContext(NonCancellable) { runCatching { session?.stop() } }
        val previous = state.value
        closeResources()
        enterForeground()
        val pending = reservedDevice.takeIf { expectedReservation != null && expectedReservation != reservation }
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

private fun describeDevices(endpoint: String): List<CastDevice> {
    val uri = validatedIosCastUrl(endpoint)
    val descriptor = fetchDlnaDescriptor(endpoint)
    if (!descriptor.isSonos) {
        return listOf(
            CastDevice("dlna:${descriptor.id}", descriptor.name, CastProtocol.DLNA, uri.host, uri.port, endpoint),
        )
    }
    val service = "urn:schemas-upnp-org:service:ZoneGroupTopology:1"
    val envelope =
        """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body>""" +
            """<u:GetZoneGroupState xmlns:u="$service"/></s:Body></s:Envelope>"""
    val response =
        iosCastHttpRequest(
            "http://${uri.host}:${uri.port}/ZoneGroupTopology/Control",
            "POST",
            mapOf("Content-Type" to "text/xml; charset=utf-8", "SOAPACTION" to "\"$service#GetZoneGroupState\""),
            envelope.encodeToByteArray(),
        )
    check(response.status in 200..299)
    val topology = checkNotNull(parseIosCastXml(response.body).text("ZoneGroupState"))
    return parseIosCastXml(topology.encodeToByteArray()).elements("ZoneGroup").mapNotNull { group ->
        val id = group.attributes["Coordinator"] ?: return@mapNotNull null
        val members = group.children.filter { it.name == "ZoneGroupMember" }
        val leader = members.firstOrNull { it.attributes["UUID"] == id } ?: return@mapNotNull null
        if (leader.attributes["Invisible"] == "1") return@mapNotNull null
        val location = leader.attributes["Location"] ?: return@mapNotNull null
        val leaderUrl = validatedIosCastUrl(location)
        val name =
            members
                .filter {
                    it.attributes["Invisible"] != "1"
                }.mapNotNull { it.attributes["ZoneName"]?.trim()?.takeIf(String::isNotEmpty) }
                .distinct()
                .joinToString(" + ")
        if (name.isBlank()) return@mapNotNull null
        CastDevice("dlna:uuid:$id", name, CastProtocol.SONOS, leaderUrl.host, leaderUrl.port, location)
    }
}
