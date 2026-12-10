package com.metrolist.shared.cast

import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.concurrent.Volatile
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

internal fun CastSessionState.withGoogleCastMedia(
    durationMs: Long,
    positionMs: Long,
    autoplay: Boolean,
): CastSessionState =
    copy(
        connected = true,
        isPlaying = autoplay,
        isBuffering = autoplay,
        positionMs = positionMs,
        durationMs = durationMs,
        hasEnded = false,
    )

internal fun googleCastMediaInformation(
    mediaUrl: String,
    media: CastMedia,
): JsonObject =
    buildJsonObject {
        put("contentId", mediaUrl)
        put("streamType", "BUFFERED")
        put("contentType", requireNotNull(media.resource.mimeType).substringBefore(';').trim())
        put("duration", media.durationMs / 1000.0)
        put(
            "metadata",
            buildJsonObject {
                put("metadataType", 3)
                put("title", media.title)
                media.artist?.takeIf(String::isNotBlank)?.let { put("artist", it) }
                media.album?.takeIf(String::isNotBlank)?.let { put("albumName", it) }
                media.artworkUrl?.let { artwork ->
                    put("images", buildJsonArray { add(buildJsonObject { put("url", artwork) }) })
                }
            },
        )
    }

internal fun receiverApplicationRunning(
    receiverStatus: JsonObject,
    sessionId: String,
): Boolean =
    receiverStatus["applications"]
        ?.jsonArray
        ?.any { it.jsonObject["sessionId"]?.jsonPrimitive?.contentOrNull == sessionId } == true

internal class GoogleCastSession(
    private val scope: CoroutineScope,
    private val host: String,
    private val port: Int,
) : CastSession {
    private val json = Json { ignoreUnknownKeys = true }
    private val sourceId = "sender-${Random.nextInt().toUInt()}"
    private val requestIds = atomic(0)
    private val receiverAuthenticated = atomic(false)
    private var receiverPolicy = CastReceiverPolicy.UNRESTRICTED
    private val messageSequences = atomic(0L)
    private val messages = MutableSharedFlow<Pair<Long, CastWireMessage>>(replay = 16, extraBufferCapacity = 32)
    private val _state = MutableStateFlow(CastSessionState())
    override val state: StateFlow<CastSessionState> = _state.asStateFlow()
    private val writeLock = SynchronizedObject()
    private val stateLock = SynchronizedObject()
    private lateinit var socket: CastSocket
    private lateinit var input: CastSocket
    private lateinit var output: CastSocket
    private var readerJob: Job? = null
    private var heartbeatJob: Job? = null
    private var pollingJob: Job? = null
    private var positionUpdatedAt = TimeSource.Monotonic.markNow()
    private var transportId: String? = null
    private var receiverSessionId: String? = null
    private var latestReceiverStatusSeq = 0L
    private var latestDefaultReceiverSessionId: String? = null
    private var mediaSessionId: Int? = null
    private val mediaSessionGenerations = mutableMapOf<Int, Long>()

    @Volatile
    private var pendingMediaGeneration: Long? = null

    @Volatile
    private var mediaGeneration = 0L

    @Volatile
    private var currentLoadRequestId: Int? = null

    @Volatile
    private var closed = false

    @Volatile
    private var loading = false

    override suspend fun load(
        mediaUrl: String,
        media: CastMedia,
        positionMs: Long,
        autoplay: Boolean,
        volume: Float,
        mediaGeneration: Long,
    ) = withContext(Dispatchers.IO) {
        check(!closed)
        this@GoogleCastSession.mediaGeneration = mediaGeneration
        if (!::socket.isInitialized) {
            connectSocket()
            readerJob = scope.launch(Dispatchers.IO) { readLoop() }
            sendConnection(RECEIVER_ID)
            // Background Wi-Fi and NAT paths drop idle TLS connections; the receiver answers each PING with a PONG.
            heartbeatJob =
                scope.launch(Dispatchers.IO) {
                    while (isActive && !closed) {
                        delay(HEARTBEAT_INTERVAL_MS.milliseconds)
                        val _ = runCatching { send(HEARTBEAT_NAMESPACE, RECEIVER_ID, buildJsonObject { put("type", "PING") }.toString()) }
                    }
                }
        }
        synchronized(stateLock) {
            check(!closed)
            check(receiverAuthenticated.value)
            check(receiverPolicy != CastReceiverPolicy.AUDIO_ONLY || media.resource.mimeType?.startsWith("audio/") == true)
            loading = true
            _state.value =
                _state.value
                    .copy(mediaGeneration = mediaGeneration)
                    .withGoogleCastMedia(media.durationMs, positionMs, autoplay)
            positionUpdatedAt = TimeSource.Monotonic.markNow()
            mediaSessionId = null
            pendingMediaGeneration = mediaGeneration
        }
        val response =
            try {
                // The receiver stops the Default Media Receiver after idling or when another sender takes over.
                if (transportId == null) connectApplication()
                val destination =
                    transportId ?: run {
                        connectApplication()
                        requireNotNull(transportId)
                    }
                request(MEDIA_NAMESPACE, destination, "LOAD", LOAD_TIMEOUT_MS) {
                    receiverSessionId?.let { put("sessionId", it) }
                    put(
                        "media",
                        googleCastMediaInformation(mediaUrl, media),
                    )
                    put("autoplay", autoplay)
                    put("currentTime", positionMs / 1000.0)
                }
            } finally {
                loading = false
            }
        check(response.type() == "MEDIA_STATUS") { "Cast load rejected: ${response.type()}" }
        updateMediaStatus(response, loadedMediaGeneration = mediaGeneration)
        if (pollingJob == null) {
            pollingJob =
                scope.launch(Dispatchers.IO) {
                    var consecutiveErrors = 0
                    var lastStatusRequest = TimeSource.Monotonic.markNow()
                    _state.map { it.isPlaying && !it.isBuffering }.distinctUntilChanged().collectLatest { advancing ->
                        while (isActive && !closed) {
                            val statusDelayMs =
                                if (loading) {
                                    POSITION_INTERVAL_MS
                                } else {
                                    (STATUS_INTERVAL_MS - lastStatusRequest.elapsedNow().inWholeMilliseconds).coerceAtLeast(1L)
                                }
                            delay(minOf(if (advancing) POSITION_INTERVAL_MS else STATUS_INTERVAL_MS, statusDelayMs).milliseconds)
                            updatePlaybackPosition()
                            if (loading || lastStatusRequest.elapsedNow().inWholeMilliseconds < STATUS_INTERVAL_MS) continue
                            lastStatusRequest = TimeSource.Monotonic.markNow()
                            val ok =
                                runCatching {
                                    sendMediaCommand("GET_STATUS")
                                    send(
                                        RECEIVER_NAMESPACE,
                                        RECEIVER_ID,
                                        buildJsonObject {
                                            put("type", "GET_STATUS")
                                            put("requestId", requestIds.incrementAndGet())
                                        }.toString(),
                                    )
                                }.isSuccess
                            if (ok) {
                                consecutiveErrors = 0
                            } else {
                                consecutiveErrors++
                                if (consecutiveErrors >= MAX_CONSECUTIVE_POLL_ERRORS) {
                                    close()
                                }
                            }
                        }
                    }
                }
        }
    }

    private suspend fun connectApplication() {
        val (statusSeq, statusResponse) = requestWithSeq(RECEIVER_NAMESPACE, RECEIVER_ID, "GET_STATUS")
        var matched = findDefaultReceiver(statusResponse)?.let { statusSeq to it }
        if (matched == null) {
            val launchStartSeq = messageSequences.value
            val (launchSeq, launchResponse) =
                requestWithSeq(RECEIVER_NAMESPACE, RECEIVER_ID, "LAUNCH", LAUNCH_TIMEOUT_MS) {
                    put("appId", DEFAULT_MEDIA_RECEIVER_APP_ID)
                }
            matched = findDefaultReceiver(launchResponse)?.let { launchSeq to it }
            if (matched == null) {
                matched =
                    withTimeoutOrNull(LAUNCH_TIMEOUT_MS.milliseconds) {
                        messages
                            .mapNotNull { (seq, message) ->
                                if (seq <= launchStartSeq) return@mapNotNull null
                                message
                                    .payloadObject()
                                    ?.takeIf { it.type() == "RECEIVER_STATUS" }
                                    ?.let(::findDefaultReceiver)
                                    ?.let { seq to it }
                            }.first()
                    } ?: throw IllegalStateException("Cast LAUNCH timed out after ${LAUNCH_TIMEOUT_MS}ms")
            }
        }
        val (matchedSeq, application) = matched
        val nextTransportId = application["transportId"]?.jsonPrimitive?.contentOrNull ?: error("Missing Cast transport")
        val nextSessionId = application["sessionId"]?.jsonPrimitive?.contentOrNull
        synchronized(stateLock) {
            check(!closed)
            check(
                latestReceiverStatusSeq <= matchedSeq ||
                    (nextSessionId != null && latestDefaultReceiverSessionId == nextSessionId),
            ) {
                "Cast application exited before transport connection"
            }
            receiverSessionId = nextSessionId
            transportId = nextTransportId
            mediaSessionId = null
        }
        sendConnection(nextTransportId)
    }

    override suspend fun play() = withContext(Dispatchers.IO) { sendMediaCommand("PLAY") }

    override suspend fun pause() = withContext(Dispatchers.IO) { sendMediaCommand("PAUSE") }

    override suspend fun seekTo(positionMs: Long) =
        withContext(Dispatchers.IO) {
            sendMediaCommand("SEEK") {
                put("currentTime", positionMs / 1000.0)
                put("resumeState", if (state.value.isPlaying) "PLAYBACK_START" else "PLAYBACK_PAUSE")
            }
        }

    override suspend fun setVolume(volume: Float) =
        withContext(Dispatchers.IO) {
            if (!::output.isInitialized) return@withContext
            send(
                RECEIVER_NAMESPACE,
                RECEIVER_ID,
                buildJsonObject {
                    put("type", "SET_VOLUME")
                    put("requestId", requestIds.incrementAndGet())
                    put("volume", buildJsonObject { put("level", volume.toDouble().coerceIn(0.0, 1.0)) })
                }.toString(),
            )
        }

    override suspend fun stop() = withContext(Dispatchers.IO) { sendMediaCommand("STOP") }

    private suspend fun connectSocket() {
        val connected = openCastSocket(host, port, tls = true, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS)
        try {
            suspendCancellableCoroutine<Unit> { continuation ->
                // Closing this provisional socket wakes native DeviceAuth reads on cancellation.
                continuation.invokeOnCancellation { val _ = runCatching { connected.close() } }
                continuation.resumeWith(
                    runCatching {
                        continuation.context.ensureActive()
                        synchronized(stateLock) {
                            check(!closed) { "Cast session closed during connection" }
                            socket = connected
                            input = connected
                            output = connected
                        }
                        val policy = authenticateCastReceiver(connected)
                        continuation.context.ensureActive()
                        synchronized(stateLock) {
                            check(!closed)
                            receiverPolicy = policy
                            receiverAuthenticated.value = true
                        }
                    },
                )
            }
        } catch (error: Throwable) {
            val _ = runCatching { connected.close() }
            close()
            throw error
        }
    }

    private suspend fun request(
        namespace: String,
        destinationId: String,
        type: String,
        timeoutMs: Long = COMMAND_TIMEOUT_MS,
        content: JsonObjectBuilder.() -> Unit = {},
    ): JsonObject = requestWithSeq(namespace, destinationId, type, timeoutMs, content).second

    private suspend fun requestWithSeq(
        namespace: String,
        destinationId: String,
        type: String,
        timeoutMs: Long = COMMAND_TIMEOUT_MS,
        content: JsonObjectBuilder.() -> Unit = {},
    ): Pair<Long, JsonObject> {
        val requestId = requestIds.incrementAndGet()
        if (type == "LOAD") currentLoadRequestId = requestId
        return try {
            val payload =
                buildJsonObject {
                    put("type", type)
                    put("requestId", requestId)
                    content()
                }
            send(namespace, destinationId, payload.toString())
            withTimeoutOrNull(timeoutMs.milliseconds) {
                messages
                    .mapNotNull { (seq, message) ->
                        message
                            .payloadObject()
                            ?.takeIf { it["requestId"]?.jsonPrimitive?.intOrNull == requestId }
                            ?.let { seq to it }
                    }.first()
            } ?: throw IllegalStateException("Cast $type timed out after ${timeoutMs}ms")
        } finally {
            if (type == "LOAD" && currentLoadRequestId == requestId) currentLoadRequestId = null
        }
    }

    private fun sendMediaCommand(
        type: String,
        content: JsonObjectBuilder.() -> Unit = {},
    ) {
        val destination = transportId ?: return
        send(
            MEDIA_NAMESPACE,
            destination,
            buildJsonObject {
                put("type", type)
                put("requestId", requestIds.incrementAndGet())
                receiverSessionId?.let { put("sessionId", it) }
                mediaSessionId?.let { put("mediaSessionId", it) }
                content()
            }.toString(),
        )
    }

    private fun sendConnection(destinationId: String) {
        send(
            CONNECTION_NAMESPACE,
            destinationId,
            buildJsonObject {
                put("type", "CONNECT")
                put("origin", buildJsonObject {})
            }.toString(),
        )
    }

    private fun send(
        namespace: String,
        destinationId: String,
        payload: String,
    ) {
        if (closed) return
        check(receiverAuthenticated.value)
        val bytes = encodeCastWireMessage(CastWireMessage(sourceId, destinationId, namespace, payload))
        require(bytes.size <= MAX_CAST_MESSAGE_SIZE)
        synchronized(writeLock) {
            output.write(castFrameHeader(bytes.size, littleEndian = false) + bytes)
        }
    }

    private fun readLoop() {
        try {
            while (!closed) {
                val size = readCastFrameSize(input, littleEndian = false) ?: break
                require(size in 1..MAX_CAST_MESSAGE_SIZE)
                val message = decodeCastWireMessage(input.readUpTo(size).also { require(it.size == size) })
                if (message.namespace == HEARTBEAT_NAMESPACE && message.payloadObject()?.type() == "PING") {
                    send(HEARTBEAT_NAMESPACE, message.sourceId, buildJsonObject { put("type", "PONG") }.toString())
                }
                val payload = message.payloadObject()
                val seq = messageSequences.incrementAndGet()
                when (payload?.type()) {
                    "MEDIA_STATUS" -> {
                        updateMediaStatus(payload)
                    }

                    "RECEIVER_STATUS" -> {
                        updateReceiverStatus(payload, seq)
                    }

                    "LOAD_FAILED", "LOAD_CANCELLED" -> {
                        // A superseded load can report failure after replacement playback has started.
                        val requestId = payload["requestId"]?.jsonPrimitive?.intOrNull
                        if (requestId != null && requestId == currentLoadRequestId) close()
                    }
                }
                messages.tryEmit(seq to message)
            }
        } catch (error: Exception) {
            if (!closed) {
                PlaybackEventLog.error(PlaybackEventKind.NETWORK, "GoogleCast", "Receiver connection failed", error)
            }
        } finally {
            if (!closed) close()
        }
    }

    private fun updateMediaStatus(
        payload: JsonObject,
        loadedMediaGeneration: Long? = null,
    ) = synchronized(stateLock) {
        if (closed) return@synchronized
        val status = payload["status"]?.jsonArray?.firstOrNull()?.jsonObject ?: return@synchronized
        val statusMediaSessionId = status["mediaSessionId"]?.jsonPrimitive?.intOrNull
        val statusMediaGeneration =
            if (loadedMediaGeneration != null) {
                statusMediaSessionId?.let { mediaSessionGenerations[it] = loadedMediaGeneration }
                if (statusMediaSessionId != null) pendingMediaGeneration = null
                loadedMediaGeneration
            } else {
                val sessionId = statusMediaSessionId ?: return@synchronized
                mediaSessionGenerations[sessionId]
                    ?: pendingMediaGeneration?.also {
                        mediaSessionGenerations[sessionId] = it
                        pendingMediaGeneration = null
                    } ?: return@synchronized
            }
        if (pendingMediaGeneration == null) {
            mediaSessionGenerations.entries.removeAll { it.value < statusMediaGeneration - 1L }
        }
        if (statusMediaGeneration != mediaGeneration) return@synchronized
        mediaSessionId = statusMediaSessionId ?: mediaSessionId
        updatePlaybackPosition()
        val current = _state.value
        val playerState = status["playerState"]?.jsonPrimitive?.contentOrNull
        val idleReason = status["idleReason"]?.jsonPrimitive?.contentOrNull
        if (playerState == "IDLE" && idleReason == "ERROR") {
            close()
            return@synchronized
        }
        val duration =
            status["media"]
                ?.jsonObject
                ?.get("duration")
                ?.jsonPrimitive
                ?.doubleOrNull
        _state.value =
            current.copy(
                isPlaying = playerState == "PLAYING" || playerState == "BUFFERING",
                isBuffering = playerState == "BUFFERING",
                positionMs =
                    status["currentTime"]
                        ?.jsonPrimitive
                        ?.doubleOrNull
                        ?.times(1000.0)
                        ?.toLong() ?: current.positionMs,
                durationMs = duration?.times(1000.0)?.toLong() ?: current.durationMs,
                hasEnded = playerState == "IDLE" && idleReason == "FINISHED",
                mediaGeneration = statusMediaGeneration,
            )
    }

    private fun updatePlaybackPosition() =
        synchronized(stateLock) {
            if (closed) return@synchronized
            val current = _state.value
            if (current.connected && current.isPlaying && !current.isBuffering && !current.hasEnded) {
                val positionMs = current.positionMs + positionUpdatedAt.elapsedNow().inWholeMilliseconds
                _state.value =
                    current.copy(positionMs = positionMs.coerceAtMost(current.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE))
            }
            positionUpdatedAt = TimeSource.Monotonic.markNow()
        }

    private fun updateReceiverStatus(
        payload: JsonObject,
        seq: Long,
    ) = synchronized(stateLock) {
        if (closed) return@synchronized
        if (seq > latestReceiverStatusSeq) {
            latestReceiverStatusSeq = seq
            latestDefaultReceiverSessionId = findDefaultReceiver(payload)?.get("sessionId")?.jsonPrimitive?.contentOrNull
        }
        val level =
            payload["status"]
                ?.jsonObject
                ?.get("volume")
                ?.jsonObject
                ?.get("level")
                ?.jsonPrimitive
                ?.doubleOrNull
        if (level != null) _state.value = _state.value.copy(volume = level.toFloat().coerceIn(0f, 1f))
        val status = payload["status"]?.jsonObject ?: return@synchronized
        val sessionId = receiverSessionId ?: return@synchronized
        if (receiverApplicationRunning(status, sessionId)) return@synchronized
        if (!loading && !_state.value.hasEnded) {
            // Another sender or the user stopped the receiver app during playback.
            close()
            return@synchronized
        }
        // Between tracks, the next load relaunches the receiver app instead of sending LOAD to a dead transport.
        transportId = null
        receiverSessionId = null
        mediaSessionId = null
    }

    private fun findDefaultReceiver(payload: JsonObject): JsonObject? =
        payload["status"]
            ?.jsonObject
            ?.get("applications")
            ?.jsonArray
            ?.firstOrNull { application ->
                application.jsonObject["appId"]?.jsonPrimitive?.contentOrNull == DEFAULT_MEDIA_RECEIVER_APP_ID
            }?.jsonObject

    private fun CastWireMessage.payloadObject(): JsonObject? =
        if (binaryPayload == null) runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull() else null

    private fun JsonObject.type(): String? = this["type"]?.jsonPrimitive?.contentOrNull

    override fun close() =
        synchronized(stateLock) {
            if (closed) return@synchronized
            closed = true
            receiverAuthenticated.value = false
            pollingJob?.cancel()
            heartbeatJob?.cancel()
            readerJob?.cancel()
            val _ = runCatching { socket.close() }
            _state.value = CastSessionState(mediaGeneration = mediaGeneration)
        }

    private companion object {
        const val RECEIVER_ID = "receiver-0"
        const val DEFAULT_MEDIA_RECEIVER_APP_ID = "CC1AD845"
        const val CONNECTION_NAMESPACE = "urn:x-cast:com.google.cast.tp.connection"
        const val HEARTBEAT_NAMESPACE = "urn:x-cast:com.google.cast.tp.heartbeat"
        const val RECEIVER_NAMESPACE = "urn:x-cast:com.google.cast.receiver"
        const val MEDIA_NAMESPACE = "urn:x-cast:com.google.cast.media"
        const val CONNECT_TIMEOUT_MS = 8_000
        const val READ_TIMEOUT_MS = 30_000
        const val COMMAND_TIMEOUT_MS = 8_000L
        const val LAUNCH_TIMEOUT_MS = 12_000L

        // Receivers fetch and buffer the first segment before answering LOAD, which can take long on slow networks.
        const val LOAD_TIMEOUT_MS = 25_000L
        const val HEARTBEAT_INTERVAL_MS = 5_000L
        const val POSITION_INTERVAL_MS = 1_000L
        const val STATUS_INTERVAL_MS = 15_000L
        const val MAX_CONSECUTIVE_POLL_ERRORS = 5
    }
}
